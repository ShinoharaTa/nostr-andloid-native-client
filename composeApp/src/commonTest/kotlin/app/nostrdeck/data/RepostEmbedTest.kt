package app.nostrdeck.data

import app.nostrdeck.model.NostrEvent
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** [#1100] リポストに埋め込まれた元イベントを取り込んでよい形か。 */
class RepostEmbedTest {
    private val a = "a".repeat(64)
    private val b = "b".repeat(64)
    private fun ev(id: String, kind: Int, tags: List<List<String>> = emptyList()) =
        NostrEvent(id, a, kind, 1_700_000_000, "", tags, "0".repeat(128))
    private fun repost(kind: Int, target: String?) =
        NostrEvent("r".repeat(64), b, kind, 1_700_000_100, "", listOfNotNull(target?.let { listOf("e", it) }, listOf("p", a)), "")

    @Test
    fun a_kind6_repost_may_embed_only_the_kind1_note_it_points_to() {
        val id = "1".repeat(64)
        assertTrue(RepostEmbed.acceptable(repost(6, id), ev(id, 1)))
        // e タグと違う id（別のイベントを紛れ込ませる）
        assertFalse(RepostEmbed.acceptable(repost(6, "2".repeat(64)), ev(id, 1)))
        // e タグが無い
        assertFalse(RepostEmbed.acceptable(repost(6, null), ev(id, 1)))
        // kind:6 に kind:1 以外
        assertFalse(RepostEmbed.acceptable(repost(6, id), ev(id, 14)))
        assertFalse(RepostEmbed.acceptable(repost(6, id), ev(id, 30023)))
    }

    @Test
    fun a_generic_repost_may_embed_ordinary_and_addressable_kinds() {
        val id = "1".repeat(64)
        for (kind in listOf(1, 20, 21, 42, 1111, 9802, 30023, 30311)) {
            assertTrue(RepostEmbed.acceptable(repost(16, id), ev(id, kind)), "kind $kind")
        }
    }

    @Test
    fun private_kinds_lists_deletions_and_nested_reposts_are_never_taken() {
        val id = "1".repeat(64)
        // DM（4 / 14 / 15）・seal・gift wrap、プロフィール・フォロー、削除、リアクション、リポストの入れ子、置き換え可能なリスト類、一時イベント
        for (kind in listOf(4, 13, 14, 15, 1059, 1060, 0, 3, 5, 7, 6, 16, 10000, 10002, 10003, 20000, 24133)) {
            assertFalse(RepostEmbed.acceptable(repost(16, id), ev(id, kind)), "kind $kind")
        }
        // リポスト以外のイベントからは取り込まない
        assertFalse(RepostEmbed.acceptable(repost(1, id), ev(id, 1)))
    }
}
