package app.nostrdeck

import android.content.Intent
import android.net.Uri
import android.net.ConnectivityManager
import android.net.Network
import android.os.Bundle
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import app.nostrdeck.crypto.Nip19
import app.nostrdeck.data.EventRepository
import app.nostrdeck.state.ExternalIntent
import app.nostrdeck.state.ExternalIntents
import app.nostrdeck.db.DriverFactory
import app.nostrdeck.db.createDatabase
import app.nostrdeck.signer.AndroidExternalSigner
import app.nostrdeck.signer.AndroidNosskey
import app.nostrdeck.signer.ExternalSignerHost
import app.nostrdeck.signer.KeystoreKeyVault
import app.nostrdeck.signer.Nip46Manager
import app.nostrdeck.signer.Nip55Bridge
import app.nostrdeck.signer.NosskeyBridge
import app.nostrdeck.signer.NosskeyHost
import app.nostrdeck.signer.SharedPrefsNip46Store
import app.nostrdeck.signer.SignerProvider
import android.os.Build
import app.nostrdeck.ui.ImageProxy
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.gif.GifDecoder
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.network.HttpException
import coil3.network.ktor3.KtorNetworkFetcherFactory
import coil3.request.ErrorResult
import coil3.request.ImageResult
import coil3.request.crossfade
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.coroutines.cancellation.CancellationException
import okio.Path.Companion.toPath

/** [#150] 既定リレー。端末の言語で切替（日本語なら日本リレーを含む）。初回シードのみに使う。 */
private val DEFAULT_RELAYS = app.nostrdeck.data.defaultRelaysFor(java.util.Locale.getDefault().language)

/** 共有シートから 1 回で受け取る画像の枚数の上限。 */
private const val SHARED_IMAGE_MAX = 20

class MainActivity : ComponentActivity() {

    // [#78] 未捕捉例外でアプリごと落とさない防御の底。リレーIO等の非同期例外はログに留める
    // （SupervisorJob は兄弟キャンセルを防ぐだけで、未捕捉例外はプロセスを殺すため必須）。
    private val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, t -> Log.e("Nostrism", "uncaught in appScope", t) }
    )
    private lateinit var repository: EventRepository

    // フォアグラウンド中にネットワークが復帰したら、バックオフ待機中のリレーを即再接続させる。
    private val connectivityManager by lazy { getSystemService(ConnectivityManager::class.java) }
    private val netCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            if (::repository.isInitialized) repository.onForeground()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // 画像: メモリ + ディスクキャッシュ(上限256MB)。URL はプロキシで圧縮済み。
        SingletonImageLoader.setSafe { ctx ->
            ImageLoader.Builder(ctx)
                .components {
                    // 圧縮プロキシが特定ドメイン/TLD を拒否した場合は元 URL で取り直す。
                    add(ProxyFallbackInterceptor)
                    add(KtorNetworkFetcherFactory())
                    // アニメ GIF / WebP を動かす。API28+ は ImageDecoder ベース、
                    // それ未満(26/27)は giflib ベースの GifDecoder にフォールバック。
                    if (Build.VERSION.SDK_INT >= 28) add(AnimatedImageDecoder.Factory())
                    else add(GifDecoder.Factory())
                }
                .memoryCache { MemoryCache.Builder().maxSizePercent(ctx, 0.20).build() }
                .diskCache {
                    DiskCache.Builder()
                        .directory(cacheDir.resolve("image_cache").path.toPath())
                        .maxSizeBytes(256L * 1024 * 1024)
                        .build()
                }
                .crossfade(true)
                .build()
        }

        // 鍵保管を Android Keystore 実装に差し替える。nsec の取り込み/新規生成は
        // ここで注入した vault に永続化され、再起動後も同じ鍵が復元される。
        // 鍵未設定なら useVault が新規生成する（=毎インストールに永続 ID が付く）。
        SignerProvider.useVault(KeystoreKeyVault(applicationContext))

        // [#39] NIP-55: 外部署名アプリ(Amber)連携を配線。ランチャー登録は STARTED 前(=onCreate)に行う。
        // 保存済みの NIP-55 セッションがあれば、リポジトリ生成前にローカル鍵から外部署名へ差し替える
        // （start() が SignerProvider から正しい公開鍵を読むように）。
        Nip55Bridge.register(this)
        ExternalSignerHost.provider = AndroidExternalSigner(applicationContext)
        // [#Nosskey] パスキー(WebAuthn PRF)保護。Credential Manager 用に Activity を渡す。
        NosskeyBridge.activity = this
        NosskeyHost.provider = AndroidNosskey(applicationContext)
        // [#41] NIP-46（bunker）マネージャを初期化（appScope + 永続化ストア注入）。
        Nip46Manager.init(appScope, SharedPrefsNip46Store(applicationContext))
        // [#7] NWC（ウォレット接続）。保存済み接続があれば復元する。
        app.nostrdeck.wallet.NwcManager.init(appScope, app.nostrdeck.wallet.KeystoreNwcStore(applicationContext))
        app.nostrdeck.wallet.NwcManager.restore()
        // 保存済みの外部/保護セッションを復元（優先: NIP-55 → NIP-46 →（無ければ）Nosskey は identity のみ）。
        if (!AndroidExternalSigner.restore(applicationContext) && !Nip46Manager.restore()) {
            AndroidNosskey.restore(applicationContext)
        }

        // [#359] 回線種別（Wi-Fi/モバイル）監視に Application context を渡す（Repository 生成前）。
        app.nostrdeck.data.NetworkPolicy.appContext = applicationContext
        // [#879] 文字から作る絵文字のフォント（取り直せるのでキャッシュに置く）。
        app.nostrdeck.data.EmojiFontFiles.dir = java.io.File(cacheDir, "emoji_fonts")
        // [#948] 読み上げ: 声のモデルの置き場（取り直しになるのでキャッシュではなくアプリのデータの置き場）と、WebView 用の Context
        app.nostrdeck.data.TtsModelFiles.dir = java.io.File(filesDir, "zen-tts-models")
        app.nostrdeck.data.SpeechEngineHost.context = applicationContext

        val db = createDatabase(DriverFactory(applicationContext))
        // 各カラムが表示時に自分のフィルタで購読する（カラム=REQ ライフサイクル）。
        repository = EventRepository(db, appScope, DEFAULT_RELAYS).apply { start() }

        setContent {
            // [#152] ステータスバー/ナビバーのアイコン色をテーマに追従させる
            // （ライトテーマで白アイコンのままだと見えない）。
            val mode by repository.themeModeFlow().collectAsState()
            // [#258] CUSTOM は背景色の輝度でダーク扱いかを決める（バーのアイコン色を合わせる）。
            val custom by repository.customThemeFlow().collectAsState()
            val dark = when (mode) {
                app.nostrdeck.model.ThemeMode.SYSTEM -> androidx.compose.foundation.isSystemInDarkTheme()
                app.nostrdeck.model.ThemeMode.LIGHT -> false
                app.nostrdeck.model.ThemeMode.DARK -> true
                app.nostrdeck.model.ThemeMode.CUSTOM ->
                    app.nostrdeck.model.CustomThemePrefs.luminance(custom.bg) < 0.5
            }
            androidx.compose.runtime.LaunchedEffect(dark) {
                val t = android.graphics.Color.TRANSPARENT
                enableEdgeToEdge(
                    statusBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                    navigationBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                )
            }
            App(repository)
        }

        // [#100][#101] 起動 Intent（共有/ディープリンク）を処理。
        // 再生成（回転/プロセス復元）では再処理しない（savedInstanceState で判定）。
        if (savedInstanceState == null) handleExternalIntent(intent)
    }

    // [#100][#101] singleTask で起動中に共有/ディープリンクが届いたときの入口。
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleExternalIntent(intent)
    }

    /**
     * [#100][#101] 外部 Intent を解析して ExternalIntents に流す。
     * 消費（コンポーザー起動/画面遷移）はログイン状態を見られる App 側で行う。
     */
    private fun handleExternalIntent(intent: Intent?) {
        when (intent?.action) {
            // [#100][#201] 共有ターゲット（単一）: テキストは投稿初期値へ、画像はコンポーザーへ添付。
            Intent.ACTION_SEND -> {
                val type = intent.type.orEmpty()
                when {
                    type.startsWith("text/") -> {
                        // EXTRA_TEXT（+あれば EXTRA_SUBJECT を先頭行に）を投稿初期値へ。
                        val body = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                        val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()
                        val text = listOf(subject, body).filter { it.isNotBlank() }.joinToString("\n")
                        if (text.isNotBlank()) ExternalIntents.post(ExternalIntent.ShareText(text))
                    }
                    // [#201] 画像1枚（EXTRA_STREAM の単一 Uri）。受信側には読取権限が付与済み。
                    type.startsWith("image/") -> {
                        val uris = listOfNotNull(intent.streamUri()).sharedImageUris()
                        if (uris.isNotEmpty()) ExternalIntents.post(ExternalIntent.ShareImage(uris))
                    }
                }
            }
            // [#201] 共有ターゲット（複数）: EXTRA_STREAM の Uri 一覧を添付付きコンポーザーへ。
            Intent.ACTION_SEND_MULTIPLE -> {
                if (intent.type?.startsWith("image/") != true) return
                val uris = intent.streamUris().sharedImageUris()
                if (uris.isNotEmpty()) ExternalIntents.post(ExternalIntent.ShareImage(uris))
            }
            // [#101] nostr: ディープリンク（nostr:npub1… / nostr://npub1… の両形式を許容）。
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                if (uri.scheme != "nostr") return
                val bech = uri.schemeSpecificPart.orEmpty().removePrefix("//").trim()
                val external = when {
                    bech.startsWith("npub1") || bech.startsWith("nprofile1") ->
                        Nip19.mentionBechToHex(bech)?.let { ExternalIntent.OpenProfile(it) }
                    bech.startsWith("note1") || bech.startsWith("nevent1") ->
                        Nip19.eventBechToIdAndRelays(bech)?.let { (id, relays) ->
                            ExternalIntent.OpenEvent(id, relays)
                        }
                    // [#200] naddr（記事等の parameterized replaceable）→ 解決して開く。
                    bech.startsWith("naddr1") ->
                        Nip19.naddrDecode(bech)?.let { a ->
                            ExternalIntent.OpenAddr(a.kind, a.pubkey, a.dTag, a.relays)
                        }
                    else -> null
                }
                if (external != null) {
                    ExternalIntents.post(external)
                } else {
                    // naddr 等の未対応タイプ、または壊れた bech32。
                    Toast.makeText(this, "未対応のリンク形式です", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // [#201] EXTRA_STREAM（共有された content Uri）を API 差を吸収して取り出す。
    @Suppress("DEPRECATION")
    private fun Intent.streamUri(): Uri? =
        if (Build.VERSION.SDK_INT >= 33) getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else getParcelableExtra(Intent.EXTRA_STREAM)

    /** 共有で受け取る URI は、ほかのアプリの content URI だけ（[app.nostrdeck.ui.SharedImageInput]）。枚数にも上限を付ける。 */
    private fun List<Uri>.sharedImageUris(): List<String> =
        map { it.toString() }
            .filter { app.nostrdeck.ui.SharedImageInput.acceptableUri(it, packageName) }
            .take(SHARED_IMAGE_MAX)

    @Suppress("DEPRECATION")
    private fun Intent.streamUris(): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
        else getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty()

    override fun onStart() {
        super.onStart()
        // フォアグラウンド復帰: バックグラウンドで切れたリレーを即再接続させる（バックオフ短縮）。
        if (::repository.isInitialized) repository.onForeground()
        // 復帰中はネットワーク復帰も監視して即再接続（フォアグラウンド中のみ登録）。
        runCatching { connectivityManager.registerDefaultNetworkCallback(netCallback) }
    }

    override fun onStop() {
        super.onStop()
        runCatching { connectivityManager.unregisterNetworkCallback(netCallback) }
        // [#358] バックグラウンド5分で全リレー接続を一時停止（モバイル通信量対策）。
        // onStart の onForeground() が対で再開する。
        if (::repository.isInitialized) repository.onBackground()
        // [#1140] 再生中の動画を止める（裏で再生と通信を続けない）。onStart では再開しない（戻ったら、もう一度押す）。
        app.nostrdeck.ui.ExoPlayerPool.pauseAll()
    }

    override fun onDestroy() {
        // [#141] 再利用のため生かしていた ExoPlayer をここで全て解放する。
        app.nostrdeck.ui.ExoPlayerPool.releaseAll()
        appScope.cancel()
        super.onDestroy()
    }
}

/**
 * 圧縮プロキシ(wsrv.nl)経由の取得が失敗したら、元画像 URL で取り直すインターセプタ。
 * wsrv.nl は一部ドメイン/TLD（例: .cc）をポリシーで 400 拒否するため、その場合でも
 * 画像を表示できるようにする（プロキシは通常時のキャッシュ/圧縮のため引き続き使う）。
 *
 * 失敗は「ErrorResult が返る」場合と「fetcher が例外を投げる」場合の両方があり得るので
 * 双方を拾う。キャンセル例外は握りつぶさず再送出する。
 *
 * 学習（以後そのホストはプロキシを回避）は恒久的なポリシー拒否(400/403)のときだけ行う。
 * 一時的失敗(429/5xx/タイムアウト等)は今回だけ元 URL で取り直し、プロキシは使い続ける
 * （= 一時的な失敗で圧縮を無駄に諦めない）。
 */
internal object ProxyFallbackInterceptor : Interceptor {
    /** [#1088] 取れないと分かった URL。しばらく取りに行かない。 */
    private val failures = app.nostrdeck.ui.ImageFetchFailures()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        val key = chain.request.data as? String
        if (key != null && synchronized(failures) { failures.recentlyFailed(key, System.currentTimeMillis()) }) {
            return ErrorResult(null, chain.request, ImageSkipped("recently failed"))
        }
        val result = try {
            load(chain)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            rememberFailure(key, t)
            throw t
        }
        if (result is ErrorResult) rememberFailure(key, result.throwable)
        return result
    }

    private suspend fun load(chain: Interceptor.Chain): ImageResult {
        val data = chain.request.data
        // プロキシを通さない URL（拒否されたと学習済みのホスト等）。元のサイズのまま取ることになる。
        if (data is String && ImageProxy.originOf(data) == null) {
            // 配信元へ直接つなぐ読み込み。公開の https のホストだけ（URL は他人が書いたもの。内部のアドレスへ取りに行かない）。
            if ((data.startsWith("http://", ignoreCase = true) || data.startsWith("https://", ignoreCase = true)) &&
                !ImageProxy.directAllowed(data)
            ) return ErrorResult(null, chain.request, ImageSkipped("not a public https url"))
            oversizedForSmallTarget(chain, data)?.let { return it }
            return chain.proceed()
        }
        val result = try {
            chain.proceed()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            return retryWithOrigin(chain, t) ?: throw t
        }
        if (result is ErrorResult) return retryWithOrigin(chain, result.throwable) ?: result
        return result
    }

    /** リクエストがプロキシ URL なら元 URL で取り直す。プロキシ URL でなければ null。 */
    private suspend fun retryWithOrigin(chain: Interceptor.Chain, cause: Throwable?): ImageResult? {
        val origin = ImageProxy.originOf(chain.request.data) ?: return null
        // 元 URL で取り直すのは、公開の https のホストだけ。プロキシで取れない URL（内部のアドレスなど）を書くだけで、
        // 表示した人の端末から直接取りに行かせられないようにする。
        if (!ImageProxy.directAllowed(origin)) return null
        // ポリシー拒否(400/403)のホストだけ学習して以後プロキシを回避する。
        if (isPolicyBlock(cause)) ImageProxy.markProxyBlocked(origin)
        oversizedForSmallTarget(chain, origin)?.let { return it }
        val retry = chain.request.newBuilder().data(origin).build()
        return chain.withRequest(retry).proceed()
    }

    /**
     * [#1088] 小さく出す画像（アイコン・カスタム絵文字など）を元 URL から直接取るとき、元のサイズが上限を超えていたら
     * 取らずに失敗として返す（表示は既定の絵）。プロキシに拒否されたホストは縮められないので、40dp のアイコンに
     * 数 MB の原寸を取っていた。大きく出す画像（投稿の画像）と、サイズの分からないものは今までどおり取る。
     */
    private suspend fun oversizedForSmallTarget(chain: Interceptor.Chain, url: String): ImageResult? {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val width = (chain.size.width as? coil3.size.Dimension.Pixels)?.px
        val height = (chain.size.height as? coil3.size.Dimension.Pixels)?.px
        if (!ImageProxy.isSmallTarget(width, height)) return null
        // もう端末にあるものは聞かない（取る量は増えない。表示も待たせない）。
        if (cachedOnDisk(chain.request.context, url)) return null
        val length = OriginSize.contentLength(url)
        if (!ImageProxy.originTooLarge(length)) return null
        return ErrorResult(null, chain.request, ImageSkipped("origin is $length bytes"))
    }

    private suspend fun cachedOnDisk(context: android.content.Context, url: String): Boolean =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            listOfNotNull(
                SingletonImageLoader.get(context).diskCache,
                app.nostrdeck.ui.EmojiImageCache.loader(context).diskCache,
            ).any { cache -> runCatching { cache.openSnapshot(url)?.use { true } ?: false }.getOrDefault(false) }
        }

    private fun rememberFailure(key: String?, cause: Throwable) {
        if (key == null || cause is CancellationException) return
        val definitive = when {
            cause is ImageSkipped -> cause.message != "recently failed"   // 期限を延ばさない
            else -> app.nostrdeck.ui.ImageFetchFailures.isDefinitive(httpStatusOf(cause), io = isIoFailure(cause))
        }
        if (definitive) synchronized(failures) { failures.record(key, System.currentTimeMillis()) }
    }

    private fun httpStatusOf(cause: Throwable?): Int? {
        var e: Throwable? = cause
        var depth = 0
        while (e != null && depth < 8) {
            if (e is HttpException) return e.response.code
            e = e.cause
            depth++
        }
        return null
    }

    private fun isIoFailure(cause: Throwable?): Boolean {
        var e: Throwable? = cause
        var depth = 0
        while (e != null && depth < 8) {
            if (e is java.io.IOException) return true
            e = e.cause
            depth++
        }
        return false
    }

    /** 失敗原因が「プロキシによる恒久的な拒否」(HTTP 400/403)かどうか。 */
    private fun isPolicyBlock(cause: Throwable?): Boolean {
        val code = httpStatusOf(cause)
        return code == 400 || code == 403
    }
}

/** [#1088] 取りに行かずに失敗として返した（しばらく前に取れなかった・元のサイズが大きすぎる）。 */
internal class ImageSkipped(message: String) : RuntimeException(message)

/**
 * [#1088] 元 URL の画像のサイズ（HEAD の Content-Length）。小さく出す画像を直接取る前にだけ聞く。
 * 結果は URL ごとに覚える（セッション内）。取れなければ null（今までどおり取る）。
 */
internal object OriginSize {
    private const val UNKNOWN = -1L
    private val client by lazy {
        okhttp3.OkHttpClient.Builder().callTimeout(5, java.util.concurrent.TimeUnit.SECONDS).build()
    }
    private val known = object : LinkedHashMap<String, Long>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean = size > 500
    }

    suspend fun contentLength(url: String): Long? {
        synchronized(known) { known[url] }?.let { return it.takeIf { n -> n != UNKNOWN } }
        val length = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                // 圧縮を頼まない（Content-Length を元のサイズで受け取る）。
                val request = okhttp3.Request.Builder().url(url).head().header("Accept-Encoding", "identity").build()
                client.newCall(request).execute().use { r ->
                    if (r.isSuccessful) r.header("Content-Length")?.toLongOrNull() else null
                }
            }.getOrNull()
        } ?: UNKNOWN
        synchronized(known) { known[url] = length }
        return length.takeIf { it != UNKNOWN }
    }
}
