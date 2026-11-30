import { create } from "zustand";

// ---- [#1058] シングルカラムのナビゲーションの置き場所（設定 > 表示。ネイティブ nostr-core Appearance.kt の SingleColumnNav #1057） ----

/**
 * auto = 幅に合わせる（既定。マウスのある端末・幅 600px 以上のタッチ端末は左のレール）
 * bottom = シングルカラムなら、いつも下のナビゲーションバー（ふつうのスマホのレイアウト）
 * マルチカラム（Expanded）には関係しない。
 */
export type SingleColumnNav = "auto" | "bottom";

/** 値は SingleColumnNav の文字列そのまま。NIP-78 の同期には入れない（画面ごとの設定。ネイティブも端末ローカル） */
export const SINGLE_COLUMN_NAV_KEY = "nostrism.display.singleColumnNav";

/** 既定（今までどおり幅に合わせる） */
export const DEFAULT_SINGLE_COLUMN_NAV: SingleColumnNav = "auto";

function readSingleColumnNav(): SingleColumnNav {
  try {
    const v = localStorage.getItem(SINGLE_COLUMN_NAV_KEY);
    if (v === "auto" || v === "bottom") return v;
  } catch {
    // 読めなければ既定へ
  }
  return DEFAULT_SINGLE_COLUMN_NAV;
}

/** useLayoutMode が購読する（設定が変わったらレイアウトを決め直す） */
export const singleColumnNavStore = create<{ nav: SingleColumnNav }>()(() => ({
  nav: readSingleColumnNav(),
}));

/** シングルカラムのナビゲーションの置き場所の設定値 */
export function useSingleColumnNav(): SingleColumnNav {
  return singleColumnNavStore((s) => s.nav);
}

/** 置き場所を変える（設定画面から） */
export function setSingleColumnNav(nav: SingleColumnNav): void {
  singleColumnNavStore.setState({ nav });
  try {
    localStorage.setItem(SINGLE_COLUMN_NAV_KEY, nav);
  } catch {
    // 保存できなくてもこのセッションでは効く
  }
}

/** テスト専用: 保存値を読み直す（localStorage は呼び元で用意・消す） */
export function reloadSingleColumnNavForTest(): void {
  singleColumnNavStore.setState({ nav: readSingleColumnNav() });
}
