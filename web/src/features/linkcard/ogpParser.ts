/**
 * OGP の解析（ネイティブ EventRepository.fetchOgp の解析部分の移植）。/api/og が返す HTML 先頭を読む純関数。
 * DOMParser で組んだ文書はスクリプトを実行せず、画像等も読み込まない。
 */

/** OGP の中身（ネイティブ nostr-core Embed.kt の OgpData）。取れた項目だけを持つ。url は投稿に書かれた URL */
export type OgpData = {
  url: string;
  title?: string;
  description?: string;
  image?: string;
  siteName?: string;
};

/** Amazon の商品ページか（ネイティブ EventRepository.isAmazonUrl と同じ） */
export function isAmazonUrl(url: string): boolean {
  return /^https?:\/\/(www\.)?amazon\.[a-z.]+\//i.test(url) || /^https?:\/\/amzn\.(to|asia)\//i.test(url);
}

/**
 * <meta charset="…"> と <meta http-equiv="Content-Type" content="…; charset=…"> の両方。
 * [#1121] 引用符の前後の空白は `\s*["']?\s*` と書くと、引用符が無いときに 2 つの \s* が同じ空白を取り合い、
 * 一致しない入力（charset= に続く長い空白）で長さの 2 乗の時間がかかるので、取り合わない形で書く（通る入力は同じ）
 */
const META_CHARSET = /<meta\b[^>]*?\bcharset\s*=\s*(?:["']\s*)?([A-Za-z0-9_.:-]+)/i;
/**
 * [#1121] <meta charset> を探す範囲（先頭からのバイト数）。ページは他人の入力で、閉じない <meta の繰り返しは
 * <meta ごとに末尾まで走査してやり直す（長さの 2 乗）ので、走査する長さに上限を置く。
 * HTML 仕様の prescan は先頭の 1024 バイト。余裕を見て 8KB
 */
export const CHARSET_PRESCAN_BYTES = 8 * 1024;
/** Content-Type ヘッダの charset */
const HEADER_CHARSET = /;\s*charset\s*=\s*"?([^";\s]+)/i;

/** label の TextDecoder。知らない名前なら null */
function decoderFor(label: string | undefined, fromMeta: boolean): TextDecoder | null {
  if (!label) return null;
  try {
    const decoder = new TextDecoder(label);
    // <meta> で UTF-16 を名乗る文書は ASCII 互換で書かれているので UTF-8 として読む（HTML 仕様の prescan と同じ）
    return fromMeta && decoder.encoding.startsWith("utf-16") ? new TextDecoder("utf-8") : decoder;
  } catch {
    return null;
  }
}

/**
 * /api/og の応答本文を文字列にする。文字コードは <meta charset>（</head> まで。先頭の CHARSET_PRESCAN_BYTES の中だけ）
 * → upstream の Content-Type の charset → UTF-8 の順に決める（/api/og は文字コードを変換せずに返す）。
 */
export function decodeHtml(body: ArrayBuffer, upstreamContentType: string | null): string {
  const bytes = new Uint8Array(body);
  // ASCII の範囲だけ読めればよいので 1 バイト = 1 文字で読む
  const ascii = new TextDecoder("windows-1252").decode(bytes.subarray(0, CHARSET_PRESCAN_BYTES));
  const headEnd = ascii.search(/<\/head\s*>/i);
  const head = headEnd < 0 ? ascii : ascii.slice(0, headEnd);
  const decoder =
    decoderFor(META_CHARSET.exec(head)?.[1], true) ??
    decoderFor(HEADER_CHARSET.exec(upstreamContentType ?? "")?.[1], false) ??
    new TextDecoder("utf-8");
  return decoder.decode(bytes);
}

/** 画像 URL を最終 URL 基準で絶対 URL にする。http(s) 以外・解決できないものは undefined */
function resolveImage(value: string | undefined, base: string): string | undefined {
  if (!value) return undefined;
  try {
    const url = new URL(value, base);
    return url.protocol === "https:" || url.protocol === "http:" ? url.href : undefined;
  } catch {
    return undefined;
  }
}

const LANDING_ID = 'id="landingImage"';
const SRC_OPEN = 'src="https:';
const WORD_CHAR = /\w/;

/**
 * [#1121] id="landingImage" と同じタグにある src（https）の値。取り出す値は、元の正規表現
 * `id="landingImage"[^>]*\bsrc="(https:[^"]+)"` と同じ: id の後ろ・次の > の手前で始まる src のうち、いちばん後ろのもの
 * （値は閉じる引用符まで・https: の後ろに 1 文字以上）。
 * 正規表現のままだと、閉じない id="landingImage" の繰り返しで、id ごとに末尾まで走査してやり直すので、長さの 2 乗の
 * 時間がかかる（amazon.<任意のドメイン> も Amazon として扱うので、他人のページがここへ来る）。タグごとに 1 回だけ見る
 */
function landingImageSrc(html: string): string | undefined {
  let id = html.indexOf(LANDING_ID);
  while (id !== -1) {
    const from = id + LANDING_ID.length;
    const close = html.indexOf(">", from);
    const tag = html.slice(from, close === -1 ? html.length : close);
    // 後ろの src から順に見る（[^>]* が欲張りなので、元の正規表現もいちばん後ろから試す）
    for (
      let at = tag.lastIndexOf(SRC_OPEN);
      at !== -1;
      at = at === 0 ? -1 : tag.lastIndexOf(SRC_OPEN, at - 1)
    ) {
      const src = from + at;
      // \b: src の前が単語の文字（data-src は可、xsrc は不可）なら属性名の途中
      if (WORD_CHAR.test(html[src - 1])) continue;
      const value = src + 'src="'.length;
      const quote = html.indexOf('"', value + "https:".length);
      if (quote > value + "https:".length) return html.slice(value, quote);
    }
    // > で閉じないまま末尾まで来たら、後ろの id も同じ範囲を見るだけなので一致しない
    if (close === -1) return undefined;
    id = html.indexOf(LANDING_ID, close + 1);
  }
  return undefined;
}

/**
 * Amazon は OG タグを載せないので、商品ページの画像フィールドから補う（ネイティブと同じ 3 つを順に）。
 * 画像の JSON はページ後半に来ることがあるので、文書ではなく本文全体を見る。
 */
export function amazonImage(html: string): string | undefined {
  return (
    /"hiRes"\s*:\s*"(https:[^"]+)"/.exec(html)?.[1] ??
    landingImageSrc(html) ??
    /"large"\s*:\s*"(https:[^"]+)"/.exec(html)?.[1]
  );
}

/**
 * HTML から OGP を取り出す。
 * - title: og:title → twitter:title → <title>
 * - description: og:description → twitter:description → meta[name=description]
 * - image: og:image → og:image:url → og:image:secure_url → twitter:image → twitter:image:src（相対 URL は finalUrl 基準）、
 *   Amazon で無ければ商品画像
 * - siteName: og:site_name
 * タイトルも画像も取れなければ null（カードにしない。ネイティブと同じ）。
 */
export function parseOgp(html: string, url: string, finalUrl: string = url): OgpData | null {
  const doc = new DOMParser().parseFromString(html, "text/html");
  // property / name のどちらでも、最初に出たものを使う（大文字小文字は無視）
  const metas = new Map<string, string>();
  for (const meta of doc.querySelectorAll("meta")) {
    const content = meta.getAttribute("content")?.trim();
    if (!content) continue;
    for (const attr of ["property", "name"]) {
      const key = meta.getAttribute(attr)?.trim().toLowerCase();
      if (key && !metas.has(key)) metas.set(key, content);
    }
  }
  const pick = (...keys: string[]): string | undefined => {
    for (const key of keys) {
      const value = metas.get(key);
      if (value) return value;
    }
    return undefined;
  };

  const title = pick("og:title", "twitter:title") ?? (doc.title.trim() || undefined);
  const image =
    resolveImage(
      pick("og:image", "og:image:url", "og:image:secure_url", "twitter:image", "twitter:image:src"),
      finalUrl,
    ) ?? (isAmazonUrl(url) || isAmazonUrl(finalUrl) ? amazonImage(html) : undefined);
  if (!title && !image) return null;

  const data: OgpData = { url };
  if (title) data.title = title;
  const description = pick("og:description", "twitter:description", "description");
  if (description) data.description = description;
  if (image) data.image = image;
  const siteName = pick("og:site_name");
  if (siteName) data.siteName = siteName;
  return data;
}
