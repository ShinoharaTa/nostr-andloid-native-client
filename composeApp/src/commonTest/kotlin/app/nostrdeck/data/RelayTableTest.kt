package app.nostrdeck.data

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1102] 読み込みリレーが 1 つも無いリレー表には、既定のリレーを入れ直す。 */
class RelayTableTest {
    @Test
    fun bootstrap_is_needed_only_when_no_relay_is_readable() {
        assertTrue(RelayTable.needsBootstrap(emptyList()))
        assertTrue(RelayTable.needsBootstrap(listOf(false, false)))   // 書き込み専用だけ
        assertFalse(RelayTable.needsBootstrap(listOf(false, true)))
    }
}
