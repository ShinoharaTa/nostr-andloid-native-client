import { use$ } from "applesauce-react/hooks/use-$";
import type { NostrEvent } from "nostr-tools/pure";
import { useCallback, useEffect, useMemo, useState } from "react";
import { INDEXER_RELAYS, LOADING_TIMEOUT_MS } from "../../lib/columnRequest";
import { type ColumnSpec, defaultFilter } from "../../lib/columns";
import { extractMedia } from "../../lib/media";
import { authorOutbox$ } from "../../nostr/outbox";
import { requestOnce, subscribeTo, useReadRelays } from "../../nostr/pool";
import { eventStore } from "../../nostr/store";
import { useColumnFeed } from "../deck/useColumnFeed";
import { STATUS_KIND } from "../status/statusModel";

/**
 * 開いている間に張る REQ の kind（プロフィール・リレーリスト・記事。#534）。
 * [#1066] 投稿（1/6/16）は別の REQ（useColumnFeed）。同じ REQ に入れると、何年も前の kind:0 などが
 * そのリレーの「いちばん古い投稿」に数えられ、取れた範囲（#955 の下限）が実際より深く見えて穴が出る
 */
export const PROFILE_REQ_KINDS = [0, 10002, 30023];
/** 投稿タブに出す kind（返信も含む） */
export const PROFILE_FEED_KINDS = [1, 6, 16];
export const PROFILE_REQ_LIMIT = 100;
/** [#821] 本人のステータス（NIP-38）の種類。general / music の各最新 1 件（addressable なので limit 2 で足りる） */
export const PROFILE_STATUS_TYPES = ["general", "music"];
/** 開いた時の kind:0 / 10002 の取り直しを待つ時間 */
export const PROFILE_OPEN_TIMEOUT_MS = 10_000;

const NO_EVENTS: NostrEvent[] = [];

/** メディアタブに出すか（kind:1 は画像あり、リポストは手元にある元投稿が画像ありの kind:1） */
export function hasProfileMedia(event: NostrEvent): boolean {
  if (event.kind === 1) return extractMedia(event).images.length > 0;
  if (event.kind === 6 || event.kind === 16) {
    const id = event.tags.find((t) => t[0] === "e")?.[1];
    if (!id) return false;
    const original = eventStore.getEvent(id);
    return original?.kind === 1 && extractMedia(original).images.length > 0;
  }
  return false;
}

/** [#1066] プロフィールの投稿を読むカラム（デッキには置かない。購読・遡り・取れた範囲の下限は useColumnFeed と同じ） */
export function profilePostsSpec(pubkey: string): ColumnSpec {
  return {
    id: `profile_overlay_${pubkey}`,
    title: "",
    subtitle: "profile",
    kind: "PROFILE",
    renderer: "FEED",
    filter: { ...defaultFilter(), kinds: PROFILE_FEED_KINDS, authors: [pubkey] },
    pinned: false,
    order: 0,
  };
}

/**
 * プロフィール画面の購読と投稿（ネイティブ ProfileScreen の subscribeColumn + loadProfile）。
 * 投稿（kind 1/6/16）はカラムと同じ仕組み（useColumnFeed）で、自分のリレーと本人の書き込みリレー（アウトボックス）へ張り、
 * 下端で遡る（#1066。リレーごとに自分の境界から聞き、取れた範囲の下限より古い投稿は出さない）。
 * 本人の kind 0/10002/30023 とステータス（kind:30315。#821）は別の REQ で同じ先へ張り、
 * 開いた時に kind:0 / 10002 をインデクサと nprofile のリレーヒントからも取り直す。閉じたら CLOSE。
 */
export function useProfileFeed(
  pubkey: string,
  relayHints: readonly string[],
): {
  /** 記事などの最初の EOSE（または 8 秒）まで true */
  loading: boolean;
  /** [#1066] 投稿の最初の EOSE（または 8 秒）まで true */
  postsLoading: boolean;
  /** [#1066] 過去の投稿を読んでいる最中 */
  loadingOlder: boolean;
  /** [#1066] 過去の投稿を取りに行く（一覧の下端） */
  loadOlder(): void;
  posts: NostrEvent[];
  media: NostrEvent[];
  articles: NostrEvent[];
  /** REQ を張り直す（#601 引っ張って更新） */
  refresh(): void;
} {
  const hintsKey = relayHints
    .filter((url) => url.startsWith("wss://"))
    .slice(0, 3)
    .join(",");
  const relays = useReadRelays();

  const [epoch, setEpoch] = useState(0);
  const [loading, setLoading] = useState(true);
  // biome-ignore lint/correctness/useExhaustiveDependencies: epoch は refresh() で張り直すためのキー
  useEffect(() => {
    const main = [
      { kinds: PROFILE_REQ_KINDS, authors: [pubkey], limit: PROFILE_REQ_LIMIT },
      {
        kinds: [STATUS_KIND],
        authors: [pubkey],
        "#d": PROFILE_STATUS_TYPES,
        limit: PROFILE_STATUS_TYPES.length,
      },
    ];
    const hints = hintsKey === "" ? [] : hintsKey.split(",");
    setLoading(true);
    const done = () => setLoading(false);
    const timer = setTimeout(done, LOADING_TIMEOUT_MS);
    const feed = subscribeTo(relays, main).subscribe(done);
    const outbox = authorOutbox$([pubkey], main).subscribe();
    const reload = requestOnce(
      [...new Set([...relays, ...INDEXER_RELAYS, ...hints])],
      [{ kinds: [0, 10002], authors: [pubkey], limit: 4 }],
      PROFILE_OPEN_TIMEOUT_MS,
    ).subscribe({ error: () => {} });
    return () => {
      clearTimeout(timer);
      feed.unsubscribe();
      outbox.unsubscribe();
      reload.unsubscribe();
    };
  }, [pubkey, hintsKey, relays, epoch]);

  const spec = useMemo(() => profilePostsSpec(pubkey), [pubkey]);
  const feed = useColumnFeed(spec, { mute: false });
  const refreshPosts = feed.refresh;
  const refresh = useCallback(() => {
    setEpoch((e) => e + 1);
    refreshPosts();
  }, [refreshPosts]);

  const posts = feed.events;
  const media = useMemo(() => posts.filter(hasProfileMedia), [posts]);
  // [#534] 本人の記事（kind:30023）。新しい順、同じ d タグは最新版だけ（eventStore.timeline の既定動作）
  const articles =
    use$(() => eventStore.timeline({ kinds: [30023], authors: [pubkey] }), [pubkey]) ?? NO_EVENTS;
  return {
    loading,
    postsLoading: feed.loading,
    loadingOlder: feed.loadingOlder,
    loadOlder: feed.loadOlder,
    posts,
    media,
    articles,
    refresh,
  };
}
