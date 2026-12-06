package app.nostrdeck.ui

/**
 * [#1088] 取れないと分かった画像の URL を覚え、しばらく取りに行かない。
 *
 * 失敗した取得はキャッシュに残らないので、消えた画像は画面に入るたびに取りに行っていた
 * （1 回のスクロールで同じ URL に 28 回）。回線の不調など、やり直せば取れそうな失敗は覚えない。
 * 呼び出し側で排他すること（複数スレッドから呼ばれる）。
 */
internal class ImageFetchFailures(
    private val ttlMs: Long = 10 * 60_000L,
    private val cap: Int = 500,
) {
    /** URL → 失敗した時刻（ミリ秒）。古いものから捨てる。 */
    private val failedAt = LinkedHashMap<String, Long>()

    fun record(key: String, nowMs: Long) {
        failedAt.remove(key)
        failedAt[key] = nowMs
        while (failedAt.size > cap) failedAt.remove(failedAt.keys.first())
    }

    /** [ttlMs] のあいだは true。過ぎていたら忘れて false（取り直す）。 */
    fun recentlyFailed(key: String, nowMs: Long): Boolean {
        val at = failedAt[key] ?: return false
        if (nowMs - at < ttlMs) return true
        failedAt.remove(key)
        return false
    }

    companion object {
        /**
         * やり直しても取れない失敗か。[httpStatus] は HTTP の応答コード（応答が無ければ null）、[io] は通信の失敗か。
         *  - 4xx（無い・拒否）は取れない。408 / 429 は一時的なので除く。5xx も一時的とみなす
         *  - 応答が無い失敗のうち、通信の失敗（切断・タイムアウト・オフライン）はやり直せる。それ以外（画像として読めない）は取れない
         */
        fun isDefinitive(httpStatus: Int?, io: Boolean): Boolean =
            if (httpStatus != null) httpStatus in 400..499 && httpStatus != 408 && httpStatus != 429 else !io
    }
}
