import { create } from "zustand";
import { useSession } from "../../signer/session";

/** 検索履歴（文字列配列の JSON、新しい順）。ネイティブの KV search_history に当たる */
export const SEARCH_HISTORY_KEY = "nostrism.search.history";
export const SEARCH_HISTORY_MAX = 30;

/** 保存済みの検索履歴。無い・壊れている・配列でなければ空。文字列だけを trim して空と重複を除き、先頭 30 件 */
export function loadSearchHistory(): string[] {
  let value: unknown;
  try {
    value = JSON.parse(localStorage.getItem(SEARCH_HISTORY_KEY) ?? "[]");
  } catch {
    return [];
  }
  if (!Array.isArray(value)) return [];
  const terms = value
    .filter((v): v is string => typeof v === "string")
    .map((v) => v.trim())
    .filter((v) => v !== "");
  return [...new Set(terms)].slice(0, SEARCH_HISTORY_MAX);
}

/** null = 消す（クリア） */
function save(history: string[] | null) {
  try {
    if (history === null) localStorage.removeItem(SEARCH_HISTORY_KEY);
    else localStorage.setItem(SEARCH_HISTORY_KEY, JSON.stringify(history));
  } catch {
    // 保存できない環境（容量超過・プライベートモード等）はメモリ上の状態だけで続ける
  }
}

export type SearchHistoryState = {
  /** 新しい順・重複なし・最大 30 件 */
  history: string[];
  /** 先頭に足す（同じ語は先頭へ移す）。空白だけなら何もしない */
  add(term: string): void;
  remove(term: string): void;
  clear(): void;
};

export const useSearchHistory = create<SearchHistoryState>()((set, get) => {
  const commit = (history: string[]) => {
    set({ history });
    save(history);
  };
  return {
    history: loadSearchHistory(),
    add(term) {
      const t = term.trim();
      if (t === "") return;
      commit([t, ...get().history.filter((x) => x !== t)].slice(0, SEARCH_HISTORY_MAX));
    },
    remove(term) {
      commit(get().history.filter((x) => x !== term));
    },
    clear() {
      set({ history: [] });
      save(null);
    },
  };
});

/**
 * 検索履歴の持ち主（ログイン中のアカウントの公開鍵）。履歴は端末に 1 つなので、誰の履歴かをここで控え、
 * 別のアカウントに前のアカウントの履歴を出さない
 */
export const SEARCH_HISTORY_OWNER_KEY = "nostrism.search.history.owner";

function readOwner(): string | null {
  try {
    return localStorage.getItem(SEARCH_HISTORY_OWNER_KEY);
  } catch {
    return null;
  }
}

function writeOwner(me: string | null): void {
  try {
    if (me === null) localStorage.removeItem(SEARCH_HISTORY_OWNER_KEY);
    else localStorage.setItem(SEARCH_HISTORY_OWNER_KEY, me);
  } catch {
    // 保存できない環境は何もしない
  }
}

/**
 * 履歴を me のものにする。持ち主が me なら残す。持ち主の記録が無い履歴（持ち主を控える前のもの）は、
 * adoptUnowned のときだけ引き継ぎ、それ以外は消す。持ち主が別のアカウントなら消す
 */
function claimSearchHistory(me: string, adoptUnowned: boolean): void {
  const owner = readOwner();
  if (owner === me) return;
  if (owner !== null || !adoptUnowned) useSearchHistory.getState().clear();
  writeOwner(me);
}

/**
 * 検索履歴をログイン中のアカウントの分だけにする（下書きの startComposeDrafts と同じ方針）。ログアウトでは消し、
 * アカウントの切り替え・別のアカウントでのログインでは前のアカウントの履歴を消す。同じアカウントでログインし直したとき・
 * 起動時の復元では消さない。起動時の復元に失敗して未ログインになったときも消さない（拡張機能がまだ読めなかっただけ、
 * ということがある）。持ち主を控える前の履歴は、起動時の復元でログインしたときだけ、そのアカウントのものとして引き継ぐ。
 * 戻り値は止める関数
 */
export function startSearchHistory(): () => void {
  const signedIn = (s: { status: string; pubkey: string | null }) => (s.status === "in" ? s.pubkey : null);
  const now = signedIn(useSession.getState());
  if (now !== null) claimSearchHistory(now, true);
  return useSession.subscribe((state, prev) => {
    const me = signedIn(state);
    const before = signedIn(prev);
    if (me === before) return;
    if (me === null) {
      // ログアウト（ログイン中から抜けた）
      useSearchHistory.getState().clear();
      writeOwner(null);
      return;
    }
    claimSearchHistory(me, prev.status === "loading");
  });
}
