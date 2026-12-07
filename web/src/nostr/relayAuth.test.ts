import { normalizeURL } from "applesauce-core/helpers/url";
import type { AuthSigner } from "applesauce-relay/types";
import { makeAuthEvent } from "nostr-tools/nip42";
import { finalizeEvent, type NostrEvent } from "nostr-tools/pure";
import { BehaviorSubject, type Subscription } from "rxjs";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { usePasskeyLock } from "../signer/passkeyVault";
import { currentSigner, useSession } from "../signer/session";
import { createTestSigner } from "../test/fakeSigner";
import { ScriptedWebSocket } from "../test/scriptedWebSocket";
import { pool, SINCE_MARGIN_SEC, subscribeTo } from "./pool";
import {
  AUTH_POLICY_KEY,
  type AuthRelay,
  authRequestedRelays,
  setAuthPolicy,
  shouldAuth,
  useAuthPolicy,
  watchRelayAuth,
} from "./relayAuth";
import type { Signer } from "./signer";
import { addVerified } from "./store";

vi.mock("../signer/session", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../signer/session")>()),
  currentSigner: vi.fn(),
}));

const OWN = ["wss://own.example/"];
const DM = ["wss://dm.example/"];
const OTHER = "wss://other.example/";

describe("shouldAuth", () => {
  it("off は応答しない", () => {
    expect(shouldAuth(OWN[0], "off", OWN, DM)).toBe(false);
    expect(shouldAuth(DM[0], "off", OWN, DM)).toBe(false);
    expect(shouldAuth(OTHER, "off", OWN, DM)).toBe(false);
  });

  it("always はすべてに応答する", () => {
    expect(shouldAuth(OWN[0], "always", OWN, DM)).toBe(true);
    expect(shouldAuth(DM[0], "always", OWN, DM)).toBe(true);
    expect(shouldAuth(OTHER, "always", OWN, DM)).toBe(true);
  });

  it("dm は自分のリレーと DM リレーだけ（正規化して比べる）", () => {
    expect(shouldAuth("wss://own.example", "dm", OWN, DM)).toBe(true);
    expect(shouldAuth("wss://dm.example:443/", "dm", OWN, DM)).toBe(true);
    expect(shouldAuth(OTHER, "dm", OWN, DM)).toBe(false);
    expect(shouldAuth("not a url", "dm", OWN, DM)).toBe(false);
  });
});

it("ポリシーは nostrism.nip42AuthPolicy に保存する", () => {
  expect(useAuthPolicy.getState().policy).toBe("dm");
  setAuthPolicy("off");
  expect(localStorage.getItem(AUTH_POLICY_KEY)).toBe("off");
  setAuthPolicy("dm");
  expect(localStorage.getItem(AUTH_POLICY_KEY)).toBe("dm");
});

/** チャレンジと接続状態を流せる偽のリレー */
class FakeAuthRelay implements AuthRelay {
  readonly challenge$ = new BehaviorSubject<string | null>(null);
  readonly connected$ = new BehaviorSubject(true);
  /** 成立した認証（applesauce-relay の Relay と同じく、応答と送った kind:22242 を持つ） */
  readonly authenticationResponse$ = new BehaviorSubject<{ ok: boolean; from: string } | null>(null);
  readonly authentication$ = new BehaviorSubject<NostrEvent | null>(null);
  readonly authenticate = vi.fn(async (signer: AuthSigner) => {
    const challenge = this.challenge$.value;
    if (!challenge) throw new Error("no challenge");
    this.authentication$.next(await signer.signEvent(makeAuthEvent(this.url, challenge)));
    const response = { ok: true, from: this.url };
    this.authenticationResponse$.next(response);
    return response;
  });

  constructor(readonly url: string) {}

  /** 切断して、つなぎ直す */
  reconnect() {
    this.connected$.next(false);
    this.challenge$.next(null);
    this.connected$.next(true);
  }
}

function flush(): Promise<void> {
  return new Promise((resolve) => setTimeout(resolve, 0));
}

describe("AUTH への応答", () => {
  let signer: Signer;
  let signEvent: ReturnType<typeof vi.fn<Signer["signEvent"]>>;
  let pubkey: string;
  let stop: (() => void) | undefined;

  beforeEach(() => {
    const test = createTestSigner();
    pubkey = test.pubkey;
    signEvent = vi.fn(test.signer.signEvent);
    signer = { ...test.signer, signEvent };
    vi.mocked(currentSigner).mockReturnValue(signer);
    useSession.setState({ status: "in", method: "local", pubkey });
    setAuthPolicy("always");
  });

  afterEach(() => {
    stop?.();
    stop = undefined;
    useSession.setState({ status: "loading", method: null, pubkey: null });
    usePasskeyLock.setState({ state: "none" });
    vi.mocked(currentSigner).mockReset();
    localStorage.clear();
    useAuthPolicy.setState({ policy: "dm" });
  });

  function watch(...relays: FakeAuthRelay[]) {
    const map = new Map(relays.map((r) => [r.url, r]));
    stop = watchRelayAuth({ relays$: new BehaviorSubject(map) });
  }

  it("kind:22242（relay / challenge タグ）に署名して送り、同じチャレンジには 2 回目を署名しない", async () => {
    const relay = new FakeAuthRelay("wss://a.example/");
    watch(relay);
    relay.challenge$.next("c1");
    await flush();
    expect(relay.authenticate).toHaveBeenCalledTimes(1);
    expect(signEvent).toHaveBeenCalledTimes(1);
    expect(signEvent.mock.calls[0][0]).toMatchObject({
      kind: 22242,
      content: "",
      tags: [
        ["relay", "wss://a.example/"],
        ["challenge", "c1"],
      ],
    });

    // 同じチャレンジが再び届いても、判定し直しても署名しない
    relay.challenge$.next("c1");
    setAuthPolicy("dm");
    setAuthPolicy("always");
    await flush();
    expect(signEvent).toHaveBeenCalledTimes(1);
  });

  it("off では署名者を呼ばない", async () => {
    setAuthPolicy("off");
    const relay = new FakeAuthRelay("wss://b.example/");
    watch(relay);
    relay.challenge$.next("c1");
    await flush();
    expect(currentSigner).not.toHaveBeenCalled();
    expect(signEvent).not.toHaveBeenCalled();
    expect(relay.authenticate).not.toHaveBeenCalled();
  });

  it("チャレンジが来たら応答の有無に関わらず authRequestedRelays に記録する（挙動1.7）", async () => {
    setAuthPolicy("off");
    const relay = new FakeAuthRelay("wss://e.example");
    watch(relay);
    expect(authRequestedRelays().has(normalizeURL("wss://e.example"))).toBe(false);
    relay.challenge$.next("c1");
    await flush();
    expect(authRequestedRelays().has(normalizeURL("wss://e.example"))).toBe(true);
  });

  it("切断した後の同じチャレンジには再び応答する", async () => {
    const relay = new FakeAuthRelay("wss://c.example/");
    watch(relay);
    relay.challenge$.next("c1");
    await flush();
    relay.reconnect();
    relay.challenge$.next("c1");
    await flush();
    expect(relay.authenticate).toHaveBeenCalledTimes(2);
    expect(signEvent).toHaveBeenCalledTimes(2);
  });

  it("署名者が無ければ応答せず、ログインしたら応答する。署名に失敗したら同じ接続では送り直さない", async () => {
    vi.mocked(currentSigner).mockReturnValue(null);
    useSession.setState({ status: "out", method: null, pubkey: null });
    const relay = new FakeAuthRelay("wss://d.example/");
    watch(relay);
    relay.challenge$.next("c1");
    await flush();
    expect(relay.authenticate).not.toHaveBeenCalled();

    const failing = vi.fn(async () => {
      throw new Error("rejected");
    });
    vi.mocked(currentSigner).mockReturnValue({ ...signer, signEvent: failing });
    useSession.setState({ status: "in", method: "nip07", pubkey });
    await flush();
    expect(failing).toHaveBeenCalledTimes(1);

    relay.challenge$.next("c1");
    await flush();
    expect(failing).toHaveBeenCalledTimes(1);
  });

  it("[#1118] パスキーが未解錠のあいだは応答せず、解錠したら同じチャレンジに応答する", async () => {
    // 起動時の未解錠: セッションは in のまま、署名者だけ無い
    vi.mocked(currentSigner).mockReturnValue(null);
    usePasskeyLock.setState({ state: "locked" });
    const relay = new FakeAuthRelay("wss://locked.example/");
    watch(relay);
    relay.challenge$.next("c1");
    await flush();
    expect(relay.authenticate).not.toHaveBeenCalled();
    // 裏の処理として呼ぶ（リレーごとに「パスキーで解錠してください」を積まない）
    expect(vi.mocked(currentSigner).mock.calls.every(([opts]) => opts?.background === true)).toBe(true);

    vi.mocked(currentSigner).mockReturnValue(signer);
    usePasskeyLock.setState({ state: "unlocked" });
    await flush();
    expect(relay.authenticate).toHaveBeenCalledTimes(1);
    expect(signEvent).toHaveBeenCalledTimes(1);

    // 保護の解除（同じアカウントのまま鍵の置き場が変わる）では署名し直さない
    usePasskeyLock.setState({ state: "none" });
    await flush();
    expect(signEvent).toHaveBeenCalledTimes(1);
    usePasskeyLock.setState({ state: "none" });
  });

  it("[#1118] 同じ接続のままアカウントを替えたら、前の認証を忘れて新しい署名者で同じチャレンジに応答し直す", async () => {
    const relay = new FakeAuthRelay("wss://switch.example/");
    watch(relay);
    relay.challenge$.next("c1");
    await flush();
    expect(signEvent).toHaveBeenCalledTimes(1);
    expect(relay.authenticationResponse$.value?.ok).toBe(true);
    expect(relay.authentication$.value?.pubkey).toBe(pubkey);

    // ログアウト: 接続に残った前のアカウントの認証を忘れる（成立した扱いをやめる）
    vi.mocked(currentSigner).mockReturnValue(null);
    useSession.setState({ status: "out", method: null, pubkey: null });
    await flush();
    expect(relay.authenticationResponse$.value).toBeNull();
    expect(relay.authentication$.value).toBeNull();

    // 別のアカウントでログイン: 接続は生きたまま（チャレンジは同じ）でも新しい署名者で応答する
    const next = createTestSigner();
    const nextSign = vi.fn(next.signer.signEvent);
    vi.mocked(currentSigner).mockReturnValue({ ...next.signer, signEvent: nextSign });
    useSession.setState({ status: "in", method: "local", pubkey: next.pubkey });
    await flush();
    expect(nextSign).toHaveBeenCalledTimes(1);
    expect(signEvent).toHaveBeenCalledTimes(1);
    expect(relay.authenticate).toHaveBeenCalledTimes(2);
    expect(relay.authenticationResponse$.value?.ok).toBe(true);
    expect(relay.authentication$.value?.pubkey).toBe(next.pubkey);
  });

  it("dm では自分のリレーと自分の kind:10050 のリレーだけに応答する（kind:10050 が届いたら判定し直す）", async () => {
    setAuthPolicy("dm");
    const test = createTestSigner();
    vi.mocked(currentSigner).mockReturnValue({ ...test.signer, signEvent });
    useSession.setState({ status: "in", method: "local", pubkey: test.pubkey });
    const dm = new FakeAuthRelay("wss://my-dm.example/");
    const other = new FakeAuthRelay("wss://someone-else.example/");
    watch(dm, other);
    dm.challenge$.next("c1");
    other.challenge$.next("c2");
    await flush();
    expect(dm.authenticate).not.toHaveBeenCalled();

    addVerified(
      finalizeEvent(
        {
          kind: 10050,
          created_at: Math.floor(Date.now() / 1000),
          tags: [["relay", "wss://my-dm.example"]],
          content: "",
        },
        test.secretKey,
      ),
    );
    await flush();
    expect(dm.authenticate).toHaveBeenCalledTimes(1);
    expect(other.authenticate).not.toHaveBeenCalled();
  });
});

describe("AUTH 成立後の張り直し（applesauce-relay の実物 + 偽の WebSocket）", () => {
  const NOW = 1_700_000_000;
  let subscriptions: Subscription[] = [];
  let stop: (() => void) | undefined;

  beforeEach(() => {
    vi.stubGlobal("WebSocket", ScriptedWebSocket);
    vi.useFakeTimers({ toFake: ["setTimeout", "clearTimeout", "setInterval", "clearInterval", "Date"] });
    vi.setSystemTime(NOW * 1000);
  });

  afterEach(() => {
    for (const s of subscriptions) s.unsubscribe();
    subscriptions = [];
    stop?.();
    stop = undefined;
    vi.useRealTimers();
    vi.unstubAllGlobals();
    useSession.setState({ status: "loading", method: null, pubkey: null });
    vi.mocked(currentSigner).mockReset();
    localStorage.clear();
    useAuthPolicy.setState({ policy: "dm" });
  });

  it("再接続では since 差分で張り直し（kind:1059 は全量）、AUTH が成立したら同じ購読を since 無しで張り直す", async () => {
    const url = "wss://auth-resend.example/";
    const { signer, pubkey, secretKey } = createTestSigner();
    vi.mocked(currentSigner).mockReturnValue(signer);
    useSession.setState({ status: "in", method: "local", pubkey });
    setAuthPolicy("always");
    stop = watchRelayAuth(pool);
    const filters = [
      { kinds: [4], "#p": [pubkey] },
      { kinds: [1059], "#p": [pubkey] },
    ];
    subscriptions.push(subscribeTo([url], filters).subscribe());

    const first = ScriptedWebSocket.latest(url);
    if (!first) throw new Error("no socket");
    first.accept();
    const [req] = first.reqs();
    expect(req.filters).toEqual(filters);
    const received = NOW - 100;
    first.push([
      "EVENT",
      req.id,
      finalizeEvent({ kind: 4, created_at: received, tags: [["p", pubkey]], content: "x" }, secretKey),
    ]);
    // since 差分は、EOSE まで受けたリレーにだけ付く（#1115）
    first.push(["EOSE", req.id]);

    // 異常切断 → 再接続（リレーの待ち 1.5 秒・購読の待ち 1 秒）
    first.drop();
    await vi.advanceTimersByTimeAsync(2_000);
    const second = ScriptedWebSocket.latest(url);
    if (!second || second === first) throw new Error("not reconnected");
    second.accept();
    const resent = [{ ...filters[0], since: received - SINCE_MARGIN_SEC }, filters[1]];
    expect(second.reqs()).toEqual([{ id: req.id, filters: resent }]);

    // AUTH → OK で、DM（kind:4 / 1059）の REQ は同じ id で since 無しで送り直す（通常の REQ は poolResend.test.ts）
    second.push(["AUTH", "challenge-1"]);
    await vi.advanceTimersByTimeAsync(0);
    const [auth] = second.auths();
    expect(auth.kind).toBe(22242);
    expect(auth.tags).toEqual([
      ["relay", url],
      ["challenge", "challenge-1"],
    ]);
    second.push(["OK", auth.id, true, ""]);
    await vi.advanceTimersByTimeAsync(0);
    expect(second.reqs()).toEqual([
      { id: req.id, filters: resent },
      { id: req.id, filters },
    ]);
    expect(pool.relay(url).authenticated).toBe(true);
  });

  it("[#1118] 同じ接続のままアカウントを替えたら認証していない状態に戻り、新しいアカウントの AUTH が成立したら購読を張り直す", async () => {
    const url = "wss://auth-switch.example/";
    const a = createTestSigner();
    const b = createTestSigner();
    vi.mocked(currentSigner).mockReturnValue(a.signer);
    useSession.setState({ status: "in", method: "local", pubkey: a.pubkey });
    setAuthPolicy("always");
    stop = watchRelayAuth(pool);
    subscriptions.push(subscribeTo([url], [{ kinds: [1], limit: 5 }]).subscribe());

    const socket = ScriptedWebSocket.latest(url);
    if (!socket) throw new Error("no socket");
    socket.accept();
    const sentAuths = () => socket.sent.filter((m) => m[0] === "AUTH").map((m) => m[1] as NostrEvent);
    socket.push(["AUTH", "challenge-1"]);
    await vi.advanceTimersByTimeAsync(0);
    expect(sentAuths().map((e) => e.pubkey)).toEqual([a.pubkey]);
    socket.push(["OK", sentAuths()[0].id, true, ""]);
    await vi.advanceTimersByTimeAsync(0);
    const relay = pool.relay(url);
    expect(relay.authenticatedAs).toBe(a.pubkey);
    const reqs = socket.reqs().length;

    // ログアウト: 接続は生きたまま。前のアカウントで認証済みの扱いをやめる（新しい AUTH は送らない）
    vi.mocked(currentSigner).mockReturnValue(null);
    useSession.setState({ status: "out", method: null, pubkey: null });
    await vi.advanceTimersByTimeAsync(0);
    expect(relay.authenticated).toBe(false);
    expect(relay.authenticatedAs).toBeNull();
    expect(sentAuths()).toHaveLength(1);

    // 別のアカウントでログイン: 同じチャレンジへ新しい署名者で応答し直す
    vi.mocked(currentSigner).mockReturnValue(b.signer);
    useSession.setState({ status: "in", method: "local", pubkey: b.pubkey });
    await vi.advanceTimersByTimeAsync(0);
    expect(sentAuths().map((e) => e.pubkey)).toEqual([a.pubkey, b.pubkey]);
    expect(sentAuths()[1].tags).toEqual([
      ["relay", url],
      ["challenge", "challenge-1"],
    ]);
    expect(relay.authenticated).toBe(false);
    socket.push(["OK", sentAuths()[1].id, true, ""]);
    await vi.advanceTimersByTimeAsync(0);
    expect(relay.authenticatedAs).toBe(b.pubkey);
    // 成立した瞬間として流れるので、張ったままの購読を張り直す（pool.ts の liveReq）
    expect(socket.reqs()).toHaveLength(reqs + 1);
  });
});
