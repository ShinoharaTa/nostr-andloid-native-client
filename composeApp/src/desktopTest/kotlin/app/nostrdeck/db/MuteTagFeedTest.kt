package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.MuteMatcher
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
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1129] ミュートリスト（kind:10000）のハッシュタグ・スレッドが、カラムに並ぶ投稿に当たる。
 * 画面用の NoteUi は tags を持たないので、以前はハッシュタグのミュートが一度も当たらず、スレッドのミュートは返信に当たらなかった。
 */
class MuteTagFeedTest {

    private val meSecret = SHA256().digest("mute-tag-feed-me".encodeToByteArray())
    private val friendSecret = SHA256().digest("mute-tag-feed-friend".encodeToByteArray())
    private fun xOnly(secret: ByteArray) = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    private val me = xOnly(meSecret)
    private val t = 1_700_000_000L

    private fun signed(secret: ByteArray, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val pubkey = xOnly(secret)
        val id = Nip01.eventId(pubkey, at, kind, tags, content)
        return NostrEvent(id, pubkey, kind, at, content, tags, Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex())
    }

    @Test
    fun muted_hashtags_and_threads_apply_to_feed_notes(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(meSecret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("mute-tag-feed", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me } }

            val root = signed(friendSecret, 1, "ミュートするスレッドのルート", t)
            val reply = signed(friendSecret, 1, "そのスレッドへの返信", t + 1, listOf(listOf("e", root.id, "", "root")))
            val tagged = signed(friendSecret, 1, "#Spam のタグが付いた投稿", t + 2, listOf(listOf("t", "Spam")))
            val plain = signed(friendSecret, 1, "ふつうの投稿", t + 3)
            repo.ingestLocal(listOf(root, reply, tagged, plain))
            // ほかのクライアントで入れたミュート: ハッシュタグ #spam と、スレッド（ルートの id）
            repo.ingestLocal(listOf(signed(meSecret, 10000, "", t + 10, listOf(listOf("t", "spam"), listOf("e", root.id)))))

            val mute = withTimeout(5_000) { repo.muteFilterFlow().first { it != null && !it.isEmpty } }
            val matcher = MuteMatcher.from(mute)
            val notes = withTimeout(10_000) { repo.columnFeed(ReqFilter()).first { it.size == 4 } }
            // 残るのは、ふつうの投稿だけ（ルート・返信・タグ付きは隠れる）
            assertEquals(listOf(plain.id), notes.filterNot { matcher.muted(it) }.map { it.event.id })
        } finally {
            scope.cancel()
        }
    }
}
