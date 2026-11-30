package app.nostrdeck.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * [#1061] フォロー中のタイムラインに出さないパブリックチャット（NIP-28 のチャンネル）1 件。
 * [name] は隠したときの名前（設定の一覧に出す。チャンネルの情報が手元に無くても読めるように控える）。
 */
@Serializable
data class HiddenChat(val id: String, val name: String = "")

/**
 * [#1061] フォロー中のタイムラインに出さないパブリックチャットの一覧。**この端末だけの設定**
 * （同期しない。ミュートリスト kind:10000 には入れない）。ルームを開く・通知・ほかのカラムには関係しない。
 * ここは純関数だけ。保存と、フィードから除く処理は EventRepository 側。
 */
object HiddenChats {
    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = ListSerializer(HiddenChat.serializer())

    /** 保存値を読む。無い・壊れているときは空。id が空のもの・同じ id の 2 つ目は捨てる。 */
    fun decode(raw: String?): List<HiddenChat> =
        if (raw.isNullOrBlank()) emptyList()
        else runCatching { json.decodeFromString(serializer, raw) }.getOrDefault(emptyList())
            .filter { it.id.isNotBlank() }.distinctBy { it.id }

    fun encode(list: List<HiddenChat>): String = json.encodeToString(serializer, list)

    /** [id] を隠す（末尾に足す）。もう入っていれば、名前が分かったときだけ名前を入れ直す。 */
    fun hide(list: List<HiddenChat>, id: String, name: String?): List<HiddenChat> {
        if (id.isBlank()) return list
        val clean = name?.trim().orEmpty()
        val at = list.indexOfFirst { it.id == id }
        return when {
            at < 0 -> list + HiddenChat(id, clean)
            clean.isNotEmpty() && list[at].name != clean -> list.toMutableList().also { it[at] = HiddenChat(id, clean) }
            else -> list
        }
    }

    /** [id] を出す（一覧から外す）。 */
    fun show(list: List<HiddenChat>, id: String): List<HiddenChat> = list.filter { it.id != id }
}
