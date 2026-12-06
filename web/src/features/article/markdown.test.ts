import { naddrEncode, neventEncode, noteEncode } from "nostr-tools/nip19";
import { generateSecretKey, getPublicKey } from "nostr-tools/pure";
import { describe, expect, it } from "vitest";
import { INLINE_MAX_CHARS, type MdBlock, parseInline, parseMarkdownBlocks } from "./markdown";

const ID = "5c83da77af1dec6d7289834998ad7aafbd9e2191396d75ec3cc27f5a77226f36";

describe("parseMarkdownBlocks", () => {
  it("見出し・段落・箇条書き・引用・水平線・フェンスコードに分ける", () => {
    const md = [
      "# 見出し1",
      "### 見出し3",
      "",
      "段落1行目",
      "段落2行目",
      "",
      "- 箇条書きA",
      "* 箇条書きB",
      "1. 番号A",
      "2) 番号B",
      "",
      "> 引用1",
      "> 引用2",
      "",
      "---",
      "",
      "```",
      "const x = 1;",
      "```",
    ].join("\n");

    expect(parseMarkdownBlocks(md)).toEqual([
      { type: "heading", level: 1, text: "見出し1" },
      { type: "heading", level: 3, text: "見出し3" },
      { type: "paragraph", text: "段落1行目\n段落2行目" },
      { type: "listItem", text: "箇条書きA", ordered: false, index: 0 },
      { type: "listItem", text: "箇条書きB", ordered: false, index: 0 },
      { type: "listItem", text: "番号A", ordered: true, index: 1 },
      { type: "listItem", text: "番号B", ordered: true, index: 2 },
      { type: "quote", text: "引用1\n引用2" },
      { type: "rule" },
      { type: "code", text: "const x = 1;" },
    ]);
  });

  it("行単位の画像はブロック画像になる", () => {
    expect(parseMarkdownBlocks("前置き\n\n![alt文字](https://example.com/a.png)\n\n後書き")).toEqual([
      { type: "paragraph", text: "前置き" },
      { type: "image", url: "https://example.com/a.png", alt: "alt文字" },
      { type: "paragraph", text: "後書き" },
    ] satisfies MdBlock[]);
  });

  it("行単位の nostr:note1 / nevent1 参照はブロックになる", () => {
    const note1 = noteEncode(ID);
    const nevent1 = neventEncode({ id: ID, relays: ["wss://r"] });
    const blocks = parseMarkdownBlocks(`nostr:${note1}\n\n\`nostr:${nevent1}\``);
    expect(blocks).toEqual([
      { type: "noteRef", encoded: note1 },
      { type: "noteRef", encoded: nevent1 },
    ]);
  });

  it("行単位の nostr:naddr1 参照はブロックになる", () => {
    const naddr = naddrEncode({ kind: 30023, pubkey: getPublicKey(generateSecretKey()), identifier: "d" });
    expect(parseMarkdownBlocks(`nostr:${naddr}`)).toEqual([{ type: "addrRef", encoded: naddr }]);
  });

  it("チェックサムが壊れた bech32 は行ごと段落として素通しする", () => {
    expect(parseMarkdownBlocks("nostr:naddr1invalidchecksum")).toEqual([
      { type: "paragraph", text: "nostr:naddr1invalidchecksum" },
    ]);
  });

  it("HTML タグは解釈せず文字のまま段落に残る", () => {
    expect(parseMarkdownBlocks("<b>bold</b> と <script>alert(1)</script>")).toEqual([
      { type: "paragraph", text: "<b>bold</b> と <script>alert(1)</script>" },
    ]);
  });
});

describe("parseInline", () => {
  it("太字・斜体・code・リンク・素URL をトークンにする", () => {
    expect(
      parseInline("**太字** と *斜体* と `code` と [リンク](https://example.com) と https://x.co/a"),
    ).toEqual([
      { type: "bold", value: "太字" },
      { type: "text", value: " と " },
      { type: "italic", value: "斜体" },
      { type: "text", value: " と " },
      { type: "code", value: "code" },
      { type: "text", value: " と " },
      { type: "link", label: "リンク", href: "https://example.com" },
      { type: "text", value: " と " },
      { type: "link", label: "https://x.co/a", href: "https://x.co/a" },
    ]);
  });

  it("リンク先が nostr 参照ならそのままアプリ内リンクの href にする（nostr: の有無どちらも）", () => {
    const naddr = naddrEncode({ kind: 30023, pubkey: getPublicKey(generateSecretKey()), identifier: "d" });
    expect(parseInline(`[記事](nostr:${naddr})`)).toEqual([
      { type: "link", label: "記事", href: `nostr:${naddr}` },
    ]);
    expect(parseInline(`[記事](${naddr})`)).toEqual([{ type: "link", label: "記事", href: naddr }]);
  });

  it("javascript: など http(s) / nostr 以外へのリンクは地の文字になる", () => {
    expect(parseInline("[相対](/etc/passwd)")).toEqual([{ type: "text", value: "相対" }]);
    expect(parseInline("見て [ここ](data:text/html,x) ね")).toEqual([
      { type: "text", value: "見て " },
      { type: "text", value: "ここ" },
      { type: "text", value: " ね" },
    ]);
  });

  it("プレーンな文字列はそのまま 1 つの text", () => {
    expect(parseInline("ただの文章")).toEqual([{ type: "text", value: "ただの文章" }]);
  });
});

/** fn の所要時間（ms） */
function elapsedMs(fn: () => void): number {
  const start = performance.now();
  fn();
  return performance.now() - start;
}

/**
 * [#1121] 他人が書いた記事で固まらないこと。直す前は入力の長さの 2〜3 乗の時間がかかった（[a]( の繰り返し 3,200 字で
 * 数秒、20,000 字で 60 秒超）。直した後は長さに比例するので数 ms で終わる。しきい値は CI の揺れを見て広く取る
 */
describe("[#1121] 悪意のある入力でも固まらない", () => {
  const LIMIT_MS = 500;
  const N = 200_000;

  it("インライン: 閉じない [a]( の繰り返し（20,000 字・200,000 字）", () => {
    expect(elapsedMs(() => parseInline("[a](".repeat(5_000)))).toBeLessThan(LIMIT_MS);
    const text = "[a](".repeat(N / 4);
    let out: ReturnType<typeof parseInline> = [];
    expect(
      elapsedMs(() => {
        out = parseInline(text);
      }),
    ).toBeLessThan(LIMIT_MS);
    expect(out).toEqual([{ type: "text", value: text }]);
  });

  it("インライン: 閉じない [ の並び・空白を挟んだリンク先・ほかの記法と混ぜた並び", () => {
    for (const text of [
      "[".repeat(N),
      `${"[".repeat(N)}]`,
      `${"[".repeat(N)}](`,
      "[a](b c".repeat(N / 7),
      "*[a](".repeat(N / 5),
      "`[a](".repeat(N / 5),
      "**a".repeat(N / 3),
      "*a ".repeat(N / 3),
      "`".repeat(N),
      "https://".repeat(N / 8),
    ]) {
      expect(
        elapsedMs(() => parseInline(text)),
        text.slice(0, 12),
      ).toBeLessThan(LIMIT_MS);
    }
  });

  it("ブロック: 閉じない画像行（![]( に続く 4 万字）・改行文字を挟んだ見出し・番号付きの行", () => {
    const image = `![](${"a".repeat(40_000)}`;
    expect(elapsedMs(() => parseMarkdownBlocks(image))).toBeLessThan(LIMIT_MS);
    expect(parseMarkdownBlocks(image)).toEqual([{ type: "paragraph", text: image }]);

    // 行の途中の U+2028（行区切り。空白でもある）は . に一致しないので、\s+ と .* の取り合いになっていた
    const tail = `${" ".repeat(N)} a b`;
    expect(elapsedMs(() => parseMarkdownBlocks(`#${tail}`))).toBeLessThan(LIMIT_MS);
    expect(elapsedMs(() => parseMarkdownBlocks(`1.${tail}`))).toBeLessThan(LIMIT_MS);
    expect(parseMarkdownBlocks(`#${tail}`)).toEqual([{ type: "paragraph", text: `#${tail}` }]);
  });
});

describe("[#1121] 直した後も意味（通る入力と取り出す値）は変わらない", () => {
  // 直す前の正規表現と処理（比べるための写し。長い入力には使わない）
  const OLD_TOKEN =
    /\[([^\]]+)]\(([^)\s]+)[^)]*\)|\*\*([^*]+)\*\*|\*([^*\s][^*]*)\*|`([^`]+)`|(https?:\/\/[^\s)\]}>,、。」]+)/g;
  function oldParseInline(text: string): unknown[] {
    const out: unknown[] = [];
    let idx = 0;
    OLD_TOKEN.lastIndex = 0;
    let m: RegExpExecArray | null = OLD_TOKEN.exec(text);
    while (m !== null) {
      if (m.index > idx) out.push({ type: "text", value: text.slice(idx, m.index) });
      if (m[1] !== undefined) {
        const safe =
          /^https?:\/\//i.test(m[2]) ||
          /^(?:npub|nprofile|note|nevent|naddr)1[a-z0-9]+$/i.test(m[2].replace(/^nostr:/i, ""));
        if (safe) out.push({ type: "link", label: m[1], href: m[2] });
        else out.push({ type: "text", value: m[1] });
      } else if (m[3] !== undefined) out.push({ type: "bold", value: m[3] });
      else if (m[4] !== undefined) out.push({ type: "italic", value: m[4] });
      else if (m[5] !== undefined) out.push({ type: "code", value: m[5] });
      else if (m[6] !== undefined) out.push({ type: "link", label: m[6], href: m[6] });
      idx = m.index + m[0].length;
      m = OLD_TOKEN.exec(text);
    }
    if (idx < text.length) out.push({ type: "text", value: text.slice(idx) });
    return out;
  }

  /** 種を決めた乱数（mulberry32）。失敗したときに同じ入力で再現できる */
  function rng(seed: number): () => number {
    let a = seed;
    return () => {
      a = (a + 0x6d2b79f5) | 0;
      let t = Math.imul(a ^ (a >>> 15), 1 | a);
      t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
      return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
    };
  }

  it("インライン: 記号を無作為に並べた入力で、直す前と同じトークン列になる", () => {
    const pieces = "[ ] ( ) ]( * ** ` a b , http://x.test/a https://y.test nostr: npub1abc javascript:x"
      .split(" ")
      .concat([" ", "\n", "　"]);
    const next = rng(1121);
    for (let n = 0; n < 20_000; n++) {
      const length = 1 + Math.floor(next() * 14);
      let text = "";
      for (let i = 0; i < length; i++) text += pieces[Math.floor(next() * pieces.length)];
      expect(parseInline(text), JSON.stringify(text)).toEqual(oldParseInline(text));
    }
  });

  it("インライン: リンクの書き方ごとの結果", () => {
    // 括弧の中の空白より後ろ（タイトル）は捨てる
    expect(parseInline('[a](https://x.test/1 "title") b')).toEqual([
      { type: "link", label: "a", href: "https://x.test/1" },
      { type: "text", value: " b" },
    ]);
    // ラベルは次の ] まで（[ を含んでよい）。空のラベル・空のリンク先はリンクにしない
    expect(parseInline("[[a](https://x.test)")).toEqual([
      { type: "link", label: "[a", href: "https://x.test" },
    ]);
    expect(parseInline("[](https://x.test)")).toEqual([
      { type: "text", value: "[](" },
      { type: "link", label: "https://x.test", href: "https://x.test" },
      { type: "text", value: ")" },
    ]);
    expect(parseInline("[a]() [b]( https://x.test)")).toEqual([
      { type: "text", value: "[a]() [b]( " },
      { type: "link", label: "https://x.test", href: "https://x.test" },
      { type: "text", value: ")" },
    ]);
    // 左にある記法が先に取る（斜体がリンクの頭を呑む → 残りは素 URL）
    expect(parseInline("*x [a*b](https://x.test)")).toEqual([
      { type: "italic", value: "x [a" },
      { type: "text", value: "b](" },
      { type: "link", label: "https://x.test", href: "https://x.test" },
      { type: "text", value: ")" },
    ]);
  });

  it("ブロック: 画像行・見出し・番号付きの行の結果", () => {
    expect(parseMarkdownBlocks('![alt](https://i.test/a.png "title")')).toEqual([
      { type: "image", url: "https://i.test/a.png", alt: "alt" },
    ]);
    expect(parseMarkdownBlocks("![alt](https://i.test/a.png) x")).toEqual([
      { type: "paragraph", text: "![alt](https://i.test/a.png) x" },
    ]);
    expect(parseMarkdownBlocks("#  見出し  ")).toEqual([{ type: "heading", level: 1, text: "見出し" }]);
    expect(parseMarkdownBlocks("#見出しではない")).toEqual([{ type: "paragraph", text: "#見出しではない" }]);
    expect(parseMarkdownBlocks("3)   三つめ の行")).toEqual([
      { type: "listItem", text: "三つめ の行", ordered: true, index: 3 },
    ]);
    // 空白の並びの中の行区切り文字は、見出し・番号の後ろの空白に含める（直す前と同じ）
    expect(parseMarkdownBlocks("#   a")).toEqual([{ type: "heading", level: 1, text: "a" }]);
    expect(parseMarkdownBlocks("1.   a")).toEqual([{ type: "listItem", text: "a", ordered: true, index: 1 }]);
    // 本文の途中に行区切り文字があれば見出し・番号付きの行にしない（直す前と同じ）
    expect(parseMarkdownBlocks("# a b")).toEqual([{ type: "paragraph", text: "# a b" }]);
    expect(parseMarkdownBlocks("1. a b")).toEqual([{ type: "paragraph", text: "1. a b" }]);
  });
});

describe("[#1121] 1 ブロックの長さの上限", () => {
  it("上限を超えた分は装飾せず文字のまま出す（内容は欠けない）", () => {
    const filler = "あ".repeat(INLINE_MAX_CHARS);
    expect(parseInline(`**前** ${filler} **後ろ** [a](https://x.test)`)).toEqual([
      { type: "bold", value: "前" },
      { type: "text", value: ` ${filler} **後ろ** [a](https://x.test)` },
    ]);
    // 上限をまたぐ記法は、閉じが上限の外にあるので文字のまま
    const across = `${"あ".repeat(INLINE_MAX_CHARS - 4)}**太字**`;
    expect(parseInline(across)).toEqual([{ type: "text", value: across }]);
  });
});
