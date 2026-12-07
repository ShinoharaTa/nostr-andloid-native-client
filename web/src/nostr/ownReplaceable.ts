import type { Filter } from "applesauce-core/helpers/filter";
import { normalizeURL } from "applesauce-core/helpers/url";
import type { NostrEvent } from "nostr-tools/pure";
import { INDEXER_RELAYS } from "../lib/columnRequest";
import { type RelayReach, readRelays, requestOnce, writeRelays } from "./pool";
import { eventStore } from "./store";

/** 発行の直前に自分の置換可能イベントを取り直す待ち時間（フォローの kind:3 と同じ） */
export const OWN_REPLACEABLE_REFETCH_MS = 5_000;

/** 取り直しでどのリレーからも応答が無かった（手元の版が古い可能性があり、発行すると最新の内容を消しうる） */
export class OwnReplaceableUnreachableError extends Error {
  readonly kind: number;

  constructor(kind: number) {
    super(`own replaceable unreachable: kind ${kind}`);
    this.name = "OwnReplaceableUnreachableError";
    this.kind = kind;
  }
}

/**
 * [#1124] 手元に版が無く、取り直しでもどこからも届かなかったときに、「まだ作っていない（どこにも無い）」と
 * 決めてよいか（ネイティブ OwnRefetch.outcome と同じ規則。#1108）。自分の書き込みリレー（聞いた中にあるもの。
 * 1 つも無ければ聞いたリレー全部）の半数以上が EOSE を返していれば true。
 * EOSE が 1 つあるだけで「無い」と決めると、ログイン直後・キャッシュを消した直後に、リストを持たないリレー
 * （インデクサ・足したばかりのリレー）だけが応答したとき、空を土台に発行してリレー上のリストを上書きする
 * （フォローが 1 人だけになる）。
 */
export function confirmsAbsence(reach: RelayReach, write: readonly string[]): boolean {
  const asked = new Set(reach.asked);
  const writeAsked = [...new Set(write.map((url) => normalizeURL(url)))].filter((url) => asked.has(url));
  const must = writeAsked.length > 0 ? writeAsked : reach.asked;
  const answered = new Set(reach.answered);
  // 「半数を超える」にはしない: 書き込みリレーが 2 つ（英語の既定）のとき両方の応答が要り、片方が遅いだけで
  // 新しいアカウントの最初のフォロー・プロフィールの保存が止まる
  return must.filter((url) => answered.has(url)).length * 2 >= must.length;
}

/**
 * 発行の直前の取り直し（requestOnce）。true = 取り直せた（ストアの版を土台にしてよい）、false = 応答なし
 * （呼び出し側は発行しない）。
 * - どのリレーも EOSE を返さなければ false（#478 の規則。REQ を送っただけ・接続の失敗は応答に数えない。#1124）
 * - 取り直したあとも手元に版が無い（haveVersion() が false）ときは、書き込みリレーの半数以上が EOSE を返して
 *   いなければ false（confirmsAbsence）。手元に版がある・版が届いたときは、1 つの応答で進める
 */
export async function refetchReached(
  relays: readonly string[],
  filters: Filter[],
  timeoutMs: number,
  /** 取り直したあと、手元（ストア）に土台にする版があるか */
  haveVersion: () => boolean,
): Promise<boolean> {
  const result: { reach: RelayReach | null } = { reach: null };
  // complete = 少なくとも 1 つのリレーが EOSE を返した、error = どこからも応答が無かった
  const answered = await new Promise<boolean>((resolve) => {
    requestOnce(relays, filters, timeoutMs, (reach) => {
      result.reach = reach;
    }).subscribe({ complete: () => resolve(true), error: () => resolve(false) });
  });
  if (!answered) return false;
  if (haveVersion()) return true;
  return result.reach !== null && confirmsAbsence(result.reach, writeRelays());
}

/**
 * 自分の置換可能イベント（kind。30000 番台は d タグ = identifier）を read ∪ write ∪ インデクサから取り直し、
 * ストアの最新版を返す（無ければ null）。どのリレーからも応答が無ければ OwnReplaceableUnreachableError
 * （#478 の規則。呼び出し側は発行しない）。手元にも無くどこからも届かなかったときは、書き込みリレーの半数以上が
 * 応答していなければ同じく OwnReplaceableUnreachableError（「無い」と決めない。#1124 refetchReached）。
 */
export async function refetchOwnReplaceable(
  me: string,
  kind: number,
  identifier?: string,
): Promise<NostrEvent | null> {
  const filter: Filter = { kinds: [kind], authors: [me], limit: 1 };
  if (identifier !== undefined) filter["#d"] = [identifier];
  const reached = await refetchReached(
    [...new Set([...readRelays(), ...writeRelays(), ...INDEXER_RELAYS])],
    [filter],
    OWN_REPLACEABLE_REFETCH_MS,
    () => eventStore.getReplaceable(kind, me, identifier) !== undefined,
  );
  if (!reached) throw new OwnReplaceableUnreachableError(kind);
  return eventStore.getReplaceable(kind, me, identifier) ?? null;
}
