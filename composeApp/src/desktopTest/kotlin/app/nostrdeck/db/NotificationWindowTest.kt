package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.currentUnixTime
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.MuteMatcher
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.NotificationFilter
import app.nostrdeck.model.NotificationUi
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
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [#1131] 通知の 200 件の窓。
 *  - 「フォロー中のみ」とミュートは、新しい 200 件を取ってから絞るのではなく、絞ってから 200 件を取る
 *    （フォロー外・ミュート済みの相手からの通知が窓を占めても、フォロー中の人の通知が消えない）
 *  - 取り込みで、今より大きく先の created_at のイベントを捨てる（未来の時刻のものが窓の先頭に居座らない）
 */
class NotificationWindowTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("notif-window-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private val me = Key("me")
    private val friend = Key("friend")
    private val stranger = Key("stranger")
    private val noisy = Key("noisy")
    private val target = "f".repeat(64)

    private fun signed(k: Key, kind: Int, at: Long, tags: List<List<String>>, content: String = ""): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, content)
        return NostrEvent(id, k.pubkey, kind, at, content, tags, Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex())
    }

    /** [k] から自分へのリアクション（通知の 1 行）。 */
    private fun reaction(k: Key, at: Long) = signed(k, 7, at, listOf(listOf("e", target), listOf("p", me.pubkey)), "+")

    private fun withRepo(block: suspend (EventRepository) -> Unit): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("notif-window", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            block(repo)
        } finally {
            scope.cancel()
        }
    }

    /** 画面と同じ絞り込み（画面側の「フォロー中のみ」とミュートの判定）を通したあとの通知。 */
    private fun shown(repo: EventRepository, items: List<NotificationUi>, followingOnly: Boolean, hideMuted: Boolean): List<NotificationUi> {
        val mute = MuteMatcher.from(repo.muteFilterFlow().value)
        val unmuted = if (hideMuted) items.filterNot { mute.muted(it) } else items
        return if (followingOnly) NotificationFilter.followingOnly(unmuted, repo.followsFlow().value.toSet()) else unmuted
    }

    @Test
    fun following_only_is_applied_before_the_200_window(): Unit = withRepo { repo ->
        val t = currentUnixTime() - 100_000
        repo.ingestLocal(listOf(signed(me, 3, t, listOf(listOf("p", friend.pubkey)))))
        withTimeout(5_000) { repo.followsFlow().first { it == listOf(friend.pubkey) } }
        // フォロー中の人からの 3 件（古い）と、フォロー外の人からの 250 件（新しい）
        repo.ingestLocal((0 until 3).map { reaction(friend, t + it) })
        repo.ingestLocal((0 until 250).map { reaction(stranger, t + 1_000 + it) })

        val feed = repo.notificationsFeed(followingOnly = true, hideMuted = false)
        val items = withTimeout(10_000) {
            feed.first { list -> shown(repo, list, followingOnly = true, hideMuted = false).size == 3 }
        }
        assertEquals(List(3) { friend.pubkey }, shown(repo, items, followingOnly = true, hideMuted = false).map { it.actor.pubkey })
        // 絞らない一覧は今までどおり新しい 200 件
        assertEquals(200, withTimeout(10_000) { repo.notificationsFeed().first { it.size == 200 } }.size)
    }

    @Test
    fun muted_people_do_not_take_the_200_window(): Unit = withRepo { repo ->
        val t = currentUnixTime() - 100_000
        // noisy をミュートする（公開のミュートリスト）
        repo.ingestLocal(listOf(signed(me, 10000, t, listOf(listOf("p", noisy.pubkey)))))
        withTimeout(5_000) { repo.mutedUsersFlow().first { noisy.pubkey in it } }
        repo.ingestLocal((0 until 3).map { reaction(friend, t + it) })
        repo.ingestLocal((0 until 250).map { reaction(noisy, t + 1_000 + it) })

        val feed = repo.notificationsFeed(followingOnly = false, hideMuted = true)
        val items = withTimeout(10_000) {
            feed.first { list -> shown(repo, list, followingOnly = false, hideMuted = true).size == 3 }
        }
        assertEquals(List(3) { friend.pubkey }, shown(repo, items, followingOnly = false, hideMuted = true).map { it.actor.pubkey })
    }

    @Test
    fun events_far_in_the_future_do_not_sit_at_the_top_of_the_window(): Unit = withRepo { repo ->
        val now = currentUnixTime()
        val future = reaction(stranger, now + 86_400)   // 1 日先
        val soon = reaction(friend, now + 60)            // 端末の時計のずれの範囲（1 分先）は出す
        val past = reaction(friend, now - 60)
        repo.ingestLocal(listOf(future, soon, past))

        val items = withTimeout(10_000) { repo.notificationsFeed().first { it.size >= 2 } }
        assertEquals(setOf(soon.id, past.id), items.map { it.id }.toSet())
        // 取り込み自体は捨てない（端末の時計が遅れているだけのとき、ほかの人の新しい投稿を失わないように）。窓に入れないだけ
        assertNotNull(repo.eventByIdNow(future.id))
        assertNotNull(repo.eventByIdNow(soon.id))
        assertTrue(repo.notificationsFeed().value.none { it.id == future.id })
    }
}
