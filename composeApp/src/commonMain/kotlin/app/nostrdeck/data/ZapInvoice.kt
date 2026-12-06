package app.nostrdeck.data

import app.nostrdeck.crypto.Nip57

/** [#1098] Zap の請求書を取りに行った結果。 */
sealed interface ZapInvoiceResult {
    /** 頼んだ額どおりの請求書。[amountSats] は請求書に書かれた額（確認画面にはこれを出す）。 */
    data class Ok(val invoice: String, val amountSats: Long) : ZapInvoiceResult

    /** 請求書の額が頼んだ額と違う（額の無い・読めない請求書を含む）。払わない・ウォレットにも渡さない。 */
    data object AmountMismatch : ZapInvoiceResult

    /** 請求書を取れなかった（lud16 のサーバーに届かない・署名できない・応答に請求書が無い）。 */
    data object Failed : ZapInvoiceResult
}

/**
 * [#1098] LNURL のサーバーが返した請求書を、払う前に確かめる（LUD-06: 請求書の額は頼んだ額と同じでなければならない）。
 *
 * lud16 は相手がプロフィールに自由に書けるので、返ってくる請求書は信用できない。確認画面に出す額と実際に払う額が
 * 食い違わないよう、頼んだ額（msat）と請求書の額（msat）が完全に一致するものだけを通す。
 */
object ZapInvoiceCheck {
    fun verify(invoice: String?, requestedMsat: Long): ZapInvoiceResult {
        if (invoice.isNullOrBlank()) return ZapInvoiceResult.Failed
        val msat = Nip57.bolt11Msats(invoice) ?: return ZapInvoiceResult.AmountMismatch
        if (requestedMsat <= 0 || msat != requestedMsat) return ZapInvoiceResult.AmountMismatch
        return ZapInvoiceResult.Ok(invoice.trim(), msat / 1000)
    }
}
