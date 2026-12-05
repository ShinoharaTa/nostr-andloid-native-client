/**
 * ピッカーの先頭に出す絵文字の決め方（#1050。ネイティブ PickerLayout と同じ規則）。
 *
 * 「最近」は 3 行まで。64 個ぜんぶ並べると、スマホでは最初の画面が「最近」だけで埋まる。
 * 「最近」が 1 行に満たないあいだは、1 行目の残りを定番の絵文字で埋める（入れたばかりでも先頭からすぐ選べる）。
 */

/** 「最近」に出す行数の上限 */
export const RECENT_ROWS = 3;

/** 1 行目の残りを埋める定番の絵文字（ネイティブ PickerLayout.DEFAULTS と同じ並び） */
export const DEFAULT_EMOJIS: readonly string[] = [
  "👍",
  "❤️",
  "😂",
  "🎉",
  "🙏",
  "👀",
  "🔥",
  "✨",
  "😭",
  "🥰",
  "👏",
  "🤔",
  "💯",
  "😆",
  "🫡",
  "😊",
  "🤣",
  "😍",
  "😇",
  "🥺",
  "💪",
  "🙌",
  "😎",
  "⭐",
];

/** 定番のうち、「最近」にまだ出ていないもの */
export function fillerEmojis(recent: readonly { content: string }[]): string[] {
  const shown = new Set(recent.map((r) => r.content));
  return DEFAULT_EMOJIS.filter((c) => !shown.has(c));
}

/**
 * 並べてみた結果（tops = 各セルの上端の位置。「最近」recentCount 個のあとに定番が続く）から、出す個数を決める。
 * 横長のカスタム絵文字があるので、個数ではなく実際に折り返した位置で数える。
 *  - 「最近」が 2 行以上: 3 行目までの「最近」だけ（定番は出さない）
 *  - 「最近」が 1 行以下: 「最近」ぜんぶと、同じ 1 行目に入った定番
 */
export function topEmojiCounts(
  tops: readonly number[],
  recentCount: number,
): { recent: number; fillers: number } {
  if (tops.length === 0) return { recent: 0, fillers: 0 };
  const first = tops[0];
  const recentTops = tops.slice(0, recentCount);
  const rows = [...new Set(recentTops)];
  if (rows.length > 1) {
    const kept = new Set(rows.slice(0, RECENT_ROWS));
    return { recent: recentTops.filter((top) => kept.has(top)).length, fillers: 0 };
  }
  return { recent: recentCount, fillers: tops.slice(recentCount).filter((top) => top === first).length };
}
