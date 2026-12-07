import type { Filter } from "applesauce-core/helpers/filter";
import { normalizeURL } from "applesauce-core/helpers/url";
import { use$ } from "applesauce-react/hooks/use-$";
import { RelayGroup } from "applesauce-relay/group";
import { RelayPool } from "applesauce-relay/pool";
import type { Relay } from "applesauce-relay/relay";
import type { GroupReqMessage, PoolRelayInput, RelayReqMessage } from "applesauce-relay/types";
import type { NostrEvent } from "nostr-tools/pure";
import {
  BehaviorSubject,
  combineLatest,
  defer,
  distinctUntilChanged,
  EMPTY,
  filter,
  finalize,
  type MonoTypeOperatorFunction,
  map,
  merge,
  mergeMap,
  NEVER,
  Observable,
  of,
  repeat,
  Subject,
  Subscription,
  skip,
  switchMap,
  take,
  takeWhile,
  tap,
  timer,
} from "rxjs";
import { create } from "zustand";
import { unixNow } from "../lib/time";
import { addVerified } from "./store";

/** 接続するリレー一覧（JSON の文字列配列）。無ければ自分の kind:10002、それも無ければ端末の言語で既定を選ぶ */
export const RELAYS_KEY = "nostrism.relays";

/** 既定リレー（ネイティブの DefaultRelays.kt の defaultRelaysFor と同じ） */
export function defaultRelaysFor(language: string): string[] {
  if (language.toLowerCase().slice(0, 2) === "ja") {
    return [
      "wss://relay-jp.shino3.net", // 日本向け（本アプリ運営）
      "wss://yabu.me", // 日本の大手フリーリレー
      "wss://relay.damus.io", // グローバル
      "wss://nos.lol", // グローバル
    ];
  }
  return ["wss://relay.damus.io", "wss://nos.lol"];
}

/** 保存値（nostrism.relays の生文字列）の wss:// の URL（重複なし）。無い・壊れている・1 つも無いなら null */
export function savedRelayList(saved: string | null): string[] | null {
  try {
    const value: unknown = saved ? JSON.parse(saved) : null;
    if (Array.isArray(value)) {
      const urls = value.filter((v): v is string => typeof v === "string" && isRelayUrl(v));
      if (urls.length > 0) return [...new Set(urls)];
    }
  } catch {
    // 壊れた保存値は既定へ
  }
  return null;
}

/**
 * 保存値（nostrism.relays の生文字列）からリレー一覧を決める。
 * 壊れている・wss:// の URL が 1 つも無い場合は言語別の既定に戻す。
 */
export function relayListFrom(saved: string | null, language: string): string[] {
  return savedRelayList(saved) ?? defaultRelaysFor(language);
}

function isRelayUrl(value: string): boolean {
  if (!value.startsWith("wss://")) return false;
  try {
    new URL(value);
    return true;
  } catch {
    return false;
  }
}

function readSavedRelays(): string | null {
  try {
    return localStorage.getItem(RELAYS_KEY);
  } catch {
    return null;
  }
}

function browserLanguage(): string {
  return navigator.language ?? "";
}

/** この端末の言語の既定リレー */
export function defaultRelays(): string[] {
  return defaultRelaysFor(browserLanguage());
}

// ---- リレー集合（read = 購読・取得、write = 発行の送り先） ----

/** nip65 = 自分の kind:10002、manual = 手動追加（アカウントごと）、default = 言語別の既定。優先順位はこの順（#585） */
export type RelaySource = "nip65" | "manual" | "default";

export type RelaySet = { read: readonly string[]; write: readonly string[]; source: RelaySource };

/** kind:10002 の r タグ 1 件ぶん（outbox.ts の RelayPref と同じ形） */
type RelayPrefLike = { url: string; read: boolean; write: boolean };

/**
 * 起動時・ログアウト時のリレー集合。nostrism.relays（旧版の全端末共通の保存値）があれば read / write の
 * 両方にそれを使い（source: "manual"。ログイン後はアカウントごとの手動リレーへ 1 度だけ引き継ぐ。#585）、
 * 無ければ言語別の既定。
 */
export function initialRelaySet(saved: string | null, language: string): RelaySet {
  const list = savedRelayList(saved);
  if (list) return { read: list, write: list, source: "manual" };
  const defaults = defaultRelaysFor(language);
  return { read: defaults, write: defaults, source: "default" };
}

/** このセッションで使うリレー集合。ログイン後はリレー表（NIP-65 → 手動 → 既定。#585）で置き換わる */
export const useRelays = create<RelaySet>()(() => initialRelaySet(readSavedRelays(), browserLanguage()));

/** 購読・取得に使うリレー */
export function readRelays(): readonly string[] {
  return useRelays.getState().read;
}

/** 発行の送り先 */
export function writeRelays(): readonly string[] {
  return useRelays.getState().write;
}

/** 購読・取得に使うリレー（変わったら描き直す） */
export function useReadRelays(): readonly string[] {
  return useRelays((s) => s.read);
}

/** 中身（並びも）が同じか */
function sameUrls(a: readonly string[], b: readonly string[]): boolean {
  return a.length === b.length && a.every((url, i) => url === b[i]);
}

/**
 * [#1114] 接続先（useRelays）を入れ替える。read / write の中身が今と同じなら、今の配列をそのまま使う。
 * 配列を作り直すと、中身が同じでも（Write だけ切り替えた・同じ内容の kind:10002 が届いた）useReadRelays() を
 * 依存に持つ購読（カラム・スレッド・プロフィールなど）がすべて CLOSE → REQ になり、カラムは取得範囲も数え直す
 */
function setRelays(next: RelaySet): void {
  const prev = useRelays.getState();
  useRelays.setState(
    {
      read: sameUrls(prev.read, next.read) ? prev.read : next.read,
      write: sameUrls(prev.write, next.write) ? prev.write : next.write,
      source: next.source,
    },
    true,
  );
}

/** 起動時の集合（nostrism.relays か既定）へ戻す（ログアウト・アカウントの切り替え） */
export function resetRelays(): void {
  setRelays(initialRelaySet(readSavedRelays(), browserLanguage()));
}

// ---- 自分のリレー表（NIP-65 / 手動 / 既定）: Settings から編集する明示的な置き場（#585） ----
// ネイティブ EventRepository の relay テーブルの写し。追加・削除・Read/Write の切替はここへ即反映し
// （＝接続先が変わる）、「保存」（settings/relayList.ts の publishRelayList）は kind:10002 の公開だけ。

export type RelayRow = RelayPrefLike & { source: RelaySource };

const RELAY_TABLE_PREFIX = "nostrism.relays.table.";
function relayTableKey(me: string): string {
  return `${RELAY_TABLE_PREFIX}${me}`;
}

function isRelayRow(v: unknown): v is RelayRow {
  if (typeof v !== "object" || v === null) return false;
  const { url, read, write, source } = v as Record<string, unknown>;
  return (
    typeof url === "string" &&
    isRelayUrl(url) &&
    typeof read === "boolean" &&
    typeof write === "boolean" &&
    (source === "nip65" || source === "manual" || source === "default")
  );
}

/** 保存値。無い（このアカウントでまだ作っていない）なら null。壊れた行・重複した url は捨てる */
function readRelayTable(me: string): RelayRow[] | null {
  try {
    const raw = localStorage.getItem(relayTableKey(me));
    if (raw === null) return null;
    const value: unknown = JSON.parse(raw);
    if (!Array.isArray(value)) return null;
    const seen = new Set<string>();
    const rows: RelayRow[] = [];
    for (const v of value) {
      if (!isRelayRow(v) || seen.has(v.url)) continue;
      seen.add(v.url);
      rows.push(v);
    }
    return rows;
  } catch {
    return null;
  }
}

function writeRelayTable(me: string, rows: readonly RelayRow[]): void {
  try {
    localStorage.setItem(relayTableKey(me), JSON.stringify(rows));
  } catch {
    // 容量超過・プライベートモード等はメモリ上の状態だけで続ける
  }
}

/** [#1110] リレー表に反映済みの自分の kind:10002 の created_at（アカウントごと）。無ければ 0 */
const RELAY_LIST_AT_PREFIX = "nostrism.relays.listAt.";

function readRelayListAt(me: string): number {
  try {
    const at = Number(localStorage.getItem(`${RELAY_LIST_AT_PREFIX}${me}`));
    return Number.isSafeInteger(at) && at > 0 ? at : 0;
  } catch {
    return 0;
  }
}

function writeRelayListAt(me: string, at: number): void {
  try {
    localStorage.setItem(`${RELAY_LIST_AT_PREFIX}${me}`, String(at));
  } catch {
    // 容量超過・プライベートモード等はメモリ上の状態だけで続ける
  }
}

/** 言語別の既定リレーの行（source: "default"） */
function defaultRelayRows(): RelayRow[] {
  return defaultRelays().map((url) => ({
    url: normalizeURL(url),
    read: true,
    write: true,
    source: "default" as const,
  }));
}

/**
 * 初めてこのアカウントのリレー表を作るときの初期値。旧版の全端末共通の保存値（nostrism.relays）があれば
 * アカウントの手動リレーへ 1 度だけ引き継ぎ（#585 挙動1.8。壊さず移行）、無ければ言語別の既定（source: "default"）。
 */
function seedRelayRows(): RelayRow[] {
  // url は addRelay / applyOwnRelayList と同じ正規化（normalizeURL）に揃える。揃えないと同じリレーが
  // 末尾の / の有無違いで二重登録される
  const legacy = savedRelayList(readSavedRelays());
  if (legacy) {
    return legacy.map((url) => ({
      url: normalizeURL(url),
      read: true,
      write: true,
      source: "manual" as const,
    }));
  }
  return defaultRelayRows();
}

/** listAt = 反映済みの自分の kind:10002 の created_at（[#1110] これより古い版では表を巻き戻さない） */
type RelayTableState = { me: string | null; rows: RelayRow[]; listAt: number };
const useRelayTable = create<RelayTableState>()(() => ({ me: null, rows: [], listAt: 0 }));

function relaySetOfRows(rows: readonly RelayRow[]): RelaySet {
  return {
    read: rows.filter((r) => r.read).map((r) => r.url),
    write: rows.filter((r) => r.write).map((r) => r.url),
    source: rows.some((r) => r.source === "nip65")
      ? "nip65"
      : rows.some((r) => r.source === "manual")
        ? "manual"
        : "default",
  };
}

// リレー表が変わるたびに接続先（useRelays）へ反映する。ログアウト（me: null）は unloadRelayTable が
// resetRelays で直接戻すので、ここでは触らない
useRelayTable.subscribe((state) => {
  if (state.me !== null) setRelays(relaySetOfRows(state.rows));
});

/** ログインしたアカウントのリレー表を読み込む（保存値が無ければ移行 or 既定で作る）。#585 */
export function loadRelayTable(me: string): void {
  const stored = readRelayTable(me);
  const rows = stored ?? seedRelayRows();
  if (stored === null) writeRelayTable(me, rows);
  useRelayTable.setState({ me, rows, listAt: readRelayListAt(me) });
}

/** ログアウト時。保存値は残す（次ログインでまた読み込む）。接続先は起動時の集合へ戻す */
export function unloadRelayTable(): void {
  useRelayTable.setState({ me: null, rows: [], listAt: 0 });
  resetRelays();
}

function ensureRelayTableFor(me: string): void {
  if (useRelayTable.getState().me !== me) loadRelayTable(me);
}

function mutateRelayTable(fn: (rows: RelayRow[]) => RelayRow[]): void {
  const { me, rows } = useRelayTable.getState();
  if (me === null) return;
  const next = fn(rows);
  useRelayTable.setState({ rows: next });
  writeRelayTable(me, next);
}

function upsertRow(rows: RelayRow[], row: RelayRow): RelayRow[] {
  const idx = rows.findIndex((r) => r.url === row.url);
  if (idx === -1) return [...rows, row];
  const next = [...rows];
  next[idx] = row;
  return next;
}

/** Settings に出す一覧（ログインしたアカウントのリレー表。変わったら描き直す） */
export function useRelayRows(): RelayRow[] {
  return useRelayTable((s) => s.rows);
}

/** 今のリレー表（ログインしたアカウントのもの）。非 React（テスト等）から読む用 */
export function relayRows(): RelayRow[] {
  return useRelayTable.getState().rows;
}

/** リレーを手動で追加する（read/write 既定 true。ネイティブ addRelay）。接続先へ即反映する */
export function addRelay(url: string): void {
  if (!isRelayUrl(url)) return;
  const u = normalizeURL(url);
  mutateRelayTable((rows) => upsertRow(rows, { url: u, read: true, write: true, source: "manual" }));
}

/** 一覧から外す（ネイティブ removeRelay。接続先から即外れる） */
export function removeRelay(url: string): void {
  mutateRelayTable((rows) => rows.filter((r) => r.url !== url));
}

/** Read/Write の切替（ネイティブ setRelayReadWrite。source は維持する） */
export function setRelayReadWrite(url: string, read: boolean, write: boolean): void {
  mutateRelayTable((rows) => rows.map((r) => (r.url === url ? { ...r, read, write } : r)));
}

/**
 * 自分の kind:10002 を受信・発行したときに反映する（ネイティブ applyRelayList）。同じ url は NIP-65 が勝つ。
 * read できるリレーが 1 つでもあれば、既定(default)のうち今回の一覧に無いものを外す（手動追加は残す。#585）。
 * [#1110] 前の版にあって今回の一覧に無い NIP-65 の行（source: "nip65"）は外す。残すと、ほかの端末で外した
 * リレーを読み書きし続け、設定の「保存」（表の全行から kind:10002 を作る）で復活する。手動追加(manual)は残す。
 * 外した結果、読めるリレーが 1 つも無くなる版（空・write だけの一覧）では、既定を戻す（どこからも読めなくしない）。
 * createdAt はその kind:10002 の created_at。反映済みの版より古い版（DB から戻した版・遅れているリレーが
 * 返した版）は無視する（次の起動でも効くよう、反映済みの created_at はアカウントごとに保存する）。
 */
export function applyOwnRelayList(me: string, prefs: readonly RelayPrefLike[], createdAt: number): void {
  ensureRelayTableFor(me);
  if (createdAt < useRelayTable.getState().listAt) return;
  mutateRelayTable((rows) => {
    const listed = new Set(prefs.map((p) => p.url));
    let next = rows.filter((r) => r.source !== "nip65" || listed.has(r.url));
    for (const p of prefs) next = upsertRow(next, { ...p, source: "nip65" });
    if (prefs.some((p) => p.read)) {
      next = next.filter((r) => r.source !== "default" || listed.has(r.url));
    } else if (!next.some((r) => r.read)) {
      for (const row of defaultRelayRows()) {
        if (!next.some((r) => r.url === row.url)) next = [...next, row];
      }
    }
    return next;
  });
  useRelayTable.setState({ listAt: createdAt });
  writeRelayListAt(me, createdAt);
}

/** 購読・取得に使うリレーの変化（購読した時点の値から流す） */
export const readRelays$: Observable<string[]> = new Observable<readonly string[]>((subscriber) => {
  subscriber.next(useRelays.getState().read);
  return useRelays.subscribe((state) => subscriber.next(state.read));
}).pipe(
  distinctUntilChanged(),
  map((read) => [...read]),
);

/** アプリで 1 つのリレープール。再接続と再購読は applesauce に任せ、待ちの長さだけこちらで決める（下の reconnectWaitMs） */
export const pool = new RelayPool();

// ---- 再接続の待ち（#1115） ----

/** 再接続・張り直しの待ちの上限（ネイティブ RECONNECT_BACKOFF_MAX_MS と同じ 30 秒） */
export const RECONNECT_MAX_MS = 30_000;

/** 待ちを打ち切る合図（回線が戻った・タブが表に戻った。wakeRelays） */
const wake$ = new Subject<void>();

/** ms 待つ。その前に wakeRelays() が呼ばれたら、そこで待ちを終える */
function waitOrWake(ms: number): Observable<0> {
  return merge(timer(ms), wake$).pipe(
    take(1),
    map(() => 0 as const),
  );
}

/**
 * [#1115] リレーへつなぎ直すまでの待ち（applesauce-relay の Relay.reconnectTimer の差し替え）。
 * 既定は 1.5^失敗回数 秒で上限が 300 秒なので、長くオフラインだったあとは回線が戻っても最大 5 分つながらない。
 * 同じ伸ばし方のまま 30 秒で頭打ちにし、wakeRelays() で打ち切れるようにする
 */
export function reconnectWaitMs(tries: number): number {
  return Math.min(1.5 ** tries * 1000, RECONNECT_MAX_MS);
}

// リレーはプールが作った直後（使う前）に add$ へ流れる
pool.add$.subscribe((relay) => {
  relay.reconnectTimer = (_error, tries) => waitOrWake(reconnectWaitMs(tries));
});

/**
 * [#1115] つなぎ直しを待っているリレー・購読を、待たずにすぐ試す（回線が戻った `online`・タブが表に戻ったとき。
 * backgroundPause.ts）。つながっているリレーには何もしない
 */
export function wakeRelays(): void {
  wake$.next();
}

/**
 * いま WebSocket が開いている全リレーの URL（read/write 問わず。検索リレーや一時接続も含む）。
 * 発行先の既定（write ∪ 接続中、#582）に使う。
 */
export function connectedRelayUrls(): string[] {
  return [...pool.relays.values()].filter((relay) => relay.connected).map((relay) => relay.url);
}

/**
 * そのリレーが発行に AUTH を要求していて、まだ認証できていないか（方針で応答しなかった・失敗した）。
 * 発行先の既定から除く判定に使う（#582。プールに無ければ false）。
 */
export function needsAuthForPublish(url: string): boolean {
  const relay = pool.relays.get(normalizeURL(url));
  if (!relay || relay.authenticated) return false;
  let required = false;
  relay.authRequiredForPublish$
    .subscribe((value) => {
      required = value;
    })
    .unsubscribe();
  return required;
}

/**
 * 購読の再接続設定。applesauce の既定は 3 回で諦めるため、回線が戻るまで繰り返す
 * （間隔は 1 秒ずつ延ばし 30 秒で頭打ち。つながれば回数はリセット）。[#1115] wakeRelays() で待ちを打ち切る
 */
const RECONNECT = {
  count: Number.POSITIVE_INFINITY,
  delay: (_error: unknown, attempt: number) => waitOrWake(Math.min(attempt * 1000, RECONNECT_MAX_MS)),
  resetOnSuccess: true,
};

// ---- 張ったままの購読（再接続時の since 差分・AUTH 後の張り直し・一時停止） ----

/** 再接続時の since に引くマージン（秒）。順不同・遅延で届くイベントの取りこぼし対策（ネイティブ SINCE_MARGIN_SEC） */
export const SINCE_MARGIN_SEC = 60;
/** 差分の基準に採る created_at の未来側の上限（秒）。壊れた時計の投稿で since が未来にならないように（ネイティブ FUTURE_SKEW_SEC） */
export const FUTURE_SKEW_SEC = 300;

/**
 * 再接続で張り直す REQ のフィルタ（ネイティブ applySinceForResend）。受信記録があれば、since / until を
 * 明示していないフィルタに since = 最終受信 − marginSec（0 未満にしない）を入れる。limit は安全上限として残す。
 * 受信記録が無ければそのまま（全量）。kind:1059 を含むフィルタは付けない（gift wrap の created_at は
 * 最大 2 日過去にずらされるので差分だと取りこぼす。毎回全量を取り直し、再復号は処理済み id の表で防ぐ）
 */
export function applySinceForResend(
  filters: Filter[],
  lastEventAt: number | undefined,
  marginSec = SINCE_MARGIN_SEC,
): Filter[] {
  if (lastEventAt === undefined) return filters;
  const since = Math.max(0, lastEventAt - marginSec);
  return filters.map((f) =>
    f.since !== undefined || f.until !== undefined || f.kinds?.includes(1059) ? f : { ...f, since },
  );
}

/** リレーごとの最終受信（created_at の最大）を更新する。今より FUTURE_SKEW_SEC を超えて未来のものは基準にしない */
export function recordReceived(
  lastAt: Map<string, number>,
  relay: string,
  createdAt: number,
  now = unixNow(),
): void {
  if (createdAt > now + FUTURE_SKEW_SEC) return;
  const prev = lastAt.get(relay);
  if (prev === undefined || createdAt > prev) lastAt.set(relay, createdAt);
}

/** true の間は張ったままの購読をすべて閉じている（非表示が続いたとき。backgroundPause.ts） */
const paused$ = new BehaviorSubject(false);
/** 一時停止の前の keepAlive（一時停止中は 0 にして、購読をやめた接続をすぐ閉じる） */
const keepAliveBeforePause = new Map<Relay, number>();

/** 全リレーを一時停止する: 張ったままの購読を閉じ（定義は残す）、使っていない接続を閉じる */
export function pauseRelays(): void {
  if (paused$.value) return;
  // 購読をやめた接続は keepAlive（既定 30 秒）の後に閉じるので、一時停止中は 0 にしてすぐ閉じる
  for (const relay of pool.relays.values()) {
    keepAliveBeforePause.set(relay, relay.keepAlive);
    relay.keepAlive = 0;
  }
  paused$.next(true);
}

/** 一時停止をやめて購読を張り直す（受信記録があれば since 差分）。一時停止していなければ何もせず false */
export function resumeRelays(): boolean {
  if (!paused$.value) return false;
  for (const [relay, keepAlive] of keepAliveBeforePause) relay.keepAlive = keepAlive;
  keepAliveBeforePause.clear();
  paused$.next(false);
  return true;
}

/** 1 つの購読の受信記録（リレーごと）。lastAt = 最終受信、settled = EOSE まで受けたことのあるリレー */
type Received = { lastAt: Map<string, number>; settled: Set<string> };

/** DM のフィルタか（kind:4 / 1059。AUTH の前は制限で届いていないことがある） */
function hasDmKind(f: Filter): boolean {
  return f.kinds?.includes(4) === true || f.kinds?.includes(1059) === true;
}

/**
 * リレーごとの REQ のフィルタ。購読し直すたび（applesauce の再接続・一時停止からの再開・AUTH の前に
 * auth-required で閉じられた後の張り直し）に、そのリレーの最終受信から since を付け直す。
 *
 * [#1115] since を付けるのは、そのリレーから EOSE まで受けた後だけ。最初の取得の途中（新しい順に届いている最中）で
 * つなぎ直して since を付けると、まだ届いていない古い側を取りこぼす。
 *
 * [#1115] AUTH が成立したとき（REQ は閉じられずに開いたまま）に送り直すのは、次の 2 つだけ（同じ id の REQ で置き換わる）。
 * 以前は成立のたびに、全部の購読を since 無しで取り直していた。
 * - kind:4 / 1059 を含む REQ: DM のフィルタは since 無しで取り直す（AUTH の前は届いていないことがある。
 *   ネイティブ resendSubscriptions）。同じ REQ のほかのフィルタは since を付けたまま
 * - まだ受信記録の無い REQ（EOSE まで受けていない・1 件も届いていない）: 全量のまま送り直す
 *   （AUTH の前は何も返さないリレーがある）
 * EOSE まで受けて受信記録もある通常の REQ は、開いたままにして送り直さない
 */
function resendFilters(relay: Relay, filters: Filter[], received: Received): Observable<Filter[]> {
  const last = () => (received.settled.has(relay.url) ? received.lastAt.get(relay.url) : undefined);
  return merge(
    defer(() => of(applySinceForResend(filters, last()))),
    relay.authenticated$.pipe(
      distinctUntilChanged(),
      // 購読した時点の状態は数えない（成立した瞬間だけ）
      skip(1),
      filter((authenticated) => authenticated),
      mergeMap(() => {
        const since = last();
        if (since === undefined) return of(filters);
        if (!filters.some(hasDmKind)) return EMPTY;
        const diff = applySinceForResend(filters, since);
        return of(filters.map((f, i) => (hasDmKind(f) ? f : diff[i])));
      }),
    ),
  );
}

/** [#1115] リレーが購読を黙って終えたとき、張り直すまでの最初の待ち（終えるたびに倍、RECONNECT_MAX_MS で頭打ち） */
export const RESUBSCRIBE_DELAY_MS = 2_000;
/** 張り直した購読がこれだけ続いたら、次に終えたときの待ちを最初に戻す */
export const RESUBSCRIBE_STABLE_MS = 60_000;
/** 接続はそのままで REQ だけを続けて閉じられたとき（接頭辞の無い CLOSED）に、張り直す回数の上限 */
export const RESUBSCRIBE_CLOSED_MAX = 5;

/**
 * [#1115] リレーが購読を黙って終えたら、間を置いて張り直す。
 * applesauce-relay の req() は、リレーが WebSocket を正常終了（Close フレーム。wasClean）で閉じたとき・接頭辞の無い
 * CLOSED を返したときに、エラーにならず完了する（再接続の retry は走らない）。完了した購読は、そのリレーの分だけ
 * 黙って止まる。購読をやめた・一時停止したときは、上流ごと止まるので張り直さない。
 * すぐ閉じるリレーへ連打しないよう、続けて終えるたびに待ちを倍にする（wakeRelays() で打ち切る）。
 * 接続が切れた場合は、再接続と同じく繰り返す。接続はそのままで REQ だけを閉じられた場合（リレーがその REQ を
 * 受け付けない）は、続けて RESUBSCRIBE_CLOSED_MAX 回閉じられたら諦める（今までどおり、その購読はそのリレーでは止まる）
 */
function resubscribeOnComplete<T>(relay: Relay): MonoTypeOperatorFunction<T> {
  return (source) =>
    defer(() => {
      let quick = 0;
      let startedAt = 0;
      return defer(() => {
        startedAt = Date.now();
        return source;
      }).pipe(
        repeat({
          delay: () => {
            // プールから外されたリレー（close 済み）は、張り直してもすぐ完了するだけなので止める
            if (pool.relays.get(relay.url) !== relay) return EMPTY;
            quick = Date.now() - startedAt >= RESUBSCRIBE_STABLE_MS ? 1 : quick + 1;
            // WebSocket が閉じたのなら connected は false になっている。true のままなら REQ だけを閉じられた
            if (relay.connected && quick > RESUBSCRIBE_CLOSED_MAX) return EMPTY;
            return waitOrWake(Math.min(RESUBSCRIBE_DELAY_MS * 2 ** (quick - 1), RECONNECT_MAX_MS));
          },
        }),
      );
    });
}

/** プールの group() と同じリレーの集まりに、リレーごとの購読を自前で張る（完了したリレーを張り直すため。#1115） */
class LiveGroup extends RelayGroup {
  live(project: (relay: Relay) => Observable<RelayReqMessage>): Observable<GroupReqMessage> {
    return this.internalSubscription(project);
  }
}

function liveGroup(relays: PoolRelayInput): LiveGroup {
  return new LiveGroup(
    Array.isArray(relays)
      ? relays.map((url) => pool.relay(url))
      : relays.pipe(map((urls) => urls.map((url) => pool.relay(url)))),
  );
}

/**
 * 張ったままの REQ（subscribe / subscribeTo / subscribeUnstored の共通）。再接続・再開では since 差分で張り直す
 * （AUTH の成立後は resendFilters）。リレーが黙って終えた購読も張り直す。一時停止中は閉じる。
 * 受信記録は購読ごと・リレーごと
 *
 * [#1114] carried = 呼び出し側が持ち越す受信記録（リレーごとの最終受信）。同じ REQ を張り直すときに渡すと、
 * 前の購読で EOSE まで受けたリレーには since 差分で送る（止めていたカラムを動かし直すとき）。
 * EOSE まで受けていないリレーの記録は、購読をやめるときに捨てる（最初の取得の途中から差分にすると、残りを取りこぼす）
 */
function liveReq(
  relays: PoolRelayInput,
  filters: Filter[],
  carried?: Map<string, number>,
): Observable<GroupReqMessage> {
  return defer(() => {
    // 持ち越した記録のあるリレーは、前の購読で EOSE まで受けている
    const received: Received = { lastAt: carried ?? new Map(), settled: new Set(carried?.keys()) };
    return paused$.pipe(
      distinctUntilChanged(),
      switchMap((paused) =>
        paused
          ? NEVER
          : liveGroup(relays).live((relay) =>
              relay
                .req(resendFilters(relay, filters, received), { reconnect: RECONNECT })
                .pipe(resubscribeOnComplete(relay)),
            ),
      ),
      tap((message) => {
        if (message.type === "EVENT") recordReceived(received.lastAt, message.from, message.event.created_at);
        else if (message.type === "EOSE") received.settled.add(message.from);
      }),
      finalize(() => {
        if (carried === undefined) return;
        for (const url of [...carried.keys()]) if (!received.settled.has(url)) carried.delete(url);
      }),
    );
  });
}

/**
 * read リレーすべてへ REQ を張ったままにし、受けたイベントを EventStore へ入れる。
 * read リレーが変わったら、増えたリレーへ張り、外れたリレーは CLOSE する（残ったリレーは張ったまま）。
 * 戻り値はリレーごとの EOSE を流す（購読をやめると CLOSE を送る）。
 */
export function subscribe(filters: Filter | Filter[]): Observable<"EOSE"> {
  return liveReq(readRelays$, Array.isArray(filters) ? filters : [filters]).pipe(
    tap((message) => {
      if (message.type === "EVENT") addVerified(message.event, message.from);
    }),
    filter((message) => message.type === "EOSE"),
    map(() => "EOSE" as const),
  );
}

/**
 * 指定リレーへ REQ を張ったままにする（カラムごとの購読）。受けたイベントは EventStore へ入れる。
 * 戻り値はリレーごとの EOSE を流す（購読をやめると CLOSE を送る）。received は subscribeProgress と同じ（#1114）
 */
export function subscribeTo(
  relays: readonly string[],
  filters: Filter[],
  received?: Map<string, number>,
): Observable<"EOSE"> {
  return subscribeProgress(relays, filters, received).pipe(
    filter((progress) => progress.type === "EOSE"),
    map(() => "EOSE" as const),
  );
}

/**
 * リレーごとの受信と EOSE（カラムの取得範囲を数える。#955 lib/timelineCoverage.ts）。from は正規化した URL。
 * [#1115] OPEN = そのリレーへ REQ を送った（最初の 1 回と、再接続・再開・AUTH 後の張り直しのたび）。
 * 次の EOSE までが、その回の取得
 */
export type RelayProgress =
  | { type: "OPEN"; from: string }
  | { type: "EVENT"; from: string; createdAt: number }
  | { type: "EOSE"; from: string };

/**
 * subscribeTo と同じ購読で、REQ の送信・受信・EOSE をどのリレーからかと一緒に流す（#955）。
 * [#1114] received を渡すと、そこへリレーごとの最終受信を書き、次に同じ REQ を張るときの since 差分に使う（liveReq）
 */
export function subscribeProgress(
  relays: readonly string[],
  filters: Filter[],
  received?: Map<string, number>,
): Observable<RelayProgress> {
  return liveReq([...relays], filters, received).pipe(
    tap((message) => {
      if (message.type === "EVENT") addVerified(message.event, message.from);
    }),
    filter((message) => message.type === "OPEN" || message.type === "EVENT" || message.type === "EOSE"),
    map(
      (message): RelayProgress =>
        message.type === "EVENT"
          ? { type: "EVENT", from: message.from, createdAt: message.event.created_at }
          : { type: message.type, from: message.from },
    ),
  );
}

/**
 * 指定リレー（変わったら張り替える）へ REQ を張ったままにし、受けたイベントと EOSE（リレーごと）を流す。
 * subscribe / subscribeTo と違い EventStore に入れず、署名も検証しない（DM の gift wrap / kind:4 用。
 * 検証は呼び出し側で verifyEvent）。購読をやめると CLOSE を送る。
 */
export function subscribeUnstored(
  relays: Observable<string[]>,
  filters: Filter[],
): Observable<NostrEvent | "EOSE"> {
  return liveReq(relays, filters).pipe(
    filter((message) => message.type === "EVENT" || message.type === "EOSE"),
    map((message) => (message.type === "EVENT" ? message.event : ("EOSE" as const))),
  );
}

// ---- 1 回だけ取りに行く（requestOnce）。応答 = EOSE を返したリレー（#1124） ----

/** requestOnce で聞いたリレーと、そのうち EOSE を返したリレー（どちらも正規化した URL。#1124） */
export type RelayReach = { asked: readonly string[]; answered: readonly string[] };

/** requestOnce の「応答なし」: 待ち時間までにどのリレーも EOSE を返さなかった（#1124） */
export class NoRelayResponseError extends Error {
  constructor() {
    super("no relay answered the request");
    this.name = "NoRelayResponseError";
  }
}

/** 最初の EOSE のあと、残りのリレーを待つ時間（applesauce の pool.request の既定と同じ） */
const AFTER_FIRST_EOSE_MS = 5_000;

/**
 * requestOnce の接続の張り直し（applesauce の request の既定と同じ値）。張り直すたびに OPEN が流れて回数が
 * 戻るので、実際には打ち切るまで張り直し続ける（＝接続の失敗では終わらない。終わりは自前のタイマーで決める）
 */
const REQUEST_RECONNECT = {
  count: 3,
  delay: (_error: unknown, attempt: number) => timer(attempt * 1000),
  resetOnSuccess: true,
};

/**
 * [#1124] requestOnce の中身。pool.req を直接読み、EOSE を返したリレーを数える。
 * applesauce の pool.request は使わない: 時間切れ（最初のメッセージまで）が、REQ を送った時点で同期に流れる
 * OPEN（ソケットがつながる前でも流れる）で解除されるので、どのリレーにもつながらないあいだは完了も失敗も
 * 来ず（接続の失敗は張り直しが続くだけで、失敗として流れてこない）、全リレーが REQ を拒否（CLOSED）して
 * 終わると 1 つも応答が無いまま完了していた。
 */
function onceEvents(
  relays: readonly string[],
  filters: Filter[],
  timeoutMs: number,
  onReach?: (reach: RelayReach) => void,
): Observable<NostrEvent> {
  return new Observable<NostrEvent>((subscriber) => {
    const asked = [...new Set(relays.map((url) => normalizeURL(url)))];
    /** EOSE を返したリレー */
    const answered = new Set<string>();
    /**
     * REQ を送ったリレーの今の状態（OPEN = 送って待っている、ERROR = REQ を閉じられた）。張り直しの待ち・
     * AUTH 待ちで REQ をまだ送れていないリレーは入らない
     */
    const states = new Map<string, "OPEN" | "EOSE" | "ERROR">();
    const seen = new Set<string>();
    const subscription = new Subscription();
    const finish = () => {
      if (subscription.closed) return;
      // 先に購読をやめる（CLOSE を送る）。このあと届く分は数えない
      subscription.unsubscribe();
      onReach?.({ asked, answered: [...answered] });
      if (answered.size === 0) subscriber.error(new NoRelayResponseError());
      else subscriber.complete();
    };
    // OPEN は応答に数えない。EOSE が 1 つも無いまま待ち時間を過ぎたら「応答なし」
    subscription.add(
      timer(timeoutMs).subscribe(() => {
        if (answered.size === 0) finish();
      }),
    );
    subscription.add(
      pool.req(asked, filters, { reconnect: REQUEST_RECONNECT }).subscribe({
        next: (message) => {
          if (message.type === "EVENT") {
            if (seen.has(message.event.id)) return;
            seen.add(message.event.id);
            subscriber.next(message.event);
            return;
          }
          if (message.type === "CLOSED") {
            // 理由の接頭辞が無い CLOSED（エラー扱いにならない）。EOSE の前なら、応答なしで終わったリレー
            if (states.get(message.from) !== "EOSE") states.set(message.from, "ERROR");
          } else {
            states.set(message.from, message.type);
          }
          if (message.type === "EOSE") {
            // 最初の応答から AFTER_FIRST_EOSE_MS だけ残りのリレーを待つ
            if (answered.size === 0) subscription.add(timer(AFTER_FIRST_EOSE_MS).subscribe(finish));
            answered.add(message.from);
          }
          const waiting = [...states.values()].some((state) => state === "OPEN");
          // 応答があれば、REQ を送ったリレーが出そろった時点で終える（REQ をまだ送れていないリレーは待たない。
          // applesauce の pool.request と同じ）。応答が 1 つも無いあいだは、聞いた全リレーに拒否されたときだけ
          // その場で「応答なし」にし、それ以外は待ち時間まで待つ（張り直しでつながるかもしれない）
          if (answered.size > 0 ? !waiting : !waiting && states.size >= asked.length) finish();
        },
        error: finish,
        complete: finish,
      }),
    );
    return subscription;
  });
}

/**
 * 1 回だけ取りに行く。受けたイベント（重複なし）は EventStore へ入れる。
 * 完了 = EOSE を返したリレーがある（REQ を送ったリレーが EOSE か CLOSED で出そろった時点、または最初の
 * EOSE から 5 秒で打ち切る）。timeoutMs までにどのリレーも EOSE を返さなければ NoRelayResponseError で終わる
 * （つながらない・REQ を拒否された・黙っている。REQ を送った時点の OPEN は応答に数えない。#1124）。
 * onReach は終わる直前に 1 度、聞いたリレーと EOSE を返したリレーを渡す（「どこにも無い」の判断に使う。
 * ownReplaceable.ts の refetchReached）。
 */
export function requestOnce(
  relays: readonly string[],
  filters: Filter[],
  timeoutMs: number,
  onReach?: (reach: RelayReach) => void,
): Observable<NostrEvent> {
  return onceEvents(relays, filters, timeoutMs, onReach).pipe(tap((e) => addVerified(e)));
}

/**
 * 1 リレーへ 1 回だけ取りに行く（#955 の遡り。リレーごとに until を変えるので 1 リレーずつ）。
 * 受けたイベントは EventStore へ入れ、その created_at を流す。EOSE なら "EOSE"、timeoutMs までに来ない・
 * つながらないなら "TIMEOUT" を流して終わる（購読をやめると CLOSE を送る）
 */
export function requestFrom(
  relay: string,
  filters: Filter[],
  timeoutMs: number,
): Observable<number | "EOSE" | "TIMEOUT"> {
  return merge(
    pool.req([relay], filters),
    timer(timeoutMs).pipe(map(() => ({ type: "TIMEOUT" }) as const)),
  ).pipe(
    filter((message) => message.type !== "OPEN"),
    takeWhile((message) => message.type === "EVENT", true),
    tap((message) => {
      if (message.type === "EVENT") addVerified(message.event, message.from);
    }),
    map((message) =>
      message.type === "EVENT" ? message.event.created_at : message.type === "EOSE" ? "EOSE" : "TIMEOUT",
    ),
  );
}

/**
 * 1 回だけ取りに行く（EOSE か timeoutMs で終わる）。requestOnce と違い EventStore に入れない
 * （他人の kind:3 など、保存したくない大きいイベント用。署名の検証は呼び出し側で行う）。
 */
export function requestOnceUnstored(
  relays: readonly string[],
  filters: Filter[],
  timeoutMs: number,
): Observable<NostrEvent> {
  return pool.request([...relays], filters, { timeout: timeoutMs });
}

export type RelayConnections = { connected: number; total: number };

/** read リレーのうち WebSocket が開いている数（プールにはリレーヒント由来の接続も入るので数えない） */
export const connections$: Observable<RelayConnections> = combineLatest([pool.status$, readRelays$]).pipe(
  map(([statuses, read]) => {
    const keys = new Set(read.map((url) => normalizeURL(url)));
    return {
      connected: Object.values(statuses).filter((s) => s.connected && keys.has(s.url)).length,
      total: keys.size,
    };
  }),
);

/** ヘッダの「接続 N/M」用 */
export function useRelayConnections(): RelayConnections {
  const read = useReadRelays();
  return use$(connections$) ?? { connected: 0, total: read.length };
}
