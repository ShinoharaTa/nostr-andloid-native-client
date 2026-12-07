import { afterEach, beforeEach, expect, it } from "vitest";
import { useSession } from "../../signer/session";
import {
  loadSearchHistory,
  SEARCH_HISTORY_KEY,
  SEARCH_HISTORY_OWNER_KEY,
  startSearchHistory,
  useSearchHistory,
} from "./searchHistory";

const A = "a".repeat(64);
const B = "b".repeat(64);

beforeEach(() => {
  localStorage.clear();
  useSearchHistory.setState({ history: [] });
});

afterEach(() => {
  useSession.setState({ status: "loading", method: null, pubkey: null });
});

function saved(): unknown {
  return JSON.parse(localStorage.getItem(SEARCH_HISTORY_KEY) ?? "null");
}

it("新しい順・重複なしで足し、保存する", () => {
  const { add } = useSearchHistory.getState();
  add("a");
  add("b");
  add("a");
  expect(useSearchHistory.getState().history).toEqual(["a", "b"]);
  expect(saved()).toEqual(["a", "b"]);
});

it("31 件足すと古いものから落として 30 件", () => {
  for (let i = 0; i < 31; i++) useSearchHistory.getState().add(`q${i}`);
  const { history } = useSearchHistory.getState();
  expect(history).toHaveLength(30);
  expect(history[0]).toBe("q30");
  expect(history.at(-1)).toBe("q1");
});

it("空白だけは足さず、前後の空白は落とす", () => {
  useSearchHistory.getState().add("   ");
  expect(useSearchHistory.getState().history).toEqual([]);
  useSearchHistory.getState().add("  rally #wrc ");
  expect(useSearchHistory.getState().history).toEqual(["rally #wrc"]);
});

it("remove は 1 件、clear は全部消す", () => {
  const s = useSearchHistory.getState();
  s.add("a");
  s.add("b");
  s.remove("a");
  expect(useSearchHistory.getState().history).toEqual(["b"]);
  expect(saved()).toEqual(["b"]);
  s.clear();
  expect(useSearchHistory.getState().history).toEqual([]);
  expect(localStorage.getItem(SEARCH_HISTORY_KEY)).toBeNull();
});

it("読み込み: 壊れた値・配列でない値は空、文字列だけを trim して重複と空を除く", () => {
  localStorage.setItem(SEARCH_HISTORY_KEY, "{broken");
  expect(loadSearchHistory()).toEqual([]);
  localStorage.setItem(SEARCH_HISTORY_KEY, JSON.stringify({ a: 1 }));
  expect(loadSearchHistory()).toEqual([]);
  localStorage.setItem(SEARCH_HISTORY_KEY, JSON.stringify([" a ", 1, "", "b", "a", null]));
  expect(loadSearchHistory()).toEqual(["a", "b"]);
  localStorage.removeItem(SEARCH_HISTORY_KEY);
  expect(loadSearchHistory()).toEqual([]);
});

it("ログアウト・切り替えで前のアカウントの履歴を消す。復元の失敗・同じアカウントでの入り直しでは消さない", () => {
  // 前回の起動で A が検索した
  localStorage.setItem(SEARCH_HISTORY_KEY, JSON.stringify(["a の検索"]));
  localStorage.setItem(SEARCH_HISTORY_OWNER_KEY, A);
  useSearchHistory.setState({ history: loadSearchHistory() });
  useSession.setState({ status: "loading", method: null, pubkey: null });
  const stop = startSearchHistory();

  // 起動時の復元に失敗して未ログインになっても消さない。同じアカウントでログインし直せば残っている
  useSession.setState({ status: "out", method: null, pubkey: null });
  expect(useSearchHistory.getState().history).toEqual(["a の検索"]);
  useSession.setState({ status: "in", method: "nip07", pubkey: A });
  expect(useSearchHistory.getState().history).toEqual(["a の検索"]);

  // 切り替え: 前のアカウントの履歴は出さず、端末にも残さない
  useSession.setState({ status: "in", method: "nip07", pubkey: B });
  expect(useSearchHistory.getState().history).toEqual([]);
  expect(localStorage.getItem(SEARCH_HISTORY_KEY)).toBeNull();
  useSearchHistory.getState().add("b の検索");

  // ログアウト: 消える
  useSession.setState({ status: "out", method: null, pubkey: null });
  expect(useSearchHistory.getState().history).toEqual([]);
  expect(localStorage.getItem(SEARCH_HISTORY_KEY)).toBeNull();
  stop();
});

it("復元の失敗のあと別のアカウントでログインしたら、前のアカウントの履歴を消す", () => {
  localStorage.setItem(SEARCH_HISTORY_KEY, JSON.stringify(["a の検索"]));
  localStorage.setItem(SEARCH_HISTORY_OWNER_KEY, A);
  useSearchHistory.setState({ history: loadSearchHistory() });
  useSession.setState({ status: "loading", method: null, pubkey: null });
  const stop = startSearchHistory();
  useSession.setState({ status: "out", method: null, pubkey: null });
  expect(useSearchHistory.getState().history).toEqual(["a の検索"]);

  useSession.setState({ status: "in", method: "nip07", pubkey: B });
  expect(useSearchHistory.getState().history).toEqual([]);
  expect(localStorage.getItem(SEARCH_HISTORY_KEY)).toBeNull();
  stop();
});

it("持ち主を控える前の履歴は、起動時の復元でログインしたときだけ引き継ぐ（自分でログインしたときは消す）", () => {
  localStorage.setItem(SEARCH_HISTORY_KEY, JSON.stringify(["前からの検索"]));
  useSearchHistory.setState({ history: loadSearchHistory() });
  useSession.setState({ status: "loading", method: null, pubkey: null });
  let stop = startSearchHistory();
  useSession.setState({ status: "in", method: "nip07", pubkey: A });
  expect(useSearchHistory.getState().history).toEqual(["前からの検索"]);
  expect(localStorage.getItem(SEARCH_HISTORY_OWNER_KEY)).toBe(A);
  stop();

  localStorage.clear();
  localStorage.setItem(SEARCH_HISTORY_KEY, JSON.stringify(["誰のものか分からない検索"]));
  useSearchHistory.setState({ history: loadSearchHistory() });
  useSession.setState({ status: "out", method: null, pubkey: null });
  stop = startSearchHistory();
  useSession.setState({ status: "in", method: "nip07", pubkey: B });
  expect(useSearchHistory.getState().history).toEqual([]);
  stop();
});
