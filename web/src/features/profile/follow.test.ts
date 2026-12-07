import { finalizeEvent, generateSecretKey, getPublicKey } from "nostr-tools/pure";
import { Observable, throwError } from "rxjs";
import { beforeEach, expect, it, vi } from "vitest";
import { INDEXER_RELAYS } from "../../lib/columnRequest";
import { requestOnce } from "../../nostr/pool";
import { PublishError, publishEvent } from "../../nostr/publish";
import { eventStore } from "../../nostr/store";
import { allAnswered, answeredBy } from "../../test/requestOnce";
import { FollowError, OWN_CONTACTS_TIMEOUT_MS, toggleFollow } from "./follow";

// リレーには繋がない（自分の kind:3 の取り直しはテストごとに完了 / 失敗を返す）
vi.mock("../../nostr/pool", () => ({
  readRelays: () => ["wss://relay.example"],
  writeRelays: () => ["wss://relay.example"],
  requestOnce: vi.fn(),
}));

// 署名・送信はしない（送信キューの入口だけ差し替える）
vi.mock("../../nostr/publish", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../nostr/publish")>()),
  publishEvent: vi.fn(async () => ({})),
}));

const A = "a".repeat(64);
const B = "b".repeat(64);

let meKey: Uint8Array;
let me: string;

beforeEach(() => {
  meKey = generateSecretKey();
  me = getPublicKey(meKey);
  vi.mocked(requestOnce).mockReset();
  vi.mocked(publishEvent).mockClear();
});

function addOwnContacts(tags: string[][]) {
  eventStore.add(finalizeEvent({ kind: 3, created_at: 1_000, tags, content: "" }, meKey));
}

it("直前に自分の kind:3 を取り直し、手元のリストに足して発行する", async () => {
  vi.mocked(requestOnce).mockImplementation(allAnswered);
  addOwnContacts([["p", A]]);

  await expect(toggleFollow(me, B, "follow")).resolves.toBe("done");

  expect(vi.mocked(requestOnce)).toHaveBeenCalledWith(
    ["wss://relay.example", ...INDEXER_RELAYS],
    [{ kinds: [3], authors: [me], limit: 1 }],
    OWN_CONTACTS_TIMEOUT_MS,
    expect.any(Function),
  );
  expect(vi.mocked(publishEvent)).toHaveBeenCalledTimes(1);
  expect(vi.mocked(publishEvent).mock.calls[0][0]).toMatchObject({
    kind: 3,
    tags: [
      ["p", A],
      ["p", B],
    ],
  });
});

it("どのリレーからも応答が無く手元にも無ければ発行しない（no-contacts）", async () => {
  vi.mocked(requestOnce).mockReturnValue(throwError(() => new Error("timeout")));

  const error = await toggleFollow(me, B, "follow").catch((e: unknown) => e);

  expect(error).toBeInstanceOf(FollowError);
  expect(error).toMatchObject({ reason: "no-contacts" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("応答が無ければ手元に kind:3 があっても発行しない（古い版での上書きを防ぐ）", async () => {
  vi.mocked(requestOnce).mockReturnValue(throwError(() => new Error("timeout")));
  addOwnContacts([["p", A]]);

  const error = await toggleFollow(me, B, "follow").catch((e: unknown) => e);

  expect(error).toBeInstanceOf(FollowError);
  expect(error).toMatchObject({ reason: "no-contacts" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("書き込みリレーが応答して kind:3 が無ければ新規アカウントとしてその 1 人のリストを発行する", async () => {
  vi.mocked(requestOnce).mockImplementation(answeredBy(["wss://relay.example"]));

  await expect(toggleFollow(me, B, "follow")).resolves.toBe("done");
  expect(vi.mocked(publishEvent).mock.calls[0][0].tags).toEqual([["p", B]]);
});

it("[#1124] 手元に kind:3 が無く、応答したのがインデクサだけ（書き込みリレーは応答なし）なら発行しない", async () => {
  // ログイン直後・キャッシュを消した直後。リストを持たないリレーだけが「無い」と答えた
  vi.mocked(requestOnce).mockImplementation(answeredBy(INDEXER_RELAYS));

  const error = await toggleFollow(me, B, "follow").catch((e: unknown) => e);

  expect(error).toBeInstanceOf(FollowError);
  expect(error).toMatchObject({ reason: "no-contacts" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("[#1124] 手元に kind:3 があれば、応答したのがインデクサだけでも今までどおり発行する", async () => {
  vi.mocked(requestOnce).mockImplementation(answeredBy(INDEXER_RELAYS));
  addOwnContacts([["p", A]]);

  await expect(toggleFollow(me, B, "follow")).resolves.toBe("done");
  expect(vi.mocked(publishEvent).mock.calls[0][0].tags).toEqual([
    ["p", A],
    ["p", B],
  ]);
});

it("既にフォロー中の相手に follow しても発行しない（noop）", async () => {
  vi.mocked(requestOnce).mockImplementation(allAnswered);
  addOwnContacts([["p", A]]);

  await expect(toggleFollow(me, A, "follow")).resolves.toBe("noop");
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("unfollow は既存のタグと content を保ったままその人だけを外す", async () => {
  vi.mocked(requestOnce).mockImplementation(allAnswered);
  eventStore.add(
    finalizeEvent(
      {
        kind: 3,
        created_at: 1_000,
        tags: [
          ["p", A, "wss://r", "alice"],
          ["t", "nostr"],
          ["p", B],
        ],
        content: "{}",
      },
      meKey,
    ),
  );

  await expect(toggleFollow(me, A, "unfollow")).resolves.toBe("done");
  expect(vi.mocked(publishEvent).mock.calls[0][0]).toMatchObject({
    kind: 3,
    content: "{}",
    tags: [
      ["t", "nostr"],
      ["p", B],
    ],
  });
});

it("発行（署名）の失敗は同じ reason の FollowError にする", async () => {
  vi.mocked(requestOnce).mockImplementation(allAnswered);
  vi.mocked(publishEvent).mockRejectedValueOnce(new PublishError("sign-failed"));

  const error = await toggleFollow(me, B, "follow").catch((e: unknown) => e);

  expect(error).toBeInstanceOf(FollowError);
  expect(error).toMatchObject({ reason: "sign-failed" });
});

it("[#1033] 続けて呼ばれたら 1 つずつ順に行う（あとの発行が先のフォローを消さない）", async () => {
  // 1 回目の取り直しを止めておく。その間に 2 回目を呼ぶ
  let finishFirst: () => void = () => {};
  vi.mocked(requestOnce)
    .mockReturnValueOnce(
      new Observable((subscriber) => {
        finishFirst = () => subscriber.complete();
      }),
    )
    .mockImplementation(allAnswered);
  // 発行は実物と同じく、署名できた時点でストアに入れる
  vi.mocked(publishEvent).mockImplementation(async (template) => {
    const signed = finalizeEvent({ ...template, created_at: template.created_at ?? 2_000 }, meKey);
    eventStore.add(signed);
    return signed as never;
  });
  addOwnContacts([]);

  const first = toggleFollow(me, A, "follow");
  const second = toggleFollow(me, B, "follow");
  await Promise.resolve();
  // 2 回目は 1 回目が終わるまで取り直しも始めない
  expect(vi.mocked(requestOnce)).toHaveBeenCalledTimes(1);

  finishFirst();
  await expect(first).resolves.toBe("done");
  await expect(second).resolves.toBe("done");

  expect(vi.mocked(publishEvent).mock.calls.map(([t]) => t.tags)).toEqual([
    [["p", A]],
    [
      ["p", A],
      ["p", B],
    ],
  ]);
});

it("[#1033] 前の操作が失敗しても、次の操作は行う", async () => {
  vi.mocked(requestOnce)
    .mockReturnValueOnce(throwError(() => new Error("timeout")))
    .mockImplementation(allAnswered);
  vi.mocked(publishEvent).mockImplementation(async () => ({}) as never);

  const first = toggleFollow(me, A, "follow").catch((e: unknown) => e);
  const second = toggleFollow(me, B, "follow");

  expect(await first).toMatchObject({ reason: "no-contacts" });
  await expect(second).resolves.toBe("done");
});
