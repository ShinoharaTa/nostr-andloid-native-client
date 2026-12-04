package app.nostrdeck.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import app.nostrdeck.data.EventRepository
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.model.CustomEmoji
import app.nostrdeck.model.NoteUi
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.common_close
import nostr_deck_client.composeapp.generated.resources.emoji_no_base
import nostr_deck_client.composeapp.generated.resources.emoji_save_failed
import nostr_deck_client.composeapp.generated.resources.picker_make_save_duplicate
import nostr_deck_client.composeapp.generated.resources.reaction_emoji_add
import nostr_deck_client.composeapp.generated.resources.reaction_emoji_added
import nostr_deck_client.composeapp.generated.resources.reaction_emoji_adding
import nostr_deck_client.composeapp.generated.resources.reaction_emoji_enlarge
import nostr_deck_client.composeapp.generated.resources.note_quote_repost
import nostr_deck_client.composeapp.generated.resources.note_repost
import nostr_deck_client.composeapp.generated.resources.unreact_confirm
import nostr_deck_client.composeapp.generated.resources.unreact_text
import nostr_deck_client.composeapp.generated.resources.unreact_title

/**
 * [#875] リアクションの絵文字を 1 行で出す（通知欄・タイムラインのリアクションの行）。
 *  - カスタム絵文字は高さ固定・幅は縦横比どおり（横長はそのまま。行に収まらなければ縮む）
 *  - 文字は、絵文字や 1〜2 文字（「草」など）なら大きく、文字数のあるもの（「ありがとう」など）は本文より少し大きい程度で折り返す
 */
@Composable
internal fun ReactionDisplay(
    display: String,
    imageUrl: String?,
    modifier: Modifier = Modifier,
    // [#1071] 絵文字の大きさ。通知欄は [NotifReactionEmojiSize]（タイムラインの 2 倍）。文字数のあるものは変えない。
    size: TextUnit = DeckType.EmojiLg,
) {
    if (imageUrl != null) {
        AnimatedEmoji(imageUrl, contentDescription = display, modifier = modifier.emojiSize(imageUrl, size.asEmojiSize()))
    } else {
        Text(
            display,
            color = DeckColors.Text,
            fontSize = if (isWordyReaction(display)) DeckType.Sub else size,
            maxLines = 3, overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    }
}

/** [#1071] 通知欄のリアクション絵文字の大きさ（タイムラインの [DeckType.EmojiLg] の 2 倍）。 */
internal val NotifReactionEmojiSize: TextUnit = DeckType.EmojiLg * 2

/** [#1071] 拡大ダイアログの絵文字の大きさ（タイムラインの 4 倍）。 */
private val EnlargedReactionEmojiSize: TextUnit = DeckType.EmojiLg * 4

/**
 * [#1071] 通知欄のリアクション。絵文字は 2 倍の大きさで出し、押すと拡大ダイアログ（[ReactionEmojiDialog]）を開く。
 */
@Composable
internal fun NotificationReactionEmoji(display: String, imageUrl: String?, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.reaction_emoji_enlarge)
    ReactionDisplay(
        display, imageUrl,
        modifier = modifier
            .clip(RoundedCornerShape(DeckRadius.Sm))
            .clickable(onClickLabel = label, role = Role.Button) { open = true },
        size = NotifReactionEmojiSize,
    )
    if (open) ReactionEmojiDialog(display, imageUrl, onDismiss = { open = false })
}

/**
 * [#1071] リアクション絵文字の拡大表示。カスタム絵文字はショートコードを添え、自分の絵文字リスト（kind:10030）に
 * 追加できる（[EventRepository.appendToEmojiList]。同じショートコード・同じ画像が既にあれば「追加済み」）。
 * Unicode の絵文字・文字のリアクションは拡大するだけ。
 */
@Composable
internal fun ReactionEmojiDialog(display: String, imageUrl: String?, onDismiss: () -> Unit) {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val shortcode = imageUrl?.let { display.trim().removeSurrounding(":").takeIf { it.isNotBlank() } }
    val emptyList = remember { MutableStateFlow(emptyList<CustomEmoji>()) }
    val myEmojis by (repo?.myEmojiListFlow() ?: emptyList).collectAsState()
    var saving by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<EventRepository.EmojiAppend?>(null) }
    val owned = shortcode != null && myEmojis.any { it.shortcode == shortcode && it.url == imageUrl }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DeckColors.Surface,
        shape = RoundedCornerShape(DeckRadius.Lg),
        text = {
            DeckScaled {
                Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (imageUrl != null) {
                        AnimatedEmoji(imageUrl, contentDescription = display, modifier = Modifier.emojiSize(imageUrl, EnlargedReactionEmojiSize.asEmojiSize()))
                    } else {
                        Text(
                            display, color = DeckColors.Text,
                            fontSize = if (isWordyReaction(display)) DeckType.Title else EnlargedReactionEmojiSize,
                            lineHeight = if (isWordyReaction(display)) DeckType.LineTitle else EnlargedReactionEmojiSize * 1.2f,
                            textAlign = TextAlign.Center,
                        )
                    }
                    if (shortcode != null) {
                        Spacer(Modifier.height(DeckSpace.Sm))
                        Text(":$shortcode:", color = DeckColors.Text2, fontSize = DeckType.Sub, textAlign = TextAlign.Center)
                    }
                    val message = when (result) {
                        EventRepository.EmojiAppend.DUPLICATE -> Res.string.picker_make_save_duplicate
                        EventRepository.EmojiAppend.UNREACHABLE -> Res.string.emoji_no_base
                        EventRepository.EmojiAppend.FAILED -> Res.string.emoji_save_failed
                        EventRepository.EmojiAppend.SAVED, null -> null
                    }
                    if (message != null) {
                        Spacer(Modifier.height(DeckSpace.Sm))
                        Text(stringResource(message), color = DeckColors.Warn, fontSize = DeckType.Caption, textAlign = TextAlign.Center)
                    }
                }
            }
        },
        confirmButton = {
            if (shortcode != null && imageUrl != null && repo != null) {
                DeckScaled {
                    val done = owned || result == EventRepository.EmojiAppend.SAVED
                    DeckTextButton(
                        stringResource(
                            when {
                                done -> Res.string.reaction_emoji_added
                                saving -> Res.string.reaction_emoji_adding
                                else -> Res.string.reaction_emoji_add
                            },
                        ),
                        onClick = {
                            if (done || saving) return@DeckTextButton
                            saving = true
                            result = null
                            scope.launch {
                                result = repo.appendToEmojiList(CustomEmoji(shortcode, imageUrl))
                                saving = false
                            }
                        },
                        color = if (done || saving) DeckColors.Text3 else DeckColors.Text,
                    )
                }
            }
        },
        dismissButton = {
            DeckScaled { DeckTextButton(stringResource(Res.string.common_close), onClick = onDismiss, color = DeckColors.Text3) }
        },
    )
}

/** [#875] 文字数のあるリアクションか（文字・数字を含み、3 コードポイント以上）。絵文字だけのものは文字を含まない。 */
internal fun isWordyReaction(display: String): Boolean {
    if (display.none { it.isLetterOrDigit() }) return false
    var n = 0
    var i = 0
    while (i < display.length) {
        i += if (display[i].isHighSurrogate() && i + 1 < display.length) 2 else 1
        n++
    }
    return n >= 3
}

/**
 * [#875] 受け取ったリアクション（kind:7）への操作。投稿と同じく、リポスト（メニューで引用リポスト）・デフォルトのリアクション・
 * 絵文字のリアクションを、そのリアクションを対象に出す。リポストは kind:16（NIP-18。[EventRepository.publishRepost]）。
 * 押した状態（リアクション済み・リポスト済み）は [note] の mineReacted / mineReposted。
 */
@Composable
internal fun ReactionEventActions(note: NoteUi, onQuote: (() -> Unit)?) {
    val repo = LocalRepository.current ?: return
    val scope = rememberCoroutineScope()
    val defaultReaction by repo.defaultReactionFlow().collectAsState()
    var repostMenu by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var confirmUnreact by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            ActionButton(
                Icons.Outlined.Repeat,
                if (note.mineReposted) DeckColors.Boost else DeckColors.Text3,
                onClick = { repostMenu = true },
            )
            DeckDropdownMenu(expanded = repostMenu, onDismissRequest = { repostMenu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.note_repost)) },
                    onClick = { repostMenu = false; scope.launch { repo.publishRepost(note.event) } },
                )
                if (onQuote != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.note_quote_repost)) },
                        onClick = { repostMenu = false; onQuote() },
                    )
                }
            }
        }
        DefaultReactionButton(
            content = defaultReaction.first, active = note.mineReacted,
            onClick = {
                if (note.mineReacted) confirmUnreact = true
                else scope.launch { repo.reactWithDefault(note.event) }
            },
        )
        ActionButton(Icons.Outlined.AddReaction, DeckColors.Text3, onClick = { showPicker = true })
    }
    if (confirmUnreact) {
        DeckConfirmDialog(
            title = stringResource(Res.string.unreact_title),
            text = stringResource(Res.string.unreact_text),
            confirmLabel = stringResource(Res.string.unreact_confirm), destructive = true,
            onConfirm = { confirmUnreact = false; scope.launch { repo.toggleReaction(note.event) } },
            onDismiss = { confirmUnreact = false },
        )
    }
    if (showPicker) {
        ReactionPickerSheet(
            onPick = { content, imageUrl -> scope.launch { repo.publishReaction(note.event, content, imageUrl, announce = true) } },
            onDismiss = { showPicker = false },
            targetNote = note,
            onMake = { made -> scope.launch { repo.publishMadeReaction(note.event, made) } },
        )
    }
}
