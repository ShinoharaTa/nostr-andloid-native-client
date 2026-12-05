package app.nostrdeck.ui

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
import app.nostrdeck.crypto.currentUnixTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data

/** [#277] デコード済みカスタム絵文字（全フレーム + 各フレームの表示時間 ms）。 */
internal class EmojiFrames(val frames: List<ImageBitmap>, val durationsMs: List<Int>) {
    /** [#1049] メモリに占める大きさ（全フレームのピクセル。1 ピクセル 4 バイト）。 */
    val byteSize: Long = frames.sumOf { it.width.toLong() * it.height * 4 }
}

/**
 * [#277] カスタム絵文字のフェッチ + Skia Codec デコード + キャッシュ。
 * [#1049] 取得した画像は**ディスクに残す**（[EmojiImageFiles]）。以前はメモリに 128 個持つだけだったので、
 * 起動のたびに全部取り直し、128 個を超える絵文字リストではピッカーを開くたびに取り直していた。
 * 読み込みの順は ディスク → 圧縮プロキシ（アニメ保持・回線で変えない URL）→ 元 URL。メモリの持ち方は [EmojiLoadCache]。
 */
internal object EmojiFrameCache {
    private val client by lazy { HttpClient() }
    /** 同時に取りに行く数（ピッカーを開いた直後に、見えている絵文字ぶんが一斉に走る）。 */
    private val gate = Semaphore(6)
    private val cache = EmojiLoadCache<EmojiFrames>(
        maxCost = EMOJI_MEMORY_MAX_BYTES,
        costOf = { it.byteSize },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        nowSec = ::currentUnixTime,
        loader = ::fetch,
    )

    /** 読み込み済みならその場で返す（最初の描画から絵を出す）。 */
    fun peek(url: String): EmojiFrames? = cache.peek(url)

    suspend fun load(url: String): EmojiFrames? = cache.load(url)

    /** メモリとディスクの両方を消す（アカウントの削除）。 */
    suspend fun clear() {
        cache.clear()
        withContext(Dispatchers.Default) { EmojiImageFiles.clear() }
    }

    private suspend fun fetch(url: String): EmojiFrames? {
        val name = emojiCacheFileName(url)
        EmojiImageFiles.read(name)?.let { bytes -> decode(bytes)?.let { return it } }
        return gate.withPermit {
            val origin = url.trim()
            val proxied = emojiProxyUrl(url)
            download(proxied, name) ?: if (proxied != origin) download(origin, name) else null
        }
    }

    /** 取ってきてデコードできたら、その中身をディスクに残す。 */
    private suspend fun download(from: String, name: String): EmojiFrames? = runCatching {
        val bytes = client.get(from).readRawBytes()
        decode(bytes)?.also { EmojiImageFiles.write(name, bytes) }
    }.getOrNull()

    // 壊れた/未対応形式は Skia が例外を投げるため runCatching で null に落とす。
    internal fun decode(bytes: ByteArray): EmojiFrames? = runCatching { decodeOrThrow(bytes) }.getOrNull()

    private fun decodeOrThrow(bytes: ByteArray): EmojiFrames? {
        if (bytes.isEmpty()) return null
        val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
        val count = codec.frameCount
        if (count <= 0) return null
        val infos = codec.framesInfo
        val frames = ArrayList<ImageBitmap>(count)
        val durations = ArrayList<Int>(count)
        for (i in 0 until count) {
            val bmp = Bitmap()
            if (!bmp.allocPixels(codec.imageInfo)) return null
            codec.readPixels(bmp, i)
            frames.add(bmp.asComposeImageBitmap())
            durations.add(infos.getOrNull(i)?.duration?.takeIf { it > 0 } ?: 100)
        }
        return EmojiFrames(frames, durations)
    }
}
