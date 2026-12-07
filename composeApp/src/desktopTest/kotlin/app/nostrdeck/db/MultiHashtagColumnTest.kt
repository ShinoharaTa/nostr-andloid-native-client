package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NostrEvent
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

/** [#1120] タグだけを 2 つ以上指定したカラムは、どれかのタグが付いた投稿を出す（最初のタグだけにしない）。 */
class MultiHashtagColumnTest {

    private val secret = SHA256().digest("multi-hashtag-me".encodeToByteArray())
    private val me = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    private val t = 1_700_000_000L

    private fun note(content: String, at: Long, vararg tags: String): NostrEvent {
        val list = tags.map { listOf("t", it) }
        val id = Nip01.eventId(me, at, 1, list, content)
        return NostrEvent(id, me, 1, at, content, list, Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex())
    }

    @Test
    fun a_column_with_several_hashtags_shows_posts_with_any_of_them(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(secret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("multi-hashtag", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }

            val wrc = note("WRC の話", t + 1, "wrc")
            val rally = note("ラリーの話", t + 2, "rally")
            val both = note("両方のタグ", t + 3, "wrc", "rally")
            val other = note("関係ない投稿", t + 4, "nostr")
            repo.ingestLocal(listOf(wrc, rally, both, other))

            // 大文字まじりで指定しても同じ。両方のタグが付いた投稿は 1 回だけ出る。
            val feed = repo.columnFeed(ReqFilter(hashtags = listOf("wrc", "Rally")))
            assertEquals(listOf(both.id, rally.id, wrc.id), withTimeout(10_000) { feed.first { it.size >= 3 } }.map { it.event.id })
            // 1 つだけのカラムは今までどおり。
            val single = repo.columnFeed(ReqFilter(hashtags = listOf("wrc")))
            assertEquals(listOf(both.id, wrc.id), withTimeout(10_000) { single.first { it.size >= 2 } }.map { it.event.id })
        } finally {
            scope.cancel()
        }
    }
}
