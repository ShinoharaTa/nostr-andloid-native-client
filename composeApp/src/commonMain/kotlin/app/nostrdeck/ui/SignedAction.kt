package app.nostrdeck.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import app.nostrdeck.i18n.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.signed_action_failed

/**
 * [#1117] 署名を伴う発行（リアクション・リポスト・通報・チャットの発言など）を走らせ、できたかどうかを返す。
 *
 * 署名は失敗しうる（外部の署名アプリで拒否・時間切れ、解錠前の Nosskey、未ログイン）。画面のスコープ
 *（rememberCoroutineScope）には例外の受け口が無いので、Repository の発行（`publishXxx`。失敗は例外で返る）を
 * そのまま launch するとアプリが落ちる。ここで受けて false にする。キャンセルは失敗として握らない。
 */
internal suspend fun signedOrFalse(block: suspend () -> Unit): Boolean = try {
    block()
    true
} catch (e: CancellationException) {
    throw e
} catch (t: Throwable) {
    println("Nostrism signed action failed: $t")
    false
}

/**
 * [#1117] 署名を伴う発行を画面のスコープで走らせる入口。失敗したらトーストで知らせる（落とさない）。
 * `scope.launch { repo.publishXxx(...) }` の代わりに、返り値の関数へ処理を渡す。
 */
@Composable
internal fun rememberSignedLauncher(scope: CoroutineScope = rememberCoroutineScope()): (suspend () -> Unit) -> Unit {
    val toast = rememberToaster()
    val failed = stringResource(Res.string.signed_action_failed)
    return remember(scope, toast, failed) {
        { block: suspend () -> Unit -> scope.launch { if (!signedOrFalse(block)) toast(failed) }; Unit }
    }
}

/**
 * [#1117] 送れなかった文を入力欄へ戻す。チャットの入力欄は送信と同時に空にする（続けて打てるように）ので、
 * 送れなかったときに戻さないと文が消える。待っている間に次の文を打ち始めていたら、その前に置く（どちらも失わない）。
 */
internal fun restoreUnsentText(current: String, unsent: String): String = when {
    unsent.isBlank() -> current
    current.isBlank() -> unsent
    else -> unsent + "\n" + current
}
