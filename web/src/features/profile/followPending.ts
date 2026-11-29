import { create } from "zustand";
import { toggleFollow } from "./follow";

/**
 * [#1033] pending = いまフォロー / 解除を処理している相手。押してから反映されるまで数秒かかる
 * （直前に自分の kind:3 を取り直すため）ので、その間ボタンを「処理中」にして押せなくする（ネイティブ followPendingFlow）。
 * ボタンごとではなく共有で持つ: 一覧の行は仮想リストから外れることがあり、同じ相手のボタンが複数の場所にあるため。
 */
export const useFollowPending = create<{ pending: ReadonlySet<string> }>(() => ({
  pending: new Set<string>(),
}));

/**
 * target のフォローを切り替える（ボタン・投稿の ⋯ の入口。ネイティブ setFollowing）。
 * 処理中の相手への 2 回目は何もせず "busy"。失敗は toggleFollow と同じ FollowError。
 */
export async function setFollowing(
  me: string,
  target: string,
  action: "follow" | "unfollow",
): Promise<"done" | "noop" | "busy"> {
  const { pending } = useFollowPending.getState();
  if (pending.has(target)) return "busy";
  useFollowPending.setState({ pending: new Set([...pending, target]) });
  try {
    return await toggleFollow(me, target, action);
  } finally {
    const next = new Set(useFollowPending.getState().pending);
    next.delete(target);
    useFollowPending.setState({ pending: next });
  }
}
