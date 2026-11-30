package app.nostrdeck.ui

import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.kotlincrypto.hash.sha2.SHA256

/**
 * [#1049] カスタム絵文字の画像の、メモリ上のキャッシュ（iOS / Desktop の自前デコード用。Android は Coil が持つ）。
 *
 *  - 上限は**容量**（[maxCost]。[costOf] の合計）。超えたら、最後に使ってから一番時間が経ったものから捨てる。
 *    以前は 128 個で打ち切っていたので、絵文字リストが 128 個を超えるとピッカーを開くたびに取り直していた。
 *  - [peek] は読み込み済みならその場で返す（最初の描画から絵が出る。空の枠を挟まない）。
 *  - 同じ URL を同時に頼まれたら、読み込みは 1 回だけ（ピッカーの「最近」と一覧の両方に同じ絵文字が出る）。
 *    頼んだ側が画面から消えても読み込みは続ける（[scope] で走らせる）ので、次に出たときには済んでいる。
 *  - 読み込めなかった URL は [retryAfterSec] のあいだだけ覚える（スクロールのたびに取りに行かない。
 *    以前はプロセスが終わるまで覚えていたので、圏外で開くと絵文字が出ないままになった）。
 *
 * 取得とデコード（とディスクの読み書き）は [loader] の仕事。
 */
internal class EmojiLoadCache<T : Any>(
    private val maxCost: Long,
    private val costOf: (T) -> Long,
    private val scope: CoroutineScope,
    private val nowSec: () -> Long,
    private val retryAfterSec: Long = 60L,
    private val loader: suspend (String) -> T?,
) {
    /** 読み込み済みの値（ロックなしで読む。書き換えは [mutex] の中で入れ替える）。 */
    @Volatile
    private var ready: Map<String, T> = emptyMap()
    private val mutex = Mutex()
    /** キー → 容量。古い順（使うたびに末尾へ）。 */
    private val order = LinkedHashMap<String, Long>()
    private var total = 0L
    private val failedAt = HashMap<String, Long>()
    private val inflight = HashMap<String, Deferred<T?>>()

    /** 読み込み済みならその値（読み込みは始めない）。 */
    fun peek(key: String): T? = ready[key]

    /** 読み込み済みならその値、無ければ読み込む。読み込めなければ null。 */
    suspend fun load(key: String): T? {
        val job = mutex.withLock {
            val hit = ready[key]
            if (hit != null) {
                order.remove(key)?.let { order[key] = it }   // 使ったので末尾へ
                return hit
            }
            val failed = failedAt[key]
            if (failed != null && nowSec() - failed < retryAfterSec) return null
            inflight.getOrPut(key) { scope.async { run(key) } }
        }
        return job.await()
    }

    private suspend fun run(key: String): T? {
        val value = runCatching { loader(key) }.getOrNull()
        mutex.withLock {
            inflight.remove(key)
            if (value == null) failedAt[key] = nowSec()
            else {
                failedAt.remove(key)
                put(key, value)
            }
        }
        return value
    }

    private fun put(key: String, value: T) {
        val cost = costOf(value)
        // 1 つで枠の 1/4 を超えるもの（縮められなかった大きなアニメーション）は持たない。
        if (cost > maxCost / 4) return
        val next = ready.toMutableMap()
        order.remove(key)?.let { total -= it }
        order[key] = cost
        total += cost
        next[key] = value
        while (total > maxCost && order.size > 1) {
            val oldest = order.keys.first()
            total -= order.remove(oldest) ?: 0L
            next.remove(oldest)
        }
        ready = next
    }

    suspend fun clear() = mutex.withLock {
        order.clear()
        total = 0L
        failedAt.clear()
        ready = emptyMap()
    }
}

/** [#1049] 絵文字の画像をディスクに置くときのファイル名（元の URL の SHA-256 の 16 進）。 */
internal fun emojiCacheFileName(url: String): String =
    SHA256().digest(url.trim().encodeToByteArray()).joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') }

/** [#1049] ディスクに置く絵文字の画像の上限と、超えたときに減らす先（バイト）。 */
internal const val EMOJI_DISK_MAX_BYTES = 64L * 1024 * 1024
internal const val EMOJI_DISK_KEEP_BYTES = 48L * 1024 * 1024

/** [#1049] メモリに持つデコード済みの絵文字の上限（バイト。ピクセルの合計）。 */
internal const val EMOJI_MEMORY_MAX_BYTES = 48L * 1024 * 1024
