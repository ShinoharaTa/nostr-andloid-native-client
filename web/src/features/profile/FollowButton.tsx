import { useState } from "react";
import { useT } from "../../i18n";
import { ConfirmDialog } from "../../ui/ConfirmDialog";
import { showToast } from "../../ui/toast";
import own from "./FollowButton.module.css";
import { FollowError } from "./follow";
import { setFollowing, useFollowPending } from "./followPending";
import styles from "./ProfileHeaderCard.module.css";

/**
 * フォロー / 解除のボタン（ネイティブ FollowButton）。フォロー中 = ゴースト「フォロー中」、未フォロー = 主ボタン「フォロー」。
 * 反映は署名できた時点（送信キューが自分の kind:3 をストアに入れて following が変わる）。
 *
 * [#1033] 押してから反映されるまでは「処理中」にして押せなくする。直前に自分の kind:3 をリレーから取り直すので
 * 数秒かかり、表示が無いと押せたのか分からない。処理中かどうかは共有の useFollowPending で持つ
 * （同じ相手のボタンが一覧の行とプロフィールの両方にあり、行は仮想リストから外れることがあるため）。
 *
 * confirmUnfollowName を渡すと、外す前に確認を出す（一覧の行。スクロール中に触って外してしまいやすい）。
 * 失敗は onError に渡す（渡さなければトースト）。
 */
export function FollowButton({
  me,
  target,
  following,
  onError = showToast,
  confirmUnfollowName,
}: {
  me: string;
  target: string;
  following: boolean;
  onError?: (message: string) => void;
  confirmUnfollowName?: string;
}) {
  const t = useT();
  const pending = useFollowPending((s) => s.pending.has(target));
  const [confirming, setConfirming] = useState(false);

  async function toggle() {
    try {
      await setFollowing(me, target, following ? "unfollow" : "follow");
    } catch (e) {
      onError(
        e instanceof FollowError && e.reason === "no-contacts"
          ? t("web_follow_no_list")
          : t("web_follow_update_failed"),
      );
    }
  }

  if (pending) {
    return (
      <button type="button" className={`${styles.pill} ${own.pending}`} aria-busy="true" disabled>
        <span className={own.spinner} aria-hidden="true" />
        {t("follow_pending")}
      </button>
    );
  }

  return (
    <>
      <button
        type="button"
        className={`${styles.pill} ${following ? styles.ghost : styles.primary}`}
        aria-pressed={following}
        onClick={() => {
          if (following && confirmUnfollowName !== undefined) setConfirming(true);
          else void toggle();
        }}
      >
        {following ? t("tpl_following") : t("note_follow")}
      </button>
      {confirming && confirmUnfollowName !== undefined && (
        <ConfirmDialog
          title={t("unfollow_title")}
          text={t("web_note_unfollow_text", confirmUnfollowName)}
          confirmLabel={t("unfollow_confirm")}
          destructive
          onConfirm={() => {
            setConfirming(false);
            void toggle();
          }}
          onDismiss={() => setConfirming(false)}
        />
      )}
    </>
  );
}
