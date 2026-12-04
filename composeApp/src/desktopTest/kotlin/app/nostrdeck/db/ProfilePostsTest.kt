package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.ReqFilter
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

/**
 * [#1065] プロフィールの投稿一覧は、遡るたびに手元の行数の上限を広げる
 * （以前は 150 件で打ち切りで、遡って取った分が出なかった）。
 */
class ProfilePostsTest {

    private val secret: ByteArray = SHA256().digest("profile-posts".encodeToByteArray())
    private val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()

    private fun note(at: Long): NostrEvent {
        val id = Nip01.eventId(pubkey, at, 1, emptyList(), "post $at")
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex()
        return NostrEvent(id, pubkey, 1, at, "post $at", emptyList(), sig)
    }

    @Test
    fun load_older_widens_the_row_limit(): Unit = runBlocking {
        val dbFile = File.createTempFile("profile-posts", ".db").apply { deleteOnExit() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = EventRepository(createDatabase(DriverFactory(dbFile)), scope, emptyList(), offline = true)
            repo.start()
            val t = 1_700_000_000L
            repo.ingestLocal((0 until 400).map { note(t - it * 60L) })

            val filter = ReqFilter(kinds = listOf(1, 6, 16), authors = listOf(pubkey))
            val feed = repo.columnFeed(filter)
            val first = withTimeout(5_000) { feed.first { it.size == EventRepository.AUTHOR_ROWS_INITIAL } }
            assertEquals(t, first.first().event.createdAt)

            repo.loadOlderColumn("profile_overlay_$pubkey", filter, first.last().event.createdAt)
            val wider = EventRepository.AUTHOR_ROWS_INITIAL + EventRepository.AUTHOR_ROWS_STEP
            val second = withTimeout(5_000) { feed.first { it.size == wider } }
            assertEquals(t - (wider - 1) * 60L, second.last().event.createdAt)

            // 遡り続けても、手元にある分（400 件）で止まる
            repeat(5) { repo.loadOlderColumn("profile_overlay_$pubkey", filter, 0L) }
            withTimeout(5_000) { feed.first { it.size == 400 } }

            // 閉じたら（resetAuthorRowLimit）最初の大きさに戻す。開き直したプロフィールは 150 行から
            repo.resetAuthorRowLimit(filter)
            withTimeout(5_000) { feed.first { it.size == EventRepository.AUTHOR_ROWS_INITIAL } }
        } finally {
            scope.cancel()
        }
    }
}
