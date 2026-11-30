import { create } from "zustand";

// ---- [#1045] 「ステータスを更新」をどこから開くか（設定 > 表示。ネイティブ nostr-core Appearance.kt の StatusButtonPlace #1044） ----

/**
 * button = 投稿ボタンの上のボタン（既定。1 カラムの表示は右下、デッキ表示は左のナビ）
 * menu = ボタンを出さず、自分のアイコンのメニューに項目を出す
 */
export type StatusButtonPlace = "button" | "menu";

/** 値は StatusButtonPlace の文字列そのまま。NIP-78 の同期には入れない（ネイティブも端末ローカル） */
export const STATUS_BUTTON_PLACE_KEY = "nostrism.display.statusButton";

/** 既定（今までどおりボタン） */
export const DEFAULT_STATUS_BUTTON_PLACE: StatusButtonPlace = "button";

function readStatusButtonPlace(): StatusButtonPlace {
  try {
    const v = localStorage.getItem(STATUS_BUTTON_PLACE_KEY);
    if (v === "button" || v === "menu") return v;
  } catch {
    // 読めなければ既定へ
  }
  return DEFAULT_STATUS_BUTTON_PLACE;
}

const useStatusButtonPlaceStore = create<{ place: StatusButtonPlace }>()(() => ({
  place: readStatusButtonPlace(),
}));

/** 「ステータスを更新」の置き場所の設定値 */
export function useStatusButtonPlace(): StatusButtonPlace {
  return useStatusButtonPlaceStore((s) => s.place);
}

/** 置き場所を変える（設定画面から） */
export function setStatusButtonPlace(place: StatusButtonPlace): void {
  useStatusButtonPlaceStore.setState({ place });
  try {
    localStorage.setItem(STATUS_BUTTON_PLACE_KEY, place);
  } catch {
    // 保存できなくてもこのセッションでは効く
  }
}

/** テスト専用: 保存値を読み直す（localStorage は呼び元で用意・消す） */
export function reloadStatusButtonPlaceForTest(): void {
  useStatusButtonPlaceStore.setState({ place: readStatusButtonPlace() });
}
