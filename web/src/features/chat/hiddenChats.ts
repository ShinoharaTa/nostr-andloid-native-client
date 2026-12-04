import { create } from "zustand";
import { t } from "../../i18n";
import { showToast } from "../../ui/toast";

// ---- [#1062] フォロー中のタイムラインに出さないパブリックチャット（ネイティブ model/HiddenChats.kt #1061） ----

/**
 * フォロー中のタイムラインに出さないパブリックチャット 1 件。name は隠したときの名前
 * （設定の一覧に出す。チャンネルの情報が手元に無くても読めるように控える）。
 */
export type HiddenChat = { id: string; name: string };

/**
 * 値は HiddenChat[]。**このブラウザだけの設定**（NIP-78 の同期にも、ミュートリスト kind:10000 にも入れない。
 * ネイティブも端末ローカル）。ルームを開く・通知・ほかのカラムには関係しない。
 */
export const HIDDEN_CHATS_KEY = "nostrism.feed.hiddenChats";

/** 保存値を読む。無い・壊れているときは空。id が空のもの・同じ id の 2 つ目は捨てる */
export function decodeHiddenChats(raw: string | null): HiddenChat[] {
  if (raw === null || raw === "") return [];
  let value: unknown;
  try {
    value = JSON.parse(raw);
  } catch {
    return [];
  }
  if (!Array.isArray(value)) return [];
  const seen = new Set<string>();
  const out: HiddenChat[] = [];
  for (const item of value) {
    if (typeof item !== "object" || item === null) continue;
    const { id, name } = item as Record<string, unknown>;
    if (typeof id !== "string" || id === "" || seen.has(id)) continue;
    seen.add(id);
    out.push({ id, name: typeof name === "string" ? name : "" });
  }
  return out;
}

/** id を隠す（末尾に足す）。もう入っていれば、名前が分かったときだけ名前を入れ直す。変わらなければ同じ配列を返す */
export function hideChat(
  list: readonly HiddenChat[],
  id: string,
  name: string | null,
): readonly HiddenChat[] {
  if (id === "") return list;
  const clean = name?.trim() ?? "";
  const at = list.findIndex((c) => c.id === id);
  if (at < 0) return [...list, { id, name: clean }];
  if (clean === "" || list[at].name === clean) return list;
  return list.map((c, i) => (i === at ? { id, name: clean } : c));
}

/** id を出す（一覧から外す）。入っていなければ同じ配列を返す */
export function showChat(list: readonly HiddenChat[], id: string): readonly HiddenChat[] {
  return list.some((c) => c.id === id) ? list.filter((c) => c.id !== id) : list;
}

function read(): readonly HiddenChat[] {
  try {
    return decodeHiddenChats(localStorage.getItem(HIDDEN_CHATS_KEY));
  } catch {
    return [];
  }
}

const useHiddenChatsStore = create<{ chats: readonly HiddenChat[] }>()(() => ({ chats: read() }));

/** フォロー中に出さないチャットの一覧（隠した順） */
export function useHiddenChats(): readonly HiddenChat[] {
  return useHiddenChatsStore((s) => s.chats);
}

/** そのチャットをフォロー中に出さない設定にしているか */
export function useIsChatHidden(channelId: string | null): boolean {
  return useHiddenChatsStore((s) => channelId !== null && s.chats.some((c) => c.id === channelId));
}

/** チャンネル channelId の発言をフォロー中のタイムラインに出さない（hidden = true）／出す（false） */
export function setChatHiddenFromFollowing(channelId: string, name: string | null, hidden: boolean): void {
  const current = useHiddenChatsStore.getState().chats;
  const next = hidden ? hideChat(current, channelId, name) : showChat(current, channelId);
  if (next === current) return;
  useHiddenChatsStore.setState({ chats: next });
  try {
    localStorage.setItem(HIDDEN_CHATS_KEY, JSON.stringify(next));
  } catch {
    // 保存できなくてもこのセッションでは効く
  }
}

/** 画面に出すチャンネル名。名前が無ければ id の先頭（何も出ないよりは見分けが付く） */
export function hiddenChatLabel(channelId: string, name: string | null | undefined): string {
  const clean = name?.trim() ?? "";
  return clean !== "" ? clean : `${channelId.slice(0, 8)}…`;
}

/** 切り替えて、結果をトーストで知らせる（発言の ⋯・ルームの ⋯ から） */
export function toggleChatHiddenWithToast(channelId: string, name: string | null, hidden: boolean): void {
  setChatHiddenFromFollowing(channelId, name, hidden);
  const label = hiddenChatLabel(channelId, name);
  showToast(
    hidden ? t("web_chat_following_hidden_toast_fmt", label) : t("web_chat_following_shown_toast_fmt", label),
  );
}

/** テスト専用: 保存値を読み直す（localStorage は呼び元で用意・消す） */
export function reloadHiddenChatsForTest(): void {
  useHiddenChatsStore.setState({ chats: read() });
}
