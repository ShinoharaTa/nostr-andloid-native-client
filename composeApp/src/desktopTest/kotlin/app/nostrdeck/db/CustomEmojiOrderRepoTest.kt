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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1049] ピッカーに出す自分のカスタム絵文字は、絵文字リスト（kind:10030）の順。並べ替えない。
 * セット（kind:30030）は参照しているものの新しい版だけを取り込み、a タグの位置に入れる。
 */
class CustomEmojiOrderRepoTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("emoji-order-test-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private fun event(k: Key, kind: Int, at: Long, tags: List<List<String>>): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, "")
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex()
        return NostrEvent(id, k.pubkey, kind, at, "", tags, sig)
    }

    private val me = Key("me")
    private val other = Key("other")
    private val t = 1_700_000_000L

    private fun emoji(code: String, url: String = "https://example.com/$code.png") = listOf("emoji", code, url)
    private fun list(at: Long, vararg tags: List<String>) = event(me, 10030, at, tags.toList())
    private fun set(k: Key, d: String, at: Long, vararg emojis: List<String>) = event(k, 30030, at, listOf(listOf("d", d)) + emojis)
    private fun ref(k: Key, d: String) = listOf("a", "30030:${k.pubkey}:$d")

    private fun newDb(name: String): NostrDb =
        createDatabase(DriverFactory(File.createTempFile(name, ".db").apply { deleteOnExit() }))

    private suspend fun open(scope: CoroutineScope, db: NostrDb): EventRepository {
        SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
        val repo = EventRepository(db, scope, emptyList(), offline = true)
        repo.start()
        withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
        return repo
    }

    private suspend fun EventRepository.codes(): List<String> = customEmojisFlow().first().map { it.shortcode }

    /** 並べ直しは取り込みの後に別のスレッドで走るので、その順になるまで待つ（ならなければ、今の順を添えて失敗）。 */
    private suspend fun EventRepository.awaitCodes(expected: List<String>, message: String? = null) {
        val reached = withTimeoutOrNull(5_000) { customEmojisFlow().first { list -> list.map { it.shortcode } == expected } }
        if (reached == null) assertEquals(expected, codes(), message)
    }

    @Test
    fun custom_emojis_follow_the_list_order_and_sets_expand_in_place(): Unit = runBlocking {
        val db = newDb("emoji-order")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(scope, db)
            // リスト: zebra, [自分のセット cats], apple, [他人のセット birds]
            repo.ingestLocal(listOf(list(t, emoji("zebra"), ref(me, "cats"), emoji("apple"), ref(other, "birds"))))
            repo.awaitCodes(listOf("zebra", "apple"), "ABC 順にしない。セットはまだ届いていない")

            repo.ingestLocal(listOf(set(other, "birds", t, emoji("tori"), emoji("hato"))))
            repo.awaitCodes(listOf("zebra", "apple", "tori", "hato"))

            // セットの中身は a タグの位置に、セットの中の順で。リストにある zebra はリストの画像のまま
            repo.ingestLocal(listOf(set(me, "cats", t, emoji("neko"), emoji("zebra", "https://example.com/other-zebra.png"), emoji("mike"))))
            repo.awaitCodes(listOf("zebra", "neko", "mike", "apple", "tori", "hato"))
            assertEquals("https://example.com/zebra.png", repo.customEmojisFlow().first().first().url)

            // 参照していないセット（dogs）・古い版（old）は取り込まない。
            // 新しい版では、セットから消えた絵文字（neko）が一覧からも消える
            repo.ingestLocal(listOf(
                set(other, "dogs", t, emoji("inu")),
                set(me, "cats", t - 10, emoji("old")),
                set(me, "cats", t + 10, emoji("mike"), emoji("kuro")),
                set(me, "cats", t + 5, emoji("older")),
            ))
            repo.awaitCodes(listOf("zebra", "mike", "kuro", "apple", "tori", "hato"))

            // リストの新しい版: 並べ替えた・birds の参照と apple を外した。参照を外したセットは、その後に届いても取り込まない
            repo.ingestLocal(listOf(
                list(t + 20, ref(me, "cats"), emoji("zebra")),
                set(other, "birds", t + 30, emoji("tori"), emoji("suzume")),
            ))
            repo.awaitCodes(listOf("mike", "kuro", "zebra"))
            // リストの古い版は取り込まない（次の変更と一緒に確かめる）
            repo.ingestLocal(listOf(list(t + 15, emoji("stale")), set(me, "cats", t + 40, emoji("mike"), emoji("kuro"), emoji("shiro"))))
            repo.awaitCodes(listOf("mike", "kuro", "shiro", "zebra"))

            // セットの控えが KV に入るまで待つ（保存は非同期）
            withTimeout(5_000) {
                while (db.nostrQueries.getSetting(EventRepository.EMOJI_SETS_KEY).executeAsOneOrNull()?.contains("shiro") != true) delay(50)
            }
        } finally {
            scope.cancel()
        }

        // 起動し直しても同じ順。セットの中身も控えてあるので、リストだけ新しくなっても並べ直せる
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(scope2, db)
            assertEquals(listOf("mike", "kuro", "shiro", "zebra"), repo.codes(), "起動した時点で同じ順")
            repo.ingestLocal(listOf(list(t + 50, emoji("zebra"), emoji("first"), ref(me, "cats"))))
            repo.awaitCodes(listOf("zebra", "first", "mike", "kuro", "shiro"))
        } finally {
            scope2.cancel()
        }
    }

    @Test
    fun emojis_already_in_the_table_stay_until_every_referenced_set_has_arrived(): Unit = runBlocking {
        val db = newDb("emoji-order-legacy")
        // 列を足す前から入っていた絵文字（position は 0 のまま。どのセットのものかは分からない）
        db.nostrQueries.upsertCustomEmoji("old_b", "https://example.com/old_b.png", 1, 0)
        db.nostrQueries.upsertCustomEmoji("old_a", "https://example.com/old_a.png", 1, 0)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(scope, db)
            assertEquals(listOf("old_a", "old_b"), repo.codes(), "届くまでは今までどおり")

            // リストは届いたが、参照しているセットがまだ: リストの絵文字を先に、残りは消さずに後ろへ
            repo.ingestLocal(listOf(list(t, emoji("mine"), ref(me, "cats"))))
            repo.awaitCodes(listOf("mine", "old_a", "old_b"))

            // セットが届いたら、リストとセットにあるものだけになる（old_a はどこにも無いので消える）
            repo.ingestLocal(listOf(set(me, "cats", t, emoji("old_b"), emoji("neko"))))
            repo.awaitCodes(listOf("mine", "old_b", "neko"))
        } finally {
            scope.cancel()
        }
    }
}
