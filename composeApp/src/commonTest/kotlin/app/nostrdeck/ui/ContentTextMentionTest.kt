package app.nostrdeck.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 本文中のメンション（npub / nprofile）を、分かっていれば名前で出す。 */
class ContentTextMentionTest {
    // 公開鍵 b3e43e8c… に、リレーのヒントが 3 つ付いた nprofile（Amethyst が書く形）
    private val pubkey = "b3e43e8cc7e6dff23a33d9213a3e912d895b1c3e4250240e0c99dbefe3068b5f"
    private val nprofile = "nprofile1qqst8ep73nr7dhlj8geajgf686gjmz2mrslyy5pypcxfnkl0uvrgkhcppemhxue69uhhjctzw5hx6ef0qy88wumn8ghj7mn0wvhxcmmv9uq3qamnwvaz7tmwdaehgu3wd4hk6tcyy9y55"
    private val npub = app.nostrdeck.crypto.Nip19.hexToNpub(pubkey)
    private val names = mapOf(pubkey to "やぶみ")

    @Test
    fun an_nprofile_mention_is_shown_by_name() {
        val a = noteAnnotated("nostr:$nprofile こんにちは", { names[it] })
        assertEquals("@やぶみ こんにちは", a.text)
    }

    @Test
    fun an_npub_mention_is_shown_by_name() {
        val a = noteAnnotated("nostr:$npub こんにちは", { names[it] })
        assertEquals("@やぶみ こんにちは", a.text)
    }

    @Test
    fun an_unknown_mention_is_shortened() {
        val a = noteAnnotated("nostr:$nprofile", { null })
        assertTrue(a.text.startsWith("@nprofile1qq"), a.text)
        assertTrue(a.text.endsWith("…"), a.text)
    }

    @Test
    fun several_nprofile_mentions_in_a_row_are_all_named() {
        val other = "fe9edd5d5c635dd2900f1f86a872e81ce1d6e20bd4e06549f133ae6bf158913b"
        val otherNprofile = "nprofile1qqs0a8kat4wxxhwjjq83lp4gwt5pecwkug9afcr9f8cn8tnt79vfzwcpz3mhxue69uhhqu3wwd5xjmn0xvhxuet59uq3yamnwvaz7tmj9e4k76nfwfsju6t09uq35amnwvaz7tmjv4kxz7fddfczuumgd9hx7vewdejhgtct44qg4"
        val all = names + (other to "しの")
        val a = noteAnnotated("nostr:$nprofile nostr:$otherNprofile \\nお知らせ", { all[it] })
        assertEquals("@やぶみ @しの \\nお知らせ", a.text)
    }
}
