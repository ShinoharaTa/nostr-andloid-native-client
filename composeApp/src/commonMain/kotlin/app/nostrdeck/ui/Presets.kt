package app.nostrdeck.ui

import app.nostrdeck.model.UploadProtocol
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import app.nostrdeck.theme.DeckColors
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import org.jetbrains.compose.resources.StringResource
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType

/**
 * リレー／メディアサーバーの「候補（おすすめ）」プリセット。
 * 静的にキュレーションした一覧で、ワンタップで設定へ追加できる（追加≠即時常時接続）。
 * 掲載リストはあくまで目安で、後から自由に増減してよい。
 */
enum class PresetCategory(val label: StringResource) {
    General(Res.string.preset_general),
    Japan(Res.string.preset_japan),
    Paid(Res.string.preset_paid),
    // [#872] アップロード先の候補は方式で分ける。
    MediaNip96(Res.string.media_protocol_nip96),
    MediaBlossom(Res.string.media_protocol_blossom),
}

/** 補足バッジの種別（「有料」等）。表示文言は UI 層でリソース解決する。 */
enum class PresetNote { PAID, SEARCH }

/** プリセット1件。[note] は「有料」等の軽い補足。[#872] アップロード先の候補は [protocol] を持つ。 */
data class Preset(
    val url: String,
    val category: PresetCategory,
    val note: PresetNote? = null,
    val protocol: UploadProtocol? = null,
) {
    /** チップ表示用にスキームを落とした短い名前（例: relay.damus.io）。 */
    val displayName: String
        get() = url.substringAfter("://").trimEnd('/')
}

/** 追加済み判定・重複回避に使う URL 正規化（repo 側の addRelay/addMediaServer と同じ規則）。 */
internal fun normalizePresetUrl(url: String): String = url.trim().trimEnd('/')

/**
 * 静的なリレー候補（フォールバック用）。主役はフォロー中の NIP-65 集計レコメンド
 * （[app.nostrdeck.data.EventRepository.fetchRelayRecommendations]）で、これは
 * フォローが無い新規アカウント向けの最小リスト。2026-07 に NIP-11 応答で生存確認済み。
 * 死活は変わるので、増やすよりレコメンド側に任せる方針。
 */
val RELAY_PRESETS: List<Preset> = listOf(
    // 汎用（無料・大手）
    Preset("wss://relay.damus.io", PresetCategory.General),
    Preset("wss://nos.lol", PresetCategory.General),
    Preset("wss://relay.primal.net", PresetCategory.General),
    Preset("wss://relay.nostrcheck.me", PresetCategory.General, PresetNote.SEARCH),
    Preset("wss://relay.snort.social", PresetCategory.General),
    Preset("wss://nostr.mom", PresetCategory.General),
    Preset("wss://offchain.pub", PresetCategory.General),
    Preset("wss://purplerelay.com", PresetCategory.General),
    // 日本
    Preset("wss://relay-jp.nostr.wirednet.jp", PresetCategory.Japan),
    Preset("wss://yabu.me", PresetCategory.Japan),
    Preset("wss://r.kojira.io", PresetCategory.Japan),
    // ペイド（有料・認証必須のことが多い）
    Preset("wss://nostr.wine", PresetCategory.Paid, PresetNote.PAID),
    Preset("wss://eden.nostr.land", PresetCategory.Paid, PresetNote.PAID),
    Preset("wss://nostrelites.org", PresetCategory.Paid, PresetNote.PAID),
)

/**
 * [#872] アップロード先の候補（eHagaki と同じ顔ぶれ・並び＋今までの nostrmedia.com）。2026-10-14 に応答を確認済み
 * （NIP-96 は nip96.json の api_url、Blossom は `HEAD /upload` が認証を求めること）。
 * NIP-96 はサーバーのトップの URL で持ち、送るときに nip96.json の api_url を引く（share.yabu.me は yabu.me/api/v2/media）。
 */
val MEDIA_PRESETS: List<Preset> = listOf(
    nip96Preset("https://share.yabu.me"),
    blossomPreset("https://cdn.nostrcheck.me"),
    nip96Preset("https://nostrcheck.me"),
    blossomPreset("https://blossom.band"),
    blossomPreset("https://nostr.download"),
    blossomPreset("https://blossom.primal.net"),
    nip96Preset("https://nostr.build"),
    nip96Preset("https://nostpic.com"),
    nip96Preset("https://files.sovbit.host"),
    nip96Preset("https://nostrmedia.com"),
)

private fun nip96Preset(url: String) = Preset(url, PresetCategory.MediaNip96, protocol = UploadProtocol.NIP96)
private fun blossomPreset(url: String) = Preset(url, PresetCategory.MediaBlossom, protocol = UploadProtocol.BLOSSOM)

/**
 * 「候補（おすすめ）」セクション。カテゴリ別にチップを並べ、タップで [onAdd] を呼ぶ。
 * すでに登録済み（[registered] に含まれる）の候補は非表示にする。
 * 残り候補が無ければ何も描画しない。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PresetPicker(
    presets: List<Preset>,
    registered: Set<String>,
    onAdd: (Preset) -> Unit,
) {
    val remaining = presets.filter { normalizePresetUrl(it.url) !in registered }
    if (remaining.isEmpty()) return

    SectionCaption(stringResource(Res.string.presets_title))
    Spacer(Modifier.size(DeckSpace.Xs))
    Text(
        stringResource(Res.string.presets_desc),
        color = DeckColors.Text3, fontSize = DeckType.Label,
    )
    Spacer(Modifier.size(DeckSpace.Sm))

    // カテゴリ順（enum 宣言順）に、該当候補があるものだけ見出し付きで表示。
    PresetCategory.entries.forEach { cat ->
        val items = remaining.filter { it.category == cat }
        if (items.isEmpty()) return@forEach
        Text(stringResource(cat.label), color = DeckColors.Text3, fontSize = DeckType.Micro)
        Spacer(Modifier.size(DeckSpace.Xs))
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
            verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
        ) {
            items.forEach { p -> PresetChip(p, onClick = { onAdd(p) }) }
        }
        Spacer(Modifier.size(DeckSpace.Sm))
    }
}

/**
 * [#relay-recs] フォロー中の NIP-65 集計によるレコメンドをチップ表示（「＋url ・n人」）。
 * 登録済みは除外。空なら何も描かない（呼び出し側でフォールバックを出す）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecommendedRelayChips(
    recs: List<Pair<String, Int>>,
    registered: Set<String>,
    onAdd: (String) -> Unit,
    title: String = stringResource(Res.string.presets_popular_follows),
) {
    val remaining = recs.filter { normalizePresetUrl(it.first) !in registered }
    if (remaining.isEmpty()) return
    SectionCaption(title)
    Spacer(Modifier.size(DeckSpace.Xs))
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
        verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
    ) {
        remaining.forEach { (url, n) ->
            PresetChip(Preset(url, PresetCategory.General), onClick = { onAdd(url) }, noteOverride = stringResource(Res.string.presets_users_fmt, n))
        }
    }
}

/** 候補チップ（先頭「＋」＋ホスト名＋補足）。タップで追加。 */
@Composable
private fun PresetChip(preset: Preset, onClick: () -> Unit, noteOverride: String? = null) {
    Row(
        Modifier.clip(RoundedCornerShape(DeckRadius.Full))
            .background(DeckColors.Surface2)
            .clickable(onClick = onClick)
            .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("＋", color = DeckColors.Accent, fontSize = DeckType.Sub)
        Spacer(Modifier.size(DeckSpace.Xs))
        Text(preset.displayName, color = DeckColors.Text, fontSize = DeckType.Label)
        val note = noteOverride ?: when (preset.note) {
            PresetNote.PAID -> stringResource(Res.string.preset_note_paid)
            PresetNote.SEARCH -> stringResource(Res.string.preset_note_search)
            null -> null
        }
        note?.let {
            Spacer(Modifier.size(DeckSpace.Xs))
            Text(it, color = DeckColors.Text3, fontSize = DeckType.Micro)
        }
    }
}
