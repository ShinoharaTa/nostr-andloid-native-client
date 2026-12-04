package app.nostrdeck.ui

import app.nostrdeck.model.CustomEmoji
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** [#1071] 通知のリアクション絵文字の拡大ダイアログ（自分の絵文字リストに足せるか）。 */
class ReactionEmojiTest {
    private val url = "https://emoji.test/party.png"

    @Test
    fun shortcode_is_taken_only_from_custom_emoji_with_valid_characters() {
        assertEquals("party", reactionEmojiShortcode(":party:", url))
        assertEquals("cat_2-x", reactionEmojiShortcode(" :cat_2-x: ", url))
        // Unicode の絵文字は拡大するだけ
        assertNull(reactionEmojiShortcode("👍", null))
        // 他人のリアクションの文字列なので、NIP-30 で使えない文字を含むものは自分のリストに書かない
        assertNull(reactionEmojiShortcode(":a b:", url))
        assertNull(reactionEmojiShortcode(":a:b:", url))
        assertNull(reactionEmojiShortcode(":ねこ:", url))
        assertNull(reactionEmojiShortcode("::", url))
    }

    @Test
    fun available_needs_the_same_shortcode_and_image() {
        val list = listOf(CustomEmoji("party", url), CustomEmoji("cat", "https://emoji.test/cat.png"))
        assertTrue(isEmojiAvailable("party", url, list))
        // 同じショートコードでも画像が違えば別物（足そうとすると DUPLICATE で止まる）
        assertFalse(isEmojiAvailable("cat", url, list))
        assertFalse(isEmojiAvailable("party", url, emptyList()))
    }
}
