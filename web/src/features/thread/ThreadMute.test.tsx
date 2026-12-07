import { screen, within } from "@testing-library/react";
import { npubEncode } from "nostr-tools/nip19";
import { finalizeEvent, generateSecretKey, getPublicKey, type NostrEvent } from "nostr-tools/pure";
import type { ReactElement } from "react";
import { VirtuosoMockContext } from "react-virtuoso";
import { afterEach, expect, it, vi } from "vitest";
import { eventStore } from "../../nostr/store";
import { renderWithRouter } from "../../test/renderWithRouter";
import { EMPTY_MUTE_LIST, type MuteEntry, setMuteList } from "../mute/muteList";
import reactorStyles from "./ReactorRow.module.css";
import { ThreadScreen } from "./ThreadScreen";
import zapStyles from "./ZapRow.module.css";

// [#1130] スレッドの統計（リアクション・リポスト・Zap した人の列）、コメント付き Zap の行、リアクションの木のミュート

// リレーには繋がず、REQ ごとに Subject を返す
vi.mock("../../nostr/pool", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../../nostr/pool")>();
  const { Subject } = await import("rxjs");
  const relays = ["wss://relay.example"];
  return {
    ...actual,
    useReadRelays: () => relays,
    subscribeTo: vi.fn(() => new Subject<"EOSE">()),
    requestOnce: vi.fn(() => new Subject<NostrEvent>()),
  };
});

afterEach(() => {
  setMuteList(null);
});

/** jsdom は高さを測れないので、仮想リストに行の高さを与えて描く */
function render(ui: ReactElement) {
  return renderWithRouter(
    <VirtuosoMockContext.Provider value={{ viewportHeight: 2000, itemHeight: 100 }}>
      {ui}
    </VirtuosoMockContext.Provider>,
  );
}

function stored(
  kind: number,
  tags: string[][] = [],
  { key = generateSecretKey(), content = "", createdAt = 1_000 } = {},
): NostrEvent {
  const event = finalizeEvent({ kind, created_at: createdAt, tags, content }, key);
  eventStore.add(event);
  return event;
}

/** 名前（kind:0）を持つ鍵 */
function named(name: string): Uint8Array {
  const key = generateSecretKey();
  stored(0, [], { key, content: JSON.stringify({ name }) });
  return key;
}

/** target への Zap 受領（kind:9735）。Zap リクエスト（kind:9734）は送り主の署名つき、額は bolt11 と amount の両方 */
function storedZap(
  target: NostrEvent,
  senderKey: Uint8Array,
  sats: number,
  comment: string,
  createdAt = 2_000,
) {
  const request = finalizeEvent(
    {
      kind: 9734,
      created_at: createdAt,
      tags: [
        ["p", target.pubkey],
        ["e", target.id],
        ["amount", String(sats * 1000)],
      ],
      content: comment,
    },
    senderKey,
  );
  return stored(
    9735,
    [
      ["p", target.pubkey],
      ["e", target.id],
      ["P", getPublicKey(senderKey)],
      ["bolt11", `lnbc${sats * 10}n1pxxxxxx`],
      ["description", JSON.stringify(request)],
    ],
    { createdAt },
  );
}

function mute(...entries: Pick<MuteEntry, "category" | "value">[]) {
  setMuteList({
    ...EMPTY_MUTE_LIST,
    entries: entries.map((e) => ({ ...e, isPublic: false, isPrivate: true })),
  });
}

function reactorRows(container: HTMLElement): HTMLElement[] {
  return [...container.getElementsByClassName(reactorStyles.row)] as HTMLElement[];
}

const hrefsIn = (container: HTMLElement) =>
  reactorRows(container).flatMap((row) =>
    within(row)
      .queryAllByRole("link")
      .map((a) => a.getAttribute("href")),
  );

const profileHref = (key: Uint8Array) => `/p/${npubEncode(getPublicKey(key))}`;

it("ミュートした人は、リアクション・リポスト・Zap した人の列に出さず、数にも入れない", () => {
  const focus = stored(1, [], { content: "起点の投稿" });
  const troll = generateSecretKey();
  const friend = generateSecretKey();
  for (const key of [troll, friend]) {
    stored(7, [["e", focus.id]], { key, content: "👍" });
    stored(6, [["e", focus.id]], { key });
  }
  storedZap(focus, troll, 1_000, "");
  storedZap(focus, friend, 21, "");
  mute({ category: "p", value: getPublicKey(troll) });

  const { container } = render(<ThreadScreen onBack={() => {}} pointer={{ id: focus.id }} />);

  const hrefs = hrefsIn(container);
  expect(hrefs).not.toContain(profileHref(troll));
  // Zap・リポスト・リアクションの 3 行に友だちが 1 人ずつ
  expect(hrefs).toEqual([profileHref(friend), profileHref(friend), profileHref(friend)]);
  expect(screen.getByText("リポスト 1 · リアクション 1")).toBeInTheDocument();
  const [zapRow] = reactorRows(container);
  expect(zapRow.getElementsByClassName(reactorStyles.label)[0]).toHaveTextContent(/^21 sats$/);
});

it("Zap した人が全員ミュートなら ⚡ 行を出さない", () => {
  const focus = stored(1, [], { content: "起点の投稿" });
  const troll = generateSecretKey();
  storedZap(focus, troll, 1_000, "");
  mute({ category: "p", value: getPublicKey(troll) });

  const { container } = render(<ThreadScreen onBack={() => {}} pointer={{ id: focus.id }} />);

  expect(screen.getByText("起点の投稿")).toBeInTheDocument();
  expect(reactorRows(container)).toHaveLength(0);
});

it("コメント付き Zap の行は、ミュートした人のもの・ミュートした語句を含むものを出さない", () => {
  const focus = stored(1, [], { content: "起点の投稿" });
  const troll = named("あらし");
  const friend = named("ともだち");
  const stranger = named("しらないひと");
  storedZap(focus, troll, 1_000, "こっちを見て", 2_000);
  storedZap(focus, friend, 21, "ありがとう", 2_001);
  storedZap(focus, stranger, 5, "いますぐ SPAM を買おう", 2_002);
  mute({ category: "p", value: getPublicKey(troll) }, { category: "word", value: "spam" });

  const { container } = render(<ThreadScreen onBack={() => {}} pointer={{ id: focus.id }} />);

  const rows = [...container.getElementsByClassName(zapStyles.row)] as HTMLElement[];
  expect(rows).toHaveLength(1);
  expect(rows[0]).toHaveTextContent("ともだち21 satsありがとう");
  expect(screen.queryByText("こっちを見て")).toBeNull();
  expect(screen.queryByText(/SPAM/)).toBeNull();
});

it("リアクションの木（リアクションへの反応）からも、ミュートした人を除く", () => {
  const focus = stored(1, [], { content: "起点の投稿" });
  const troll = generateSecretKey();
  const shino = named("しの");
  const mine = stored(7, [["e", focus.id]], { key: shino, content: "👍", createdAt: 1_100 });
  // しの の 👍 に、ミュートした人の 💩 と、別の人の 🎉
  stored(7, [["e", mine.id]], { key: troll, content: "💩", createdAt: 1_200 });
  stored(7, [["e", mine.id]], { content: "🎉", createdAt: 1_201 });
  // ミュートした人の 🔥 に、別の人の ❤️（枝ごと出さない）
  const theirs = stored(7, [["e", focus.id]], { key: troll, content: "🔥", createdAt: 1_300 });
  stored(7, [["e", theirs.id]], { content: "❤️", createdAt: 1_400 });
  mute({ category: "p", value: getPublicKey(troll) });

  const { container } = render(<ThreadScreen onBack={() => {}} pointer={{ id: focus.id }} />);

  expect(screen.getByText("🎉")).toBeInTheDocument();
  expect(screen.queryByText("💩")).toBeNull();
  expect(screen.queryByText("🔥")).toBeNull();
  expect(screen.queryByText("❤️")).toBeNull();
  expect(hrefsIn(container)).not.toContain(profileHref(troll));
  expect(screen.getAllByText(/^↳ /).map((el) => el.textContent)).toEqual(["↳ しの の"]);
});

it("ミュートしていなければ、今までどおり全員出す", () => {
  const focus = stored(1, [], { content: "起点の投稿" });
  const [a, b] = [generateSecretKey(), generateSecretKey()];
  stored(7, [["e", focus.id]], { key: a, content: "👍", createdAt: 1_100 });
  stored(7, [["e", focus.id]], { key: b, content: "👍", createdAt: 1_200 });
  storedZap(focus, a, 100, "いいね");

  const { container } = render(<ThreadScreen onBack={() => {}} pointer={{ id: focus.id }} />);

  expect(hrefsIn(container)).toEqual([profileHref(a), profileHref(b), profileHref(a)]);
  expect(container.getElementsByClassName(zapStyles.row)).toHaveLength(1);
});
