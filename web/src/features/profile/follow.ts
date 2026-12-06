import { INDEXER_RELAYS } from "../../lib/columnRequest";
import { unixNow } from "../../lib/time";
import { refetchReached } from "../../nostr/ownReplaceable";
import { readRelays, writeRelays } from "../../nostr/pool";
import { PublishError, type PublishFailure, publishEvent } from "../../nostr/publish";
import { eventStore } from "../../nostr/store";
import { buildContactsTemplate } from "./contacts";

/** フォロー操作の直前に自分の kind:3 を取り直す待ち時間 */
export const OWN_CONTACTS_TIMEOUT_MS = 5_000;

/** no-contacts = 直前の取り直しでどのリレーからも応答が無かった（手元の版が古い可能性があり、発行するとリストを消しうるので止めた） */
export type FollowFailure = "no-contacts" | PublishFailure;

export class FollowError extends Error {
  readonly reason: FollowFailure;

  constructor(reason: FollowFailure, options?: ErrorOptions) {
    super(`follow failed: ${reason}`, options);
    this.name = "FollowError";
    this.reason = reason;
  }
}

/**
 * target をフォロー / 解除する（kind:3 を発行する）。直前に自分の kind:3 をリレーとインデクサから取り直し、
 * 既存のタグと content を保ったまま p を足す / 引く。変える必要が無ければ "noop"。
 * どのリレーからも応答が無ければ、手元に kind:3 があっても発行せず FollowError("no-contacts")
 * （未取得のまま発行して 1 人だけのリストで上書きする・古い版で上書きするのを防ぐ）。手元にもリレーにも
 * kind:3 が無いときは、書き込みリレーの半数以上が応答したときだけ新しく作る（#1124）。
 * 発行は送信キュー（publishEvent）を通す: 署名できた時点でストアに入り、リレーの受理は待たない
 * （届かなければ未送信として残り再送される）。署名の失敗は同じ reason の FollowError。
 */
export function toggleFollow(
  me: string,
  target: string,
  action: "follow" | "unfollow",
): Promise<"done" | "noop"> {
  const run = contactsQueue.then(() => toggleFollowNow(me, target, action));
  contactsQueue = run.catch(() => undefined);
  return run;
}

/**
 * [#1033] フォローリストの書き換え（取り直し → 書き換え → 発行）を 1 つずつ順に行うための列。
 * 並行して走ると、どちらも同じ版を土台にして、あとの発行が先のフォローを消してしまう
 * （一覧の行から続けて何人もフォローするとき。ネイティブ contactsLock）。
 */
let contactsQueue: Promise<unknown> = Promise.resolve();

async function toggleFollowNow(
  me: string,
  target: string,
  action: "follow" | "unfollow",
): Promise<"done" | "noop"> {
  // [#1124] 手元に kind:3 が無くどこからも届かなかったときは、書き込みリレーの半数以上が応答していなければ
  // 「まだ無い」と決めない（空を土台に 1 人だけのリストを発行しない。refetchReached）
  const reached = await refetchReached(
    [...new Set([...readRelays(), ...writeRelays(), ...INDEXER_RELAYS])],
    [{ kinds: [3], authors: [me], limit: 1 }],
    OWN_CONTACTS_TIMEOUT_MS,
    () => eventStore.getReplaceable(3, me) !== undefined,
  );

  if (!reached) throw new FollowError("no-contacts");
  const base = eventStore.getReplaceable(3, me) ?? null;

  const template = buildContactsTemplate(base, target, action, unixNow());
  if (template === null) return "noop";

  try {
    await publishEvent(template);
  } catch (e) {
    if (e instanceof PublishError) throw new FollowError(e.reason, { cause: e });
    throw e;
  }
  return "done";
}
