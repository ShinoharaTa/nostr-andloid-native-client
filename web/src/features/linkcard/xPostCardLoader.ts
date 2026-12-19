import { db } from "../../db";
import { getFreshOgp, putOgp } from "../../db/ogpCache";
import type { NostrismDb } from "../../db/schema";
import { OGP_MEMORY_MAX, type OgpLoader, type OgpResult, ogpLoader } from "./ogpLoader";
import { canonicalPostUrl, isPostUrl, ogpFromOembed, textFromOembedHtml, xPostFrom } from "./xPost";

export type XPostCardLoaderDeps = {
  /** 投稿ページの OGP の取得口 */
  ogp: OgpLoader;
  fetch: typeof fetch;
  /** 開いている DB（開けていなければ null = メモリだけ） */
  db: () => NostrismDb | null;
  /** unix 秒 */
  now: () => number;
};

/**
 * X の投稿 URL のカードの中身（ネイティブ LinkEmbeds.kt XPostEmbed と同じ順）。まず投稿ページの OGP。
 * 本文が取れなかったとき（X が OGP を返さない・取得失敗）は、X 公式の oEmbed（/api/oembed の中継）の
 * 本文・名前・ハンドルから OGP の形を作って返す（xPost.ts ogpFromOembed。写真とアイコンは無い）。
 * どちらも取れなければ OGP の結果のまま（null ならカードにしない）。
 *
 * 代わりの中身は DB に OGP と同じ表（ogpCache）で持つ。キーは `x-oembed-card:<正規化した投稿 URL>`、
 * title に作った題名、description に本文（TTL も OGP と同じ成功 7 日・失敗 1 日）。
 */
export function createXPostCardLoader(deps: XPostCardLoaderDeps): OgpLoader {
  /** oEmbed から作った代わりの中身（キーは投稿 URL。null = 作れなかった） */
  const fallbacks = new Map<string, OgpResult>();
  const inflight = new Map<string, Promise<OgpResult>>();

  function remember(url: string, result: OgpResult) {
    fallbacks.delete(url);
    fallbacks.set(url, result);
    if (fallbacks.size > OGP_MEMORY_MAX) {
      const oldest = fallbacks.keys().next().value;
      if (oldest !== undefined) fallbacks.delete(oldest);
    }
  }

  function peek(url: string): OgpResult | undefined {
    const ogp = deps.ogp.peek(url);
    if (ogp === undefined) return undefined;
    if (xPostFrom(url, ogp)) return ogp;
    if (!fallbacks.has(url)) return undefined;
    return fallbacks.get(url) ?? ogp;
  }

  async function fromOembed(url: string, canonical: string): Promise<OgpResult> {
    const key = `x-oembed-card:${canonical}`;
    const database = deps.db();
    if (database) {
      try {
        const row = await getFreshOgp(database, key, deps.now());
        if (row) {
          return row.ok && row.title && row.description
            ? { url, title: row.title, description: row.description }
            : null;
        }
      } catch {
        // 読めなければ取りに行く
      }
    }
    let result: OgpResult = null;
    try {
      // 本文・名前は lang で変わらない（変わるのは日時の書き方だけ）ので、en で固定する
      const res = await deps.fetch(`/api/oembed?url=${encodeURIComponent(canonical)}&lang=en`, {
        credentials: "same-origin",
      });
      if (res.ok) {
        const body: unknown = await res.json();
        if (typeof body === "object" && body !== null) {
          const { html, author_name: name, author_url: author } = body as Record<string, unknown>;
          result = ogpFromOembed(
            url,
            typeof name === "string" ? name : null,
            typeof author === "string" ? author : null,
            typeof html === "string" ? textFromOembedHtml(html) : null,
          );
        }
      }
    } catch {
      // 通信できなかった（オフライン等）ときは DB に残さない（メモリにだけ覚え、次に開いたときに取り直す）
      return null;
    }
    // 失敗も書く（取れない投稿の再試行を TTL の 1 日に抑える）。書けなくても表示は止めない
    if (database) {
      const row = {
        url: key,
        fetchedAt: deps.now(),
        ok: result !== null,
        ...(result?.title ? { title: result.title } : {}),
        ...(result?.description ? { description: result.description } : {}),
      };
      void putOgp(database, row).catch(() => {});
    }
    return result;
  }

  function load(url: string): Promise<OgpResult> {
    const known = peek(url);
    if (known !== undefined) return Promise.resolve(known);
    const running = inflight.get(url);
    if (running) return running;
    const promise = deps.ogp
      .load(url)
      .then(async (ogp) => {
        if (xPostFrom(url, ogp)) return ogp;
        const canonical = canonicalPostUrl(url);
        const fallback = canonical === null ? null : await fromOembed(url, canonical).catch(() => null);
        remember(url, fallback);
        return fallback ?? ogp;
      })
      .catch(() => null)
      .finally(() => {
        inflight.delete(url);
      });
    inflight.set(url, promise);
    return promise;
  }

  return { peek, load };
}

/** アプリ全体で共有する取得口 */
export const xPostCardLoader = createXPostCardLoader({
  ogp: ogpLoader,
  fetch: (input, init) => fetch(input, init),
  db: () => db,
  now: () => Math.floor(Date.now() / 1000),
});

/**
 * OGP のリンクカードの取得口。X の投稿 URL は xPostCardLoader（OGP → oEmbed）、ほかは ogpLoader。
 * 取得口の形（peek / load）は同じなので、呼び出し側は URL の種類を気にしない。
 */
export const ogpCardLoader: OgpLoader = {
  peek: (url) => (isPostUrl(url) ? xPostCardLoader : ogpLoader).peek(url),
  load: (url) => (isPostUrl(url) ? xPostCardLoader : ogpLoader).load(url),
};
