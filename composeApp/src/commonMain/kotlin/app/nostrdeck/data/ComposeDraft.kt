package app.nostrdeck.data

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * [#1137] 投稿の下書きの規則（純関数と、入力中の自動保存）。
 *
 * 下書きはシートを閉じたとき（onDispose）にしか保存していなかったので、裏で OS にプロセスを止められると書きかけが消えた。
 * 入力が止まって [AUTOSAVE_DELAY_MS] たったら保存する（[autosave]）。
 * 返信・引用の下書きは新規投稿とは別の 1 枠に、相手の投稿の id を付けて置く（[Target]）。同じ相手への返信・引用を
 * 開いたときだけ戻す（別の相手に、書きかけの返信を出さない）。
 */
internal object ComposeDraft {
    /** 入力が止まってから下書きを保存するまで。打つたびに書くと KV への書き込みが多すぎる */
    const val AUTOSAVE_DELAY_MS = 1_000L

    enum class Kind(val key: String) { REPLY("reply"), QUOTE("quote") }

    /** 返信・引用の相手（[eventId] は相手の投稿の id）。 */
    data class Target(val kind: Kind, val eventId: String)

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(target: Target, text: String): String = buildJsonObject {
        put("kind", JsonPrimitive(target.kind.key))
        put("id", JsonPrimitive(target.eventId))
        put("text", JsonPrimitive(text))
    }.toString()

    /** 返信・引用の枠 [raw] の相手。空・壊れていれば null。 */
    fun targetOf(raw: String?): Target? = runCatching {
        if (raw.isNullOrBlank()) return null
        val o = json.parseToJsonElement(raw).jsonObject
        val kind = Kind.entries.firstOrNull { it.key == o["kind"]?.jsonPrimitive?.content } ?: return null
        val id = o["id"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: return null
        Target(kind, id)
    }.getOrNull()

    /** 返信・引用の枠 [raw] が [target] のものなら、その本文。ほかの相手のもの・空なら null。 */
    fun textFor(raw: String?, target: Target): String? = runCatching {
        if (targetOf(raw) != target) return null
        json.parseToJsonElement(raw!!).jsonObject["text"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
    }.getOrNull()

    /**
     * [target] への返信・引用の本文が [text] になったとき、枠に書く値。書かなくてよければ null。
     *  - 本文があれば [target] の下書きで置き換える（枠は 1 つ。ほかの相手の書きかけは消える）
     *  - 本文が空なら、枠が [target] のものなら空にする。ほかの相手の書きかけは残す（開いて閉じただけで消さない）
     */
    fun nextSlot(current: String?, target: Target, text: String): String? = when {
        text.isNotBlank() -> encode(target, text)
        targetOf(current) == target -> ""
        else -> null
    }

    /**
     * 入力中の自動保存。[snapshots] が変わって [delayMs] のあいだ次の変化が無ければ [save] する
     * （打っている間は待ち、止まったら 1 度だけ書く）。最初の値（開いた時点の中身）では書かない。
     * 呼び出し側のコルーチンが止まるまで続く。
     */
    suspend fun <T> autosave(snapshots: Flow<T>, delayMs: Long = AUTOSAVE_DELAY_MS, save: (T) -> Unit) {
        snapshots.distinctUntilChanged().drop(1).collectLatest {
            delay(delayMs)
            save(it)
        }
    }
}
