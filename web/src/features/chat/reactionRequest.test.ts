import type { Filter } from "applesauce-core/helpers/filter";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  createReactionSubscriber,
  planReactionRequest,
  REACTION_RESUBSCRIBE_DELAY_MS,
  REACTION_SETTLE_SEC,
  REACTION_SINCE_MARGIN_SEC,
} from "./reactionRequest";

const id = (n: number) => n.toString(16).padStart(64, "0");

describe("planReactionRequest", () => {
  it("初めては、全部の id を全件（limit 500）で聞く", () => {
    const plan = planReactionRequest(null, [id(1), id(2)], 1_000);
    expect(plan?.filters).toEqual([{ kinds: [7], "#e": [id(1), id(2)], limit: 500 }]);
    expect(plan?.state).toEqual({
      asked: new Map([
        [id(1), 1_000],
        [id(2), 1_000],
      ]),
      at: 1_000,
    });
  });

  it("id が無ければ聞かない。先頭から 300 件まで・重複は除く", () => {
    expect(planReactionRequest(null, [], 1_000)).toBeNull();
    const many = Array.from({ length: 320 }, (_, i) => id(i + 1));
    expect(planReactionRequest(null, many, 1_000)?.filters[0]["#e"]).toEqual(many.slice(0, 300));
    expect(planReactionRequest(null, [id(1), id(1), id(2)], 1_000)?.filters[0]["#e"]).toEqual([id(1), id(2)]);
  });

  it("増えた id だけ全件、聞いた id は前に聞いた時刻（余裕 10 分）以降だけ", () => {
    const first = planReactionRequest(null, [id(1), id(2)], 10_000);
    const plan = planReactionRequest(first?.state ?? null, [id(3), id(1), id(2)], 10_050);
    expect(plan?.filters).toEqual([
      { kinds: [7], "#e": [id(1), id(2)], since: 10_000 - REACTION_SINCE_MARGIN_SEC },
      { kinds: [7], "#e": [id(3)], limit: 500 },
    ]);
    // 最初に聞いた時刻は id ごとに持ち続ける
    expect(plan?.state).toEqual({
      asked: new Map([
        [id(3), 10_050],
        [id(1), 10_000],
        [id(2), 10_000],
      ]),
      at: 10_050,
    });
  });

  it("聞いたばかりの id（応答を待つ時間が過ぎていない）は、張り直しても全件のまま聞く", () => {
    // 聞いた直後は、まだ応答していないリレーがある。since を付けると、そのリレーの古いリアクションを取れなくなる
    const first = planReactionRequest(null, [id(1), id(2)], 10_000);
    const soon = planReactionRequest(
      first?.state ?? null,
      [id(3), id(1), id(2)],
      10_000 + REACTION_SETTLE_SEC - 1,
    );
    expect(soon?.filters).toEqual([{ kinds: [7], "#e": [id(3), id(1), id(2)], limit: 500 }]);
    // 時間が過ぎた id から差分になる（id(3) はまだ）
    const later = planReactionRequest(
      soon?.state ?? null,
      [id(4), id(3), id(1), id(2)],
      10_000 + REACTION_SETTLE_SEC,
    );
    expect(later?.filters).toEqual([
      {
        kinds: [7],
        "#e": [id(1), id(2)],
        since: 10_000 + REACTION_SETTLE_SEC - 1 - REACTION_SINCE_MARGIN_SEC,
      },
      { kinds: [7], "#e": [id(4), id(3)], limit: 500 },
    ]);
  });

  it("増えた id が無ければ聞き直さない（並べ替え・減っただけ）", () => {
    const state = { asked: new Map([id(1), id(2), id(3)].map((x) => [x, 10_000])), at: 10_000 };
    expect(planReactionRequest(state, [id(3), id(1), id(2)], 10_050)).toBeNull();
    expect(planReactionRequest(state, [id(1)], 10_050)).toBeNull();
  });

  it("聞いた id が 1 つも残っていなければ、新しい id の全件だけ。since は 0 より前にしない", () => {
    const state = { asked: new Map([[id(1), 100]]), at: 100 };
    expect(planReactionRequest(state, [id(2)], 200)?.filters).toEqual([
      { kinds: [7], "#e": [id(2)], limit: 500 },
    ]);
    expect(planReactionRequest(state, [id(2), id(1)], 200)?.filters[0]).toEqual({
      kinds: [7],
      "#e": [id(1)],
      since: 0,
    });
  });
});

describe("createReactionSubscriber", () => {
  let opened: Filter[][];
  let closed: Filter[][];
  let now: number;
  const open = (filters: Filter[]) => {
    opened.push(filters);
    return { unsubscribe: () => closed.push(filters) };
  };

  beforeEach(() => {
    vi.useFakeTimers();
    opened = [];
    closed = [];
    now = 10_000;
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("初めてはその場で張る。続けて届いた分は、待ってからまとめて 1 回だけ張り直す", () => {
    const subscriber = createReactionSubscriber(open, () => now);
    subscriber.update([id(1)]);
    expect(opened).toEqual([[{ kinds: [7], "#e": [id(1)], limit: 500 }]]);

    // 発言が 1 件ずつ届く
    for (let n = 2; n <= 50; n++) {
      subscriber.update(Array.from({ length: n }, (_, i) => id(n - i)));
      vi.advanceTimersByTime(10);
    }
    expect(opened).toHaveLength(1);

    now = 10_002;
    vi.advanceTimersByTime(REACTION_RESUBSCRIBE_DELAY_MS);
    expect(opened).toHaveLength(2);
    // 開いた直後（応答を待つ時間のうち）は、聞いたばかりの id も含めて全件のまま
    expect(opened[1]).toHaveLength(1);
    expect(opened[1][0].since).toBeUndefined();
    expect(opened[1][0]["#e"]).toHaveLength(50);
    // 新しい REQ を張ってから、前の REQ を閉じる
    expect(closed).toEqual([opened[0]]);

    // しばらくして 1 件届く: 新しい id だけが全件。聞いた id は since つき
    now = 10_030;
    subscriber.update(Array.from({ length: 51 }, (_, i) => id(51 - i)));
    vi.advanceTimersByTime(REACTION_RESUBSCRIBE_DELAY_MS);
    expect(opened).toHaveLength(3);
    expect(opened[2][0].since).toBe(10_002 - REACTION_SINCE_MARGIN_SEC);
    expect(opened[2][0]["#e"]).toHaveLength(50);
    expect(opened[2][1]).toEqual({ kinds: [7], "#e": [id(51)], limit: 500 });
  });

  it("待ち時間は最初の変化から数える（発言が続いても、張り直しを先送りし続けない）", () => {
    const subscriber = createReactionSubscriber(open, () => now);
    subscriber.update([id(1)]);
    // 1 秒ごとに 1 件届き続ける
    for (let n = 2; n <= 6; n++) {
      subscriber.update(Array.from({ length: n }, (_, i) => id(n - i)));
      vi.advanceTimersByTime(1_000);
    }
    // 5 秒の間に張り直しは 2 回（1.5 秒後と 3.5 秒後。1 件ごとの 5 回ではなく、先送りで 0 回でもない）
    expect(opened).toHaveLength(3);
    // 最後の変化の分は、次の待ち時間のあとに聞く
    vi.advanceTimersByTime(REACTION_RESUBSCRIBE_DELAY_MS);
    expect(opened).toHaveLength(4);
    expect(opened[3][0]["#e"]).toContain(id(6));
  });

  it("増えた id が無い変化（並べ替え・減っただけ）では張り直さない", () => {
    const subscriber = createReactionSubscriber(open, () => now);
    subscriber.update([id(1), id(2)]);
    subscriber.update([id(2)]);
    vi.advanceTimersByTime(REACTION_RESUBSCRIBE_DELAY_MS);
    expect(opened).toHaveLength(1);
    expect(closed).toEqual([]);
  });

  it("id が無くなったら閉じる。次に出てきた id は一から聞く", () => {
    const subscriber = createReactionSubscriber(open, () => now);
    subscriber.update([id(1)]);
    subscriber.update([]);
    expect(closed).toEqual([opened[0]]);
    subscriber.update([id(1)]);
    expect(opened[1]).toEqual([{ kinds: [7], "#e": [id(1)], limit: 500 }]);
  });

  it("stop で購読を閉じ、待っている張り直しもやめる", () => {
    const subscriber = createReactionSubscriber(open, () => now);
    subscriber.update([id(1)]);
    subscriber.update([id(2), id(1)]);
    subscriber.stop();
    vi.advanceTimersByTime(REACTION_RESUBSCRIBE_DELAY_MS * 2);
    expect(opened).toHaveLength(1);
    expect(closed).toEqual([opened[0]]);
  });

  it("id が無いうちは何も張らない", () => {
    const subscriber = createReactionSubscriber(open, () => now);
    subscriber.update([]);
    vi.advanceTimersByTime(REACTION_RESUBSCRIBE_DELAY_MS);
    expect(opened).toEqual([]);
    subscriber.stop();
    expect(closed).toEqual([]);
  });
});
