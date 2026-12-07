package app.nostrdeck.ui

import app.nostrdeck.data.EventRepository
import app.nostrdeck.db.DriverFactory
import app.nostrdeck.db.createDatabase
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.UnsignedEvent
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.Signer
import app.nostrdeck.signer.SignerProvider
import kotlinx.coroutines.CancellationException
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
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [#1117] 署名を伴う発行は、署名に失敗すると例外で返る（外部の署名アプリで拒否・時間切れ、解錠前）。
 * 画面はそれを [signedOrFalse] で受ける（受けずに画面のスコープで launch するとアプリが落ちる）。
 */
class SignedActionTest {

    /** 公開鍵は返すが、署名は断る署名者（外部の署名アプリで「拒否」を押したとき）。 */
    private class RefusingSigner(private val inner: Signer) : Signer by inner {
        override suspend fun sign(unsigned: UnsignedEvent): NostrEvent = throw RuntimeException("署名がキャンセルされました")
    }

    @Test
    fun success_is_true_and_a_failure_is_false(): Unit = runBlocking {
        assertTrue(signedOrFalse { })
        assertFalse(signedOrFalse { throw RuntimeException("署名がキャンセルされました") })
        assertFalse(signedOrFalse { error("not logged in") })
    }

    @Test
    fun cancellation_is_not_swallowed(): Unit = runBlocking {
        assertFailsWith<CancellationException> { signedOrFalse { throw CancellationException("left the screen") } }
    }

    @Test
    fun a_refused_signature_throws_from_the_repository_and_is_caught_here(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val key = SHA256().digest("signed-action-me".encodeToByteArray())
            SignerProvider.use(RefusingSigner(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(key) })))
            val db = createDatabase(DriverFactory(File.createTempFile("signed-action", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it != null } }
            val channel = "c".repeat(64)

            // Repository の発行は、署名の失敗を例外で返す（画面が受けないと落ちる）
            assertFailsWith<RuntimeException> { repo.publishChannelMessage(channel, "hello") }
            // 画面はここで受けて、送れなかったことを知る（入力欄に文を戻し、トーストを出す）
            assertFalse(signedOrFalse { repo.publishChannelMessage(channel, "hello") })
            assertFalse(signedOrFalse { repo.publishReaction(NostrEvent("e".repeat(64), "a".repeat(64), 1, 1_700_000_000L, "x")) })
            // 何も保存されていない
            assertTrue(repo.channelMessagesFeed(channel).first().isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
