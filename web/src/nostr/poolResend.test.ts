import type { Filter } from "applesauce-core/helpers/filter";
import { finalizeEvent, generateSecretKey } from "nostr-tools/pure";
import type { Subscription } from "rxjs";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { ScriptedWebSocket } from "../test/scriptedWebSocket";
import {
  pauseRelays,
  pool,
  RECONNECT_MAX_MS,
  RESUBSCRIBE_CLOSED_MAX,
  RESUBSCRIBE_DELAY_MS,
  RESUBSCRIBE_STABLE_MS,
  reconnectWaitMs,
  resumeRelays,
  SINCE_MARGIN_SEC,
  subscribeTo,
  wakeRelays,
} from "./pool";

// [#1115] 張ったままの購読の張り直し（applesauce-relay の実物 + 偽の WebSocket）:
// AUTH の成立後・再接続の待ち・リレーが黙って終えた購読

const NOW = 1_700_000_000;
let subscription: Subscription | undefined;

beforeEach(() => {
  vi.stubGlobal("WebSocket", ScriptedWebSocket);
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "setInterval", "clearInterval", "Date"] });
  vi.setSystemTime(NOW * 1000);
});

afterEach(() => {
  subscription?.unsubscribe();
  subscription = undefined;
  resumeRelays();
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

function socketOf(url: string): ScriptedWebSocket {
  const socket = ScriptedWebSocket.latest(url);
  if (!socket) throw new Error(`no socket for ${url}`);
  return socket;
}

function event(kind: number, createdAt: number) {
  return finalizeEvent({ kind, created_at: createdAt, tags: [], content: "x" }, generateSecretKey());
}

/** url へ購読を張って接続を確立する。戻り値は接続と REQ の id */
function open(url: string, filters: Filter[]) {
  subscription = subscribeTo([url], filters).subscribe();
  const socket = socketOf(url);
  socket.accept();
  const [req] = socket.reqs();
  return { socket, id: req.id };
}

/** AUTH が成立したことにする（relayAuth.ts が relay.authenticate() した結果と同じ状態） */
function authenticate(url: string) {
  pool.relay(url).authenticationResponse$.next({ ok: true, from: url });
}

describe("AUTH が成立した後の張り直し", () => {
  it("EOSE まで受けて受信記録もある通常の購読は、送り直さない（全量を取り直さない）", () => {
    const url = "wss://auth-normal.example/";
    const { socket, id } = open(url, [{ kinds: [1], limit: 100 }]);
    socket.push(["EVENT", id, event(1, NOW - 100)]);
    socket.push(["EOSE", id]);

    authenticate(url);
    expect(socket.reqs()).toHaveLength(1);
  });

  it("kind:4 / 1059 を含む REQ は送り直す。DM のフィルタは since 無し、ほかのフィルタは since を付けたまま", () => {
    const url = "wss://auth-dm.example/";
    const filters = [
      { kinds: [1], limit: 100 },
      { kinds: [4], "#p": ["me"] },
      { kinds: [1059], "#p": ["me"] },
    ];
    const { socket, id } = open(url, filters);
    socket.push(["EVENT", id, event(1, NOW - 100)]);
    socket.push(["EOSE", id]);

    authenticate(url);
    expect(socket.reqs()).toEqual([
      { id, filters },
      {
        id,
        filters: [{ kinds: [1], limit: 100, since: NOW - 100 - SINCE_MARGIN_SEC }, filters[1], filters[2]],
      },
    ]);
  });

  it("受信記録の無い REQ（1 件も届いていない・EOSE の前）は、全量のまま送り直す", () => {
    const empty = "wss://auth-empty.example/";
    const filters = [{ kinds: [1], limit: 100 }];
    const first = open(empty, filters);
    // AUTH の前は何も返さなかった
    first.socket.push(["EOSE", first.id]);
    authenticate(empty);
    expect(first.socket.reqs()).toEqual([
      { id: first.id, filters },
      { id: first.id, filters },
    ]);
    subscription?.unsubscribe();

    // 最初の取得の途中（新しい順に届いている最中）: since を付けて送り直すと、古い側を取りこぼす
    const midway = "wss://auth-midway.example/";
    const second = open(midway, filters);
    second.socket.push(["EVENT", second.id, event(1, NOW - 100)]);
    authenticate(midway);
    expect(second.socket.reqs()).toEqual([
      { id: second.id, filters },
      { id: second.id, filters },
    ]);
  });

  it("AUTH の前に auth-required で閉じられた REQ は、成立後に 1 回だけ送り直す（受信記録があれば since 差分のまま）", async () => {
    const url = "wss://auth-required.example/";
    const filters = [{ kinds: [1], limit: 100 }];
    const { socket: first, id } = open(url, filters);
    first.push(["CLOSED", id, "auth-required: please authenticate"]);
    expect(first.reqs()).toHaveLength(1);
    authenticate(url);
    // 初めての接続: 受信記録が無いので全量
    expect(first.reqs()).toEqual([
      { id, filters },
      { id, filters },
    ]);
    first.push(["EVENT", id, event(1, NOW - 100)]);
    first.push(["EOSE", id]);

    // つなぎ直し: since 差分で送る → また auth-required で閉じられる → 成立後も since 差分のまま 1 回だけ
    first.drop();
    await vi.advanceTimersByTimeAsync(2_000);
    const second = socketOf(url);
    expect(second).not.toBe(first);
    second.accept();
    const diff = [{ kinds: [1], limit: 100, since: NOW - 100 - SINCE_MARGIN_SEC }];
    expect(second.reqs()).toEqual([{ id, filters: diff }]);
    second.push(["CLOSED", id, "auth-required: please authenticate"]);
    authenticate(url);
    expect(second.reqs()).toEqual([
      { id, filters: diff },
      { id, filters: diff },
    ]);
  });
});

describe("再接続", () => {
  it("EOSE まで受けたリレーには since 差分で、最初の取得の途中だったリレーには全量で張り直す", async () => {
    const done = "wss://reconnect-done.example/";
    const midway = "wss://reconnect-midway.example/";
    const filters = [{ kinds: [1], limit: 100 }];
    subscription = subscribeTo([done, midway], filters).subscribe();
    for (const url of [done, midway]) socketOf(url).accept();
    const [doneReq] = socketOf(done).reqs();
    const [midwayReq] = socketOf(midway).reqs();
    socketOf(done).push(["EVENT", doneReq.id, event(1, NOW - 100)]);
    socketOf(done).push(["EOSE", doneReq.id]);
    socketOf(midway).push(["EVENT", midwayReq.id, event(1, NOW - 100)]);
    const before = [socketOf(done), socketOf(midway)];

    for (const socket of before) socket.drop();
    await vi.advanceTimersByTimeAsync(2_000);
    expect(socketOf(done)).not.toBe(before[0]);
    expect(socketOf(midway)).not.toBe(before[1]);
    for (const url of [done, midway]) socketOf(url).accept();
    expect(
      socketOf(done)
        .reqs()
        .map((r) => r.filters),
    ).toEqual([[{ kinds: [1], limit: 100, since: NOW - 100 - SINCE_MARGIN_SEC }]]);
    expect(
      socketOf(midway)
        .reqs()
        .map((r) => r.filters),
    ).toEqual([filters]);
  });

  it("待ちは 1.5^回数 秒で、30 秒で頭打ち（applesauce の既定は 300 秒まで伸びる）", () => {
    expect(reconnectWaitMs(0)).toBe(1_000);
    expect(reconnectWaitMs(2)).toBe(2_250);
    expect(reconnectWaitMs(8)).toBeLessThan(RECONNECT_MAX_MS);
    expect(reconnectWaitMs(9)).toBe(RECONNECT_MAX_MS);
    expect(reconnectWaitMs(40)).toBe(RECONNECT_MAX_MS);
  });

  it("接続の失敗が続いたあとも、30 秒以内にまた試す", async () => {
    const url = "wss://reconnect-cap.example/";
    open(url, [{ kinds: [1], limit: 100 }]);
    // 長いオフライン: つなごうとしては失敗する、を 15 回
    for (let i = 0; i < 15; i++) {
      socketOf(url).drop();
      await vi.advanceTimersByTimeAsync(RECONNECT_MAX_MS);
    }
    const last = socketOf(url);
    last.drop();
    await vi.advanceTimersByTimeAsync(RECONNECT_MAX_MS - 1);
    expect(socketOf(url)).toBe(last);
    await vi.advanceTimersByTimeAsync(1);
    expect(socketOf(url)).not.toBe(last);
  });

  it("wakeRelays() で、待ちを打ち切ってすぐ試す", async () => {
    const url = "wss://reconnect-wake.example/";
    open(url, [{ kinds: [1], limit: 100 }]);
    for (let i = 0; i < 15; i++) {
      socketOf(url).drop();
      await vi.advanceTimersByTimeAsync(RECONNECT_MAX_MS);
    }
    const last = socketOf(url);
    last.drop();
    await vi.advanceTimersByTimeAsync(1_000);
    expect(socketOf(url)).toBe(last);

    wakeRelays();
    await vi.advanceTimersByTimeAsync(0);
    const next = socketOf(url);
    expect(next).not.toBe(last);
    next.accept();
    expect(next.reqs()).toHaveLength(1);
  });
});

describe("リレーが購読を黙って終えたとき", () => {
  const filters = [{ kinds: [1], limit: 100 }];

  it("WebSocket を正常終了（Close フレーム）で閉じられても、間を置いて since 差分で張り直す", async () => {
    const url = "wss://clean-close.example/";
    const { socket: first, id } = open(url, filters);
    first.push(["EVENT", id, event(1, NOW - 100)]);
    first.push(["EOSE", id]);

    first.shut();
    await vi.advanceTimersByTimeAsync(RESUBSCRIBE_DELAY_MS - 1);
    expect(socketOf(url)).toBe(first);
    await vi.advanceTimersByTimeAsync(1);
    const second = socketOf(url);
    expect(second).not.toBe(first);
    second.accept();
    expect(second.reqs()).toEqual([
      { id, filters: [{ kinds: [1], limit: 100, since: NOW - 100 - SINCE_MARGIN_SEC }] },
    ]);
    // つなぎ直した接続でも、リレーからの AUTH の要求を受け取れている
    second.push(["AUTH", "challenge-after-close"]);
    expect(pool.relay(url).challenge).toBe("challenge-after-close");
  });

  it("すぐ閉じるリレーには、待ちを倍にしながら（30 秒まで）張り直す。長く続いた購読のあとは最初の待ちに戻す", async () => {
    const url = "wss://clean-close-loop.example/";
    open(url, filters);
    let waits = 0;
    /** 閉じられてから、次の接続が作られるまでの時間（ms） */
    const closeAndWait = async () => {
      const socket = socketOf(url);
      socket.accept();
      socket.shut();
      const from = Date.now();
      while (socketOf(url) === socket && Date.now() - from < 120_000) await vi.advanceTimersByTimeAsync(500);
      waits++;
      return Date.now() - from;
    };
    expect(await closeAndWait()).toBe(RESUBSCRIBE_DELAY_MS);
    expect(await closeAndWait()).toBe(RESUBSCRIBE_DELAY_MS * 2);
    expect(await closeAndWait()).toBe(RESUBSCRIBE_DELAY_MS * 4);
    expect(await closeAndWait()).toBe(RESUBSCRIBE_DELAY_MS * 8);
    expect(await closeAndWait()).toBe(RECONNECT_MAX_MS);
    expect(await closeAndWait()).toBe(RECONNECT_MAX_MS);
    expect(waits).toBe(6);

    // 張り直した購読が長く続いた: 次に閉じられたら最初の待ちから
    socketOf(url).accept();
    await vi.advanceTimersByTimeAsync(RESUBSCRIBE_STABLE_MS);
    expect(await closeAndWait()).toBe(RESUBSCRIBE_DELAY_MS);
  });

  it("接頭辞の無い CLOSED で閉じられた購読も、間を置いて張り直す", async () => {
    const url = "wss://plain-closed.example/";
    const { socket, id } = open(url, filters);
    socket.push(["CLOSED", id, ""]);
    expect(socket.reqs()).toHaveLength(1);
    await vi.advanceTimersByTimeAsync(RESUBSCRIBE_DELAY_MS);
    expect(socket.reqs()).toHaveLength(2);
    expect(socket.reqs()[1]).toEqual({ id, filters });
  });

  it("接続はそのままで REQ だけを続けて閉じられたら、決めた回数で諦める", async () => {
    const url = "wss://plain-closed-loop.example/";
    const { socket, id } = open(url, filters);
    for (let i = 0; i < RESUBSCRIBE_CLOSED_MAX + 3; i++) {
      socket.push(["CLOSED", id, ""]);
      await vi.advanceTimersByTimeAsync(RECONNECT_MAX_MS);
    }
    // 最初の 1 回 + 張り直し RESUBSCRIBE_CLOSED_MAX 回
    expect(socket.reqs()).toHaveLength(1 + RESUBSCRIBE_CLOSED_MAX);
  });

  it("購読をやめた後・一時停止中は張り直さない", async () => {
    const stopped = "wss://clean-close-stopped.example/";
    const first = open(stopped, filters);
    first.socket.shut();
    subscription?.unsubscribe();
    await vi.advanceTimersByTimeAsync(RECONNECT_MAX_MS);
    expect(socketOf(stopped)).toBe(first.socket);

    const paused = "wss://clean-close-paused.example/";
    const second = open(paused, filters);
    second.socket.shut();
    pauseRelays();
    await vi.advanceTimersByTimeAsync(RECONNECT_MAX_MS);
    expect(socketOf(paused)).toBe(second.socket);
    // 再開したら張り直す
    resumeRelays();
    expect(socketOf(paused)).not.toBe(second.socket);
  });
});
