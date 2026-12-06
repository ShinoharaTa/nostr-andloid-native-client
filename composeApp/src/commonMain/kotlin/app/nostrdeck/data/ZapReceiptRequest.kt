package app.nostrdeck.data

import app.nostrdeck.nostr.Filter

/**
 * [#1085] 表示中の投稿への Zap の受け取り（kind:9735）を聞くフィルタを決める。
 *
 * カラムは先頭の投稿か件数が変わるたびに聞き直す。以前は毎回、全部の id の受け取りを取り直していた
 * （新しい投稿が 1 件届くだけで、最大 300 件ぶんを受け取り直す）。
 * すでに聞いた id には since を付けて差分だけを取り、新しく加わった id だけ全件を取る。
 */
internal object ZapReceiptRequest {
    /** 聞く投稿 id の上限（先頭から。Web の ZAP_NOTE_LIMIT と同じ）。 */
    const val NOTE_LIMIT = 300
    /** 受け取りの REQ の limit（Web の ZAP_RECEIPT_LIMIT と同じ）。 */
    const val RECEIPT_LIMIT = 500
    /**
     * 差分の since に取る余裕（秒）。受け取りの created_at は支払いの時刻で、リレーに届くのが遅れることがある。
     * 前に聞いた時刻ちょうどから聞くと、その間に遅れて届いた分を落とす。
     */
    const val SINCE_MARGIN_SEC = 600L

    /** 直前に聞いた内容: 聞いた id と、聞いた時刻（秒）。 */
    data class State(val asked: Set<String>, val at: Long)

    /** 聞くフィルタと、覚えておく内容。 */
    data class Plan(val filters: List<Filter>, val state: State)

    /**
     * [noteIds]（表示中の投稿。先頭から [NOTE_LIMIT] 件を使う）を聞くフィルタ。[prev] は同じ購読で直前に聞いた内容。
     * 新しく加わった id が無ければ null（開いている購読がそのまま受け取るので、聞き直さない）。
     */
    fun plan(prev: State?, noteIds: List<String>, now: Long): Plan? {
        val ids = noteIds.take(NOTE_LIMIT).distinct()
        if (ids.isEmpty()) return null
        if (prev == null) {
            return Plan(listOf(Filter(kinds = listOf(9735), eTags = ids, limit = RECEIPT_LIMIT)), State(ids.toSet(), now))
        }
        val fresh = ids.filter { it !in prev.asked }
        if (fresh.isEmpty()) return null
        val known = ids.filter { it in prev.asked }
        val filters = buildList {
            // 前に聞いた id: 前に聞いたあとの分だけ（それより前は前回までに受け取っている）
            if (known.isNotEmpty()) {
                add(Filter(kinds = listOf(9735), eTags = known, since = (prev.at - SINCE_MARGIN_SEC).coerceAtLeast(0)))
            }
            // 新しく加わった id: 全件
            add(Filter(kinds = listOf(9735), eTags = fresh, limit = RECEIPT_LIMIT))
        }
        return Plan(filters, State(ids.toSet(), now))
    }
}
