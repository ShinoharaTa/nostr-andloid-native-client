import type { Filter } from "applesauce-core/helpers/filter";
import { type EventPointer, getEventPointerFromETag } from "applesauce-core/helpers/pointers";
import { use$ } from "applesauce-react/hooks/use-$";
import type { NostrEvent } from "nostr-tools/pure";
import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { auditTime, combineLatest, filter, map, Subscription, startWith } from "rxjs";
import { useT } from "../../i18n";
import {
  type Ctx,
  followsFilterFor,
  isSearchColumn,
  LOADING_TIMEOUT_MS,
  mixViewsFor,
  OLDER_TIMEOUT_MS,
  outboxAuthorsFor,
  pagedFilterFor,
  type RequestPlan,
  requestFor,
  requestGroups,
  splitAuthors,
  viewFor,
} from "../../lib/columnRequest";
import { type ColumnSpec, encodeReqFilter } from "../../lib/columns";
import { unixNow } from "../../lib/time";
import { type OlderRequest, TimelineCoverage } from "../../lib/timelineCoverage";
import { authorOutbox$ } from "../../nostr/outbox";
import {
  type RelayProgress,
  requestFrom,
  requestOnce,
  subscribeProgress,
  subscribeTo,
  useReadRelays,
} from "../../nostr/pool";
import { eventStore } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { feedCatHiddenOf, isMutedRevealed, useDeck } from "../../store/deck";
import { useHiddenChats } from "../chat/hiddenChats";
import { muteVisibleFilter, useMuteMatcher } from "../mute/muteList";
import { useDmNotices } from "../notifications/useDmNotices";
import { reactsToProfile } from "../yo/yoModel";
import { type FeedRow, mixFollowingFeed } from "./followingMix";
import { useFollows } from "./useFollows";

/** following = フォロー + 自分、column = フォロー中以外のカラム */
export type FeedMode = "following" | "column";

export type ColumnFeed = {
  mode: FeedMode;
  /** 最初の EOSE（または 8 秒経過。フォロー中は kind:3 未受信の間も）まで true */
  loading: boolean;
  /** フォロー中・ステータスのカラムで REQ を出していない（フォロー 0 件・未ログイン）ときの空表示の文言 */
  emptyText?: string;
  /** 新しい順（ミュート対象は除く。カラムで「ミュートを表示」中なら除かない） */
  events: NostrEvent[];
  /**
   * フォロー中カラムの行（events に自分への反応・自分のリアクション・未読 DM を混ぜたもの。新しい順。
   * ミュート対象と ⋯ で隠した種別は除く）。フォロー中カラム以外・未ログインは null
   */
  rows: FeedRow[] | null;
  /** 過去読みの最中 */
  loadingOlder: boolean;
  /**
   * 続きを取りに行く。リレーごとに遡るカラム（#955 pagedFilterFor）は、下限の近くのリレーへそれぞれの境界から。
   * それ以外は、いま出ている最古より古いものを 1 回だけ（[#1136] 検索カラムは、このカラムの REQ で受けた最古から）
   */
  loadOlder(): void;
  /** REQ を張り直す */
  refresh(): void;
};

const NO_EVENTS: NostrEvent[] = [];
const NO_FILTERS: Filter[] = [];

/**
 * [#1114] 取得範囲を数える単位の名前（リレー × authors を分けた REQ の何番目か）。分けた REQ はそれぞれ limit 件ずつ返るので、
 * 境界も遡りも REQ ごとに持つ。分けていない（0 番目）ならリレーの URL のまま
 */
function sourceOf(relay: string, part: number): string {
  return part === 0 ? relay : `${relay}\n${part}`;
}

function partOf(source: string): { relay: string; part: number } {
  const at = source.indexOf("\n");
  return at === -1
    ? { relay: source, part: 0 }
    : { relay: source.slice(0, at), part: Number(source.slice(at + 1)) };
}

/** [#1092] 届いたリレーが増えたときの絞り直しをまとめる間隔（同じ投稿が複数のリレーから続けて届く） */
const SEEN_RECHECK_MS = 150;

const resolveEvent = (id: string) => eventStore.getEvent(id);

/** リアクションの対象（最後の e タグ。NIP-25）。読めなければ null */
function reactionTargetOf(reaction: NostrEvent): EventPointer | null {
  const tag = reaction.tags.findLast((t) => t[0] === "e");
  return tag ? getEventPointerFromETag(tag) : null;
}

const NO_IDS: ReadonlySet<string> = new Set();

/** [#1136] 検索カラムが、自分の REQ（plan）で受け取った最古の時刻（まだ何も受けていなければ null） */
type OwnReceived = { plan: RequestPlan; oldest: number | null };

/**
 * 1 カラムの購読と表示。カラムの REQ を張ったままにし（アンマウントで CLOSE）、EventStore から条件に合う投稿を読む。
 */
/**
 * @param options.paging false なら遡らないカラム（検索画面の結果など）。リレーごとの取得範囲を数えず、下限も掛けない
 *   （数えると、続きを取りに行かないのに下限より古い結果が隠れたままになる）
 * @param options.mute false ならミュート対象を除かない（[#1066] プロフィール画面。開いた人の投稿はそのまま見せる。ネイティブと同じ）
 * @param options.live [#1114] デッキのカラムが渡す。false の間は REQ を張らない（1 カラム表示で、表示中とその両隣以外のカラム）。
 *   取得範囲と手元の投稿は残し、true に戻ったら張り直す。渡したカラムは REQ ごとの受信記録を持ち越し、張り直しを since 差分にする
 */
export function useColumnFeed(
  spec: ColumnSpec,
  options: { paging?: boolean; mute?: boolean; live?: boolean } = {},
): ColumnFeed {
  const t = useT();
  const me = useSession((s) => s.pubkey);
  // フック呼び出しの順を変えないよう常に呼ぶ（フォロー中・ステータス以外は me を渡さず購読しない）
  // [#1037] フォロー中の人の投稿も出すカラム（「日本語」）もフォローを見る
  const follows = useFollows(
    spec.kind === "FOLLOWING" || spec.kind === "STATUS" || spec.filter.withFollows ? me : null,
  );
  const relays = useReadRelays();

  // フィルター・フォロー・read リレーの中身が変わったときだけ張り直す（同じ中身で配列が作り直されても据え置く）
  const filterKey = encodeReqFilter(spec.filter);
  const followKey = follows?.join(",");
  const paging = options.paging !== false;
  const live = options.live !== false;
  const resumable = options.live !== undefined;
  // biome-ignore lint/correctness/useExhaustiveDependencies: spec と follows は中身のキー（id・filterKey・followKey）で比べる
  const { plan, view, paged, pagedParts, followsReq, ownFloor } = useMemo(() => {
    const ctx: Ctx = { me, follows, relays };
    const plan = requestFor(spec, ctx);
    const paged = paging ? pagedFilterFor(spec, plan) : null;
    return {
      plan,
      view: viewFor(spec, ctx),
      paged,
      // [#1114] authors が多い（フォローが 500 人を超える）ときは、500 人ずつの別の REQ にして、それぞれ数える
      pagedParts: paged ? splitAuthors(paged) : NO_FILTERS,
      followsReq: followsFilterFor(spec, ctx),
      // [#1136] 検索カラムは、このカラムの REQ で受け取った最古の時刻を下限と遡りの起点にする（遡らない一覧は掛けない）
      ownFloor: paging && isSearchColumn(spec),
    };
  }, [spec.id, filterKey, me, followKey, relays, paging]);

  // 著者 1〜3 人のカラムは、その人たちの書き込みリレーへも張る（アウトボックス購読）
  const outboxKey = outboxAuthorsFor(spec)?.join(",") ?? "";

  // [#955] リレーごとの取得範囲と、画面に並べてよい下限（これより古い投稿は、どこかのリレーの分が抜けているかもしれない）。
  // REQ（plan）が変わったら数え直す。refresh() の張り直しでは引き継ぐ（遡って取った分は手元に残っている）
  const coverage = useRef<{ plan: RequestPlan; coverage: TimelineCoverage } | null>(null);
  const [floor, setFloor] = useState<number | null>(null);
  // [#1114] REQ ごと・リレーごとの最終受信。止めたカラム（options.live）を動かし直すときに since 差分で張り直すために持ち越す。
  // REQ の中身が変わった・refresh() したら捨てる（全量を取り直す）
  const resume = useRef<{ key: readonly unknown[]; received: Map<string, Map<string, number>> } | null>(null);
  // [#1136] 検索カラム（ownFloor）が、このカラムの REQ（検索リレーへの購読と、遡りの要求）で受け取った最古の時刻。
  // 表示は「ストアの kind:1 全部のうち語に当たるもの」なので、ほかの経路（別のカラム・スレッド・引用元の取得）で
  // 入った古い投稿も当たる。それを並べると、遡りがその投稿の時刻から始まり、間の検索結果を取りに行かない。
  // これより古い投稿は並べず（floor に入れる）、遡りはここを until にする。まだ何も受けていなければ null（下限なし）。
  // REQ（plan）が変わったら数え直す。refresh() の張り直しでは引き継ぐ
  const received = useRef<OwnReceived | null>(null);
  const noteReceived = useCallback((own: OwnReceived, createdAt: number) => {
    if (own.oldest !== null && own.oldest <= createdAt) return;
    own.oldest = createdAt;
    // REQ が変わって数え直した後に届いた前の REQ の返事で、下限を動かさない
    if (received.current === own) setFloor(createdAt);
  }, []);

  const [epoch, setEpoch] = useState(0);
  const [loading, setLoading] = useState(plan !== null && live);
  useEffect(() => {
    if (plan === null) {
      setLoading(false);
      setFloor(null);
      return;
    }
    if (coverage.current?.plan !== plan)
      coverage.current = { plan, coverage: new TimelineCoverage(paged?.limit ?? 0) };
    const counted = coverage.current.coverage;
    if (received.current?.plan !== plan) received.current = { plan, oldest: null };
    const own = ownFloor ? received.current : null;
    setFloor(own ? own.oldest : counted.floor());
    // [#1114] 離れているカラムは REQ を張らない（数えた取得範囲と手元の投稿はそのまま。近づいたら下で張り直す）
    if (!live) {
      setLoading(false);
      return;
    }
    const resumeKey = [plan, followsReq, outboxKey, epoch];
    if (resume.current === null || resume.current.key.some((v, i) => v !== resumeKey[i]))
      resume.current = { key: resumeKey, received: new Map() };
    const resumed = resume.current.received;
    /** この REQ の受信記録（持ち越すカラムだけ渡す。それ以外は今までどおり購読ごとに持つ） */
    const receivedOf = (req: string): [] | [Map<string, number>] => {
      if (!resumable) return [];
      let map = resumed.get(req);
      if (!map) {
        map = new Map();
        resumed.set(req, map);
      }
      return [map];
    };
    setLoading(true);
    const done = () => setLoading(false);
    const timer = setTimeout(done, LOADING_TIMEOUT_MS);
    const track = (progress: RelayProgress, part: number) => {
      const source = sourceOf(progress.from, part);
      // [#1115] OPEN = REQ を送った（張り直しも）。張り直しで穴ができたら、EOSE で境界を置き直す（TimelineCoverage.onOpen）
      if (progress.type === "OPEN") counted.onOpen(source);
      else if (progress.type === "EVENT") counted.onEvent(source, progress.createdAt, false);
      else counted.onEose(source, null);
      setFloor(counted.floor());
    };
    const subs = new Subscription();
    // 数える REQ（paged）と、それ以外（フォロー中に混ぜる通知・リアクション、遡り方を変えないカラム）を分けて張る
    const rest = plan.filters.filter((f) => f !== paged);
    pagedParts.forEach((part, i) => {
      subs.add(
        subscribeProgress(plan.relays, [part], ...receivedOf(`paged${i}`)).subscribe((progress) => {
          track(progress, i);
          if (progress.type === "EOSE") done();
        }),
      );
    });
    if (own !== null) {
      // [#1136] 検索カラムは、受け取った投稿の時刻も見る（[#1115] OPEN = REQ を送っただけ、では読み込みを終えない）
      if (rest.length > 0) {
        subs.add(
          subscribeProgress(plan.relays, rest, ...receivedOf("rest0")).subscribe((progress) => {
            if (progress.type === "EVENT") noteReceived(own, progress.createdAt);
            else if (progress.type === "EOSE") done();
          }),
        );
      }
    } else {
      // [#1114] authors の多いフィルタ（ステータス）は 500 人ずつの別の REQ にする
      requestGroups(rest).forEach((filters, i) => {
        subs.add(subscribeTo(plan.relays, filters, ...receivedOf(`rest${i}`)).subscribe(done));
      });
    }
    // [#1037] フォロー中の人の投稿は、指定リレーに無くても届くよう読むリレーへも張る（取得範囲には数えない）
    if (followsReq !== null) {
      splitAuthors(followsReq).forEach((part, i) => {
        subs.add(subscribeTo(relays, [part], ...receivedOf(`follows${i}`)).subscribe());
      });
    }
    if (outboxKey !== "") {
      subs.add(
        authorOutbox$(outboxKey.split(","), plan.filters, ...receivedOf("outbox")).subscribe((progress) => {
          if (paged !== null) track(progress, 0);
        }),
      );
    }
    return () => {
      clearTimeout(timer);
      subs.unsubscribe();
    };
  }, [
    plan,
    paged,
    pagedParts,
    epoch,
    outboxKey,
    followsReq,
    relays,
    live,
    resumable,
    ownFloor,
    noteReceived,
  ]);

  const events =
    use$(() => {
      const list$ = eventStore.timeline(view.filters);
      // [#1092] 届いたリレーで絞るカラムは、手元にある投稿が指定リレーからも届いたとき（update$）にも絞り直す。
      // timeline は投稿が増減したときしか流れない
      const source$ = view.bySeenRelay
        ? combineLatest([
            list$,
            eventStore.update$.pipe(
              filter((e) => e.kind === 1),
              auditTime(SEEN_RECHECK_MS),
              startWith(null),
            ),
          ]).pipe(map(([list]) => list))
        : list$;
      return source$.pipe(map((list) => (view.predicate ? list.filter(view.predicate) : list)));
    }, [view]) ?? NO_EVENTS;

  // ミュート（#465）。表示する一覧だけから除く（過去読みの起点は除く前の最古）
  const matcher = useMuteMatcher();
  const revealed = useDeck((s) => isMutedRevealed(s, spec.id)) || options.mute === false;
  const visible = useMemo(() => {
    const keep = revealed ? null : muteVisibleFilter(spec.kind, matcher, me, resolveEvent);
    const kept = keep ? events.filter(keep) : events;
    return floor === null ? kept : kept.filter((e) => e.created_at >= floor);
  }, [events, matcher, revealed, spec.kind, me, floor]);

  const mixed = useFollowingRows(spec, me, follows, visible, revealed);
  // 混ぜた通知なども、下限より古いものは出さない（投稿が抜けているかもしれない時間帯に並べない）。
  // DM の行は別の購読で来ていて見逃すと困るので、下限を掛けない
  const rows = useMemo(
    () =>
      mixed === null || floor === null
        ? mixed
        : mixed.filter((r) => r.at >= floor || (r.type === "notice" && r.item.kind === "dm")),
    [mixed, floor],
  );

  const [loadingOlder, setLoadingOlder] = useState(false);
  const older = useRef<{ oldest: number | null; pending: number; subs: Subscription }>({
    oldest: null,
    pending: 0,
    subs: new Subscription(),
  });
  useEffect(
    () => () => {
      older.current.subs.unsubscribe();
      // StrictMode の付け直し（マウント → アンマウント → マウント）で、閉じた入れ物に足さないよう作り直す
      older.current = { oldest: null, pending: 0, subs: new Subscription() };
    },
    [],
  );

  const loadOlder = useCallback(() => {
    const state = older.current;
    if (plan === null) return;
    const counted = coverage.current?.plan === plan ? coverage.current.coverage : null;
    const begin = () => {
      state.pending++;
      setLoadingOlder(true);
    };
    const finish = () => {
      state.pending--;
      if (state.pending === 0) setLoadingOlder(false);
    };
    /** until より古いものを全リレーへ 1 回だけ聞く（[#1114] authors の多いフィルタは 500 人ずつの別の REQ） */
    const askOnce = (filters: readonly Filter[], until: number, onEvent?: (event: NostrEvent) => void) => {
      for (const group of requestGroups(filters)) {
        begin();
        state.subs.add(
          requestOnce(
            plan.relays,
            group.map((f) => ({ ...f, until })),
            OLDER_TIMEOUT_MS,
          ).subscribe({ next: onEvent, complete: finish, error: finish }),
        );
      }
    };
    if (paged !== null) {
      // 購読を張る前（数え始める前）は聞かない
      if (counted === null) return;
      // [#955] 下限の近くのリレーにだけ、それぞれの境界を until にして 1 リレーずつ聞く
      // [#1114] authors を分けた REQ は、リレーごと・REQ ごとに境界を持つ（source = リレー × 何番目の REQ か）
      const floorBefore = counted.floor();
      const ask = (source: string, request: OlderRequest) => {
        const { relay, part } = partOf(source);
        const filter = pagedParts[part] ?? paged;
        begin();
        const sub = requestFrom(relay, [{ ...filter, until: request.until }], OLDER_TIMEOUT_MS).subscribe({
          next: (reply) => {
            let next: OlderRequest | null = null;
            if (typeof reply === "number") counted.onEvent(source, reply, true);
            else if (reply === "EOSE") next = counted.onEose(source, request.seq);
            else counted.onOlderTimeout(source, request.seq);
            // 張り直しで数え直した後に届いた古い返事で、下限を戻さない
            if (coverage.current?.coverage !== counted) return;
            setFloor(counted.floor());
            // [#962] まだ下限より浅ければ、そのリレーにだけ続けて聞く（TimelineCoverage.onEose。CATCH_UP_LIMIT 回まで）
            if (next !== null) ask(source, next);
          },
          complete: finish,
          error: finish,
        });
        state.subs.add(sub);
      };
      for (const [source, request] of counted.olderRequests(unixNow())) ask(source, request);
      // 混ぜる通知・リアクションは、これまでどおり下限から全リレーへ（数えない。下限が変わったときだけ）
      const rest = plan.filters.filter((f) => f !== paged);
      if (rest.length === 0 || floorBefore === null || floorBefore === state.oldest) return;
      state.oldest = floorBefore;
      askOnce(rest, floorBefore);
      return;
    }
    // [#1136] 検索カラムの起点は、このカラムの REQ で受け取った最古の時刻（いま出ている最古ではない。ほかの経路で
    // 入った古い投稿を起点にすると、間を取りに行かない）。まだ何も受けていなければ聞かない
    const own = ownFloor && received.current?.plan === plan ? received.current : null;
    const oldest = ownFloor ? (own?.oldest ?? undefined) : events.at(-1)?.created_at;
    if (oldest === undefined || oldest === state.oldest || state.pending > 0) return;
    state.oldest = oldest;
    // 遡りで受け取った分だけ下限を下げる（検索カラム）
    askOnce(plan.filters, oldest, own !== null ? (event) => noteReceived(own, event.created_at) : undefined);
  }, [events, plan, paged, pagedParts, ownFloor, noteReceived]);

  const refresh = useCallback(() => setEpoch((e) => e + 1), []);

  const mode: FeedMode = spec.kind !== "FOLLOWING" ? "column" : "following";
  // フォロー中・ステータスのカラムで REQ を出していない（未ログインでフォローも無い）ときだけ空表示の文言を出す
  // （#583。ネイティブ feed_empty。ステータスはログインを促す #767）
  const emptyText =
    plan === null && spec.kind === "FOLLOWING"
      ? t("feed_empty")
      : plan === null && spec.kind === "STATUS"
        ? t("web_status_login_needed")
        : undefined;
  return { mode, loading, emptyText, events: visible, rows, loadingOlder, loadOlder, refresh };
}

/**
 * フォロー中カラムに混ぜる行（REQ は requestFor が投稿と一緒に張る）。ミュートは種別ごとに既存の判定
 * （通知 = 相手、自分のリアクション = 対象、DM = 相手）で除き、revealed なら除かない。
 */
function useFollowingRows(
  spec: ColumnSpec,
  me: string | null,
  follows: readonly string[] | null,
  posts: NostrEvent[],
  revealed: boolean,
): FeedRow[] | null {
  const views = useMemo(() => mixViewsFor(spec.kind, me), [spec.kind, me]);
  const notifications =
    use$(() => {
      if (!views) return undefined;
      const { filters, predicate } = views.notifications;
      return eventStore.timeline(filters).pipe(map((list) => (predicate ? list.filter(predicate) : list)));
    }, [views]) ?? NO_EVENTS;
  const myReactions =
    use$(() => (views ? eventStore.timeline(views.myReactions.filters) : undefined), [views]) ?? NO_EVENTS;

  // 自分のリアクションの対象。ストアに無いものは eventLoader が取りに行き（ネイティブ requestEvent）、届いたら混ぜる
  const targets = useMemo(() => {
    const byId = new Map<string, EventPointer>();
    for (const reaction of myReactions) {
      // [#1025] プロフィール（kind:0）へのリアクション（Yo など）の対象は取りに行かない（投稿として出さない）
      if (reactsToProfile(reaction.tags)) continue;
      const pointer = reactionTargetOf(reaction);
      if (pointer && !byId.has(pointer.id)) byId.set(pointer.id, pointer);
    }
    return [...byId.values()];
  }, [myReactions]);
  const resolved =
    use$(
      () =>
        targets.length === 0
          ? undefined
          : combineLatest(targets.map((p) => eventStore.event(p).pipe(startWith(undefined)))).pipe(
              map((list) => new Set(list.flatMap((e) => (e ? [e.id] : [])))),
            ),
      [targets],
    ) ?? NO_IDS;

  const matcher = useMuteMatcher();
  const dms = useDmNotices(views !== null, revealed);
  const hidden = useDeck((s) => feedCatHiddenOf(s, spec.id));
  // [#1062] フォロー中に出さないパブリックチャット（このブラウザだけの設定）
  const hiddenChatList = useHiddenChats();
  const hiddenChats = useMemo(() => new Set(hiddenChatList.map((c) => c.id)), [hiddenChatList]);

  return useMemo(() => {
    if (!views) return null;
    const keepNotice = revealed ? null : muteVisibleFilter("NOTIFICATIONS", matcher, me, resolveEvent);
    const keepReaction = revealed ? null : muteVisibleFilter("FAVS", matcher, me, resolveEvent);
    return mixFollowingFeed({
      posts,
      notifications: keepNotice ? notifications.filter(keepNotice) : notifications,
      myReactions: keepReaction ? myReactions.filter(keepReaction) : myReactions,
      dms,
      follows,
      me,
      hidden,
      hiddenChats,
      hasTarget: (reaction) => {
        const pointer = reactionTargetOf(reaction);
        return pointer !== null && resolved.has(pointer.id);
      },
      // [#1135] 自分宛てのリアクションの対象が手元にあれば、その作者が自分かを確かめる（通知カラムと同じ）
      targetOf: resolveEvent,
    });
  }, [
    views,
    posts,
    notifications,
    myReactions,
    resolved,
    dms,
    follows,
    me,
    hidden,
    hiddenChats,
    matcher,
    revealed,
  ]);
}
