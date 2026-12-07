package app.nostrdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.outlined.AlternateEmail
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.WavingHand
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nostrdeck.model.ColumnSpec
import app.nostrdeck.model.NotificationKind
import app.nostrdeck.model.NotificationUi
import app.nostrdeck.model.NoteUi
import app.nostrdeck.state.DeckState
import app.nostrdeck.state.NOTIFICATIONS_SCREEN_SCROLL_ID
import app.nostrdeck.state.DetailRoute
import app.nostrdeck.state.detailRouteForEvent
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckDensity
import app.nostrdeck.theme.DeckDimens
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NotificationFilter
import app.nostrdeck.theme.DeckRadius

/**
 * [M10-notif] 通知（単一フィード・全幅）。自分(#p)宛のリプライ/メンション/リアクション/リポストを
 * 実データで新しい順に表示。タップで対象スレッド、アバター/名前で相手のプロフィールを開く。
 */
@Composable
fun NotificationsScreen(state: DeckState) {
    val repo = LocalRepository.current
    if (repo == null) {
        DetailPlaceholder(stringResource(Res.string.notif_unavailable))
        return
    }
    DisposableEffect(Unit) {
        repo.subscribeNotifications("notifications")
        onDispose { repo.unsubscribeColumn("notifications") }
    }
    // 通知タブ（全幅）は常にミュートを適用（カラムのような目トグルは無し）。
    val mute = rememberMuteMatcher()
    val followingOnly = EventRepository.NOTIFICATIONS_SCREEN_ID in repo.notifFollowingOnlyColumns().collectAsState().value
    // [#1131] 相手で絞ってから 200 件を取る（Zap の受領は相手で絞れないので、下の絞り込みも残す）
    val all = remember(followingOnly) { repo.notificationsFeed(followingOnly, hideMuted = true) }.collectAsState().value
    val items = rememberFollowingOnly(all.filterNot { mute.muted(it) }, followingOnly)
    val listState = rememberLazyListState()
    // [#991] 見ているときに「通知」を押したら先頭（最新）へ戻す。指で触って止められたときも要求は消す。
    LaunchedEffect(state.scrollTopTarget) {
        if (state.scrollTopTarget != NOTIFICATIONS_SCREEN_SCROLL_ID) return@LaunchedEffect
        try {
            listState.scrollToTopQuickly()
        } finally {
            state.consumeScrollTop()
        }
    }

    Column(Modifier.fillMaxSize().background(DeckColors.Surface)) {
        ColumnHeader(
            title = stringResource(Res.string.tpl_notifications), subtitle = stringResource(Res.string.notif_subtitle),
            leadingIcon = Icons.Outlined.Notifications, pinned = false,
            trailing = {
                NotificationHeaderTrailing(items, followingOnly) {
                    repo.setNotifFollowingOnly(EventRepository.NOTIFICATIONS_SCREEN_ID, !followingOnly)
                }
            },
        )
        HorizontalDivider(color = DeckColors.Border)
        NotificationsBody(
            items, listState,
            followingOnly = followingOnly,
            onNoticeClick = rememberNotificationOpener(state),  // [#837]
            onActorClick = { pk -> state.openProfile(pk) },
            // [#254] 引っ張って更新: REQ を張り直してリレーから取り直す。
            onRefresh = { repo.unsubscribeColumn("notifications"); repo.subscribeNotifications("notifications") },
            // [#876] 返信・引用リポストは投稿画面を開く。
            onReply = { note -> state.replyTo = note.event; state.showCompose = true },
            onQuote = { note -> state.quoting = note.event; state.showCompose = true },
        )
    }
}

/**
 * 通知の対象を開く。DM は相手との会話、対象が kind:42 / 40（パブリックチャット）ならルームを重ね、
 * 他はスレッドを開く。
 *
 * [#419] 通知の行をタップしたときの**唯一の振り分け口**。通知画面・通知カラムだけでなく、
 * フォロー中TLに混ざった通知もここを通す（以前は TL 側が id だけ受け取って常にスレッドを
 * 開いており、DM は本文がスレッドに出て、チャンネルの通知もルームではなくスレッドが開いていた）。
 *
 * [#837] チャットの発言（kind:42）は「パブリックチャット」の画面へ移らず、本文のリンク（#791）と同じく
 * ルームを詳細に重ねて発言の位置へ送る（戻ると通知へ戻る）。対象が手元に無く kind が分からなければ
 * [openEvent]（本文リンクと同じ判定: 手元のイベント → チャンネル一覧 → 取得して待つ）に任せる。
 * [openEvent] が無ければ（プレビュー等）従来どおりスレッド。
 */
internal fun openNotificationTarget(
    state: DeckState,
    n: NotificationUi,
    openEvent: ((eventId: String) -> Unit)? = null,
) {
    // [#419] DM 通知は相手との会話を開く（対象ノートが無いので id でスレッドを開いても空になる）。
    if (n.kind == NotificationKind.DM) {
        state.clearDetail()
        state.dmThread = n.actor.pubkey
        state.navDest = app.nostrdeck.state.NavDest.DM
        return
    }
    // [#1024] Yo と、プロフィール（kind:0）へのリアクションは、対象が投稿ではない。相手のプロフィールを開く。
    if (n.kind == NotificationKind.YO || n.targetIsProfile) {
        state.openProfile(n.actor.pubkey)
        return
    }
    val route = notificationRoute(n)
    // [#901] リアクションの通知は、相手のリアクション（kind:7）そのものを開く。スレッド画面が元の投稿に付け替え、
    // そのリアクションの行を光らせる（対象がチャンネルの発言などスレッド以外に開くものはそのまま）。
    if (n.kind == NotificationKind.REACTION && route is DetailRoute.ThreadView) {
        if (openEvent != null) openEvent(n.id) else state.openThreadDetail(n.id)
        return
    }
    route?.let { state.openDetail(it); return }
    val targetId = n.targetNoteId ?: n.id
    if (openEvent != null) openEvent(targetId) else state.openThreadDetail(targetId)
}

/**
 * [#837] 通知の行の開き先のうち、[NotificationUi] だけで決まるもの。決まらなければ null（取得して決める）。
 *  - 対象が無い（メンション等）… 通知そのもののスレッド（通知は kind:1 / 1111 等で、チャンネルではない）
 *  - 対象が kind:42 … root のチャンネルのルーム。発言の位置へ送って強調する（[NotificationUi.targetChannelId]）
 *  - 対象が手元にある … その kind で決める（kind:40 はそのルーム、それ以外はスレッド。[detailRouteForEvent]）
 *  - 対象が手元に無い … null
 */
internal fun notificationRoute(n: NotificationUi): DetailRoute? {
    val targetId = n.targetNoteId ?: return DetailRoute.ThreadView(n.id)
    n.targetChannelId?.let { return DetailRoute.ChannelRoomView(it, messageId = targetId) }
    val target = n.targetNote?.event?.takeIf { it.id == targetId } ?: return null
    return detailRouteForEvent(targetId, target.kind, target.tags)
}

/** [#837] 通知の行のタップ。kind が手元で分からない対象は本文リンクと同じ経路（[LocalNoteNav]）で開き先を決める。 */
@Composable
internal fun rememberNotificationOpener(state: DeckState): (NotificationUi) -> Unit {
    val openEvent = LocalNoteNav.current?.onEvent
    return remember(state, openEvent) { { n -> openNotificationTarget(state, n, openEvent) } }
}

/**
 * [M10-notif] 通知を Deck カラムとして表示（実データ）。通知タブと同じ `notificationsFeed()` を流す。
 * カラム購読は spec.id で行い、ピン/閉じる/並び替えは通常カラムと同じ。
 */
@Composable
fun NotificationsColumn(
    state: DeckState,
    spec: ColumnSpec,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    onPin: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    menu: ColumnMenuActions? = null,
    mute: app.nostrdeck.model.MuteMatcher? = null,
    revealMuted: Boolean = false,
) {
    val repo = LocalRepository.current
    if (repo == null) {
        DetailPlaceholder(stringResource(Res.string.notif_unavailable))
        return
    }
    DisposableEffect(spec.id) {
        repo.subscribeNotifications(spec.id)
        onDispose { repo.unsubscribeColumn(spec.id) }
    }
    val followingOnly = spec.id in repo.notifFollowingOnlyColumns().collectAsState().value
    // [#1131] 相手で絞ってから 200 件を取る（Zap の受領は相手で絞れないので、下の絞り込みも残す）
    val hideMuted = !revealMuted && mute != null
    val all = remember(spec.id, followingOnly, hideMuted) { repo.notificationsFeed(followingOnly, hideMuted) }.collectAsState().value
    val items = rememberFollowingOnly(if (revealMuted || mute == null) all else all.filterNot { mute.muted(it) }, followingOnly)
    val openNotice = rememberNotificationOpener(state)  // [#837]
    // [#222] 通知カラムも j/k 選択と Enter/o（対象を開く）に対応する。
    val selIdx = kbNotificationSelection(state, spec.id, items.size, listState) { i ->
        items.getOrNull(i)?.let(openNotice)
    }
    Column(modifier.background(DeckColors.Surface)) {
        ColumnHeader(
            title = spec.title, subtitle = columnSubtitleFor(spec),
            leadingIcon = columnIcon(spec.kind), pinned = spec.pinned,
            onPin = onPin, onClose = onClose, menu = menu,
            trailing = {
                NotificationHeaderTrailing(items, followingOnly) { repo.setNotifFollowingOnly(spec.id, !followingOnly) }
            },
        )
        HorizontalDivider(color = DeckColors.Border)
        NotificationsBody(
            items, listState,
            followingOnly = followingOnly,
            selectedIndex = selIdx,
            onNoticeClick = openNotice,
            onActorClick = { pk -> state.openProfile(pk) },
            // [#254] 引っ張って更新: REQ を張り直してリレーから取り直す。
            onRefresh = { repo.unsubscribeColumn(spec.id); repo.subscribeNotifications(spec.id) },
            // [#876] 返信・引用リポストは投稿画面を開く。
            onReply = { note -> state.replyTo = note.event; state.showCompose = true },
            onQuote = { note -> state.quoting = note.event; state.showCompose = true },
        )
    }
}

/**
 * [#1067] 「フォロー中のみ」なら、相手がフォロー中の人の通知だけにする（DM はそのまま）。
 * フォローの一覧が変わったときと、元の一覧が変わったときだけ絞り直す。
 */
@Composable
private fun rememberFollowingOnly(items: List<NotificationUi>, followingOnly: Boolean): List<NotificationUi> {
    if (!followingOnly) return items
    val repo = LocalRepository.current ?: return items
    val follows = repo.followsFlow().collectAsState().value
    val followSet = remember(follows) { follows.toSet() }
    return remember(items, followSet) { NotificationFilter.followingOnly(items, followSet) }
}

/**
 * [#1067] 通知の見出しの右側: 「フォロー中のみ」のチップ（押すたびに切り替え）と、[#1024] まだ返していない Yo の数。
 */
@Composable
private fun NotificationHeaderTrailing(items: List<NotificationUi>, followingOnly: Boolean, onToggle: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(DeckSpace.Xs)) {
        FollowingOnlyChip(followingOnly, onToggle)
        YoHeaderPill(items)
    }
}

/**
 * [#1067] 「フォロー中のみ」のチップ。オンのときはアクセントの背景と頭のチェック
 * （暗い配色では背景の差だけだと見分けにくい。カラムの幅・ステータスの表示のチップと同じ配色）。
 */
@Composable
private fun FollowingOnlyChip(on: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.heightIn(min = DeckDimens.TouchTargetXs - DeckSpace.Xs)
            .clip(RoundedCornerShape(DeckRadius.Full))
            .background(if (on) DeckColors.AccentWeak else DeckColors.Surface2)
            .toggleable(value = on, role = Role.Switch, onValueChange = { onToggle() })
            .padding(horizontal = DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (on) {
            Icon(Icons.Outlined.Check, contentDescription = null, tint = DeckColors.Text, modifier = Modifier.size(14.dp))
            Spacer(Modifier.width(DeckSpace.Xs))
        }
        Text(
            stringResource(Res.string.notif_following_only),
            color = if (on) DeckColors.Text else DeckColors.Text3, fontSize = DeckType.Label, maxLines = 1,
        )
    }
}

/**
 * [#222] 通知カラムのキーボード選択配線。件数の通知・選択スクロール追従・OPEN の実行を担う。
 * REPLY/REPOST/REACT/BOOKMARK は通知行では対象が確定しないため黙って破棄する
 * （破棄しないと kbAction が残り続ける）。
 */
@Composable
private fun kbNotificationSelection(
    state: DeckState,
    columnId: String,
    count: Int,
    listState: LazyListState,
    onOpen: (Int) -> Unit,
): Int {
    val focused = state.kbFocusColumnId == columnId
    val raw = state.kbSelected[columnId] ?: -1
    val selectedIndex = if (focused && state.kbActive && raw in 0 until count) raw else -1

    androidx.compose.runtime.LaunchedEffect(columnId, count) { state.kbCount[columnId] = count }
    androidx.compose.runtime.LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) runCatching { listState.animateScrollToItem(selectedIndex) }
    }
    androidx.compose.runtime.LaunchedEffect(state.kbAction) {
        val act = state.kbAction ?: return@LaunchedEffect
        if (act.first != columnId) return@LaunchedEffect
        val idx = state.kbSelected[columnId] ?: -1
        if (act.second == app.nostrdeck.state.KbAction.OPEN && idx in 0 until count) onOpen(idx)
        state.kbAction = null
    }
    return selectedIndex
}

@Composable
private fun NotificationsBody(
    items: List<NotificationUi>,
    listState: LazyListState,
    selectedIndex: Int = -1,   // [#222] キーボード選択中の行（-1=非選択）
    onNoticeClick: (NotificationUi) -> Unit,
    onActorClick: (String) -> Unit,
    onRefresh: (() -> Unit)? = null,   // [#254] 引っ張って更新
    onReply: ((NoteUi) -> Unit)? = null,   // [#876]
    onQuote: ((NoteUi) -> Unit)? = null,   // [#876]
    // [#1067] 「フォロー中のみ」で 0 件のときは、そう分かる文言にする（フォロー一覧の復元前・フォロー 0 人でも「通知なし」に見えないように）
    followingOnly: Boolean = false,
) {
    RefreshableBox(onRefresh) {
        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(if (followingOnly) Res.string.notif_empty_following_only else Res.string.notif_empty),
                    color = DeckColors.Text3, fontSize = DeckType.Sub,
                )
            }
        } else {
            // [#1071] リアクション絵文字の拡大ダイアログは一覧の外で描く（行が画面外へ出ても閉じない）
            ReactionEmojiDialogHost {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(items, key = { _, it -> it.id }) { index, n ->
                        NoticeRow(
                            n,
                            selected = index == selectedIndex,
                            onClick = { onNoticeClick(n) },
                            onActorClick = { onActorClick(n.actor.pubkey) },
                            onReply = onReply,
                            onQuote = onQuote,
                            enlargeReaction = true,
                        )
                    }
                }
            }
        }
    }
}

/**
 * [M10][#298] 通知1行。骨格は全種共通で
 *
 * ```
 * [種別マーク] 見出し行（誰が / 何に）
 *              本体（字下げ）
 * ```
 *
 * 本体の見せ方だけを種別で変える:
 *  - 返信/メンション … 見出しは「何への返信か」（＝自分の投稿1行）、本体は**投稿と同じフォーマット**
 *  - リポスト        … 見出しは相手、本体は自分の投稿を**引用カード**で
 *  - リアクション/Zap … 見出しは相手、本体は引用カードだが**本文1行**に抑える
 *
 * 同じ投稿に複数人が反応しても束ねない（1件=1行。時系列を崩さない）。
 */
@Composable
fun NoticeRow(
    n: NotificationUi,
    selected: Boolean = false,
    onClick: () -> Unit,
    onActorClick: () -> Unit,
    // [#876] 返信・メンションの本体（NoteItem）と、[#875] 受け取ったリアクションへの操作から投稿画面を開く。
    onReply: ((NoteUi) -> Unit)? = null,
    onQuote: ((NoteUi) -> Unit)? = null,
    // [#1071] 通知欄ではリアクション絵文字を押すと拡大する。フォロー中カラムに混ざる通知は今までどおり（押すと行が開く）。
    enlargeReaction: Boolean = false,
) {
    // [#1024] Yo（nostr-yo）は別の骨格の行（行そのものが「Yo!」だと分かる見た目。設定でモノクロ / 紫）。
    if (n.kind == NotificationKind.YO) {
        YoNoticeRow(n, selected, onClick, onActorClick)
        return
    }
    // [#222] キーボード選択ハイライト（NoteItem と同じ: 背景 Surface2 + 左 3dp アクセントバー）。
    val selFill = DeckColors.Surface2
    val selBar = DeckColors.Accent
    val isReply = n.kind == NotificationKind.REPLY || n.kind == NotificationKind.MENTION
    Row(
        Modifier.fillMaxWidth()
            .drawBehind {
                if (selected) {
                    drawRect(color = selFill)
                    drawRect(color = selBar, size = androidx.compose.ui.geometry.Size(3.dp.toPx(), size.height))
                }
            }
            .clickable(onClick = onClick)
            .padding(horizontal = DeckDensity.NotePadX, vertical = DeckDensity.NotePadY),   // [#675]
        verticalAlignment = Alignment.Top,
    ) {
        // [#675] 廃人モードは NoteItem と同じ規則: 1行目 = 種別マーク + 見出し、本体はその下に全幅。
        val dense = DeckDensity.isDense
        if (!dense) {
            // 左端の種別マーク。ここが縦に揃うので、探している種類を目で拾える。
            // [#300] 列の幅は通常投稿のアバターと同じ AvatarSize。こうすると本体の開始位置が
            // タイムラインと一致する（以前は 22dp 固定で 16dp 内側にずれていた）。マーク自体は
            // 中央寄せするだけで拡大しない。
            Box(
                Modifier.width(DeckDimens.AvatarSize).padding(top = DeckSpace.Xs),
                contentAlignment = Alignment.TopCenter,
            ) {
                KindMark(n)
            }
            Spacer(Modifier.width(DeckSpace.Sm))
        }
        Column(Modifier.weight(1f)) {
            // ---- 見出し行 ----
            val heading: @Composable () -> Unit = {
                if (isReply) {
                    // 返信は「何への返信か」。対象は自分の投稿なのでアバターは付けない
                    // （本体側が投稿フォーマットでアバターを出すため、丸が縦に2つ並ぶのを避ける）。
                    Text(
                        oneLine(n.targetSnippet.orEmpty()), color = DeckColors.Text3, fontSize = DeckType.Sub,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Avatar(
                            n.actor.name, n.actor.pictureUrl,
                            Modifier.clickable(onClick = onActorClick), size = 20.dp,
                        )
                        Spacer(Modifier.width(DeckSpace.Xs))
                        // [#299] 残り幅は名前が全部取る（fill=true）。以前は名前と Spacer の
                        // 両方に weight(1f) を掛けていたため余白が 50:50 に割られ、名前が短いほど
                        // 時刻が左へ寄っていた。時刻は weight を持たないので常に右端に来る。
                        Text(
                            n.actor.name, color = DeckColors.Text, fontSize = DeckType.Sub, fontWeight = DeckWeight.Name,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable(onClick = onActorClick),
                        )
                        if (n.kind == NotificationKind.ZAP) {
                            Spacer(Modifier.width(DeckSpace.Xs))
                            Text(
                                "⚡ ${n.zapSats ?: 0}", color = DeckColors.Zap, fontSize = DeckType.Label,
                                fontWeight = DeckWeight.Name, maxLines = 1,
                            )
                        }
                        Spacer(Modifier.width(DeckSpace.Sm))
                        HintText(timeLabel(n.createdAt))
                    }
                }
            }
            if (dense) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.width(DeckDensity.AvatarSize), contentAlignment = Alignment.Center) { KindMark(n) }
                    Spacer(Modifier.width(DeckDensity.NoteGap))
                    Box(Modifier.weight(1f)) { heading() }
                }
            } else {
                heading()
            }

            Spacer(Modifier.size(DeckDensity.NoteGap))

            // ---- 本体（字下げ = 種別マークの右側に収まる。[#675] 廃人モードは全幅） ----
            if (isReply) {
                val note = n.note
                if (note != null) {
                    // 投稿と同じフォーマット。返信/リポスト/リアクションもそのまま押せる。
                    // [#876] 返信・引用リポストは投稿画面を開く（以前は受け口が無く、押しても何も起きなかった）。
                    NoteItem(
                        note, onAuthorClick = { onActorClick() },
                        onReply = onReply?.let { cb -> { cb(note) } },
                        onQuote = onQuote?.let { cb -> { cb(note) } },
                    )
                } else {
                    // 本体がまだ解決できていない場合の保険（本文だけ出す）。
                    Text(
                        noteAnnotated(n.text.orEmpty()), color = DeckColors.Text2, fontSize = DeckType.Caption,
                        fontWeight = DeckWeight.Body,   // [#338]
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                    )
                }
            } else if (n.kind == NotificationKind.DM) {
                // [#419] DM は本文を載せない。1会話=1行なので未読件数を添える。タップで会話へ飛ぶ。
                Text(
                    if (n.dmUnread > 1) stringResource(Res.string.notif_dm_received_n, n.dmUnread)
                    else stringResource(Res.string.notif_dm_received),
                    color = DeckColors.Text2,
                    fontSize = DeckType.Caption, fontWeight = DeckWeight.Body, maxLines = 1,
                )
            } else {
                // [#875] リアクションは「見出し → 絵文字 → 元の投稿」。絵文字は 1 行を取り（横長・文字数のあるものも見やすく）、
                // 右にそのリアクションへの操作（リポスト・リアクション）を出す。
                if (n.kind == NotificationKind.REACTION) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        // [#1071] 通知欄の絵文字は押すと拡大（カスタム絵文字は自分のリストに追加できる）
                        Box(Modifier.weight(1f)) {
                            if (enlargeReaction) NotificationReactionEmoji(n.reaction ?: "❤️", n.reactionImageUrl)
                            else ReactionDisplay(n.reaction ?: "❤️", n.reactionImageUrl)
                        }
                        n.reactionNote?.let { rn -> ReactionEventActions(rn, onQuote = onQuote?.let { cb -> { cb(rn) } }) }
                    }
                    Spacer(Modifier.size(DeckDensity.NoteGap))
                }
                // [#901] 対象が自分のリアクションなら「あなたのリアクション 👍」の 1 行を添え、カードは元の投稿。
                n.targetReaction?.let { tr ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        HintText(stringResource(Res.string.notif_your_reaction))
                        Spacer(Modifier.width(DeckSpace.Xs))
                        val img = tr.imageUrl
                        if (img != null) AnimatedEmoji(img, contentDescription = tr.display, modifier = Modifier.emojiSize(img, DeckType.Sub.asEmojiSize()))
                        else Text(tr.display, color = DeckColors.Text, fontSize = DeckType.Sub)
                    }
                    Spacer(Modifier.size(DeckDensity.NoteGap))
                }
                val target = n.targetNote
                if (n.targetIsProfile) {
                    // [#1024] 対象は自分のプロフィール（kind:0）。引用カードにはしない（プロフィールの JSON が出てしまう）。
                    HintText(stringResource(Res.string.notif_reaction_to_profile), maxLines = 1)
                } else if (target != null) {
                    QuotedNoteCard(target, compact = n.kind != NotificationKind.REPOST)
                } else {
                    Text(
                        oneLine(n.targetSnippet.orEmpty()), color = DeckColors.Text3, fontSize = DeckType.Label,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * 左端の種別マーク。種類ごとのアイコン（リポストはテーマに馴染むグリーン）。
 * [#875] リアクションも ♡ のアイコンにし、実際の絵文字は本体の 1 行に出す（横長・文字数のあるものが列に収まらなかったため）。
 */
@Composable
private fun KindMark(n: NotificationUi) {
    Icon(kindIcon(n.kind), null, tint = kindTint(n.kind), modifier = Modifier.size(17.dp))
}

private fun kindIcon(k: NotificationKind): ImageVector = when (k) {
    NotificationKind.REPLY -> Icons.AutoMirrored.Outlined.Reply
    NotificationKind.MENTION -> Icons.Outlined.AlternateEmail
    NotificationKind.REACTION -> Icons.Outlined.Favorite
    NotificationKind.REPOST -> Icons.Outlined.Repeat
    NotificationKind.ZAP -> Icons.Outlined.Bolt
    NotificationKind.DM -> Icons.Outlined.MailOutline
    NotificationKind.YO -> Icons.Outlined.WavingHand   // [#1024] 使わない（Yo の行は [YoNoticeRow] が描く）
}

private fun kindTint(k: NotificationKind): Color = when (k) {
    NotificationKind.REPLY, NotificationKind.MENTION -> DeckColors.Accent
    NotificationKind.REACTION -> DeckColors.Like
    NotificationKind.REPOST -> DeckColors.Boost  // テーマに馴染む控えめなグリーン
    NotificationKind.ZAP -> DeckColors.Zap
    NotificationKind.DM, NotificationKind.YO -> DeckColors.Accent
}

