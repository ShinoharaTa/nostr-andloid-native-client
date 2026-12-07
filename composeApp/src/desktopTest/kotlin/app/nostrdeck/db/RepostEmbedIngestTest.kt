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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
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
 * [#1100] リポスト（kind:6 / 16）に埋め込まれた元イベントは、署名を確かめたものだけ取り込む。
 * 確かめないと、リポストを 1 件送るだけで、他人名義の投稿や「友人からの DM」に見える行を手元の DB に作れる。
 */
class RepostEmbedIngestTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("repost-embed-test-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private fun event(k: Key, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, content)
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex()
        return NostrEvent(id, k.pubkey, kind, at, content, tags, sig)
    }

    /** 署名していないイベント（id は中身から正しく計算し、署名は別の鍵のものを付ける＝作者になりすました形）。 */
    private fun forged(victim: Key, signer: Key, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(victim.pubkey, at, kind, tags, content)
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), signer.secret, null).toHex()
        return NostrEvent(id, victim.pubkey, kind, at, content, tags, sig)
    }

    private fun NostrEvent.json(): String = buildJsonObject {
        put("id", id); put("pubkey", pubkey); put("created_at", createdAt); put("kind", kind)
        put("tags", JsonArray(tags.map { t -> JsonArray(t.map { JsonPrimitive(it) }) }))
        put("content", content); put("sig", sig)
    }.toString()

    private fun repostOf(by: Key, embedded: NostrEvent, at: Long, kind: Int = 6, target: String = embedded.id) =
        event(by, kind, embedded.json(), at, listOf(listOf("e", target), listOf("p", embedded.pubkey)))

    private val me = Key("me")
    private val friend = Key("friend")
    private val attacker = Key("attacker")
    private val t = 1_700_000_000L

    @Test
    fun embedded_events_are_ingested_only_when_their_signature_is_valid(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("repost-embed", ".db").apply { deleteOnExit() }))
            val q = db.nostrQueries
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }

            // 1. 本物の埋め込み（友人が署名した投稿）は、今までどおり取り込む。
            val real = event(friend, 1, "友人の投稿", t + 1)
            repo.ingestLocal(listOf(repostOf(attacker, real, t + 2)))
            assertEquals("友人の投稿", q.eventById(real.id).executeAsOneOrNull()?.content)

            // 2. 友人になりすました投稿（署名は攻撃者）は取り込まない。
            val fakeNote = forged(friend, attacker, 1, "友人はこんなことを言っていない", t + 3)
            repo.ingestLocal(listOf(repostOf(attacker, fakeNote, t + 4)))
            assertNull(q.eventById(fakeNote.id).executeAsOneOrNull())

            // 3. 「友人から自分宛ての DM」に見える行（kind:14）は、署名が正しくても・偽でも取り込まない。
            val fakeDm = forged(friend, attacker, 14, "偽の DM", t + 5, listOf(listOf("p", me.pubkey)))
            repo.ingestLocal(listOf(repostOf(attacker, fakeDm, t + 6, kind = 16), repostOf(attacker, fakeDm, t + 7, kind = 6)))
            val signedDm = event(attacker, 14, "攻撃者が自分で署名した kind:14", t + 8, listOf(listOf("p", me.pubkey)))
            repo.ingestLocal(listOf(repostOf(attacker, signedDm, t + 9, kind = 16)))
            assertNull(q.eventById(fakeDm.id).executeAsOneOrNull())
            assertNull(q.eventById(signedDm.id).executeAsOneOrNull())
            assertEquals(0, q.dmAllForMe(me.pubkey).executeAsList().size)

            // 4. e タグと違うイベントを埋め込んだリポストからは取り込まない（本物の署名でも）。
            val other = event(friend, 1, "別の投稿", t + 10)
            repo.ingestLocal(listOf(repostOf(attacker, other, t + 11, target = real.id)))
            assertNull(q.eventById(other.id).executeAsOneOrNull())

            // 5. 自分が消した投稿は、誰かのリポストに埋め込まれていても戻らない。
            val deleted = event(me, 1, "消した投稿", t + 12)
            q.markEventDeleted(deleted.id, t + 13)
            repo.ingestLocal(listOf(repostOf(friend, deleted, t + 14)))
            assertNull(q.eventById(deleted.id).executeAsOneOrNull())

            // 6. 先に偽の埋め込みが届いても、あとから届く本物の投稿は入る（偽物が id を先に埋めない）。
            val later = event(friend, 1, "あとから届く本物", t + 15)
            val tampered = later.copy(content = "中身を書き換えた偽物")
            repo.ingestLocal(listOf(repostOf(attacker, tampered, t + 16)))
            assertNull(q.eventById(later.id).executeAsOneOrNull())
            repo.ingestLocal(listOf(later))
            assertEquals("あとから届く本物", assertNotNull(q.eventById(later.id).executeAsOneOrNull()).content)
        } finally {
            scope.cancel()
        }
    }
}
