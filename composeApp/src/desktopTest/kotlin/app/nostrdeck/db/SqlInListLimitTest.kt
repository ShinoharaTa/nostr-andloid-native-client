package app.nostrdeck.db

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.ReqFilter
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
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import java.util.Properties
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1122] `IN (?, …)` に渡す値が多くても読み出せる。
 *
 * Android 11 以下の SQLite は 1 つの文の変数が 999 個まで。Desktop の SQLite は上限が大きいので、
 * テストでは接続の上限を 999 に下げて、古い Android と同じ条件にする。
 */
class SqlInListLimitTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("sql-in-list-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private fun event(k: Key, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, content)
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex()
        return NostrEvent(id, k.pubkey, kind, at, content, tags, sig)
    }

    private val me = Key("me")
    private val early = Key("early")    // フォローの先頭（最初の塊）
    private val late = Key("late")      // フォローの末尾（2 つ目の塊）
    private val t = 1_700_000_000L

    /** 1000 人以上。署名する投稿は [early] と [late] だけなので、間は形だけの公開鍵で埋める。 */
    private val followList: List<String> =
        listOf(early.pubkey) + (1..1_100).map { i -> i.toString(16).padStart(64, '0') } + listOf(late.pubkey)

    /** 変数の上限を Android 11 以下と同じ 999 にした DB。 */
    private fun limitedDb(): NostrDb {
        val file = File.createTempFile("sql-in-list", ".db").apply { deleteOnExit() }
        val props = Properties().apply { setProperty("limit_variable_number", "999") }
        return NostrDb(JdbcSqliteDriver("jdbc:sqlite:${file.absolutePath}", props, NostrDb.Schema))
    }

    private fun withRepo(block: suspend (EventRepository) -> Unit) = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val repo = EventRepository(limitedDb(), scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            block(repo)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun the_test_database_really_rejects_more_than_999_variables() {
        val db = limitedDb()
        val many = (1..1_000).map { it.toString() }
        val failed = runCatching { db.nostrQueries.profilesByPubkeys(many).executeAsList() }.isFailure
        assertEquals(true, failed, "上限を下げた DB で 1000 個の変数が通ってしまう（テストの前提が崩れている）")
    }

    @Test
    fun following_feed_shows_posts_when_following_more_than_999_people() = withRepo { repo ->
        val a = event(early, 1, "最初の塊の人", t + 1)
        val b = event(late, 1, "2 つ目の塊の人", t + 2)
        val mine = event(me, 1, "自分の投稿", t + 3)
        repo.ingestLocal(listOf(a, b, mine))
        repo.ingestLocal(listOf(event(me, 3, "", t + 4, followList.map { listOf("p", it) })))
        withTimeout(5_000) { repo.followsFlow().first { it.size == followList.size } }

        val ids = withTimeout(10_000) { repo.followingFeed().first { it.size == 3 } }.map { it.event.id }
        assertEquals(listOf(mine.id, b.id, a.id), ids)
    }

    @Test
    fun japanese_column_with_follows_shows_posts_when_following_more_than_999_people() = withRepo { repo ->
        val kana = event(early, 1, "こんにちは", t + 1)
        val english = event(late, 1, "hello", t + 2)        // かなが無いが、フォローの投稿なので出る
        val stranger = event(Key("stranger"), 1, "おはよう", t + 3)
        repo.ingestLocal(listOf(kana, english, stranger))
        repo.ingestLocal(listOf(event(me, 3, "", t + 4, followList.map { listOf("p", it) })))
        withTimeout(5_000) { repo.followsFlow().first { it.size == followList.size } }

        val filter = app.nostrdeck.model.buildJapaneseColumn().filter
        val ids = withTimeout(10_000) { repo.columnFeed(filter).first { it.size == 3 } }.map { it.event.id }
        assertEquals(listOf(stranger.id, english.id, kana.id), ids)   // 本文で当たった行も 1 件だけ
    }

    @Test
    fun author_column_with_more_than_999_authors_shows_posts() = withRepo { repo ->
        val a = event(early, 1, "最初の塊", t + 1)
        val b = event(late, 1, "2 つ目の塊", t + 2)
        repo.ingestLocal(listOf(a, b))
        val filter = ReqFilter(authors = followList, kinds = listOf(1))
        val ids = withTimeout(10_000) { repo.columnFeed(filter).first { it.size == 2 } }.map { it.event.id }
        assertEquals(listOf(b.id, a.id), ids)
    }

    @Test
    fun bookmarks_with_more_than_999_ids_are_resolved_in_order() = withRepo { repo ->
        val a = event(early, 1, "ブックマーク 1", t + 1)
        val b = event(late, 1, "ブックマーク 2", t + 2)
        repo.ingestLocal(listOf(a, b))
        val ids = listOf(b.id) + (1..1_100).map { i -> "f" + i.toString(16).padStart(63, '0') } + listOf(a.id)
        val notes = withTimeout(10_000) { repo.notesByIdsFlow(ids).first { it.size == 2 } }
        assertEquals(listOf(b.id, a.id), notes.map { it.event.id })   // 渡した id の順
    }

    @Test
    fun reaction_tree_with_more_than_999_reactions_shows_the_second_level() = withRepo { repo ->
        val post = event(early, 1, "人気の投稿", t)
        val reactions = (1..1_000).map { i -> event(late, 7, "+", t + i, listOf(listOf("e", post.id), listOf("p", early.pubkey))) }
        // 最後のリアクションへのリアクション（2 段目）。対象の id が 2 つ目の塊に入る
        val nested = event(me, 7, "🎉", t + 2_000, listOf(listOf("e", reactions.last().id), listOf("p", late.pubkey)))
        repo.ingestLocal(listOf(post) + reactions + nested)

        val tree = withTimeout(20_000) { repo.noteReactionTreeFlow(post.id).first { nested.id in it.nodeIds } }
        assertEquals(1_000, tree.l1Ids.size)
        assertEquals(listOf(nested.id), tree.l2Ids)
    }
}
