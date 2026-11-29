package app.nostrdeck.model

/**
 * [#1040] ニックネーム（相手に自分だけの呼び名を付ける）。
 *
 * 他の人には見えないよう、自分宛てに NIP-44 で暗号化して kind:30078（NIP-78）に保存する（非公開ミュートと同じ考え方）。
 * 平文は NIP-51 の非公開リストと同じく**タグの配列の JSON**で、1 人 = NIP-02 の p タグと同じ並び
 * `["p", <公開鍵>, <リレー（空）>, <ニックネーム>]`。ここではその「タグの配列」だけを扱う（暗号化は Repository）。
 */
object Nicknames {
    const val KIND = 30078
    /** NIP-78 の d タグ（Web と同じ値。変えると互いに読めなくなる）。 */
    const val D_TAG = "app.nostrdeck:nicknames"
    /** ニックネームの長さの上限（文字数）。見出しに 1 行で収まる程度。 */
    const val MAX_LENGTH = 30

    private val HEX64 = Regex("^[0-9a-f]{64}$")

    /** 入力を整える: 改行などの空白は 1 つの空白にし、前後を落とし、長さを切る。空なら null（= 付けない）。 */
    fun clean(raw: String?): String? =
        raw?.replace(Regex("\\s+"), " ")?.trim()?.take(MAX_LENGTH)?.trim()?.ifEmpty { null }

    /** タグの配列 → 公開鍵 → ニックネーム。同じ人が複数あれば後ろを採る。形の違うタグは読み飛ばす。 */
    fun fromTags(tags: List<List<String>>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (t in tags) {
            if (t.size < 4 || t[0] != "p") continue
            val pubkey = t[1].lowercase()
            val name = clean(t[3]) ?: continue
            if (HEX64.matches(pubkey)) out[pubkey] = name
        }
        return out
    }

    /**
     * [pubkey] のニックネームを [nickname] にしたタグの配列を返す（null・空なら消す）。
     * その人の p タグだけを差し替え、ほかのタグ（知らないタグを含む）は順序ごと残す。変わらなければ null。
     */
    fun edit(tags: List<List<String>>, pubkey: String, nickname: String?): List<List<String>>? {
        val key = pubkey.lowercase()
        val name = clean(nickname)
        if (fromTags(tags)[key] == name) return null
        val rest = tags.filterNot { it.size >= 2 && it[0] == "p" && it[1].lowercase() == key }
        return if (name == null) rest else rest + listOf(listOf("p", key, "", name))
    }
}
