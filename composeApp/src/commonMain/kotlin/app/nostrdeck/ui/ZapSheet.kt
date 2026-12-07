package app.nostrdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import app.nostrdeck.data.ZapInvoiceResult
import app.nostrdeck.model.ChannelMessage
import app.nostrdeck.model.NoteUi
import app.nostrdeck.wallet.ZapWallet
import app.nostrdeck.theme.DeckColors
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.i18n.getString
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import androidx.compose.foundation.text.KeyboardOptions
import kotlinx.coroutines.launch

private val ZAP_PRESETS = listOf(21L, 100L, 500L, 1000L, 5000L, 10000L)

/**
 * [M13] NIP-57 Zap シート。金額(sats)を選び、任意コメントを添えて Zap を作成する。
 * 送信は「invoice を取得 → `lightning:` URI で外部ウォレットを起動」。ウォレット側で支払う。
 * [#993] iOS は設定で選んだウォレットの URL で開く（[app.nostrdeck.wallet.ZapWallet]）。開けなかったときや
 * ほかのウォレットで払いたいときのために「請求書をコピー」を出す。
 * [#1011] iOS の設定が「毎回選ぶ」（既定）なら、入っているウォレットが 2 つ以上のとき、請求書を取ってからシートの中に
 * 一覧を出して選ばせる。Android は OS の選ぶ画面（[rememberLightningOpener]）。
 * lud16 が無い相手には呼び出し側で出さない（⚡自体を非表示）。
 */
@Composable
fun ZapSheet(note: NoteUi, onDismiss: () -> Unit) = ZapSheetImpl(
    recipientPubkey = note.event.pubkey, recipientName = note.author.name,
    lud16 = note.author.lud16.orEmpty(), eventId = note.event.id, targetKind = note.event.kind,
    onDismiss = onDismiss,
)

/**
 * [#370] チャンネルメッセージ(NIP-28 / kind:42)への Zap。zap request(kind:9734)は
 * 通常ノートと同じ組み立て（対象の e タグ + 投稿者の p タグ + k=42）で発行する。
 * lud16 が無い相手には呼び出し側で出さない（メニュー項目自体を非表示）。
 */
@Composable
fun ChannelZapSheet(m: ChannelMessage, onDismiss: () -> Unit) = ZapSheetImpl(
    recipientPubkey = m.event.pubkey, recipientName = m.author.name,
    lud16 = m.author.lud16.orEmpty(), eventId = m.event.id, targetKind = m.event.kind,
    onDismiss = onDismiss,
)

/** プロフィールからの Zap（e タグ無し＝ユーザー宛。NIP-57 のプロフィール Zap）。 */
@Composable
fun ProfileZapSheet(pubkey: String, name: String, lud16: String, onDismiss: () -> Unit) = ZapSheetImpl(
    recipientPubkey = pubkey, recipientName = name, lud16 = lud16,
    eventId = null, targetKind = null, onDismiss = onDismiss,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ZapSheetImpl(
    recipientPubkey: String, recipientName: String, lud16: String,
    eventId: String?, targetKind: Int?, onDismiss: () -> Unit,
) {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val toast = rememberToaster()
    val clipboard = rememberClipboardCopy()
    // [#993] 請求書を開くウォレット（iOS だけ設定で選べる。ほかは端末の既定）。[#1011] null は「毎回選ぶ」
    val openLightning = rememberLightningOpener()
    val savedWallet by (repo?.zapWalletFlow()?.collectAsState()
        ?: remember { mutableStateOf<ZapWallet?>(null) })
    val wallet: ZapWallet? = if (zapWalletChoiceSupported) savedWallet else ZapWallet.SYSTEM

    var amount by remember { mutableStateOf(100L) }
    var custom by remember { mutableStateOf("") }
    var comment by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    // [#7] NWC: invoice 取得後に毎回確認ダイアログを出し、確定で pay_invoice する。
    val nwc by app.nostrdeck.wallet.NwcManager.stateFlow.collectAsState()
    // [#1098] 確認する請求書は、その請求書に書かれた額と組で持つ（取得中に画面の金額を変えても、確認に出す額と払う額がずれない）
    var confirmInvoice by remember { mutableStateOf<ZapInvoiceResult.Ok?>(null) }
    var lastInvoice by remember { mutableStateOf<String?>(null) }

    val effectiveAmount = custom.toLongOrNull()?.takeIf { it > 0 } ?: amount
    // [#993] 取った請求書。金額とコメントが同じ間は使い回す（コピーしてから ⚡ を押しても取り直さない）
    var fetched by remember { mutableStateOf<Pair<String, ZapInvoiceResult.Ok>?>(null) }
    /** 請求書を取る。[#1098] 頼んだ額どおりの請求書（[ZapInvoiceResult.Ok]）だけを使い回す・渡す。 */
    suspend fun invoiceNow(): ZapInvoiceResult {
        val key = "$effectiveAmount\n$comment"
        fetched?.takeIf { it.first == key }?.let { return it.second }
        val result = repo?.requestZapInvoice(
            recipientPubkey = recipientPubkey, lud16 = lud16,
            amountSats = effectiveAmount, comment = comment,
            eventId = eventId, targetKind = targetKind,
        ) ?: ZapInvoiceResult.Failed
        if (result is ZapInvoiceResult.Ok) fetched = key to result
        return result
    }
    /** 請求書を取れなかった理由の文言。 */
    suspend fun invoiceError(result: ZapInvoiceResult): String =
        if (result is ZapInvoiceResult.AmountMismatch) getString(Res.string.zap_invoice_amount_mismatch)
        else getString(Res.string.zap_invoice_failed)

    // [#1011] 開くウォレットを選んでいる請求書と、選べるウォレット（iOS の「毎回選ぶ」）。金額やコメントを変えたら閉じる
    var choosing by remember { mutableStateOf<Pair<String, List<ZapWallet>>?>(null) }
    LaunchedEffect(effectiveAmount, comment) { choosing = null }

    /** 請求書を [w] で開く。開けたらシートを閉じ、開けなければ理由を出す（請求書のコピーで払えるようシートは残す）。 */
    suspend fun openIn(invoice: String, w: ZapWallet) {
        if (openLightning(w.uriFor(invoice))) {
            choosing = null
            onDismiss()
        } else {
            error = if (w == ZapWallet.SYSTEM) getString(Res.string.zap_wallet_failed)
            else getString(Res.string.zap_wallet_open_failed_fmt, w.displayName)
        }
    }

    /**
     * 請求書を外部のウォレットで開く。設定で決めてあればそのウォレット。「毎回選ぶ」なら、入っているウォレットが
     * 2 つ以上のときだけ一覧を出す（1 つならそれ、無ければ端末の既定で開く）。
     */
    suspend fun openExternal(invoice: String) {
        val w = wallet ?: installedZapWallets().let { installed ->
            when (installed.size) {
                0 -> ZapWallet.SYSTEM
                1 -> installed.single()
                else -> {
                    error = null
                    choosing = invoice to installed
                    return
                }
            }
        }
        openIn(invoice, w)
    }

    Dialog(onDismissRequest = { if (!busy) onDismiss() }) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Lg)).background(DeckColors.Surface)
                .padding(DeckSpace.Lg),
        ) {
            Text("⚡ Zap", color = DeckColors.Text, fontSize = DeckType.Display, fontWeight = DeckWeight.Strong)
            Spacer(Modifier.size(DeckSpace.Xs))
            Text(
                stringResource(Res.string.zap_desc_fmt, recipientName),
                color = DeckColors.Text3, fontSize = DeckType.Label,
            )
            Spacer(Modifier.size(DeckSpace.Md))

            // 金額プリセット（sats）。
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ZAP_PRESETS.forEach { sats ->
                    val active = custom.isBlank() && amount == sats
                    Text(
                        "$sats",
                        color = if (active) DeckColors.Bg else DeckColors.Text,
                        fontSize = DeckType.Sub, fontWeight = if (active) DeckWeight.Strong else DeckWeight.Body,
                        modifier = Modifier.clip(RoundedCornerShape(DeckRadius.Full))
                            .background(if (active) DeckColors.Accent else DeckColors.Surface2)
                            .clickable { amount = sats; custom = "" }
                            .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                    )
                }
            }
            Spacer(Modifier.size(DeckSpace.Sm))
            DeckTextField(
                value = custom, onValueChange = { custom = it.filter { c -> c.isDigit() } },
                placeholder = stringResource(Res.string.zap_custom_amount), modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Spacer(Modifier.size(DeckSpace.Sm))
            DeckTextField(
                value = comment, onValueChange = { comment = it },
                placeholder = stringResource(Res.string.zap_comment), modifier = Modifier.fillMaxWidth(),
            )
            error?.let {
                Spacer(Modifier.size(DeckSpace.Sm))
                Text(it, color = DeckColors.Warn, fontSize = DeckType.Caption)
                // [#7] NWC 送金失敗時の逃げ道: 取得済み invoice を外部ウォレットで開ける。
                lastInvoice?.let { inv ->
                    Spacer(Modifier.size(DeckSpace.Sm))
                    DeckTextButton(stringResource(Res.string.nwc_open_external), onClick = {
                        scope.launch { openExternal(inv) }
                    })
                }
            }
            // [#1011] 開くウォレットを選ぶ（iOS の「毎回選ぶ」。入っているものと端末の既定）
            choosing?.let { (inv, installed) ->
                Spacer(Modifier.size(DeckSpace.Md))
                Text(stringResource(Res.string.zap_choose_wallet), color = DeckColors.Text2, fontSize = DeckType.Label)
                Spacer(Modifier.size(DeckSpace.Xs))
                Column(verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs)) {
                    (installed + ZapWallet.SYSTEM).forEach { w ->
                        Text(
                            if (w == ZapWallet.SYSTEM) stringResource(Res.string.zap_wallet_system) else w.displayName,
                            color = DeckColors.Text, fontSize = DeckType.Sub,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Md))
                                .background(DeckColors.Surface2)
                                .clickable { scope.launch { openIn(inv, w) } }
                                .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                        )
                    }
                }
            }
            // [#993] 請求書をコピー（ほかのウォレットに貼り付けて払う）。取っていなければ取ってからコピーする。
            if (!busy) {
                Spacer(Modifier.size(DeckSpace.Sm))
                DeckTextButton(
                    stringResource(Res.string.zap_copy_invoice),
                    color = DeckColors.Accent,
                    onClick = {
                        busy = true; error = null
                        scope.launch {
                            val result = invoiceNow()
                            busy = false
                            if (result is ZapInvoiceResult.Ok) {
                                clipboard(result.invoice)
                                toast(getString(Res.string.copied))
                            } else {
                                error = invoiceError(result)
                            }
                        }
                    },
                )
            }
            // [#7] ウォレット接続済みならアプリ内送金であることを示す（送金は毎回確認）。
            if (nwc != null) {
                Spacer(Modifier.size(DeckSpace.Sm))
                Text(stringResource(Res.string.nwc_via), color = DeckColors.Text3, fontSize = DeckType.Label)
            }
            Spacer(Modifier.size(DeckSpace.Md))

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.zap_to_fmt, lud16), color = DeckColors.Text3, fontSize = DeckType.Label,
                    modifier = Modifier.weight(1f))
                if (busy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = DeckColors.Text2)
                } else {
                    DeckTextButton(stringResource(Res.string.common_cancel), color = DeckColors.Text2, onClick = onDismiss)
                    Spacer(Modifier.width(DeckSpace.Sm))
                    DeckButton("⚡ $effectiveAmount", onClick = {
                        busy = true; error = null
                        scope.launch {
                            val result = invoiceNow()
                            busy = false
                            if (result !is ZapInvoiceResult.Ok) {
                                lastInvoice = null   // [#1098] 確かめられなかった請求書を「外部で開く」に残さない
                                error = invoiceError(result)
                            } else if (app.nostrdeck.wallet.NwcManager.isConfigured) {
                                // [#7] NWC: 毎回確認ダイアログを経てアプリ内で支払う。
                                lastInvoice = result.invoice
                                confirmInvoice = result
                            } else {
                                // 外部の Lightning ウォレットへ（[#993] iOS は設定で選んだウォレット。[#1011] 毎回選ぶ）
                                openExternal(result.invoice)
                            }
                        }
                    })
                }
            }
        }
    }

    // [#7] NWC の送金確認（毎回）。確定で pay_invoice、失敗はシートにエラー表示＋外部ウォレットの逃げ道。
    confirmInvoice?.let { confirm ->
        val inv = confirm.invoice
        DeckConfirmDialog(
            title = stringResource(Res.string.nwc_pay_confirm_title),
            // [#1098] 画面で選んでいる額ではなく、払う請求書に書かれた額を出す
            text = stringResource(Res.string.nwc_pay_confirm_fmt, confirm.amountSats.toString(), recipientName),
            confirmLabel = stringResource(Res.string.nwc_pay_confirm),
            onConfirm = {
                confirmInvoice = null
                busy = true; error = null
                scope.launch {
                    runCatching { app.nostrdeck.wallet.NwcManager.payInvoice(inv) }
                        .onSuccess {
                            busy = false
                            toast(getString(Res.string.nwc_paid))
                            onDismiss()
                        }
                        .onFailure { t ->
                            busy = false
                            error = getString(Res.string.nwc_pay_failed_fmt, t.message ?: "")
                        }
                }
            },
            onDismiss = { confirmInvoice = null },
        )
    }
}
