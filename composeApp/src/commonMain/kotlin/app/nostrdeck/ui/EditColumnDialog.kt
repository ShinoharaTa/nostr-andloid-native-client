package app.nostrdeck.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.nostrdeck.model.ColumnConfig
import app.nostrdeck.model.NotifKind
import app.nostrdeck.model.acceptsInput
import app.nostrdeck.model.build
import app.nostrdeck.model.editTemplate
import app.nostrdeck.model.editText
import app.nostrdeck.model.editRelays
import app.nostrdeck.state.DeckState
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.model.ContentLang
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight

/**
 * カラムのフィルター再設定ダイアログ（⋯メニュー →「フィルターを編集」）。
 * AddColumnSheet と同じ入力（テキスト / 通知種別チェック）を現在値プリフィルで出し、
 * 保存で [DeckState.updateColumn]（id/pinned/order は維持・filter/タイトルを差し替え）。
 */
@Composable
fun EditColumnDialog(state: DeckState) {
    val id = state.editingColumnId ?: return
    val spec = state.columns.firstOrNull { it.id == id }
    val template = spec?.editTemplate()
    if (spec == null || template == null) {
        state.editingColumnId = null
        return
    }

    val repo = LocalRepository.current
    var text by remember(id) { mutableStateOf(spec.editText()) }
    var relays by remember(id) { mutableStateOf(spec.editRelays()) }
    val kinds = remember(id) {
        mutableStateMapOf<NotifKind, Boolean>().apply {
            NotifKind.entries.forEach { put(it, it.kind in spec.filter.kinds) }
        }
    }
    val canSave = template.acceptsInput(text)   // [#578] PROFILE は npub / nprofile / hex として読めるときだけ

    AlertDialog(
        onDismissRequest = { state.editingColumnId = null },
        containerColor = DeckColors.Surface,
        shape = RoundedCornerShape(DeckRadius.Lg),
        title = {
            // [#1036] 言語で絞るグローバルは、カラムのタイトル（「日本語」）で出す。
            val label = if (spec.filter.lang != null) columnDisplayTitle(spec.title) else stringResource(template.label)
            Text(stringResource(Res.string.edit_filter_title_fmt, label),
                color = DeckColors.Text, fontSize = DeckType.Title, fontWeight = DeckWeight.Strong)
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                when (template.config) {
                    ColumnConfig.TEXT -> DeckTextField(
                        value = text, onValueChange = { text = it },
                        placeholder = template.hint?.let { stringResource(it) } ?: "",
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ColumnConfig.RELAY_SET -> Column {
                        // [#1036] 絞り込みの条件はここでは変えられない（保存しても残る）。何で絞っているかを出す。
                        if (spec.filter.lang == ContentLang.JA) {
                            HintText(
                                stringResource(
                                    if (spec.filter.withFollows) Res.string.japanese_filter_note_follows
                                    else Res.string.japanese_filter_note,
                                ),
                                color = DeckColors.Text2,
                            )
                            if (!isJapaneseUi()) {
                                Spacer(Modifier.size(DeckSpace.Xs))
                                HintText(stringResource(Res.string.tpl_japanese_ip_note))
                            }
                            Spacer(Modifier.size(DeckSpace.Md))
                        }
                        RelaySetEditor(initial = relays, onChange = { relays = it })
                    }
                    ColumnConfig.NOTIF_FILTER -> Column {
                        SectionCaption(stringResource(Res.string.add_column_kinds))
                        Spacer(Modifier.size(DeckSpace.Xs))
                        NotifKind.entries.forEach { k ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = kinds[k] == true, onCheckedChange = { kinds[k] = it },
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
            }
        },
        confirmButton = {
            DeckTextButton(stringResource(Res.string.common_save), color = if (canSave) DeckColors.Text else DeckColors.Text3, onClick = {
                if (canSave) {
                    val selected = NotifKind.entries.filter { kinds[it] == true }.map { it.kind }
                    // [#1036] 絞り込みの条件（言語・フォロー中を含めるか）は、編集で作り直しても残す。
                    val newSpec = template.build(
                        input = text, notifKinds = selected, relays = relays,
                        lang = spec.filter.lang, withFollows = spec.filter.withFollows,
                    )
                    // テキスト系フィルターの変更はキャッシュを破棄してリロード。
                    // RELAY_SET は配信先の変更のみで DB 内容は同じ（グローバル）なので破棄しない。
                    if (template.config == ColumnConfig.TEXT) {
                        repo?.purgeFeedCache(spec.filter)
                        repo?.purgeFeedCache(newSpec.filter)
                    }
                    state.updateColumn(id, newSpec)
                    state.editingColumnId = null
                }
            })
        },
        dismissButton = {
            DeckTextButton(stringResource(Res.string.common_cancel), color = DeckColors.Text3, onClick = { state.editingColumnId = null })
        },
    )
}
