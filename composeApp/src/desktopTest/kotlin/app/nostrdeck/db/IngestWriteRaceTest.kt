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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * イベントの取り込みと、ほかの書き込み（設定の保存など。別のスレッド = Desktop では別の接続）が重なっても、
 * 取り込んだイベントが落ちないこと。取り込みは「読んでから書く」ので、読んだあとに別の接続が書き込むと、
 * 書き込みに移れずに失敗する。失敗は握りつぶされるので、そのバッチのイベントが黙って消えていた。
 */
class IngestWriteRaceTest {
    private val secret = SHA256().digest("ingest-write-race".encodeToByteArray())
    private val pubkey = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()

    private fun note(i: Int): NostrEvent {
        val at = 1_700_000_000L + i
        val id = Nip01.eventId(pubkey, at, 1, emptyList(), "note $i")
        return NostrEvent(id, pubkey, 1, at, "note $i", emptyList(), Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex())
    }

    @Test
    fun events_are_not_lost_while_settings_are_being_saved(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(secret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("ingest-race", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == pubkey } }

            // 取り込みと並行して、設定の保存（下書きの自動保存と同じ経路）を続ける。
            val saving = scope.launch {
                var n = 0
                while (isActive) { repo.saveDraft("書きかけ ${n++}"); delay(1) }
            }
            val total = 150
            for (i in 0 until total) {
                repo.ingestLocal(listOf(note(i)))
                if (i % 10 == 0) delay(1)
            }
            saving.cancel()

            val feed = repo.columnFeed(ReqFilter(kinds = listOf(1), authors = listOf(pubkey)))
            val got = withTimeoutOrNull(10_000) { feed.first { it.size == total } }?.size ?: feed.first().size
            assertEquals(total, got, "取り込み中に設定の保存が重なって、イベントが落ちた")
        } finally {
            scope.cancel()
        }
    }
}
