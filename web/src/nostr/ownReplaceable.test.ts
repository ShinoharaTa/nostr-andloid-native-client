import { finalizeEvent, generateSecretKey, getPublicKey, type NostrEvent } from "nostr-tools/pure";
import { EMPTY, Observable, throwError } from "rxjs";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { INDEXER_RELAYS } from "../lib/columnRequest";
import { allAnswered, answeredBy } from "../test/requestOnce";
import {
  confirmsAbsence,
  OWN_REPLACEABLE_REFETCH_MS,
  OwnReplaceableUnreachableError,
  refetchOwnReplaceable,
} from "./ownReplaceable";
import { defaultRelaysFor, requestOnce, resetRelays } from "./pool";
import { addVerified } from "./store";

// リレーには繋がない（取り直しはテストごとに完了 / 失敗を返す）
vi.mock("./pool", async (importOriginal) => ({
  ...(await importOriginal<typeof import("./pool")>()),
  requestOnce: vi.fn(),
}));

const DEFAULTS = defaultRelaysFor(navigator.language ?? "");
/** 既定の書き込みリレーに入っていないインデクサ */
const ONLY_INDEXERS = INDEXER_RELAYS.filter((url) => !DEFAULTS.includes(url));

let key: Uint8Array;
let me: string;

beforeEach(() => {
  key = generateSecretKey();
  me = getPublicKey(key);
  vi.mocked(requestOnce).mockReset();
  localStorage.clear();
  resetRelays();
});

afterEach(() => {
  resetRelays();
});

function event(kind: number, tags: string[][], createdAt: number): NostrEvent {
  return finalizeEvent({ kind, created_at: createdAt, tags, content: "" }, key);
}

/** 取り直しで latest が届いて完了する */
function respondWith(latest: NostrEvent) {
  vi.mocked(requestOnce).mockImplementation(
    () =>
      new Observable<NostrEvent>((subscriber) => {
        addVerified(latest, "wss://indexer.example");
        subscriber.next(latest);
        subscriber.complete();
      }),
  );
}

it("read ∪ write ∪ インデクサへ 5 秒で取り直し、ストアの最新版を返す", async () => {
  addVerified(event(0, [], 1_000));
  const latest = event(0, [], 2_000);
  respondWith(latest);

  await expect(refetchOwnReplaceable(me, 0)).resolves.toBe(latest);
  expect(vi.mocked(requestOnce)).toHaveBeenCalledWith(
    [...new Set([...DEFAULTS, ...INDEXER_RELAYS])],
    [{ kinds: [0], authors: [me], limit: 1 }],
    OWN_REPLACEABLE_REFETCH_MS,
    expect.any(Function),
  );
});

it("応答はあったが無ければ null", async () => {
  vi.mocked(requestOnce).mockImplementation(allAnswered);
  await expect(refetchOwnReplaceable(me, 0)).resolves.toBeNull();
});

it("[#1124] 手元に版が無く、書き込みリレーの半数以上が応答していなければ OwnReplaceableUnreachableError（「無い」と決めない）", async () => {
  // 応答したのは、書き込みリレーではないインデクサだけ（リストを持たないリレー）
  vi.mocked(requestOnce).mockImplementation(answeredBy(ONLY_INDEXERS));
  expect(await refetchOwnReplaceable(me, 0).catch((e: unknown) => e)).toBeInstanceOf(
    OwnReplaceableUnreachableError,
  );

  // どのリレーが答えたか分からない（応答の報告が無い）ときも決めない
  vi.mocked(requestOnce).mockReturnValue(EMPTY);
  expect(await refetchOwnReplaceable(me, 0).catch((e: unknown) => e)).toBeInstanceOf(
    OwnReplaceableUnreachableError,
  );
});

it("[#1124] 手元に版が無くても、書き込みリレーの半数以上が応答していれば null（まだ作っていない）", async () => {
  vi.mocked(requestOnce).mockImplementation(answeredBy(DEFAULTS));
  await expect(refetchOwnReplaceable(me, 0)).resolves.toBeNull();
  // 既定の書き込みリレーは 2 つ。片方が遅い・落ちているだけでは止めない
  vi.mocked(requestOnce).mockImplementation(answeredBy([DEFAULTS[0], ...ONLY_INDEXERS]));
  await expect(refetchOwnReplaceable(me, 0)).resolves.toBeNull();
});

it("[#1124] 手元に版があれば、応答したのがインデクサだけでも今までどおりその版を返す", async () => {
  const local = event(0, [], 1_000);
  addVerified(local);
  vi.mocked(requestOnce).mockImplementation(answeredBy(ONLY_INDEXERS));
  await expect(refetchOwnReplaceable(me, 0)).resolves.toBe(local);
});

it("[#1124] 版が届いたときは、どのリレーが答えたかを問わない", async () => {
  const latest = event(0, [], 2_000);
  respondWith(latest);
  await expect(refetchOwnReplaceable(me, 0)).resolves.toBe(latest);
});

describe("confirmsAbsence（ネイティブ OwnRefetchTest と同じ規則。#1124）", () => {
  const w1 = "wss://write1.example/";
  const w2 = "wss://write2.example/";
  const w3 = "wss://write3.example/";
  const indexer = "wss://indexer.example/";
  const confirms = (
    answered: string[],
    asked: string[] = [w1, w2, w3, indexer],
    write: string[] = [w1, w2, w3],
  ) => confirmsAbsence({ asked, answered }, write);

  it("書き込みリレーの半数以上が EOSE を返していれば「無い」と決めてよい", () => {
    expect(confirms([w1, w2])).toBe(true);
    expect(confirms([w1, w2, w3, indexer])).toBe(true);
  });

  it("インデクサだけ・書き込みリレーの半数未満では決めない", () => {
    expect(confirms([])).toBe(false);
    expect(confirms([indexer])).toBe(false);
    expect(confirms([w1, indexer])).toBe(false);
    // 書き込みリレーが応答していなければ、インデクサが応答していても足りない
    expect(confirms([indexer], [w1, w2, indexer], [w1, w2])).toBe(false);
    expect(confirms([indexer], [w1, indexer], [w1])).toBe(false);
    expect(confirms([w1], [w1, indexer], [w1])).toBe(true);
  });

  it("書き込みリレーが 2 つなら、片方の応答で決めてよい（片方が遅いだけで新しいアカウントを止めない）", () => {
    expect(confirms([w1], [w1, w2, indexer], [w1, w2])).toBe(true);
    expect(confirms([w2, indexer], [w1, w2, indexer], [w1, w2])).toBe(true);
    // 4 つなら 2 つ
    const w4 = "wss://write4.example/";
    expect(confirms([w1], [w1, w2, w3, w4], [w1, w2, w3, w4])).toBe(false);
    expect(confirms([w1, w3], [w1, w2, w3, w4], [w1, w2, w3, w4])).toBe(true);
  });

  it("書き込みリレーが 1 つも無ければ（聞いた中に無ければ）、聞いたリレーの半数以上", () => {
    expect(confirms([w1], [w1, w2, w3], [])).toBe(false);
    expect(confirms([w1, w2], [w1, w2, w3], [])).toBe(true);
    expect(confirms([indexer], [indexer], ["wss://not-asked.example/"])).toBe(true);
  });

  it("書き込みリレーの URL は正規化して比べる（末尾の / の有無）", () => {
    expect(confirms([w1], [w1, indexer], ["wss://write1.example"])).toBe(true);
    expect(confirms([indexer], [w1, indexer], ["wss://write1.example"])).toBe(false);
  });
});

it("どのリレーからも応答が無ければ OwnReplaceableUnreachableError（手元に版があっても）", async () => {
  addVerified(event(0, [], 1_000));
  vi.mocked(requestOnce).mockReturnValue(throwError(() => new Error("timeout")));

  const error = await refetchOwnReplaceable(me, 0).catch((e: unknown) => e);

  expect(error).toBeInstanceOf(OwnReplaceableUnreachableError);
  expect(error).toMatchObject({ kind: 0 });
});

it("identifier を渡すと d タグで絞り、その版を返す", async () => {
  addVerified(event(30000, [["d", "other"]], 3_000));
  const latest = event(30000, [["d", "list"]], 2_000);
  respondWith(latest);

  await expect(refetchOwnReplaceable(me, 30000, "list")).resolves.toBe(latest);
  expect(vi.mocked(requestOnce).mock.calls[0][1]).toEqual([
    { kinds: [30000], authors: [me], limit: 1, "#d": ["list"] },
  ]);
});
