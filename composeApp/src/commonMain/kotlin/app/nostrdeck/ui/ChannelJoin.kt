package app.nostrdeck.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GroupAdd
import androidx.compose.material.icons.outlined.GroupRemove
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import app.nostrdeck.data.EventRepository
import app.nostrdeck.i18n.stringResource
import kotlinx.coroutines.launch
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.channel_join
import nostr_deck_client.composeapp.generated.resources.channel_join_failed
import nostr_deck_client.composeapp.generated.resources.channel_joined_toast
import nostr_deck_client.composeapp.generated.resources.channel_leave
import nostr_deck_client.composeapp.generated.resources.channel_left_toast
import nostr_deck_client.composeapp.generated.resources.chat_following_hidden_toast_fmt
import nostr_deck_client.composeapp.generated.resources.chat_following_hide
import nostr_deck_client.composeapp.generated.resources.chat_following_show
import nostr_deck_client.composeapp.generated.resources.chat_following_shown_toast_fmt

/**
 * [#421] ルームの ⋯ に出す「参加する／参加をやめる」。デッキのカラム（[rememberColumnMenuActions]）と、
 * デッキの外のルーム（パブリックチャット画面・詳細オーバーレイ）で同じものを使う。
 *
 * 保存は最新版を取り直してから発行するので数秒かかることがある。その間は項目を押せなくし、終わったらトーストで知らせる。
 * 最新版を取れなかったときは App の共通トースト（own_list_unreachable）が出るので、ここでは保存の失敗だけ知らせる。
 * リポジトリが無い（プレビュー）・[channelId] が無いときは null（項目を出さない）。
 */
@Composable
internal fun rememberChannelJoinItem(channelId: String?): HeaderMenuItem? {
    val repo = LocalRepository.current ?: return null
    if (channelId == null) return null
    val joinedIds by remember(repo) { repo.joinedChannelIdsFlow() }.collectAsState()
    val joined = channelId in joinedIds
    var busy by remember(channelId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toast = rememberToaster()
    val joinedMsg = stringResource(Res.string.channel_joined_toast)
    val leftMsg = stringResource(Res.string.channel_left_toast)
    val failedMsg = stringResource(Res.string.channel_join_failed)
    return HeaderMenuItem(
        label = stringResource(if (joined) Res.string.channel_leave else Res.string.channel_join),
        icon = if (joined) Icons.Outlined.GroupRemove else Icons.Outlined.GroupAdd,
        enabled = !busy,
    ) {
        busy = true
        scope.launch {
            val result = try {
                repo.setChannelJoined(channelId, join = !joined)
            } finally {
                busy = false
            }
            when (result) {
                EventRepository.ChannelJoinResult.DONE -> toast(if (joined) leftMsg else joinedMsg)
                EventRepository.ChannelJoinResult.FAILED -> toast(failedMsg)
                EventRepository.ChannelJoinResult.UNREACHABLE -> Unit
            }
        }
    }
}

/**
 * [#1061] ルームの ⋯ に出す「フォロー中に出さない／フォロー中に出す」。[rememberChannelJoinItem] と同じく、
 * デッキのカラムとデッキの外のルームで同じものを使う。この端末だけの設定なので、押したらその場で切り替わる。
 * [name] はトーストと設定の一覧に出すチャンネル名。
 */
@Composable
internal fun rememberChannelFollowingItem(channelId: String?, name: String?): HeaderMenuItem? {
    val repo = LocalRepository.current ?: return null
    if (channelId == null) return null
    val hiddenChats by remember(repo) { repo.hiddenChatsFlow() }.collectAsState()
    val hidden = hiddenChats.any { it.id == channelId }
    val toast = rememberToaster()
    val shownName = hiddenChatLabel(channelId, name)
    val hiddenMsg = stringResource(Res.string.chat_following_hidden_toast_fmt, shownName)
    val shownMsg = stringResource(Res.string.chat_following_shown_toast_fmt, shownName)
    return HeaderMenuItem(
        label = stringResource(if (hidden) Res.string.chat_following_show else Res.string.chat_following_hide),
        icon = if (hidden) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff,
    ) {
        repo.setChatHiddenFromFollowing(channelId, name, hidden = !hidden)
        toast(if (hidden) shownMsg else hiddenMsg)
    }
}

/** [#1061] 画面に出すチャンネル名。名前が無ければ id の先頭（何も出ないよりは見分けが付く）。 */
internal fun hiddenChatLabel(channelId: String, name: String?): String =
    name?.trim()?.takeIf { it.isNotEmpty() } ?: (channelId.take(8) + "…")
