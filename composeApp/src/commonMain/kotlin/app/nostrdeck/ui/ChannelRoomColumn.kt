package app.nostrdeck.ui

import app.nostrdeck.model.MadeEmoji
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import coil3.compose.AsyncImage
import nostr_deck_client.composeapp.generated.resources.chat_upload_failed
import nostr_deck_client.composeapp.generated.resources.compose_attach_image
import nostr_deck_client.composeapp.generated.resources.compose_attach_video
import nostr_deck_client.composeapp.generated.resources.compose_attachment
import nostr_deck_client.composeapp.generated.resources.chat_attach_remove
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nostrdeck.crypto.Nip19
import app.nostrdeck.model.ChannelMessage
import app.nostrdeck.model.ColumnSpec
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.theme.DeckColors
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.i18n.getString
import org.jetbrains.compose.resources.StringResource
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import kotlinx.coroutines.launch
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.delay

/**
 * 実データ配線済みのチャンネルルーム。[channelId] の kind:42 を購読・表示し、送信も行う。
 * Repository が無い場合は空表示（送信不可）にフォールバックする。
 */
@Composable
fun LiveChannelRoom(
    spec: ColumnSpec,
    channelId: String,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onPin: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    menu: ColumnMenuActions? = null,
    onBack: (() -> Unit)? = null,
    /** [#791] 本文の kind:42 へのリンクから開いたときの発言 id。届いたらその位置まで送って短く強調する。 */
    highlightMessageId: String? = null,
    /** [#1004] 発言のアイコン・名前を押したらその人のプロフィールを開く（[ChannelRoomColumn] へ渡す）。 */
    onOpenProfile: ((String) -> Unit)? = null,
) {
    val repo = LocalRepository.current
    if (repo == null) {
        ChannelRoomColumn(
            spec, emptyList(), modifier, listState, onPin = onPin, onClose = onClose, menu = menu, onBack = onBack,
            highlightMessageId = highlightMessageId, onOpenProfile = onOpenProfile,
        )
        return
    }
    DisposableEffect(spec.id) {
        repo.subscribeChannel(spec.id, channelId)
        onDispose {
            repo.unsubscribeColumn(spec.id)
            repo.unsubscribeColumn("${spec.id}_rx")
        }
    }
    val allMessages = remember(channelId) { repo.channelMessagesFeed(channelId) }.collectAsState().value
    // [#121] NIP-51 ミュート（ユーザー/ワード）をチャットにも適用する。LiveChannelRoom は
    // パブリックチャット(NIP-28)専用の入口なので、ここで濾せば DM(1:1) には影響しない。
    val muteMatcher = rememberMuteMatcher()
    val messages = remember(allMessages, muteMatcher) { allMessages.filter { !muteMatcher.muted(it) } }
    // 表示中メッセージへのリアクション(kind:7)を購読（id 群が変わるたび貼り直す）。
    val msgIds = remember(messages) { messages.map { it.event.id } }
    LaunchedEffect(msgIds) { repo.subscribeChannelReactions("${spec.id}_rx", msgIds) }
    // 本文中の npub メンションを @表示名 に解決するための名前マップ。
    val names by remember { repo.profileNames() }.collectAsState(emptyMap())
    // [#1117] 署名を伴う発行。署名の失敗（外部の署名アプリで拒否・時間切れ、解錠前）を受けてトーストで知らせる。
    // 以前は画面のスコープで投げっぱなしで、受ける箇所が無くアプリが落ちた。
    val launchSigned = rememberSignedLauncher()
    val toast = rememberToaster()
    val sendFailedMsg = stringResource(Res.string.dm_send_failed)
    // [#421] デッキのカラムは ⋯（[rememberColumnMenuActions]）に出すので、ここではデッキの外のときだけヘッダに出す。
    val joinItem = if (menu == null) rememberChannelJoinItem(channelId) else null
    val followingItem = if (menu == null) rememberChannelFollowingItem(channelId, spec.title) else null   // [#1061]
    ChannelRoomColumn(
        spec, messages, modifier, listState, onPin = onPin, onClose = onClose, menu = menu, onBack = onBack,
        overflow = listOfNotNull(joinItem, followingItem),
        names = names,
        highlightMessageId = highlightMessageId,
        onOpenProfile = onOpenProfile,
        // [#1117] 送れたかどうかを入力欄へ返す（送れなかったら、入力欄が文と返信先を戻す）。
        onSend = { text, replyTo ->
            signedOrFalse { repo.publishChannelMessage(channelId, text, replyTo?.event) }
                .also { ok -> if (!ok) toast(sendFailedMsg) }
        },
        onReact = { target, content, url -> launchSigned { repo.publishReaction(target, content, url, announce = true) } },   // [#732]
        onReactMade = { target, made -> launchSigned { repo.publishMadeReaction(target, made) } },   // [#775]
    )
}

/**
 * ROOM レンダラー：NIP-28 チャンネルルーム（kind:42）と DM の会話。
 * チャット型（最新が下・下部に常設入力欄）。reverseLayout で最初から下端アンカー
 * （読み込み後に最下部へ飛ぶジャンプは構造的に発生しない）。
 * [#858] デッキに固定したカラムも同じ形にする。以前はカラムだけフィード型（最新が上・✏️ボタンからモーダル）で、
 * 同じルームを固定カラムと通常の画面で行き来すると並びとスクロールの向きが逆になり使いにくかった。
 */
@Composable
fun ChannelRoomColumn(
    spec: ColumnSpec,
    messages: List<ChannelMessage>,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onPin: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    menu: ColumnMenuActions? = null,
    onBack: (() -> Unit)? = null,
    names: Map<String, String> = emptyMap(),
    /** 発言を送る。送れたら true（[#1117] false なら入力欄が文と返信先を戻す。失敗の知らせは呼び出し側が出す）。 */
    onSend: (suspend (String, ChannelMessage?) -> Boolean)? = null,
    onReact: ((NostrEvent, String, String?) -> Unit)? = null,
    /** [#775] ピッカーの「絵文字を作る」で作った絵文字でリアクションする。null なら作るボタンを出さない。 */
    onReactMade: ((NostrEvent, MadeEmoji) -> Unit)? = null,
    // 自分の投稿を右寄せ・明色バブルにするか。DM(1:1)は true（iMessage流）、パブチャは false（全左＝Slack流）。
    mineOnRight: Boolean = false,
    /** [#382] 非null ならヘッダのタイトルをタップできる（DM は相手のプロフィールを開く）。 */
    onTitleClick: (() -> Unit)? = null,
    titleClickLabel: String? = null,
    /** [#791] 一覧に届いたらその位置まで送って短く強調する発言 id（本文の kind:42 へのリンクから開いたとき）。 */
    highlightMessageId: String? = null,
    /** [#421] デッキの外（[menu] が null）のヘッダの ⋯ に出す操作（ルームの「参加する」など）。 */
    overflow: List<HeaderMenuItem> = emptyList(),
    /**
     * [#1004] 非null なら発言のアイコン・名前を押すとその人のプロフィールを開く（タイムラインの NoteItem の
     * onAuthorClick と同じ）。以前はどこにも処理が無く、チャットからプロフィールへ行けなかった。
     */
    onOpenProfile: ((String) -> Unit)? = null,
) {
    // 長押しで開いた操作対象。返信中のメッセージ／リアクションピッカー対象。
    var replyingTo by remember { mutableStateOf<ChannelMessage?>(null) }
    var pickerFor by remember { mutableStateOf<ChannelMessage?>(null) }
    // リストは「新しい順」で持ち、reverseLayout で下から描く（index 0 = 最新 = 下端）。
    // 連投まとめ（continuation）の「頭」は視覚上の上側（古い側）に出す。
    val ordered = remember(messages) {
        val rev = messages.asReversed()
        rev.mapIndexed { i, m ->
            val neighbor = rev.getOrNull(i + 1)
            val cont = neighbor != null && neighbor.event.pubkey == m.event.pubkey &&
                kotlin.math.abs(neighbor.event.createdAt - m.event.createdAt) < 300
            if (cont == m.continuation) m else m.copy(continuation = cont)
        }
    }
    val byId = remember(ordered) { ordered.associateBy { it.event.id } }
    // [#791] 強調する発言。一覧に届いた時点で 1 度だけその位置へ送り、下地を点けてから薄く消す。
    // 送ってから強調が消えるまでは、新着で最新側へ寄せる処理（下の LaunchedEffect）を止めて位置を保つ。
    // 送ったかどうかは保存する（ルームの上に別の詳細を重ねて戻ったとき、読んでいた位置から送り直さない）。
    val highlightIndex = highlightMessageId?.let { id -> ordered.indexOfFirst { it.event.id == id } } ?: -1
    val highlight = remember(highlightMessageId) { Animatable(0f) }
    var highlightJumped by rememberSaveable(highlightMessageId) { mutableStateOf(false) }
    var holdPosition by remember(highlightMessageId) { mutableStateOf(false) }
    LaunchedEffect(highlightMessageId, highlightIndex >= 0) {
        if (highlightIndex < 0 || highlightJumped) return@LaunchedEffect
        highlightJumped = true
        holdPosition = true
        try {
            listState.scrollToItem(highlightIndex)
            highlight.snapTo(1f)
            delay(HIGHLIGHT_HOLD_MS)
            highlight.animateTo(0f, tween(HIGHLIGHT_FADE_MS))
        } finally {
            holdPosition = false
        }
    }

    // 入力中（キーボード表示中）は、本文エリアへのタップを「フォーカス解除だけ」にする
    // （メッセージや返信ボタン等の操作を貫通させない）。
    var inputFocused by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    // [#858] デッキの固定カラムの入力欄に入力している間は、デッキのキーボードショートカットを止める。
    // 入力欄から抜けたら（本文のタップ・Esc）ショートカットの受け口へフォーカスを戻す。
    val shortcutToken = remember { Any() }
    val restoreDeckShortcuts = LocalRestoreDeckShortcuts.current
    DisposableEffect(shortcutToken) { onDispose { DeckTextInputFocus.set(shortcutToken, false) } }
    val leaveInput = {
        focusManager.clearFocus()
        restoreDeckShortcuts()
    }
    val listScope = rememberCoroutineScope()

    // [#106] edge-to-edge では IME はウィンドウをリサイズせず inset で届くので、下端の
    // Composer をキーボードへ追従させるには imePadding が要る。親（AppScaffold）が navbar と
    // Compact 時の BottomBar 高を consume 済みなので、ここは imePadding だけで正味（IME − それら）
    // が効き、入力欄がキーボード直上へ来る（[#858] デッキの固定カラムも同じ）。
    Column(
        modifier.background(DeckColors.Surface)
            .imePadding()
            .onPreviewKeyEvent { e ->
                // [#858] Esc で入力欄から抜ける（デッキではショートカットに戻る）。
                if (inputFocused && e.type == KeyEventType.KeyDown && e.key == Key.Escape) { leaveInput(); true } else false
            },
    ) {
        ColumnHeader(
            title = spec.title, subtitle = columnSubtitleFor(spec),
            leadingIcon = columnIcon(spec.kind), pinned = spec.pinned,
            iconTint = DeckColors.Zap, iconBg = DeckColors.Zap.copy(alpha = 0.14f),
            onPin = onPin, onClose = onClose, menu = menu, onBack = onBack,
            onTitleClick = onTitleClick, titleClickLabel = titleClickLabel,
            overflow = overflow,
        )
        HorizontalDivider(color = DeckColors.Border)
        Box(Modifier.weight(1f)) {
            LazyColumn(
                state = listState, modifier = Modifier.fillMaxSize(),
                reverseLayout = true,  // 下端アンカー（最新が下・ジャンプなし）
                contentPadding = androidx.compose.foundation.layout.PaddingValues(DeckSpace.Sm),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                items(ordered, key = { it.event.id }) { m ->
                    // [#791] 強調する発言だけ下地を敷く（透明度は描画時に読むので、消える間も再コンポーズしない）。
                    val flash = if (m.event.id == highlightMessageId) {
                        Modifier.drawBehind {
                            val a = highlight.value
                            if (a > 0f) {
                                drawRoundRect(
                                    DeckColors.Accent.copy(alpha = HIGHLIGHT_ALPHA * a),
                                    cornerRadius = CornerRadius(DeckRadius.Sm.toPx()),
                                )
                            }
                        }
                    } else Modifier
                    Box(flash) {
                        MessageBubble(
                            m,
                            parent = replyParentId(m)?.let { byId[it] },
                            names = names,
                            mineOnRight = mineOnRight,
                            onReply = if (onSend != null) ({ replyingTo = m }) else null,
                            onReact = if (onReact != null) ({ pickerFor = m }) else null,
                            onOpenProfile = onOpenProfile,
                        )
                    }
                }
            }
            // 入力中は本文エリアへのタップを吸収してフォーカス解除のみ（操作は貫通させない）。
            // タップは detectTapGestures が消費し、ドラッグ（スクロール）は下の LazyColumn へ通す。
            if (inputFocused) {
                Box(
                    Modifier.matchParentSize().pointerInput(Unit) {
                        detectTapGestures { leaveInput() }
                    },
                )
            }
            // [#858] 最新（下端）から離れているとき「N 件の新着」「最新へ戻る」を下端に出す（フィードの #52 と同じ判定）。
            val newCount = rememberNewItemsCount(ordered.map { it.event.id }, listState)
            ChatBottomPill(newCount, listState) { listScope.launch { listState.animateScrollToItem(0) } }
        }
        // 新着（index 0 = 下端）が届いたら、最新の近くにいるときだけ最新へ寄せる。
        // 上（過去）を読んでいる間は位置を保ち、指でスクロール中は割り込まない。
        // [#858] 自分の発言が届いたときは、どこを読んでいても最新へ送る（送った発言が見えるように）。
        LaunchedEffect(ordered.firstOrNull()?.event?.id) {
            if (holdPosition) return@LaunchedEffect   // [#791] 強調中の発言の位置を保つ
            val mine = ordered.firstOrNull()?.isMine == true
            if ((mine || listState.firstVisibleItemIndex <= 2) && !listState.isScrollInProgress) {
                listState.animateScrollToItem(0)
            }
        }
        if (onSend != null) {
            Composer(
                replyingTo = replyingTo,
                onCancelReply = { replyingTo = null },
                onSend = { text ->
                    // [#1117] 返信先は送信と同時に外し、送れなかったら戻す（待つ間に別の返信先を選んでいたら、そちらを残す）。
                    val target = replyingTo
                    replyingTo = null
                    onSend(text, target).also { ok -> if (!ok && replyingTo == null) replyingTo = target }
                },
                onFocusChanged = {
                    inputFocused = it
                    DeckTextInputFocus.set(shortcutToken, it)   // [#858]
                },
            )
        } else ComposerDisabled()
    }

    // リアクション（長押し→リアクション）: 既存の絵文字ピッカーを再利用し kind:7 を送る。
    val target = pickerFor
    if (target != null && onReact != null) {
        ReactionPickerSheet(
            onPick = { content, url -> onReact(target.event, content, url); pickerFor = null },
            onDismiss = { pickerFor = null },
            onMake = onReactMade?.let { react -> { made -> react(target.event, made); pickerFor = null } },
        )
    }
}

/** [#858] これより狭い入力欄（デッキの幅「狭」= 280dp）では、画像・動画のボタンを「＋」にまとめる。 */
private val COMPACT_COMPOSER_WIDTH = 320.dp

/** [#791] 強調の下地の濃さ（Accent の薄被せ。AccentWeak では一瞬の強調として弱すぎる）と、点けておく時間・消えるまでの時間。 */
private const val HIGHLIGHT_ALPHA = 0.18f
private const val HIGHLIGHT_HOLD_MS = 1_200L
private const val HIGHLIGHT_FADE_MS = 900

/** NIP-10: reply マーカー付き #e（返信元メッセージ id）。無ければ null。 */
private fun replyParentId(m: ChannelMessage): String? =
    m.event.tags.firstOrNull { it.size >= 4 && it[0] == "e" && it[3] == "reply" }?.get(1)

@Composable
private fun MessageBubble(
    m: ChannelMessage,
    parent: ChannelMessage?,
    names: Map<String, String>,
    onReply: (() -> Unit)?,
    onReact: (() -> Unit)?,
    mineOnRight: Boolean = false,
    onOpenProfile: ((String) -> Unit)? = null,
) {
    // [#1004] アイコンと名前を押したら発言した人のプロフィールへ
    val openAuthor: (() -> Unit)? = onOpenProfile?.let { open -> { open(m.event.pubkey) } }
    // [#dm-idiom] DM(1:1) は自分＝右寄せ・明色バブル（iMessage流）。パブチャは全員左寄せで統一し、
    // 自分の投稿は色反転の白ではなく少し明るいダークサーフェスで区別する（Slack/Discord流・Bubble 側）。
    val mineRight = mineOnRight && m.isMine
    // [#370] Zap: 投稿者に lud16 があるときだけ ⋯ のメニューに Zap を出す
    // （NoteItem の⚡と同じ条件）。押すと既存の ZapSheet フロー（NWC対応）を開く。
    val repo = LocalRepository.current
    val canZap = repo != null && !m.author.lud16.isNullOrBlank()
    var showZap by remember { mutableStateOf(false) }
    val onZap: (() -> Unit)? = if (canZap) ({ showZap = true }) else null
    // [#989] 吹き出しの横の ⋯ と、吹き出しの長押しで同じメニューを開く。
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().padding(top = if (m.continuation) 1.dp else 8.dp),
        horizontalArrangement = if (mineRight) Arrangement.End else Arrangement.Start,
    ) {
        if (!mineRight) AvatarSlot(m, openAuthor)
        // 吹き出しは画面幅の 78% までに制限し、⋯ はその外に置く（[bubbleColumnWidth]）。
        // 左寄せ時は画像/カードを吹き出しの幅いっぱいに、右寄せ(DM自分)時は内容幅で右に寄せる。
        // weight: 右寄せではアイコンが後ろに来るので、アイコンを置いた残りの幅から測る（先に測るとアイコンが欠ける）。
        Column(
            horizontalAlignment = if (mineRight) Alignment.End else Alignment.Start,
            modifier = Modifier.weight(1f, fill = false).bubbleColumnWidth(),
        ) {
            if (!m.continuation) {
                Row(verticalAlignment = Alignment.Bottom) {
                    // 長い表示名は省略（… ）。時刻は右に固定。
                    Text(
                        m.author.name, color = DeckColors.Accent2, fontSize = DeckType.Caption, fontWeight = DeckWeight.Name,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, false).let { if (openAuthor != null) it.clickable(onClick = openAuthor) else it },
                    )
                    Spacer(Modifier.width(DeckSpace.Xs))
                    Text(timeLabel(m.event.createdAt), color = DeckColors.Text3, fontSize = DeckType.Micro)
                }
                Spacer(Modifier.size(DeckSpace.Xs))
            }
            // 返信なら、返信元を一行引用で示す（誰への返信か分かるように）。
            if (parent != null) ReplyQuote(parent, m.isMine)
            // [#989] 吹き出しの横は ⋯ だけ（リプライ・リアクション・Zap もメニューに入れる）。以前は横に常設の
            // ボタンを並べていて（#107 #108）、狭いカラムや大きい表示ではそのぶん吹き出しが数文字の幅まで細くなっていた。
            // 左寄せは吹き出しの右、右寄せ(DM自分)は吹き出しの左に置く（画面端側に寄せない）。
            Row(verticalAlignment = Alignment.Bottom) {
                if (mineRight) {
                    MessageMenu(m, expanded = menu, onExpandedChange = { menu = it }, onReply = onReply, onReact = onReact, onZap = onZap)
                    Bubble(m, names = names, mineOnRight = mineOnRight, onLongPress = { menu = true }, modifier = Modifier.weight(1f, fill = false))
                } else {
                    Bubble(m, names = names, mineOnRight = mineOnRight, onLongPress = { menu = true }, modifier = Modifier.weight(1f, fill = false))
                    MessageMenu(m, expanded = menu, onExpandedChange = { menu = it }, onReply = onReply, onReact = onReact, onZap = onZap)
                }
            }
            // Slack 風の集約リアクション（絵文字 + 件数）。
            if (m.reactions.isNotEmpty()) {
                ReactionRow(m.reactions, modifier = Modifier.padding(top = DeckSpace.Xs))
            }
            // [#423] 相手の DM リレーの受理を確認できていない自分のメッセージ。タップで送り直す。
            if (m.unsent && m.isMine && repo != null) {
                Text(
                    stringResource(Res.string.unsent_tap_retry), color = DeckColors.Warn, fontSize = DeckType.Micro,
                    modifier = Modifier.padding(top = DeckSpace.Xs).clickable { repo.retryUnsentNow(m.event.id) },
                )
            }
        }
        if (mineRight) AvatarSlot(m, openAuthor)
    }
    // [#370] Zap シート（既存の ZapSheet フロー。e タグ + k=42 で zap request を発行）。
    if (showZap) {
        ChannelZapSheet(m, onDismiss = { showZap = false })
    }
}

/** 吹き出しの幅の上限（カラムの幅に対する割合）。 */
private const val BUBBLE_MAX_FRACTION = 0.78f

/** [#989] 吹き出しの横の ⋯。デッキの狭いカラムでも邪魔にならないよう IconSm + Text3 で控えめに。 */
private val MENU_BUTTON_SIZE = 28.dp
private val MENU_BUTTON_PADDING = 2.dp

/**
 * [#989] 吹き出しの列の幅。カラムの 78%（吹き出しの上限）に、横の ⋯ の領域を足す。
 * 以前は 78% の中に常設のボタンを並べていたので、ボタンのぶん吹き出しが細くなっていた。
 */
private fun Modifier.bubbleColumnWidth(): Modifier = layout { measurable, constraints ->
    val fixed = if (constraints.hasBoundedWidth) {
        val menuSlot = (MENU_BUTTON_SIZE + MENU_BUTTON_PADDING * 2).roundToPx()
        val width = minOf(constraints.maxWidth, (constraints.maxWidth * BUBBLE_MAX_FRACTION).roundToInt() + menuSlot)
        constraints.copy(minWidth = width, maxWidth = width)
    } else constraints
    val placeable = measurable.measure(fixed)
    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
}

/**
 * [#989] 発言の ⋯（吹き出しの長押しでも開く）。以前は吹き出しの横に常設していたリプライ・リアクション・Zap もここに入れる。
 * 並びは Web の ⋯ と同じ（リプライ → リアクション → Zap → コピー → ミュート / ブロック → 通報 → JSON）。
 * ミュート・ブロック・通報はパブリックチャット（kind:42）の他人の発言だけ（DM の発言は署名済みのイベントではない）。
 * [#321] 自分のパブリックチャットの発言（kind:42）には「削除をリクエスト」（JSON の前。Web #1016 と同じ並び）。
 */
@Composable
private fun MessageMenu(
    m: ChannelMessage,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onReply: (() -> Unit)?,
    onReact: (() -> Unit)?,
    onZap: (() -> Unit)?,
) {
    val repo = LocalRepository.current
    // [#351] 開発者モード ON なら、発言(kind:42)の生JSONの導線を出す。
    val devMode by (repo?.developerModeFlow()?.collectAsState()
        ?: remember { mutableStateOf(false) })
    val canModerate = repo != null && !m.isMine && m.event.kind == 42
    // [#321] 自分のパブリックチャット発言（kind:42）だけ NIP-09 削除リクエストを出せる（DM の発言は署名済みのイベントではない）。
    val canDelete = repo != null && m.isMine && m.event.kind == 42
    val clipboard = rememberClipboardCopy()
    val toast = rememberToaster()
    val scope = rememberCoroutineScope()
    var confirmMute by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }
    var showReport by remember { mutableStateOf(false) }
    var showJson by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val close = { onExpandedChange(false) }
    Box(Modifier.padding(horizontal = MENU_BUTTON_PADDING)) {
        Box(
            Modifier.size(MENU_BUTTON_SIZE).clip(CircleShape).clickable { onExpandedChange(true) },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.MoreHoriz, stringResource(Res.string.menu), tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconSm)) }
        DeckDropdownMenu(expanded = expanded, onDismissRequest = close) {
            if (onReply != null) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.chat_reply)) }, onClick = { close(); onReply() })
            }
            if (onReact != null) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.section_reaction)) }, onClick = { close(); onReact() })
            }
            // [#370] Zap（投稿者に lud16 があるときだけ渡される）。
            if (onZap != null) {
                DropdownMenuItem(text = { Text(stringResource(Res.string.chat_zap)) }, onClick = { close(); onZap() })
            }
            if (onReply != null || onReact != null || onZap != null) HorizontalDivider(color = DeckColors.Border)
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.note_copy_text)) },
                onClick = { close(); clipboard(m.event.content) },
            )
            if (canModerate) {
                // [#963] NoteItem の ⋯ と同じ。ミュート（非公開）とブロック（公開）の両方を出し、ブロック中なら解除だけ。
                val mutedUsers by (repo?.mutedUsersFlow()?.collectAsState(emptySet())
                    ?: remember { mutableStateOf(emptySet<String>()) })
                val blockedUsers by (repo?.blockedUsersFlow()?.collectAsState(emptySet())
                    ?: remember { mutableStateOf(emptySet<String>()) })
                val isBlocked = m.event.pubkey in blockedUsers
                val isMuted = !isBlocked && m.event.pubkey in mutedUsers
                // 解除はすぐ実行する（確認なし）。結果はトーストで知らせる。
                val unmute = { done: StringResource ->
                    scope.launch {
                        withContext(NonCancellable) {
                            toast(getString(if (repo?.unmuteUser(m.event.pubkey) == true) done else Res.string.note_mute_locked))
                        }
                    }
                }
                if (isBlocked) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.note_unblock_user)) },
                        onClick = { close(); unmute(Res.string.note_unblocked_toast) },
                    )
                } else {
                    DropdownMenuItem(
                        text = { Text(stringResource(if (isMuted) Res.string.note_unmute_user else Res.string.note_mute_user)) },
                        onClick = { close(); if (isMuted) unmute(Res.string.note_unmuted_toast) else confirmMute = true },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.note_block_user)) },
                        onClick = { close(); confirmBlock = true },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.note_report), color = DeckColors.Warn) },
                    onClick = { close(); showReport = true },
                )
            }
            // [#321] 削除リクエスト。投稿の ⋯ と同じく Warn 色・確認ダイアログ付き。
            if (canDelete) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.note_request_delete), color = DeckColors.Warn) },
                    onClick = { close(); confirmDelete = true },
                )
            }
            if (devMode) {
                HorizontalDivider(color = DeckColors.Border)
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.note_view_json)) },
                    onClick = { close(); showJson = true },
                )
            }
        }
    }

    // [#94] ミュートの確認（非公開。通報なし）。ミュートした発言はすぐ消えるので、保存とトーストは最後までやりきる。
    if (confirmMute) {
        DeckConfirmDialog(
            title = stringResource(Res.string.mute_confirm_title),
            text = stringResource(Res.string.mute_confirm_text),
            confirmLabel = stringResource(Res.string.mute_confirm), destructive = true,
            onConfirm = {
                confirmMute = false
                scope.launch {
                    withContext(NonCancellable) {
                        toast(
                            if (repo?.muteUserPrivate(m.event.pubkey) == true) getString(Res.string.muted_toast)
                            else getString(Res.string.mute_change_failed)
                        )
                    }
                }
            },
            onDismiss = { confirmMute = false },
        )
    }
    // [#951][#963] ブロック（公開でミュート）。結果のトーストは App が [EventRepository.blockResultFlow] を受けて出す。
    if (confirmBlock) {
        DeckConfirmDialog(
            title = stringResource(Res.string.block_confirm_title),
            text = stringResource(Res.string.block_confirm_text),
            confirmLabel = stringResource(Res.string.block_confirm), destructive = true,
            onConfirm = {
                confirmBlock = false
                repo?.blockUser(m.event.pubkey, m.event)   // [#961] 開発者への知らせに押した発言も添える
            },
            onDismiss = { confirmBlock = false },
        )
    }
    // [#6] 通報（NIP-56 kind:1984）。理由を選んで発言を通報する。
    if (showReport) {
        ReportDialog(
            onPick = { type ->
                showReport = false
                // [#1117] 署名できなかったら「通報しました」を出さず、失敗を知らせる（投げっぱなしだと落ちる）。
                scope.launch {
                    toast(getString(if (signedOrFalse { repo?.reportNote(m.event, type) }) Res.string.reported_toast else Res.string.signed_action_failed))
                }
            },
            onDismiss = { showReport = false },
        )
    }
    if (showJson) {
        EventJsonDialog(m.event.id, onDismiss = { showJson = false })
    }
    // [#321] 投稿の削除（NoteItem）と同じダイアログ・トースト。消える保証はないことを本文で明示する。
    // 手元からは requestDelete が DB から消すので、チャンネルの一覧（messagesByChannel）からもそのまま消える。
    // 消えるとこの行も無くなるので、トーストまでは最後までやりきる（ミュートと同じ）。
    if (confirmDelete) {
        DeckConfirmDialog(
            title = stringResource(Res.string.note_delete_title),
            text = stringResource(Res.string.note_delete_text),
            confirmLabel = stringResource(Res.string.note_delete_confirm), destructive = true,
            onConfirm = {
                confirmDelete = false
                scope.launch {
                    withContext(NonCancellable) {
                        val ok = repo?.requestDelete(m.event) == true
                        toast(getString(if (ok) Res.string.note_delete_sent else Res.string.note_delete_failed))
                    }
                }
            },
            onDismiss = { confirmDelete = false },
        )
    }
}

/**
 * 返信元メッセージの一行プレビュー（↩︎ 名前: 本文）。
 * [#254] 見た目の実体は共通部品 [ReplyContextLine]（kind:1 の返信と同一の見え方に統一）。
 */
@Composable
private fun ReplyQuote(parent: ChannelMessage, mine: Boolean) {
    ReplyContextLine(
        name = parent.author.name,
        content = parent.event.content,
        avatarSeed = parent.event.pubkey,
        avatarUrl = parent.author.pictureUrl,
        modifier = Modifier.padding(bottom = DeckSpace.Xs),
    )
}

@Composable
private fun AvatarSlot(m: ChannelMessage, onClick: (() -> Unit)? = null) {
    // アイコンサイズ/上パディングはタイムライン(NoteItem)と揃える。連投(continuation)は
    // アイコン非表示だが、幅はアイコンと同じだけ確保して本文の左端がズレないようにする(#3)。
    Box(Modifier.padding(horizontal = DeckSpace.Sm)) {
        if (!m.continuation) {
            // [#1004] 押すとプロフィール（連投の行はアイコンが無いので何もしない）
            Avatar(
                m.author.name, m.author.pictureUrl,
                Modifier.padding(top = DeckSpace.Xs)
                    .let { if (onClick != null) it.clickable(onClick = onClick) else it },   // NoteItem と同じ（猫耳を切らないよう clip しない）
                size = DeckDimens.AvatarSize,
                pubkey = m.event.pubkey,   // [#378] 猫耳判定用
            )
        } else {
            Spacer(Modifier.size(DeckDimens.AvatarSize))
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    m: ChannelMessage,
    names: Map<String, String>,
    /** [#989] 長押しで発言の ⋯ のメニュー（[MessageMenu]）を開く。 */
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    mineOnRight: Boolean = false,
) {
    // グラデ禁止・モノクロ。
    //  - DM 自分(mineRight): 明色べた塗り(Accent)＋暗色文字（iMessage流）。角は右上を少し詰める。
    //  - それ以外: 相手=Surface2 / パブチャ自分=少し明るい Surface3。文字は明色。
    val mineRight = mineOnRight && m.isMine
    val shape = if (mineRight) RoundedCornerShape(DeckRadius.Md, DeckRadius.Sm, DeckRadius.Md, DeckRadius.Md)
    else RoundedCornerShape(DeckRadius.Sm, DeckRadius.Md, DeckRadius.Md, DeckRadius.Md)
    val bgColor = when {
        mineRight -> DeckColors.Accent
        m.isMine -> DeckColors.Surface3
        else -> DeckColors.Surface2
    }
    val textColor = if (mineRight) DeckColors.Bg else DeckColors.Text
    // 自分の吹き出し（アクセント色の地）は地の色に埋もれない暗色のまま。ほかはリンク色（[#1201]）
    val linkColor = if (mineRight) DeckColors.Bg else DeckColors.Link
    // タイムライン(NoteItem)と同じコンテンツ処理:
    //  - 画像URLは本文から除去し、吹き出しの下にサムネ([NoteImages])で表示（LINE/WhatsApp 風）
    //  - :shortcode: はインライン画像、@メンション/#タグ/リンクは装飾（[CollapsibleText]→[noteAnnotated]）
    //  - YouTube/Spotify/OGP/動画は吹き出しの下にカード([LinkEmbeds])
    // [#326] extractMedia の first は「メディアURLを除いた表示本文」。剥がすものが無ければ原文が
    // そのまま返り、null は「表示する本文が残らなかった」＝画像のみ/動画のみの投稿だけを意味する。
    // 以前はここで images の空かどうかを見て原文へ戻しており、**動画のみの発言でURLが出ていた**。
    val media = remember(m.event.content) { extractMedia(m.event.content) }
    val images = media.second
    val bodyText = media.first
    val emojis = remember(m.event.tags) {
        m.event.tags.filter { it.size >= 3 && it[0] == "emoji" }.associate { it[1] to it[2] }
    }
    Column(modifier) {
        // 本文（画像URL除去済み）。画像のみの投稿（本文が空）では吹き出しを出さず画像だけにする。
        if (bodyText != null) {
            Box(
                Modifier.clip(shape).background(bgColor)
                    .combinedClickable(onClick = {}, onLongClick = onLongPress)
                    .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
            ) {
                CollapsibleText(bodyText, emojis = emojis, color = textColor, linkColor = linkColor, authorPubkey = m.event.pubkey)   // [#378]
            }
        }
        // 画像（吹き出しの下）。1枚/グリッド/カルーセルは NoteImages が出し分ける。
        if (images.isNotEmpty()) {
            Spacer(Modifier.size(DeckSpace.Xs))
            NoteImages(images)
        }
        // リンク埋め込み（吹き出しの下）。埋め込み対象が無ければ何も描かない。
        LinkEmbeds(m.event.content, tags = m.event.tags, modifier = Modifier.padding(top = DeckSpace.Xs))
    }
}

/**
 * チャット用入力欄。[#109] 通常投稿の Composer と同じ規則で、
 *  - 絵文字ボタン → ピッカーでカーソル位置に挿入（カスタムは ":shortcode:"、送信時に NIP-30 emoji タグ化）
 *  - カーソル直前の "@…" でメンション補完（選択で nostr:npub 挿入、送信時に p タグ化）
 *  - カーソル直前の ":…" でカスタム絵文字のインライン補完
 * 補完 UI・挿入ヘルパーは ComposeSheet と共用（MentionRow / EmojiSuggestChip / insertAtCursor 等）。
 */
@Composable
private fun Composer(
    replyingTo: ChannelMessage?,
    onCancelReply: () -> Unit,
    /** 送れたら true。false なら文を入力欄へ戻す（[#1117]）。 */
    onSend: suspend (String) -> Boolean,
    onFocusChanged: (Boolean) -> Unit = {},
) {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val toast = rememberToaster()
    // カーソル位置を知るため TextFieldValue で保持（任意位置へメンション/絵文字を挿入するため）。
    var field by remember { mutableStateOf(TextFieldValue("")) }
    var showEmojiPicker by remember { mutableStateOf(false) }

    // [#304] 添付（画像/動画）。投稿画面と同じ仕組み: 追加時に圧縮を走らせ、
    // アップロードは送信時にまとめて行う。解像度は設定の既定（中）に従う。
    val images = remember { mutableStateListOf<ComposeAttachment>() }
    val videos = remember { mutableStateListOf<VideoAttachment>() }
    var sending by remember { mutableStateOf(false) }
    val imgPrefs by (
        repo?.imageCompressionFlow()?.collectAsState()
            ?: remember { mutableStateOf(app.nostrdeck.model.ImageCompressionPrefs.DEFAULT) }
        )
    val videoPrefs by (
        repo?.videoCompressionFlow()?.collectAsState()
            ?: remember { mutableStateOf(app.nostrdeck.model.VideoCompressionPrefs.DEFAULT) }
        )
    val videoProcessor = rememberVideoProcessor()
    var resolution by remember { mutableStateOf(ImageResolution.MID) }
    // 添付リストへ追加し、追加時に圧縮を走らせる。ピッカーと貼り付け（[#795]）で共用。
    val addImages: (List<PickedImage>) -> Unit = { picked ->
        picked.forEach { p ->
            val att = ComposeAttachment(p)
            images.add(att)
            scope.launch { att.compress(resolution, imgPrefs) }
        }
    }
    val picker = rememberImagePicker { picked -> addImages(picked) }
    val videoPicker = rememberVideoPicker { picked ->
        picked?.let { p ->
            val att = VideoAttachment(p)
            videos.add(att)
            scope.launch { att.compress(videoProcessor, videoPrefs.heightFor(resolution)) }
        }
    }
    // 解像度チップを変えたら添付済みを圧縮し直す。
    LaunchedEffect(resolution, imgPrefs, videoPrefs) {
        images.forEach { att -> scope.launch { att.compress(resolution, imgPrefs) } }
        videos.forEach { att -> scope.launch { att.compress(videoProcessor, videoPrefs.heightFor(resolution)) } }
    }

    val text = field.text
    val hasMedia = images.isNotEmpty() || videos.isNotEmpty()
    val canSend = (text.isNotBlank() || hasMedia) && !sending
    val uploadFailMsg = stringResource(Res.string.chat_upload_failed)
    // [#1117] 入力欄は送信と同時に空にし（続けて打てるように）、送れなかったら文を戻す。以前は結果を見ずに
    // 空にしていたので、署名に失敗すると（外部の署名アプリで拒否・時間切れ、解錠前）打った文が消えた。
    val sendOrRestore: suspend (String) -> Unit = { body ->
        if (!onSend(body)) {
            val restored = restoreUnsentText(field.text, body)
            field = TextFieldValue(restored, TextRange(restored.length))
        }
    }
    val send = {
        if (canSend) {
            if (!hasMedia) {
                val body = text.trim()
                field = TextFieldValue("")
                scope.launch { sendOrRestore(body) }
            } else {
                // メディアがあるときは先にアップロードし、URL を本文へ連結して送る。
                sending = true
                val body = text.trim()
                scope.launch {
                    // [#685] 端末で変換済みの動画はサーバの再変換を断る（no_transform）。
                    // [#1105] 圧縮が終わる前に送っても、元の画像（撮影場所などが入ったまま）は送らない。その場で加工してから送る
                    // （投稿シートと同じ）。
                    val urls = images.map { it.processed ?: processImage(it.src, imgPrefs.maxDimFor(resolution), imgPrefs.quality, it.edit) }
                        .map { p -> repo?.uploadImage(p.bytes, p.mime, p.name) } +
                        videos.map { v ->
                            val p = v.processed ?: v.src
                            repo?.uploadImage(p.bytes, p.mime, p.name, noTransform = p !== v.src)
                        }
                    if (urls.any { it.isNullOrBlank() }) {
                        // 1件でも失敗したらメディア欠けで送らない。添付は残して再試行できるようにする。
                        toast(uploadFailMsg)
                        sending = false
                    } else {
                        field = TextFieldValue("")
                        images.clear(); videos.clear()
                        sending = false
                        // [#1117] 送れなかったら、アップロード済みの URL ごと文を戻す（もう一度送ればそのまま送れる）。
                        sendOrRestore((listOf(body) + urls.filterNotNull()).filter { it.isNotBlank() }.joinToString("\n"))
                    }
                }
            }
        }
    }

    // 補完はカーソル直前のトークンに対して行う（ComposeSheet と同じ規則）。
    val before = text.substring(0, field.selection.start.coerceIn(0, text.length))
    val activeMention: String? = run {
        val idx = before.lastIndexOf('@')
        if (idx < 0) return@run null
        if (idx > 0 && !before[idx - 1].isWhitespace()) return@run null
        val frag = before.substring(idx + 1)
        if (frag.isNotEmpty() && frag.all { it.isLetterOrDigit() || it == '_' || it == '.' }) frag else null
    }
    // [#250] ComposeSheet と同じ理由でメインスレッド同期 DB をやめ、デバウンス + Default 実行に。
    var mentionCandidates by remember { mutableStateOf(emptyList<app.nostrdeck.model.Profile>()) }
    LaunchedEffect(activeMention) {
        if (activeMention == null) { mentionCandidates = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(120)
        mentionCandidates = repo?.searchProfiles(activeMention, limit = 4).orEmpty()
    }
    val customEmojis = (repo?.let { r -> remember(r) { r.customEmojisFlow() } })?.collectAsState(emptyList())?.value ?: emptyList()
    val activeEmoji: String? = run {
        val idx = before.lastIndexOf(':')
        if (idx < 0) return@run null
        if (idx > 0 && !before[idx - 1].isWhitespace()) return@run null   // http:// 等を誤検出しない
        val frag = before.substring(idx + 1)
        if (frag.isNotEmpty() && frag.all { it.isLetterOrDigit() || it == '_' || it == '+' || it == '-' }) frag else null
    }
    val emojiCandidates = if (activeEmoji != null) {
        customEmojis.filter { it.shortcode.startsWith(activeEmoji, ignoreCase = true) }.take(8)
    } else emptyList()

    Column(Modifier.fillMaxWidth().background(DeckColors.Surface)) {
    // 返信中バナー（誰に返信しているか＋取り消し）。
    if (replyingTo != null) {
        Row(
            Modifier.fillMaxWidth().padding(start = DeckSpace.Md, end = DeckSpace.Sm, top = DeckSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Outlined.Reply, null, tint = DeckColors.Accent2, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(DeckSpace.Xs))
            Text(
                stringResource(Res.string.chat_reply_to_fmt, replyingTo.author.name, replyingTo.event.content),
                color = DeckColors.Text3, fontSize = DeckType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // 返信キャンセル（インライン補助操作・32dp 実タップ領域）。
            Box(
                Modifier.size(DeckDimens.TouchTargetXs).clip(CircleShape).clickable(onClick = onCancelReply),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.Close, stringResource(Res.string.chat_cancel_reply), tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconSm)) }
        }
    }
    // [#109] 入力中の候補（入力欄の直上）。絵文字 > メンション の優先で1種のみ出す。
    if (emojiCandidates.isNotEmpty()) {
        LazyRow(
            Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            items(emojiCandidates, key = { it.shortcode }) { e ->
                EmojiSuggestChip(e) { field = insertEmojiShortcode(field, e.shortcode) }
            }
        }
    } else if (mentionCandidates.isNotEmpty()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md)) {
            mentionCandidates.forEach { p ->
                MentionRow(p) { field = completeMention(field, Nip19.hexToNpub(p.pubkey)) }
            }
        }
    }
    // [#304] 添付のサムネ列。入力欄の上に出し、× で外せる。解像度チップは添付があるときだけ。
    if (images.isNotEmpty() || videos.isNotEmpty()) {
        LazyRow(
            Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs),
            horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm),
        ) {
            items(images) { att ->
                ChatAttachThumb(
                    bytes = (att.processed ?: att.src).bytes,
                    processing = att.processing,
                    isVideo = false,
                    onRemove = { images.remove(att) },
                )
            }
            items(videos) { att ->
                ChatAttachThumb(
                    bytes = null,
                    processing = att.processing,
                    isVideo = true,
                    onRemove = { videos.remove(att) },
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs),
            horizontalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ImageResolution.entries.forEach { r ->
                val on = r == resolution
                Text(
                    stringResource(r.label),
                    color = if (on) DeckColors.Bg else DeckColors.Text3,
                    fontSize = DeckType.Label,
                    modifier = Modifier.clip(RoundedCornerShape(DeckRadius.Full))
                        .background(if (on) DeckColors.Accent else DeckColors.Surface2)
                        .clickable { resolution = r }
                        .padding(horizontal = DeckSpace.Sm, vertical = 3.dp),
                )
            }
        }
    }
    // [#858] デッキの幅「狭」のカラムでは、画像・動画のボタンを「＋」1 つにまとめて入力欄の幅を確保する。
    BoxWithConstraints(Modifier.fillMaxWidth()) {
    val compactAttach = maxWidth < COMPACT_COMPOSER_WIDTH
    Row(
        Modifier.fillMaxWidth().padding(DeckSpace.Md, DeckSpace.Sm),
        // 複数行入力で枠が縦に伸びたとき、絵文字/送信ボタンは下端に沿わせる（チャットの定番）。
        verticalAlignment = Alignment.Bottom,
    ) {
        // 絵文字ピッカー（Unicode + 自分のカスタム絵文字）。カーソル位置に挿入。
        Box(
            Modifier.size(DeckDimens.TouchTargetXs).clip(CircleShape).clickable { showEmojiPicker = true },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.Mood, stringResource(Res.string.compose_insert_emoji), tint = DeckColors.Text2, modifier = Modifier.size(DeckDimens.IconLg)) }
        Spacer(Modifier.width(DeckSpace.Xs))
        // 入力欄の丸枠。プレースホルダーと BasicTextField の行高差で空↔入力時に枠が
        // 伸縮しないよう、最小高（タップ領域 Sm 相当）を確保して安定させる（#106）。
        // 角丸は Full(=999,ピル)だと複数行で左右が半円になり不格好なので、複数行でも
        // 破綻しない固定 Lg。本文サイズに合わせて可読性を上げ、伸び過ぎは maxLines で抑える。
        Box(
            Modifier.weight(1f).heightIn(min = DeckDimens.TouchTargetSm)
                .clip(RoundedCornerShape(DeckRadius.Lg)).background(DeckColors.Surface2)
                .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (text.isEmpty()) {
                Text(
                    stringResource(Res.string.chat_input_placeholder), color = DeckColors.Text3, fontSize = DeckType.Body,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            // [#795] 入力欄への貼り付けでクリップボードの画像を添付（投稿画面と同じ部品）。送信中は横取りしない。
            PasteImageHost(onImages = addImages, enabled = !sending) { pasteModifier ->
                BasicTextField(
                    value = field,
                    onValueChange = { field = it },
                    textStyle = TextStyle(color = DeckColors.Text, fontSize = DeckType.Body),
                    cursorBrush = SolidColor(DeckColors.Accent),
                    maxLines = 6,
                    modifier = Modifier.fillMaxWidth()
                        .onFocusChanged { onFocusChanged(it.isFocused) }
                        .then(pasteModifier),
                )
            }
        }
        Spacer(Modifier.width(DeckSpace.Xs))
        // [#304] 画像/動画の添付。押した順に添付され、圧縮は追加時に走る。
        if (compactAttach) {
            // [#858] 狭いときは「＋」からメニューで選ぶ。
            var attachMenu by remember { mutableStateOf(false) }
            Box {
                Box(
                    Modifier.size(DeckDimens.TouchTargetSm).clip(CircleShape)
                        .clickable(enabled = !sending) { attachMenu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Outlined.Add, stringResource(Res.string.chat_attach_menu),
                        tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconSm),
                    )
                }
                DeckDropdownMenu(expanded = attachMenu, onDismissRequest = { attachMenu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.compose_attach_image)) },
                        leadingIcon = { Icon(Icons.Outlined.Image, null, modifier = Modifier.size(DeckDimens.IconMd)) },
                        onClick = { attachMenu = false; picker.launch() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(Res.string.compose_attach_video)) },
                        leadingIcon = { Icon(Icons.Outlined.Videocam, null, modifier = Modifier.size(DeckDimens.IconMd)) },
                        onClick = { attachMenu = false; videoPicker.launch() },
                    )
                }
            }
        } else {
            Box(
                Modifier.size(DeckDimens.TouchTargetSm).clip(CircleShape)
                    .clickable(enabled = !sending) { picker.launch() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Image, stringResource(Res.string.compose_attach_image),
                    tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconSm),
                )
            }
            Box(
                Modifier.size(DeckDimens.TouchTargetSm).clip(CircleShape)
                    .clickable(enabled = !sending) { videoPicker.launch() },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Outlined.Videocam, stringResource(Res.string.compose_attach_video),
                    tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconSm),
                )
            }
        }
        Spacer(Modifier.width(DeckSpace.Xs))
        Box(
            Modifier.size(DeckDimens.TouchTargetSm).clip(CircleShape)
                .background(if (canSend) DeckColors.Accent else DeckColors.Surface2)
                .clickable(enabled = canSend, onClick = send),
            contentAlignment = Alignment.Center,
        ) {
            if (sending) {
                CircularProgressIndicator(
                    color = DeckColors.Text3, strokeWidth = 2.dp, modifier = Modifier.size(16.dp),
                )
            } else {
                Icon(
                    Icons.AutoMirrored.Outlined.Send, stringResource(Res.string.send),
                    tint = if (canSend) DeckColors.Bg else DeckColors.Text3, modifier = Modifier.size(16.dp),
                )
            }
        }
    }
    }
    }

    // 絵文字ピッカー（リアクションと同じ UI）。選択したものをカーソル位置へ挿入する。
    // Unicode はその文字を、カスタムは ":shortcode:"（送信時に NIP-30 emoji タグ化）を挿入。
    if (showEmojiPicker) {
        ReactionPickerSheet(
            onPick = { content, _ -> field = insertAtCursor(field, if (content.endsWith(":")) "$content " else content) },
            onDismiss = { showEmojiPicker = false },
        )
    }
}

/** 送信できない文脈（サンプル/未ログイン等）の見た目だけの入力欄。 */
@Composable
private fun ComposerDisabled() {
    Row(
        Modifier.fillMaxWidth().background(DeckColors.Surface).padding(DeckSpace.Md, DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.chat_input_placeholder), color = DeckColors.Text3, fontSize = DeckType.Caption,
            modifier = Modifier.weight(1f).clip(RoundedCornerShape(DeckRadius.Full))
                .background(DeckColors.Surface2).padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
        )
        Spacer(Modifier.width(DeckSpace.Sm))
        Box(
            Modifier.size(DeckDimens.TouchTargetSm).clip(CircleShape).background(DeckColors.Surface2),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.AutoMirrored.Outlined.Send, stringResource(Res.string.send), tint = DeckColors.Text3, modifier = Modifier.size(16.dp)) }
    }
}

/** [#304] チャットの添付サムネ1枚。圧縮中はスピナー、動画はフィルムアイコン。× で外す。 */
@Composable
private fun ChatAttachThumb(
    bytes: ByteArray?,
    processing: Boolean,
    isVideo: Boolean,
    onRemove: () -> Unit,
) {
    Box {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(DeckRadius.Sm)).background(DeckColors.Surface3),
            contentAlignment = Alignment.Center,
        ) {
            when {
                processing -> CircularProgressIndicator(
                    color = DeckColors.Text3, strokeWidth = 2.dp, modifier = Modifier.size(18.dp),
                )
                isVideo -> Icon(
                    Icons.Outlined.Movie, stringResource(Res.string.compose_attach_video),
                    tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
                )
                bytes != null -> AsyncImage(
                    model = bytes,
                    contentDescription = stringResource(Res.string.compose_attachment),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Box(
            Modifier.align(Alignment.TopEnd).padding(2.dp).size(18.dp)
                .clip(CircleShape).background(DeckColors.Bg.copy(alpha = 0.8f))
                .clickable(onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Outlined.Close, stringResource(Res.string.chat_attach_remove),
                tint = DeckColors.Text2, modifier = Modifier.size(12.dp),
            )
        }
    }
}
