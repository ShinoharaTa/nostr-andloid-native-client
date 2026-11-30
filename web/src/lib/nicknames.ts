import { create } from "zustand";

/**
 * [#1041] ニックネーム（相手に付ける、自分だけに見える呼び名。ネイティブ #1040 の Nicknames の写し）。
 *
 * 他の人には見えないよう、自分宛てに NIP-44 で暗号化して kind:30078（NIP-78）に保存する（非公開ミュートと同じ考え方）。
 * 平文は NIP-51 の非公開リストと同じくタグの配列の JSON で、1 人 = NIP-02 の p タグと同じ並び
 * `["p", <公開鍵>, <リレー（空）>, <ニックネーム>]`。ここはその「タグの配列」とストアだけ（暗号化・同期は nicknameSync.ts）。
 */

export const NICKNAMES_KIND = 30078;
/** NIP-78 の d タグ（ネイティブと同じ値。変えると互いに読めなくなる） */
export const NICKNAMES_D = "app.nostrdeck:nicknames";
/** ニックネームの長さの上限（UTF-16 の単位数。ネイティブ Nicknames.MAX_LENGTH と同じ） */
export const NICKNAME_MAX = 30;

const HEX64 = /^[0-9a-f]{64}$/;

/** 入力を整える: 改行などの空白は 1 つの空白にし、前後を落とし、長さを切る。空なら null（= 付けない） */
export function cleanNickname(raw: string | null | undefined): string | null {
  if (raw == null) return null;
  const name = raw.replace(/\s+/g, " ").trim().slice(0, NICKNAME_MAX).trim();
  return name === "" ? null : name;
}

/** タグの配列 → 公開鍵 → ニックネーム。同じ人が複数あれば後ろを採る。形の違うタグは読み飛ばす */
export function nicknamesFromTags(tags: readonly (readonly string[])[]): Map<string, string> {
  const out = new Map<string, string>();
  for (const t of tags) {
    if (t.length < 4 || t[0] !== "p") continue;
    const pubkey = t[1].toLowerCase();
    const name = cleanNickname(t[3]);
    if (name !== null && HEX64.test(pubkey)) out.set(pubkey, name);
  }
  return out;
}

/**
 * pubkey のニックネームを nickname にしたタグの配列を返す（null・空なら消す）。
 * その人の p タグだけを差し替え、ほかのタグ（知らないタグを含む）は順序ごと残す。変わらなければ null
 */
export function editNicknameTags(
  tags: readonly (readonly string[])[],
  pubkey: string,
  nickname: string | null,
): string[][] | null {
  const key = pubkey.toLowerCase();
  const name = cleanNickname(nickname);
  if ((nicknamesFromTags(tags).get(key) ?? null) === name) return null;
  const rest = tags.filter((t) => !(t.length >= 2 && t[0] === "p" && t[1].toLowerCase() === key));
  const copy = rest.map((t) => [...t]);
  return name === null ? copy : [...copy, ["p", key, "", name]];
}

type NicknameState = {
  /** 公開鍵 → ニックネーム（tags から導出） */
  names: ReadonlyMap<string, string>;
  /** 復号した平文のタグ（書き戻すときに知らないタグを残すため持つ） */
  tags: readonly (readonly string[])[];
  /** 手元の版の created_at（無ければ 0） */
  at: number;
  /**
   * 復号できなかった版の created_at（無ければ 0）。at より新しければ「ロック中」で、読めないまま書き戻すと
   * 中身を失うので編集しない（ミュートリストの locked と同じ）
   */
  lockedAt: number;
};

const EMPTY: NicknameState = { names: new Map(), tags: [], at: 0, lockedAt: 0 };

export const useNicknames = create<NicknameState>(() => EMPTY);

/** 版を確定する（復元・受信・保存） */
export function commitNicknames(tags: readonly (readonly string[])[], at: number): void {
  useNicknames.setState({ tags, at, names: nicknamesFromTags(tags) });
}

/** 空に戻す（ログアウト・アカウントの切り替え） */
export function resetNicknames(): void {
  useNicknames.setState(EMPTY);
}

/** pubkey に付けたニックネーム（無ければ undefined）。フックでない（描き直しは useProfile / useNickname が担う） */
export function nicknameOf(pubkey: string): string | undefined {
  return useNicknames.getState().names.get(pubkey);
}

/** pubkey に付けたニックネーム（変わったら描き直す） */
export function useNickname(pubkey: string | undefined): string | undefined {
  return useNicknames((s) => (pubkey ? s.names.get(pubkey) : undefined));
}
