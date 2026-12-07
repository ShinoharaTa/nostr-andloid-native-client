import type { Filter } from "applesauce-core/helpers/filter";
import { normalizeURL } from "applesauce-core/helpers/url";
import type { NostrEvent } from "nostr-tools/pure";
import { EMPTY, type Observable } from "rxjs";
import type { RelayReach } from "../nostr/pool";

type RequestOnce = (
  relays: readonly string[],
  filters: Filter[],
  timeoutMs: number,
  onReach?: (reach: RelayReach) => void,
) => Observable<NostrEvent>;

/**
 * requestOnce の差し替え（vi.mocked(requestOnce).mockImplementation(allAnswered)）: 聞いた全リレーが EOSE を
 * 返して完了する。イベントは届かない（= どのリレーにも版が無い。#1124 の「書き込みリレーの半数以上が応答した」）。
 * mockReturnValue(EMPTY) は「応答はあったが、どのリレーが答えたかは分からない」になり、手元に版が無いときは
 * 「無い」と決められない（発行しない）
 */
export const allAnswered: RequestOnce = (relays, _filters, _timeoutMs, onReach) => {
  const asked = [...new Set(relays.map((url) => normalizeURL(url)))];
  onReach?.({ asked, answered: asked });
  return EMPTY;
};

/** requestOnce の差し替え: 聞いたリレーのうち answered だけが EOSE を返して完了する（イベントは届かない） */
export function answeredBy(answered: readonly string[]): RequestOnce {
  const urls = new Set(answered.map((url) => normalizeURL(url)));
  return (relays, _filters, _timeoutMs, onReach) => {
    const asked = [...new Set(relays.map((url) => normalizeURL(url)))];
    onReach?.({ asked, answered: asked.filter((url) => urls.has(url)) });
    return EMPTY;
  };
}
