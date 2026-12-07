package app.nostrdeck.data

import app.nostrdeck.model.NostrEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [#475][#478] 自分の置換可能イベントを書き換える直前の取り直しの規則と、フォローリストの差分適用。 */
class OwnRefetchTest {

    private val me = "a".repeat(64)
    private val other = "b".repeat(64)
    private fun ev(id: String, kind: Int, at: Long, pubkey: String = me, tags: List<List<String>> = emptyList()) =
        NostrEvent(id = id, pubkey = pubkey, kind = kind, createdAt = at, content = "", tags = tags)
    private val ok: (NostrEvent) -> Boolean = { true }

    // ---- latest ----

    @Test
    fun latest_picks_newest_own_event_of_the_kind() {
        val got = OwnRefetch.latest(
            listOf(ev("old", 3, 100), ev("new", 3, 300), ev("mid", 3, 200)), me, 3, null, ok,
        )
        assertEquals("new", got?.id)
    }

    @Test
    fun latest_ignores_other_authors_and_kinds() {
        val got = OwnRefetch.latest(
            listOf(ev("theirs", 3, 900, pubkey = other), ev("mute", 10000, 800), ev("mine", 3, 100)), me, 3, null, ok,
        )
        assertEquals("mine", got?.id)
    }

    @Test
    fun latest_matches_d_tag_for_addressable_kinds() {
        val pinned = ev("pinned", 30015, 100, tags = listOf(listOf("d", "pinned")))
        val otherSet = ev("other", 30015, 900, tags = listOf(listOf("d", "something")))
        assertEquals("pinned", OwnRefetch.latest(listOf(pinned, otherSet), me, 30015, "pinned", ok)?.id)
    }

    @Test
    fun latest_skips_events_with_bad_signature() {
        // 偽造された新しい版で、手元の正しい版を「古い」と誤判定しない。
        val got = OwnRefetch.latest(
            listOf(ev("forged", 3, 999), ev("real", 3, 100)), me, 3, null,
        ) { it.id != "forged" }
        assertEquals("real", got?.id)
    }

    // ---- outcome ----

    private val w1 = "wss://write1.example"
    private val w2 = "wss://write2.example"
    private val w3 = "wss://write3.example"
    private val indexer = "wss://indexer.example"
    private fun outcome(
        eose: Set<String>, latest: app.nostrdeck.model.NostrEvent? = null, haveLocal: Boolean = false,
        targets: Set<String> = setOf(w1, w2, w3, indexer), write: Set<String> = setOf(w1, w2, w3),
    ) = OwnRefetch.outcome(eose, latest, haveLocal, targets, write)

    @Test
    fun no_eose_and_no_event_is_unreachable() {
        assertIs<OwnRefetch.Result.Unreachable>(outcome(eose = emptySet()))
        assertIs<OwnRefetch.Result.Unreachable>(outcome(eose = emptySet(), haveLocal = true))
    }

    @Test
    fun eose_from_enough_write_relays_without_event_means_the_list_does_not_exist_yet() {
        // 書き込みリレーの半数以上が「無い」と答えた = まだリストを作っていない（新規アカウント）。空から発行してよい。
        val r = outcome(eose = setOf(w1, w2))
        assertIs<OwnRefetch.Result.Reached>(r)
        assertNull(r.latest)
        assertIs<OwnRefetch.Result.Reached>(outcome(eose = setOf(w1, w2, w3, indexer)))
    }

    @Test
    fun one_slow_relay_out_of_two_does_not_block_a_new_account() {
        // 既定の構成は書き込みリレーが 2 つ。片方が遅い・落ちているだけで最初のフォローを止めない。
        assertIs<OwnRefetch.Result.Reached>(outcome(eose = setOf(w1), targets = setOf(w1, w2, indexer), write = setOf(w1, w2)))
        assertIs<OwnRefetch.Result.Reached>(outcome(eose = setOf(w2, indexer), targets = setOf(w1, w2, indexer), write = setOf(w1, w2)))
        // 4 つなら 2 つ
        val w4 = "wss://write4.example"
        val four = setOf(w1, w2, w3, w4)
        assertIs<OwnRefetch.Result.Unreachable>(outcome(eose = setOf(w1), targets = four, write = four))
        assertIs<OwnRefetch.Result.Reached>(outcome(eose = setOf(w1, w3), targets = four, write = four))
    }

    @Test
    fun without_a_local_version_an_answer_from_relays_that_do_not_hold_my_lists_is_not_enough() {
        // [#1108] ログイン直後・キャッシュ消去直後。インデクサだけ、または書き込みリレーの半数未満しか応答していない。
        // ここで「無い」と決めると、フォロー 1 人だけの kind:3 を発行してリレー上のリストを上書きする。
        assertIs<OwnRefetch.Result.Unreachable>(outcome(eose = setOf(indexer)))
        assertIs<OwnRefetch.Result.Unreachable>(outcome(eose = setOf(w1, indexer)))
        // 書き込みリレーが応答していなければ、インデクサが応答していても足りない
        assertIs<OwnRefetch.Result.Unreachable>(outcome(eose = setOf(indexer), targets = setOf(w1, w2, indexer), write = setOf(w1, w2)))
        assertIs<OwnRefetch.Result.Unreachable>(outcome(eose = setOf(indexer), targets = setOf(w1, indexer), write = setOf(w1)))
        assertIs<OwnRefetch.Result.Reached>(outcome(eose = setOf(w1), targets = setOf(w1, indexer), write = setOf(w1)))
        // 書き込みリレーが 1 つも無ければ、聞いたリレーの半数以上
        assertIs<OwnRefetch.Result.Unreachable>(outcome(eose = setOf(w1), targets = setOf(w1, w2, w3), write = emptySet()))
        assertIs<OwnRefetch.Result.Reached>(outcome(eose = setOf(w1, w2), targets = setOf(w1, w2, w3), write = emptySet()))
    }

    @Test
    fun with_a_local_version_any_answer_is_enough() {
        // 手元に版があれば、今までどおり 1 つの応答で進める（手元の版を土台にする）
        val r = outcome(eose = setOf(indexer), haveLocal = true)
        assertIs<OwnRefetch.Result.Reached>(r)
        assertNull(r.latest)
    }

    @Test
    fun an_event_counts_as_a_response_even_before_eose() {
        val e = ev("e", 3, 100)
        assertEquals(OwnRefetch.Result.Reached(e), outcome(eose = emptySet(), latest = e))
        assertEquals(OwnRefetch.Result.Reached(e), outcome(eose = setOf(indexer), latest = e))
    }

    // ---- isStale ----

    @Test
    fun stale_only_when_a_newer_version_exists() {
        assertTrue(OwnRefetch.isStale(ev("e", 10030, 200), basedOnAt = 100))
        assertFalse(OwnRefetch.isStale(ev("e", 10030, 100), basedOnAt = 100))   // 編集の土台そのもの
        assertFalse(OwnRefetch.isStale(ev("e", 10030, 50), basedOnAt = 100))
        assertFalse(OwnRefetch.isStale(null, basedOnAt = 100))
    }

    // ---- ContactListEdit ----

    private val relay = "wss://relay.example"
    private val base = listOf(
        listOf("p", other, relay, "bob"),     // 他クライアントが付けたリレーヒントとペットネーム
        listOf("t", "nostr"),
        listOf("p", "c".repeat(64)),
    )

    @Test
    fun follow_appends_p_tag_and_keeps_everything_else() {
        val pk = "d".repeat(64)
        assertEquals(base + listOf(listOf("p", pk)), ContactListEdit.follow(base, pk))
    }

    @Test
    fun follow_already_followed_is_noop() {
        assertNull(ContactListEdit.follow(base, other))
    }

    @Test
    fun unfollow_removes_only_that_pubkey() {
        assertEquals(listOf(listOf("t", "nostr"), listOf("p", "c".repeat(64))), ContactListEdit.unfollow(base, other))
    }

    @Test
    fun unfollow_not_followed_is_noop() {
        assertNull(ContactListEdit.unfollow(base, "d".repeat(64)))
    }

    @Test
    fun follow_from_empty_list() {
        // 応答はあったが kind:3 が無い（新規アカウント）ときだけ、空から作る。
        assertEquals(listOf(listOf("p", other)), ContactListEdit.follow(emptyList(), other))
    }

    @Test
    fun follows_reads_p_tags_without_duplicates() {
        assertEquals(listOf(other, "c".repeat(64)), ContactListEdit.follows(base + listOf(listOf("p", other))))
    }
}
