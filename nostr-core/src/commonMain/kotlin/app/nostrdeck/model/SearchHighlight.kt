package app.nostrdeck.model

/**
 * [#1201] 検索結果で、検索語に当たった箇所を強調するための情報。
 * [words] は検索語（部分一致・大文字小文字を区別しない）、[hashtags] は検索に入れたハッシュタグ（# 無し）。
 */
data class SearchHighlights(val words: List<String> = emptyList(), val hashtags: List<String> = emptyList()) {
    val isEmpty: Boolean get() = words.none { it.isNotBlank() } && hashtags.none { it.isNotBlank() }

    /** 本文中のハッシュタグ [tag]（# 無し）が、検索に入れたハッシュタグと同じか。 */
    fun matchesHashtag(tag: String): Boolean = hashtags.any { it.isNotBlank() && it.equals(tag, ignoreCase = true) }

    companion object {
        /**
         * [text] の中で [words] のどれかに当たる範囲（開始は含み、終了は含まない）。重なる・隣り合う範囲は 1 つにまとめ、
         * 前から順に返す。空・空白だけの語は無視する。照合は元の文字列の上で行う（小文字にした写しの位置を使うと、
         * 小文字化で長さが変わる文字で位置がずれる）。
         */
        fun ranges(text: String, words: List<String>): List<IntRange> {
            if (text.isEmpty()) return emptyList()
            val found = ArrayList<IntRange>()
            for (word in words) {
                val w = word.trim()
                if (w.isEmpty()) continue
                var from = 0
                while (from <= text.length - w.length) {
                    val at = text.indexOf(w, from, ignoreCase = true)
                    if (at < 0) break
                    found.add(at until at + w.length)
                    from = at + w.length
                }
            }
            if (found.isEmpty()) return emptyList()
            found.sortBy { it.first }
            val merged = ArrayList<IntRange>()
            for (r in found) {
                val last = merged.lastOrNull()
                if (last != null && r.first <= last.last + 1) {
                    if (r.last > last.last) merged[merged.size - 1] = last.first..r.last
                } else merged.add(r)
            }
            return merged
        }
    }
}
