package app.nostrdeck.ui

import io.ktor.http.decodeURLQueryComponent
import io.ktor.http.encodeURLParameter
import kotlin.concurrent.Volatile

/**
 * 画像 URL をリサイズ/圧縮プロキシに通す。
 * - 幅制限 + webp + 品質指定で**転送量とキャッシュ容量を圧縮**
 * - プロキシ結果を Coil がディスクキャッシュ（= ローカルにあれば再取得しない）
 *
 * 既定は公開プロキシ wsrv.nl。プライバシー/自前運用なら imgproxy 等に [HOST] を差し替える。
 */
object ImageProxy {
    private const val HOST = "https://wsrv.nl/"

    /**
     * wsrv.nl が拒否したホスト（実行時に学習）。以後は元 URL を直接使い、
     * 毎回の 400 往復を避けて Coil のキャッシュを効かせる（= 投稿ごとの再ロードを防ぐ）。
     * コピーオンライト: 読み取りは無ロックで安全、稀な書き込みのみ入れ替える。
     */
    @Volatile
    private var blockedHosts: Set<String> = emptySet()

    /**
     * [#359] 従量制回線（モバイル/データセーバー）のとき true。EventRepository が回線種別の監視で
     * 切り替える。true の間は幅を 2/3・品質を最大60 に落として転送量を抑える。
     * URL が変わるため回線切替直後はキャッシュミスが起きるが、以後はその回線での再取得が軽くなる。
     */
    @Volatile
    var dataSaver: Boolean = false

    /**
     * [width] px 幅・webp・品質 [quality] に圧縮した URL を返す。
     * [height] を渡すと幅ではなく高さで縮める（カスタム絵文字。横長の絵文字を幅で縮めると高さが数 px に潰れるため）。
     * [animated]=true なら `n=-1` で全フレームを保持する（GIF/アニメ WebP を動かす）。
     * wsrv.nl は既定で先頭1フレームのみ返すため、アニメを残すには n=-1 が必須。
     * 既にプロキシ拒否と分かっているホストは、プロキシを介さず元 URL を返す。
     * [saver] = 従量制回線向けに幅（高さ）と品質を落とすか。既定は今の回線（[dataSaver]）。
     * [#1049] カスタム絵文字は false で呼ぶ（小さいので落とす意味が薄く、回線で URL が変わるとキャッシュが外れる）。
     */
    fun proxied(
        url: String, width: Int = 600, quality: Int = 75, animated: Boolean = false, height: Int? = null,
        saver: Boolean = dataSaver,
    ): String {
        // kind:0 の picture/banner URL には前後空白が混ざることがある（例: yabu.me のアイコン）。
        // そのままだと wsrv が空白込み URL を取得できず画像が出ないため、必ず trim する。
        val clean = url.trim()
        if (clean.isBlank()) return clean
        val host = hostOf(clean)
        // 手元のサーバー（開発中のメディアサーバー・ストア用スクリーンショットのデモ画像）は公開プロキシから取れないので通さない。
        // 他人の投稿の URL でも当てはまるので、[localPassthrough] を立てたとき（デモ・開発）だけにする。
        if (localPassthrough && isLocalHost(host)) return clean
        // プロキシに拒否されたホストは元 URL のまま返す（配信元へ直接つなぐ）。直接つないでよい URL のときだけ
        // （拒否の学習に内部のアドレスが入っても、端末から内部の機器へは取りに行かない）。
        if (host in blockedHosts && directAllowed(clean)) return clean
        val enc = clean.encodeURLParameter()
        val q = if (saver) minOf(quality, 60) else quality
        // 縮める基準（幅 w= か高さ h=）。縦横比は保たれる。
        val size = if (height != null) "h=${if (saver) height * 2 / 3 else height}"
        else "w=${if (saver) width * 2 / 3 else width}"
        // we = 拡大しない（元が小さければそのまま）
        val frames = if (animated) "&n=-1" else ""
        return "$HOST?url=$enc&$size&output=webp&q=$q&we$frames"
    }

    /**
     * [url] の画像を、いまプロキシ経由で読み込めるか（[proxied] がプロキシの URL を返すか）。
     * プロキシに拒否されたホスト・手元のサーバーは false（[proxied] は元 URL を返し、配信元へ直接つなぐことになる）。
     * 配信元へ直接つなぎたくない画像（[#1024] Yo に付いた絵。送り主が選んだ URL）は、true のときだけ読み込む。
     */
    fun viaProxy(url: String): Boolean = originOf(proxied(url)) != null

    /**
     * 手元のサーバー（localhost）の画像を、プロキシを通さずに直接読むか。ストア用スクリーンショットのデモと開発のときだけ true にする。
     * 既定は false: 他人の投稿に書かれた `http://localhost:…` の画像を、端末の中へ取りに行かない。
     */
    @kotlin.concurrent.Volatile var localPassthrough: Boolean = false

    private fun isLocalHost(host: String?): Boolean = host == "localhost" || host == "127.0.0.1" || host == "[::1]"

    /**
     * 画像を、プロキシを通さずに配信元から直接取ってよい URL か。公開の https のホストだけ
     * （[app.nostrdeck.model.OutboundUrl.isPublicHttps]。ポートは問わない）。プロキシで取れなかったときの取り直しと、
     * プロキシを通さない読み込みの前に確かめる。URL は他人が書いたものなので、確かめないと、プロキシで取れない URL
     * （内部のアドレスなど）を書くだけで、表示した人の端末から直接取りに行かせられる。
     */
    fun directAllowed(url: String): Boolean =
        app.nostrdeck.model.OutboundUrl.isPublicHttps(url, anyPort = true) || (localPassthrough && isLocalHost(hostOf(url.trim())))

    /**
     * [proxied] が生成した URL から元画像 URL を復元する（プロキシ URL でなければ null）。
     * プロキシ（wsrv.nl）が特定ドメイン/TLD をポリシーで拒否した場合の**元 URL 直取得**
     * フォールバックに使う（例: .cc ドメインは wsrv.nl が 400 で拒否する）。
     */
    fun originOf(data: Any?): String? {
        val s = data as? String ?: return null
        if (!s.startsWith("$HOST?url=")) return null
        val enc = s.substringAfter("?url=").substringBefore("&")
        return enc.decodeURLQueryComponent().ifBlank { null }
    }

    /**
     * プロキシが拒否した元 URL のホストを記録する。以後 [proxied] はそのホストに対して
     * 元 URL を返すため、無駄な 400 往復が消え、取得済み画像がキャッシュから即表示される。
     */
    fun markProxyBlocked(originUrl: String) {
        val h = hostOf(originUrl) ?: return
        if (h in blockedHosts) return
        blockedHosts = blockedHosts + h  // copy-on-write
    }

    /** [#1088] 「小さく出す画像」とみなす表示の大きさ（px。長い辺）。アイコン・カスタム絵文字・リンクカードの絵。 */
    const val SMALL_TARGET_MAX_PX = 512

    /** [#1088] 小さく出す画像を元 URL から直接取るときの、元のサイズの上限（バイト）。 */
    const val SMALL_ORIGIN_MAX_BYTES = 1_000_000L

    /**
     * [#1088] 表示の大きさ（px。決まっていない辺は null）が「小さく出す画像」か。
     * 両方とも決まっていなければ（元の大きさのまま出す）小さいとはみなさない。
     */
    fun isSmallTarget(widthPx: Int?, heightPx: Int?): Boolean {
        val edge = listOfNotNull(widthPx, heightPx).maxOrNull() ?: return false
        return edge <= SMALL_TARGET_MAX_PX
    }

    /**
     * [#1088] 小さく出す画像を元 URL から直接取るのをやめるか（[contentLength] は元のサイズ。分からなければ null）。
     * プロキシに拒否されたホストの画像は縮められないので、40dp のアイコンに数 MB の原寸を取ることがあった。
     * サイズが分からないものは今までどおり取る。
     */
    fun originTooLarge(contentLength: Long?): Boolean = contentLength != null && contentLength > SMALL_ORIGIN_MAX_BYTES

    /** URL からホスト部（小文字）を取り出す。`scheme://host[:port]/...` 前提。失敗時 null。 */
    private fun hostOf(url: String): String? {
        val after = url.substringAfter("://", "")
        if (after.isEmpty()) return null
        return after.substringBefore('/').substringBefore('?').substringBefore(':')
            .lowercase().ifBlank { null }
    }
}
