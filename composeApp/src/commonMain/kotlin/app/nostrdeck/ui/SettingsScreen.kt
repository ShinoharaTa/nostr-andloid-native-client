package app.nostrdeck.ui

import app.nostrdeck.model.ProfileEdit
import app.nostrdeck.model.UploadProtocol
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.MailOutline
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Tag
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.CloudUpload
import androidx.compose.material.icons.outlined.RecordVoiceOver
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nostrdeck.crypto.Nip19
import app.nostrdeck.crypto.hexToBytes
import app.nostrdeck.crypto.toHex
import app.nostrdeck.model.AuthPolicy
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.layout.ContentScale
import app.nostrdeck.data.SampleData
import app.nostrdeck.signer.ExternalSignerHost
import app.nostrdeck.signer.Nip46Manager
import app.nostrdeck.signer.NosskeyHost
import app.nostrdeck.signer.SignerCap
import app.nostrdeck.signer.SignerMethod
import app.nostrdeck.signer.SignerProvider
import app.nostrdeck.signer.nostrConnectRelayChoices
import app.nostrdeck.signer.parseBunkerUri
import app.nostrdeck.signer.parseNostrConnectRelay
import app.nostrdeck.nostr.RelayUrl
import app.nostrdeck.model.nfkc
import app.nostrdeck.state.DeckState
import app.nostrdeck.state.NavDest
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.embed_ogp
import nostr_deck_client.composeapp.generated.resources.embed_ogp_images
import nostr_deck_client.composeapp.generated.resources.embed_section
import nostr_deck_client.composeapp.generated.resources.embed_section_desc
import nostr_deck_client.composeapp.generated.resources.embed_spotify
import nostr_deck_client.composeapp.generated.resources.embed_video
import nostr_deck_client.composeapp.generated.resources.embed_hide_carded_urls
import nostr_deck_client.composeapp.generated.resources.embed_youtube
import nostr_deck_client.composeapp.generated.resources.group_app
import nostr_deck_client.composeapp.generated.resources.group_nostr
import nostr_deck_client.composeapp.generated.resources.section_about
import nostr_deck_client.composeapp.generated.resources.account_delete
import nostr_deck_client.composeapp.generated.resources.account_delete_confirm
import nostr_deck_client.composeapp.generated.resources.account_delete_text
import nostr_deck_client.composeapp.generated.resources.account_delete_title
import nostr_deck_client.composeapp.generated.resources.account_delete_type_hint
import nostr_deck_client.composeapp.generated.resources.account_deleted_toast
import nostr_deck_client.composeapp.generated.resources.account_deleting
import nostr_deck_client.composeapp.generated.resources.about_open_web_sub
import nostr_deck_client.composeapp.generated.resources.about_privacy
import nostr_deck_client.composeapp.generated.resources.about_terms
import nostr_deck_client.composeapp.generated.resources.section_licenses
import nostr_deck_client.composeapp.generated.resources.licenses_open_sub
import nostr_deck_client.composeapp.generated.resources.section_account
import nostr_deck_client.composeapp.generated.resources.section_appearance
import nostr_deck_client.composeapp.generated.resources.section_bookmarks
import nostr_deck_client.composeapp.generated.resources.section_data
import nostr_deck_client.composeapp.generated.resources.section_dm_relays
import nostr_deck_client.composeapp.generated.resources.section_favs
import nostr_deck_client.composeapp.generated.resources.section_media
import nostr_deck_client.composeapp.generated.resources.section_wallet
import nostr_deck_client.composeapp.generated.resources.nwc_title
import nostr_deck_client.composeapp.generated.resources.nwc_desc
import nostr_deck_client.composeapp.generated.resources.nwc_hint
import nostr_deck_client.composeapp.generated.resources.nwc_connect
import nostr_deck_client.composeapp.generated.resources.nwc_connected
import nostr_deck_client.composeapp.generated.resources.nwc_disconnect
import nostr_deck_client.composeapp.generated.resources.nwc_disconnect_confirm_title
import nostr_deck_client.composeapp.generated.resources.nwc_disconnect_confirm_text
import nostr_deck_client.composeapp.generated.resources.nwc_methods_fmt
import nostr_deck_client.composeapp.generated.resources.zap_wallet_title
import nostr_deck_client.composeapp.generated.resources.zap_wallet_desc
import nostr_deck_client.composeapp.generated.resources.zap_wallet_system
import nostr_deck_client.composeapp.generated.resources.common_paste
import nostr_deck_client.composeapp.generated.resources.common_saving
import nostr_deck_client.composeapp.generated.resources.section_mute
import nostr_deck_client.composeapp.generated.resources.section_reaction
import nostr_deck_client.composeapp.generated.resources.section_relays
import nostr_deck_client.composeapp.generated.resources.section_signer
import nostr_deck_client.composeapp.generated.resources.settings_title
import nostr_deck_client.composeapp.generated.resources.text_scale_desc
import nostr_deck_client.composeapp.generated.resources.text_scale_large
import nostr_deck_client.composeapp.generated.resources.text_scale_medium
import nostr_deck_client.composeapp.generated.resources.text_scale_small
import nostr_deck_client.composeapp.generated.resources.text_scale_title
import nostr_deck_client.composeapp.generated.resources.theme_dark
import nostr_deck_client.composeapp.generated.resources.theme_light
import nostr_deck_client.composeapp.generated.resources.theme_system
import nostr_deck_client.composeapp.generated.resources.theme_title
import nostr_deck_client.composeapp.generated.resources.ui_scale_desc
import nostr_deck_client.composeapp.generated.resources.ui_scale_large
import nostr_deck_client.composeapp.generated.resources.ui_scale_medium
import nostr_deck_client.composeapp.generated.resources.ui_scale_small
import nostr_deck_client.composeapp.generated.resources.ui_scale_title
import nostr_deck_client.composeapp.generated.resources.*
import org.jetbrains.compose.resources.StringResource
import app.nostrdeck.i18n.getString
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.model.NoteAccentStyle
import app.nostrdeck.model.NoteAccentKind
import androidx.compose.ui.graphics.Color
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight

/**
 * 設定（Android 大画面踏襲）。list-detail 2ペイン：左=メニュー / 右=内容。
 * Expanded では先頭セクションを既定表示。
 * [#806] 一覧に並ぶのはアプリの設定だけ。Nostr の設定（ミュート・リレー等）は自分のアイコンのメニュー（AccountMenu）から
 * [DeckState.openSettingsSection] で右ペイン（Compact は単独の画面）へ直接入る。
 */
@Composable
fun SettingsScreen(state: DeckState, isCompact: Boolean) {
    val sections = SampleData.settingsSectionIds
    val selectedId = state.settingsSection ?: if (!isCompact) sections.first() else null
    val onSelect: (String) -> Unit = { id -> state.settingsSection = id }

    TwoPane(
        isCompact = isCompact,
        showDetail = state.settingsSection != null,
        list = { SettingsMenu(selectedId, onSelect) },
        detail = {
            if (selectedId == null) DetailPlaceholder(stringResource(Res.string.placeholder_select_menu))
            // Compact はタイトル横に ← を出して戻る（Expanded は2ペインなので不要）。
            // [#806] 一覧から開いた節は一覧へ、メニューから開いた節はメニューを開く前の画面へ。
            else SettingsContent(selectedId, state, onBack = if (isCompact) ({ state.closeSettingsSection() }) else null)
        },
        listWidth = 280,
    )
}

// [#28] メニューを「ランチャー(パレット)」化。設定はグループ化。
// [#149] ラベルは文字列リソース（既定=英語 / values-ja=日本語）。
private data class SItem(val id: String, val label: StringResource, val icon: ImageVector)

// グループ化した設定。
// [#806] 「よく使う」（プロフィール・DM・ふぁぼ・ブックマーク・ミュート）は自分のアイコンのメニュー（AccountMenu）へ移し、
// ここには並べない。絵文字・ハッシュタグ・リレーはメニューにもあるが、設定としてここにも並べる。
// 並びは SampleData.settingsSectionIds と同じ。
private val paletteGroups = listOf(
    Res.string.group_nostr to listOf(
        SItem("account", Res.string.section_account, Icons.Outlined.Edit),
        SItem("emoji", Res.string.section_emoji, Icons.Outlined.Mood),
        SItem("hashtags", Res.string.section_hashtags, Icons.Outlined.Tag),
        SItem("relays", Res.string.section_relays, Icons.Outlined.Cloud),
        SItem("dmrelays", Res.string.section_dm_relays, Icons.Outlined.MailOutline),
        SItem("media", Res.string.section_media, Icons.Outlined.CloudUpload),
        SItem("wallet", Res.string.section_wallet, Icons.Outlined.Bolt),
        SItem("signer", Res.string.section_signer, Icons.Outlined.Key),
    ),
    Res.string.group_app to listOf(
        SItem("appearance", Res.string.section_appearance, Icons.Outlined.Visibility),
        SItem("reaction", Res.string.section_reaction, Icons.Outlined.FavoriteBorder),
        SItem("speech", Res.string.section_speech, Icons.Outlined.RecordVoiceOver),   // [#948]
        SItem("data", Res.string.section_data, Icons.Outlined.Storage),
        SItem("about", Res.string.section_about, Icons.Outlined.Info),
    ),
)

/** [#806] 設定の一覧に並ぶ節の id（表示順）。 */
internal val settingsPaletteIds: List<String>
    get() = paletteGroups.flatMap { (_, rows) -> rows.map { it.id } }

@Composable
private fun SettingsMenu(selectedId: String?, onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxSize().background(DeckColors.Surface)) {
        Row(Modifier.fillMaxWidth().padding(DeckSpace.Md, DeckSpace.Md)) {
            TitleText(stringResource(Res.string.settings_title))
        }
        HorizontalDivider(color = DeckColors.Border)
        LazyColumn(Modifier.fillMaxSize().padding(bottom = DeckSpace.Xl)) {
            paletteGroups.forEach { (title, rows) ->
                item { PaletteGroupHeader(stringResource(title)) }
                items(rows, key = { it.id }) { PaletteRow(it, selectedId, onSelect) }
            }
        }
    }
}

@Composable
private fun PaletteGroupHeader(title: String) {
    Text(
        title, color = DeckColors.Text3, fontSize = DeckType.Label,
        modifier = Modifier.padding(horizontal = DeckSpace.Md).padding(top = DeckSpace.Md, bottom = DeckSpace.Xs),
    )
}

@Composable
private fun PaletteRow(item: SItem, selectedId: String?, onSelect: (String) -> Unit) {
    val active = item.id == selectedId
    Row(
        Modifier.fillMaxWidth()
            .background(if (active) DeckColors.AccentWeak else DeckColors.Surface)
            .clickable { onSelect(item.id) }.padding(DeckSpace.Lg, DeckSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(item.icon, null, tint = if (active) DeckColors.Accent else DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd))
        Spacer(Modifier.width(DeckSpace.Md))
        Text(
            stringResource(item.label),
            color = if (active) DeckColors.Accent else DeckColors.Text, fontSize = DeckType.Sub,
            fontWeight = if (active) DeckWeight.Strong else DeckWeight.Body,
        )
    }
}

@Composable
private fun SettingsContent(sectionId: String, state: DeckState, onBack: (() -> Unit)? = null) {
    // [#149] セクションタイトルは文字列リソースから解決（SampleData のラベルは廃止予定）。
    val title = sectionTitle(sectionId)
    Column(Modifier.fillMaxSize().background(DeckColors.Bg).padding(DeckSpace.Lg)) {
        // タイトル横に ← を置いて一覧へ戻る（Compact のみ。自然な単一ヘッダー）。
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) {
                HeaderBackButton(onClick = onBack)
                Spacer(Modifier.size(DeckSpace.Sm))
            }
            Text(title, color = DeckColors.Text, fontSize = DeckType.Emoji, fontWeight = DeckWeight.Strong)
        }
        Spacer(Modifier.size(DeckSpace.Md))
        // 一覧系（自前 LazyColumn を持つ）以外は、セクション全体をスクロール可能にする。
        // 「ログイン方法」等のフォームが画面に収まらず操作できない問題の解消（全セクション既定でスクロール）。
        // dmrelays は #74 で LazyColumn → Column(forEach) にしたため、既定スクロール側に移した。
        // media は #269 でサーバ一覧をモーダル内 Column(forEach) にしたため、既定スクロール側に移した。
        // 右ペインは「はみ出したらスクロール」が既定。自前の全画面リストを持つものだけ例外（[#840] licenses も）。
        val selfScroll = sectionId in setOf("favs", "bookmarks", "mute", "licenses")
        val contentMod = Modifier.weight(1f).fillMaxWidth()
            .let { if (selfScroll) it else it.verticalScroll(rememberScrollState()) }
        Column(contentMod) {
            when (sectionId) {
                "account" -> AccountSettings()
                "signer" -> SignerSettings(state)
                "relays" -> RelaySettings()
                "mute" -> MuteSettings()
                "favs" -> FavsSettings(state)
                "bookmarks" -> BookmarkSettings(state)
                "dmrelays" -> DmRelaySettings()
                "reaction" -> ReactionSettings()
                "emoji" -> EmojiEditorSettings()
                "hashtags" -> HashtagSettings()   // [#393]
                "media" -> MediaSettings()
                "wallet" -> WalletSettings()
                "data" -> DataSettings()
                "appearance" -> AppearanceSettings()
                "speech" -> SpeechSettings()   // [#948]
                "about" -> AboutSettings(state)   // [#840]
                "licenses" -> LicensesScreen()     // [#840] 「このアプリについて」から開く（一覧には並べない）
                else -> Text(stringResource(Res.string.section_unimplemented), color = DeckColors.Text3, fontSize = DeckType.Sub)
            }
        }
    }
}

/**
 * [#840] このアプリについて。オープンソースライセンス（[LicensesScreen]）への導線と、
 * [#951] 利用規約・プライバシーポリシー（Web ページ）へのリンク。
 * ライセンスは設定の一覧に並ばない節 "licenses" として右ペイン（Compact は単独の画面）に開く。
 */
@Composable
private fun AboutSettings(state: DeckState) {
    val uri = LocalUriHandler.current
    listOf(
        Res.string.about_terms to TERMS_URL,
        Res.string.about_privacy to PRIVACY_POLICY_URL,
    ).forEach { (label, url) ->
        SettingsNavRow(
            label = stringResource(label),
            sublabel = stringResource(Res.string.about_open_web_sub),
            leading = {
                Icon(
                    Icons.Outlined.Description, contentDescription = null,
                    tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
                )
            },
            onClick = { uri.openUri(url) },
        )
        Spacer(Modifier.size(DeckSpace.Sm))
    }
    SettingsNavRow(
        label = stringResource(Res.string.section_licenses),
        sublabel = stringResource(Res.string.licenses_open_sub),
        leading = {
            Icon(
                Icons.Outlined.Description, contentDescription = null,
                tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
            )
        },
        onClick = { state.settingsSection = "licenses" },
    )
}

/**
 * [M11][#269] メディア（アップロード）設定。目的の違う「アップロード先サーバー」と
 * 「アップロード時の圧縮」を別モーダルに分離し、設定画面には導線行だけを置く
 * （テーマ設定 #267 と同じパターン）。現在値はサブラベルで一覧できる。
 */
@Composable
private fun MediaSettings() {
    val repo = LocalRepository.current
    if (repo == null) {
        Text(stringResource(Res.string.media_unavailable), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    val servers by repo.mediaServersFlow().collectAsState(emptyList())
    val imgPrefs by repo.imageCompressionFlow().collectAsState()
    val vPrefs by repo.videoCompressionFlow().collectAsState()
    var showServers by remember { mutableStateOf(false) }
    var showCompress by remember { mutableStateOf(false) }

    // [#872] 選択中の送信先は「名前 · 方式」で出す。
    val selected = servers.firstOrNull { it.enabled != 0L }
    SettingsNavRow(
        label = stringResource(Res.string.media_servers_open),
        sublabel = selected?.let { "${uploadServerName(it.url)} · ${UploadProtocol.of(it.protocol).label}" }
            ?: stringResource(Res.string.media_no_server),
        leading = {
            Icon(
                Icons.Outlined.CloudUpload, contentDescription = null,
                tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
            )
        },
        onClick = { showServers = true },
    )
    Spacer(Modifier.size(DeckSpace.Sm))
    var compressSub = stringResource(
        Res.string.media_compress_sub_fmt,
        imgPrefs.lowMaxDim.toString(), imgPrefs.midMaxDim.toString(), imgPrefs.quality.toString(),
    )
    if (videoCompressionSupported) {
        compressSub += " " + stringResource(
            Res.string.video_compress_sub_fmt,
            vPrefs.lowHeight.toString(), vPrefs.midHeight.toString(),
        )
    }
    SettingsNavRow(
        label = stringResource(Res.string.media_compress_open),
        sublabel = compressSub,
        leading = {
            Icon(
                Icons.Outlined.Tune, contentDescription = null,
                tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
            )
        },
        onClick = { showCompress = true },
    )

    if (showServers) MediaServersSheet(repo, onDismiss = { showServers = false })
    if (showCompress) MediaCompressionSheet(repo, onDismiss = { showCompress = false })
}

/**
 * [#269] 設定モーダルの共通スキャフォールド。タイトル + ×（明示的に閉じる）を持ち、
 * 中身がはみ出したらモーダル内でスクロールする。高さは中身に合わせる（空白で埋めない）。
 * [#284] ボトムシート→Dialog ベース（[AppModalSheet]）へ。ドラッグとスクロールの競合を無くす。
 */
@Composable
private fun SettingsSheet(title: String, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    AppModalSheet(title = title, onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()),
        ) {
            content()
            Spacer(Modifier.size(DeckSpace.Xl))
        }
    }
}

/**
 * [M11][#269] アップロード先サーバーのモーダル。追加・選択・削除・候補。
 * シート自体がスクロールするため一覧は Column(forEach)（件数は少ない）。
 * [#872] 方式（NIP-96 / Blossom）をバッジで出し、手で足すときは方式を選ぶ。候補も方式で分ける。
 */
@Composable
private fun MediaServersSheet(repo: app.nostrdeck.data.EventRepository, onDismiss: () -> Unit) {
    val servers by repo.mediaServersFlow().collectAsState(emptyList())
    var input by remember { mutableStateOf("") }
    var inputProtocol by remember { mutableStateOf(UploadProtocol.NIP96) }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    var showMediaPresets by remember { mutableStateOf(false) }

    SettingsSheet(title = stringResource(Res.string.media_servers_title), onDismiss = onDismiss) {
        Text(
            stringResource(Res.string.media_servers_desc),
            color = DeckColors.Text3, fontSize = DeckType.Label,
        )
        Spacer(Modifier.size(DeckSpace.Md))

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            DeckTextField(
                value = input, onValueChange = { input = it },
                placeholder = "https://…", modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.size(DeckSpace.Sm))
            DeckButton(
                stringResource(Res.string.common_add),
                onClick = { repo.addMediaServer(input, inputProtocol); input = "" },
                enabled = input.isNotBlank(),
            )
        }
        Spacer(Modifier.size(DeckSpace.Sm))
        // [#872] 手で足すサーバーの方式。
        Row(verticalAlignment = Alignment.CenterVertically) {
            HintText(stringResource(Res.string.media_add_protocol))
            UploadProtocol.entries.forEach { p ->
                Spacer(Modifier.size(DeckSpace.Sm))
                val on = p == inputProtocol
                Text(
                    p.label,
                    color = if (on) DeckColors.Bg else DeckColors.Text2, fontSize = DeckType.Label,
                    modifier = Modifier.clip(RoundedCornerShape(DeckRadius.Full))
                        .background(if (on) DeckColors.Accent else DeckColors.Surface2)
                        .clickable { inputProtocol = p }
                        .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs),
                )
            }
        }

        Spacer(Modifier.size(DeckSpace.Md))
        HorizontalDivider(color = DeckColors.Border)

        // アップロード先は1つだけ選ぶ（ラジオ）。選択したサーバのみ有効化し、他は無効に落とす。
        // 旧データで複数 enabled の場合は「最初の有効サーバ」を選択中として表示
        // （アップロードは有効サーバを上から試す＝先頭が実際の送信先なので表示と実態が一致）。
        val selectedUrl = servers.firstOrNull { it.enabled != 0L }?.url
        servers.forEach { s ->
            val selected = s.url == selectedUrl
            Row(
                Modifier.fillMaxWidth()
                    .clickable { servers.forEach { o -> repo.setMediaServerEnabled(o.url, o.url == s.url) } }
                    .padding(vertical = DeckSpace.Sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(
                    selected = selected,
                    onClick = { servers.forEach { o -> repo.setMediaServerEnabled(o.url, o.url == s.url) } },
                    colors = RadioButtonDefaults.colors(
                        selectedColor = DeckColors.Accent,
                        unselectedColor = DeckColors.Text3,
                    ),
                )
                // [#872] 名前とバッジは左に寄せ、削除は行の右端にそろえる（名前の長さで位置が動かないように）。
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(uploadServerName(s.url), color = DeckColors.Text, fontSize = DeckType.Sub,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.size(DeckSpace.Sm))
                    UploadProtocolBadge(UploadProtocol.of(s.protocol))
                }
                DeckTextButton(stringResource(Res.string.common_delete), color = DeckColors.Warn, onClick = { confirmRemove = s.url })
            }
            HorizontalDivider(color = DeckColors.Border)
        }

        // [#relay-recs] 候補は一覧の「下」に折りたたみで（リレー設定と体裁を揃える）。
        Spacer(Modifier.size(DeckSpace.Md))
        DeckTextButton(
            if (showMediaPresets) stringResource(Res.string.recs_close) else stringResource(Res.string.recs_open),
            onClick = { showMediaPresets = !showMediaPresets },
        )
        if (showMediaPresets) {
            Spacer(Modifier.size(DeckSpace.Sm))
            val registeredMedia = servers.map { normalizePresetUrl(it.url) }.toSet()
            PresetPicker(MEDIA_PRESETS, registeredMedia, onAdd = { repo.addMediaServer(it.url, it.protocol ?: UploadProtocol.NIP96) })
        }
    }

    // 削除は破壊的操作なので確認を挟む。
    confirmRemove?.let { url ->
        DeckConfirmDialog(
            title = stringResource(Res.string.media_delete_title),
            text = url,
            confirmLabel = stringResource(Res.string.common_delete_confirm), destructive = true,
            onConfirm = { repo.removeMediaServer(url); confirmRemove = null },
            onDismiss = { confirmRemove = null },
        )
    }
}

/** [#247][#269] アップロード時の圧縮（画像/動画）のモーダル。 */
@Composable
private fun MediaCompressionSheet(repo: app.nostrdeck.data.EventRepository, onDismiss: () -> Unit) {
    SettingsSheet(title = stringResource(Res.string.img_compress_title), onDismiss = onDismiss) {
        ImageCompressionBlock(repo)
    }
}

/**
 * [#7] ウォレット接続（NWC / NIP-47）。接続文字列を登録すると Zap をアプリ内で完結できる。
 * 送金は毎回確認（ZapSheet 側でダイアログ）。secret は各OSのセキュア領域に保存される。
 */
@Composable
private fun WalletSettings() {
    val nwc by app.nostrdeck.wallet.NwcManager.stateFlow.collectAsState()
    val scope = rememberCoroutineScope()
    val paste = rememberClipboardPaste()
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }

    SectionCaption(stringResource(Res.string.nwc_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(stringResource(Res.string.nwc_desc), color = DeckColors.Text3, fontSize = DeckType.Label)
    Spacer(Modifier.size(DeckSpace.Md))

    val s = nwc
    if (s != null) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Md))
                .background(DeckColors.Surface2).padding(DeckSpace.Md),
        ) {
            Text(
                stringResource(Res.string.nwc_connected),
                color = DeckColors.Text, fontSize = DeckType.Sub, fontWeight = DeckWeight.Strong,
            )
            Spacer(Modifier.size(DeckSpace.Xs))
            HintText("relay: ${s.relayUrl}")
            HintText("wallet: ${s.walletPubkey.take(12)}…")
            s.lud16?.let { HintText("lud16: $it") }
            s.methods?.let { HintText(stringResource(Res.string.nwc_methods_fmt, it)) }
        }
        Spacer(Modifier.size(DeckSpace.Md))
        DeckGhostButton(stringResource(Res.string.nwc_disconnect), onClick = { confirmDisconnect = true })
    } else {
        DeckTextField(
            value = input, onValueChange = { input = it },
            placeholder = "nostr+walletconnect://…", modifier = Modifier.fillMaxWidth(),
        )
        error?.let {
            Spacer(Modifier.size(DeckSpace.Sm))
            Text(it, color = DeckColors.Warn, fontSize = DeckType.Label)
        }
        Spacer(Modifier.size(DeckSpace.Sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            DeckButton(
                if (busy) stringResource(Res.string.common_saving) else stringResource(Res.string.nwc_connect),
                enabled = input.isNotBlank() && !busy,
                onClick = {
                    busy = true; error = null
                    scope.launch {
                        runCatching { app.nostrdeck.wallet.NwcManager.connect(input.trim()) }
                            .onSuccess { input = "" }
                            .onFailure { error = it.message ?: "connect failed" }
                        busy = false
                    }
                },
            )
            Spacer(Modifier.size(DeckSpace.Sm))
            DeckGhostButton(stringResource(Res.string.common_paste), onClick = { paste()?.let { input = it.trim() } })
        }
        Spacer(Modifier.size(DeckSpace.Md))
        HintText(stringResource(Res.string.nwc_hint))
    }

    // [#993] iOS は Zap の請求書を開くウォレットを選ぶ（iOS にはアプリを選ぶ画面が無い）
    if (zapWalletChoiceSupported) {
        Spacer(Modifier.size(DeckSpace.Lg))
        ZapWalletChoice()
    }

    if (confirmDisconnect) {
        DeckConfirmDialog(
            title = stringResource(Res.string.nwc_disconnect_confirm_title),
            text = stringResource(Res.string.nwc_disconnect_confirm_text),
            confirmLabel = stringResource(Res.string.nwc_disconnect),
            destructive = true,
            onConfirm = { app.nostrdeck.wallet.NwcManager.disconnect(); confirmDisconnect = false },
            onDismiss = { confirmDisconnect = false },
        )
    }
}

/**
 * [#993] Zap の請求書を開くウォレット（iOS だけ）。NWC を使わないとき、ZapSheet がこのウォレットの URL で開く。
 * 一覧は [app.nostrdeck.wallet.ZapWallet]（Damus と同じ）。入っていないウォレットを選ぶと、Zap のときに
 * 「開けませんでした」と出て請求書をコピーできる。
 * [#1011] 先頭は「毎回選ぶ」（既定）。Zap のたびに、入っているウォレットから選ぶ。
 */
@Composable
private fun ZapWalletChoice() {
    val repo = LocalRepository.current ?: return
    val selected by repo.zapWalletFlow().collectAsState()
    SectionCaption(stringResource(Res.string.zap_wallet_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(stringResource(Res.string.zap_wallet_desc), color = DeckColors.Text3, fontSize = DeckType.Label)
    Spacer(Modifier.size(DeckSpace.Sm))
    val choices = listOf<app.nostrdeck.wallet.ZapWallet?>(null) + app.nostrdeck.wallet.ZapWallet.entries
    choices.forEach { w ->
        Row(
            Modifier.fillMaxWidth().clickable { repo.setZapWallet(w) }.padding(vertical = DeckSpace.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = w == selected,
                onClick = { repo.setZapWallet(w) },
                colors = RadioButtonDefaults.colors(
                    selectedColor = DeckColors.Accent,
                    unselectedColor = DeckColors.Text3,
                ),
            )
            Text(
                when (w) {
                    null -> stringResource(Res.string.zap_wallet_ask)
                    app.nostrdeck.wallet.ZapWallet.SYSTEM -> stringResource(Res.string.zap_wallet_system)
                    else -> w.displayName
                },
                color = DeckColors.Text, fontSize = DeckType.Sub,
            )
        }
    }
}

/**
 * [#247] 画像アップロード圧縮の設定。投稿の「低/中」プリセットの長辺pxと再エンコード品質を
 * 変更できる（「高」は常に原寸・無加工）。既定: 低=640px / 中=1200px / 品質=85%。
 * 保存時に範囲へクランプ（長辺128〜8192 / 品質30〜100）。
 */
@Composable
private fun ImageCompressionBlock(repo: app.nostrdeck.data.EventRepository) {
    val prefs by repo.imageCompressionFlow().collectAsState()
    val vPrefs by repo.videoCompressionFlow().collectAsState()
    var low by remember(prefs) { mutableStateOf(prefs.lowMaxDim.toString()) }
    var mid by remember(prefs) { mutableStateOf(prefs.midMaxDim.toString()) }
    var quality by remember(prefs) { mutableStateOf(prefs.quality.toString()) }
    var vLow by remember(vPrefs) { mutableStateOf(vPrefs.lowHeight.toString()) }
    var vMid by remember(vPrefs) { mutableStateOf(vPrefs.midHeight.toString()) }
    var saved by remember { mutableStateOf(false) }

    // [#269] 見出しはモーダル（MediaCompressionSheet）のタイトルが担うため、ここは説明から始める。
    Text(stringResource(Res.string.img_compress_desc), color = DeckColors.Text3, fontSize = DeckType.Label)
    // [#248] 動画（対応プラットフォームのみ表示: Android/iOS）。
    if (videoCompressionSupported) {
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(stringResource(Res.string.video_compress_desc), color = DeckColors.Text3, fontSize = DeckType.Label)
    }
    Spacer(Modifier.size(DeckSpace.Md))

    @Composable
    fun numField(label: String, value: String, onChange: (String) -> Unit) {
        Text(label, color = DeckColors.Text2, fontSize = DeckType.Label)
        Spacer(Modifier.size(DeckSpace.Xs))
        DeckTextField(
            value = value,
            onValueChange = { s -> onChange(s.filter { it.isDigit() }.take(4)); saved = false },
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Spacer(Modifier.size(DeckSpace.Sm))
    }
    numField(stringResource(Res.string.img_low_dim_label), low) { low = it }
    numField(stringResource(Res.string.img_mid_dim_label), mid) { mid = it }
    numField(stringResource(Res.string.img_quality_label), quality) { quality = it }
    // [#248] 動画の縦解像度（対応プラットフォームのみ）。
    if (videoCompressionSupported) {
        numField(stringResource(Res.string.video_low_h_label), vLow) { vLow = it }
        numField(stringResource(Res.string.video_mid_h_label), vMid) { vMid = it }
    }

    Row(verticalAlignment = Alignment.CenterVertically) {
        DeckButton(
            if (saved) stringResource(Res.string.saved_check) else stringResource(Res.string.common_save),
            onClick = {
                repo.setImageCompression(app.nostrdeck.model.ImageCompressionPrefs(
                    lowMaxDim = low.toIntOrNull() ?: app.nostrdeck.model.ImageCompressionPrefs.DEFAULT_LOW_DIM,
                    midMaxDim = mid.toIntOrNull() ?: app.nostrdeck.model.ImageCompressionPrefs.DEFAULT_MID_DIM,
                    quality = quality.toIntOrNull() ?: app.nostrdeck.model.ImageCompressionPrefs.DEFAULT_QUALITY,
                ))
                repo.setVideoCompression(app.nostrdeck.model.VideoCompressionPrefs(
                    lowHeight = vLow.toIntOrNull() ?: app.nostrdeck.model.VideoCompressionPrefs.DEFAULT_LOW_HEIGHT,
                    midHeight = vMid.toIntOrNull() ?: app.nostrdeck.model.VideoCompressionPrefs.DEFAULT_MID_HEIGHT,
                ))
                saved = true
            },
        )
        Spacer(Modifier.size(DeckSpace.Sm))
        DeckGhostButton(stringResource(Res.string.img_reset_defaults), onClick = {
            repo.setImageCompression(app.nostrdeck.model.ImageCompressionPrefs.DEFAULT)
            repo.setVideoCompression(app.nostrdeck.model.VideoCompressionPrefs.DEFAULT)
            saved = true
        })
    }
}

/**
 * [M14] ブックマーク一覧（NIP-51 kind:10003）。タップでスレッドを開く。
 * 追加/解除は各ノートの ⋯ メニューから。ここは閲覧と解除に絞る。
 */
@Composable
private fun FavsSettings(state: DeckState) {
    val repo = LocalRepository.current
    if (repo == null) {
        Text(stringResource(Res.string.favs_unavailable), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    // 自分がリアクション(kind:7)した対象ノートを新しい順で一覧。
    val notes = repo.favsFeed().collectAsState().value
        .mapNotNull { (it as? app.nostrdeck.model.FeedEntry.MyReaction)?.target }
        .distinctBy { it.event.id }
    if (notes.isEmpty()) {
        Text(stringResource(Res.string.favs_empty), color = DeckColors.Text3, fontSize = DeckType.Sub)
        Spacer(Modifier.size(DeckSpace.Xs))
        HintText(stringResource(Res.string.favs_hint))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(notes, key = { it.event.id }) { note ->
            NoteItem(
                note, onClick = { state.openThreadDetail(note.event.id) },
                onReply = { state.replyTo = note.event; state.showCompose = true },
                onQuote = { state.quoting = note.event; state.showCompose = true },
                onAuthorClick = { pk -> state.openProfile(pk) },
            )
            HorizontalDivider(color = DeckColors.Border)
        }
    }
}

@Composable
private fun BookmarkSettings(state: DeckState) {
    val repo = LocalRepository.current
    if (repo == null) {
        Text(stringResource(Res.string.bookmarks_unavailable), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    val notes by repo.bookmarkedNotesFlow().collectAsState(emptyList())
    val ids by repo.bookmarkIdsFlow().collectAsState()
    val scope = rememberCoroutineScope()

    if (ids.isEmpty()) {
        Text(stringResource(Res.string.bookmarks_empty), color = DeckColors.Text3, fontSize = DeckType.Sub)
        Spacer(Modifier.size(DeckSpace.Xs))
        HintText(stringResource(Res.string.bookmarks_hint))
        return
    }
    if (notes.isEmpty()) {
        Text(stringResource(Res.string.bookmarks_loading_fmt, ids.size), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(notes, key = { it.event.id }) { note ->
            NoteItem(
                note, onClick = { state.openThreadDetail(note.event.id) },
                onReply = { state.replyTo = note.event; state.showCompose = true },
                onQuote = { state.quoting = note.event; state.showCompose = true },
                onAuthorClick = { pk -> state.openProfile(pk) },
            )
            HorizontalDivider(color = DeckColors.Border)
        }
    }
}

/**
 * [M13] DMリレー（NIP-17 kind:10050）。ここに宣言したリレーへ相手から DM(gift wrap)が届く。
 * 未設定の場合は初回 DM 送信時に現在の受信リレーから自動で作成される。
 */
@Composable
private fun DmRelaySettings() {
    val repo = LocalRepository.current
    if (repo == null) {
        Text(stringResource(Res.string.dmrelay_unavailable), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    val relays by repo.myDmRelaysFlow().collectAsState(emptyList())
    val subscribed by repo.relaysFlow().collectAsState(emptyList())
    var input by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    SectionCaption(stringResource(Res.string.dmrelay_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.dmrelay_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        DeckTextField(value = input, onValueChange = { input = it }, placeholder = "wss://…", modifier = Modifier.weight(1f))
        Spacer(Modifier.size(DeckSpace.Sm))
        DeckButton(stringResource(Res.string.common_add), enabled = RelayUrl.isValid(input), onClick = {
            val next = (relays + RelayUrl.normalize(input)).distinct()
            scope.launch { repo.publishDmRelays(next) }
            input = ""
        })
    }
    if (RelayUrl.isInsecure(input)) InsecureRelayNote()   // [#822]
    Spacer(Modifier.size(DeckSpace.Md))
    HorizontalDivider(color = DeckColors.Border)

    if (relays.isEmpty()) {
        Spacer(Modifier.size(DeckSpace.Sm))
        Text(stringResource(Res.string.dmrelay_unset), color = DeckColors.Text3, fontSize = DeckType.Sub)
        val reads = subscribed.filter { it.read != 0L }.map { it.url }.take(4)
        if (reads.isNotEmpty()) {
            Spacer(Modifier.size(DeckSpace.Sm))
            DeckButton(stringResource(Res.string.dmrelay_create_from_reads), onClick = { scope.launch { repo.publishDmRelays(reads) } })
        }
    } else {
        Column(Modifier.fillMaxWidth()) {
            relays.forEach { url ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = DeckSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(url, color = DeckColors.Text, fontSize = DeckType.Sub, modifier = Modifier.weight(1f))
                    DeckTextButton(stringResource(Res.string.common_delete), color = DeckColors.Warn, onClick = {
                        scope.launch { repo.publishDmRelays(relays - url) }
                    })
                }
                HorizontalDivider(color = DeckColors.Border)
            }
        }
    }

    // [#74] 候補から追加: フォロー中の kind:10050 を集計して「実際に DM 受信に使われている」
    // リレーを提示する（リレー設定と同じ折りたたみ体裁）。静的フォールバックは置かない
    // （DM リレーは AUTH 等の適性が要り、未検証リストは危険なため）。
    var showRecs by remember { mutableStateOf(false) }
    var recs by remember { mutableStateOf<List<Pair<String, Int>>?>(null) }
    var recsLoading by remember { mutableStateOf(false) }
    Spacer(Modifier.size(DeckSpace.Md))
    DeckTextButton(
        if (showRecs) stringResource(Res.string.recs_close) else stringResource(Res.string.recs_open),
        onClick = {
            showRecs = !showRecs
            if (showRecs && recs == null && !recsLoading) {
                recsLoading = true
                scope.launch {
                    recs = runCatching { repo.fetchDmRelayRecommendations() }.getOrDefault(emptyList())
                    recsLoading = false
                }
            }
        },
    )
    if (showRecs) {
        Spacer(Modifier.size(DeckSpace.Sm))
        val registered = relays.map { normalizePresetUrl(it) }.toSet()
        when {
            recsLoading -> Text(stringResource(Res.string.dmrelay_recs_loading), color = DeckColors.Text3, fontSize = DeckType.Label)
            !recs.isNullOrEmpty() -> RecommendedRelayChips(
                recs!!, registered,
                onAdd = { url -> scope.launch { repo.publishDmRelays((relays + url).distinct()) } },
                title = stringResource(Res.string.dmrelay_recs_title),
            )
            else -> Text(
                stringResource(Res.string.dmrelay_recs_empty),
                color = DeckColors.Text3, fontSize = DeckType.Label,
            )
        }
    }
}

/**
 * [M18-#2] アカウント: 自分のプロフィール(kind:0)を編集・発行。
 * 既存の未知フィールドは保持し、標準フィールドだけ上書き（[EventRepository.publishProfile]）。
 * 画像(アイコン/バナー)は既存メディアアップロード基盤で差し替え。lud16 を入れると Zap を受け取れる。
 */
@Composable
private fun AccountSettings() {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    // [#171] 保存失敗（署名キャンセル/失敗・配信不可）をユーザーに知らせるためのトースト。
    val toast = rememberToaster()
    val saveFailedMsg = stringResource(Res.string.profile_save_failed)
    if (repo == null) {
        Text(stringResource(Res.string.account_edit_unavailable), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    val pubkey by repo.loggedInPubkey().collectAsState(null)
    val profile by (pubkey?.let { repo.profileFlow(it) } ?: flowOf(null)).collectAsState(null)
    // 開いたら自分の kind:0 を複数リレーから取り直し、生JSON(未知フィールド含む)を最新化する。
    LaunchedEffect(pubkey) { pubkey?.let { repo.fetchProfilesNow(listOf(it)) } }

    var name by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }   // [#920] name とは別の項目（NIP-24）
    var about by remember { mutableStateOf("") }
    var picture by remember { mutableStateOf("") }
    var banner by remember { mutableStateOf("") }
    var website by remember { mutableStateOf("") }
    var lud16 by remember { mutableStateOf("") }
    var nip05 by remember { mutableStateOf("") }
    var initialized by remember { mutableStateOf(false) }
    // [#246] 差分検出用の初期値スナップショット。保存時は「初期値から変わったフィールド
    // だけ」を publishProfile に渡す（空欄のままの未変更項目を送って、既存フィールドを
    // 誤って削除しないため。publishProfile は空文字=キー削除の契約）。
    val initial = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    var loadedFromProfile by remember { mutableStateOf(false) }
    fun snapshotInitial() {
        initial["name"] = name; initial["display_name"] = displayName; initial["about"] = about; initial["picture"] = picture
        initial["banner"] = banner; initial["website"] = website; initial["lud16"] = lud16
        initial["nip05"] = nip05
    }
    // 取得済みプロフィールで初期値を一度だけ埋める（以後の編集は上書きしない）。
    // [#920] name と表示名（display_name）を分けて読むため、表示用にまとめた profile 表ではなく生の kind:0 から読む。
    // 生の版が手元に無いとき（取り直しが届く前）は少し待ち、それでも無ければ profile 表で埋める（表示名の欄にまとめた名前）。
    LaunchedEffect(profile) {
        val p = profile
        if (initialized || p == null) return@LaunchedEffect
        var raw = repo.myProfileContent()
        var waited = 0L
        while (raw == null && waited < RAW_PROFILE_WAIT_MS) {
            kotlinx.coroutines.delay(200); waited += 200
            raw = repo.myProfileContent()
        }
        if (initialized) return@LaunchedEffect
        if (raw != null) {
            val f = ProfileEdit.fieldsOf(raw)
            name = f.getValue("name"); displayName = f.getValue("display_name"); about = f.getValue("about")
            picture = f.getValue("picture"); banner = f.getValue("banner"); website = f.getValue("website")
            lud16 = f.getValue("lud16"); nip05 = f.getValue("nip05")
        } else {
            displayName = p.name; about = p.about; picture = p.pictureUrl ?: ""; banner = p.banner ?: ""
            website = p.website ?: ""; lud16 = p.lud16 ?: ""; nip05 = p.handle
        }
        snapshotInitial()
        loadedFromProfile = true
        initialized = true
    }
    // [#246] 自分の kind:0 が無い（初回作成）/まだ取得できていない場合でも編集・保存できる
    // ように、一定時間で編集可能へ倒す。従来は profile 行が現れるまで保存が永久に無効で、
    // 新規ユーザーがプロフィールを作成できず、既存ユーザーも取得失敗中は保存不能だった。
    LaunchedEffect(pubkey) {
        kotlinx.coroutines.delay(5_000)
        // profile 表に行があるときは上の LaunchedEffect が生の版を待って埋めるので、ここでは空で開かない。
        if (!initialized && profile == null) { snapshotInitial(); initialized = true }
    }
    var uploadingPic by remember { mutableStateOf(false) }
    var uploadingBanner by remember { mutableStateOf(false) }
    // [#1105] アイコン・バナーも、投稿の画像と同じ加工（[processImage]）を通してから上げる。原寸のまま、撮影場所などの
    // メタデータだけを落とす（取り除けない形式 = HEIC / WebP は再エンコードする）。加工できなければ上げない。
    suspend fun uploadProfileImage(p: PickedImage): String? {
        val clean = runCatching { processImage(p, maxDim = null, quality = EDITED_HIGH_QUALITY) }.getOrNull() ?: return null
        return repo.uploadImage(clean.bytes, clean.mime, clean.name)
    }
    val picPicker = rememberImagePicker { picked ->
        picked.firstOrNull()?.let { p -> uploadingPic = true; scope.launch { picture = uploadProfileImage(p) ?: picture; uploadingPic = false } }
    }
    val bannerPicker = rememberImagePicker { picked ->
        picked.firstOrNull()?.let { p -> uploadingBanner = true; scope.launch { banner = uploadProfileImage(p) ?: banner; uploadingBanner = false } }
    }
    var saving by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    val clearSaved: (String) -> Unit = { saved = false }

    // スクロールは SettingsContent 側で一括して掛けるので、ここは列にまとめるだけ。
    Column(Modifier.fillMaxWidth()) {
    SectionCaption(stringResource(Res.string.profile_section))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(stringResource(Res.string.profile_publish_note),
        color = DeckColors.Text3, fontSize = DeckType.Label)
    // [#246] 既存プロフィールを読み込めないまま編集可能化した場合の注意（新規作成 or 取得失敗）。
    if (initialized && !loadedFromProfile) {
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(stringResource(Res.string.profile_not_loaded_note),
            color = DeckColors.Warn, fontSize = DeckType.Label)
    }
    Spacer(Modifier.size(DeckSpace.Md))

    // [#920] 表示名（display_name）と名前（name）は別の項目。片方を変えてももう片方は書き換えない。
    ProfileField(stringResource(Res.string.field_display_name), displayName) { displayName = it; saved = false }
    ProfileField(stringResource(Res.string.field_name), name) { name = it; saved = false }
    ProfileField(stringResource(Res.string.field_about), about, singleLine = false) { about = it; saved = false }
    ProfileImageField(stringResource(Res.string.field_icon), picture, uploadingPic, banner = false, onValueChange = { picture = it; saved = false }, onPick = { picPicker.launch() })
    ProfileImageField(stringResource(Res.string.field_banner), banner, uploadingBanner, banner = true, onValueChange = { banner = it; saved = false }, onPick = { bannerPicker.launch() })
    ProfileField(stringResource(Res.string.field_lud16), lud16) { lud16 = it; saved = false }
    ProfileField("NIP-05", nip05) { nip05 = it; saved = false }
    ProfileField(stringResource(Res.string.field_website), website) { website = it; saved = false }

    Spacer(Modifier.size(DeckSpace.Md))
    DeckButton(
        if (saving) stringResource(Res.string.common_saving) else if (saved) stringResource(Res.string.saved_check) else stringResource(Res.string.common_save),
        enabled = initialized && !saving && !uploadingPic && !uploadingBanner,
        onClick = {
            saving = true
            scope.launch {
                // [#246] 初期値から変わったフィールドだけ送る。空欄のままの未変更項目は
                // publishProfile に渡さない（渡すと空文字=キー削除の契約により、読み込めて
                // いない既存プロフィールを丸ごと消してしまうため）。
                val current = mapOf(
                    "name" to name.trim(), "display_name" to displayName.trim(), "about" to about.trim(),
                    "picture" to picture.trim(), "banner" to banner.trim(), "website" to website.trim(),
                    "lud16" to lud16.trim(), "nip05" to nip05.trim(),
                )
                val changed = ProfileEdit.changed(initial, current)
                val ok = if (changed.isEmpty()) true else repo.publishProfile(changed)
                if (ok) initial.putAll(current)   // 次回保存の差分基準を更新
                saving = false
                // [#171] 成功時のみ「保存しました ✓」。失敗はトーストで明示（黙って成功表示にしない）。
                if (ok) saved = true else toast(saveFailedMsg)
            }
        },
    )
    Spacer(Modifier.size(DeckSpace.Lg))
    }
}

/** [#920] プロフィール編集を開いたとき、生の kind:0 が手元に届くのを待つ上限（ms）。 */
private const val RAW_PROFILE_WAIT_MS = 3_000L

/** プロフィール編集の1フィールド（ラベル＋DeckTextField）。 */
@Composable
private fun ProfileField(label: String, value: String, singleLine: Boolean = true, onValueChange: (String) -> Unit) {
    HintText(label)
    Spacer(Modifier.size(DeckSpace.Xs))
    DeckTextField(value = value, onValueChange = onValueChange, singleLine = singleLine, modifier = Modifier.fillMaxWidth())
    Spacer(Modifier.size(DeckSpace.Md))
}

/**
 * 画像URLフィールド（URL入力＋「選択」でアップロード）。
 * URL があれば下にプレビューを出し、読み込み中/失敗/成功を表示（＝入力URLのチェックになる）。
 * [banner]=true は横長プレビュー、false は正方形（アイコン）。
 */
@Composable
private fun ProfileImageField(label: String, value: String, uploading: Boolean, banner: Boolean, onValueChange: (String) -> Unit, onPick: () -> Unit) {
    HintText(label)
    Spacer(Modifier.size(DeckSpace.Xs))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        DeckTextField(value = value, onValueChange = onValueChange, placeholder = "https://…", modifier = Modifier.weight(1f))
        Spacer(Modifier.size(DeckSpace.Sm))
        DeckButton(if (uploading) "…" else stringResource(Res.string.pick), enabled = !uploading, onClick = onPick)
    }
    if (value.isNotBlank()) {
        Spacer(Modifier.size(DeckSpace.Sm))
        var state by remember(value) { mutableStateOf<AsyncImagePainter.State>(AsyncImagePainter.State.Empty) }
        val shape = RoundedCornerShape(DeckRadius.Sm)
        Box(
            (if (banner) Modifier.fillMaxWidth().height(80.dp) else Modifier.size(72.dp))
                .clip(shape).background(DeckColors.Surface2),
            contentAlignment = Alignment.Center,
        ) {
            AsyncImage(
                model = ImageRequest.Builder(LocalPlatformContext.current)
                    .data(ImageProxy.proxied(value, width = if (banner) 800 else 256, quality = 80)).crossfade(true).build(),
                contentDescription = label, modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop, onState = { state = it },
            )
            when (state) {
                is AsyncImagePainter.State.Loading ->
                    HintText(stringResource(Res.string.loading))
                is AsyncImagePainter.State.Error ->
                    Text(stringResource(Res.string.image_load_failed), color = DeckColors.Warn, fontSize = DeckType.Label)
                else -> {}
            }
        }
    }
    Spacer(Modifier.size(DeckSpace.Md))
}

/**
 * [M16] リアクション設定。各投稿の「デフォルトリアクション」ボタンを ♡（ハート）か ☆（スター）から選ぶ。
 * アプリの単色アイコンで表示され、押すと選んだ内容で kind:7 を送る。
 */
@Composable
private fun ReactionSettings() {
    val repo = LocalRepository.current
    if (repo == null) {
        Text(stringResource(Res.string.reaction_unavailable), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    val def by repo.defaultReactionFlow().collectAsState()
    val (defContent, defImage) = def
    // [#255] ♡/☆ は従来どおり維持し、それ以外（任意の絵文字・カスタム絵文字）は「その他」扱い。
    val isHeart = defContent == "+" || defContent == "❤️"
    val isStar = defContent == "⭐" || defContent == "★"
    val isOther = !isHeart && !isStar
    var showPicker by remember { mutableStateOf(false) }

    SectionCaption(stringResource(Res.string.reaction_default_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.reaction_default_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))

    Row(horizontalArrangement = Arrangement.spacedBy(DeckSpace.Md)) {
        ReactionChoice(Icons.Filled.Favorite, stringResource(Res.string.reaction_heart), selected = isHeart) { repo.setDefaultReaction("+", null) }
        ReactionChoice(Icons.Filled.Star, stringResource(Res.string.reaction_star), selected = isStar) { repo.setDefaultReaction("⭐", null) }
        // [#255] 任意の絵文字/カスタム絵文字を選ぶ。選択中はその絵文字（カスタムは画像）を表示する。
        CustomReactionChoice(
            content = if (isOther) defContent else null,
            imageUrl = if (isOther) defImage else null,
            selected = isOther,
            onClick = { showPicker = true },
        )
    }

    if (showPicker) {
        ReactionPickerSheet(
            onPick = { content, imageUrl ->
                repo.setDefaultReaction(content, imageUrl)
                showPicker = false
            },
            onDismiss = { showPicker = false },
        )
    }
}

/**
 * [#255] デフォルトリアクションの「その他の絵文字」チョイス。
 * 未選択時は追加アイコン、選択中は選んだ絵文字（カスタム絵文字なら画像）を表示する。
 */
@Composable
private fun CustomReactionChoice(
    content: String?,
    imageUrl: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        Modifier.clip(RoundedCornerShape(DeckRadius.Md))
            .background(if (selected) DeckColors.AccentWeak else DeckColors.Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            // カスタム絵文字（NIP-30）は画像で表示。
            // [#861] 高さ固定・幅は縦横比どおり。
            selected && !imageUrl.isNullOrBlank() ->
                AnimatedEmoji(imageUrl, contentDescription = content, modifier = Modifier.emojiSize(imageUrl, 20.dp))
            selected && !content.isNullOrBlank() -> Text(content, fontSize = DeckType.Sub)
            else -> Icon(
                Icons.Outlined.Mood, contentDescription = null,
                tint = DeckColors.Text3, modifier = Modifier.size(20.dp),
            )
        }
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(
            stringResource(Res.string.reaction_other),
            color = if (selected) DeckColors.Text else DeckColors.Text3, fontSize = DeckType.Sub,
        )
    }
}

// [#149] 設定セクション id → タイトル（文字列リソース）。
@Composable
private fun sectionTitle(sectionId: String): String = when (sectionId) {
    "account" -> stringResource(Res.string.section_account)
    "signer" -> stringResource(Res.string.section_signer)
    "relays" -> stringResource(Res.string.section_relays)
    "dmrelays" -> stringResource(Res.string.section_dm_relays)
    "media" -> stringResource(Res.string.section_media)
    "wallet" -> stringResource(Res.string.section_wallet)
    "reaction" -> stringResource(Res.string.section_reaction)
    "emoji" -> stringResource(Res.string.section_emoji)
    "hashtags" -> stringResource(Res.string.section_hashtags)
    "appearance" -> stringResource(Res.string.section_appearance)
    "speech" -> stringResource(Res.string.section_speech)   // [#948]
    "data" -> stringResource(Res.string.section_data)
    "about" -> stringResource(Res.string.section_about)
    "licenses" -> stringResource(Res.string.section_licenses)   // [#840]
    "mute" -> stringResource(Res.string.section_mute)
    "favs" -> stringResource(Res.string.section_favs)
    "bookmarks" -> stringResource(Res.string.section_bookmarks)
    else -> ""
}

/**
 * [#267] 設定画面の「タップでモーダルを開く」行。左に見本/アイコン、右に > を出して
 * その場で編集する行（チップ/入力）と区別する。
 */
@Composable
internal fun SettingsNavRow(
    label: String,
    sublabel: String? = null,
    leading: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Md))
            .background(DeckColors.Surface2)
            .clickable(onClick = onClick)
            .padding(DeckSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) {
            leading()
            Spacer(Modifier.size(DeckSpace.Sm))
        }
        Column(Modifier.weight(1f)) {
            Text(label, color = DeckColors.Text, fontSize = DeckType.Sub)
            if (!sublabel.isNullOrBlank()) {
                Text(sublabel, color = DeckColors.Text3, fontSize = DeckType.Micro, maxLines = 1)
            }
        }
        Text("›", color = DeckColors.Text3, fontSize = DeckType.Title)
    }
}

// [#149] 表示系 enum のラベル解決（enum は文言を持たず、UI 層でリソースに割り当てる）。
@Composable
private fun themeModeLabel(m: app.nostrdeck.model.ThemeMode): String = when (m) {
    app.nostrdeck.model.ThemeMode.SYSTEM -> stringResource(Res.string.theme_system)
    app.nostrdeck.model.ThemeMode.LIGHT -> stringResource(Res.string.theme_light)
    app.nostrdeck.model.ThemeMode.DARK -> stringResource(Res.string.theme_dark)
    app.nostrdeck.model.ThemeMode.CUSTOM -> stringResource(Res.string.theme_custom)
}

// [#1044] ステータスの更新ボタンの置き場所のラベル。
@Composable
private fun statusPlaceLabel(p: app.nostrdeck.model.StatusButtonPlace): String = when (p) {
    app.nostrdeck.model.StatusButtonPlace.BUTTON -> stringResource(Res.string.status_place_button)
    app.nostrdeck.model.StatusButtonPlace.MENU -> stringResource(Res.string.status_place_menu)
}

// [#1057] シングルカラムのナビゲーションの置き場所のラベル。
@Composable
private fun singleNavLabel(n: app.nostrdeck.model.SingleColumnNav): String = when (n) {
    app.nostrdeck.model.SingleColumnNav.AUTO -> stringResource(Res.string.single_nav_auto)
    app.nostrdeck.model.SingleColumnNav.BOTTOM -> stringResource(Res.string.single_nav_bottom)
}

// [#1024] Yo の表示のラベル。
@Composable
private fun yoStyleLabel(s: app.nostrdeck.model.YoStyle): String = when (s) {
    app.nostrdeck.model.YoStyle.BLOCK -> stringResource(Res.string.yo_style_block)
    app.nostrdeck.model.YoStyle.COLOR -> stringResource(Res.string.yo_style_color)
}

// [#930] 時刻の表示のラベル。
@Composable
private fun timeDisplayLabel(m: app.nostrdeck.model.TimeDisplay): String = when (m) {
    app.nostrdeck.model.TimeDisplay.RELATIVE -> stringResource(Res.string.time_display_relative)
    app.nostrdeck.model.TimeDisplay.ABSOLUTE -> stringResource(Res.string.time_display_absolute)
    app.nostrdeck.model.TimeDisplay.ABSOLUTE_SECONDS -> stringResource(Res.string.time_display_absolute_seconds)
}

// [#378] にゃにゃにゃウイルスの適用範囲ラベル。
@Composable
private fun nyanModeLabel(m: app.nostrdeck.model.NyanMode): String = when (m) {
    app.nostrdeck.model.NyanMode.OFF -> stringResource(Res.string.nyan_mode_off)
    app.nostrdeck.model.NyanMode.SELF -> stringResource(Res.string.nyan_mode_self)
    app.nostrdeck.model.NyanMode.ALL -> stringResource(Res.string.nyan_mode_all)
}

// [#256][#257] 種別表示スタイル / 種別のラベル。
@Composable
private fun noteAccentStyleLabel(s: NoteAccentStyle): String = when (s) {
    NoteAccentStyle.NONE -> stringResource(Res.string.note_accent_none)
    NoteAccentStyle.LINE -> stringResource(Res.string.note_accent_line)
    NoteAccentStyle.BACKGROUND -> stringResource(Res.string.note_accent_bg)
}

@Composable
private fun noteAccentKindLabel(k: NoteAccentKind): String = when (k) {
    NoteAccentKind.REPOST -> stringResource(Res.string.note_kind_repost)
    NoteAccentKind.QUOTE -> stringResource(Res.string.note_kind_quote)
    NoteAccentKind.REPLY -> stringResource(Res.string.note_kind_reply)
    NoteAccentKind.REACTION -> stringResource(Res.string.note_kind_reaction)
}

@Composable
private fun uiScaleLabel(s: app.nostrdeck.model.UiScale): String = when (s) {
    app.nostrdeck.model.UiScale.SMALL -> stringResource(Res.string.ui_scale_small)
    app.nostrdeck.model.UiScale.MEDIUM -> stringResource(Res.string.ui_scale_medium)
    app.nostrdeck.model.UiScale.LARGE -> stringResource(Res.string.ui_scale_large)
}

@Composable
private fun textScaleLabel(s: app.nostrdeck.model.TextScale): String = when (s) {
    app.nostrdeck.model.TextScale.HACKER -> stringResource(Res.string.text_scale_hacker)   // [#984]
    app.nostrdeck.model.TextScale.SMALL -> stringResource(Res.string.text_scale_small)
    app.nostrdeck.model.TextScale.MEDIUM -> stringResource(Res.string.text_scale_medium)
    app.nostrdeck.model.TextScale.LARGE -> stringResource(Res.string.text_scale_large)
}

/** 排他選択のチップ（AUTH ポリシー/文字サイズ等）。選択中はアクセント背景。 */
@Composable
internal fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        color = if (selected) DeckColors.Text else DeckColors.Text3,
        fontSize = DeckType.Label,
        modifier = Modifier.clip(RoundedCornerShape(DeckRadius.Md))
            .background(if (selected) DeckColors.AccentWeak else DeckColors.Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
    )
}

/** リアクション種別（♡/☆）の選択チップ。選択中はアクセント背景＋濃色アイコン。 */
@Composable
private fun ReactionChoice(icon: ImageVector, label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(DeckRadius.Md))
            .background(if (selected) DeckColors.AccentWeak else DeckColors.Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = label,
            tint = if (selected) DeckColors.Like else DeckColors.Text3, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(label, color = if (selected) DeckColors.Text else DeckColors.Text3, fontSize = DeckType.Sub)
    }
}

/**
 * [M14] 表示（リンク埋め込み）。YouTube/Spotify/OGP カードの表示可否と、
 * OGP 画像の読み込み可否を切り替える。設定は app_setting(KV) に即時保存。
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun AppearanceSettings() {
    val repo = LocalRepository.current
    if (repo == null) {
        Text(stringResource(Res.string.settings_unavailable), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    val prefs by repo.embedPrefsFlow().collectAsState()
    val textScale by repo.textScaleFlow().collectAsState()
    val uiScale by repo.uiScaleFlow().collectAsState()
    val themeMode by repo.themeModeFlow().collectAsState()
    val noteAccent by repo.noteAccentStyleFlow().collectAsState()
    val customTheme by repo.customThemeFlow().collectAsState()
    // [#267][#268] カスタム設定とストアは統合テーマシートで開く（設定画面に平べったく並べない）。
    var themeSheetPage by remember { mutableStateOf<ThemePage?>(null) }
    // [#264] 適用の取り消し。モーダルを閉じても効くよう状態はこの画面が持つ。
    var undoPrefs by remember { mutableStateOf<app.nostrdeck.model.CustomThemePrefs?>(null) }
    var undoName by remember { mutableStateOf("") }
    // 適用の共通処理: 直前の色を退避し、Custom でなければ自動で切り替える。
    val applyTheme: (app.nostrdeck.model.CustomThemePrefs, String) -> Unit = { p, name ->
        undoPrefs = customTheme
        undoName = name
        repo.setCustomTheme(p)
        if (themeMode != app.nostrdeck.model.ThemeMode.CUSTOM) {
            repo.setThemeMode(app.nostrdeck.model.ThemeMode.CUSTOM)
        }
    }
    val doUndo: () -> Unit = { undoPrefs?.let { repo.setCustomTheme(it) }; undoPrefs = null }

    themeSheetPage?.let { page ->
        ThemeSheet(
            repo = repo,
            current = customTheme,
            initialPage = page,
            onApply = applyTheme,
            undoName = undoName,
            canUndo = undoPrefs != null,
            onUndo = doUndo,
            onDismiss = { themeSheetPage = null },
        )
    }

    // [#152] テーマ（既定=ダーク）。SYSTEM は OS のダークモード追従。
    SectionCaption(stringResource(Res.string.theme_title))
    Spacer(Modifier.size(DeckSpace.Md))
    Row(horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm)) {
        app.nostrdeck.model.ThemeMode.entries.forEach { m ->
            ChoiceChip(themeModeLabel(m), selected = themeMode == m) { repo.setThemeMode(m) }
        }
    }
    // [#267] カスタム選択時は設定項目を画面に平べったく並べず、モーダルへ入れる。
    // ここには「色をカスタマイズ」「テーマストアから取得」の2導線だけを置き、目的を明確にする。
    if (themeMode == app.nostrdeck.model.ThemeMode.CUSTOM) {
        Spacer(Modifier.size(DeckSpace.Md))
        SettingsNavRow(
            label = stringResource(Res.string.theme_customize_open),
            sublabel = app.nostrdeck.model.CustomThemePrefs.toHex(customTheme.bg) + " / " +
                app.nostrdeck.model.CustomThemePrefs.toHex(customTheme.text) + " / " +
                app.nostrdeck.model.CustomThemePrefs.toHex(customTheme.accent),
            leading = { ThemeMiniCard(customTheme) },
            onClick = { themeSheetPage = ThemePage.CUSTOMIZE },
        )
        Spacer(Modifier.size(DeckSpace.Sm))
        SettingsNavRow(
            label = stringResource(Res.string.theme_store_open),
            sublabel = stringResource(Res.string.theme_store_open_sub),
            leading = {
                Icon(
                    Icons.Outlined.Palette, contentDescription = null,
                    tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
                )
            },
            onClick = { themeSheetPage = ThemePage.STORE },
        )
        // [#264] 取り消しはモーダルを閉じた後も効くよう、この画面にも出す。
        // [#268] シートが開いている間はシート側だけに出す（二重表示しない）。
        if (undoPrefs != null && themeSheetPage == null) {
            Spacer(Modifier.size(DeckSpace.Sm))
            ThemeUndoBar(undoName, doUndo)
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#256][#257] ノート種別の視覚表示（なし/縦ライン/背景色）。既定 なし＝モノクロ基調のまま。
    SectionCaption(stringResource(Res.string.note_accent_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(stringResource(Res.string.note_accent_desc), color = DeckColors.Text3, fontSize = DeckType.Label)
    Spacer(Modifier.size(DeckSpace.Md))
    Row(horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm)) {
        NoteAccentStyle.entries.forEach { st ->
            ChoiceChip(noteAccentStyleLabel(st), selected = noteAccent == st) { repo.setNoteAccentStyle(st) }
        }
    }
    // 種別→色の凡例（どの色が何を意味するか）。表示ONのときだけ出す。
    if (noteAccent != NoteAccentStyle.NONE) {
        Spacer(Modifier.size(DeckSpace.Md))
        Column(verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs)) {
            NoteAccentKind.entries.forEach { k ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier.size(DeckSpace.Md)
                            .clip(RoundedCornerShape(DeckRadius.Sm))
                            .background(DeckColors.kindColor(k)),
                    )
                    Spacer(Modifier.size(DeckSpace.Sm))
                    Text(noteAccentKindLabel(k), color = DeckColors.Text2, fontSize = DeckType.Label)
                }
            }
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#appearance] 表示サイズ（標準=従来 / 大きめ / 最大）。UI 全体（文字・アイコン・余白）を拡大。
    SectionCaption(stringResource(Res.string.ui_scale_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.ui_scale_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    Row(horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm)) {
        app.nostrdeck.model.UiScale.entries.forEach { s ->
            ChoiceChip(uiScaleLabel(s), selected = uiScale == s) { repo.setUiScale(s) }
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#appearance] 文字サイズ（小=従来 / 中 / 大）。表示サイズに加えて文字だけを拡大・縮小。
    // [#984] 一番左にスーパーハッカー（×0.75）。選択肢が 4 つになり、英語や大きい表示では 1 行に収まらないので折り返す。
    SectionCaption(stringResource(Res.string.text_scale_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.text_scale_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm),
        verticalArrangement = Arrangement.spacedBy(DeckSpace.Sm),
    ) {
        app.nostrdeck.model.TextScale.entries.forEach { s ->
            ChoiceChip(textScaleLabel(s), selected = textScale == s) { repo.setTextScale(s) }
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#327] 文字を太くする。コントラストの低いテーマで本文が読みにくいときの救済。
    SectionCaption(stringResource(Res.string.bold_text_title))
    Spacer(Modifier.height(DeckSpace.Xs))
    Text(
        stringResource(Res.string.bold_text_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.height(DeckSpace.Xs))
    run {
        val bold by repo.boldTextFlow().collectAsState()
        SettingToggle(stringResource(Res.string.bold_text_toggle), bold) { repo.setBoldText(it) }
    }
    Spacer(Modifier.height(DeckSpace.Lg))

    // [#930] 時刻の表示（経過時間 / 日時 / 日時を秒まで）。タイムライン・通知・チャット・記事の時刻に効く。
    SectionCaption(stringResource(Res.string.time_display_title))
    Spacer(Modifier.height(DeckSpace.Xs))
    Text(
        stringResource(Res.string.time_display_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    run {
        val timeDisplay by repo.timeDisplayFlow().collectAsState()
        Row(horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm)) {
            app.nostrdeck.model.TimeDisplay.entries.forEach { m ->
                ChoiceChip(timeDisplayLabel(m), selected = timeDisplay == m) { repo.setTimeDisplay(m) }
            }
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#1044] 「ステータスを更新」をどこから開くか（投稿ボタンの上 / 自分のアイコンのメニュー）。既定はボタン。
    SectionCaption(stringResource(Res.string.status_place_title))
    Spacer(Modifier.height(DeckSpace.Xs))
    Text(
        stringResource(Res.string.status_place_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    run {
        val place by repo.statusButtonPlaceFlow().collectAsState()
        // 文言が長いので、幅が足りなければ折り返す
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm),
            verticalArrangement = Arrangement.spacedBy(DeckSpace.Sm),
        ) {
            app.nostrdeck.model.StatusButtonPlace.entries.forEach { p ->
                ChoiceChip(statusPlaceLabel(p), selected = place == p) { repo.setStatusButtonPlace(p) }
            }
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#1057] シングルカラムのナビゲーションの置き場所（幅に合わせる / 下のバー）。既定は幅に合わせる。
    SectionCaption(stringResource(Res.string.single_nav_title))
    Spacer(Modifier.height(DeckSpace.Xs))
    Text(
        stringResource(Res.string.single_nav_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    run {
        val nav by repo.singleColumnNavFlow().collectAsState()
        androidx.compose.foundation.layout.FlowRow(
            horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm),
            verticalArrangement = Arrangement.spacedBy(DeckSpace.Sm),
        ) {
            app.nostrdeck.model.SingleColumnNav.entries.forEach { n ->
                ChoiceChip(singleNavLabel(n), selected = nav == n) { repo.setSingleColumnNav(n) }
            }
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#1024] Yo の通知の見た目（紫 / 白黒）。既定は紫。
    SectionCaption(stringResource(Res.string.yo_style_title))
    Spacer(Modifier.height(DeckSpace.Xs))
    Text(
        stringResource(Res.string.yo_style_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    run {
        val yoStyle by repo.yoStyleFlow().collectAsState()
        Row(horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm)) {
            app.nostrdeck.model.YoStyle.entries.forEach { s ->
                ChoiceChip(yoStyleLabel(s), selected = yoStyle == s) { repo.setYoStyle(s) }
            }
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#1024] Yo に付ける絵文字（標準 / 自分のカスタム絵文字）。
    YoEmojiSettings()
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#378] にゃにゃにゃウイルス（オフ/自分のみ/全員）。この端末の表示だけの猫化演出。
    SectionCaption(stringResource(Res.string.nyan_mode_title))
    Spacer(Modifier.height(DeckSpace.Xs))
    Text(
        stringResource(Res.string.nyan_mode_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    run {
        val nyanMode by repo.nyanModeFlow().collectAsState()
        Row(horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm)) {
            app.nostrdeck.model.NyanMode.entries.forEach { m ->
                ChoiceChip(nyanModeLabel(m), selected = nyanMode == m) { repo.setNyanMode(m) }
            }
        }
    }
    Spacer(Modifier.size(DeckSpace.Xl))

    // [#710] うにゅうと握手（関西弁 UI。Web と同じ並び・文言）。日本語表示のときだけ効くので、それ以外は押せなくする。
    SectionCaption(stringResource(Res.string.kansai_title))
    Spacer(Modifier.height(DeckSpace.Xs))
    Text(
        stringResource(Res.string.kansai_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.height(DeckSpace.Xs))
    run {
        val kansai by repo.kansaiModeFlow().collectAsState()
        val japanese = androidx.compose.ui.text.intl.Locale.current.language == "ja"
        SettingToggle(stringResource(Res.string.kansai_toggle), kansai, enabled = japanese) { repo.setKansaiMode(it) }
        if (!japanese) {
            Text(stringResource(Res.string.kansai_ja_only), color = DeckColors.Text3, fontSize = DeckType.Label)
        }
    }
    Spacer(Modifier.height(DeckSpace.Lg))

    // [#675] 廃人モード（Web #674 と同じ並び・文言）。カラムの間隔・余白・行の高さを詰める。端末ローカル。
    SectionCaption(stringResource(Res.string.dense_mode_title))
    Spacer(Modifier.height(DeckSpace.Xs))
    Text(
        stringResource(Res.string.dense_mode_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.height(DeckSpace.Xs))
    run {
        val dense by repo.denseModeFlow().collectAsState()
        SettingToggle(stringResource(Res.string.dense_mode_toggle), dense) { repo.setDenseMode(it) }
    }
    Spacer(Modifier.height(DeckSpace.Lg))

    SectionCaption(stringResource(Res.string.embed_section))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.embed_section_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))

    SettingToggle(stringResource(Res.string.embed_video), prefs.video) { repo.setEmbedPrefs(prefs.copy(video = it)) }
    SettingToggle(stringResource(Res.string.embed_youtube), prefs.youtube) { repo.setEmbedPrefs(prefs.copy(youtube = it)) }
    SettingToggle(stringResource(Res.string.embed_spotify), prefs.spotify) { repo.setEmbedPrefs(prefs.copy(spotify = it)) }
    SettingToggle(stringResource(Res.string.embed_ogp), prefs.ogp) { repo.setEmbedPrefs(prefs.copy(ogp = it)) }
    // OGP 画像は OGP 表示が有効なときだけ意味を持つ。
    SettingToggle(
        stringResource(Res.string.embed_ogp_images), prefs.ogpImages, enabled = prefs.ogp,
        onChange = { repo.setEmbedPrefs(prefs.copy(ogpImages = it)) },
    )
    // [#326] カードを出したリンクの URL 文字列を本文から畳むか。画像・動画は常に畳むので
    // ここが効くのは OGP/YouTube/Spotify。URL そのものを読みたい向けに切れるようにしてある。
    SettingToggle(
        stringResource(Res.string.embed_hide_carded_urls), prefs.hideCardedUrls,
        onChange = { repo.setEmbedPrefs(prefs.copy(hideCardedUrls = it)) },
    )
    Spacer(Modifier.size(DeckSpace.Lg))

    // [#932] タイムラインのリアクション数。数えるために画面に出た投稿のリアクションを取るので、通信量が増える。
    SectionCaption(stringResource(Res.string.reaction_counts_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.reaction_counts_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Xs))
    run {
        val show by repo.showReactionCountsFlow().collectAsState()
        SettingToggle(stringResource(Res.string.reaction_counts_toggle), show) { repo.setShowReactionCounts(it) }
    }
}

/** ラベル + 右端チェックボックスの1行トグル（設定用）。 */
@Composable
private fun SettingToggle(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled) { onChange(!checked) }
            .padding(vertical = DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = if (enabled) DeckColors.Text else DeckColors.Text3,
            fontSize = DeckType.Sub, modifier = Modifier.weight(1f),
        )
        Checkbox(
            checked = checked, onCheckedChange = { onChange(it) }, enabled = enabled,
            colors = CheckboxDefaults.colors(
                checkedColor = DeckColors.Accent, uncheckedColor = DeckColors.Text3,
                checkmarkColor = DeckColors.Bg,
            ),
        )
    }
    HorizontalDivider(color = DeckColors.Border)
}

/**
 * データ・キャッシュ。安全のための「強制キャッシュパージ」。
 * 端末内のキャッシュ（イベント/プロフィール/チャンネル/送信待ち）を全消去してリレーから取り直す。
 * 鍵・リレー設定・ハッシュタグ履歴は保持する。stale なプロフィール等のリセットにも使える。
 */
@Composable
private fun DataSettings() {
    val repo = LocalRepository.current
    var confirm by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }

    // [#374] リレー同期（NIP-78 kind:30078 の手動保存 / 差分確認つき読み込み）。
    if (repo != null) {
        RelaySyncSection()
        Spacer(Modifier.size(DeckSpace.Lg))
        HorizontalDivider(color = DeckColors.Border)
        Spacer(Modifier.size(DeckSpace.Lg))
    }

    Text(
        stringResource(Res.string.data_purge_desc),
        color = DeckColors.Text2, fontSize = DeckType.Sub, lineHeight = 19.sp,
    )
    Spacer(Modifier.size(DeckSpace.Lg))
    DeckButton(stringResource(Res.string.data_purge_button), onClick = { confirm = true }, enabled = repo != null)
    if (done) {
        Spacer(Modifier.size(DeckSpace.Sm))
        Text(stringResource(Res.string.data_purge_done), color = DeckColors.Accent, fontSize = DeckType.Caption)
    }

    // [#351] 開発者モード。投稿/チャットの ⋯ メニューに「イベントJSONを表示」を追加する。
    if (repo != null) {
        Spacer(Modifier.size(DeckSpace.Lg))
        HorizontalDivider(color = DeckColors.Border)
        Spacer(Modifier.size(DeckSpace.Lg))
        val devMode by repo.developerModeFlow().collectAsState()
        Text(stringResource(Res.string.dev_mode_title), color = DeckColors.Text, fontSize = DeckType.Sub, fontWeight = DeckWeight.Strong)
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(
            stringResource(Res.string.dev_mode_desc),
            color = DeckColors.Text2, fontSize = DeckType.Caption, lineHeight = 17.sp,
        )
        SettingToggle(stringResource(Res.string.dev_mode_toggle), devMode) { repo.setDeveloperMode(it) }
        // [#364] 接続・通信量・生きてるREQのモニタ。開発者モード時のみ導線を出す。
        if (devMode) {
            var showConnMonitor by remember { mutableStateOf(false) }
            Text(
                stringResource(Res.string.conn_monitor_open),
                color = DeckColors.Text, fontSize = DeckType.Sub,
                modifier = Modifier.fillMaxWidth()
                    .clickable { showConnMonitor = true }
                    .padding(vertical = DeckSpace.Sm),
            )
            if (showConnMonitor) ConnectionMonitorDialog { showConnMonitor = false }
        }
    }

    if (confirm) {
        DeckConfirmDialog(
            title = stringResource(Res.string.data_purge_title),
            text = stringResource(Res.string.data_purge_text),
            confirmLabel = stringResource(Res.string.data_purge_confirm), destructive = true,
            onConfirm = { repo?.purgeCache(); confirm = false; done = true },
            onDismiss = { confirm = false },
        )
    }
}

/**
 * 未ログイン時のゲート画面（#login）。鍵は自動生成せず、必ずここでログイン方法を選ばせる。
 * 既存のログインUI（NIP-55 / NIP-46 / Nosskey / ローカル: nsec取込・新規作成）を再利用する。
 */
@Composable
fun LoginGate() {
    Column(
        Modifier.fillMaxSize().background(DeckColors.Bg)
            .verticalScroll(rememberScrollState())
            .imePadding()  // キーボード表示時に最下部の nsec 欄が隠れないように
            .padding(DeckSpace.Lg),
    ) {
        Spacer(Modifier.size(DeckSpace.Xl))
        AppMark(Modifier.size(56.dp))
        Spacer(Modifier.size(DeckSpace.Md))
        Text(stringResource(Res.string.login_welcome), color = DeckColors.Text, fontSize = DeckType.Emoji, fontWeight = DeckWeight.Strong)
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(
            stringResource(Res.string.login_welcome_desc),
            color = DeckColors.Text3, fontSize = DeckType.Sub,
        )
        Spacer(Modifier.size(DeckSpace.Lg))
        HorizontalDivider(color = DeckColors.Border)
        Spacer(Modifier.size(DeckSpace.Lg))
        ExternalSignerLogin()
        Nip46Login()
        NosskeyLogin()
        LocalSignerLogin()
    }
}

/**
 * [#154] アカウント（旧: ログイン方法）。誤タップでアカウントが切り替わる事故を防ぐため、
 * 「状態の確認」「このアカウントを守る操作」を前面に、「別アカウントでのログインし直し」は
 * 警告ゲートの先に隔離する。方式のラジオ風一覧は廃止（現在の方式はカード内に1行表示）。
 */
@Composable
private fun SignerSettings(state: DeckState) {
    val repo = LocalRepository.current
    val myProfile by (repo?.myProfileFlow()?.collectAsState(null) ?: remember { mutableStateOf(null) })
    val myPubkey by (repo?.loggedInPubkey()?.collectAsState(null) ?: remember { mutableStateOf<String?>(null) })
    var confirmLogout by remember { mutableStateOf(false) }
    var confirmRelogin by remember { mutableStateOf(false) }  // 警告ゲート
    var showRelogin by remember { mutableStateOf(false) }     // ゲート通過後のみ方法選択を出す

    // ── ① 現在のログイン ──
    val npub = remember(myPubkey) { myPubkey?.let { runCatching { Nip19.hexToNpub(it) }.getOrNull() } }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Md))
            .border(1.dp, DeckColors.Border, RoundedCornerShape(DeckRadius.Md))
            .background(DeckColors.Surface2).padding(DeckSpace.Md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(myProfile?.name ?: myPubkey ?: "me", myProfile?.pictureUrl, size = 40.dp, pubkey = myPubkey)
            Spacer(Modifier.width(DeckSpace.Sm))
            Column {
                Text(
                    myProfile?.name?.takeIf { it.isNotBlank() } ?: myPubkey?.take(10) ?: stringResource(Res.string.account_not_loaded),
                    color = DeckColors.Text, fontSize = DeckType.Sub, fontWeight = DeckWeight.Name,
                )
                npub?.let {
                    Text(
                        it.take(16) + "…" + it.takeLast(6),
                        color = DeckColors.Text3, fontSize = DeckType.Label,
                    )
                }
            }
        }
        Spacer(Modifier.size(DeckSpace.Sm))
        HorizontalDivider(color = DeckColors.Border)
        Spacer(Modifier.size(DeckSpace.Sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionCaption(stringResource(Res.string.account_login_method_label))
            Text(signerMethodLabel(SignerProvider.current().method), color = DeckColors.Text, fontSize = DeckType.Caption)
            Spacer(Modifier.width(DeckSpace.Sm))
            Text(stringResource(Res.string.account_active), color = DeckColors.Verified, fontSize = DeckType.Label)
        }
        // [#886] リモート署名なら接続中の中継リレーを小さく出す（Web #899 と同じ。選び直しはローカル鍵へ戻して入り直す）
        Nip46Manager.relayUrl?.takeIf { SignerProvider.current().method == SignerMethod.NIP46 }?.let { url ->
            Spacer(Modifier.size(DeckSpace.Xs))
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionCaption(stringResource(Res.string.nip46_relay_title))
                Spacer(Modifier.width(DeckSpace.Sm))
                Text(url, color = DeckColors.Text, fontSize = DeckType.Caption, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }

    // ── ② このアカウントを守る ──
    Spacer(Modifier.size(DeckSpace.Xl))
    HintText(stringResource(Res.string.account_protect_section))
    Spacer(Modifier.size(DeckSpace.Md))
    // [#Nosskey] パスキー(WebAuthn PRF)で nsec を保護。
    NosskeyLogin()
    // [#nsec-reveal] ローカル鍵のバックアップ（nsec 表示）。LOCAL のときのみ。
    NsecBackupRow()

    // ── ③ 別のアカウントを使う ──
    Spacer(Modifier.size(DeckSpace.Lg))
    HintText(stringResource(Res.string.account_switch_section))
    Spacer(Modifier.size(DeckSpace.Md))
    if (!showRelogin) {
        // 入口は1行だけ。タップしても即座には何も起きない（警告ゲートへ）。
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Md))
                .border(1.dp, DeckColors.Border, RoundedCornerShape(DeckRadius.Md))
                .clickable { confirmRelogin = true }
                .padding(DeckSpace.Md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(stringResource(Res.string.account_relogin_row), color = DeckColors.Text2, fontSize = DeckType.Sub, modifier = Modifier.weight(1f))
            Text("›", color = DeckColors.Text3, fontSize = DeckType.Sub)
        }
    } else {
        Text(
            stringResource(Res.string.account_relogin_pick),
            color = DeckColors.Text3, fontSize = DeckType.Caption,
        )
        Spacer(Modifier.size(DeckSpace.Md))
        // [#39] 外部署名アプリ(NIP-55/Amber)。導入時のみ表示。
        ExternalSignerLogin()
        // [#41] NIP-46（bunker / Nostr Connect）リモート署名。
        Nip46Login()
        // 秘密鍵（nsec）の取り込み / 新規生成。
        LocalSignerLogin()
        DeckGhostButton(stringResource(Res.string.common_close), onClick = { showRelogin = false })
    }
    if (confirmRelogin) {
        DeckConfirmDialog(
            title = stringResource(Res.string.relogin_title),
            text = stringResource(Res.string.relogin_text),
            confirmLabel = stringResource(Res.string.relogin_confirm), destructive = true,
            onConfirm = {
                confirmRelogin = false
                // [#154] アカウント混在を避けるため、端末内キャッシュを消去してから方法選択へ。
                repo?.purgeCache()
                showRelogin = true
            },
            onDismiss = { confirmRelogin = false },
        )
    }

    // ── ④ ログアウト・[#953] アカウントの削除（最下部に隔離） ──
    var confirmDelete by remember { mutableStateOf(false) }
    Spacer(Modifier.size(DeckSpace.Xl))
    HorizontalDivider(color = DeckColors.Border)
    Spacer(Modifier.size(DeckSpace.Lg))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        DeckTextButton(stringResource(Res.string.logout), color = DeckColors.Warn, onClick = { confirmLogout = true })
    }
    Spacer(Modifier.size(DeckSpace.Sm))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        DeckTextButton(stringResource(Res.string.account_delete), color = DeckColors.Warn, onClick = { confirmDelete = true })
    }
    if (confirmLogout) LogoutConfirmDialog(onDismiss = { confirmLogout = false })
    if (confirmDelete) AccountDeleteDialog(state, onDismiss = { confirmDelete = false })
}

/** [#953] 削除の確認で手入力してもらう語（言語を問わず同じ）。 */
private const val ACCOUNT_DELETE_PHRASE = "account delete"

/**
 * [#953] 入力が [ACCOUNT_DELETE_PHRASE] か。日本語のキーボードでは空白が変換に使われて消えたり全角になったりするので、
 * 全角・半角（NFKC）、大文字・小文字、空白の有無は問わない。
 */
internal fun isAccountDeletePhrase(typed: String): Boolean =
    nfkc(typed).lowercase().filterNot { it.isWhitespace() } == ACCOUNT_DELETE_PHRASE.filterNot { it.isWhitespace() }

/**
 * [#953] アカウントの削除（App Store ガイドライン 5.1.1(v)）。ログアウトと同じく鍵と外部の接続を破棄し、
 * あわせてウォレットの接続・端末内のデータ（DB・画像のキャッシュ）を消して、入れたばかりと同じ状態（利用規約の同意から）に戻す。
 * 取り消せないので、[ACCOUNT_DELETE_PHRASE] を手で入力したときだけ実行する。
 * リレーに送った投稿は消せない（NIP-62 の削除依頼は出さない）ことをダイアログで伝える。
 */
@Composable
private fun AccountDeleteDialog(state: DeckState, onDismiss: () -> Unit) {
    val repo = LocalRepository.current
    val toast = rememberToaster()
    val deletedMsg = stringResource(Res.string.account_deleted_toast)
    val platformContext = LocalPlatformContext.current
    val imageLoader = SingletonImageLoader.get(platformContext)
    val scope = rememberCoroutineScope()
    var typed by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    val ready = isAccountDeletePhrase(typed) && !deleting
    AlertDialog(
        onDismissRequest = { if (!deleting) onDismiss() },
        containerColor = DeckColors.Surface,
        shape = RoundedCornerShape(DeckRadius.Lg),
        title = { DeckScaled { TitleText(stringResource(Res.string.account_delete_title)) } },
        text = {
            DeckScaled {
                Column {
                    Text(stringResource(Res.string.account_delete_text), color = DeckColors.Text2, fontSize = DeckType.Sub, lineHeight = DeckType.LineTitle)
                    Spacer(Modifier.size(DeckSpace.Md))
                    Text(stringResource(Res.string.account_delete_type_hint), color = DeckColors.Text, fontSize = DeckType.Sub)
                    Spacer(Modifier.size(DeckSpace.Sm))
                    DeckTextField(
                        value = typed, onValueChange = { typed = it }, placeholder = ACCOUNT_DELETE_PHRASE,
                        // 英字のキーボードで開く（日本語入力だと変換されて打ちにくい）
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Ascii,
                            autoCorrectEnabled = false,
                            capitalization = KeyboardCapitalization.None,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            DeckScaled {
                DeckTextButton(
                    stringResource(if (deleting) Res.string.account_deleting else Res.string.account_delete_confirm),
                    color = if (ready) DeckColors.Warn else DeckColors.Text3,
                    onClick = {
                        if (!ready) return@DeckTextButton
                        deleting = true
                        // DB を消した時点で画面は規約の同意に切り替わり、このダイアログ（とスコープ）も消える。
                        // 途中で止まると鍵が残るので、最後まで止めずに走らせる。DB と画像の消去は UI スレッドの外で行う。
                        scope.launch {
                            withContext(NonCancellable) {
                                // ログアウトと同じく外部の永続セッションを破棄し、ウォレットの接続と端末内のデータも消す。
                                ExternalSignerHost.provider?.logout()
                                Nip46Manager.disconnect()
                                NosskeyHost.provider?.logout()
                                app.nostrdeck.wallet.NwcManager.disconnect()
                                // 開いていた一時カラム（他人のプロフィール・検索など）も閉じ、既定のカラムだけにする。
                                state.columns.removeAll { !it.pinned }
                                repo?.wipeLocalData(SampleData.columns.filter { it.pinned })
                                // 鍵を消すのは DB を消した直後（規約の同意の画面に切り替わった直後）。画像の消去を待たない。
                                SignerProvider.logout()
                                // 次にログインしたときに設定の画面からではなくホームから始まるように。
                                state.settingsSection = null
                                state.clearDetail()
                                state.navDest = NavDest.HOME
                                toast(deletedMsg)
                                imageLoader.memoryCache?.clear()
                                withContext(Dispatchers.Default) { imageLoader.diskCache?.clear() }
                                EmojiImageCache.clear(platformContext)   // [#1049] 絵文字の画像は別枠
                            }
                        }
                    },
                )
            }
        },
        dismissButton = {
            DeckScaled {
                DeckTextButton(stringResource(Res.string.common_cancel), onClick = { if (!deleting) onDismiss() }, color = DeckColors.Text3)
            }
        },
    )
}

/**
 * ログアウトの確認ダイアログ。確定で鍵を外して未ログインへ戻す。
 * [#794] 設定のアカウント画面と、自分のアイコンのメニュー（[AccountMenu]）の両方から使う。
 */
@Composable
internal fun LogoutConfirmDialog(onDismiss: () -> Unit) {
    DeckConfirmDialog(
        title = stringResource(Res.string.logout_title),
        text = stringResource(Res.string.logout_text),
        confirmLabel = stringResource(Res.string.logout), destructive = true,
        onConfirm = {
            onDismiss()
            // 外部の永続セッションを全て破棄してから未ログインへ（次回起動もゲートになる）。
            ExternalSignerHost.provider?.logout()
            Nip46Manager.disconnect()
            NosskeyHost.provider?.logout()
            SignerProvider.logout()
        },
        onDismiss = onDismiss,
    )
}

/** [#154] 現在の署名方式のユーザー向け表示名。 */
@Composable
private fun signerMethodLabel(m: SignerMethod): String = when (m) {
    SignerMethod.NIP55 -> stringResource(Res.string.signer_nip55)
    SignerMethod.NIP46 -> stringResource(Res.string.signer_nip46)
    SignerMethod.NOSSKEY -> stringResource(Res.string.signer_nosskey)
    SignerMethod.LOCAL -> stringResource(Res.string.signer_local)
    SignerMethod.NONE -> stringResource(Res.string.signer_none)
    else -> m.name
}

/**
 * [#nsec-reveal] 保管中の秘密鍵のバックアップ表示（ローカル鍵ログイン中のみ）。
 * 生成直後にしか出さないと控え損ねたユーザーが詰むので、いつでも確認できるようにする。
 */
@Composable
private fun NsecBackupRow() {
    if (SignerProvider.current().method != SignerMethod.LOCAL) return
    var showNsec by remember { mutableStateOf(false) }
    Text(stringResource(Res.string.nsec_backup_title), color = DeckColors.Text, fontSize = DeckType.Body, fontWeight = DeckWeight.Strong)
    Spacer(Modifier.size(DeckSpace.Sm))
    Text(
        stringResource(Res.string.nsec_backup_desc),
        color = DeckColors.Text2, fontSize = DeckType.Caption,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    DeckTextButton(stringResource(Res.string.nsec_show), color = DeckColors.Warn, onClick = { showNsec = true })
    if (showNsec) NsecRevealDialog(onDismiss = { showNsec = false })
    Spacer(Modifier.size(DeckSpace.Lg))
    HorizontalDivider(color = DeckColors.Border)
    Spacer(Modifier.size(DeckSpace.Lg))
}

/**
 * [#Nosskey] パスキー(WebAuthn PRF)保護のログイン UI。
 *  - ローカル鍵のとき「パスキーで保護する」で登録。
 *  - 登録済み未解錠のとき「パスキーで解錠」。解錠済みは保護解除のみ。
 * ※ パスキー作成には RP ドメイン(assetlinks.json) の関連付けが必要。
 */
@Composable
private fun NosskeyLogin() {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val provider = NosskeyHost.provider ?: return
    if (!provider.isAvailable()) return

    var refresh by remember { mutableStateOf(0) }
    // refresh を読むことでローカル操作(enroll/unlock/logout)後に再評価。current/hasSession は毎回読み直す。
    val current = run { refresh; SignerProvider.current() }
    val hasSession = provider.hasSession()
    val isNosskey = current.method == SignerMethod.NOSSKEY
    val unlocked = isNosskey && current.capabilities.contains(SignerCap.SIGN)
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(stringResource(Res.string.nosskey_title), color = DeckColors.Text, fontSize = DeckType.Body, fontWeight = DeckWeight.Strong)
    Spacer(Modifier.size(DeckSpace.Sm))
    Text(
        stringResource(Res.string.nosskey_desc),
        color = DeckColors.Text2, fontSize = DeckType.Caption,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    when {
        unlocked -> {
            Text(stringResource(Res.string.nosskey_protected_unlocked), color = DeckColors.Accent, fontSize = DeckType.Caption)
            Spacer(Modifier.size(DeckSpace.Sm))
            DeckGhostButton(stringResource(Res.string.nosskey_unprotect_local), onClick = {
                provider.logout(); SignerProvider.useLocal(); repo?.reloadForNewIdentity(); refresh++
            })
        }
        hasSession -> {
            Text(stringResource(Res.string.nosskey_protected_locked), color = DeckColors.Accent, fontSize = DeckType.Caption)
            Spacer(Modifier.size(DeckSpace.Sm))
            DeckButton(if (busy) stringResource(Res.string.nosskey_unlocking) else stringResource(Res.string.nosskey_unlock), enabled = !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        if (provider.unlock() != null) refresh++ else error = getString(Res.string.nosskey_unlock_failed)
                    } catch (e: Throwable) { error = getString(Res.string.nosskey_unlock_failed_fmt, e.message ?: "?") }
                    busy = false
                }
            })
            Spacer(Modifier.size(DeckSpace.Sm))
            DeckGhostButton(stringResource(Res.string.nosskey_unprotect), onClick = { provider.logout(); refresh++ })
        }
        current.method == SignerMethod.LOCAL -> {
            DeckButton(if (busy) stringResource(Res.string.nosskey_enrolling) else stringResource(Res.string.nosskey_enroll), enabled = !busy, onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        if (provider.enroll() != null) {
                            ExternalSignerHost.provider?.logout() // 他方式の永続セッションを掃除
                            refresh++
                        } else error = getString(Res.string.nosskey_enroll_failed)
                    } catch (e: Throwable) { error = getString(Res.string.nosskey_enroll_failed_fmt, e.message ?: "?") }
                    busy = false
                }
            })
        }
        else -> {
            Text(stringResource(Res.string.nosskey_local_only), color = DeckColors.Text3, fontSize = DeckType.Caption)
        }
    }
    error?.let {
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(it, color = DeckColors.Accent, fontSize = DeckType.Caption)
    }

    Spacer(Modifier.size(DeckSpace.Lg))
    HorizontalDivider(color = DeckColors.Border)
    Spacer(Modifier.size(DeckSpace.Lg))
}

/**
 * [#41] NIP-46（リモート署名）ログイン UI。
 *  - nostrconnect://（既定）: 接続リンクを生成 → 署名アプリ(Amber 等)で「貼付」して承認。
 *  - bunker://: 署名側が発行する bunker URI を貼り付けて接続。
 * 秘密鍵はリモート署名側に留まり、リレー経由で署名/暗号を委譲する。
 */
@Composable
private fun Nip46Login() {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val clipboard = rememberClipboardCopy()
    val onNip46 = SignerProvider.current().method == SignerMethod.NIP46
    var uri by remember { mutableStateOf("") }
    var generated by remember { mutableStateOf<String?>(null) }  // nostrconnect:// 生成リンク（承認待ち中）
    var pending by remember { mutableStateOf<Job?>(null) }  // [#886] 承認待ちの nostrconnect（中継リレーを変えたら作り直す）
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // [#886] nostrconnect:// の中継リレー（端末に保存。既定 relay.nsec.app）
    val nostrConnectRelay by (repo?.nostrConnectRelayFlow()?.collectAsState() ?: remember { mutableStateOf(Nip46Manager.DEFAULT_RELAY) })

    fun afterConnect() { ExternalSignerHost.provider?.logout(); repo?.reloadForNewIdentity() }

    fun startNostrConnect(relay: String) {
        busy = true; error = null
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                Nip46Manager.connectNostrConnect(appName = "Nostrism", relay = relay, onUri = { generated = it })
                afterConnect(); generated = null
            } catch (e: kotlin.coroutines.cancellation.CancellationException) {
                throw e  // [#886] 中継リレーを変えて作り直した。新しい待ちの表示を残す
            } catch (e: Throwable) {
                error = getString(Res.string.connect_failed_fmt, e.message ?: "?"); generated = null
            }
            pending = null
            busy = false
        }
        pending = job
        job.start()
    }

    /** [#886] 中継リレーを変える（Web #899 と同じ）。承認待ちならやめて、そのリレーで接続リンクを作り直す。wss:// でなければ false。 */
    fun onRelay(input: String): Boolean {
        val relay = parseNostrConnectRelay(input) ?: return false
        if (relay == nostrConnectRelay) return true
        if (repo?.setNostrConnectRelay(relay) != true) return false
        val old = pending
        if (old != null && generated != null) {
            pending = null
            old.cancel()
            startNostrConnect(relay)
        }
        return true
    }

    Text(stringResource(Res.string.nip46_title), color = DeckColors.Text, fontSize = DeckType.Body, fontWeight = DeckWeight.Strong)
    Spacer(Modifier.size(DeckSpace.Sm))
    Text(
        stringResource(Res.string.nip46_desc),
        color = DeckColors.Text2, fontSize = DeckType.Caption,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    if (onNip46) {
        Text(stringResource(Res.string.nip46_connected), color = DeckColors.Accent, fontSize = DeckType.Caption)
        Spacer(Modifier.size(DeckSpace.Sm))
        DeckGhostButton(stringResource(Res.string.back_to_local), onClick = {
            Nip46Manager.disconnect()
            SignerProvider.useLocal()
            repo?.reloadForNewIdentity()
        })
    } else if (generated != null) {
        // nostrconnect:// 生成済み → 署名アプリで貼付・承認を待つ。
        Text(stringResource(Res.string.nip46_paste_prompt),
            color = DeckColors.Text2, fontSize = DeckType.Caption)
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(generated!!, color = DeckColors.Accent, fontSize = DeckType.Caption,
            maxLines = 3, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.size(DeckSpace.Sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            DeckGhostButton(stringResource(Res.string.common_copy), onClick = { clipboard(generated!!) })
            Spacer(Modifier.size(DeckSpace.Md))
            Text(stringResource(Res.string.nip46_waiting), color = DeckColors.Text3, fontSize = DeckType.Caption)
        }
        Spacer(Modifier.size(DeckSpace.Md))
        NostrConnectRelayPicker(nostrConnectRelay, enabled = true, onRelay = ::onRelay)
    } else {
        DeckButton(if (busy) stringResource(Res.string.nip46_generating) else stringResource(Res.string.nip46_generate), enabled = !busy, onClick = {
            startNostrConnect(nostrConnectRelay)
        })
        Spacer(Modifier.size(DeckSpace.Md))
        NostrConnectRelayPicker(nostrConnectRelay, enabled = !busy, onRelay = ::onRelay)
        Spacer(Modifier.size(DeckSpace.Md))
        Text(stringResource(Res.string.nip46_bunker_prompt), color = DeckColors.Text3, fontSize = DeckType.Caption)
        Spacer(Modifier.size(DeckSpace.Xs))
        DeckTextField(
            value = uri,
            onValueChange = { uri = it; error = null },
            placeholder = "bunker://…",
            modifier = Modifier.fillMaxWidth(),
        )
        // [#822] relay=ws://…（Citrine 等の端末内 / LAN のリレー）を含む bunker URI には注意書きを添える。
        val insecureBunker = remember(uri) { parseBunkerUri(uri)?.relays?.any(RelayUrl::isInsecure) == true }
        if (insecureBunker) InsecureRelayNote()
        Spacer(Modifier.size(DeckSpace.Sm))
        DeckButton(if (busy) stringResource(Res.string.connecting) else stringResource(Res.string.nip46_connect_bunker), enabled = !busy && uri.trim().startsWith("bunker://"), onClick = {
            busy = true; error = null
            scope.launch {
                try {
                    Nip46Manager.connectBunker(uri.trim()); afterConnect(); uri = ""
                } catch (e: Throwable) {
                    error = getString(Res.string.connect_failed_fmt, e.message ?: "?")
                }
                busy = false
            }
        })
    }
    error?.let {
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(it, color = DeckColors.Accent, fontSize = DeckType.Caption)
    }

    Spacer(Modifier.size(DeckSpace.Lg))
    HorizontalDivider(color = DeckColors.Border)
    Spacer(Modifier.size(DeckSpace.Lg))
}

/**
 * [#886] nostrconnect:// の中継リレー（Web #899 の NostrConnectRelayPicker と同じ）。候補のラジオと
 * 手入力（リレー設定の追加欄と同じ見た目。wss:// の URL として読めるときだけ「追加」を押せる）。
 * 選ぶと端末に保存する（[onRelay] が保存と、承認待ちなら接続リンクの作り直しをする）。
 */
@Composable
private fun NostrConnectRelayPicker(relay: String, enabled: Boolean, onRelay: (String) -> Boolean) {
    var input by remember { mutableStateOf("") }
    Text(stringResource(Res.string.nip46_relay_title), color = DeckColors.Text2, fontSize = DeckType.Caption, fontWeight = DeckWeight.Strong)
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(stringResource(Res.string.nip46_relay_desc), color = DeckColors.Text3, fontSize = DeckType.Caption)
    nostrConnectRelayChoices(relay).forEach { url ->
        Row(
            Modifier.fillMaxWidth().clickable(enabled = enabled) { onRelay(url) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(
                selected = url == relay,
                onClick = { onRelay(url) },
                enabled = enabled,
                colors = RadioButtonDefaults.colors(
                    selectedColor = DeckColors.Accent,
                    unselectedColor = DeckColors.Text3,
                ),
            )
            Text(url.removePrefix("wss://"), color = if (enabled) DeckColors.Text else DeckColors.Text3, fontSize = DeckType.Sub,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        DeckTextField(
            value = input,
            onValueChange = { input = it },
            placeholder = "wss://…",
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.size(DeckSpace.Sm))
        DeckButton(stringResource(Res.string.common_add), onClick = { if (onRelay(input)) input = "" },
            enabled = enabled && parseNostrConnectRelay(input) != null)
    }
}

/**
 * [#39] 外部署名アプリ(NIP-55/Amber)ログイン UI。秘密鍵をアプリに渡さず署名アプリ側で署名する。
 * 端末に署名アプリが無ければ何も出さない（LocalSignerLogin のみになる）。
 */
@Composable
private fun ExternalSignerLogin() {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val provider = ExternalSignerHost.provider ?: return
    if (!provider.isAvailable()) return

    val onExternal = SignerProvider.current().method == SignerMethod.NIP55
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Text(stringResource(Res.string.nip55_title), color = DeckColors.Text, fontSize = DeckType.Body, fontWeight = DeckWeight.Strong)
    Spacer(Modifier.size(DeckSpace.Sm))
    Text(
        stringResource(Res.string.nip55_desc_fmt, provider.label),
        color = DeckColors.Text2, fontSize = DeckType.Caption,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    if (onExternal) {
        Text(stringResource(Res.string.nip55_connected_fmt, provider.label), color = DeckColors.Accent, fontSize = DeckType.Caption)
        Spacer(Modifier.size(DeckSpace.Sm))
        DeckGhostButton(stringResource(Res.string.back_to_local), onClick = {
            provider.logout()
            Nip46Manager.disconnect()
            SignerProvider.useLocal()
            repo?.reloadForNewIdentity()
        })
    } else {
        DeckButton(if (busy) stringResource(Res.string.connecting) else stringResource(Res.string.nip55_login_fmt, provider.label), enabled = !busy, onClick = { confirm = true })
    }
    error?.let {
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(it, color = DeckColors.Accent, fontSize = DeckType.Caption)
    }

    if (confirm) {
        KeySwitchConfirm(
            title = stringResource(Res.string.nip55_confirm_title_fmt, provider.label),
            onConfirm = {
                confirm = false; busy = true; error = null
                scope.launch {
                    try {
                        val hex = provider.login()
                        if (hex != null) {
                            Nip46Manager.disconnect()  // 他方式の外部セッションを掃除
                            repo?.reloadForNewIdentity()
                        } else error = getString(Res.string.login_cancelled)
                    } catch (e: Throwable) {
                        error = getString(Res.string.login_failed_fmt, e.message ?: "?")
                    }
                    busy = false
                }
            },
            onDismiss = { confirm = false },
        )
    }

    Spacer(Modifier.size(DeckSpace.Lg))
    HorizontalDivider(color = DeckColors.Border)
    Spacer(Modifier.size(DeckSpace.Lg))
}

/**
 * リレー設定（NIP-65 Inbox/Outbox）。kind:10002 から自動取得した read/write リレーを
 * ここに**明示**し、各行の Read/Write チェックで編集できる。
 *  - Read  = Inbox  : 自分宛（メンション/リプライ）を読みに行く（=購読接続する）
 *  - Write = Outbox : 自分の投稿を流す（配信時のみ送信。常時接続はしない）
 * 「保存」で現在の設定を kind:10002 として署名し、Write リレー ∪ 接続中リレーへ配信する。
 */
@Composable
private fun RelaySettings() {
    val repo = LocalRepository.current
    if (repo == null) {
        Text(stringResource(Res.string.relays_unavailable), color = DeckColors.Text3, fontSize = DeckType.Sub)
        return
    }
    val relays by repo.relaysFlow().collectAsState(emptyList())
    var input by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val toast = rememberToaster()
    var publishing by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf<String?>(null) }
    var confirmSave by remember { mutableStateOf(false) }

    SectionCaption(stringResource(Res.string.relays_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.relays_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Md))

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        DeckTextField(
            value = input,
            onValueChange = { input = it },
            placeholder = "wss://…",
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.size(DeckSpace.Sm))
        // [#822] ws:// / wss:// として読めるものだけ追加する（ws:// は端末内・LAN のリレー向け。下に注意書き）。
        DeckButton(stringResource(Res.string.common_add), onClick = { repo.addRelay(RelayUrl.normalize(input)); input = "" }, enabled = RelayUrl.isValid(input))
    }
    if (RelayUrl.isInsecure(input)) InsecureRelayNote()

    Spacer(Modifier.size(DeckSpace.Md))
    // 保存 = kind:10002 をネットワークへ公開する外向き操作なので確認を挟む。
    DeckButton(
        if (publishing) stringResource(Res.string.common_saving) else stringResource(Res.string.common_save),
        enabled = !publishing,
        onClick = { confirmSave = true },
    )

    // [NIP-42] AUTH 応答ポリシー。AUTH必須リレーからのDM等を受け取るための認証。
    val authPolicy by repo.authPolicyFlow().collectAsState()
    Spacer(Modifier.size(DeckSpace.Md))
    HorizontalDivider(color = DeckColors.Border)
    Spacer(Modifier.size(DeckSpace.Md))
    SectionCaption(stringResource(Res.string.auth_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.auth_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Sm))
    Row(horizontalArrangement = Arrangement.spacedBy(DeckSpace.Sm)) {
        ChoiceChip(stringResource(Res.string.auth_dm_mine), authPolicy == AuthPolicy.DM_AND_MINE) { repo.setAuthPolicy(AuthPolicy.DM_AND_MINE) }
        ChoiceChip(stringResource(Res.string.auth_always), authPolicy == AuthPolicy.ALWAYS) { repo.setAuthPolicy(AuthPolicy.ALWAYS) }
        ChoiceChip(stringResource(Res.string.auth_off), authPolicy == AuthPolicy.OFF) { repo.setAuthPolicy(AuthPolicy.OFF) }
    }

    Spacer(Modifier.size(DeckSpace.Md))
    HorizontalDivider(color = DeckColors.Border)

    // 親(SettingsContent)が verticalScroll なので LazyColumn ではなく forEach で並べる
    // （縦スクロール入れ子の測定エラー回避）。リレー数は少数なので非遅延で問題ない。
    relays.forEach { r ->
        val read = r.read != 0L
        val write = r.write != 0L
        Row(
            Modifier.fillMaxWidth().padding(vertical = DeckSpace.Sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(r.url, color = DeckColors.Text, fontSize = DeckType.Sub)
                HintText("· ${r.source}")
            }
            RwToggle("Read", read) { repo.setRelayReadWrite(r.url, it, write) }
            RwToggle("Write", write) { repo.setRelayReadWrite(r.url, read, it) }
            DeckTextButton(stringResource(Res.string.common_delete), color = DeckColors.Warn, onClick = { confirmRemove = r.url })
        }
        HorizontalDivider(color = DeckColors.Border)
    }

    // [#relay-recs] 候補は一覧の「下」に折りたたみで（一覧を主役に保つ）。
    // 開いたときにフォロー中の NIP-65(kind:10002) を集計し「よく使われているリレー」を出す。
    // 静的プリセットは集計できない場合（フォロー無し等）のフォールバック。
    var showRecs by remember { mutableStateOf(false) }
    var recs by remember { mutableStateOf<List<Pair<String, Int>>?>(null) }
    var recsLoading by remember { mutableStateOf(false) }
    Spacer(Modifier.size(DeckSpace.Md))
    DeckTextButton(
        if (showRecs) stringResource(Res.string.recs_close) else stringResource(Res.string.recs_open),
        onClick = {
            showRecs = !showRecs
            if (showRecs && recs == null && !recsLoading) {
                recsLoading = true
                scope.launch {
                    recs = runCatching { repo.fetchRelayRecommendations() }.getOrDefault(emptyList())
                    recsLoading = false
                }
            }
        },
    )
    if (showRecs) {
        Spacer(Modifier.size(DeckSpace.Sm))
        val registeredRelays = relays.map { normalizePresetUrl(it.url) }.toSet()
        when {
            recsLoading -> Text(stringResource(Res.string.relays_recs_loading), color = DeckColors.Text3, fontSize = DeckType.Label)
            !recs.isNullOrEmpty() -> RecommendedRelayChips(recs!!, registeredRelays, onAdd = { repo.addRelay(it) })
            else -> {
                HintText(stringResource(Res.string.relays_recs_empty))
                Spacer(Modifier.size(DeckSpace.Sm))
                PresetPicker(RELAY_PRESETS, registeredRelays, onAdd = { repo.addRelay(it.url) })
            }
        }
    }

    // [#853] Android 15 以降は裏に回ると数秒で接続が遮断される。保ちたい人向けに電池「制限なし」を案内し、
    // アプリ情報を開くだけのボタンを置く（Android のみ）。
    if (appDetailsSettingsSupported) {
        val openAppDetails = rememberAppDetailsOpener()
        Spacer(Modifier.size(DeckSpace.Md))
        HorizontalDivider(color = DeckColors.Border)
        Spacer(Modifier.size(DeckSpace.Md))
        SectionCaption(stringResource(Res.string.battery_unrestricted_title))
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(
            stringResource(Res.string.battery_unrestricted_desc),
            color = DeckColors.Text3, fontSize = DeckType.Label,
        )
        Spacer(Modifier.size(DeckSpace.Sm))
        DeckButton(stringResource(Res.string.battery_unrestricted_open), onClick = openAppDetails)
    }

    // 削除は破壊的操作なので確認を挟む。
    confirmRemove?.let { url ->
        DeckConfirmDialog(
            title = stringResource(Res.string.relay_delete_title),
            text = stringResource(Res.string.relay_delete_text_fmt, url),
            confirmLabel = stringResource(Res.string.common_delete_confirm), destructive = true,
            onConfirm = { repo.removeRelay(url); confirmRemove = null },
            onDismiss = { confirmRemove = null },
        )
    }
    if (confirmSave) {
        DeckConfirmDialog(
            title = stringResource(Res.string.relays_publish_title),
            text = stringResource(Res.string.relays_publish_text),
            confirmLabel = stringResource(Res.string.relays_publish_confirm),
            onConfirm = {
                confirmSave = false
                publishing = true
                scope.launch {
                    val ok = repo.publishRelayList()
                    publishing = false
                    toast(if (ok) getString(Res.string.relays_published) else getString(Res.string.relays_publish_failed))
                }
            },
            onDismiss = { confirmSave = false },
        )
    }
}

/** [#822] `ws://` のリレーを入れたときだけ出す 1 行の注意書き（暗号化されない接続である旨）。 */
@Composable
private fun InsecureRelayNote() {
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(stringResource(Res.string.relay_ws_insecure_note), color = DeckColors.Warn, fontSize = DeckType.Label)
}

/** リレー行の Read/Write チェック（ラベル + Checkbox・モノクロ）。 */
@Composable
private fun RwToggle(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(horizontal = DeckSpace.Xs),
    ) {
        Text(label, color = DeckColors.Text3, fontSize = DeckType.Micro)
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = CheckboxDefaults.colors(
                checkedColor = DeckColors.Accent,
                uncheckedColor = DeckColors.Text3,
                checkmarkColor = DeckColors.Bg,
            ),
        )
    }
}

/**
 * ローカル署名のログイン UI：nsec の取り込み or 新規生成。
 * SignerProvider.vault() に対して操作し、現在の npub を表示する。
 */
@Composable
private fun LocalSignerLogin() {
    val repo = LocalRepository.current
    val paste = rememberClipboardPaste()
    var nsecInput by remember { mutableStateOf("") }
    // [#160] onClick（非コンポーザブル）で使う文言はコンポジション中に解決しておく。
    val nsecHead = nsecInput.filterNot { it.isWhitespace() }.take(8)
        .ifBlank { stringResource(Res.string.nsec_empty_head) }
    val nsecInvalidMsg = stringResource(Res.string.nsec_invalid_fmt, nsecHead)
    val nsecImportFailedPrefix = stringResource(Res.string.nsec_import_failed_fmt, "").trimEnd(' ', ':', '：')
    var reveal by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // 鍵の切り替えは破壊的（依存データが飛ぶ）ので確認ダイアログで一旦止める。
    // 取り込みは検証済み hex を保持、生成は true で確認待ち。
    var pendingImportHex by remember { mutableStateOf<String?>(null) }
    var confirmGenerate by remember { mutableStateOf(false) }

    Text(stringResource(Res.string.nsec_login_title), color = DeckColors.Text, fontSize = DeckType.Body, fontWeight = DeckWeight.Strong)
    Spacer(Modifier.size(DeckSpace.Sm))
    Text(
        stringResource(Res.string.nsec_login_desc),
        color = DeckColors.Text2, fontSize = DeckType.Caption,
    )
    Spacer(Modifier.size(DeckSpace.Md))
    DeckTextField(
        value = nsecInput,
        onValueChange = { nsecInput = it; error = null },
        placeholder = stringResource(Res.string.nsec_placeholder),
        // 秘密鍵なのでマスク表示 + 表示/非表示トグル（自動入力の取り違え検知用）。
        // [#paste] keyboardType は Password にしない。iOS では Password 指定が secure text
        // entry を有効化し、ネイティブの貼り付けを阻害・不適切な「強力なパスワード」自動入力を
        // 誘発するため（nsec は貼り付けで取り込むのが主）。マスクは Compose 側の
        // PasswordVisualTransformation で担保し、貼り付けは trailing の「貼り付け」でも行える。
        visualTransformation = if (reveal) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        inputModifier = Modifier.secretAutofill(),   // [#229] 補完値は onValueChange 経由で入る
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // クリップボードから直接充填。iOS の secure entry 挙動に依存せず確実に貼り付けられる。
                Text(
                    stringResource(Res.string.common_paste),
                    color = DeckColors.Accent, fontSize = DeckType.Caption,
                    modifier = Modifier
                        .clickable {
                            paste()?.trim()?.takeIf { it.isNotEmpty() }?.let {
                                nsecInput = it; error = null
                            }
                        }
                        .padding(DeckSpace.Xs),
                )
                Text(
                    if (reveal) stringResource(Res.string.common_hide) else stringResource(Res.string.common_show),
                    color = DeckColors.Accent, fontSize = DeckType.Caption,
                    modifier = Modifier.clickable { reveal = !reveal }.padding(DeckSpace.Xs),
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    error?.let {
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(it, color = DeckColors.Accent, fontSize = DeckType.Caption)
    }

    Spacer(Modifier.size(DeckSpace.Sm))
    Row(Modifier.fillMaxWidth()) {
        DeckButton(stringResource(Res.string.nsec_import), onClick = {
            // 改行・空白は除去（折り返しコピーや自動入力の混入対策）。先に検証し、
            // 正しい nsec のときだけ確認ダイアログを出す（破壊的操作の手前で止める）。
            val s = nsecInput.filterNot { it.isWhitespace() }
            try {
                require(s.startsWith("nsec1")) { nsecInvalidMsg }
                pendingImportHex = Nip19.nsecToHex(s)  // 検証も兼ねる
                error = null
            } catch (e: Throwable) {
                error = if (!s.startsWith("nsec1")) nsecInvalidMsg else "$nsecImportFailedPrefix: ${e.message}"
            }
        })
        Spacer(Modifier.size(DeckSpace.Md))
        DeckGhostButton(stringResource(Res.string.nsec_generate), onClick = { confirmGenerate = true })
    }

    // --- 鍵切り替えの確認（破壊的操作のガード） ---
    pendingImportHex?.let { hex ->
        KeySwitchConfirm(
            title = stringResource(Res.string.keyswitch_import_title),
            onConfirm = {
                SignerProvider.importPrivateKey(hex.hexToBytes())
                repo?.reloadForNewIdentity()
                nsecInput = ""
                pendingImportHex = null
                error = null
            },
            onDismiss = { pendingImportHex = null },
        )
    }
    if (confirmGenerate) {
        KeySwitchConfirm(
            title = stringResource(Res.string.keyswitch_generate_title),
            onConfirm = {
                SignerProvider.generateNewKey()
                repo?.reloadForNewIdentity()
                confirmGenerate = false
                error = null
            },
            onDismiss = { confirmGenerate = false },
        )
    }
}

/**
 * 鍵切り替えの確認ダイアログ。現在のアカウントに紐づくデータが破棄され、
 * 新しい鍵で読み直しになることを明示してから実行する。
 */
@Composable
private fun KeySwitchConfirm(title: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    DeckConfirmDialog(
        title = title,
        text = stringResource(Res.string.keyswitch_text),
        confirmLabel = stringResource(Res.string.keyswitch_confirm), destructive = true,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

/**
 * [#nsec-reveal] 保管中の秘密鍵(nsec)のバックアップ表示モーダル。
 * いきなり表示せず、①覗き見・スクショへの注意喚起 → ②表示＋コピー の2段階にする。
 * ダイアログを閉じる（onDismiss）と表示状態も破棄される。
 */
@Composable
private fun NsecRevealDialog(onDismiss: () -> Unit) {
    // 通常コピーだと OS のクリップボードプレビューに平文が出るので機密フラグ付きでコピーする。
    val copySensitive = rememberSensitiveCopy()
    var revealed by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    // vault から都度読むのは①で確認した後だけ（不要な取り出しを避ける）。
    val nsec = remember(revealed) {
        if (!revealed) null
        else runCatching { Nip19.hexToNsec(SignerProvider.vault().privateKey().toHex()) }.getOrNull()
    }

    if (!revealed) {
        // ① 表示前の注意喚起。
        DeckConfirmDialog(
            title = stringResource(Res.string.nsec_reveal_warn_title),
            text = stringResource(Res.string.nsec_reveal_warn_text),
            confirmLabel = stringResource(Res.string.nsec_reveal_confirm), destructive = true,
            onConfirm = { revealed = true },
            onDismiss = onDismiss,
        )
    } else {
        // ② nsec の表示とクリップボードへのコピー。
        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = DeckColors.Surface,
            shape = RoundedCornerShape(DeckRadius.Lg),
            title = { TitleText(stringResource(Res.string.nsec_dialog_title)) },
            text = {
                Column {
                    Text(
                        nsec ?: stringResource(Res.string.nsec_fetch_failed),
                        color = if (nsec != null) DeckColors.Text else DeckColors.Warn,
                        fontSize = DeckType.Caption,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = DeckType.LineTitle,
                    )
                    Spacer(Modifier.size(DeckSpace.Md))
                    Text(
                        stringResource(Res.string.nsec_keep_safe),
                        color = DeckColors.Text3, fontSize = DeckType.Label,
                    )
                }
            },
            confirmButton = {
                if (nsec != null) {
                    DeckTextButton(
                        if (copied) stringResource(Res.string.copied) else stringResource(Res.string.common_copy),
                        color = if (copied) DeckColors.Text3 else DeckColors.Text,
                        onClick = { copySensitive(nsec); copied = true },
                    )
                }
            },
            dismissButton = { DeckTextButton(stringResource(Res.string.common_close), color = DeckColors.Text3, onClick = onDismiss) },
        )
    }
}
