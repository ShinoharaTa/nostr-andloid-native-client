package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [#1129] 画面に出す NoteUi は event.tags を空で持つ。ハッシュタグ・スレッドのミュートは、判定用に写した
 * [NoteUi.hashtags] / [NoteUi.refEventIds] で当たること。
 */
class MuteMatcherNoteTagsTest {
    private val a = "a".repeat(64)
    private val root = "1".repeat(64)

    private fun note(id: String, hashtags: List<String> = emptyList(), refs: List<String> = emptyList(), text: String = "本文") =
        NoteUi(
            event = NostrEvent(id, a, 1, 1_700_000_000, text, emptyList(), ""),   // tags は空（画面用の形）
            author = Profile(a, "a", ""), text = text, hashtags = hashtags, refEventIds = refs,
        )

    private fun matcher(hashtags: Set<String> = emptySet(), threads: Set<String> = emptySet(), words: List<String> = emptyList()) =
        MuteMatcher(users = emptySet(), wordSubs = words, wordRegex = emptyList(), hashtags = hashtags, threads = threads)

    @Test
    fun a_muted_hashtag_hides_notes_that_carry_it() {
        val m = matcher(hashtags = setOf("spam"))
        assertTrue(m.muted(note("2".repeat(64), hashtags = listOf("spam"))))
        assertTrue(m.muted(note("2".repeat(64), hashtags = listOf("Spam"))))   // 大文字小文字は問わない
        assertFalse(m.muted(note("2".repeat(64), hashtags = listOf("nostr"))))
        assertFalse(m.muted(note("2".repeat(64))))
    }

    @Test
    fun a_muted_thread_hides_its_replies_not_only_the_root() {
        val m = matcher(threads = setOf(root))
        assertTrue(m.muted(note(root)))                                        // ルートそのもの
        assertTrue(m.muted(note("2".repeat(64), refs = listOf(root))))         // ルートを参照する返信
        assertTrue(m.muted(note("3".repeat(64), refs = listOf(root, "2".repeat(64)))))   // 返信への返信（ルートの e も持つ）
        assertFalse(m.muted(note("4".repeat(64), refs = listOf("5".repeat(64)))))
    }

    @Test
    fun a_muted_word_also_matches_hashtags() {
        val m = matcher(words = listOf("casino"))
        assertTrue(m.muted(note("2".repeat(64), hashtags = listOf("onlinecasino"))))
        assertFalse(m.muted(note("2".repeat(64), hashtags = listOf("nostr"))))
    }
}
