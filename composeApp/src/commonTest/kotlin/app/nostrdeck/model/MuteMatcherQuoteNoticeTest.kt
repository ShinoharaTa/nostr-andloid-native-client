package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * [#1202] ワードミュート・ハッシュタグのミュートが、引用カードの中身と、通知の返信・メンションにも効くこと。
 */
class MuteMatcherQuoteNoticeTest {
    private val me = "0".repeat(64)
    private val alice = "a".repeat(64)
    private val bob = "b".repeat(64)

    private fun note(id: String, author: String, text: String, hashtags: List<String> = emptyList(), refs: List<String> = emptyList(), quoted: NoteUi? = null) =
        NoteUi(
            event = NostrEvent(id, author, 1, 1_700_000_000, text, emptyList(), ""),
            author = Profile(author, "n", ""), text = text, hashtags = hashtags, refEventIds = refs, quoted = quoted,
        )

    private fun matcher(words: List<String> = emptyList(), hashtags: Set<String> = emptySet(), threads: Set<String> = emptySet(), users: Set<String> = emptySet()) =
        MuteMatcher(users = users, wordSubs = words, wordRegex = emptyList(), hashtags = hashtags, threads = threads, me = me)

    @Test
    fun a_note_quoting_a_post_with_a_muted_word_is_hidden() {
        val m = matcher(words = listOf("casino"))
        val quoted = note("1".repeat(64), bob, "online casino bonus")
        assertTrue(m.muted(note("2".repeat(64), alice, "これ見て", quoted = quoted)))
        // 引用元に語が無ければ出る
        assertFalse(m.muted(note("3".repeat(64), alice, "これ見て", quoted = note("4".repeat(64), bob, "こんにちは"))))
    }

    @Test
    fun a_note_quoting_a_post_with_a_muted_hashtag_or_thread_is_hidden() {
        val root = "9".repeat(64)
        assertTrue(matcher(hashtags = setOf("spam")).muted(note("2".repeat(64), alice, "引用", quoted = note("1".repeat(64), bob, "x", hashtags = listOf("Spam")))))
        assertTrue(matcher(threads = setOf(root)).muted(note("2".repeat(64), alice, "引用", quoted = note("1".repeat(64), bob, "x", refs = listOf(root)))))
    }

    @Test
    fun quoting_my_own_post_is_not_hidden_by_what_my_post_says() {
        // 自分の投稿にミュートした語があっても、それを引用した人の投稿は出す
        val m = matcher(words = listOf("casino"))
        val mine = note("1".repeat(64), me, "casino の話")
        assertFalse(m.muted(note("2".repeat(64), alice, "なるほど", quoted = mine)))
        // 引用した側の本文に語があれば、今までどおり隠す
        assertTrue(m.muted(note("3".repeat(64), alice, "casino!", quoted = mine)))
    }

    private fun notice(kind: NotificationKind, actor: String, body: NoteUi? = null) =
        NotificationUi(id = "n", kind = kind, actor = Profile(actor, "n", ""), createdAt = 1_700_000_000, note = body)

    @Test
    fun a_reply_or_mention_notification_with_a_muted_word_is_hidden() {
        val m = matcher(words = listOf("casino"))
        assertTrue(m.muted(notice(NotificationKind.REPLY, alice, note("1".repeat(64), alice, "casino はこちら"))))
        assertTrue(m.muted(notice(NotificationKind.MENTION, alice, note("2".repeat(64), alice, "x", hashtags = listOf("casino")))))
        assertFalse(m.muted(notice(NotificationKind.REPLY, alice, note("3".repeat(64), alice, "ありがとう"))))
    }

    @Test
    fun reaction_and_zap_notifications_still_look_only_at_the_actor() {
        val m = matcher(words = listOf("casino"), users = setOf(bob))
        assertFalse(m.muted(notice(NotificationKind.REACTION, alice)))
        assertFalse(m.muted(notice(NotificationKind.ZAP, alice)))
        assertTrue(m.muted(notice(NotificationKind.REACTION, bob)))
    }
}
