package app.nostrdeck.data

/**
 * [#1131] 通知の 200 件の窓の決め方。
 *
 * 以前は新しい 200 件を取ってから、画面で「フォロー中のみ」とミュートで絞っていた。フォロー外・ミュート済みの相手からの
 * 通知が 200 件を占めると、絞ったあとが数件か空になる。相手で絞ってから 200 件を取る（SQL に相手の条件を渡す）。
 * また、created_at の上限が無く、未来の時刻のイベントが窓の先頭に居座り続けていた。窓に入れるのは、端末の今から
 * [FUTURE_TOLERANCE_SEC] 先までにする（SQL の条件）。取り込みの時点では捨てない: 端末の時計が遅れていると、
 * ほかの人の新しい投稿を何も取り込めなくなる。
 */
internal object NotificationWindow {
    /** 窓の件数（Nostr.sq の notificationsFor の LIMIT と同じ）。 */
    const val LIMIT = 200

    /**
     * 今より先の created_at を、通知の窓にどこまで入れるか（秒）。端末やリレーの時計のずれの分。
     * 多くのリレー（strfry の既定など）が受け付ける幅と同じ 15 分。
     */
    const val FUTURE_TOLERANCE_SEC = 900L

    /**
     * 1 回の問い合わせで SQL に渡す公開鍵の数の上限。SQLite の変数の上限（古い Android は 999）より小さく、
     * 自分の公開鍵などほかの変数の分を残す。フォローがこれより多ければ、分けて問い合わせて新しい順に合わせる。
     */
    const val SQL_KEYS_BUDGET = 900

    /**
     * 問い合わせの内容。[muted] は除く相手、[authorChunks] は相手を絞るときの公開鍵（問い合わせ 1 回ぶんずつ）。
     * [authorChunks] が null なら相手を絞らない。
     */
    data class Query(val muted: List<String>, val authorChunks: List<List<String>>?)

    /**
     * 「フォロー中のみ」（[followingOnly]）とミュートを隠すか（[hideMuted]）から、問い合わせの内容を決める。
     * ミュートが多すぎて 1 回に入らないときは SQL では除かない（今までどおり画面で絞る）。
     * フォローが空なら、相手を絞った問い合わせは Zap の受領だけを返す（画面の「フォロー中のみ」と同じく、ほかは出ない）。
     */
    fun plan(followingOnly: Boolean, hideMuted: Boolean, follows: Collection<String>, muted: Collection<String>): Query {
        val mutedKeys = if (hideMuted) muted.filter { it.isNotBlank() }.distinct().sorted() else emptyList()
        val mutedSql = if (mutedKeys.size <= SQL_KEYS_BUDGET / 2) mutedKeys else emptyList()
        if (!followingOnly) return Query(mutedSql, null)
        val authors = follows.filter { it.isNotBlank() }.distinct().sorted()
        val chunks = if (authors.isEmpty()) listOf(emptyList()) else authors.chunked(SQL_KEYS_BUDGET - mutedSql.size)
        return Query(mutedSql, chunks)
    }

    /** 分けて問い合わせた結果を、新しい順に [limit] 件にまとめる（同じ id は 1 件）。 */
    fun <T> newest(lists: List<List<T>>, limit: Int, createdAt: (T) -> Long, id: (T) -> String): List<T> =
        lists.flatten().distinctBy(id).sortedByDescending(createdAt).take(limit)
}
