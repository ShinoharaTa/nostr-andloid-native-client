package app.nostrdeck.data

import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1084] リレーヒント付きの取得で、どのリレーにどの id を聞くか。 */
class HintFetchPlannerTest {

    private val read = setOf("wss://read.example")
    private val a = "wss://a.example"
    private val b = "wss://b.example"

    @Test
    fun asks_each_relay_for_its_ids_once() {
        val p = HintFetchPlanner()
        val first = p.plan(
            listOf("id1" to listOf(a), "id2" to listOf(a, b), "id1" to listOf(a)),
            listRelays = read, connected = read, openSlots = 16,
        )
        assertEquals(mapOf(a to listOf("id1", "id2"), b to listOf("id2")), first)
        // フィードを組み直すたびに同じ要求が来る。聞くものが無ければ何も返さない（つながない）。
        assertEquals(emptyMap(), p.plan(listOf("id1" to listOf(a), "id2" to listOf(a, b)), read, read, 16))
        // 新しい id だけを聞く。
        assertEquals(mapOf(a to listOf("id3")), p.plan(listOf("id1" to listOf(a), "id3" to listOf(a)), read, read, 16))
    }

    @Test
    fun skips_own_read_relays() {
        // 読み込みリレーは全リレー向けの REQ で聞いているので、ここでは聞かない。
        val p = HintFetchPlanner()
        assertEquals(emptyMap(), p.plan(listOf("id1" to listOf("wss://read.example")), read, read, 16))
    }

    @Test
    fun respects_the_connection_cap_and_retries_later() {
        val p = HintFetchPlanner()
        // 空きは 1 本。つながっているリレー（b）は数に入れない。
        val plan = p.plan(
            listOf("id1" to listOf(a), "id2" to listOf("wss://c.example"), "id3" to listOf(b), "id4" to listOf(a)),
            listRelays = read, connected = read + b, openSlots = 1,
        )
        assertEquals(mapOf(a to listOf("id1", "id4"), b to listOf("id3")), plan)
        // あふれた分は聞いたことにしない。空きができたら聞く。
        assertEquals(
            mapOf("wss://c.example" to listOf("id2")),
            p.plan(listOf("id2" to listOf("wss://c.example")), read, read, openSlots = 1),
        )
        assertEquals(emptyMap(), p.plan(listOf("id9" to listOf("wss://d.example")), read, read, openSlots = 0))
    }

    @Test
    fun forgets_the_oldest_pairs_beyond_the_cap() {
        val p = HintFetchPlanner(rememberCap = 2)
        p.plan(listOf("id1" to listOf(a), "id2" to listOf(a), "id3" to listOf(a)), read, read, 16)
        // 覚えているのは新しい 2 件。古い id1 は聞き直すことがある（上限は記憶の量を抑えるためのもの）。
        assertEquals(mapOf(a to listOf("id1")), p.plan(listOf("id1" to listOf(a), "id3" to listOf(a)), read, read, 16))
    }
}
