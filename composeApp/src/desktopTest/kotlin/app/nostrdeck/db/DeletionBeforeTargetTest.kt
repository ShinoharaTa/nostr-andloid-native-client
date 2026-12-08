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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * [#1132] 削除リクエスト（kind:5）が対象より先に届いても効く。addressable は座標（d タグ）で消える。
 *
 * 起動時にタイムラインを消して取り直すので、新しい順に返すリレーでは kind:5 が対象より先に届く。
 */
class DeletionBeforeTargetTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("deletion-before-target-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private fun event(k: Key, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, content)
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex()
        return NostrEvent(id, k.pubkey, kind, at, content, tags, sig)
    }

    private val me = Key("me")
    private val alice = Key("alice")
    private val mallory = Key("mallory")
    private val t = 1_700_000_000L

    private fun withRepo(file: File = newDbFile(), block: suspend (EventRepository, NostrDb) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val db = createDatabase(DriverFactory(file))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            block(repo, db)
        } finally {
            scope.cancel()
        }
    }

    private fun newDbFile() = File.createTempFile("deletion-before-target", ".db").apply { deleteOnExit() }

    private fun NostrDb.has(id: String) = nostrQueries.eventById(id).executeAsOneOrNull() != null

    @Test
    fun a_deletion_that_arrives_before_its_target_still_removes_it() = withRepo { repo, db ->
        val note = event(alice, 1, "あとで消す投稿", t)
        repo.ingestLocal(listOf(event(alice, 5, "", t + 10, listOf(listOf("e", note.id), listOf("k", "1")))))
        repo.ingestLocal(listOf(note))
        assertNull(db.nostrQueries.eventById(note.id).executeAsOneOrNull(), "先に届いた削除リクエストが効いていない")
    }

    @Test
    fun the_remembered_deletion_survives_a_restart() {
        val file = newDbFile()
        val note = event(alice, 1, "前回の起動で削除だけ届いた投稿", t)
        withRepo(file) { repo, _ ->
            repo.ingestLocal(listOf(event(alice, 5, "", t + 10, listOf(listOf("e", note.id)))))
        }
        withRepo(file) { repo, db ->
            repo.ingestLocal(listOf(note))
            assertNull(db.nostrQueries.eventById(note.id).executeAsOneOrNull())
        }
    }

    @Test
    fun a_deletion_by_someone_else_does_not_remove_the_later_target() = withRepo { repo, db ->
        // 他人が「alice の投稿を消して」と出しても、届いた本体の作者と合わないので消さない
        val note = event(alice, 1, "消されてはいけない投稿", t)
        repo.ingestLocal(listOf(event(mallory, 5, "", t + 10, listOf(listOf("e", note.id)))))
        repo.ingestLocal(listOf(note))
        assertNotNull(db.nostrQueries.eventById(note.id).executeAsOneOrNull())
        // 本人以外の削除リクエストは、対象が先にあっても消さない（今までどおり）
        repo.ingestLocal(listOf(event(mallory, 5, "", t + 11, listOf(listOf("e", note.id)))))
        assertEquals(true, db.has(note.id))
    }

    @Test
    fun a_deletion_after_its_target_still_removes_it() = withRepo { repo, db ->
        val note = event(alice, 1, "先にある投稿", t)
        repo.ingestLocal(listOf(note))
        assertEquals(true, db.has(note.id))
        repo.ingestLocal(listOf(event(alice, 5, "", t + 10, listOf(listOf("e", note.id)))))
        assertEquals(false, db.has(note.id))
    }

    @Test
    fun an_address_deletion_removes_the_stored_version_by_its_d_tag() = withRepo { repo, db ->
        val article = event(alice, 30023, "記事", t, listOf(listOf("d", "article-1"), listOf("title", "消す記事")))
        val other = event(alice, 30023, "別の記事", t, listOf(listOf("d", "article-2")))
        val newer = event(alice, 30023, "消したあとに出し直した版", t + 20, listOf(listOf("d", "article-1")))
        repo.ingestLocal(listOf(article, other))
        assertEquals(true, db.has(article.id))

        repo.ingestLocal(listOf(event(alice, 5, "", t + 10, listOf(listOf("a", "30023:${alice.pubkey}:article-1")))))
        assertEquals(false, db.has(article.id), "d タグで引けず、手元の版が消えていない")
        assertEquals(true, db.has(other.id))   // d が違う記事は残す

        // 削除リクエストより新しい版は残す（出し直したもの）
        repo.ingestLocal(listOf(newer))
        assertEquals(true, db.has(newer.id))
    }
}
