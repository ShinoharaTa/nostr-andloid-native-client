package app.nostrdeck.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ImageProxyTest {

    @Test
    fun proxied_wraps_url_in_wsrv() {
        val p = ImageProxy.proxied("https://dev.sabotenism.cc/img/ruri.webp")
        assertTrue(p.startsWith("https://wsrv.nl/?url="), "should route through wsrv.nl")
        assertTrue(p.contains("output=webp"))
    }

    @Test
    fun originOf_recovers_source_url() {
        val src = "https://dev.sabotenism.cc/img/ruri.webp"
        val proxied = ImageProxy.proxied(src)
        // フォールバックで元 URL を正確に復元できること（.cc 拒否時の直取得用）。
        assertEquals(src, ImageProxy.originOf(proxied))
    }

    @Test
    fun originOf_recovers_url_with_query_params() {
        // 元 URL に ? や & が含まれても、エンコード済みなので境界を誤らない。
        val src = "https://cdn.example.com/i?id=42&w=1"
        val proxied = ImageProxy.proxied(src, width = 300, quality = 80, animated = true)
        assertEquals(src, ImageProxy.originOf(proxied))
    }

    @Test
    fun height_resizes_by_height_instead_of_width() {
        // [#861] カスタム絵文字は高さで縮める（幅で縮めると横長の絵文字の高さが潰れる）。
        val src = "https://example.com/wide.png"
        val byHeight = ImageProxy.proxied(src, quality = 80, animated = true, height = 96)
        assertTrue(byHeight.contains("&h=96&"), byHeight)
        assertTrue(!byHeight.contains("&w="), byHeight)
        assertEquals(src, ImageProxy.originOf(byHeight))
        val byWidth = ImageProxy.proxied(src, width = 64)
        assertTrue(byWidth.contains("&w=64&") && !byWidth.contains("&h="), byWidth)
    }

    @Test
    fun originOf_returns_null_for_non_proxy_input() {
        assertNull(ImageProxy.originOf("https://dev.sabotenism.cc/img/ruri.webp"))
        assertNull(ImageProxy.originOf(null))
        assertNull(ImageProxy.originOf(42))
    }

    @Test
    fun proxied_bypasses_proxy_after_host_marked_blocked() {
        // 一意ホストで他テストと干渉させない（blockedHosts は object の共有状態）。
        val src = "https://blockme.testonly.cc/a.webp"
        assertTrue(ImageProxy.proxied(src).startsWith("https://wsrv.nl/?url="), "初回はプロキシ経由")

        ImageProxy.markProxyBlocked(src)
        // 学習後は同ホストを元URL直取得（= Coil キャッシュが効き再ロードしない）。
        assertEquals(src, ImageProxy.proxied(src))
        assertEquals(
            "https://blockme.testonly.cc/other/b.png",
            ImageProxy.proxied("https://blockme.testonly.cc/other/b.png"),
        )
        // 別ホストは引き続きプロキシ経由。
        assertTrue(ImageProxy.proxied("https://ok.testonly.org/c.jpg").startsWith("https://wsrv.nl/?url="))
    }

    @Test
    fun viaProxy_is_false_when_the_image_would_be_loaded_from_its_source() {
        // [#1024] Yo に付いた絵（送り主が選んだ URL）は、プロキシ経由で読み込めるときだけ読み込む。
        assertTrue(ImageProxy.viaProxy("https://kojira.github.io/nostr-yo/yo.png"))
        assertTrue(!ImageProxy.viaProxy(""))
        // プロキシに拒否されたホストは、以後は元 URL を直接使う → Yo の絵としては読み込まない
        val blocked = "https://blocked-by-proxy.example/yo.png"
        assertTrue(ImageProxy.viaProxy(blocked))
        ImageProxy.markProxyBlocked(blocked)
        assertTrue(!ImageProxy.viaProxy(blocked))
        assertTrue(!ImageProxy.viaProxy("https://blocked-by-proxy.example/other.png"))
    }

    /** [#1088] 小さく出す画像（アイコン・絵文字など）は、元のサイズが 1 MB を超えたら直接は取らない。 */
    @Test
    fun small_targets_skip_oversized_origins() {
        // アイコン（40dp ≒ 120px）・絵文字（高さだけ決まる）は小さい。投稿の画像（画面幅）は小さくない。
        assertTrue(ImageProxy.isSmallTarget(120, 120))
        assertTrue(ImageProxy.isSmallTarget(null, 96))
        assertTrue(ImageProxy.isSmallTarget(512, 300))
        assertTrue(!ImageProxy.isSmallTarget(1080, 600))
        assertTrue(!ImageProxy.isSmallTarget(300, 900))
        // 大きさが決まっていない（元の大きさのまま出す）ものは対象外。
        assertTrue(!ImageProxy.isSmallTarget(null, null))

        assertTrue(ImageProxy.originTooLarge(2_600_000))
        assertTrue(!ImageProxy.originTooLarge(1_000_000))
        // サイズが分からなければ今までどおり取る。
        assertTrue(!ImageProxy.originTooLarge(null))
    }

    @Test
    fun urls_inside_a_local_network_are_never_fetched_directly() {
        // 他人が書いた URL。プロキシに拒否されたホストとして学習されても、直接は取りに行かない
        assertTrue(ImageProxy.directAllowed("https://cdn.example.com/a.png"))
        assertTrue(ImageProxy.directAllowed("https://cdn.example.com:8443/a.png"))
        // http でも公開のホストなら直接読める（全画面表示は元の URL をそのまま読む。古いサイトの http の画像）
        assertTrue(ImageProxy.directAllowed("http://cdn.example.com/a.png"))
        for (u in listOf(
            "ftp://cdn.example.com/a.png", "http://192.168.1.1/a.png", "https://192.168.1.1/a.png", "http://localhost:8080/a.png",
            "https://127.0.0.1/a.png", "https://nas.local/a.png", "https://user@192.168.1.1/a.png",
        )) assertTrue(!ImageProxy.directAllowed(u), u)

        ImageProxy.markProxyBlocked("http://192.168.1.50/a.png")
        // 元 URL のままにはならず、プロキシの URL になる（プロキシは内部のアドレスを取れないので、失敗するだけ）
        assertTrue(ImageProxy.viaProxy("http://192.168.1.50/a.png"))
        assertTrue(ImageProxy.viaProxy("http://localhost:8080/a.png"))
    }

    @Test
    fun local_passthrough_is_only_for_demos_and_development() {
        ImageProxy.localPassthrough = true
        try {
            assertTrue(!ImageProxy.viaProxy("http://localhost:8080/a.png"))
            assertTrue(ImageProxy.directAllowed("http://127.0.0.1:8080/a.png"))
            assertTrue(!ImageProxy.directAllowed("http://192.168.1.1/a.png"))   // 立てても、手元のマシン以外は通さない
        } finally {
            ImageProxy.localPassthrough = false
        }
    }
}
