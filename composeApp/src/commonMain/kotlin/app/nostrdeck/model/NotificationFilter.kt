package app.nostrdeck.model

/** [#1067] 通知の絞り込み（画面・カラムで共通の純関数）。 */
object NotificationFilter {
    /**
     * 「フォロー中のみ」: 相手（リアクション・返信・メンション・リポスト・Zap・Yo を送った人）がフォロー中の人の通知だけ。
     * DM はもともとフォロー中の会話だけ出している（#970）ので除かない。
     */
    fun followingOnly(items: List<NotificationUi>, follows: Set<String>): List<NotificationUi> =
        items.filter { it.kind == NotificationKind.DM || it.actor.pubkey in follows }
}
