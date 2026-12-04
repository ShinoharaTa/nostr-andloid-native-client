package app.nostrdeck.ui

import app.nostrdeck.model.SingleColumnNav
import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1057] シングルカラムのナビゲーションの置き場所。幅 440〜600dp のときだけ設定が効く。 */
class NavLayoutTest {
    @Test
    fun auto_keeps_the_rail_on_wide_single_column() {
        assertEquals(NavLayout.SINGLE_BOTTOM, navLayoutOf(360f, SingleColumnNav.AUTO))
        assertEquals(NavLayout.SINGLE_BOTTOM, navLayoutOf(439.9f, SingleColumnNav.AUTO))
        // iPhone の Pro Max（440pt）・Fold のカバー画面はここ
        assertEquals(NavLayout.SINGLE_RAIL, navLayoutOf(440f, SingleColumnNav.AUTO))
        assertEquals(NavLayout.SINGLE_RAIL, navLayoutOf(599f, SingleColumnNav.AUTO))
        assertEquals(NavLayout.DECK, navLayoutOf(600f, SingleColumnNav.AUTO))
    }

    @Test
    fun bottom_shows_the_bottom_bar_whenever_single_column() {
        assertEquals(NavLayout.SINGLE_BOTTOM, navLayoutOf(360f, SingleColumnNav.BOTTOM))
        assertEquals(NavLayout.SINGLE_BOTTOM, navLayoutOf(440f, SingleColumnNav.BOTTOM))
        assertEquals(NavLayout.SINGLE_BOTTOM, navLayoutOf(599f, SingleColumnNav.BOTTOM))
        // マルチカラムは変えない
        assertEquals(NavLayout.DECK, navLayoutOf(600f, SingleColumnNav.BOTTOM))
        assertEquals(NavLayout.DECK, navLayoutOf(1280f, SingleColumnNav.BOTTOM))
    }

    @Test
    fun the_setting_reads_back_from_its_id() {
        SingleColumnNav.entries.forEach { assertEquals(it, SingleColumnNav.fromId(it.id)) }
        assertEquals(SingleColumnNav.AUTO, SingleColumnNav.fromId(null))
        assertEquals(SingleColumnNav.AUTO, SingleColumnNav.fromId("unknown"))
    }
}
