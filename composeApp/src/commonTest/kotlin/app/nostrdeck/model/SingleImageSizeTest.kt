package app.nostrdeck.model

import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1069] 画像 1 枚の表示枠（切り抜かず、縦横比どおり。幅はカラムまで・高さは 420 まで）。 */
class SingleImageSizeTest {
    @Test
    fun wide_images_fill_the_column_width() {
        assertEquals(400f to 200f, SingleImageSize.of(maxWidth = 400f, ratio = 2f))
        // 横に長すぎても切り抜かない（以前は縦横比を 2 に丸めて切り抜いていた）
        assertEquals(400f to 100f, SingleImageSize.of(maxWidth = 400f, ratio = 4f))
    }

    @Test
    fun tall_images_are_capped_at_420_and_get_narrower() {
        assertEquals(315f to 420f, SingleImageSize.of(maxWidth = 400f, ratio = 0.75f))
        assertEquals(210f to 420f, SingleImageSize.of(maxWidth = 400f, ratio = 0.5f))
        // 正方形は幅いっぱいでも 420 を超えなければそのまま
        assertEquals(400f to 400f, SingleImageSize.of(maxWidth = 400f, ratio = 1f))
        assertEquals(420f to 420f, SingleImageSize.of(maxWidth = 800f, ratio = 1f))
    }

    @Test
    fun extreme_ratios_keep_a_tappable_minimum() {
        // 極端に細い・平たい画像も、各辺 64 より小さくしない（画像は Fit で全体を出す）
        assertEquals(64f to 420f, SingleImageSize.of(maxWidth = 400f, ratio = 0.05f))
        assertEquals(400f to 64f, SingleImageSize.of(maxWidth = 400f, ratio = 20f))
        // 縦横比が分からない値は正方形として扱う
        assertEquals(400f to 400f, SingleImageSize.of(maxWidth = 400f, ratio = 0f))
    }
}
