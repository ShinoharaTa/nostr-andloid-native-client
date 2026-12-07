package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.data.EventRepository.NicknameResult
import app.nostrdeck.model.Nicknames
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.ReqFilter
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.SignerProvider
import app.nostrdeck.wallet.LocalRelay
import fr.acinq.secp256k1.Secp256k1
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * [#1040] ニックネーム: 相手に付ける、自分だけに見える呼び名。自分宛てに NIP-44 で暗号化して kind:30078 に保存し、
 * 同じアカウントの別の端末に同期する。名前を出すところは、ニックネームを名前にして元の名前を控える。
 */
class NicknameTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("nickname-test-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private fun event(k: Key, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, content)
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex()
        return NostrEvent(id, k.pubkey, kind, at, content, tags, sig)
    }

    private val me = Key("me")
    private val friend = Key("friend")
    private val t = 1_700_000_000L

    private fun newDbFile(name: String): File = File.createTempFile(name, ".db").apply { deleteOnExit() }

    @Test
    fun cleaning_reading_and_editing_the_list() {
        // 入力の整え方: 空白をまとめ、前後を落とし、長さを切る。空なら付けない
        assertEquals("やまだ さん", Nicknames.clean("  やまだ\n さん  "))
        assertNull(Nicknames.clean("   "))
        assertNull(Nicknames.clean(null))
        assertEquals(Nicknames.MAX_LENGTH, Nicknames.clean("あ".repeat(100))!!.length)

        val a = "a".repeat(64)
        val b = "b".repeat(64)
        // NIP-02 の p タグと同じ並び。形の違うタグ・公開鍵でないものは読み飛ばす
        val tags = listOf(
            listOf("p", a, "", "えー"),
            listOf("x", "知らないタグ"),
            listOf("p", b, "wss://relay.example", "びー"),
            listOf("p", "not-a-key", "", "だれか"),
            listOf("p", a),
        )
        assertEquals(mapOf(a to "えー", b to "びー"), Nicknames.fromTags(tags))

        // 付け替え: その人の p タグだけを差し替え、ほかのタグ（知らないタグ）は残す
        val renamed = Nicknames.edit(tags, a, "あたらしい")!!
        assertEquals(mapOf(b to "びー", a to "あたらしい"), Nicknames.fromTags(renamed))
        assertTrue(listOf("x", "知らないタグ") in renamed)
        assertTrue(listOf("p", b, "wss://relay.example", "びー") in renamed)
        // 消す: その人の分が無くなる
        val removed = Nicknames.edit(tags, a, null)!!
        assertEquals(mapOf(b to "びー"), Nicknames.fromTags(removed))
        assertTrue(listOf("x", "知らないタグ") in removed)
        // 変わらなければ null（発行しない）
        assertNull(Nicknames.edit(tags, a, "えー"))
        assertNull(Nicknames.edit(tags, "c".repeat(64), "  "))
    }

    @Test
    fun a_nickname_is_saved_encrypted_shown_everywhere_and_synced_to_another_device(): Unit = runBlocking {
        val relay = LocalRelay().also { it.start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val signer = LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) })
            SignerProvider.use(signer)
            val dbFile = newDbFile("nickname-a")
            val a = EventRepository(createDatabase(DriverFactory(dbFile)), scope, listOf(relay.url), indexerRelays = emptyList())
            a.start()
            withTimeout(5_000) { a.loggedInPubkey().first { it == me.pubkey } }
            a.ingestLocal(listOf(
                event(friend, 0, """{"name":"kojira","nip05":"kojira@example.com"}""", t),
                event(friend, 1, "こんにちは", t + 1),
            ))
            val feed = a.columnFeed(ReqFilter())
            withTimeout(10_000) { feed.first { it.singleOrNull()?.author?.name == "kojira" } }

            // リレーにつながってから操作する（起動直後は配信先がまだ無い）
            withTimeout(10_000) {
                a.relayConnFlow().first { conns -> conns.any { it.state == app.nostrdeck.nostr.RelayConnState.CONNECTED } }
            }

            // --- 付ける ---
            assertEquals(NicknameResult.SAVED, a.setNickname(friend.pubkey, "  こじら\nさん "))
            assertEquals(mapOf(friend.pubkey to "こじら さん"), a.nicknamesFlow().value)

            // リレーに出たのは kind:30078 / d=app.nostrdeck:nicknames。中身は暗号文で、名前も相手の公開鍵も読めない
            // （発行は送信キュー経由なので、リレーに届くまで待つ）
            val stored = kotlinx.coroutines.withTimeoutOrNull(10_000) {
                var found = relay.stored().filter { it["kind"]!!.jsonPrimitive.content == "30078" }
                while (found.isEmpty()) {
                    kotlinx.coroutines.delay(100)
                    found = relay.stored().filter { it["kind"]!!.jsonPrimitive.content == "30078" }
                }
                found.single()
            } ?: error("リレーに kind:30078 が届かない。届いたもの: " + relay.stored().map { it["kind"].toString() + "/" + it["pubkey"].toString().take(10) })
            assertEquals(
                listOf(listOf("d", "app.nostrdeck:nicknames")),
                stored["tags"]!!.jsonArray.map { tag -> tag.jsonArray.map { it.jsonPrimitive.content } },
            )
            val content = stored["content"]!!.jsonPrimitive.content
            assertFalse("こじら" in content)
            assertFalse(friend.pubkey in content)
            assertFalse(friend.pubkey in stored.toString(), "p タグなどで相手が分かってしまわない")
            // 自分の鍵で復号すると、NIP-02 の p タグと同じ並びのタグの配列
            val plain = Json.parseToJsonElement(signer.nip44Decrypt(me.pubkey, content)).jsonArray
                .map { tag -> tag.jsonArray.map { it.jsonPrimitive.content } }
            assertEquals(listOf(listOf("p", friend.pubkey, "", "こじら さん")), plain)

            // --- 名前に反映する（ニックネームが名前、元の名前は realName）---
            val shown = withTimeout(10_000) { feed.first { it.singleOrNull()?.author?.realName != null } }.single().author
            assertEquals("こじら さん", shown.name)
            assertEquals("kojira", shown.realName)
            val profile = withTimeout(5_000) { a.profileFlow(friend.pubkey).first { it?.realName != null } }!!
            assertEquals("こじら さん" to "kojira", profile.name to profile.realName)
            // 本文中の @名前
            assertEquals("こじら さん", withTimeout(5_000) { a.profileNames().first { it[friend.pubkey] != "kojira" } }[friend.pubkey])
            // メンションの補完・ユーザー検索はニックネームでも引ける（元の名前でも引ける）
            assertEquals(listOf(friend.pubkey), a.searchProfiles("こじ").map { it.pubkey })
            assertEquals("こじら さん", a.searchProfiles("koj").single().name)
            assertEquals(listOf(friend.pubkey), a.searchProfilesFlow("ら さ").first().map { it.pubkey })

            // --- 別の端末（同じ鍵・別の DB）に同期する ---
            val b = EventRepository(createDatabase(DriverFactory(newDbFile("nickname-b"))), scope, listOf(relay.url), indexerRelays = emptyList())
            b.start()
            assertEquals(
                mapOf(friend.pubkey to "こじら さん"),
                withTimeout(15_000) { b.nicknamesFlow().first { it.isNotEmpty() } },
            )

            // --- 別の端末で消すと、こちらでも消えて元の名前に戻る ---
            assertEquals(NicknameResult.SAVED, b.setNickname(friend.pubkey, null))
            withTimeout(15_000) { a.nicknamesFlow().first { it.isEmpty() } }
            val back = withTimeout(10_000) { feed.first { it.singleOrNull()?.author?.name == "kojira" } }.single().author
            assertNull(back.realName)
            assertTrue(a.searchProfiles("こじ").isEmpty())

            // --- 再起動しても、復号した内容を控えてあるのですぐ出る（リレーにつながなくても）---
            // （起動時にイベント表を掃除するので、同じ DB を開くこの確認は最後に置く）
            assertEquals(NicknameResult.SAVED, a.setNickname(friend.pubkey, "二度目"))
            val restarted = withTimeout(10_000) {
                var names: Map<String, String> = emptyMap()
                while (names[friend.pubkey] != "二度目") {
                    kotlinx.coroutines.delay(200)   // KV への保存は非同期
                    val again = EventRepository(createDatabase(DriverFactory(dbFile)), scope, emptyList(), offline = true)
                    again.start()
                    names = again.nicknamesFlow().value
                }
                names
            }
            assertEquals(mapOf(friend.pubkey to "二度目"), restarted)
        } finally {
            scope.cancel()
            relay.stop()
        }
    }

    @Test
    fun nothing_is_saved_when_the_latest_version_cannot_be_fetched(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            // [#1090] 取り直しは誰も返事をしないまま打ち切りまで待つ。本番の 5 秒を待たないよう短くする。
            val repo = EventRepository(
                createDatabase(DriverFactory(newDbFile("nickname-offline"))), scope, emptyList(),
                offline = true, ownRefetchTimeoutMs = 200,
            )
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }
            // リレーにつながらない: 別の端末の変更を消さないよう、保存しない
            assertEquals(NicknameResult.FAILED, withTimeout(30_000) { repo.setNickname(friend.pubkey, "こじら") })
            assertTrue(repo.nicknamesFlow().value.isEmpty())
        } finally {
            scope.cancel()
        }
    }
}
