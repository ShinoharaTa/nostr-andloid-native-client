import * as nip44 from "nostr-tools/nip44";
import { finalizeEvent, generateSecretKey, getPublicKey, type NostrEvent } from "nostr-tools/pure";
import { EMPTY, throwError } from "rxjs";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { INDEXER_RELAYS } from "../../lib/columnRequest";
import { nicknameOf, resetNicknames, useNicknames } from "../../lib/nicknames";
import { displayName, originalName } from "../../nostr/loaders";
import { requestOnce, subscribe } from "../../nostr/pool";
import { type EventDraft, publishEvent } from "../../nostr/publish";
import type { Signer } from "../../nostr/signer";
import { addVerified } from "../../nostr/store";
import { usePasskeyLock } from "../../signer/passkeyVault";
import { currentSigner, useSession } from "../../signer/session";
import { createCipherSigner } from "../../test/cipherSigner";
import { allAnswered } from "../../test/requestOnce";
import {
  NicknameError,
  nicknamesCacheKey,
  OWN_NICKNAMES_REFETCH_MS,
  setNickname,
  startNicknames,
} from "./nicknameSync";

// リレーには繋がない（取り直し・購読はテストごとに差し替える）
vi.mock("../../nostr/pool", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../nostr/pool")>()),
  readRelays: () => ["wss://relay.example"],
  writeRelays: () => ["wss://relay.example"],
  requestOnce: vi.fn(),
  subscribe: vi.fn(),
}));

// 署名・送信はしない（送信キューの入口だけ差し替える）
vi.mock("../../nostr/publish", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../nostr/publish")>()),
  publishEvent: vi.fn(async () => ({})),
}));

// 署名者はテストごとに決める
vi.mock("../../signer/session", async (importOriginal) => ({
  ...(await importOriginal<typeof import("../../signer/session")>()),
  currentSigner: vi.fn(),
}));

const FRIEND = getPublicKey(generateSecretKey());
const OTHER = getPublicKey(generateSecretKey());

let signer: Signer;
let me: string;
let key: Uint8Array;
let stop: (() => void) | null = null;

beforeEach(() => {
  ({ signer, pubkey: me, secretKey: key } = createCipherSigner());
  vi.mocked(currentSigner).mockReturnValue(signer);
  vi.mocked(requestOnce).mockReset().mockImplementation(allAnswered);
  vi.mocked(subscribe).mockReset().mockReturnValue(EMPTY);
  vi.mocked(publishEvent).mockClear();
  useSession.setState({ status: "in", method: "local", pubkey: me });
});

afterEach(() => {
  stop?.();
  stop = null;
  resetNicknames();
  localStorage.clear();
  useSession.setState({ status: "loading", method: null, pubkey: null });
  usePasskeyLock.setState({ state: "none" });
});

function published(): EventDraft {
  return vi.mocked(publishEvent).mock.calls.at(-1)?.[0] as EventDraft;
}

/** 自分宛てに NIP-44 で暗号化した版（別の端末が発行したもの）をストアへ入れる */
function addRemote(tags: string[][], createdAt: number, secretKey = key): NostrEvent {
  const pubkey = getPublicKey(secretKey);
  const content = nip44.encrypt(JSON.stringify(tags), nip44.getConversationKey(secretKey, pubkey));
  const event = finalizeEvent(
    { kind: 30078, created_at: createdAt, tags: [["d", "app.nostrdeck:nicknames"]], content },
    secretKey,
  );
  addVerified(event);
  return event;
}

function decrypt(content: string): unknown {
  return JSON.parse(nip44.decrypt(content, nip44.getConversationKey(key, me)));
}

it("付けると、直前に取り直してから、自分宛てに暗号化した kind:30078 を発行する。名前にはすぐ反映する", async () => {
  await expect(setNickname(me, FRIEND, "  こじら\nさん ")).resolves.toBe("done");

  expect(vi.mocked(requestOnce)).toHaveBeenCalledWith(
    ["wss://relay.example", ...INDEXER_RELAYS],
    [{ kinds: [30078], authors: [me], "#d": ["app.nostrdeck:nicknames"], limit: 1 }],
    OWN_NICKNAMES_REFETCH_MS,
    expect.any(Function),
  );
  const draft = published();
  expect(draft.kind).toBe(30078);
  expect(draft.tags).toEqual([["d", "app.nostrdeck:nicknames"]]);
  // 暗号文で、名前も相手の公開鍵も読めない。復号すると NIP-02 の p タグと同じ並び（ネイティブと同じ形）
  expect(draft.content).not.toContain("こじら");
  expect(JSON.stringify(draft)).not.toContain(FRIEND);
  expect(decrypt(draft.content)).toEqual([["p", FRIEND, "", "こじら さん"]]);

  // 名前を出すところ: ニックネームが名前、元の名前は添える用
  expect(nicknameOf(FRIEND)).toBe("こじら さん");
  expect(displayName({ name: "kojira" }, FRIEND)).toBe("こじら さん");
  expect(originalName({ name: "kojira" }, FRIEND)).toBe("kojira");
  expect(originalName(undefined, FRIEND)).toBeNull();
  expect(displayName({ name: "someone" }, OTHER)).toBe("someone");
  expect(originalName({ name: "someone" }, OTHER)).toBeNull();
  // 復号した内容を端末に控える（次の起動で復号を頼まない）
  expect(JSON.parse(localStorage.getItem(nicknamesCacheKey(me)) ?? "{}")).toMatchObject({
    tags: [["p", FRIEND, "", "こじら さん"]],
  });
});

it("別の端末の版に足す: 知らないタグとほかの人の分を残す。同じ秒でも後の時刻で発行する", async () => {
  const remote = addRemote(
    [
      ["p", OTHER, "", "ほかの人"],
      ["x", "知らないタグ"],
    ],
    4_000_000_000,
  );

  await expect(setNickname(me, FRIEND, "こじら")).resolves.toBe("done");
  expect(decrypt(published().content)).toEqual([
    ["p", OTHER, "", "ほかの人"],
    ["x", "知らないタグ"],
    ["p", FRIEND, "", "こじら"],
  ]);
  expect(published().created_at).toBe(remote.created_at + 1);

  // 消す: その人の分だけ無くなる。変わらなければ発行しない
  await expect(setNickname(me, FRIEND, null)).resolves.toBe("done");
  expect(decrypt(published().content)).toEqual([
    ["p", OTHER, "", "ほかの人"],
    ["x", "知らないタグ"],
  ]);
  expect(published().created_at).toBe(remote.created_at + 2);
  vi.mocked(publishEvent).mockClear();
  await expect(setNickname(me, FRIEND, "  ")).resolves.toBe("noop");
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("どのリレーからも応答が無ければ保存しない（別の端末の変更を消さない）", async () => {
  vi.mocked(requestOnce).mockReturnValue(throwError(() => new Error("timeout")));
  const error = await setNickname(me, FRIEND, "こじら").catch((e: unknown) => e);
  expect(error).toBeInstanceOf(NicknameError);
  expect(error).toMatchObject({ reason: "unreachable" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
  expect(nicknameOf(FRIEND)).toBeUndefined();
});

it("暗号化できない署名者（NIP-44 なし）では保存しない（平文では出さない）", async () => {
  vi.mocked(currentSigner).mockReturnValue(createCipherSigner({ nip44: false }).signer);
  const error = await setNickname(me, FRIEND, "こじら").catch((e: unknown) => e);
  expect(error).toMatchObject({ reason: "no-cipher" });
  expect(vi.mocked(requestOnce)).not.toHaveBeenCalled();
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("復号できない版があるときは上書きしない（locked）", async () => {
  // 自分の名義だが、別の鍵宛ての暗号文（復号できない）
  const stranger = generateSecretKey();
  const content = nip44.encrypt("[]", nip44.getConversationKey(stranger, getPublicKey(stranger)));
  addVerified(
    finalizeEvent(
      { kind: 30078, created_at: 4_000_000_100, tags: [["d", "app.nostrdeck:nicknames"]], content },
      key,
    ),
  );
  const error = await setNickname(me, FRIEND, "こじら").catch((e: unknown) => e);
  expect(error).toMatchObject({ reason: "locked" });
  expect(vi.mocked(publishEvent)).not.toHaveBeenCalled();
});

it("起動時: 控えから戻し、リレーから届いた新しい版を復号して反映する。アカウントが変われば空に戻す", async () => {
  localStorage.setItem(
    nicknamesCacheKey(me),
    JSON.stringify({ tags: [["p", FRIEND, "", "控えの名前"]], at: 100 }),
  );
  stop = startNicknames();
  expect(nicknameOf(FRIEND)).toBe("控えの名前");
  expect(vi.mocked(subscribe)).toHaveBeenCalledWith({
    kinds: [30078],
    authors: [me],
    "#d": ["app.nostrdeck:nicknames"],
    limit: 1,
  });

  // 別の端末が変えた版が届く
  addRemote([["p", FRIEND, "", "新しい名前"]], 4_000_000_200);
  await vi.waitFor(() => expect(nicknameOf(FRIEND)).toBe("新しい名前"));
  expect(useNicknames.getState().at).toBe(4_000_000_200);

  // 別のアカウントに変わると、前のアカウントのニックネームは出さない
  const next = createCipherSigner();
  vi.mocked(currentSigner).mockReturnValue(next.signer);
  useSession.setState({ status: "in", method: "local", pubkey: next.pubkey });
  expect(nicknameOf(FRIEND)).toBeUndefined();
});

it("端末の控え: 切り替え・ログアウトで前のアカウントの分を消し、ログインでほかの消し残しを消す（復元の失敗では消さない）", () => {
  const B = getPublicKey(generateSecretKey());
  const C = getPublicKey(generateSecretKey());
  const cache = (tags: string[][]) => JSON.stringify({ tags, at: 100 });
  localStorage.setItem(nicknamesCacheKey(me), cache([["p", FRIEND, "", "自分の控え"]]));
  localStorage.setItem(nicknamesCacheKey(C), cache([["p", FRIEND, "", "消し残し"]]));

  // 起動直後（復元中）は何も消さない。復元に失敗して未ログインになっても消さない
  useSession.setState({ status: "loading", method: null, pubkey: null });
  stop = startNicknames();
  useSession.setState({ status: "out", method: null, pubkey: null });
  expect(localStorage.getItem(nicknamesCacheKey(me))).not.toBeNull();
  expect(localStorage.getItem(nicknamesCacheKey(C))).not.toBeNull();

  // 同じアカウントでログイン: 自分の分は残り、ほかのアカウントの消し残しは消える
  useSession.setState({ status: "in", method: "local", pubkey: me });
  expect(nicknameOf(FRIEND)).toBe("自分の控え");
  expect(localStorage.getItem(nicknamesCacheKey(me))).not.toBeNull();
  expect(localStorage.getItem(nicknamesCacheKey(C))).toBeNull();

  // 切り替え: 前のアカウントの分は消える
  useSession.setState({ status: "in", method: "local", pubkey: B });
  expect(localStorage.getItem(nicknamesCacheKey(me))).toBeNull();
  localStorage.setItem(nicknamesCacheKey(B), cache([["p", FRIEND, "", "B の控え"]]));

  // ログアウト: 全部消える
  useSession.setState({ status: "out", method: null, pubkey: null });
  expect(Object.keys(localStorage).filter((k) => k.startsWith("nostrism.nicknames."))).toEqual([]);
});

it("[#1118] パスキーが未解錠のあいだに届いた版はロック中になり、解錠すると復号し直して反映する", async () => {
  // 起動時の未解錠: 署名者は無い
  vi.mocked(currentSigner).mockReset().mockReturnValue(null);
  usePasskeyLock.setState({ state: "locked" });
  stop = startNicknames();
  addRemote([["p", FRIEND, "", "解錠後の名前"]], 4_000_000_300);
  await vi.waitFor(() => expect(useNicknames.getState().lockedAt).toBe(4_000_000_300));
  expect(nicknameOf(FRIEND)).toBeUndefined();
  // 裏の処理として呼ぶ（「パスキーで解錠してください」を積み続けない）
  expect(vi.mocked(currentSigner).mock.calls.every(([opts]) => opts?.background === true)).toBe(true);

  // 設定でパスキーを解錠した
  vi.mocked(currentSigner).mockReturnValue(signer);
  usePasskeyLock.setState({ state: "unlocked" });
  await vi.waitFor(() => expect(nicknameOf(FRIEND)).toBe("解錠後の名前"));
  expect(useNicknames.getState()).toMatchObject({ at: 4_000_000_300, lockedAt: 0 });
});
