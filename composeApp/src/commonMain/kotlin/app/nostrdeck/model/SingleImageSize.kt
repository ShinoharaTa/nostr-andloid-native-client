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

    /** imeta の dim と実際の画像の縦横比がこれ以上ずれていたら、実際の方を使う（EXIF の回転を考えていない dim など）。 */
    const val DIM_MISMATCH = 0.1f

    /**
     * 枠の縦横比。読み込めた画像の比（[loaded]）を優先し、まだなら imeta の dim の比（[dim]）。
     * dim の比が実際と少しずれているだけ（丸め・プロキシの縮小）なら dim のまま（高さを動かさない）。
     */
    fun ratio(dim: Float?, loaded: Float?): Float? = when {
        loaded == null -> dim
        dim == null -> loaded
        kotlin.math.abs(loaded / dim - 1f) > DIM_MISMATCH -> loaded
        else -> dim
    }

    fun of(maxWidth: Float, ratio: Float, maxHeight: Float = MAX_HEIGHT_DP, minSide: Float = MIN_SIDE_DP): Pair<Float, Float> {
        val r = if (ratio > 0f && ratio.isFinite()) ratio else 1f
        val width = minOf(maxWidth, maxHeight * r)
        val height = width / r
        return width.coerceIn(minOf(minSide, maxWidth), maxWidth) to height.coerceIn(minSide, maxHeight)
    }
}
