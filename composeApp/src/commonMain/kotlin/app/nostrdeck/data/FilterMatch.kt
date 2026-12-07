package app.nostrdeck.data

import app.nostrdeck.model.NostrEvent
import app.nostrdeck.nostr.Filter

/**
 * [#1101] リレーが送ってきたイベントが、こちらが頼んだフィルタに合っているかの確認（純関数）。
 *
 * リレーは `["EVENT", <subId>, <event>]` で何でも送ってこられる。頼んだ購読の id を付けていても、中身がフィルタに
 * 合っているとは限らない。投稿に書かれたリレーヒントでつないだ先（誰でも用意できる）が、ids を 1 件頼んだ購読に
 * 自分宛ての kind:1059 やスパムを流し込めないよう、取り込む前に見る。
 *
 * 見るのは、手元で確実に判定できる条件だけ: ids / authors / kinds / #e / #p / #d / #t。
 * since / until / limit / search（NIP-50。リレー側の全文検索）は見ない（合わないものを落とすためではなく、
 * 明らかに頼んでいないものを落とすための確認なので、判定できない条件は通す）。
 */
object FilterMatch {
    fun matches(filter: Filter, e: NostrEvent): Boolean {
        filter.ids?.let { if (e.id !in it) return false }
        filter.authors?.let { if (e.pubkey !in it) return false }
        filter.kinds?.let { if (e.kind !in it) return false }
        filter.eTags?.let { if (!e.hasTag("e", it)) return false }
        filter.pTags?.let { if (!e.hasTag("p", it)) return false }
        filter.dTags?.let { if (!e.hasTag("d", it)) return false }
        filter.hashtags?.let { wanted ->
            val lower = wanted.mapTo(HashSet()) { it.lowercase() }
            if (e.tags.none { it.size >= 2 && it[0] == "t" && it[1].lowercase() in lower }) return false
        }
        return true
    }

    /** どれかのフィルタに合うか（1 つの REQ の複数フィルタは OR）。 */
    fun matchesAny(filters: List<Filter>, e: NostrEvent): Boolean = filters.any { matches(it, e) }

    private fun NostrEvent.hasTag(name: String, values: List<String>): Boolean =
        tags.any { it.size >= 2 && it[0] == name && it[1] in values }
}
