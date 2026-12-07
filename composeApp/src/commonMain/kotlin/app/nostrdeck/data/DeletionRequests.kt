package app.nostrdeck.data

/**
 * [#1132] NIP-09 削除リクエスト（kind:5）の判定。
 *
 * - 対象が手元に無いうちに届いた kind:5 は、「対象の id + 依頼者の公開鍵」（[pendingKey]）で覚えておき、
 *   あとで届いた本体の作者が依頼者と一致したときだけ捨てる。作者を確かめずに捨てると、他人が
 *   `["e", <あなたの投稿>]` を含む kind:5 を出すだけで手元から消せてしまう。
 * - addressable（30000-39999）は座標 `<kind>:<pubkey>:<d>` で消える。d はタグ索引に入れていないので、
 *   版の tags から [dTagOf] で取り出して照合する。
 */
object DeletionRequests {
    /**
     * 対象が手元に無い kind:5 を覚える鍵（`deleted_event` の id 列に入れる）。`:` を含むので、
     * 本物の event id（64 桁の 16 進）とは重ならない。公開鍵は 64 桁の固定長なので、末尾は必ず依頼者になる。
     */
    fun pendingKey(targetId: String, requester: String): String = "$targetId:$requester"

    /** e タグの値が event id の形（64 桁の 16 進・小文字）か。形の違う値は覚えない。 */
    fun isEventId(value: String): Boolean =
        value.length == 64 && value.all { it in '0'..'9' || it in 'a'..'f' }

    /** addressable の d（最初の d タグの値。無ければ空。NIP-01）。 */
    fun dTagOf(tags: List<List<String>>): String =
        tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: ""
}
