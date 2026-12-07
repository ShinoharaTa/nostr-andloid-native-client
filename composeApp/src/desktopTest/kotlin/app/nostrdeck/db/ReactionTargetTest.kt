package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NostrEvent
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
import kotlin.test.assertNull

/**
 * [#1134] 「自分がリアクション済み」と取り消しの対象は、リアクションの**最後の e タグ**で決める（NIP-25。数え方と同じ）。
 * 対象の e タグを写してから対象を足すクライアントで返信 R に付けたリアクション（e = [ルート T, 返信 R]）を、
 * ルート T へのリアクションとして扱わない。
 */
class ReactionTargetTest {

    private val meSecret = SHA256().digest("reaction-target-me".encodeToByteArray())
    private val friendSecret = SHA256().digest("reaction-target-friend".encodeToByteArray())
    private fun xOnly(secret: ByteArray) = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    private val me = xOnly(meSecret)
    private val t = 1_700_000_000L

    private fun signed(secret: ByteArray, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val pubkey = xOnly(secret)
        val id = Nip01.eventId(pubkey, at, kind, tags, content)
        return NostrEvent(id, pubkey, kind, at, content, tags, Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex())
    }

    @Test
    fun a_reaction_to_a_reply_does_not_count_as_a_reaction_to_the_thread_root(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("reaction-target", ".db").apply { deleteOnExit() }))
            val q = db.nostrQueries
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }

            val root = signed(friendSecret, 1, "スレッドのルート", t)
            val reply = signed(friendSecret, 1, "返信", t + 1, listOf(listOf("e", root.id, "", "root")))
            // 返信へのリアクション。対象の e タグ（ルート）を写してから、対象（返信）を最後に足している
            val reaction = signed(meSecret, 7, "+", t + 2, listOf(listOf("e", root.id), listOf("e", reply.id), listOf("p", xOnly(friendSecret))))
            repo.ingestLocal(listOf(root, reply, reaction))

            // 押した状態になるのは返信だけ。ルートは押していない。
            assertEquals(listOf(reply.id), q.myReactedNoteIds(me).executeAsList())
            assertEquals(listOf(reply.id), q.myReactionsForNotes(me).executeAsList().map { it.note_id })
            // 取り消しの対象を引く: 返信からは見つかり、ルートからは見つからない（ルートで取り消して返信のリアクションを消さない）。
            assertEquals(reaction.id, q.myReactionIdFor(me, reply.id).executeAsOneOrNull())
            assertNull(q.myReactionIdFor(me, root.id).executeAsOneOrNull())
            assertEquals(reaction.id, q.myReactionIdForContent(me, reply.id, "❤️").executeAsOneOrNull())
            assertNull(q.myReactionIdForContent(me, root.id, "❤️").executeAsOneOrNull())

            // e タグが 1 つだけのリアクションは今までどおり。
            val plain = signed(meSecret, 7, "+", t + 3, listOf(listOf("e", root.id), listOf("p", xOnly(friendSecret))))
            repo.ingestLocal(listOf(plain))
            assertEquals(setOf(reply.id, root.id), q.myReactedNoteIds(me).executeAsList().toSet())
            assertEquals(plain.id, q.myReactionIdFor(me, root.id).executeAsOneOrNull())
        } finally {
            scope.cancel()
        }
    }
}
