package app.nostrdeck.ui

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1117] チャットの入力欄は送信と同時に空にするので、送れなかった文（署名の拒否・時間切れなど）は戻す。
 */
class UnsentTextTest {
    @Test
    fun the_unsent_text_comes_back_to_an_empty_field() {
        assertEquals("hello", restoreUnsentText("", "hello"))
        assertEquals("hello", restoreUnsentText("  ", "hello"))
    }

    @Test
    fun text_typed_while_waiting_is_kept_after_the_unsent_text() {
        assertEquals("hello\nnext", restoreUnsentText("next", "hello"))
    }

    @Test
    fun nothing_to_restore_leaves_the_field_as_is() {
        assertEquals("next", restoreUnsentText("next", ""))
    }
}
