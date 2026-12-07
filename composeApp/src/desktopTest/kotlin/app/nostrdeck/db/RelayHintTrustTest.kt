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
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * [#1101] 投稿に書かれたリレーヒントの扱い。
 *  - つなぐ先は公開の wss:// だけ（ws:// や手元のアドレスにはつながない）
 *  - つないだ先からは、頼んだ購読に合うイベントだけを取り込む（頼んでいないものを送りつけられても入れない）
 */
class RelayHintTrustTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("hint-trust-test-$seed".encodeToByteArray())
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
    private val attacker = Key("attacker")
    private val t = 1_700_000_000L

    private suspend fun repoOn(scope: CoroutineScope, read: LocalRelay, allowLocal: Boolean): Pair<EventRepository, NostrDb> {
        SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
        val db = createDatabase(DriverFactory(File.createTempFile("hint-trust", ".db").apply { deleteOnExit() }))
        val repo = EventRepository(
            db, scope, listOf(read.url), indexerRelays = emptyList(), hintFetchOpenMs = 1_500, allowLocalRelayHints = allowLocal,
        )
        repo.start()
        withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
        withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }
        return repo to db
    }

    @Test
    fun a_hinted_relay_can_only_deliver_what_was_asked() = runBlocking {
        val read = LocalRelay().apply { start() }
        val hint = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // ヒントのリレーは、頼まれた引用元のほかに、頼まれていないものを同じ購読 id で送りつけてくる。
            val quoted = event(friend, 1, "引用される投稿", t)
            val spam = event(attacker, 1, "頼んでいない投稿", t + 1)
            val wrap = event(attacker, 1059, "頼んでいない gift wrap", t + 2, listOf(listOf("p", me.pubkey)))
            hint.seed(quoted.toJsonObject())
            hint.unsolicited = listOf(spam.toJsonObject(), wrap.toJsonObject())

            val (repo, db) = repoOn(scope, read, allowLocal = true)
            val feed = repo.columnFeed(ReqFilter())
            val collecting = scope.launch { feed.collect { } }
            repo.ingestLocal(listOf(event(friend, 1, "引用", t + 3, listOf(listOf("q", quoted.id, hint.url)))))

            // 頼んだ引用元は届いて、カードになる。
            withTimeout(15_000) { feed.first { notes -> notes.any { it.quoted?.event?.id == quoted.id } } }
            delay(500)   // 送りつけられた分の取り込みが（されるなら）終わるのを待つ
            assertNotNull(db.nostrQueries.eventById(quoted.id).executeAsOneOrNull())
            // 頼んでいないものは取り込まない。
            assertNull(db.nostrQueries.eventById(spam.id).executeAsOneOrNull(), "頼んでいない投稿を取り込んだ")
            assertNull(db.nostrQueries.eventById(wrap.id).executeAsOneOrNull(), "頼んでいない gift wrap を取り込んだ")
            collecting.cancel()
        } finally {
            scope.cancel()
            read.stop()
            hint.stop()
        }
    }

    @Test
    fun a_plain_ws_or_local_hint_is_not_connected() = runBlocking {
        val read = LocalRelay().apply { start() }
        val lan = LocalRelay().apply { start() }   // ws://127.0.0.1:<port> = 見た人の手元の機器
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val quoted = event(friend, 1, "引用される投稿", t)
            lan.seed(quoted.toJsonObject())

            val (repo, _) = repoOn(scope, read, allowLocal = false)   // 通常の設定
            val feed = repo.columnFeed(ReqFilter())
            val collecting = scope.launch { feed.collect { } }
            repo.ingestLocal(listOf(event(friend, 1, "引用", t + 3, listOf(listOf("q", quoted.id, lan.url)))))
            withTimeout(10_000) { feed.first { it.isNotEmpty() } }
            delay(2_000)   // ヒントをまとめる窓（400ms）と接続にかかる時間より長く待つ

            // 投稿を表示しただけで、手元のアドレスへ接続を出さない。
            assertEquals(0, lan.connectionCount, "ws:// の手元のアドレスへ接続した")
            collecting.cancel()
        } finally {
            scope.cancel()
            read.stop()
            lan.stop()
        }
    }
}
