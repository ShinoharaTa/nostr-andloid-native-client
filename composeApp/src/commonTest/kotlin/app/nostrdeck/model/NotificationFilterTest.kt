package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1067] 通知の「フォロー中のみ」。 */
class NotificationFilterTest {
    private fun n(id: String, kind: NotificationKind, actor: String) =
        NotificationUi(id = id, kind = kind, actor = Profile(pubkey = actor, name = actor, handle = ""), createdAt = 0)

    @Test
    fun keeps_only_followed_actors_but_never_drops_dms() {
        val items = listOf(
            n("1", NotificationKind.REACTION, "alice"),
            n("2", NotificationKind.REPLY, "bob"),
            n("3", NotificationKind.ZAP, "carol"),
            n("4", NotificationKind.DM, "dave"),   // DM はもともとフォロー中の会話だけ（#970）なので除かない
            n("5", NotificationKind.YO, "alice"),
            n("6", NotificationKind.MENTION, "eve"),
            n("7", NotificationKind.REPOST, "bob"),
        )
        val kept = NotificationFilter.followingOnly(items, setOf("alice", "bob"))
        assertEquals(listOf("1", "2", "4", "5", "7"), kept.map { it.id })
        assertEquals(listOf("4"), NotificationFilter.followingOnly(items, emptySet()).map { it.id })
    }
}
