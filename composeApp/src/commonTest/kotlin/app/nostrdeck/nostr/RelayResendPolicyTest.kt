package app.nostrdeck.nostr

import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1107] 再接続の後退と、AUTH 後の張り直しの基準。 */
class RelayResendPolicyTest {

    @Test
    fun 後退を戻すのは_しばらく続いた接続のあとだけ() {
        // つないだ直後に切られた: 後退はそのまま（このあと待って倍になる）
        assertEquals(8_000L, backoffAfterSessionMs(currentMs = 8_000, sessionMs = 200))
        assertEquals(8_000L, backoffAfterSessionMs(currentMs = 8_000, sessionMs = RECONNECT_STABLE_SESSION_MS - 1))
        // しばらく続いた: 初期値へ
        assertEquals(RECONNECT_BACKOFF_INITIAL_MS, backoffAfterSessionMs(currentMs = 8_000, sessionMs = RECONNECT_STABLE_SESSION_MS))
        // すぐ切るリレーへの間隔は 1 → 2 → 4 … と伸びて 30 秒で頭打ち
        var backoff = RECONNECT_BACKOFF_INITIAL_MS
        val waits = (1..7).map {
            backoff = backoffAfterSessionMs(backoff, sessionMs = 100)
            backoff.also { backoff = nextReconnectBackoffMs(backoff, woken = false) }
        }
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L), waits)
    }

    @Test
    fun AUTH後の張り直しは_前の接続も認証済みだった購読だけ差分にする() {
        val base = AuthedSinceBase()
        // 1 回目の接続: 認証済みの接続の記録が無いので全量
        base.onSessionStart(emptyMap())
        assertEquals(null, base.onAuthed())
        // 2 回目の接続: 前の接続は認証済みだったので、その終わりまでの受信記録が基準になる
        base.onSessionStart(mapOf("dm_inbox" to 1_000L, "feed" to 2_000L))
        assertEquals(mapOf("dm_inbox" to 1_000L, "feed" to 2_000L), base.onAuthed())
    }

    @Test
    fun 認証できなかった接続の受信記録は基準にしない() {
        val base = AuthedSinceBase()
        base.onSessionStart(emptyMap()); base.onAuthed()                 // 1 回目: 認証済み
        base.onSessionStart(mapOf("feed" to 1_000L))                      // 2 回目: AUTH が通らないまま切れた
        base.onSessionStart(mapOf("feed" to 5_000L))                      // 3 回目: 公開のイベントだけで時刻が進んでいる
        // 基準は、認証済みだった 1 回目の終わり（1,000）のまま。5,000 を使うと、制限付きの 1,000〜5,000 を取りこぼす
        assertEquals(mapOf("feed" to 1_000L), base.onAuthed())
    }

    @Test
    fun 張り替えた購読は基準を使わない() {
        val base = AuthedSinceBase()
        base.onSessionStart(emptyMap()); base.onAuthed()
        base.onSessionStart(mapOf("col1" to 1_000L, "col2" to 2_000L))
        base.forget("col1")   // フィルタを変えて張り替えた
        assertEquals(mapOf("col2" to 2_000L), base.onAuthed())
    }
}
