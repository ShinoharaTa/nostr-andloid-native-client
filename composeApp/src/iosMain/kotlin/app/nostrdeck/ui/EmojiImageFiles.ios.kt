package app.nostrdeck.ui

import kotlin.concurrent.Volatile
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.usePinned
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.timeIntervalSince1970
import platform.Foundation.writeToFile

/**
 * [#1049] カスタム絵文字の画像のディスク上の置き場（iOS）。ファイル名は [emojiCacheFileName]。
 * Caches の下（バックアップされず、空きが足りなければ OS が消す。消えたら取り直す）。
 * 上限（[EMOJI_DISK_MAX_BYTES]）を超えたら古いものから消す。
 */
@OptIn(ExperimentalForeignApi::class)
internal object EmojiImageFiles {
    private val dir: String? by lazy {
        val caches = NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String
        caches?.let { "$it/emoji_images" }?.takeIf {
            NSFileManager.defaultManager.createDirectoryAtPath(it, withIntermediateDirectories = true, attributes = null, error = null)
        }
    }

    @Volatile
    private var pruned = false

    fun read(name: String): ByteArray? = dir?.let { NSData.dataWithContentsOfFile("$it/$name") }?.toByteArray()

    fun write(name: String, bytes: ByteArray) {
        val d = dir ?: return
        // atomically: 別名に書いてから置き換える（書きかけのファイルを読まない）
        bytes.toNSData().writeToFile("$d/$name", atomically = true)
        if (!pruned) { pruned = true; prune() }
    }

    fun clear() {
        val d = dir ?: return
        val fm = NSFileManager.defaultManager
        names(d).forEach { fm.removeItemAtPath("$d/$it", error = null) }
    }

    private fun names(d: String): List<String> =
        NSFileManager.defaultManager.contentsOfDirectoryAtPath(d, error = null)?.filterIsInstance<String>().orEmpty()

    private class Entry(val path: String, val size: Long, val modified: Double)

    /** 上限を超えていたら、更新が古いものから消す（起動ごとに 1 回、最初に書いたとき）。 */
    private fun prune() {
        val d = dir ?: return
        val fm = NSFileManager.defaultManager
        val entries = names(d).mapNotNull { name ->
            val path = "$d/$name"
            val attrs = fm.attributesOfItemAtPath(path, error = null) ?: return@mapNotNull null
            Entry(
                path,
                (attrs[NSFileSize] as? NSNumber)?.longLongValue ?: 0L,
                (attrs[NSFileModificationDate] as? NSDate)?.timeIntervalSince1970 ?: 0.0,
            )
        }
        var total = entries.sumOf { it.size }
        if (total <= EMOJI_DISK_MAX_BYTES) return
        for (e in entries.sortedBy { it.modified }) {
            if (total <= EMOJI_DISK_KEEP_BYTES) break
            if (fm.removeItemAtPath(e.path, error = null)) total -= e.size
        }
    }
}

@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun ByteArray.toNSData(): NSData =
    if (isEmpty()) NSData() else usePinned {
        NSData.create(bytes = it.addressOf(0), length = size.toULong())
    }

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray {
    val len = length.toInt()
    if (len == 0) return ByteArray(0)
    val ptr = bytes ?: return ByteArray(0)
    return ptr.readBytes(len)
}
