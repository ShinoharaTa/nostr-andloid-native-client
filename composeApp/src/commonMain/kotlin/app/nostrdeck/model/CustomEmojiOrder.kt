package app.nostrdeck.model

/**
 * [#1049] ピッカーに並べる自分のカスタム絵文字の順番。**並べ替えない**（絵文字リストに書かれた順）。
 *
 * 自分の絵文字リスト（NIP-51 kind:10030）のタグを上から順に見て、
 *  - `emoji` タグはその位置に 1 つ
 *  - `a` タグ（`30030:<pubkey>:<d>` = 絵文字セット）はその位置に、セットの絵文字をセットの中の順で
 * 並べる。同じショートコードが 2 回出てきたら先にあるものを使う（Web の `customEmojisFrom` と同じ）。
 * ここは純関数だけ。セットの取得・保存・custom_emoji 表の更新は EventRepository 側。
 */
object CustomEmojiOrder {
    const val SET_KIND = 30030

    /** [emojis] = 並べた結果。[missing] = 参照しているのにまだ届いていないセットがある。 */
    data class Result(val emojis: List<CustomEmoji>, val missing: Boolean)

    /** `a` タグが絵文字セットを指していればその座標（`30030:<pubkey>:<d>`）。pubkey が空なら null。 */
    fun setCoordOf(tag: List<String>): String? {
        if (tag.size < 2 || tag[0] != "a" || !tag[1].startsWith("$SET_KIND:")) return null
        val pubkey = tag[1].split(":").getOrNull(1)
        return if (pubkey.isNullOrBlank()) null else tag[1]
    }

    /** リストが参照している絵文字セットの座標（タグの順。同じものは 1 回）。 */
    fun setCoords(listTags: List<List<String>>): List<String> = listTags.mapNotNull(::setCoordOf).distinct()

    /** 絵文字セット（kind:30030）の座標。d は ":" を含んでよい。 */
    fun coordOf(pubkey: String, dTag: String): String = "$SET_KIND:$pubkey:$dTag"

    /** 座標から作者と d（d は ":" を含んでよい）。 */
    fun authorAndD(coord: String): Pair<String, String>? {
        val parts = coord.split(":")
        if (parts.size < 3 || parts[1].isBlank()) return null
        return parts[1] to parts.drop(2).joinToString(":")
    }

    /** リストのタグ [listTags] と、届いているセット [sets]（座標 → セットの絵文字。セットの中の順）から並べる。 */
    fun build(listTags: List<List<String>>, sets: Map<String, List<CustomEmoji>>): Result {
        val seen = HashSet<String>()
        val out = ArrayList<CustomEmoji>()
        var missing = false
        fun add(e: CustomEmoji) { if (seen.add(e.shortcode)) out.add(e) }
        for (tag in listTags) {
            if (EmojiListEdit.isListed(tag)) { add(CustomEmoji(tag[1], tag[2])); continue }
            val coord = setCoordOf(tag) ?: continue
            val set = sets[coord]
            if (set == null) missing = true else set.forEach(::add)
        }
        return Result(out, missing)
    }
}
