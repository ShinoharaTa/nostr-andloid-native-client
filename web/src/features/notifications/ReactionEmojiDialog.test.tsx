import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { finalizeEvent, generateSecretKey, getPublicKey } from "nostr-tools/pure";
import { act } from "react";
import { afterEach, beforeAll, beforeEach, expect, it, vi } from "vitest";
import { eventStore } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { installDialogPolyfill } from "../../test/dialog";
import { appendToEmojiList, EmojiListError } from "../compose/customEmojis";
import {
  NotificationReactionEmoji,
  ReactionEmojiDialog,
  ReactionEmojiDialogHost,
  shortcodeOf,
} from "./ReactionEmojiDialog";

// 取り直し・発行は customEmojis.test.ts。ここは appendToEmojiList を呼ぶところと結果の出し方まで
vi.mock("../compose/customEmojis", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../compose/customEmojis")>();
  return { ...actual, appendToEmojiList: vi.fn(async () => {}) };
});

const URL = "https://emoji.test/party.png";
let key: Uint8Array;
let me: string;

beforeAll(() => installDialogPolyfill());

beforeEach(() => {
  key = generateSecretKey();
  me = getPublicKey(key);
  useSession.setState({ status: "in", method: "nip07", pubkey: me });
  vi.mocked(appendToEmojiList).mockReset();
});

afterEach(() => {
  useSession.setState({ status: "loading", method: null, pubkey: null });
});

it("ショートコードはカスタム絵文字のときだけ取り出す", () => {
  expect(shortcodeOf(":party:", URL)).toBe("party");
  expect(shortcodeOf("👍", null)).toBeNull();
  expect(shortcodeOf("::", URL)).toBeNull();
  // 他人のリアクションの文字列なので、NIP-30 で使えない文字を含むものは自分のリストに書かない
  expect(shortcodeOf(":a b:", URL)).toBeNull();
  expect(shortcodeOf(":a:b:", URL)).toBeNull();
  expect(shortcodeOf(":ねこ:", URL)).toBeNull();
  expect(shortcodeOf(":cat_2-x:", URL)).toBe("cat_2-x");
});

it("通知欄の絵文字を押すと拡大ダイアログが開き、閉じるで閉じる（#1071）", async () => {
  const user = userEvent.setup();
  render(<NotificationReactionEmoji display="👍" imageUrl={null} />);
  expect(screen.queryByRole("dialog")).toBeNull();

  await user.click(screen.getByRole("button", { name: "👍 を拡大" }));
  expect(screen.getByRole("dialog", { name: "👍" })).toBeInTheDocument();
  // Unicode の絵文字は拡大するだけ（追加のボタンは無い）
  expect(screen.queryByRole("button", { name: "絵文字リストに追加" })).toBeNull();

  await user.click(screen.getByRole("button", { name: "閉じる" }));
  expect(screen.queryByRole("dialog")).toBeNull();
});

it("カスタム絵文字はショートコードを添え、自分の絵文字リストに追加できる（#1071）", async () => {
  const user = userEvent.setup();
  render(<ReactionEmojiDialog display=":party:" imageUrl={URL} onDismiss={() => {}} />);
  expect(screen.getByText(":party:")).toBeInTheDocument();

  await user.click(screen.getByRole("button", { name: "絵文字リストに追加" }));
  expect(vi.mocked(appendToEmojiList)).toHaveBeenCalledWith(me, { shortcode: "party", url: URL });
  expect(await screen.findByRole("status")).toHaveTextContent("追加済み");
  // 追加済みはボタンではなく状態として出す（残るボタンは「閉じる」だけ）
  expect(screen.queryByRole("button", { name: "絵文字リストに追加" })).toBeNull();
});

it("同じショートコード・同じ画像が自分のリストにあれば最初から「追加済み」", () => {
  act(() => {
    eventStore.add(
      finalizeEvent({ kind: 10030, created_at: 1_000, tags: [["emoji", "party", URL]], content: "" }, key),
    );
  });
  render(<ReactionEmojiDialog display=":party:" imageUrl={URL} onDismiss={() => {}} />);
  expect(screen.getByRole("status")).toHaveTextContent("追加済み");
  expect(screen.queryByRole("button", { name: "絵文字リストに追加" })).toBeNull();
});

it("追加できなかった理由をダイアログの中に出す", async () => {
  const user = userEvent.setup();
  for (const [error, text] of [
    [new EmojiListError("duplicate"), "同じショートコードの絵文字がリストにあるため、保存しませんでした"],
    [new EmojiListError("no-emoji-list"), "最新の絵文字リストを取得できなかったため"],
    [new Error("boom"), "絵文字リストを公開できませんでした。"],
  ] as const) {
    vi.mocked(appendToEmojiList).mockRejectedValueOnce(error);
    const { unmount } = render(<ReactionEmojiDialog display=":party:" imageUrl={URL} onDismiss={() => {}} />);
    await user.click(screen.getByRole("button", { name: "絵文字リストに追加" }));
    expect((await screen.findByRole("alert")).textContent).toContain(text);
    // もう一度押せる
    expect(screen.getByRole("button", { name: "絵文字リストに追加" })).toBeEnabled();
    unmount();
  }
});

it("使えないショートコードのカスタム絵文字は拡大するだけ（追加のボタンを出さない）", () => {
  render(<ReactionEmojiDialog display=":a b:" imageUrl={URL} onDismiss={() => {}} />);
  expect(screen.queryByRole("button", { name: "絵文字リストに追加" })).toBeNull();
});

it("拡大表示のカスタム絵文字は大きめに取る（粗くならない）", () => {
  render(<ReactionEmojiDialog display=":party:" imageUrl={URL} onDismiss={() => {}} />);
  expect(screen.getByRole("img", { name: ":party:" }).getAttribute("src")).toContain("h=288");
});

it("取り直した版に同じものがあって「追加済み」になったら、理由は出さない", async () => {
  const user = userEvent.setup();
  vi.mocked(appendToEmojiList).mockImplementationOnce(async () => {
    // 取り直した最新版がストアに入ってから duplicate で止まる
    eventStore.add(
      finalizeEvent({ kind: 10030, created_at: 2_000, tags: [["emoji", "party", URL]], content: "" }, key),
    );
    throw new EmojiListError("duplicate");
  });
  render(<ReactionEmojiDialog display=":party:" imageUrl={URL} onDismiss={() => {}} />);
  await user.click(screen.getByRole("button", { name: "絵文字リストに追加" }));
  expect(await screen.findByRole("status")).toHaveTextContent("追加済み");
  // 追加済みはボタンではなく状態として出す（残るボタンは「閉じる」だけ）
  expect(screen.queryByRole("button", { name: "絵文字リストに追加" })).toBeNull();
  expect(screen.queryByRole("alert")).toBeNull();
});

it("一覧の外の口（ReactionEmojiDialogHost）があれば、ダイアログはそこで描く", async () => {
  const user = userEvent.setup();
  render(
    <ReactionEmojiDialogHost>
      <div data-testid="row">
        <NotificationReactionEmoji display="👍" imageUrl={null} />
      </div>
    </ReactionEmojiDialogHost>,
  );
  await user.click(screen.getByRole("button", { name: "👍 を拡大" }));
  const dialog = screen.getByRole("dialog");
  expect(screen.getByTestId("row")).not.toContainElement(dialog);
});

it("参照している絵文字セットで既に使える絵文字も「追加済み」", () => {
  const setKey = generateSecretKey();
  const set = finalizeEvent(
    {
      kind: 30030,
      created_at: 1_000,
      tags: [
        ["d", "cats"],
        ["emoji", "party", URL],
      ],
      content: "",
    },
    setKey,
  );
  act(() => {
    eventStore.add(set);
    eventStore.add(
      finalizeEvent(
        { kind: 10030, created_at: 1_000, tags: [["a", `30030:${getPublicKey(setKey)}:cats`]], content: "" },
        key,
      ),
    );
  });
  render(<ReactionEmojiDialog display=":party:" imageUrl={URL} onDismiss={() => {}} />);
  expect(screen.getByRole("status")).toHaveTextContent("追加済み");
  expect(screen.queryByRole("button", { name: "絵文字リストに追加" })).toBeNull();
});
