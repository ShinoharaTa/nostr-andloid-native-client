import { type FormEvent, useEffect, useId, useRef, useState } from "react";
import { useT } from "../../i18n";
import { cleanNickname, NICKNAME_MAX } from "../../lib/nicknames";
import dialogStyles from "../../ui/ConfirmDialog.module.css";
import { showToast } from "../../ui/toast";
import styles from "./NicknameDialog.module.css";
import { NicknameError, setNickname } from "./nicknameSync";

/**
 * [#1041] ニックネームの入力（ネイティブ NicknameDialog）。空にして保存すると消える。
 * 保存は数秒かかる（直前にリレーから最新版を取り直す）ので、その間は「保存中…」にして押せなくする。
 * 保存できたら閉じる。できなければ開いたまま理由をトーストで出す。
 *
 * @param name ニックネームを付ける相手の元の名前（説明に出す）
 * @param current いまのニックネーム（無ければ null）
 */
export function NicknameDialog({
  me,
  pubkey,
  name,
  current,
  onClose,
}: {
  me: string;
  pubkey: string;
  name: string;
  current: string | null;
  onClose: () => void;
}) {
  const t = useT();
  const dialog = useRef<HTMLDialogElement>(null);
  const titleId = useId();
  const textId = useId();
  const [text, setText] = useState(current ?? "");
  const [saving, setSaving] = useState(false);

  useEffect(() => {
    const d = dialog.current;
    if (d && !d.open) d.showModal();
  }, []);

  async function save(e: FormEvent) {
    e.preventDefault();
    if (saving) return;
    const nickname = cleanNickname(text);
    setSaving(true);
    try {
      await setNickname(me, pubkey, nickname);
      showToast(nickname === null ? t("nick_removed") : t("nick_saved"));
      onClose();
    } catch (err) {
      showToast(
        err instanceof NicknameError && (err.reason === "no-cipher" || err.reason === "encrypt-failed")
          ? t("nick_unsupported")
          : t("nick_failed"),
      );
      setSaving(false);
    }
  }

  return (
    <dialog
      ref={dialog}
      className={dialogStyles.dialog}
      aria-labelledby={titleId}
      aria-describedby={textId}
      onCancel={(e) => {
        e.preventDefault();
        if (!saving) onClose();
      }}
    >
      <form onSubmit={save}>
        <h2 id={titleId} className={dialogStyles.title}>
          {t("nick_dialog_title")}
        </h2>
        <p id={textId} className={dialogStyles.text}>
          {t("nick_dialog_desc_fmt", name)}
        </p>
        <input
          type="text"
          className={styles.input}
          value={text}
          maxLength={NICKNAME_MAX}
          placeholder={t("nick_placeholder")}
          aria-label={t("nick_placeholder")}
          autoComplete="off"
          disabled={saving}
          onChange={(e) => setText(e.target.value)}
        />
        <div className={dialogStyles.buttons}>
          <button
            type="button"
            className={`${dialogStyles.button} ${dialogStyles.dismiss}`}
            disabled={saving}
            onClick={onClose}
          >
            {t("common_cancel")}
          </button>
          <button
            type="submit"
            className={`${dialogStyles.button} ${dialogStyles.confirm}`}
            aria-busy={saving}
            disabled={saving}
          >
            {saving ? t("common_saving") : t("common_save")}
          </button>
        </div>
      </form>
    </dialog>
  );
}
