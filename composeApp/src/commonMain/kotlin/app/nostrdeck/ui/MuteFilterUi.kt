package app.nostrdeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import app.nostrdeck.model.MuteMatcher

/** 現在のミュート集合から判定器を作る（muteFlow の変化で再構築）。[#951] ブロックの途中の人も隠す。 */
@Composable
fun rememberMuteMatcher(): MuteMatcher {
    val repo = LocalRepository.current
    val mute by (repo?.muteFilterFlow()?.collectAsState() ?: return remember { MuteMatcher.from(null) })
    // [#1202] 自分の投稿の引用は、引用元の中身ではミュートしない（判定器に自分の公開鍵を渡す）
    val me by remember(repo) { repo.loggedInPubkey() }.collectAsState(null)
    return remember(mute, me) { MuteMatcher.from(mute, me) }
}

/** このカラムでミュートを表示中か（目アイコンで切替・KV 永続）。 */
@Composable
fun rememberColumnRevealMuted(columnId: String): Boolean {
    val repo = LocalRepository.current ?: return false
    val set by repo.revealMutedColumns().collectAsState()
    return columnId in set
}
