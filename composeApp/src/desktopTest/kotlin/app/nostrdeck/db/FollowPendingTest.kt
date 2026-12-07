package app.nostrdeck.db

import app.nostrdeck.data.EventRepository
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.SignerProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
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

    private companion object {
        /**
         * [#1090] テストでの取り直しの打ち切り（本番は [app.nostrdeck.data.OwnRefetch.TIMEOUT_MS] = 5 秒）。
         * 「押した直後は 2 人とも処理中」を見るので、続けて押すあいだに 1 人目が終わらない程度には長くしておく。
         */
        const val REFETCH_TIMEOUT_MS = 500L
    }

    @Test
    fun the_target_is_pending_while_the_follow_is_in_flight_and_a_second_press_is_ignored(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me) }))
            val db = createDatabase(DriverFactory(File.createTempFile("follow-pending", ".db").apply { deleteOnExit() }))
            // [#1090] 取り直しは誰も返事をしないまま打ち切りまで待つ。本番の 5 秒を 2 人ぶん待たないよう短くする。
            val repo = EventRepository(db, scope, emptyList(), offline = true, ownRefetchTimeoutMs = REFETCH_TIMEOUT_MS)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it != null } }
            assertTrue(repo.followPendingFlow().value.isEmpty())

            // 取り直しが届かないので、1 回の試みにつき 1 回「届かなかった」が出る。最初から終わりまで通して数える
            val errors = MutableStateFlow(0)
            scope.launch(start = CoroutineStart.UNDISPATCHED) { repo.ownListErrorFlow().collect { errors.update { it + 1 } } }

            repo.setFollowing(alice, follow = true)
            assertEquals(setOf(alice), repo.followPendingFlow().value, "押したらすぐ処理中")
            repo.setFollowing(alice, follow = true)   // 処理中の 2 回目は無視する
            repo.setFollowing(bob, follow = true)     // 別の人は受け付ける（順に処理する）
            assertEquals(setOf(alice, bob), repo.followPendingFlow().value)

            // 終わったら処理中から外れる（取り直しの上限 + 余裕）
            withTimeout(30_000) { repo.followPendingFlow().first { it.isEmpty() } }
            withTimeout(5_000) { errors.first { it >= 2 } }
            // alice の 2 回目ぶんは走っていない（3 回目の「届かなかった」は出ない）。
            // 走っていれば、その「届かなかった」は遅くとも処理中が空になってから打ち切り 1 回ぶんのうちに出る
            delay(REFETCH_TIMEOUT_MS + 1_000)
            assertEquals(2, errors.value)
            // リレーに届いていないので、フォローは成立していない（手元のリストを勝手に書き換えない）
            assertTrue(repo.followsFlow().value.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
