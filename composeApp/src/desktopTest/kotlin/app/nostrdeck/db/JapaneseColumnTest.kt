package app.nostrdeck.db

import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.EventRepository
import app.nostrdeck.data.decodeDeckColumnsContent
import app.nostrdeck.data.encodeDeckColumnsContent
import app.nostrdeck.model.ColumnKind
import app.nostrdeck.model.ColumnTemplate
import app.nostrdeck.model.ContentLang
import app.nostrdeck.model.JAPANESE_COLUMN_RELAYS
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.ReqFilter
import app.nostrdeck.model.build
import app.nostrdeck.model.buildJapaneseColumn
import app.nostrdeck.model.editRelays
import app.nostrdeck.model.editTemplate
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
import kotlinx.serialization.json.Json
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [#1036] 「日本語」カラム: グローバルの一種。かな（ひらがな・カタカナ・長音）を含む投稿と、
 * フォロー中の人の投稿を流す。絞り込みは端末側（SQL の GLOB）で行う。
 */
class JapaneseColumnTest {

    private class Key(seed: String) {
        val secret: ByteArray = SHA256().digest("ja-column-$seed".encodeToByteArray())
        val pubkey: String = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    }

    private fun event(k: Key, kind: Int, content: String, at: Long, tags: List<List<String>> = emptyList()): NostrEvent {
        val id = Nip01.eventId(k.pubkey, at, kind, tags, content)
        val sig = Secp256k1.signSchnorr(id.hexToBytes(), k.secret, null).toHex()
        return NostrEvent(id, k.pubkey, kind, at, content, tags, sig)
    }

    private val me = Key("me")
    private val friend = Key("friend")
    private val stranger = Key("stranger")
    private val t = 1_700_000_000L

    @Test
    fun kana_is_hiragana_katakana_and_the_long_vowel_mark() {
        // ひらがな（濁点・半濁点・小書きを含む）
        for (s in listOf("おはよう", "がぎぐげご", "ぱぴぷぺぽ", "ぁぃぅぇぉっゃゅょ", "今日は晴れ")) {
            assertTrue(ContentLang.hasKana(s), s)
        }
        // カタカナ・長音・半角カナ
        for (s in listOf("ノストラ", "ヴァ", "ー", "ｺﾝﾆﾁﾊ", "NOSTR をはじめた")) {
            assertTrue(ContentLang.hasKana(s), s)
        }
        // かなが無いもの: 英語・漢字だけ（中国語と区別できない）・絵文字・記号
        for (s in listOf("good morning", "今天天气很好", "東京", "🎉", "", "・", "゛゜", "https://example.com/a?b=c")) {
            assertFalse(ContentLang.hasKana(s), s)
        }
        // 知らない言語コードは絞り込まない（新しい版の値を古い版が空にしない）
        assertTrue(ContentLang.matches(null, "hello"))
        assertTrue(ContentLang.matches("xx", "hello"))
        assertFalse(ContentLang.matches(ContentLang.JA, "hello"))
    }

    @Test
    fun the_japanese_column_is_a_global_column_with_the_default_relays_and_conditions() {
        val spec = buildJapaneseColumn()
        assertEquals(ColumnKind.GLOBAL, spec.kind)
        assertEquals("日本語", spec.title)
        assertEquals(listOf("wss://r.kojira.io", "wss://yabu.me"), spec.filter.relays)
        assertEquals(JAPANESE_COLUMN_RELAYS, spec.filter.relays)
        assertEquals(ContentLang.JA, spec.filter.lang)
        assertTrue(spec.filter.withFollows)
        assertEquals(listOf(1), spec.filter.kinds)

        // 編集はグローバルと同じ（リレーの変更）。作り直すときに条件を渡せば残る
        assertEquals(ColumnTemplate.GLOBAL, spec.editTemplate())
        assertEquals(JAPANESE_COLUMN_RELAYS, spec.editRelays())
        val edited = ColumnTemplate.GLOBAL.build(
            relays = listOf("wss://yabu.me"), lang = spec.filter.lang, withFollows = spec.filter.withFollows,
        )
        assertEquals("日本語", edited.title)
        assertEquals(ReqFilter(relays = listOf("wss://yabu.me"), lang = "ja", withFollows = true), edited.filter)

        // ふつうのグローバルは今までどおり（条件なし・タイトルも変わらない）
        val plain = ColumnTemplate.GLOBAL.build(relays = listOf("wss://yabu.me"))
        assertEquals("グローバル", plain.title)
        assertEquals(ReqFilter(relays = listOf("wss://yabu.me")), plain.filter)
    }

    @Test
    fun the_conditions_round_trip_and_existing_filters_are_stored_unchanged() {
        val json = Json { ignoreUnknownKeys = true }
        // 既定値は書き出さない: 既存のカラムの保存内容は変わらない
        assertEquals("""{"relays":["wss://yabu.me"]}""", json.encodeToString(ReqFilter.serializer(), ReqFilter(relays = listOf("wss://yabu.me"))))
        val ja = buildJapaneseColumn().filter
        val text = json.encodeToString(ReqFilter.serializer(), ja)
        assertEquals("""{"relays":["wss://r.kojira.io","wss://yabu.me"],"lang":"ja","withFollows":true}""", text)
        assertEquals(ja, json.decodeFromString(ReqFilter.serializer(), text))

        // デッキの同期（NIP-78）でも往復する
        val spec = buildJapaneseColumn()
        val decoded = decodeDeckColumnsContent(encodeDeckColumnsContent(listOf(spec), emptyList()))!!.columns.single()
        assertEquals(spec.filter, decoded.filter)
        assertEquals("日本語", decoded.title)
    }

    @Test
    fun the_column_shows_posts_with_kana_and_posts_by_people_i_follow(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(me.secret) }))
            val db = createDatabase(DriverFactory(File.createTempFile("ja-column", ".db").apply { deleteOnExit() }))
            val repo = EventRepository(db, scope, emptyList(), offline = true)
            repo.start()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == me.pubkey } }

            val hiragana = event(stranger, 1, "おはようございます", t + 1)
            val katakana = event(stranger, 1, "NOSTR ノ ススメ", t + 2)
            val longVowel = event(stranger, 1, "ー", t + 3)
            val english = event(stranger, 1, "good morning", t + 4)
            val chinese = event(stranger, 1, "今天天气很好", t + 5)
            val friendEnglish = event(friend, 1, "hello from a friend", t + 6)
            val friendJapanese = event(friend, 1, "こんにちは", t + 7)
            val reaction = event(stranger, 7, "いいね", t + 8)   // kind:1 以外は出さない
            repo.ingestLocal(listOf(hiragana, katakana, longVowel, english, chinese, friendEnglish, friendJapanese, reaction))

            // まだ誰もフォローしていない: かなを含む投稿だけ
            val filter = buildJapaneseColumn().filter
            val kanaOnly = listOf(friendJapanese, longVowel, katakana, hiragana).map { it.id }
            assertEquals(kanaOnly, withTimeout(10_000) { repo.columnFeed(filter).first { it.size == kanaOnly.size } }.map { it.event.id })

            // friend をフォローする: friend の投稿はかなが無くても出る（新しい順）
            repo.ingestLocal(listOf(event(me, 3, "", t + 9, listOf(listOf("p", friend.pubkey)))))
            withTimeout(5_000) { repo.followsFlow().first { it == listOf(friend.pubkey) } }
            val withFriend = listOf(friendJapanese, friendEnglish, longVowel, katakana, hiragana).map { it.id }
            assertEquals(withFriend, withTimeout(10_000) { repo.columnFeed(filter).first { it.size == withFriend.size } }.map { it.event.id })

            // フォローを含めない条件なら、フォローしていてもかなを含む投稿だけ
            val noFollows = filter.copy(withFollows = false)
            assertEquals(kanaOnly, withTimeout(10_000) { repo.columnFeed(noFollows).first { it.size == kanaOnly.size } }.map { it.event.id })

            // 条件の無いグローバルは今までどおり全部（kind:1）
            val plain = filter.copy(lang = null, withFollows = false)
            assertEquals(7, withTimeout(10_000) { repo.columnFeed(plain).first { it.size == 7 } }.size)
        } finally {
            scope.cancel()
        }
    }
}
