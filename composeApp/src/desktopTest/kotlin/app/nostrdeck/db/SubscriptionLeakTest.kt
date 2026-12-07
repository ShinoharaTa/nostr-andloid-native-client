package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.ReqFilter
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [#1111] 用の済んだ購読を残さない。
 *  - カラム・スレッドを閉じたら、その Zap の受領の購読（`<id>_zaps`）も閉じる
 *  - プロフィールの固定投稿（一覧と中身）は、取り終えたら閉じる
 */
class SubscriptionLeakTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("sub-leak-test-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private fun event(k: Key, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, content)
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex()
        return NostrEvent(id, k.pubkey, kind, at, content, tags, sig)
    }

    private fun NostrEvent.toJsonObject(): JsonObject = buildJsonObject {
        put("id", id); put("pubkey", pubkey); put("created_at", createdAt); put("kind", kind)
        put("tags", JsonArray(tags.map { t -> JsonArray(t.map { JsonPrimitive(it) }) }))
        put("content", content); put("sig", sig)
    }

    private val me = Key("me")
    private val friend = Key("friend")
    private val t = 1_700_000_000L

    private suspend fun EventRepository.subIds(): Set<String> = connMonitorSnapshot().reqs.map { it.subId }.toSet()

    @Test
    fun zap_and_pinned_note_subscriptions_are_closed_when_no_longer_needed() = runBlocking {
        val relay = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val pinned = event(friend, 1, "固定した投稿", t)
            relay.seed(pinned.toJsonObject())
            relay.seed(event(friend, 10001, "", t + 1, listOf(listOf("e", pinned.id))).toJsonObject())

            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("sub-leak", ".db").apply { deleteOnExit() }))
            // 取り終えた購読を閉じるまでの時間は短くする（既定は 10 秒）。
            val repo = EventRepository(db, scope, listOf(relay.url), indexerRelays = emptyList(), hintFetchOpenMs = 1_500)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }

            // カラムと、開いたスレッド。それぞれ表示中の投稿の Zap の受領を購読する。
            repo.subscribeColumn("col_a", ReqFilter())
            repo.subscribeZaps("col_a_zaps", listOf("1".repeat(64)))
            repo.subscribeThread("overlay_thread_x", "2".repeat(64))
            repo.subscribeZaps("overlay_thread_x_zaps", listOf("2".repeat(64)))
            withTimeout(5_000) { while (!repo.subIds().containsAll(setOf("col_a_zaps", "overlay_thread_x_zaps"))) delay(50) }

            // 閉じると、Zap の購読も一緒に閉じる。
            repo.unsubscribeColumn("col_a")
            repo.unsubscribeColumn("overlay_thread_x")
            withTimeout(5_000) { while (repo.subIds().any { it.endsWith("_zaps") }) delay(50) }

            // プロフィールを開く: 固定投稿の一覧と中身を取りに行き、画面に出る。
            val pins = repo.pinnedNotesFor(friend.pubkey)
            val collecting = scope.launch { pins.collect { } }
            assertEquals(listOf(pinned.id), withTimeout(10_000) { pins.first { it.isNotEmpty() } }.map { it.event.id })
            // 取り終えたら、その購読は閉じる（開いたプロフィールの数だけ残らない）。固定投稿は手元から出続ける。
            withTimeout(10_000) { while (repo.subIds().any { it.startsWith("pins_") || it.startsWith("pinitems_") }) delay(100) }
            assertEquals(listOf(pinned.id), pins.first().map { it.event.id })
            assertTrue(repo.subIds().none { it.startsWith("pins_") || it.startsWith("pinitems_") })
            collecting.cancel()
        } finally {
            scope.cancel()
            relay.stop()
        }
    }

    @Test
    fun pull_to_refresh_keeps_the_zap_subscription_of_the_column() = runBlocking {
        val relay = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("sub-leak-refresh", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, listOf(relay.url), indexerRelays = emptyList())
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }

            repo.subscribeColumn("col_a", ReqFilter())
            repo.subscribeZaps("col_a_zaps", listOf("1".repeat(64)))
            withTimeout(5_000) { while ("col_a_zaps" !in repo.subIds()) delay(50) }

            // 引っ張って更新: カラムの REQ は張り直すが、Zap の受領の購読は閉じない。画面側が張り直すのは表示中の
            // 先頭の投稿と件数が変わったときだけなので、ここで閉じると新しい投稿が来ないカラムでは届かなくなる。
            repo.refreshColumn("col_a", ReqFilter())
            delay(800)
            assertTrue("col_a_zaps" in repo.subIds(), "プルリフレッシュで Zap の受領の購読が閉じた")
            assertTrue("col_a" in repo.subIds())

            // カラムを閉じるときは、今までどおり閉じる。
            repo.unsubscribeColumn("col_a")
            withTimeout(5_000) { while (repo.subIds().any { it.endsWith("_zaps") }) delay(50) }
        } finally {
            scope.cancel()
            relay.stop()
        }
    }
}
