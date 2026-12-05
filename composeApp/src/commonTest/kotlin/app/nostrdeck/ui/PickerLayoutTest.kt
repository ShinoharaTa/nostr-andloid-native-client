package app.nostrdeck.ui

import app.nostrdeck.model.UsedEmoji
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [#1049] ピッカーの行分け: 「最近」は 3 行まで、足りなければ定番で 1 行目を埋める。 */
class PickerLayoutTest {
    private val cell = 40f
    private val gap = 4f
    /** 正方形のボタンがちょうど [n] 個入る幅。 */
    private fun widthFor(n: Int) = cell * n + gap * (n - 1)
    private fun unicode(n: Int) = (1..n).map { UsedEmoji("u$it", null) }
    private val square: (UsedEmoji) -> Float = { cell }

    @Test
    fun items_are_packed_in_order_and_wide_ones_take_more_room() {
        assertEquals(listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7)), PickerLayout.packRows((1..7).toList(), widthFor(3), gap) { cell })
        // 横長（2 個ぶん + 間隔）が混ざると、その行に入る数が減る。順番は変えない
        val widths = mapOf(2 to cell * 2 + gap)
        assertEquals(
            listOf(listOf(1, 2), listOf(3, 4, 5)),
            PickerLayout.packRows((1..5).toList(), widthFor(3), gap) { widths[it] ?: cell },
        )
        // 1 個で幅を超えるものも落とさない（1 個だけの行）
        assertEquals(listOf(listOf(1), listOf(2), listOf(3)), PickerLayout.packRows(listOf(1, 2, 3), widthFor(3), gap) { if (it == 2) 999f else cell * 2 })
        assertTrue(PickerLayout.packRows(emptyList<Int>(), widthFor(3), gap) { cell }.isEmpty())
    }

    @Test
    fun recents_are_cut_at_three_full_rows() {
        val rows = PickerLayout.topRows(unicode(64), widthFor(7), gap, cell, square)
        assertEquals(listOf(7, 7, 7), rows.map { it.size })
        assertEquals((1..21).map { "u$it" }, rows.flatten().map { it.content }, "最後に使った順のまま、先頭から")
        // 2 行に届いていれば、定番では埋めない
        assertEquals(listOf(7, 1), PickerLayout.topRows(unicode(8), widthFor(7), gap, cell, square).map { it.size })
    }

    @Test
    fun a_short_first_row_is_filled_with_defaults() {
        // 使った絵文字が無い: 定番だけで 1 行
        val empty = PickerLayout.topRows(emptyList(), widthFor(7), gap, cell, square).single()
        assertEquals(PickerLayout.DEFAULTS.take(7), empty.map { it.content })
        assertTrue(empty.all { it.imageUrl == null })

        // 3 個使った: その後ろを定番で埋める。もう出ている絵文字は重ねない
        val recents = listOf(UsedEmoji(":neko:", "https://example.com/neko.png"), UsedEmoji("❤️", null), UsedEmoji("🍣", null))
        val row = PickerLayout.topRows(recents, widthFor(7), gap, cell, square).single()
        assertEquals(listOf(":neko:", "❤️", "🍣", "👍", "😂", "🎉", "🙏"), row.map { it.content })

        // 横長のカスタム絵文字があるぶん、埋める数は減る（1 行からはみ出さない）
        val wide = PickerLayout.topRows(recents, widthFor(7), gap, cell) { if (it.imageUrl != null) cell * 3 + gap * 2 else cell }.single()
        assertEquals(listOf(":neko:", "❤️", "🍣", "👍", "😂"), wide.map { it.content })

        // ちょうど 1 行なら埋めない
        assertEquals(7, PickerLayout.topRows(unicode(7), widthFor(7), gap, cell, square).single().size)
        // 幅が定番の数より広くても、定番を使い切ったところまで
        assertEquals(PickerLayout.DEFAULTS.size, PickerLayout.topRows(emptyList(), widthFor(100), gap, cell, square).single().size)
        assertEquals(PickerLayout.DEFAULTS.size, PickerLayout.DEFAULTS.toSet().size, "定番に同じ絵文字を 2 回入れない")
    }
}
