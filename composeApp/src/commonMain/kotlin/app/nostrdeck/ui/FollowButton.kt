package app.nostrdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import kotlinx.coroutines.flow.MutableStateFlow
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.follow_pending
import nostr_deck_client.composeapp.generated.resources.note_follow
import nostr_deck_client.composeapp.generated.resources.tpl_following
import nostr_deck_client.composeapp.generated.resources.unfollow_confirm
import nostr_deck_client.composeapp.generated.resources.unfollow_text_fmt
import nostr_deck_client.composeapp.generated.resources.unfollow_title

/**
 * [#1032] フォローのボタン（プロフィールの画面・プロフィールのカラム・フォロー一覧の行で共通）。
 * フォロー中なら「フォロー中」（押すと外す）、していなければ「フォロー」。
 *
 * 押してから反映されるまで数秒かかる（直前に自分のフォローリストをリレーから取り直すため）。その間は
 * スピナーつきの「処理中」にして押せなくする（[app.nostrdeck.data.EventRepository.followPendingFlow]）。
 * 処理は Repository のスコープで続くので、画面を離れても止まらない。
 *
 * [confirmUnfollowName] を渡すと、フォローを外す前に確認を出す（投稿の ⋯ のフォロー解除と同じ文面。渡すのは相手の名前）。
 */
@Composable
internal fun FollowButton(
    pubkey: String,
    following: Boolean,
    onToggle: () -> Unit = {},
    confirmUnfollowName: String? = null,
) {
    val repo = LocalRepository.current
    val pending by remember(repo) { repo?.followPendingFlow() ?: MutableStateFlow(emptySet<String>()) }.collectAsState()
    // 既定の動き: Repository に切り替えを頼む（Repository が無いプレビューなどでは [onToggle]）
    val toggle: () -> Unit = { if (repo != null) repo.setFollowing(pubkey, follow = !following) else onToggle() }
    // [confirmUnfollowName] があれば、外す前に確かめる（一覧の行は、スクロール中に触って外してしまいやすい）
    var confirming by remember(pubkey) { mutableStateOf(false) }
    when {
        pubkey in pending -> FollowPendingPill()
        following -> DeckGhostButton(
            stringResource(Res.string.tpl_following),
            onClick = { if (confirmUnfollowName != null) confirming = true else toggle() },
        )
        else -> DeckButton(stringResource(Res.string.note_follow), onClick = toggle)
    }
    if (confirming && confirmUnfollowName != null) {
        DeckConfirmDialog(
            title = stringResource(Res.string.unfollow_title),
            text = stringResource(Res.string.unfollow_text_fmt, confirmUnfollowName),
            confirmLabel = stringResource(Res.string.unfollow_confirm), destructive = true,
            onConfirm = { confirming = false; toggle() },
            onDismiss = { confirming = false },
        )
    }
}

/** 処理中の表示（副ボタンと同じ形。押せない）。 */
@Composable
private fun FollowPendingPill() {
    Row(
        Modifier.heightIn(min = DeckDimens.TouchTargetSm)
            .clip(RoundedCornerShape(DeckRadius.Full))
            .background(DeckColors.Surface2)
            .padding(horizontal = DeckSpace.Lg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(DeckDimens.IconSm), strokeWidth = 2.dp, color = DeckColors.Text2)
        Spacer(Modifier.width(DeckSpace.Xs))
        Text(stringResource(Res.string.follow_pending), color = DeckColors.Text2, fontSize = DeckType.Body, fontWeight = DeckWeight.Link, maxLines = 1)
    }
}
