package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.Nip17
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
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [#1112] 新着のたびに全件を取り直さない。
 *  - パブリックチャットのリアクション: 発言が増えたら、聞いた id は since つき・加わった id だけ全件
 *  - スレッドのリアクションの木: 起点の行をスクロールで出し入れしても、聞いた id は since つきで張り直す
 *  - DM を復号するたびに、同じ相手のプロフィールをインデクサへ聞き直さない
 */
class ReactionResubscribeTest {

    private val meSecret = SHA256().digest("rx-resub-me".encodeToByteArray())
    private val aliceSecret = SHA256().digest("rx-resub-alice".encodeToByteArray())
    private val me = xOnly(meSecret)
    private val alice = xOnly(aliceSecret)

    private fun xOnly(secret: ByteArray) = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()

    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private val c = "c".repeat(64)

    private fun JsonObject.strings(key: String): List<String>? =
        (this[key] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }
    private fun JsonObject.since(): Long? = this["since"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()

    private fun withRepo(name: String, block: suspend (EventRepository, LocalRelay) -> Unit): Unit = runBlocking {
        val relay = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
            val db = createDatabase(DriverFactory(File.createTempFile(name, ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, listOf(relay.url), indexerRelays = emptyList(), reactionSettleSec = 0)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }
            withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }
            block(repo, relay)
        } finally {
            scope.cancel()
            relay.stop()
        }
    }

    private suspend fun LocalRelay.waitReqs(subId: String, count: Int): List<List<JsonObject>> =
        withTimeout(10_000) {
            while (requests().count { it.first == subId } < count) delay(50)
            requests().filter { it.first == subId }.map { it.second }
        }

    @Test
    fun chat_reactions_ask_only_new_messages_in_full(): Unit = withRepo("rx-resub-chat") { repo, relay ->
        repo.subscribeChannelReactions("room_rx", listOf(a, b))
        val first = relay.waitReqs("room_rx", 1).single()
        assertEquals(listOf(listOf(a, b)), first.map { it.strings("#e") })
        assertNull(first.single().since())

        // 発言が 1 件増えた: 前の 2 件は since つき、加わった 1 件だけ全件
        repo.subscribeChannelReactions("room_rx", listOf(a, b, c))
        val second = relay.waitReqs("room_rx", 2)[1]
        val known = assertNotNull(second.firstOrNull { it.strings("#e") == listOf(a, b) }, "聞いた id の差分のフィルタが無い: $second")
        assertNotNull(known.since())
        assertEquals(listOf(7), known.strings("kinds")?.map { it.toInt() })
        val fresh = assertNotNull(second.firstOrNull { it.strings("#e") == listOf(c) }, "加わった id のフィルタが無い: $second")
        assertNull(fresh.since())

        // 加わった id が無ければ張り直さない（並びが変わっただけ・古いものが窓から外れただけ）
        repo.subscribeChannelReactions("room_rx", listOf(c, b, a))
        repo.subscribeChannelReactions("room_rx", listOf(b, c))
        delay(800)
        assertEquals(2, relay.requests().count { it.first == "room_rx" })
    }

    @Test
    fun reaction_tree_rescrolled_into_view_resubscribes_with_since(): Unit = withRepo("rx-resub-tree") { repo, relay ->
        repo.subscribeReactionBranches("rxtree_n_2", listOf(a))
        val first = relay.waitReqs("rxtree_n_2", 1).single()
        assertNull(first.single().since())

        // 起点の行がスクロールで画面の外へ出て（購読を閉じ）、戻ってきた
        repo.unsubscribeColumn("rxtree_n_2")
        withTimeout(5_000) { while (repo.connMonitorSnapshot().reqs.any { it.subId == "rxtree_n_2" }) delay(50) }
        repo.subscribeReactionBranches("rxtree_n_2", listOf(a))
        val second = relay.waitReqs("rxtree_n_2", 2)[1]
        assertEquals(listOf(listOf(a)), second.map { it.strings("#e") })
        assertNotNull(second.single().since(), "戻ってきたときに全件を取り直した: $second")

        // リアクションが 1 つ届いて対象が増えた: 加わった id だけ全件
        repo.subscribeReactionBranches("rxtree_n_2", listOf(a, b))
        val third = relay.waitReqs("rxtree_n_2", 3)[2]
        assertNotNull(third.firstOrNull { it.strings("#e") == listOf(a) }?.since())
        val fresh = assertNotNull(third.firstOrNull { it.strings("#e") == listOf(b) })
        assertNull(fresh.since())
        assertEquals(listOf(7, 16), fresh.strings("kinds")?.map { it.toInt() })
    }

    private fun rumorJson(from: String, content: String, at: Long): String = buildJsonObject {
        val tags = listOf(listOf("p", me))
        put("id", Nip01.eventId(from, at, 14, tags, content))
        put("pubkey", from); put("created_at", at); put("kind", 14)
        putJsonArray("tags") { tags.forEach { t -> add(buildJsonArray { t.forEach { add(it) } }) } }
        put("content", content)
    }.toString()

    @Test
    fun decrypting_dms_does_not_ask_the_same_profile_again(): Unit = withRepo("rx-resub-dm") { repo, relay ->
        val signer = LocalSigner(InMemoryKeyVault().apply { importPrivateKey(aliceSecret) })
        val t = 1_700_000_000L
        val wraps = (0 until 3).map { i -> Nip17.wrap(signer, rumorJson(alice, "${i + 1} 通目", t + i), me, t + i, t + i) }
        wraps.forEach { repo.ingestLocal(listOf(it)) }
        withTimeout(10_000) { repo.dmMessagesFlow(alice).first { it.size == 3 } }
        delay(1_000)

        // インデクサ（このテストでは読み込みリレーへ回る）へのプロフィールの要求は、相手ごとに 1 回だけ
        val asks = relay.requests().filter { it.first.startsWith("idx_profiles_") }
        assertEquals(1, asks.size, "同じ相手のプロフィールを DM ごとに聞き直した: ${asks.map { it.first }}")
        assertTrue(asks.single().second.any { alice in it.strings("authors").orEmpty() })

        // DM 画面を開いたとき（確実に欲しい場面）は、聞いたことがあっても聞く
        repo.fetchProfilesNow(listOf(alice))
        withTimeout(5_000) { while (relay.requests().count { it.first.startsWith("idx_profiles_") } < 2) delay(50) }
    }
}
