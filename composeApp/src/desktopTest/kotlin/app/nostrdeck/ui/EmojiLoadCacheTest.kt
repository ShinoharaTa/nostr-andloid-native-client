package app.nostrdeck.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** [#1049] カスタム絵文字の画像のメモリ上のキャッシュ（iOS / Desktop）。 */
class EmojiLoadCacheTest {

    private class Harness(maxCost: Long = 100, val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) {
        var now = 1_000L
        val calls = ArrayList<String>()
        var answer: suspend (String) -> String? = { "img:$it" }
        val cache = EmojiLoadCache<String>(
            maxCost = maxCost, costOf = { 10L }, scope = scope, nowSec = { now }, retryAfterSec = 60,
            loader = { key -> synchronized(calls) { calls.add(key) }; answer(key) },
        )
    }

    @Test
    fun a_loaded_image_is_returned_at_once_and_not_loaded_again(): Unit = runBlocking {
        val h = Harness()
        try {
            assertNull(h.cache.peek("a"), "読み込む前は無い（peek は読み込みを始めない）")
            assertEquals(emptyList(), h.calls)
            assertEquals("img:a", h.cache.load("a"))
            assertEquals("img:a", h.cache.peek("a"), "読み込み済みならその場で返す")
            assertEquals("img:a", h.cache.load("a"))
            assertEquals(listOf("a"), h.calls)
        } finally { h.scope.cancel() }
    }

    @Test
    fun concurrent_requests_share_one_load_and_survive_the_first_caller_leaving(): Unit = runBlocking {
        val h = Harness()
        try {
            val gate = CompletableDeferred<Unit>()
            h.answer = { gate.await(); "img:$it" }
            val first = launch(Dispatchers.Default) { h.cache.load("a") }
            val second = async(Dispatchers.Default) { h.cache.load("a") }
            withTimeout(5_000) { while (synchronized(h.calls) { h.calls.isEmpty() }) kotlinx.coroutines.delay(10) }
            // 先に頼んだ側が画面から消えても（キャンセル）、読み込みは続く
            first.cancelAndJoin()
            gate.complete(Unit)
            assertEquals("img:a", withTimeout(5_000) { second.await() })
            assertEquals(listOf("a"), h.calls, "同じ URL の読み込みは 1 回")
        } finally { h.scope.cancel() }
    }

    @Test
    fun the_least_recently_used_images_are_dropped_when_over_the_limit(): Unit = runBlocking {
        val h = Harness(maxCost = 45)   // 1 個 10 なので 4 個まで
        try {
            listOf("a", "b", "c", "d").forEach { h.cache.load(it) }
            h.cache.load("a")            // a を使った → 一番古いのは b
            h.cache.load("e")
            assertNull(h.cache.peek("b"))
            assertEquals(listOf("img:a", "img:c", "img:d", "img:e"), listOf("a", "c", "d", "e").map { h.cache.peek(it) })
        } finally { h.scope.cancel() }
    }

    @Test
    fun an_image_too_large_for_the_cache_is_returned_but_not_kept(): Unit = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val cache = EmojiLoadCache<String>(maxCost = 100, costOf = { if (it == "big") 26L else 10L }, scope = scope, nowSec = { 0L }, loader = { it })
            assertEquals("big", cache.load("big"))
            assertNull(cache.peek("big"))
            assertEquals("small", cache.load("small"))
            assertEquals("small", cache.peek("small"))
        } finally { scope.cancel() }
    }

    @Test
    fun a_failure_is_remembered_only_for_a_while(): Unit = runBlocking {
        val h = Harness()
        try {
            h.answer = { null }
            assertNull(h.cache.load("a"))
            assertNull(h.cache.load("a"))
            assertEquals(listOf("a"), h.calls, "すぐには取り直さない")
            // 例外で落ちても同じ扱い
            h.answer = { error("圏外") }
            assertNull(h.cache.load("b"))

            h.now += 61
            h.answer = { "img:$it" }
            assertEquals("img:a", h.cache.load("a"), "時間が経ったら取り直す")
            assertEquals("img:b", h.cache.load("b"))

            h.cache.clear()
            assertNull(h.cache.peek("a"))
        } finally { h.scope.cancel() }
    }

    @Test
    fun the_file_name_is_stable_and_safe() {
        val name = emojiCacheFileName(" https://example.com/絵文字/neko.png?size=1 ")
        assertEquals(64, name.length)
        assertEquals(name, emojiCacheFileName("https://example.com/絵文字/neko.png?size=1"), "前後の空白は見ない")
        assertEquals(true, name.all { it in "0123456789abcdef" })
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", emojiCacheFileName("abc"))
    }

    @Test
    fun the_emoji_url_does_not_change_with_the_network() {
        val before = ImageProxy.dataSaver
        try {
            ImageProxy.dataSaver = false
            val wifi = emojiProxyUrl("https://example.com/neko.png")
            ImageProxy.dataSaver = true
            assertEquals(wifi, emojiProxyUrl("https://example.com/neko.png"), "モバイル回線でも同じ URL（キャッシュが外れない）")
            // 投稿の画像は今までどおり回線で落とす
            assertEquals(true, "w=400" in ImageProxy.proxied("https://example.com/photo.jpg"))
        } finally { ImageProxy.dataSaver = before }
    }
}
