package app.nostrdeck.model

/**
 * [#1201] 本文の中のリンク（ハッシュタグ・URL・メンション）の色の決め方。
 *
 * 既定のテーマはモノクロ基調で、アクセントが本文とほぼ同じ色（ダークはほぼ白、ライトはほぼ黒）なので、
 * アクセントで出すとリンクが本文と見分けられない。リンクには専用の色を 1 色だけ持つ。
 * カスタムテーマは、アクセントに色味があればそれをリンクにも使い、無彩色に近ければ既定の色を使う。
 * Web の customPalette と同じ値・同じ規則。
 */
object LinkColor {
    /** 既定のダーク・ライトのリンク色（ARGB）。種別色の「引用」と同じ系統の、彩度を抑えた青。 */
    const val DARK: Int = 0xFF8DB6E2.toInt()
    const val LIGHT: Int = 0xFF2C5C90.toInt()

    /** 検索で当たった箇所の下地: リンク色の薄被せのアルファ。 */
    const val WEAK_ALPHA: Float = 0.28f

    /** 色味があるとみなす彩度（HSV の S = (max - min) / max）の下限。 */
    const val CHROMA_MIN: Double = 0.25

    /** [argb] に色味があるか（無彩色 = 白・黒・灰に近い色は false）。 */
    fun isChromatic(argb: Int): Boolean {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        if (max == 0) return false
        return (max - min).toDouble() / max >= CHROMA_MIN
    }

    /** テーマのリンク色。[accent] に色味があればそれ、無ければ背景の明暗（[darkBg]）に合う既定の色。 */
    fun forTheme(accent: Int, darkBg: Boolean): Int =
        if (isChromatic(accent)) accent else if (darkBg) DARK else LIGHT
}
