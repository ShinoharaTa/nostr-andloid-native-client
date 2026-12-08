package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.MuteCategory
import app.nostrdeck.model.MuteList
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.nostr.RelayConnState
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.Signer
import app.nostrdeck.signer.SignerProvider
import app.nostrdeck.wallet.LocalRelay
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
import kotlin.test.assertTrue

/**
 * [#1123] 設定 > ミュートの保存と、ミュートリスト（kind:10000）の復号の順序。
 *  - 保存は、下書きを作った時点の版から変えたところだけを最新の版へ当てる（編集中に足したワードを消さない）
 *  - 古い版の復号があとに終わっても、新しい版を上書きしない
 */
class MuteSaveRaceTest {

    private val meSecret = SHA256().digest("mute-save-race-me".encodeToByteArray())
    private val me = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(meSecret)).copyOfRange(1, 33).toHex()
    private val local = LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) })

    private fun signed(kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(me, at, kind, tags, content)
        return NostrEvent(id, me, kind, at, content, tags, Secp256k1.signSchnorr(id.hexToBytes(), meSecret, null).toHex())
    }

    /** 非公開のミュートワード [word] だけを持つミュートリスト。 */
    private suspend fun privateWordList(word: String, at: Long): NostrEvent =
        signed(10000, local.nip44Encrypt(me, """[["word","$word"]]"""), at)

    private fun MuteList?.words(): List<String> =
        this?.entries?.filter { it.category == MuteCategory.WORD && (it.isPublic || it.isPrivate) }?.map { it.value } ?: emptyList()

    @Test
    fun an_older_version_decrypted_later_does_not_overwrite_the_newer_one(): Unit = runBlocking {
        val now = System.currentTimeMillis() / 1000
        val old = privateWordList("old", now - 100)
        val new = privateWordList("new", now - 10)
        // 外部署名のように、古い版の復号だけ時間がかかる（承認待ちなど）
        SignerProvider.use(object : Signer by local {
            override suspend fun nip44Decrypt(peerPubkeyHex: String, ciphertext: String): String {
                if (ciphertext == old.content) delay(500)
                return local.nip44Decrypt(peerPubkeyHex, ciphertext)
            }
        })
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val db = createDatabase(DriverFactory(File.createTempFile("mute-decrypt-order", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }

            repo.ingestLocal(listOf(old))
            repo.ingestLocal(listOf(new))
            withTimeout(5_000) { repo.muteListFlow().first { it != null } }
            delay(1_000)   // 古い版の復号（500 ms）が終わるのを待つ
            val mute = repo.muteListFlow().value
            assertEquals(new.createdAt, mute?.updatedAt, "古い版の復号があとに終わり、新しい版を上書きした")
            assertEquals(listOf("new"), mute.words())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun saving_the_draft_keeps_a_word_added_while_editing(): Unit = runBlocking {
        val relay = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(local)
            val db = createDatabase(DriverFactory(File.createTempFile("mute-save-draft", ".db").apply { deleteOnExit() }))
            // 公開のリレーにはつながない（書き込みリレーはテスト内のリレーだけ）
            val repo = EventRepository(db, scope, listOf(relay.url), indexerRelays = emptyList())
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }
            withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }

            repo.ingestLocal(listOf(privateWordList("a", System.currentTimeMillis() / 1000 - 100)))
            val base = withTimeout(5_000) { repo.muteListFlow().first { it != null } }!!.entries
            // 設定 > ミュートで「a」を公開にも載せる（まだ保存しない）
            val draft = base.map { if (it.value == "a") it.copy(isPublic = true) else it }
            // 編集中に、同じ画面の入力欄からワード「b」を足す（こちらはその場で保存される）
            assertTrue(repo.addMuteWord("b"))
            assertEquals(listOf("a", "b"), repo.muteListFlow().value.words())

            assertTrue(repo.publishMuteList(draft, base))
            val saved = repo.muteListFlow().value
            assertEquals(listOf("a", "b"), saved.words(), "下書きの保存で、編集中に足したワードが消えた")
            assertTrue(saved!!.entries.single { it.value == "a" }.isPublic, "下書きで変えたところが反映されていない")
        } finally {
            scope.cancel()
            relay.stop()
        }
    }
}
