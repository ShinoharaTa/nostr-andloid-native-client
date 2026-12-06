import { finalizeEvent, generateSecretKey, type NostrEvent } from "nostr-tools/pure";
import type { Subscription } from "rxjs";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { ScriptedWebSocket } from "../test/scriptedWebSocket";
import { NoRelayResponseError, type RelayReach, requestOnce } from "./pool";
import { eventStore } from "./store";

// [#1124] requestOnce を実際の経路（applesauce のリレーの OPEN / EOSE / 接続失敗）で確かめる。
// 「応答があった」と数えるのは EOSE を返したリレーだけ（REQ を送った時点で流れる OPEN は数えない）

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

function note(createdAt: number): NostrEvent {
  return finalizeEvent({ kind: 1, created_at: createdAt, tags: [], content: "hi" }, generateSecretKey());
}

function socketOf(url: string): ScriptedWebSocket {
  const socket = ScriptedWebSocket.latest(url);
  if (!socket) throw new Error(`no socket for ${url}`);
  return socket;
}

type Outcome = {
  events: NostrEvent[];
  done: "complete" | "error" | null;
  error: unknown;
  reach: RelayReach | null;
};

function run(relays: string[], timeoutMs: number): Outcome {
  const outcome: Outcome = { events: [], done: null, error: null, reach: null };
  subscription = requestOnce(relays, [{ kinds: [1], limit: 1 }], timeoutMs, (reach) => {
    outcome.reach = reach;
  }).subscribe({
    next: (event) => outcome.events.push(event),
    complete: () => {
      outcome.done = "complete";
    },
    error: (error: unknown) => {
      outcome.done = "error";
      outcome.error = error;
    },
  });
  return outcome;
}

/** ms のあいだ、urls への接続をすべて失敗させ続ける（張り直しで作られた接続も失敗させる） */
function failConnecting(urls: string[], ms: number) {
  for (let elapsed = 0; elapsed <= ms; elapsed += 250) {
    for (const socket of ScriptedWebSocket.sockets) {
      if (urls.includes(socket.url) && socket.readyState === 0) socket.drop();
    }
    vi.advanceTimersByTime(250);
  }
}

it("全リレーが接続に失敗し続けたら、待ち時間で「応答なし」になって終わる（張り直しを続けて固まらない）", () => {
  const a = "wss://once-fail-a.example/";
  const b = "wss://once-fail-b.example/";
  const outcome = run([a, b], 5_000);

  // 張り直しで作られた接続も含めて、全部の接続が失敗する
  failConnecting([a, b], 4_500);
  expect(outcome.done).toBeNull();
  failConnecting([a, b], 500);

  expect(outcome.done).toBe("error");
  expect(outcome.error).toBeInstanceOf(NoRelayResponseError);
  expect(outcome.reach).toEqual({ asked: [a, b], answered: [] });
});

it("全リレーが REQ を拒否（CLOSED）して終わったら「応答なし」（完了にしない）", () => {
  const a = "wss://once-closed-a.example/";
  const b = "wss://once-closed-b.example/";
  const outcome = run([a, b], 5_000);
  for (const url of [a, b]) {
    socketOf(url).accept();
    const [req] = socketOf(url).reqs();
    socketOf(url).push(["CLOSED", req.id, "rate-limited: slow down"]);
  }

  expect(outcome.done).toBe("error");
  expect(outcome.error).toBeInstanceOf(NoRelayResponseError);
  expect(outcome.reach).toEqual({ asked: [a, b], answered: [] });
});

it("どのリレーにもつながらないまま待ち時間が過ぎたら「応答なし」で終わる（REQ を送った時点の OPEN では延びない）", () => {
  const a = "wss://once-hang-a.example/";
  const b = "wss://once-hang-b.example/";
  const outcome = run([a, b], 5_000);

  // 接続は確立も失敗もしない（オフラインで固まった状態）
  vi.advanceTimersByTime(4_999);
  expect(outcome.done).toBeNull();
  vi.advanceTimersByTime(1);
  expect(outcome.done).toBe("error");
  expect(outcome.error).toBeInstanceOf(NoRelayResponseError);
  expect(outcome.reach).toEqual({ asked: [a, b], answered: [] });
});

it("つながっても EOSE が来ないまま待ち時間が過ぎたら「応答なし」で終わり、CLOSE を送る", () => {
  const a = "wss://once-silent.example/";
  const outcome = run([a], 5_000);
  const socket = socketOf(a);
  socket.accept();
  const [req] = socket.reqs();

  vi.advanceTimersByTime(5_000);
  expect(outcome.done).toBe("error");
  expect(socket.sent).toContainEqual(["CLOSE", req.id]);
});

it("全リレーが EOSE を返したら、その場で完了する（イベントは重複なしで流し、EventStore へ入れる）", () => {
  const a = "wss://once-all-a.example/";
  const b = "wss://once-all-b.example/";
  const outcome = run([a, b], 5_000);
  for (const url of [a, b]) socketOf(url).accept();
  const [reqA] = socketOf(a).reqs();
  const [reqB] = socketOf(b).reqs();

  const event = note(1_000);
  socketOf(a).push(["EVENT", reqA.id, event]);
  socketOf(b).push(["EVENT", reqB.id, event]);
  socketOf(a).push(["EOSE", reqA.id]);
  expect(outcome.done).toBeNull();
  socketOf(b).push(["EOSE", reqB.id]);

  expect(outcome.done).toBe("complete");
  expect(outcome.events.map((e) => e.id)).toEqual([event.id]);
  expect(eventStore.getEvent(event.id)).toBeDefined();
  expect(outcome.reach).toEqual({ asked: [a, b], answered: [a, b] });
  expect(socketOf(a).sent).toContainEqual(["CLOSE", reqA.id]);
  expect(socketOf(b).sent).toContainEqual(["CLOSE", reqB.id]);
});

it("EOSE を返したリレーが 1 つでもあれば完了する（残りはつながらなくても、最初の EOSE から 5 秒で打ち切る）", () => {
  const a = "wss://once-some-a.example/";
  const b = "wss://once-some-b.example/";
  const outcome = run([a, b], 5_000);
  socketOf(a).accept();
  const [reqA] = socketOf(a).reqs();

  vi.advanceTimersByTime(3_000);
  socketOf(a).push(["EOSE", reqA.id]);
  // 待ち時間（5 秒）を過ぎても、応答があったので「応答なし」にはしない
  vi.advanceTimersByTime(4_999);
  expect(outcome.done).toBeNull();
  vi.advanceTimersByTime(1);

  expect(outcome.done).toBe("complete");
  expect(outcome.reach).toEqual({ asked: [a, b], answered: [a] });
});

it("REQ を拒否（CLOSED）したリレーは待たない（残りのリレーが EOSE を返した時点で完了する）", () => {
  const a = "wss://once-mixed-a.example/";
  const b = "wss://once-mixed-b.example/";
  const outcome = run([a, b], 5_000);
  for (const url of [a, b]) socketOf(url).accept();
  const [reqA] = socketOf(a).reqs();
  const [reqB] = socketOf(b).reqs();

  socketOf(b).push(["CLOSED", reqB.id, "error: nope"]);
  expect(outcome.done).toBeNull();
  socketOf(a).push(["EOSE", reqA.id]);

  expect(outcome.done).toBe("complete");
  expect(outcome.reach).toEqual({ asked: [a, b], answered: [a] });
});

it("張り直しを待っていて REQ を送れていないリレーは待たない（残りが EOSE を返した時点で完了する）", () => {
  const a = "wss://once-backoff-a.example/";
  const b = "wss://once-backoff-b.example/";
  // b は直前に接続に失敗していて、次の接続まで待っている
  const earlier = run([b], 100);
  socketOf(b).drop();
  vi.advanceTimersByTime(100);
  expect(earlier.done).toBe("error");

  const outcome = run([a, b], 5_000);
  socketOf(a).accept();
  const [reqA] = socketOf(a).reqs();
  socketOf(a).push(["EOSE", reqA.id]);

  expect(outcome.done).toBe("complete");
  expect(outcome.reach).toEqual({ asked: [a, b], answered: [a] });
});

it("接頭辞の無い CLOSED で閉じられたリレーも待たない", () => {
  const a = "wss://once-plainclosed-a.example/";
  const b = "wss://once-plainclosed-b.example/";
  const outcome = run([a, b], 5_000);
  for (const url of [a, b]) socketOf(url).accept();
  const [reqA] = socketOf(a).reqs();
  const [reqB] = socketOf(b).reqs();

  socketOf(b).push(["CLOSED", reqB.id, ""]);
  socketOf(a).push(["EOSE", reqA.id]);

  expect(outcome.done).toBe("complete");
  expect(outcome.reach).toEqual({ asked: [a, b], answered: [a] });
});
