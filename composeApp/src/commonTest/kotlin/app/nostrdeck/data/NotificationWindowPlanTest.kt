package app.nostrdeck.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [#1131] 通知の窓: 相手の条件を SQL に渡す形と、未来の時刻のイベントを取り込まない判定。 */
class NotificationWindowPlanTest {

    @Test
    fun no_filters_ask_everyone() {
        val q = NotificationWindow.plan(followingOnly = false, hideMuted = false, follows = listOf("a"), muted = listOf("m"))
        assertEquals(emptyList(), q.muted)
        assertNull(q.authorChunks)
    }

    @Test
    fun muted_and_follows_are_passed_to_sql() {
        val q = NotificationWindow.plan(followingOnly = true, hideMuted = true, follows = listOf("b", "a", "a", ""), muted = setOf("m"))
        assertEquals(listOf("m"), q.muted)
        assertEquals(listOf(listOf("a", "b")), q.authorChunks)
    }

    @Test
    fun no_follows_still_runs_one_query() {
        // 新規アカウント（フォロー 0 人）でも問い合わせは 1 回走る（Zap の受領だけが返り、画面と同じく空になる）
        val q = NotificationWindow.plan(followingOnly = true, hideMuted = false, follows = emptyList(), muted = emptyList())
        assertEquals(listOf(emptyList<String>()), q.authorChunks)
    }

    @Test
    fun many_follows_are_split_under_the_sqlite_variable_limit() {
        val follows = (0 until 2_000).map { "pk$it" }
        val muted = (0 until 10).map { "m$it" }
        val q = NotificationWindow.plan(followingOnly = true, hideMuted = true, follows = follows, muted = muted)
        val chunks = q.authorChunks!!
        assertTrue(chunks.all { it.size + q.muted.size <= NotificationWindow.SQL_KEYS_BUDGET })
        assertEquals(follows.toSet(), chunks.flatten().toSet())
    }

    @Test
    fun too_many_mutes_fall_back_to_filtering_on_screen() {
        val muted = (0 until NotificationWindow.SQL_KEYS_BUDGET).map { "m$it" }
        val q = NotificationWindow.plan(followingOnly = false, hideMuted = true, follows = emptyList(), muted = muted)
        assertEquals(emptyList(), q.muted)
    }

    @Test
    fun newest_merges_chunks() {
        val merged = NotificationWindow.newest(listOf(listOf(5L to "a", 1L to "b"), listOf(3L to "c", 5L to "a")), 2, { it.first }, { it.second })
        assertEquals(listOf(5L to "a", 3L to "c"), merged)
    }
}
