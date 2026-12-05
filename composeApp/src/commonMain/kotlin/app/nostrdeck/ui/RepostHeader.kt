package app.nostrdeck.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.nostrdeck.model.Profile
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.pinned_post
import org.jetbrains.compose.resources.stringResource

/**
 * [M8-repost][#254] NIP-18 リポストのヘッダ。
 * 「(リポストアイコン)(ユーザーアイコン)(名前)」の1行に整理する
 * （旧: 「🔁 {name} がリポスト」の文章。アイコンが意味を担うので「がリポスト」は落とす）。
 * 返信の [ReplyContextLine] と同じ「アイコン→誰か」の読み順に揃える。
 */
@Composable
fun RepostHeader(reposter: Profile, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Outlined.Repeat,
            contentDescription = null,
            tint = DeckColors.Text3,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(DeckSpace.Xs))
        // 名前の文字高さに合わせた小さめのアバター（通知のリアクション行と同じ 16dp）。
        Avatar(
            seed = reposter.pubkey.ifBlank { reposter.name },
            pictureUrl = reposter.pictureUrl,
            size = 16.dp,
        )
        Spacer(Modifier.width(DeckSpace.Xs))
        Text(
            reposter.name,
            color = DeckColors.Text3,
            fontSize = DeckType.Label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * [#1073] プロフィールのピン留め（NIP-51 kind:10001）の投稿の上に出す 1 行。
 * リポストのヘッダ（[RepostHeader]）と同じ「アイコン → 文言」の体裁にする。
 */
@Composable
fun PinnedHeader(modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Outlined.PushPin,
            contentDescription = null,
            tint = DeckColors.Text3,
            modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(DeckSpace.Xs))
        Text(
            stringResource(Res.string.pinned_post),
            color = DeckColors.Text3,
            fontSize = DeckType.Label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
