package app.nostrdeck.ui

import androidx.compose.ui.graphics.Color
import app.nostrdeck.data.PrivateKinds
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.NoteUi
import app.nostrdeck.model.Profile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [#1133] 引用カード・返信元の 1 行は注意書き（NIP-36）つきの本文を出さない。記事のリンクは http(s) と nostr: だけ。
 * DM の行（kind:14・4）は引用・返信元に使わない。
 */
class QuoteSafetyTest {
    private val author = Profile(pubkey = "a".repeat(64), name = "alice", handle = "")
    private fun note(content: String, text: String? = null, cw: String? = null) = NoteUi(
        event = NostrEvent(id = "1".repeat(64), pubkey = author.pubkey, kind = 1, createdAt = 100L, content = content),
        author = author, text = text, contentWarning = cw,
    )

    // ---- 注意書き ----

    @Test
    fun content_warning_is_read_from_the_tag() {
        assertNull(contentWarningOf(emptyList()))
        assertNull(contentWarningOf(listOf(listOf("t", "nsfw"))))
        assertEquals("", contentWarningOf(listOf(listOf("content-warning"))))
        assertEquals("ネタバレ", contentWarningOf(listOf(listOf("p", "x"), listOf("content-warning", "ネタバレ"))))
    }

    @Test
    fun a_reply_preview_of_a_warned_note_shows_only_the_label() {
        assertEquals("センシティブな内容", replyPreviewContent(note("見せたくない本文", cw = "ネタバレ"), "センシティブな内容"))
        // 理由なし（""）でも注意書きつき
        assertEquals("センシティブな内容", replyPreviewContent(note("見せたくない本文", cw = ""), "センシティブな内容"))
    }

    @Test
    fun a_reply_preview_without_a_warning_shows_the_body() {
        assertEquals("本文", replyPreviewContent(note("本文 https://example.com/a.jpg", text = "本文"), "センシティブな内容"))
        // メディアのみ（text = ""）は生の URL（[#326]）
        assertEquals("https://example.com/a.jpg", replyPreviewContent(note("https://example.com/a.jpg", text = ""), "センシティブな内容"))
        assertEquals("本文", replyPreviewContent(note("本文"), "センシティブな内容"))
    }

    // ---- 記事のリンク ----

    @Test
    fun only_http_and_https_open_externally() {
        assertEquals(MarkdownLinkTarget.WEB, markdownLinkTarget("https://example.com/a?b=c"))
        assertEquals(MarkdownLinkTarget.WEB, markdownLinkTarget("http://example.com"))
        assertEquals(MarkdownLinkTarget.WEB, markdownLinkTarget("HTTPS://EXAMPLE.COM"))
        assertEquals(MarkdownLinkTarget.NOSTR, markdownLinkTarget("nostr:naddr1abc"))
        listOf(
            "lightning:lnbc1...", "tel:+81900000000", "intent://x#Intent;scheme=nostrsigner;end", "nostrsigner:abc",
            "mailto:a@example.com", "javascript:alert(1)", "file:///etc/passwd", "sms:123", "market://details?id=x",
            "example.com", "/relative", "httpx://example.com", "",
        ).forEach { assertEquals(MarkdownLinkTarget.NONE, markdownLinkTarget(it), it) }
    }

    @Test
    fun a_markdown_link_with_another_scheme_is_plain_text() {
        val opened = mutableListOf<String>()
        val a = renderInline("支払いは [こちら](lightning:lnbc1xyz) と [電話](tel:110) へ", Color.Blue) { opened += it }
        assertEquals("支払いは こちら と 電話 へ", a.text)
        assertTrue(a.getLinkAnnotations(0, a.length).isEmpty(), "リンクになっている")
    }

    @Test
    fun http_and_nostr_markdown_links_stay_links() {
        val a = renderInline("[サイト](https://example.com) と [記事](nostr:naddr1abc) と https://example.org", Color.Blue) { }
        assertEquals("サイト と 記事 と https://example.org", a.text)
        assertEquals(3, a.getLinkAnnotations(0, a.length).size)
    }

    // ---- DM の行 ----

    @Test
    fun dm_kinds_are_private_and_public_kinds_are_not() {
        assertTrue(PrivateKinds.isPrivate(14))
        assertTrue(PrivateKinds.isPrivate(4))
        listOf(0, 1, 6, 7, 16, 40, 42, 1111, 30023).forEach { assertFalse(PrivateKinds.isPrivate(it), "kind $it") }
    }
}
