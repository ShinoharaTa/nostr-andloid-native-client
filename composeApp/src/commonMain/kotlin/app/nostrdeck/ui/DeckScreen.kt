package app.nostrdeck.ui

import app.nostrdeck.model.UserStatuses
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.onPreviewKeyEvent
import app.nostrdeck.state.KbAction
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nostrdeck.data.EventRepository
import app.nostrdeck.data.SampleData
import app.nostrdeck.model.ColumnKind
import app.nostrdeck.model.ColumnRenderer
import app.nostrdeck.model.ColumnSpec
import app.nostrdeck.model.editTemplate
import app.nostrdeck.model.FeedEntry
import app.nostrdeck.model.FeedNoticeCategory
import app.nostrdeck.model.NotificationKind
import app.nostrdeck.model.NoteUi
import app.nostrdeck.state.DeckState
import app.nostrdeck.state.NavDest
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckDensity
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import app.nostrdeck.theme.DeckDimens
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.notif_following_only
import org.jetbrains.compose.resources.stringResource

/**
 * Deck の本体。レイアウトは [isCompact]（= ウィンドウ幅）で分岐：
 *  - Compact : HorizontalPager（1カラム=1ページ・タブ切替）
 *  - Expanded: 固定幅カラムを横スクロールで並べる
 * どちらも `state.jumpTarget` を監視して対象カラムへスクロールする。
 */
@Composable
fun DeckArea(state: DeckState, isCompact: Boolean, modifier: Modifier = Modifier) {
    // [#14] キーボードショートカット。ルートを focusable にして onPreviewKeyEvent で受ける。
    // 起動時と、投稿シート・[#1019] ステータスの画面を閉じた時にフォーカスを取り戻す（テキスト入力中は handleDeckKey 側で譲る）。
    val kbFocus = remember { FocusRequester() }
    val kbRepo = LocalRepository.current
    LaunchedEffect(state.showCompose, state.showStatusEditor) {
        if (!state.showCompose && !state.showStatusEditor) runCatching { kbFocus.requestFocus() }
    }
    Box(
        modifier.fillMaxSize().background(DeckColors.Bg)
            .focusRequester(kbFocus)
            .focusable()
            .onPreviewKeyEvent { handleDeckKey(state, it, onReload = { kbRepo?.reconnectAll() }) },
    ) {
        // [#858] ルームのカラムの入力欄から抜けたら、ショートカットの受け口へフォーカスを戻す。
        CompositionLocalProvider(LocalRestoreDeckShortcuts provides { runCatching { kbFocus.requestFocus() } }) {
            if (isCompact) CompactPager(state) else ExpandedDeck(state)
        }
        if (state.showShortcutsHelp) ShortcutsHelpOverlay(onDismiss = { state.showShortcutsHelp = false })
    }
}

/**
 * [#14] カラムのキーボード選択配線。件数を [DeckState.kbCount] に通知し、選択追従スクロールと
 * アクション要求([DeckState.kbAction])の実行（このカラムが対象のときのみ）を行う。戻り値=選択index。
 */
@Composable
private fun kbColumnSelection(
    state: DeckState,
    columnId: String,
    count: Int,
    listState: LazyListState,
    resolve: (Int) -> NoteUi?,
    onOpen: (NoteUi) -> Unit,
    onReply: (NoteUi) -> Unit,
    onRepost: (NoteUi) -> Unit,
): Int {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val launchSigned = rememberSignedLauncher(scope)
    val focused = state.kbFocusColumnId == columnId
    val raw = state.kbSelected[columnId] ?: -1
    val selectedIndex = if (focused && state.kbActive && raw in 0 until count) raw else -1

    LaunchedEffect(columnId, count) { state.kbCount[columnId] = count }
    LaunchedEffect(selectedIndex) {
        if (selectedIndex >= 0) runCatching { listState.animateScrollToItem(selectedIndex) }
    }
    LaunchedEffect(state.kbAction) {
        val act = state.kbAction ?: return@LaunchedEffect
        if (act.first != columnId) return@LaunchedEffect
        val note = resolve(state.kbSelected[columnId] ?: -1)
        if (note != null) when (act.second) {
            KbAction.OPEN -> onOpen(note)
            KbAction.REPLY -> onReply(note)
            KbAction.REPOST -> onRepost(note)
            KbAction.REACT -> launchSigned { repo?.reactWithDefault(note.event) }   // [#1117] 署名の失敗で落とさない
            KbAction.BOOKMARK -> scope.launch { repo?.toggleBookmark(note.event.id) }   // [#222]
        }
        state.kbAction = null
    }
    return selectedIndex
}

/** [#14] キーボード選択の対象イベント。通知行は対象外(null)。 */
private fun feedEntryNote(entry: FeedEntry?): NoteUi? = when (entry) {
    is FeedEntry.Post -> entry.note
    is FeedEntry.MyReaction -> entry.target
    else -> null
}

@Composable
private fun ExpandedDeck(state: DeckState) {
    val scroll = rememberScrollState()
    // [#10] カラム別の幅（S/M/L）。未設定は既定(M=ColumnWidth)。
    val repo = LocalRepository.current
    val widths by (repo?.columnWidthsFlow()?.collectAsState() ?: remember { mutableStateOf(emptyMap<String, String>()) })
    val density = LocalDensity.current
    // [#336] index までの実オフセット（S/M/L 実幅＋ガター）。以前は M 固定幅で概算しており、
    // S/L が混ざるとジャンプ先がずれていた。
    // [#675] ガターは廃人モードで 8 → 2dp。下の LaunchedEffect 内からも呼ばれるので、値を固定せず
    // 呼ぶたびに読む（snapshot state なので snapshotFlow 内で読めば切り替えにも追従する）。
    fun gutterPx(): Float = with(density) { DeckDensity.ColumnGap.toPx() }
    fun offsetTo(idx: Int): Int {
        var px = 0f
        for (i in 0 until idx.coerceAtMost(state.columns.size)) {
            px += with(density) { columnWidthDp(widths[state.columns[i].id]).toPx() } + gutterPx()
        }
        return px.toInt()
    }

    // レール/タブからのジャンプ要求を消費して横スクロール
    LaunchedEffect(state.jumpTarget) {
        val target = state.jumpTarget ?: return@LaunchedEffect
        val idx = state.columns.indexOfFirst { it.id == target }
        if (idx >= 0) scroll.animateScrollTo(offsetTo(idx))
        state.consumeJump()
    }
    // [#409] デッキの左端に見えているカラムを「現在のカラム」として公開（レールの「通知」点灯用）。
    // 横スクロールしない（全カラムが収まっている）ときは該当なし＝null にして、カラム基準の
    // 点灯はしない。左端の判定はガター半分の遊びを持たせる（ジャンプ直後の端数ずれ対策）。
    LaunchedEffect(scroll) {
        snapshotFlow { Triple(scroll.value, scroll.maxValue, state.columns.toList()) }.collect { (value, max, cols) ->
            state.visibleColumnId = if (max == 0 || cols.isEmpty()) null else {
                var idx = 0
                for (i in cols.indices) if (offsetTo(i) <= value + gutterPx() / 2) idx = i else break
                cols[idx].id
            }
        }
    }

    // [#336][#346] 並べ替え。「操作中のカラムが常にスクロールの錨。動くものは必ず滑って動く」。
    //
    //  - 変異とスクロール補正を**同じフレーム**で行う（以前は LaunchedEffect でフレーム後に
    //    補正していたため、新しい並び×古いスクロールで1フレーム描かれてガタついた）
    //  - 各カラムの「画面上の移動量」を FLIP で滑らせる。錨（操作中のカラム）は移動量0で
    //    不動、入れ替わる相手が滑って通り過ぎる。スクロールが端で clamp されて錨を固定
    //    しきれないときも、錨は**最小限の量だけ滑る**。テレポートは一切起きないので、
    //    端でも法則が変わらない
    val flip = remember { mutableStateMapOf<String, Animatable<Float, AnimationVector1D>>() }
    val scope = rememberCoroutineScope()
    val reorder: (String, Int) -> Unit = fn@{ id, delta ->
        val from = state.columns.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in state.columns.indices) return@fn
        // 旧: 各カラムの左端（コンテンツ座標）とスクロール値
        val oldX = state.columns.mapIndexed { i, c -> c.id to offsetTo(i) }.toMap()
        val oldScroll = scroll.value
        state.moveColumn(id, delta)
        val newX = state.columns.mapIndexed { i, c -> c.id to offsetTo(i) }.toMap()
        // 錨（操作中のカラム）を画面上で不動に保つスクロール値。端では clamp され、
        // その不足分だけ錨も画面上を滑ることになる。
        val want = oldScroll + (newX.getValue(id) - oldX.getValue(id))
        val target = want.coerceIn(0, scroll.maxValue)
        // ScrollState.dispatchRawDelta は value に**そのまま加算**される（正=前進）。
        // ドラッグ方向の反転は scrollable モディファイア側の仕事で、ここでは起きない。
        // ※当初「ドラッグ扱いだから逆」と誤解して符号を反転させており、可動域が中間にあると
        //   補正が逆へ飛んで変位が倍加していた（3カラム環境では clamp に化けて検証をすり抜けた）。
        scroll.dispatchRawDelta((target - oldScroll).toFloat())
        // FLIP: 画面上の移動量 = (新x - 新scroll) - (旧x - 旧scroll)。旧位置から新位置へ滑らせる。
        for ((cid, nx) in newX) {
            val dScreen = (nx - target) - (oldX.getValue(cid) - oldScroll)
            if (dScreen != 0) {
                val anim = flip.getOrPut(cid) { Animatable(0f) }
                scope.launch {
                    anim.snapTo(anim.value - dScreen)
                    anim.animateTo(0f, tween(durationMillis = 280))
                }
            }
        }
    }

    CompositionLocalProvider(LocalColumnReorder provides reorder) {
    Row(Modifier.fillMaxSize().horizontalScroll(scroll)) {
        state.columns.forEach { spec ->
            // key で id に紐付け：◀▶ 移動時に remember 状態（メニュー開閉等）が隣へ移らないように。
            key(spec.id) {
                RenderColumn(
                    spec, state, state.listStateFor(spec.id),
                    Modifier
                        // [#346] FLIP オフセット（並べ替え中だけ非0）。
                        .offset { IntOffset(flip[spec.id]?.value?.roundToInt() ?: 0, 0) }
                        .width(columnWidthDp(widths[spec.id])).fillMaxHeight(),
                )
                // カラム境界は「線」ではなく Bg の隙間(ガター)で。暗い背景で明るいカラムを分離。
                Box(Modifier.fillMaxHeight().width(DeckDensity.ColumnGap).background(DeckColors.Bg))
            }
        }
        // 末尾のカラム追加（テンプレシートを開く）
        Box(
            Modifier.width(64.dp).fillMaxHeight().clickable { state.showAddColumn = true },
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                Modifier.padding(top = DeckSpace.Md).size(40.dp).clip(CircleShape)
                    .background(DeckColors.AccentWeak),
                contentAlignment = Alignment.Center,
            ) { Text("＋", color = DeckColors.Text3, fontSize = DeckType.Display) }
        }
    }
    }
}

@Composable
private fun CompactPager(state: DeckState) {
    // [#933] ページ番号は保存・復元しない（rememberPagerState は rememberSaveable で、Android のプロセスの復元や
    // テーマ・言語・文字サイズの変更による作り直しで前のページ番号だけが戻る。回転は configChanges で作り直さない）。
    // DeckState は毎回ホームから作り直すので食い違い、前に見ていた通知カラムなどが開いていた。
    // 開いたときはホームのカラム（フォロー中）から始める。DeckState が差し替わったら作り直す（件数の取り違え防止）。
    val pager = remember(state) { PagerState(currentPage = state.homeColumnIndex()) { state.columns.size } }
    val scope = rememberCoroutineScope()

    LaunchedEffect(state.jumpTarget) {
        val target = state.jumpTarget ?: return@LaunchedEffect
        val idx = state.columns.indexOfFirst { it.id == target }
        if (idx >= 0) pager.animateScrollToPage(idx)
        state.consumeJump()
    }
    // [#405] 表示中カラムを公開（「通知」ナビの選択状態判定用）。
    LaunchedEffect(pager.currentPage, state.columns.size) {
        state.visibleColumnId = state.columns.getOrNull(pager.currentPage)?.id
    }
    // [#917] ホームのタップで表示中のカラムを先頭へ。指で触って止められたときも要求は消す（次のタップを受けられるように）。
    LaunchedEffect(state.scrollTopTarget) {
        val target = state.scrollTopTarget ?: return@LaunchedEffect
        try {
            state.listStateFor(target).scrollToTopQuickly()
        } finally {
            state.consumeScrollTop()
        }
    }

    // [#346] 並べ替えの実行係。変異と同フレームで Pager に追従を要求し、
    // 「新しい並びの同 index（＝隣カラム）」が1フレーム映る点滅をなくす。
    val reorderCompact: (String, Int) -> Unit = fn@{ id, delta ->
        val from = state.columns.indexOfFirst { it.id == id }
        val to = from + delta
        if (from < 0 || to !in state.columns.indices) return@fn
        state.moveColumn(id, delta)
        if (from == pager.currentPage) pager.requestScrollToPage(to)
    }
    CompositionLocalProvider(LocalColumnReorder provides reorderCompact) {
    Column(Modifier.fillMaxSize()) {
        // 上部バー: カラムタブ（横スクロール）＋ 右端にリレー接続ステータス（折り畳み時はレールが
        // 出ないため、ここに常設して一目で状態が分かるようにする）。
        Row(
            Modifier.fillMaxWidth().padding(start = DeckSpace.Sm, end = DeckSpace.Sm, top = DeckSpace.Sm, bottom = DeckSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // [#324] タブ列。LazyRow なので選択中のタブを可視域へ寄せられる（素の
            // horizontalScroll では item 単位のスクロールAPIが無く、スワイプしても
            // タブが画面外に居たままで「いまどこか」が分からなかった）。
            val tabs = rememberLazyListState()
            LaunchedEffect(pager.currentPage, state.columns.size) {
                if (state.columns.isEmpty()) return@LaunchedEffect
                // [#334] **完全に見えているタブへは寄せない。** タップでページを変えた直後に
                // タブ列が指の下で滑ると、続けてのタップが隣のタブに化ける（「Nostr Japan」を
                // 押したはずが Notifications が開く、が実際に起きた）。タップできた＝そのタブは
                // 見えているので、寄せる必要があるのはスワイプで画面外のカラムへ移った時と、
                // 端で半分切れているタブを押した時だけ。
                val info = tabs.layoutInfo
                val item = info.visibleItemsInfo.firstOrNull { it.index == pager.currentPage }
                val fullyVisible = item != null &&
                    item.offset >= info.viewportStartOffset &&
                    item.offset + item.size <= info.viewportEndOffset
                if (!fullyVisible) {
                    // 前後が少し覗く位置へ寄せる（端に貼り付けるより現在地が分かりやすい）。
                    tabs.animateScrollToItem(pager.currentPage, scrollOffset = -TAB_PEEK_PX)
                }
            }
            LazyRow(
                state = tabs,
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(state.columns, key = { _, c -> c.id }) { i, c ->
                    CompactTab(
                        title = columnDisplayTitle(c.title),
                        active = pager.currentPage == i,
                        spec = c, state = state,
                        onClick = { scope.launch { pager.animateScrollToPage(i) } },
                        // [#346] 並べ替え時にタブが旧位置から新位置へ滑る（瞬間置換をやめる）。
                        modifier = Modifier.animateItem(),
                    )
                }
                // カラム追加
                item(key = "add_column") {
                    Box(
                        Modifier.height(DeckDimens.TouchTargetSm).clip(CircleShape)
                            .clickable { state.showAddColumn = true }
                            .background(DeckColors.Surface2)
                            .padding(horizontal = DeckSpace.Md),
                        contentAlignment = Alignment.Center,
                    ) { Text("＋", color = DeckColors.Text2, fontSize = DeckType.Sub) }
                }
            }
            // [#nav] 検索は下部ナビへ移設（旧 #62 の上部バー検索アイコンは廃止）。
            // 上部バーはタブ一覧の視認性・到達性を優先する。
            // リレー接続ステータス（緑/黄/グレー ● + N/N）。タップで一覧ダイアログ。
            // [#332] 左レール表示時はレール側に同じものが常設されるので、ここでは出さない。
            val repo = LocalRepository.current
            if (repo != null && !LocalHasNavRail.current) {
                Spacer(Modifier.width(DeckSpace.Xs))
                val conns by repo.relayConnFlow().collectAsState()
                var showRelays by remember { mutableStateOf(false) }
                RelayRailIndicator(conns) { showRelays = true }
                if (showRelays) RelayStatusDialog(conns, onDismiss = { showRelays = false })
            }
        }
        // [#324] カラム内のヘッダはタブと重複するので畳む（操作はタブの ⋯ へ）。
        CompositionLocalProvider(LocalCompactChrome provides true) {
            // [#336] key=カラムid。無いとページの中身が位置ベースで結び直され、並べ替えの
            // たびに表示中カラムの購読が貼り直されて一瞬リロードに見える。
            HorizontalPager(
                state = pager, modifier = Modifier.fillMaxSize(),
                key = { state.columns[it].id },
            ) { page ->
                val spec = state.columns[page]
                RenderColumn(spec, state, state.listStateFor(spec.id), Modifier.fillMaxSize())
            }
        }
    }
    }
}

/**
 * [#917] 先頭へ戻す。遠くまで読み進めているときは近く（[TOP_JUMP_ITEMS] 件目）まで一気に飛んでから滑らせる。
 * 数百件ぶんをアニメーションでたどると長く、途中の画像の読み込みも走るため。
 */
internal suspend fun LazyListState.scrollToTopQuickly() {
    if (firstVisibleItemIndex > TOP_JUMP_ITEMS) scrollToItem(TOP_JUMP_ITEMS)
    animateScrollToItem(0)
}

private const val TOP_JUMP_ITEMS = 8

/** [#324] 選択タブを可視域へ寄せるときに前のタブを少し覗かせる量（px）。 */
private const val TAB_PEEK_PX = 48

/**
 * [#324] シングルカラム表示の1タブ。
 *
 * **高さを [DeckDimens.TouchTargetSm] で固定する。** 以前は Text の上下 padding だけで
 * 高さが決まっており、行高が glyph 依存なので **タブ名が半角小文字英数だけ（検索カラムの
 * `nostrism` 等）になるとバーごと縮んで**いた（日本語は CJK のアセント/ディセントぶん行高が高い）。
 *
 * 選択中のタブだけ ⋯ を出す。ヘッダを畳んだぶんの操作（フィルター編集 / 削除 / 幅 / ミュート表示）は
 * ここが受け持つ。非選択タブに出すと横に伸びて一覧性が落ちるので出さない。
 */
@Composable
private fun CompactTab(
    title: String,
    active: Boolean,
    spec: ColumnSpec,
    state: DeckState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.height(DeckDimens.TouchTargetSm)
            .clip(CircleShape)
            .background(if (active) DeckColors.AccentWeak else DeckColors.Surface2)
            .clickable(onClick = onClick)
            .padding(start = DeckSpace.Md, end = if (active) DeckSpace.Xs else DeckSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, fontSize = DeckType.Caption,
            fontWeight = if (active) DeckWeight.Strong else DeckWeight.Body,
            color = if (active) DeckColors.Accent else DeckColors.Text2,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (active) {
            val menu = rememberColumnMenuActions(spec, state)
            // [#1067] 「フォロー中のみ」で絞っているあいだは、タブに印を出す。シングルカラムでは切り替えが ⋯ の中に
            // あり、メニューを閉じると絞っていることが分からなくなるため。
            if (menu.notifFollowingOnly == true) {
                Spacer(Modifier.width(DeckSpace.Xs))
                Icon(
                    Icons.Outlined.FilterList, contentDescription = stringResource(Res.string.notif_following_only),
                    tint = DeckColors.Accent, modifier = Modifier.size(DeckDimens.IconSm),
                )
            }
            Spacer(Modifier.width(DeckSpace.Xs))
            ColumnMenuButton(menu)
        }
    }
}

/**
 * [#346] 並べ替えの実行係。⋯ メニューの ◀▶ はこれを呼ぶ。
 * モードごとに「変異＋スクロール補正＋アニメ」を**同一フレーム**でやる必要があるため、
 * 素の state.moveColumn ではなくこちらを経由する（null なら素の moveColumn に落ちる）。
 */
val LocalColumnReorder = staticCompositionLocalOf<((String, Int) -> Unit)?> { null }

/** spec.renderer に応じてカラム実体を描き分けるディスパッチャ。 */
/**
 * [#324] カラムの ⋯ メニュー（移動 ◀▶ / フィルター編集 / 削除 / ミュート表示 / 幅）を組み立てる。
 *
 * デッキ表示ではカラムヘッダの ⋯ が、シングルカラム表示では**タブの ⋯** が使う。
 * 両方から同じものを出すために切り出してある（別々に組むと片方だけ項目が増える事故になる）。
 */
@Composable
fun rememberColumnMenuActions(spec: ColumnSpec, state: DeckState): ColumnMenuActions {
    val repoForMenu = LocalRepository.current
    val revealed = rememberColumnRevealMuted(spec.id)
    // ミュートを適用する描画種別（フィード/スレッド/通知）だけ目アイコンを出す。
    val filtersMuted = spec.renderer == ColumnRenderer.FEED || spec.renderer == ColumnRenderer.THREAD
    // フォロー中カラムだけ「タイムラインに混ぜる表示」カテゴリのトグルを出す。
    val isFollowing = spec.kind == ColumnKind.FOLLOWING
    val isStatus = spec.kind == ColumnKind.STATUS
    val isDm = spec.kind == ColumnKind.DM
    val hiddenCategories = if (isFollowing && repoForMenu != null)
        repoForMenu.columnHiddenCategoriesFlow().collectAsState().value[spec.id].orEmpty() else emptySet()
    val dmShowOthers = if (isDm && repoForMenu != null) repoForMenu.dmShowOthersColumns().collectAsState().value else emptySet()
    val isNotif = spec.kind == ColumnKind.NOTIFICATIONS
    val notifFollowingOnly = if (isNotif && repoForMenu != null) spec.id in repoForMenu.notifFollowingOnlyColumns().collectAsState().value else false
    // [#421] ルームのカラムだけ「参加する／参加をやめる」を出す。
    val joinItem = if (spec.kind == ColumnKind.CHANNEL_ROOM) rememberChannelJoinItem(spec.filter.channelId) else null
    // [#1061] ルームのカラムだけ「フォロー中に出さない／出す」を出す。
    val followingItem = if (spec.kind == ColumnKind.CHANNEL_ROOM) rememberChannelFollowingItem(spec.filter.channelId, spec.title) else null
    val index = state.columns.indexOfFirst { it.id == spec.id }
    // [#346] 並べ替えはモード側の実行係（同一フレームでスクロール補正＋FLIPアニメ）を優先。
    val reorder = LocalColumnReorder.current
    return ColumnMenuActions(
        canMoveLeft = index > 0,
        canMoveRight = index >= 0 && index < state.columns.lastIndex,
        onMoveLeft = { reorder?.invoke(spec.id, -1) ?: state.moveColumn(spec.id, -1) },
        onMoveRight = { reorder?.invoke(spec.id, +1) ?: state.moveColumn(spec.id, +1) },
        onEdit = if (spec.editTemplate() != null) ({ state.editingColumnId = spec.id }) else null,
        onDelete = { state.removeColumn(spec.id) },
        mutedRevealed = if (filtersMuted && repoForMenu != null) revealed else null,
        onToggleMuted = if (filtersMuted && repoForMenu != null) ({ repoForMenu.setColumnRevealMuted(spec.id, !revealed) }) else null,
        hiddenCategories = if (isFollowing && repoForMenu != null) hiddenCategories else null,
        onToggleCategory = if (isFollowing && repoForMenu != null)
            ({ cat: FeedNoticeCategory -> repoForMenu.setColumnCategoryHidden(spec.id, cat, cat !in hiddenCategories) }) else null,
        columnWidth = if (repoForMenu != null) (repoForMenu.columnWidthsFlow().collectAsState().value[spec.id] ?: "M") else null,
        onSetWidth = if (repoForMenu != null) ({ s: String -> repoForMenu.setColumnWidth(spec.id, s) }) else null,
        // [#772] ステータスカラムだけ「表示」（すべて / Now Playing / ステータス）を出す。
        statusType = if (isStatus && repoForMenu != null) repoForMenu.columnStatusTypesFlow().collectAsState().value[spec.id] else null,
        onSetStatusType = if (isStatus && repoForMenu != null) ({ t: UserStatuses.Type? -> repoForMenu.setColumnStatusType(spec.id, t) }) else null,
        extraItems = listOfNotNull(joinItem, followingItem),
        // [#970] DM カラムだけ「フォローしていない人の DM も出す」を出す（既定は出さない）。
        dmShowOthers = if (isDm && repoForMenu != null) spec.id in dmShowOthers else null,
        onToggleDmShowOthers = if (isDm && repoForMenu != null)
            ({ repoForMenu.setColumnDmShowOthers(spec.id, spec.id !in dmShowOthers) }) else null,
        // [#1067] 通知カラムだけ「フォロー中のみ」（見出しのチップと同じ切り替え）。
        notifFollowingOnly = if (isNotif && repoForMenu != null) notifFollowingOnly else null,
        onToggleNotifFollowingOnly = if (isNotif && repoForMenu != null)
            ({ repoForMenu.setNotifFollowingOnly(spec.id, !notifFollowingOnly) }) else null,
    )
}

@Composable
private fun RenderColumn(spec: ColumnSpec, state: DeckState, listState: LazyListState, modifier: Modifier) {
    val repoForMenu = LocalRepository.current
    val matcher = rememberMuteMatcher()
    val revealed = rememberColumnRevealMuted(spec.id)
    // [#955] 画面に並べてよい下限（これより古い投稿は、どこかのリレーの分が抜けているかもしれないので出さない）。
    // このカラムの分だけ見る（ほかのカラムの下限が動いても描き直さない）。
    val floor = repoForMenu?.let { r ->
        remember(spec.id) { r.timelineFloorFlow().map { it[spec.id] }.distinctUntilChanged() }.collectAsState(null).value
    }
    val isFollowing = spec.kind == ColumnKind.FOLLOWING
    val hiddenCategories = if (isFollowing && repoForMenu != null)
        repoForMenu.columnHiddenCategoriesFlow().collectAsState().value[spec.id].orEmpty() else emptySet()
    val menu = rememberColumnMenuActions(spec, state)

    when (spec.renderer) {
        ColumnRenderer.FEED -> {
            // 実データ対象のフィード種別はカラム=REQ で購読し DB Flow を表示。
            // 通知(#M10)/DM(#415) は専用描画へ振り分ける（素の REQ では取れないため）。
            val repo = LocalRepository.current
            // FOLLOWING は自分の kind:3（フォロー先）を authors にして購読・表示する。
            val isFollowingFeed = repo != null && spec.kind == ColumnKind.FOLLOWING
            val isProfile = repo != null && spec.kind == ColumnKind.PROFILE
            val isNotifications = repo != null && spec.kind == ColumnKind.NOTIFICATIONS
            // [#415] DM は会話一覧を出す専用描画。gift wrap は event テーブルに無いので
            // 素の FEED では永久に空になり、以前はここが仮データに落ちていた。
            val isDm = spec.kind == ColumnKind.DM
            val isFavs = repo != null && spec.kind == ColumnKind.FAVS  // [#12] ふぁぼ欄
            val isStatus = repo != null && spec.kind == ColumnKind.STATUS  // [#772] NIP-38 ステータス
            val live = repo != null && spec.kind in LIVE_FEED_KINDS
            val profilePubkey = spec.filter.authors.firstOrNull()
            if (live) {
                DisposableEffect(spec.id, spec.filter) {
                    if (isFollowingFeed) {
                        repo!!.subscribeFollowing(spec.id)
                        repo.subscribeNotifications("home_notif")  // 自分宛リアクション/リポストを混ぜ込むため
                    } else {
                        repo!!.subscribeColumn(spec.id, spec.filter)
                    }
                    if (isProfile && profilePubkey != null) {
                        repo.loadProfile(profilePubkey)
                        // [#835] 本人のステータス（NIP-38。ヘッダに出す）。購読 id はカラムの id と分ける。
                        repo.subscribeProfileStatuses("${spec.id}~status", profilePubkey)
                    }
                    onDispose {
                        repo.unsubscribeColumn(spec.id)
                        if (isFollowingFeed) repo.unsubscribeColumn("home_notif")
                        if (isProfile && profilePubkey != null) repo.unsubscribeColumn("${spec.id}~status")
                    }
                }
            }
            if (isStatus) {
                DisposableEffect(spec.id) {
                    repo!!.subscribeStatuses(spec.id)
                    onDispose { repo.unsubscribeColumn(spec.id) }
                }
            }
            val openProfile: (String) -> Unit = { pk -> state.openProfile(pk) }
            // ノートタップは新カラムではなく全幅オーバーレイ（最大幅制限）でスレッドを開く。
            val openThread: (NoteUi) -> Unit = { note -> state.openThreadDetail(note.event.id) }
            val doReply: (NoteUi) -> Unit = { note -> state.replyTo = note.event; state.showCompose = true }
            val doQuote: (NoteUi) -> Unit = { note -> state.quoting = note.event; state.showCompose = true }
            when {
                isStatus -> StatusColumn(
                    spec, modifier, listState, menu = menu,
                    onAuthorClick = openProfile,
                    onRefresh = { repo!!.refreshStatuses(spec.id) },
                )
                isFollowingFeed -> {
                    // [M10] 投稿＋自分宛のリアクション/リポスト通知を混在表示。
                    val all = remember(spec.id) { repo!!.followingFeedMixed() }.collectAsState().value
                    val entries = all.filterNot {
                        // [#955] 下限より古い行は出さない。DM の通知は別の購読で来ていて見逃すと困るので（[#419]）、下限を掛けない
                        val dm = it is app.nostrdeck.model.FeedEntry.Notice && it.notif.kind == app.nostrdeck.model.NotificationKind.DM
                        if (floor != null && it.sortAt < floor && !dm) return@filterNot true
                        // メニューで非表示にした通知系カテゴリを除外。
                        // [#793] 対応表は feedNoticeCategoryOf（パブリックチャットの発言 → CHAT を足した）。
                        val cat = app.nostrdeck.model.feedNoticeCategoryOf(it)
                        if (cat != null && cat in hiddenCategories) return@filterNot true
                        if (revealed) return@filterNot false
                        when (it) {
                            // [#793] チャットの発言も投稿と同じ判定（Post で流れてくる）。
                            is FeedEntry.Post -> matcher.muted(it.note)
                            is FeedEntry.Notice -> matcher.muted(it.notif)
                            is FeedEntry.MyReaction -> matcher.muted(it.target)
                            is FeedEntry.MyYo -> matcher.mutedUser(it.to.pubkey)   // [#1024]
                        }
                    }
                    // [#793] チャットの発言の行き先（そのチャンネルのルーム）。今は通知のチャット行と同じく
                    // 「パブリックチャット」の画面へ移ってルームを選ぶ。
                    // [#793] 「#チャンネル名 で発言」の行・本文・返信のタップ: ルームを詳細オーバーレイで重ねる（#791 と同じ経路）。
                    val openChannel: (String) -> Unit = { channelId -> state.openChannelRoom(channelId) }
                    // [#948] 読み上げ: このカラムが描く投稿を、一覧に加わったときに再生用のスロットへ入れる
                    //（読むものと画面に出るものを一致させる）。カラムが消えたら、次に描く一覧は「前からある投稿」。
                    val reader = repo!!.timelineReader
                    LaunchedEffect(all, hiddenCategories, revealed) {
                        reader.onFeedRendered(entries.mapNotNull { (it as? FeedEntry.Post)?.note })
                    }
                    DisposableEffect(spec.id) { onDispose { reader.onFeedDetached() } }
                    SubscribeZaps(repo, spec.id, entries.filterIsInstance<FeedEntry.Post>().map { it.note.event.id })
                    val selIdx = kbColumnSelection(
                        state, spec.id, entries.size, listState,
                        resolve = { i -> feedEntryNote(entries.getOrNull(i)) },
                        // [#793] キー操作でも、チャットの発言はタップと同じくルームを開く（開く・返信）。
                        onOpen = { n -> val ch = n.chatChannel; if (ch != null) openChannel(ch.id) else openThread(n) },
                        onReply = { n -> val ch = n.chatChannel; if (ch != null) openChannel(ch.id) else doReply(n) },
                        onRepost = doQuote,
                    )
                    FollowingFeedColumn(
                        spec, entries, modifier, listState, menu = menu,
                        onNoteClick = openThread, onReply = doReply, onQuote = doQuote, onAuthorClick = openProfile,
                        onNoticeClick = rememberNotificationOpener(state),  // [#419][#837]
                        onRefresh = { repo!!.refreshFollowing(spec.id) },  // [#53] プルリフレッシュ
                        selectedIndex = selIdx,
                        onChannelClick = openChannel,  // [#793]
                        onLoadOlder = { repo!!.loadOlderFollowing(spec.id) },  // [#955]
                    )
                }
                isNotifications -> {
                    // [M10] 通知カラム（通知タブと同じ実データを Deck カラムで表示）。ミュートを適用。
                    NotificationsColumn(state, spec, modifier, listState, menu = menu,
                        mute = matcher, revealMuted = revealed)
                }
                isDm -> {
                    // [#415] DM カラム（会話一覧。タップで DM 画面をその相手で開く）。
                    DmColumn(state, spec, modifier, listState, menu = menu)
                }
                isFavs -> {
                    // [#12] ふぁぼ欄: 自分がリアクションした投稿を「あなたがリアクション」＋対象で表示。
                    val all = remember(spec.id) { repo!!.favsFeed() }.collectAsState().value
                    val entries = if (revealed) all
                    else all.filterNot {
                        (it is FeedEntry.MyReaction && matcher.muted(it.target)) ||
                            (it is FeedEntry.MyYo && matcher.mutedUser(it.to.pubkey))   // [#1024]
                    }
                    SubscribeZaps(repo, spec.id, all.filterIsInstance<FeedEntry.MyReaction>().map { it.target.event.id })
                    val selIdx = kbColumnSelection(
                        state, spec.id, entries.size, listState,
                        resolve = { i -> feedEntryNote(entries.getOrNull(i)) },
                        onOpen = openThread, onReply = doReply, onRepost = doQuote,
                    )
                    FollowingFeedColumn(
                        spec, entries, modifier, listState, menu = menu,
                        onNoteClick = openThread, onReply = doReply, onQuote = doQuote, onAuthorClick = openProfile,
                        onNoticeClick = rememberNotificationOpener(state),  // [#419][#837]
                        selectedIndex = selIdx,
                    )
                }
                isProfile && profilePubkey != null -> {
                    val scope = rememberCoroutineScope()
                    // [#1139] 「フィルターを編集」で別の人に変えると、カラムの id は変わらず対象だけ変わる。Flow を id だけで
                    // 覚えていたので、投稿・プロフィール・フォロー中か・固定投稿が前の人のまま残り（購読だけ新しい人）、
                    // フォローのボタンが前の人の状態を出して、押すと新しい人へ逆の操作を送っていた。対象も key にする。
                    val allNotes = remember(spec.id, spec.filter) { repo!!.columnFeed(spec.filter) }.collectAsState().value
                    val notes = if (revealed) allNotes else allNotes.filterNot { matcher.muted(it) }
                    val profile = remember(spec.id, profilePubkey) { repo!!.profileFlow(profilePubkey) }.collectAsState(null).value
                    val following = remember(spec.id, profilePubkey) { repo!!.isFollowingFlow(profilePubkey) }.collectAsState(false).value
                    val allPinned = remember(spec.id, profilePubkey) { repo!!.pinnedNotesFor(profilePubkey) }.collectAsState(emptyList()).value
                    val pinnedNotes = if (revealed) allPinned else allPinned.filterNot { matcher.muted(it) }
                    SubscribeZaps(repo, spec.id, (notes + pinnedNotes).map { it.event.id })
                    ProfileColumn(
                        spec, profilePubkey, profile, following, notes, pinnedNotes, modifier, listState,
                        menu = menu,
                        // [#1032] 切り替えは Repository に頼む（処理中の表示は FollowButton）
                        onFollowToggle = { repo!!.setFollowing(profilePubkey, follow = !following) },
                        onReply = doReply, onQuote = doQuote, onAuthorClick = openProfile, onNoteClick = openThread,
                    )
                }
                else -> {
                    val raw = if (live) remember(spec.id, spec.filter) { repo!!.columnFeed(spec.filter) }.collectAsState().value
                    else SampleData.feedFor(spec)
                    val notes = (if (revealed) raw else raw.filterNot { matcher.muted(it) })
                        // [#955] 下限より古い行は出さない。リポストは（並び順と同じく）リポストした時刻で見る
                        .let { list -> if (live && floor != null) list.filter { (it.repostAt ?: it.event.createdAt) >= floor } else list }
                    if (live) SubscribeZaps(repo, spec.id, notes.map { it.event.id })
                    val selIdx = kbColumnSelection(
                        state, spec.id, notes.size, listState,
                        resolve = { notes.getOrNull(it) },
                        onOpen = openThread, onReply = doReply, onRepost = doQuote,
                    )
                    // [#1201] 検索カラム（語で探すカラム）は、本文で検索語に当たった箇所を強調する
                    val highlights = remember(spec.filter) {
                        if (spec.filter.words.isEmpty()) null
                        else app.nostrdeck.model.SearchHighlights(spec.filter.words, spec.filter.hashtags)
                    }
                    CompositionLocalProvider(LocalSearchHighlights provides highlights) {
                        FeedColumn(
                            spec, notes, modifier, listState,
                            menu = menu,
                            onNoteClick = openThread, onReply = doReply, onQuote = doQuote, onAuthorClick = openProfile,
                            onRefresh = if (live) ({ repo!!.refreshColumn(spec.id, spec.filter) }) else null,  // [#53]
                            selectedIndex = selIdx,
                        )
                    }
                }
            }
        }
        ColumnRenderer.THREAD -> {
            val repo = LocalRepository.current
            val openedId = spec.filter.eventId
            // [#901] kind:7 / 16 で開かれたら元の投稿に付け替え、そのリアクションを統計行で光らせる。
            val anchor = if (repo != null && openedId != null) rememberThreadAnchor(repo, openedId) else null
            val focusId = anchor?.focusId
            if (repo != null && focusId != null) {
                DisposableEffect(spec.id, focusId) {
                    repo.subscribeThread(spec.id, focusId)
                    // [#270] 起点ノートへの反応（kind:7/6/16）も購読して集計を出す。
                    repo.subscribeNoteEngagement("${spec.id}_engage", focusId)
                    onDispose {
                        repo.unsubscribeColumn(spec.id)
                        repo.unsubscribeColumn("${spec.id}_engage")
                    }
                }
                val allEntries = remember(spec.id, focusId) { repo.threadFeed(focusId) }
                    .collectAsState(emptyList()).value
                // スレッドは起点ノートは残し、ミュート著者の返信のみ隠す。
                val entries = if (revealed) allEntries
                else allEntries.filterNot { it.note.event.id != focusId && matcher.muted(it.note) }
                // 起点ノートへの Zap を購読して「リプライ風」に列挙する。
                SubscribeZaps(repo, spec.id, listOf(focusId))
                val zaps = remember(spec.id, focusId) { repo.zapsForNote(focusId) }.collectAsState(emptyList()).value
                // [#270] 起点ノートのリアクション内訳とリプライ/リポスト数。
                val focusReactions = remember(spec.id, focusId) { repo.noteReactionsFlow(focusId) }
                    .collectAsState(emptyList()).value
                val focusEngagement = remember(spec.id, focusId) { repo.noteEngagementFlow(focusId) }
                    .collectAsState(null).value
                // [#222] スレッドカラムも j/k 選択と r/t/f/b/Enter を使えるようにする。
                val selIdx = kbColumnSelection(
                    state, spec.id, entries.size, listState,
                    resolve = { i -> entries.getOrNull(i)?.note },
                    onOpen = { note -> state.openThreadDetail(note.event.id) },
                    onReply = { note -> state.replyTo = note.event; state.showCompose = true },
                    onRepost = { note -> state.quoting = note.event; state.showCompose = true },
                )
                // [#380] 起点が NIP-22 コメント(kind:1111)なら、ルート（記事/外部URL等）の根カードを
                // スレッド先頭に出す。eventByIdFlow は完全なタグを持つので大文字タグを読める。
                val focusEvent = remember(spec.id, focusId) { repo.eventByIdFlow(focusId) }
                    .collectAsState(null).value
                val rootCard: (@Composable () -> Unit)? =
                    if (focusEvent != null && focusEvent.kind == 1111) ({ CommentRootCard(focusEvent) }) else null
                ThreadColumn(
                    spec, entries, modifier, listState, menu = menu, zaps = zaps,
                    focusReactions = focusReactions, focusEngagement = focusEngagement,
                    selectedIndex = selIdx,
                    onReply = { note -> state.replyTo = note.event; state.showCompose = true },
                    onQuote = { note -> state.quoting = note.event; state.showCompose = true },
                    onAuthorClick = { pk -> state.openProfile(pk) },
                    rootCard = rootCard,
                    highlight = anchor.highlight,
                )
            } else {
                ThreadColumn(spec, SampleData.thread(), modifier, listState, menu = menu)
            }
        }
        ColumnRenderer.CHANNEL_LIST -> {
            val repo = LocalRepository.current
            LaunchedEffect(repo) { repo?.refreshChannels(); repo?.ensureJoinedChannels() }
            val channels = if (repo != null) remember { repo.channelsFlow() }.collectAsState(emptyList()).value
            else SampleData.channels
            // [#421] 参加中のルームは一覧の上に分けて出す。
            val joinedIds = if (repo != null) remember(repo) { repo.joinedChannelIdsFlow() }.collectAsState().value else emptyList()
            // [#291] 作成/編集: 自分の kind:40 がローカルにあるものだけ編集可。
            val owned = if (repo != null) remember { repo.myChannelIdsFlow() }.collectAsState(emptySet()).value else emptySet()
            val chScope = rememberCoroutineScope()
            ChannelListColumn(
                spec, channels, pinnedChannelIds(state), modifier, listState,
                menu = menu,
                onChannelClick = { ch -> state.openTransient(SampleData.roomColumnFor(ch), originId = spec.id) },
                onPinChannel = { ch -> state.openTransient(SampleData.roomColumnFor(ch).copy(pinned = true)); state.pin("room_${ch.id}") },
                onCreateChannel = if (repo != null) ({ name, about, picture ->
                    chScope.launch {
                        val id = repo.createChannel(name, about, picture)
                        if (id != null) {
                            state.openTransient(
                                SampleData.roomColumnFor(app.nostrdeck.model.Channel(id, name, about, picture)),
                                originId = spec.id,
                            )
                        }
                    }
                }) else null,
                ownedChannelIds = owned,
                onEditChannel = if (repo != null) ({ id, name, about, picture ->
                    chScope.launch { repo.updateChannel(id, name, about, picture) }
                }) else null,
                joinedChannelIds = joinedIds,
            )
        }
        ColumnRenderer.ROOM -> {
            val channelId = spec.filter.channelId
            if (channelId != null) {
                LiveChannelRoom(spec, channelId, modifier, listState, menu = menu, onOpenProfile = { pk -> state.openProfile(pk) })   // [#1004]
            } else {
                ChannelRoomColumn(spec, emptyList(), modifier, listState, menu = menu)
            }
        }
    }
}

/**
 * 表示中ノート群の Zap 受領(kind:9735)を購読する（合計 sats 表示のため）。
 * 先頭ノートと件数が変わった時のみ張り直して REQ の暴発を防ぐ。
 */
@Composable
private fun SubscribeZaps(repo: EventRepository?, colId: String, noteIds: List<String>) {
    if (repo == null || noteIds.isEmpty()) return
    LaunchedEffect(colId, noteIds.firstOrNull(), noteIds.size) {
        repo.subscribeZaps("${colId}_zaps", noteIds)
    }
}

/** 実データ購読の対象とするフィード種別（通知/DM はログイン pubkey/復号が要るため除外）。 */
private val LIVE_FEED_KINDS = setOf(
    ColumnKind.FOLLOWING, ColumnKind.GLOBAL, ColumnKind.HASHTAG, ColumnKind.PROFILE,
    ColumnKind.LIST,   // [#385] NIP-51 リストのメンバー（authors 指定の素のフィード）
)

/** [#10] カラム幅プリセット（S=狭 / M=標準 / L=広）。 */
private fun columnWidthDp(size: String?): androidx.compose.ui.unit.Dp = when (size) {
    "S" -> 280.dp
    "L" -> 460.dp
    else -> DeckDimens.ColumnWidth  // M（既定 340dp）
}

/** 現在ピン留め済みのチャンネル room の channelId 集合（一覧の📌表示用）。 */
private fun pinnedChannelIds(state: DeckState): Set<String> =
    state.columns.filter { it.pinned && it.kind == ColumnKind.CHANNEL_ROOM }
        .mapNotNull { it.filter.channelId }.toSet()
