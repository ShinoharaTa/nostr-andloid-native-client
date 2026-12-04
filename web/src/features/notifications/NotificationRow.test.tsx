import { act, fireEvent, render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { decode } from "nostr-tools/nip19";
import { finalizeEvent, generateSecretKey, getPublicKey, type NostrEvent } from "nostr-tools/pure";
import { createMemoryRouter, RouterProvider } from "react-router";
import { NEVER } from "rxjs";
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from "vitest";
import { markProxyBlocked, originOf, proxiedEmoji } from "../../lib/imageProxy";
import { unixNow } from "../../lib/time";
import { type EventDraft, publishEvent } from "../../nostr/publish";
import { eventStore } from "../../nostr/store";
import { useSession } from "../../signer/session";
import { installDialogPolyfill } from "../../test/dialog";
import actionStyles from "../actions/NoteActionButtons.module.css";
import { useCompose } from "../compose/composeStore";
import { sendYo, useYoSending } from "../yo/sendYo";
import { YO_IMAGE_URL, yoDraft } from "../yo/yoModel";
import { reloadYoStyleForTest, setYoStyle, YO_STYLE_KEY } from "../yo/yoStyle";
import { NotificationRow } from "./NotificationRow";
import { type NotificationItem, toNotification } from "./notificationModel";

// applesauce の Tokens.link はホストにドットを要求するため、テストの URL は *.test にする

// [#878] 受け取ったリアクションへの操作: 署名・送信はしない（publishEvent だけ差し替えて draft を見る）
vi.mock("../../nostr/publish", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../../nostr/publish")>();
  return { ...actual, publishEvent: vi.fn() };
});

// 自分の kind:7 の購読はリレーへ張らない
vi.mock("../../nostr/pool", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../../nostr/pool")>();
  return { ...actual, subscribe: vi.fn(() => NEVER) };
});

// [#1025] Yo は送らない（押したことだけ見る）
vi.mock("../yo/sendYo", async (importOriginal) => {
  const actual = await importOriginal<typeof import("../yo/sendYo")>();
  return { ...actual, sendYo: vi.fn() };
});

const CARD = { name: "引用元の投稿を開く" } as const;

let meKey: Uint8Array;
let me: string;

beforeAll(() => {
  installDialogPolyfill();
});

beforeEach(() => {
  meKey = generateSecretKey();
  me = getPublicKey(meKey);
  vi.mocked(publishEvent).mockReset();
  vi.mocked(publishEvent).mockImplementation(async (draft: EventDraft) =>
    finalizeEvent(
      { kind: draft.kind, content: draft.content, tags: draft.tags, created_at: unixNow() },
      meKey,
    ),
  );
});

afterEach(() => {
  useCompose.setState({ request: null });
  useSession.setState({ status: "loading", method: null, pubkey: null });
});

/** 名前を持つプロフィールを入れ、その鍵を返す */
function withProfile(name: string): Uint8Array {
  const key = generateSecretKey();
  eventStore.add(
    finalizeEvent({ kind: 0, created_at: unixNow(), tags: [], content: JSON.stringify({ name }) }, key),
  );
  return key;
}

function signed(kind: number, key: Uint8Array, tags: string[][], content = ""): NostrEvent {
  return finalizeEvent({ kind, created_at: unixNow() - 120, tags, content }, key);
}

/** ストアに入れた自分の投稿（通知の対象） */
function myPost(content: string): NostrEvent {
  const event = finalizeEvent({ kind: 1, created_at: unixNow() - 3600, tags: [], content }, meKey);
  eventStore.add(event);
  return event;
}

function itemOf(event: NostrEvent): NotificationItem {
  const item = toNotification(event);
  if (!item) throw new Error("not a notification");
  return item;
}

/** 行を描き、移動した先のパスを順に記録する（行とリンクの両方が移動したら 2 件になる） */
function renderRow(item: NotificationItem, enlargeReaction = false) {
  const router = createMemoryRouter(
    [{ path: "*", element: <NotificationRow item={item} enlargeReaction={enlargeReaction} /> }],
    {
      initialEntries: ["/"],
    },
  );
  const visited: string[] = [];
  let lastKey = router.state.location.key;
  router.subscribe((state) => {
    if (state.location.key === lastKey) return;
    lastKey = state.location.key;
    visited.push(state.location.pathname);
  });
  const result = render(<RouterProvider router={router} />);
  return { ...result, visited, where: () => visited.at(-1) };
}

/** /e/nevent1… の指す id（それ以外は null） */
function threadIdOf(href: string | null | undefined): string | null {
  const match = href?.match(/^\/e\/(nevent1\w+)$/);
  if (!match) return null;
  const decoded = decode(match[1]);
  return decoded.type === "nevent" ? decoded.data.id : null;
}

describe("リアクション", () => {
  it("[#878] マークは ♡ のアイコン（読み上げは「リアクション ❤️」）、本体は見出し → 絵文字の行 → 対象の引用カード（メディア無し）", async () => {
    const target = myPost("自分の投稿 https://i.test/photo.jpg");
    const reaction = signed(
      7,
      withProfile("alice"),
      [
        ["e", target.id],
        ["p", me],
      ],
      "+",
    );

    const { container } = renderRow(itemOf(reaction));

    const mark = screen.getByRole("img", { name: "リアクション ❤️" });
    expect(mark.querySelector("svg")).not.toBeNull();
    expect(mark).toHaveTextContent("");
    // 絵文字の行（左に ❤️、右端に操作）は見出しの後・引用カードの前
    const order = [
      container.querySelector("time"),
      screen.getByText("❤️"),
      screen.getByRole("group", { name: "操作" }),
      screen.getByRole("link", CARD),
    ];
    for (let i = 1; i < order.length; i++) {
      const prev = order[i - 1];
      const next = order[i];
      if (!prev || !next) throw new Error("missing element");
      expect(prev.compareDocumentPosition(next)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    }
    const name = await screen.findByRole("link", { name: "alice" });
    expect(name.getAttribute("href")).toMatch(/^\/p\/npub1/);
    // [#904] リアクションの行は通知そのもの（相手の kind:7）を開く（スレッド画面が元の投稿に付け替えて光らせる）
    const time = container.querySelector("time")?.closest("a");
    expect(threadIdOf(time?.getAttribute("href"))).toBe(reaction.id);
    const card = screen.getByRole("link", CARD);
    expect(card).toHaveTextContent("自分の投稿");
    expect(card.querySelectorAll("img")).toHaveLength(0);
  });

  it("[#904] 対象が自分のリアクション（kind:7）なら「あなたのリアクション 👍」の 1 行 + 元の投稿の引用カード", () => {
    const post = finalizeEvent(
      { kind: 1, created_at: unixNow() - 7200, tags: [], content: "相手の投稿" },
      generateSecretKey(),
    );
    eventStore.add(post);
    const mine = finalizeEvent(
      {
        kind: 7,
        created_at: unixNow() - 3600,
        tags: [
          ["e", post.id],
          ["p", post.pubkey],
        ],
        content: "👍",
      },
      meKey,
    );
    eventStore.add(mine);
    const reaction = signed(
      7,
      withProfile("midori"),
      [
        ["e", mine.id],
        ["p", me],
      ],
      "🎉",
    );

    const { container } = renderRow(itemOf(reaction));

    const line = screen.getByText("あなたのリアクション");
    expect(line.parentElement).toHaveTextContent("あなたのリアクション👍");
    const card = screen.getByRole("link", CARD);
    expect(card).toHaveTextContent("相手の投稿");
    expect(line.compareDocumentPosition(card)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
    // kind:7 を投稿として描かない（引用カードは 1 枚だけで、中身は元の投稿）
    expect(screen.getAllByRole("link", CARD)).toHaveLength(1);
    const time = container.querySelector("time")?.closest("a");
    expect(threadIdOf(time?.getAttribute("href"))).toBe(reaction.id);
  });

  it("カスタム絵文字は絵文字の行の画像（proxiedEmoji: wsrv の高さ 96・全フレーム）。2 回読めなければ :code: の文字", () => {
    const reaction = signed(
      7,
      generateSecretKey(),
      [
        ["e", "d".repeat(64)],
        ["p", me],
        ["emoji", "cat", "https://emoji-a.test/cat.png"],
      ],
      ":cat:",
    );

    renderRow(itemOf(reaction));

    const mark = screen.getByRole("img", { name: "リアクション :cat:" });
    expect(mark.querySelector("img")).toBeNull();
    const img = screen.getByRole("img", { name: ":cat:" });
    expect(img.getAttribute("src")).toBe(proxiedEmoji("https://emoji-a.test/cat.png", 80));
    expect(img.getAttribute("src")).toContain("https://wsrv.nl/");
    expect(img.getAttribute("src")).toContain("&h=96&");
    expect(img.getAttribute("src")).toContain("n=-1");
    fireEvent.error(img);
    const origin = screen.getByRole("img", { name: ":cat:" });
    expect(origin.getAttribute("src")).toBe("https://emoji-a.test/cat.png");
    fireEvent.error(origin);
    expect(screen.queryByRole("img", { name: ":cat:" })).toBeNull();
    expect(screen.getByText(":cat:")).toBeInTheDocument();
  });

  it("絵文字の画像が http:// なら文字のまま", () => {
    const reaction = signed(
      7,
      generateSecretKey(),
      [
        ["e", "d".repeat(64)],
        ["p", me],
        ["emoji", "cat", "http://emoji-b.test/cat.png"],
      ],
      ":cat:",
    );

    renderRow(itemOf(reaction));

    expect(screen.getByRole("img", { name: "リアクション :cat:" })).toBeInTheDocument();
    expect(screen.queryByRole("img", { name: ":cat:" })).toBeNull();
    expect(screen.getByText(":cat:")).toBeInTheDocument();
  });
});

describe("[#878] 受け取ったリアクションへの操作", () => {
  /** ログインした自分の投稿への、他人のリアクション */
  function receivedReaction(): NostrEvent {
    useSession.setState({ status: "in", method: "nip07", pubkey: me });
    const target = myPost("リアクションされた投稿");
    return signed(
      7,
      withProfile("erin"),
      [
        ["e", target.id],
        ["p", me],
      ],
      "+",
    );
  }

  function lastDraft(): EventDraft {
    const calls = vi.mocked(publishEvent).mock.calls;
    return calls[calls.length - 1][0];
  }

  /** 自分のイベントをストアに入れる */
  function addMine(kind: number, tags: string[][], content = "") {
    act(() => {
      eventStore.add(finalizeEvent({ kind, created_at: unixNow(), tags, content }, meKey));
    });
  }

  it("絵文字の行の右端に リポスト・リアクション・絵文字でリアクション（返信・Zap は無い）", () => {
    renderRow(itemOf(receivedReaction()));
    const group = screen.getByRole("group", { name: "操作" });
    expect(
      within(group)
        .getAllByRole("button")
        .map((b) => b.getAttribute("aria-label")),
    ).toEqual(["リポスト", "リアクション", "絵文字でリアクション"]);
  });

  it("[#1071] 通知欄では絵文字を押すと拡大する（行の移動は起きない）。フォロー中カラムに混ざる通知は押せない", async () => {
    const user = userEvent.setup();
    const { unmount } = renderRow(itemOf(receivedReaction()));
    expect(screen.queryByRole("button", { name: /を拡大$/ })).toBeNull();
    unmount();

    const { visited } = renderRow(itemOf(receivedReaction()), true);
    await user.click(screen.getByRole("button", { name: /を拡大$/ }));
    expect(screen.getByRole("dialog")).toBeInTheDocument();
    expect(visited).toEqual([]);
  });

  it("リアクションのイベントが無ければ操作は出さない（絵文字の行だけ）", () => {
    renderRow({ ...itemOf(receivedReaction()), event: null });
    expect(screen.getByText("❤️")).toBeInTheDocument();
    expect(screen.queryByRole("group", { name: "操作" })).toBeNull();
  });

  it("リポストはそのリアクション（kind:7）を対象に kind:16 + k=7。引用リポストは投稿シート。行の移動は起きない", async () => {
    const user = userEvent.setup();
    const reaction = receivedReaction();
    const { visited } = renderRow(itemOf(reaction));

    await user.click(screen.getByRole("button", { name: "リポスト" }));
    expect(screen.getAllByRole("menuitem").map((m) => m.textContent)).toEqual(["リポスト", "引用リポスト"]);
    await user.click(screen.getByRole("menuitem", { name: "リポスト" }));
    expect(lastDraft()).toEqual({
      kind: 16,
      content: "",
      tags: [
        ["e", reaction.id, ""],
        ["p", reaction.pubkey, ""],
        ["k", "7"],
      ],
    });

    await user.click(screen.getByRole("button", { name: "リポスト" }));
    await user.click(screen.getByRole("menuitem", { name: "引用リポスト" }));
    expect(useCompose.getState().request).toEqual({ mode: "quote", target: reaction });
    // メニュー・ダイアログは戻るで閉じるため同じパスの履歴を積む。行（スレッド /e/…）へは移動しない
    expect(visited.filter((path) => path !== "/")).toEqual([]);
  });

  it("自分の kind:16 がそのリアクションを指していればリポストが緑（reposted）", () => {
    const reaction = receivedReaction();
    renderRow(itemOf(reaction));
    expect(screen.getByRole("button", { name: "リポスト" })).not.toHaveClass(actionStyles.reposted);
    addMine(16, [
      ["e", reaction.id],
      ["p", reaction.pubkey],
      ["k", "7"],
    ]);
    expect(screen.getByRole("button", { name: "リポスト" })).toHaveClass(actionStyles.reposted);
  });

  it("既定リアクションはそのリアクションへの kind:7。付与済みなら確認ダイアログ。行の移動は起きない", async () => {
    const user = userEvent.setup();
    const reaction = receivedReaction();
    const { visited } = renderRow(itemOf(reaction));

    await user.click(screen.getByRole("button", { name: "リアクション" }));
    expect(lastDraft()).toMatchObject({ kind: 7, content: "+" });
    expect(lastDraft().tags[0]).toEqual(["e", reaction.id, ""]);
    addMine(7, [["e", reaction.id]], "+");
    expect(screen.getByRole("button", { name: "リアクション" })).toHaveAttribute("aria-pressed", "true");

    vi.mocked(publishEvent).mockClear();
    await user.click(screen.getByRole("button", { name: "リアクション" }));
    const dialog = screen.getByRole("dialog", { name: "リアクションを取り消しますか？" });
    expect(publishEvent).not.toHaveBeenCalled();
    await user.click(within(dialog).getByRole("button", { name: "キャンセル" }));
    expect(publishEvent).not.toHaveBeenCalled();
    // メニュー・ダイアログは戻るで閉じるため同じパスの履歴を積む。行（スレッド /e/…）へは移動しない
    expect(visited.filter((path) => path !== "/")).toEqual([]);
  });

  it("絵文字でリアクションはピッカーを開き、選ぶとそのリアクションへの kind:7。行の移動は起きない", async () => {
    const user = userEvent.setup();
    const reaction = receivedReaction();
    const { visited } = renderRow(itemOf(reaction));

    await user.click(screen.getByRole("button", { name: "絵文字でリアクション" }));
    const dialog = screen.getByRole("dialog", { name: "リアクション" });
    await user.click(within(dialog).getByRole("button", { name: "😄" }));
    expect(lastDraft()).toMatchObject({ kind: 7, content: "😄" });
    expect(lastDraft().tags[0]).toEqual(["e", reaction.id, ""]);
    // メニュー・ダイアログは戻るで閉じるため同じパスの履歴を積む。行（スレッド /e/…）へは移動しない
    expect(visited.filter((path) => path !== "/")).toEqual([]);
  });
});

it("リポストは引用カードに対象の画像を出す（compact でない）", () => {
  const target = myPost("写真 https://i.test/repost.jpg");
  const repost = signed(6, generateSecretKey(), [
    ["e", target.id],
    ["p", me],
  ]);

  renderRow(itemOf(repost));

  expect(screen.getByRole("img", { name: "リポスト" })).toBeInTheDocument();
  expect(screen.getByRole("link", CARD).querySelectorAll("img")).toHaveLength(1);
});

it("Zap は送った人の名前と「⚡ 21」、マークは Zap", async () => {
  const target = myPost("Zap された投稿");
  const zapperKey = withProfile("zed");
  const zapper = getPublicKey(zapperKey);
  const request = JSON.stringify({ kind: 9734, pubkey: zapper, content: "", tags: [["amount", "21000"]] });
  const receipt = signed(9735, generateSecretKey(), [
    ["p", me],
    ["P", zapper],
    ["e", target.id],
    ["description", request],
  ]);

  renderRow(itemOf(receipt));

  expect(screen.getByText("⚡ 21")).toBeInTheDocument();
  expect(await screen.findByRole("link", { name: "zed" })).toBeInTheDocument();
  expect(screen.getByRole("img", { name: "Zap" })).toBeInTheDocument();
});

describe("返信・メンション", () => {
  it("返信は見出しに自分の投稿の抜粋、本体は相手の投稿（返信先の行は無い）。本文を押すと自分の投稿のスレッド", async () => {
    const user = userEvent.setup();
    const target = myPost("自分の\n元の投稿 https://i.test/x.jpg");
    const reply = signed(
      1,
      withProfile("bob"),
      [
        ["e", target.id, "", "reply"],
        ["p", me],
      ],
      "返信の本文",
    );

    const { container, where } = renderRow(itemOf(reply));

    const snippet = screen.getByRole("link", { name: "自分の 元の投稿" });
    expect(threadIdOf(snippet.getAttribute("href"))).toBe(target.id);
    expect(screen.getByText("返信の本文")).toBeInTheDocument();
    expect(screen.getByRole("img", { name: "返信" })).toBeInTheDocument();
    expect(
      within(screen.getByRole("group", { name: "操作" })).getByRole("button", { name: "返信" }),
    ).toBeInTheDocument();
    // 返信先の 1 行（「名前: 本文」のリンク）は無い = 対象へのリンクは見出しの 1 本だけ
    const toTarget = [...container.querySelectorAll('a[href^="/e/"]')].filter(
      (a) => threadIdOf(a.getAttribute("href")) === target.id,
    );
    expect(toTarget).toEqual([snippet]);

    await user.click(screen.getByText("返信の本文"));
    expect(threadIdOf(where())).toBe(target.id);
  });

  it("返信の対象がストアに無ければ見出し行を出さない", () => {
    const reply = signed(
      1,
      generateSecretKey(),
      [
        ["e", "e".repeat(64)],
        ["p", me],
      ],
      "対象が無い返信",
    );

    const { container } = renderRow(itemOf(reply));

    expect(screen.getByText("対象が無い返信")).toBeInTheDocument();
    expect(container.querySelectorAll('a[href^="/e/"]')).toHaveLength(0);
  });

  it("メンションは本文を押すとメンションそのもののスレッド", async () => {
    const user = userEvent.setup();
    const mention = signed(1, generateSecretKey(), [["p", me]], "メンションの本文");

    const { where } = renderRow(itemOf(mention));

    expect(screen.getByRole("img", { name: "メンション" })).toBeInTheDocument();
    await user.click(screen.getByText("メンションの本文"));
    expect(threadIdOf(where())).toBe(mention.id);
  });
});

it("名前・引用カードを押すとそれぞれのリンク先へ行き、行の移動は起きない", async () => {
  const user = userEvent.setup();
  const target = myPost("カードの投稿");
  const reaction = signed(
    7,
    withProfile("carol"),
    [
      ["e", target.id],
      ["p", me],
    ],
    "+",
  );

  const name = renderRow(itemOf(reaction));
  await user.click(await screen.findByRole("link", { name: "carol" }));
  expect(name.visited).toHaveLength(1);
  expect(name.where()).toMatch(/^\/p\/npub1/);
  name.unmount();

  const card = renderRow(itemOf(reaction));
  await user.click(screen.getByRole("link", CARD));
  expect(card.visited).toHaveLength(1);
  expect(threadIdOf(card.where())).toBe(target.id);
});

it("[#817] 対象が自分のチャット発言（kind:42）なら、行と時刻は /channels ではなく発言の nevent（kind:42）の /e/", async () => {
  const user = userEvent.setup();
  const channelId = "c".repeat(64);
  const message = finalizeEvent(
    {
      kind: 42,
      created_at: unixNow() - 3600,
      tags: [["e", channelId, "wss://relay.test/", "root"]],
      content: "チャットの発言",
    },
    meKey,
  );
  eventStore.add(message);
  const reaction = signed(
    7,
    withProfile("dave"),
    [
      ["e", message.id],
      ["p", me],
    ],
    "+",
  );

  const { container, where } = renderRow(itemOf(reaction));

  const time = container.querySelector("time")?.closest("a")?.getAttribute("href") ?? "";
  const pointer = decode(time.replace(/^\/e\//, ""));
  expect(pointer.type === "nevent" ? pointer.data : null).toMatchObject({ id: message.id, kind: 42 });
  await user.click(screen.getByRole("img", { name: "リアクション ❤️" }));
  expect(where()).toBe(time);
  expect(where()).not.toMatch(/^\/channels\//);
});

describe("[#1025] Yo", () => {
  /** alice から自分あての Yo の行（count 件ぶんをまとめた形） */
  /** Yo の行の yo（件数と返したかだけ差し替える。絵は Yo に付いていたもの） */
  function withYo(item: NotificationItem, yo: { count: number; replied: boolean }): NotificationItem {
    return { ...item, yo: { ...yo, imageUrl: item.yo?.imageUrl ?? null } };
  }

  function yoItem(yo: { count: number; replied: boolean } = { count: 1, replied: false }) {
    const alice = withProfile("alice");
    const event = signed(7, alice, yoDraft(me, "c".repeat(64)).tags, ":yo:");
    const item = toNotification(event, me, unixNow());
    if (!item) throw new Error("not a notification");
    return { item: withYo(item, yo), alice: event.pubkey };
  }

  beforeEach(() => {
    vi.mocked(sendYo).mockReset();
    useYoSending.setState({ sending: new Set(), sentAt: new Map() });
  });

  afterEach(() => {
    localStorage.removeItem(YO_STYLE_KEY);
    reloadYoStyleForTest();
  });

  /** 行の中の Yo の絵（img）。無ければ null */
  const yoImg = (root: ParentNode) => root.querySelector<HTMLImageElement>("[role=img] img");
  /** 印の枠（傾き・動き・返したあとの印を持つ） */
  const yoFrame = () => screen.getByRole("img", { name: "Yo" }).firstElementChild as HTMLElement;

  it("紫（既定）: まだ返していない Yo は紫のボタンと「×3」。印は送り主の絵（プロキシ経由）で、読み込めるまでは描いた「Yo!」。引用カードは出さない", async () => {
    const { item } = yoItem({ count: 3, replied: false });
    const { container } = renderRow(item);

    expect(container.querySelector("article")).toHaveAttribute("data-yo", "color");
    expect(yoFrame()).toHaveAttribute("data-shape", "tile");
    // 絵は画像プロキシ経由で読み込む（送り主が選んだ URL へ直接つながない）
    const img = yoImg(container);
    expect(img?.getAttribute("src")).toMatch(/^https:\/\/wsrv\.nl\/\?url=/);
    expect(originOf(img?.getAttribute("src"))).toBe(YO_IMAGE_URL);
    // 読み込めるまでは、描いた「Yo!」（紫のタイル）を出して、絵は隠しておく
    expect(img).not.toBeVisible();
    expect(screen.getByText("Yo!")).not.toHaveAttribute("data-dimmed");
    // 読み込めたら絵に替わる
    if (img) fireEvent.load(img);
    expect(yoImg(container)).toBeVisible();
    expect(screen.queryByText("Yo!")).toBeNull();

    expect(screen.getByText("×3")).toBeInTheDocument();
    const back = screen.getByRole("button", { name: "Yo を返す" });
    expect(back).toBeEnabled();
    expect(back).toHaveAttribute("data-variant", "color");
    expect(screen.queryByRole("link", CARD)).toBeNull();
    expect(container.querySelectorAll("img")).toHaveLength(1);
    expect(screen.queryByRole("group", { name: "操作" })).toBeNull();
    // 名前も時刻も、相手のプロフィールへ
    const name = await screen.findByRole("link", { name: "alice" });
    expect(name.getAttribute("href")).toMatch(/^\/p\/npub1/);
    expect(container.querySelector("time")?.closest("a")?.getAttribute("href")).toBe(
      name.getAttribute("href"),
    );
  });

  it("絵を読み込めなければ、描いた「Yo!」のまま。プロキシが受け付けないホストの絵は、取りに行かない", () => {
    const { item } = yoItem();
    const failed = renderRow(item);
    const img = yoImg(failed.container);
    if (img) fireEvent.error(img);
    // 配信元へ直接取り直さない（img ごと無くなる）
    expect(yoImg(failed.container)).toBeNull();
    expect(screen.getByText("Yo!")).toBeInTheDocument();
    failed.unmount();

    const blockedUrl = "https://yo-blocked-by-proxy.test/yo.png";
    markProxyBlocked(blockedUrl);
    const blocked = renderRow({ ...item, yo: { count: 1, replied: false, imageUrl: blockedUrl } });
    expect(yoImg(blocked.container)).toBeNull();
    expect(screen.getByText("Yo!")).toBeInTheDocument();
  });

  it("白黒（強調）: まだ返していない Yo は行まるごと反転し、絵を大きく置く", () => {
    setYoStyle("block");
    const { item } = yoItem({ count: 3, replied: false });
    const { container } = renderRow(item);
    expect(container.querySelector("article")).toHaveAttribute("data-yo", "block");
    expect(yoFrame()).toHaveAttribute("data-shape", "large");
    // 読み込めるまでの「Yo!」は文字（タイルではない）
    expect(screen.getByText("Yo!")).not.toHaveAttribute("data-dimmed");
    expect(screen.getByText("×3")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Yo を返す" })).toHaveAttribute("data-variant", "block");
  });

  it("1 件だけなら件数を付けない。行を押すと相手のプロフィールを開く", async () => {
    const user = userEvent.setup();
    const { item } = yoItem();
    const { where } = renderRow(item);
    expect(screen.queryByText(/^×/)).toBeNull();
    await user.click(screen.getByText("Yo!"));
    expect(where()).toMatch(/^\/p\/npub1/);
  });

  it("「Yo を返す」を押すと相手へ送る（行は開かない）。送っている間は「送信中」で押せない", async () => {
    const user = userEvent.setup();
    const { item, alice } = yoItem();
    const { visited } = renderRow(item);
    await user.click(screen.getByRole("button", { name: "Yo を返す" }));
    expect(sendYo).toHaveBeenCalledWith(alice);
    expect(visited).toEqual([]);

    act(() => useYoSending.setState({ sending: new Set([alice]) }));
    expect(screen.queryByRole("button", { name: "Yo を返す" })).toBeNull();
    expect(screen.getByRole("button", { name: "送信中" })).toBeDisabled();
  });

  it("返したあとは普通の行に戻る: 絵を沈め、「Yo が届きました ×2」・「返しました」で、ボタンは無い", () => {
    const { item } = yoItem({ count: 2, replied: true });
    const { container } = renderRow(item);
    expect(container.querySelector("article")).toHaveAttribute("data-yo", "done");
    expect(yoFrame()).toHaveAttribute("data-done");
    expect(screen.getByText("Yo が届きました ×2")).toBeInTheDocument();
    expect(screen.getByText("返しました")).toBeInTheDocument();
    expect(screen.queryByRole("button")).toBeNull();
    // 紫の「返したあと」: 読み込めるまでの「Yo!」は沈めたタイル
    expect(screen.getByText("Yo!")).toHaveAttribute("data-dimmed");
  });

  it("白黒（強調）の「返したあと」は、小さな絵（読み込めるまでは沈めた文字の「Yo!」）", () => {
    setYoStyle("block");
    const { item } = yoItem({ count: 3, replied: true });
    const { container } = renderRow(item);
    expect(container.querySelector("article")).toHaveAttribute("data-yo", "done");
    expect(yoFrame()).toHaveAttribute("data-shape", "small");
    expect(yoFrame()).toHaveAttribute("data-done");
    expect(screen.getByText("Yo!")).not.toHaveAttribute("data-dimmed");
    expect(screen.getByText("Yo が届きました ×3")).toBeInTheDocument();
  });

  it("届いたばかりの Yo だけ、印を一度動かす（返したあと・古い Yo は動かさない）", () => {
    // yoItem の Yo は 2 分前（届いたばかりではない）
    const { item } = yoItem();
    const now = { ...item, createdAt: unixNow() };
    const fresh = renderRow(now);
    expect(yoFrame()).toHaveAttribute("data-fresh");
    fresh.unmount();

    const old = renderRow(item);
    expect(yoFrame()).not.toHaveAttribute("data-fresh");
    old.unmount();

    renderRow(withYo(now, { count: 1, replied: true }));
    expect(yoFrame()).not.toHaveAttribute("data-fresh");
  });

  it("送った直後（通知が組み直される前）も「返しました」にする。それより新しい Yo が届いていれば、また押せる", () => {
    const { item, alice } = yoItem();
    useYoSending.setState({ sentAt: new Map([[alice, item.createdAt]]) });
    const { container, unmount } = renderRow(item);
    expect(screen.getByText("返しました")).toBeInTheDocument();
    expect(container.querySelector("article")).toHaveAttribute("data-yo", "done");
    unmount();

    renderRow({ ...item, createdAt: item.createdAt + 60 });
    expect(screen.getByRole("button", { name: "Yo を返す" })).toBeEnabled();
  });

  it("自分のプロフィールへのリアクションは、引用カードの代わりに 1 行。プロフィールの JSON は出さない", async () => {
    const myProfile = finalizeEvent(
      {
        kind: 0,
        created_at: unixNow() - 3600,
        tags: [],
        content: JSON.stringify({ name: "me", about: "json-ish" }),
      },
      meKey,
    );
    eventStore.add(myProfile);
    // k タグの無い古い形（対象を取ってから kind:0 と分かる）
    const reaction = signed(
      7,
      withProfile("bob"),
      [
        ["e", myProfile.id],
        ["p", me],
      ],
      "🎉",
    );
    const { container } = renderRow(itemOf(reaction));

    expect(await screen.findByText("あなたのプロフィールへのリアクション")).toBeInTheDocument();
    expect(screen.queryByRole("link", CARD)).toBeNull();
    expect(screen.queryByText(/json-ish/)).toBeNull();
    expect(screen.getByText("🎉")).toBeInTheDocument();
    expect(container.querySelector("time")?.closest("a")?.getAttribute("href")).toMatch(/^\/p\/npub1/);
  });
});
