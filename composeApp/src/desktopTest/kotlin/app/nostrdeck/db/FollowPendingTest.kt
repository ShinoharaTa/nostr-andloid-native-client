package app.nostrdeck.db

import app.nostrdeck.data.EventRepository
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.SignerProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [#1032] フォローのボタンの「処理中」。押してから反映されるまで数秒かかる（直前に自分の kind:3 を取り直すため）ので、
 * 処理中の相手を Repository が持ち、ボタンはその間押せなくする。処理中の相手への 2 回目は無視する。
 * ここではリレーにつながない（取り直しが届かず、フォローは成立しない）状態で、処理中の出入りだけを見る。
 */
class FollowPendingTest {
    private val me = SHA256().digest("follow-pending-me".encodeToByteArray())
    private val alice = "a".repeat(64)
    private val bob = "b".repeat(64)

    @Test
    fun the_target_is_pending_while_the_follow_is_in_flight_and_a_second_press_is_ignored(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me) }))
            val db = createDatabase(DriverFactory(File.createTempFile("follow-pending", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it != null } }
            assertTrue(repo.followPendingFlow().value.isEmpty())

            // 取り直しが届かないので、1 回の試みにつき 1 回「届かなかった」が出る
            val errors = async(start = CoroutineStart.UNDISPATCHED) { repo.ownListErrorFlow().take(2).toList() }

            repo.setFollowing(alice, follow = true)
            assertEquals(setOf(alice), repo.followPendingFlow().value, "押したらすぐ処理中")
            repo.setFollowing(alice, follow = true)   // 処理中の 2 回目は無視する
            repo.setFollowing(bob, follow = true)     // 別の人は受け付ける（順に処理する）
            assertEquals(setOf(alice, bob), repo.followPendingFlow().value)

            // 終わったら処理中から外れる（取り直しの上限 + 余裕）
            withTimeout(30_000) { repo.followPendingFlow().first { it.isEmpty() } }
            assertEquals(2, withTimeout(5_000) { errors.await() }.size)
            // alice の 2 回目ぶんは走っていない（3 回目の「届かなかった」は出ない）
            assertNull(withTimeoutOrNull(1_500) { repo.ownListErrorFlow().first() })
            // リレーに届いていないので、フォローは成立していない（手元のリストを勝手に書き換えない）
            assertTrue(repo.followsFlow().value.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
