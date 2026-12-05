import { use$ } from "applesauce-react/hooks/use-$";
import { createContext, type ReactNode, useContext, useState } from "react";
import { useT } from "../../i18n";
import { eventStore } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { InfoDialog } from "../../ui/InfoDialog";
import { CheckIcon } from "../../ui/icons";
import { ReactionDisplay } from "../actions/ReactionDisplay";
import {
  appendToEmojiList,
  EmojiListError,
  parseEmojiShortcode,
  useCustomEmojis,
} from "../compose/customEmojis";
import styles from "./ReactionEmojiDialog.module.css";

type OpenedEmoji = { display: string; imageUrl: string | null };

/**
 * [#1071] 拡大ダイアログを開く口。ダイアログは一覧の外（[ReactionEmojiDialogHost]）で描く。
 * 一覧（Virtuoso）の行の中に置くと、開いている間に新着が積まれて行が描画範囲から外れたとき、ダイアログごと消えるため
 */
const OpenEmojiContext = createContext<((emoji: OpenedEmoji) => void) | null>(null);

/** [#1071] 通知の一覧を包み、拡大ダイアログを一覧の外に描く */
export function ReactionEmojiDialogHost({ children }: { children: ReactNode }) {
  const [opened, setOpened] = useState<OpenedEmoji | null>(null);
  return (
    <OpenEmojiContext.Provider value={setOpened}>
      {children}
      {opened && (
        <ReactionEmojiDialog
          key={`${opened.display} ${opened.imageUrl}`}
          display={opened.display}
          imageUrl={opened.imageUrl}
          onDismiss={() => setOpened(null)}
        />
      )}
    </OpenEmojiContext.Provider>
  );
}

/**
 * [#1071] 通知欄のリアクション（ネイティブ ReactionNotice.kt NotificationReactionEmoji）。
 * 押すと拡大ダイアログ（[ReactionEmojiDialog]）を開く。絵文字の大きさはタイムラインと同じ。
 * [ReactionEmojiDialogHost] の内側ならダイアログはそこで描き、外ならこの場で描く。
 */
export function NotificationReactionEmoji({
  display,
  imageUrl,
}: {
  display: string;
  imageUrl: string | null;
}) {
  const t = useT();
  const openInHost = useContext(OpenEmojiContext);
  const [open, setOpen] = useState(false);
  // 読み上げでどの絵文字か分かるように（カスタム絵文字は :shortcode:）
  const label = t("web_reaction_emoji_enlarge", display.trim());
  return (
    <>
      <button
        type="button"
        className={styles.trigger}
        aria-label={label}
        title={label}
        onClick={() => (openInHost ? openInHost({ display, imageUrl }) : setOpen(true))}
      >
        <ReactionDisplay display={display} imageUrl={imageUrl} />
      </button>
      {open && <ReactionEmojiDialog display={display} imageUrl={imageUrl} onDismiss={() => setOpen(false)} />}
    </>
  );
}

/** [#1071] 拡大表示のカスタム絵文字をプロキシで取る高さ（4 倍表示 × 高精細の画面でも粗くならない大きさ） */
const ENLARGED_PROXY_HEIGHT = 288;

type SaveState = "idle" | "saving" | "saved" | "duplicate" | "no-emoji-list" | "failed";

/**
 * :shortcode: からショートコードを取り出す（カスタム絵文字のときだけ）。
 * 他人のリアクションの文字列なので、NIP-30 で使える文字（英数字と _ -）だけのものに限る（自分のリストに書くため）。使えなければ null
 */
export function shortcodeOf(display: string, imageUrl: string | null): string | null {
  if (imageUrl === null) return null;
  return parseEmojiShortcode(display);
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
  // 参照している絵文字セット（kind:30030）で既に使える絵文字も「追加済み」（自分のリストに重ねて足させない）
  const usable = useCustomEmojis(me);
  const owned =
    shortcode !== null &&
    ((ownList?.tags.some((tag) => tag[0] === "emoji" && tag[1] === shortcode && tag[2] === imageUrl) ??
      false) ||
      usable.some((e) => e.shortcode === shortcode && e.url === imageUrl));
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

  // 追加済みになったら（取り直した版に同じものがあった）理由は出さない
  const message = done
    ? null
    : state === "duplicate"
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
      // 追加済みのときはボタンを出さない（本文に「✓ 追加済み」と出す。押せないボタンは「閉じる」と並ぶとボタンに見える）
      action={
        shortcode !== null && me !== null && !done
          ? {
              label: state === "saving" ? t("web_reaction_emoji_adding") : t("web_reaction_emoji_add"),
              disabled: state === "saving",
              onClick: () => void add(),
            }
          : undefined
      }
    >
      <div className={styles.enlarged}>
        <ReactionDisplay display={display} imageUrl={imageUrl} proxyHeight={ENLARGED_PROXY_HEIGHT} />
        {shortcode !== null && <p className={styles.shortcode}>:{shortcode}:</p>}
        {message && (
          <p className={styles.error} role="alert">
            {message}
          </p>
        )}
        {done && shortcode !== null && me !== null && (
          <p className={styles.added} role="status">
            <CheckIcon className={styles.addedIcon} />
            {t("web_reaction_emoji_added")}
          </p>
        )}
      </div>
    </InfoDialog>
  );
}
