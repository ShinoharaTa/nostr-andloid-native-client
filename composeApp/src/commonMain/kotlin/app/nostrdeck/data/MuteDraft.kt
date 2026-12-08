package app.nostrdeck.data

import app.nostrdeck.model.MuteCategory
import app.nostrdeck.model.MuteEntry

/**
 * [#1123] 設定 > ミュートの下書きと、ミュートリスト（kind:10000）の版の扱い。純関数だけを置く。
 *
 * 下書きは「下書きを作った時点の版（[base]）」から、利用者が変えたところだけを持つ。保存の直前やほかの版が届いたときは、
 * 変えたところだけを最新の版へ当て直す（[rebase]）。下書きを丸ごと出し直すと、編集中に足したミュートワードや
 * ほかの端末での変更が消える。
 */
internal object MuteDraft {
    private fun MuteEntry.key() = category to value
    private fun MuteEntry.flags() = isPublic to isPrivate

    /**
     * [draft] のうち [base] から変えた項目（公開・非公開の別が変わった、足した）だけを [latest] へ当てる。
     * 変えていない項目は [latest] のまま（ほかで外したものは外れたまま、足したものは残る）。
     * 同じ項目をほかでも変えていたら、利用者が画面で選んだ方（[draft]）を優先する。
     * 両方外した項目（解除予定）も残す（画面で戻せるように。発行のときに外れる）。
     * 並びは [latest] の順、そのあとに [latest] に無い項目を [draft] の順で。
     */
    fun rebase(base: List<MuteEntry>, draft: List<MuteEntry>, latest: List<MuteEntry>): List<MuteEntry> {
        val baseFlags = base.associate { it.key() to it.flags() }
        val changed = draft.filter { (baseFlags[it.key()] ?: (false to false)) != it.flags() }.associateBy { it.key() }
        val result = latest.map { changed[it.key()] ?: it }
        val latestKeys = latest.mapTo(HashSet()) { it.key() }
        return result + changed.values.filter { it.key() !in latestKeys }
    }

    /**
     * [draft] で新しくブロック（公開の `p`）にした人。[base] で公開だった人は含めない。
     * 開発者への知らせ（⋯ のブロックと同じ）に使う。
     */
    fun newlyBlocked(base: List<MuteEntry>, draft: List<MuteEntry>): List<String> {
        val before = base.filter { it.category == MuteCategory.USER && it.isPublic }.mapTo(HashSet()) { it.value }
        return draft.filter { it.category == MuteCategory.USER && it.isPublic && it.value !in before }.map { it.value }
    }

    /**
     * 復号を終えた版（created_at = [incomingAt]）を手元に反映してよいか。手元の版（[currentAt]。無ければ null）より
     * 新しいときだけ。版ごとの復号は並べて走るので、古い版の復号があとに終わることがある（外部署名では特に）。
     * そのまま反映すると新しい版を古い版で上書きし、取り直しが「手元が最新に追いつかない」まま保存できなくなる。
     */
    fun shouldApply(currentAt: Long?, incomingAt: Long): Boolean = currentAt == null || incomingAt > currentAt
}
