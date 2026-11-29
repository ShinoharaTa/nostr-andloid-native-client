import { afterEach, expect, it } from "vitest";
import {
  cleanNickname,
  commitNicknames,
  editNicknameTags,
  NICKNAME_MAX,
  nicknameOf,
  nicknamesFromTags,
  resetNicknames,
} from "./nicknames";

const A = "a".repeat(64);
const B = "b".repeat(64);

afterEach(resetNicknames);

// ネイティブ（#1040 NicknameTest）と同じ例。食い違うと、端末ごとにニックネームが変わる
it("[#1041] 入力を整える: 空白をまとめ、前後を落とし、長さを切る。空なら付けない", () => {
  expect(cleanNickname("  やまだ\n さん  ")).toBe("やまだ さん");
  expect(cleanNickname("   ")).toBeNull();
  expect(cleanNickname(null)).toBeNull();
  expect(cleanNickname("あ".repeat(100))).toHaveLength(NICKNAME_MAX);
});

const TAGS = [
  ["p", A, "", "えー"],
  ["x", "知らないタグ"],
  ["p", B, "wss://relay.example", "びー"],
  ["p", "not-a-key", "", "だれか"],
  ["p", A],
];

it("[#1041] NIP-02 の p タグと同じ並びを読む。形の違うタグ・公開鍵でないものは読み飛ばす", () => {
  expect([...nicknamesFromTags(TAGS)]).toEqual([
    [A, "えー"],
    [B, "びー"],
  ]);
});

it("[#1041] 付け替え・消す: その人の p タグだけを差し替え、ほかのタグ（知らないタグ）は残す。変わらなければ null", () => {
  const renamed = editNicknameTags(TAGS, A, "あたらしい");
  expect(renamed && [...nicknamesFromTags(renamed)]).toEqual([
    [B, "びー"],
    [A, "あたらしい"],
  ]);
  expect(renamed).toContainEqual(["x", "知らないタグ"]);
  expect(renamed).toContainEqual(["p", B, "wss://relay.example", "びー"]);

  const removed = editNicknameTags(TAGS, A, null);
  expect(removed && [...nicknamesFromTags(removed)]).toEqual([[B, "びー"]]);
  expect(removed).toContainEqual(["x", "知らないタグ"]);

  expect(editNicknameTags(TAGS, A, "えー")).toBeNull();
  expect(editNicknameTags(TAGS, "c".repeat(64), "  ")).toBeNull();
});

it("[#1041] ストア: 版を確定すると名前が引ける。空に戻すと消える", () => {
  commitNicknames([["p", A, "", "えー"]], 10);
  expect(nicknameOf(A)).toBe("えー");
  expect(nicknameOf(B)).toBeUndefined();
  resetNicknames();
  expect(nicknameOf(A)).toBeUndefined();
});
