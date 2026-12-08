package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1201] リンクの色の決め方と、検索で当たった箇所の切り出し。 */
class LinkColorTest {
    @Test
    fun achromatic_accents_fall_back_to_the_default_link_color() {
        // 既定のテーマのアクセント（ほぼ白・ほぼ黒）は色味が無い
        assertFalse(LinkColor.isChromatic(0xFFF2F2F5.toInt()))
        assertFalse(LinkColor.isChromatic(0xFF16171C.toInt()))
        assertFalse(LinkColor.isChromatic(0xFFFFFFFF.toInt()))
        assertFalse(LinkColor.isChromatic(0xFF000000.toInt()))
        assertFalse(LinkColor.isChromatic(0xFF808080.toInt()))
        assertEquals(LinkColor.DARK, LinkColor.forTheme(0xFFF2F2F5.toInt(), darkBg = true))
        assertEquals(LinkColor.LIGHT, LinkColor.forTheme(0xFF16171C.toInt(), darkBg = false))
    }

    @Test
    fun a_chromatic_accent_is_used_as_the_link_color() {
        val purple = 0xFF8B3DFF.toInt()
        assertTrue(LinkColor.isChromatic(purple))
        assertEquals(purple, LinkColor.forTheme(purple, darkBg = true))
        assertEquals(purple, LinkColor.forTheme(purple, darkBg = false))
        // 既定のリンク色そのものも色味がある（カスタムのアクセントに選べば、そのまま使われる）
        assertTrue(LinkColor.isChromatic(LinkColor.DARK))
        assertTrue(LinkColor.isChromatic(LinkColor.LIGHT))
    }

    @Test
    fun the_chroma_threshold_is_a_quarter() {
        // max = 200。min = 150 → (200-150)/200 = 0.25（色味あり）、min = 151 → 0.245（無し）
        assertTrue(LinkColor.isChromatic(0xFFC89696.toInt()))
        assertFalse(LinkColor.isChromatic(0xFFC89797.toInt()))
    }

    @Test
    fun matched_ranges_ignore_case_and_are_merged() {
        assertEquals(listOf(0..4, 10..14), SearchHighlights.ranges("Nostr and NOSTR", listOf("nostr")))
        // 重なり・隣り合わせは 1 つに
        assertEquals(listOf(0..5), SearchHighlights.ranges("abcdef", listOf("abcd", "cdef")))
        assertEquals(listOf(0..3), SearchHighlights.ranges("abcd", listOf("ab", "cd")))
        // 日本語・URL やハッシュタグの中
        assertEquals(listOf(2..3), SearchHighlights.ranges("今日寿司を食べた", listOf("寿司")))
        assertEquals(listOf(8..12), SearchHighlights.ranges("https://nostr.example/x", listOf("NOSTR")))
        assertEquals(listOf(1..5), SearchHighlights.ranges("#nostrism", listOf("nostr")))
    }

    @Test
    fun blank_words_and_no_match_give_nothing() {
        assertEquals(emptyList(), SearchHighlights.ranges("hello", listOf("", "  ")))
        assertEquals(emptyList(), SearchHighlights.ranges("hello", listOf("world")))
        assertEquals(emptyList(), SearchHighlights.ranges("", listOf("a")))
        assertEquals(emptyList(), SearchHighlights.ranges("ab", listOf("abc")))
        assertTrue(SearchHighlights().isEmpty)
        assertTrue(SearchHighlights(words = listOf(" ")).isEmpty)
        assertFalse(SearchHighlights(hashtags = listOf("nostr")).isEmpty)
    }

    @Test
    fun hashtags_in_the_query_match_the_same_tag_in_the_body() {
        val h = SearchHighlights(hashtags = listOf("Nostr"))
        assertTrue(h.matchesHashtag("nostr"))
        assertTrue(h.matchesHashtag("NOSTR"))
        assertFalse(h.matchesHashtag("nostrism"))
    }
}
