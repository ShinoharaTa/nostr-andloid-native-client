package app.nostrdeck.model

/**
 * ミュート判定器。NIP-51 のミュート集合（ユーザー/ワード/ハッシュタグ/スレッド）に対して
 * ノートや通知が該当するかを判定する。フィード/通知/グローバル等の非表示に共通利用する。
 */
class MuteMatcher(
    private val users: Set<String>,
    private val wordSubs: List<String>,   // 小文字化済みの部分一致ワード
    private val wordRegex: List<Regex>,   // /.../ 記法で指定された正規表現（大小無視）
    private val hashtags: Set<String>,    // 小文字化済み
    private val threads: Set<String>,
    /** 自分の公開鍵。自分の投稿の引用は、引用元の中身ではミュートしない（[muted] の引用元の判定）。分からなければ null。 */
    private val me: String? = null,
) {
    val isEmpty: Boolean
        get() = users.isEmpty() && wordSubs.isEmpty() && wordRegex.isEmpty() && hashtags.isEmpty() && threads.isEmpty()

    private val hasWords: Boolean get() = wordSubs.isNotEmpty() || wordRegex.isNotEmpty()

    /** テキストがミュートワード（部分一致 or 正規表現）に該当するか。 */
    private fun matchesWord(text: String): Boolean {
        if (text.isEmpty()) return false
        val lower = text.lowercase()
        if (wordSubs.any { it.isNotEmpty() && lower.contains(it) }) return true
        if (wordRegex.any { it.containsMatchIn(text) }) return true
        return false
    }

    /** ノートがミュート対象か（著者/リポスト主/引用元/本文・ハッシュタグのワード/ハッシュタグ集合/スレッド参照）。 */
    fun muted(note: NoteUi): Boolean {
        if (isEmpty) return false
        if (note.event.pubkey in users) return true
        if (note.repostedBy?.pubkey in users) return true
        if (note.quoted?.event?.pubkey in users) return true
        if (mutedContent(note)) return true
        // [#1202] 引用元が手元にあれば、引用元の本文・ハッシュタグ・スレッドにも同じ判定を掛ける（引用カードの中に
        // ミュートした語が出る）。自分の投稿の引用は対象にしない（Web の isQuoteMuted と同じ）。
        val quoted = note.quoted
        if (quoted != null && quoted.event.pubkey != me && mutedContent(quoted)) return true
        return false
    }

    /** ノートの中身（本文・ハッシュタグのワード / ハッシュタグ集合 / スレッド参照）がミュート対象か。作者は見ない。 */
    private fun mutedContent(note: NoteUi): Boolean {
        if (hasWords) {
            // 本文 ＋ ハッシュタグ(t タグ)にワードマッチ
            // [#326] メディアのみの投稿は text="" になる。従来どおり生 content で判定しないと
            // URL 中の語を対象にしたワードミュートが効かなくなる。
            if (matchesWord(note.text?.takeIf { it.isNotBlank() } ?: note.event.content)) return true
            note.event.tags.forEach { t -> if (t.size >= 2 && t[0] == "t" && matchesWord(t[1])) return true }
            if (note.hashtags.any { matchesWord(it) }) return true
        }
        note.event.tags.forEach { t ->
            if (t.size >= 2) when (t[0]) {
                "t" -> if (t[1].lowercase() in hashtags) return true
                "e" -> if (t[1] in threads) return true
            }
        }
        // [#1129] 画面に出す NoteUi は event.tags を空で持つので、判定用に写した値（[NoteUi.hashtags] /
        // [NoteUi.refEventIds]）でも見る。ここを見ないと、ハッシュタグのミュートは一度も当たらず、スレッドのミュートは
        // ルートの投稿そのものにしか当たらない（返信が出る）。
        if (hashtags.isNotEmpty() && note.hashtags.any { it.lowercase() in hashtags }) return true
        if (threads.isNotEmpty() && note.refEventIds.any { it in threads }) return true
        return note.event.id in threads
    }

    /**
     * [#772] ステータス（NIP-38）がミュート対象か。Web の isNoteMuted（投稿の判定）と同じ: 著者、t タグのハッシュタグとワード、
     * e タグのスレッド、本文のワード。自分のステータスは対象外。
     */
    fun mutedStatus(e: NostrEvent, me: String?): Boolean {
        if (isEmpty) return false
        if (me != null && e.pubkey == me) return false
        if (e.pubkey in users) return true
        e.tags.forEach { t ->
            if (t.size >= 2) when (t[0]) {
                "t" -> {
                    if (t[1].lowercase() in hashtags) return true
                    if (hasWords && matchesWord(t[1])) return true
                }
                "e" -> if (t[1] in threads) return true
            }
        }
        if (hasWords && matchesWord(e.content)) return true
        return e.id in threads
    }

    /**
     * 通知がミュート対象か。相手（actor）がミュート中のユーザーか、返信・メンションの通知なら、その投稿に投稿と同じ判定
     * （語句・ハッシュタグ・スレッド）を掛ける（[#1202]。Web の isNoticeMuted と同じ）。
     * リアクション・リポスト・Zap の通知は相手だけを見る（本体は自分の投稿）。
     */
    fun muted(notif: NotificationUi): Boolean {
        if (isEmpty) return false
        if (notif.actor.pubkey in users) return true
        return notif.note?.let { muted(it) } == true
    }

    /** [#1024] その人をミュート・ブロックしているか（自分が送った Yo の行のように、投稿の無い行に使う）。 */
    fun mutedUser(pubkey: String): Boolean = !isEmpty && pubkey in users

    /**
     * [#971] DM の本文がミュートワードに該当するか（送り主のミュート・ブロックは会話ごと隠すので別で見る）。
     * 自分が送った DM には使わない（呼び出し側で除く）。Web の isDmTextMuted と同じ。
     */
    fun mutedDmText(content: String): Boolean = hasWords && matchesWord(content)

    /** [#121] チャットメッセージ(NIP-28)がミュート対象か（著者ユーザー/本文ワード）。 */
    fun muted(msg: ChannelMessage): Boolean {
        if (isEmpty) return false
        if (msg.event.pubkey in users) return true
        if (hasWords && matchesWord(msg.event.content)) return true
        return false
    }

    companion object {
        fun from(mute: MuteList?, me: String? = null): MuteMatcher {
            if (mute == null) return MuteMatcher(emptySet(), emptyList(), emptyList(), emptySet(), emptySet(), me)
            fun vals(c: MuteCategory) = mute.byCategory(c).map { it.value }
            // ワードは /.../ を正規表現、それ以外を部分一致として振り分ける。
            val subs = mutableListOf<String>()
            val regexes = mutableListOf<Regex>()
            vals(MuteCategory.WORD).forEach { w ->
                if (w.length >= 3 && w.startsWith("/") && w.endsWith("/")) {
                    runCatching { Regex(w.substring(1, w.length - 1), RegexOption.IGNORE_CASE) }.getOrNull()?.let { regexes.add(it) }
                } else if (w.isNotBlank()) subs.add(w.lowercase())
            }
            return MuteMatcher(
                users = vals(MuteCategory.USER).toSet(),
                wordSubs = subs,
                wordRegex = regexes,
                hashtags = vals(MuteCategory.HASHTAG).map { it.lowercase() }.toSet(),
                threads = vals(MuteCategory.THREAD).toSet(),
                me = me,
            )
        }
    }
}
