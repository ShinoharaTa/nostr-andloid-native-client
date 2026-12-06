package app.nostrdeck.model

/**
 * [#1105] 動画（MP4 / MOV）のメタデータを、映像・音声に触らずに取り除く。
 *
 * 撮影した動画には、撮影場所（GPS）・機種・撮影日時などが入っている。入っている場所は
 *  - `moov/udta`（ユーザーデータ。`©xyz` = 位置、`loci`、iTunes 形式の `meta` など）
 *  - `moov/meta`（QuickTime のメタデータ。iPhone の位置 `com.apple.quicktime.location.ISO6709` はここ）
 *  - トラックごとの `trak/udta`・`trak/meta`
 * で、どれも再生には要らない。区画ごと取り除くと後ろのデータの位置がずれ、チャンクの位置の表（stco / co64）を
 * 全部書き直すことになるので、**区画の種類を `free`（空き領域）に書き換えて中身を 0 で埋める**。大きさが変わらないので、
 * ほかの部分は 1 バイトも動かない。
 *
 * 作成日時（mvhd / tkhd / mdhd の中の時刻）は残る（位置ではないので触らない）。
 */
object VideoMetadata {
    private const val FREE = 0x66726565   // "free"
    private const val MOOV = 0x6D6F6F76   // "moov"
    private const val TRAK = 0x7472616B   // "trak"
    private const val UDTA = 0x75647461   // "udta"
    private const val META = 0x6D657461   // "meta"
    private const val FTYP = 0x66747970   // "ftyp"

    /** MP4 / MOV（ISO Base Media）らしいか。先頭の区画が `ftyp`、または先頭付近に `moov` / `mdat` がある。 */
    fun isIsoMedia(b: ByteArray): Boolean {
        if (b.size < 12) return false
        val type = i32(b, 4)
        return type == FTYP || type == MOOV || type == 0x6D646174 /* mdat */ || type == 0x77696465 /* wide */
    }

    /**
     * メタデータの区画を空き領域に書き換える。**渡した配列を直接書き換える**（動画は大きいので写しを作らない）。
     * 戻り値は書き換えた区画の数。MP4 / MOV でない・壊れているものは、分かる範囲だけ処理する（0 のこともある）。
     */
    fun stripInPlace(b: ByteArray): Int {
        if (!isIsoMedia(b)) return 0
        var wiped = 0
        forEachAtom(b, 0, b.size) { type, start, payload, end ->
            if (type == MOOV) wiped += wipeIn(b, payload, end, depth = 0)
        }
        return wiped
    }

    /** [from, to) にある区画のうち、udta / meta を空き領域にし、trak の中も同じように見る。 */
    private fun wipeIn(b: ByteArray, from: Int, to: Int, depth: Int): Int {
        var wiped = 0
        forEachAtom(b, from, to) { type, start, payload, end ->
            when {
                type == UDTA || type == META -> {
                    putI32(b, start + 4, FREE)
                    b.fill(0, payload, end)
                    wiped++
                }
                type == TRAK && depth == 0 -> wiped += wipeIn(b, payload, end, depth = 1)
            }
        }
        return wiped
    }

    /**
     * [from, to) に並ぶ区画を順に渡す（種類、区画の先頭、中身の先頭、区画の終わり）。
     * 大きさがおかしい区画に当たったら、そこで止める（範囲の外は読まない・書かない）。
     */
    private inline fun forEachAtom(b: ByteArray, from: Int, to: Int, visit: (type: Int, start: Int, payload: Int, end: Int) -> Unit) {
        var i = from
        while (i + 8 <= to) {
            val size32 = i32(b, i).toLong() and 0xFFFFFFFFL
            val type = i32(b, i + 4)
            var header = 8
            val size: Long = when (size32) {
                0L -> (to - i).toLong()                                   // 終わりまで
                1L -> {                                                   // 64 ビットの大きさ
                    if (i + 16 > to) return
                    header = 16
                    (i32(b, i + 8).toLong() shl 32) or (i32(b, i + 12).toLong() and 0xFFFFFFFFL)
                }
                else -> size32
            }
            if (size < header || size > (to - i).toLong()) return
            val end = i + size.toInt()
            visit(type, i, i + header, end)
            i = end
        }
    }

    private fun i32(b: ByteArray, at: Int): Int =
        ((b[at].toInt() and 0xFF) shl 24) or ((b[at + 1].toInt() and 0xFF) shl 16) or
            ((b[at + 2].toInt() and 0xFF) shl 8) or (b[at + 3].toInt() and 0xFF)

    private fun putI32(b: ByteArray, at: Int, v: Int) {
        b[at] = (v ushr 24).toByte(); b[at + 1] = (v ushr 16).toByte(); b[at + 2] = (v ushr 8).toByte(); b[at + 3] = v.toByte()
    }
}

/**
 * [#1105] アップロードする直前の、最後の確認。画面側の加工（[app.nostrdeck.ui.processImage]）を通っていないバイト列が
 * 来ても、取り除けるメタデータ（JPEG / PNG の EXIF など、MP4 / MOV の位置・機種など）は必ず落としてから送る。
 */
object UploadSanitizer {
    /**
     * 送るバイト列を返す。画像（JPEG / PNG）は取り除いた写し（取り除くものが無ければ元の配列）。
     * 動画は [bytes] を直接書き換えて同じ配列を返す。ほかの形式はそのまま。
     */
    fun clean(bytes: ByteArray, mime: String): ByteArray {
        if (mime.startsWith("video/") || VideoMetadata.isIsoMedia(bytes)) {
            VideoMetadata.stripInPlace(bytes)
            return bytes
        }
        return ImageMetadata.strip(bytes) ?: bytes
    }
}
