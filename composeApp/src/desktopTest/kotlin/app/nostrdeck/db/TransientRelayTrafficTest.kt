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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [#1084] 引用のリレーヒントでつなぐ一時接続。
 *  - ヒントのリレーには、そのリレーへの ids の REQ だけを送る（自分の kind:3 など、配信先を限定しない購読を張り直さない）
 *  - 同じ（リレー, id）は 1 度しか聞かない。フィードを組み直すたびにつなぎ直さない
 *  - 自分の kind:3 は limit = 1 で聞く
 */
class TransientRelayTrafficTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("transient-test-$seed".encodeToByteArray())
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

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()

    private val me = Key("me")
    private val friend = Key("friend")
    private val t = 1_700_000_000L

    @Test
    fun hint_relay_gets_only_the_ids_request_and_is_not_reconnected() = runBlocking {
        val read = LocalRelay().apply { start() }
        val hint = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // ヒントのリレーにだけある投稿（引用元）。もう 1 件はどこにも無い id。
            val quoted = event(friend, 1, "引用される投稿", t)
            hint.seed(quoted.toJsonObject())
            val missingId = "f".repeat(64)

            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val dbFile = File.createTempFile("transient", ".db").apply { deleteOnExit() }
            // 一時接続を開けておく時間は短くする（既定は 10 秒。閉じるのを待つので、そのままだとテストが長い）。
            val repo = EventRepository(
                createDatabase(DriverFactory(dbFile)), scope, listOf(read.url),
                indexerRelays = emptyList(), hintFetchOpenMs = 1_500,
                allowLocalRelayHints = true,   // [#1101] テスト内のリレーは ws://127.0.0.1
            )
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }

            // フィードを見ている（投稿の変換が走り、引用元の取得が要求される）。
            val feed = repo.columnFeed(ReqFilter())
            val collecting = scope.launch { feed.collect { } }
            repo.ingestLocal(listOf(
                event(friend, 1, "引用その1", t + 1, listOf(listOf("q", quoted.id, hint.url))),
                event(friend, 1, "引用その2", t + 2, listOf(listOf("q", missingId, hint.url))),
            ))

            // 引用元がヒントのリレーから取れて、カードになる。
            withTimeout(15_000) { feed.first { notes -> notes.any { it.quoted?.event?.id == quoted.id } } }

            // ヒントのリレーに届いた REQ: ids の限定 REQ が来ている。自分のリスト類は来ていない。
            val hintReqs = hint.requests()
            val idsAsked = hintReqs.filter { it.first.startsWith("evhint-") }.flatMap { r -> r.second.flatMap { it.strings("ids") } }.toSet()
            assertEquals(setOf(quoted.id, missingId), idsAsked)
            val ownSubs = setOf("contacts", "pinnedlist", "bookmarklist", "dmrelays", "relaylist", "emojilist", "mute_global")
            assertTrue(hintReqs.none { it.first in ownSubs }, "ヒントのリレーに自分のリスト類の購読が届いた: ${hintReqs.map { it.first }}")

            // 読み込みリレーには自分の kind:3 を limit = 1 で聞いている。
            val contacts = read.requests().last { it.first == "contacts" }.second.single()
            assertEquals(listOf("3"), contacts.strings("kinds"))
            assertEquals("1", contacts["limit"]?.jsonPrimitive?.contentOrNull)

            // 用が済むと一時接続は閉じる。
            withTimeout(20_000) { while (hint.openConnections > 0) delay(200) }
            assertEquals(1, hint.connectionCount)

            // フィードを組み直すと、取れなかった id がまた要求される。もう聞いたリレーにはつなぎ直さない。
            repo.ingestLocal(listOf(event(friend, 1, "ふつうの投稿", t + 3)))
            withTimeout(10_000) { feed.first { notes -> notes.any { it.event.content == "ふつうの投稿" } } }
            delay(1_000)   // 要求をまとめる窓（400ms）より長く待つ
            assertEquals(1, hint.connectionCount)
            collecting.cancel()
        } finally {
            scope.cancel()
            read.stop()
            hint.stop()
        }
    }
}
