import type { NostrEvent } from "nostr-tools/pure";
import { unixNow } from "../../lib/time";
import type { FeedCategory } from "../../store/deck";
import { channelIdOf } from "../chat/chatMessage";
import {
  type EventLookup,
  type NotificationItem,
  type NotificationKind,
  notificationsFrom,
} from "../notifications/notificationModel";
import { reactsToProfile, yoRecipientOf } from "../yo/yoModel";

/**
 * フォロー中カラムの混在（ネイティブ EventRepository.kt buildFollowingFeedMixed と DeckScreen.kt の種別の絞り込みの写し）。
 * 投稿に「自分への反応」「自分がしたリアクション」「未読のある DM」の行を時刻順に混ぜる。
 */

/** 混ぜた 1 行。at = 並べる時刻（投稿 = created_at、通知 = 通知の created_at、自分のリアクション = その kind:7） */
export type FeedRow =
  | { type: "post"; id: string; at: number; event: NostrEvent }
  | { type: "notice"; id: string; at: number; item: NotificationItem }
  | { type: "myReaction"; id: string; at: number; reaction: NostrEvent };

export type MixInput = {
  /** フォロー中の投稿（リポストはリポストのイベント） */
  posts: readonly NostrEvent[];
  /** 自分宛て（#p = 自分）の通知のイベント。自分の発行は混ぜない */
  notifications: readonly NostrEvent[];
  /** 自分のリアクション（kind:7） */
  myReactions: readonly NostrEvent[];
  /** 未読のある DM 会話の行（dmNotices） */
  dms: readonly NotificationItem[];
  /** 自分のフォロー（null = 未取得。空として扱う） */
  follows: readonly string[] | null;
  me: string | null;
  /** 隠す種別（⋯ メニュー） */
  hidden: readonly FeedCategory[];
  /** [#1062] フォロー中に出さないパブリックチャット（チャンネルの id）。その発言（kind:42）は出さない */
  hiddenChats?: ReadonlySet<string>;
  /** 自分のリアクションの対象を取得できているか（取得できたものだけ混ぜる） */
  hasTarget: (reaction: NostrEvent) => boolean;
  /** [#1025] Yo の判定に使う時計（省けば今） */
  now?: number;
  /** [#1135] 手元のイベントを引く（自分宛てのリアクションの対象の作者を確かめる。省けば最後の p だけで決める） */
  targetOf?: EventLookup;
};

/** 通知の種別 → 隠す種別（ネイティブ DeckScreen.kt 511–521）。Zap は混ぜない（null） */
const CATEGORY_OF: Record<NotificationKind, FeedCategory | null> = {
  reaction: "REACTIONS",
  reply: "REPLIES",
  mention: "REPLIES",
  repost: "REPOSTS",
  dm: "DMS",
  zap: null,
  // [#1025] Yo は kind:7。「リアクション」と一緒に出し入れする
  yo: "REACTIONS",
};

/**
 * 混ぜる規則（ネイティブと同じ）:
 * - 自分宛ての通知のうちリアクションは常に。リポスト・返信・メンションは相手がフォロー外のときだけ
 *   （フォロー中なら本文側に流れて重複する）。Zap は混ぜない
 * - 自分がしたリアクションは常に（#337。対象を取得できたものだけ。[#1025] 自分が送った Yo は対象を待たない）
 * - パブリックチャットの発言（kind:42。#796）は投稿として時刻順に混ぜる（CHAT を隠したら出さない。
 *   [#1062] 「フォロー中に出さない」にしたチャットの発言も出さない）
 * - 未読のある DM 会話は 1 会話 1 行
 * - 隠した種別は除き、時刻の新しい順（同時刻は 投稿 → 通知・DM → 自分のリアクション の順）
 */
export function mixFollowingFeed(input: MixInput): FeedRow[] {
  const hidden = new Set(input.hidden);
  const follows = new Set(input.follows ?? []);
  // [#796] パブリックチャットの発言（kind:42）は投稿と同じ行で流し、⋯ の「パブリックチャットの発言」で隠せる
  // [#1062] 選んで隠したチャット（このブラウザだけの設定）の発言も出さない
  const hiddenChats = input.hiddenChats;
  const posts = hidden.has("CHAT")
    ? input.posts.filter((event) => event.kind !== 42)
    : hiddenChats && hiddenChats.size > 0
      ? input.posts.filter((event) => {
          if (event.kind !== 42) return true;
          const channelId = channelIdOf(event);
          return channelId === null || !hiddenChats.has(channelId);
        })
      : input.posts;
  const rows: FeedRow[] = posts.map((event) => ({
    type: "post",
    id: event.id,
    at: event.created_at,
    event,
  }));
  // 本文として出ている通知（フォローが未取得の間のリレー新着など）は重ねない
  const postIds = new Set(rows.map((row) => row.id));

  // [#1025] 自分の kind:7 を渡す（送った Yo から、Yo の行の「返しました」を決める）
  // [#1135] 通知カラムと同じ判定で、自分の投稿でないものへのリアクションは混ぜない
  const notices = [
    ...notificationsFrom(input.notifications, input.me, {
      myReactions: input.myReactions,
      now: input.now,
      targetOf: input.targetOf,
    }),
    ...input.dms,
  ];
  for (const item of notices) {
    const category = CATEGORY_OF[item.kind];
    if (category === null || hidden.has(category) || postIds.has(item.id)) continue;
    const onlyStrangers = item.kind === "repost" || item.kind === "reply" || item.kind === "mention";
    if (onlyStrangers && follows.has(item.actor)) continue;
    rows.push({ type: "notice", id: item.id, at: item.createdAt, item });
  }

  if (!hidden.has("MY_REACTIONS")) {
    const now = input.now ?? unixNow();
    for (const reaction of input.myReactions) {
      // [#1025] 自分が送った Yo は対象（相手の kind:0）を待たずに混ぜる（行は「〇〇 さんに Yo」）。
      // Yo でないプロフィールへのリアクションは、対象を投稿として出せないので混ぜない
      const isYo = yoRecipientOf(reaction, now) !== null;
      if (!isYo && (reactsToProfile(reaction.tags) || !input.hasTarget(reaction))) continue;
      rows.push({ type: "myReaction", id: reaction.id, at: reaction.created_at, reaction });
    }
  }

  // Array.prototype.sort は安定なので、同時刻は上の順のまま
  return rows.sort((a, b) => b.at - a.at);
}
