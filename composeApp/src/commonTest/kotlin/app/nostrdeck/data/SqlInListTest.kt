package app.nostrdeck.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** [#1122] IN リストを上限以下に分けて引き、結果を合成する。 */
class SqlInListTest {

    private data class Row(val id: String, val at: Long)

    @Test
    fun up_to_the_chunk_size_is_queried_once_as_is() {
        val values = (1..SqlInList.CHUNK).map { "v$it" }
        assertEquals(1, SqlInList.chunks(values).size)
        assertSame(values, SqlInList.chunks(values).single())
        var calls = 0
        val merged = SqlInList.list(values, merge = { error("1 回で済むときは合成しない") }) { part -> calls++; part }
        assertEquals(1, calls)
        assertEquals(values, merged)
    }

    @Test
    fun more_than_the_chunk_size_is_split_and_every_chunk_is_below_999() {
        val values = (1..2_001).map { "v$it" } + listOf("v1", "v2")   // 重なりは 1 回だけ渡す
        val parts = SqlInList.chunks(values)
        assertEquals(3, parts.size)
        assertEquals(true, parts.all { it.size <= SqlInList.CHUNK && it.size < 999 })
        assertEquals(values.distinct(), parts.flatten())
    }

    @Test
    fun newest_first_takes_the_overall_top_n_from_each_chunks_top_n() {
        // 塊ごとに新しい順の上位 3 件が返る（SQL の LIMIT 3）。合わせた上位 3 件が全体の上位 3 件になる
        val all = (1..2_000).map { Row("r$it", it.toLong()) }
        val byValue = all.associateBy { it.id }
        val ids = all.map { it.id }.shuffled()
        val merged = SqlInList.list(ids, SqlInList.newestFirst<Row>(3, { it.id }, { it.at })) { part ->
            part.mapNotNull { byValue[it] }.sortedByDescending { it.at }.take(3)
        }
        assertEquals(listOf("r2000", "r1999", "r1998"), merged.map { it.id })
    }

    @Test
    fun rows_matched_by_another_condition_in_every_chunk_appear_once() {
        // 「本文が当たる OR 著者が入っている」文では、本文で当たった行がどの塊からも返る
        val shared = Row("shared", 5)
        val merged = SqlInList.list((1..1_000).map { "a$it" }, SqlInList.newestFirst<Row>(10, { it.id }, { it.at })) { part ->
            listOf(shared, Row(part.first(), 1))
        }
        assertEquals(listOf("shared", "a1", "a901"), merged.map { it.id })
    }

    @Test
    fun oldest_first_sorts_the_merged_rows_ascending() {
        val merged = SqlInList.list((1..1_000).map { "a$it" }, SqlInList.oldestFirst<Row>({ it.id }, { it.at })) { part ->
            listOf(Row(part.first(), if (part.first() == "a1") 10 else 2))
        }
        assertEquals(listOf("a901", "a1"), merged.map { it.id })
    }
}
