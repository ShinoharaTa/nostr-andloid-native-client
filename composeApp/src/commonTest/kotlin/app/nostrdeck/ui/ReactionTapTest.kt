package app.nostrdeck.ui

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1139] ♡ のタップの振り分けと、処理中の判定。 */
class ReactionTapTest {
    @Test
    fun a_tap_while_busy_is_ignored_whatever_the_row_shows() {
        assertEquals(ReactionTap.IGNORE, reactionTap(mineReacted = false, busy = true))
        assertEquals(ReactionTap.IGNORE, reactionTap(mineReacted = true, busy = true))
    }

    @Test
    fun an_idle_tap_sends_or_asks_before_removing() {
        assertEquals(ReactionTap.SEND, reactionTap(mineReacted = false, busy = false))
        assertEquals(ReactionTap.CONFIRM_UNREACT, reactionTap(mineReacted = true, busy = false))
    }

    @Test
    fun a_fresh_gate_is_not_busy() {
        val gate = DefaultReactionGate()
        assertFalse(gate.busy(mineReacted = false))
        assertFalse(gate.busy(mineReacted = true))
        assertTrue(DefaultReactionGate.REFLECT_TIMEOUT_MS > 0)
    }
}
