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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1109] 受け取った自分の kind:10002 のリレー表への反映。
 *  - その版から外れた NIP-65 の行を消す（ほかの端末で外したリレーを残さない）。手で足した行は残す
 *  - 古い版では巻き戻さない（再起動のあとも）
 *  - 同じ版を当て直さない（設定画面で変えて、まだ公開していない Read / Write を書き戻さない）
 */
class RelayListApplyRepoTest {

    private val meSecret = SHA256().digest("relay-list-apply-me".encodeToByteArray())
    private val me = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(meSecret)).copyOfRange(1, 33).toHex()
    private val t = 1_700_000_000L
    private val a = "wss://a.example"; private val b = "wss://b.example"; private val c = "wss://c.example"; private val d = "wss://d.example"

    private fun relayList(at: Long, vararg urls: String): NostrEvent {
        val tags = urls.map { listOf("r", it) }
        val id = Nip01.eventId(me, at, 10002, tags, "")
        return NostrEvent(id, me, 10002, at, "", tags, Secp256k1.signSchnorr(id.hexToBytes(), meSecret, null).toHex())
    }

    private suspend fun open(dbFile: File, scope: CoroutineScope): EventRepository {
        SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
        val repo = EventRepository(createDatabase(DriverFactory(dbFile)), scope, listOf("wss://bootstrap.example"), offline = true)
        repo.start()
        withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }
        return repo
    }

    private suspend fun EventRepository.rows(expect: Set<String>) {
        val got = kotlinx.coroutines.withTimeoutOrNull(5_000) { relaysFlow().first { rows -> rows.map { it.url }.toSet() == expect } }
        if (got == null) assertEquals(expect, relaysFlow().first().map { it.url }.toSet(), "リレー表が期待の状態にならない")
    }

    @Test
    fun relays_removed_on_another_device_are_removed_here_and_old_versions_do_not_bring_them_back(): Unit = runBlocking {
        val dbFile = File.createTempFile("relay-list-apply", ".db").apply { deleteOnExit() }
        val first = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(dbFile, first)
            repo.ingestLocal(listOf(relayList(t + 10, a, b, c)))
            repo.rows(setOf(a, b, c))
            repo.addRelay("wss://manual.example")

            // ほかの端末で c を外した版が届く → c は表から消える。手で足した行は残る。
            repo.ingestLocal(listOf(relayList(t + 20, a, b)))
            repo.rows(setOf(a, b, "wss://manual.example"))

            // 古い版（c・d を含む）があとから届いても、巻き戻さない。
            repo.ingestLocal(listOf(relayList(t + 5, a, b, c, d)))
            delay(300)
            repo.rows(setOf(a, b, "wss://manual.example"))

            // 設定画面で a の Write を外す（まだ公開していない）。同じ版がもう一度届いても（取り直し・再接続）、書き戻さない。
            repo.setRelayReadWrite(a, read = true, write = false)
            repo.ingestLocal(listOf(relayList(t + 20, a, b)))
            delay(300)
            assertEquals(0L, repo.relaysFlow().first().single { it.url == a }.write, "公開前の変更を、同じ版の当て直しで書き戻した")
            delay(300)   // KV（反映済みの版の時刻）の書き込みを待つ
        } finally {
            first.cancel()
        }
        // 再起動。古い版を返すリレーが先に応答しても、反映済みの版より古ければ受け入れない。
        val second = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(dbFile, second)
            repo.ingestLocal(listOf(relayList(t + 10, a, b, c)))
            delay(300)
            repo.rows(setOf(a, b, "wss://manual.example"))
            assertEquals(0L, repo.relaysFlow().first().single { it.url == a }.write)
        } finally {
            second.cancel()
        }
    }

    @Test
    fun a_version_that_leaves_no_readable_relay_restores_the_defaults(): Unit = runBlocking {
        val dbFile = File.createTempFile("relay-list-empty", ".db").apply { deleteOnExit() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(dbFile, scope)
            repo.ingestLocal(listOf(relayList(t + 10, a, b)))
            repo.rows(setOf(a, b))
            // 空のリレーリストが届く。NIP-65 の行は消えるが、読み込みリレーが無いままにはしない。
            repo.ingestLocal(listOf(relayList(t + 20)))
            repo.rows(setOf("wss://bootstrap.example"))
        } finally {
            scope.cancel()
        }
    }
}
