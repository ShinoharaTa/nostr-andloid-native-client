import { useEffect, useRef } from "react";

/** [#1066] メディアタブで、画像の行が増えないまま続けて遡る回数の上限 */
export const MEDIA_BACKFILL_MAX = 5;

/**
 * [#1066] メディアタブの遡り。メディアタブは投稿のうち画像のあるものだけを出すので、
 *  - 画像が 1 件も無いと一覧（Virtuoso）を描かず、下端に届いた合図（endReached）が来ない
 *  - 遡った 1 ページに画像が無いと行数が変わらず、Virtuoso は endReached を出し直さない
 * のどちらでも遡りが止まる。そこで、開いている間は「画像が 0 件」または「直前に遡ったのに画像が増えなかった
 * （投稿は増えた = まだ古い投稿がある）」ときに続けて遡る。画像が増えたら数え直し、続けて MEDIA_BACKFILL_MAX 回まで。
 * 遡っても投稿が増えなければ（もう古い投稿が無い）止める。
 */
export function useMediaBackfill({
  active,
  loading,
  loadingOlder,
  postCount,
  mediaCount,
  loadOlder,
}: {
  active: boolean;
  /** 最初の取得中（終わるまで待つ） */
  loading: boolean;
  loadingOlder: boolean;
  postCount: number;
  mediaCount: number;
  loadOlder(): void;
}): void {
  const state = useRef<{ page: { posts: number; media: number } | null; streak: number }>({
    page: null,
    streak: 0,
  });

  useEffect(() => {
    if (!active) state.current = { page: null, streak: 0 };
  }, [active]);

  useEffect(() => {
    const s = state.current;
    if (!active || loading) return;
    if (loadingOlder) {
      // 遡り始めた時点の件数を覚える（利用者が下端で遡ったときも同じ）
      if (s.page === null) s.page = { posts: postCount, media: mediaCount };
      return;
    }
    const page = s.page;
    s.page = null;
    if (page !== null) {
      // 画像が増えた = 行が増えたので、続きは Virtuoso の endReached に任せる
      if (mediaCount > page.media) {
        s.streak = 0;
        return;
      }
      // 遡っても何も来なかった = もう古い投稿が無い
      if (postCount === page.posts) return;
    } else if (mediaCount > 0) {
      return;
    }
    if (s.streak >= MEDIA_BACKFILL_MAX) return;
    s.streak++;
    loadOlder();
  }, [active, loading, loadingOlder, postCount, mediaCount, loadOlder]);
}
