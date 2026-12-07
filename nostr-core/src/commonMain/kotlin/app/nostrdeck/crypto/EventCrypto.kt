package app.nostrdeck.crypto

import app.nostrdeck.model.NostrEvent
import fr.acinq.secp256k1.Secp256k1

/** 受信イベントの検証（NIP-01）。id 再計算の一致 + BIP340 Schnorr 検証。 */
object EventCrypto {

    private val secp = Secp256k1.get()

    fun verify(e: NostrEvent): Boolean {
        // NIP-01: id と pubkey は 64 桁の**小文字**の 16 進。大文字まじりの表記を通すと、同じ鍵が別の文字列（別の作者）
        // として扱われ、公開鍵で照らし合わせる処理（ミュート・ブロック・フォロー）と食い違う。
        if (!isLowerHex(e.id, 64) || !isLowerHex(e.pubkey, 64) || e.sig.length != 128) return false
        // id は本文から決まる。改竄や不一致をここで弾く。
        val recomputed = Nip01.eventId(e.pubkey, e.createdAt, e.kind, e.tags, e.content)
        if (recomputed != e.id) return false
        return try {
            secp.verifySchnorr(e.sig.hexToBytes(), e.id.hexToBytes(), e.pubkey.hexToBytes())
        } catch (t: Throwable) {
            false
        }
    }

    private fun isLowerHex(s: String, length: Int): Boolean =
        s.length == length && s.all { it in '0'..'9' || it in 'a'..'f' }
}
