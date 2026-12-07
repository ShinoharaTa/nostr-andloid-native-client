import { use$ } from "applesauce-react/hooks/use-$";
import type { NostrEvent } from "nostr-tools/pure";
import { useMemo } from "react";
import { discardUnsent } from "../../nostr/publish";
import { eventStore } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { hashtagsIn } from "./tags";

// ---- 下書き（新規投稿の 1 枠。ネイティブ KV の compose_draft） ----
//
// [#1138] 下書きはアカウントごとに持つ（キーの末尾に公開鍵）。me = 下書きの持ち主（ログイン中のアカウント）。
// 以前はキーに公開鍵が無く、別のアカウントで投稿シートを開くと前のアカウントの本文が出ていた。
// me が null（未ログイン）なら読まない・保存しない。

/** 下書きのキーの頭（公開鍵を入れる前のキーそのものでもある。古いキーの下書きは誰のものか分からないので使わない） */
export const DRAFT_KEY = "nostrism.compose.draft";

/** me の下書きのキー */
export function draftKey(me: string): string {
  return `${DRAFT_KEY}.${me}`;
}

export function loadDraft(me: string | null): string {
  if (me === null) return "";
  try {
    return localStorage.getItem(draftKey(me)) ?? "";
  } catch {
    return "";
  }
}

/** 下書きを保存する。空白だけなら消す */
export function saveDraft(me: string | null, text: string): void {
  if (me === null) return;
  try {
    if (text.trim() === "") localStorage.removeItem(draftKey(me));
    else localStorage.setItem(draftKey(me), text);
  } catch {
    // 保存できなくても入力は続けられる
  }
}

export function clearDraft(me: string | null): void {
  if (me === null) return;
  try {
    localStorage.removeItem(draftKey(me));
  } catch {
    // 同上
  }
}

// ---- 連投の下書き（本文の下書きとは別枠。ネイティブ saveThreadDraft / loadThreadDraft） ----

/**
 * 連投の下書きのキーの頭（本文 1 枠の下書きとは別キー。こちらもアカウントごと #1138）。
 * 値は { "edit": <本文がスレッドの何番目か>, "segs": [...] }
 */
export const THREAD_DRAFT_KEY = "nostrism.compose.threadDraft";

/** me の連投の下書きのキー */
export function threadDraftKey(me: string): string {
  return `${THREAD_DRAFT_KEY}.${me}`;
}

export type ThreadDraft = { segs: string[]; edit: number };

/** 積んだ段落と本文の位置を保存する。段落が無ければキーごと消す */
export function saveThreadDraft(me: string | null, segs: readonly string[], edit: number): void {
  if (me === null) return;
  try {
    if (segs.length === 0) {
      localStorage.removeItem(threadDraftKey(me));
      return;
    }
    localStorage.setItem(threadDraftKey(me), JSON.stringify({ edit, segs }));
  } catch {
    // 保存できなくても入力は続けられる
  }
}

/** 保存済みの連投下書き。無い・壊れていれば null（ネイティブ loadThreadDraft と同じく edit は 0〜segs.length に丸める） */
export function loadThreadDraft(me: string | null): ThreadDraft | null {
  if (me === null) return null;
  try {
    const raw = localStorage.getItem(threadDraftKey(me));
    if (raw === null) return null;
    const value: unknown = JSON.parse(raw);
    if (typeof value !== "object" || value === null) return null;
    const segs = (value as { segs?: unknown }).segs;
    if (!Array.isArray(segs) || segs.length === 0 || !segs.every((s): s is string => typeof s === "string")) {
      return null;
    }
    const editRaw = (value as { edit?: unknown }).edit;
    const edit =
      typeof editRaw === "number" ? Math.min(Math.max(0, Math.trunc(editRaw)), segs.length) : segs.length;
    return { segs, edit };
  } catch {
    return null;
  }
}

export function clearThreadDraft(me: string | null): void {
  if (me === null) return;
  try {
    localStorage.removeItem(threadDraftKey(me));
  } catch {
    // 同上
  }
}

/** 下書き・連投の下書きのキーか（公開鍵を入れる前の古いキーも含む） */
function isDraftKey(key: string): boolean {
  return (
    key === DRAFT_KEY ||
    key === THREAD_DRAFT_KEY ||
    key.startsWith(`${DRAFT_KEY}.`) ||
    key.startsWith(`${THREAD_DRAFT_KEY}.`)
  );
}

/**
 * [#1138] me 以外の下書き・連投の下書きを消す（me が null なら全部）。公開鍵を入れる前の古いキーの下書きも消す
 * （誰が書いたものか確かめられないので、引き継がない = 別のアカウントの文を出さない）
 */
export function dropOtherDrafts(me: string | null): void {
  try {
    const keep = me === null ? [] : [draftKey(me), threadDraftKey(me)];
    const drop: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i);
      if (key !== null && isDraftKey(key) && !keep.includes(key)) drop.push(key);
    }
    for (const key of drop) localStorage.removeItem(key);
  } catch {
    // 消せない環境は何もしない（下書きはアカウントごとのキーなので、別のアカウントには出ない）
  }
}

/**
 * [#1138] 公開鍵を入れる前の古いキーの下書き・連投の下書きを、me の下書きとして引き継ぐ（me の下書きがまだ無いときだけ）。
 * 呼ぶのは、起動時にログインが復元されたときだけ。古いキーの下書きは、更新前のアプリがこのログイン中のアカウントに
 * 見せていたものなので、引き継いでも新しく見えるものは無い。引き継がないと、更新しただけで書きかけが消える。
 * 古いキーそのものは [dropOtherDrafts] が消す
 */
export function adoptLegacyDrafts(me: string): void {
  try {
    for (const [legacy, own] of [
      [DRAFT_KEY, draftKey(me)],
      [THREAD_DRAFT_KEY, threadDraftKey(me)],
    ] as const) {
      const raw = localStorage.getItem(legacy);
      if (raw !== null && localStorage.getItem(own) === null) localStorage.setItem(own, raw);
    }
  } catch {
    // 移せない環境は何もしない
  }
}

/**
 * [#1138] 下書きをログイン中のアカウントの分だけにする。ログアウト・アカウントの切り替えで、前のアカウントの下書きを消す
 * （Web は共用 PC のブラウザを想定する。DM・ウォレット接続 #537 と同じ扱い）。ログインしたとき（起動時の復元も）には、
 * ほかのアカウントの消し残しと古いキーの下書きを消す（起動時の復元でログインしたときだけ、古いキーの下書きを先に引き継ぐ。
 * [adoptLegacyDrafts]）。起動時の復元に失敗して未ログインになったときは消さない
 * （拡張機能がまだ読めなかっただけ、ということがある。同じアカウントでログインし直せば残っている）。
 * 戻り値は止める関数
 */
export function startComposeDrafts(): () => void {
  const signedIn = (s: { status: string; pubkey: string | null }) => (s.status === "in" ? s.pubkey : null);
  const now = signedIn(useSession.getState());
  if (now !== null) {
    adoptLegacyDrafts(now);
    dropOtherDrafts(now);
  }
  return useSession.subscribe((state, prev) => {
    const me = signedIn(state);
    const before = signedIn(prev);
    if (me === before) return;
    // 起動時の復元でログインした → 古いキーの下書きを引き継ぐ（自分でログインし直したときは引き継がない）
    if (me !== null && prev.status === "loading") adoptLegacyDrafts(me);
    // ログイン・切り替え → 自分の分だけ残す。ログアウト → 全部消す
    dropOtherDrafts(me);
  });
}

// ---- ハッシュタグの使用履歴（ネイティブの used_hashtag） ----

/** 値は [{ "tag": string, "lastUsed": number }]（新しい順） */
export const USED_HASHTAGS_KEY = "nostrism.compose.usedHashtags";
/** Web のみの上限（localStorage を守るため） */
export const USED_HASHTAGS_MAX = 500;

export type UsedHashtag = { tag: string; lastUsed: number };

function readUsed(): UsedHashtag[] {
  try {
    const value: unknown = JSON.parse(localStorage.getItem(USED_HASHTAGS_KEY) ?? "[]");
    if (!Array.isArray(value)) return [];
    return value.filter(
      (v): v is UsedHashtag =>
        typeof v === "object" &&
        v !== null &&
        typeof (v as UsedHashtag).tag === "string" &&
        typeof (v as UsedHashtag).lastUsed === "number",
    );
  } catch {
    return [];
  }
}

/** 使ったハッシュタグ（新しい順）。壊れていれば空 */
export function loadUsedHashtags(): string[] {
  return readUsed().map((u) => u.tag);
}

/** 使ったハッシュタグの詳細（タグ・最終使用時刻。新しい順）。整理画面の一覧用 */
export function loadUsedHashtagsDetailed(): UsedHashtag[] {
  return readUsed();
}

/** 使用履歴から 1 件削除する（この端末だけ。#536 整理画面「履歴から削除」。発行はしない） */
export function removeUsedHashtag(tag: string): void {
  const next = readUsed().filter((u) => u.tag !== tag);
  try {
    localStorage.setItem(USED_HASHTAGS_KEY, JSON.stringify(next));
  } catch {
    // 削除できなくても他の操作には影響しない
  }
}

/** 本文のハッシュタグを使用時刻 ts で記録し直す（新しい順・USED_HASHTAGS_MAX 件まで） */
export function recordHashtags(content: string, ts: number): void {
  const tags = hashtagsIn(content);
  if (tags.length === 0) return;
  const fresh = new Set(tags);
  const next = [...tags.map((tag) => ({ tag, lastUsed: ts })), ...readUsed().filter((u) => !fresh.has(u.tag))]
    .sort((a, b) => b.lastUsed - a.lastUsed)
    .slice(0, USED_HASHTAGS_MAX);
  try {
    localStorage.setItem(USED_HASHTAGS_KEY, JSON.stringify(next));
  } catch {
    // 記録できなくても投稿には影響しない
  }
}

/** 「最近のタグ」チップの件数（ネイティブ RECENT_HASHTAG_CHIPS） */
export const RECENT_HASHTAG_CHIPS = 8;

/** 「最近のタグ」: 使用履歴の新しい順からピン留めを除いて 8 件 */
export function recentHashtagChips(used: readonly string[], pinned: readonly string[]): string[] {
  return used.filter((t) => !pinned.includes(t)).slice(0, RECENT_HASHTAG_CHIPS);
}

/** 入力中の #断片 の候補: ピン留め + 使用履歴から前方一致（断片そのものは除く）8 件 */
export function tagSuggestions(prefix: string, pinned: readonly string[], used: readonly string[]): string[] {
  return [...new Set([...pinned, ...used])].filter((t) => t.startsWith(prefix) && t !== prefix).slice(0, 8);
}

// ---- ピン留めハッシュタグ（kind:30015 / d=pinned。読むだけ。編集は M2） ----

/** ピン留めの上限（ネイティブ PinnedHashtags.MAX） */
export const PINNED_MAX = 15;

/** kind:30015（d=pinned）の t タグを正規化して並び順のまま（ネイティブ PinnedHashtags.parse） */
export function pinnedHashtagsFrom(event?: NostrEvent): string[] {
  if (event?.kind !== 30015) return [];
  if (event.tags.find((t) => t[0] === "d")?.[1] !== "pinned") return [];
  const out = new Set<string>();
  for (const tag of event.tags) {
    if (tag.length < 2 || tag[0] !== "t") continue;
    const trimmed = tag[1].trim();
    const value = (trimmed.startsWith("#") ? trimmed.slice(1) : trimmed).trim().toLowerCase();
    if (!/^[\p{L}\p{Nd}_]+$/u.test(value)) continue;
    out.add(value);
    if (out.size >= PINNED_MAX) break;
  }
  return [...out];
}

/** 自分のピン留めハッシュタグ */
export function usePinnedHashtags(me: string | null): string[] {
  const event = use$(
    () => (me ? eventStore.replaceable({ kind: 30015, pubkey: me, identifier: "pinned" }) : undefined),
    [me],
  );
  return useMemo(() => pinnedHashtagsFrom(event), [event]);
}

// ---- 未送信 → 下書き ----

/**
 * 「下書きに戻す」（ネイティブ unsentToDraft）: 未送信の本文を下書きへ移し、手元の投稿と未送信を消す。
 * 既に下書きがあれば後ろに足す。無ければ false。下書きはログイン中のアカウントのもの（#1138。未送信の行は
 * ログイン中のアカウントの分だけを持っている）
 */
export function unsentToDraft(localId: string): boolean {
  const event = discardUnsent(localId);
  if (!event) return false;
  const me = useSession.getState().pubkey;
  const existing = loadDraft(me);
  saveDraft(me, existing.trim() === "" ? event.content : `${existing}\n\n${event.content}`);
  return true;
}
