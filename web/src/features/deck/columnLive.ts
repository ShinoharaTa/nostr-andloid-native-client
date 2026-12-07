import { createContext, useContext } from "react";

/**
 * [#1114] デッキのカラムが購読を動かしてよいか。1 カラム表示（compact / rail）では、表示中のカラムとその両隣だけ true
 * （DeckScreen が決める）。離れたカラムは描画を残したまま（スクロール位置を保つ）購読だけ止め、近づいたら張り直す。
 * デッキの外（検索・プロフィールなど）は常に true
 */
export const ColumnLive = createContext(true);

export function useColumnLive(): boolean {
  return useContext(ColumnLive);
}
