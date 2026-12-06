package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1105] 動画（MP4 / MOV）のメタデータの区画を、大きさを変えずに空き領域へ書き換える。 */
class VideoMetadataTest {

    private fun atom(type: String, vararg children: ByteArray): ByteArray {
        val body = children.fold(ByteArray(0)) { acc, c -> acc + c }
        val size = 8 + body.size
        return byteArrayOf((size ushr 24).toByte(), (size ushr 16).toByte(), (size ushr 8).toByte(), size.toByte()) +
            type.map { it.code.toByte() }.toByteArray() + body
    }
    private fun text(s: String) = s.encodeToByteArray()
    private fun contains(b: ByteArray, needle: String): Boolean {
        val n = needle.encodeToByteArray()
        return (0..b.size - n.size).any { i -> n.indices.all { b[i + it] == n[it] } }
    }
    private fun types(b: ByteArray): List<String> {   // 先頭の階層の種類
        val out = ArrayList<String>(); var i = 0
        while (i + 8 <= b.size) {
            val size = ((b[i].toInt() and 0xFF) shl 24) or ((b[i + 1].toInt() and 0xFF) shl 16) or ((b[i + 2].toInt() and 0xFF) shl 8) or (b[i + 3].toInt() and 0xFF)
            out += b.copyOfRange(i + 4, i + 8).decodeToString(); if (size < 8) break; i += size
        }
        return out
    }

    private val ftyp = atom("ftyp", text("isom0000isomiso2"))
    private val mdat = atom("mdat", ByteArray(64) { (it + 1).toByte() })   // 映像・音声の本体
    private val mvhd = atom("mvhd", ByteArray(20) { 7 })
    private val tkhd = atom("tkhd", ByteArray(12) { 9 })

    @Test
    fun location_and_device_metadata_are_wiped_without_changing_the_size() {
        // iPhone の動画に近い形: moov/meta に位置、moov/udta に ©xyz、トラックにも udta
        val movie = ftyp + atom(
            "moov",
            mvhd,
            atom("udta", atom("©xyz", text("+35.6895+139.6917/"))),
            atom("meta", text("com.apple.quicktime.location.ISO6709 +35.6895+139.6917/ iPhone 15")),
            atom("trak", tkhd, atom("udta", text("track made on iPhone")), atom("mdia", ByteArray(16) { 3 })),
        ) + mdat
        val before = movie.copyOf()

        assertEquals(3, VideoMetadata.stripInPlace(movie))

        assertEquals(before.size, movie.size)                       // 大きさは同じ
        assertFalse(contains(movie, "+35.6895"))                    // 位置が残っていない
        assertFalse(contains(movie, "iPhone"))
        assertEquals(listOf("ftyp", "moov", "mdat"), types(movie))  // 並びは同じ
        // 映像・音声の本体と、再生に要る区画はバイト単位で同じ
        assertContentEquals(before.copyOfRange(before.size - mdat.size, before.size), movie.copyOfRange(movie.size - mdat.size, movie.size))
        assertTrue(contains(movie, "mvhd")); assertTrue(contains(movie, "tkhd")); assertTrue(contains(movie, "mdia"))
        assertFalse(contains(movie, "udta")); assertFalse(contains(movie, "meta"))
        // もう一度かけても何も起きない
        assertEquals(0, VideoMetadata.stripInPlace(movie))
    }

    @Test
    fun moov_at_the_end_and_64bit_sizes_are_handled() {
        // moov が後ろにある（faststart でない）動画。64 ビットの大きさの区画も読み飛ばせる
        val big = byteArrayOf(0, 0, 0, 1) + text("mdat") + byteArrayOf(0, 0, 0, 0, 0, 0, 0, 24) + ByteArray(8) { 5 }
        val movie = ftyp + big + atom("moov", mvhd, atom("udta", atom("loci", text("Tokyo"))))
        assertEquals(1, VideoMetadata.stripInPlace(movie))
        assertFalse(contains(movie, "Tokyo"))
        assertTrue(contains(movie, "mvhd"))
    }

    @Test
    fun broken_or_other_data_is_left_alone() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte()) + ByteArray(32)
        val jpegBefore = jpeg.copyOf()
        assertEquals(0, VideoMetadata.stripInPlace(jpeg))
        assertContentEquals(jpegBefore, jpeg)
        assertFalse(VideoMetadata.isIsoMedia(jpeg))
        // 大きさが範囲を超える区画に当たったら、そこで止める（範囲の外を書かない）
        val broken = ftyp + byteArrayOf(0x7F, 0, 0, 0) + text("moov") + ByteArray(16)
        val brokenBefore = broken.copyOf()
        assertEquals(0, VideoMetadata.stripInPlace(broken))
        assertContentEquals(brokenBefore, broken)
        assertEquals(0, VideoMetadata.stripInPlace(ByteArray(0)))
    }

    @Test
    fun the_upload_sanitizer_cleans_videos_in_place_and_images_as_a_copy() {
        val movie = ftyp + atom("moov", mvhd, atom("udta", atom("©xyz", text("+35.6895+139.6917/")))) + mdat
        val sent = UploadSanitizer.clean(movie, "video/mp4")
        assertTrue(sent === movie)
        assertFalse(contains(sent, "+35.6895"))
        // mime が付いていない動画も中身で見分ける
        val unnamed = ftyp + atom("moov", atom("meta", text("location +35.6895")))
        assertFalse(contains(UploadSanitizer.clean(unnamed, "application/octet-stream"), "+35.6895"))
        // 取り除けない形式はそのまま
        val other = text("not media")
        assertTrue(UploadSanitizer.clean(other, "image/webp") === other)
    }
}
