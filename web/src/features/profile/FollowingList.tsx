import { useMemo } from "react";
import { Link } from "react-router";
import { Virtuoso } from "react-virtuoso";
import { useT } from "../../i18n";
import { hrefForProfile } from "../../lib/content/labels";
import { displayName, originalName, pictureOf, useProfile } from "../../nostr/loaders";
import { useSession } from "../../signer/session";
import { OriginalName } from "../../ui/OriginalName";
import { ScreenHeader } from "../../ui/ScreenHeader";
import { useFollows } from "../deck/useFollows";
import { Avatar } from "../timeline/NoteItem";
import { FollowButton } from "./FollowButton";
import styles from "./FollowingList.module.css";
import { nip05Label } from "./nip05";

/**
 * フォロー中の一覧（ネイティブ UserListScreen）。プロフィールを置き換えて出し、「←」で戻る。
 * 行を押すとその人のプロフィール。プロフィールは表示された行の分だけまとめて取りに行く。
 * [#1033] ログイン中は、行の右にフォローのボタンを出す（自分の行には出さない）。
 */
export function FollowingList({ pubkeys, onBack }: { pubkeys: readonly string[]; onBack: () => void }) {
  const t = useT();
  const viewer = useRowViewer();
  return (
    <div className={styles.screen}>
      <ScreenHeader title={t("tpl_following")} onBack={onBack} />
      <hr className={styles.divider} />
      {pubkeys.length === 0 ? (
        <p className={styles.empty}>{t("not_found")}</p>
      ) : (
        <Virtuoso
          data={pubkeys}
          computeItemKey={(_, pk) => pk}
          itemContent={(_, pk) => <UserRow pubkey={pk} viewer={viewer} />}
          style={{ flex: 1 }}
        />
      )}
    </div>
  );
}

/** 一覧を見ている自分と、そのフォロー。follows が null = 自分の kind:3 が未取得（ボタンを出さない。空のリストで上書きしないため） */
export type RowViewer = { me: string; follows: ReadonlySet<string> | null };

/** ログイン中の自分とフォロー（一覧の行のフォローボタン用）。ログインしていなければ null */
export function useRowViewer(): RowViewer | null {
  const me = useSession((s) => s.pubkey);
  const follows = useFollows(me);
  return useMemo(() => (me ? { me, follows: follows ? new Set(follows) : null } : null), [me, follows]);
}

/**
 * ユーザー一覧の 1 行（アバター・名前・NIP-05。押すとプロフィール）。フォロワー一覧・リストタブでも使う。
 * viewer を渡すと右にフォローのボタンを出す（自分の行・フォローが未取得の間は出さない）。
 * ボタンはリンクの外に置く（リンクの中にボタンは入れられない）。
 */
export function UserRow({ pubkey, viewer = null }: { pubkey: string; viewer?: RowViewer | null }) {
  const profile = useProfile(pubkey);
  const picture = pictureOf(profile);
  const name = displayName(profile, pubkey);
  const nip05 =
    typeof profile?.nip05 === "string" && profile.nip05.trim() !== "" ? profile.nip05.trim() : null;
  const showFollow = viewer !== null && viewer.follows !== null && viewer.me !== pubkey;
  return (
    <div className={styles.row}>
      <Link to={hrefForProfile(pubkey)} className={styles.rowLink}>
        <Avatar key={picture} url={picture} size="lg" seed={name} pubkey={pubkey} />
        <span className={styles.texts}>
          <span className={styles.name}>
            {name}
            <OriginalName name={originalName(profile, pubkey)} />
          </span>
          {nip05 && <span className={styles.nip05}>{nip05Label(nip05)}</span>}
        </span>
      </Link>
      {showFollow && (
        <FollowButton
          me={viewer.me}
          target={pubkey}
          following={viewer.follows?.has(pubkey) ?? false}
          confirmUnfollowName={name}
        />
      )}
    </div>
  );
}
