package app.nostrdeck.model

/**
 * 他人が書いた URL（投稿の中のリンク・プロフィールの NIP-05 や lud16・画像の URL）へ、端末から直接取りに行ってよいかの判定。
 *
 * タイムラインに流れてくるものは全部他人が書いたもの。行き先を確かめずに取りに行くと、表示しただけで、利用者の端末から
 * 手元のネットワークの機器（ルーター・NAS・開発用のサーバー）へリクエストを出させられる。公開の https のホストだけに限る。
 * 名前解決の結果までは見られない（公開の名前が内部のアドレスを返す場合）ので、防げるのは URL の見た目で分かる範囲。
 */
object OutboundUrl {
    /** 内部のネットワークで使われる名前の末尾。 */
    private val LOCAL_SUFFIXES = listOf("localhost", "local", "internal", "intranet", "lan", "home", "corp", "home.arpa", "test", "invalid")

    /**
     * 公開のホスト名か。IP アドレスそのもの（IPv4 / IPv6・10 進や 16 進の表記）・1 語だけの名前・内部用の末尾は false。
     * ドメイン名として読めるもの（各ラベルが英数字と `-`。国際化ドメインの文字も可）で、最後のラベルに文字を含むものだけ true。
     */
    fun isPublicHost(host: String): Boolean {
        val h = host.trim().lowercase().trimEnd('.')
        if (h.isEmpty() || h.length > 253) return false
        val labels = h.split('.')
        if (labels.size < 2) return false
        for (label in labels) {
            if (label.isEmpty() || label.length > 63) return false
            if (label.first() == '-' || label.last() == '-') return false
            if (!label.all { it.isLetterOrDigit() || it == '-' }) return false
        }
        if (labels.last().none { it.isLetter() }) return false   // 1.2.3.4 や 0x7f.1 のような数だけの表記
        if (LOCAL_SUFFIXES.any { h == it || h.endsWith(".$it") }) return false
        return true
    }

    /**
     * 端末から直接取りに行ってよい URL か: `https://` で、公開のホスト名（[isPublicHost]）で、利用者情報（`user@`）が無く、
     * ポートが既定（無指定か 443）のもの。[anyPort] なら任意のポートを許す（公開のホストの別ポートは、内部の機器には届かない）。
     */
    fun isPublicHttps(url: String, anyPort: Boolean = false): Boolean =
        url.trim().startsWith("https://", ignoreCase = true) && isPublicWeb(url, anyPort)

    /**
     * 画像を端末から直接取りに行ってよい URL か: [isPublicHttps] と同じ条件で、`http://` も許す（[anyPort] なら任意のポート）。
     * 画像は古いサイトに http のものが残っていて、全画面表示は元の URL をそのまま読む。公開のホストの http は、
     * 内部の機器には届かない。
     */
    fun isPublicWeb(url: String, anyPort: Boolean = false): Boolean {
        val u = url.trim()
        val schemeLen = when {
            u.startsWith("https://", ignoreCase = true) -> 8
            u.startsWith("http://", ignoreCase = true) -> 7
            else -> return false
        }
        val defaultPort = if (schemeLen == 8) 443 else 80
        val authority = u.substring(schemeLen).takeWhile { it != '/' && it != '?' && it != '#' }
        if (authority.isEmpty() || authority.any { it == '@' || it == '\\' || it.isWhitespace() || it == '[' || it == ']' }) return false
        val host = authority.substringBefore(':')
        val port = authority.substringAfter(':', "")
        if (port.isNotEmpty()) {
            val n = port.toIntOrNull() ?: return false
            if (n !in 1..65535) return false
            if (!anyPort && n != defaultPort) return false
        }
        return isPublicHost(host)
    }

    /**
     * リダイレクト先（Location）を絶対 URL にする。絶対 URL ならそのまま、`//host/…`・`/path`・相対パスは [base] から組み立てる。
     * 組み立てられなければ null。返した URL は、取りに行く前にもう一度 [isPublicHttps] で確かめること。
     */
    fun resolveRedirect(base: String, location: String): String? {
        val loc = location.trim()
        if (loc.isEmpty()) return null
        // 絶対 URL（先頭がスキーム）。`/path?to=https://…` のように途中に :// を含む相対パスは、下で組み立てる。
        val schemeEnd = loc.indexOf("://")
        if (schemeEnd > 0 && loc.substring(0, schemeEnd).all { it.isLetterOrDigit() || it == '+' || it == '-' || it == '.' }) return loc
        val scheme = base.substringBefore("://", "")
        val rest = base.substringAfter("://", "")
        if (scheme.isEmpty() || rest.isEmpty()) return null
        val authority = rest.takeWhile { it != '/' && it != '?' && it != '#' }
        return when {
            loc.startsWith("//") -> "$scheme:$loc"
            loc.startsWith("/") -> "$scheme://$authority$loc"
            else -> {
                val path = rest.drop(authority.length).substringBefore('?').substringBefore('#')
                "$scheme://$authority${path.substringBeforeLast('/', "")}/$loc"
            }
        }
    }

    /**
     * 同じサイトの中の転送か: ホストが同じか、先頭の `www.` の有無だけが違う。
     * NIP-05 の照会で使う（別のホストへの転送は追わない。転送先が名前を保証することになってしまう）。
     */
    fun sameSite(a: String, b: String): Boolean {
        fun host(url: String) = url.substringAfter("://", "").takeWhile { it != '/' && it != '?' && it != '#' }
            .substringAfterLast('@').substringBefore(':').lowercase().trimEnd('.').removePrefix("www.")
        val ha = host(a)
        return ha.isNotEmpty() && ha == host(b)
    }
}
