package app.nostrdeck.ui

import java.io.File

/**
 * [#1049] カスタム絵文字の画像のディスク上の置き場（Desktop）。ファイル名は [emojiCacheFileName]。
 * 取り直せるものなので、上限（[EMOJI_DISK_MAX_BYTES]）を超えたら古いものから消す。
 */
internal object EmojiImageFiles {
    /** 置き場（起動時に入れる。Main.kt がアプリのディレクトリの下を入れる）。入っていなければ読み書きしない。 */
    @Volatile
    var dir: File? = null

    @Volatile
    private var pruned = false

    fun read(name: String): ByteArray? =
        runCatching { dir?.let { File(it, name) }?.takeIf { it.isFile }?.readBytes() }.getOrNull()

    fun write(name: String, bytes: ByteArray) {
        val d = dir ?: return
        runCatching {
            d.mkdirs()
            // 書きかけのファイルを読まないよう、別名に書いてから置き換える
            val tmp = File(d, "$name.tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(File(d, name))) tmp.delete()
        }
        if (!pruned) { pruned = true; prune() }
    }

    fun clear() {
        runCatching { dir?.listFiles()?.forEach { it.delete() } }
    }

    /** 上限を超えていたら、更新が古いものから消す（起動ごとに 1 回、最初に書いたとき）。 */
    private fun prune() {
        runCatching {
            val files = dir?.listFiles()?.filter { it.isFile } ?: return
            var total = files.sumOf { it.length() }
            if (total <= EMOJI_DISK_MAX_BYTES) return
            for (f in files.sortedBy { it.lastModified() }) {
                if (total <= EMOJI_DISK_KEEP_BYTES) break
                val size = f.length()
                if (f.delete()) total -= size
            }
        }
    }
}
