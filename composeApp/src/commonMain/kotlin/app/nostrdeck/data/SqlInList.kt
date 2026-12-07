package app.nostrdeck.data

import app.nostrdeck.db.Event
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/**
 * [#1122] SQL の `IN (?, …)` に渡す値の数を、SQLite の変数の上限より少なく抑える。
 *
 * Android 11 以下の SQLite は、1 つの文に書ける変数が 999 個まで（SQLITE_MAX_VARIABLE_NUMBER の既定）。
 * フォロー全員を渡すフォロー中の読み出し・ブックマークの id・リアクションの木の対象などは、
 * 値が多いと文が通らず、画面が空になる。
 *
 * 値が [CHUNK] 件を超えるときだけ [CHUNK] 件ずつに分けて引き、結果を合成する。
 * [CHUNK] 件以下なら今までどおり 1 回で引き、合成もしない（ふつうの利用者の読み出しは何も変わらない）。
 */
object SqlInList {
    /** 1 回に渡す値の数。同じ文のほかの引数（since・limit・隠したチャットなど）の分を残して 999 より小さくする。 */
    const val CHUNK = 900

    /** [CHUNK] 件ずつに分ける。超えないときは 1 つのまま（並びも重なりもそのまま）。 */
    fun <T> chunks(values: List<T>): List<List<T>> =
        if (values.size <= CHUNK) listOf(values) else values.distinct().chunked(CHUNK)

    /** 分けて引いて [merge] で合成する（1 回で済むときは [merge] を通さない）。 */
    fun <T, R> list(values: List<T>, merge: (List<R>) -> List<R> = { it }, query: (List<T>) -> List<R>): List<R> {
        val parts = chunks(values)
        return if (parts.size == 1) query(parts.single()) else merge(parts.flatMap(query))
    }

    /** [list] の Flow 版。どれかの塊が変われば合成し直す。 */
    fun <T, R> flow(values: List<T>, merge: (List<R>) -> List<R> = { it }, query: (List<T>) -> Flow<List<R>>): Flow<List<R>> {
        val parts = chunks(values)
        return if (parts.size == 1) query(parts.single())
        else combine(parts.map(query)) { rows -> merge(rows.flatMap { it }) }
    }

    /**
     * `ORDER BY created_at DESC LIMIT n` の文を分けて引いたときの合成。塊ごとの上位 n 件を合わせて、
     * 同じ行を 1 件にし（著者の OR 条件の文では、本文で当たった行がどの塊にも入る）、新しい順に n 件。
     */
    fun <R> newestFirst(limit: Int, id: (R) -> String, createdAt: (R) -> Long): (List<R>) -> List<R> =
        { rows -> rows.distinctBy(id).sortedByDescending(createdAt).take(limit) }

    /** [newestFirst] の event の行用。 */
    fun newestEvents(limit: Int): (List<Event>) -> List<Event> = newestFirst(limit, { it.id }, { it.created_at })

    /** `ORDER BY created_at ASC`（件数の上限なし）の文を分けて引いたときの合成。 */
    fun <R> oldestFirst(id: (R) -> String, createdAt: (R) -> Long): (List<R>) -> List<R> =
        { rows -> rows.distinctBy(id).sortedBy(createdAt) }
}
