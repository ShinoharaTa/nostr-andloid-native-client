import { IDBFactory, IDBKeyRange } from "fake-indexeddb";
import { expect, it, vi } from "vitest";
import { OGP_TTL_NG_SEC } from "../../db/ogpCache";
import { createDatabase, type NostrismDb } from "../../db/schema";
import type { OgpLoader, OgpResult } from "./ogpLoader";
import { createXPostCardLoader } from "./xPostCardLoader";

const NOW = 1_800_000_000;
const POST = "https://twitter.com/jack/status/20?s=20";
const CANONICAL = "https://x.com/jack/status/20";
const OEMBED = {
  author_name: "jack",
  author_url: "https://x.com/jack",
  html: '<blockquote><p lang="en" dir="ltr">just setting up my twttr</p>&mdash; jack (@jack) <a href="https://x.com/jack/status/20?ref_src=a">March 21, 2006</a></blockquote>',
};
const FROM_OEMBED = { url: POST, title: "jack (@jack) on X", description: "just setting up my twttr" };

function testDb() {
  return createDatabase({ name: `xc-${crypto.randomUUID()}`, indexedDB: new IDBFactory(), IDBKeyRange });
}

/** 投稿ページの OGP の取得口の代わり（結果は固定。load したら peek でも読める） */
function fakeOgp(result: OgpResult): OgpLoader & { load: ReturnType<typeof vi.fn> } {
  let loaded = false;
  return {
    peek: () => (loaded ? result : undefined),
    load: vi.fn(async () => {
      loaded = true;
      return result;
    }),
  };
}

function setup(
  options: { ogp?: OgpResult; db?: NostrismDb | null; now?: number; response?: () => Promise<Response> } = {},
) {
  const ogp = fakeOgp(options.ogp ?? null);
  const fetchImpl = vi.fn<typeof fetch>(options.response ?? (async () => Response.json(OEMBED)));
  let now = options.now ?? NOW;
  const loader = createXPostCardLoader({
    ogp,
    fetch: fetchImpl,
    db: () => options.db ?? null,
    now: () => now,
  });
  return { loader, ogp, fetchImpl, setNow: (v: number) => (now = v) };
}

it("OGP で本文が取れていれば、そのまま返す（oEmbed は取りに行かない）", async () => {
  const good = {
    url: POST,
    title: "jack (@jack) on X",
    description: "本文",
    image: "https://pbs.twimg.com/media/a.jpg",
  };
  const { loader, fetchImpl } = setup({ ogp: good });
  expect(loader.peek(POST)).toBeUndefined();
  await expect(loader.load(POST)).resolves.toBe(good);
  expect(loader.peek(POST)).toBe(good);
  expect(fetchImpl).not.toHaveBeenCalled();
});

it("OGP が取れなければ、/api/oembed の本文・名前・ハンドルからカードの中身を作る", async () => {
  const { loader, fetchImpl } = setup({ ogp: null });
  await expect(loader.load(POST)).resolves.toEqual(FROM_OEMBED);
  expect(fetchImpl).toHaveBeenCalledWith(`/api/oembed?url=${encodeURIComponent(CANONICAL)}&lang=en`, {
    credentials: "same-origin",
  });
  // メモリに覚える（取り直さない）
  expect(loader.peek(POST)).toEqual(FROM_OEMBED);
  await loader.load(POST);
  expect(fetchImpl).toHaveBeenCalledTimes(1);
});

it("OGP に本文が無いとき（題名だけ）も oEmbed から作る", async () => {
  const { loader } = setup({ ogp: { url: POST, title: "jack (@jack) on X" } });
  await expect(loader.load(POST)).resolves.toEqual(FROM_OEMBED);
});

it("同じ URL の同時の取得は 1 本にまとめる", async () => {
  const { loader, ogp, fetchImpl } = setup({ ogp: null });
  const [a, b] = await Promise.all([loader.load(POST), loader.load(POST)]);
  expect(a).toBe(b);
  expect(ogp.load).toHaveBeenCalledTimes(1);
  expect(fetchImpl).toHaveBeenCalledTimes(1);
});

it("oEmbed も取れなければ（削除済みなど）、OGP の結果のまま返す", async () => {
  const plain = { url: POST, title: "X", description: "The post could not be found" };
  const missing = setup({ ogp: plain, response: async () => new Response("{}", { status: 502 }) });
  await expect(missing.loader.load(POST)).resolves.toBe(plain);
  expect(missing.loader.peek(POST)).toBe(plain);

  const nothing = setup({ ogp: null, response: async () => new Response("{}", { status: 502 }) });
  await expect(nothing.loader.load(POST)).resolves.toBeNull();
  expect(nothing.loader.peek(POST)).toBeNull();
});

it("作った中身を DB に覚え、次の起動では取りに行かない。失敗は 1 日だけ覚える", async () => {
  const db = testDb();
  const first = setup({ ogp: null, db });
  await first.loader.load(POST);
  await vi.waitFor(async () => expect(await db.ogpCache.get(`x-oembed-card:${CANONICAL}`)).toBeDefined());
  expect(await db.ogpCache.get(`x-oembed-card:${CANONICAL}`)).toEqual({
    url: `x-oembed-card:${CANONICAL}`,
    fetchedAt: NOW,
    ok: true,
    title: "jack (@jack) on X",
    description: "just setting up my twttr",
  });
  const again = setup({ ogp: null, db, now: NOW + 60 });
  await expect(again.loader.load(POST)).resolves.toEqual(FROM_OEMBED);
  expect(again.fetchImpl).not.toHaveBeenCalled();
  db.close();

  const db2 = testDb();
  const failing = setup({ ogp: null, db: db2, response: async () => new Response("{}", { status: 502 }) });
  await failing.loader.load(POST);
  await vi.waitFor(async () => expect(await db2.ogpCache.get(`x-oembed-card:${CANONICAL}`)).toBeDefined());
  const soon = setup({ ogp: null, db: db2, now: NOW + OGP_TTL_NG_SEC - 1 });
  await soon.loader.load(POST);
  expect(soon.fetchImpl).not.toHaveBeenCalled();
  const later = setup({ ogp: null, db: db2, now: NOW + OGP_TTL_NG_SEC });
  await later.loader.load(POST);
  expect(later.fetchImpl).toHaveBeenCalledTimes(1);
  db2.close();
});

it("通信できなかったときは DB に書かず、OGP の結果のまま返す", async () => {
  const db = testDb();
  const { loader } = setup({
    ogp: null,
    db,
    response: async () => {
      throw new TypeError("offline");
    },
  });
  await expect(loader.load(POST)).resolves.toBeNull();
  expect(await db.ogpCache.get(`x-oembed-card:${CANONICAL}`)).toBeUndefined();
  db.close();
});
