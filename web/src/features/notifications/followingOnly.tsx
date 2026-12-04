import { useMemo } from "react";
import { useT } from "../../i18n";
import { useSession } from "../../signer/session";
import { isNotifFollowingOnly, useDeck } from "../../store/deck";
import { Icon } from "../../ui/icons";
import { useFollows } from "../deck/useFollows";
import styles from "./followingOnly.module.css";
import type { NotificationItem } from "./notificationModel";

const NO_FOLLOWS: ReadonlySet<string> = new Set();

/**
 * [#1068] 「フォロー中のみ」: 相手（リアクション・返信・メンション・リポスト・Zap・Yo を送った人）がフォロー中の人の通知だけ。
 * DM はもともとフォロー中の会話だけ出している（#970）ので除かない（ネイティブ NotificationFilter.followingOnly）
 */
export function followingOnlyItems(
  items: readonly NotificationItem[],
  follows: ReadonlySet<string>,
): NotificationItem[] {
  return items.filter((item) => item.kind === "dm" || follows.has(item.actor));
}

export type FollowingOnlyFilter = {
  /** 絞り込み。「フォロー中のみ」でなければ null（絞らない） */
  apply: ((items: readonly NotificationItem[]) => NotificationItem[]) | null;
  /** 「フォロー中のみ」なのに自分の kind:3 がまだ届いていない（0 件を「通知なし」ではなく読み込み中として出す） */
  waiting: boolean;
};

/**
 * [#1068] この通知カラム（通知画面）の絞り込み。
 * 自分の kind:3 がまだ届いていない間は、フォロー 0 人として DM だけ残す（ネイティブと同じ）。その間は waiting
 */
export function useFollowingOnlyFilter(columnId: string): FollowingOnlyFilter {
  const on = useDeck((s) => isNotifFollowingOnly(s, columnId));
  const me = useSession((s) => s.pubkey);
  const follows = useFollows(on ? me : null);
  const set = useMemo(() => (follows ? new Set(follows) : NO_FOLLOWS), [follows]);
  const apply = useMemo(
    () => (on ? (items: readonly NotificationItem[]) => followingOnlyItems(items, set) : null),
    [on, set],
  );
  return { apply, waiting: on && me !== null && follows === null };
}

/**
 * [#1068] 通知の見出しの「フォロー中のみ」のチップ（ネイティブ FollowingOnlyChip）。押すたびに切り替える。
 * オンのときはアクセントの背景と頭のチェック
 */
export function FollowingOnlyChip({ columnId }: { columnId: string }) {
  const t = useT();
  const on = useDeck((s) => isNotifFollowingOnly(s, columnId));
  return (
    <button
      type="button"
      className={styles.chip}
      aria-pressed={on}
      onClick={() => useDeck.getState().setNotifFollowingOnly(columnId, !on)}
    >
      {on && <Icon name="check" size="sm" />}
      {t("web_notif_following_only")}
    </button>
  );
}
