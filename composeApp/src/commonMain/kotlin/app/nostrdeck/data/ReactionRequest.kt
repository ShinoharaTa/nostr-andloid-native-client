package app.nostrdeck.data

import app.nostrdeck.nostr.Filter

/**
 * [#1112] 表示中のメッセージ・投稿へのリアクション（kind:7 など）を聞くフィルタを決める。
 *
 * パブリックチャットのルームは発言が 1 件増えるたびに、スレッドのリアクションの木はリアクションが 1 つ届くたびに、
 * 同じ購読を張り直す。以前は毎回、全部の id（最大 300 件）のリアクションを since なしで取り直していた。
 * Zap の受領（[ZapReceiptRequest]）と同じく、すでに聞いた id には since を付けて差分だけを取り、
 * 新しく加わった id（と、聞いたばかりで応答を待っている id）だけ全件を取る。
 *
 * [ZapReceiptRequest] と違い、購読を閉じたあと（スレッドの起点の行をスクロールで画面の外へ出した）も、聞いた内容を覚えておく。
 * 戻ってきたときは、加わった id が無くても、聞いた id を since つきで張り直す（閉じた購読は何も受け取らないため）。
 */
internal object ReactionRequest {
    /** 聞く id の上限（先頭から。[ZapReceiptRequest.NOTE_LIMIT] と同じ）。 */
    const val NOTE_LIMIT = 300
    /** 全件を取るときの REQ の limit（以前の値のまま）。 */
    const val FETCH_LIMIT = 500
    /** 差分の since に取る余裕（秒）。リレーに届くのが遅れた分や、端末の時計のずれを落とさないため。 */
    const val SINCE_MARGIN_SEC = 600L
    /**
     * 全件で聞いてから、差分（since つき）に切り替えるまでの時間（秒）。聞いた直後は、まだ応答していないリレー
     * （あとからつないだチャンネルのリレーなど）がある。そこで since を付けて張り直すと、そのリレーにある古いリアクションを
     * 取れなくなる。この時間が過ぎるまでは、張り直しても全件のまま聞く（Web の REACTION_SETTLE_SEC と同じ）。
     */
    const val SETTLE_SEC = 10L
    /** 覚えておく購読の数の上限（開いたスレッドごとに 2 本ずつ増える。古いものから忘れる）。 */
    const val STATE_CAP = 256

    /**
     * 直前に聞いた内容: 聞いた id → 最初に全件で聞いた時刻（秒）・直前に聞いた時刻（秒）・送った先のリレー
     * （読み込みリレーに張るとき。全リレーへ張るときは null）。
     * 送り先が変わったら、新しい先は前の分を持っていないので全件から聞き直す。
     */
    data class State(val asked: Map<String, Long>, val at: Long, val relays: Set<String>?)

    /** 聞くフィルタと、覚えておく内容。 */
    data class Plan(val filters: List<Filter>, val state: State)

    /**
     * [targetIds]（先頭から [NOTE_LIMIT] 件を使う）のリアクション（[kinds]）を聞くフィルタ。
     * [prev] は同じ購読 id で直前に聞いた内容、[open] はその購読がいま張られているか、[relays] は今回の送り先。
     * 張られている購読に加わった id が無ければ null（開いている購読がそのまま受け取るので、聞き直さない）。
     */
    fun plan(
        prev: State?,
        targetIds: List<String>,
        kinds: List<Int>,
        now: Long,
        open: Boolean,
        relays: Set<String>? = null,
        settleSec: Long = SETTLE_SEC,
    ): Plan? {
        val ids = targetIds.take(NOTE_LIMIT).distinct()
        if (ids.isEmpty()) return null
        val base = prev?.takeIf { it.relays == relays }
        if (base == null) {
            return Plan(
                listOf(Filter(kinds = kinds, eTags = ids, limit = FETCH_LIMIT)),
                State(ids.associateWith { now }, now, relays),
            )
        }
        if (ids.all { it in base.asked } && open) return null
        // 前に聞いて、応答を待つ時間（[settleSec]）も過ぎた id: 前に聞いたあとの分だけ（それより前は手元にある）
        fun settled(id: String) = base.asked[id]?.let { now - it >= settleSec } == true
        val known = ids.filter { settled(it) }
        // 新しく加わった id と、聞いたばかりの id: 全件
        val full = ids.filterNot { settled(it) }
        val filters = buildList {
            if (known.isNotEmpty()) {
                add(Filter(kinds = kinds, eTags = known, since = (base.at - SINCE_MARGIN_SEC).coerceAtLeast(0)))
            }
            if (full.isNotEmpty()) add(Filter(kinds = kinds, eTags = full, limit = FETCH_LIMIT))
        }
        return Plan(filters, State(ids.associateWith { base.asked[it] ?: now }, now, relays))
    }
}

/**
 * [#1112] DM を復号するたびにインデクサへ相手のプロフィールを聞き直さない。一度聞いた公開鍵は覚えておき、
 * まだ聞いていない公開鍵だけを返す。DM 画面を開いたとき（[EventRepository.fetchProfilesNow]）は、ここを通さず毎回聞く。
 */
internal object DmProfileAsk {
    /** 覚えておく公開鍵の数の上限（超えたら古いものから忘れる）。 */
    const val CAP = 2_000

    /** [pubkeys] のうち [asked] に無いもの（空・重複を除く）。 */
    fun fresh(asked: Set<String>, pubkeys: List<String>): List<String> =
        pubkeys.filter { it.isNotBlank() && it !in asked }.distinct()
}
