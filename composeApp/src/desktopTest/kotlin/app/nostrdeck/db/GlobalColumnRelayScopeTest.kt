package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.ContentLang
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
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1093] リレーを指定したグローバルカラムは、指定したリレーから届いた投稿だけを並べる。
 *  - ほかのカラム（読み込みリレーに張ったグローバル）が受け取った投稿を混ぜない
 *  - 手元にある投稿が、あとから指定リレーからも届いたら並べる
 *  - 「日本語」カラムは、かなを含む投稿だけ指定リレーで絞る。フォローの投稿はどのリレーから届いても出す
 *  - カラムのキャッシュの破棄は、そのカラムに並ぶ分だけ。届いたリレーの記録は、投稿を消したら残さない
 */
class GlobalColumnRelayScopeTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("relay-scope-test-$seed".encodeToByteArray())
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

    private fun count(db: File, sql: String): Long =
        DriverManager.getConnection("jdbc:sqlite:${db.absolutePath}").use { c ->
            c.createStatement().use { s -> s.executeQuery(sql).use { r -> r.next(); r.getLong(1) } }
        }

    private val me = Key("me")
    private val friend = Key("friend")
    private val stranger = Key("stranger")
    private val t = 1_700_000_000L

    @Test
    fun a_global_column_with_relays_shows_only_posts_received_from_those_relays() = runBlocking {
        val read = LocalRelay().apply { start() }    // 読み込みリレー（リレーを指定していないカラムの取得先）
        val picked = LocalRelay().apply { start() }  // カラムで指定するリレー
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val readOnly1 = event(stranger, 1, "read relay only 1", t + 1)
            val readOnly2 = event(stranger, 1, "読み込みリレーにだけある日本語の投稿", t + 2)
            val pickedOnly = event(stranger, 1, "picked relay only", t + 3)
            val onBoth = event(stranger, 1, "両方のリレーにある投稿", t + 4)
            val later = event(stranger, 1, "先に読み込みリレーから届き、あとで指定リレーからも届く投稿", t + 5)
            val friendOnRead = event(friend, 1, "hello from a friend (read relay only)", t + 6)
            listOf(readOnly1, readOnly2, onBoth, later, friendOnRead).forEach { read.seed(it.toJsonObject()) }
            listOf(pickedOnly, onBoth).forEach { picked.seed(it.toJsonObject()) }

            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val dbFile = File.createTempFile("relay-scope", ".db").apply { deleteOnExit() }
            val repo = EventRepository(createDatabase(DriverFactory(dbFile)), scope, listOf(read.url), indexerRelays = emptyList())
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }
            repo.ingestLocal(listOf(event(me, 3, "", t, listOf(listOf("p", friend.pubkey)))))
            withTimeout(5_000) { repo.followsFlow().first { it == listOf(friend.pubkey) } }

            // リレーを指定していないグローバルと、指定したグローバル（URL は末尾に / を付けて、表記の違いも通す）。
            val plain = ReqFilter()
            val scoped = ReqFilter(relays = listOf(picked.url + "/"))
            val japanese = scoped.copy(lang = ContentLang.JA, withFollows = true)
            val plainFeed = repo.columnFeed(plain)
            val scopedFeed = repo.columnFeed(scoped)
            val japaneseFeed = repo.columnFeed(japanese)
            val collecting = listOf(plainFeed, scopedFeed, japaneseFeed).map { feed -> scope.launch { feed.collect { } } }
            repo.subscribeColumn("plain", plain)
            repo.subscribeColumn("scoped", scoped)

            // 指定していないグローバルには、どのリレーから届いた投稿も並ぶ（今までどおり）。
            val all = listOf(friendOnRead, later, onBoth, pickedOnly, readOnly2, readOnly1).map { it.id }
            assertEquals(all, withTimeout(15_000) { plainFeed.first { it.size == all.size } }.map { it.event.id })

            // 指定したグローバルには、指定リレーから届いた投稿だけ。読み込みリレーにしか無い投稿は、手元にあっても並ばない。
            val fromPicked = listOf(onBoth, pickedOnly).map { it.id }
            assertEquals(fromPicked, withTimeout(15_000) { scopedFeed.first { it.size == fromPicked.size } }.map { it.event.id })
            delay(500)   // 取り込みが落ち着いたあとも増えない
            assertEquals(fromPicked, scopedFeed.value.map { it.event.id })

            // 「日本語」カラム: かなを含む投稿は指定リレーから届いたものだけ（readOnly2・later は並ばない）。
            // フォローの投稿は、読み込みリレーからしか届いていなくても・かなが無くても並ぶ。
            val japaneseIds = listOf(friendOnRead, onBoth).map { it.id }
            assertEquals(japaneseIds, withTimeout(10_000) { japaneseFeed.first { it.size == japaneseIds.size } }.map { it.event.id })

            // 手元にある投稿が、あとから指定リレーからも届く → 指定したグローバルにも並ぶ。
            picked.broadcast(later.toJsonObject())
            val withLater = listOf(later, onBoth, pickedOnly).map { it.id }
            assertEquals(withLater, withTimeout(10_000) { scopedFeed.first { it.size == withLater.size } }.map { it.event.id })
            assertEquals(listOf(friendOnRead, later, onBoth).map { it.id }, withTimeout(10_000) { japaneseFeed.first { it.size == 3 } }.map { it.event.id })

            // 読み込みリレーに新しく届いた投稿は、指定したグローバルには並ばない。
            val fresh = event(stranger, 1, "読み込みリレーに新しく届いた投稿", t + 7)
            read.broadcast(fresh.toJsonObject())
            withTimeout(10_000) { plainFeed.first { notes -> notes.any { it.event.id == fresh.id } } }
            delay(500)
            assertEquals(withLater, scopedFeed.value.map { it.event.id })

            // カラムのキャッシュの破棄（フィルターの編集時）は、そのカラムに並ぶ分だけ。ほかのカラムの投稿は残す。
            repo.unsubscribeColumn("scoped")
            repo.purgeFeedCache(scoped)
            assertEquals(emptyList(), withTimeout(10_000) { scopedFeed.first { it.isEmpty() } })
            val left = listOf(fresh, friendOnRead, readOnly2, readOnly1).map { it.id }
            assertEquals(left, withTimeout(10_000) { plainFeed.first { it.size == left.size } }.map { it.event.id })
            // 消した投稿の「届いたリレー」は残さない。残した投稿の分（読み込みリレー）はそのまま。
            assertEquals(0L, count(dbFile, "SELECT count(*) FROM event_relay WHERE event_id NOT IN (SELECT id FROM event)"))
            assertEquals(left.size.toLong(), count(dbFile, "SELECT count(*) FROM event_relay"))
            collecting.forEach { it.cancel() }
        } finally {
            scope.cancel()
            read.stop()
            picked.stop()
        }
    }

    @Test
    fun relay_records_of_released_posts_are_cleaned_on_start(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val dbFile = File.createTempFile("relay-scope-start", ".db").apply { deleteOnExit() }
            val db = createDatabase(DriverFactory(dbFile))
            // 前回の起動で受け取った投稿と、その「届いたリレー」。
            val note = event(stranger, 1, "前回の起動で受け取った投稿", t)
            db.nostrQueries.insertEvent(note.id, note.pubkey, 1, note.createdAt, note.content, "[]", note.sig)
            db.nostrQueries.insertEventRelay("wss://relay.example", note.id)
            assertEquals(1L, count(dbFile, "SELECT count(*) FROM event_relay"))
            // 手元に無い投稿・kind:1 以外には付かない。
            db.nostrQueries.insertEventRelay("wss://relay.example", "f".repeat(64))
            val reaction = event(stranger, 7, "+", t + 1)
            db.nostrQueries.insertEvent(reaction.id, reaction.pubkey, 7, reaction.createdAt, reaction.content, "[]", reaction.sig)
            db.nostrQueries.insertEventRelay("wss://relay.example", reaction.id)
            assertEquals(1L, count(dbFile, "SELECT count(*) FROM event_relay"))

            // 起動のたびにタイムラインを解放する（[M15]）。届いたリレーの記録も一緒に消える。
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            assertEquals(0L, count(dbFile, "SELECT count(*) FROM event WHERE kind = 1"))
            assertEquals(0L, count(dbFile, "SELECT count(*) FROM event_relay"))
        } finally {
            scope.cancel()
        }
    }
}
