import { act, renderHook } from "@testing-library/react";
import type { Filter } from "applesauce-core/helpers/filter";
import { finalizeEvent, generateSecretKey, type NostrEvent } from "nostr-tools/pure";
import { Observable } from "rxjs";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { subscribeTo } from "../../nostr/pool";
import { addVerified, eventStore } from "../../nostr/store";
import { resetChannelsForTest, useChannels } from "./channels";
import { useChannelRoom } from "./useChannelRoom";

/** 張ったままの購読（CLOSE したかを数える） */
const closed: Filter[][] = [];

// リレーへは張らない（呼ばれ方と CLOSE だけ見る）
vi.mock("../../nostr/pool", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../nostr/pool")>()),
  subscribeTo: vi.fn(),
}));

const CH = "7f5475b40ce3350e161c24d7cea37ffd2c291c71e9118df5ec7395822c1f6302";
const key = generateSecretKey();
/** 2023-11-14 22:13:20 UTC（テストの「今」） */
const NOW_MS = 1_700_000_000_000;
const NOW = NOW_MS / 1000;

let added: NostrEvent[] = [];

function message(n: number): NostrEvent {
  const event = finalizeEvent(
    { kind: 42, content: `発言 ${n}`, created_at: NOW - 1_000 + n, tags: [["e", CH, "", "root"]] },
    key,
  );
  added.push(event);
  return event;
}

/** リアクション（kind:7）の REQ のフィルタ（張った順） */
function reactionRequests(): Filter[][] {
  return vi
    .mocked(subscribeTo)
    .mock.calls.map(([, filters]) => filters)
    .filter((filters) => filters[0].kinds?.includes(7));
}

beforeEach(() => {
  vi.useFakeTimers({ now: NOW_MS, toFake: ["setTimeout", "clearTimeout", "Date"] });
  closed.length = 0;
  vi.mocked(subscribeTo).mockReset();
  vi.mocked(subscribeTo).mockImplementation(
    (_relays, filters) =>
      new Observable<"EOSE">(() => () => {
        closed.push(filters);
      }),
  );
  // 一覧は取得済み（ensureChannels が取りに行かない）
  useChannels.setState({ channels: [] });
});

afterEach(() => {
  for (const event of added) eventStore.remove(event.id);
  added = [];
  resetChannelsForTest();
  vi.useRealTimers();
});

it("[#1113] 発言が続けて届いても、リアクションの購読を 1 件ごとに張り直さない（まとめて 1 回。増えた id だけ全件、聞いた id は since つき）", () => {
  const first = message(1);
  addVerified(first);
  const { unmount } = renderHook(() => useChannelRoom(CH));
  // 開いた時点で手元にある発言は、すぐ聞く
  expect(reactionRequests()).toEqual([[{ kinds: [7], "#e": [first.id], limit: 500 }]]);

  // 最初の 200 件が 1 件ずつ届く（ここでは 20 件）
  const more = Array.from({ length: 20 }, (_, i) => message(i + 2));
  for (const event of more) {
    act(() => {
      addVerified(event);
    });
  }
  expect(reactionRequests()).toHaveLength(1);

  act(() => {
    vi.advanceTimersByTime(1_500);
  });
  const requests = reactionRequests();
  expect(requests).toHaveLength(2);
  const [known, fresh] = requests[1];
  // 既に聞いた id は、前に聞いた時刻（から余裕を引いた時刻）以降だけ
  expect(known).toEqual({ kinds: [7], "#e": [first.id], since: NOW - 600 });
  // 新しく増えた id だけ、since なし（全件）
  expect(fresh.since).toBeUndefined();
  expect(fresh.limit).toBe(500);
  expect([...(fresh["#e"] ?? [])].sort()).toEqual(more.map((e) => e.id).sort());
  // 前の購読は、新しい購読を張った後に閉じる
  expect(closed.filter((filters) => filters[0].kinds?.includes(7))).toEqual([requests[0]]);

  // その後は何も届かなければ張り直さない
  act(() => {
    vi.advanceTimersByTime(10_000);
  });
  expect(reactionRequests()).toHaveLength(2);

  unmount();
  expect(closed.filter((filters) => filters[0].kinds?.includes(7))).toEqual([requests[0], requests[1]]);
});
