import { describe, expect, it } from "vitest";
import { bolt11Msats, bolt11Sats, zapAmountSats, zapCommentOf, zapRequestOf, zapSenderOf } from "./nip57";

const Z = "a".repeat(64);
const R = "b".repeat(64);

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

describe("zapAmountSats", () => {
  it("description の amount（msat）が bolt11 より優先", () => {
    const desc = JSON.stringify({
      kind: 9734,
      content: "",
      tags: [
        ["amount", "21000"],
        ["p", "abcd"],
      ],
    });
    expect(
      zapAmountSats([
        ["description", desc],
        ["bolt11", "lnbc999u1pxxxxxx"],
      ]),
    ).toBe(21);
  });

  it("amount が無ければ bolt11 から", () => {
    const desc = JSON.stringify({ kind: 9734, tags: [["p", "abcd"]] });
    expect(
      zapAmountSats([
        ["description", desc],
        ["bolt11", "lnbc10u1pxxxxxx"],
      ]),
    ).toBe(1_000);
    expect(zapAmountSats([["bolt11", "lnbc10u1pxxxxxx"]])).toBe(1_000);
  });

  it("どちらも無ければ 0", () => {
    expect(zapAmountSats([["p", "abcd"]])).toBe(0);
  });
});

describe("zapSenderOf", () => {
  const request = (pubkey: string) => ["description", JSON.stringify({ kind: 9734, pubkey, tags: [] })];

  it("P タグを優先し、小文字にする", () => {
    expect(zapSenderOf([["P", Z.toUpperCase()], request(R)])).toBe(Z);
  });

  it("P が無ければ description の pubkey", () => {
    expect(zapSenderOf([request(R)])).toBe(R);
  });

  it("64 桁 hex でなければ次へ、全部無ければ null", () => {
    expect(zapSenderOf([["P", "npub1xyz"], request(R)])).toBe(R);
    expect(zapSenderOf([["P", "npub1xyz"], request("short")])).toBeNull();
    expect(zapSenderOf([["p", Z]])).toBeNull();
  });
});

describe("zapCommentOf / zapRequestOf", () => {
  it("description の content", () => {
    expect(zapCommentOf([["description", JSON.stringify({ content: "ありがとう", tags: [] })]])).toBe(
      "ありがとう",
    );
    expect(zapCommentOf([["description", JSON.stringify({ tags: [] })]])).toBe("");
  });

  it('壊れた JSON・配列は null / ""', () => {
    expect(zapCommentOf([["description", "{not json"]])).toBe("");
    expect(zapRequestOf([["description", "{not json"]])).toBeNull();
    expect(zapRequestOf([["description", "[1, 2]"]])).toBeNull();
    expect(zapRequestOf([])).toBeNull();
  });
});
