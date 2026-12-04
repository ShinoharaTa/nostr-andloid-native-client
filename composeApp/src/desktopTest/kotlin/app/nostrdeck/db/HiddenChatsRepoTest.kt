package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.currentUnixTime
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.HiddenChat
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
import kotlinx.coroutines.withTimeoutOrNull
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [#1061] 選んだパブリックチャットの発言を、フォロー中のタイムラインに出さない（端末ごとの設定）。
 * ルームの発言はそのまま読める。隠したチャットが活発でも、ほかのチャットの発言が件数の枠から押し出されない。
 */
class HiddenChatsRepoTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("hidden-chats-test-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private fun event(k: Key, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, content)
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex()
        return NostrEvent(id, k.pubkey, kind, at, content, tags, sig)
    }

    private val me = Key("me")
    private val bob = Key("bob")
    private val owner = Key("owner")
    private val now = currentUnixTime()

    private fun say(channel: NostrEvent, text: String, at: Long) =
        event(bob, 42, text, at, listOf(listOf("e", channel.id, "", "root")))

    private fun newDb(name: String): NostrDb =
        createDatabase(DriverFactory(File.createTempFile(name, ".db").apply { deleteOnExit() }))

    private suspend fun open(scope: CoroutineScope, db: NostrDb): EventRepository {
        SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
        val repo = EventRepository(db, scope, emptyList(), offline = true)
        repo.start()
        withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
        return repo
    }

    /** フォロー中のタイムラインの本文が [expected]（新しい順）になるまで待つ。ならなければ、今の本文を添えて失敗。 */
    private suspend fun EventRepository.awaitFollowing(expected: List<String>, message: String? = null) {
        val feed = followingFeed()
        val reached = withTimeoutOrNull(10_000) { feed.first { notes -> notes.map { it.event.content } == expected } }
        if (reached == null) assertEquals(expected, feed.first().map { it.event.content }, message)
    }

    @Test
    fun a_hidden_chat_is_left_out_of_following_but_its_room_still_works(): Unit = runBlocking {
        val db = newDb("hidden-chats")
        val cats = event(owner, 40, """{"name":"ねこ部屋"}""", now - 5_000)
        val dogs = event(owner, 40, """{"name":"いぬ部屋"}""", now - 5_000 + 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(scope, db)
            repo.ingestLocal(listOf(
                event(me, 3, "", now - 4_000, listOf(listOf("p", bob.pubkey))),
                cats, dogs,
                event(bob, 1, "ふつうの投稿", now - 300),
                say(cats, "ねこの発言", now - 200),
                say(dogs, "いぬの発言", now - 100),
            ))
            repo.awaitFollowing(listOf("いぬの発言", "ねこの発言", "ふつうの投稿"))

            // ねこ部屋を隠す: フォロー中から消える。ほかのチャットと投稿はそのまま
            repo.setChatHiddenFromFollowing(cats.id, "ねこ部屋", hidden = true)
            repo.awaitFollowing(listOf("いぬの発言", "ふつうの投稿"))
            assertEquals(listOf(HiddenChat(cats.id, "ねこ部屋")), repo.hiddenChatsFlow().value)
            // 隠している間に届いた発言も出ない
            repo.ingestLocal(listOf(say(cats, "ねこの発言その2", now - 50), event(bob, 1, "新しい投稿", now - 40)))
            repo.awaitFollowing(listOf("新しい投稿", "いぬの発言", "ふつうの投稿"))

            // ルームの発言はそのまま読める
            val room = withTimeout(5_000) { repo.channelMessagesFeed(cats.id).first { it.size == 2 } }
            assertEquals(setOf("ねこの発言", "ねこの発言その2"), room.map { it.event.content }.toSet())

            // 保存されるまで待つ（保存は非同期）
            withTimeout(5_000) {
                while (db.nostrQueries.getSetting(EventRepository.HIDDEN_CHATS_KEY).executeAsOneOrNull()?.contains(cats.id) != true) delay(50)
            }
        } finally {
            scope.cancel()
        }

        // 起動し直しても隠したまま。「フォロー中に出す」で戻る
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(scope2, db)
            assertEquals(listOf(HiddenChat(cats.id, "ねこ部屋")), repo.hiddenChatsFlow().value)
            // 起動時にイベントの表を掃除することがあるので、取り込み直してから確かめる
            repo.ingestLocal(listOf(
                event(me, 3, "", now - 4_000, listOf(listOf("p", bob.pubkey))),
                say(cats, "ねこの発言", now - 200),
                say(dogs, "いぬの発言", now - 100),
            ))
            repo.awaitFollowing(listOf("いぬの発言"), "隠したチャットは出ない")
            repo.setChatHiddenFromFollowing(cats.id, null, hidden = false)
            repo.awaitFollowing(listOf("いぬの発言", "ねこの発言"))
            assertTrue(repo.hiddenChatsFlow().value.isEmpty())
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun a_busy_hidden_chat_does_not_push_other_chats_out_of_the_window(): Unit = runBlocking {
        val db = newDb("hidden-chats-busy")
        val cats = event(owner, 40, """{"name":"ねこ部屋"}""", now - 9_000)
        val dogs = event(owner, 40, """{"name":"いぬ部屋"}""", now - 9_000 + 1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(scope, db)
            repo.setChatHiddenFromFollowing(cats.id, "ねこ部屋", hidden = true)
            repo.ingestLocal(
                listOf(
                    event(me, 3, "", now - 8_000, listOf(listOf("p", bob.pubkey))),
                    cats, dogs,
                    say(dogs, "いぬの発言", now - 5_000),
                ) + (1..150).map { say(cats, "ねこ $it", now - 1_000 + it) },
            )
            // 発言の枠は 100 件。隠したチャットの 150 件のほうが新しくても、古いほうの発言が出る
            repo.awaitFollowing(listOf("いぬの発言"))
        } finally {
            scope.cancel()
        }
    }
}
