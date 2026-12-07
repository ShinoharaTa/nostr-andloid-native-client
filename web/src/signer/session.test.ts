import { decode, nsecEncode } from "nostr-tools/nip19";
import { generateSecretKey, getPublicKey, verifyEvent } from "nostr-tools/pure";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { FakeBunker } from "../test/fakeBunker";
import { installFakeNostr, installTestVault, OTHER_PUBKEY, PUBKEY, resetSession } from "../test/fakeNostr";
import { useToast } from "../ui/toast";
import { resetNip46ForTest, setNip46PoolForTest } from "./nip46";
import { getNip46Store, NIP46_ROW_ID } from "./nip46Store";
import { createNwcStore, getNwcStore, NWC_ROW_ID, setNwcStoreForTest } from "./nwcStore";
import { createPasskeyVault, getPasskeyVault, PASSKEY_ROW_ID, setPasskeyVaultForTest } from "./passkeyVault";
import {
  currentSigner,
  LoginError,
  onSignerChange,
  SESSION_FLAG_KEY,
  SESSION_KEY,
  signerKey,
  useSession,
} from "./session";
import { createKeyVault, type KeyVaultDb, VAULT_ROW_ID } from "./webKeyVault";

afterEach(() => {
  vi.useRealTimers();
  resetSession();
  useToast.setState({ queue: [] });
  delete (navigator as { storage?: unknown }).storage;
});

function saveSession(pubkey: string, method = "nip07") {
  localStorage.setItem(SESSION_KEY, JSON.stringify({ method, pubkey }));
  localStorage.setItem(SESSION_FLAG_KEY, "1");
}

function hex(bytes: Uint8Array): string {
  return Array.from(bytes, (b) => b.toString(16).padStart(2, "0")).join("");
}

function localStorageValues(): string[] {
  return Array.from(
    { length: localStorage.length },
    (_, i) => localStorage.getItem(localStorage.key(i) ?? "") ?? "",
  );
}

function stubPersist() {
  const storage = { persisted: vi.fn(async () => false), persist: vi.fn(async () => true) };
  Object.defineProperty(navigator, "storage", { configurable: true, value: storage });
  return storage;
}

describe("login", () => {
  it("拡張の公開鍵で in になり、localStorage の 2 キーを書く", async () => {
    installFakeNostr();
    await useSession.getState().login();

    expect(useSession.getState()).toMatchObject({ status: "in", method: "nip07", pubkey: PUBKEY });
    expect(JSON.parse(localStorage.getItem(SESSION_KEY) ?? "null")).toEqual({
      method: "nip07",
      pubkey: PUBKEY,
    });
    expect(localStorage.getItem(SESSION_FLAG_KEY)).toBe("1");
  });

  it("拡張が拒否したら LoginError(rejected) を投げ、何も保存しない", async () => {
    installFakeNostr({ reject: true });
    await expect(useSession.getState().login()).rejects.toMatchObject({ reason: "rejected" });
    expect(useSession.getState().status).toBe("loading");
    expect(localStorage.length).toBe(0);
  });

  it("拡張が現れなければ待ち時間切れで LoginError(missing) を投げる", async () => {
    vi.useFakeTimers();
    const result = useSession
      .getState()
      .login()
      .catch((e: unknown) => e);
    await vi.advanceTimersByTimeAsync(1500);
    const error = await result;

    expect(error).toBeInstanceOf(LoginError);
    expect(error).toMatchObject({ reason: "missing" });
  });
});

describe("loginWithNsec", () => {
  it("取り込んだ鍵で local の in になり、localStorage には公開鍵だけを書く", async () => {
    const db = await installTestVault();
    const storage = stubPersist();
    const sk = generateSecretKey();
    const nsec = nsecEncode(sk);
    const pubkey = getPublicKey(sk);

    await useSession.getState().loginWithNsec(nsec);

    expect(useSession.getState()).toMatchObject({ status: "in", method: "local", pubkey });
    expect(localStorage.getItem(SESSION_KEY)).toBe(JSON.stringify({ method: "local", pubkey }));
    expect(localStorage.getItem(SESSION_FLAG_KEY)).toBe("1");
    for (const value of localStorageValues()) {
      expect(value).not.toContain(nsec);
      expect(value).not.toContain(hex(sk));
    }
    expect(await db.vault.count()).toBe(1);
    await vi.waitFor(() => expect(storage.persist).toHaveBeenCalledTimes(1));
  });

  it("nsec1 で始まらなければ invalid-format、読めない nsec は invalid-key。何も保存しない", async () => {
    const db = await installTestVault();
    const nsec = nsecEncode(generateSecretKey());
    const broken = nsec.slice(0, -1) + (nsec.at(-1) === "q" ? "p" : "q");

    await expect(useSession.getState().loginWithNsec("abc")).rejects.toMatchObject({
      name: "LoginError",
      reason: "invalid-format",
    });
    await expect(useSession.getState().loginWithNsec(broken)).rejects.toMatchObject({
      reason: "invalid-key",
    });
    expect(localStorage.length).toBe(0);
    expect(await db.vault.count()).toBe(0);
  });

  it("保管先が使えなければ unavailable で、何も保存しない", async () => {
    const error = await useSession
      .getState()
      .loginWithNsec(nsecEncode(generateSecretKey()))
      .catch((e: unknown) => e);

    expect(error).toBeInstanceOf(LoginError);
    expect(error).toMatchObject({ reason: "unavailable" });
    expect(localStorage.length).toBe(0);
    expect(useSession.getState().status).toBe("loading");
  });
});

describe("新規生成", () => {
  it("generateNewKey は保管した鍵の nsec を返すだけでログインせず、loginWithNewKey で local の in", async () => {
    const db = await installTestVault();
    useSession.setState({ status: "out" });

    const { pubkey, nsec } = await useSession.getState().generateNewKey();
    const decoded = decode(nsec);
    expect(decoded.type).toBe("nsec");
    expect(getPublicKey(decoded.data as Uint8Array)).toBe(pubkey);
    expect(useSession.getState().status).toBe("out");
    expect(localStorage.length).toBe(0);
    expect(await db.vault.count()).toBe(1);

    await useSession.getState().loginWithNewKey(pubkey);
    expect(useSession.getState()).toMatchObject({ status: "in", method: "local", pubkey });
    expect(localStorage.getItem(SESSION_KEY)).toBe(JSON.stringify({ method: "local", pubkey }));
    for (const value of localStorageValues()) expect(value).not.toContain(nsec);
    expect(await db.vault.count()).toBe(1);
  });

  it("保管した鍵と違う公開鍵では loginWithNewKey は unavailable", async () => {
    await installTestVault();
    useSession.setState({ status: "out" });
    await useSession.getState().generateNewKey();

    await expect(useSession.getState().loginWithNewKey(OTHER_PUBKEY)).rejects.toMatchObject({
      reason: "unavailable",
    });
    expect(useSession.getState().status).toBe("out");
    expect(localStorage.length).toBe(0);
  });

  it("保管先が使えなければ generateNewKey は unavailable", async () => {
    await expect(useSession.getState().generateNewKey()).rejects.toMatchObject({ reason: "unavailable" });
  });
});

describe("restore", () => {
  it("local の保存と保管庫の鍵が一致すれば in", async () => {
    await installTestVault();
    await useSession.getState().loginWithNsec(nsecEncode(generateSecretKey()));
    const { pubkey } = useSession.getState();
    useSession.setState({ status: "loading", method: null, pubkey: null });

    await useSession.getState().restore();

    expect(useSession.getState()).toMatchObject({ status: "in", method: "local", pubkey });
  });

  it("local の保存があっても保管庫に鍵が無ければ out にして保存を消す", async () => {
    await installTestVault();
    saveSession(PUBKEY, "local");

    await useSession.getState().restore();

    expect(useSession.getState().status).toBe("out");
    expect(localStorage.length).toBe(0);
  });

  it("local の保存と保管庫の鍵が違えば out にして、保存と鍵を消す", async () => {
    const db = await installTestVault();
    await useSession.getState().loginWithNsec(nsecEncode(generateSecretKey()));
    saveSession(PUBKEY, "local");

    await useSession.getState().restore();

    expect(useSession.getState().status).toBe("out");
    expect(localStorage.length).toBe(0);
    await vi.waitFor(async () => expect(await db.vault.count()).toBe(0));
  });

  it("pubkey が hex でない保存は捨てて out", async () => {
    await installTestVault();
    localStorage.setItem(SESSION_KEY, JSON.stringify({ method: "local", pubkey: "xyz" }));

    await useSession.getState().restore();

    expect(useSession.getState().status).toBe("out");
    expect(localStorage.getItem(SESSION_KEY)).toBeNull();
  });

  it("保存した pubkey と拡張の公開鍵が一致すれば in", async () => {
    saveSession(PUBKEY);
    installFakeNostr();
    await useSession.getState().restore();

    expect(useSession.getState()).toMatchObject({ status: "in", method: "nip07", pubkey: PUBKEY });
    expect(localStorage.getItem(SESSION_FLAG_KEY)).toBe("1");
  });

  it("pubkey が一致しなければ out にして保存を消す", async () => {
    saveSession(PUBKEY);
    installFakeNostr({ pubkey: OTHER_PUBKEY });
    await useSession.getState().restore();

    expect(useSession.getState()).toMatchObject({ status: "out", method: null, pubkey: null });
    expect(localStorage.getItem(SESSION_KEY)).toBeNull();
    expect(localStorage.getItem(SESSION_FLAG_KEY)).toBeNull();
  });

  it("拡張が無ければ待ち時間切れで out にして保存を消す", async () => {
    vi.useFakeTimers();
    saveSession(PUBKEY);
    const done = useSession.getState().restore();
    await vi.advanceTimersByTimeAsync(1500);
    await done;

    expect(useSession.getState().status).toBe("out");
    expect(localStorage.length).toBe(0);
  });

  it("保存が無ければ拡張を呼ばずに out", async () => {
    const { getPublicKey } = installFakeNostr();
    await useSession.getState().restore();

    expect(useSession.getState().status).toBe("out");
    expect(getPublicKey).not.toHaveBeenCalled();
  });
});

describe("logout", () => {
  it("両キーを消して out", async () => {
    installFakeNostr();
    await useSession.getState().login();
    useSession.getState().logout();

    expect(useSession.getState()).toMatchObject({ status: "out", method: null, pubkey: null });
    expect(localStorage.length).toBe(0);
  });

  it("[#537] ログアウトで NWC の接続情報も消す（Web は共用 PC を想定）", async () => {
    const db = await installTestVault();
    setNwcStoreForTest(createNwcStore({ database: async () => db }));
    await getNwcStore().save(
      `nostr+walletconnect://${"a".repeat(64)}?relay=wss://r&secret=${"b".repeat(64)}`,
    );
    try {
      installFakeNostr();
      await useSession.getState().login();
      useSession.getState().logout();

      await vi.waitFor(async () => expect(await db.vault.get(NWC_ROW_ID)).toBeUndefined());
    } finally {
      setNwcStoreForTest(createNwcStore({ database: async () => null }));
    }
  });

  it("local のログアウトで保管庫の鍵も消す", async () => {
    const db = await installTestVault();
    await useSession.getState().loginWithNsec(nsecEncode(generateSecretKey()));
    useSession.getState().logout();

    expect(useSession.getState().status).toBe("out");
    expect(localStorage.length).toBe(0);
    await vi.waitFor(async () => expect(await db.vault.count()).toBe(0));
  });

  it("NIP-07 でのログインは前のローカル鍵の残りを消す", async () => {
    const db = await installTestVault();
    await useSession.getState().loginWithNsec(nsecEncode(generateSecretKey()));
    installFakeNostr();
    await useSession.getState().login();

    expect(useSession.getState()).toMatchObject({ status: "in", method: "nip07", pubkey: PUBKEY });
    await vi.waitFor(async () => expect(await db.vault.get(VAULT_ROW_ID)).toBeUndefined());
  });
});

describe("currentSigner", () => {
  it("未ログインなら null、NIP-07 でログイン中なら署名できる Signer", async () => {
    expect(currentSigner()).toBeNull();

    installFakeNostr();
    useSession.setState({ status: "in", method: "nip07", pubkey: PUBKEY });
    const signer = currentSigner();

    expect(signer).not.toBeNull();
    expect(signer?.caps.has("sign")).toBe(true);
    await expect(signer?.publicKey()).resolves.toBe(PUBKEY);
  });

  it("local でログイン中なら保管庫の鍵で署名する Signer", async () => {
    await installTestVault();
    await useSession.getState().loginWithNsec(nsecEncode(generateSecretKey()));
    const signer = currentSigner();

    expect([...(signer?.caps ?? [])].sort()).toEqual(["nip04", "nip44", "sign"]);
    const signed = await signer?.signEvent({ kind: 1, content: "x", tags: [], created_at: 1 });
    expect(signed && verifyEvent(signed)).toBe(true);
    expect(signed?.pubkey).toBe(useSession.getState().pubkey);
  });
});

describe("NIP-46", () => {
  let bunker: FakeBunker;

  beforeEach(() => {
    bunker = new FakeBunker();
    setNip46PoolForTest(bunker);
  });

  async function clientKeyHex(): Promise<string> {
    const saved = await getNip46Store().load();
    if (!saved) throw new Error("no nip46 row");
    return hex(saved.clientKey);
  }

  it("loginWithBunker で nip46 の in。localStorage には method と公開鍵だけで、クライアント鍵・secret は無い", async () => {
    await installTestVault();
    const storage = stubPersist();

    await useSession.getState().loginWithBunker(bunker.uri({ secret: "top-secret" }));

    expect(useSession.getState()).toMatchObject({ status: "in", method: "nip46", pubkey: bunker.user });
    expect(localStorage.getItem(SESSION_KEY)).toBe(JSON.stringify({ method: "nip46", pubkey: bunker.user }));
    const clientKey = await clientKeyHex();
    for (const value of localStorageValues()) {
      expect(value).not.toContain(clientKey);
      expect(value).not.toContain("top-secret");
    }
    await vi.waitFor(() => expect(storage.persist).toHaveBeenCalledTimes(1));
  });

  it("Nip46Error の理由は同じ名前の LoginError にする", async () => {
    await installTestVault();
    await expect(useSession.getState().loginWithBunker("nsec1abc")).rejects.toMatchObject({
      name: "LoginError",
      reason: "invalid-uri",
    });
    bunker.replies.set("connect", { error: "denied" });
    await expect(useSession.getState().loginWithBunker(bunker.uri())).rejects.toMatchObject({
      reason: "rejected",
    });
    expect(localStorage.length).toBe(0);
    expect(useSession.getState().status).toBe("loading");
  });

  it("保管庫に接続情報があれば restore で in（署名側へは何も送らない）", async () => {
    await installTestVault();
    await useSession.getState().loginWithBunker(bunker.uri());
    const sent = bunker.requests.length;
    resetNip46ForTest();
    useSession.setState({ status: "loading", method: null, pubkey: null });

    await useSession.getState().restore();

    expect(useSession.getState()).toMatchObject({ status: "in", method: "nip46", pubkey: bunker.user });
    expect(bunker.requests).toHaveLength(sent);
    expect(currentSigner()).not.toBeNull();
  });

  it("保管庫に接続情報が無ければ restore で out にして nostrism.session を消す", async () => {
    await installTestVault();
    saveSession(PUBKEY, "nip46");

    await useSession.getState().restore();

    expect(useSession.getState().status).toBe("out");
    expect(localStorage.getItem(SESSION_KEY)).toBeNull();
    expect(localStorage.length).toBe(0);
  });

  it("currentSigner は NIP-46 の署名者を返す", async () => {
    await installTestVault();
    await useSession.getState().loginWithBunker(bunker.uri());

    const signed = await currentSigner()?.signEvent({ kind: 1, content: "x", tags: [], created_at: 1 });

    expect(bunker.methods().at(-1)).toBe("sign_event");
    expect(signed?.pubkey).toBe(bunker.user);
    expect(signed && verifyEvent(signed)).toBe(true);
  });

  it("nsec でログインし直すと NIP-46 の接続を切る（logout を送り、nip46 行を消す）", async () => {
    const db = await installTestVault();
    await useSession.getState().loginWithBunker(bunker.uri());

    await useSession.getState().loginWithNsec(nsecEncode(generateSecretKey()));

    expect(useSession.getState().method).toBe("local");
    await vi.waitFor(() => expect(bunker.methods()).toContain("logout"));
    await vi.waitFor(async () => expect(await db.vault.get(NIP46_ROW_ID)).toBeUndefined());
    expect(await db.vault.get(VAULT_ROW_ID)).toBeDefined();
    await vi.waitFor(() => expect(bunker.openSubscriptions).toBe(0));
  });

  it("NIP-07 でログインし直しても NIP-46 の接続を切る", async () => {
    const db = await installTestVault();
    await useSession.getState().loginWithBunker(bunker.uri());
    installFakeNostr();

    await useSession.getState().login();

    await vi.waitFor(() => expect(bunker.methods()).toContain("logout"));
    await vi.waitFor(async () => expect(await db.vault.get(NIP46_ROW_ID)).toBeUndefined());
  });

  it("logout で nip46 行が消え、署名側が無応答でも 3 秒で接続を閉じる", async () => {
    const db = await installTestVault();
    await useSession.getState().loginWithBunker(bunker.uri());
    bunker.replies.set("logout", "silent");
    vi.useFakeTimers();

    useSession.getState().logout();

    expect(useSession.getState().status).toBe("out");
    expect(localStorage.length).toBe(0);
    expect(currentSigner()).toBeNull();
    await vi.advanceTimersByTimeAsync(2_999);
    expect(bunker.openSubscriptions).toBe(1);
    await vi.advanceTimersByTimeAsync(1);
    expect(bunker.openSubscriptions).toBe(0);
    expect(bunker.methods()).toContain("logout");
    vi.useRealTimers();
    await vi.waitFor(async () => expect(await db.vault.get(NIP46_ROW_ID)).toBeUndefined());
  });

  it("startNostrConnectLogin の承認で nip46 の in。localStorage には method と公開鍵だけで、クライアント鍵・secret は無い", async () => {
    await installTestVault();
    const storage = stubPersist();
    const { uri, done } = useSession.getState().startNostrConnectLogin();
    const secret = new URLSearchParams(uri.split("?")[1]).get("secret") ?? "";
    await vi.waitFor(() => expect(bunker.openSubscriptions).toBe(1));
    expect(useSession.getState().status).toBe("loading");

    bunker.acceptNostrConnect(uri);
    await done;

    expect(useSession.getState()).toMatchObject({ status: "in", method: "nip46", pubkey: bunker.user });
    expect(localStorage.getItem(SESSION_KEY)).toBe(JSON.stringify({ method: "nip46", pubkey: bunker.user }));
    const clientKey = await clientKeyHex();
    for (const value of localStorageValues()) {
      expect(value).not.toContain(clientKey);
      expect(value).not.toContain(secret);
    }
    await vi.waitFor(() => expect(storage.persist).toHaveBeenCalledTimes(1));
    expect(currentSigner()).not.toBeNull();
  });

  it("startNostrConnectLogin の cancel は LoginError(cancelled)。ログインしない", async () => {
    await installTestVault();
    const { done, cancel } = useSession.getState().startNostrConnectLogin();
    const result = done.catch((e: unknown) => e);

    cancel();

    expect(await result).toMatchObject({ name: "LoginError", reason: "cancelled" });
    expect(localStorage.length).toBe(0);
    expect(useSession.getState().status).toBe("loading");
    expect(bunker.openSubscriptions).toBe(0);
  });
});

describe("パスキー保護(#543)", () => {
  /** navigator.credentials の最小限のフェイク。create/get とも同じ credentialId・PRF を返す(同じパスキー) */
  function fakePasskeyCredentials() {
    const prf: Uint8Array<ArrayBuffer> = crypto.getRandomValues(new Uint8Array(32));
    const rawId: Uint8Array<ArrayBuffer> = new Uint8Array([1, 2, 3, 4]);
    return {
      async create() {
        return { rawId: rawId.buffer, getClientExtensionResults: () => ({}) };
      },
      async get() {
        return {
          rawId: rawId.buffer,
          getClientExtensionResults: () => ({ prf: { results: { first: prf.buffer } } }),
        };
      },
    };
  }

  /**
   * ローカル鍵を登録してから、起動し直した想定の未解錠インスタンスに差し替える
   * （enroll 直後は解錠済みになるので、そのままでは「起動時は未解錠」を検証できない）
   */
  async function enrollPasskeyAndRestart(db: KeyVaultDb, sk: Uint8Array): Promise<string> {
    const creds = fakePasskeyCredentials();
    const localVault = createKeyVault({ database: async () => db });
    await localVault.importPrivateKey(sk);
    const enrollVault = createPasskeyVault({
      database: async () => db,
      localVault: () => localVault,
      credentials: () => creds,
      rpId: () => "test.example",
    });
    const pubkey = await enrollVault.enroll();
    if (!pubkey) throw new Error("enroll failed in test setup");
    setPasskeyVaultForTest(
      createPasskeyVault({ database: async () => db, credentials: () => creds, rpId: () => "test.example" }),
    );
    return pubkey;
  }

  it("restore: passkey 行があれば未解錠のまま in になる（local 行は無くてよい）", async () => {
    const db = await installTestVault();
    const sk = generateSecretKey();
    const pubkey = await enrollPasskeyAndRestart(db, sk);
    saveSession(pubkey, "local");
    useSession.setState({ status: "loading", method: null, pubkey: null });

    await useSession.getState().restore();

    expect(useSession.getState()).toMatchObject({ status: "in", method: "local", pubkey });
    expect(getPasskeyVault().isProtected()).toBe(true);
    expect(getPasskeyVault().isUnlocked()).toBe(false);
  });

  it("[条件C] 未解錠だと currentSigner は null で、パスキーで解錠してくださいのトーストを出す", async () => {
    const db = await installTestVault();
    const sk = generateSecretKey();
    const pubkey = await enrollPasskeyAndRestart(db, sk);
    // restore() を経由する（isProtected の判定は storedPubkey の読み直しで決まる。起動シーケンスと同じ）
    saveSession(pubkey, "local");
    await useSession.getState().restore();

    const signer = currentSigner();

    expect(signer).toBeNull();
    expect(useToast.getState().queue).toContain("パスキーで解錠してください");
  });

  it("[#1118] 未解錠の間、裏の処理からの案内は 1 度だけ。利用者の操作でも同じトーストを積み続けない", async () => {
    const db = await installTestVault();
    const pubkey = await enrollPasskeyAndRestart(db, generateSecretKey());
    saveSession(pubkey, "local");
    await useSession.getState().restore();

    // 裏で呼ぶ処理（DM の開始・ミュートリストの読み込み・リレーごとの AUTH への応答）は、何度呼んでも 1 度だけ
    expect(currentSigner({ background: true })).toBeNull();
    expect(currentSigner({ background: true })).toBeNull();
    expect(useToast.getState().queue).toEqual(["パスキーで解錠してください"]);
    useToast.setState({ queue: [] });
    expect(currentSigner({ background: true })).toBeNull();
    expect(useToast.getState().queue).toEqual([]);

    // 利用者の操作では出すが、待ち行列に同じものがある間は積まない
    expect(currentSigner()).toBeNull();
    expect(currentSigner()).toBeNull();
    expect(currentSigner()).toBeNull();
    expect(useToast.getState().queue).toEqual(["パスキーで解錠してください"]);

    // 表示し終えた後の操作ではもう一度出す
    useToast.setState({ queue: [] });
    expect(currentSigner()).toBeNull();
    expect(useToast.getState().queue).toEqual(["パスキーで解錠してください"]);
    useToast.setState({ queue: [] });

    // 解錠してから起動し直した（また未解錠になった）ら、裏の処理からの案内をもう一度出す
    await getPasskeyVault().unlock();
    expect(currentSigner({ background: true })).not.toBeNull();
    setPasskeyVaultForTest(createPasskeyVault({ database: async () => db }));
    await getPasskeyVault().storedPubkey();
    expect(currentSigner({ background: true })).toBeNull();
    expect(useToast.getState().queue).toEqual(["パスキーで解錠してください"]);
  });

  it("[#1118] 解錠・保護の解除・登録で onSignerChange が呼ばれ、その時点で新しい署名者を返す", async () => {
    const db = await installTestVault();
    const pubkey = await enrollPasskeyAndRestart(db, generateSecretKey());
    saveSession(pubkey, "local");
    await useSession.getState().restore();
    expect(signerKey()).toBe(`local:${pubkey}:locked`);

    /** 知らせを受けた時点の signerKey() と、署名者があったか */
    const seen: [string, boolean][] = [];
    const stop = onSignerChange(() => seen.push([signerKey(), currentSigner({ background: true }) !== null]));

    expect(await getPasskeyVault().unlock()).toBe(pubkey);
    expect(seen).toEqual([[`local:${pubkey}:unlocked`, true]]);

    // 保護の解除: 同じアカウントのまま鍵の置き場が local 行へ戻る（控えていた署名者は使えなくなる）
    expect(await getPasskeyVault().unprotect()).toBe(true);
    expect(seen.at(-1)).toEqual([`local:${pubkey}:none`, true]);

    // ログアウト
    useSession.getState().logout();
    expect(seen.at(-1)).toEqual(["", false]);
    const count = seen.length;

    // 購読をやめた後は呼ばれない
    stop();
    useSession.setState({ status: "in", method: "nip46", pubkey });
    expect(seen).toHaveLength(count);
  });

  it("[#1118] signerKey はログイン方式とアカウントで決まり、未ログインは空", () => {
    expect(signerKey()).toBe("");
    useSession.setState({ status: "in", method: "nip07", pubkey: PUBKEY });
    expect(signerKey()).toBe(`nip07:${PUBKEY}`);
    useSession.setState({ status: "in", method: "local", pubkey: PUBKEY });
    expect(signerKey()).toBe(`local:${PUBKEY}:none`);
    useSession.setState({ status: "out", method: null, pubkey: null });
    expect(signerKey()).toBe("");
  });

  it("[条件D] 解錠すればローカル鍵と同じ Signer で署名できる", async () => {
    const db = await installTestVault();
    const sk = generateSecretKey();
    const pubkey = await enrollPasskeyAndRestart(db, sk);
    saveSession(pubkey, "local");
    await useSession.getState().restore();
    expect(await getPasskeyVault().unlock()).toBe(pubkey);

    const signer = currentSigner();
    expect(signer).not.toBeNull();
    expect([...(signer?.caps ?? [])].sort()).toEqual(["nip04", "nip44", "sign"]);
    const signed = await signer?.signEvent({ kind: 1, content: "x", tags: [], created_at: 1 });
    expect(signed && verifyEvent(signed)).toBe(true);
    expect(signed?.pubkey).toBe(pubkey);
  });

  it("保護の解除で local 行に戻り、通常のローカル鍵として署名できる", async () => {
    const db = await installTestVault();
    const sk = generateSecretKey();
    const pubkey = await enrollPasskeyAndRestart(db, sk);
    useSession.setState({ status: "in", method: "local", pubkey });
    await getPasskeyVault().unlock();

    expect(await getPasskeyVault().unprotect()).toBe(true);

    expect(await db.vault.get(PASSKEY_ROW_ID)).toBeUndefined();
    expect(await db.vault.get(VAULT_ROW_ID)).toBeDefined();
    const signer = currentSigner();
    expect(signer).not.toBeNull();
    const signed = await signer?.signEvent({ kind: 1, content: "x", tags: [], created_at: 1 });
    expect(signed && verifyEvent(signed)).toBe(true);
    expect(signed?.pubkey).toBe(pubkey);
  });

  it("logout で passkey 行も消え、isProtected が false に戻る", async () => {
    const db = await installTestVault();
    const sk = generateSecretKey();
    const pubkey = await enrollPasskeyAndRestart(db, sk);
    useSession.setState({ status: "in", method: "local", pubkey });

    useSession.getState().logout();

    expect(useSession.getState().status).toBe("out");
    await vi.waitFor(async () => expect(await db.vault.get(PASSKEY_ROW_ID)).toBeUndefined());
    expect(getPasskeyVault().isProtected()).toBe(false);
  });

  it("別の nsec でログインし直すと、残っていた passkey 行を消す", async () => {
    const db = await installTestVault();
    await enrollPasskeyAndRestart(db, generateSecretKey());

    await useSession.getState().loginWithNsec(nsecEncode(generateSecretKey()));

    await vi.waitFor(async () => expect(await db.vault.get(PASSKEY_ROW_ID)).toBeUndefined());
  });

  it("NIP-07 でログインし直すと、残っていた passkey 行を消す", async () => {
    const db = await installTestVault();
    await enrollPasskeyAndRestart(db, generateSecretKey());
    installFakeNostr();

    await useSession.getState().login();

    await vi.waitFor(async () => expect(await db.vault.get(PASSKEY_ROW_ID)).toBeUndefined());
  });
});
