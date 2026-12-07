package app.nostrdeck.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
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
import app.nostrdeck.theme.DeckDensity
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import kotlinx.coroutines.flow.flowOf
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
    // [#1071] 絵文字の大きさ。拡大ダイアログだけ大きくする。文字数のあるものは変えない。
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

/** [#1071] 拡大ダイアログの絵文字の大きさ（タイムラインの 4 倍）。 */
private val EnlargedReactionEmojiSize: TextUnit = DeckType.EmojiLg * 4

/** [#1071] 拡大ダイアログで開くリアクション。 */
internal data class OpenedReactionEmoji(val display: String, val imageUrl: String?)

/**
 * [#1071] 拡大ダイアログを開く口。ダイアログは一覧の外（[ReactionEmojiDialogHost]）で描く。
 * LazyColumn の行の中に置くと、開いている間に行が画面外へ出て破棄されたとき、ダイアログごと消えるため。
 */
internal val LocalOpenReactionEmoji = staticCompositionLocalOf<((OpenedReactionEmoji) -> Unit)?> { null }

/** [#1071] 通知の一覧を包み、拡大ダイアログを一覧の外に描く。 */
@Composable
internal fun ReactionEmojiDialogHost(content: @Composable () -> Unit) {
    var opened by remember { mutableStateOf<OpenedReactionEmoji?>(null) }
    CompositionLocalProvider(LocalOpenReactionEmoji provides { opened = it }) { content() }
    opened?.let { o -> key(o) { ReactionEmojiDialog(o.display, o.imageUrl, onDismiss = { opened = null }) } }
}

/**
 * [#1071] 通知欄のリアクション。押すと拡大ダイアログ（[ReactionEmojiDialog]）を開く。
 * 絵文字の大きさはタイムラインと同じ（[DeckType.EmojiLg]。2 倍にする案は大きすぎたのでやめた）。
 * 絵文字が小さいぶん、押せる範囲は右のアクション（[DeckDensity.ActionSize]）と同じ大きさまで広げる。
 * アクションと同じ高さなので、行の高さは変わらない。
 * [ReactionEmojiDialogHost] の内側ならダイアログはそこで描き、外ならこの場で描く。
 */
@Composable
internal fun NotificationReactionEmoji(display: String, imageUrl: String?, modifier: Modifier = Modifier) {
    val openInHost = LocalOpenReactionEmoji.current
    var open by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.reaction_emoji_enlarge)
    Box(
        modifier
            .clip(RoundedCornerShape(DeckRadius.Sm))
            .clickable(onClickLabel = label, role = Role.Button) {
                if (openInHost != null) openInHost(OpenedReactionEmoji(display, imageUrl)) else open = true
            }
            .defaultMinSize(minWidth = DeckDensity.ActionSize, minHeight = DeckDensity.ActionSize),
        contentAlignment = Alignment.CenterStart,
    ) {
        ReactionDisplay(display, imageUrl)
    }
    if (open) ReactionEmojiDialog(display, imageUrl, onDismiss = { open = false })
}

/** NIP-30 のショートコードに使える文字（英数字と _ -）。 */
private val SHORTCODE_RE = Regex("^[A-Za-z0-9_-]+$")

/**
 * [#1071] リアクションの `:shortcode:` からショートコードを取り出す（カスタム絵文字のときだけ）。
 * 他人のリアクションの文字列なので、NIP-30 で使える文字だけのものに限る（自分の絵文字リストに書くため）。使えなければ null。
 */
internal fun reactionEmojiShortcode(display: String, imageUrl: String?): String? {
    if (imageUrl == null) return null
    val code = display.trim().removePrefix(":").removeSuffix(":")
    return code.takeIf { SHORTCODE_RE.matches(it) }
}

/**
 * [#1071] その絵文字をもう使えるか（同じショートコード・同じ画像が、自分の絵文字リストか、そこから参照している
 * 絵文字セットにある）。使えるなら「追加済み」にして、自分のリストに重ねて足させない。
 */
internal fun isEmojiAvailable(shortcode: String, url: String, available: List<CustomEmoji>): Boolean =
    available.any { it.shortcode == shortcode && it.url == url }

/**
 * [#1071] リアクション絵文字の拡大表示。カスタム絵文字はショートコードを添え、自分の絵文字リスト（kind:10030）に
 * 追加できる（[EventRepository.appendToEmojiList]。同じショートコード・同じ画像が既にあれば「追加済み」）。
 * Unicode の絵文字・文字のリアクションは拡大するだけ。
 */
@Composable
internal fun ReactionEmojiDialog(display: String, imageUrl: String?, onDismiss: () -> Unit) {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val shortcode = reactionEmojiShortcode(display, imageUrl)
    // 自分の絵文字リスト（kind:10030）とそこから参照している絵文字セット（kind:30030）の絵文字
    val fromSets by remember(repo) { repo?.customEmojisFlow() ?: flowOf(emptyList()) }.collectAsState(emptyList())
    val myList by remember(repo) { repo?.myEmojiListFlow() ?: flowOf(emptyList()) }.collectAsState(emptyList())
    val available = myList + fromSets
    var saving by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<EventRepository.EmojiAppend?>(null) }
    val owned = shortcode != null && imageUrl != null && isEmojiAvailable(shortcode, imageUrl, available)
    val done = owned || result == EventRepository.EmojiAppend.SAVED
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
                    // 追加済みになったら（取り直した版に同じものがあった）理由は出さない
                    val message = if (done) null else when (result) {
                        EventRepository.EmojiAppend.DUPLICATE -> Res.string.picker_make_save_duplicate
                        EventRepository.EmojiAppend.UNREACHABLE -> Res.string.emoji_no_base
                        EventRepository.EmojiAppend.FAILED -> Res.string.emoji_save_failed
                        EventRepository.EmojiAppend.SAVED, null -> null
                    }
                    if (message != null) {
                        Spacer(Modifier.height(DeckSpace.Sm))
                        Text(stringResource(message), color = DeckColors.Warn, fontSize = DeckType.Caption, textAlign = TextAlign.Center)
                    }
                    // もう使える絵文字は、押せないボタンではなく状態として出す（「閉じる」と並ぶとボタンに見えるため）
                    if (done && shortcode != null) {
                        Spacer(Modifier.height(DeckSpace.Sm))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Check, null, tint = DeckColors.Text2, modifier = Modifier.size(DeckDimens.IconSm))
                            Spacer(Modifier.width(DeckSpace.Xs))
                            Text(stringResource(Res.string.reaction_emoji_added), color = DeckColors.Text2, fontSize = DeckType.Caption)
                        }
                    }
                }
            }
        },
        confirmButton = {
            // 追加済みのときはボタンを出さない（本文に「✓ 追加済み」と出す）
            if (shortcode != null && imageUrl != null && repo != null && !done) {
                DeckScaled {
                    DeckTextButton(
                        stringResource(if (saving) Res.string.reaction_emoji_adding else Res.string.reaction_emoji_add),
                        onClick = {
                            if (saving) return@DeckTextButton
                            saving = true
                            result = null
                            // 追加はリポジトリのスコープで走らせる（ダイアログを閉じても止めない）。ここでは結果を待つだけ
                            val pending = repo.appendToEmojiListDetached(CustomEmoji(shortcode, imageUrl))
                            scope.launch {
                                result = pending.await()
                                saving = false
                            }
                        },
                        color = if (saving) DeckColors.Text3 else DeckColors.Text,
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
    // [#1117] 署名の失敗（拒否・時間切れ・解錠前）で落とさず、トーストで知らせる。
    val launchSigned = rememberSignedLauncher()
    val defaultReaction by repo.defaultReactionFlow().collectAsState()
    var repostMenu by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var confirmUnreact by remember { mutableStateOf(false) }
    // [#1139] ♡ の連打よけ（投稿の行と同じ。[DefaultReactionGate]）。
    val reactGate = remember(note.event.id) { DefaultReactionGate() }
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
                    onClick = { repostMenu = false; launchSigned { repo.publishRepost(note.event) } },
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
            enabled = !reactGate.busy(note.mineReacted),   // [#1139] 処理中は押せなくする
            onClick = {
                when (reactionTap(note.mineReacted, reactGate.busy(note.mineReacted))) {
                    ReactionTap.IGNORE -> Unit
                    ReactionTap.CONFIRM_UNREACT -> confirmUnreact = true
                    ReactionTap.SEND -> {
                        val shown = note.mineReacted
                        launchSigned { reactGate.run(shown, expect = true) { repo.reactWithDefault(note.event) } }
                    }
                }
            },
        )
        ActionButton(Icons.Outlined.AddReaction, DeckColors.Text3, onClick = { showPicker = true })
    }
    if (confirmUnreact) {
        DeckConfirmDialog(
            title = stringResource(Res.string.unreact_title),
            text = stringResource(Res.string.unreact_text),
            confirmLabel = stringResource(Res.string.unreact_confirm), destructive = true,
            onConfirm = {
                confirmUnreact = false
                val shown = note.mineReacted   // [#1139]
                launchSigned { reactGate.run(shown, expect = false) { repo.toggleReaction(note.event) } }
            },
            onDismiss = { confirmUnreact = false },
        )
    }
    if (showPicker) {
        ReactionPickerSheet(
            onPick = { content, imageUrl -> launchSigned { repo.publishReaction(note.event, content, imageUrl, announce = true) } },
            onDismiss = { showPicker = false },
            targetNote = note,
            onMake = { made -> launchSigned { repo.publishMadeReaction(note.event, made) } },
        )
    }
}
