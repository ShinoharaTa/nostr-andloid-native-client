package app.nostrdeck.crypto

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * [NIP-57] Zap 額の解析（純関数・単体テスト可能）。
 * secp256k1 に依存しないため JVM 単体テストで検証できる（zap request/receipt の額計算）。
 */
object Nip57 {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * bolt11 invoice の金額(sats)を解析。`lnbc<amount><multiplier>` 形式（m/u/n/p）。
     * 金額指定が無い/解析不能なら 0。
     */
    fun bolt11Sats(invoice: String): Long {
        val m = Regex("""^ln(?:bc|tb|bcrt)(\d+)([munp]?)""", RegexOption.IGNORE_CASE).find(invoice.trim()) ?: return 0
        val num = m.groupValues[1].toLongOrNull() ?: return 0
        return when (m.groupValues[2].lowercase()) {
            "m" -> num * 100_000        // milli-BTC
            "u" -> num * 100            // micro-BTC
            "n" -> num / 10             // nano-BTC
            "p" -> num / 10_000         // pico-BTC
            else -> num * 100_000_000   // BTC
        }
    }

    /**
     * [#1098] bolt11 invoice に書かれた金額（msat）。**支払う前の照合用**なので厳密に読む。
     * 金額の無い請求書・読めない請求書・桁あふれは null（＝照合できない。呼び出し側は「一致しない」として扱う）。
     *
     * BOLT11 の人が読める部分は `ln` + 通貨（bc / tb / tbs / bcrt）+ 金額（数字 + 乗数 m/u/n/p。省略可）で、
     * そのあとの**最後の `1`** がデータ部との区切り（データ部の文字集合に `1` は無い）。先頭から数字を拾うだけだと、
     * 金額の無い `lnbc1p…` を「1p」と読みまちがえる（[bolt11Sats] はその読み方。表示用なので据え置く）。
     */
    fun bolt11Msats(invoice: String): Long? {
        val text = invoice.trim().lowercase().removePrefix("lightning:")
        val sep = text.lastIndexOf('1')
        if (sep <= 0) return null
        val m = Regex("""^ln(?:bcrt|bc|tbs|tb)(\d+)([munp]?)$""").find(text.substring(0, sep)) ?: return null
        val num = m.groupValues[1].toLongOrNull() ?: return null
        if (num <= 0) return null
        // 1 BTC = 100,000,000,000 msat。乗数ごとの 1 単位あたりの msat（p だけ 0.1 msat なので 10 で割り切れること）。
        return when (m.groupValues[2]) {
            "m" -> timesOrNull(num, 100_000_000L)
            "u" -> timesOrNull(num, 100_000L)
            "n" -> timesOrNull(num, 100L)
            "p" -> if (num % 10 == 0L) num / 10 else null
            else -> timesOrNull(num, 100_000_000_000L)
        }
    }

    private fun timesOrNull(a: Long, b: Long): Long? = if (a > Long.MAX_VALUE / b) null else a * b

    /**
     * kind:9735(zap receipt) のタグ群から zap 額(sats)を取り出す。
     * description(=kind:9734 の JSON) 内の amount(msats) を優先し、無ければ bolt11 から算出する。
     */
    fun zapAmountSats(tags: List<List<String>>): Long {
        val desc = tags.firstOrNull { it.size >= 2 && it[0] == "description" }?.get(1)
        val msat = runCatching {
            desc?.let {
                json.parseToJsonElement(it).jsonObject["tags"]?.jsonArray
                    ?.map { t -> t.jsonArray.map { s -> s.jsonPrimitive.content } }
                    ?.firstOrNull { t -> t.size >= 2 && t[0] == "amount" }?.get(1)?.toLongOrNull()
            }
        }.getOrNull() ?: 0
        if (msat > 0) return msat / 1000
        val bolt11 = tags.firstOrNull { it.size >= 2 && it[0] == "bolt11" }?.get(1) ?: return 0
        return bolt11Sats(bolt11)
    }
}
