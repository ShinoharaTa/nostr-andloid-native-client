package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.Nip04
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.NoteUi
import app.nostrdeck.model.ReqFilter
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.SignerProvider
import fr.acinq.secp256k1.Secp256k1
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

/**
 * [#1133] 復号済みの DM は kind:14 の行として手元に持つ（kind:4 は、その公開の id のまま）。
 * その id を引用・返信先・リポストの対象にした投稿が届いても、タイムラインに DM の本文を出さない。
 */
class QuotePrivacyTest {

    private val meSecret = SHA256().digest("quote-privacy-me".encodeToByteArray())
    private val aliceSecret = SHA256().digest("quote-privacy-alice".encodeToByteArray())
    private val mallorySecret = SHA256().digest("quote-privacy-mallory".encodeToByteArray())
    private val me = xOnly(meSecret)
    private val alice = xOnly(aliceSecret)
    private val mallory = xOnly(mallorySecret)
    private val time = 1_700_000_000L
    private val secret = "ふたりだけの話"

    private fun xOnly(secret: ByteArray) = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()

    private fun signed(secret: ByteArray, kind: Int, tags: List<List<String>>, content: String, at: Long): NostrEvent {
        val pubkey = xOnly(secret)
        val id = Nip01.eventId(pubkey, at, kind, tags, content)
        return NostrEvent(id, pubkey, kind, at, content, tags, Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex())
    }

    private fun mentions(note: NoteUi): Boolean =
        secret in note.event.content || secret in note.text.orEmpty() ||
            (note.quoted?.let(::mentions) ?: false) || (note.replyParent?.let(::mentions) ?: false)

    @Test
    fun a_decrypted_dm_is_not_shown_as_a_quote_a_reply_parent_or_a_repost(): Unit = runBlocking {
        val dbFile = File.createTempFile("quote-privacy", ".db").apply { deleteOnExit() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
            val repo = EventRepository(createDatabase(DriverFactory(dbFile)), scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }

            // alice から届いた kind:4。id は公開（リレーで誰でも見られる）。復号した本文は kind:14 の行として手元に入る
            val kind4 = signed(aliceSecret, 4, listOf(listOf("p", me)), Nip04.encrypt(aliceSecret, me, secret), time)
            repo.ingestLocal(listOf(kind4))
            val dm = withTimeout(5_000) { repo.dmMessagesFlow(alice).first { it.isNotEmpty() } }.single()
            assertEquals(secret, dm.event.content)
            assertEquals(kind4.id, dm.event.id)

            // 第三者が、その id を引用（q タグ）・返信先（e タグ）・リポストの対象にした投稿を送ってくる
            val quote = signed(mallorySecret, 1, listOf(listOf("q", kind4.id, "", alice)), "これ見て", time + 10)
            val reply = signed(mallorySecret, 1, listOf(listOf("e", kind4.id, "", "reply"), listOf("p", alice)), "返信", time + 20)
            val repost = signed(mallorySecret, 6, listOf(listOf("e", kind4.id), listOf("p", alice)), "", time + 30)
            repo.ingestLocal(listOf(quote, reply, repost))

            val feed = repo.columnFeed(ReqFilter(kinds = listOf(1, 6, 16), authors = listOf(mallory)))
            val rows = withTimeout(5_000) { feed.first { it.size >= 2 } }
            assertFalse(rows.any(::mentions), "DM の本文がタイムラインに出ている")
            assertEquals(setOf(quote.id, reply.id), rows.map { it.event.id }.toSet(), "リポストの行に DM が出ている")
            assertNull(rows.first { it.event.id == quote.id }.quoted)
            assertNull(rows.first { it.event.id == reply.id }.replyParent)
        } finally {
            scope.cancel()
        }
    }
}
