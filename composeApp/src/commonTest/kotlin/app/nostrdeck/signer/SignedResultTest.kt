package app.nostrdeck.signer

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.UnsignedEvent
import fr.acinq.secp256k1.Secp256k1
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 外部の署名者（NIP-46 / NIP-55）が返した結果の確認。 */
class SignedResultTest {
    private val secp = Secp256k1.get()
    private val mySecret = ByteArray(32) { (it + 3).toByte() }
    private val otherSecret = ByteArray(32) { (it + 77).toByte() }
    private fun pub(secret: ByteArray) = secp.pubKeyCompress(secp.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    private val me = pub(mySecret)

    private fun sign(secret: ByteArray, kind: Int, content: String, tags: List<List<String>> = emptyList(), at: Long = 1_700_000_000L): NostrEvent {
        val pubkey = pub(secret)
        val id = Nip01.eventId(pubkey, at, kind, tags, content)
        return NostrEvent(id, pubkey, kind, at, content, tags, secp.signSchnorr(id.hexToBytes(), secret, null).toHex())
    }

    private val asked = UnsignedEvent(kind = 1, content = "hello", tags = listOf(listOf("t", "nostr")))

    @Test
    fun the_event_i_asked_for_signed_by_my_account_is_accepted() {
        val signed = sign(mySecret, 1, "hello", listOf(listOf("t", "nostr")))
        assertEquals(signed, SignedResult.require(signed, me, asked))
        // 署名アプリが created_at を入れ直した・タグを補った場合も、署名が通っていれば受け取る
        val adjusted = sign(mySecret, 1, "hello", listOf(listOf("t", "nostr"), listOf("client", "signer")), at = 1_700_000_500L)
        assertEquals(adjusted, SignedResult.require(adjusted, me, asked))
    }

    @Test
    fun an_event_signed_by_another_account_is_rejected() {
        // 署名アプリ側でアカウントが切り替わっていた。署名は通っているが、このアプリが使っているアカウントではない
        val signed = sign(otherSecret, 1, "hello", listOf(listOf("t", "nostr")))
        assertFailsWith<SignerResultException> { SignedResult.require(signed, me, asked) }
    }

    @Test
    fun a_different_kind_or_content_is_rejected() {
        assertFailsWith<SignerResultException> { SignedResult.require(sign(mySecret, 1, "something else"), me, asked) }
        assertFailsWith<SignerResultException> { SignedResult.require(sign(mySecret, 5, "hello"), me, asked) }
    }

    @Test
    fun a_broken_signature_or_id_is_rejected() {
        val signed = sign(mySecret, 1, "hello")
        assertFailsWith<SignerResultException> { SignedResult.require(signed.copy(sig = "0".repeat(128)), me, asked) }
        assertFailsWith<SignerResultException> { SignedResult.require(signed.copy(id = "0".repeat(64)), me, asked) }
        // 署名のあとでタグを書き換えたもの（id が合わない）
        assertFailsWith<SignerResultException> { SignedResult.require(signed.copy(tags = listOf(listOf("p", "f".repeat(64)))), me, asked) }
    }

    @Test
    fun nostrconnect_is_accepted_only_with_the_secret_i_issued() {
        assertTrue(NostrConnectAccept.accepts("s3cret", "s3cret"))
        assertFalse(NostrConnectAccept.accepts("s3cret", "ack"))
        assertFalse(NostrConnectAccept.accepts("s3cret", "other"))
        assertFalse(NostrConnectAccept.accepts("s3cret", ""))
        // secret をまだ決めていないあいだは、何も受け入れない
        assertFalse(NostrConnectAccept.accepts(null, "ack"))
        assertFalse(NostrConnectAccept.accepts(null, ""))
        assertFalse(NostrConnectAccept.accepts("", ""))
    }
}
