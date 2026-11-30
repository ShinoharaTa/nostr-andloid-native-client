import { expect, it } from "vitest";
import { DEFAULT_EMOJIS, fillerEmojis, topEmojiCounts } from "./topEmojis";

/** 1 行に perRow 個並んだときの各セルの上端（行の高さ 44） */
function tops(count: number, perRow: number): number[] {
  return Array.from({ length: count }, (_, i) => Math.floor(i / perRow) * 44);
}

it("「最近」は 3 行まで。2 行以上あれば定番は出さない", () => {
  expect(topEmojiCounts(tops(64 + 24, 7), 64)).toEqual({ recent: 21, fillers: 0 });
  expect(topEmojiCounts(tops(8 + 24, 7), 8)).toEqual({ recent: 8, fillers: 0 });
});

it("「最近」が 1 行に満たなければ、1 行目の残りを定番で埋める", () => {
  expect(topEmojiCounts(tops(3 + 24, 7), 3)).toEqual({ recent: 3, fillers: 4 });
  // 使った絵文字が無い: 定番だけで 1 行
  expect(topEmojiCounts(tops(24, 7), 0)).toEqual({ recent: 0, fillers: 7 });
  // ちょうど 1 行なら埋めない
  expect(topEmojiCounts(tops(7 + 24, 7), 7)).toEqual({ recent: 7, fillers: 0 });
  expect(topEmojiCounts([], 0)).toEqual({ recent: 0, fillers: 0 });
});

it("横長の絵文字で早く折り返したら、その位置で数える", () => {
  // 「最近」3 個のうち 1 個が横長で、1 行目には定番が 2 個しか入らなかった
  expect(topEmojiCounts([0, 0, 0, 0, 0, 44, 44], 3)).toEqual({ recent: 3, fillers: 2 });
});

it("定番は、もう「最近」に出ているものを除く。同じ絵文字を 2 回入れていない", () => {
  expect(fillerEmojis([{ content: "❤️" }, { content: ":neko:" }])).toEqual(
    DEFAULT_EMOJIS.filter((c) => c !== "❤️"),
  );
  expect(new Set(DEFAULT_EMOJIS).size).toBe(DEFAULT_EMOJIS.length);
});
