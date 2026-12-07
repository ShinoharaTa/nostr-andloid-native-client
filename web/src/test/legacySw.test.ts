import { expect, it, vi } from "vitest";
import source from "../../functions/app/[[path]].ts?raw";

// 旧 /app/sw.js が返す「旧 Service Worker を解除するスクリプト」。ブラウザが構文エラーで読めないと、旧 SW の更新に
// 失敗して解除されない。Functions のテスト（workers）は文字列のコードを実行できないので、ここで読んで動かす。

/** ソースのテンプレートリテラルの中身（= ブラウザに返るスクリプト） */
function script(): string {
  const match = /LEGACY_SW_SCRIPT = `([\s\S]*?)`;/.exec(source);
  if (!match) throw new Error("LEGACY_SW_SCRIPT が見つからない");
  return match[1];
}

it("スクリプトにバックスラッシュと ${ が無い（ソースの中身と、ブラウザに返る文字列が同じ）", () => {
  expect(script()).not.toContain("\\");
  expect(script()).not.toContain("${");
});

it("構文エラーにならず、キャッシュを消して自分を解除し、/app 配下のウィンドウを / 配下へ移す", async () => {
  const listeners = new Map<string, (event: { waitUntil(p: Promise<unknown>): void }) => void>();
  const deleted: string[] = [];
  const navigated: string[] = [];
  const unregister = vi.fn(async () => true);
  const skipWaiting = vi.fn();
  const windows = [
    "https://nostrism.example/app",
    "https://nostrism.example/app/",
    "https://nostrism.example/app/settings/relays?x=1",
    "https://nostrism.example/apple",
    "https://nostrism.example/",
  ].map((url) => ({
    url,
    navigate: async (to: string) => {
      navigated.push(to);
    },
  }));
  const self = {
    addEventListener: (type: string, fn: (event: { waitUntil(p: Promise<unknown>): void }) => void) =>
      listeners.set(type, fn),
    skipWaiting,
    registration: { unregister },
    clients: { matchAll: async () => windows },
  };
  const caches = {
    keys: async () => ["old-a", "old-b"],
    delete: async (key: string) => {
      deleted.push(key);
      return true;
    },
  };

  // 構文エラーならここで例外になる
  new Function("self", "caches", script())(self, caches);

  listeners.get("install")?.({ waitUntil: () => {} });
  expect(skipWaiting).toHaveBeenCalled();
  let done: Promise<unknown> = Promise.resolve();
  listeners.get("activate")?.({
    waitUntil: (p) => {
      done = p;
    },
  });
  await done;

  expect(deleted).toEqual(["old-a", "old-b"]);
  expect(unregister).toHaveBeenCalled();
  expect(navigated).toEqual([
    "https://nostrism.example/",
    "https://nostrism.example/",
    "https://nostrism.example/settings/relays?x=1",
  ]);
});
