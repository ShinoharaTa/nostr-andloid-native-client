package app.nostrdeck.ui

import android.net.Uri
import coil3.PlatformContext

/**
 * [#201] Android 実装。共有された content URI を ContentResolver で読み出す。
 * PlatformContext は Android では Context なので、そのまま ContentResolver を引ける。
 *
 * URI と中身は送り側のアプリが決める。[SharedImageInput] の条件（ほかのアプリの content URI・中身が画像・大きさの上限）に
 * 合うものだけを添付する。種類は中身から決める（送り側が名乗った種類は使わない）。
 */
actual fun readSharedImage(context: PlatformContext, uriString: String): PickedImage? = runCatching {
    if (!SharedImageInput.acceptableUri(uriString, context.packageName)) return null
    val uri = Uri.parse(uriString)
    val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > SharedImageInput.MAX_BYTES) return null
            out.write(buf, 0, n)
        }
        out.toByteArray()
    } ?: return null
    val mime = SharedImageInput.imageMime(bytes) ?: return null
    val name = uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "image"
    PickedImage(bytes, mime, name)
}.getOrNull()
