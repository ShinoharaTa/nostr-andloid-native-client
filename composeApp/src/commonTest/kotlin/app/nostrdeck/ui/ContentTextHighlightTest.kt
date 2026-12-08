package app.nostrdeck.ui

import androidx.compose.ui.graphics.Color
import app.nostrdeck.model.SearchHighlights
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [#1201] 本文の装飾: リンク（ハッシュタグ・URL）はリンク色で出し、検索結果の中では検索語に当たった箇所に下地を付ける。
 */
class ContentTextHighlightTest {
    private val link = Color(0xFF8DB6E2)
    private val mark = Color(0x478DB6E2)

    /** 下地の付いた範囲の文字列（前から順）。 */
    private fun marked(text: String, highlights: SearchHighlights?): List<String> {
        val a = noteAnnotated(text, linkColor = link, highlights = highlights, highlightColor = mark)
        return a.spanStyles.filter { it.item.background == mark }.sortedBy { it.start }.map { a.text.substring(it.start, it.end) }
    }

    @Test
    fun hashtags_are_drawn_in_the_link_color() {
        val a = noteAnnotated("今日は #nostr の話", linkColor = link)
        val span = a.spanStyles.single { a.text.substring(it.start, it.end) == "#nostr" }
        assertEquals(link, span.item.color)
    }

    @Test
    fun nothing_is_marked_outside_search_results() {
        assertEquals(emptyList(), marked("nostr #nostr https://nostr.example/", null))
        assertEquals(emptyList(), marked("nostr #nostr", SearchHighlights()))
    }

    @Test
    fun matched_words_are_marked_in_text_hashtags_and_urls() {
        val h = SearchHighlights(words = listOf("nostr"))
        // 本文・ハッシュタグの中・URL の中のどれも、当たった箇所だけに下地が付く
        assertEquals(listOf("Nostr", "nostr", "nostr"), marked("Nostr の話 #nostrism https://nostr.example/a", h))
        assertEquals(emptyList(), marked("関係ない投稿 #bitcoin", h))
    }

    @Test
    fun a_hashtag_in_the_query_marks_the_whole_tag_in_the_body() {
        val h = SearchHighlights(hashtags = listOf("nostr"))
        assertEquals(listOf("#Nostr"), marked("本文 #Nostr と #nostrism", h))
    }

    @Test
    fun the_text_itself_is_unchanged() {
        val text = "Nostr の話 #nostrism https://nostr.example/a"
        val a = noteAnnotated(text, linkColor = link, highlights = SearchHighlights(listOf("nostr")), highlightColor = mark)
        assertEquals(text, a.text)
        assertTrue(a.spanStyles.any { it.item.background == mark })
    }
}
