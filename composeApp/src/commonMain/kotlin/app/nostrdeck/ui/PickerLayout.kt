package app.nostrdeck.ui

import app.nostrdeck.model.UsedEmoji

/**
 * [#1049] リアクションピッカーの並べ方（純関数。幅の単位は呼び出し側で揃える）。
 *
 * カスタム絵文字は横長のものがあり、ボタンの幅が絵文字ごとに違う。見えている行だけ組み立てる（LazyColumn）には
 * 先に行へ分けておく必要があるので、幅を足していって入りきらなくなったら次の行にする（[packRows]）。
 */
internal object PickerLayout {
    /** 「最近」に出す行数の上限。64 個ぜんぶ並べると、スマホでは最初の画面が「最近」だけで埋まる。 */
    const val RECENT_ROWS = 3

    /**
     * 「最近」が 1 行に満たないあいだ、1 行目の残りを埋める定番の絵文字（使った絵文字が増えると押し出される）。
     * 入れたばかり・ログインし直した直後でも、一覧の先頭からすぐ選べるようにする。
     */
    val DEFAULTS: List<String> = listOf(
        "👍", "❤️", "😂", "🎉", "🙏", "👀", "🔥", "✨", "😭", "🥰", "👏", "🤔",
        "💯", "😆", "🫡", "😊", "🤣", "😍", "😇", "🥺", "💪", "🙌", "😎", "⭐",
    )

    /** [items] を、幅 [maxWidth]・間隔 [gap] の行に順番どおり詰める。1 個で幅を超えるものは 1 個だけの行になる。 */
    fun <T> packRows(items: List<T>, maxWidth: Float, gap: Float, widthOf: (T) -> Float): List<List<T>> {
        val rows = ArrayList<List<T>>()
        var row = ArrayList<T>()
        var used = 0f
        for (item in items) {
            val w = widthOf(item)
            val next = if (row.isEmpty()) w else used + gap + w
            if (row.isNotEmpty() && next > maxWidth) {
                rows.add(row)
                row = ArrayList()
                used = w
            } else used = next
            row.add(item)
        }
        if (row.isNotEmpty()) rows.add(row)
        return rows
    }

    /**
     * 一覧の先頭に出す行。[recents]（最後に使った順）を [RECENT_ROWS] 行まで。
     * 1 行に満たなければ、残りを [DEFAULTS]（幅 [cell]。もう出ているものは除く）で埋めて 1 行にする。
     */
    fun topRows(
        recents: List<UsedEmoji>, maxWidth: Float, gap: Float, cell: Float, widthOf: (UsedEmoji) -> Float,
    ): List<List<UsedEmoji>> {
        val rows = packRows(recents, maxWidth, gap, widthOf).take(RECENT_ROWS)
        if (rows.size > 1) return rows
        val first = rows.firstOrNull().orEmpty()
        var used = first.sumOf { widthOf(it).toDouble() }.toFloat() + gap * (first.size - 1).coerceAtLeast(0)
        val shown = first.map { it.content }.toSet()
        val filled = first.toMutableList()
        for (emoji in DEFAULTS) {
            if (emoji in shown) continue
            val next = if (filled.isEmpty()) cell else used + gap + cell
            if (next > maxWidth) break
            used = next
            filled.add(UsedEmoji(emoji, null))
        }
        return if (filled.isEmpty()) emptyList() else listOf(filled)
    }
}
