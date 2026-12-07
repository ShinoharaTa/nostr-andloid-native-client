import { finalizeEvent, generateSecretKey, getPublicKey, type NostrEvent } from "nostr-tools/pure";
import { describe, expect, it } from "vitest";
import { bolt11Of, signedZapReceipt, type ZapReceiptOptions } from "../../test/zapReceipt";
import { formatSats, zapTotals } from "./zapTotals";

const LNURL_SERVER = generateSecretKey();
const AUTHOR = "f".repeat(64);

/** noteId への Zap 受領（kind:9735）。署名の通った Zap リクエストつき、金額は bolt11 */
function receipt(
  noteId: string,
  {
    sats = 21,
    senderKey = generateSecretKey(),
    comment = "",
    createdAt = 1_000,
    ...rest
  }: Partial<ZapReceiptOptions> = {},
): NostrEvent {
  return signedZapReceipt({
    recipient: AUTHOR,
    noteId,
    sats,
    senderKey,
    comment,
    createdAt,
    issuerKey: LNURL_SERVER,
    ...rest,
  });
}

describe("formatSats（ネイティブ NoteItem.kt formatSats と同じ）", () => {
  it("1,000 未満はそのまま、以上は k、1,000,000 以上は M（小数 1 桁・切り捨て）", () => {
    expect(formatSats(0)).toBe("0");
    expect(formatSats(999)).toBe("999");
    expect(formatSats(1000)).toBe("1.0k");
    expect(formatSats(1234)).toBe("1.2k");
    expect(formatSats(999999)).toBe("999.9k");
    expect(formatSats(1000000)).toBe("1.0M");
    expect(formatSats(1234567)).toBe("1.2M");
  });
});

describe("zapTotals", () => {
  const A = "a".repeat(64);
  const B = "b".repeat(64);

  it("同じ receipt を 2 回入れても 1 回分", () => {
    const zap = receipt(A, { sats: 100 });
    const totals = zapTotals([zap, zap]);
    expect(totals.get(A)?.totalSats).toBe(100);
    expect(totals.get(A)?.zaps).toHaveLength(1);
  });

  it("別ノートの receipt が混ざらない", () => {
    const totals = zapTotals([receipt(A, { sats: 100 }), receipt(B, { sats: 5 }), receipt(A, { sats: 21 })]);
    expect(totals.get(A)?.totalSats).toBe(121);
    // 同時刻は入ってきた順
    expect(totals.get(A)?.zaps.map((z) => z.sats)).toEqual([100, 21]);
    expect(totals.get(B)?.totalSats).toBe(5);
    expect(totals.get(B)?.zaps).toHaveLength(1);
  });

  it("コメントの有無・送り主・時刻を保ち、新しい順に並べる", () => {
    const aliceKey = generateSecretKey();
    const alice = getPublicKey(aliceKey);
    const older = receipt(A, { sats: 21, senderKey: aliceKey, comment: "いいね", createdAt: 1_000 });
    const newer = receipt(A, { sats: 50, createdAt: 2_000 });
    const [first, second] = zapTotals([older, newer]).get(A)?.zaps ?? [];
    expect(first).toMatchObject({ id: newer.id, sats: 50, comment: "", createdAt: 2_000 });
    expect(second).toEqual({ id: older.id, sender: alice, sats: 21, comment: "いいね", createdAt: 1_000 });
  });

  it("e タグの無い receipt と 9735 以外は数えない", () => {
    const noTarget = receipt(A, { noteId: undefined });
    const note = finalizeEvent({ kind: 1, created_at: 1_000, tags: [["e", A]], content: "" }, LNURL_SERVER);
    const zap = receipt(A, { sats: 1_000 });
    const totals = zapTotals([noTarget, note, zap]);
    expect(totals.get(A)?.totalSats).toBe(1_000);
    expect(totals.size).toBe(1);
  });
});

describe("[#1128] zapTotals は確かめた受領だけを数える", () => {
  const A = "a".repeat(64);
  const celebrityKey = generateSecretKey();
  const celebrity = getPublicKey(celebrityKey);

  it("Zap リクエストの署名が無い受領（P と description に他人の公開鍵を書いただけ）は、合計にも一覧にも入らない", () => {
    const request = {
      kind: 9734,
      pubkey: celebrity,
      content: "この人が 100 万 sats を Zap したことにする",
      tags: [
        ["p", AUTHOR],
        ["e", A],
        ["amount", "1000000000"],
      ],
    };
    const forged = finalizeEvent(
      {
        kind: 9735,
        created_at: 1_000,
        tags: [
          ["p", AUTHOR],
          ["e", A],
          ["P", celebrity],
          ["bolt11", bolt11Of(1_000_000)],
          ["description", JSON.stringify(request)],
        ],
        content: "",
      },
      LNURL_SERVER,
    );
    expect(zapTotals([forged]).get(A)).toBeUndefined();
  });

  it("P タグを他人にした受領・description を書き換えた受領は入らない。本物は入る", () => {
    const real = receipt(A, { sats: 21, comment: "本物" });
    const wrongP = receipt(A, { sats: 500, taggedSender: celebrity });
    const rewritten = receipt(A, {
      sats: 500,
      taggedSender: null,
      mutateDescription: (json) =>
        JSON.stringify({ ...JSON.parse(json), pubkey: celebrity, content: "宣伝" }),
    });
    const totals = zapTotals([real, wrongP, rewritten]).get(A);
    expect(totals?.totalSats).toBe(21);
    expect(totals?.zaps.map((z) => z.comment)).toEqual(["本物"]);
    expect(totals?.zaps.some((z) => z.sender === celebrity)).toBe(false);
  });

  it("送り主の分からない受領（description なし・bolt11 だけ）は合計に入れない", () => {
    const anonymous = finalizeEvent(
      {
        kind: 9735,
        created_at: 1_000,
        tags: [
          ["p", AUTHOR],
          ["e", A],
          ["bolt11", "lnbc10u1pxxxxxx"],
        ],
        content: "",
      },
      LNURL_SERVER,
    );
    expect(zapTotals([anonymous]).size).toBe(0);
  });

  it("額は bolt11。署名つきの amount と bolt11 が食い違う受領（額の書き換え）は数えない", () => {
    // 本人は 21 sats の Zap に署名した。同じリクエストに 100 万 sats の bolt11 を付けた受領
    const inflated = receipt(A, { sats: 21, senderKey: celebrityKey, bolt11: bolt11Of(1_000_000) });
    // amount の無いリクエストは bolt11 の額
    const noAmount = receipt(A, { amountMsat: false, bolt11: bolt11Of(300) });
    const totals = zapTotals([inflated, noAmount]).get(A);
    expect(totals?.totalSats).toBe(300);
    expect(totals?.zaps).toHaveLength(1);
  });

  it("巨大な額（amount に何百桁・bolt11 に何百桁・上限超え）でも合計は有限の数", () => {
    const hugeAmount = finalizeEvent(
      {
        kind: 9735,
        created_at: 1_000,
        tags: [
          ["p", AUTHOR],
          ["e", A],
          [
            "description",
            JSON.stringify({
              kind: 9734,
              tags: [["amount", "9".repeat(400)]],
              content: "",
              pubkey: celebrity,
            }),
          ],
        ],
        content: "",
      },
      LNURL_SERVER,
    );
    const hugeBolt11 = receipt(A, { amountMsat: false, bolt11: `lnbc${"9".repeat(400)}1pxxxxxx` });
    const overCap = receipt(A, { amountMsat: false, bolt11: "lnbc99999999m1pxxxxxx" });
    const real = receipt(A, { sats: 21 });
    const total = zapTotals([hugeAmount, hugeBolt11, overCap, real]).get(A)?.totalSats;
    expect(Number.isFinite(total)).toBe(true);
    expect(total).toBe(21);
  });

  it("同じ Zap リクエストを写した受領が複数あっても 1 件（いちばん古い受領）", () => {
    const senderKey = generateSecretKey();
    const original = receipt(A, { sats: 21, senderKey, comment: "一度だけ", createdAt: 1_000 });
    const description = original.tags.find((t) => t[0] === "description")?.[1] ?? "";
    // 本物の受領のタグをそのまま写して、別の鍵・別の時刻で発行し直したもの
    const replay = (createdAt: number) =>
      finalizeEvent(
        { kind: 9735, created_at: createdAt, tags: original.tags, content: "" },
        generateSecretKey(),
      );
    expect(description).not.toBe("");
    const totals = zapTotals([replay(3_000), original, replay(2_000)]).get(A);
    expect(totals?.totalSats).toBe(21);
    expect(totals?.zaps.map((z) => z.id)).toEqual([original.id]);
  });
});
