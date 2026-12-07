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
import kotlin.test.assertTrue

/**
 * [#1103] 未送信のまま削除した投稿・取り消したリアクションは、送信待ち（publish_queue）からも外す。
 * 外さないと、オンラインに戻ったときの再送で、消したはずのものが（手元には出ないまま）公開される。
 */
class UnsentDeleteTest {

    private val meSecret = SHA256().digest("unsent-delete-me".encodeToByteArray())
    private val friendSecret = SHA256().digest("unsent-delete-friend".encodeToByteArray())
    private fun xOnly(secret: ByteArray) = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    private val me = xOnly(meSecret)

    private fun signed(secret: ByteArray, kind: Int, content: String, at: Long): NostrEvent {
        val pubkey = xOnly(secret)
        val id = Nip01.eventId(pubkey, at, kind, emptyList(), content)
        return NostrEvent(id, pubkey, kind, at, content, emptyList(), Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex())
    }

    /** リレーが 1 つも無い（＝どこにも届かない）リポジトリ。発行したものは送信待ちに残る。 */
    private fun withRepo(block: suspend (EventRepository, NostrDb) -> Unit): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("unsent-delete", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), indexerRelays = emptyList())
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }
            block(repo, db)
        } finally {
            scope.cancel()
        }
    }

    private fun queued(db: NostrDb): List<Pair<String, Int>> = db.nostrQueries.pendingPublishes().executeAsList().map { row ->
        row.event_id to (Regex(""""kind":(\d+)""").find(row.payload)!!.groupValues[1].toInt())
    }

    @Test
    fun deleting_an_unsent_post_removes_it_from_the_publish_queue() = withRepo { repo, db ->
        val q = db.nostrQueries
        repo.publishNote("圏外で書いて、送られる前に消す投稿")
        val row = q.recentNotes(1).executeAsList().single()
        assertEquals(listOf(row.id to 1), queued(db))   // どこにも届いていないので送信待ちにある

        val note = NostrEvent(row.id, row.pubkey, 1, row.created_at, row.content, emptyList(), row.sig)
        assertTrue(repo.requestDelete(note))

        // 消した投稿は送信待ちに残らない（残っていると、次の再送で公開される）。削除リクエスト（kind:5）は残る。
        assertEquals(listOf(5), queued(db).map { it.second })
        assertTrue(queued(db).none { it.first == row.id })
        assertNull(q.eventById(row.id).executeAsOneOrNull())
    }

    @Test
    fun cancelling_an_unsent_reaction_removes_it_from_the_publish_queue() = withRepo { repo, db ->
        val target = signed(friendSecret, 1, "友人の投稿", 1_700_000_000)
        repo.ingestLocal(listOf(target))
        repo.reactWithDefault(target)
        val reaction = queued(db).single { it.second == 7 }.first

        repo.reactWithDefault(target)   // もう一度押す = 取り消し

        assertTrue(queued(db).none { it.first == reaction })
        assertEquals(listOf(5), queued(db).map { it.second })
    }
}
