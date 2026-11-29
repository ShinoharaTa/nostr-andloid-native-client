/**
 * [#1037] 本文の言語による絞り込み（ReqFilter.lang。ネイティブ #1036 の ContentLang の写し）。
 *
 * 「日本語」は rabbit の日本語カラムと同じく、かなを 1 文字でも含むかで見る。
 * 漢字だけの投稿は中国語と区別できないので含めない。
 */

/** 日本語（ひらがな・カタカナ・長音を含む投稿） */
export const LANG_JA = "ja";

/**
 * かなの範囲（ネイティブ ContentLang.KANA_RANGES と同じにすること）。
 *  - ひらがな: ぁ〜ゖ、ゝゞゟ
 *  - カタカナ: ァ〜ヺ、ー（長音）ヽヾヿ、小書き（ㇰ〜ㇿ）、半角（ｦ〜ﾝ。ｰ を含む）
 * 中黒（・）と濁点・半濁点の単独の記号（゛゜）は、ほかの言語の文にも出るので入れない
 */
const KANA_RANGES: readonly (readonly [number, number])[] = [
  [0x3041, 0x3096],
  [0x309d, 0x309f],
  [0x30a1, 0x30fa],
  [0x30fc, 0x30ff],
  [0x31f0, 0x31ff],
  [0xff66, 0xff9d],
];

/** KANA_RANGES のどれかに入る 1 文字（コードポイントから組み立てる。文字をじかに書かない） */
const KANA = new RegExp(
  `[${KANA_RANGES.map(([from, to]) => `\\u${from.toString(16)}-\\u${to.toString(16)}`).join("")}]`,
);

/** text にかな（ひらがな・カタカナ・長音）が 1 文字でもあるか */
export function hasKana(text: string): boolean {
  return KANA.test(text);
}

/** lang の条件に text が合うか。知らない言語コードは絞り込まない（新しい版で足された値を古い版が空にしない） */
export function matchesLang(lang: string | null, text: string): boolean {
  return lang === LANG_JA ? hasKana(text) : true;
}
