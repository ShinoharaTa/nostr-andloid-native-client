import { screen } from "@testing-library/react";
import { finalizeEvent, generateSecretKey, getPublicKey, type NostrEvent } from "nostr-tools/pure";
import { VirtuosoMockContext } from "react-virtuoso";
import { afterEach, beforeAll, beforeEach, expect, it } from "vitest";
import { unixNow } from "../../lib/time";
import { eventStore } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { useDeck } from "../../store/deck";
import { renderWithRouter } from "../../test/renderWithRouter";
import { followingOnlyItems } from "./followingOnly";
import { NotificationList } from "./NotificationList";
import type { NotificationItem } from "./notificationModel";

let meKey: Uint8Array;
let me: string;

beforeAll(() => {
  // jsdom に ResizeObserver が無い（Virtuoso が使う。寸法は VirtuosoMockContext が与える）
  if (typeof globalThis.ResizeObserver !== "function") {
    globalThis.ResizeObserver = class {
      observe() {}
      unobserve() {}
      disconnect() {}
    };
  }
});

beforeEach(() => {
  meKey = generateSecretKey();
  me = getPublicKey(meKey);
  useSession.setState({ status: "in", method: "nip07", pubkey: me });
});

afterEach(() => {
  useSession.setState({ status: "loading", method: null, pubkey: null });
  useDeck.setState({ notifFollowingOnly: [] });
});

function renderList(events: NostrEvent[], loading = false) {
  return renderWithRouter(
    <VirtuosoMockContext.Provider value={{ viewportHeight: 2000, itemHeight: 100 }}>
      <NotificationList events={events} loading={loading} columnId="c_notif" />
    </VirtuosoMockContext.Provider>,
  );
}

function signed(kind: number, key: Uint8Array, tags: string[][], content: string, ago: number) {
  return finalizeEvent({ kind, created_at: unixNow() - ago, tags, content }, key);
}

it("0 件なら読み込み中は「読み込み中…」、それ以外は「通知はまだありません」", () => {
  const loading = renderList([], true);
  expect(screen.getByText("読み込み中…")).toBeInTheDocument();
  loading.unmount();

  renderList([]);
  expect(screen.getByText("通知はまだありません")).toBeInTheDocument();
});

it("自分の投稿は行にせず、種別の混ざった通知を新しい順に 1 件 1 行で並べる", () => {
  const target = "f".repeat(64);
  const repost = signed(
    6,
    generateSecretKey(),
    [
      ["e", target],
      ["p", me],
    ],
    "",
    300,
  );
  const reaction = signed(
    7,
    generateSecretKey(),
    [
      ["e", target],
      ["p", me],
    ],
    "+",
    200,
  );
  const mention = signed(1, generateSecretKey(), [["p", me]], "メンションです", 100);
  const mine = signed(1, meKey, [["p", me]], "自分の投稿", 50);

  const { container } = renderList([repost, mine, reaction, mention]);

  const kinds = [...container.querySelectorAll("article[data-kind]")].map((row) =>
    row.getAttribute("data-kind"),
  );
  expect(kinds).toEqual(["mention", "reaction", "repost"]);
  expect(screen.queryByText("自分の投稿")).toBeNull();
});

it("[#1068] フォロー中のみ: フォロー中の相手の通知だけ残し、DM は残す", () => {
  const item = (id: string, kind: NotificationItem["kind"], actor: string) =>
    ({ id, kind, actor, createdAt: 0 }) as NotificationItem;
  const items = [
    item("1", "reaction", "alice"),
    item("2", "reply", "bob"),
    item("3", "zap", "carol"),
    item("4", "dm", "dave"),
    item("5", "yo", "alice"),
    item("6", "mention", "eve"),
    item("7", "repost", "bob"),
  ];
  expect(followingOnlyItems(items, new Set(["alice", "bob"])).map((i) => i.id)).toEqual([
    "1",
    "2",
    "4",
    "5",
    "7",
  ]);
  expect(followingOnlyItems(items, new Set()).map((i) => i.id)).toEqual(["4"]);
});

it("[#1068] カラムが「フォロー中のみ」なら、フォロー外の人の通知を出さない", () => {
  const friendKey = generateSecretKey();
  const strangerKey = generateSecretKey();
  eventStore.add(signed(3, meKey, [["p", getPublicKey(friendKey)]], "", 1_000));
  const fromFriend = signed(1, friendKey, [["p", me]], "フォロー中から", 100);
  const fromStranger = signed(1, strangerKey, [["p", me]], "フォロー外から", 50);

  const all = renderList([fromFriend, fromStranger]);
  expect(screen.getByText("フォロー外から")).toBeInTheDocument();
  all.unmount();

  useDeck.getState().setNotifFollowingOnly("c_notif", true);
  renderList([fromFriend, fromStranger]);
  expect(screen.getByText("フォロー中から")).toBeInTheDocument();
  expect(screen.queryByText("フォロー外から")).not.toBeInTheDocument();
  // ほかのカラムの設定には影響しない
  expect(useDeck.getState().notifFollowingOnly).toEqual(["c_notif"]);
});

it("[#1068] 「フォロー中のみ」で自分の kind:3 がまだ届いていない間は、「通知なし」ではなく読み込み中", () => {
  const strangerKey = generateSecretKey();
  useDeck.getState().setNotifFollowingOnly("c_notif", true);
  renderList([signed(1, strangerKey, [["p", me]], "フォロー外から", 50)]);
  expect(screen.getByText("読み込み中…")).toBeInTheDocument();
  expect(screen.queryByText("フォロー外から")).not.toBeInTheDocument();
});
