package app.nostrdeck.ui

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1088] 取れないと分かった画像の URL は、しばらく取りに行かない。 */
class ImageFetchFailuresTest {

    @Test
    fun a_failed_url_is_skipped_until_the_ttl_passes() {
        val f = ImageFetchFailures(ttlMs = 1_000)
        assertFalse(f.recentlyFailed("https://a.example/x.jpg", nowMs = 0))
        f.record("https://a.example/x.jpg", nowMs = 100)
        assertTrue(f.recentlyFailed("https://a.example/x.jpg", nowMs = 1_099))
        assertFalse(f.recentlyFailed("https://a.example/other.jpg", nowMs = 500))
        // 過ぎたら取り直す（忘れる）。
        assertFalse(f.recentlyFailed("https://a.example/x.jpg", nowMs = 1_100))
        assertFalse(f.recentlyFailed("https://a.example/x.jpg", nowMs = 1_101))
    }

    @Test
    fun the_oldest_entries_are_dropped_beyond_the_cap() {
        val f = ImageFetchFailures(ttlMs = 1_000, cap = 2)
        f.record("a", 0); f.record("b", 1); f.record("c", 2)
        assertFalse(f.recentlyFailed("a", 3))
        assertTrue(f.recentlyFailed("b", 3))
        assertTrue(f.recentlyFailed("c", 3))
    }

    @Test
    fun only_failures_that_will_not_recover_are_remembered() {
        // 無い・拒否は取れない。
        assertTrue(ImageFetchFailures.isDefinitive(404, io = false))
        assertTrue(ImageFetchFailures.isDefinitive(403, io = false))
        // 一時的な失敗は覚えない。
        assertFalse(ImageFetchFailures.isDefinitive(429, io = false))
        assertFalse(ImageFetchFailures.isDefinitive(408, io = false))
        assertFalse(ImageFetchFailures.isDefinitive(503, io = false))
        // 応答が無い: 通信の失敗はやり直せる。画像として読めないものは取れない。
        assertFalse(ImageFetchFailures.isDefinitive(null, io = true))
        assertTrue(ImageFetchFailures.isDefinitive(null, io = false))
    }
}
