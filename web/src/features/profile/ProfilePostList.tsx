import type { NostrEvent } from "nostr-tools/pure";
import { useMemo } from "react";
import { Virtuoso } from "react-virtuoso";
import { useT } from "../../i18n";
import { PushPinIcon } from "../../ui/icons";
import { NoteItem } from "../timeline/NoteItem";
import styles from "./ProfilePostList.module.css";

const NO_PINNED: NostrEvent[] = [];

/** Virtuoso の 1 行。固定投稿は先頭に、時系列はその後に（ネイティブ notesItems） */
type Row = { type: "pinned" | "post"; event: NostrEvent };

type ListContext = { loadingOlder: boolean };

/**
 * [#1074] 固定投稿を先頭に並べ、時系列からは除く（同じ投稿を 2 回出さない。ネイティブ visibleNoPins）。
 */
export function profileRowsOf(pinned: readonly NostrEvent[], events: readonly NostrEvent[]): Row[] {
  const pinnedIds = new Set(pinned.map((e) => e.id));
  const rows: Row[] = pinned.map((event) => ({ type: "pinned", event }));
  for (const event of events) if (!pinnedIds.has(event.id)) rows.push({ type: "post", event });
  return rows;
}

function rowKey(row: Row): string {
  return `${row.type}_${row.event.id}`;
}

/** [#1066] 下端の「過去を読み込み中…」（Timeline の OlderFooter と同じ） */
function OlderFooter({ context }: { context?: ListContext }) {
  const t = useT();
  return context?.loadingOlder ? <p className={styles.empty}>{t("feed_loading_older")}</p> : null;
}

const COMPONENTS = { Footer: OlderFooter };

/** [#1074] 固定投稿の上の 1 行「📌 固定された投稿」（リポストのヘッダと同じ体裁。ネイティブ PinnedHeader） */
function PinnedHeader() {
  const t = useT();
  return (
    <p className={styles.pinnedHeader}>
      <PushPinIcon className={styles.pinnedIcon} />
      <span>{t("pinned_post")}</span>
    </p>
  );
}

/**
 * プロフィールのタブの中身（新しい順の投稿）。pinned（#531。その人の kind:10001）があれば先頭に出し、
 * それぞれの上に「固定された投稿」の 1 行を付ける（#1074。ネイティブ notesItems）。
 * scrollParent があればその要素のスクロールに乗る（Compact でヘッダカード・タブと一緒にスクロールする）。
 * 下端まで来たら onEndReached で過去を取りに行く（#1066）。新着ピルは無い（ネイティブと同じ）。
 */
export function ProfilePostList({
  events,
  loading,
  pinned = NO_PINNED,
  scrollParent,
  onEndReached,
  loadingOlder = false,
}: {
  events: NostrEvent[];
  loading: boolean;
  pinned?: readonly NostrEvent[];
  scrollParent?: HTMLElement;
  onEndReached?: () => void;
  loadingOlder?: boolean;
}) {
  const t = useT();
  const rows = useMemo(() => profileRowsOf(pinned, events), [pinned, events]);
  return (
    <div role="tabpanel" id="profile-tabpanel" className={scrollParent ? undefined : styles.own}>
      {rows.length === 0 ? (
        <p className={styles.empty}>{loading ? t("loading") : t("profile_no_posts")}</p>
      ) : (
        <Virtuoso
          data={rows}
          computeItemKey={(_, row) => rowKey(row)}
          itemContent={(_, row) =>
            row.type === "pinned" ? (
              <>
                <PinnedHeader />
                <NoteItem event={row.event} />
              </>
            ) : (
              <NoteItem event={row.event} />
            )
          }
          endReached={onEndReached}
          components={COMPONENTS}
          context={{ loadingOlder }}
          customScrollParent={scrollParent}
          style={scrollParent ? undefined : { height: "100%" }}
        />
      )}
    </div>
  );
}
