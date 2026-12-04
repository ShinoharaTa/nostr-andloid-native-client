package app.nostrdeck.model

/**
 * [#1069] 画像 1 枚の投稿の表示枠。画像の縦横比どおりの枠に全体を収める（切り抜かない）。
 * 幅は [maxWidth]（カラムの幅）まで、高さは [maxHeight] まで。縦長の画像は高さに合わせて幅が細くなる。
 * 極端に細い・平たい画像でも押せるよう、各辺は [minSide] より小さくしない（はみ出た分は余白で、画像は全体を出す）。
 *
 * @param ratio 幅 / 高さ（0 以下は 1 として扱う）
 * @return 幅と高さ（[maxWidth] などと同じ単位）
 */
object SingleImageSize {
    const val MAX_HEIGHT_DP = 420f
    const val MIN_SIDE_DP = 64f

    fun of(maxWidth: Float, ratio: Float, maxHeight: Float = MAX_HEIGHT_DP, minSide: Float = MIN_SIDE_DP): Pair<Float, Float> {
        val r = if (ratio > 0f && ratio.isFinite()) ratio else 1f
        val width = minOf(maxWidth, maxHeight * r)
        val height = width / r
        return width.coerceIn(minOf(minSide, maxWidth), maxWidth) to height.coerceIn(minSide, maxHeight)
    }
}
