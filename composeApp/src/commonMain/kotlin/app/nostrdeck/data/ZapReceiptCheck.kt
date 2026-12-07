package app.nostrdeck.data

import app.nostrdeck.crypto.Nip57
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.nostr.RelayProtocol

/**
 * [#1127] Zap の受領（kind:9735）を、合計・通知・スレッドに使う前に確かめる（NIP-57 Appendix F のうち、手元でできる分）。
 *
 * 受領は誰でも発行できる。中身（`description` の Zap リクエストと `bolt11`）を確かめたものだけを取り込む。
 *  - `description` が、署名の通る kind:9734 であること（送り主はその署名者）
 *  - `bolt11` に額があり、Zap リクエストの `amount`（あれば）と同じであること
 *  - 受領の `p` / `e` が、Zap リクエストの `p` / `e` と同じであること
 *  - 受領の `P`（送り主）があれば、Zap リクエストの署名者と同じであること
 *
 * 受け取る人の LNURL が公開している `nostrPubkey` と受領の発行者の照合は、ここではしない（取得が要る）。
 */
object ZapReceiptCheck {
    /** 1 件の Zap として数える額の上限（sats）。2,100 万 BTC。 */
    private const val MAX_SATS = 21_000_000L * 100_000_000L

    fun accept(receipt: NostrEvent, verify: (NostrEvent) -> Boolean): Boolean {
        if (receipt.kind != 9735) return false
        fun tag(e: NostrEvent, name: String): String? = e.tags.firstOrNull { it.size >= 2 && it[0] == name }?.get(1)
        val description = tag(receipt, "description") ?: return false
        val request = runCatching { RelayProtocol.parseEventJson(description) }.getOrNull() ?: return false
        if (request.kind != 9734 || !verify(request)) return false

        val sats = Nip57.bolt11Sats(tag(receipt, "bolt11") ?: return false)
        if (sats <= 0 || sats > MAX_SATS) return false
        val asked = tag(request, "amount")
        if (asked != null && asked.toLongOrNull()?.let { it / 1000 } != sats) return false

        if (tag(request, "p") != tag(receipt, "p")) return false
        val target = tag(request, "e")
        if (target != null && target != tag(receipt, "e")) return false
        val sender = tag(receipt, "P")
        if (sender != null && sender != request.pubkey) return false
        return true
    }
}
