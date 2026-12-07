package app.nostrdeck.data

import app.nostrdeck.nostr.Filter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** [#1112] リアクションを聞くフィルタ: 聞いた id は差分だけ、加わった id だけ全件。閉じた購読は since つきで張り直す。 */
class ReactionRequestTest {

    private val t = 1_700_000_000L
    private val k7 = listOf(7)

    @Test
    fun first_request_asks_everything() {
        val plan = ReactionRequest.plan(null, listOf("a", "b", "a"), k7, t, open = false)!!
        assertEquals(listOf(Filter(kinds = k7, eTags = listOf("a", "b"), limit = ReactionRequest.FETCH_LIMIT)), plan.filters)
        assertEquals(ReactionRequest.State(mapOf("a" to t, "b" to t), t, null), plan.state)
        assertNull(ReactionRequest.plan(null, emptyList(), k7, t, open = false))
    }

    @Test
    fun known_ids_use_since_and_only_new_ids_are_asked_in_full() {
        val first = ReactionRequest.plan(null, listOf("a", "b"), k7, t, open = false)!!
        val next = ReactionRequest.plan(first.state, listOf("a", "b", "c"), k7, t + 30, open = true)!!
        assertEquals(
            listOf(
                Filter(kinds = k7, eTags = listOf("a", "b"), since = t - ReactionRequest.SINCE_MARGIN_SEC),
                Filter(kinds = k7, eTags = listOf("c"), limit = ReactionRequest.FETCH_LIMIT),
            ),
            next.filters,
        )
        // 最初に聞いた時刻は id ごとに持ち続ける
        assertEquals(ReactionRequest.State(mapOf("a" to t, "b" to t, "c" to t + 30), t + 30, null), next.state)
    }

    @Test
    fun ids_asked_a_moment_ago_are_still_asked_in_full() {
        // 聞いた直後は、まだ応答していないリレーがある。since を付けると、そのリレーの古いリアクションを取れなくなる
        val first = ReactionRequest.plan(null, listOf("a", "b"), k7, t, open = false)!!
        val soon = ReactionRequest.plan(first.state, listOf("a", "b", "c"), k7, t + ReactionRequest.SETTLE_SEC - 1, open = true)!!
        assertEquals(listOf(Filter(kinds = k7, eTags = listOf("a", "b", "c"), limit = ReactionRequest.FETCH_LIMIT)), soon.filters)
        // 時間が過ぎた id から差分になる（c はまだ）
        val later = ReactionRequest.plan(soon.state, listOf("a", "b", "c", "d"), k7, t + ReactionRequest.SETTLE_SEC, open = true)!!
        assertEquals(
            listOf(
                Filter(kinds = k7, eTags = listOf("a", "b"), since = t + ReactionRequest.SETTLE_SEC - 1 - ReactionRequest.SINCE_MARGIN_SEC),
                Filter(kinds = k7, eTags = listOf("c", "d"), limit = ReactionRequest.FETCH_LIMIT),
            ),
            later.filters,
        )
    }

    @Test
    fun open_subscription_without_new_ids_is_left_as_is() {
        val first = ReactionRequest.plan(null, listOf("a", "b", "c"), k7, t, open = false)!!
        assertNull(ReactionRequest.plan(first.state, listOf("c", "b", "a"), k7, t + 30, open = true))
        assertNull(ReactionRequest.plan(first.state, listOf("a"), k7, t + 30, open = true))
    }

    @Test
    fun closed_subscription_is_resubscribed_with_since() {
        // スクロールで画面の外へ出して閉じ、戻ってきた: 加わった id が無くても since つきで張り直す
        val first = ReactionRequest.plan(null, listOf("a"), listOf(7, 16), t, open = false)!!
        val again = ReactionRequest.plan(first.state, listOf("a"), listOf(7, 16), t + 100, open = false)!!
        assertEquals(listOf(Filter(kinds = listOf(7, 16), eTags = listOf("a"), since = t - ReactionRequest.SINCE_MARGIN_SEC)), again.filters)
    }

    @Test
    fun changed_relays_ask_everything_again() {
        // 読み込みリレーが変わった（起動直後で未確定だったものが分かった、を含む）: 新しい先は前の分を持っていない
        val first = ReactionRequest.plan(null, listOf("a"), k7, t, open = false, relays = emptySet())!!
        val next = ReactionRequest.plan(first.state, listOf("a"), k7, t + 10, open = true, relays = setOf("wss://r"))!!
        assertEquals(listOf(Filter(kinds = k7, eTags = listOf("a"), limit = ReactionRequest.FETCH_LIMIT)), next.filters)
        assertEquals(setOf("wss://r"), next.state.relays)
    }

    @Test
    fun only_the_first_ids_up_to_the_limit_are_asked() {
        val ids = (0 until ReactionRequest.NOTE_LIMIT + 5).map { "id$it" }
        val plan = ReactionRequest.plan(null, ids, k7, t, open = false)!!
        assertEquals(ReactionRequest.NOTE_LIMIT, plan.filters.single().eTags!!.size)
        assertNull(ReactionRequest.plan(plan.state, ids + "more", k7, t + 5, open = true))
    }

    @Test
    fun dm_profiles_are_asked_once_per_pubkey() {
        assertEquals(listOf("x", "y"), DmProfileAsk.fresh(emptySet(), listOf("x", "", "y", "x")))
        assertEquals(listOf("y"), DmProfileAsk.fresh(setOf("x"), listOf("x", "y")))
        assertEquals(emptyList(), DmProfileAsk.fresh(setOf("x", "y"), listOf("y", "x")))
    }
}
