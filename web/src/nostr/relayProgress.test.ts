import { finalizeEvent, generateSecretKey } from "nostr-tools/pure";
import type { Subscription } from "rxjs";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { ScriptedWebSocket } from "../test/scriptedWebSocket";
import { type RelayProgress, requestFrom, subscribeProgress } from "./pool";
import { eventStore } from "./store";

// [#955] カラムの取得範囲を数えるための、リレーごとの受信と EOSE（subscribeProgress）と、1 リレーへの遡り（requestFrom）

let subscription: Subscription | undefined;

beforeEach(() => {
  vi.stubGlobal("WebSocket", ScriptedWebSocket);
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "setInterval", "clearInterval"] });
});

afterEach(() => {
  subscription?.unsubscribe();
  subscription = undefined;
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

function note(createdAt: number) {
  return finalizeEvent({ kind: 1, created_at: createdAt, tags: [], content: "hi" }, generateSecretKey());
}

function socketOf(url: string): ScriptedWebSocket {
  const socket = ScriptedWebSocket.latest(url);
  if (!socket) throw new Error(`no socket for ${url}`);
  return socket;
}

it("subscribeProgress: REQ の送信・受信・EOSE を、どのリレーからかと一緒に流し、イベントは EventStore へ入れる", () => {
  const a = "wss://progress-a.example/";
  const b = "wss://progress-b.example/";
  const seen: RelayProgress[] = [];
  subscription = subscribeProgress([a, b], [{ kinds: [1], limit: 100 }]).subscribe((p) => seen.push(p));
  for (const url of [a, b]) socketOf(url).accept();

  const fromA = note(1_000);
  const [reqA] = socketOf(a).reqs();
  const [reqB] = socketOf(b).reqs();
  socketOf(a).push(["EVENT", reqA.id, fromA]);
  socketOf(a).push(["EOSE", reqA.id]);
  socketOf(b).push(["EOSE", reqB.id]);

  expect(seen).toEqual([
    // [#1115] REQ を送った（張り直すたびにも流れる）
    { type: "OPEN", from: a },
    { type: "OPEN", from: b },
    { type: "EVENT", from: a, createdAt: 1_000 },
    { type: "EOSE", from: a },
    { type: "EOSE", from: b },
  ]);
  expect(eventStore.getEvent(fromA.id)).toBeDefined();
});

it("[#1115] subscribeProgress: 再接続で張り直したら、もう一度 OPEN を流す", async () => {
  const url = "wss://progress-reopen.example/";
  const seen: RelayProgress[] = [];
  subscription = subscribeProgress([url], [{ kinds: [1], limit: 100 }]).subscribe((p) => seen.push(p));
  socketOf(url).accept();
  const first = socketOf(url);
  first.push(["EOSE", first.reqs()[0].id]);

  first.drop();
  await vi.advanceTimersByTimeAsync(2_000);
  expect(socketOf(url)).not.toBe(first);
  expect(seen).toEqual([
    { type: "OPEN", from: url },
    { type: "EOSE", from: url },
    { type: "OPEN", from: url },
  ]);
});

it("requestFrom: そのリレーにだけ REQ を送り、created_at を流して EOSE で終わる（CLOSE を送る）", () => {
  const url = "wss://older-eose.example/";
  const seen: (number | "EOSE" | "TIMEOUT")[] = [];
  let done = false;
  subscription = requestFrom(url, [{ kinds: [1], limit: 100, until: 1_000 }], 6_000).subscribe({
    next: (r) => seen.push(r),
    complete: () => {
      done = true;
    },
  });
  const socket = socketOf(url);
  socket.accept();
  const [req] = socket.reqs();
  expect(req.filters).toEqual([{ kinds: [1], limit: 100, until: 1_000 }]);

  const older = note(900);
  socket.push(["EVENT", req.id, older]);
  socket.push(["EOSE", req.id]);
  expect(seen).toEqual([900, "EOSE"]);
  expect(done).toBe(true);
  expect(socket.sent).toContainEqual(["CLOSE", req.id]);
  expect(eventStore.getEvent(older.id)).toBeDefined();
});

it("requestFrom: 待つ時間内に EOSE が来なければ TIMEOUT を流して終わる", () => {
  const url = "wss://older-timeout.example/";
  const seen: (number | "EOSE" | "TIMEOUT")[] = [];
  let done = false;
  subscription = requestFrom(url, [{ kinds: [1], limit: 100, until: 1_000 }], 6_000).subscribe({
    next: (r) => seen.push(r),
    complete: () => {
      done = true;
    },
  });
  const socket = socketOf(url);
  socket.accept();
  const [req] = socket.reqs();

  vi.advanceTimersByTime(5_999);
  expect(done).toBe(false);
  vi.advanceTimersByTime(1);
  expect(seen).toEqual(["TIMEOUT"]);
  expect(done).toBe(true);
  expect(socket.sent).toContainEqual(["CLOSE", req.id]);
});

it("[#1114] subscribeProgress: 受信記録を持ち越すと、EOSE まで受けたリレーには since 差分で張り直す", () => {
  const done = "wss://resume-done.example/";
  const partial = "wss://resume-partial.example/";
  const filters = [{ kinds: [1], limit: 100 }];
  const received = new Map<string, number>();
  subscription = subscribeProgress([done, partial], filters, received).subscribe();
  for (const url of [done, partial]) socketOf(url).accept();
  const [doneReq] = socketOf(done).reqs();
  const [partialReq] = socketOf(partial).reqs();
  expect(doneReq.filters).toEqual(filters);

  socketOf(done).push(["EVENT", doneReq.id, note(5_000)]);
  socketOf(done).push(["EOSE", doneReq.id]);
  // こちらは最初の取得の途中（EOSE が来ていない）
  socketOf(partial).push(["EVENT", partialReq.id, note(4_000)]);
  expect(received).toEqual(
    new Map([
      [done, 5_000],
      [partial, 4_000],
    ]),
  );

  // 購読をやめる（離れたカラム）。EOSE まで受けていないリレーの記録は捨てる（残りを取りこぼさないよう、次は全量）
  subscription.unsubscribe();
  expect(received).toEqual(new Map([[done, 5_000]]));

  // 同じ記録を渡して張り直す: EOSE まで受けたリレーは since 差分、途中だったリレーは全量
  subscription = subscribeProgress([done, partial], filters, received).subscribe();
  expect(socketOf(done).reqs().at(-1)?.filters).toEqual([{ kinds: [1], limit: 100, since: 5_000 - 60 }]);
  expect(socketOf(partial).reqs().at(-1)?.filters).toEqual(filters);
});
