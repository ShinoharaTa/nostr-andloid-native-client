import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { finalizeEvent, generateSecretKey, getPublicKey } from "nostr-tools/pure";
import { afterEach, beforeAll, expect, it } from "vitest";
import { buildColumn, buildJapaneseColumn, DEFAULT_COLUMNS, encodeReqFilter } from "../../lib/columns";
import { resetRelays, useRelays } from "../../nostr/pool";
import { addVerified } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { useDeck } from "../../store/deck";
import { USED_HASHTAGS_KEY } from "../compose/storage";
import { EditColumnDialog } from "./EditColumnDialog";

// jsdom は <dialog> の showModal / close を持たないので、開閉と close イベントだけを足す
beforeAll(() => {
  HTMLDialogElement.prototype.showModal = function (this: HTMLDialogElement) {
    this.open = true;
  };
  HTMLDialogElement.prototype.close = function (this: HTMLDialogElement) {
    if (!this.open) return;
    this.open = false;
    this.dispatchEvent(new Event("close"));
  };
});

afterEach(() => {
  resetRelays();
  localStorage.clear();
  useSession.setState({ status: "loading", method: null, pubkey: null });
});

it("ハッシュタグのフィルター編集にも 2 段のチップを出し、押すと入力を置き換えて保存できる（Web 独自。#642）", async () => {
  const meKey = generateSecretKey();
  useSession.setState({ status: "in", method: "local", pubkey: getPublicKey(meKey) });
  addVerified(
    finalizeEvent(
      {
        kind: 30015,
        created_at: 1,
        tags: [
          ["d", "pinned"],
          ["t", "zap"],
        ],
        content: "",
      },
      meKey,
    ),
  );
  localStorage.setItem(USED_HASHTAGS_KEY, JSON.stringify([{ tag: "bitcoin", lastUsed: 1 }]));
  const column = buildColumn("HASHTAG", { text: "nostr" }, new Set(), 1);
  if (!column) throw new Error("column not built");
  useDeck.setState({ columns: [...DEFAULT_COLUMNS, column], editingColumnId: column.id });
  const user = userEvent.setup();
  render(<EditColumnDialog />);

  const input = screen.getByRole("textbox", { name: "ハッシュタグ" });
  expect(input).toHaveValue("nostr");
  const pinned = screen.getByText("📌 ピン留め").nextElementSibling as HTMLElement;
  expect(within(pinned).getByRole("button", { name: "#zap" })).toBeInTheDocument();
  const recent = screen.getByText("最近のタグ").nextElementSibling as HTMLElement;
  await user.click(within(recent).getByRole("button", { name: "#bitcoin" }));
  expect(input).toHaveValue("bitcoin");

  await user.click(screen.getByRole("button", { name: "保存" }));
  expect(useDeck.getState().columns.find((c) => c.id === column.id)?.filter.hashtags).toEqual(["bitcoin"]);
});

it("[#1037] 日本語カラムの編集: 何で絞っているかを出し、リレーを変えて保存しても条件とタイトルは残る", async () => {
  // 読むリレーの綴りは末尾に / が付く。同じリレーが 2 行に分かれない
  useRelays.setState({
    read: ["wss://a.example", "wss://yabu.me/"],
    write: ["wss://a.example"],
    source: "nip65",
  });
  const column = buildJapaneseColumn(new Set(), 1);
  useDeck.setState({ columns: [...DEFAULT_COLUMNS, column], editingColumnId: column.id });
  const user = userEvent.setup();
  render(<EditColumnDialog />);

  expect(screen.getByRole("heading", { name: /日本語/ })).toBeInTheDocument();
  expect(
    screen.getByText("絞り込み: ひらがな・カタカナを含む投稿と、フォロー中の人の投稿"),
  ).toBeInTheDocument();
  // 編集では「おすすめ」は出さない
  expect(screen.queryByRole("region", { name: "おすすめ" })).not.toBeInTheDocument();
  expect(screen.getByRole("checkbox", { name: "wss://r.kojira.io" })).toBeChecked();
  expect(screen.getByRole("checkbox", { name: "wss://yabu.me" })).toBeChecked();
  expect(screen.queryByRole("checkbox", { name: "wss://yabu.me/" })).not.toBeInTheDocument();
  expect(screen.getAllByRole("checkbox")).toHaveLength(3);

  await user.click(screen.getByRole("checkbox", { name: "wss://r.kojira.io" }));
  await user.click(screen.getByRole("button", { name: "保存" }));

  const saved = useDeck.getState().columns.find((c) => c.id === column.id);
  expect(saved).toMatchObject({ kind: "GLOBAL", title: "日本語" });
  expect(saved && encodeReqFilter(saved.filter)).toBe(
    JSON.stringify({ relays: ["wss://yabu.me"], lang: "ja", withFollows: true }),
  );
});
