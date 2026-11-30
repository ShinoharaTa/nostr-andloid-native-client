import { beforeEach, expect, it, vi } from "vitest";
import { FollowError, toggleFollow } from "./follow";
import { setFollowing, useFollowPending } from "./followPending";

// 取り直し・発行はしない（toggleFollow の中身は follow.test.ts）
vi.mock("./follow", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./follow")>()),
  toggleFollow: vi.fn(),
}));

const ME = "f".repeat(64);
const A = "a".repeat(64);
const B = "b".repeat(64);

/** テストから終わらせられる toggleFollow（呼ばれた順に resolve / reject を持つ） */
function deferToggle() {
  const calls: { resolve: (v: "done" | "noop") => void; reject: (e: unknown) => void }[] = [];
  vi.mocked(toggleFollow).mockImplementation(
    () => new Promise<"done" | "noop">((resolve, reject) => calls.push({ resolve, reject })),
  );
  return calls;
}

beforeEach(() => {
  vi.mocked(toggleFollow).mockReset();
  useFollowPending.setState({ pending: new Set() });
});

it("押したらすぐ処理中に入り、終わると外れる", async () => {
  const calls = deferToggle();

  const result = setFollowing(ME, A, "follow");
  expect(useFollowPending.getState().pending.has(A)).toBe(true);
  expect(vi.mocked(toggleFollow)).toHaveBeenCalledWith(ME, A, "follow");

  calls[0].resolve("done");
  await expect(result).resolves.toBe("done");
  expect(useFollowPending.getState().pending.has(A)).toBe(false);
});

it("処理中の相手への 2 回目は何もしない（busy）。別の相手は受け付ける", async () => {
  const calls = deferToggle();

  const first = setFollowing(ME, A, "follow");
  await expect(setFollowing(ME, A, "unfollow")).resolves.toBe("busy");
  expect(vi.mocked(toggleFollow)).toHaveBeenCalledTimes(1);
  // busy で返った 2 回目が、1 回目の処理中を外さない
  expect(useFollowPending.getState().pending.has(A)).toBe(true);

  const other = setFollowing(ME, B, "follow");
  expect(vi.mocked(toggleFollow)).toHaveBeenCalledTimes(2);
  expect([...useFollowPending.getState().pending].sort()).toEqual([A, B]);

  calls[0].resolve("done");
  calls[1].resolve("done");
  await Promise.all([first, other]);
  expect(useFollowPending.getState().pending.size).toBe(0);
});

it("失敗しても処理中は外れ、エラーはそのまま投げる（もう一度押せる）", async () => {
  const calls = deferToggle();

  const result = setFollowing(ME, A, "follow");
  calls[0].reject(new FollowError("no-contacts"));
  await expect(result).rejects.toMatchObject({ reason: "no-contacts" });
  expect(useFollowPending.getState().pending.has(A)).toBe(false);

  const again = setFollowing(ME, A, "follow");
  expect(vi.mocked(toggleFollow)).toHaveBeenCalledTimes(2);
  calls[1].resolve("done");
  await expect(again).resolves.toBe("done");
});
