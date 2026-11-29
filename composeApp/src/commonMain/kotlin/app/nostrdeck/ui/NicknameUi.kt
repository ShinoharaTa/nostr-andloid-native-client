package app.nostrdeck.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.model.Nicknames
import app.nostrdeck.model.Profile
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*

/**
 * [#1040] 名前の 1 行。ニックネームを付けている相手は「**ニックネーム** 元の名前（薄く）」と並べる
 * （[realName] が元の名前。付けていなければ null で、[name] だけを出す）。
 * 幅が足りないときは元の名前から先に省く（ニックネームは最後まで残す）。
 */
@Composable
internal fun ProfileNameText(
    name: String,
    realName: String?,
    modifier: Modifier = Modifier,
    nameModifier: Modifier = Modifier,
    fontSize: TextUnit = DeckType.Sub,
    fontWeight: FontWeight = DeckWeight.Name,
) {
    if (realName.isNullOrBlank() || realName == name) {
        Text(
            name, color = DeckColors.Text, fontSize = fontSize, fontWeight = fontWeight,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier.then(nameModifier),
        )
        return
    }
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        // ニックネームは重みなし（先に測る）。残った幅だけを元の名前が使う。
        Text(
            name, color = DeckColors.Text, fontSize = fontSize, fontWeight = fontWeight,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = nameModifier,
        )
        Spacer(Modifier.width(DeckSpace.Xs))
        Text(
            realName, color = DeckColors.Text3, fontSize = DeckType.Label,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
    }
}

/** [#1040] [Profile] の名前の 1 行（ニックネームがあれば元の名前を添える）。 */
@Composable
internal fun ProfileNameText(
    profile: Profile,
    modifier: Modifier = Modifier,
    nameModifier: Modifier = Modifier,
    fontSize: TextUnit = DeckType.Sub,
    fontWeight: FontWeight = DeckWeight.Name,
) = ProfileNameText(
    profile.name.takeIf { it.isNotBlank() } ?: profile.pubkey.take(10), profile.realName,
    modifier, nameModifier, fontSize, fontWeight,
)

/**
 * [#1040] ニックネームの入力。空にして保存すると消える。保存は数秒かかる（直前にリレーから最新版を取り直す）ので、
 * その間は「保存中…」にして押せなくする。閉じるのは呼び出し側（[onSave] の結果を見て）。
 *
 * @param name ニックネームを付ける相手の元の名前（説明に出す）
 * @param current いまのニックネーム（無ければ null）
 * @param saving 保存中か
 */
@Composable
internal fun NicknameDialog(
    name: String,
    current: String?,
    saving: Boolean,
    onSave: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var text by remember { mutableStateOf(current.orEmpty()) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        containerColor = DeckColors.Surface,
        shape = RoundedCornerShape(DeckRadius.Lg),
        title = {
            Text(stringResource(Res.string.nick_dialog_title), color = DeckColors.Text, fontSize = DeckType.Title, fontWeight = DeckWeight.Strong)
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                HintText(stringResource(Res.string.nick_dialog_desc_fmt, name), color = DeckColors.Text2)
                Spacer(Modifier.size(DeckSpace.Md))
                DeckTextField(
                    value = text,
                    // 上限より長くは打てない（保存時にも Nicknames.clean で切る）。
                    onValueChange = { text = it.replace("\n", " ").take(Nicknames.MAX_LENGTH) },
                    placeholder = stringResource(Res.string.nick_placeholder),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            DeckTextButton(
                stringResource(if (saving) Res.string.common_saving else Res.string.common_save),
                color = if (saving) DeckColors.Text3 else DeckColors.Text,
                onClick = { if (!saving) onSave(Nicknames.clean(text)) },
            )
        },
        dismissButton = {
            DeckTextButton(
                stringResource(Res.string.common_cancel), color = DeckColors.Text3,
                onClick = { if (!saving) onDismiss() },
            )
        },
    )
}
