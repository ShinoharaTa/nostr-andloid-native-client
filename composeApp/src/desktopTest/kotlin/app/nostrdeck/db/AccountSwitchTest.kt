package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.Nip17
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.nostr.RelayConnState
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.SignerProvider
import app.nostrdeck.wallet.LocalRelay
import fr.acinq.secp256k1.Secp256k1
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [#1102] アカウントを切り替えた（[EventRepository.reloadForNewIdentity]）あとに、前のアカウントの状態を残さない。
 *  - ブックマーク・固定投稿の手元の版（残すと、新しいアカウントで 1 件足しただけで前のアカウントの中身ごと発行する）
 *  - 投稿の下書き・検索履歴
 *  - リレー表（前のアカウントの NIP-65 を消して空になったら、既定のリレーを入れ直す）
 *  - DM の処理済みの印（同じアカウントに入り直したとき、DM を復号し直す）
 */
class AccountSwitchTest {

    private val aSecret = SHA256().digest("account-switch-a".encodeToByteArray())
    private val bSecret = SHA256().digest("account-switch-b".encodeToByteArray())
    private val aliceSecret = SHA256().digest("account-switch-alice".encodeToByteArray())
    private val a = xOnly(aSecret)
    private val b = xOnly(bSecret)
    private val alice = xOnly(aliceSecret)
    private val t = 1_700_000_000L

    private fun xOnly(secret: ByteArray) = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    private fun signerOf(secret: ByteArray) = LocalSigner(InMemoryKeyVault().apply { importPrivateKey(secret) })

    private fun signed(secret: ByteArray, kind: Int, tags: List<List<String>>, content: String, at: Long): NostrEvent {
        val pubkey = xOnly(secret)
        val id = Nip01.eventId(pubkey, at, kind, tags, content)
        return NostrEvent(id, pubkey, kind, at, content, tags, Secp256k1.signSchnorr(id.hexToBytes(), secret, null).toHex())
    }

    private fun rumorJson(from: String, tags: List<List<String>>, content: String, at: Long): String = buildJsonObject {
        put("id", Nip01.eventId(from, at, 14, tags, content))
        put("pubkey", from); put("created_at", at); put("kind", 14)
        putJsonArray("tags") { tags.forEach { tag -> add(buildJsonArray { tag.forEach { add(it) } }) } }
        put("content", content)
    }.toString()

    private fun withRepo(bootstrap: List<String>, block: suspend (EventRepository) -> Unit): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(signerOf(aSecret))
            val db = createDatabase(DriverFactory(File.createTempFile("account-switch", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, bootstrap, offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == a } }
            block(repo)
        } finally {
            scope.cancel()
        }
    }

    private suspend fun switchTo(repo: EventRepository, secret: ByteArray) {
        SignerProvider.use(signerOf(secret))
        repo.reloadForNewIdentity()
        withTimeout(5_000) { repo.loggedInPubkey().first { it == xOnly(secret) } }
    }

    @Test
    fun the_previous_accounts_lists_drafts_and_history_do_not_carry_over() = withRepo(emptyList()) { repo ->
        // A のブックマーク（kind:10003）と固定投稿（kind:10001）。A の版は B の版より新しい時刻。
        val x = "1".repeat(64); val y = "2".repeat(64); val p = "3".repeat(64)
        repo.ingestLocal(listOf(
            signed(aSecret, 10003, listOf(listOf("e", x), listOf("e", y)), "", t + 100),
            signed(aSecret, 10001, listOf(listOf("e", p)), "", t + 100),
        ))
        assertEquals(listOf(x, y), withTimeout(5_000) { repo.bookmarkIdsFlow().first { it.size == 2 } })
        assertEquals(listOf(p), withTimeout(5_000) { repo.pinnedIdsFlow().first { it.size == 1 } })
        repo.saveDraft("A の書きかけ")
        repo.saveThreadDraft(listOf("A の連投 1", "A の連投 2"), 2)
        repo.addSearchHistory("A が探した語")
        delay(300)   // KV の書き込み（putSettingAsync）を待つ

        switchTo(repo, bSecret)

        // B の画面に A のブックマーク・固定投稿を出さない（ここが残ると、B が 1 件足したときに A の分ごと発行する）。
        assertEquals(emptyList(), withTimeout(5_000) { repo.bookmarkIdsFlow().first { it.isEmpty() } })
        assertEquals(emptyList(), withTimeout(5_000) { repo.pinnedIdsFlow().first { it.isEmpty() } })
        // A の版より古い B のリストが届いても、B のものとして受け入れる（A の版の時刻と比べて捨てない）。
        val z = "4".repeat(64)
        repo.ingestLocal(listOf(signed(bSecret, 10003, listOf(listOf("e", z)), "", t + 10)))
        assertEquals(listOf(z), withTimeout(5_000) { repo.bookmarkIdsFlow().first { it.isNotEmpty() } })
        // 書きかけと検索履歴も残さない。
        delay(300)
        assertEquals("", repo.loadDraft())
        assertEquals(null, repo.loadThreadDraft())
        assertTrue(repo.searchHistoryFlow().value.isEmpty())
    }

    /** ログアウト → アプリを終了して起動し直す → [next] でログイン。返り値は入り直したあとの下書き。 */
    private fun draftAfterLogoutRestartAndLogin(next: ByteArray): String = runBlocking {
        val dbFile = File.createTempFile("account-relogin", ".db").apply { deleteOnExit() }
        val first = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(signerOf(aSecret))
            val repo = EventRepository(createDatabase(DriverFactory(dbFile)), first, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == a } }
            repo.saveDraft("A の書きかけ")
            delay(300)
        } finally {
            first.cancel()
        }
        SignerProvider.logout()   // ふつうのログアウトは repository に触らない
        val second = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = EventRepository(createDatabase(DriverFactory(dbFile)), second, emptyList(), offline = true)
            repo.start()   // 未ログインで起動（手元の「今のアカウント」は空）
            delay(300)
            switchTo(repo, next)
            delay(300)
            repo.loadDraft()
        } finally {
            second.cancel()
        }
    }

    @Test
    fun logging_in_as_someone_else_after_a_logout_and_restart_does_not_show_the_previous_draft() {
        assertEquals("", draftAfterLogoutRestartAndLogin(bSecret))
    }

    @Test
    fun logging_in_again_as_the_same_account_after_a_logout_and_restart_keeps_the_draft() {
        assertEquals("A の書きかけ", draftAfterLogoutRestartAndLogin(aSecret))
    }

    @Test
    fun switching_to_the_same_account_keeps_its_draft() = withRepo(emptyList()) { repo ->
        // 署名方法の切り替えなど、同じ公開鍵のまま入り直したときは、書きかけを消さない。
        repo.saveDraft("書きかけ")
        delay(300)
        switchTo(repo, aSecret)
        delay(300)
        assertEquals("書きかけ", repo.loadDraft())
    }

    @Test
    fun the_relay_table_is_not_left_empty() = withRepo(listOf("wss://bootstrap.example")) { repo ->
        // A は NIP-65 のリレーリストを持っている（受け取ると、既定の行は NIP-65 の行に置き換わる）。
        repo.ingestLocal(listOf(signed(aSecret, 10002, listOf(listOf("r", "wss://a-only.example")), "", t + 1)))
        withTimeout(5_000) { repo.relaysFlow().first { rows -> rows.map { it.url } == listOf("wss://a-only.example") } }

        // リレーリストを持たない B に替える。A の NIP-65 は消えるが、読み込みリレーが無いままにはしない。
        switchTo(repo, bSecret)
        // （公開鍵が替わったあとに消去が走るので、表が落ち着くまで待つ）
        val rows = withTimeout(5_000) { repo.relaysFlow().first { rows -> rows.none { it.url == "wss://a-only.example" } && rows.isNotEmpty() } }
        assertEquals(listOf("wss://bootstrap.example"), rows.map { it.url })
        assertTrue(rows.all { it.read != 0L })
    }

    @Test
    fun dms_come_back_after_logging_in_again_as_the_same_account() = withRepo(emptyList()) { repo ->
        val wrap = Nip17.wrap(signerOf(aliceSecret), rumorJson(alice, listOf(listOf("p", a)), "こんにちは", t), a, t, t)
        repo.ingestLocal(listOf(wrap))
        assertEquals("こんにちは", withTimeout(5_000) { repo.dmMessagesFlow(alice).first { it.isNotEmpty() } }.single().event.content)

        // 同じアカウントに入り直す（手元の DM は消える）。
        switchTo(repo, aSecret)
        withTimeout(5_000) { repo.dmMessagesFlow(alice).first { it.isEmpty() } }
        // 張り直した購読で同じ gift wrap が届く → 復号し直して戻る（処理済みの印が残っていると戻らない）。
        repo.ingestLocal(listOf(wrap))
        assertEquals("こんにちは", withTimeout(5_000) { repo.dmMessagesFlow(alice).first { it.isNotEmpty() } }.single().event.content)
    }

    @Test
    fun profiles_are_asked_again_after_the_cache_is_purged(): Unit = runBlocking {
        val relay = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(signerOf(aSecret))
            val db = createDatabase(DriverFactory(File.createTempFile("account-switch-purge", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, listOf(relay.url), indexerRelays = emptyList())
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == a } }
            withTimeout(10_000) { repo.relayConnFlow().first { conns -> conns.any { it.state == RelayConnState.CONNECTED } } }
            // alice の kind:0 を聞いた REQ（profiles-N）の数
            fun asked() = relay.requests().count { (subId, filters) ->
                subId.startsWith("profiles-") && filters.any { f -> f["authors"]?.jsonArray?.any { it.jsonPrimitive.contentOrNull == alice } == true }
            }

            // 投稿が届くと、作者のプロフィールを取りに行く。
            repo.ingestLocal(listOf(signed(aliceSecret, 1, emptyList(), "一つ目", t + 1)))
            withTimeout(10_000) { while (asked() == 0) delay(100) }
            delay(800)   // まとめる窓（400ms）より長く待つ
            val first = asked()
            // 同じ人の投稿がまた届いても、聞き直さない（今までどおり）。
            repo.ingestLocal(listOf(signed(aliceSecret, 1, emptyList(), "二つ目", t + 2)))
            delay(1_000)
            assertEquals(first, asked())

            // キャッシュを消すと、消したプロフィールをもう一度聞く（「聞いた」記録が残っていると、名前とアイコンが再起動まで出ない）。
            repo.purgeCache()
            delay(300)
            repo.ingestLocal(listOf(signed(aliceSecret, 1, emptyList(), "三つ目", t + 3)))
            withTimeout(10_000) { while (asked() == first) delay(100) }
        } finally {
            scope.cancel()
            relay.stop()
        }
    }
}
