package app.nostrdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.nostrdeck.model.ColumnSpec
import app.nostrdeck.state.DeckState
import app.nostrdeck.state.NavDest
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.fab_post
import nostr_deck_client.composeapp.generated.resources.nav_add_column
import nostr_deck_client.composeapp.generated.resources.nav_home
import nostr_deck_client.composeapp.generated.resources.nav_public_chat
import nostr_deck_client.composeapp.generated.resources.nav_notifications
import nostr_deck_client.composeapp.generated.resources.nav_search
import nostr_deck_client.composeapp.generated.resources.status_edit_title
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckType

/**
 * 左 NavigationRail（展開時の常設）。3 ブロック構成:
 *  1. 上部固定 : ブランド + グローバルナビ
 *  2. 中央     : ピン留めカラムの目次（**ここだけがスクロール対象**）
 *  3. 下部固定 : 検索 / パブリックチャット / 通知 / ステータス / 新規投稿（後ろ 2 つはデッキの表示だけ） ｜ 接続ステータス / 自分
 *
 * すべての項目を [RailSlot]（[DeckDimens.RailItem] の同一タップ領域＋中央寄せ）に通し、
 * グリフは [DeckDimens.RailIcon] に統一。ブロック境界は 1px の [RailDivider] で分ける。
 */
@Composable
fun DeckRail(
    state: DeckState,
    /**
     * [#917] スマホ表示（シングルカラム）の横に出すレールか。ホームのタップで表示中のカラムを先頭へ戻す。
     * [#1019] 新規投稿とステータスのボタンは置かない（AppScaffold が右下に出す）。
     */
    compact: Boolean = false,
) {
    // [#1019] 固定の項目が収まらない高さ（スマホの横向きなど）では、レール全体を縦スクロールにする。
    // 以前は下の「接続ステータス・自分」が画面からはみ出して押せなかった。
    BoxWithConstraints(Modifier.width(DeckDimens.RailWidth).fillMaxHeight().background(DeckColors.Bg)) {
        RailColumn(state, compact, scrollWhole = maxHeight < RAIL_MIN_HEIGHT)
    }
}

/**
 * レールの固定の項目（最大 10 個・48dp ずつ）+ 区切り + 余白で約 550dp。これより低ければレール全体をスクロールさせる。
 */
private val RAIL_MIN_HEIGHT = 560.dp

/**
 * レールの中身。[scrollWhole] ならレール全体が縦スクロール（目次だけのスクロールはしない。縦スクロールは入れ子にできない）。
 */
@Composable
private fun RailColumn(state: DeckState, compact: Boolean, scrollWhole: Boolean) {
    val repo = LocalRepository.current
    // [#9] DM の未読バッジ（最終閲覧時刻方式）。[#416] 既読化は会話を開いたときに行う
    // （ここで DM 画面に居るだけで既読にすると、読んでいない会話まで消えていた）。
    // [#794] 件数は自分のアイコン（とそのメニューの「DM」）に出す。DM はそのメニューから開くため。
    // [#405] 通知の未読バッジは廃止（通知はカラムに一本化、ナビの「通知」はカラムへのジャンプ）。
    val dmUnread by (repo?.dmUnreadFlow()?.collectAsState(0) ?: remember { mutableStateOf(0) })
    // [#hub] 自分のアバター: タップで自分のプロフィール、実データ（名前/画像）で表示。
    val myPubkey by (repo?.loggedInPubkey()?.collectAsState(null) ?: remember { mutableStateOf<String?>(null) })
    val myProfile by (repo?.myProfileFlow()?.collectAsState(null) ?: remember { mutableStateOf(null) })
    Column(
        Modifier.fillMaxSize().then(if (scrollWhole) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // ── 上部固定: ブランド + ホーム ──
        // [#409] 遷移は基本ホーム(メインのフィード)から始まるので、ホームとその中身（ピン留め
        // カラム）を上に、検索/チャット/通知はその下に置く（項目と順序は下部ナビと同一）。
        Column(
            Modifier.fillMaxWidth().padding(top = DeckSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
        ) {
            // ブランドマーク（非操作）＝アプリアイコンと同一デザイン。スロット内に中央配置。
            RailSlot {
                AppMark(Modifier.size(DeckDimens.RailMark))
            }
            // [#409] 現在のカラムは下の目次側で点灯させる（選択箇所は常に1つ）。
            // [#422] ホームは必ずフォロー中へ（最後に見ていたカラムではなく）。
            // [#917] スマホ表示では、まず表示中のカラムを先頭へ戻す（先頭にいればフォロー中へ）。
            NavIcon(Icons.Outlined.Home, stringResource(Res.string.nav_home), state.railHomeActive) {
                if (compact) state.tapHomeCompact() else state.openHome()
            }
        }

        RailDivider()

        // ── 中央: ピン留めカラムの目次（ここだけスクロール） ──
        // [#409] タブと同じ順序で並べ、いま見えているカラムを点灯する。タブを左から順に押すと
        // 目次の点灯が上から順に下りていく（通知カラムも目次に含めて順序を崩さない）。
        Column(
            (if (scrollWhole) Modifier else Modifier.weight(1f).verticalScroll(rememberScrollState())).fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
        ) {
            state.pinnedColumns.forEach { col ->
                // [#422] 未読 DM の件数は「メッセージ」にだけ出す（DM カラムのアイコンには出さない。
                // 同じ数字を2か所に出さない＝#405 の「同じベルを2つ並べない」と同じ考え方）。
                PinnedShortcut(col, active = state.navDest == NavDest.HOME && col.id == state.visibleColumnId) {
                    state.clearDetail(); state.jumpTo(col.id)
                }
            }
        }

        // カラム追加（常設アクション・固定）。持続 AccentWeak 下地で CTA を示すがサイズは他と同一。
        RailSlot(active = true, onClick = { state.showAddColumn = true }) {
            Icon(Icons.Outlined.Add, stringResource(Res.string.nav_add_column), tint = DeckColors.Accent, modifier = Modifier.size(DeckDimens.RailIcon))
        }

        RailDivider()

        // ── 中段固定: 検索・パブリックチャット・通知（下部ナビと同順） ──
        // [#794] 「メッセージ」（DM | チャットの切り替え）をやめてパブリックチャット直行。DM は自分のメニューから。
        Column(
            Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
        ) {
            NavIcon(Icons.Outlined.Search, stringResource(Res.string.nav_search), state.navDest == NavDest.SEARCH) { state.clearDetail(); state.navDest = NavDest.SEARCH }
            NavIcon(Icons.AutoMirrored.Outlined.Chat, stringResource(Res.string.nav_public_chat), state.navDest == NavDest.CHANNELS) {
                state.openPublicChat()
            }
            // [#405][#409] 通知カラムがあるときは目次のベルがその役を担う（同じベルを2つ並べない）。
            // 通知カラムを表示していないユーザーだけ、ここから従来の通知画面を開く。
            // [#991] スマホ表示では、見ている通知画面を押したら先頭へ戻す（下部のタブと同じ）。
            if (state.notificationsColumnId == null) {
                NavIcon(Icons.Outlined.Notifications, stringResource(Res.string.nav_notifications), state.navDest == NavDest.NOTIFICATIONS) {
                    if (compact) state.tapNotificationsCompact() else state.openNotifications()
                }
            }
            // [#1000] 新規投稿（接続ステータスの上の区切りの上）。デッキの表示では右下の投稿ボタン（FAB）の
            // 代わりにここから開く（AppScaffold の ContentWithCompose はデッキのとき FAB を出さない）。`n` は今まで通り。
            // [#1019] その上に自分のステータスを更新するボタン（ログイン中だけ）。シングルカラム（[compact]）では、
            // どちらも右下に出すのでレールには置かない。
            // [#1044] 置き場所の設定が「自分のアイコンのメニュー」なら、ステータスのボタンは出さない（メニューの項目から開く）。
            if (!compact) {
                if (myPubkey != null && StatusButtonSetting.showButton) {
                    NavIcon(Icons.Outlined.Mood, stringResource(Res.string.status_edit_title), active = false) { state.showStatusEditor = true }
                }
                RailComposeButton { state.showCompose = true }
            }
        }

        RailDivider()

        // ── 下部固定: 接続ステータス + 設定 + 自分 ──
        Column(
            Modifier.fillMaxWidth().padding(bottom = DeckSpace.Sm),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
        ) {
            if (repo != null) {
                val conns by repo.relayConnFlow().collectAsState()
                var showRelays by remember { mutableStateOf(false) }
                RailSlot(onClick = { showRelays = true }) { RelayRailIndicator(conns, vertical = true, onClick = null) }
                if (showRelays) RelayStatusDialog(conns, onDismiss = { showRelays = false })
            }

            // [#hub][#806] 自分=アバター1枠のみ（ふぁぼ/ブクマ/ミュート等はアバターのメニューに集約）。
            // レールにボタンを増やさず煩雑さを避ける。
            // [#794] タップは下タブと同じ自分のメニュー（レールの右へ出す）。未ログインは今までどおり設定へ。
            // DM・設定を開いている間はここを点灯し、未読 DM の件数もここに出す（AccountMenu が描く）。
            var accountMenuOpen by remember { mutableStateOf(false) }
            RailSlot(active = state.accountIconActive, onClick = { state.onAccountIconClick(myPubkey) { accountMenuOpen = true } }) {
                AccountMenu(state, myPubkey, dmUnread, expanded = accountMenuOpen, onDismiss = { accountMenuOpen = false }, beside = true) {
                    Avatar(myProfile?.name ?: myPubkey ?: "me", myProfile?.pictureUrl, modifier = Modifier.size(DeckDimens.RailMark), pubkey = myPubkey)
                }
            }
        }
    }
}

/** レール項目の共通スロット。同一タップ領域＋中央寄せで、サイズ/タップ領域を全項目で統一。 */
@Composable
private fun RailSlot(active: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    Box(
        Modifier.size(DeckDimens.RailItem)
            .clip(RoundedCornerShape(DeckRadius.Md))
            .background(if (active) DeckColors.AccentWeak else Color.Transparent)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** [#1000] レールの新規投稿。投稿ボタン（FAB）と同じ塗り（primaryContainer = Accent / Bg）で、大きさはほかの項目と同じ。 */
@Composable
private fun RailComposeButton(onClick: () -> Unit) {
    Box(
        Modifier.size(DeckDimens.RailItem)
            .clip(RoundedCornerShape(DeckRadius.Md))
            .background(DeckColors.Accent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Outlined.Edit, stringResource(Res.string.fab_post), tint = DeckColors.Bg, modifier = Modifier.size(DeckDimens.RailIcon))
    }
}

@Composable
private fun NavIcon(icon: ImageVector, cd: String, active: Boolean, onClick: () -> Unit) {
    RailSlot(active = active, onClick = onClick) {
        val tint = if (active) DeckColors.Accent else DeckColors.Text2
        Icon(icon, cd, tint = tint, modifier = Modifier.size(DeckDimens.RailIcon))
    }
}

@Composable
private fun PinnedShortcut(col: ColumnSpec, active: Boolean = false, onClick: () -> Unit) {
    RailSlot(active = active, onClick = onClick) {
        val content: @Composable () -> Unit = {
            Icon(columnIcon(col.kind), col.title, tint = DeckColors.Text2, modifier = Modifier.size(DeckDimens.RailIcon))
        }
        if (col.unread > 0) {
            BadgedBox(badge = { Badge { Text("${col.unread}", fontSize = DeckType.Micro) } }) { content() }
        } else content()
    }
}

/** ブロック境界の 1px ライン（レール幅内にインセットして引く）。 */
@Composable
private fun RailDivider() {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs)
            .height(1.dp).background(DeckColors.Border),
    )
}
