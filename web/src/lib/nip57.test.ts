import { finalizeEvent, generateSecretKey, getPublicKey } from "nostr-tools/pure";
import { beforeEach, describe, expect, it } from "vitest";
import { bolt11Of, signedZapReceipt } from "../test/zapReceipt";
import {
  bolt11Msats,
  bolt11Sats,
  MAX_ZAP_SATS,
  resetVerifiedZapsForTest,
  verifiedZapOf,
  zapRequestOf,
} from "./nip57";

const ME = "a".repeat(64);
const NOTE = "b".repeat(64);

describe("bolt11Sats（ネイティブ Nip57Test と同じ値）", () => {
  it("乗数 m / u / n / p / 無印", () => {
    expect(bolt11Sats("lnbc2500u1pvjluezpp5...")).toBe(250_000);
    expect(bolt11Sats("lnbc20m1pvjluezpp5...")).toBe(2_000_000);
    expect(bolt11Sats("lnbc210n1pxxxxxx")).toBe(21);
    expect(bolt11Sats("lnbc9678785340p1pxxxxxx")).toBe(967_878);
    expect(bolt11Sats("lnbc1")).toBe(100_000_000);
  });

  it("読めなければ 0", () => {
    expect(bolt11Sats("")).toBe(0);
    expect(bolt11Sats("not-an-invoice")).toBe(0);
  });

  it("大文字・前後の空白・テストネットも読む", () => {
    expect(bolt11Sats("  LNBC10U1PXXXX ")).toBe(1_000);
    expect(bolt11Sats("lntb20m1pxxxx")).toBe(2_000_000);
    expect(bolt11Sats("lnbcrt2500u1pxxxx")).toBe(250_000);
  });
});

describe("bolt11Msats（[#1099] 支払う前の額の照合用。msat で厳密に読む）", () => {
  it("乗数 m / u / n / p / 無印", () => {
    expect(bolt11Msats("lnbc20m1pvjluezpp5")).toBe(2_000_000_000);
    expect(bolt11Msats("lnbc2500u1pvjluezpp5")).toBe(250_000_000);
    expect(bolt11Msats("lnbc210n1pxxxxxx")).toBe(21_000);
    expect(bolt11Msats("lnbc9678785340p1pxxxxxx")).toBe(967_878_534);
    expect(bolt11Msats("lnbc21pvjluezpp5")).toBe(200_000_000_000);
  });

  it("sats に満たない端数も落とさない（210010p = 21001 msat）", () => {
    expect(bolt11Msats("lnbc210010p1pxxxxxx")).toBe(21_001);
    // 同じ請求書を bolt11Sats は 21 sats に切り捨てる（照合には使えない）
    expect(bolt11Sats("lnbc210010p1pxxxxxx")).toBe(21);
  });

  it("額の書かれていない請求書は null", () => {
    expect(bolt11Msats("lnbc1pvjluezpp5qqqsyq")).toBeNull();
    expect(bolt11Msats("lntb1pvjluezpp5qqqsyq")).toBeNull();
  });

  it("壊れた文字列は null", () => {
    expect(bolt11Msats("")).toBeNull();
    expect(bolt11Msats("not-an-invoice")).toBeNull();
    expect(bolt11Msats("lnbc210n1")).toBeNull();
    // 区切りの 1 の後ろに bech32 に無い文字（b / i / o / 1 以外の記号）
    expect(bolt11Msats("lnbc210n1pbio")).toBeNull();
    expect(bolt11Msats("lnbc210n1pxxxx?amount=1")).toBeNull();
    // 知らない乗数・先頭の 0・1 msat に満たない端数（p の末尾が 0 でない）
    expect(bolt11Msats("lnbc210x1pxxxxxx")).toBeNull();
    expect(bolt11Msats("lnbc0210n1pxxxxxx")).toBeNull();
    expect(bolt11Msats("lnbc210011p1pxxxxxx")).toBeNull();
    // 桁あふれ
    expect(bolt11Msats(`lnbc${"9".repeat(30)}1pxxxxxx`)).toBeNull();
    // 前後の空白・スキーム付きは、そのままウォレットへ渡す文字列ではないので読まない
    expect(bolt11Msats(" lnbc210n1pxxxxxx")).toBeNull();
    expect(bolt11Msats("lightning:lnbc210n1pxxxxxx")).toBeNull();
    // 大文字と小文字の混在（bech32 として不正）
    expect(bolt11Msats("lnbc210n1pXXxxxx")).toBeNull();
  });

  it("全部大文字・テストネットも読む", () => {
    expect(bolt11Msats("LNBC10U1PXXXX")).toBe(1_000_000);
    expect(bolt11Msats("lntb20m1pxxxx")).toBe(2_000_000_000);
    expect(bolt11Msats("lntbs210n1pxxxx")).toBe(21_000);
    expect(bolt11Msats("lnbcrt2500u1pxxxx")).toBe(250_000_000);
  });
});
describe("[#1128] verifiedZapOf（確かめた受領だけを使う）", () => {
  beforeEach(() => {
    resetVerifiedZapsForTest();
  });

  const aliceKey = generateSecretKey();
  const alice = getPublicKey(aliceKey);
  const celebrity = getPublicKey(generateSecretKey());
  const base = { senderKey: aliceKey, recipient: ME, noteId: NOTE, sats: 21, comment: "ありがとう" };

  it("署名の通った Zap リクエストを持つ受領は、額（bolt11）・送り主・コメントが取れる", () => {
    const zap = verifiedZapOf(signedZapReceipt(base));
    expect(zap).toMatchObject({ sender: alice, sats: 21, comment: "ありがとう" });
    // P タグが無くても、Zap リクエストの pubkey が送り主
    expect(verifiedZapOf(signedZapReceipt({ ...base, taggedSender: null }))?.sender).toBe(alice);
    // P タグは大文字でも同じ人
    expect(verifiedZapOf(signedZapReceipt({ ...base, taggedSender: alice.toUpperCase() }))?.sender).toBe(
      alice,
    );
  });

  it("P タグを他人にした受領は使わない", () => {
    expect(verifiedZapOf(signedZapReceipt({ ...base, taggedSender: celebrity }))).toBeNull();
  });

  it("description を書き換えた受領（pubkey・コメント・額）は使わない", () => {
    const rewrite = (patch: Record<string, unknown>) => (json: string) =>
      JSON.stringify({ ...JSON.parse(json), ...patch });
    for (const patch of [
      { pubkey: celebrity },
      { content: "宣伝です" },
      {
        tags: [
          ["p", ME],
          ["e", NOTE],
        ],
      },
    ]) {
      const forged = signedZapReceipt({ ...base, taggedSender: null, mutateDescription: rewrite(patch) });
      expect(verifiedZapOf(forged)).toBeNull();
    }
  });

  it("署名の無い description・kind:9734 でない description・壊れた JSON・description の無い受領は使わない", () => {
    const unsigned = JSON.stringify({
      kind: 9734,
      pubkey: celebrity,
      content: "",
      tags: [
        ["p", ME],
        ["e", NOTE],
      ],
    });
    expect(
      verifiedZapOf(
        signedZapReceipt({ ...base, taggedSender: celebrity, mutateDescription: () => unsigned }),
      ),
    ).toBeNull();
    const note = JSON.stringify(
      finalizeEvent(
        {
          kind: 1,
          created_at: 1_000,
          tags: [
            ["p", ME],
            ["e", NOTE],
          ],
          content: "ただの投稿",
        },
        aliceKey,
      ),
    );
    expect(verifiedZapOf(signedZapReceipt({ ...base, mutateDescription: () => note }))).toBeNull();
    expect(verifiedZapOf(signedZapReceipt({ ...base, mutateDescription: () => "{not json" }))).toBeNull();
    expect(verifiedZapOf(signedZapReceipt({ ...base, mutateDescription: () => "[1, 2]" }))).toBeNull();
    const bare = finalizeEvent(
      {
        kind: 9735,
        created_at: 1_000,
        tags: [
          ["p", ME],
          ["e", NOTE],
          ["bolt11", bolt11Of(21)],
        ],
        content: "",
      },
      generateSecretKey(),
    );
    expect(verifiedZapOf(bare)).toBeNull();
  });

  it("別の投稿・別の人あての Zap リクエストを写した受領は使わない（使い回し）", () => {
    const other = "d".repeat(64);
    expect(verifiedZapOf(signedZapReceipt({ ...base, receiptNoteId: other }))).toBeNull();
    expect(verifiedZapOf(signedZapReceipt({ ...base, receiptRecipient: other }))).toBeNull();
    // プロフィールへの Zap のリクエストを、投稿への受領に写したもの
    expect(verifiedZapOf(signedZapReceipt({ ...base, noteId: undefined, receiptNoteId: NOTE }))).toBeNull();
    // プロフィールへの Zap そのものは通る
    expect(verifiedZapOf(signedZapReceipt({ ...base, noteId: undefined }))?.sats).toBe(21);
  });

  it("額は bolt11 から読む。Zap リクエストに amount が無ければ bolt11 の額", () => {
    const zap = verifiedZapOf(signedZapReceipt({ ...base, amountMsat: false, bolt11: "lnbc10u1pxxxxxx" }));
    expect(zap?.sats).toBe(1_000);
  });

  it("署名つきの amount と bolt11 が食い違う受領は使わない（額だけ書き換えた使い回し）", () => {
    // 本人は 21 sats の Zap に署名した。bolt11 に 100 万 sats を書いた受領
    expect(verifiedZapOf(signedZapReceipt({ ...base, bolt11: "lnbc10m1pxxxxxx" }))).toBeNull();
    // amount に何百桁もの数字（Number にすると Infinity）
    const hugeAmount = finalizeEvent(
      {
        kind: 9734,
        created_at: 1_000,
        tags: [
          ["p", ME],
          ["e", NOTE],
          ["amount", "9".repeat(400)],
        ],
        content: "",
      },
      aliceKey,
    );
    expect(
      verifiedZapOf(signedZapReceipt({ ...base, mutateDescription: () => JSON.stringify(hugeAmount) })),
    ).toBeNull();
  });

  it("bolt11 が無い・読めない・0・上限（21 億 sats）を超える受領は使わない", () => {
    const free = { ...base, amountMsat: false as const };
    expect(verifiedZapOf(signedZapReceipt({ ...free, bolt11: null }))).toBeNull();
    expect(verifiedZapOf(signedZapReceipt({ ...free, bolt11: "not-an-invoice" }))).toBeNull();
    expect(verifiedZapOf(signedZapReceipt({ ...free, bolt11: "lnbc1p1pxxxxxx" }))).toBeNull();
    expect(verifiedZapOf(signedZapReceipt({ ...free, bolt11: `lnbc${"9".repeat(400)}1pxxxxxx` }))).toBeNull();
    // 22 BTC = 22 億 sats
    expect(verifiedZapOf(signedZapReceipt({ ...free, bolt11: "lnbc22000m1pxxxxxx" }))).toBeNull();
    expect(MAX_ZAP_SATS).toBe(2_100_000_000);
    expect(verifiedZapOf(signedZapReceipt({ ...free, bolt11: "lnbc21000m1pxxxxxx" }))?.sats).toBe(
      MAX_ZAP_SATS,
    );
  });

  it("同じ受領は 1 回だけ検証する（id ごとに結果を覚える）", () => {
    const receipt = signedZapReceipt(base);
    const first = verifiedZapOf(receipt);
    // 2 回目は覚えた結果（同じオブジェクト）が返る
    expect(verifiedZapOf({ ...receipt })).toBe(first);
    const bad = signedZapReceipt({ ...base, taggedSender: celebrity });
    expect(verifiedZapOf(bad)).toBeNull();
    expect(verifiedZapOf(bad)).toBeNull();
  });
});

describe("zapRequestOf", () => {
  it("description の JSON（オブジェクト）をそのまま返す。署名は確かめない", () => {
    expect(zapRequestOf([["description", JSON.stringify({ content: "ありがとう", tags: [] })]])).toEqual({
      content: "ありがとう",
      tags: [],
    });
  });

  it("壊れた JSON・配列・description なしは null", () => {
    expect(zapRequestOf([["description", "{not json"]])).toBeNull();
    expect(zapRequestOf([["description", "[1, 2]"]])).toBeNull();
    expect(zapRequestOf([])).toBeNull();
  });
});
