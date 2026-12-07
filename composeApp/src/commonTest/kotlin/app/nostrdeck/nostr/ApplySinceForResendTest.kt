package app.nostrdeck.nostr

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [#365] 再接続時の since 差し込み（applySinceForResend）の仕様を固定する。 */
class ApplySinceForResendTest {

    private val stream = Filter(kinds = listOf(1), limit = 100)

    @Test
    fun 受信済みがあればsinceをマージン付きで差し込む() {
        val out = applySinceForResend(listOf(stream), lastEventAt = 1_000_000, marginSec = 60)
        assertEquals(999_940L, out.single().since)
        assertEquals(100, out.single().limit)   // limit は安全上限として残す
    }

    @Test
    fun 受信記録が無ければ従来どおり全量() {
        val out = applySinceForResend(listOf(stream), lastEventAt = null)
        assertEquals(listOf(stream), out)
    }

    @Test
    fun 明示されたsinceやuntilは上書きしない() {
        val pinned = Filter(kinds = listOf(1), since = 123L)
        val ranged = Filter(kinds = listOf(1), until = 456L)
        val out = applySinceForResend(listOf(pinned, ranged, stream), lastEventAt = 1_000_000, marginSec = 60)
        assertEquals(123L, out[0].since)
        assertEquals(456L, out[1].until)
        assertEquals(null, out[1].since)
        assertEquals(999_940L, out[2].since)
    }

    @Test
    fun マージンが受信時刻を上回っても負にならない() {
        val out = applySinceForResend(listOf(stream), lastEventAt = 30, marginSec = 60)
        assertEquals(0L, out.single().since)
    }

    // [#547] gift wrap は created_at が最大2日過去へずらされるので、最終受信の直前で切ると取りこぼす。
    @Test
    fun kind1059を含むフィルタはsinceを2日余分に下げる() {
        val giftWrap = Filter(kinds = listOf(1059), pTags = listOf("me"))
        val mixed = Filter(kinds = listOf(4, 1059), pTags = listOf("me"))
        val legacyDm = Filter(kinds = listOf(4), pTags = listOf("me"))
        val out = applySinceForResend(listOf(giftWrap, mixed, legacyDm), lastEventAt = 1_000_000, marginSec = 60)
        assertEquals(999_940L - GIFT_WRAP_SINCE_SLACK_SEC, out[0].since)
        assertEquals(999_940L - GIFT_WRAP_SINCE_SLACK_SEC, out[1].since)
        assertEquals(999_940L, out[2].since)   // kind:4 は created_at が実時刻なので差分のまま
    }

    @Test
    fun 切断後に送られたDMのwrapはsinceより新しい() {
        // 最終受信（t0）の後に切断し、t0 以降に送られた DM の wrap は最大2日過去の created_at を持ちうる。
        val t0 = 1_000_000L
        val worstWrap = t0 - 2 * 86_400L
        val since = applySinceForResend(listOf(Filter(kinds = listOf(1059))), lastEventAt = t0).single().since!!
        assertTrue(worstWrap >= since)
    }

    @Test
    fun kind1059のsinceも負にならない() {
        val out = applySinceForResend(listOf(Filter(kinds = listOf(1059))), lastEventAt = 30, marginSec = 60)
        assertEquals(0L, out.single().since)
    }

    // ---- [#1107] 1 人の置き換え可能な 1 種類の「最新版」だけを聞く購読 ----

    private val me = "a".repeat(64)

    @Test
    fun 自分のフォローリストのような最新版の購読は_受け取った版より新しいものだけを聞く() {
        // マージンを引くと、受け取り済みの版そのものが条件に合い、再接続のたびに丸ごと返ってくる
        val contacts = Filter(kinds = listOf(3), authors = listOf(me), limit = 1)
        val out = applySinceForResend(listOf(contacts), lastEventAt = 1_000_000, marginSec = 60)
        assertEquals(1_000_001L, out.single().since)
        assertEquals(1, out.single().limit)
        for (kind in listOf(0, 10000, 10002, 10003, 10030, 10050, 19999)) {
            val f = Filter(kinds = listOf(kind), authors = listOf(me))
            assertEquals(1_000_001L, applySinceForResend(listOf(f), 1_000_000, 60).single().since, "kind $kind")
        }
    }

    @Test
    fun 最新版の購読でも_受信記録が無ければ全量() {
        val contacts = Filter(kinds = listOf(3), authors = listOf(me), limit = 1)
        assertEquals(listOf(contacts), applySinceForResend(listOf(contacts), lastEventAt = null))
    }

    @Test
    fun 条件が広い購読は_今までどおりマージン付き() {
        fun since(vararg f: Filter) = applySinceForResend(f.toList(), 1_000_000, 60).map { it.since }
        // 置き換え可能でない種類・複数の種類・複数の作者・作者なし・タグ付き
        assertEquals(listOf<Long?>(999_940), since(Filter(kinds = listOf(1), authors = listOf(me))))
        assertEquals(listOf<Long?>(999_940), since(Filter(kinds = listOf(3, 10002), authors = listOf(me))))
        assertEquals(listOf<Long?>(999_940), since(Filter(kinds = listOf(0), authors = listOf(me, "b".repeat(64)))))
        assertEquals(listOf<Long?>(999_940), since(Filter(kinds = listOf(0))))
        assertEquals(listOf<Long?>(999_940), since(Filter(kinds = listOf(10002), authors = listOf(me), pTags = listOf(me))))
        // addressable（30000 番台）は d が複数ありうるので対象外
        assertEquals(listOf<Long?>(999_940), since(Filter(kinds = listOf(30078), authors = listOf(me))))
        // 1 つの購読に複数のフィルタ: 受信記録は購読単位なので、片方の時刻でもう片方を絞らない
        assertEquals(
            listOf<Long?>(999_940, 999_940),
            since(Filter(kinds = listOf(3), authors = listOf(me)), Filter(kinds = listOf(10000), authors = listOf(me))),
        )
    }

    @Test
    fun 置き換え可能な種類の判定() {
        for (kind in listOf(0, 3, 10000, 19999)) assertTrue(isReplaceableKind(kind), "kind $kind")
        for (kind in listOf(1, 4, 7, 9999, 20000, 30000, 30078)) assertTrue(!isReplaceableKind(kind), "kind $kind")
    }
}
