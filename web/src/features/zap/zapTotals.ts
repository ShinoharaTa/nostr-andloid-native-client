import type { NostrEvent } from "nostr-tools/pure";
import { verifiedZapOf } from "../../lib/nip57";

/**
 * 投稿ごとの Zap 受領の集計（ネイティブの EventRepository.kt zapTotals / zapsForNote と
 * Nostr.sq zapReceiptsForTargets / zapReceiptsForNote が元）。
 * receipt（kind:9735）の e タグの値ごとにまとめる。
 * [#1128] 数えるのは確かめた受領だけ（lib/nip57.ts verifiedZapOf: Zap リクエストの署名・P / p / e の一致・bolt11 の額）。
 * 確かめられない受領は、合計にも一覧にも入れない。LNURL サーバの nostrPubkey との照合はしない。
 */

/** Zap 1 件。sender = Zap した人（署名の通った Zap リクエストの pubkey） */
export type ZapItem = {
  id: string;
  sender: string;
  sats: number;
  comment: string;
  createdAt: number;
};

/** totalSats = 合計、zaps = 新しい順 */
export type NoteZaps = { totalSats: number; zaps: ZapItem[] };

export const NO_ZAPS: NoteZaps = { totalSats: 0, zaps: [] };

/** a が b より古いか（同時刻は id の小さい方を古いとする） */
function isOlder(a: NostrEvent, b: NostrEvent): boolean {
  return a.created_at < b.created_at || (a.created_at === b.created_at && a.id < b.id);
}

/**
 * receipt 群 → ノート id ごとの合計と一覧。同じ receipt id は 1 回だけ数える。
 * [#1128] 同じ Zap リクエストを写した受領が複数あっても 1 件（いちばん古い受領）だけ数える
 * （本物の受領の description を写して発行し直すだけで、合計と行を水増しできないように）
 */
export function zapTotals(receipts: readonly NostrEvent[]): Map<string, NoteZaps> {
  // Zap リクエストの id → 採る受領。Map は最初に入れた順を保つので、同時刻は入ってきた順のまま
  const byRequest = new Map<string, { receipt: NostrEvent; item: ZapItem }>();
  for (const receipt of receipts) {
    if (receipt.kind !== 9735) continue;
    const zap = verifiedZapOf(receipt);
    if (!zap) continue;
    const prev = byRequest.get(zap.requestId);
    if (prev && !isOlder(receipt, prev.receipt)) continue;
    byRequest.set(zap.requestId, {
      receipt,
      item: {
        id: receipt.id,
        sender: zap.sender,
        sats: zap.sats,
        comment: zap.comment,
        createdAt: receipt.created_at,
      },
    });
  }
  const byNote = new Map<string, NoteZaps>();
  for (const { receipt, item } of byRequest.values()) {
    const targets = new Set<string>();
    for (const t of receipt.tags) {
      if (t[0] === "e" && typeof t[1] === "string" && t[1] !== "") targets.add(t[1]);
    }
    for (const noteId of targets) {
      let note = byNote.get(noteId);
      if (!note) {
        note = { totalSats: 0, zaps: [] };
        byNote.set(noteId, note);
      }
      // 1 件の上限（MAX_ZAP_SATS）があるので、合計は有限の数に収まる。念のため安全な整数で頭打ちにする
      note.totalSats = Math.min(note.totalSats + item.sats, Number.MAX_SAFE_INTEGER);
      note.zaps.push(item);
    }
  }
  // Array.prototype.sort は安定なので、同時刻は入ってきた順のまま
  for (const note of byNote.values()) note.zaps.sort((a, b) => b.createdAt - a.createdAt);
  return byNote;
}

/** 小数 1 桁（n は 10 倍した整数） */
function tenths(n: number): string {
  return `${Math.floor(n / 10)}.${n % 10}`;
}

/** sats を短く整形（ネイティブ NoteItem.kt formatSats と同じ。切り捨て: 1234 → 1.2k、1000000 → 1.0M） */
export function formatSats(sats: number): string {
  if (sats >= 1_000_000) return `${tenths(Math.floor(sats / 100_000))}M`;
  if (sats >= 1_000) return `${tenths(Math.floor(sats / 100))}k`;
  return String(sats);
}

/**
 * [#1130] hidden（ミュート・ブロックした人）の Zap を除く。合計も残った分で数え直す
 * （一覧に出ていない人の額が合計にだけ残らないように）。除くものが無ければ同じオブジェクトを返す
 */
export function withoutZapsFrom(zaps: NoteZaps, hidden: ReadonlySet<string>): NoteZaps {
  if (hidden.size === 0) return zaps;
  const kept = zaps.zaps.filter((z) => z.sender === null || !hidden.has(z.sender));
  if (kept.length === zaps.zaps.length) return zaps;
  return { totalSats: kept.reduce((sum, z) => sum + z.sats, 0), zaps: kept };
}
