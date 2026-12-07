import { decode } from "nostr-tools/nip19";

/**
 * [#534] NIP-23 長文記事向けの簡易 Markdown パーサ（ネイティブ Markdown.kt の parseBlocks / renderInline の移植）。
 * 完全な CommonMark 互換ではなく「記事が読める」ことを目標にした実装。ここは純関数のみで、HTML 文字列も
 * React 要素も作らない（描画は ArticleMarkdown.tsx。dangerouslySetInnerHTML は使わない）。
 * 対応: 見出し(#〜######) / 段落 / 箇条書き(-,*,数字.) / 引用(>) / 水平線(---) / フェンスコード(```) /
 *       行単位の画像(![]())・nostr:note1/nevent1 参照・nostr:naddr1 参照。
 *       インライン: **太字** *斜体* `code` [リンク](url) 素URL（http/https のみ）。
 */

export type MdBlock =
  | { type: "heading"; level: number; text: string }
  | { type: "paragraph"; text: string }
  | { type: "quote"; text: string }
  | { type: "code"; text: string }
  | { type: "listItem"; text: string; ordered: boolean; index: number }
  | { type: "image"; url: string; alt: string }
  /** 行単位の nostr:note1/nevent1 参照（引用カードで埋め込む） */
  | { type: "noteRef"; encoded: string }
  /** 行単位の nostr:naddr1 参照（記事カードで埋め込む） */
  | { type: "addrRef"; encoded: string }
  | { type: "rule" };

// [#1121] 記事は他人の入力。隣り合う繰り返しが同じ文字を取り合う形（\s+ の後ろの .*、[^)\s]+ の後ろの [^)]*）は、
// 一致しない入力で長さの 2 乗の時間がかかるので、取り合わない形で書く（通る入力と取り出す値は変えない）
const HEADING_LINE = /^#{1,6}\s+(?:\S.*)?$/;
const IMAGE_LINE = /^!\[([^\]]*)]\(([^)\s]+)(?:\s[^)]*)?\)\s*$/;
const ORDERED_ITEM = /^(\d+)[.)]\s+((?:\S.*)?)$/;
// 行単位の参照。バッククォートで包まれることがあるので `…` も許容する（ネイティブと同じ）
const NOTE_REF_LINE = /^`?(?:nostr:)?((?:note|nevent)1[a-z0-9]+)`?\s*$/;
const ADDR_REF_LINE = /^`?(?:nostr:)?(naddr1[a-z0-9]+)`?\s*$/;

/** bech32 が期待した種類にデコードできるときだけそのまま返す（チェックサム不一致等は null） */
function decodedBechOfType(bech: string, types: readonly string[]): string | null {
  try {
    return types.includes(decode(bech).type) ? bech : null;
  } catch {
    return null;
  }
}

/** src を行単位のブロックへ分割する（ネイティブ parseBlocks と同じ手順） */
export function parseMarkdownBlocks(src: string): MdBlock[] {
  const out: MdBlock[] = [];
  const lines = src.split("\n");
  let i = 0;
  let para: string[] = [];
  const flushPara = () => {
    const text = para.join("\n").trim();
    if (text !== "") out.push({ type: "paragraph", text });
    para = [];
  };
  const pushRaw = (line: string) => para.push(line);

  while (i < lines.length) {
    const line = lines[i];
    const trimmed = line.trim();
    if (trimmed.startsWith("```")) {
      flushPara();
      const buf: string[] = [];
      i++;
      while (i < lines.length && !lines[i].trim().startsWith("```")) {
        buf.push(lines[i]);
        i++;
      }
      out.push({ type: "code", text: buf.join("\n").trimEnd() });
    } else if (HEADING_LINE.test(trimmed)) {
      flushPara();
      let level = 0;
      while (trimmed[level] === "#") level++;
      out.push({ type: "heading", level, text: trimmed.slice(level).trim() });
    } else if (IMAGE_LINE.test(trimmed)) {
      flushPara();
      const m = IMAGE_LINE.exec(trimmed);
      if (m) out.push({ type: "image", url: m[2], alt: m[1] });
    } else if (NOTE_REF_LINE.test(trimmed)) {
      const m = NOTE_REF_LINE.exec(trimmed);
      const encoded = m ? decodedBechOfType(m[1], ["note", "nevent"]) : null;
      if (encoded) {
        flushPara();
        out.push({ type: "noteRef", encoded });
      } else {
        pushRaw(line);
      }
    } else if (ADDR_REF_LINE.test(trimmed)) {
      const m = ADDR_REF_LINE.exec(trimmed);
      const encoded = m ? decodedBechOfType(m[1], ["naddr"]) : null;
      if (encoded) {
        flushPara();
        out.push({ type: "addrRef", encoded });
      } else {
        pushRaw(line);
      }
    } else if (trimmed.startsWith(">")) {
      flushPara();
      const buf: string[] = [];
      while (i < lines.length && lines[i].trim().startsWith(">")) {
        buf.push(lines[i].trim().replace(/^>/, "").trim());
        i++;
      }
      i--;
      out.push({ type: "quote", text: buf.join("\n").trim() });
    } else if (trimmed === "---" || trimmed === "***" || trimmed === "___") {
      flushPara();
      out.push({ type: "rule" });
    } else if (trimmed.startsWith("- ") || trimmed.startsWith("* ")) {
      flushPara();
      out.push({ type: "listItem", text: trimmed.slice(2).trim(), ordered: false, index: 0 });
    } else if (ORDERED_ITEM.test(trimmed)) {
      flushPara();
      const m = ORDERED_ITEM.exec(trimmed);
      if (m) out.push({ type: "listItem", text: m[2], ordered: true, index: Number(m[1]) || 0 });
    } else if (trimmed === "") {
      flushPara();
    } else {
      pushRaw(line);
    }
    i++;
  }
  flushPara();
  return out;
}

// ---- インライン ----

export type MdInline =
  | { type: "text"; value: string }
  | { type: "bold"; value: string }
  | { type: "italic"; value: string }
  | { type: "code"; value: string }
  /** href は http(s) か nostr 参照（nostr: の有無どちらでも）だけ。それ以外は text に落ちる */
  | { type: "link"; label: string; href: string };

/**
 * [#1121] 1 ブロックのうち記法を解釈する長さの上限（UTF-16 の単位数）。超えた分は装飾せず文字のまま出す。
 * 下の処理は長さに比例する時間で終わるが、記事は他人の入力なので、念のため 1 ブロックの仕事量にも上限を置く
 */
export const INLINE_MAX_CHARS = 100_000;

/**
 * リンク以外の記法: **太字** / *斜体* / `code` / 素 URL。どれも先頭の文字（* ` h）が [リンク](url) の [ と重ならないので、
 * 同じ位置でリンクと取り合うことは無い
 */
const INLINE_TOKEN =
  /\*\*([^*]+)\*\*|\*([^*\s][^*]*)\*|`([^`]+)`|(https?:\/\/[^\s)\]}>,\u3001\u3002\u300D]+)/g;
/** リンク先（括弧の中の、空白か ) の手前まで）。先頭の 1 文字だけ見るものと、全体を取り出すもの */
const LINK_HREF_START = /[^)\s]/y;
const LINK_HREF = /[^)\s]+/y;

/** リンク先が http(s) か nostr 参照（npub/nprofile/note/nevent/naddr。nostr: は任意）だけを許す */
function isSafeHref(href: string): boolean {
  if (/^https?:\/\//i.test(href)) return true;
  const bare = href.replace(/^nostr:/i, "");
  return /^(?:npub|nprofile|note|nevent|naddr)1[a-z0-9]+$/i.test(bare);
}

/**
 * from 以降で最初に ch が出る位置を返す関数（無ければ -1）。from を減らさずに呼ぶこと。
 * 前に見つけた位置を覚えておくので、何度呼んでも text の走査は全体で 1 回分で済む
 */
function forwardIndexOf(text: string, ch: string): (from: number) => number {
  let found = -2; // -2 = まだ探していない
  return (from) => {
    if (found !== -1 && found < from) found = text.indexOf(ch, from);
    return found;
  };
}

/** [ラベル](リンク先 …) の範囲。index = [ の位置、labelEnd = ] の位置、end = ) の次 */
type LinkSpan = { index: number; labelEnd: number; end: number };

/**
 * [#1121] [リンク](url) を左から探す関数を作る（from を減らさずに呼ぶこと）。一致する範囲と取り出す値は、元の正規表現
 * `\[([^\]]+)]\(([^)\s]+)[^)]*\)` と同じ: ラベルは [ の次から最初の ] まで（1 文字以上）、その直後が (、
 * リンク先は空白か ) の手前まで（1 文字以上）、最初の ) で終わる。
 * 正規表現のままだと、閉じない入力（[a]( の繰り返し・[ の並び）で、[ ごとに末尾まで走査してやり直すので、
 * 長さの 2〜3 乗の時間がかかる。次の ] と ) の位置を覚えて、同じ範囲を二度走査しない
 */
function linkFinder(text: string): (from: number) => LinkSpan | null {
  const nextBracket = forwardIndexOf(text, "]");
  const nextParen = forwardIndexOf(text, ")");
  return (from) => {
    let open = text.indexOf("[", from);
    while (open !== -1) {
      const labelEnd = nextBracket(open + 1);
      // これより先に ] が無ければ、この先のどの [ もリンクにならない
      if (labelEnd === -1) return null;
      if (labelEnd > open + 1 && text[labelEnd + 1] === "(") {
        const end = nextParen(labelEnd + 2);
        // これより先に ) が無ければ、同じくこの先にリンクは無い
        if (end === -1) return null;
        LINK_HREF_START.lastIndex = labelEnd + 2;
        if (LINK_HREF_START.test(text)) return { index: open, labelEnd, end: end + 1 };
      }
      // open と labelEnd の間の [ は、同じ ] で閉じて同じ理由で一致しない。] の先から探す
      open = text.indexOf("[", labelEnd + 1);
    }
    return null;
  };
}

/** 記法を解釈する範囲の終わり（上限がサロゲートペアを割るなら 1 つ手前） */
function inlineEnd(text: string): number {
  if (text.length <= INLINE_MAX_CHARS) return text.length;
  const last = text.charCodeAt(INLINE_MAX_CHARS - 1);
  return last >= 0xd800 && last <= 0xdbff ? INLINE_MAX_CHARS - 1 : INLINE_MAX_CHARS;
}

/**
 * **太字** *斜体* `code` [リンク](url) 素URL をトークン列にする（ネイティブ renderInline と同じ処理順）。
 * リンク先が http(s) / nostr 参照以外（javascript: 等）なら地の文字（label のみ）にする。
 * INLINE_MAX_CHARS を超えた分は解釈せず、文字のまま出す（#1121）
 */
export function parseInline(text: string): MdInline[] {
  const out: MdInline[] = [];
  // 記法は head の中だけで探す。位置は text と同じなので、地の文字は text から切り出す
  const end = inlineEnd(text);
  const head = end < text.length ? text.slice(0, end) : text;
  const findLink = linkFinder(head);
  let idx = 0;
  let link = findLink(0);
  INLINE_TOKEN.lastIndex = 0;
  let m: RegExpExecArray | null = INLINE_TOKEN.exec(head);
  while (link !== null || m !== null) {
    // 左にあるほうを採る（1 本の正規表現で左から探すのと同じ。先頭の文字が違うので同じ位置にはならない）
    if (link !== null && (m === null || link.index < m.index)) {
      if (link.index > idx) out.push({ type: "text", value: text.slice(idx, link.index) });
      const label = head.slice(link.index + 1, link.labelEnd);
      LINK_HREF.lastIndex = link.labelEnd + 2;
      const href = LINK_HREF.exec(head)?.[0] ?? "";
      if (isSafeHref(href)) out.push({ type: "link", label, href });
      else out.push({ type: "text", value: label });
      idx = link.end;
    } else if (m !== null) {
      if (m.index > idx) out.push({ type: "text", value: text.slice(idx, m.index) });
      if (m[1] !== undefined) {
        out.push({ type: "bold", value: m[1] });
      } else if (m[2] !== undefined) {
        out.push({ type: "italic", value: m[2] });
      } else if (m[3] !== undefined) {
        out.push({ type: "code", value: m[3] });
      } else if (m[4] !== undefined) {
        out.push({ type: "link", label: m[4], href: m[4] });
      }
      idx = m.index + m[0].length;
    }
    // 採った範囲に頭が入った候補は使えない。その先から探し直す（先にある候補はそのまま使える）
    if (link !== null && link.index < idx) link = findLink(idx);
    if (m !== null && m.index < idx) {
      INLINE_TOKEN.lastIndex = idx;
      m = INLINE_TOKEN.exec(head);
    }
  }
  if (idx < text.length) out.push({ type: "text", value: text.slice(idx) });
  return out;
}
