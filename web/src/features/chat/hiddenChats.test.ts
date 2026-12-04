import { renderHook } from "@testing-library/react";
import { afterEach, describe, expect, it } from "vitest";
import { useToast } from "../../ui/toast";
import {
  decodeHiddenChats,
  HIDDEN_CHATS_KEY,
  hiddenChatLabel,
  hideChat,
  reloadHiddenChatsForTest,
  setChatHiddenFromFollowing,
  showChat,
  toggleChatHiddenWithToast,
  useHiddenChats,
} from "./hiddenChats";

const A = "a".repeat(64);
const B = "b".repeat(64);

afterEach(() => {
  localStorage.clear();
  reloadHiddenChatsForTest();
  useToast.setState({ queue: [] });
});

describe("一覧の出し入れ（#1062）", () => {
  it("隠すと末尾に足し、出すと外す。変わらなければ同じ配列", () => {
    const one = hideChat([], A, " ねこ部屋 ");
    expect(one).toEqual([{ id: A, name: "ねこ部屋" }]);
    const two = hideChat(one, B, null);
    expect(two).toEqual([
      { id: A, name: "ねこ部屋" },
      { id: B, name: "" },
    ]);
    expect(showChat(two, A)).toEqual([{ id: B, name: "" }]);
    expect(showChat(two, "c".repeat(64))).toBe(two);
    expect(hideChat(two, "", "名前")).toBe(two);
  });

  it("もう入っていれば、名前が分かったときだけ名前を入れ直す", () => {
    const list = [
      { id: A, name: "" },
      { id: B, name: "いぬ部屋" },
    ];
    expect(hideChat(list, A, "ねこ部屋")).toEqual([
      { id: A, name: "ねこ部屋" },
      { id: B, name: "いぬ部屋" },
    ]);
    expect(hideChat(list, B, null)).toBe(list);
    expect(hideChat(list, B, "いぬ部屋")).toBe(list);
  });

  it("保存値: 無い・壊れた値は空。id が空のもの・同じ id の 2 つ目は捨てる", () => {
    expect(decodeHiddenChats(null)).toEqual([]);
    expect(decodeHiddenChats("{broken")).toEqual([]);
    expect(decodeHiddenChats('{"id":"x"}')).toEqual([]);
    expect(
      decodeHiddenChats(
        JSON.stringify([
          { id: A, name: "一つ目", extra: 1 },
          { id: "", name: "空" },
          { id: A, name: "二つ目" },
          { id: B },
          5,
        ]),
      ),
    ).toEqual([
      { id: A, name: "一つ目" },
      { id: B, name: "" },
    ]);
  });

  it("名前が無ければ id の先頭を出す", () => {
    expect(hiddenChatLabel(A, "ねこ部屋")).toBe("ねこ部屋");
    expect(hiddenChatLabel(A, "  ")).toBe("aaaaaaaa…");
    expect(hiddenChatLabel(A, null)).toBe("aaaaaaaa…");
  });
});

describe("設定の保存（このブラウザだけ）", () => {
  it("隠す・出すを保存し、読み直しても同じ", () => {
    const { result } = renderHook(() => useHiddenChats());
    expect(result.current).toEqual([]);
    setChatHiddenFromFollowing(A, "ねこ部屋", true);
    expect(JSON.parse(localStorage.getItem(HIDDEN_CHATS_KEY) ?? "null")).toEqual([
      { id: A, name: "ねこ部屋" },
    ]);
    reloadHiddenChatsForTest();
    expect(renderHook(() => useHiddenChats()).result.current).toEqual([{ id: A, name: "ねこ部屋" }]);
    setChatHiddenFromFollowing(A, null, false);
    expect(JSON.parse(localStorage.getItem(HIDDEN_CHATS_KEY) ?? "null")).toEqual([]);
  });

  it("切り替えたらトーストで知らせる（名前が無ければ id の先頭）", () => {
    toggleChatHiddenWithToast(A, "ねこ部屋", true);
    toggleChatHiddenWithToast(A, "ねこ部屋", false);
    toggleChatHiddenWithToast(B, null, true);
    expect(useToast.getState().queue).toEqual([
      "「ねこ部屋」の発言をフォロー中に出さないようにしました",
      "「ねこ部屋」の発言をフォロー中に出すようにしました",
      "「bbbbbbbb…」の発言をフォロー中に出さないようにしました",
    ]);
  });
});
