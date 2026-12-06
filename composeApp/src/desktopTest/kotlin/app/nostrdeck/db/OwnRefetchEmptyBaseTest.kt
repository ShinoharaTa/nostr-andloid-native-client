package app.nostrdeck.db

import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.nostr.RelayConnState
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [#1108] 自分のフォローリストを一度も受け取っていないとき、リストを持たないリレーだけが応答しても、
 * 「リストは無い」と決めて空を土台に発行しない（リレー上のフォローリストを 1 人だけに上書きしない）。
 */
class OwnRefetchEmptyBaseTest {

    private val meSecret = SHA256().digest("own-refetch-empty-me".encodeToByteArray())
    private val me = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(meSecret)).copyOfRange(1, 33).toHex()
    private val bob = "b".repeat(64)

    private fun LocalRelay.kinds(): List<String?> = stored().map { it["kind"]?.jsonPrimitive?.contentOrNull }

    @Test
    fun following_is_not_published_from_an_empty_base_when_only_a_listless_relay_answers() = runBlocking {
        // 書き込みリレー（フォローリストを置いているはずの場所）は落ちていて、インデクサだけが「無い」と答える。
        val indexer = LocalRelay().apply { start() }
        val deadWriteRelay = "ws://127.0.0.1:9"   // つながらない
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("own-refetch-empty", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, listOf(deadWriteRelay), indexerRelays = listOf(indexer.url))
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }

            // ログイン直後（手元に kind:3 が無い）にフォローを押す。取り直しはインデクサの EOSE しか得られない。
            assertFalse(repo.follow(bob), "書き込みリレーの応答が無いのに、空を土台にフォローリストを発行した")
            delay(500)
            assertTrue("3" !in indexer.kinds(), "kind:3 が発行された: ${indexer.kinds()}")
            assertTrue(repo.followsFlow().value.isEmpty())
        } finally {
            scope.cancel()
            indexer.stop()
        }
    }

    @Test
    fun a_new_account_can_still_follow_when_its_write_relay_answers() = runBlocking {
        // 書き込みリレーが応答して「無い」と答えた = まだリストを作っていない。今までどおり発行できる。
        val write = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("own-refetch-new", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, listOf(write.url), indexerRelays = emptyList())
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }
            withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }

            assertTrue(repo.follow(bob))
            withTimeout(10_000) { while ("3" !in write.kinds()) delay(100) }
            assertTrue(repo.followsFlow().value == listOf(bob))
        } finally {
            scope.cancel()
            write.stop()
        }
    }
}
