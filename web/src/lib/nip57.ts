/**
 * NIP-57 Zap 受領（kind:9735）の解析（ネイティブの nostr-core Nip57.kt と EventRepository.kt zapSenderFrom の写し）。
 * 純関数。description タグ = Zap リクエスト（kind:9734）の JSON。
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

/** Zap の金額（sats）。Zap リクエストの amount（msat）を優先し、無ければ bolt11 から。どちらも無ければ 0 */
export function zapAmountSats(tags: string[][]): number {
  const requestTags = zapRequestOf(tags)?.tags;
  if (Array.isArray(requestTags)) {
    const amount = requestTags.find((t): t is unknown[] => Array.isArray(t) && t[0] === "amount")?.[1];
    const msat = typeof amount === "string" && /^\d+$/.test(amount) ? Number(amount) : 0;
    if (msat > 0) return Math.floor(msat / 1000);
  }
  const bolt11 = tags.find((t) => t[0] === "bolt11")?.[1];
  return bolt11 === undefined ? 0 : bolt11Sats(bolt11);
}

/** Zap した人（receipt の発行者 = LNURL サーバではない）。P タグ → Zap リクエストの pubkey。64 桁 hex のみ */
export function zapSenderOf(tags: string[][]): string | null {
  const tagged = tags.find((t) => t[0] === "P")?.[1];
  if (tagged !== undefined && HEX64.test(tagged)) return tagged.toLowerCase();
  const pubkey = zapRequestOf(tags)?.pubkey;
  if (typeof pubkey === "string" && HEX64.test(pubkey)) return pubkey.toLowerCase();
  return null;
}

/** Zap に添えたコメント（Zap リクエストの content）。無ければ "" */
export function zapCommentOf(tags: string[][]): string {
  const content = zapRequestOf(tags)?.content;
  return typeof content === "string" ? content : "";
}
