import { renderHook } from "@testing-library/react";
import { expect, it, vi } from "vitest";
import { MEDIA_BACKFILL_MAX, useMediaBackfill } from "./useMediaBackfill";

type Props = Parameters<typeof useMediaBackfill>[0];

function setup(initial: Partial<Props>) {
  const loadOlder = vi.fn();
  let props: Props = {
    active: true,
    loading: false,
    loadingOlder: false,
    postCount: 0,
    mediaCount: 0,
    loadOlder,
    ...initial,
  };
  const hook = renderHook((p: Props) => useMediaBackfill(p), { initialProps: props });
  const update = (next: Partial<Props>) => {
    props = { ...props, ...next };
    hook.rerender(props);
  };
  /** 1 ページ遡った結果を流す（取得中 → 終わり） */
  const page = (postCount: number, mediaCount: number) => {
    update({ loadingOlder: true });
    update({ loadingOlder: false, postCount, mediaCount });
  };
  return { loadOlder, update, page };
}

it("最初の取得が終わって画像が 0 件なら遡る。取得中・メディアタブ以外では遡らない", () => {
  const { loadOlder, update } = setup({ loading: true, postCount: 100 });
  expect(loadOlder).not.toHaveBeenCalled();
  update({ active: false, loading: false });
  expect(loadOlder).not.toHaveBeenCalled();
  update({ active: true });
  expect(loadOlder).toHaveBeenCalledTimes(1);
});

it("画像が既にあれば最初は遡らない（下端の endReached に任せる）", () => {
  const { loadOlder } = setup({ postCount: 100, mediaCount: 3 });
  expect(loadOlder).not.toHaveBeenCalled();
});

it("遡っても画像が増えず投稿だけ増えたら続けて遡る。画像が増えたら止める", () => {
  const { loadOlder, page } = setup({ postCount: 100, mediaCount: 3 });
  page(200, 3);
  expect(loadOlder).toHaveBeenCalledTimes(1);
  page(300, 3);
  expect(loadOlder).toHaveBeenCalledTimes(2);
  page(400, 5);
  expect(loadOlder).toHaveBeenCalledTimes(2);
});

it("遡っても投稿が増えなければ（もう古い投稿が無い）止める", () => {
  const { loadOlder, page } = setup({ postCount: 100 });
  expect(loadOlder).toHaveBeenCalledTimes(1);
  page(100, 0);
  expect(loadOlder).toHaveBeenCalledTimes(1);
});

it(`画像が増えないまま続けて遡るのは ${MEDIA_BACKFILL_MAX} 回まで`, () => {
  const { loadOlder, page } = setup({ postCount: 100 });
  for (let i = 1; i <= MEDIA_BACKFILL_MAX + 2; i++) page(100 + i * 100, 0);
  expect(loadOlder).toHaveBeenCalledTimes(MEDIA_BACKFILL_MAX);
});
