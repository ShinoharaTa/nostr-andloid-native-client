package app.nostrdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nostrdeck.model.ColumnConfig
import app.nostrdeck.model.ColumnSpec
import app.nostrdeck.model.ColumnTemplate
import app.nostrdeck.model.JAPANESE_COLUMN_RELAYS
import app.nostrdeck.model.buildJapaneseColumn
import app.nostrdeck.model.NotifKind
import app.nostrdeck.model.acceptsInput
import app.nostrdeck.model.build
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckRadius
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight

/**
 * カラム追加シート。白紙のフィルタ組みではなく**絞ったテンプレから選ぶ**。
 * 設定が要るテンプレ（ハッシュタグ等）は選ぶと入力欄/トグルを展開。
 */
@Composable
fun AddColumnSheet(onDismiss: () -> Unit, onAdd: (ColumnSpec) -> Unit) {
    var selected by remember { mutableStateOf<ColumnTemplate?>(null) }

    // [#284] ボトムシート → Dialog（AppModalSheet）。シートのドラッグと中身のスクロールの競合を断つ。
    AppModalSheet(
        title = if (selected == null) stringResource(Res.string.add_column) else stringResource(selected!!.label),
        onDismiss = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = DeckSpace.Xl)) {
            HorizontalDivider(color = DeckColors.Border)

            val sel = selected
            if (sel == null) {
                TemplateList(
                    onPick = { t ->
                        if (t.config == ColumnConfig.NONE) onAdd(t.build()) else selected = t
                    },
                )
            } else {
                ConfigPane(sel, onBack = { selected = null }, onAdd = onAdd)
            }
        }
    }
}

@Composable
private fun TemplateList(onPick: (ColumnTemplate) -> Unit) {
    LazyColumn {
        items(ColumnTemplate.entries) { t ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(t) }.padding(DeckSpace.Lg, DeckSpace.Md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(columnIcon(t.toKindForIcon()), null, tint = DeckColors.Text2,
                    modifier = Modifier.padding(end = DeckSpace.Md))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(t.label), color = DeckColors.Text, fontSize = DeckType.Body, lineHeight = DeckType.LineTitle)
                    t.hint?.let { Text(stringResource(it), color = DeckColors.Text3, fontSize = DeckType.Label, lineHeight = DeckType.LineDesc) }
                }
                if (t.config != ColumnConfig.NONE) Text("›", color = DeckColors.Text3, fontSize = DeckType.Emoji)
            }
            HorizontalDivider(color = DeckColors.Border)
        }
    }
}

@Composable
private fun ConfigPane(t: ColumnTemplate, onBack: () -> Unit, onAdd: (ColumnSpec) -> Unit) {
    var text by remember { mutableStateOf("") }
    var relays by remember { mutableStateOf<List<String>>(emptyList()) }
    val notif = remember { mutableStateMapOf<NotifKind, Boolean>().apply { NotifKind.entries.forEach { put(it, true) } } }
    val repo = LocalRepository.current

    Column(Modifier.fillMaxWidth().padding(DeckSpace.Lg)) {
        when (t.config) {
            ColumnConfig.TEXT -> {
                DeckTextField(
                    value = text, onValueChange = { text = it },
                    placeholder = t.hint?.let { stringResource(it) } ?: "",
                    modifier = Modifier.fillMaxWidth(),
                )
                // [#393] ハッシュタグカラムは投稿画面と同じチップ（ピン留め + 最近使った）。タップで入力欄へ。
                if (t == ColumnTemplate.HASHTAG && repo != null) {
                    val pinned by repo.pinnedHashtagsFlow().collectAsState()
                    val used by remember(repo) { repo.usedHashtagsFlow() }.collectAsState(emptyList())
                    HashtagChipRows(pinned = pinned, used = used, onTap = { text = it })
                }
            }
            ColumnConfig.RELAY_SET -> {
                // [#1036] おすすめ（グローバルの一種）。押すとそのまま追加する。下はリレーを選んで足す従来の形。
                GlobalRecommendations(onAdd = onAdd)
                Spacer(Modifier.height(DeckSpace.Lg))
                SectionCaption(stringResource(Res.string.global_pick_relays))
                Spacer(Modifier.height(DeckSpace.Xs))
                RelaySetEditor(initial = emptyList(), onChange = { relays = it })
            }
            ColumnConfig.NOTIF_FILTER -> Column {
                SectionCaption(stringResource(Res.string.add_column_kinds))
                NotifKind.entries.forEach { k ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = notif[k] == true, onCheckedChange = { notif[k] = it },
                            colors = CheckboxDefaults.colors(
                                checkedColor = DeckColors.Accent,
                                uncheckedColor = DeckColors.Text3,
                                checkmarkColor = DeckColors.Bg,
                            ),
                        )
                        Text(stringResource(k.label), color = DeckColors.Text, fontSize = DeckType.Sub)
                    }
                }
            }
            ColumnConfig.NONE -> Unit
        }
        Spacer(Modifier.height(DeckSpace.Lg))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            DeckGhostButton(stringResource(Res.string.common_back), onClick = onBack)
            Spacer(Modifier.width(DeckSpace.Sm))
            DeckButton(
                stringResource(Res.string.common_add),
                onClick = {
                    val kinds = NotifKind.entries.filter { notif[it] == true }.map { it.kind }
                    onAdd(t.build(input = text, notifKinds = kinds, relays = relays))
                },
                enabled = t.acceptsInput(text),   // [#578] PROFILE は npub / nprofile / hex として読めるときだけ
            )
        }
    }
}

/**
 * [#1036] グローバルのおすすめ。条件つきのグローバルを 1 タップで足す（いまは「日本語」だけ）。
 * 日本語以外の UI では、日本向けのリレーが国外からの接続を IP アドレスで制限することがある旨を添える。
 */
@Composable
private fun GlobalRecommendations(onAdd: (ColumnSpec) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        SectionCaption(stringResource(Res.string.global_recommended))
        Spacer(Modifier.height(DeckSpace.Xs))
        // 下の「リレーを選んで追加」と混ざらないよう、1 件ずつ面で囲む。
        Column(
            Modifier.fillMaxWidth()
                .background(DeckColors.Surface2, RoundedCornerShape(DeckRadius.Md))
                .padding(DeckSpace.Md),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = DeckSpace.Md)) {
                    Text(stringResource(Res.string.tpl_japanese), color = DeckColors.Text, fontSize = DeckType.Body, lineHeight = DeckType.LineTitle)
                    Text(
                        stringResource(Res.string.tpl_japanese_desc, japaneseColumnRelayHosts()),
                        color = DeckColors.Text3, fontSize = DeckType.Label, lineHeight = DeckType.LineDesc,
                    )
                }
                DeckButton(stringResource(Res.string.common_add), onClick = { onAdd(buildJapaneseColumn()) })
            }
            if (!isJapaneseUi()) {
                Spacer(Modifier.height(DeckSpace.Sm))
                Text(
                    stringResource(Res.string.tpl_japanese_ip_note),
                    color = DeckColors.Text2, fontSize = DeckType.Label, lineHeight = DeckType.LineDesc,
                )
            }
        }
    }
}

/** [#1036] 「日本語」カラムの既定のリレーをホスト名で並べた表示（"r.kojira.io, yabu.me"）。 */
internal fun japaneseColumnRelayHosts(): String =
    JAPANESE_COLUMN_RELAYS.joinToString(", ") { it.removePrefix("wss://") }

/** [#1036] UI が日本語か（端末の言語で見る。文言のリソースは ja とそれ以外の 2 つ）。 */
@Composable
internal fun isJapaneseUi(): Boolean = androidx.compose.ui.text.intl.Locale.current.language == "ja"

/** テンプレ → アイコン用の ColumnKind（表示のみ）。 */
private fun ColumnTemplate.toKindForIcon() = when (this) {
    ColumnTemplate.FOLLOWING -> app.nostrdeck.model.ColumnKind.FOLLOWING
    ColumnTemplate.GLOBAL -> app.nostrdeck.model.ColumnKind.GLOBAL
    ColumnTemplate.NOTIFICATIONS -> app.nostrdeck.model.ColumnKind.NOTIFICATIONS
    ColumnTemplate.DM -> app.nostrdeck.model.ColumnKind.DM
    ColumnTemplate.PROFILE -> app.nostrdeck.model.ColumnKind.PROFILE
    ColumnTemplate.SEARCH -> app.nostrdeck.model.ColumnKind.GLOBAL
    ColumnTemplate.HASHTAG -> app.nostrdeck.model.ColumnKind.HASHTAG
    ColumnTemplate.FAVS -> app.nostrdeck.model.ColumnKind.FAVS
    ColumnTemplate.CHANNEL_LIST -> app.nostrdeck.model.ColumnKind.CHANNEL_LIST   // [#792]
    ColumnTemplate.STATUS -> app.nostrdeck.model.ColumnKind.STATUS
}
