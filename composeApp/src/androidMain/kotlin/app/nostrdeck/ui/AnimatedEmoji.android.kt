package app.nostrdeck.ui

import android.content.Context
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import app.nostrdeck.ProxyFallbackInterceptor
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.memory.MemoryCache
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.size.Dimension
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath

// Android: Coil の GIF/アニメ WebP デコーダで動かす。
// [#1049] 絵文字専用の ImageLoader（[EmojiImageCache]）を使う。
//  - URL は回線で変えない（[emojiProxyUrl]）。
//  - 大きさは表示サイズではなく固定（高さ [EMOJI_PROXY_HEIGHT_PX]）で頼む。表示サイズで頼むと、メモリのキャッシュが
//    画面ごと（タイムライン・通知・ピッカー）に別物になり、ピッカーを開くたびにディスクから読み直していた。
@Composable
actual fun AnimatedEmoji(url: String, contentDescription: String?, modifier: Modifier) {
    val context = LocalPlatformContext.current
    val request = remember(url, context) {
        ImageRequest.Builder(context)
            // [#861] 高さ基準で縮める（幅基準だと横長の絵文字の高さが潰れて粗くなる）。
            .data(emojiProxyUrl(url))
            .size(Size(Dimension.Undefined, Dimension(EMOJI_PROXY_HEIGHT_PX)))
            .build()
    }
    AsyncImage(
        model = request,
        imageLoader = EmojiImageCache.loader(context),
        contentDescription = contentDescription,
        contentScale = ContentScale.Fit,
        // [#861] 縦横比を記録する（表示の幅を決めるため）。
        onSuccess = { s -> EmojiAspect.record(url, s.result.image.width, s.result.image.height) },
        modifier = modifier,
    )
}

/**
 * [#1049] 絵文字専用の ImageLoader。投稿の画像（256MB の共有キャッシュ）と分けて、タイムラインの画像に
 * 押し出されないようにする。フェードはしない（キャッシュにある絵文字はその場で出す）。
 */
actual object EmojiImageCache {
    private const val DISK_DIR = "emoji_image_cache"
    private const val MEMORY_MAX_BYTES = 24L * 1024 * 1024

    @Volatile
    private var loader: ImageLoader? = null

    internal fun loader(context: PlatformContext): ImageLoader =
        loader ?: synchronized(this) { loader ?: build(context.applicationContext).also { loader = it } }

    private fun build(ctx: Context): ImageLoader =
        ImageLoader.Builder(ctx)
            .components {
                // 圧縮プロキシが特定ドメイン/TLD を拒否した場合は元 URL で取り直す（投稿の画像と同じ）。
                add(ProxyFallbackInterceptor)
                add(KtorNetworkFetcherFactory())
                if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory())
                else add(GifDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizeBytes(MEMORY_MAX_BYTES).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(ctx.cacheDir.resolve(DISK_DIR).path.toPath())
                    .maxSizeBytes(EMOJI_DISK_MAX_BYTES)
                    .build()
            }
            .crossfade(false)
            .build()

    actual suspend fun clear(context: PlatformContext) {
        val l = loader(context)
        l.memoryCache?.clear()
        withContext(Dispatchers.IO) { l.diskCache?.clear() }
    }
}
