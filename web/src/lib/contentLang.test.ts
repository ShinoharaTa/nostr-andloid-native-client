import { expect, it } from "vitest";
import { hasKana, LANG_JA, matchesLang } from "./contentLang";

// ネイティブ（#1036 JapaneseColumnTest）と同じ例。食い違うと、端末ごとにカラムの中身が変わる
it("[#1037] かな = ひらがな・カタカナ・長音（半角カナを含む）", () => {
  for (const s of ["おはよう", "がぎぐげご", "ぱぴぷぺぽ", "ぁぃぅぇぉっゃゅょ", "今日は晴れ"]) {
    expect(hasKana(s), s).toBe(true);
  }
  for (const s of ["ノストラ", "ヴァ", "ー", "ｺﾝﾆﾁﾊ", "NOSTR をはじめた"]) {
    expect(hasKana(s), s).toBe(true);
  }
});

it("[#1037] 英語・漢字だけ（中国語と区別できない）・絵文字・中黒・単独の濁点記号はかなではない", () => {
  for (const s of [
    "good morning",
    "今天天气很好",
    "東京",
    "🎉",
    "",
    "・",
    "゛゜",
    "https://example.com/a?b=c",
  ]) {
    expect(hasKana(s), s).toBe(false);
  }
});

it("[#1037] 知らない言語コードは絞り込まない（新しい版の値を古い版が空にしない）", () => {
  expect(matchesLang(null, "hello")).toBe(true);
  expect(matchesLang("xx", "hello")).toBe(true);
  expect(matchesLang(LANG_JA, "hello")).toBe(false);
  expect(matchesLang(LANG_JA, "こんにちは")).toBe(true);
});
