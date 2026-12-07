import { finalizeEvent, generateSecretKey } from "nostr-tools/pure";
import { afterEach, expect, it, vi } from "vitest";
import { discardUnsent } from "../../nostr/publish";
import { useSession } from "../../signer/session";
import {
  clearDraft,
  clearThreadDraft,
  DRAFT_KEY,
  draftKey,
  dropOtherDrafts,
  loadDraft,
  loadThreadDraft,
  loadUsedHashtags,
  loadUsedHashtagsDetailed,
  pinnedHashtagsFrom,
  recentHashtagChips,
  recordHashtags,
  removeUsedHashtag,
  saveDraft,
  saveThreadDraft,
  startComposeDrafts,
  THREAD_DRAFT_KEY,
  tagSuggestions,
  threadDraftKey,
  USED_HASHTAGS_KEY,
  unsentToDraft,
} from "./storage";

vi.mock("../../nostr/publish", () => ({ discardUnsent: vi.fn() }));

const A = "a".repeat(64);
const B = "b".repeat(64);

afterEach(() => {
  localStorage.clear();
  useSession.setState({ status: "loading", method: null, pubkey: null });
});

it("下書き: 空白だけならキーを消す", () => {
  saveDraft(A, "abc");
  expect(loadDraft(A)).toBe("abc");
  expect(localStorage.getItem(draftKey(A))).toBe("abc");
  saveDraft(A, "  ");
  expect(localStorage.getItem(draftKey(A))).toBeNull();
});

it("連投の下書き: 保存・復元・消去。空なら保存でキーごと消す。壊れていれば null", () => {
  expect(loadThreadDraft(A)).toBeNull();
  saveThreadDraft(A, ["a", "b"], 1);
  expect(loadThreadDraft(A)).toEqual({ segs: ["a", "b"], edit: 1 });

  saveThreadDraft(A, [], 0);
  expect(localStorage.getItem(threadDraftKey(A))).toBeNull();
  expect(loadThreadDraft(A)).toBeNull();

  saveThreadDraft(A, ["a"], 1);
  clearThreadDraft(A);
  expect(loadThreadDraft(A)).toBeNull();

  localStorage.setItem(threadDraftKey(A), "{broken");
  expect(loadThreadDraft(A)).toBeNull();

  // edit は 0〜segs.length に丸める
  localStorage.setItem(threadDraftKey(A), JSON.stringify({ edit: 99, segs: ["a", "b"] }));
  expect(loadThreadDraft(A)).toEqual({ segs: ["a", "b"], edit: 2 });
});

it("[#1138] 下書きはアカウントごと: A の下書き・連投は B では読めない。消すのも自分の分だけ", () => {
  saveDraft(A, "Aの本文");
  saveThreadDraft(A, ["A1"], 1);
  expect(loadDraft(B)).toBe("");
  expect(loadThreadDraft(B)).toBeNull();

  saveDraft(B, "Bの本文");
  clearDraft(B);
  clearThreadDraft(B);
  expect(loadDraft(A)).toBe("Aの本文");
  expect(loadThreadDraft(A)).toEqual({ segs: ["A1"], edit: 1 });
});

it("[#1138] 未ログイン（me = null）では読まない・保存しない", () => {
  saveDraft(null, "x");
  saveThreadDraft(null, ["x"], 1);
  expect(localStorage.length).toBe(0);
  expect(loadDraft(null)).toBe("");
  expect(loadThreadDraft(null)).toBeNull();
});

it("[#1138] 公開鍵を入れる前の古いキーの下書きは読まない（誰のものか分からない）", () => {
  localStorage.setItem(DRAFT_KEY, "前のアカウントの本文");
  localStorage.setItem(THREAD_DRAFT_KEY, JSON.stringify({ edit: 1, segs: ["前の連投"] }));
  expect(loadDraft(A)).toBe("");
  expect(loadThreadDraft(A)).toBeNull();
});

it("[#1138] dropOtherDrafts: me 以外の下書きと古いキーを消す（null なら全部）。下書き以外のキーは触らない", () => {
  const fill = () => {
    saveDraft(A, "a");
    saveThreadDraft(A, ["a1"], 1);
    saveDraft(B, "b");
    saveThreadDraft(B, ["b1"], 1);
    localStorage.setItem(DRAFT_KEY, "old");
    localStorage.setItem(THREAD_DRAFT_KEY, "old");
    localStorage.setItem(USED_HASHTAGS_KEY, "[]");
  };
  fill();
  dropOtherDrafts(A);
  expect(Object.keys(localStorage).sort()).toEqual(
    [draftKey(A), threadDraftKey(A), USED_HASHTAGS_KEY].sort(),
  );

  fill();
  dropOtherDrafts(null);
  expect(Object.keys(localStorage)).toEqual([USED_HASHTAGS_KEY]);
});

it("[#1138] startComposeDrafts: ログアウト・切り替えで前のアカウントの下書きを消し、ログインでほかの消し残しを消す", () => {
  saveDraft(A, "a");
  saveDraft(B, "b");
  localStorage.setItem(DRAFT_KEY, "old");
  const stop = startComposeDrafts();
  // 起動直後（復元中）は何も消さない
  expect(loadDraft(A)).toBe("a");
  expect(localStorage.getItem(DRAFT_KEY)).toBe("old");

  // 復元に失敗して未ログインになっても消さない（同じアカウントでログインし直せば残っている）
  useSession.setState({ status: "out", method: null, pubkey: null });
  expect(loadDraft(A)).toBe("a");

  // A でログイン: A の分だけ残る（B の消し残しと古いキーは消える）
  useSession.setState({ status: "in", method: "nip07", pubkey: A });
  expect(loadDraft(A)).toBe("a");
  expect(loadDraft(B)).toBe("");
  expect(localStorage.getItem(DRAFT_KEY)).toBeNull();

  // B へ切り替え: A の分は消える
  saveThreadDraft(A, ["a1"], 1);
  useSession.setState({ status: "in", method: "nip07", pubkey: B });
  expect(loadDraft(A)).toBe("");
  expect(loadThreadDraft(A)).toBeNull();
  saveDraft(B, "b2");

  // ログアウト: 全部消える
  useSession.setState({ status: "out", method: null, pubkey: null });
  expect(loadDraft(B)).toBe("");

  // 止めた後は消さない
  stop();
  saveDraft(A, "a");
  useSession.setState({ status: "in", method: "nip07", pubkey: B });
  expect(loadDraft(A)).toBe("a");
});

it("[#1138] startComposeDrafts: 始めた時点でログイン済みなら、その場でほかのアカウントの分を消す", () => {
  saveDraft(A, "a");
  saveDraft(B, "b");
  useSession.setState({ status: "in", method: "nip07", pubkey: A });
  const stop = startComposeDrafts();
  expect(loadDraft(A)).toBe("a");
  expect(loadDraft(B)).toBe("");
  stop();
});

it("[#1138] 更新後の最初の起動: ログインが復元されたら、古いキーの下書きをそのアカウントに引き継ぐ", () => {
  localStorage.setItem(DRAFT_KEY, "更新前の書きかけ");
  localStorage.setItem(THREAD_DRAFT_KEY, JSON.stringify({ edit: 1, segs: ["更新前の連投"] }));
  useSession.setState({ status: "loading", method: null, pubkey: null });
  const stop = startComposeDrafts();
  useSession.setState({ status: "in", method: "nip07", pubkey: A });
  expect(loadDraft(A)).toBe("更新前の書きかけ");
  expect(loadThreadDraft(A)).toEqual({ segs: ["更新前の連投"], edit: 1 });
  // 古いキーは残さない（次に別のアカウントで入ったときに引き継がせない）
  expect(localStorage.getItem(DRAFT_KEY)).toBeNull();
  expect(localStorage.getItem(THREAD_DRAFT_KEY)).toBeNull();
  stop();
});

it("[#1138] 始めた時点でログイン済みでも、古いキーの下書きを引き継ぐ。すでに自分の下書きがあれば上書きしない", () => {
  localStorage.setItem(DRAFT_KEY, "更新前の書きかけ");
  useSession.setState({ status: "in", method: "nip07", pubkey: A });
  let stop = startComposeDrafts();
  expect(loadDraft(A)).toBe("更新前の書きかけ");
  stop();

  saveDraft(A, "新しい書きかけ");
  localStorage.setItem(DRAFT_KEY, "古いキーの残り");
  stop = startComposeDrafts();
  expect(loadDraft(A)).toBe("新しい書きかけ");
  expect(localStorage.getItem(DRAFT_KEY)).toBeNull();
  stop();
});

it("[#1138] 自分でログインしたとき（未ログイン → ログイン）は、古いキーの下書きを引き継がない", () => {
  localStorage.setItem(DRAFT_KEY, "誰のものか分からない書きかけ");
  useSession.setState({ status: "out", method: null, pubkey: null });
  const stop = startComposeDrafts();
  useSession.setState({ status: "in", method: "nip07", pubkey: B });
  expect(loadDraft(B)).toBe("");
  expect(localStorage.getItem(DRAFT_KEY)).toBeNull();
  stop();
});

it("使用履歴: 新しい順、500 件まで、壊れていれば空", () => {
  recordHashtags("#a #b", 1);
  recordHashtags("#a", 2);
  expect(loadUsedHashtags()).toEqual(["a", "b"]);

  recordHashtags(Array.from({ length: 501 }, (_, i) => `#t${i}`).join(" "), 3);
  expect(loadUsedHashtags()).toHaveLength(500);

  localStorage.setItem(USED_HASHTAGS_KEY, "{broken");
  expect(loadUsedHashtags()).toEqual([]);
});

it("使用履歴の詳細: 最終使用時刻つき（新しい順）。削除は端末ローカルで発行しない", () => {
  recordHashtags("#a #b", 1);
  recordHashtags("#a", 2);
  expect(loadUsedHashtagsDetailed()).toEqual([
    { tag: "a", lastUsed: 2 },
    { tag: "b", lastUsed: 1 },
  ]);

  removeUsedHashtag("a");
  expect(loadUsedHashtagsDetailed()).toEqual([{ tag: "b", lastUsed: 1 }]);
  expect(loadUsedHashtags()).toEqual(["b"]);
});

it("最近のタグはピン留めを除いて 8 件、候補は前方一致（断片そのものは除く）8 件", () => {
  const used = ["a1", "zap", "a2", "a3", "a4", "a5", "a6", "a7", "a8", "a9"];
  expect(recentHashtagChips(used, ["zap"])).toEqual(["a1", "a2", "a3", "a4", "a5", "a6", "a7", "a8"]);
  expect(tagSuggestions("a", ["ab", "a"], used)).toEqual(["ab", "a1", "a2", "a3", "a4", "a5", "a6", "a7"]);
  expect(tagSuggestions("zap", ["zap"], used)).toEqual([]);
});

it("pinnedHashtagsFrom: d=pinned の t を正規化して 15 件まで", () => {
  const key = generateSecretKey();
  const set = (d: string, tags: string[]) =>
    finalizeEvent(
      { kind: 30015, created_at: 1, tags: [["d", d], ...tags.map((t) => ["t", t])], content: "" },
      key,
    );
  expect(pinnedHashtagsFrom(set("other", ["zap"]))).toEqual([]);
  expect(pinnedHashtagsFrom(set("pinned", [" #Zap ", "zap", "a b", "日本"]))).toEqual(["zap", "日本"]);
  expect(
    pinnedHashtagsFrom(
      set(
        "pinned",
        Array.from({ length: 16 }, (_, i) => `t${i}`),
      ),
    ),
  ).toHaveLength(15);
  expect(pinnedHashtagsFrom(undefined)).toEqual([]);
});

it("unsentToDraft: ログイン中のアカウントの下書きの後ろに未送信の本文を足す", () => {
  const unsent = finalizeEvent({ kind: 1, created_at: 1, tags: [], content: "b" }, generateSecretKey());
  vi.mocked(discardUnsent).mockReturnValueOnce(unsent);
  useSession.setState({ status: "in", method: "nip07", pubkey: A });
  saveDraft(A, "a");
  saveDraft(B, "別のアカウント");
  expect(unsentToDraft(unsent.id)).toBe(true);
  expect(loadDraft(A)).toBe("a\n\nb");
  expect(loadDraft(B)).toBe("別のアカウント");

  vi.mocked(discardUnsent).mockReturnValueOnce(null);
  expect(unsentToDraft("missing")).toBe(false);
});
