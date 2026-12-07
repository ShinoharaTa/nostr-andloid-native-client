package app.nostrdeck.data

import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1098] Zap の請求書は、頼んだ額と完全に同じ額のものだけを通す。 */
class ZapInvoiceCheckTest {

    @Test
    fun an_invoice_for_the_requested_amount_passes_with_its_own_amount() {
        // 21 sats = 21,000 msat = 210n
        assertEquals(
            ZapInvoiceResult.Ok("lnbc210n1pxxxxxx", 21),
            ZapInvoiceCheck.verify(" lnbc210n1pxxxxxx ", 21_000),
        )
        assertEquals(ZapInvoiceResult.Ok("lnbc2500u1pxxxxxx", 250_000), ZapInvoiceCheck.verify("lnbc2500u1pxxxxxx", 250_000_000))
    }

    @Test
    fun an_invoice_for_a_different_amount_is_rejected() {
        // 21 sats を頼んだのに、100 万 sats（10m）の請求書が返ってきた
        assertEquals(ZapInvoiceResult.AmountMismatch, ZapInvoiceCheck.verify("lnbc10m1pxxxxxx", 21_000))
        // 少ない額・1 msat 違いも通さない
        assertEquals(ZapInvoiceResult.AmountMismatch, ZapInvoiceCheck.verify("lnbc200n1pxxxxxx", 21_000))
        assertEquals(ZapInvoiceResult.AmountMismatch, ZapInvoiceCheck.verify("lnbc210010p1pxxxxxx", 21_000))
    }

    @Test
    fun an_invoice_without_a_readable_amount_is_rejected() {
        // 金額の無い請求書は、ウォレットが好きな額を払える（または払う額を聞いてくる）ので通さない
        assertEquals(ZapInvoiceResult.AmountMismatch, ZapInvoiceCheck.verify("lnbc1pvjluezpp5qqqsyqcyq5rqwzqf", 21_000))
        assertEquals(ZapInvoiceResult.AmountMismatch, ZapInvoiceCheck.verify("not-an-invoice", 21_000))
        assertEquals(ZapInvoiceResult.AmountMismatch, ZapInvoiceCheck.verify("lnbc210n1pxxxxxx", 0))
    }

    @Test
    fun a_missing_invoice_is_a_plain_failure() {
        assertEquals(ZapInvoiceResult.Failed, ZapInvoiceCheck.verify(null, 21_000))
        assertEquals(ZapInvoiceResult.Failed, ZapInvoiceCheck.verify("  ", 21_000))
    }
}
