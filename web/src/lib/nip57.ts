import { type NostrEvent, verifyEvent } from "nostr-tools/pure";

/**
 * NIP-57 Zap 受領（kind:9735）の解析（ネイティブの nostr-core Nip57.kt と EventRepository.kt zapSenderFrom が元）。
 * description タグ = Zap リクエスト（kind:9734）の JSON。
 * [#1128] 受領は誰でも発行できるので、送り主・コメントは「署名の通った Zap リクエスト」からだけ読む（verifiedZapOf）。
 * 署名の通らない受領は、合計・通知・スレッドのどれにも使わない。
 */

const BOLT11_AMOUNT = /^ln(?:bc|tb|bcrt)(\d+)([munp]?)/i;
const HEX64 = /^[0-9a-f]{64}$/i;

/** bolt11 invoice の金額（sats）。`lnbc<数><m|u|n|p>`、金額が無い・読めなければ 0（割り算は切り捨て） */
export function bolt11Sats(invoice: string): number {
  const match = BOLT11_AMOUNT.exec(invoice.trim());
  if (!match) return 0;
  const n = Number(match[1]);
  if (!Number.isSafeInteger(n)) return 0;
  switch (match[2].toLowerCase()) {
    case "m":
      return n * 100_000;
    case "u":
      return n * 100;
    case "n":
      return Math.floor(n / 10);
    case "p":
      return Math.floor(n / 10_000);
    default:
      return n * 100_000_000;
  }
}

/** bech32 のデータ部（区切りの `1` の後ろ）に使える文字だけ */
const BECH32_DATA = /^[qpzry9x8gf2tvdw0s3jn54khce6mua7l]+$/;
/** bolt11 の hrp（区切りの `1` の前）。`ln` + ネットワーク + 額（先頭に 0 を置かない数 + 乗数）。額は省ける */
const BOLT11_HRP = /^ln(?:bcrt|bc|tbs|tb)(?:([1-9]\d*)([munp]?))?$/;

/**
 * [#1099] bolt11 invoice の金額（msat）。支払う前に、頼んだ額と照らすために厳密に読む（[bolt11Sats] は表示用で
 * sats に切り捨て、読めないものを 0 にするので照合には使えない）。
 * 額の書かれていない請求書（ウォレットが額を決められる）・読めない文字列・1 msat に満たない端数は null。
 * hrp は bech32 の決まりどおり最後の `1` で区切り、データ部の文字と大文字小文字の混在も見る（ウォレットと違う
 * 読み方をしないため）。前後の空白や `lightning:` も読まない（ウォレットへ渡す文字列そのものを見る）。
 * チェックサムは見ない（壊れた請求書はウォレットが断る。ここで確かめるのは額だけ）。
 */
export function bolt11Msats(invoice: string): number | null {
  const lower = invoice.toLowerCase();
  if (invoice !== lower && invoice !== invoice.toUpperCase()) return null;
  const sep = lower.lastIndexOf("1");
  if (sep < 0 || !BECH32_DATA.test(lower.slice(sep + 1))) return null;
  const match = BOLT11_HRP.exec(lower.slice(0, sep));
  if (!match || match[1] === undefined) return null;
  const n = Number(match[1]);
  if (!Number.isSafeInteger(n)) return null;
  let msat: number;
  switch (match[2]) {
    case "m":
      msat = n * 100_000_000;
      break;
    case "u":
      msat = n * 100_000;
      break;
    case "n":
      msat = n * 100;
      break;
    case "p":
      // 1 pBTC = 0.1 msat。端数の出る額は bolt11 として不正
      if (n % 10 !== 0) return null;
      msat = n / 10;
      break;
    default:
      msat = n * 100_000_000_000;
  }
  return Number.isSafeInteger(msat) ? msat : null;
}

/** 最初の description タグの JSON（オブジェクトのときだけ）。無い・壊れていれば null */
export function zapRequestOf(tags: string[][]): Record<string, unknown> | null {
  const json = tags.find((t) => t[0] === "description")?.[1];
  if (json === undefined) return null;
  try {
    const value: unknown = JSON.parse(json);
    return typeof value === "object" && value !== null && !Array.isArray(value)
      ? (value as Record<string, unknown>)
      : null;
  } catch {
    return null;
  }
}

/** [#1128] 1 件の Zap として数える額の上限（sats。21 億 = 21 BTC）。超える受領は数えない */
export const MAX_ZAP_SATS = 2_100_000_000;

/** [#1128] 確かめた Zap 1 件 */
export type VerifiedZap = {
  /** Zap リクエスト（kind:9734）の id。同じリクエストを写した受領（使い回し）を 1 件にまとめる鍵 */
  requestId: string;
  /** Zap した人 = 署名の通った Zap リクエストの pubkey（小文字の 64 桁 hex） */
  sender: string;
  /** 額（sats）= bolt11 の額。1 以上 MAX_ZAP_SATS 以下 */
  sats: number;
  /** Zap に添えたコメント（Zap リクエストの content）。無ければ "" */
  comment: string;
};

/**
 * [#1128] description（zapRequestOf）を Zap リクエスト（kind:9734）のイベントとして読み、署名が通ったものだけ返す。
 * zapRequestOf の戻り値は誰でも書ける JSON なので、署名を確かめる前の値を送り主・額・コメントに使わない
 */
function signedZapRequestOf(tags: string[][]): NostrEvent | null {
  const value = zapRequestOf(tags);
  if (value === null) return null;
  const { id, pubkey, sig, kind, created_at, content, tags: requestTags } = value;
  if (kind !== 9734) return null;
  if (typeof id !== "string" || typeof pubkey !== "string" || typeof sig !== "string") return null;
  if (typeof content !== "string" || typeof created_at !== "number") return null;
  if (!HEX64.test(pubkey)) return null;
  if (!Array.isArray(requestTags)) return null;
  const cleanTags: string[][] = [];
  for (const tag of requestTags) {
    if (!Array.isArray(tag) || !tag.every((v) => typeof v === "string")) return null;
    cleanTags.push(tag as string[]);
  }
  // 必要な項目だけで組み直す（余計なプロパティを検証に持ち込まない）
  const request = { id, pubkey, sig, kind, created_at, content, tags: cleanTags };
  return verifyEvent(request) ? request : null;
}

function firstTag(tags: string[][], name: string): string | undefined {
  return tags.find((t) => t[0] === name)?.[1];
}

/**
 * [#1128] 受領（kind:9735）を確かめる（NIP-57 Appendix F のうち、取得を増やさずにできる分）。次を全部満たさなければ null。
 * - description が kind:9734 のイベントで、署名が通る（送り主・コメントはここからだけ読む）
 * - 受領の P タグがあるなら、Zap リクエストの pubkey と同じ（他人の名前を P に書いた受領は使わない）
 * - 受領の p（受け取る人）が Zap リクエストの p と同じ、受領の e（対象）が Zap リクエストの e にある
 *   （他人が別の投稿にした Zap のリクエストを、自分の投稿への受領に写して使い回せない）
 * - 額は bolt11 から読む（1 以上 MAX_ZAP_SATS 以下）。Zap リクエストに amount（msat）があれば、bolt11 と同じ sats
 *   （署名つきの amount と食い違う bolt11 = 本人の Zap を、額だけ書き換えて使い回した受領）
 * 受け取る人の LNURL の nostrPubkey と受領の発行者の照合はしていない（取得が増える）。だから、適当な鍵で署名した
 * Zap リクエストと好きな額の bolt11 で「知らない誰かからの Zap」を作ることは、ここでは防げない。
 */
function verifyZapReceipt(receipt: NostrEvent): VerifiedZap | null {
  if (receipt.kind !== 9735) return null;
  const request = signedZapRequestOf(receipt.tags);
  if (!request) return null;
  const sender = request.pubkey.toLowerCase();

  const tagged = firstTag(receipt.tags, "P");
  if (tagged !== undefined && tagged.toLowerCase() !== sender) return null;

  const recipient = firstTag(receipt.tags, "p");
  const requested = firstTag(request.tags, "p");
  if (recipient === undefined || requested === undefined) return null;
  if (recipient.toLowerCase() !== requested.toLowerCase()) return null;

  const requestTargets = new Set<string>();
  for (const t of request.tags)
    if (t[0] === "e" && typeof t[1] === "string") requestTargets.add(t[1].toLowerCase());
  for (const t of receipt.tags) {
    if (t[0] === "e" && (typeof t[1] !== "string" || !requestTargets.has(t[1].toLowerCase()))) return null;
  }

  const bolt11 = firstTag(receipt.tags, "bolt11");
  const sats = bolt11 === undefined ? 0 : bolt11Sats(bolt11);
  if (!Number.isSafeInteger(sats) || sats <= 0 || sats > MAX_ZAP_SATS) return null;
  const amount = firstTag(request.tags, "amount");
  if (amount !== undefined) {
    // 何百桁もの数字は Number にすると Infinity になるので、桁数で先に落とす（21 億 sats = 2.1e12 msat は 13 桁）
    if (!/^\d{1,15}$/.test(amount) || Math.floor(Number(amount) / 1000) !== sats) return null;
  }

  return { requestId: request.id, sender, sats, comment: request.content };
}

/** 覚えておく検証結果の数（古いものから捨てる。捨てた分は、次に見たときに検証し直す） */
const VERIFIED_CACHE_MAX = 5_000;
const verifiedCache = new Map<string, VerifiedZap | null>();

/**
 * [#1128] 確かめた Zap（verifyZapReceipt）。確かめられない受領は null。
 * 署名の検証は重いので、受領の id ごとに結果を覚える（一覧の組み直しのたびに同じ受領を検証しない）。
 * 渡すのは EventStore が署名を確かめたイベント（id は中身のハッシュなので、同じ id なら結果も同じ）。
 */
export function verifiedZapOf(receipt: NostrEvent): VerifiedZap | null {
  const cached = verifiedCache.get(receipt.id);
  if (cached !== undefined) return cached;
  const zap = verifyZapReceipt(receipt);
  if (verifiedCache.size >= VERIFIED_CACHE_MAX) {
    const oldest = verifiedCache.keys().next().value;
    if (oldest !== undefined) verifiedCache.delete(oldest);
  }
  verifiedCache.set(receipt.id, zap);
  return zap;
}

/** テスト用: 覚えた検証結果を捨てる */
export function resetVerifiedZapsForTest(): void {
  verifiedCache.clear();
}
