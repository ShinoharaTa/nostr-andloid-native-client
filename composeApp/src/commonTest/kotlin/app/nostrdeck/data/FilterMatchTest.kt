package app.nostrdeck.data

import app.nostrdeck.model.NostrEvent
import app.nostrdeck.nostr.Filter
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1101] 届いたイベントが、頼んだフィルタに合っているか。 */
class FilterMatchTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private fun ev(id: String = "1".repeat(64), pubkey: String = a, kind: Int = 1, tags: List<List<String>> = emptyList()) =
        NostrEvent(id, pubkey, kind, 1_700_000_000, "", tags, "")

    @Test
    fun an_ids_request_takes_only_those_ids() {
        val f = Filter(ids = listOf("1".repeat(64)), limit = 1)
        assertTrue(FilterMatch.matches(f, ev()))
        // 引用元を 1 件頼んだだけの相手が送ってきた、別の投稿・自分宛ての gift wrap
        assertFalse(FilterMatch.matches(f, ev(id = "2".repeat(64))))
        assertFalse(FilterMatch.matches(f, ev(id = "3".repeat(64), kind = 1059, tags = listOf(listOf("p", a)))))
    }

    @Test
    fun authors_kinds_and_tags_are_checked() {
        assertTrue(FilterMatch.matches(Filter(kinds = listOf(0, 10002), authors = listOf(a)), ev(kind = 10002)))
        assertFalse(FilterMatch.matches(Filter(kinds = listOf(0, 10002), authors = listOf(a)), ev(kind = 1)))
        assertFalse(FilterMatch.matches(Filter(kinds = listOf(0), authors = listOf(a)), ev(pubkey = b, kind = 0)))
        val room = Filter(kinds = listOf(42), eTags = listOf("c".repeat(64)))
        assertTrue(FilterMatch.matches(room, ev(kind = 42, tags = listOf(listOf("e", "c".repeat(64), "", "root")))))
        assertFalse(FilterMatch.matches(room, ev(kind = 42, tags = listOf(listOf("e", "d".repeat(64))))))
        val dm = Filter(kinds = listOf(1059), pTags = listOf(a))
        assertTrue(FilterMatch.matches(dm, ev(kind = 1059, tags = listOf(listOf("p", a)))))
        assertFalse(FilterMatch.matches(dm, ev(kind = 1059, tags = listOf(listOf("p", b)))))
        val addr = Filter(kinds = listOf(30023), authors = listOf(a), dTags = listOf("post"))
        assertTrue(FilterMatch.matches(addr, ev(kind = 30023, tags = listOf(listOf("d", "post")))))
        assertFalse(FilterMatch.matches(addr, ev(kind = 30023, tags = listOf(listOf("d", "other")))))
        // ハッシュタグは大文字小文字を問わない
        assertTrue(FilterMatch.matches(Filter(kinds = listOf(1), hashtags = listOf("Nostr")), ev(tags = listOf(listOf("t", "nostr")))))
        assertFalse(FilterMatch.matches(Filter(kinds = listOf(1), hashtags = listOf("nostr")), ev(tags = listOf(listOf("t", "bitcoin")))))
    }

    @Test
    fun conditions_that_cannot_be_judged_locally_pass() {
        // 全文検索（リレー側の判定）・期間・件数は見ない
        assertTrue(FilterMatch.matches(Filter(kinds = listOf(1), search = "nostr", since = 2_000_000_000, limit = 1), ev()))
        assertTrue(FilterMatch.matches(Filter(), ev(kind = 7)))
    }

    @Test
    fun several_filters_in_one_request_are_ored() {
        val filters = listOf(Filter(kinds = listOf(0), authors = listOf(a)), Filter(kinds = listOf(10002), authors = listOf(b)))
        assertTrue(FilterMatch.matchesAny(filters, ev(pubkey = b, kind = 10002)))
        assertFalse(FilterMatch.matchesAny(filters, ev(pubkey = a, kind = 10002)))
        assertFalse(FilterMatch.matchesAny(emptyList(), ev()))
    }
}
