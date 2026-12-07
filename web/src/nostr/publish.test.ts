import { act, renderHook } from "@testing-library/react";
import type { PublishResponse } from "applesauce-relay/types";
import { IDBFactory, IDBKeyRange } from "fake-indexeddb";
import { nsecEncode } from "nostr-tools/nip19";
import {
  finalizeEvent,
  generateSecretKey,
  getPublicKey,
  type NostrEvent,
  verifyEvent,
} from "nostr-tools/pure";
import { Subject } from "rxjs";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createDatabase, type NostrismDb, type PublishQueueRow } from "../db/schema";
import { SEARCH_RELAYS } from "../lib/columnRequest";
import { useSession } from "../signer/session";
import { installTestVault, resetSession } from "../test/fakeNostr";
import { createTestSigner } from "../test/fakeSigner";
import { connectedRelayUrls, connections$, needsAuthForPublish, pool, type RelayConnections } from "./pool";
import {
  discardUnsent,
  enqueueSigned,
  isAccepted,
  PublishError,
  publishEvent,
  resetPublishQueueForTest,
  retryUnsent,
  retryUnsentNow,
  setPublishAccount,
  shouldAutoRetry,
  startPublishQueue,
  unconfirmed$,
  unsent$,
  useIsUnsent,
  withClientTag,
} from "./publish";
import type { Signer } from "./signer";
import { addVerified, eventStore, loadDeletionMemory, resetDeletionMemoryForTest } from "./store";

// リレーには繋がず、送信ごとに Subject を返す（OK はテストから流す）
vi.mock("./pool", async () => {
  const { Subject } = await import("rxjs");
  return {
    pool: { event: vi.fn() },
    writeRelays: () => ["wss://r1", "wss://r2"],
    connectedRelayUrls: vi.fn(() => []),
    needsAuthForPublish: vi.fn(() => false),
    connections$: new Subject(),
  };
});

const RELAYS = ["wss://r1", "wss://r2"];

let sends: { relays: string[]; event: NostrEvent; responses: Subject<PublishResponse> }[] = [];
let signer: Signer;
let secretKey: Uint8Array;
let me: string;
let notices = 0;
let noticeSub: { unsubscribe(): void } | null = null;
const databases: NostrismDb[] = [];

beforeEach(() => {
  sends = [];
  vi.mocked(pool.event).mockReset();
  vi.mocked(pool.event).mockImplementation((relays, event) => {
    const responses = new Subject<PublishResponse>();
    sends.push({ relays: relays as string[], event, responses });
    return responses;
  });
  vi.mocked(connectedRelayUrls).mockReset().mockReturnValue([]);
  vi.mocked(needsAuthForPublish).mockReset().mockReturnValue(false);
  ({ signer, pubkey: me, secretKey } = createTestSigner());
  useSession.setState({ status: "in", method: "nip07", pubkey: me });
  notices = 0;
  noticeSub = unconfirmed$.subscribe(() => {
    notices++;
  });
  // fake-indexeddb は setImmediate で進むので、それは本物のまま残す
  vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "setInterval", "clearInterval", "Date"] });
});

afterEach(() => {
  noticeSub?.unsubscribe();
  resetPublishQueueForTest();
  resetDeletionMemoryForTest();
  vi.useRealTimers();
  vi.restoreAllMocks();
  useSession.setState({ status: "loading", method: null, pubkey: null });
  for (const database of databases.splice(0)) database.close();
});

async function openDb(): Promise<NostrismDb> {
  const database = createDatabase({
    name: `pq-${crypto.randomUUID()}`,
    indexedDB: new IDBFactory(),
    IDBKeyRange,
  });
  await database.open();
  databases.push(database);
  return database;
}

function note(content = "hi"): { kind: number; content: string; tags: string[][] } {
  return { kind: 1, content, tags: [] };
}

function unsentHas(id: string): boolean {
  return unsent$.getValue().has(id);
}

function signedBy(key: Uint8Array, content: string): NostrEvent {
  return finalizeEvent({ kind: 1, created_at: 1_800_000_000, tags: [], content }, key);
}

/** from 番目以降に送ったイベントの id（DB の読み出し順に依らないよう並べ替える） */
function sentIds(from: number): string[] {
  return sends
    .slice(from)
    .map((s) => s.event.id)
    .sort();
}

function idsOf(events: NostrEvent[]): string[] {
  return events.map((e) => e.id).sort();
}

function rowOf(event: NostrEvent, attempts: number): PublishQueueRow {
  return {
    eventId: event.id,
    payload: event,
    createdAt: event.created_at,
    attempts,
    relays: null,
    refId: null,
  };
}

describe("純関数", () => {
  it("withClientTag: 対象 kind は末尾に client タグ、対象外・既存はそのまま、引数は書き換えない", () => {
    for (const kind of [1, 6, 16, 7, 42, 1111]) {
      expect(withClientTag({ kind, content: "", tags: [["t", "x"]] }).tags).toEqual([
        ["t", "x"],
        ["client", "Nostrism"],
      ]);
    }
    for (const kind of [0, 3, 5, 1984, 10002]) {
      expect(withClientTag({ kind, content: "", tags: [["p", "x"]] }).tags).toEqual([["p", "x"]]);
    }
    expect(withClientTag({ kind: 1, content: "", tags: [["client", "X"]] }).tags).toEqual([["client", "X"]]);
    const tags = [["t", "a"]];
    const draft = { kind: 1, content: "", tags };
    withClientTag(draft);
    expect(draft.tags).toBe(tags);
    expect(tags).toEqual([["t", "a"]]);
  });

  it("isAccepted: ok か duplicate: だけが受理", () => {
    expect(isAccepted(true)).toBe(true);
    expect(isAccepted(false, "duplicate: have it")).toBe(true);
    expect(isAccepted(false, "  duplicate:x")).toBe(true);
    expect(isAccepted(false, "blocked: spam")).toBe(false);
    expect(isAccepted(false)).toBe(false);
  });

  it("shouldAutoRetry: 1〜4 だけ", () => {
    expect([0, 1, 4, 5].map(shouldAutoRetry)).toEqual([false, true, true, false]);
  });
});

describe("publishEvent", () => {
  it("署名してストアに入れ、DB に attempts 0 で積み、設定リレーへ 1 回送る", async () => {
    const database = await openDb();
    await startPublishQueue({ database });

    const signed = await publishEvent(note(), { signer });

    expect(signed.pubkey).toBe(me);
    expect(signed.tags).toEqual([["client", "Nostrism"]]);
    expect(eventStore.getEvent(signed.id)).toBeDefined();
    expect(await database.publishQueue.get(signed.id)).toMatchObject({
      attempts: 0,
      relays: null,
      refId: null,
    });
    expect(pool.event).toHaveBeenCalledTimes(1);
    expect(pool.event).toHaveBeenCalledWith(RELAYS, signed);
  });

  it("既定の発行先: write に無い接続中のリレーにも送る（重複は除く、#582）", async () => {
    vi.mocked(connectedRelayUrls).mockReturnValue(["wss://r2", "wss://read-only"]);
    await startPublishQueue({ database: null });
    await publishEvent(note(), { signer });
    expect(sends[0].relays).toEqual(["wss://r1", "wss://r2", "wss://read-only"]);
  });

  it("既定の発行先: 検索専用リレーが接続中でも送らない（#582）", async () => {
    vi.mocked(connectedRelayUrls).mockReturnValue([...SEARCH_RELAYS]);
    await startPublishQueue({ database: null });
    await publishEvent(note(), { signer });
    expect(sends[0].relays).toEqual(RELAYS);
  });

  it("既定の発行先: AUTH を要求していてまだ認証できていないリレーには送らない（#582）", async () => {
    vi.mocked(connectedRelayUrls).mockReturnValue(["wss://auth-only"]);
    vi.mocked(needsAuthForPublish).mockImplementation((url) => url === "wss://auth-only");
    await startPublishQueue({ database: null });
    await publishEvent(note(), { signer });
    expect(sends[0].relays).toEqual(RELAYS);
  });

  it("opts.relays の明示指定があれば write ∪ 接続中は使わずそれだけへ送る（#582）", async () => {
    vi.mocked(connectedRelayUrls).mockReturnValue(["wss://read-only"]);
    await startPublishQueue({ database: null });
    await publishEvent(note(), { signer, relays: ["wss://x"] });
    expect(sends[0].relays).toEqual(["wss://x"]);
  });

  it.each([[{ ok: true, from: "wss://r1" }], [{ ok: false, message: "duplicate: x", from: "wss://r2" }]])(
    "OK %o で受理 = 行が消え、未送信にならず、トーストも出ない",
    async (response) => {
      const database = await openDb();
      await startPublishQueue({ database });
      const signed = await publishEvent(note(), { signer });

      sends[0].responses.next(response);

      expect(await database.publishQueue.get(signed.id)).toBeUndefined();
      vi.advanceTimersByTime(10_000);
      expect(unsentHas(signed.id)).toBe(false);
      expect(notices).toBe(0);
      // メモリにも無い（再送しても送らない）
      retryUnsentNow(signed.id);
      expect(pool.event).toHaveBeenCalledTimes(1);
    },
  );

  it("拒否（blocked）だけなら受理しない", async () => {
    await startPublishQueue({ database: null });
    const signed = await publishEvent(note(), { signer });
    sends[0].responses.next({ ok: false, message: "blocked: spam", from: "wss://r1" });
    vi.advanceTimersByTime(10_000);
    expect(unsentHas(signed.id)).toBe(true);
  });

  it("10 秒で受理が無ければ attempts 1・未送信・トースト 1 回。トーストは 30 秒に 1 回まで", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    const first = await publishEvent(note("1"), { signer });

    vi.advanceTimersByTime(9_999);
    expect(unsentHas(first.id)).toBe(false);
    vi.advanceTimersByTime(1);
    expect((await database.publishQueue.get(first.id))?.attempts).toBe(1);
    expect(unsentHas(first.id)).toBe(true);
    expect(notices).toBe(1);

    const second = await publishEvent(note("2"), { signer });
    vi.advanceTimersByTime(10_000);
    expect(unsentHas(second.id)).toBe(true);
    expect(notices).toBe(1);

    vi.advanceTimersByTime(30_000);
    await publishEvent(note("3"), { signer });
    vi.advanceTimersByTime(10_000);
    expect(notices).toBe(2);
  });

  it("自分のイベントがリレーから返ってきたら（エコー）10 秒を待たずに受理", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    const signed = await publishEvent(note(), { signer });

    eventStore.add({ ...signed }, "wss://r1");

    expect(await database.publishQueue.get(signed.id)).toBeUndefined();
    vi.advanceTimersByTime(10_000);
    expect(unsentHas(signed.id)).toBe(false);
    expect(notices).toBe(0);
  });

  it("opts.relays を送り先と行に使う", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    const signed = await publishEvent(note(), { signer, relays: ["wss://x"] });
    expect(sends[0].relays).toEqual(["wss://x"]);
    expect((await database.publishQueue.get(signed.id))?.relays).toEqual(["wss://x"]);
  });

  it("署名中に中止されたら aborted。積まず・送らない", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    let release: () => void = () => {};
    const slow: Signer = {
      ...signer,
      signEvent: (unsigned) =>
        new Promise((resolve) => {
          release = () => resolve(finalizeEvent(unsigned, secretKey));
        }),
    };
    const controller = new AbortController();
    const pending = publishEvent(note(), { signer: slow, signal: controller.signal });
    controller.abort();
    release();

    await expect(pending).rejects.toMatchObject({ name: "PublishError", reason: "aborted" });
    expect(pool.event).not.toHaveBeenCalled();
    expect(await database.publishQueue.count()).toBe(0);
  });

  it("署名者の例外・別の鍵の署名は sign-failed、未ログインで署名者なしは no-signer", async () => {
    await startPublishQueue({ database: null });
    const failing: Signer = {
      ...signer,
      signEvent: async () => {
        throw new Error("rejected");
      },
    };
    await expect(publishEvent(note(), { signer: failing })).rejects.toMatchObject({ reason: "sign-failed" });

    const other = createTestSigner().signer;
    await expect(publishEvent(note(), { signer: other })).rejects.toMatchObject({ reason: "sign-failed" });

    useSession.setState({ status: "out", method: null, pubkey: null });
    const noSigner = publishEvent(note());
    await expect(noSigner).rejects.toBeInstanceOf(PublishError);
    await expect(noSigner).rejects.toMatchObject({ reason: "no-signer" });
    expect(pool.event).not.toHaveBeenCalled();
  });

  it("秘密鍵（nsec）でログイン中はセッションの署名者（保管庫の鍵）で署名して送る", async () => {
    await installTestVault();
    try {
      await useSession.getState().loginWithNsec(nsecEncode(secretKey));
      await startPublishQueue({ database: null });

      const signed = await publishEvent(note("nsec"));

      expect(signed.pubkey).toBe(me);
      expect(verifyEvent(signed)).toBe(true);
      expect(sends.map((s) => s.event.id)).toEqual([signed.id]);
    } finally {
      resetSession();
    }
  });
});

describe("再送", () => {
  async function startWith(rows: PublishQueueRow[]): Promise<NostrismDb> {
    const database = await openDb();
    await database.publishQueue.bulkPut(rows);
    await startPublishQueue({ database });
    return database;
  }

  it("retryUnsent: 自分の attempts 1〜4 を同じイベントで送り直す（5 は送らない）。30 秒に 1 回まで", async () => {
    const events = [1, 2, 3, 4, 5].map((n) => signedBy(secretKey, `r${n}`));
    await startWith(events.map((e, i) => rowOf(e, i + 1)));
    expect(pool.event).not.toHaveBeenCalled();

    setPublishAccount(me);
    expect(sentIds(0)).toEqual(idsOf(events.slice(0, 4)));
    expect(sends.every((s) => s.relays.join() === RELAYS.join())).toBe(true);

    // 10 秒で未受理（attempts 2〜5 に）→ 30 秒経つまでは送らない
    vi.advanceTimersByTime(10_000);
    retryUnsent();
    expect(pool.event).toHaveBeenCalledTimes(4);
    vi.advanceTimersByTime(20_000);
    retryUnsent();
    expect(sentIds(4)).toEqual(idsOf(events.slice(0, 3)));
  });

  it("retryUnsentNow は attempts 5 でも送る", async () => {
    const event = signedBy(secretKey, "max");
    await startWith([rowOf(event, 5)]);
    setPublishAccount(me);
    expect(pool.event).not.toHaveBeenCalled();

    retryUnsentNow(event.id);
    expect(sends.map((s) => s.event.id)).toEqual([event.id]);
  });

  it("startPublishQueue: DB の行をストアに出し、attempts 0 を 1 に。アカウントを決めると他人の行を消し、自分の行を送る", async () => {
    const otherKey = generateSecretKey();
    const mine0 = signedBy(secretKey, "a0");
    const mine2 = signedBy(secretKey, "a2");
    const others = signedBy(otherKey, "o1");
    const database = await startWith([rowOf(mine0, 0), rowOf(mine2, 2), rowOf(others, 1)]);

    for (const e of [mine0, mine2, others]) expect(eventStore.getEvent(e.id)).toBeDefined();
    expect((await database.publishQueue.get(mine0.id))?.attempts).toBe(1);
    expect(unsentHas(mine0.id) && unsentHas(mine2.id) && unsentHas(others.id)).toBe(true);

    setPublishAccount(me);
    expect(await database.publishQueue.get(others.id)).toBeUndefined();
    expect(unsentHas(others.id)).toBe(false);
    expect(getPublicKey(otherKey)).not.toBe(me);
    expect(sentIds(0)).toEqual(idsOf([mine0, mine2]));
  });

  it("開始前に発行した行は開始後に DB へ書く", async () => {
    const signed = await publishEvent(note(), { signer });
    const database = await openDb();
    await startPublishQueue({ database });
    expect(await database.publishQueue.get(signed.id)).toMatchObject({ attempts: 0 });
  });

  it("DB が無くても発行・受理が動く", async () => {
    await startPublishQueue({ database: null });
    const signed = await publishEvent(note(), { signer });
    sends[0].responses.next({ ok: true, from: "wss://r1" });
    retryUnsentNow(signed.id);
    expect(pool.event).toHaveBeenCalledTimes(1);
  });

  it("再接続（connected の増加）・復帰（visible）・online で再送する（30 秒に 1 回まで）", async () => {
    const event = signedBy(secretKey, "retry");
    await startWith([rowOf(event, 1)]);
    setPublishAccount(me);
    expect(pool.event).toHaveBeenCalledTimes(1);
    const connections = connections$ as unknown as Subject<RelayConnections>;

    vi.advanceTimersByTime(30_000);
    connections.next({ connected: 0, total: 2 });
    expect(pool.event).toHaveBeenCalledTimes(1);
    connections.next({ connected: 1, total: 2 });
    expect(pool.event).toHaveBeenCalledTimes(2);

    vi.advanceTimersByTime(30_000);
    vi.spyOn(document, "visibilityState", "get").mockReturnValue("visible");
    document.dispatchEvent(new Event("visibilitychange"));
    expect(pool.event).toHaveBeenCalledTimes(3);
    window.dispatchEvent(new Event("online"));
    expect(pool.event).toHaveBeenCalledTimes(3);

    vi.advanceTimersByTime(30_000);
    window.dispatchEvent(new Event("online"));
    expect(pool.event).toHaveBeenCalledTimes(4);
  });

  it("discardUnsent は署名済みイベントを返し、行と手元の投稿を消す。無い id は null", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    const signed = await publishEvent(note("戻す"), { signer });

    expect(discardUnsent(signed.id)).toBe(signed);
    expect(eventStore.getEvent(signed.id)).toBeUndefined();
    expect(await database.publishQueue.get(signed.id)).toBeUndefined();
    expect(discardUnsent(signed.id)).toBeNull();
  });
});

describe("[#1104] 削除した投稿・リアクションを送信キューから外す", () => {
  function deletionOf(target: NostrEvent): { kind: number; content: string; tags: string[][] } {
    return {
      kind: 5,
      content: "",
      tags: [
        ["e", target.id],
        ["k", String(target.kind)],
      ],
    };
  }

  it("未受理の行がある投稿を削除（kind:5 を発行）すると、行が消えて再送の対象にならない", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    setPublishAccount(me);
    const signed = await publishEvent(note("消す"), { signer });
    vi.advanceTimersByTime(10_000);
    expect(unsentHas(signed.id)).toBe(true);
    expect((await database.publishQueue.get(signed.id))?.attempts).toBe(1);

    const deletion = await publishEvent(deletionOf(signed), { signer });

    expect(unsentHas(signed.id)).toBe(false);
    expect(await database.publishQueue.get(signed.id)).toBeUndefined();
    // kind:5 は発行する（一部のリレーには届いているかもしれない）
    expect(sends.map((s) => s.event.id)).toEqual([signed.id, deletion.id]);

    // kind:5 も未受理になった後の再送（自動・手動）で、消した投稿は送らない
    vi.advanceTimersByTime(30_000);
    retryUnsent();
    retryUnsentNow(signed.id);
    expect(sends.map((s) => s.event.id)).toEqual([signed.id, deletion.id, deletion.id]);
  });

  it("送信中（受理待ち）の行も外し、送信を打ち切る。未送信にもしない", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    const signed = await publishEvent(note("送信中に消す"), { signer });
    expect(sends[0].responses.observed).toBe(true);

    await publishEvent(deletionOf(signed), { signer });

    expect(sends[0].responses.observed).toBe(false);
    expect(await database.publishQueue.get(signed.id)).toBeUndefined();
    vi.advanceTimersByTime(10_000);
    expect(unsentHas(signed.id)).toBe(false);
    expect(await database.publishQueue.get(signed.id)).toBeUndefined();
  });

  it("未受理のリアクション（kind:7）の取り消しも同じ", async () => {
    await startPublishQueue({ database: null });
    setPublishAccount(me);
    const reaction = await publishEvent({ kind: 7, content: "+", tags: [["e", "a".repeat(64)]] }, { signer });
    vi.advanceTimersByTime(10_000);
    expect(unsentHas(reaction.id)).toBe(true);

    await publishEvent(deletionOf(reaction), { signer });

    expect(unsentHas(reaction.id)).toBe(false);
    vi.advanceTimersByTime(30_000);
    retryUnsent();
    expect(sends.filter((s) => s.event.id === reaction.id)).toHaveLength(1);
  });

  it("ほかの端末で出した自分の kind:5 を受け取ったときも外す。他人の kind:5 では外さない", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    const signed = await publishEvent(note("ほかの端末で消す"), { signer });
    vi.advanceTimersByTime(10_000);
    expect(unsentHas(signed.id)).toBe(true);

    const template = { ...deletionOf(signed), created_at: signed.created_at + 1 };
    addVerified(finalizeEvent(template, generateSecretKey()), "wss://r1");
    expect(unsentHas(signed.id)).toBe(true);
    expect(await database.publishQueue.get(signed.id)).toBeDefined();

    addVerified(finalizeEvent(template, secretKey), "wss://r1");
    expect(unsentHas(signed.id)).toBe(false);
    expect(await database.publishQueue.get(signed.id)).toBeUndefined();
  });

  it("起動時の復元: 削除の記憶にある行は捨てる（ストアに出さず、DB から消し、送らない）", async () => {
    const deleted = signedBy(secretKey, "消したはず");
    const kept = signedBy(secretKey, "残す");
    loadDeletionMemory([{ id: deleted.id }], []);
    const database = await openDb();
    await database.publishQueue.bulkPut([rowOf(deleted, 1), rowOf(kept, 1)]);

    await startPublishQueue({ database });

    expect(await database.publishQueue.get(deleted.id)).toBeUndefined();
    expect(await database.publishQueue.get(kept.id)).toBeDefined();
    expect(unsentHas(deleted.id)).toBe(false);
    expect(eventStore.getEvent(deleted.id)).toBeUndefined();

    setPublishAccount(me);
    retryUnsentNow(deleted.id);
    expect(sends.map((s) => s.event.id)).toEqual([kept.id]);
  });
});

describe("enqueueSigned（DM の gift wrap）", () => {
  /** 使い捨て鍵で署名した gift wrap の代わり（payload.pubkey は自分ではない） */
  function wrapEvent(content = "wrap"): NostrEvent {
    return finalizeEvent(
      { kind: 1059, created_at: 1_700_000_000, tags: [["p", me]], content },
      generateSecretKey(),
    );
  }

  it("EventStore に入れず、owner・relays・refId 付きで積んで relays へ送る。refId で未送信・再送を引ける", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    const wrap = wrapEvent();

    await enqueueSigned(wrap, { relays: ["wss://dm"], refId: "rumor-1", notify: true });

    expect(eventStore.getEvent(wrap.id)).toBeUndefined();
    expect(await database.publishQueue.get(wrap.id)).toMatchObject({
      eventId: wrap.id,
      payload: { id: wrap.id, pubkey: wrap.pubkey, created_at: wrap.created_at, sig: wrap.sig },
      createdAt: Math.floor(Date.now() / 1000),
      attempts: 0,
      relays: ["wss://dm"],
      refId: "rumor-1",
      owner: me,
    });
    expect(sends.map((s) => [s.relays, s.event.id])).toEqual([[["wss://dm"], wrap.id]]);

    const { result } = renderHook(() => useIsUnsent("rumor-1"));
    expect(result.current).toBe(false);
    act(() => vi.advanceTimersByTime(10_000));
    expect(result.current).toBe(true);
    expect(unsentHas(wrap.id)).toBe(false);
    expect(notices).toBe(1);

    retryUnsentNow("rumor-1");
    expect(sends.map((s) => s.event.id)).toEqual([wrap.id, wrap.id]);
  });

  it("notify: false は受理を確認できなくてもトーストを出さない", async () => {
    await startPublishQueue({ database: null });
    await enqueueSigned(wrapEvent(), { relays: ["wss://dm"], refId: null, notify: false });
    vi.advanceTimersByTime(10_000);
    expect(notices).toBe(0);
  });

  it("retryUnsent の対象（payload.pubkey が自分でなくても）。setPublishAccount(me) では消えず、別アカウントで消える", async () => {
    const database = await openDb();
    await startPublishQueue({ database });
    const wrap = wrapEvent();
    await enqueueSigned(wrap, { relays: ["wss://dm"], refId: "rumor-2", notify: false });
    vi.advanceTimersByTime(10_000);
    expect(unsentHas("rumor-2")).toBe(true);

    setPublishAccount(me);
    expect(sends.map((s) => s.event.id)).toEqual([wrap.id, wrap.id]);
    expect(sends[1].relays).toEqual(["wss://dm"]);
    expect(unsentHas("rumor-2")).toBe(true);

    setPublishAccount(getPublicKey(generateSecretKey()));
    expect(unsentHas("rumor-2")).toBe(false);
    expect(await database.publishQueue.get(wrap.id)).toBeUndefined();
  });

  it("再起動（startPublishQueue）で復元して送り直す。EventStore には入れない。他のアカウントが積んだ行は消す", async () => {
    const mine = wrapEvent("mine");
    const others = wrapEvent("others");
    const database = await openDb();
    await database.publishQueue.bulkPut([
      { ...rowOf(mine, 0), relays: ["wss://dm"], refId: "rumor-3", owner: me },
      { ...rowOf(others, 1), relays: ["wss://dm"], refId: null, owner: getPublicKey(generateSecretKey()) },
    ]);
    setPublishAccount(me);
    await startPublishQueue({ database });

    expect(eventStore.getEvent(mine.id)).toBeUndefined();
    expect(eventStore.getEvent(others.id)).toBeUndefined();
    expect(await database.publishQueue.get(mine.id)).toMatchObject({ attempts: 1, owner: me });
    expect(await database.publishQueue.get(others.id)).toBeUndefined();
    expect(unsentHas("rumor-3")).toBe(true);
    expect(sends.map((s) => [s.relays, s.event.id])).toEqual([[["wss://dm"], mine.id]]);
  });

  it("relays が空なら TypeError、未ログインなら no-signer、署名が壊れていれば sign-failed。どれも積まない", async () => {
    await startPublishQueue({ database: null });
    const wrap = wrapEvent();
    await expect(enqueueSigned(wrap, { relays: [], refId: null, notify: true })).rejects.toBeInstanceOf(
      TypeError,
    );
    // 検証済みの印（シンボル）を持ち越さないよう JSON を経由する
    const forged: NostrEvent = { ...JSON.parse(JSON.stringify(wrapEvent())), content: "changed" };
    await expect(
      enqueueSigned(forged, { relays: ["wss://dm"], refId: null, notify: true }),
    ).rejects.toMatchObject({ name: "PublishError", reason: "sign-failed" });
    useSession.setState({ status: "out", method: null, pubkey: null });
    await expect(
      enqueueSigned(wrap, { relays: ["wss://dm"], refId: null, notify: true }),
    ).rejects.toMatchObject({ name: "PublishError", reason: "no-signer" });
    expect(pool.event).not.toHaveBeenCalled();
  });
});
