package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [#733] X の投稿 URL の判定と、OGP からの投稿カードの組み立て。 */
class XPostTest {
    private val url = "https://x.com/jack/status/20"

    @Test
    fun post_urls_are_detected_in_their_variants() {
        listOf(
            "https://x.com/jack/status/20",
            "https://twitter.com/jack/status/20",
            "https://mobile.twitter.com/jack/status/20",
            "https://www.x.com/jack/status/20?s=20&t=abc",
            "https://x.com/jack/statuses/20",
        ).forEach { assertTrue(XPosts.isPostUrl(it), it) }
        listOf(
            "https://x.com/jack",
            "https://x.com/home",
            "https://x.com/i/spaces/1abc",
            "https://example.com/x.com/jack/status/20",
        ).forEach { assertFalse(XPosts.isPostUrl(it), it) }
    }

    @Test
    fun title_is_parsed_in_english_and_japanese_forms() {
        assertEquals("jack" to "jack", XPosts.parseTitle("jack (@jack) on X"))
        assertEquals("Barack Obama" to "BarackObama", XPosts.parseTitle("Barack Obama (@BarackObama) on Twitter"))
        assertEquals("極上のスイーツ" to "sweetroad5", XPosts.parseTitle("Xユーザーの極上のスイーツ（@sweetroad5）さん"))
        // 名前に括弧や記号が入っていてもハンドルで区切る。
        assertEquals("𝓜ᒼᑋªⁿ✨ (bot)" to "makimakiia", XPosts.parseTitle("Xユーザーの𝓜ᒼᑋªⁿ✨ (bot)（@makimakiia）さん"))
        assertNull(XPosts.parseTitle("X"))
        assertNull(XPosts.parseTitle("Log in to X"))
    }

    @Test
    fun builds_card_with_photo_from_ogp() {
        val ogp = OgpData(
            url, title = "Xユーザーの極上のスイーツ（@sweetroad5）さん",
            description = "新発売されます✨\nhttps://t.co/jg6oWf2wRo",
            image = "https://pbs.twimg.com/media/abc.jpg", siteName = "X",
        )
        val p = XPosts.from(url, ogp)!!
        assertEquals("極上のスイーツ", p.name)
        assertEquals("sweetroad5", p.handle)
        assertEquals("新発売されます✨\nhttps://t.co/jg6oWf2wRo", p.text)
        assertEquals("https://pbs.twimg.com/media/abc.jpg", p.image)
        assertNull(p.avatar)
    }

    @Test
    fun profile_image_becomes_avatar_not_photo() {
        val ogp = OgpData(url, title = "jack (@jack) on X", description = "just setting up my twttr",
            image = "https://pbs.twimg.com/profile_images/1/azNjKOSH_400x400.jpg")
        val p = XPosts.from(url, ogp)!!
        assertNull(p.image)
        assertEquals("https://pbs.twimg.com/profile_images/1/azNjKOSH_400x400.jpg", p.avatar)
    }

    @Test
    fun falls_back_to_handle_from_url_when_title_is_unreadable() {
        val p = XPosts.from(url, OgpData(url, title = "X", description = "hello"))!!
        assertNull(p.name)
        assertEquals("jack", p.handle)
    }

    @Test
    fun date_is_read_from_oembed_html_in_both_languages() {
        val ja = "<blockquote class=\"twitter-tweet\"><p lang=\"ja\" dir=\"ltr\">新発売 <a href=\"https://t.co/x\">pic.twitter.com/x</a></p>&mdash; 極上のスイーツ (@sweetroad5) <a href=\"https://twitter.com/sweetroad5/status/2106722627310284812?ref_src=twsrc%5Etfw\">2026年10月4日</a></blockquote>\n"
        assertEquals("2026年10月4日", XPosts.dateFromOembedHtml(ja))
        val en = "<blockquote class=\"twitter-tweet\"><p>just setting up my twttr</p>&mdash; jack (@jack) <a href=\"https://twitter.com/jack/status/20?ref_src=twsrc%5Etfw\">March 21, 2006</a></blockquote>"
        assertEquals("March 21, 2006", XPosts.dateFromOembedHtml(en))
        assertNull(XPosts.dateFromOembedHtml("<p>no blockquote</p>"))
    }

    @Test
    fun profile_image_detection_and_profile_url() {
        assertTrue(XPosts.isProfileImage("https://pbs.twimg.com/profile_images/1/a_200x200.jpg"))
        assertFalse(XPosts.isProfileImage("https://pbs.twimg.com/media/HTy.jpg"))
        assertFalse(XPosts.isProfileImage(null))
        assertEquals("https://x.com/jack", XPosts.profileUrl("jack"))
    }

    @Test
    fun deleted_or_missing_posts_fall_back_to_the_plain_link_card() {
        assertNull(XPosts.from(url, OgpData(url, title = "X", description = "The post you're looking for could not be found or may have been deleted.")))
        assertNull(XPosts.from(url, OgpData(url, title = "jack (@jack) on X", description = "")))
        assertNull(XPosts.from(url, OgpData(url, title = "jack (@jack) on X", description = null)))
        assertNull(XPosts.from(url, null))
        // 投稿 URL でなければ組み立てない。
        assertNull(XPosts.from("https://x.com/jack", OgpData("https://x.com/jack", title = "jack (@jack) on X", description = "bio")))
    }
    @Test
    fun x_pages_are_told_apart_from_other_hosts() {
        listOf(
            "https://x.com/jack/status/20", "https://x.com/jack", "https://twitter.com/jack", "https://mobile.twitter.com/jack/status/20",
            "https://www.x.com", "https://X.com/jack?s=20",
        ).forEach { assertTrue(XPosts.isXUrl(it), it) }
        listOf(
            "https://example.com/x.com/jack", "https://notx.com/jack", "https://x.com.example.com/jack", "https://pbs.twimg.com/media/a.jpg",
        ).forEach { assertFalse(XPosts.isXUrl(it), it) }
    }

    @Test
    fun the_page_x_returns_without_ogp_is_treated_as_not_fetched() {
        assertTrue(XPosts.isShell("X", null, null))
        assertTrue(XPosts.isShell(" X ", "", ""))
        assertFalse(XPosts.isShell("jack (@jack) on X", "just setting up my twttr", null))
        assertFalse(XPosts.isShell("X", "本文", null))
        assertFalse(XPosts.isShell(null, null, null))
    }

    @Test
    fun text_is_read_from_oembed_html() {
        val plain = "<blockquote class=\"twitter-tweet\"><p lang=\"en\" dir=\"ltr\">just setting up my twttr</p>&mdash; jack (@jack) <a href=\"https://x.com/jack/status/20?ref_src=twsrc%5Etfw\">March 21, 2006</a></blockquote>"
        assertEquals("just setting up my twttr", XPosts.textFromOembedHtml(plain))
        // 写真のリンク（pic.twitter.com）は本文から落とし、実体参照は戻す。
        val photo = "<blockquote class=\"twitter-tweet\"><p lang=\"en\" dir=\"ltr\">&quot;No one is born hating...&quot; <a href=\"https://t.co/InZ58zkoAm\">pic.twitter.com/InZ58zkoAm</a></p>&mdash; Barack Obama (@BarackObama) <a href=\"https://x.com/BarackObama/status/896523232098078720?ref_src=twsrc%5Etfw\">August 13, 2017</a></blockquote>"
        assertEquals("\"No one is born hating...\"", XPosts.textFromOembedHtml(photo))
        // 改行は <br>、ハッシュタグ・メンション・URL はリンクの表示の文字。
        val rich = "<blockquote><p lang=\"ja\" dir=\"ltr\">新発売🍰<br><br><a href=\"https://twitter.com/hashtag/sweets?src=hash\">#sweets</a> <a href=\"https://twitter.com/jack\">@jack</a> A &amp; B &#39;q&#39; &#x1F600; <a href=\"https://t.co/abc\">https://t.co/abc</a></p>&mdash; 極上 (@sweetroad5) <a href=\"https://x.com/sweetroad5/status/1\">2026年10月4日</a></blockquote>"
        assertEquals("新発売🍰\n\n#sweets @jack A & B 'q' 😀 https://t.co/abc", XPosts.textFromOembedHtml(rich))
        assertNull(XPosts.textFromOembedHtml("<blockquote><p lang=\"und\" dir=\"ltr\"><a href=\"https://t.co/x\">pic.twitter.com/x</a></p>&mdash; a (@a)</blockquote>"))
        assertNull(XPosts.textFromOembedHtml("no paragraph"))
        // 改行が長く続いても、写真のリンクの前後の空白ごと落とす。
        val padded = "<blockquote><p>本文" + "<br>".repeat(20_000) + "<a href=\"https://t.co/x\">pic.twitter.com/x</a>" + "<br>".repeat(20_000) + "</p></blockquote>"
        assertEquals("本文", XPosts.textFromOembedHtml(padded))
    }

    @Test
    fun a_post_card_is_built_from_oembed_when_ogp_is_missing() {
        val ogp = XPosts.ogpFromOembed(url, "jack", "https://x.com/jack", "just setting up my twttr")
        val p = XPosts.from(url, ogp)!!
        assertEquals("jack", p.name)
        assertEquals("jack", p.handle)
        assertEquals("just setting up my twttr", p.text)
        assertNull(p.image)
        assertNull(p.avatar)
        // 名前に括弧が入っていても、ハンドルは author_url から。x.com/i/status/… でも author_url のハンドルを使う。
        val odd = XPosts.from("https://x.com/i/status/20", XPosts.ogpFromOembed("https://x.com/i/status/20", "A (bot) on X", "https://twitter.com/real_name", "本文"))!!
        assertEquals("A (bot) on X", odd.name)
        assertEquals("real_name", odd.handle)
        // author_url が無ければ投稿の URL のハンドル。名前が無ければハンドルだけ。
        val bare = XPosts.from(url, XPosts.ogpFromOembed(url, null, null, "本文"))!!
        assertNull(bare.name)
        assertEquals("jack", bare.handle)
        assertNull(XPosts.ogpFromOembed(url, "jack", "https://x.com/jack", null))
        assertNull(XPosts.ogpFromOembed(url, "jack", "https://x.com/jack", "  "))
    }
}
