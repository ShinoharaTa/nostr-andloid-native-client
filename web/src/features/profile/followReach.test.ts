import { normalizeURL } from "applesauce-core/helpers/url";
import { finalizeEvent, generateSecretKey, getPublicKey } from "nostr-tools/pure";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { INDEXER_RELAYS } from "../../lib/columnRequest";
import { pool, resetRelays, useRelays } from "../../nostr/pool";
import { publishEvent } from "../../nostr/publish";
import { eventStore } from "../../nostr/store";
import { ScriptedWebSocket } from "../../test/scriptedWebSocket";
import { FollowError, OWN_CONTACTS_TIMEOUT_MS, toggleFollow } from "./follow";

// [#1124] フォローの直前の取り直しを、実際の経路（プール・リレーは本物。WebSocket だけ偽物）で確かめる。
// 「取り直せた」と数えるのは EOSE を返したリレーだけで、手元に kind:3 が無いときは書き込みリレーの半数以上の応答が要る

// 署名・送信はしない（送信キューの入口だけ差し替える）
vi.mock("../../nostr/publish", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../nostr/publish")>()),
  publishEvent: vi.fn(async () => ({})),
}));

const W1 = "wss://follow-write-1.example/";
const W2 = "wss://follow-write-2.example/";
const INDEXERS = INDEXER_RELAYS.map((url) => normalizeURL(url));
const B = "b".repeat(64);

let meKey: Uint8Array;
let me: string;

beforeEach(() => {
  vi.stubGlobal("WebSocket", ScriptedWebSocket);
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "setInterval", "clearInterval"] });
  meKey = generateSecretKey();
  me = getPublicKey(meKey);
  vi.mocked(publishEvent).mockClear();
  // 自分のリレー（read / write）は W1・W2。取り直しは W1・W2 とインデクサへ聞く
  useRelays.setState({ read: [W1, W2], write: [W1, W2], source: "manual" }, true);
});

afterEach(() => {
  // 次のテストへ接続を持ち越さない
  for (const relay of [...pool.relays.values()]) pool.remove(relay);
  ScriptedWebSocket.sockets.length = 0;
  resetRelays();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

/** フォローを始めて、取り直しの REQ が出るところまで進める */
async function startFollow(): Promise<{ result: () => unknown }> {
  let result: unknown = "pending";
  void toggleFollow(me, B, "follow").then(
    (value) => {
      result = value;
    },
    (error: unknown) => {
      result = error;
    },
  );
  await vi.advanceTimersByTimeAsync(0);
  return { result: () => result };
}

/** url のリレーがつながって、取り直しの REQ に「無い」（EOSE だけ）と答える */
function answerNothing(url: string) {
  const socket = ScriptedWebSocket.latest(url);
  if (!socket) throw new Error(`no socket for ${url}`);
  socket.accept();
  const req = socket.reqs().at(-1);
  if (!req) throw new Error(`no REQ for ${url}`);
  expect(req.filters).toEqual([{ kinds: [3], authors: [me], limit: 1 }]);
  socket.push(["EOSE", req.id]);
}

/** ms のあいだ、接続をすべて失敗させ続ける（張り直しで作られた接続も） */
async function failConnecting(ms: number) {
  for (let elapsed = 0; elapsed < ms; elapsed += 250) {
    for (const socket of ScriptedWebSocket.sockets) {
      if (socket.readyState === 0) socket.drop();
    }
    await vi.advanceTimersByTimeAsync(250);
  }
}

it("手元に kind:3 が無く、応答したのがインデクサだけ（書き込みリレーはつながらない）なら発行しない", async () => {
  const follow = await startFollow();
  for (const url of INDEXERS) answerNothing(url);

  // 最初の応答から 5 秒、書き込みリレーを待つ
  await vi.advanceTimersByTimeAsync(4_999);
  expect(follow.result()).toBe("pending");
  await vi.advanceTimersByTimeAsync(1);

  expect(follow.result()).toBeInstanceOf(FollowError);
  expect(follow.result()).toMatchObject({ reason: "no-contacts" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("手元に kind:3 が無くても、書き込みリレーの半数以上が「無い」と答えたら、その 1 人のリストを発行する", async () => {
  const follow = await startFollow();
  for (const url of [W1, W2, ...INDEXERS]) answerNothing(url);
  await vi.advanceTimersByTimeAsync(0);

  expect(follow.result()).toBe("done");
  expect(vi.mocked(publishEvent).mock.calls[0][0].tags).toEqual([["p", B]]);
});

it("手元に kind:3 があれば、応答したリレーが 1 つでも今までどおり発行する", async () => {
  const A = "a".repeat(64);
  eventStore.add(finalizeEvent({ kind: 3, created_at: 1_000, tags: [["p", A]], content: "" }, meKey));
  const follow = await startFollow();
  answerNothing(INDEXERS[0]);
  await vi.advanceTimersByTimeAsync(5_000);

  expect(follow.result()).toBe("done");
  expect(vi.mocked(publishEvent).mock.calls[0][0].tags).toEqual([
    ["p", A],
    ["p", B],
  ]);
});

it("全リレーが接続に失敗し続けたら、待ち時間で「応答なし」になり発行しない（手元に kind:3 があっても）", async () => {
  eventStore.add(finalizeEvent({ kind: 3, created_at: 1_000, tags: [], content: "" }, meKey));
  const follow = await startFollow();

  await failConnecting(OWN_CONTACTS_TIMEOUT_MS - 250);
  expect(follow.result()).toBe("pending");
  await failConnecting(250);

  expect(follow.result()).toMatchObject({ reason: "no-contacts" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("どのリレーにもつながらないまま待ち時間が過ぎたら「応答なし」で終わる（固まらない）", async () => {
  eventStore.add(finalizeEvent({ kind: 3, created_at: 1_000, tags: [], content: "" }, meKey));
  const follow = await startFollow();

  await vi.advanceTimersByTimeAsync(OWN_CONTACTS_TIMEOUT_MS - 1);
  expect(follow.result()).toBe("pending");
  await vi.advanceTimersByTimeAsync(1);

  expect(follow.result()).toMatchObject({ reason: "no-contacts" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("全リレーが REQ を拒否（CLOSED）したら「応答なし」で発行しない（手元に kind:3 があっても）", async () => {
  eventStore.add(finalizeEvent({ kind: 3, created_at: 1_000, tags: [], content: "" }, meKey));
  const follow = await startFollow();
  for (const url of [W1, W2, ...INDEXERS]) {
    const socket = ScriptedWebSocket.latest(url);
    if (!socket) throw new Error(`no socket for ${url}`);
    socket.accept();
    const req = socket.reqs().at(-1);
    if (!req) throw new Error(`no REQ for ${url}`);
    socket.push(["CLOSED", req.id, "rate-limited: slow down"]);
  }
  await vi.advanceTimersByTimeAsync(0);

  expect(follow.result()).toMatchObject({ reason: "no-contacts" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});
