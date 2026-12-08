package app.nostrdeck.data

import app.nostrdeck.data.ComposeDraft.Kind
import app.nostrdeck.data.ComposeDraft.Target
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** [#1137] 返信・引用の下書きの枠（相手の投稿の id を付けた 1 枠）の規則。 */
class ComposeDraftTest {

    private val replyA = Target(Kind.REPLY, "a".repeat(64))
    private val replyB = Target(Kind.REPLY, "b".repeat(64))
    private val quoteA = Target(Kind.QUOTE, "a".repeat(64))

    @Test
    fun the_draft_comes_back_only_for_the_same_target() {
        val slot = ComposeDraft.encode(replyA, "返信の書きかけ\n2 行目 \"引用符\"")
        assertEquals("返信の書きかけ\n2 行目 \"引用符\"", ComposeDraft.textFor(slot, replyA))
        assertNull(ComposeDraft.textFor(slot, replyB), "別の相手への返信には出さない")
        assertNull(ComposeDraft.textFor(slot, quoteA), "同じ投稿の引用には出さない（返信の書きかけ）")
    }

    @Test
    fun an_empty_or_broken_slot_has_no_draft() {
        assertNull(ComposeDraft.textFor(null, replyA))
        assertNull(ComposeDraft.textFor("", replyA))
        assertNull(ComposeDraft.textFor("{壊れた", replyA))
        assertNull(ComposeDraft.targetOf("""{"kind":"unknown","id":"x","text":"y"}"""))
    }

    @Test
    fun typing_replaces_the_slot_and_clearing_only_clears_its_own_draft() {
        val a = ComposeDraft.encode(replyA, "A への返信")
        // 本文があれば、ほかの相手の書きかけがあっても置き換える（枠は 1 つ）
        assertEquals(replyB, ComposeDraft.targetOf(ComposeDraft.nextSlot(a, replyB, "B への返信")))
        // B への返信を開いて閉じただけ（空）なら、A の書きかけは消さない
        assertNull(ComposeDraft.nextSlot(a, replyB, ""))
        // A への返信を空にしたら消す
        assertEquals("", ComposeDraft.nextSlot(a, replyA, "  "))
        assertNull(ComposeDraft.nextSlot(null, replyA, ""))
    }
}
