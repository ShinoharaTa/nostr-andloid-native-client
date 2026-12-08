import { expect, it } from "vitest";
import { matchesHashtag, normalizeTerms, splitHighlights } from "./highlightSegments";

it("normalizeTerms: 前後の空白を除いて小文字にし、空・空白だけの語と重複を捨てる", () => {
  expect(normalizeTerms(["Nostr", " ", "", "  WRC ", "nostr"])).toEqual(["nostr", "wrc"]);
  expect(normalizeTerms([])).toEqual([]);
});

it("splitHighlights: 当たった箇所を大文字小文字を区別せずに切り出す（元の文字のまま）", () => {
  expect(splitHighlights("Hello NOSTR world, nostr!", ["nostr"])).toEqual([
    { text: "Hello ", hit: false },
    { text: "NOSTR", hit: true },
    { text: " world, ", hit: false },
    { text: "nostr", hit: true },
    { text: "!", hit: false },
  ]);
});

it("splitHighlights: 当たりが無ければ全体を 1 つ、空文字列は空、語が無ければ当たり無し", () => {
  expect(splitHighlights("こんにちは", ["nostr"])).toEqual([{ text: "こんにちは", hit: false }]);
  expect(splitHighlights("", ["nostr"])).toEqual([]);
  expect(splitHighlights("nostr", [])).toEqual([{ text: "nostr", hit: false }]);
  expect(splitHighlights("nostr", [""])).toEqual([{ text: "nostr", hit: false }]);
});

it("splitHighlights: 重なる・隣り合う当たりは 1 つにまとめる", () => {
  expect(splitHighlights("abcdef", ["abc", "bcd"])).toEqual([
    { text: "abcd", hit: true },
    { text: "ef", hit: false },
  ]);
  expect(splitHighlights("abcdef", ["ab", "cd"])).toEqual([
    { text: "abcd", hit: true },
    { text: "ef", hit: false },
  ]);
  expect(splitHighlights("aaaa", ["aa"])).toEqual([{ text: "aaaa", hit: true }]);
});

it("splitHighlights: 日本語の部分一致", () => {
  expect(splitHighlights("今日のラリーは楽しかった", ["ラリー"])).toEqual([
    { text: "今日の", hit: false },
    { text: "ラリー", hit: true },
    { text: "は楽しかった", hit: false },
  ]);
});

/** 片割れのサロゲート（ペアの片方だけ） */
const LONE_SURROGATE = /[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/;

it("splitHighlights: 絵文字（サロゲートペア）を途中で切らない", () => {
  // 🍣 は 2 つのコード単位（上位・下位のサロゲート）。語の境目がペアの途中に来るときは、その絵文字ごと当たりに含める
  const text = "すし🍣うまい";
  expect(splitHighlights(text, ["\uD83C"])).toEqual([
    { text: "すし", hit: false },
    { text: "🍣", hit: true },
    { text: "うまい", hit: false },
  ]);
  // ペアの後ろ半分だけの語は当てない
  expect(splitHighlights(text, ["\uDF63"])).toEqual([{ text, hit: false }]);
  // 絵文字そのものと、絵文字をまたぐ語
  expect(splitHighlights(text, ["🍣"])).toEqual([
    { text: "すし", hit: false },
    { text: "🍣", hit: true },
    { text: "うまい", hit: false },
  ]);
  expect(splitHighlights(text, ["し🍣う"])).toEqual([
    { text: "す", hit: false },
    { text: "し🍣う", hit: true },
    { text: "まい", hit: false },
  ]);
  for (const segment of splitHighlights("😀a😀b😀", ["a", "b"])) {
    expect(segment.text, segment.text).not.toMatch(LONE_SURROGATE);
  }
});

it("matchesHashtag: 大文字小文字を区別せずタグの名前全体で比べる（# は付いていてもよい）", () => {
  expect(matchesHashtag("Nostr", ["nostr"])).toBe(true);
  expect(matchesHashtag("nostr", ["#NOSTR"])).toBe(true);
  expect(matchesHashtag("nostrich", ["nostr"])).toBe(false);
  expect(matchesHashtag("nostr", [])).toBe(false);
  expect(matchesHashtag("", [""])).toBe(false);
});
