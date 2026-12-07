package app.nostrdeck.data

import app.nostrdeck.model.MuteCategory
import app.nostrdeck.model.MuteEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1123] 設定 > ミュートの下書きを最新の版へ当て直す規則と、復号を終えた版を反映してよいかの判断。 */
class MuteDraftTest {

    private fun word(v: String, pub: Boolean = false, priv: Boolean = true) = MuteEntry(MuteCategory.WORD, v, pub, priv)
    private fun user(pk: String, pub: Boolean, priv: Boolean) = MuteEntry(MuteCategory.USER, pk, pub, priv)

    @Test
    fun entries_added_elsewhere_while_editing_are_kept() {
        val base = listOf(word("a"))
        val draft = listOf(word("a", pub = true))           // a を公開にも載せた
        val latest = listOf(word("a"), word("b"))            // 編集中に b が足された
        assertEquals(listOf(word("a", pub = true), word("b")), MuteDraft.rebase(base, draft, latest))
    }

    @Test
    fun entries_removed_elsewhere_stay_removed_unless_the_draft_changed_them() {
        val base = listOf(word("a"), word("b"))
        val draft = listOf(word("a"), word("b"))             // 何も変えていない
        val latest = listOf(word("a"))                       // ほかの端末で b を外した
        assertEquals(listOf(word("a")), MuteDraft.rebase(base, draft, latest))
    }

    @Test
    fun the_drafts_choice_wins_for_an_entry_changed_on_both_sides() {
        val base = listOf(user("p1", pub = false, priv = true))
        val draft = listOf(user("p1", pub = false, priv = false))   // 解除（保存で外れる）
        val latest = listOf(user("p1", pub = true, priv = false))   // ほかでブロックに変えた
        assertEquals(draft, MuteDraft.rebase(base, draft, latest))
    }

    @Test
    fun entries_added_in_the_draft_are_appended() {
        val base = emptyList<MuteEntry>()
        val draft = listOf(word("x"))
        val latest = listOf(word("y"))
        assertEquals(listOf(word("y"), word("x")), MuteDraft.rebase(base, draft, latest))
    }

    @Test
    fun newly_blocked_ignores_people_already_blocked_in_the_base() {
        val base = listOf(user("p1", pub = true, priv = false), user("p2", pub = false, priv = true))
        val draft = listOf(user("p1", pub = true, priv = false), user("p2", pub = true, priv = false), user("p3", pub = true, priv = false))
        assertEquals(listOf("p2", "p3"), MuteDraft.newlyBlocked(base, draft))
    }

    @Test
    fun only_a_newer_version_is_applied() {
        assertTrue(MuteDraft.shouldApply(null, 100))
        assertTrue(MuteDraft.shouldApply(100, 200))
        assertFalse(MuteDraft.shouldApply(200, 100), "古い版の復号があとに終わっても反映しない")
        assertFalse(MuteDraft.shouldApply(200, 200))
    }
}
