import { act, renderHook } from "@testing-library/react";
import { finalizeEvent, generateSecretKey, type NostrEvent } from "nostr-tools/pure";
import type { Subject } from "rxjs";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { SEARCH_RELAYS } from "../../lib/columnRequest";
import { buildSearchColumn } from "../../lib/columns";
import { type RelayProgress, requestOnce, subscribeProgress, subscribeTo } from "../../nostr/pool";
import { eventStore } from "../../nostr/store";
import { useColumnFeed } from "./useColumnFeed";

// [#1136] 検索カラム（検索リレーへ聞くカラム）の下限と遡りの起点

// リレーには繋がず、REQ ごとに Subject を返す（受信・EOSE・過去読みの返事はテストから流す）
vi.mock("../../nostr/pool", async () => {
  const { Subject } = await import("rxjs");
  const relays = ["wss://relay.example"];
  return {
    useReadRelays: () => relays,
    subscribe: vi.fn(() => new Subject<"EOSE">()),
    subscribeTo: vi.fn(() => new Subject<"EOSE">()),
    subscribeProgress: vi.fn(() => new Subject<RelayProgress>()),
    requestOnce: vi.fn(() => new Subject<NostrEvent>()),
    requestFrom: vi.fn(() => new Subject<number | "EOSE" | "TIMEOUT">()),
  };
});

vi.mock("../../nostr/outbox", async () => {
  const { Subject } = await import("rxjs");
  return { authorOutbox$: vi.fn(() => new Subject<RelayProgress>()) };
});

const SEARCH_RELAY = "wss://relay.nostr.band/";
const key = generateSecretKey();

// ストアはテストをまたいで残るので、探す語をテストごとに変える
let testNo = 0;
let word = "";
let SEARCH = buildSearchColumn([word], [], new Set(), 1);

beforeEach(() => {
  testNo++;
  word = `zzsearchword${testNo}x`;
  SEARCH = buildSearchColumn([word], [], new Set(), 1);
  vi.mocked(subscribeTo).mockClear();
  vi.mocked(subscribeProgress).mockClear();
  vi.mocked(requestOnce).mockClear();
});

afterEach(() => {
  vi.useRealTimers();
});

let seq = 0;
/** 語を含む投稿（本文は 1 件ずつ変える） */
function hit(createdAt: number): NostrEvent {
  seq++;
  return finalizeEvent({ kind: 1, created_at: createdAt, tags: [], content: `${word} の話 ${seq}` }, key);
}

/** 別の経路（ほかのカラム・スレッド・引用元の取得）でストアに入る */
function arriveElsewhere(...events: NostrEvent[]) {
  act(() => {
    for (const event of events) eventStore.add(event);
  });
}

/** このカラムの購読（検索リレーへの REQ）で届く。pool は偽物なので、ストアへはここで入れる */
function arriveFromSearch(...events: NostrEvent[]) {
  const progress = vi.mocked(subscribeProgress).mock.results.at(-1)?.value as
    | Subject<RelayProgress>
    | undefined;
  act(() => {
    for (const event of events) {
      eventStore.add(event);
      progress?.next({ type: "EVENT", from: SEARCH_RELAY, createdAt: event.created_at });
    }
  });
}

/** n 番目の遡りの要求（requestOnce）のフィルタと、返事を流す Subject */
function olderRequest(n: number) {
  const { calls, results } = vi.mocked(requestOnce).mock;
  return {
    relays: calls[n]?.[0],
    filters: calls[n]?.[1],
    reply: results[n]?.value as Subject<NostrEvent>,
  };
}

const ids = (events: readonly NostrEvent[]) => events.map((e) => e.id);

it("別の経路で入った古い投稿は並べず、遡りの until はこのカラムの REQ で受けた最古の時刻にする", () => {
  // 語を含む古い投稿が、別の経路で先に入っている
  const foreignOld = hit(1_000);
  arriveElsewhere(foreignOld);
  const { result } = renderHook(() => useColumnFeed(SEARCH));

  const results = [hit(5_000), hit(4_500), hit(4_000)];
  arriveFromSearch(...results);
  expect(ids(result.current.events)).toEqual(ids(results));

  // 遡りは、いま出ている最古（= このカラムで受けた最古）から。別の経路の 1_000 を起点にしない
  act(() => result.current.loadOlder());
  expect(vi.mocked(requestOnce)).toHaveBeenCalledTimes(1);
  expect(olderRequest(0).relays).toEqual(SEARCH_RELAYS);
  expect(olderRequest(0).filters).toEqual([{ kinds: [1], search: word, limit: 300, until: 4_000 }]);
  expect(result.current.loadingOlder).toBe(true);

  // 遡りで届いた分だけ下限が下がる
  const older = [hit(3_500), hit(3_000)];
  act(() => {
    for (const event of older) {
      eventStore.add(event);
      olderRequest(0).reply.next(event);
    }
    olderRequest(0).reply.complete();
  });
  expect(result.current.loadingOlder).toBe(false);
  expect(ids(result.current.events)).toEqual(ids([...results, ...older]));

  // 次の遡りは、遡りで受けた最古から
  act(() => result.current.loadOlder());
  expect(olderRequest(1).filters).toEqual([{ kinds: [1], search: word, limit: 300, until: 3_000 }]);

  // 取れた範囲が別の経路の投稿の時刻に届いたら、その投稿も並ぶ（間が抜けていない）
  const oldest = hit(900);
  act(() => {
    eventStore.add(oldest);
    olderRequest(1).reply.next(oldest);
    olderRequest(1).reply.complete();
  });
  expect(ids(result.current.events)).toEqual(ids([...results, ...older, foreignOld, oldest]));
});

it("別の経路で入った投稿でも、このカラムで受けた範囲より新しいものは並べる", () => {
  const { result } = renderHook(() => useColumnFeed(SEARCH));
  const results = [hit(5_000), hit(4_000)];
  arriveFromSearch(...results);

  const foreignNew = hit(4_500);
  const foreignOld = hit(3_999);
  arriveElsewhere(foreignNew, foreignOld);

  expect(ids(result.current.events)).toEqual(ids([results[0], foreignNew, results[1]]));
});

it("このカラムの REQ でまだ何も受けていなければ、手元の一致をそのまま出し、遡りは聞かない", () => {
  const foreign = [hit(2_000), hit(1_000)];
  arriveElsewhere(...foreign);
  const { result } = renderHook(() => useColumnFeed(SEARCH));

  expect(ids(result.current.events)).toEqual(ids(foreign));
  act(() => result.current.loadOlder());
  expect(vi.mocked(requestOnce)).not.toHaveBeenCalled();
  expect(result.current.loadingOlder).toBe(false);
});

it("遡りで何も届かなければ、同じ until で聞き直さない", () => {
  const { result } = renderHook(() => useColumnFeed(SEARCH));
  arriveFromSearch(hit(5_000), hit(4_000));

  act(() => result.current.loadOlder());
  act(() => olderRequest(0).reply.complete());
  act(() => result.current.loadOlder());
  expect(vi.mocked(requestOnce)).toHaveBeenCalledTimes(1);
});

it("refresh で張り直しても下限を引き継ぐ。EOSE で読み込み中を消す", () => {
  const foreignOld = hit(1_000);
  arriveElsewhere(foreignOld);
  const { result } = renderHook(() => useColumnFeed(SEARCH));
  expect(result.current.loading).toBe(true);
  const results = [hit(5_000), hit(4_000)];
  arriveFromSearch(...results);
  const progress = vi.mocked(subscribeProgress).mock.results.at(-1)?.value as Subject<RelayProgress>;
  act(() => progress.next({ type: "EOSE", from: SEARCH_RELAY }));
  expect(result.current.loading).toBe(false);

  act(() => result.current.refresh());
  expect(ids(result.current.events)).toEqual(ids(results));
});

it("search 指定の検索カラム（旧形式）も同じ扱い", () => {
  const spec = { ...SEARCH, id: "c_old_search", filter: { ...SEARCH.filter, words: [], search: word } };
  const foreignOld = hit(1_000);
  arriveElsewhere(foreignOld);
  const { result } = renderHook(() => useColumnFeed(spec));

  const results = [hit(5_000), hit(4_000)];
  arriveFromSearch(...results);
  expect(ids(result.current.events)).toEqual(ids(results));

  act(() => result.current.loadOlder());
  expect(olderRequest(0).filters).toEqual([{ kinds: [1], search: word, limit: 300, until: 4_000 }]);
});

it("遡らない一覧（検索画面の結果。paging: false）は下限を掛けない", () => {
  const foreignOld = hit(1_000);
  arriveElsewhere(foreignOld);
  const { result } = renderHook(() => useColumnFeed(SEARCH, { paging: false }));

  const results = [hit(5_000), hit(4_000)];
  arriveFromSearch(...results);
  expect(ids(result.current.events)).toEqual(ids([...results, foreignOld]));
});
