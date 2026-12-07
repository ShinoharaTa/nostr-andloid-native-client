package app.nostrdeck.ui

import app.nostrdeck.model.NoteUi

/**
 * [#1133] NIP-36 の content-warning タグの理由（無ければ null、理由なしは ""）。
 * タイムラインの NoteUi は Repository が [NoteUi.contentWarning] に入れているが、画面でイベントから
 * NoteUi を組み立てる箇所（記事の中の埋め込みノート）はタグから読む。
 */
internal fun contentWarningOf(tags: List<List<String>>): String? =
    tags.firstOrNull { it.isNotEmpty() && it[0] == "content-warning" }?.let { it.getOrNull(1) ?: "" }

/**
 * [#1133] 返信元の 1 行プレビュー（◁ 名前: 本文…）に出す文。
 * 返信元に注意書き（NIP-36）があれば本文は出さず、[warningLabel]（「センシティブな内容」）だけにする
 * （投稿そのものは畳んで出すのに、返信元の 1 行と引用カードには本文がそのまま出ていた）。開けばそこで読める。
 */
internal fun replyPreviewContent(parent: NoteUi, warningLabel: String): String =
    if (parent.contentWarning != null) warningLabel
    // [#326] メディアのみの親は text="" になる。1行プレビューは空より生URLのほうが情報になる。
    else parent.text?.takeIf { it.isNotBlank() } ?: parent.event.content

/** [#1133] 記事（NIP-23）の `[文字](url)` の行き先の種類。 */
internal enum class MarkdownLinkTarget {
    /** `http://` / `https://`。外部のブラウザで開く。 */
    WEB,
    /** `nostr:`。アプリの中で開く（スレッド・記事）。 */
    NOSTR,
    /** それ以外（`lightning:`・`tel:`・`intent:`・`nostrsigner:`・相対パスなど）。リンクにしない。 */
    NONE,
}

/**
 * [#1133] 記事のリンクの行き先を分ける。表示は `[文字]` だけで行き先が見えないので、スキームを問わず
 * OS に渡すと、押しただけで支払い・発信・ほかのアプリの起動（署名アプリを含む）に飛ばせてしまう。
 * 外部へ開くのは http(s) だけにする。
 */
internal fun markdownLinkTarget(url: String): MarkdownLinkTarget {
    val u = url.trim()
    return when {
        u.startsWith("nostr:") -> MarkdownLinkTarget.NOSTR
        u.startsWith("https://", ignoreCase = true) || u.startsWith("http://", ignoreCase = true) -> MarkdownLinkTarget.WEB
        else -> MarkdownLinkTarget.NONE
    }
}
