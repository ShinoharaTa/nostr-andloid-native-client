package app.nostrdeck.data

/**
 * REQ の配信先の判定（EventRepository の購読の振り分けに使う純関数）。
 *
 * 購読には「配信先を限定しない」（[targets] が null。自分のリスト・プロフィール取得など）と、
 * 「限定する」（読み込みリレーだけ・検索用リレー・チャンネルのリレー等）がある。
 * 限定した購読は、後から繋いだリレーや張り直しのときも対象のリレーにだけ送る。
 */
internal object RelayRouting {
    /** その購読をこのリレーへ送るか。 */
    fun sendsTo(relay: String, targets: Set<String>?): Boolean = targets == null || relay in targets

    /**
     * [#1084] つながったリレーへ、配信先を限定しない購読も張り直すか。自分の読み込みリレー（[listRelays]）と、
     * 開いているカラムが掴んだ接続（[pinned]。チャンネルの content.relays）だけ。
     * ヒントやインデクサへの一時接続には張り直さない: 自分のリスト類（kind:3 は数十 KB）や開いている取得用の REQ を、
     * つなぐたびに全部送って受け取り直すことになり、通信量が膨らんでいた。
     */
    fun servesUnlimited(relay: String, listRelays: Set<String>, pinned: Set<String>): Boolean =
        relay in listRelays || relay in pinned

    /**
     * [#1084] つながったリレーへ、すでに張ってある購読を張り直すか。限定した購読は配信先に含むリレーへ。
     * 限定しない購読（[targets] が null）は [unlimited]（[servesUnlimited]）のリレーへだけ。
     */
    fun replaysOnConnect(relay: String, targets: Set<String>?, unlimited: Boolean): Boolean =
        if (targets == null) unlimited else relay in targets

    /** 読み込みリレーが [old] → [new] に変わったとき、CLOSE するリレー（first）と REQ を送るリレー（second）。 */
    fun retarget(old: Set<String>, new: Set<String>): Pair<Set<String>, Set<String>> = (old - new) to (new - old)

    /**
     * [#885] 閉じてよい一時接続。設定リスト（読み込み）に無く、限定 REQ の配信先（[targeted]）でもなく、
     * 開いているカラムが掴んでも（[pinned]。チャンネルの content.relays）いない接続。
     */
    fun idleTransients(connected: Set<String>, listRelays: Set<String>, targeted: Set<String>, pinned: Set<String>): List<String> =
        connected.filter { it !in listRelays && it !in targeted && it !in pinned }

    /**
     * [#1065] 少数著者（プロフィール）の投稿を、著者の書き込みリレー（NIP-65）のどこへ追加で聞くか。
     * 自分の読み込みリレー（[ownRead]。カラムの購読をすでに張っている）以外のすべて。
     * 接続中かどうかでは決めない（プロフィール名の取得などで一時的に繋いだリレーにも、カラムの購読は張っていない）。
     * どちらも正規化済みの URL で渡す。
     */
    fun outboxTargets(write: List<String>, ownRead: Set<String>): Set<String> =
        write.filter { it.isNotBlank() && it !in ownRead }.toSet()
}
