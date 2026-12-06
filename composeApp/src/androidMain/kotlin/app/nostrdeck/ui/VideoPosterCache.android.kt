package app.nostrdeck.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/**
 * [#1088] 動画のポスター（1 フレーム目）の保存。
 *
 * imeta にサムネイルの無い動画は、動画そのものから 1 フレーム目を取る。動画 1 本で数 MB を受信することがあり
 * （計測では 6 MB）、以前は保存していなかったので、スクロールで画面に入るたびに取り直していた。
 * 取ったフレームを縮めて端末（キャッシュ）に保存し、同じ動画は 1 度しか取らない。取れなかった動画も覚えて、
 * このセッションでは取り直さない。
 */
internal object VideoPosterCache {
    private const val DIR = "video_posters"
    /** 保存する枚数の上限（古いものから消す）。 */
    private const val MAX_FILES = 200
    /** 保存する絵の長い辺（px）。タイムラインのカードには十分。 */
    private const val MAX_EDGE = 720
    private const val JPEG_QUALITY = 80

    /** 直近に出した絵（スクロールで戻ったときにファイルを読み直さない）。 */
    private val memory = LruCache<String, Bitmap>(8)
    private val failed = HashSet<String>()
    private val locks = HashMap<String, Mutex>()

    /** メモリにあればすぐ返す（無ければ null。[load] で読む）。 */
    fun cached(url: String): ImageBitmap? = memory.get(url)?.asImageBitmap()

    /**
     * ポスターを返す。メモリ → 端末の保存 → [allowNetwork] なら動画から取る、の順。
     * [allowNetwork] = false（モバイル回線）のときは、保存済みのものだけを返す。
     */
    suspend fun load(context: Context, url: String, allowNetwork: Boolean): ImageBitmap? = withContext(Dispatchers.IO) {
        memory.get(url)?.let { return@withContext it.asImageBitmap() }
        val lock = synchronized(locks) { locks.getOrPut(url) { Mutex() } }
        try {
            lock.withLock {
                memory.get(url)?.let { return@withLock it.asImageBitmap() }
                val file = File(File(context.cacheDir, DIR), fileName(url))
                if (file.exists()) {
                    val saved = runCatching { BitmapFactory.decodeFile(file.path) }.getOrNull()
                    if (saved != null) {
                        file.setLastModified(System.currentTimeMillis())   // 使ったものを残す
                        memory.put(url, saved)
                        return@withLock saved.asImageBitmap()
                    }
                    file.delete()   // 壊れている
                }
                if (!allowNetwork || synchronized(failed) { url in failed }) return@withLock null
                val frame = fetchFirstFrame(url)
                if (frame == null) {
                    synchronized(failed) { failed.add(url) }
                    return@withLock null
                }
                val scaled = scaleDown(frame)
                runCatching { save(file, scaled) }
                memory.put(url, scaled)
                scaled.asImageBitmap()
            }
        } finally {
            synchronized(locks) { if (!lock.isLocked) locks.remove(url) }
        }
    }

    /** HTTP range で必要な部分だけを読む（それでも動画によっては数 MB になる）。 */
    private fun fetchFirstFrame(url: String): Bitmap? = runCatching {
        val mmr = MediaMetadataRetriever()
        try {
            mmr.setDataSource(url, emptyMap())
            mmr.getFrameAtTime(0)
        } finally {
            mmr.release()
        }
    }.getOrNull()

    private fun scaleDown(frame: Bitmap): Bitmap {
        val edge = maxOf(frame.width, frame.height)
        if (edge <= MAX_EDGE) return frame
        val ratio = MAX_EDGE.toFloat() / edge
        return Bitmap.createScaledBitmap(frame, (frame.width * ratio).toInt().coerceAtLeast(1), (frame.height * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun save(file: File, bitmap: Bitmap) {
        val dir = file.parentFile ?: return
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, it) }
        if (!tmp.renameTo(file)) tmp.delete()
        val files = dir.listFiles { f -> f.name.endsWith(".jpg") } ?: return
        if (files.size > MAX_FILES) {
            files.sortedBy { it.lastModified() }.take(files.size - MAX_FILES).forEach { it.delete() }
        }
    }

    private fun fileName(url: String): String =
        MessageDigest.getInstance("SHA-256").digest(url.encodeToByteArray())
            .joinToString("") { "%02x".format(it) } + ".jpg"
}
