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

    @Test
    fun a_dropped_relay_is_closed_only_when_nothing_else_uses_it() {
        assertEquals(RelayListApply.Dropped.CLOSE, RelayListApply.onDropped(pinned = false, targeted = false))
        // リレーを限定した購読（DM リレー・リレー指定のカラム）の送り先: 接続は残し、全リレー向けの購読だけ外す
        assertEquals(RelayListApply.Dropped.DEMOTE, RelayListApply.onDropped(pinned = false, targeted = true))
        // 開いているカラムが掴んでいる: そのまま
        assertEquals(RelayListApply.Dropped.KEEP, RelayListApply.onDropped(pinned = true, targeted = false))
        assertEquals(RelayListApply.Dropped.KEEP, RelayListApply.onDropped(pinned = true, targeted = true))
    }
}
