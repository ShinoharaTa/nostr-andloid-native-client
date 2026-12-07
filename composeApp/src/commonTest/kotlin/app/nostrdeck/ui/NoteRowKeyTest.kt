package app.nostrdeck.ui

import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.NoteUi
import app.nostrdeck.model.Profile
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1117] 一覧の行の key。リポストの行は元投稿と同じ event.id を持つので、event.id だけでは重複する
 *（LazyColumn は key の重複で落ちる）。
 */
class NoteRowKeyTest {
    private val author = Profile(pubkey = "a".repeat(64), name = "alice", handle = "")
    private val original = NoteUi(
        event = NostrEvent(id = "1".repeat(64), pubkey = author.pubkey, kind = 1, createdAt = 100L, content = "hi"),
        author = author,
    )

    @Test
    fun an_original_note_uses_its_event_id() {
        assertEquals(original.event.id, noteRowKey(original))
    }

    @Test
    fun the_original_and_its_reposts_get_different_keys() {
        // 元投稿・A のリポスト・B のリポストが同じ一覧に並ぶ（リストのカラム。kind 1/6/16）
        val rows = listOf(
            original,
            original.copy(repostId = "2".repeat(64), repostAt = 200L),
            original.copy(repostId = "3".repeat(64), repostAt = 300L),
        )
        val keys = rows.map(::noteRowKey)
        assertEquals(keys.size, keys.toSet().size, "key が重複している: $keys")
    }

    @Test
    fun a_repost_key_does_not_collide_with_an_event_id() {
        // リポストのイベントと同じ id の行があっても衝突しない
        val repost = original.copy(repostId = "2".repeat(64))
        val other = original.copy(event = original.event.copy(id = "2".repeat(64)))
        assertEquals(2, setOf(noteRowKey(repost), noteRowKey(other)).size)
    }
}
