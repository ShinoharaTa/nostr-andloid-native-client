import { finalizeEvent, generateSecretKey, getPublicKey, type NostrEvent } from "nostr-tools/pure";

/** sats の額の bolt11 もどき（額だけ読める。n = 0.1 sat） */
export function bolt11Of(sats: number): string {
  return `lnbc${sats * 10}n1pxxxxxx`;
}

export type ZapReceiptOptions = {
  /** Zap する人の秘密鍵（省けば使い捨ての鍵） */
  senderKey?: Uint8Array;
  /** 受け取る人の公開鍵 */
  recipient: string;
  /** 対象の投稿の id（省けばプロフィールへの Zap） */
  noteId?: string;
  sats?: number;
  comment?: string;
  /** 受領の created_at */
  createdAt?: number;
  /** 受領を発行する鍵（LNURL サーバ。省けば使い捨ての鍵） */
  issuerKey?: Uint8Array;
  /** Zap リクエストに amount（msat）を載せるか。数を渡すとその値を載せる（bolt11 と食い違わせる用） */
  amountMsat?: number | false;
  /** 受領の bolt11 タグ（省けば sats の額。null なら載せない） */
  bolt11?: string | null;
  /** 受領の P タグ（省けば Zap する人。null なら載せない） */
  taggedSender?: string | null;
  /** 受領の e タグ（省けば noteId） */
  receiptNoteId?: string;
  /** 受領の p タグ（省けば recipient） */
  receiptRecipient?: string;
  /** description を差し替える（Zap リクエストの JSON を受け取って返す） */
  mutateDescription?: (json: string) => string;
};

/**
 * [#1128] 署名の通った Zap リクエスト（kind:9734）を description に持つ Zap 受領（kind:9735）。
 * 既定では lib/nip57.ts の verifiedZapOf を通る形。オプションで 1 か所ずつ崩せる。
 */
export function signedZapReceipt(opts: ZapReceiptOptions): NostrEvent {
  const sats = opts.sats ?? 21;
  const senderKey = opts.senderKey ?? generateSecretKey();
  const createdAt = opts.createdAt ?? 1_000;
  const requestTags: string[][] = [["p", opts.recipient]];
  if (opts.noteId !== undefined) requestTags.push(["e", opts.noteId]);
  if (opts.amountMsat !== false) requestTags.push(["amount", String(opts.amountMsat ?? sats * 1000)]);
  const request = finalizeEvent(
    { kind: 9734, created_at: createdAt, tags: requestTags, content: opts.comment ?? "" },
    senderKey,
  );
  const json = JSON.stringify(request);
  const tags: string[][] = [["p", opts.receiptRecipient ?? opts.recipient]];
  const noteId = opts.receiptNoteId ?? opts.noteId;
  if (noteId !== undefined) tags.push(["e", noteId]);
  const tagged = opts.taggedSender === undefined ? getPublicKey(senderKey) : opts.taggedSender;
  if (tagged !== null) tags.push(["P", tagged]);
  const bolt11 = opts.bolt11 === undefined ? bolt11Of(sats) : opts.bolt11;
  if (bolt11 !== null) tags.push(["bolt11", bolt11]);
  tags.push(["description", opts.mutateDescription ? opts.mutateDescription(json) : json]);
  return finalizeEvent(
    { kind: 9735, created_at: createdAt, tags, content: "" },
    opts.issuerKey ?? generateSecretKey(),
  );
}
