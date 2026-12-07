import { npubEncode } from "nostr-tools/nip19";
import type { NostrEvent } from "nostr-tools/pure";
import {
  type DragEvent,
  useCallback,
  useEffect,
  useId,
  useLayoutEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { useT } from "../../i18n";
import { oneLine } from "../../lib/content/labels";
import { markProxyBlocked, originOf, proxiedEmoji } from "../../lib/imageProxy";
import { displayName, pictureOf, useProfile } from "../../nostr/loaders";
import { PublishError, publishEvent } from "../../nostr/publish";
import { eventStore } from "../../nostr/store";
import { currentSigner, useSession } from "../../signer/session";
import { ConfirmDialog } from "../../ui/ConfirmDialog";
import {
  CloseIcon,
  ImageIcon,
  PlayArrowIcon,
  PlaylistAddIcon,
  ReplyIcon,
  VisibilityOffIcon,
} from "../../ui/icons";
import { OriginalName } from "../../ui/OriginalName";
import { showToast } from "../../ui/toast";
import { useVisualViewportHeight } from "../../ui/useVisualViewportHeight";
import { EmojiInsertButton } from "../actions/EmojiInsertButton";
import { type EditAction, Lightbox } from "../media/Lightbox";
import { nip05Label } from "../profile/nip05";
import { NoteContent } from "../timeline/NoteContent";
import { Avatar } from "../timeline/NoteItem";
import {
  type Attachment,
  createAttachment,
  editAttachment,
  humanSize,
  isEditable,
  reprocessImages,
  shownUrl,
  uploadAttachments,
  watchUnprocessable,
} from "./attachments";
import {
  buildNote,
  buildQuote,
  buildReply,
  buildThread,
  type PostContext,
  type PostMedia,
  threadStepSources,
} from "./buildPost";
import styles from "./ComposeDialog.module.css";
import {
  activeEmoji,
  activeMention,
  activeTagPrefix,
  appendHashtag,
  completeHashtag,
  completeMention,
  insertAtCursor,
  insertEmojiShortcode,
  type TextState,
} from "./completion";
import { type ComposeRequest, closeCompose } from "./composeStore";
import { type CustomEmoji, useCustomEmojis } from "./customEmojis";
import { HashtagChipRows, keepFocus, TagChip, toggleTagPin } from "./HashtagChipRows";
import { type ImageResolution, maxDimFor, resolutions, useImageCompression } from "./imageCompression";
import { flippedHorizontally, isEdited, NO_EDIT, rotatedLeft, rotatedRight } from "./imageEdit";
import {
  type MediaServer,
  sameServer,
  serverChoices,
  serverKey,
  serverName,
  UPLOAD_PROTOCOLS,
  uploadServers,
  useMediaServer,
} from "./mediaServer";
import { ProfileAvatar } from "./ProfileAvatar";
import { ProtocolBadge, useProtocolLabel } from "./ProtocolBadge";
import { storeRelayHints } from "./relayHints";
import { type ProfileHit, searchProfiles } from "./searchProfiles";
import {
  clearDraft,
  clearThreadDraft,
  loadDraft,
  loadThreadDraft,
  loadUsedHashtags,
  recentHashtagChips,
  recordHashtags,
  saveDraft,
  saveThreadDraft,
  type ThreadDraft,
  tagSuggestions,
  usePinnedHashtags,
} from "./storage";

/** 連続入力中はメンションを探さない（ネイティブと同じ 120ms） */
const MENTION_DELAY_MS = 120;
/** 絵文字候補の件数（ネイティブと同じ） */
const EMOJI_SUGGEST_MAX = 12;
const EMPTY_THREAD_DRAFT: ThreadDraft = { segs: [], edit: 0 };

/**
 * 送信中の連投の進み具合。sent = 送れた段落の数、dropped = そのうち下書きから外し終えた数、
 * dropSent = 先頭の count 件を下書きから外す
 */
type ThreadFlight = { sent: number; dropped: number; dropSent(count: number): void };

/** 添付を選ぶ input の accept（スマホではカメラ / ギャラリーが開く） */
const ATTACH_ACCEPT = "image/*,video/*";

/** ドラッグ中のものにファイルが含まれるか */
function hasFiles(e: DragEvent<HTMLElement>): boolean {
  return Array.from(e.dataTransfer.types).includes("Files");
}

/**
 * 投稿シート（ネイティブ ComposeSheet.kt の Web 版: 連投・ピン留め編集・添付の解像度の選択なし）。
 * 画面上端寄せのカードをモーダルで開く。本文・入力補完・添付（画像・動画）・返信先 / 引用元・センシティブ指定・送信。
 */
export function ComposeDialog({ request }: { request: ComposeRequest }) {
  const t = useT();
  const { mode } = request;
  const dialog = useRef<HTMLDialogElement>(null);
  const textarea = useRef<HTMLTextAreaElement>(null);
  const me = useSession((s) => s.pubkey);
  // [#1138] 下書きはアカウントごと（me の下書きだけを読み書きする）
  const [value, setValue] = useState<TextState>(() => {
    const draft = mode === "new" ? loadDraft(me) : "";
    const text = draft.trim() === "" ? "" : draft;
    return { text, cursor: text.length };
  });
  const [sensitive, setSensitive] = useState(false);
  const [cwReason, setCwReason] = useState("");
  const [sending, setSending] = useState(false);
  const [sendError, setSendError] = useState<string | null>(null);
  const [confirmDiscard, setConfirmDiscard] = useState(false);
  const [mentionHits, setMentionHits] = useState<ProfileHit[]>([]);
  const profile = useProfile(me ?? undefined);
  const emojis = useCustomEmojis(me);
  const pinned = usePinnedHashtags(me);
  const [used] = useState(loadUsedHashtags);
  const controller = useRef<AbortController | null>(null);
  /** 送信中の連投（連投でなければ null）。「キャンセル」が、送れた段落を下書きから外すのに使う（#1138） */
  const threadFlight = useRef<ThreadFlight | null>(null);
  // コードで本文を変えたら、描画後にカーソルを合わせて本文へフォーカスを戻す
  const moveCursor = useRef(false);
  // 添付（選んだ時点で圧縮を始め、アップロードは送信時。ネイティブ ComposeSheet と同じ）
  const [attachments, setAttachments] = useState<Attachment[]>([]);
  /** 圧縮が終わった添付のバイト数（添付の id → バイト数） */
  const [processedSizes, setProcessedSizes] = useState<ReadonlyMap<string, number>>(() => new Map());
  /** アップロードの完了数（失敗も数える） */
  const [uploadDone, setUploadDone] = useState(0);
  /** [#895] NIP-96 の遅延処理の進み具合（processing_url の percentage。届いていなければ null） */
  const [uploadPercent, setUploadPercent] = useState<number | null>(null);
  /** 向きを編集できる画像添付の id（GIF・アニメーション WebP・読めない画像は入らない） */
  const [editableIds, setEditableIds] = useState<ReadonlySet<string>>(() => new Set());
  /** ライトボックスで開いている添付の id */
  const [lightboxId, setLightboxId] = useState<string | null>(null);
  const fileInput = useRef<HTMLInputElement>(null);
  const mediaServer = useMediaServer((s) => s.server);
  /** [#873] この投稿だけの送信先（null = 設定の送信先）。閉じたら捨てる（設定にも composeStore にも保存しない） */
  const [uploadTarget, setUploadTarget] = useState<MediaServer | null>(null);
  /** まだ revoke していないプレビューの blob: URL（閉じたときにまとめて revoke する） */
  const previews = useRef(new Set<string>());
  // [#1106] 再エンコードできなかった画像は添付から外して知らせる（位置情報などの付いた元のファイルは上げない）
  const rejectUnprocessable = useCallback(
    (target: Attachment) => {
      URL.revokeObjectURL(target.preview);
      previews.current.delete(target.preview);
      setAttachments((list) => list.filter((a) => a.id !== target.id));
      showToast(t("web_compose_image_unprocessable"));
    },
    [t],
  );
  // 添付の解像度（新規投稿のみ。ネイティブ ResolutionSelector の既定と同じ「中」）
  const [resolution, setResolution] = useState<ImageResolution>("mid");
  const compressionPrefs = useImageCompression((s) => s.prefs);
  // 直前の attachments を読むための ref（解像度を変えたときの再圧縮で、依存配列に attachments を入れて
  // ループさせないため）
  const attachmentsRef = useRef(attachments);
  useLayoutEffect(() => {
    attachmentsRef.current = attachments;
  });
  // 解像度（または圧縮設定）を変えたら、添付済みの画像を圧縮し直す（動画・GIF 等は対象外）
  useEffect(() => {
    const maxDim = maxDimFor(resolution, compressionPrefs);
    const list = attachmentsRef.current;
    if (!list.some((a) => a.kind === "image")) return;
    const next = reprocessImages(list, maxDim, compressionPrefs.quality);
    setAttachments(next);
    setProcessedSizes((sizes) => {
      const cleared = new Map(sizes);
      for (const a of next) if (a.kind === "image") cleared.delete(a.id);
      return cleared;
    });
    for (const a of next) {
      if (a.kind !== "image") continue;
      void a.processed.then((p) => {
        if (p) setProcessedSizes((sizes) => new Map(sizes).set(a.id, p.blob.size));
      });
    }
    watchUnprocessable(next, rejectUnprocessable);
  }, [resolution, compressionPrefs, rejectUnprocessable]);

  // 連投（新規投稿のみ）。積んだ段落 + 本文がスレッドの何番目か。下書きは閉じたときに保存する（本文の下書きとは
  // 違い、キー入力のたびには保存しない。ネイティブ ComposeSheet の onDispose と同じ）
  const [thread, setThread] = useState<ThreadDraft>(() =>
    mode === "new" ? (loadThreadDraft(me) ?? EMPTY_THREAD_DRAFT) : EMPTY_THREAD_DRAFT,
  );
  const threadSegments = thread.segs;
  const editIdx = thread.edit;
  /** 送信できた・破棄した（この 2 つのときだけ、閉じても連投の下書きを保存しない） */
  const sentOk = useRef(false);
  const discardedThread = useRef(false);
  const latestThread = useRef(thread);
  useLayoutEffect(() => {
    latestThread.current = thread;
  });
  /** この投稿シートを開いたアカウント（連投の下書きの持ち主） */
  const [owner] = useState(me);
  useEffect(() => {
    return () => {
      if (mode !== "new" || sentOk.current || discardedThread.current) return;
      // [#1138] 開いたアカウントのままのときだけ保存する（ログアウト・切り替えで閉じたときに、消した下書きを戻さない）
      if (useSession.getState().pubkey !== owner) return;
      saveThreadDraft(owner, latestThread.current.segs, latestThread.current.edit);
    };
  }, [mode, owner]);

  /** 本文を変える（新規投稿は入力のたびに下書きへ保存） */
  function update(next: TextState, fromCode: boolean) {
    if (next === value) return;
    if (fromCode) moveCursor.current = true;
    setValue(next);
    if (mode === "new") saveDraft(me, next.text);
  }

  /** 閉じる操作の入口（✗・背景・Esc / 戻る）。書きかけ・添付ありなら確認を挟む。送信中は閉じない */
  function attemptClose() {
    if (sending) return;
    if (value.text.trim() !== "" || attachments.length > 0) setConfirmDiscard(true);
    else closeCompose();
  }
  const latestAttemptClose = useRef(attemptClose);
  useLayoutEffect(() => {
    latestAttemptClose.current = attemptClose;
  });

  /** 画像・動画を添付に足して圧縮を始める（それ以外のファイルは無視）。1 件でも足したら true */
  function addFiles(files: Iterable<File>): boolean {
    if (sending) return false;
    const added: Attachment[] = [];
    for (const file of files) {
      const attachment = createAttachment(file);
      if (attachment) added.push(attachment);
    }
    if (added.length === 0) return false;
    for (const attachment of added) {
      previews.current.add(attachment.preview);
      void attachment.processed.then((p) => {
        if (p) setProcessedSizes((sizes) => new Map(sizes).set(attachment.id, p.blob.size));
      });
      void isEditable(attachment).then((ok) => {
        if (ok) setEditableIds((ids) => new Set(ids).add(attachment.id));
      });
    }
    setAttachments((list) => [...list, ...added]);
    watchUnprocessable(added, rejectUnprocessable);
    return true;
  }

  function removeAttachment(target: Attachment) {
    for (const url of [target.preview, target.edited]) {
      if (!url) continue;
      URL.revokeObjectURL(url);
      previews.current.delete(url);
    }
    setAttachments((list) => list.filter((a) => a.id !== target.id));
  }

  /**
   * ライトボックスの編集（回転・左右反転・元に戻す）。その添付だけ送信用の画像を作り直し（dim・blurhash も取り直す）、
   * できたらプレビュー（サムネイルとライトボックス）を差し替える。作り直しを重ねたら最後に始めた結果だけを使う。
   */
  function editImage(id: string, action: EditAction) {
    if (sending) return;
    const current = attachmentsRef.current.find((a) => a.id === id);
    if (current?.kind !== "image") return;
    const edit =
      action === "reset"
        ? NO_EDIT
        : action === "rotateLeft"
          ? rotatedLeft(current.edit)
          : action === "rotateRight"
            ? rotatedRight(current.edit)
            : flippedHorizontally(current.edit);
    const next = editAttachment(
      current,
      edit,
      maxDimFor(resolution, compressionPrefs),
      compressionPrefs.quality,
    );
    attachmentsRef.current = attachmentsRef.current.map((a) => (a.id === id ? next : a));
    setAttachments((list) => list.map((a) => (a.id === id ? next : a)));
    setProcessedSizes((sizes) => {
      const cleared = new Map(sizes);
      cleared.delete(id);
      return cleared;
    });
    watchUnprocessable([next], rejectUnprocessable);
    void next.processed.then((p) => {
      const latest = attachmentsRef.current.find((a) => a.id === id);
      if (!p || !latest || latest.processed !== next.processed) return;
      setProcessedSizes((sizes) => new Map(sizes).set(id, p.blob.size));
      const edited = isEdited(edit) ? URL.createObjectURL(p.blob) : undefined;
      if (edited) previews.current.add(edited);
      const stale = latest.edited;
      attachmentsRef.current = attachmentsRef.current.map((a) => (a.id === id ? { ...a, edited } : a));
      setAttachments((list) => list.map((a) => (a.id === id ? { ...a, edited } : a)));
      if (stale) {
        URL.revokeObjectURL(stale);
        previews.current.delete(stale);
      }
    });
  }

  // 閉じたらプレビューの blob: URL を解放する
  useEffect(() => {
    const urls = previews.current;
    return () => {
      for (const url of urls) URL.revokeObjectURL(url);
      urls.clear();
    };
  }, []);

  useEffect(() => {
    const d = dialog.current;
    if (d && !d.open) d.showModal();
    const el = textarea.current;
    if (el) {
      el.focus();
      el.setSelectionRange(el.value.length, el.value.length);
    }
  }, []);

  // カードの外（dialog 自身 = 背景）の押下
  useEffect(() => {
    const d = dialog.current;
    if (!d) return;
    const onClick = (e: globalThis.MouseEvent) => {
      if (e.target === d) latestAttemptClose.current();
    };
    d.addEventListener("click", onClick);
    return () => d.removeEventListener("click", onClick);
  }, []);

  // ソフトキーボードが出たら見えている高さにカードを収める
  useVisualViewportHeight(dialog, "--compose-vvh");

  useLayoutEffect(() => {
    const el = textarea.current;
    if (!el) return;
    if (moveCursor.current) {
      moveCursor.current = false;
      el.focus();
      el.setSelectionRange(value.cursor, value.cursor);
    }
    el.style.height = "auto";
    el.style.height = `${el.scrollHeight}px`;
  }, [value]);

  // ---- 入力補完（カーソル直前のトークン。絵文字 > メンション > ハッシュタグの 1 種だけ出す） ----
  const before = value.text.slice(0, value.cursor);
  const emojiFrag = activeEmoji(before);
  const emojiHits = useMemo(() => {
    if (emojiFrag === null) return [];
    const frag = emojiFrag.toLowerCase();
    return emojis.filter((e) => e.shortcode.toLowerCase().startsWith(frag)).slice(0, EMOJI_SUGGEST_MAX);
  }, [emojis, emojiFrag]);
  const mentionFrag = activeMention(before);
  useEffect(() => {
    if (mentionFrag === null) {
      setMentionHits([]);
      return;
    }
    const timer = setTimeout(() => setMentionHits(searchProfiles(mentionFrag)), MENTION_DELAY_MS);
    return () => clearTimeout(timer);
  }, [mentionFrag]);
  const tagPrefix = activeTagPrefix(before);
  const suggestions = tagPrefix === null ? [] : tagSuggestions(tagPrefix, pinned, used);
  const recent = recentHashtagChips(used, pinned);

  /** ピン留め・最近のタグ: 入力中の #断片 に前方一致なら補完、でなければカーソル位置に足す */
  function insertTag(tag: string) {
    update(
      tagPrefix !== null && tag.startsWith(tagPrefix)
        ? completeHashtag(value, tag)
        : appendHashtag(value, tag),
      true,
    );
  }

  // ---- 連投（新規投稿のみ。ネイティブ ComposeSheet の threadParts / onEdit / onDelete） ----
  // 一覧に出すスレッド全体（積んだぶん + いま書いている本文）。空の本文はまだ書いていないだけなので並びに入れない
  const threadParts: string[] =
    value.text.trim() !== ""
      ? [...threadSegments.slice(0, editIdx), value.text, ...threadSegments.slice(editIdx)]
      : threadSegments;
  const bodyRow = value.text.trim() !== "" ? editIdx : -1;
  /** 一覧の行 index → threadSegments の index（本文が並びに居るかで 1 つずれる） */
  function toSegmentIndex(i: number): number {
    return bodyRow >= 0 && i > bodyRow ? i - 1 : i;
  }

  /** 積んだ段落を本文へ戻し、いま書いていた本文はその段落が居た位置へ積む（並び順は変わらない） */
  function editThreadSegment(i: number) {
    const si = toSegmentIndex(i);
    const picked = threadSegments[si];
    const rest = [...threadSegments.slice(0, si), ...threadSegments.slice(si + 1)];
    if (value.text.trim() !== "") {
      const insertAt = si < editIdx ? editIdx - 1 : editIdx;
      setThread({
        segs: [...rest.slice(0, insertAt), value.text.trimEnd(), ...rest.slice(insertAt)],
        edit: i,
      });
    } else {
      setThread({ segs: rest, edit: i > editIdx ? i - 1 : i });
    }
    update({ text: picked, cursor: picked.length }, true);
  }

  /** ✗ でその段落を取り消す */
  function deleteThreadSegment(i: number) {
    const si = toSegmentIndex(i);
    setThread((t) => ({
      segs: [...t.segs.slice(0, si), ...t.segs.slice(si + 1)],
      edit: si < t.edit ? t.edit - 1 : t.edit,
    }));
  }

  /** 「連投に追加」: いま書いている位置へ本文を積み、入力欄を空にする */
  function addToThread() {
    if (value.text.trim() === "") return;
    setThread((t) => ({
      segs: [...t.segs.slice(0, t.edit), value.text.trimEnd(), ...t.segs.slice(t.edit)],
      edit: t.edit + 1,
    }));
    update({ text: "", cursor: 0 }, true);
  }

  // ---- 送信 ----
  const canSend =
    !sending &&
    (value.text.trim() !== "" || attachments.length > 0 || mode === "quote" || threadSegments.length > 0);
  const sendLabel =
    mode === "new" && threadSegments.length > 0
      ? t("compose_thread")
      : mode === "reply"
        ? t("compose_reply")
        : mode === "quote"
          ? t("compose_quote")
          : t("compose_send");
  const dialogLabel =
    mode === "reply" ? t("compose_reply") : mode === "quote" ? t("compose_quote") : t("fab_post");

  async function send() {
    if (!canSend) return;
    if (me === null) {
      setSendError(t("compose_send_failed"));
      return;
    }
    const content = value.text.trim() === "" ? "" : value.text.trimEnd();
    const cw = sensitive ? cwReason.trim() : null;
    const ctx: PostContext = {
      me,
      emojis: new Map(emojis.map((e) => [e.shortcode, e.url])),
      hints: storeRelayHints(me),
      lookup: (id) => eventStore.getEvent(id),
    };
    const list = attachments;
    const isThread = threadSegments.length > 0;
    // 積んだ段落 + いま書いている本文（editIdx の位置）。連投でなければ空
    const raw = isThread
      ? [...threadSegments.slice(0, editIdx), content, ...threadSegments.slice(editIdx)]
      : [];
    const ac = new AbortController();
    controller.current = ac;
    setSending(true);
    setSendError(null);
    setUploadDone(0);
    setUploadPercent(null);
    let media: PostMedia[] = [];
    let sentCount = 0;
    /**
     * [#533] 連投のうち送れた段落（先頭の count 件）を下書きから外し、残りだけを新しい連投の下書きにする
     * （送れた段落を送り直すと二重投稿になる。root/reply は次に送るときに新しく組み直す）。
     * 途中の失敗と、途中の「キャンセル」（#1138）の両方で通す
     */
    const dropSent = (count: number) => {
      const sources = threadStepSources(raw, media, editIdx);
      const pending = sources.slice(count);
      // 添付はもともと editIdx の段落に付けていた。まだ送れていなければ次に引き継ぎ、送れていれば
      // 別の段落へ誤って付かないよう外す。
      const mediaPending = media.length > 0 && editIdx >= count;
      const currentPos = mediaPending ? editIdx - count : 0;
      const newBody = pending[currentPos];
      // [#1138] 本文は残りの中での元の位置（currentPos）に置く。先頭（0）に置くと、添付付きの本文が
      // 前の段落を追い越して、送り直しの順番が入れ替わる
      setThread({
        segs: [...pending.slice(0, currentPos), ...pending.slice(currentPos + 1)],
        edit: currentPos,
      });
      update({ text: newBody, cursor: newBody.length }, true);
      if (media.length > 0 && !mediaPending) {
        for (const a of list) {
          URL.revokeObjectURL(a.preview);
          if (a.edited) URL.revokeObjectURL(a.edited);
        }
        previews.current.clear();
        setAttachments([]);
        setProcessedSizes(new Map());
      }
      showToast(t("web_compose_thread_partial", count));
    };
    const flight: ThreadFlight = { sent: 0, dropped: 0, dropSent };
    threadFlight.current = isThread ? flight : null;
    try {
      // 添付は先にアップロードする（1 件でも失敗したら投稿しない）
      if (list.length > 0) {
        const signer = currentSigner();
        if (!signer) throw new Error("no signer");
        media = await uploadAttachments(list, {
          servers: uploadTarget ? [uploadTarget] : uploadServers(mediaServer),
          signer,
          signal: ac.signal,
          onProgress: (done) => {
            if (ac.signal.aborted) return;
            setUploadDone(done);
            setUploadPercent(null);
          },
          onPercentage: (percentage) => {
            if (!ac.signal.aborted) setUploadPercent(Math.round(percentage));
          },
        });
      }
      if (isThread) {
        // [#533] 連投: 先頭から順に発行し、前の段落の id が決まってから次を署名する（自己スレッド化）。
        const steps = buildThread(raw, cw, ctx, media, editIdx);
        let rootId: string | null = null;
        let prevId: string | null = null;
        for (const step of steps) {
          const prior = rootId !== null && prevId !== null ? { rootId, prevId } : null;
          const signed = await publishEvent(step.build(prior), { signal: ac.signal });
          recordHashtags(step.content, signed.created_at);
          rootId = rootId ?? signed.id;
          prevId = signed.id;
          sentCount += 1;
          flight.sent = sentCount;
        }
      } else {
        const draft =
          request.mode === "reply"
            ? buildReply(request.target, content, cw, ctx, media)
            : request.mode === "quote"
              ? buildQuote(request.target, content, cw, ctx, media)
              : buildNote(content, cw, ctx, media);
        const signed = await publishEvent(draft, { signal: ac.signal });
        recordHashtags(content, signed.created_at);
      }
      // ネイティブと同じく、返信・引用の送信でも新規投稿の下書きを消す
      sentOk.current = true;
      clearDraft(me);
      clearThreadDraft(me);
      closeCompose();
    } catch (e) {
      if (ac.signal.aborted || (e instanceof PublishError && e.reason === "aborted")) {
        // キャンセル済み（もう編集に戻っている）。連投の送れた分は cancelSend が外してある（#1138）。
        // 中止が署名後の確認を過ぎていて、外した後にもう 1 件送れていたときだけ、ここで外し直す
        if (isThread && sentCount > flight.dropped) dropSent(sentCount);
        return;
      }
      if (isThread && sentCount > 0) dropSent(sentCount);
      else setSendError(t("compose_send_failed"));
      setSending(false);
    } finally {
      if (controller.current === ac) controller.current = null;
      if (threadFlight.current === flight) threadFlight.current = null;
    }
  }

  /**
   * 送信中の「キャンセル」: アップロード・署名待ちを打ち切って編集に戻る（本文・添付は残す）。
   * [#1138] 連投で既に送れた段落があれば、その場で下書きから外す（残したままだと、送り直しで 1 段落目から別の id で
   * 出し直して二重投稿になる）。止めた署名が返るのを待たない（署名アプリの応答が遅いと、その間に送り直せてしまう）
   */
  function cancelSend() {
    controller.current?.abort();
    controller.current = null;
    const flight = threadFlight.current;
    threadFlight.current = null;
    if (flight !== null && flight.sent > 0) {
      flight.dropped = flight.sent;
      flight.dropSent(flight.sent);
    }
    setSending(false);
  }

  return (
    <>
      <dialog
        ref={dialog}
        className={styles.dialog}
        aria-label={dialogLabel}
        onCancel={(e) => {
          e.preventDefault();
          attemptClose();
        }}
        // ブラウザが強制で閉じた場合（下書きは入力のたびに保存済み）
        onClose={() => closeCompose()}
        // PC: ファイルのドラッグ & ドロップと貼り付けで添付する
        onDragOver={(e) => {
          if (!hasFiles(e)) return;
          e.preventDefault();
          e.dataTransfer.dropEffect = sending ? "none" : "copy";
        }}
        onDrop={(e) => {
          if (!hasFiles(e)) return;
          e.preventDefault();
          addFiles(Array.from(e.dataTransfer.files));
        }}
        onPaste={(e) => {
          if (addFiles(Array.from(e.clipboardData.files))) e.preventDefault();
        }}
      >
        <div className={styles.card}>
          <div className={styles.head}>
            {me !== null && <ProfileAvatar pubkey={me} size={22} />}
            <span className={styles.name}>
              {me !== null ? displayName(profile, me, "npub") : t("compose_you")}
            </span>
            <button
              type="button"
              className={styles.close}
              aria-label={t("common_close")}
              disabled={sending}
              onClick={attemptClose}
            >
              <CloseIcon className={styles.closeIcon} />
            </button>
          </div>
          <div className={styles.scroll}>
            {threadSegments.length > 0 && (
              <ThreadSegmentList
                parts={threadParts}
                editIndex={bodyRow}
                onEdit={editThreadSegment}
                onDelete={deleteThreadSegment}
              />
            )}
            <textarea
              ref={textarea}
              className={styles.body}
              aria-label={t("web_compose_body_label")}
              placeholder={t("compose_placeholder")}
              value={value.text}
              onChange={(e) => {
                const el = e.currentTarget;
                update({ text: el.value, cursor: el.selectionStart ?? el.value.length }, false);
              }}
              onSelect={(e) => {
                const cursor = e.currentTarget.selectionStart;
                setValue((v) => (v.cursor === cursor ? v : { ...v, cursor }));
              }}
              onKeyDown={(e) => {
                if ((e.metaKey || e.ctrlKey) && e.key === "Enter" && !e.nativeEvent.isComposing) {
                  e.preventDefault();
                  if (canSend) void send();
                }
              }}
            />
            {emojiHits.length > 0 ? (
              <>
                <p className={styles.hint}>{t("compose_emoji_suggest")}</p>
                <div className={styles.chips}>
                  {emojiHits.map((emoji) => (
                    <EmojiChip
                      key={emoji.shortcode}
                      emoji={emoji}
                      onClick={() => update(insertEmojiShortcode(value, emoji.shortcode), true)}
                    />
                  ))}
                </div>
              </>
            ) : mentionHits.length > 0 ? (
              <>
                <p className={styles.hint}>{t("compose_mention_suggest")}</p>
                <div className={styles.mentions}>
                  {mentionHits.map((hit) => (
                    <button
                      key={hit.pubkey}
                      type="button"
                      className={styles.mention}
                      onMouseDown={keepFocus}
                      onClick={() => update(completeMention(value, npubEncode(hit.pubkey)), true)}
                    >
                      <ProfileAvatar pubkey={hit.pubkey} size={28} />
                      <span className={styles.mentionText}>
                        <span className={styles.mentionName}>
                          {hit.nickname ?? (hit.name || nip05Label(hit.handle))}
                          <OriginalName name={hit.nickname && hit.name !== hit.nickname ? hit.name : null} />
                        </span>
                        {hit.handle !== "" && (
                          <span className={styles.mentionHandle}>{nip05Label(hit.handle)}</span>
                        )}
                      </span>
                    </button>
                  ))}
                </div>
              </>
            ) : (
              <>
                {suggestions.length > 0 && (
                  <>
                    <p className={styles.hint}>{t("compose_suggest")}</p>
                    <div className={styles.chips}>
                      {suggestions.map((tag) => (
                        <TagChip
                          key={tag}
                          tag={tag}
                          pinned={pinned.includes(tag)}
                          onClick={() => update(completeHashtag(value, tag), true)}
                          onToggle={(pin) => toggleTagPin(me, pinned, tag, pin)}
                        />
                      ))}
                    </div>
                  </>
                )}
                {/* [#393] 「📌 ピン留め」は常時表示（末尾に「整理…」）→「最近のタグ」の2段（ネイティブと同じ。C3） */}
                <HashtagChipRows
                  pinned={pinned}
                  recent={recent}
                  onTap={insertTag}
                  onToggle={(tag, pin) => toggleTagPin(me, pinned, tag, pin)}
                />
              </>
            )}
            {attachments.length > 0 && (
              <AttachmentList
                attachments={attachments}
                processedSizes={processedSizes}
                removable={!sending}
                onRemove={removeAttachment}
                onOpen={(a) => setLightboxId(a.id)}
              />
            )}
            {lightboxId !== null && (
              <AttachmentLightbox
                attachments={attachments}
                id={lightboxId}
                editableIds={editableIds}
                onEdit={editImage}
                onClose={() => setLightboxId(null)}
              />
            )}
            {attachments.some((a) => a.kind === "image") && (
              <fieldset className={styles.resolutionRow}>
                <legend className={styles.hint}>{t("compose_resolution")}</legend>
                <div className={styles.resolutionGroup}>
                  {resolutions().map(([value, label]) => (
                    <button
                      key={value}
                      type="button"
                      className={styles.resolutionButton}
                      aria-pressed={resolution === value}
                      onClick={() => setResolution(value)}
                    >
                      {label}
                    </button>
                  ))}
                </div>
              </fieldset>
            )}
            {/* 動画は再エンコードしない（#603 案 A）。解像度チップは画像だけに効くので、その下に添える */}
            {attachments.some((a) => a.kind === "video") && (
              <p className={styles.uploadTargetHint}>{t("web_compose_video_as_is")}</p>
            )}
            {attachments.length > 0 && (
              <UploadTargetSelect
                settings={mediaServer}
                target={uploadTarget}
                disabled={sending}
                onChange={setUploadTarget}
              />
            )}
          </div>
          {request.mode !== "new" && (
            <div className={styles.context}>
              {request.mode === "reply" ? (
                <ReplyTargetLine target={request.target} />
              ) : (
                <QuoteContextCard target={request.target} />
              )}
            </div>
          )}
          {sendError !== null && (
            <p role="alert" className={styles.error}>
              {sendError}
            </p>
          )}
          {sensitive && !sending && (
            <div className={styles.reason}>
              <input
                type="text"
                className={styles.reasonInput}
                aria-label={t("web_compose_cw_reason_label")}
                placeholder={t("compose_cw_reason_hint")}
                value={cwReason}
                onChange={(e) => setCwReason(e.currentTarget.value)}
              />
            </div>
          )}
          <div className={styles.bar}>
            {sending ? (
              <>
                <span className={styles.spinner} aria-hidden="true" />
                <span className={styles.sendingText}>
                  {attachments.length > 0
                    ? t("compose_uploading_fmt", uploadDone, attachments.length) +
                      (uploadPercent !== null ? ` ${uploadPercent}%` : "")
                    : t("compose_posting")}
                </span>
                <span className={styles.spacer} />
                <button type="button" className={styles.cancel} onClick={cancelSend}>
                  {t("common_cancel")}
                </button>
              </>
            ) : (
              <>
                <div className={styles.tools}>
                  <button
                    type="button"
                    className={styles.tool}
                    aria-label={t("web_attach_media")}
                    onClick={() => fileInput.current?.click()}
                  >
                    <ImageIcon className={styles.toolIcon} />
                  </button>
                  <input
                    ref={fileInput}
                    type="file"
                    accept={ATTACH_ACCEPT}
                    multiple
                    hidden
                    onChange={(e) => {
                      const input = e.currentTarget;
                      addFiles(Array.from(input.files ?? []));
                      // 同じファイルをもう一度選べるように空にする
                      input.value = "";
                    }}
                  />
                  <EmojiInsertButton onInsert={(str) => update(insertAtCursor(value, str), true)} />
                  <button
                    type="button"
                    className={styles.tool}
                    aria-pressed={sensitive}
                    aria-label={sensitive ? t("compose_sensitive_on") : t("compose_sensitive")}
                    onClick={() => setSensitive((v) => !v)}
                  >
                    <VisibilityOffIcon className={styles.toolIcon} />
                  </button>
                  {mode === "new" && (
                    <>
                      <button
                        type="button"
                        className={styles.tool}
                        aria-label={t("compose_add_thread")}
                        disabled={value.text.trim() === ""}
                        onClick={addToThread}
                      >
                        <PlaylistAddIcon className={styles.toolIcon} />
                      </button>
                      {threadSegments.length > 0 && (
                        <span className={styles.threadCount}>
                          {t("compose_thread_count_fmt", editIdx + 1)}
                        </span>
                      )}
                    </>
                  )}
                </div>
                <button type="button" className={styles.send} disabled={!canSend} onClick={() => void send()}>
                  {sendLabel}
                </button>
              </>
            )}
          </div>
        </div>
      </dialog>
      {confirmDiscard && (
        <ConfirmDialog
          title={t("compose_discard_title")}
          text={t("compose_discard_text")}
          confirmLabel={t("compose_discard_confirm")}
          destructive
          onConfirm={() => {
            // 返信・引用の破棄では新規投稿の下書きを消さない（ネイティブの onDispose と同じ）
            if (mode === "new") {
              clearDraft(me);
              discardedThread.current = true;
              clearThreadDraft(me);
            }
            closeCompose();
          }}
          onDismiss={() => setConfirmDiscard(false)}
        />
      )}
    </>
  );
}

/**
 * [#873] 「送信先」（ネイティブ UploadTargetSelector）。添付があるときに出し、選べる送信先（方式の見出しで分ける）から選ぶ。
 * 選んだ送信先はその投稿だけに効く（呼び出し側が状態を持ち、設定は変えない）。target が null なら設定の送信先。
 */
function UploadTargetSelect({
  settings,
  target,
  disabled,
  onChange,
}: {
  settings: MediaServer | null;
  target: MediaServer | null;
  disabled: boolean;
  onChange(target: MediaServer | null): void;
}) {
  const t = useT();
  const protocolLabel = useProtocolLabel();
  const selectId = useId();
  const hintId = useId();
  // 設定の送信先 = 試す順の先頭（未設定なら既定の一覧の先頭）
  const settingsCurrent = uploadServers(settings)[0];
  const current = target ?? settingsCurrent;
  const choices = serverChoices(settings);
  return (
    <div className={styles.uploadTarget}>
      <div className={styles.uploadTargetRow}>
        <label htmlFor={selectId} className={styles.uploadTargetLabel}>
          {t("compose_upload_target")}
        </label>
        <select
          id={selectId}
          className={styles.uploadTargetSelect}
          value={serverKey(current)}
          disabled={disabled}
          aria-describedby={hintId}
          onChange={(e) => {
            const next = choices.find((s) => serverKey(s) === e.currentTarget.value);
            // 設定の送信先を選び直したら設定どおり（未設定なら既定の一覧を順に試す）に戻す
            if (next) onChange(sameServer(next, settingsCurrent) ? null : next);
          }}
        >
          {UPLOAD_PROTOCOLS.map((p) => (
            <optgroup key={p} label={protocolLabel(p)}>
              {choices
                .filter((s) => s.protocol === p)
                .map((s) => (
                  <option key={serverKey(s)} value={serverKey(s)}>
                    {serverName(s.url)}
                  </option>
                ))}
            </optgroup>
          ))}
        </select>
        <ProtocolBadge protocol={current.protocol} />
      </div>
      <p id={hintId} className={styles.uploadTargetHint}>
        {t("compose_upload_target_hint")}
      </p>
    </div>
  );
}

/**
 * 添付の一覧（ネイティブ ImageCarousel / VideoCarousel。84px のサムネ + 右上の ✗ + 下に容量）。
 * 画像 → 動画の順に並べる（本文へ足す URL と同じ順）。
 */
function AttachmentList({
  attachments,
  processedSizes,
  removable,
  onRemove,
  onOpen,
}: {
  attachments: readonly Attachment[];
  processedSizes: ReadonlyMap<string, number>;
  removable: boolean;
  onRemove(attachment: Attachment): void;
  onOpen(attachment: Attachment): void;
}) {
  const t = useT();
  const ordered = [
    ...attachments.filter((a) => a.kind === "image"),
    ...attachments.filter((a) => a.kind === "video"),
  ];
  return (
    <ul className={styles.attachments} aria-label={t("web_attachments")}>
      {ordered.map((a) => {
        const original = a.file.size;
        const processed = processedSizes.get(a.id);
        const label =
          a.kind === "image" && processed === undefined
            ? t("compose_compressing")
            : processed !== undefined && processed < original
              ? `${humanSize(original)}→${humanSize(processed)}`
              : humanSize(original);
        return (
          <li key={a.id} className={styles.attachment}>
            <div className={styles.thumb}>
              {a.kind === "image" ? (
                <button
                  type="button"
                  className={styles.thumbOpen}
                  aria-label={t("web_compose_attachment_open")}
                  onClick={() => onOpen(a)}
                >
                  <img
                    className={styles.thumbMedia}
                    src={shownUrl(a)}
                    alt={t("compose_attachment")}
                    decoding="async"
                  />
                </button>
              ) : (
                <>
                  <video
                    className={styles.thumbMedia}
                    src={a.preview}
                    aria-label={t("web_attachment_video")}
                    muted
                    playsInline
                    preload="metadata"
                  />
                  <PlayArrowIcon className={styles.thumbPlay} />
                </>
              )}
              {removable && (
                <button
                  type="button"
                  className={styles.remove}
                  aria-label={t("common_delete")}
                  onClick={() => onRemove(a)}
                >
                  <CloseIcon className={styles.removeIcon} />
                </button>
              )}
            </div>
            <span className={styles.size}>{label}</span>
          </li>
        );
      })}
    </ul>
  );
}

/** 添付の画像をライトボックスで開く（複数枚なら前後に移れる。編集メニューは編集できる画像だけ） */
function AttachmentLightbox({
  attachments,
  id,
  editableIds,
  onEdit,
  onClose,
}: {
  attachments: readonly Attachment[];
  id: string;
  editableIds: ReadonlySet<string>;
  onEdit(id: string, action: EditAction): void;
  onClose(): void;
}) {
  const images = attachments.filter((a) => a.kind === "image");
  const index = Math.max(
    0,
    images.findIndex((a) => a.id === id),
  );
  return (
    <Lightbox
      items={images.map((a) => ({ url: shownUrl(a) }))}
      index={index}
      onClose={onClose}
      edit={{
        canEdit: (i) => editableIds.has(images[i]?.id ?? ""),
        isEdited: (i) => isEdited(images[i]?.edit ?? NO_EDIT),
        onAction: (i, action) => {
          const target = images[i];
          if (target) onEdit(target.id, action);
        },
      }}
    />
  );
}

/**
 * 連投で積んだ段落の一覧（ネイティブ ThreadSegmentList: 番号・3 行まで・編集中の行は背景で示す）。
 * いま書いている本文もこの並びに入れて出す（editIndex がその行。負ならどの行も編集中ではない）。
 */
function ThreadSegmentList({
  parts,
  editIndex,
  onEdit,
  onDelete,
}: {
  parts: readonly string[];
  editIndex: number;
  onEdit(i: number): void;
  onDelete(i: number): void;
}) {
  const t = useT();
  return (
    <ol className={styles.threadList} aria-label={t("compose_thread")}>
      {parts.map((part, i) => {
        const editing = i === editIndex;
        const rowClass = editing ? `${styles.threadRow} ${styles.threadRowEditing}` : styles.threadRow;
        return (
          // biome-ignore lint/suspicious/noArrayIndexKey: 段落はただの文字列で並び順そのものが意味を持つ（同じ内容の段落もあり得る）
          <li key={i} className={rowClass}>
            <span className={styles.threadNum}>{i + 1}</span>
            {editing ? (
              <span className={styles.threadText}>{part}</span>
            ) : (
              <button type="button" className={styles.threadTextButton} onClick={() => onEdit(i)}>
                {part}
              </button>
            )}
            {editing ? (
              <span className={styles.threadEditing}>{t("compose_thread_editing")}</span>
            ) : (
              <button
                type="button"
                className={styles.threadRemove}
                aria-label={t("compose_thread_remove")}
                onClick={() => onDelete(i)}
              >
                <CloseIcon className={styles.threadRemoveIcon} />
              </button>
            )}
          </li>
        );
      })}
    </ol>
  );
}

/** 絵文字候補のチップ（画像 + :code:）。プロキシが読めなければ元 URL で 1 度だけ取り直す */
function EmojiChip({ emoji, onClick }: { emoji: CustomEmoji; onClick(): void }) {
  const [src, setSrc] = useState<string | null>(() => proxiedEmoji(emoji.url, 80));

  function onError() {
    const origin = originOf(src);
    if (origin) {
      markProxyBlocked(origin);
      setSrc(origin);
    } else {
      setSrc(null);
    }
  }

  return (
    <button
      type="button"
      className={styles.chip}
      aria-label={`:${emoji.shortcode}:`}
      onMouseDown={keepFocus}
      onClick={onClick}
    >
      {src !== null && (
        <img
          className={styles.emoji}
          src={src}
          alt=""
          loading="lazy"
          decoding="async"
          referrerPolicy="no-referrer"
          onError={onError}
        />
      )}
      :{emoji.shortcode}:
    </button>
  );
}

/** 返信先の 1 行「◁ (アバター) 名前: 本文…」 */
function ReplyTargetLine({ target }: { target: NostrEvent }) {
  const profile = useProfile(target.pubkey);
  const picture = pictureOf(profile);
  return (
    <p className={styles.replyLine}>
      <ReplyIcon className={styles.replyIcon} />
      <Avatar key={picture} url={picture} size="sm" seed={target.pubkey} pubkey={target.pubkey} />
      <span
        className={styles.replyText}
      >{`${displayName(profile, target.pubkey, "npub")}: ${oneLine(target.content)}`}</span>
    </p>
  );
}

/** 引用元のカード（見出し・作者・本文 2 行） */
function QuoteContextCard({ target }: { target: NostrEvent }) {
  const t = useT();
  const profile = useProfile(target.pubkey);
  return (
    <div className={styles.quote}>
      <p className={styles.quoteLabel}>{t("compose_quote_of")}</p>
      <div className={styles.quoteAuthor}>
        <ProfileAvatar pubkey={target.pubkey} size={28} />
        <span className={styles.quoteName}>{displayName(profile, target.pubkey, "npub")}</span>
      </div>
      <div className={styles.quoteBody}>
        <NoteContent event={target} variant="quote" />
      </div>
    </div>
  );
}
