package app.nostrdeck.data

/**
 * [#1084] リレーヒント付きのイベント取得で、どのリレーにどの id を聞くかを決める。
 *
 * 以前はヒントのリレーへつなぐだけで、id は全リレー向けの REQ に任せていた。つないだリレーには配信先を
 * 限定しない購読が全部張られ、用が済むとすぐ閉じられ、フィードを組み直すたびにまたつないでいた
 * （その id は要求済みなので新しい REQ は出ない。つなぎ直すだけ無駄だった）。
 *
 * ここでは「（リレー, id）は 1 度しか聞かない」「聞くものが無いリレーにはつながない」を守る。
 * 自分の読み込みリレーは全リレー向けの REQ で聞いているので、ここでは扱わない。
 */
internal class HintFetchPlanner(private val rememberCap: Int = 20_000) {
    /** 聞いた（リレー, id）。古いものから捨てる。 */
    private val asked = LinkedHashSet<Pair<String, String>>()

    /** [#1102] 聞いた記録を捨てる（手元のイベントを消したとき。消したものをもう一度聞けるように）。 */
    fun reset() = asked.clear()

    /**
     * [requests] は（id, ヒントのリレー）。リレーは正規化済みの ws / wss の URL で渡す。
     * [openSlots] は新しく開ける一時接続の数（接続数の上限の残り）。[connected] のリレーは数に入れない。
     * 上限で開けなかったリレーの分は「聞いた」ことにしない（次に呼ばれたときに聞く）。
     * 返り値は リレー → 聞く id（重複なし・渡された順）。
     */
    fun plan(
        requests: List<Pair<String, List<String>>>,
        listRelays: Set<String>,
        connected: Set<String>,
        openSlots: Int,
    ): Map<String, List<String>> {
        val out = LinkedHashMap<String, MutableList<String>>()
        var slots = openSlots
        for ((id, hints) in requests) {
            for (url in hints) {
                if (url in listRelays) continue
                val key = url to id
                if (key in asked) continue
                var ids = out[url]
                if (ids == null) {
                    if (url !in connected) {
                        if (slots <= 0) continue
                        slots--
                    }
                    ids = mutableListOf()
                    out[url] = ids
                }
                asked.add(key)
                ids.add(id)
            }
        }
        while (asked.size > rememberCap) asked.remove(asked.first())
        return out
    }
}
