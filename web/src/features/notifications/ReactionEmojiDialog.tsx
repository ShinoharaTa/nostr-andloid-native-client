import { use$ } from "applesauce-react/hooks/use-$";
import { useState } from "react";
import { useT } from "../../i18n";
import { eventStore } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { InfoDialog } from "../../ui/InfoDialog";
import { ReactionDisplay } from "../actions/ReactionDisplay";
import { appendToEmojiList, EmojiListError } from "../compose/customEmojis";
import styles from "./ReactionEmojiDialog.module.css";

/**
 * [#1071] 通知欄のリアクション（ネイティブ ReactionNotice.kt NotificationReactionEmoji）。
 * 絵文字は 2 倍の大きさで出し、押すと拡大ダイアログ（[ReactionEmojiDialog]）を開く。
 */
export function NotificationReactionEmoji({
  display,
  imageUrl,
}: {
  display: string;
  imageUrl: string | null;
}) {
  const t = useT();
  const [open, setOpen] = useState(false);
  return (
    <>
      <button
        type="button"
        className={styles.trigger}
        aria-label={t("web_reaction_emoji_enlarge")}
        title={t("web_reaction_emoji_enlarge")}
        onClick={() => setOpen(true)}
      >
        <ReactionDisplay display={display} imageUrl={imageUrl} />
      </button>
      {open && <ReactionEmojiDialog display={display} imageUrl={imageUrl} onDismiss={() => setOpen(false)} />}
    </>
  );
}

type SaveState = "idle" | "saving" | "saved" | "duplicate" | "no-emoji-list" | "failed";

/** :shortcode: からショートコードを取り出す（カスタム絵文字のときだけ。空なら null） */
export function shortcodeOf(display: string, imageUrl: string | null): string | null {
  if (imageUrl === null) return null;
  const code = display.trim().replace(/^:/, "").replace(/:$/, "");
  return code === "" ? null : code;
}

/**
 * [#1071] リアクション絵文字の拡大表示（ネイティブ ReactionEmojiDialog）。カスタム絵文字はショートコードを添え、
 * 自分の絵文字リスト（kind:10030）に追加できる（appendToEmojiList。同じショートコード・同じ画像が既にあれば「追加済み」）。
 * Unicode の絵文字・文字のリアクションは拡大するだけ。
 */
export function ReactionEmojiDialog({
  display,
  imageUrl,
  onDismiss,
}: {
  display: string;
  imageUrl: string | null;
  onDismiss(): void;
}) {
  const t = useT();
  const me = useSession((s) => s.pubkey);
  const shortcode = shortcodeOf(display, imageUrl);
  const ownList = use$(() => (me ? eventStore.replaceable({ kind: 10030, pubkey: me }) : undefined), [me]);
  const owned =
    shortcode !== null &&
    (ownList?.tags.some((tag) => tag[0] === "emoji" && tag[1] === shortcode && tag[2] === imageUrl) ?? false);
  const [state, setState] = useState<SaveState>("idle");
  const done = owned || state === "saved";

  async function add() {
    if (me === null || shortcode === null || imageUrl === null) return;
    setState("saving");
    try {
      await appendToEmojiList(me, { shortcode, url: imageUrl });
      setState("saved");
    } catch (e) {
      const reason = e instanceof EmojiListError ? e.reason : null;
      setState(
        reason === "duplicate" ? "duplicate" : reason === "no-emoji-list" ? "no-emoji-list" : "failed",
      );
    }
  }

  const message =
    state === "duplicate"
      ? t("web_picker_make_save_duplicate")
      : state === "no-emoji-list"
        ? t("web_emoji_no_base")
        : state === "failed"
          ? t("emoji_save_failed")
          : null;

  return (
    <InfoDialog
      ariaLabel={shortcode !== null ? `:${shortcode}:` : display}
      maxWidth={400}
      onDismiss={onDismiss}
      action={
        shortcode !== null && me !== null
          ? {
              label: done
                ? t("web_reaction_emoji_added")
                : state === "saving"
                  ? t("web_reaction_emoji_adding")
                  : t("web_reaction_emoji_add"),
              disabled: done || state === "saving",
              onClick: () => void add(),
            }
          : undefined
      }
    >
      <div className={styles.enlarged}>
        <ReactionDisplay display={display} imageUrl={imageUrl} />
        {shortcode !== null && <p className={styles.shortcode}>:{shortcode}:</p>}
        {message && (
          <p className={styles.error} role="alert">
            {message}
          </p>
        )}
      </div>
    </InfoDialog>
  );
}
