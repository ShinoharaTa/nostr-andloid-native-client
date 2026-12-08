/**
 * [#1201] 検索結果の本文で、検索語に当たった箇所を切り出す（描画は NoteContent の Highlighted）。
 * 照合は検索の表示（columnRequest の viewFor / matchesSearch）と同じく、小文字にして部分一致で見る。
 */

/** 本文の断片。hit = 検索語に当たった箇所 */
export type HighlightSegment = { text: string; hit: boolean };

/** 検索語を照合用にする（前後の空白を除いて小文字にし、空・空白だけの語と重複を捨てる） */
export function normalizeTerms(words: readonly string[]): string[] {
  const terms = new Set<string>();
  for (const word of words) {
    const term = word.trim().toLowerCase();
    if (term !== "") terms.add(term);
  }
  return [...terms];
}

function isHighSurrogate(code: number): boolean {
  return code >= 0xd800 && code <= 0xdbff;
}

function isLowSurrogate(code: number): boolean {
  return code >= 0xdc00 && code <= 0xdfff;
}

/** i がサロゲートペアの後ろ半分（ペアの途中）か */
function insidePair(text: string, i: number): boolean {
  return (
    i > 0 && i < text.length && isLowSurrogate(text.charCodeAt(i)) && isHighSurrogate(text.charCodeAt(i - 1))
  );
}

/**
 * 文字列を検索語に当たった箇所と当たらない箇所の断片に分ける（大文字小文字は区別しない）。
 * terms は normalizeTerms 済みの語。重なる・隣り合う当たりは 1 つにまとめる。
 * 絵文字などのサロゲートペアの途中では切らない（境目がペアの途中に来たら、その文字ごと当たりに含める）。
 * 当たりが無ければ [{ text, hit: false }]（空文字列なら []）。
 */
export function splitHighlights(text: string, terms: readonly string[]): HighlightSegment[] {
  if (text === "") return [];
  const ranges: [start: number, end: number][] = [];
  for (const term of terms) {
    if (term === "") continue;
    const len = term.length;
    for (let i = 0; i + len <= text.length; i++) {
      if (insidePair(text, i)) continue;
      if (text.slice(i, i + len).toLowerCase() !== term) continue;
      const end = insidePair(text, i + len) ? i + len + 1 : i + len;
      ranges.push([i, end]);
    }
  }
  if (ranges.length === 0) return [{ text, hit: false }];
  ranges.sort((a, b) => a[0] - b[0] || a[1] - b[1]);
  const merged: [number, number][] = [];
  for (const [start, end] of ranges) {
    const last = merged[merged.length - 1];
    if (last && start <= last[1]) last[1] = Math.max(last[1], end);
    else merged.push([start, end]);
  }
  const segments: HighlightSegment[] = [];
  let pos = 0;
  for (const [start, end] of merged) {
    if (start > pos) segments.push({ text: text.slice(pos, start), hit: false });
    segments.push({ text: text.slice(start, end), hit: true });
    pos = end;
  }
  if (pos < text.length) segments.push({ text: text.slice(pos), hit: false });
  return segments;
}

/** 検索のハッシュタグ（# を除いた名前）に本文のハッシュタグ name が当たるか（大文字小文字は区別しない） */
export function matchesHashtag(name: string, hashtags: readonly string[]): boolean {
  const target = name.toLowerCase();
  return target !== "" && hashtags.some((tag) => tag.replace(/^#/, "").toLowerCase() === target);
}
