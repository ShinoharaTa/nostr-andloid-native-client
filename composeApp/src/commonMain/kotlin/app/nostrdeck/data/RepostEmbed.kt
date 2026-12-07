package app.nostrdeck.data

import app.nostrdeck.model.NostrEvent

/**
 * [#1100] リポスト（kind:6 / 16）の content に埋め込まれた元イベントを、取り込んでよいかの判定。
 *
 * 埋め込みはリポストした人が書いた文字列で、元の作者が署名したものとは限らない。確かめずに保存すると、
 * 他人の公開鍵・任意の kind の行（他人名義の投稿、kind:14 の DM に見える行など）を誰でも手元の DB に作れる。
 * ここでは形だけを見る。**署名の検証は呼び出し側で必ず行う**（[app.nostrdeck.crypto.EventCrypto.verify]）。
 */
object RepostEmbed {
    /** 非公開のやり取りに使う kind。公開のリポストに埋め込まれたものを取り込まない。 */
    private val PRIVATE_KINDS = setOf(4, 13, 14, 15, 1059, 1060)

    /**
     * [repost] に埋め込まれた [embedded] を、署名を確かめたうえで取り込んでよい形か。
     *  - リポストの `e` タグ（リポストした対象）と id が同じもの（別のイベントを紛れ込ませない）
     *  - kind:6 は kind:1 だけ（NIP-18）。kind:16 は、ふつうの種別（1〜9999）と addressable（30000〜39999）
     *  - リポストの入れ子・削除・リスト類・非公開の kind は取り込まない
     */
    fun acceptable(repost: NostrEvent, embedded: NostrEvent): Boolean {
        val target = repost.tags.firstOrNull { it.size >= 2 && it[0] == "e" }?.get(1) ?: return false
        if (embedded.id != target) return false
        return when (repost.kind) {
            6 -> embedded.kind == 1
            16 -> isRepostable(embedded.kind)
            else -> false
        }
    }

    private fun isRepostable(kind: Int): Boolean = when {
        kind in PRIVATE_KINDS -> false
        kind == 0 || kind == 3 || kind == 5 || kind == 6 || kind == 7 || kind == 16 -> false
        kind in 1..9_999 -> true
        kind in 30_000..39_999 -> true
        else -> false
    }
}
