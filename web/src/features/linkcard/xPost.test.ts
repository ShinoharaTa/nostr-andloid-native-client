import { expect, it } from "vitest";
import {
  canonicalPostUrl,
  dateFromOembedHtml,
  handleFromUrl,
  isPostUrl,
  isProfileImage,
  isXShell,
  isXUrl,
  ogpFromOembed,
  parseTitle,
  profileUrl,
  textFromOembedHtml,
  xPostFrom,
} from "./xPost";

// ネイティブ XPostTest の移植
const url = "https://x.com/jack/status/20";

it("post_urls_are_detected_in_their_variants", () => {
  for (const u of [
    "https://x.com/jack/status/20",
    "https://twitter.com/jack/status/20",
    "https://mobile.twitter.com/jack/status/20",
    "https://www.x.com/jack/status/20?s=20&t=abc",
    "https://x.com/jack/statuses/20",
  ]) {
    expect(isPostUrl(u), u).toBe(true);
  }
  for (const u of [
    "https://x.com/jack",
    "https://x.com/home",
    "https://x.com/i/spaces/1abc",
    "https://example.com/x.com/jack/status/20",
  ]) {
    expect(isPostUrl(u), u).toBe(false);
  }
});

it("title_is_parsed_in_english_and_japanese_forms", () => {
  expect(parseTitle("jack (@jack) on X")).toEqual(["jack", "jack"]);
  expect(parseTitle("Barack Obama (@BarackObama) on Twitter")).toEqual(["Barack Obama", "BarackObama"]);
  expect(parseTitle("jack (@jack) / X")).toEqual(["jack", "jack"]);
  expect(parseTitle("Xユーザーの極上のスイーツ（@sweetroad5）さん")).toEqual([
    "極上のスイーツ",
    "sweetroad5",
  ]);
  // 名前に括弧や記号が入っていてもハンドルで区切る。
  expect(parseTitle("Xユーザーの𝓜ᒼᑋªⁿ✨ (bot)（@makimakiia）さん")).toEqual(["𝓜ᒼᑋªⁿ✨ (bot)", "makimakiia"]);
  expect(parseTitle("X")).toBeNull();
  expect(parseTitle("Log in to X")).toBeNull();
});

it("builds_card_with_photo_from_ogp", () => {
  const p = xPostFrom(url, {
    url,
    title: "Xユーザーの極上のスイーツ（@sweetroad5）さん",
    description: "新発売されます✨\nhttps://t.co/jg6oWf2wRo",
    image: "https://pbs.twimg.com/media/abc.jpg",
    siteName: "X",
  });
  expect(p?.name).toBe("極上のスイーツ");
  expect(p?.handle).toBe("sweetroad5");
  expect(p?.text).toBe("新発売されます✨\nhttps://t.co/jg6oWf2wRo");
  expect(p?.image).toBe("https://pbs.twimg.com/media/abc.jpg");
  expect(p?.avatar).toBeNull();
});

it("profile_image_becomes_avatar_not_photo", () => {
  const p = xPostFrom(url, {
    url,
    title: "jack (@jack) on X",
    description: "just setting up my twttr",
    image: "https://pbs.twimg.com/profile_images/1/azNjKOSH_400x400.jpg",
  });
  expect(p?.image).toBeNull();
  expect(p?.avatar).toBe("https://pbs.twimg.com/profile_images/1/azNjKOSH_400x400.jpg");
});

it("falls_back_to_handle_from_url_when_title_is_unreadable", () => {
  const p = xPostFrom(url, { url, title: "X", description: "hello" });
  expect(p?.name).toBeNull();
  expect(p?.handle).toBe("jack");
  expect(handleFromUrl("https://twitter.com/Foo_1/status/9")).toBe("Foo_1");
});

it("date_is_read_from_oembed_html_in_both_languages", () => {
  const ja =
    '<blockquote class="twitter-tweet"><p lang="ja" dir="ltr">新発売 <a href="https://t.co/x">pic.twitter.com/x</a></p>&mdash; 極上のスイーツ (@sweetroad5) <a href="https://twitter.com/sweetroad5/status/2106722627310284812?ref_src=twsrc%5Etfw">2026年10月4日</a></blockquote>\n';
  expect(dateFromOembedHtml(ja)).toBe("2026年10月4日");
  const en =
    '<blockquote class="twitter-tweet"><p>just setting up my twttr</p>&mdash; jack (@jack) <a href="https://twitter.com/jack/status/20?ref_src=twsrc%5Etfw">March 21, 2006</a></blockquote>';
  expect(dateFromOembedHtml(en)).toBe("March 21, 2006");
  expect(dateFromOembedHtml("<p>no blockquote</p>")).toBeNull();
});

it("profile_image_detection_and_profile_url", () => {
  expect(isProfileImage("https://pbs.twimg.com/profile_images/1/a_200x200.jpg")).toBe(true);
  expect(isProfileImage("https://pbs.twimg.com/media/HTy.jpg")).toBe(false);
  expect(isProfileImage(null)).toBe(false);
  expect(profileUrl("jack")).toBe("https://x.com/jack");
});

it("deleted_or_missing_posts_fall_back_to_the_plain_link_card", () => {
  expect(
    xPostFrom(url, {
      url,
      title: "X",
      description: "The post you're looking for could not be found or may have been deleted.",
    }),
  ).toBeNull();
  expect(xPostFrom(url, { url, title: "jack (@jack) on X", description: "" })).toBeNull();
  expect(xPostFrom(url, { url, title: "jack (@jack) on X" })).toBeNull();
  expect(xPostFrom(url, null)).toBeNull();
  // 投稿 URL でなければ組み立てない。
  const profile = "https://x.com/jack";
  expect(xPostFrom(profile, { url: profile, title: "jack (@jack) on X", description: "bio" })).toBeNull();
});

it("canonicalPostUrl は oEmbed に渡す形へ揃える", () => {
  expect(canonicalPostUrl("https://www.twitter.com/jack/status/20?s=20")).toBe(
    "https://x.com/jack/status/20",
  );
  expect(canonicalPostUrl("https://x.com/jack/statuses/20/photo/1")).toBe("https://x.com/jack/status/20");
  expect(canonicalPostUrl("https://x.com/jack")).toBeNull();
});

it("isXUrl は x.com / twitter.com のページだけ", () => {
  for (const u of [
    "https://x.com/jack/status/20",
    "https://x.com/jack",
    "https://twitter.com/jack",
    "https://mobile.twitter.com/jack/status/20",
    "https://www.x.com",
    "https://X.com/jack?s=20",
  ]) {
    expect(isXUrl(u), u).toBe(true);
  }
  for (const u of [
    "https://example.com/x.com/jack",
    "https://notx.com/jack",
    "https://x.com.example.com/jack",
    "https://pbs.twimg.com/media/a.jpg",
  ]) {
    expect(isXUrl(u), u).toBe(false);
  }
});

it("isXShell は X が OGP を返さなかったページ（題名「X」だけ）", () => {
  expect(isXShell({ title: "X" })).toBe(true);
  expect(isXShell({ title: " X ", description: "", image: "" })).toBe(true);
  expect(isXShell({ title: "jack (@jack) on X", description: "just setting up my twttr" })).toBe(false);
  expect(isXShell({ title: "X", description: "本文" })).toBe(false);
  expect(isXShell({})).toBe(false);
});

it("textFromOembedHtml は oEmbed の html から本文を取る", () => {
  const plain =
    '<blockquote class="twitter-tweet"><p lang="en" dir="ltr">just setting up my twttr</p>&mdash; jack (@jack) <a href="https://x.com/jack/status/20?ref_src=twsrc%5Etfw">March 21, 2006</a></blockquote>';
  expect(textFromOembedHtml(plain)).toBe("just setting up my twttr");
  // 写真のリンク（pic.twitter.com）は本文から落とし、実体参照は戻す
  const photo =
    '<blockquote class="twitter-tweet"><p lang="en" dir="ltr">&quot;No one is born hating...&quot; <a href="https://t.co/InZ58zkoAm">pic.twitter.com/InZ58zkoAm</a></p>&mdash; Barack Obama (@BarackObama) <a href="https://x.com/BarackObama/status/896523232098078720?ref_src=twsrc%5Etfw">August 13, 2017</a></blockquote>';
  expect(textFromOembedHtml(photo)).toBe('"No one is born hating..."');
  // 改行は <br>、ハッシュタグ・メンション・URL はリンクの表示の文字
  const rich =
    '<blockquote><p lang="ja" dir="ltr">新発売🍰<br><br><a href="https://twitter.com/hashtag/sweets?src=hash">#sweets</a> <a href="https://twitter.com/jack">@jack</a> A &amp; B &#39;q&#39; &#x1F600; <a href="https://t.co/abc">https://t.co/abc</a></p>&mdash; 極上 (@sweetroad5) <a href="https://x.com/sweetroad5/status/1">2026年10月4日</a></blockquote>';
  expect(textFromOembedHtml(rich)).toBe("新発売🍰\n\n#sweets @jack A & B 'q' 😀 https://t.co/abc");
  expect(
    textFromOembedHtml(
      '<blockquote><p lang="und" dir="ltr"><a href="https://t.co/x">pic.twitter.com/x</a></p>&mdash; a (@a)</blockquote>',
    ),
  ).toBeNull();
  expect(textFromOembedHtml("no paragraph")).toBeNull();
  // 改行が長く続いても、写真のリンクの前後の空白ごと落とす
  const padded = `<blockquote><p>本文${"<br>".repeat(20_000)}<a href="https://t.co/x">pic.twitter.com/x</a>${"<br>".repeat(20_000)}</p></blockquote>`;
  expect(textFromOembedHtml(padded)).toBe("本文");
});

it("ogpFromOembed で作った OGP から投稿カードを組み立てられる", () => {
  const post = xPostFrom(url, ogpFromOembed(url, "jack", "https://x.com/jack", "just setting up my twttr"));
  expect(post).toEqual({
    url,
    name: "jack",
    handle: "jack",
    text: "just setting up my twttr",
    image: null,
    avatar: null,
  });
  // 名前に括弧が入っていても、ハンドルは author_url から。x.com/i/status/… でも author_url のハンドルを使う
  const anon = "https://x.com/i/status/20";
  const odd = xPostFrom(anon, ogpFromOembed(anon, "A (bot) on X", "https://twitter.com/real_name", "本文"));
  expect(odd?.name).toBe("A (bot) on X");
  expect(odd?.handle).toBe("real_name");
  // author_url が無ければ投稿の URL のハンドル。名前が無ければハンドルだけ
  const bare = xPostFrom(url, ogpFromOembed(url, null, null, "本文"));
  expect(bare?.name).toBeNull();
  expect(bare?.handle).toBe("jack");
  expect(ogpFromOembed(url, "jack", "https://x.com/jack", null)).toBeNull();
  expect(ogpFromOembed(url, "jack", "https://x.com/jack", "  ")).toBeNull();
});
