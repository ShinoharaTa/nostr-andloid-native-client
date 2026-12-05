package app.nostrdeck.ui

import app.nostrdeck.model.SingleColumnNav
import app.nostrdeck.model.ColumnKind
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.saveable.SaveableStateHolder
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import app.nostrdeck.state.DeckState
import app.nostrdeck.state.DetailRoute
import app.nostrdeck.state.NavDest
import app.nostrdeck.state.detailRouteKey
import app.nostrdeck.state.detailStackKeys
import app.nostrdeck.state.obsoleteDetailKeys
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import nostr_deck_client.composeapp.generated.resources.nav_home
import nostr_deck_client.composeapp.generated.resources.nav_notifications
import nostr_deck_client.composeapp.generated.resources.nav_public_chat
import nostr_deck_client.composeapp.generated.resources.nav_search
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckSpace

/**
 * アプリの骨格。**宛先ごとにレイアウトを持つ**：
 *  - Home          : Deck（複数カラム横スクロール）
 *  - Public Chat/DM/設定 : list-detail 2ペイン（Compact では1ペイン+プッシュ）
 *  - 通知          : 単一フィード
 * ナビの器は幅で入れ替え（Compact=下 NavigationBar / Expanded=左 NavigationRail）。
 */
@Composable
fun AppScaffold(state: DeckState) {
    // [#173] 画面切替時に入力フォーカスを解除（iOS はフィールド外タップで自動解除されず、
    // キーボードが残って操作できなくなるため）。Android では従来挙動に影響しない。
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    androidx.compose.runtime.LaunchedEffect(state.navDest) { focusManager.clearFocus() }
    // [#401] 詳細スタックの各エントリの rememberSaveable 状態（スクロール位置・選択中タブ）を、
    // 別の詳細を重ねている間も保持するホルダ。DetailOverlay は末尾しか描かないので、
    // **スタックの切り替えでコンポジションから外れない階層**＝幅で分岐する前のここで作る。
    val detailStateHolder = rememberSaveableStateHolder()
    val detailKeys = detailStackKeys(state.detailStack)
    // 直前のキー一覧。pop/clear で消えたエントリの保存状態は破棄する（溜め込むと、
    // 詳細を閉じて同じプロフィールを開き直したときに前回位置が復元されてしまう）。
    val lastDetailKeys = remember { mutableListOf<String>() }
    SideEffect {
        obsoleteDetailKeys(lastDetailKeys, detailKeys).forEach { detailStateHolder.removeState(it) }
        lastDetailKeys.clear()
        lastDetailKeys.addAll(detailKeys)
    }
    // 上端＋左右のみシステムバー分を確保する。下端インセット（ホームインジケータ帯）は
    // ここで消費せず、Compact では BottomBar(NavigationBar) 自身に処理させて**バーを最下端まで
    // 伸ばす**（アイコンはインジケータの上）。Expanded では下の Row で改めて下端を確保する。
    // ※以前は systemBars 全体を消費していたため、BottomBar がインセット分だけ上に浮いていた。
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
    ) {
        val layout = navLayoutOf(maxWidth.value, SingleColumnNavSetting.nav)
        val isCompact = layout != NavLayout.DECK
        // [#332] スマホ表示（シングルカラム）だけど幅広 — Fold のカバー画面など。
        // 縦の短い画面で下部ナビの72dpは高くつくので、ナビだけ Deck と同じ左レールにする。
        // 本文・戻る処理・詳細オーバーレイは isCompact のまま（変わるのはナビの器だけ）。
        // [#1057] 設定で「下のバー」にしていれば、この幅でも下に出す。
        val railCompact = layout == NavLayout.SINGLE_RAIL

        // Android 戻る: まず全幅詳細(プロフィール/スレッド)を閉じ、無ければ宛先ごとの処理。
        val backEnabled = state.hasDetail || when (state.navDest) {
            NavDest.HOME -> state.hasTransient
            NavDest.CHANNELS -> isCompact && state.publicChatRoom != null
            NavDest.DM -> isCompact && state.dmThread != null
            NavDest.SETTINGS -> isCompact && state.settingsSection != null
            else -> false
        }
        PlatformBackHandler(enabled = backEnabled) {
            if (state.popDetail()) return@PlatformBackHandler
            when (state.navDest) {
                NavDest.HOME -> state.back()
                NavDest.CHANNELS -> state.publicChatRoom = null
                NavDest.DM -> state.dmThread = null
                // [#806] 自分のアイコンのメニューから開いた節は、メニューを開く前の画面へ戻る。
                NavDest.SETTINGS -> state.closeSettingsSection()
                else -> {}
            }
        }

        if (railCompact) {
            // [#332] 左レール + シングルカラム。BottomBar が無いので、Expanded と同じく
            // ここで下端インセットを確保する（インジケータ帯に潜らないように）。
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Bottom))) {
                DeckRail(state, compact = true)
                CompositionLocalProvider(LocalHasNavRail provides true) {
                    // [#1019] シングルカラムでは、レールがあっても投稿とステータスのボタンは右下（指に近い）
                    ContentWithCompose(state, isCompact = true, Modifier.weight(1f), detailStateHolder, composeInRail = false)
                }
            }
        } else if (isCompact) {
            // Compact では内容の下に BottomBar が居るので、内容の下端は「画面下端」ではなく
            // 「BottomBar の上端」。子（チャット入力欄）の imePadding は画面下端基準の IME 全高を
            // 使うため、そのままだと BottomBar の高さぶん過剰に浮く。BottomBar の高さを bottom
            // インセットとして consume し、子の imePadding が正味（IME − BottomBar − navbar）だけ
            // 効くようにする。root で systemBars(navbar) は consume 済みなので、ここは BottomBar 分。
            var bottomBarHeight by remember { mutableStateOf(0.dp) }
            val density = LocalDensity.current
            Column(Modifier.fillMaxSize()) {
                ContentWithCompose(
                    state, isCompact = true,
                    Modifier.weight(1f).consumeWindowInsets(PaddingValues(bottom = bottomBarHeight)),
                    detailStateHolder,
                    composeInRail = false,
                )
                Box(Modifier.onSizeChanged { bottomBarHeight = with(density) { it.height.toDp() } }) {
                    BottomBar(state)
                }
            }
        } else {
            // Expanded は下部 BottomBar が無い（左 DeckRail）。ルートで下端を確保しなくなったぶん、
            // ここで下端インセットを padding して内容がインジケータ帯に潜らないようにする（従来挙動を維持）。
            Row(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Bottom))) {
                DeckRail(state)
                ContentWithCompose(state, isCompact = false, Modifier.weight(1f), detailStateHolder, composeInRail = true)
            }
        }

        // ⋯メニュー →「フィルターを編集」のダイアログ（対象 id が入ったら表示）。
        EditColumnDialog(state)

        if (state.showAddColumn) {
            AddColumnSheet(
                onDismiss = { state.showAddColumn = false },
                onAdd = { spec -> state.addColumn(spec); state.showAddColumn = false },
            )
        }

        if (state.showCompose) {
            ComposeSheet(
                onDismiss = {
                    state.showCompose = false; state.replyTo = null; state.quoting = null
                    state.composeInitialText = null  // [#100] 共有初期値は一度きり
                    state.composeInitialImageUris = emptyList()  // [#201] 共有画像も一度きり
                },
                replyTo = state.replyTo,
                quoting = state.quoting,
                initialText = state.composeInitialText,
                initialImageUris = state.composeInitialImageUris,
            )
        }

        // [#1019] 自分のステータスを更新する画面（右下・レールのボタンから開く）
        if (state.showStatusEditor) {
            val me by (LocalRepository.current?.loggedInPubkey()?.collectAsState(null) ?: remember { mutableStateOf<String?>(null) })
            me?.let { pubkey ->
                StatusEditorDialog(
                    pubkey, onDismiss = { state.showStatusEditor = false },
                    // [#1021] Now Playing の「投稿する」: #NowPlaying の文面を投稿欄に入れて開く
                    onPost = { text -> state.openComposeWith(text) },
                )
            }
        }

        // [#1021] 音楽アプリの「共有」で受け取ったとき: 投稿するか、ステータス（音楽）に出すかを選ぶ
        state.sharedMusic?.let { shared ->
            SharedMusicDialog(
                shared,
                onPost = { state.sharedMusic = null; state.openComposeWith(shared.text) },
                onDismiss = { state.sharedMusic = null },
            )
        }

        // 上部中央の「接続中…」インジケータ（全リレー未接続の待機中だけ表示）。
        ConnectionIndicator()
    }
}

private const val COMPACT_BREAKPOINT_DP = 600  // WindowSizeClass の Compact 上限相当

// [#332] コンパクトのまま左レールに切り替える最小幅。一般的なスマホは 360〜412dp なので
// それより上、コンパクト上限(600)より下に置く。Fold 8 カバー画面の実測で要調整（1箇所の定数）。
private const val RAIL_COMPACT_MIN_WIDTH_DP = 440

/** [#1057] 画面の幅とナビゲーションの組み合わせ。 */
internal enum class NavLayout {
    /** シングルカラム + 下のナビゲーションバー（ふつうのスマホ）。 */
    SINGLE_BOTTOM,
    /** シングルカラム + 左のレール（#332。幅 440dp 以上）。 */
    SINGLE_RAIL,
    /** マルチカラムのデッキ + 左のレール（幅 600dp 以上）。 */
    DECK,
}

/**
 * [#1057] 幅 [widthDp] と設定 [nav] からレイアウトを決める。
 * シングルカラムで幅が広い（440dp 以上）ときだけ設定が効く: 「下のバー」ならレールにしない。
 */
internal fun navLayoutOf(widthDp: Float, nav: SingleColumnNav): NavLayout = when {
    widthDp >= COMPACT_BREAKPOINT_DP -> NavLayout.DECK
    widthDp >= RAIL_COMPACT_MIN_WIDTH_DP && nav == SingleColumnNav.AUTO -> NavLayout.SINGLE_RAIL
    else -> NavLayout.SINGLE_BOTTOM
}

/**
 * [#1057] シングルカラムのナビゲーションの置き場所の設定。App が設定 Flow から [apply] する snapshot state
 * （StatusButtonSetting と同じ作り）。[AppScaffold] が描画中に読む。
 */
object SingleColumnNavSetting {
    private val state = mutableStateOf(SingleColumnNav.AUTO)
    val nav: SingleColumnNav get() = state.value

    /** 値が変わる時のみ代入。 */
    fun apply(n: SingleColumnNav) {
        if (state.value != n) state.value = n
    }
}

/** [#332] 左レールが出ているか。CompactPager が自前の接続ステータスを重複表示しないために見る。 */
val LocalHasNavRail = staticCompositionLocalOf { false }

/**
 * 宛先の内容 + 投稿 FAB を重ねる。FAB は内容領域の右下に置く（= Compact では
 * BottomBar の上に浮く）ので、下部ナビの「設定」等を覆わない。投稿はタイムライン
 * （Home Deck）の操作なので HOME でのみ表示する。
 * [#1000][#1019] デッキの表示（[composeInRail]）では、投稿とステータスはレールのボタンから開くので右下には出さない
 * （読み上げの ON / OFF は右下に残す）。シングルカラムでは、レールがあっても右下に出す。
 * 右下は上から「読み上げ → ステータス → 投稿」。
 */
@Composable
private fun ContentWithCompose(
    state: DeckState,
    isCompact: Boolean,
    modifier: Modifier,
    detailStateHolder: SaveableStateHolder,
    composeInRail: Boolean,
) {
    Box(modifier.fillMaxSize()) {
        Destination(state, isCompact = isCompact)
        // 全幅の詳細ルート（プロフィール/スレッド）。非空なら宛先の上に重ねる。
        if (state.hasDetail) DetailOverlay(state, isCompact = isCompact, stateHolder = detailStateHolder)
        // 投稿 FAB はホームのタイムライン操作。詳細ルート表示中は隠す。
        // [#858] シングルカラム表示でルームのカラムを開いているときも隠す（カラムに常設の入力欄があり、
        // 右下の FAB がその送信ボタンを覆ってしまうため）。
        val onRoomPage = isCompact &&
            state.columns.firstOrNull { it.id == state.visibleColumnId }?.kind == ColumnKind.CHANNEL_ROOM
        if (state.navDest == NavDest.HOME && !state.hasDetail && !onRoomPage) {
            // [#948] 投稿ボタンの上に読み上げの ON / OFF（声をダウンロード済みのときだけ出る）
            Column(
                Modifier.align(Alignment.BottomEnd).padding(DeckSpace.Lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(DeckSpace.Md),
            ) {
                SpeechToggle(onOpenSettings = { state.openSettingsSection("speech") })   // [#1008] メニューの「読み上げの設定」
                if (!composeInRail) {
                    // [#1019] 投稿ボタンの上に、自分のステータスを更新するボタン（ログイン中だけ）
                    val me by (LocalRepository.current?.loggedInPubkey()?.collectAsState(null) ?: remember { mutableStateOf<String?>(null) })
                    StatusFab(me, onClick = { state.showStatusEditor = true })
                    FloatingActionButton(onClick = { state.showCompose = true }) {
                        Icon(Icons.Outlined.Edit, stringResource(Res.string.fab_post))
                    }
                }
            }
        }
    }
}

@Composable
private fun Destination(state: DeckState, isCompact: Boolean) {
    when (state.navDest) {
        NavDest.HOME -> DeckArea(state, isCompact = isCompact)
        NavDest.CHANNELS -> PublicChatScreen(state, isCompact)
        NavDest.DM -> DmScreen(state, isCompact)
        // 単一フィード（通知/検索）は Deck 展開時に全幅へ広がると読みにくいので、
        // スレッド詳細と同様に中央寄せ・最大幅を制限する（Compact では全幅）。
        NavDest.NOTIFICATIONS -> SingleColumnPane(isCompact) { NotificationsScreen(state) }
        NavDest.SETTINGS -> SettingsScreen(state, isCompact)
        NavDest.SEARCH -> SearchScreen(state, isCompact)
    }
}

/**
 * 単一カラムの宛先を Expanded で中央寄せ・最大幅 [maxWidthDp] に収める（両脇は Deck 背景）。
 * スレッド詳細の [ConstrainedOverlay] と幅を揃える。オーバーレイではないのでスクリムは出さない。
 * Compact では従来どおり全幅。
 */
@Composable
private fun SingleColumnPane(
    isCompact: Boolean,
    maxWidthDp: Int = 520,
    content: @Composable () -> Unit,
) {
    if (isCompact) {
        content()
        return
    }
    Box(
        Modifier.fillMaxSize().background(DeckColors.Bg),
        contentAlignment = Alignment.TopCenter,
    ) {
        Box(Modifier.widthIn(max = maxWidthDp.dp).fillMaxHeight()) { content() }
    }
}

/**
 * detailStack の末尾を描画。
 *  - プロフィール: 全幅で 2ペイン/タブ。
 *  - スレッド/通知単体: 新カラムではなく、最大幅を制限した中央パネル（Expanded時）。
 *    背景はスクリムで暗転し、外側タップで閉じる。Compact では従来通り全画面。
 */
@Composable
private fun DetailOverlay(state: DeckState, isCompact: Boolean, stateHolder: SaveableStateHolder) {
    val index = state.detailStack.lastIndex
    val top = state.detailStack[index]
    // [#401] スタックの位置込みのキーで包み、隠れている間もスクロール位置/選択タブを保つ。
    stateHolder.SaveableStateProvider(detailRouteKey(index, top)) {
        when (top) {
            is DetailRoute.ProfileView ->
                ProfileScreen(state, isCompact, top.pubkey)
            is DetailRoute.ThreadView ->
                ConstrainedOverlay(isCompact, onScrimClick = { state.popDetail() }) {
                    ThreadDetail(state, top.eventId)
                }
            // [#791] 本文の kind:40/42 へのリンクから開くパブリックチャットのルーム（スレッドと同じ中央パネル）。
            is DetailRoute.ChannelRoomView ->
                ConstrainedOverlay(isCompact, onScrimClick = { state.popDetail() }) {
                    ChannelRoomDetail(state, top.channelId, top.messageId)
                }
        }
    }
}

/** Expanded では中央寄せ・最大幅 [maxWidthDp] のパネル + スクリム。Compact は全画面。 */
@Composable
private fun ConstrainedOverlay(
    isCompact: Boolean,
    onScrimClick: () -> Unit,
    maxWidthDp: Int = 520,
    content: @Composable () -> Unit,
) {
    if (isCompact) {
        Box(Modifier.fillMaxSize().background(DeckColors.Bg)) { content() }
        return
    }
    val scrimSource = remember { MutableInteractionSource() }
    val panelSource = remember { MutableInteractionSource() }
    Box(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(interactionSource = scrimSource, indication = null, onClick = onScrimClick),
        contentAlignment = Alignment.Center,
    ) {
        // パネル内のタップはスクリムへ伝播させない（吸収）。
        Box(
            Modifier.widthIn(max = maxWidthDp.dp).fillMaxHeight()
                .background(DeckColors.Bg)
                .clickable(interactionSource = panelSource, indication = null, onClick = {}),
        ) { content() }
    }
}

@Composable
private fun BottomBar(state: DeckState) {
    // [#hub] 5枠目=自分（アバター）。プロフ/私的リストは設定内のパネルへ集約。
    // [#794] タップは設定へ直行せず、自分のメニュー（AccountMenu）を出す。
    val repo = LocalRepository.current
    val myPubkey by (repo?.loggedInPubkey()?.collectAsState(null) ?: remember { mutableStateOf<String?>(null) })
    val myProfile by (repo?.myProfileFlow()?.collectAsState(null) ?: remember { mutableStateOf(null) })
    // [#794] 未読 DM の件数。DM は自分のアイコンのメニューから開くので、件数もアイコンに出す。
    val dmUnread by (repo?.dmUnreadFlow()?.collectAsState() ?: remember { mutableStateOf(0) })
    // 元の M3 NavigationBar（既定高さ80dp・選択インジケータ）を維持する。変更点は2つだけ:
    //  1) 色: containerColor=Bg + tonalElevation=0 → 左レール/セーフエリア裏と同色のモノクロに揃える
    //     （M3 既定の surfaceContainer は紫みのグレーで段差＆色味が出ていた）。
    //  2) 下端: プラットフォーム別インセット [bottomBarInsets]。Android は OS のナビゲーション
    //     領域（セーフエリア）をそのまま確保する必要があり、iOS のみホームインジケータの
    //     フル 34dp が過大なため 8dp に詰める。
    //     ※以前ここでバー高さを 48dp に下げたのは誤診（実問題は下端余白）。80dp は元に戻した。
    NavigationBar(
        containerColor = DeckColors.Bg,
        tonalElevation = 0.dp,
        windowInsets = bottomBarInsets(),
    ) {
        // [#422] 並びは ホーム・検索・パブリックチャット・通知・ユーザーの固定5枠（レールと同順）。
        // ピン留め次第で項目が増減しない。
        // [#794] 3枠目は「メッセージ」（DM | チャットの切り替え）をやめてパブリックチャット直行。DM は自分のメニューから。
        // [#405] 通知カラムを開いている間は「通知」側を選択表示にする（ホームは非選択）。
        NavItem(
            state, NavDest.HOME, Icons.Outlined.Home, stringResource(Res.string.nav_home),
            selected = state.navDest == NavDest.HOME && !state.notificationsActive,
            onClick = { state.tapHomeCompact() },   // [#917] 表示中のカラムを先頭へ。先頭ならフォロー中へ（#422）
        )
        NavItem(state, NavDest.SEARCH, Icons.Outlined.Search, stringResource(Res.string.nav_search))
        NavItem(
            state, NavDest.CHANNELS, Icons.AutoMirrored.Outlined.Chat, stringResource(Res.string.nav_public_chat),
            onClick = { state.openPublicChat() },
        )
        // [#405] 通知カラムがあればそこへジャンプ、無ければ従来の通知画面。[#991] どちらも一番上（最新）まで戻す。
        NavItem(
            state, NavDest.NOTIFICATIONS, Icons.Outlined.Notifications, stringResource(Res.string.nav_notifications),
            selected = state.notificationsActive, onClick = { state.tapNotificationsCompact() },
        )
        val pk = myPubkey
        // [#794][#806] タップで自分のメニュー（よく使う / Nostr の設定 / 設定 / ログアウト）。未ログインは今までどおり設定へ。
        // DM・設定を開いている間はここを選択表示にし、未読 DM の件数もここに出す（AccountMenu が描く）。
        var accountMenuOpen by remember { mutableStateOf(false) }
        NavigationBarItem(
            selected = state.accountIconActive,
            onClick = { state.onAccountIconClick(pk) { accountMenuOpen = true } },
            icon = {
                AccountMenu(state, pk, dmUnread, expanded = accountMenuOpen, onDismiss = { accountMenuOpen = false }) {
                    Avatar(myProfile?.name ?: pk ?: "me", myProfile?.pictureUrl, size = 24.dp, pubkey = pk)
                }
            },
            colors = bottomNavItemColors(),
        )
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.NavItem(
    state: DeckState, dest: NavDest, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String,
    selected: Boolean = state.navDest == dest,
    onClick: () -> Unit = { state.clearDetail(); state.navDest = dest },
) {
    NavigationBarItem(
        selected = selected,
        onClick = onClick,
        icon = { Icon(icon, label) },
        colors = bottomNavItemColors(),
    )
}

/**
 * [#404] 下部ナビの選択色。M3 既定（secondaryContainer=Surface2 のピル + Text 色）だと
 * 未選択(Text2)との差がわずかで現在タブが分からない。左レールの NavIcon と同じ
 * 「Accent のアイコン + AccentWeak の下地」に揃える。
 */
@Composable
private fun bottomNavItemColors() = NavigationBarItemDefaults.colors(
    selectedIconColor = DeckColors.Accent,
    unselectedIconColor = DeckColors.Text2,
    indicatorColor = DeckColors.AccentWeak,
)
