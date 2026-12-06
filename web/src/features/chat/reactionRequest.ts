import type { Filter } from "applesauce-core/helpers/filter";
import { unixNow } from "../../lib/time";
import { REACTION_LIMIT, REACTION_TARGET_MAX } from "./chatMessage";

/**
 * [#1113] ルームの表示中の発言へのリアクション（kind:7）を聞く REQ の決め方と、張り直しのまとめ方。
 *
 * 以前は、表示中の発言の id の並びが変わるたびに `kinds:[7], #e:[最大 300 id], limit:500` を CLOSE して REQ し直していた
 * （発言が 1 件届くたびに、全部の id のリアクションを取り直す。ルームを開いた直後は、最初の 200 件が 1 件ずつ届くあいだ、
 * その回数だけ張り直す）。
 * - 張り直しは REACTION_RESUBSCRIBE_DELAY_MS ごとに 1 回へまとめる
 * - 聞いてから REACTION_SETTLE_SEC 過ぎた id には since を付けて差分だけを取り、新しく加わった id（と聞いたばかりの id）は全件を取る
 *   （ネイティブ ZapReceiptRequest.kt と同じ考え方。あちらは Zap の受け取り）
 */

/** 張り直しをまとめる時間。この間に届いた発言の分は、1 回の REQ で聞く */
export const REACTION_RESUBSCRIBE_DELAY_MS = 1_500;

/**
 * 差分の since に取る余裕（秒）。リアクションの created_at は付けた人の端末の時刻で、リレーに届くのが遅れることも、
 * 時計がずれていることもある。前に聞いた時刻ちょうどから聞くと、その間の分を落とす
 */
export const REACTION_SINCE_MARGIN_SEC = 600;

/**
 * 全件で聞いてから、差分（since 付き）に切り替えるまでの時間（秒）。聞いた直後は、まだ応答していないリレー
 * （あとからつないだチャンネルのリレーなど）がある。そこで since を付けて張り直すと、そのリレーにある古いリアクションを
 * 取れなくなる。この時間が過ぎるまでは、張り直しても全件のまま聞く
 */
export const REACTION_SETTLE_SEC = 10;

/** 直前に聞いた内容: 聞いた id → 最初に全件で聞いた時刻（秒）と、直前に聞いた時刻（秒） */
export type ReactionAsked = { asked: ReadonlyMap<string, number>; at: number };

/** 聞くフィルタと、覚えておく内容 */
export type ReactionPlan = { filters: Filter[]; state: ReactionAsked };

/**
 * targetIds（表示中の発言。先頭から REACTION_TARGET_MAX 件を使う）へのリアクションを聞くフィルタ。
 * prev は同じ購読先で直前に聞いた内容（初めてなら null）。新しく加わった id が無ければ null
 * （開いている購読がそのまま受け取るので、聞き直さない）
 */
export function planReactionRequest(
  prev: ReactionAsked | null,
  targetIds: readonly string[],
  now: number,
): ReactionPlan | null {
  const ids = [...new Set(targetIds.slice(0, REACTION_TARGET_MAX))];
  if (ids.length === 0) return null;
  if (prev === null) {
    return {
      filters: [{ kinds: [7], "#e": ids, limit: REACTION_LIMIT }],
      state: { asked: new Map(ids.map((id) => [id, now])), at: now },
    };
  }
  if (!ids.some((id) => !prev.asked.has(id))) return null;
  // 前に聞いて、応答を待つ時間も過ぎた id: 前に聞いたあとの分だけ（それより前は前回までに受け取っている）
  const settled = (id: string) => {
    const first = prev.asked.get(id);
    return first !== undefined && now - first >= REACTION_SETTLE_SEC;
  };
  const known = ids.filter(settled);
  // 新しく加わった id と、聞いたばかりの id: 全件
  const full = ids.filter((id) => !settled(id));
  const filters: Filter[] = [];
  if (known.length > 0) {
    filters.push({ kinds: [7], "#e": known, since: Math.max(0, prev.at - REACTION_SINCE_MARGIN_SEC) });
  }
  filters.push({ kinds: [7], "#e": full, limit: REACTION_LIMIT });
  const state: ReactionAsked = { asked: new Map(ids.map((id) => [id, prev.asked.get(id) ?? now])), at: now };
  return { filters, state };
}

/** 張ったままの購読（unsubscribe で CLOSE） */
type OpenRequest = { unsubscribe(): void };

export type ReactionSubscriber = {
  /** 表示中の発言の id（新しい順）が変わったら呼ぶ */
  update(targetIds: readonly string[]): void;
  /** 購読をやめる（待っている張り直しも止める） */
  stop(): void;
};

/**
 * リアクションの購読を 1 本持ち、id が変わったら張り直す。open = フィルタで REQ を張る（購読先は呼び出し側が決める）。
 * - 初めて（購読がまだ無い）は、その場で張る（開いた時点で手元にある発言のリアクションをすぐ出す）
 * - その後の変化は REACTION_RESUBSCRIBE_DELAY_MS 待ってから、その時点の id でまとめて 1 回だけ張り直す。
 *   待ち時間は最初の変化から数える（変化のたびに延ばすと、発言が続くルームではいつまでも張り直せない）
 * - 張り直しは、新しい REQ を張ってから前の REQ を CLOSE する（すき間を作らない）
 * - id が無くなったら（発言 0 件）購読を閉じて、聞いた内容も忘れる
 */
export function createReactionSubscriber(
  open: (filters: Filter[]) => OpenRequest,
  now: () => number = unixNow,
): ReactionSubscriber {
  let asked: ReactionAsked | null = null;
  let request: OpenRequest | null = null;
  let latest: readonly string[] = [];
  let timer: ReturnType<typeof setTimeout> | null = null;

  const close = () => {
    if (timer !== null) clearTimeout(timer);
    timer = null;
    request?.unsubscribe();
    request = null;
    asked = null;
  };

  const apply = () => {
    const plan = planReactionRequest(asked, latest, now());
    if (plan === null) return;
    const previous = request;
    request = open(plan.filters);
    previous?.unsubscribe();
    asked = plan.state;
  };

  return {
    update(targetIds) {
      latest = targetIds;
      if (targetIds.length === 0) {
        close();
        return;
      }
      if (request === null) {
        apply();
        return;
      }
      if (timer !== null) return;
      timer = setTimeout(() => {
        timer = null;
        apply();
      }, REACTION_RESUBSCRIBE_DELAY_MS);
    },
    stop: close,
  };
}
