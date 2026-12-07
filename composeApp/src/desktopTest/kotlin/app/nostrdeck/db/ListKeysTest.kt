package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.ReqFilter
import app.nostrdeck.ui.noteRowKey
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
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1117] 一覧（LazyColumn）の key が重複しないこと。重複すると `Key ... was already used` で落ちる。
 *  - リストのカラム（kind 1/6/16）: 元投稿と、そのリポストの行は同じ event.id を持つ
 *  - 他人の「フォロー中」一覧: kind:3 に同じ p が 2 回ある人
 */
class ListKeysTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest(seed.encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()

        fun event(kind: Int, at: Long, content: String, tags: List<List<String>> = emptyList()): NostrEvent {
            val id = Nip01.eventId(pubkey, at, kind, tags, content)
            val sig = Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex()
            return NostrEvent(id, pubkey, kind, at, content, tags, sig)
        }
    }

    private val alice = Key("list-keys-alice")
    private val bob = Key("list-keys-bob")

    private fun repo(scope: CoroutineScope): EventRepository {
        val dbFile = File.createTempFile("list-keys", ".db").apply { deleteOnExit() }
        return EventRepository(createDatabase(DriverFactory(dbFile)), scope, emptyList(), offline = true).also { it.start() }
    }

    @Test
    fun a_note_and_its_reposts_in_one_column_have_distinct_row_keys(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = repo(scope)
            val t = 1_700_000_000L
            val note = alice.event(1, t, "hello")
            val tags = listOf(listOf("e", note.id), listOf("p", alice.pubkey))
            repo.ingestLocal(
                listOf(
                    note,
                    alice.event(6, t + 10, "", tags),   // セルフリポスト
                    bob.event(6, t + 20, "", tags),     // 別の人のリポスト
                ),
            )
            val feed = repo.columnFeed(ReqFilter(kinds = listOf(1, 6, 16), authors = listOf(alice.pubkey, bob.pubkey)))
            val rows = withTimeout(5_000) { feed.first { it.size == 3 } }
            // 3 行とも同じ event.id（リポストの行は元投稿のコピー）。event.id を key にしていたので落ちていた
            assertEquals(setOf(note.id), rows.map { it.event.id }.toSet())
            val keys = rows.map(::noteRowKey)
            assertEquals(3, keys.toSet().size, "key が重複している: $keys")
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun a_contact_list_with_a_repeated_p_tag_lists_each_follow_once(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = repo(scope)
            val a = "a".repeat(64)
            val b = "b".repeat(64)
            val follows = repo.followsOf(alice.pubkey)   // 先に頼む（頼んだ相手の kind:3 だけ全リストを持つ）
            repo.ingestLocal(
                listOf(alice.event(3, 1_700_000_000L, "", listOf(listOf("p", a), listOf("p", b), listOf("p", a)))),
            )
            val list = withTimeout(5_000) { follows.first { it.isNotEmpty() } }
            assertEquals(listOf(a, b), list)
        } finally {
            scope.cancel()
        }
    }
}
