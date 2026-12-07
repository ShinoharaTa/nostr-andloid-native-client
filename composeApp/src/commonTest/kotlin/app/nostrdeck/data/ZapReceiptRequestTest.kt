package app.nostrdeck.data

import app.nostrdeck.nostr.Filter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** [#1085] Zap の受け取りを聞くフィルタ: 聞いた id は差分だけ、新しく加わった id だけ全件。 */
class ZapReceiptRequestTest {

    private val t = 1_700_000_000L

    @Test
    fun first_request_asks_everything() {
        val plan = ZapReceiptRequest.plan(null, listOf("a", "b", "a"), t)!!
        assertEquals(listOf(Filter(kinds = listOf(9735), eTags = listOf("a", "b"), limit = 500)), plan.filters)
        assertEquals(ZapReceiptRequest.State(setOf("a", "b"), t), plan.state)
        assertNull(ZapReceiptRequest.plan(null, emptyList(), t))
    }

    @Test
    fun new_ids_are_asked_in_full_and_known_ids_only_since_the_last_request() {
        val first = ZapReceiptRequest.plan(null, listOf("a", "b"), t)!!
        // 新しい投稿 c が先頭に届いた
        val next = ZapReceiptRequest.plan(first.state, listOf("c", "a", "b"), t + 30)!!
        assertEquals(
            listOf(
                Filter(kinds = listOf(9735), eTags = listOf("a", "b"), since = t - ZapReceiptRequest.SINCE_MARGIN_SEC),
                Filter(kinds = listOf(9735), eTags = listOf("c"), limit = 500),
            ),
            next.filters,
        )
        assertEquals(ZapReceiptRequest.State(setOf("a", "b", "c"), t + 30), next.state)
    }

    @Test
    fun nothing_new_means_no_request() {
        val first = ZapReceiptRequest.plan(null, listOf("a", "b", "c"), t)!!
        // 並びが変わっただけ・減っただけなら、開いている購読がそのまま受け取る
        assertNull(ZapReceiptRequest.plan(first.state, listOf("c", "a", "b"), t + 30))
        assertNull(ZapReceiptRequest.plan(first.state, listOf("a"), t + 30))
    }

    @Test
    fun an_id_that_left_the_window_is_asked_in_full_when_it_returns() {
        val first = ZapReceiptRequest.plan(null, listOf("a", "b"), t)!!
        val second = ZapReceiptRequest.plan(first.state, listOf("c", "a"), t + 10)!!   // b が外れた
        assertEquals(setOf("a", "c"), second.state.asked)
        val third = ZapReceiptRequest.plan(second.state, listOf("b", "c", "a"), t + 20)!!
        assertEquals(
            listOf(
                Filter(kinds = listOf(9735), eTags = listOf("c", "a"), since = t + 10 - ZapReceiptRequest.SINCE_MARGIN_SEC),
                Filter(kinds = listOf(9735), eTags = listOf("b"), limit = 500),
            ),
            third.filters,
        )
    }

    @Test
    fun only_the_first_300_ids_are_used() {
        val ids = (1..400).map { "id$it" }
        val plan = ZapReceiptRequest.plan(null, ids, t)!!
        assertEquals(300, plan.filters.single().eTags!!.size)
        // 301 件目以降が増えても、先頭 300 件が同じなら聞き直さない
        assertNull(ZapReceiptRequest.plan(plan.state, ids + "more", t + 5))
    }
}
