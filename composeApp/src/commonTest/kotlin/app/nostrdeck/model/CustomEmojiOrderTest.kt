package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [#1049] カスタム絵文字は絵文字リスト（kind:10030）に書かれた順に並べる。並べ替えない。 */
class CustomEmojiOrderTest {
    private val alice = "a".repeat(64)
    private val bob = "b".repeat(64)
    private fun e(code: String, url: String = "https://example.com/$code.png") = CustomEmoji(code, url)
    private fun tag(code: String, url: String = "https://example.com/$code.png") = listOf("emoji", code, url)

    @Test
    fun emojis_keep_the_order_of_the_list_and_sets_expand_in_place() {
        val set1 = "30030:$alice:cats"
        val set2 = "30030:$bob:with:colon"
        val tags = listOf(
            tag("zebra"),
            listOf("a", set1),
            tag("apple"),
            listOf("x", "知らないタグ"),
            listOf("a", set2, "wss://relay.example"),
        )
        val built = CustomEmojiOrder.build(tags, mapOf(set1 to listOf(e("neko"), e("mike")), set2 to listOf(e("yama"), e("kawa"))))
        // ABC 順ではなく、リストの順。a タグの位置にセットの中身がセットの順で入る
        assertEquals(listOf("zebra", "neko", "mike", "apple", "yama", "kawa"), built.emojis.map { it.shortcode })
        assertFalse(built.missing)
    }

    @Test
    fun the_first_of_a_duplicated_shortcode_wins() {
        val set = "30030:$alice:cats"
        val tags = listOf(tag("neko", "https://example.com/mine.png"), listOf("a", set), tag("neko", "https://example.com/later.png"))
        val built = CustomEmojiOrder.build(tags, mapOf(set to listOf(e("neko", "https://example.com/set.png"), e("inu"))))
        assertEquals(listOf(e("neko", "https://example.com/mine.png"), e("inu")), built.emojis)
    }

    @Test
    fun a_set_that_has_not_arrived_is_reported_and_skipped() {
        val set = "30030:$alice:cats"
        val built = CustomEmojiOrder.build(listOf(tag("a"), listOf("a", set), tag("b")), emptyMap())
        assertEquals(listOf("a", "b"), built.emojis.map { it.shortcode })
        assertTrue(built.missing)
        // 中身が空のセットは「届いている」
        assertFalse(CustomEmojiOrder.build(listOf(listOf("a", set)), mapOf(set to emptyList())).missing)
    }

    @Test
    fun only_emoji_set_coordinates_are_followed() {
        val tags = listOf(
            listOf("a", "30030:$alice:cats"),
            listOf("a", "30030:$alice:cats"),          // 同じものは 1 回
            listOf("a", "30023:$alice:article"),       // 絵文字セットではない
            listOf("a", "30030::nobody"),              // 作者が空
            listOf("a"),
            listOf("emoji", "", "https://example.com/x.png"),   // 一覧に出さない形
        )
        assertEquals(listOf("30030:$alice:cats"), CustomEmojiOrder.setCoords(tags))
        assertTrue(CustomEmojiOrder.build(tags, mapOf("30030:$alice:cats" to emptyList())).emojis.isEmpty())
        assertEquals("30030:$bob:with:colon", CustomEmojiOrder.coordOf(bob, "with:colon"))
        assertEquals(bob to "with:colon", CustomEmojiOrder.authorAndD("30030:$bob:with:colon"))
        assertEquals(alice to "", CustomEmojiOrder.authorAndD("30030:$alice:"))
        assertNull(CustomEmojiOrder.authorAndD("30030"))
    }
}
