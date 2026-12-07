import { addSeenRelay } from "applesauce-core/helpers/relays";
import type { NostrEvent } from "nostr-tools/pure";
import { afterEach, describe, expect, it, vi } from "vitest";
import {
  type Ctx,
  followsFilterFor,
  INDEXER_RELAYS,
  matchesSearch,
  mixViewsFor,
  outboxAuthorsFor,
  requestFor,
  requestGroups,
  SEARCH_RELAYS,
  seenOnColumnRelays,
  splitAuthors,
  viewFor,
} from "./columnRequest";
import { buildColumn, buildJapaneseColumn, type ColumnSpec, DEFAULT_COLUMNS } from "./columns";

const ME = "3bf0c63fcb93463407af97a5e5ee64fa883d107ef9e558472c4eb9aaaefa459d";
const FOLLOW = "82341f882b6eabcd2ba7f1ef90aad961cf074af15b9ef44a09f9d2a8fbfbe6a2";
const RELAYS = ["wss://relay.example"];
const NONE: ReadonlySet<string> = new Set();

function ctx(overrides: Partial<Ctx> = {}): Ctx {
  return { me: ME, follows: null, relays: RELAYS, ...overrides };
}

function build(...args: Parameters<typeof buildColumn>): ColumnSpec {
  const spec = buildColumn(...args);
  if (!spec) throw new Error("buildColumn returned null");
  return spec;
}

function note(overrides: Partial<NostrEvent>): NostrEvent {
  return { id: "x", pubkey: FOLLOW, created_at: 0, kind: 1, tags: [], content: "", sig: "", ...overrides };
}

/** relays から届いた投稿（applesauce が受信時に付ける「届いたリレー」の印を付ける） */
function noteFrom(relays: string[], overrides: Partial<NostrEvent> = {}): NostrEvent {
  const event = note(overrides);
  for (const relay of relays) addSeenRelay(event, relay);
  return event;
}

const [following, hashtag, notif] = DEFAULT_COLUMNS;

describe("requestFor", () => {
  it("フォロー中: authors = フォロー + 自分。kind:3 未受信・0 件でもログイン中は自分の分を取り、リレー新着へは広げない（#583）。通知・自分のリアクションも一緒に取る（#522）", () => {
    const mix = [
      { kinds: [1, 6, 16, 7, 9735, 1111], "#p": [ME], limit: 200 },
      { kinds: [7], authors: [ME], limit: 100 },
    ];
    const mineOnly = {
      relays: RELAYS,
      filters: [{ kinds: [1, 6, 16, 5, 1111, 42], authors: [ME], limit: 100 }, ...mix],
    };
    // kind:3 未受信（null）とフォロー 0 件は、ネイティブ subscribeFollowing の withMe と同じく自分だけ
    expect(requestFor(following, ctx())).toEqual(mineOnly);
    expect(requestFor(following, ctx({ follows: [] }))).toEqual(mineOnly);
    expect(requestFor(following, ctx({ follows: [FOLLOW, ME] }))).toEqual({
      relays: RELAYS,
      filters: [{ kinds: [1, 6, 16, 5, 1111, 42], authors: [FOLLOW, ME], limit: 100 }, ...mix],
    });
    // 未ログインは投稿だけ
    expect(requestFor(following, ctx({ me: null, follows: [FOLLOW] }))).toEqual({
      relays: RELAYS,
      filters: [{ kinds: [1, 6, 16, 5, 1111, 42], authors: [FOLLOW], limit: 100 }],
    });
    // 未ログインでフォローも無いなら REQ を出さない
    expect(requestFor(following, ctx({ me: null, follows: null }))).toBeNull();
  });

  it("mixViewsFor: フォロー中カラムだけ、通知（自分の発行は除く）と自分のリアクションを読む。未ログインは null", () => {
    const views = mixViewsFor("FOLLOWING", ME);
    expect(views?.notifications.filters).toEqual([{ kinds: [1, 6, 16, 7, 9735, 1111], "#p": [ME] }]);
    expect(views?.notifications.predicate?.(note({ pubkey: ME }))).toBe(false);
    expect(views?.notifications.predicate?.(note({ pubkey: FOLLOW }))).toBe(true);
    expect(views?.myReactions.filters).toEqual([{ kinds: [7], authors: [ME] }]);
    expect(mixViewsFor("FOLLOWING", null)).toBeNull();
    expect(mixViewsFor("NOTIFICATIONS", ME)).toBeNull();
  });

  it("通知: 自分宛て（#p）の 6 種を 200 件。未ログインなら張らない", () => {
    expect(requestFor(notif, ctx())).toEqual({
      relays: RELAYS,
      filters: [{ kinds: [1, 6, 16, 7, 9735, 1111], "#p": [ME], limit: 200 }],
    });
    expect(requestFor(notif, ctx({ me: null }))).toBeNull();
  });

  it("ハッシュタグ・ふぁぼ欄", () => {
    expect(requestFor(hashtag, ctx())).toEqual({
      relays: RELAYS,
      filters: [{ kinds: [1], "#t": ["nostr"], limit: 100 }],
    });
    expect(requestFor(build("FAVS", {}, NONE, 1), ctx())).toEqual({
      relays: RELAYS,
      filters: [{ kinds: [7], authors: [ME], limit: 100 }],
    });
  });

  it("キーワード・タグ: 検索リレーへ 1 語 1 フィルタ + #t を 300 件", () => {
    const search = build("SEARCH", { text: "rally Nostr #wrc" }, NONE, 1);
    expect(requestFor(search, ctx())).toEqual({
      relays: SEARCH_RELAYS,
      filters: [
        { kinds: [1], search: "rally", limit: 300 },
        { kinds: [1], search: "Nostr", limit: 300 },
        { kinds: [1], "#t": ["wrc"], limit: 300 },
      ],
    });
  });

  it("配信先リレーを指定したグローバルはそのリレーだけ、DM は張らない", () => {
    const global = build("GLOBAL", { relays: ["wss://yabu.me"] }, NONE, 1);
    expect(requestFor(global, ctx())).toEqual({
      relays: ["wss://yabu.me"],
      filters: [{ kinds: [1], limit: 100 }],
    });
    expect(requestFor({ ...following, kind: "DM" }, ctx())).toBeNull();
  });
});

describe("viewFor", () => {
  it("通知: カラムの種別（filter.kinds）に関わらず 6 種を読み、自分の投稿を落とす。未ログインなら読まない", () => {
    for (const kinds of [[1], [1, 7, 9735]]) {
      const view = viewFor({ ...notif, filter: { ...notif.filter, kinds } }, ctx());
      expect(view.filters).toEqual([{ kinds: [1, 6, 16, 7, 9735, 1111], "#p": [ME] }]);
      expect(view.predicate?.(note({ pubkey: ME }))).toBe(false);
      expect(view.predicate?.(note({ pubkey: FOLLOW }))).toBe(true);
    }
    expect(viewFor(notif, ctx({ me: null }))).toEqual({ filters: [] });
  });

  it("[#1135] 通知・フォロー中に混ぜる通知: kind:7 は最後の p が自分のものだけ（自分の投稿でないものへのリアクションを出さない）", () => {
    const OTHER = "c".repeat(64);
    const target = ["e", "f".repeat(64)];
    // Bob が私に返信し、Alice がその返信にリアクション（対象の p タグを写すクライアント）: p に私がいるが、最後の p は Bob
    const toOther = note({ kind: 7, tags: [target, ["p", ME], ["p", OTHER]] });
    const toMe = note({ kind: 7, tags: [target, ["p", OTHER], ["p", ME]] });
    const mention = note({ kind: 1, tags: [target, ["p", ME], ["p", OTHER]] });
    for (const predicate of [
      viewFor(notif, ctx()).predicate,
      mixViewsFor("FOLLOWING", ME)?.notifications.predicate,
    ]) {
      expect(predicate?.(toOther)).toBe(false);
      expect(predicate?.(toMe)).toBe(true);
      // kind:7 以外は p に自分がいれば出す
      expect(predicate?.(mention)).toBe(true);
    }
  });

  it("キーワード・タグ: 本文を大文字小文字を無視して照合し、t タグでも拾う", () => {
    const view = viewFor(build("SEARCH", { text: "Rally #wrc" }, NONE, 1), ctx());
    expect(view.filters).toEqual([{ kinds: [1] }]);
    expect(view.predicate?.(note({ content: "WRC RALLY Japan" }))).toBe(true);
    expect(view.predicate?.(note({ content: "no match", tags: [["t", "wrc"]] }))).toBe(true);
    expect(view.predicate?.(note({ content: "no match", tags: [["t", "other"]] }))).toBe(false);
  });

  it("フォロー中は kind:5 を含めず、ハッシュタグは #t で読む", () => {
    expect(viewFor(following, ctx({ follows: [FOLLOW] })).filters).toEqual([
      { kinds: [1, 6, 16, 1111, 42], authors: [FOLLOW, ME] },
    ]);
    expect(viewFor(hashtag, ctx()).filters).toEqual([{ kinds: [1], "#t": ["nostr"] }]);
  });

  it("フォロー中: 表示も REQ と同じ authors。未ログインでフォローも無ければストアからも読まない（#583）", () => {
    expect(viewFor(following, ctx()).filters).toEqual([{ kinds: [1, 6, 16, 1111, 42], authors: [ME] }]);
    expect(viewFor(following, ctx({ follows: [] })).filters).toEqual([
      { kinds: [1, 6, 16, 1111, 42], authors: [ME] },
    ]);
    expect(viewFor(following, ctx({ me: null, follows: null })).filters).toEqual([]);
  });

  it("[#796] フォロー中はパブリックチャットの発言（kind:42）も読み、チャンネルの分からない発言は出さない", () => {
    const view = viewFor(following, ctx({ follows: [FOLLOW] }));
    expect(view.filters[0].kinds).toContain(42);
    expect(view.predicate?.(note({ kind: 42, tags: [["e", "f".repeat(64), "", "root"]] }))).toBe(true);
    expect(view.predicate?.(note({ kind: 42, tags: [["e", "f".repeat(64)]] }))).toBe(true);
    expect(view.predicate?.(note({ kind: 42, tags: [] }))).toBe(false);
    expect(view.predicate?.(note({ kind: 42, tags: [["e", "f".repeat(64), "", "mention"]] }))).toBe(false);
    expect(view.predicate?.(note({ kind: 1 }))).toBe(true);
  });

  it("[#1119] ハッシュタグ: 大文字まじりで作っても、REQ と表示は同じ小文字のタグになる", () => {
    const upper = build("HASHTAG", { text: "#Nostr" }, NONE, 1);
    expect(upper.filter.hashtags).toEqual(["nostr"]);
    expect(viewFor(upper, ctx()).filters).toEqual([{ kinds: [1], "#t": ["nostr"] }]);
    expect(requestFor(upper, ctx())).toEqual({
      relays: RELAYS,
      filters: [{ kinds: [1], "#t": ["nostr"], limit: 100 }],
    });
  });

  it("[#1119] 保存済みの大文字まじりのハッシュタグカラムも、REQ と表示は同じ小文字のタグになる", () => {
    // 直す前に作ったカラム・ネイティブから同期したカラム（filter に入力のままのタグが入っている）
    const saved: ColumnSpec = { ...hashtag, filter: { ...hashtag.filter, hashtags: ["Nostr"] } };
    expect(requestFor(saved, ctx())?.filters).toEqual([{ kinds: [1], "#t": ["nostr"], limit: 100 }]);
    expect(viewFor(saved, ctx()).filters).toEqual([{ kinds: [1], "#t": ["nostr"] }]);
  });

  it("[#1119] 保存済みの大文字まじりのキーワード・タグも、REQ と表示は同じ小文字のタグになる", () => {
    const base = build("SEARCH", { text: "rally #wrc" }, NONE, 1);
    const saved: ColumnSpec = { ...base, filter: { ...base.filter, hashtags: ["WRC"] } };
    expect(requestFor(saved, ctx())?.filters).toEqual([
      { kinds: [1], search: "rally", limit: 300 },
      { kinds: [1], "#t": ["wrc"], limit: 300 },
    ]);
    const view = viewFor(saved, ctx());
    expect(view.predicate?.(note({ content: "no match", tags: [["t", "wrc"]] }))).toBe(true);
    // タグだけ（words なし）は toProtocol を通る
    const tagsOnly: ColumnSpec = { ...base, filter: { ...base.filter, words: [], hashtags: ["A", "b"] } };
    expect(requestFor(tagsOnly, ctx())?.filters).toEqual([{ kinds: [1], "#t": ["a", "b"], limit: 100 }]);
    expect(viewFor(tagsOnly, ctx()).filters).toEqual([{ kinds: [1], "#t": ["a", "b"] }]);
  });

  it("タグだけのキーワード・タグ: 自分のリレーへ #t を 100 件、表示は全タグの OR", () => {
    const tags = build("SEARCH", { text: "#a #B" }, NONE, 1);
    expect(requestFor(tags, ctx())).toEqual({
      relays: RELAYS,
      filters: [{ kinds: [1], "#t": ["a", "b"], limit: 100 }],
    });
    expect(viewFor(tags, ctx()).filters).toEqual([{ kinds: [1], "#t": ["a", "b"] }]);
  });

  it("グローバル（リレー指定なし）は自分のリレーへ kind:1 を 100 件、表示は手元の kind:1 全部", () => {
    const global = build("GLOBAL", {}, NONE, 1);
    expect(requestFor(global, ctx())).toEqual({ relays: RELAYS, filters: [{ kinds: [1], limit: 100 }] });
    expect(viewFor(global, ctx()).filters).toEqual([{ kinds: [1] }]);
  });
});

describe("matchesSearch", () => {
  it("空白で区切った語をすべて本文が含めば表示する（大文字小文字は無視、#tag は t タグでも可）", () => {
    expect(matchesSearch(note({ content: "Nostr Relay の話" }), "nostr RELAY")).toBe(true);
    expect(matchesSearch(note({ content: "nostr の話", tags: [["t", "WRC"]] }), "nostr #wrc")).toBe(true);
    // 旧形式（search だけの GLOBAL）のカラムは、この一致でストアから絞る
    const legacy: ColumnSpec = {
      ...following,
      kind: "GLOBAL",
      filter: { ...following.filter, search: "Nostr relay" },
    };
    const view = viewFor(legacy, ctx());
    expect(view.filters).toEqual([{ kinds: [1] }]);
    expect(view.predicate?.(note({ content: "nostr relay" }))).toBe(true);
    expect(view.predicate?.(note({ content: "nostr only" }))).toBe(false);
  });

  it("1 語でも含まなければ表示しない", () => {
    expect(matchesSearch(note({ content: "nostr の話" }), "nostr relay")).toBe(false);
    expect(matchesSearch(note({ content: "nostr の話", tags: [["t", "other"]] }), "nostr #wrc")).toBe(false);
  });

  it("key:value の語（NIP-50 の拡張オプション）は無視する", () => {
    expect(matchesSearch(note({ content: "nostr の話" }), "nostr include:spam language:ja")).toBe(true);
    expect(matchesSearch(note({ content: "何か" }), "include:spam")).toBe(true);
  });
});

describe("ステータス（#767）", () => {
  const NOW = 1_791_283_000;
  const FOLLOW2 = "f".repeat(64);
  const status = build("STATUS", {}, NONE, NOW);

  afterEach(() => {
    vi.useRealTimers();
  });

  it("requestFor: フォロー + 自分の general / music を、30 日以内・500 件まで read リレーへ。outbox は張らない", () => {
    vi.useFakeTimers({ now: NOW * 1000 });
    expect(requestFor(status, ctx({ follows: [FOLLOW, FOLLOW2] }))).toEqual({
      relays: RELAYS,
      filters: [
        {
          kinds: [30315],
          authors: [FOLLOW, FOLLOW2, ME],
          "#d": ["general", "music"],
          since: NOW - 30 * 86400,
          limit: 500,
        },
      ],
    });
    expect(outboxAuthorsFor(status)).toBeNull();
  });

  it("requestFor: フォローも自分も無ければ REQ を張らない。ログイン中なら kind:3 未受信でも自分の分を取る", () => {
    expect(requestFor(status, ctx({ me: null, follows: null }))).toBeNull();
    expect(requestFor(status, ctx({ me: null, follows: [] }))).toBeNull();
    expect(requestFor(status, ctx({ follows: null }))?.filters[0].authors).toEqual([ME]);
  });

  it("viewFor: REQ と同じ authors・d で読み、空・期限切れ・未定義の d は落とす", () => {
    vi.useFakeTimers({ now: NOW * 1000 });
    const view = viewFor(status, ctx({ follows: [FOLLOW] }));
    expect(view.filters).toEqual([{ kinds: [30315], authors: [FOLLOW, ME], "#d": ["general", "music"] }]);
    const base = { kind: 30315, created_at: NOW - 60 };
    const keep = view.predicate ?? (() => true);
    expect(keep(note({ ...base, tags: [["d", "music"]], content: "曲" }))).toBe(true);
    expect(keep(note({ ...base, tags: [["d", "general"]], content: " " }))).toBe(false);
    expect(keep(note({ ...base, tags: [["d", "presence"]], content: "x" }))).toBe(false);
    expect(
      keep(
        note({
          ...base,
          tags: [
            ["d", "general"],
            ["expiration", String(NOW - 1)],
          ],
          content: "x",
        }),
      ),
    ).toBe(false);
    expect(viewFor(status, ctx({ me: null, follows: null })).filters).toEqual([]);
  });
});

describe("outboxAuthorsFor", () => {
  it("著者 1〜3 人のカラムはその著者（重複は除く）、4 人以上は対象外", () => {
    const profile = build("PROFILE", { text: FOLLOW }, NONE, 1);
    expect(outboxAuthorsFor(profile)).toEqual([FOLLOW]);
    expect(
      outboxAuthorsFor({ ...profile, filter: { ...profile.filter, authors: [FOLLOW, FOLLOW] } }),
    ).toEqual([FOLLOW]);
    const four = ["1", "2", "3", "4"].map((c) => c.repeat(64));
    expect(outboxAuthorsFor({ ...profile, filter: { ...profile.filter, authors: four } })).toBeNull();
  });

  it("フォロー中・通知・ふぁぼ欄、relays 指定・単語検索、著者の無いカラムは対象外", () => {
    const favs = build("FAVS", {}, NONE, 1);
    expect(outboxAuthorsFor(following)).toBeNull();
    expect(outboxAuthorsFor(notif)).toBeNull();
    expect(outboxAuthorsFor(favs)).toBeNull();
    const withAuthor = (spec: ColumnSpec) => ({ ...spec, filter: { ...spec.filter, authors: [FOLLOW] } });
    expect(outboxAuthorsFor(withAuthor(build("GLOBAL", { relays: ["wss://yabu.me"] }, NONE, 1)))).toBeNull();
    expect(outboxAuthorsFor(withAuthor(build("SEARCH", { text: "rally" }, NONE, 1)))).toBeNull();
    expect(outboxAuthorsFor(hashtag)).toBeNull();
  });

  it("INDEXER_RELAYS はネイティブと同じ 5 件・同じ順", () => {
    expect(INDEXER_RELAYS).toEqual([
      "wss://purplepag.es",
      "wss://relay.nostr.band",
      "wss://relay.damus.io",
      "wss://nos.lol",
      "wss://relay.primal.net",
    ]);
  });
});

describe("「日本語」カラム（#1037）", () => {
  const japanese = buildJapaneseColumn(NONE, 1);
  const STRANGER = "a".repeat(64);

  it("requestFor: 既定のリレー 2 つへ kind:1 を 100 件（言語の条件はリレーへ送らない）", () => {
    expect(requestFor(japanese, ctx())).toEqual({
      relays: ["wss://r.kojira.io", "wss://yabu.me"],
      filters: [{ kinds: [1], limit: 100 }],
    });
  });

  it("followsFilterFor: フォロー中の人の kind:1 を読むリレーへ張る。フォローが無い・対象外のカラムは張らない", () => {
    expect(followsFilterFor(japanese, ctx({ follows: [FOLLOW] }))).toEqual({
      kinds: [1],
      authors: [FOLLOW],
      limit: 100,
    });
    expect(followsFilterFor(japanese, ctx({ follows: null }))).toBeNull();
    expect(followsFilterFor(japanese, ctx({ follows: [] }))).toBeNull();
    const plain = build("GLOBAL", { relays: ["wss://yabu.me"] }, NONE, 1);
    expect(followsFilterFor(plain, ctx({ follows: [FOLLOW] }))).toBeNull();
    expect(followsFilterFor(following, ctx({ follows: [FOLLOW] }))).toBeNull();
  });

  it("viewFor: 指定リレーから届いたかなを含む投稿と、フォロー中の人の投稿（かなが無くても・どのリレーからでも）を出す", () => {
    const view = viewFor(japanese, ctx({ follows: [FOLLOW] }));
    expect(view.filters).toEqual([{ kinds: [1] }]);
    expect(view.bySeenRelay).toBe(true);
    const shown = (e: NostrEvent) => view.predicate?.(e) ?? true;
    const yabu = ["wss://yabu.me/"];
    expect(shown(noteFrom(yabu, { pubkey: STRANGER, content: "おはようございます" }))).toBe(true);
    expect(shown(noteFrom(["wss://r.kojira.io/"], { pubkey: STRANGER, content: "NOSTR ノ ススメ" }))).toBe(
      true,
    );
    expect(shown(noteFrom(yabu, { pubkey: STRANGER, content: "ー" }))).toBe(true);
    expect(shown(noteFrom(yabu, { pubkey: STRANGER, content: "good morning" }))).toBe(false);
    expect(shown(noteFrom(yabu, { pubkey: STRANGER, content: "今天天气很好" }))).toBe(false);
    // [#1092] ほかのカラムが別のリレーから受け取った投稿は、かなを含んでいても出さない
    expect(shown(noteFrom(["wss://relay.example/"], { pubkey: STRANGER, content: "こんばんは" }))).toBe(
      false,
    );
    expect(shown(note({ pubkey: STRANGER, content: "こんばんは" }))).toBe(false);
    // フォロー中の人の投稿は読むリレーへも張っているので、どのリレーから届いても出す
    expect(
      shown(noteFrom(["wss://relay.example/"], { pubkey: FOLLOW, content: "hello from a friend" })),
    ).toBe(true);
  });

  it("viewFor: フォローが未取得・フォローを含めない条件なら、かなを含む投稿だけ", () => {
    const shownWith = (spec: ColumnSpec, c: Ctx) => (e: NostrEvent) =>
      viewFor(spec, c).predicate?.(e) ?? true;
    const english = note({ pubkey: FOLLOW, content: "hello" });
    expect(shownWith(japanese, ctx({ follows: null }))(english)).toBe(false);
    const noFollows = { ...japanese, filter: { ...japanese.filter, withFollows: false } };
    expect(shownWith(noFollows, ctx({ follows: [FOLLOW] }))(english)).toBe(false);
    expect(
      shownWith(
        noFollows,
        ctx({ follows: [FOLLOW] }),
      )(noteFrom(["wss://yabu.me/"], { content: "こんにちは" })),
    ).toBe(true);
  });
});

describe("リレーを指定したグローバルは、指定したリレーから届いた投稿だけを出す（#1092）", () => {
  const scoped = build("GLOBAL", { relays: ["wss://yabu.me", "wss://r.kojira.io/"] }, NONE, 1);

  it("viewFor: 指定したリレーのどれかから届いた投稿だけ。URL の末尾の / は問わない", () => {
    const view = viewFor(scoped, ctx({ follows: [FOLLOW] }));
    expect(view.filters).toEqual([{ kinds: [1] }]);
    expect(view.bySeenRelay).toBe(true);
    const shown = (e: NostrEvent) => view.predicate?.(e) ?? true;
    expect(shown(noteFrom(["wss://yabu.me/"]))).toBe(true);
    expect(shown(noteFrom(["wss://yabu.me"]))).toBe(true);
    expect(shown(noteFrom(["wss://r.kojira.io"]))).toBe(true);
    // ほかのカラム（フォロー中など）が読むリレーから受け取った投稿。フォロー中の人のものでも出さない
    expect(shown(noteFrom(["wss://relay.example/"]))).toBe(false);
    expect(shown(noteFrom(["wss://relay.example/"], { pubkey: FOLLOW }))).toBe(false);
    // どこから届いたか分からない投稿（自分が発行した直後など）は出さない
    expect(shown(note({}))).toBe(false);
    // 先に別のリレーから届き、あとから指定リレーからも届いた投稿は出す
    expect(shown(noteFrom(["wss://relay.example/", "wss://yabu.me/"]))).toBe(true);
  });

  it("seenOnColumnRelays: リレーを指定していないカラム・語句で探すカラム・グローバル以外は絞らない", () => {
    expect(seenOnColumnRelays(scoped)).not.toBeNull();
    expect(seenOnColumnRelays(build("GLOBAL", {}, NONE, 1))).toBeNull();
    expect(seenOnColumnRelays(hashtag)).toBeNull();
    expect(seenOnColumnRelays(following)).toBeNull();
    // 語句で探すカラムは検索用のリレーへ投げる（requestFor）ので、リレー指定で絞ると何も出なくなる
    const words = { ...scoped, filter: { ...scoped.filter, words: ["nostr"] } };
    const search = { ...scoped, filter: { ...scoped.filter, search: "nostr" } };
    expect(seenOnColumnRelays(words)).toBeNull();
    expect(seenOnColumnRelays(search)).toBeNull();
    expect(requestFor(words, ctx())?.relays).toBe(SEARCH_RELAYS);
    expect(requestFor(search, ctx())?.relays).toBe(SEARCH_RELAYS);
    expect(viewFor(words, ctx()).bySeenRelay).toBeUndefined();
    expect(viewFor(search, ctx()).bySeenRelay).toBeUndefined();
  });

  it("リレーを指定していないグローバルは今までどおり（predicate なしで kind:1 全部）", () => {
    expect(viewFor(build("GLOBAL", {}, NONE, 1), ctx({ follows: [FOLLOW] }))).toEqual({
      filters: [{ kinds: [1] }],
    });
  });
});

describe("[#1114] authors の多いフィルタを分ける", () => {
  const authors = Array.from({ length: 1_201 }, (_, i) => i.toString(16).padStart(64, "0"));

  it("splitAuthors: 500 人を超えたら 500 人ずつ（ほかの条件は同じ）。超えなければ元のフィルタのまま", () => {
    const filter = { kinds: [1], authors, limit: 100 };
    expect(splitAuthors(filter)).toEqual([
      { kinds: [1], authors: authors.slice(0, 500), limit: 100 },
      { kinds: [1], authors: authors.slice(500, 1_000), limit: 100 },
      { kinds: [1], authors: authors.slice(1_000), limit: 100 },
    ]);
    const small = { kinds: [1], authors: authors.slice(0, 500), limit: 100 };
    expect(splitAuthors(small)).toEqual([small]);
    expect(splitAuthors(small)[0]).toBe(small);
    const none = { kinds: [1], "#t": ["nostr"], limit: 100 };
    expect(splitAuthors(none)[0]).toBe(none);
  });

  it("requestGroups: 分けないフィルタは 1 つの REQ にまとめ、分けたフィルタは 1 つずつ別の REQ にする", () => {
    const notif = { kinds: [7], "#p": [ME], limit: 200 };
    const mine = { kinds: [7], authors: [ME], limit: 100 };
    expect(requestGroups([notif, mine])).toEqual([[notif, mine]]);
    expect(requestGroups([])).toEqual([]);

    const big = { kinds: [30315], authors, limit: 500 };
    expect(requestGroups([big])).toEqual([
      [{ kinds: [30315], authors: authors.slice(0, 500), limit: 500 }],
      [{ kinds: [30315], authors: authors.slice(500, 1_000), limit: 500 }],
      [{ kinds: [30315], authors: authors.slice(1_000), limit: 500 }],
    ]);
    expect(requestGroups([notif, big])).toHaveLength(4);
    expect(requestGroups([notif, big])[0]).toEqual([notif]);
  });
});
