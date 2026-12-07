package app.nostrdeck.data

import app.nostrdeck.model.NostrEvent
import app.nostrdeck.nostr.RelayProtocol
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1127] Zap の受領は、中身を確かめたものだけを取り込む。 */
class ZapReceiptCheckTest {
    private val sender = "a".repeat(64)
    private val recipient = "b".repeat(64)
    private val provider = "c".repeat(64)
    private val note = "1".repeat(64)
    private val invoice21 = "lnbc210n1pxxxxxx"   // 21 sats

    private fun request(
        pubkey: String = sender, amountMsat: String? = "21000", p: String = recipient, e: String? = note, kind: Int = 9734,
    ) = NostrEvent(
        "9".repeat(64), pubkey, kind, 1_700_000_000, "コメント",
        listOfNotNull(amountMsat?.let { listOf("amount", it) }, listOf("p", p), e?.let { listOf("e", it) }), "0".repeat(128),
    )

    private fun receipt(
        description: String? = RelayProtocol.eventJson(request()), bolt11: String? = invoice21,
        p: String = recipient, e: String? = note, senderTag: String? = null,
    ) = NostrEvent(
        "8".repeat(64), provider, 9735, 1_700_000_100, "",
        listOfNotNull(
            listOf("p", p), e?.let { listOf("e", it) }, senderTag?.let { listOf("P", it) },
            bolt11?.let { listOf("bolt11", it) }, description?.let { listOf("description", it) },
        ),
        "0".repeat(128),
    )

    private val signed: (NostrEvent) -> Boolean = { true }
    private val unsigned: (NostrEvent) -> Boolean = { false }

    @Test
    fun a_well_formed_receipt_is_accepted() {
        assertTrue(ZapReceiptCheck.accept(receipt(), signed))
        assertTrue(ZapReceiptCheck.accept(receipt(senderTag = sender), signed))
        // プロフィールへの Zap（e なし）、amount タグの無い Zap リクエスト
        assertTrue(ZapReceiptCheck.accept(receipt(RelayProtocol.eventJson(request(e = null)), e = null), signed))
        assertTrue(ZapReceiptCheck.accept(receipt(RelayProtocol.eventJson(request(amountMsat = null))), signed))
    }

    @Test
    fun the_request_inside_must_be_a_signed_zap_request() {
        assertFalse(ZapReceiptCheck.accept(receipt(), unsigned))
        assertFalse(ZapReceiptCheck.accept(receipt(description = null), signed))
        assertFalse(ZapReceiptCheck.accept(receipt(description = "{\"content\":\"x\"}"), signed))
        assertFalse(ZapReceiptCheck.accept(receipt(RelayProtocol.eventJson(request(kind = 1))), signed))
    }

    @Test
    fun the_amount_comes_from_the_invoice_and_must_agree_with_the_request() {
        assertFalse(ZapReceiptCheck.accept(receipt(bolt11 = null), signed))
        assertFalse(ZapReceiptCheck.accept(receipt(bolt11 = "not-an-invoice"), signed))
        // リクエストの額と請求書の額が食い違う
        assertFalse(ZapReceiptCheck.accept(receipt(RelayProtocol.eventJson(request(amountMsat = "100000000000"))), signed))
        assertFalse(ZapReceiptCheck.accept(receipt(RelayProtocol.eventJson(request(amountMsat = "9".repeat(300)))), signed))
    }

    @Test
    fun the_receipt_must_be_about_the_same_recipient_target_and_sender() {
        assertFalse(ZapReceiptCheck.accept(receipt(p = "d".repeat(64)), signed))
        assertFalse(ZapReceiptCheck.accept(receipt(e = "2".repeat(64)), signed))
        assertFalse(ZapReceiptCheck.accept(receipt(e = null), signed))
        // 送り主の表示（P）が、リクエストに署名した人と違う
        assertFalse(ZapReceiptCheck.accept(receipt(senderTag = "e".repeat(64)), signed))
    }

    @Test
    fun other_kinds_are_not_receipts() {
        assertFalse(ZapReceiptCheck.accept(request(), signed))
    }
}
