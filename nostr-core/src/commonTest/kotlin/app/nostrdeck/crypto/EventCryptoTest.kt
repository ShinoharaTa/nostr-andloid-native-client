package app.nostrdeck.crypto

import app.nostrdeck.model.NostrEvent
import fr.acinq.secp256k1.Secp256k1
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 受信イベントの検証（NIP-01）。 */
class EventCryptoTest {
    private val secp = Secp256k1.get()
    private val secret = ByteArray(32) { (it + 7).toByte() }
    private val pubkey = secp.pubKeyCompress(secp.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()

    private fun signed(pubkeyText: String, content: String = "hello"): NostrEvent {
        val id = Nip01.eventId(pubkeyText, 1_700_000_000L, 1, emptyList(), content)
        val sig = secp.signSchnorr(id.hexToBytes(), secret, null).toHex()
        return NostrEvent(id, pubkeyText, 1, 1_700_000_000L, content, emptyList(), sig)
    }

    @Test
    fun a_correctly_signed_event_verifies() {
        assertTrue(EventCrypto.verify(signed(pubkey)))
    }

    @Test
    fun tampering_is_rejected() {
        val e = signed(pubkey)
        assertFalse(EventCrypto.verify(e.copy(content = "tampered")))
        assertFalse(EventCrypto.verify(e.copy(sig = "0".repeat(128))))
        assertFalse(EventCrypto.verify(e.copy(sig = e.sig.dropLast(2))))
    }

    @Test
    fun pubkey_and_id_must_be_lowercase_hex() {
        // NIP-01 は小文字の 16 進。大文字まじりの表記は、同じ鍵でも別の文字列になるので受け取らない。
        val upper = pubkey.uppercase()
        assertTrue(upper != pubkey)
        assertFalse(EventCrypto.verify(signed(upper)))
        val e = signed(pubkey)
        assertFalse(EventCrypto.verify(e.copy(id = e.id.uppercase())))
        assertFalse(EventCrypto.verify(e.copy(pubkey = pubkey.dropLast(1) + "g")))
    }
}
