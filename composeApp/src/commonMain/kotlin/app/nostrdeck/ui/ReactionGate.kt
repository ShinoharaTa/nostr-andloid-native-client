package app.nostrdeck.ui

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay

/** [#1139] ♡（既定のリアクション）を押したときにすること。 */
internal enum class ReactionTap {
    /** 前の操作が終わっていない（送信中・結果が行に届くのを待っている）。何もしない。 */
    IGNORE,
    /** まだ付けていない。付ける（kind:7）。 */
    SEND,
    /** 付けている。取り消し（kind:5）は確認を挟む。 */
    CONFIRM_UNREACT,
}

/** [#1139] ♡ のタップの振り分け。[busy] は [DefaultReactionGate.busy]。 */
internal fun reactionTap(mineReacted: Boolean, busy: Boolean): ReactionTap = when {
    busy -> ReactionTap.IGNORE
    mineReacted -> ReactionTap.CONFIRM_UNREACT
    else -> ReactionTap.SEND
}

/**
 * [#1139] ♡（既定のリアクション）の連打よけ。行の中に 1 つ持つ。
 *
 * ♡ は「付いていなければ付ける・付いていれば取り消す」のトグル（[app.nostrdeck.data.EventRepository.reactWithDefault]）で、
 * 付いているかどうかは手元の DB を見て決める。一方、行の表示（`mineReacted`）は一覧の組み直しを待って変わる。
 * そのため、素早く 2 回押すと:
 *  - 1 回目の kind:7 が手元に入ったあとの 2 回目は、それを見つけて**確認なしで取り消し（kind:5）**を出す
 *  - 署名が遅いと（リモートの署名など）、1 回目が入る前に 2 回目が走って kind:7 を 2 つ出す
 * 取り消しのあとも同じ（表示が「付いている」のままの間に確認して取り消すと、付け直しになる）。
 *
 * 操作を始めてから、その結果が行の表示に届くまで（届かない一覧もあるので [reflectTimeoutMs] まで）を「処理中」とし、
 * その間の ♡ は受け付けない。フォローのボタンの「処理中」（#1032）と同じ考え方を、行の中の状態だけで行う。
 */
@Stable
internal class DefaultReactionGate(private val reflectTimeoutMs: Long = REFLECT_TIMEOUT_MS) {
    /** 進行中の操作が済んだあとの「付いているか」（true = 付ける / false = 取り消す）。null = 何もしていない。 */
    private var expecting: Boolean? by mutableStateOf(null)
    private var generation = 0

    /** 処理中か。[mineReacted] = 行のいまの表示。期待した状態が表示に届いていれば、処理中ではない。 */
    fun busy(mineReacted: Boolean): Boolean = expecting.let { it != null && it != mineReacted }

    /**
     * [op]（付ける・取り消す）を走らせる。処理中なら何もしない。
     * 失敗（例外・キャンセル）したら、すぐ処理中を解く（例外はそのまま投げる）。
     * 成功したら、結果が表示に届くまで処理中のままにし、届かなくても [reflectTimeoutMs] で解く。
     */
    suspend fun run(mineReacted: Boolean, expect: Boolean, op: suspend () -> Unit) {
        if (busy(mineReacted)) return
        val gen = ++generation
        expecting = expect
        try {
            op()
        } catch (t: Throwable) {
            if (generation == gen) expecting = null
            throw t
        }
        delay(reflectTimeoutMs)
        if (generation == gen) expecting = null
    }

    companion object {
        /** 結果が行の表示に届くのを待つ上限（一覧の組み直しは普通 1 秒もかからない）。 */
        const val REFLECT_TIMEOUT_MS = 5_000L
    }
}
