import { use$ } from "applesauce-react/hooks/use-$";
import type { NostrEvent } from "nostr-tools/pure";
import { useMemo } from "react";
import { eventStore } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { useFollowingOnlyFilter } from "../notifications/followingOnly";
import { notificationsFrom, unrepliedYoCount } from "../notifications/notificationModel";
import { useYoSending } from "./sendYo";
import styles from "./Yo.module.css";
import { YO_WORD } from "./yoModel";
import { useYoStyle } from "./yoStyle";

/** 手元（EventStore）のイベント（通知の一覧と同じく、リアクションの対象の作者を確かめるのに使う #1135） */
const storedEvent = (id: string) => eventStore.getEvent(id);

/**
 * [#1025] 通知の見出しに出す「Yo! 件数」（ネイティブ YoUi.kt YoHeaderPill。まだ返していない Yo の相手の数）。
 * Yo の表示が「紫」のときだけ出す。0 件なら出さない。events = その通知カラム（通知画面）の購読のイベント。
 * [#1068] columnId のカラムが「フォロー中のみ」なら、フォロー中の人の Yo だけ数える（一覧と同じ）
 */
export function YoHeaderPill({ events, columnId }: { events: NostrEvent[]; columnId: string }) {
  const style = useYoStyle();
  if (style !== "color") return null;
  return <YoHeaderCount events={events} columnId={columnId} />;
}

/** 数える方（紫のときだけ描くので、モノクロでは通知の組み立てを 2 回しない） */
function YoHeaderCount({ events, columnId }: { events: NostrEvent[]; columnId: string }) {
  const me = useSession((s) => s.pubkey);
  // 通知の一覧（NotificationList）と同じ材料で数える
  const myReactions = use$(() => (me ? eventStore.timeline({ kinds: [7], authors: [me] }) : undefined), [me]);
  const sentAt = useYoSending((s) => s.sentAt);
  const { apply: followingOnly } = useFollowingOnlyFilter(columnId);
  const count = useMemo(() => {
    const items = notificationsFrom(events, me, { myReactions: myReactions ?? [], targetOf: storedEvent });
    return unrepliedYoCount(followingOnly ? followingOnly(items) : items, sentAt);
  }, [events, me, myReactions, sentAt, followingOnly]);
  if (count === 0) return null;
  return (
    <span className={styles.pill}>
      {YO_WORD} {count}
    </span>
  );
}
