package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/** [#1061] フォロー中のタイムラインに出さないパブリックチャットの一覧（端末ごとの設定）。 */
class HiddenChatsTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)

    @Test
    fun hiding_appends_and_showing_removes() {
        val one = HiddenChats.hide(emptyList(), a, " ねこ部屋 ")
        assertEquals(listOf(HiddenChat(a, "ねこ部屋")), one)
        val two = HiddenChats.hide(one, b, null)
        assertEquals(listOf(HiddenChat(a, "ねこ部屋"), HiddenChat(b, "")), two)
        assertEquals(listOf(HiddenChat(b, "")), HiddenChats.show(two, a))
        assertEquals(two, HiddenChats.show(two, "c".repeat(64)))
        // id が空のものは入れない
        assertSame(two, HiddenChats.hide(two, "", "名前"))
    }

    @Test
    fun hiding_again_only_fills_in_the_name() {
        val list = listOf(HiddenChat(a, ""), HiddenChat(b, "いぬ部屋"))
        // 名前が分かったら入れ直す（順番は変えない）
        assertEquals(listOf(HiddenChat(a, "ねこ部屋"), HiddenChat(b, "いぬ部屋")), HiddenChats.hide(list, a, "ねこ部屋"))
        // 名前が分からない・同じ名前なら何も変えない
        assertSame(list, HiddenChats.hide(list, b, null))
        assertSame(list, HiddenChats.hide(list, b, "いぬ部屋"))
    }

    @Test
    fun the_saved_value_round_trips_and_broken_values_read_as_empty() {
        val list = listOf(HiddenChat(a, "ねこ \"部屋\""), HiddenChat(b, ""))
        assertEquals(list, HiddenChats.decode(HiddenChats.encode(list)))
        assertTrue(HiddenChats.decode(null).isEmpty())
        assertTrue(HiddenChats.decode("").isEmpty())
        assertTrue(HiddenChats.decode("{broken").isEmpty())
        assertTrue(HiddenChats.decode("""{"id":"x"}""").isEmpty())
        // id が空のもの・同じ id の 2 つ目は捨てる。知らない項目は読み飛ばす
        assertEquals(
            listOf(HiddenChat(a, "一つ目")),
            HiddenChats.decode("""[{"id":"$a","name":"一つ目","extra":1},{"id":"","name":"空"},{"id":"$a","name":"二つ目"}]"""),
        )
    }
}
