import { render, screen, within } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { nprofileEncode, npubEncode } from "nostr-tools/nip19";
import { act } from "react";
import { createMemoryRouter, RouterProvider } from "react-router";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import type { DmMessageRow } from "../../db/schema";
import { installDialogPolyfill } from "../../test/dialog";
import { OTHER_PUBKEY, PUBKEY } from "../../test/fakeNostr";
import { clearViewport, mockViewport } from "../../test/viewport";
import { setMuteList, setPendingBlocks } from "../mute/muteList";
import { useDmSeen } from "./dmSeen";
import { resumeDecrypting, startDecrypting } from "./dmService";
import { useDm } from "./dmStore";
import { MessagesScreen } from "./MessagesScreen";
import { parsePeerInput } from "./NewConversationDialog";

// 購読・復号はしない（状態はストアへ直接入れる）
vi.mock("./dmService", () => ({ startDecrypting: vi.fn(), resumeDecrypting: vi.fn() }));

const ME = PUBKEY;
const ALICE = OTHER_PUBKEY;
const BOB = "a".repeat(64);
/** [#970] フォローしていない相手（会話は「その他」） */
const CAROL = "c".repeat(64);

beforeEach(() => {
  vi.mocked(startDecrypting).mockClear();
  vi.mocked(resumeDecrypting).mockClear();
  useDm.getState().reset(ME);
  // [#970] BOB はフォロー中（ALICE は自分から送っているので、フォローしていなくても「フォロー中」）
  useDm.setState({ loaded: true, follows: new Set([BOB]) });
  // 既定は全部既読（未読のテストで first を戻す）
  useDmSeen.setState({ me: ME, first: 2_000_000_000, peers: {} });
});

afterEach(() => {
  clearViewport();
  useDm.getState().reset(null);
  useDmSeen.setState({ me: null, first: 0, peers: {} });
  setMuteList(null);
  setPendingBlocks(new Set());
  localStorage.clear();
});

function dm(id: string, peer: string, sender: string, content: string, createdAt: number): DmMessageRow {
  return { owner: ME, id, peer, sender, content, tags: [], createdAt, proto: "nip17" };
}

function seed() {
  useDm
    .getState()
    .upsertMessages([
      dm("a1", ALICE, ALICE, "こんにちは", 1_700_000_000),
      dm("a2", ALICE, ME, "やあ", 1_700_000_100),
      dm("a3", ALICE, ALICE, "元気？", 1_700_000_200),
      dm("b1", BOB, BOB, "bob です", 1_700_000_050),
    ]);
}

function renderAt(path: string, width: number) {
  mockViewport(width);
  const router = createMemoryRouter(
    [
      { path: "/messages/:peer?", element: <MessagesScreen /> },
      { path: "/p/:ref", element: <p>profile</p> },
    ],
    { initialEntries: [path] },
  );
  render(<RouterProvider router={router} />);
  return router;
}

function rowButtons() {
  return within(screen.getByRole("list")).getAllByRole("button");
}

describe("一覧", () => {
  it("相手と最後のメッセージを新しい順に出し、表示したら復号を始める", () => {
    seed();
    renderAt("/messages", 400);
    expect(screen.getByRole("heading", { level: 1, name: "DM" })).toBeInTheDocument();
    // [#797] 見出しは通常のカラムヘッダ（DM / NIP-17）。「DM | チャット」の切り替えは無い（タブは #970 のフォロー中・その他だけ）
    expect(screen.getByText("NIP-17")).toBeInTheDocument();
    expect(
      within(screen.getByRole("tablist"))
        .getAllByRole("tab")
        .map((t) => t.textContent),
    ).toEqual(["フォロー中", "その他"]);
    const rows = rowButtons();
    expect(rows).toHaveLength(2);
    expect(rows[0]).toHaveTextContent(ALICE.slice(0, 10));
    expect(rows[0]).toHaveTextContent("元気？");
    expect(rows[1]).toHaveTextContent("bob です");
    expect(vi.mocked(startDecrypting)).toHaveBeenCalledTimes(1);
  });

  it("0 件: 読み込み前は進捗、読み込み後は「まだ会話がありません」", () => {
    useDm.setState({ loaded: false });
    renderAt("/messages", 400);
    expect(screen.getByText("読み込み中…")).toBeInTheDocument();
    act(() => useDm.setState({ loaded: true }));
    expect(screen.getByText("まだ会話がありません")).toBeInTheDocument();
  });

  it("案内: NIP-44 が無い・復号中・一時停止（「再開」で resumeDecrypting）", async () => {
    useDm.setState({ nip17: "no-nip44", pending: 3 });
    renderAt("/messages", 400);
    const statuses = () => screen.getAllByRole("status").map((s) => s.textContent);
    expect(statuses()).toEqual([
      "この拡張機能は NIP-44 に対応していないため、NIP-17 の DM を読めません（NIP-04 の DM だけ表示しています）",
      "復号中（残り 3 件）",
    ]);

    act(() => useDm.setState({ nip17: "ok", paused: true }));
    expect(statuses()).toEqual(["復号を一時停止しました（署名の要求が拒否されたか、応答がありません）再開"]);
    await userEvent.click(screen.getByRole("button", { name: "再開" }));
    expect(vi.mocked(resumeDecrypting)).toHaveBeenCalledTimes(1);
  });

  it("案内: パスキーで保護した鍵が未解錠なら、解錠を求める案内だけを出す", () => {
    useDm.setState({ locked: true, nip17: "no-nip44", nip04: "no-nip04" });
    renderAt("/messages", 400);
    expect(screen.getAllByRole("status").map((s) => s.textContent)).toEqual(["パスキーで解錠してください"]);
  });

  it("アバターを押すと相手のプロフィール（/p/npub1…）", async () => {
    seed();
    const router = renderAt("/messages", 400);
    await userEvent.click(screen.getAllByRole("link", { name: /のプロフィール$/ })[0]);
    expect(router.state.location.pathname).toBe(`/p/${npubEncode(ALICE)}`);
  });
});

describe("[#1054] 会話から戻る・すべて既読にする", () => {
  function seedWithStranger() {
    seed();
    useDm.getState().upsertMessages([dm("c1", CAROL, CAROL, "激安セール", 1_700_000_300)]);
  }
  const tab = (name: RegExp) => screen.getByRole("tab", { name });

  it("スマホ幅: 「その他」から会話を開いて戻ると、「その他」のタブのまま", async () => {
    seedWithStranger();
    const router = renderAt("/messages", 400);
    await userEvent.click(tab(/^その他/));
    await userEvent.click(rowButtons()[0]);
    expect(router.state.location.pathname).toBe(`/messages/${npubEncode(CAROL)}`);
    // 会話を開いている間、一覧は画面に無い
    expect(screen.queryByRole("tab", { name: /^その他/ })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "戻る" }));
    expect(router.state.location.pathname).toBe("/messages");
    expect(tab(/^その他/)).toHaveAttribute("aria-selected", "true");
    expect(rowButtons()[0]).toHaveTextContent("激安セール");

    // 「フォロー中」に切り替えてから開いて戻れば「フォロー中」
    await userEvent.click(tab(/^フォロー中/));
    await userEvent.click(rowButtons()[0]);
    await userEvent.click(screen.getByRole("button", { name: "戻る" }));
    expect(tab(/^フォロー中/)).toHaveAttribute("aria-selected", "true");
  });

  it("「すべて既読にする」で、両方のタブの未読が消える。未読が無ければ出さない", async () => {
    seedWithStranger();
    renderAt("/messages", 400);
    // 既定は全部既読 = ボタンは無い
    expect(screen.queryByRole("button", { name: "すべて既読にする" })).not.toBeInTheDocument();

    act(() => useDmSeen.setState({ first: 0 }));
    expect(tab(/^その他/)).toHaveTextContent("その他1");
    await userEvent.click(screen.getByRole("button", { name: "すべて既読にする" }));

    expect(tab(/^その他/)).toHaveTextContent(/^その他$/);
    expect(screen.queryByRole("button", { name: "すべて既読にする" })).not.toBeInTheDocument();
    // 会話は消えない。相手ごとの既読が進み、保存される
    expect(rowButtons()).toHaveLength(2);
    const peers = useDmSeen.getState().peers;
    expect(Object.keys(peers).sort()).toEqual([ALICE, BOB, CAROL].sort());
    expect(Math.min(...Object.values(peers))).toBeGreaterThanOrEqual(1_700_000_300);
    expect(localStorage.getItem(`nostrism.dm.seen.${ME}`)).toContain(CAROL);
  });
});

describe("[#970] フォロー中・その他", () => {
  function seedWithStranger() {
    seed();
    useDm.getState().upsertMessages([dm("c1", CAROL, CAROL, "激安セール", 1_700_000_300)]);
  }

  it("フォローしていない人から届いただけの会話は「その他」に分け、タブに未読の数と説明を出す", async () => {
    seedWithStranger();
    useDmSeen.setState({ first: 0 });
    renderAt("/messages", 400);
    const tab = (name: RegExp) => screen.getByRole("tab", { name });
    expect(tab(/^フォロー中/)).toHaveAttribute("aria-selected", "true");
    expect(tab(/^その他/)).toHaveTextContent("その他1");
    expect(rowButtons().map((r) => r.textContent)).not.toContain(expect.stringContaining("激安セール"));
    expect(rowButtons()).toHaveLength(2);
    expect(screen.queryByText(/フォローしていない人からの DM です/)).not.toBeInTheDocument();

    await userEvent.click(tab(/^その他/));
    expect(tab(/^その他/)).toHaveAttribute("aria-selected", "true");
    expect(rowButtons()).toHaveLength(1);
    expect(rowButtons()[0]).toHaveTextContent("激安セール");
    expect(screen.getByText(/フォローしていない人からの DM です/)).toBeInTheDocument();
  });

  it("「その他」が空なら「フォローしていない人からの DM はありません」", async () => {
    seed();
    renderAt("/messages", 400);
    expect(screen.getByRole("tab", { name: "その他" })).toHaveTextContent(/^その他$/);
    await userEvent.click(screen.getByRole("tab", { name: "その他" }));
    expect(screen.getByText("フォローしていない人からの DM はありません")).toBeInTheDocument();
  });

  it("「その他」の会話を開いたときは「その他」のタブで始め、選んだ行を見せる", () => {
    seedWithStranger();
    renderAt(`/messages/${npubEncode(CAROL)}`, 1280);
    expect(screen.getByRole("tab", { name: /^その他/ })).toHaveAttribute("aria-selected", "true");
    expect(within(screen.getByRole("list")).getByRole("button", { current: true })).toHaveTextContent(
      "激安セール",
    );
  });

  it("フォローすると「フォロー中」に移る", () => {
    seedWithStranger();
    renderAt("/messages", 400);
    expect(rowButtons()).toHaveLength(2);
    act(() => useDm.setState({ follows: new Set([BOB, CAROL]) }));
    expect(rowButtons()).toHaveLength(3);
  });
});

describe("Compact", () => {
  it("行を押すと /messages/npub1… で会話を開き、「戻る」で一覧へ", async () => {
    seed();
    const router = renderAt("/messages", 400);
    await userEvent.click(rowButtons()[0]);
    expect(router.state.location.pathname).toBe(`/messages/${npubEncode(ALICE)}`);

    const conversation = screen.getByRole("region");
    expect(within(conversation).getByRole("heading", { name: ALICE.slice(0, 10) })).toBeInTheDocument();
    expect(within(conversation).getByText("こんにちは")).toBeInTheDocument();
    expect(within(conversation).getByText("やあ")).toBeInTheDocument();
    expect(within(conversation).queryByText("bob です")).not.toBeInTheDocument();
    expect(screen.queryByRole("list")).not.toBeInTheDocument();
    // [#600] Compact は「←」だけ。「✕」（選択解除）は Expanded だけ
    expect(screen.queryByRole("button", { name: "選択を解除" })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "戻る" }));
    expect(router.state.location.pathname).toBe("/messages");
    expect(rowButtons()).toHaveLength(2);
  });

  it("直接開いた会話の「戻る」は一覧へ置き換える", async () => {
    seed();
    const router = renderAt(`/messages/${npubEncode(ALICE)}`, 400);
    await userEvent.click(screen.getByRole("button", { name: "戻る" }));
    expect(router.state.location.pathname).toBe("/messages");
    expect(router.state.historyAction).toBe("REPLACE");
  });

  it("最新が下（DOM は新しい順）。自分の吹き出しと相手の吹き出しを分ける", () => {
    seed();
    renderAt(`/messages/${ALICE}`, 400);
    const texts = screen.getAllByText(/^(こんにちは|やあ|元気？)$/).map((e) => e.textContent);
    expect(texts).toEqual(["元気？", "やあ", "こんにちは"]);
  });

  it("相手を読めなければ「相手を読み取れません」", () => {
    renderAt("/messages/npub1broken", 400);
    expect(screen.getByText("相手を読み取れません")).toBeInTheDocument();
  });

  it("200 件より古いものは「さらに表示」で出す", async () => {
    useDm
      .getState()
      .upsertMessages(
        Array.from({ length: 201 }, (_, n) =>
          dm(`m${String(n).padStart(3, "0")}`, ALICE, ALICE, `msg ${n}`, n),
        ),
      );
    renderAt(`/messages/${npubEncode(ALICE)}`, 400);
    expect(screen.queryByText("msg 0")).not.toBeInTheDocument();
    expect(screen.getByText("msg 1")).toBeInTheDocument();
    await userEvent.click(screen.getByRole("button", { name: "さらに表示" }));
    expect(screen.getByText("msg 0")).toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "さらに表示" })).not.toBeInTheDocument();
  });
});

describe("Expanded", () => {
  it("未選択は「会話を選択」。行を押すと右に会話（履歴は置き換え）、選択中の行は aria-current", async () => {
    seed();
    const router = renderAt("/messages", 1400);
    expect(screen.getByText("会話を選択")).toBeInTheDocument();

    await userEvent.click(rowButtons()[1]);
    expect(router.state.location.pathname).toBe(`/messages/${npubEncode(BOB)}`);
    expect(router.state.historyAction).toBe("REPLACE");
    expect(rowButtons()[1]).toHaveAttribute("aria-current", "true");
    expect(rowButtons()[0]).not.toHaveAttribute("aria-current");
    expect(within(screen.getByRole("region")).getByText("bob です")).toBeInTheDocument();
    expect(screen.queryByText("会話を選択")).not.toBeInTheDocument();
    expect(screen.queryByRole("button", { name: "戻る" })).not.toBeInTheDocument();
  });

  it("[#600] ヘッダ右端に「✕」（選択解除）。押すと一覧はそのままプレースホルダへ戻る", async () => {
    seed();
    const router = renderAt(`/messages/${npubEncode(ALICE)}`, 1400);
    expect(within(screen.getByRole("region")).getByText("こんにちは")).toBeInTheDocument();

    await userEvent.click(screen.getByRole("button", { name: "選択を解除" }));
    expect(router.state.location.pathname).toBe("/messages");
    expect(router.state.historyAction).toBe("REPLACE");
    expect(screen.getByText("会話を選択")).toBeInTheDocument();
    expect(rowButtons()).toHaveLength(2);
  });
});

describe("[#957] ブロック", () => {
  it("ブロック中の相手の会話は一覧に出さない", () => {
    seed();
    setPendingBlocks(new Set([BOB]));
    renderAt("/messages", 400);
    const rows = rowButtons();
    expect(rows).toHaveLength(1);
    expect(rows[0]).toHaveTextContent("元気？");
    expect(screen.queryByText("bob です")).not.toBeInTheDocument();
  });

  it("Compact: 開いている会話の相手をブロックしたら閉じて一覧へ戻る", async () => {
    seed();
    const router = renderAt("/messages", 400);
    await userEvent.click(rowButtons()[1]);
    expect(router.state.location.pathname).toBe(`/messages/${npubEncode(BOB)}`);

    act(() => setPendingBlocks(new Set([BOB])));
    expect(router.state.location.pathname).toBe("/messages");
    expect(screen.queryByRole("region")).not.toBeInTheDocument();
    expect(rowButtons()).toHaveLength(1);
  });

  it("Expanded: 開いている会話の相手をブロックしたら未選択（「会話を選択」）に戻る", () => {
    seed();
    const router = renderAt(`/messages/${npubEncode(ALICE)}`, 1400);
    expect(within(screen.getByRole("region")).getByText("こんにちは")).toBeInTheDocument();

    act(() => setPendingBlocks(new Set([ALICE])));
    expect(router.state.location.pathname).toBe("/messages");
    expect(router.state.historyAction).toBe("REPLACE");
    expect(screen.getByText("会話を選択")).toBeInTheDocument();
    expect(rowButtons()).toHaveLength(1);
  });
});

describe("新しい会話", () => {
  beforeEach(() => {
    installDialogPolyfill();
  });

  function openDialog() {
    return userEvent.click(screen.getByRole("button", { name: "新しいメッセージを送る" }));
  }

  function field() {
    return within(screen.getByRole("dialog", { name: "新しいメッセージ" })).getByPlaceholderText(
      "npub または hex",
    );
  }

  function openButton() {
    return screen.getByRole("button", { name: "開く" });
  }

  it("不正な入力（空・壊れた npub・nprofile・63 桁の hex）では「開く」を押せない", async () => {
    renderAt("/messages", 400);
    await openDialog();
    expect(openButton()).toBeDisabled();
    for (const value of ["npub1broken", nprofileEncode({ pubkey: ALICE }), "a".repeat(63), "not a key"]) {
      await userEvent.clear(field());
      await userEvent.type(field(), value);
      expect(openButton()).toBeDisabled();
    }
  });

  it("npub で /messages/npub1… を開く（まだ会話の無い相手は空の会話 + 入力欄）", async () => {
    const router = renderAt("/messages", 400);
    await openDialog();
    await userEvent.type(field(), npubEncode(ALICE));
    await userEvent.click(openButton());

    expect(router.state.location.pathname).toBe(`/messages/${npubEncode(ALICE)}`);
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();
    expect(screen.getByRole("textbox", { name: "メッセージ" })).toBeInTheDocument();
  });

  it("hex（大文字も可）でも開ける。「キャンセル」で閉じる", async () => {
    const router = renderAt("/messages", 1400);
    await openDialog();
    await userEvent.click(screen.getByRole("button", { name: "キャンセル" }));
    expect(screen.queryByRole("dialog")).not.toBeInTheDocument();

    await openDialog();
    await userEvent.type(field(), ` ${BOB.toUpperCase()} `);
    await userEvent.click(openButton());
    expect(router.state.location.pathname).toBe(`/messages/${npubEncode(BOB)}`);
  });

  it("parsePeerInput: npub / 64 桁の hex だけ", () => {
    expect(parsePeerInput(npubEncode(ALICE))).toBe(ALICE);
    expect(parsePeerInput(ALICE.toUpperCase())).toBe(ALICE);
    expect(parsePeerInput(nprofileEncode({ pubkey: ALICE }))).toBeNull();
    expect(parsePeerInput("")).toBeNull();
  });
});

describe("未読", () => {
  it("一覧の行の右端に未読数（aria-label に「未読 N 件」）。0 なら出さず、100 以上は 99+", () => {
    useDmSeen.setState({ first: 0, peers: { [BOB]: 1_700_000_050 } });
    seed();
    renderAt("/messages", 400);
    const [alice, bob] = rowButtons();
    // 自分の発言（やあ）は数えない
    expect(alice).toHaveAccessibleName(`${ALICE.slice(0, 10)}（未読 2 件） 元気？`);
    expect(alice).toHaveTextContent(/2$/);
    expect(bob).not.toHaveAttribute("aria-label");
    expect(bob).not.toHaveTextContent(/\d$/);

    act(() =>
      useDm
        .getState()
        .upsertMessages(
          Array.from({ length: 150 }, (_, n) => dm(`b${n + 2}`, BOB, BOB, `bob ${n}`, 1_700_001_000 + n)),
        ),
    );
    expect(rowButtons()[0]).toHaveAccessibleName(`${BOB.slice(0, 10)}（未読 150 件） bob 149`);
    expect(rowButtons()[0]).toHaveTextContent(/99\+$/);
  });

  it("会話を開くとその相手の未読だけが 0 になり、他の相手は残る。開いている間に届いた発言も未読にしない", async () => {
    useDmSeen.setState({ first: 0 });
    seed();
    renderAt("/messages", 1400);
    await userEvent.click(rowButtons()[0]);

    const [alice, bob] = rowButtons();
    expect(alice).not.toHaveAttribute("aria-label");
    expect(bob).toHaveAccessibleName(/（未読 1 件）/);
    expect(localStorage.getItem(`nostrism.dm.seen.${ME}`)).toContain(ALICE);

    // 相手の時計が進んでいても既読になる
    const future = Math.floor(Date.now() / 1000) + 3_600;
    act(() => useDm.getState().upsertMessages([dm("a4", ALICE, ALICE, "未来から", future)]));
    expect(within(screen.getByRole("region")).getByText("未来から")).toBeInTheDocument();
    expect(rowButtons()[0]).not.toHaveAttribute("aria-label");
    expect(useDmSeen.getState().peers[ALICE]).toBe(future);
    expect(rowButtons()[1]).toHaveAccessibleName(/（未読 1 件）/);
  });
});
