import type { NostrEvent } from "nostr-tools/pure";
import { Subscription } from "rxjs";
import { INDEXER_RELAYS } from "../../lib/columnRequest";
import {
  commitNicknames,
  editNicknameTags,
  NICKNAMES_D,
  NICKNAMES_KIND,
  resetNicknames,
  useNicknames,
} from "../../lib/nicknames";
import { unixNow } from "../../lib/time";
import { refetchReached } from "../../nostr/ownReplaceable";
import { readRelays, subscribe, writeRelays } from "../../nostr/pool";
import { PublishError, type PublishFailure, publishEvent } from "../../nostr/publish";
import type { Signer } from "../../nostr/signer";
import { eventStore } from "../../nostr/store";
import { currentSigner, onSignerChange, useSession } from "../../signer/session";

/**
 * [#1041] ニックネームの同期と保存（ネイティブ #1040 の EventRepository.setNickname / updateNicknames の Web 版）。
 * kind:30078（d=app.nostrdeck:nicknames）の content を自分宛ての NIP-44 で暗号化・復号する。
 */

/** 保存の直前に自分の版を取り直す待ち時間（フォロー・ミュートと同じ） */
export const OWN_NICKNAMES_REFETCH_MS = 5_000;

/**
 * no-cipher = 署名者が NIP-44 を使えない（平文では保存しない）。
 * unreachable = 直前の取り直しでどのリレーからも応答が無かった（別の端末の変更を消しうるので止めた）。
 * locked = 復号できない版がある（上書きすると中身を失うので止めた）。
 * encrypt-failed = 暗号化を拒否された・失敗した。
 */
export type NicknameFailure = "no-cipher" | "unreachable" | "locked" | "encrypt-failed" | PublishFailure;

export class NicknameError extends Error {
  readonly reason: NicknameFailure;

  constructor(reason: NicknameFailure, options?: ErrorOptions) {
    super(`nickname failed: ${reason}`, options);
    this.name = "NicknameError";
    this.reason = reason;
  }
}

/** 署名者がニックネームの保存（NIP-44）に対応しているか */
export function signerCanNickname(signer: Signer | null): boolean {
  return signer?.nip44 != null;
}

// ---- 端末への控え（復号した内容。起動のたびに拡張機能・署名アプリへ復号を頼まない） ----

/** アカウントごとの控えのキー。値は {tags, at}（復号した平文のタグと、その版の created_at） */
export function nicknamesCacheKey(me: string): string {
  return `nostrism.nicknames.${me}`;
}

/**
 * me 以外のアカウントの控えを消す（me が null なら全部）。復号した平文を、ログアウト・アカウントの切り替えの後に
 * 端末へ残さない（DM・下書きと同じ扱い）
 */
export function dropOtherNicknameCaches(me: string | null): void {
  try {
    const prefix = nicknamesCacheKey("");
    const keep = me === null ? null : nicknamesCacheKey(me);
    const drop: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const key = localStorage.key(i);
      if (key?.startsWith(prefix) && key !== keep) drop.push(key);
    }
    for (const key of drop) localStorage.removeItem(key);
  } catch {
    // 消せない環境は何もしない（控えはアカウントごとのキーなので、別のアカウントには出ない）
  }
}

function isTagList(value: unknown): value is string[][] {
  return (
    Array.isArray(value) && value.every((t) => Array.isArray(t) && t.every((v) => typeof v === "string"))
  );
}

function restore(me: string): void {
  try {
    const raw = localStorage.getItem(nicknamesCacheKey(me));
    if (!raw) return;
    const parsed: unknown = JSON.parse(raw);
    if (typeof parsed !== "object" || parsed === null) return;
    const { tags, at } = parsed as { tags?: unknown; at?: unknown };
    if (isTagList(tags) && typeof at === "number") commitNicknames(tags, at);
  } catch {
    // 壊れた控えは捨てる（リレーから届けば復号し直す）
  }
}

function commit(me: string, tags: readonly (readonly string[])[], at: number): void {
  commitNicknames(tags, at);
  try {
    localStorage.setItem(nicknamesCacheKey(me), JSON.stringify({ tags, at }));
  } catch {
    // 保存できなくてもこのセッションでは効く
  }
}

// ---- 読む ----

/** いま発行している版の created_at（発行していなければ 0）。そのエコーは復号しない */
let publishingAt = 0;

/** 版を復号して控える。復号できなければロック（lockedAt）にする。手元の版以下・発行中の版は見ない */
async function accept(me: string, event: NostrEvent): Promise<void> {
  const { at, lockedAt } = useNicknames.getState();
  if (event.created_at <= at || event.created_at <= lockedAt || event.created_at === publishingAt) return;
  let tags: string[][] | null = null;
  if (event.content.trim() === "") {
    tags = [];
  } else {
    try {
      // 利用者の操作ではないので background（パスキーが未解錠でも、案内を積み続けない）
      const cipher = currentSigner({ background: true })?.nip44;
      const parsed: unknown = cipher ? JSON.parse(await cipher.decrypt(me, event.content)) : null;
      if (isTagList(parsed)) tags = parsed;
    } catch {
      tags = null;
    }
  }
  // 復号を待つ間にアカウントが変わった・より新しい版を控えたなら捨てる
  if (useSession.getState().pubkey !== me || event.created_at <= useNicknames.getState().at) return;
  if (tags === null) {
    useNicknames.setState((s) => ({ lockedAt: Math.max(s.lockedAt, event.created_at) }));
  } else {
    commit(me, tags, event.created_at);
  }
}

/**
 * ログイン中のアカウントのニックネームを、控えから戻し、リレーの最新版に追従する（起動時に 1 度）。
 * ログアウト・アカウントの切り替えではストアを空に戻し、前のアカウントの控えを消す。ログインしたとき（起動時の
 * 復元も）は、ほかのアカウントの控えの消し残しを消す。起動時の復元に失敗して未ログインになったときは消さない
 * （下書きの startComposeDrafts と同じ）。戻り値は止める関数。
 * [#1118] 同じアカウントのまま署名者が変わったら（パスキー保護中のアカウントの解錠など）、ロックを外して
 * 手元の最新版を復号し直す。起動時は未解錠で復号できず、その版をロック済みとして二度と見なくなるため。
 */
export function startNicknames(): () => void {
  let current: { me: string; subscription: Subscription } | null = null;
  const follow = (me: string | null) => {
    if ((current?.me ?? null) === me) return;
    const loggedOut = current !== null && !me;
    current?.subscription.unsubscribe();
    current = null;
    resetNicknames();
    if (!me) {
      if (loggedOut) dropOtherNicknameCaches(null);
      return;
    }
    dropOtherNicknameCaches(me);
    restore(me);
    const subscription = new Subscription();
    subscription.add(
      eventStore
        .replaceable({ kind: NICKNAMES_KIND, pubkey: me, identifier: NICKNAMES_D })
        .subscribe((event) => {
          if (event) void accept(me, event);
        }),
    );
    subscription.add(
      subscribe({ kinds: [NICKNAMES_KIND], authors: [me], "#d": [NICKNAMES_D], limit: 1 }).subscribe(),
    );
    current = { me, subscription };
  };
  follow(useSession.getState().pubkey);
  const unsubscribe = useSession.subscribe((state) => follow(state.pubkey));
  const unsubscribeSigner = onSignerChange(() => {
    const me = current?.me;
    if (!me || useSession.getState().pubkey !== me) return;
    useNicknames.setState({ lockedAt: 0 });
    const event = eventStore.getReplaceable(NICKNAMES_KIND, me, NICKNAMES_D);
    if (event) void accept(me, event);
  });
  return () => {
    unsubscribe();
    unsubscribeSigner();
    current?.subscription.unsubscribe();
    current = null;
  };
}

// ---- 変える ----

/** 保存を 1 つずつ順に行う（並行すると、あとの発行が先の変更を消す） */
let queue: Promise<unknown> = Promise.resolve();

/**
 * target のニックネームを nickname にする（null・空なら消す）。変える必要が無ければ "noop"。
 * 直前にリレーから最新版を取り直し（取れなければ保存しない）、その人の分だけ差し替えて、自分宛てに NIP-44 で
 * 暗号化して発行する。知らないタグは残す。失敗は NicknameError。
 */
export function setNickname(me: string, target: string, nickname: string | null): Promise<"done" | "noop"> {
  const run = queue.then(() => setNicknameNow(me, target, nickname));
  queue = run.catch(() => undefined);
  return run;
}

async function setNicknameNow(me: string, target: string, nickname: string | null): Promise<"done" | "noop"> {
  const signer = currentSigner();
  if (!signer) throw new NicknameError("no-signer");
  const cipher = signer.nip44;
  if (!cipher) throw new NicknameError("no-cipher");

  // [#1124] 手元にもリレーにも版が無いときは、書き込みリレーの半数以上が応答していなければ「まだ無い」と
  // 決めない（refetchReached）
  const reached = await refetchReached(
    [...new Set([...readRelays(), ...writeRelays(), ...INDEXER_RELAYS])],
    [{ kinds: [NICKNAMES_KIND], authors: [me], "#d": [NICKNAMES_D], limit: 1 }],
    OWN_NICKNAMES_REFETCH_MS,
    () => eventStore.getReplaceable(NICKNAMES_KIND, me, NICKNAMES_D) !== undefined,
  );
  if (!reached) throw new NicknameError("unreachable");
  const latest = eventStore.getReplaceable(NICKNAMES_KIND, me, NICKNAMES_D);
  if (latest) await accept(me, latest);
  const state = useNicknames.getState();
  if (state.lockedAt > state.at) throw new NicknameError("locked");

  const next = editNicknameTags(state.tags, target, nickname);
  if (next === null) return "noop";
  let content: string;
  try {
    content = await cipher.encrypt(me, JSON.stringify(next));
  } catch (e) {
    throw new NicknameError("encrypt-failed", { cause: e });
  }
  // 置き換えなので、手元の版より必ず後の時刻にする（同じ秒に続けて保存しても、あとの版が残る）
  const at = Math.max(unixNow(), state.at + 1);
  publishingAt = at;
  try {
    await publishEvent({ kind: NICKNAMES_KIND, content, tags: [["d", NICKNAMES_D]], created_at: at });
  } catch (e) {
    if (e instanceof PublishError) throw new NicknameError(e.reason, { cause: e });
    throw e;
  } finally {
    publishingAt = 0;
  }
  commit(me, next, at);
  return "done";
}
