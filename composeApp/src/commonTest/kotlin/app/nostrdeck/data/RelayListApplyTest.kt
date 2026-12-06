package app.nostrdeck.data

import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1109] 受け取ったリレーリストから外れた行だけを消す。 */
class RelayListApplyTest {
    private val norm: (String) -> String = { it.trim().trimEnd('/') }

    @Test
    fun only_nip65_rows_missing_from_the_accepted_version_are_removed() {
        val rows = listOf(
            "wss://a.example" to "nip65", "wss://b.example/" to "nip65", "wss://c.example" to "nip65",
            "wss://manual.example" to "manual", "wss://default.example" to "default",
        )
        // 新しい版は {a, b}。c は外れた。手で足した行・既定の行は対象外
        assertEquals(listOf("wss://c.example"), RelayListApply.staleNip65Rows(rows, setOf("wss://a.example", "wss://b.example"), norm))
        assertEquals(emptyList(), RelayListApply.staleNip65Rows(rows, setOf("wss://a.example", "wss://b.example", "wss://c.example"), norm))
        // 空の版なら NIP-65 の行は全部外れる
        assertEquals(listOf("wss://a.example", "wss://b.example/", "wss://c.example"), RelayListApply.staleNip65Rows(rows, emptySet(), norm))
    }
}
