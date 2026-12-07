/**
 * [#955] 1 本のカラムについて、リレーごとに「どの時刻まで遡って取れたか」を覚え、
 * 画面に並べてよい下限（floor）と、次に遡って聞くリレー（olderRequests）を決める。
 * ネイティブ data/TimelineCoverage.kt の写し。
 *
 * リレーごとに同じ件数（limit）で聞くと、投稿の多いリレーは 1 時間分、少ないリレーは 5 時間分、のように
 * 取れる幅が違う。いちばん古い投稿の時刻から全リレーへ続きを聞くと、多いリレーの 1〜5 時間前が抜ける。
 * そこで、まだ先があるリレーのうちいちばん浅いところで止まっているリレーの境界より古い投稿は出さず、
 * 遡るときは、リレーごとに自分の境界から聞く。
 *
 * 状態を持つだけで通信はしない。
 */

import { unixNow } from "./time";

/** 遡りの要求。until はそのリレーの境界、seq は返事（onEose / onOlderTimeout）に添える番号 */
export type OlderRequest = { until: number; seq: number };

/**
 * [#962] 1 回の遡りの操作で、下限より浅いリレーに続けて聞く回数の上限（最初の 1 回とは別に）。
 * 1 回の操作で 1 リレーから取る量を、最初の 1 回と合わせて 4 ページ（limit × 4 件）に抑える
 * （ネイティブでは遡りの購読が時間切れまで残るので、リレーあたりの同時購読も 4 本までに抑える）。
 * それでも追いつかないリレーには、次に遡るときにまた聞く。ネイティブ TimelineCoverage.CATCH_UP_LIMIT と同じ
 */
export const CATCH_UP_LIMIT = 3;

/** いちばん新しい受信に採る created_at の未来側の上限（秒）。壊れた時計の投稿を基準にしない（pool.ts の FUTURE_SKEW_SEC と同じ） */
const FUTURE_SKEW_SEC = 300;

type RelayCoverage = {
  /** このリレーから届いた中でいちばん古い created_at */
  oldest: number | null;
  /** このリレーから届いた中でいちばん新しい created_at（張り直しで穴ができたかの判定に使う。#1115） */
  newest: number | null;
  /**
   * [#1115] 張り直した REQ の、EOSE までの受信（最初の取得が終わった後の張り直しだけ。それ以外は null）。
   * received = 届いた件数、oldest = その中でいちばん古い時刻、newestBefore = 張り直す前の newest
   */
  resend: { received: number; oldest: number | null; newestBefore: number | null } | null;
  /** [#1115] 境界を置き直したときに遡りの返事を待っていた。その返事（イベント）は、次に遡りを出すまで数えない */
  staleOlder: boolean;
  /** 最初の購読（EOSE まで）で届いた件数。EOSE のときに limit 未満なら、このリレーにはもう先が無い */
  initialReceived: number;
  /** 最初の購読の EOSE が届いた。届くまでは境界が定まらないので、下限にも遡りにも使わない */
  initialDone: boolean;
  /** 遡りの要求を出して返事を待っている */
  olderInFlight: boolean;
  /** 出した遡りの要求の番号。前の要求の遅れた返事（EOSE・時間切れ）を、今の要求のものと取り違えないため */
  olderSeq: number;
  /** 遡りの要求を出したときの oldest。返事でこれより古くならなければ、もう先が無い */
  oldestAtRequest: number | null;
  /** もう遡れない（何も無い・遡っても古くならなかった）。下限の計算から外す */
  exhausted: boolean;
  /** 遡りの要求に何も返さなかった。止まらないよう下限の計算から外す（届いたら戻す。次に遡るときはまた聞く） */
  unresponsive: boolean;
  /** [#962] 今の遡りの操作（olderRequests）で、下限に追いつくまで続けて聞いた回数（CATCH_UP_LIMIT まで） */
  catchUps: number;
};

/** 境界として使える（最初の取得が終わっていて、まだ先がある） */
function settled(r: RelayCoverage): r is RelayCoverage & { oldest: number } {
  return r.initialDone && !r.exhausted && r.oldest !== null;
}

/** r を返事待ちにして、その境界から聞く要求を作る */
function ask(r: RelayCoverage & { oldest: number }): OlderRequest {
  r.olderInFlight = true;
  r.staleOlder = false;
  r.oldestAtRequest = r.oldest;
  r.olderSeq++;
  return { until: r.oldest, seq: r.olderSeq };
}

export class TimelineCoverage {
  private readonly relays = new Map<string, RelayCoverage>();
  /** [#962] 画面に出している下限（floor）。一度決まったら新しい方へは動かさない */
  private shownFloor: number | null = null;
  /** shownFloor が一度決まった。それまでの null は「まだ決まっていない」、決まった後の null は「下限なし」（いちばん古い） */
  private floorDecided = false;

  /**
   * @param limit 1 回の REQ で聞く件数。最初の取得でこれより少なく返したリレーは、持っている分をすべて返したとみなす（0 なら件数では判断しない）
   * @param now 今の時刻（秒）。テストで差し替える
   */
  constructor(
    private readonly limit: number,
    private readonly now: () => number = unixNow,
  ) {}

  private relay(url: string): RelayCoverage {
    let r = this.relays.get(url);
    if (!r) {
      r = {
        oldest: null,
        newest: null,
        resend: null,
        staleOlder: false,
        initialReceived: 0,
        initialDone: false,
        olderInFlight: false,
        olderSeq: 0,
        oldestAtRequest: null,
        exhausted: false,
        unresponsive: false,
        catchUps: 0,
      };
      this.relays.set(url, r);
    }
    return r;
  }

  /**
   * [#1115] そのリレーへカラムの REQ を送った（最初の 1 回と、再接続・再開・AUTH 後・refresh() の張り直しのたび）。
   *
   * 張り直しは limit を付けたままなので、離れていた間の分が limit を超えると、手元の古い投稿と新しい limit 件の間に穴ができる。
   * 遡りは境界（いちばん古い時刻）から聞くので、この穴は埋まらない。そこで、張り直しから EOSE までの受信を数えておき、
   * 穴ができていたら onEose で境界を置き直す（settleResend）。
   * 最初の取得が終わる前の張り直しは、全量をもう一度受ける（since は付かない）ので、件数を数え直すだけ
   */
  onOpen(relay: string): void {
    const r = this.relay(relay);
    if (!r.initialDone) {
      r.initialReceived = 0;
      return;
    }
    r.resend = { received: 0, oldest: null, newestBefore: r.newest };
  }

  /** イベントが届いた。older は遡りの要求への返事か（false = カラムの購読そのもの） */
  onEvent(relay: string, createdAt: number, older: boolean): void {
    const r = this.relay(relay);
    // [#1115] 境界を置き直したときに出ていた遡りの返事は数えない（置き直した境界を、前の境界より古い時刻へ戻してしまう）
    if (older && r.staleOlder) return;
    r.oldest = r.oldest === null ? createdAt : Math.min(r.oldest, createdAt);
    if (createdAt <= this.now() + FUTURE_SKEW_SEC && (r.newest === null || createdAt > r.newest))
      r.newest = createdAt;
    if (older) r.unresponsive = false;
    else if (!r.initialDone) r.initialReceived++;
    else if (r.resend !== null) {
      r.resend.received++;
      r.resend.oldest = r.resend.oldest === null ? createdAt : Math.min(r.resend.oldest, createdAt);
    }
    this.holdFloor();
  }

  /**
   * EOSE が届いた。olderSeq は遡りの要求への返事ならその番号（olderRequests が返したもの）、カラムの購読なら null。
   *
   * [#962] 遡りの返事で、そのリレーがまだ下限より浅いところで止まっていれば、続けて聞く要求を返す（呼ぶ側がそのリレーへ出す）。
   * 下限は新しい方へ戻らないので、遅れて加わったリレーが下限に追いつくまで下限が動かず、いちばん古い行も変わらない
   * （画面の遡りのきっかけが来なくなる）。追いついた・CATCH_UP_LIMIT 回聞いた・先が無かった（古くならなかった）ら止める（null）
   */
  onEose(relay: string, olderSeq: number | null): OlderRequest | null {
    const r = this.relay(relay);
    if (olderSeq !== null) {
      if (!r.olderInFlight || olderSeq !== r.olderSeq) return null;
      r.olderInFlight = false;
      const before = r.oldestAtRequest;
      const after = r.oldest;
      if (before === null || after === null || after >= before) r.exhausted = true;
    } else if (!r.initialDone) {
      r.initialDone = true;
      // 聞いた件数より少なければ、持っている分をすべて返した（遡っても何も無いので、下限を持ち上げない）
      if (r.initialReceived === 0 || r.initialReceived < this.limit) r.exhausted = true;
    } else if (r.resend !== null) {
      this.settleResend(r, r.resend);
    }
    this.holdFloor();
    return olderSeq !== null ? this.catchUp(r) : null;
  }

  /**
   * [#1115] 張り直した REQ の EOSE。届いた件数が limit に達していて、その回の最古が張り直す前の最新より新しければ、
   * その間（張り直す前の最新 〜 この回の最古）がこのリレーから届いていない。境界をこの回の最古に置き直し
   * （間は遡りで埋まる）、下限も決め直す（穴より古い行は、遡って埋まるまで出さない。ここだけは下限が新しい方へ動く）。
   * limit 未満なら離れていた間の分はすべて届いているし、最古が前の最新まで届いていればつながっているので、何もしない
   */
  private settleResend(r: RelayCoverage, resend: NonNullable<RelayCoverage["resend"]>): void {
    r.resend = null;
    const { received, oldest, newestBefore } = resend;
    if (this.limit <= 0 || received < this.limit) return;
    if (oldest === null || newestBefore === null || oldest <= newestBefore) return;
    r.oldest = oldest;
    r.exhausted = false;
    r.unresponsive = false;
    // 前の境界から出していた遡りは取り下げる（遅れた返事は数えない）
    if (r.olderInFlight) r.staleOlder = true;
    r.olderInFlight = false;
    r.olderSeq++;
    r.catchUps = 0;
    this.shownFloor = this.boundary(false);
    this.floorDecided = this.shownFloor !== null;
  }

  /** [#962] 下限より浅いところで止まっているリレーに、続けて聞く要求（onEose）。追いついたリレーには聞かない */
  private catchUp(r: RelayCoverage): OlderRequest | null {
    const floor = this.shownFloor;
    if (floor === null || !settled(r) || r.oldest <= floor || r.catchUps >= CATCH_UP_LIMIT) return null;
    r.catchUps++;
    return ask(r);
  }

  /** 遡りの要求（olderSeq）に、待つ時間内に EOSE が来なかった。何も届いていなければ応えないリレーとして外す */
  onOlderTimeout(relay: string, olderSeq: number): void {
    const r = this.relays.get(relay);
    if (!r?.olderInFlight || olderSeq !== r.olderSeq) return;
    r.olderInFlight = false;
    if (r.oldest === r.oldestAtRequest) r.unresponsive = true;
    this.holdFloor();
  }

  /** 出している遡りの要求を取り下げる（返事はもう数えない）。遅れて届く EOSE・時間切れは無視される */
  cancelOlder(): void {
    for (const r of this.relays.values()) r.olderInFlight = false;
  }

  /**
   * 画面に並べてよい下限（これより古い投稿は、どこかのリレーの分が抜けているかもしれない）。
   * まだ先があるリレーの境界のうち、いちばん新しいもの。そういうリレーが無ければ null（下限なし）。
   * 最初の取得が終わっていないリレーは数えない（届いた分だけで境界を置くと、手元にある投稿がいったん全部隠れてしまう）。
   * [#962] 一度決まったら新しい方へは戻さない（holdFloor）。[#1115] 張り直しで穴ができたときだけ決め直す（settleResend）
   */
  floor(): number | null {
    return this.shownFloor;
  }

  /**
   * [#962] 境界が変わったら下限を決め直す。古い方へは動かすが、新しい方へは戻さない
   * （遅れて加わったリレー・応えなくなってから応えたリレーの浅い境界で、読んでいる途中の行を隠さない。そのリレーの分は歯抜けが出うる）。
   * 最初からやり直すのは、数え手を作り直したときだけ（REQ が変わった）
   */
  private holdFloor(): void {
    const current = this.boundary(false);
    const held = this.shownFloor;
    if (!this.floorDecided) this.shownFloor = current;
    else this.shownFloor = held === null || current === null ? null : Math.min(held, current);
    if (current !== null) this.floorDecided = true;
  }

  private boundary(includeUnresponsive: boolean): number | null {
    let floor: number | null = null;
    for (const r of this.relays.values()) {
      if (!settled(r) || (!includeUnresponsive && r.unresponsive)) continue;
      if (floor === null || r.oldest > floor) floor = r.oldest;
    }
    return floor;
  }

  /**
   * 次に遡って聞くリレーと、その要求。聞くと決めたリレーは返事待ちにする。
   * 聞くのは、下限から「いまから下限までの幅」ぶん深いところまでに境界があるリレー（下限の 2 倍の深さまで）。
   * 下限で止まっているリレーは必ず入る。ずっと深くまで取れているリレーには、下限が追いつくまで聞かない（取りすぎない）。
   * 応えなかったリレーにもまた聞く（下限からは外れているが、応えれば戻る）。応えるリレーが無ければ、応えなかったリレーの境界を下限の代わりにする
   */
  olderRequests(now: number): Map<string, OlderRequest> {
    const requests = new Map<string, OlderRequest>();
    const base = this.floor() ?? this.boundary(true);
    if (base === null) return requests;
    const reach = base - Math.max(now - base, 0);
    for (const [url, r] of this.relays) {
      if (!settled(r) || r.olderInFlight || r.oldest < reach) continue;
      r.catchUps = 0;
      requests.set(url, ask(r));
    }
    return requests;
  }

  /** 返事を待っている遡りの要求があるか（表示の「読み込み中」用） */
  loadingOlder(): boolean {
    for (const r of this.relays.values()) if (r.olderInFlight) return true;
    return false;
  }
}
