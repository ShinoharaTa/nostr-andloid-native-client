package app.nostrdeck.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SharedImageInputTest {
    private val own = "net.shino3.nostrism"

    @Test
    fun acceptsContentUrisOfOtherApps() {
        assertTrue(SharedImageInput.acceptableUri("content://media/external/images/media/42", own))
        assertTrue(SharedImageInput.acceptableUri("content://com.google.android.apps.photos.contentprovider/0/1/x", own))
        assertTrue(SharedImageInput.acceptableUri("content://10@media/external/images/media/42", own))
    }

    @Test
    fun rejectsOtherSchemes() {
        assertFalse(SharedImageInput.acceptableUri("file:///sdcard/Pictures/a.jpg", own))
        assertFalse(SharedImageInput.acceptableUri("https://example.com/a.jpg", own))
        assertFalse(SharedImageInput.acceptableUri("/sdcard/Pictures/a.jpg", own))
        assertFalse(SharedImageInput.acceptableUri("", own))
        assertFalse(SharedImageInput.acceptableUri("content:///a.jpg", own))
    }

    @Test
    fun rejectsOwnAuthority() {
        assertFalse(SharedImageInput.acceptableUri("content://net.shino3.nostrism/a.jpg", own))
        assertFalse(SharedImageInput.acceptableUri("content://net.shino3.nostrism.fileprovider/files/a.jpg", own))
        assertFalse(SharedImageInput.acceptableUri("content://NET.shino3.Nostrism.fileprovider/files/a.jpg", own))
        assertFalse(SharedImageInput.acceptableUri("content://0@net.shino3.nostrism.fileprovider/files/a.jpg", own))
        // 名前が前方一致するだけの別アプリは受け取る
        assertTrue(SharedImageInput.acceptableUri("content://net.shino3.nostrismx.provider/a.jpg", own))
    }

    @Test
    fun mimeComesFromTheBytes() {
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 0x0D, 0x0A, 0x1A, 0x0A, 0, 0)
        assertEquals("image/png", SharedImageInput.imageMime(png))
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 0)
        assertEquals("image/jpeg", SharedImageInput.imageMime(jpeg))
        val avif = byteArrayOf(0, 0, 0, 0x1C) + "ftypavif".encodeToByteArray() + ByteArray(8)
        assertEquals("image/avif", SharedImageInput.imageMime(avif))
    }

    @Test
    fun nonImagesAreRejected() {
        assertNull(SharedImageInput.imageMime("<?xml version=\"1.0\"?><map></map>".encodeToByteArray()))
        assertNull(SharedImageInput.imageMime("SQLite format 3\u0000".encodeToByteArray()))
        assertNull(SharedImageInput.imageMime(ByteArray(0)))
    }
}
