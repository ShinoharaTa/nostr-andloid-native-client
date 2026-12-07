package app.nostrdeck.ui

/**
 * 共有シートからほかのアプリが渡してくる画像の受け入れ条件。
 * 渡される URI と中身は送り側のアプリが決めるので、添付する前に「ほかのアプリが公開している画像」であることを確かめる。
 */
object SharedImageInput {
    /** 1 枚として読む大きさの上限。超えるものは添付しない（共有の入口で端末のメモリを使い切らない）。 */
    const val MAX_BYTES = 64 * 1024 * 1024

    /**
     * 受け取ってよい URI か。`content://` で、権限元（authority）がこのアプリ自身（[ownPackage] とその配下）でないもの。
     * ファイルのパスを直接指す URI や、このアプリ自身の領域を指す URI は受け取らない。
     */
    fun acceptableUri(uri: String, ownPackage: String): Boolean {
        val u = uri.trim()
        if (!u.startsWith("content://", ignoreCase = true)) return false
        val authority = u.substring("content://".length).takeWhile { it != '/' && it != '?' && it != '#' }
            .substringAfterLast('@').lowercase()
        if (authority.isEmpty()) return false
        val own = ownPackage.lowercase()
        if (own.isNotEmpty() && (authority == own || authority.startsWith("$own."))) return false
        return true
    }

    /** 中身の先頭から見た画像の種類。画像でなければ null（添付しない）。送り側が名乗った種類は使わない。 */
    fun imageMime(bytes: ByteArray): String? {
        sniffImageMime(bytes)?.let { return it }
        fun ascii(from: Int, s: String) = s.indices.all { i -> bytes.getOrNull(from + i)?.toInt() == s[i].code }
        return if (ascii(4, "ftyp") && (ascii(8, "avif") || ascii(8, "avis"))) "image/avif" else null
    }
}
