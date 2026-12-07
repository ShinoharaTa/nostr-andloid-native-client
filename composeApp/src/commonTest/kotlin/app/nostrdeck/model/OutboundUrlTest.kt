package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 他人が書いた URL へ、端末から直接取りに行ってよいかの判定。公開の https のホストだけ。 */
class OutboundUrlTest {

    @Test
    fun ordinary_public_https_urls_are_allowed() {
        for (u in listOf(
            "https://example.com", "https://example.com/", "https://www.example.co.jp/path?q=1#x",
            "https://sub.domain.example.org:443/a", "HTTPS://Example.COM/a", "https://xn--eckwd4c7c.xn--zckzah/",
            "https://日本語.jp/",
        )) assertTrue(OutboundUrl.isPublicHttps(u), u)
    }

    @Test
    fun plain_http_and_other_schemes_are_not() {
        for (u in listOf("http://example.com/", "ws://example.com/", "ftp://example.com/", "file:///etc/hosts", "example.com", ""))
            assertFalse(OutboundUrl.isPublicHttps(u), u)
    }

    @Test
    fun addresses_and_names_inside_a_local_network_are_not() {
        for (u in listOf(
            "https://localhost/", "https://localhost:8443/", "https://127.0.0.1/", "https://10.0.0.5/", "https://192.168.1.1/admin",
            "https://172.16.0.1/", "https://169.254.169.254/latest/meta-data/", "https://0.0.0.0/", "https://[::1]/", "https://[fe80::1]/",
            "https://2130706433/", "https://0x7f.0.0.1/", "https://017700000001/", "https://router/", "https://nas.local/",
            "https://printer.lan/", "https://db.internal/", "https://app.localhost/", "https://x.home.arpa/",
        )) assertFalse(OutboundUrl.isPublicHttps(u), u)
    }

    @Test
    fun tricks_in_the_authority_are_rejected() {
        // 利用者情報で見た目のホストを偽る・逆スラッシュ・空白・不正なポート
        for (u in listOf(
            "https://example.com@192.168.1.1/", "https://user:pass@example.com/", "https://example.com\\@evil.example/",
            "https://exa mple.com/", "https://example.com:0/", "https://example.com:99999/", "https://example.com:abc/",
            "https://-example.com/", "https://example-.com/", "https://exa_mple.com/", "https://.example.com/", "https://example..com/",
        )) assertFalse(OutboundUrl.isPublicHttps(u), u)
    }

    @Test
    fun only_the_default_port_unless_any_port_is_allowed() {
        assertFalse(OutboundUrl.isPublicHttps("https://example.com:8443/"))
        assertTrue(OutboundUrl.isPublicHttps("https://example.com:8443/", anyPort = true))
        // ポートを許しても、内部のアドレスは通さない
        assertFalse(OutboundUrl.isPublicHttps("https://192.168.1.1:8443/", anyPort = true))
        assertFalse(OutboundUrl.isPublicHttps("http://example.com:8080/", anyPort = true))
    }

    @Test
    fun public_host_names() {
        assertTrue(OutboundUrl.isPublicHost("example.com"))
        assertTrue(OutboundUrl.isPublicHost("Example.COM."))
        assertFalse(OutboundUrl.isPublicHost("10.0.0.5:8443/path?"))
        assertFalse(OutboundUrl.isPublicHost("example.com/path"))
        assertFalse(OutboundUrl.isPublicHost("localhost"))
        assertFalse(OutboundUrl.isPublicHost(""))
    }

    @Test
    fun redirects_are_resolved_so_that_each_hop_can_be_checked() {
        val base = "https://example.com/a/b?x=1"
        assertEquals("https://other.example/x", OutboundUrl.resolveRedirect(base, "https://other.example/x"))
        assertEquals("https://example.com/c", OutboundUrl.resolveRedirect(base, "/c"))
        assertEquals("https://example.com/a/c", OutboundUrl.resolveRedirect(base, "c"))
        assertEquals("https://cdn.example/x", OutboundUrl.resolveRedirect(base, "//cdn.example/x"))
        assertEquals(null, OutboundUrl.resolveRedirect(base, " "))
        // 行き先が内部のアドレスや平文なら、次の確認で止まる
        assertFalse(OutboundUrl.isPublicHttps(OutboundUrl.resolveRedirect(base, "http://192.168.1.1/")!!))
        assertFalse(OutboundUrl.isPublicHttps(OutboundUrl.resolveRedirect(base, "//127.0.0.1/")!!))
    }

    @Test
    fun images_may_also_be_read_over_http_from_public_hosts() {
        // 画像の直接取得（全画面表示・プロキシを通せないホスト）は http も許す。内部のアドレスはどちらも通さない
        assertTrue(OutboundUrl.isPublicWeb("http://example.com/a.png"))
        assertTrue(OutboundUrl.isPublicWeb("https://example.com/a.png"))
        assertTrue(OutboundUrl.isPublicWeb("http://example.com:8080/a.png", anyPort = true))
        assertFalse(OutboundUrl.isPublicWeb("http://example.com:8080/a.png"))
        for (u in listOf(
            "http://192.168.1.1/a.png", "http://localhost/a.png", "http://nas.local/a.png", "http://user@example.com/a.png",
            "ftp://example.com/a.png", "file:///etc/hosts", "example.com/a.png",
        )) assertFalse(OutboundUrl.isPublicWeb(u, anyPort = true), u)
        // リンクカード・NIP-05・LNURL は https だけ
        assertFalse(OutboundUrl.isPublicHttps("http://example.com/"))
    }

    @Test
    fun a_relative_redirect_may_contain_a_url_in_its_query() {
        val base = "https://example.com/a/b?x=1"
        assertEquals("https://example.com/login?to=https://example.com/x", OutboundUrl.resolveRedirect(base, "/login?to=https://example.com/x"))
        assertEquals("https://example.com/a/next?u=http://other.example/", OutboundUrl.resolveRedirect(base, "next?u=http://other.example/"))
    }

    @Test
    fun same_site_means_the_same_host_or_only_www_differs() {
        assertTrue(OutboundUrl.sameSite("https://example.com/.well-known/nostr.json?name=a", "https://www.example.com/.well-known/nostr.json?name=a"))
        assertTrue(OutboundUrl.sameSite("https://www.example.com/a", "https://example.com/b"))
        assertTrue(OutboundUrl.sameSite("https://Example.com/a", "https://example.com:443/b"))
        assertFalse(OutboundUrl.sameSite("https://example.com/a", "https://other.example/a"))
        assertFalse(OutboundUrl.sameSite("https://example.com/a", "https://sub.example.com/a"))
        assertFalse(OutboundUrl.sameSite("https://example.com/a", "https://example.com.evil.example/a"))
        assertFalse(OutboundUrl.sameSite("", ""))
    }
}
