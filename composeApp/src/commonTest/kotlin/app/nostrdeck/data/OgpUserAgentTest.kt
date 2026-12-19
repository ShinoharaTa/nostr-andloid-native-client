package app.nostrdeck.data

import kotlin.test.Test
import kotlin.test.assertEquals

/** X のページの OGP はプレビュー用の UA で取り、ほかのページは今までどおりブラウザの UA で取る。 */
class OgpUserAgentTest {
    @Test
    fun x_pages_are_fetched_with_the_preview_user_agent() {
        listOf("https://x.com/jack/status/20", "https://twitter.com/jack/status/20?s=20", "https://x.com/jack").forEach {
            assertEquals(EventRepository.X_PREVIEW_UA, EventRepository.ogpUserAgentFor(it), it)
        }
    }

    @Test
    fun other_pages_keep_the_browser_user_agent() {
        listOf("https://www.amazon.co.jp/dp/B000000000", "https://example.com/x.com/jack/status/20", "https://open.spotify.com/track/abc").forEach {
            assertEquals(EventRepository.OGP_UA, EventRepository.ogpUserAgentFor(it), it)
        }
    }
}
