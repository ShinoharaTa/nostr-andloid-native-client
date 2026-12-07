package app.nostrdeck.ui

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.db.DriverFactory
import app.nostrdeck.db.createDatabase
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.ReqFilter
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.SignerProvider
import fr.acinq.secp256k1.Secp256k1
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import java.sql.DriverManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [#1139] ♡ の連打よけ（[DefaultReactionGate]）。操作を始めてから、結果が行の表示（mineReacted）に届くまでは、
 * 次の ♡ を受け付けない。
 */
class DefaultReactionGateTest {

    @Test
    fun a_second_tap_while_the_first_is_in_flight_is_ignored(): Unit = runBlocking {
        val gate = DefaultReactionGate(reflectTimeoutMs = 10_000)
        val signing = CompletableDeferred<Unit>()   // 署名が遅い（リモートの署名など）
        var sent = 0
        val first = launch(start = CoroutineStart.UNDISPATCHED) { gate.run(mineReacted = false, expect = true) { sent++; signing.await() } }
        assertTrue(gate.busy(mineReacted = false), "送信中は処理中")
        gate.run(mineReacted = false, expect = true) { sent++ }   // 2 回目。すぐ戻る
        assertEquals(1, sent, "kind:7 を 2 つ出している")
        signing.complete(Unit)
        first.cancel()
    }

    @Test
    fun it_stays_busy_until_the_row_shows_the_result(): Unit = runBlocking {
        val gate = DefaultReactionGate(reflectTimeoutMs = 10_000)
        var ops = 0
        val first = launch(start = CoroutineStart.UNDISPATCHED) { gate.run(mineReacted = false, expect = true) { ops++ } }
        // 発行は済んだが、行の表示はまだ「付いていない」。ここでもう一度押すと、以前は確認なしで取り消しが出た
        assertTrue(gate.busy(mineReacted = false))
        gate.run(mineReacted = false, expect = true) { ops++ }
        assertEquals(1, ops)
        // 行の表示が「付いている」になったら、処理中ではない（取り消しの確認へ進める）
        assertFalse(gate.busy(mineReacted = true))
        first.cancel()
    }

    @Test
    fun a_failure_clears_busy_at_once(): Unit = runBlocking {
        val gate = DefaultReactionGate(reflectTimeoutMs = 10_000)
        assertFailsWith<IllegalStateException> { gate.run(mineReacted = false, expect = true) { error("署名がキャンセルされました") } }
        assertFalse(gate.busy(mineReacted = false), "失敗したのに押せないまま")
        var ops = 0
        val retry = launch(start = CoroutineStart.UNDISPATCHED) { gate.run(mineReacted = false, expect = true) { ops++ } }
        assertEquals(1, ops, "やり直せない")
        retry.cancel()
    }

    @Test
    fun it_gives_up_waiting_after_the_timeout(): Unit = runBlocking {
        // 結果が表示に届かない一覧でも、押せないままにしない
        val gate = DefaultReactionGate(reflectTimeoutMs = 50)
        gate.run(mineReacted = false, expect = true) { }
        assertFalse(gate.busy(mineReacted = false))
    }

    @Test
    fun an_old_timeout_does_not_clear_a_newer_operation(): Unit = runBlocking {
        val gate = DefaultReactionGate(reflectTimeoutMs = 200)
        val react = launch(start = CoroutineStart.UNDISPATCHED) { gate.run(mineReacted = false, expect = true) { } }
        // 表示に届いた（付いている）ので、取り消しを始める
        assertFalse(gate.busy(mineReacted = true))
        val hold = CompletableDeferred<Unit>()
        val unreact = launch(start = CoroutineStart.UNDISPATCHED) { gate.run(mineReacted = true, expect = false) { hold.await() } }
        react.join()   // 1 回目の待ちが時間切れになっても…
        assertTrue(gate.busy(mineReacted = true), "進行中の取り消しの処理中まで解いている")
        hold.complete(Unit)
        unreact.cancel()
    }

    // ---- Repository と合わせて: 連打しても、付けたリアクションが取り消されない ----

    private val meSecret = SHA256().digest("reaction-gate-me".encodeToByteArray())
    private val aliceSecret = SHA256().digest("reaction-gate-alice".encodeToByteArray())
    private fun xOnly(secret: ByteArray) = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()

    /** 一覧が落ち着いたあと: 行の表示（mineReacted）と、手元にある自分の kind:7 の数。 */
    private data class Shown(val mineReacted: Boolean, val count: Int)

    private fun myReactionCount(dbFile: File): Int =
        DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}").use { c ->
            c.prepareStatement("SELECT COUNT(*) FROM event WHERE kind = 7 AND pubkey = ?").use { s ->
                s.setString(1, xOnly(meSecret))
                s.executeQuery().use { r -> r.next(); r.getInt(1) }
            }
        }

    private fun withRepo(block: suspend (EventRepository, NostrEvent, File, suspend () -> Shown) -> Unit): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
            val dbFile = File.createTempFile("reaction-gate", ".db").apply { deleteOnExit() }
            val db = createDatabase(DriverFactory(dbFile))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it != null } }
            val alice = xOnly(aliceSecret)
            val id = Nip01.eventId(alice, 1_700_000_000L, 1, emptyList(), "hello")
            val note = NostrEvent(id, alice, 1, 1_700_000_000L, "hello", emptyList(), Secp256k1.signSchnorr(id.hexToBytes(), aliceSecret, null).toHex())
            repo.ingestLocal(listOf(note))
            val feed = repo.columnFeed(ReqFilter(kinds = listOf(1), authors = listOf(alice)))
            withTimeout(5_000) { feed.first { it.size == 1 } }
            val settled: suspend () -> Shown = {
                delay(1_500)
                Shown(feed.first().single().mineReacted, myReactionCount(dbFile))
            }
            block(repo, note, dbFile, settled)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun without_the_gate_a_second_tap_silently_removes_the_reaction(): Unit = withRepo { repo, note, _, settled ->
        // 直す前の動き（行は 2 回とも「付いていない」表示のまま押されている）: 2 回目は手元の kind:7 を見つけて取り消す
        repo.reactWithDefault(note)
        repo.reactWithDefault(note)
        assertEquals(Shown(mineReacted = false, count = 0), settled(), "前提が変わった: 2 回目が取り消しにならなくなった")
    }

    @Test
    fun with_the_gate_a_second_tap_keeps_the_reaction(): Unit = withRepo { repo, note, dbFile, settled ->
        val gate = DefaultReactionGate(reflectTimeoutMs = 10_000)
        coroutineScope {
            val first = launch(start = CoroutineStart.UNDISPATCHED) { gate.run(mineReacted = false, expect = true) { repo.reactWithDefault(note) } }
            // 1 回目の kind:7 が手元に入った。行の表示は、まだ「付いていない」のまま
            withTimeout(5_000) { while (myReactionCount(dbFile) != 1) delay(20) }
            // そこで 2 回目（ゲートが無いと、手元の kind:7 を見つけて取り消す）
            gate.run(mineReacted = false, expect = true) { repo.reactWithDefault(note) }
            // 取り消されず、2 つにもなっていない
            assertEquals(Shown(mineReacted = true, count = 1), settled())
            first.cancel()
        }
    }
}
