package app.nostrdeck.ui

import app.nostrdeck.model.UserStatuses
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckBox
import androidx.compose.material.icons.outlined.CheckBoxOutlineBlank
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import app.nostrdeck.model.FeedNoticeCategory
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nostrdeck.theme.DeckColors
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight

/**
 * デッキカラムの ⋯ メニューに載せる操作。ヘッダーの末尾は ⋯ 1つに集約する
 * （📌/grip/✕ は出さない）。
 */
data class ColumnMenuActions(
    val canMoveLeft: Boolean,
    val canMoveRight: Boolean,
    val onMoveLeft: () -> Unit,
    val onMoveRight: () -> Unit,
    /** フィルター再設定（設定を持たないカラムは null → 項目非表示）。 */
    val onEdit: (() -> Unit)?,
    val onDelete: () -> Unit,
    /** コンテンツフィルター: ミュートを表示中か（目アイコン）。null なら項目非表示。 */
    val mutedRevealed: Boolean? = null,
    val onToggleMuted: (() -> Unit)? = null,
    /** フォロー中カラム: 非表示中の通知系カテゴリ集合。null なら項目非表示（フォロー中以外）。 */
    val hiddenCategories: Set<FeedNoticeCategory>? = null,
    val onToggleCategory: ((FeedNoticeCategory) -> Unit)? = null,
    /** [#10] カラム幅（"S"/"M"/"L"）。null なら幅切替を出さない。 */
    val columnWidth: String? = null,
    val onSetWidth: ((String) -> Unit)? = null,
    /** [#772] ステータスカラムの「表示」の今の種類（null = すべて）。[onSetStatusType] が null なら項目を出さない。 */
    val statusType: UserStatuses.Type? = null,
    val onSetStatusType: ((UserStatuses.Type?) -> Unit)? = null,
    /** [#421] カラムの種類ごとの追加の操作（ルームの「参加する／参加をやめる」など）。フィルター編集の下に並べる。 */
    val extraItems: List<HeaderMenuItem> = emptyList(),
    /** [#970] DM カラム: フォローしていない人の DM（その他）も出しているか。null なら項目を出さない（DM カラム以外）。 */
    val dmShowOthers: Boolean? = null,
    val onToggleDmShowOthers: (() -> Unit)? = null,
    /**
     * [#1067] 通知カラム: 「フォロー中のみ」か。null なら項目を出さない（通知カラム以外）。
     * 見出しのチップと同じ切り替え（スマホのホームで横に並べたカラムは見出しが出ないので ⋯ にも置く）。
     */
    val notifFollowingOnly: Boolean? = null,
    val onToggleNotifFollowingOnly: (() -> Unit)? = null,
)

/**
 * [#421] ヘッダの ⋯ に載せる 1 項目。デッキのカラムでは [ColumnMenuActions.extraItems]、
 * デッキの外（パブリックチャット画面・詳細オーバーレイ）では [ColumnHeader] の overflow で出す。
 */
data class HeaderMenuItem(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * [#324] シングルカラム表示（[CompactPager]）の中かどうか。true のとき [ColumnHeader] は
 * タイトル行を描かない。上部タブに同じカラム名が出ており、**狭い縦幅で同じことを2回言う**
 * ことになるため。ブラウザのタブと同じで、タブが名前を持つならページ側は持たなくてよい。
 *
 * 操作（フィルター編集/削除/幅/ミュート表示）はタブの ⋯ が引き受ける。
 */
val LocalCompactChrome = staticCompositionLocalOf { false }

/**
 * 全カラム共通のヘッダ（designs/index.html の .col-head）。
 * [menu] 非null（=デッキカラム）なら末尾は ⋯ メニューのみ。
 * null の場合は従来どおり onPin/onClose を個別表示（2ペイン詳細の ✕ 等）。
 */
@Composable
fun ColumnHeader(
    title: String,
    subtitle: String,
    leadingIcon: ImageVector,
    pinned: Boolean,
    iconTint: Color = DeckColors.Accent,
    iconBg: Color = DeckColors.AccentWeak,
    onPin: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    /** 非null なら先頭アイコン位置に「←」戻る矢印を出す（単体画面の確実な戻り導線）。 */
    onBack: (() -> Unit)? = null,
    /** デッキカラムの ⋯ メニュー（移動 ◀▶ / フィルター編集 / 削除）。 */
    menu: ColumnMenuActions? = null,
    /**
     * [#382] 非null ならタイトル+説明のブロックをタップできる（DM スレッドで相手の
     * プロフィールを開く等）。渡さなければ従来どおり非クリック。
     */
    onTitleClick: (() -> Unit)? = null,
    /** [#382] onTitleClick の操作ラベル（TalkBack 等に読ませる「プロフィールを開く」など）。 */
    titleClickLabel: String? = null,
    /** [#421] デッキの外（[menu] が null）で ⋯ に出す操作。空なら ⋯ を出さない。 */
    overflow: List<HeaderMenuItem> = emptyList(),
    /** [#1024] タイトルの右（⋯ などの操作の左）に置く表示。通知の「Yo! 件数」など。 */
    trailing: (@Composable () -> Unit)? = null,
) {
    // [#324] シングルカラムではタブが名前を持つのでヘッダは描かない。ただし onBack がある
    // 画面（設定配下など単体で開くもの）は戻る導線が消えると詰むため残す。
    if (LocalCompactChrome.current && onBack == null) return
    Row(
        Modifier.fillMaxWidth().background(DeckColors.Surface)
            .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 先頭は常に 40dp の固定スロット（←戻る / タイトルアイコンのどちらでも）。
        // 戻ると同じ「素の 20dp グリフ」で描き、チップ下地を廃止して視覚差をなくす。
        if (onBack != null) {
            HeaderBackButton(onClick = onBack)
        } else {
            Box(Modifier.size(DeckDimens.TouchTargetSm), contentAlignment = Alignment.Center) {
                Icon(leadingIcon, null, tint = iconTint, modifier = Modifier.size(DeckDimens.IconLg))
            }
        }
        Spacer(Modifier.width(DeckSpace.Sm))
        // タイトル+説明のテキストブロックは行高で合計40dp（LineTitle+LineDesc）に固定。
        // [#382] onTitleClick があるときだけタップ可能にする（行高で 40dp 確保済み）。
        Column(
            Modifier.weight(1f)
                .then(
                    if (onTitleClick != null) {
                        Modifier.clip(RoundedCornerShape(DeckRadius.Sm))
                            .clickable(onClickLabel = titleClickLabel, onClick = onTitleClick)
                    } else Modifier,
                ),
        ) {
            Text(columnDisplayTitle(title), color = DeckColors.Text, fontSize = DeckType.Sub, fontWeight = DeckWeight.Name,
                lineHeight = DeckType.LineTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(columnDisplaySubtitle(subtitle), color = DeckColors.Text3, fontSize = DeckType.Label,
                lineHeight = DeckType.LineDesc, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) {
            Spacer(Modifier.width(DeckSpace.Sm))
            trailing()
        }
        if (menu != null) {
            // デッキカラム: ⋯ に集約（移動 ◀▶ / フィルター編集 / 削除）。
            ColumnMenuButton(menu)
        } else {
            if (overflow.isNotEmpty()) HeaderOverflowButton(overflow)
            // pin/close は callback が渡されたときだけ表示（pane では非表示にできる）。
            if (onPin != null) {
                HeaderIconButton(Icons.Outlined.PushPin, if (pinned) stringResource(Res.string.col_unpin) else stringResource(Res.string.col_pin),
                    tint = if (pinned) DeckColors.Zap else DeckColors.Text3, onClick = onPin)
            }
            if (pinned && onPin != null) {
                HeaderIconButton(Icons.Outlined.DragIndicator, stringResource(Res.string.col_reorder), DeckColors.Text3, onClick = null)
            } else if (onClose != null) {
                HeaderIconButton(Icons.Outlined.Close, stringResource(Res.string.col_close), DeckColors.Text3, onClick = onClose)
            }
        }
    }
}

/** ⋯ ボタンとそのドロップダウン（移動 ｜◀｜▶｜ / フィルターを編集 / カラムを削除）。 */
@Composable
// [#324] シングルカラム表示ではタブからも開くため internal。
internal fun ColumnMenuButton(menu: ColumnMenuActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        HeaderIconButton(Icons.Outlined.MoreHoriz, stringResource(Res.string.col_menu), DeckColors.Text3, onClick = { open = true })
        DeckDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // 移動: 1行に ◀▶ を並べる（端では該当方向を無効化）。
            Row(
                Modifier.padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(Res.string.col_move), color = DeckColors.Text, fontSize = DeckType.Sub)
                Spacer(Modifier.width(DeckSpace.Lg))
                MoveArrow(Icons.Outlined.ChevronLeft, stringResource(Res.string.col_move_left), enabled = menu.canMoveLeft) {
                    menu.onMoveLeft()
                }
                Spacer(Modifier.width(DeckSpace.Sm))
                MoveArrow(Icons.Outlined.ChevronRight, stringResource(Res.string.col_move_right), enabled = menu.canMoveRight) {
                    menu.onMoveRight()
                }
            }
            menu.onEdit?.let { edit ->
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.col_edit_filter)) },
                    leadingIcon = { Icon(Icons.Outlined.Tune, null, modifier = Modifier.size(DeckDimens.IconMd)) },
                    onClick = { open = false; edit() },
                )
            }
            menu.extraItems.forEach { item -> HeaderMenuDropdownItem(item) { open = false } }
            // コンテンツフィルター: ミュート中の投稿を一括で表示/非表示（目アイコン）。
            if (menu.mutedRevealed != null && menu.onToggleMuted != null) {
                val revealed = menu.mutedRevealed
                DropdownMenuItem(
                    text = { Text(if (revealed) stringResource(Res.string.col_hide_muted) else stringResource(Res.string.col_show_muted)) },
                    leadingIcon = {
                        Icon(
                            if (revealed) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility,
                            null, modifier = Modifier.size(DeckDimens.IconMd),
                        )
                    },
                    onClick = { open = false; menu.onToggleMuted.invoke() },
                )
            }
            // [#970] DM カラム: フォローしていない人の DM（その他）も出すか。トグルしてもメニューは閉じない。
            if (menu.dmShowOthers != null && menu.onToggleDmShowOthers != null) {
                val shown = menu.dmShowOthers
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.col_dm_show_others), color = if (shown) DeckColors.Text else DeckColors.Text3) },
                    leadingIcon = {
                        Icon(
                            if (shown) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null,
                            tint = if (shown) DeckColors.Text else DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
                        )
                    },
                    onClick = { menu.onToggleDmShowOthers.invoke() },
                )
            }
            // [#1067] 通知カラム: 「フォロー中のみ」。トグルしてもメニューは閉じない。
            if (menu.notifFollowingOnly != null && menu.onToggleNotifFollowingOnly != null) {
                val on = menu.notifFollowingOnly
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.notif_following_only), color = if (on) DeckColors.Text else DeckColors.Text3) },
                    leadingIcon = {
                        Icon(
                            if (on) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null,
                            tint = if (on) DeckColors.Text else DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
                        )
                    },
                    onClick = { menu.onToggleNotifFollowingOnly.invoke() },
                )
            }
            // フォロー中カラム: 通知系（自分への反応/自分のリアクション）を種別ごとに表示/非表示。
            // タップしてもメニューは閉じない（連続でトグルできるように）。
            if (menu.hiddenCategories != null && menu.onToggleCategory != null) {
                HorizontalDivider(color = DeckColors.Border)
                Text(
                    stringResource(Res.string.col_mix_categories),
                    color = DeckColors.Text3, fontSize = DeckType.Label,
                    modifier = Modifier.padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs),
                )
                FeedCategoryItem(stringResource(Res.string.cat_reactions_to_me), FeedNoticeCategory.REACTIONS, menu.hiddenCategories, menu.onToggleCategory)
                FeedCategoryItem(stringResource(Res.string.cat_replies_to_me), FeedNoticeCategory.REPLIES, menu.hiddenCategories, menu.onToggleCategory)
                FeedCategoryItem(stringResource(Res.string.cat_reposts_of_me), FeedNoticeCategory.REPOSTS, menu.hiddenCategories, menu.onToggleCategory)
                FeedCategoryItem(stringResource(Res.string.cat_my_reactions), FeedNoticeCategory.MY_REACTIONS, menu.hiddenCategories, menu.onToggleCategory)
                FeedCategoryItem(stringResource(Res.string.cat_dms), FeedNoticeCategory.DMS, menu.hiddenCategories, menu.onToggleCategory)
                // [#793] フォロー中の人（と自分）のパブリックチャットの発言。既定は表示。
                FeedCategoryItem(stringResource(Res.string.cat_public_chat), FeedNoticeCategory.CHAT, menu.hiddenCategories, menu.onToggleCategory)
                HorizontalDivider(color = DeckColors.Border)
            }
            // [#772] ステータスカラム: 表示する種類（すべて / Now Playing / ステータス）。幅と同じくメニューを閉じない。
            menu.onSetStatusType?.let { onSet ->
                HorizontalDivider(color = DeckColors.Border)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(Res.string.status_filter), color = DeckColors.Text3, fontSize = DeckType.Label, modifier = Modifier.weight(1f))
                    StatusTypeChip(stringResource(Res.string.status_filter_all), null, menu.statusType, onSet)
                    Spacer(Modifier.width(DeckSpace.Xs))
                    StatusTypeChip(stringResource(Res.string.status_type_music), UserStatuses.Type.MUSIC, menu.statusType, onSet)
                    Spacer(Modifier.width(DeckSpace.Xs))
                    StatusTypeChip(stringResource(Res.string.status_type_general), UserStatuses.Type.GENERAL, menu.statusType, onSet)
                }
            }
            // [#10] カラム幅（S/M/L）。タップしてもメニューは閉じない。
            if (menu.columnWidth != null && menu.onSetWidth != null) {
                HorizontalDivider(color = DeckColors.Border)
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(stringResource(Res.string.col_width), color = DeckColors.Text3, fontSize = DeckType.Label, modifier = Modifier.weight(1f))
                    WidthChip(stringResource(Res.string.width_narrow), "S", menu.columnWidth, menu.onSetWidth)
                    Spacer(Modifier.width(DeckSpace.Xs))
                    WidthChip(stringResource(Res.string.width_default), "M", menu.columnWidth, menu.onSetWidth)
                    Spacer(Modifier.width(DeckSpace.Xs))
                    WidthChip(stringResource(Res.string.width_wide), "L", menu.columnWidth, menu.onSetWidth)
                }
                HorizontalDivider(color = DeckColors.Border)
            }
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.col_delete), color = DeckColors.Warn) },
                leadingIcon = { Icon(Icons.Outlined.Close, null, tint = DeckColors.Warn, modifier = Modifier.size(DeckDimens.IconMd)) },
                onClick = { open = false; menu.onDelete() },
            )
        }
    }
}

/** [#421] デッキの外のヘッダの ⋯（[HeaderMenuItem] だけを並べる）。 */
@Composable
private fun HeaderOverflowButton(items: List<HeaderMenuItem>) {
    var open by remember { mutableStateOf(false) }
    Box {
        HeaderIconButton(Icons.Outlined.MoreHoriz, stringResource(Res.string.col_menu), DeckColors.Text3, onClick = { open = true })
        DeckDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            items.forEach { item -> HeaderMenuDropdownItem(item) { open = false } }
        }
    }
}

@Composable
private fun HeaderMenuDropdownItem(item: HeaderMenuItem, close: () -> Unit) {
    DropdownMenuItem(
        text = { Text(item.label) },
        leadingIcon = { Icon(item.icon, null, modifier = Modifier.size(DeckDimens.IconMd)) },
        enabled = item.enabled,
        onClick = { close(); item.onClick() },
    )
}

/** [#772] ステータスカラムの「表示」の選択チップ（幅のチップと同じ見た目）。 */
@Composable
private fun StatusTypeChip(label: String, type: UserStatuses.Type?, current: UserStatuses.Type?, onSet: (UserStatuses.Type?) -> Unit) {
    val selected = current == type
    Text(
        label,
        color = if (selected) DeckColors.Text else DeckColors.Text3, fontSize = DeckType.Label,
        modifier = Modifier.clip(RoundedCornerShape(DeckRadius.Sm))
            .background(if (selected) DeckColors.AccentWeak else DeckColors.Surface2)
            .clickable { onSet(type) }
            .padding(horizontal = DeckSpace.Sm, vertical = DeckSpace.Xs),
    )
}

/** [#10] カラム幅の選択チップ（S/M/L）。選択中はアクセント背景。タップしてもメニューは閉じない。 */
@Composable
private fun WidthChip(label: String, size: String, current: String, onSet: (String) -> Unit) {
    val selected = current == size || (current.isBlank() && size == "M")
    Text(
        label,
        color = if (selected) DeckColors.Text else DeckColors.Text3, fontSize = DeckType.Label,
        modifier = Modifier.clip(RoundedCornerShape(DeckRadius.Sm))
            .background(if (selected) DeckColors.AccentWeak else DeckColors.Surface2)
            .clickable { onSet(size) }
            .padding(horizontal = DeckSpace.Sm, vertical = DeckSpace.Xs),
    )
}

/** [M18] 通知系カテゴリの表示トグル項目（チェック=表示中）。タップしてもメニューは閉じない。 */
@Composable
private fun FeedCategoryItem(
    label: String,
    category: FeedNoticeCategory,
    hidden: Set<FeedNoticeCategory>,
    onToggle: (FeedNoticeCategory) -> Unit,
) {
    val shown = category !in hidden
    DropdownMenuItem(
        text = { Text(label, color = if (shown) DeckColors.Text else DeckColors.Text3) },
        leadingIcon = {
            Icon(
                if (shown) Icons.Outlined.CheckBox else Icons.Outlined.CheckBoxOutlineBlank, null,
                tint = if (shown) DeckColors.Text else DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
            )
        },
        onClick = { onToggle(category) },
    )
}

/** メニュー内の ◀/▶（32dp 実タップ領域・Surface2 の面・無効時は沈める）。 */
@Composable
private fun MoveArrow(icon: ImageVector, cd: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(DeckDimens.TouchTargetXs).clip(RoundedCornerShape(DeckRadius.Sm))
            .background(if (enabled) DeckColors.Surface2 else DeckColors.Surface)
            .let { if (enabled) it.clickable(onClick = onClick) else it },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, cd, tint = if (enabled) DeckColors.Text else DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconLg)) }
}

/**
 * ヘッダー共通の「←戻る」。**全画面この1実装に統一**（画面ごとの独自実装は禁止）。
 * 2ペイン/単体画面のどちらのヘッダーでもそのまま置ける（40dp 実タップ領域 + IconLg）。
 */
@Composable
fun HeaderBackButton(onClick: () -> Unit, tint: Color = DeckColors.Text) {
    Box(
        Modifier.size(DeckDimens.TouchTargetSm).clip(RoundedCornerShape(DeckRadius.Sm)).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, stringResource(Res.string.common_back), tint = tint, modifier = Modifier.size(DeckDimens.IconLg)) }
}

/** ヘッダー共通のアイコンアクション（閉じる/ピン/並べ替え等）。40dp 実タップ領域 + IconSm。 */
@Composable
fun HeaderIconButton(icon: ImageVector, cd: String, tint: Color, onClick: (() -> Unit)?) {
    Box(
        Modifier.size(DeckDimens.TouchTargetSm).clip(RoundedCornerShape(DeckRadius.Sm))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, cd, tint = tint, modifier = Modifier.size(DeckDimens.IconSm)) }
}

/** オフライン状態バナー（控えめ・操作はブロックしない）。 */
@Composable
fun OfflineBanner(pendingCount: Int) {
    Box(Modifier.fillMaxWidth().padding(DeckSpace.Md, DeckSpace.Sm)) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Sm))
                .background(DeckColors.Zap.copy(alpha = 0.1f)).padding(DeckSpace.Md, DeckSpace.Sm)
        ) {
            Text(stringResource(Res.string.offline_banner_fmt, pendingCount),
                color = DeckColors.Zap, fontSize = DeckType.Label)
        }
    }
}
