package app.nostrdeck.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** [#1132] 削除リクエストの判定（先に届いた kind:5 の鍵・addressable の d）。 */
class DeletionRequestsTest {

    private val id = "a".repeat(64)
    private val alice = "1".repeat(64)
    private val mallory = "2".repeat(64)

    @Test
    fun pending_key_depends_on_the_requester_and_never_equals_an_event_id() {
        assertNotEquals(DeletionRequests.pendingKey(id, alice), DeletionRequests.pendingKey(id, mallory))
        assertNotEquals(id, DeletionRequests.pendingKey(id, alice))
        assertFalse(DeletionRequests.isEventId(DeletionRequests.pendingKey(id, alice)))
    }

    @Test
    fun only_event_id_shaped_values_are_remembered() {
        assertTrue(DeletionRequests.isEventId(id))
        assertFalse(DeletionRequests.isEventId("A".repeat(64)))
        assertFalse(DeletionRequests.isEventId("a".repeat(63)))
        assertFalse(DeletionRequests.isEventId("$id:$alice"))
        assertFalse(DeletionRequests.isEventId(""))
    }

    @Test
    fun d_tag_is_the_first_d_value_or_empty() {
        assertEquals("x", DeletionRequests.dTagOf(listOf(listOf("title", "t"), listOf("d", "x"), listOf("d", "y"))))
        assertEquals("", DeletionRequests.dTagOf(listOf(listOf("title", "t"))))
        assertEquals("", DeletionRequests.dTagOf(listOf(listOf("d"))))
        assertEquals("a:b", DeletionRequests.dTagOf(listOf(listOf("d", "a:b"))))
    }
}
