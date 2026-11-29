package app.nostrdeck.model

/**
 * [#1036] 本文の言語による絞り込み（[ReqFilter.lang]）。
 *
 * 「日本語」は rabbit の日本語カラムと同じく、**かなを 1 文字でも含むか**で見る
 * （`[\p{sc=Hiragana}\p{sc=Katakana}ー]`）。漢字だけの投稿は中国語と区別できないので含めない。
 */
object ContentLang {
    /** 日本語（ひらがな・カタカナ・長音を含む投稿）。 */
    const val JA = "ja"

    /**
     * かなの範囲（[first]..[last] の組）。Web（columnRequest.ts の KANA）と同じにすること。
     *  - ひらがな: ぁ〜ゖ、ゝゞゟ
     *  - カタカナ: ァ〜ヺ、ー（長音）ヽヾヿ、小書き（ㇰ〜ㇿ）、半角（ｦ〜ﾝ。ｰ を含む）
     * 中黒（・）と濁点・半濁点の単独の記号（゛゜）は、ほかの言語の文にも出るので入れない。
     */
    private val KANA_RANGES: List<CharRange> = listOf(
        '\u3041'..'\u3096', '\u309D'..'\u309F',
        '\u30A1'..'\u30FA', '\u30FC'..'\u30FF',
        '\u31F0'..'\u31FF', '\uFF66'..'\uFF9D',
    )

    /**
     * SQLite の GLOB で「かなを含む」を引くパターン（`*[ぁ-ゖ…]*`）。[KANA_RANGES] から作るので食い違わない。
     * GLOB の文字クラスは UTF-8 のコードポイントで範囲を比べる。
     */
    val KANA_GLOB: String = KANA_RANGES.joinToString("", prefix = "*[", postfix = "]*") { "${it.first}-${it.last}" }

    /** [text] にかな（ひらがな・カタカナ・長音）が 1 文字でもあるか。 */
    fun hasKana(text: String): Boolean = text.any { c -> KANA_RANGES.any { c in it } }

    /** [lang] の条件に [text] が合うか。知らない言語コードは絞り込まない（新しい版で足された値を古い版が空にしない）。 */
    fun matches(lang: String?, text: String): Boolean = when (lang) {
        JA -> hasKana(text)
        else -> true
    }
}
