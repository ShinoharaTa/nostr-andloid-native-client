package app.nostrdeck.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.automirrored.outlined.Reply
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.AddReaction
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.sp
import app.nostrdeck.crypto.Nip19
import app.nostrdeck.model.NoteUi
import app.nostrdeck.model.cardedUrlsToHide
import app.nostrdeck.model.removeUrls
import app.nostrdeck.model.Nip05Display
import app.nostrdeck.model.NoteAccentStyle
import app.nostrdeck.model.NoteAccentKind
import app.nostrdeck.model.ReactionUi
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import app.nostrdeck.theme.DeckColors
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.i18n.getString
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckDensity
import app.nostrdeck.theme.scaledByText
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 1ノート。アクションはアイコンのみ（数値は出さない）:
 *  - 💬返信([onReply]) / 🔁リポスト(メニュー: リポスト=kind:6 / 引用リポスト=[onQuote]) /
 *    ⚡Zap / ♡リアクション(kind:7 "+", トグル)。
 * プロフィールへは著者アバター/名前タップ([onAuthorClick])のみ。本文タップは外側の onNoteClick。
 */
@Composable
fun NoteItem(
    note: NoteUi,
    modifier: Modifier = Modifier,
    // [perf] タップは modifier ではなくこの callback で受ける。呼び出し側で Modifier.clickable を
    // 毎回生成すると modifier 引数が毎回別インスタンスになり NoteItem が skip されず、新着 emit の
    // たびに可視ノートが全再コンポーズしてしまうため（clickable は NoteItem 内部で適用する）。
    onClick: (() -> Unit)? = null,
    onReply: (() -> Unit)? = null,
    onQuote: (() -> Unit)? = null,
    onAuthorClick: ((String) -> Unit)? = null,
    // [#14] キーボードショートカットで選択中のとき、背景を強調＋左にアクセントバーを描く。
    selected: Boolean = false,
    // [#793] パブリックチャットの発言（note.chatChannel あり）の「#チャンネル名 で発言」行のタップ。チャンネル id を渡す。
    onChannelClick: ((channelId: String) -> Unit)? = null,
    // [#1073] プロフィールのピン留めの投稿として出す（上に「📌 固定された投稿」の 1 行）。
    showPinnedLabel: Boolean = false,
) {
  val repo = LocalRepository.current
  val scope = rememberCoroutineScope()
  // [#1117] 署名を伴う発行（リポスト・リアクション・通報）の入口。署名の失敗（拒否・時間切れ・解錠前）で落とさず、トーストで知らせる。
  val launchSigned = rememberSignedLauncher(scope)
  val clipboard = rememberClipboardCopy()
  val me by (repo?.loggedInPubkey()?.collectAsState(null) ?: remember { mutableStateOf<String?>(null) })
  val bookmarks by (repo?.bookmarkIdsFlow()?.collectAsState() ?: remember { mutableStateOf(emptyList<String>()) })
  val pinned by (repo?.pinnedIdsFlow()?.collectAsState() ?: remember { mutableStateOf(emptyList<String>()) })
  val zapTotals by (repo?.zapTotalsFlow()?.collectAsState() ?: remember { mutableStateOf(emptyMap<String, Long>()) })
  // [perf] zapTotals は zap 受信の度に Map 全体が差し替わる。全項目を素で読むと、可視ノートが
  // 一斉に再コンポーズされスクロールが詰まる。derivedStateOf でこのノートの値だけに依存させ、
  // 自分の zap 合計が変わったときのみ再コンポーズする。
  val zapSats by remember(note.event.id) { derivedStateOf { zapTotals[note.event.id] ?: 0L } }
  // [#932] リアクションの数。画面に出ている間だけ数える対象にする（設定で切っていれば出さず、取得もしない）。
  // zapTotals と同じく、Map 全体の差し替えで全項目が描き直されないよう、このノートの値だけに依存させる。
  val showReactionCounts by (repo?.showReactionCountsFlow()?.collectAsState() ?: remember { mutableStateOf(false) })
  val reactionCounts by (repo?.reactionCountsFlow()?.collectAsState() ?: remember { mutableStateOf(emptyMap<String, Int>()) })
  val reactionCount by remember(note.event.id) { derivedStateOf { reactionCounts[note.event.id] ?: 0 } }
  DisposableEffect(repo, note.event.id, showReactionCounts) {
      val id = note.event.id
      if (showReactionCounts && repo != null) {
          repo.acquireReactionCount(id)
          onDispose { repo.releaseReactionCount(id) }
      } else {
          onDispose {}
      }
  }
  val defaultReaction by (repo?.defaultReactionFlow()?.collectAsState() ?: remember { mutableStateOf("+" to null) })
  var repostMenu by remember { mutableStateOf(false) }
  var moreMenu by remember { mutableStateOf(false) }
  var showZap by remember { mutableStateOf(false) }
  var showReactionPicker by remember { mutableStateOf(false) }
  // ファボ/リアクションの取り消しは kind:5（削除イベント）の発行を伴うため、確認を挟む。
  var confirmUnreact by remember { mutableStateOf(false) }
  // [#1139] ♡ の連打よけ（送信中と、結果がこの行の表示に届くまでは受け付けない。[DefaultReactionGate]）。
  val reactGate = remember(note.event.id) { DefaultReactionGate() }
  // [#93] フォロー解除は kind:3（フォローリスト）の再発行を伴うため、確認を挟む。
  var confirmUnfollow by remember { mutableStateOf(false) }
  // [#94] ミュートは表示への影響が大きいため、確認してから実行する。
  var confirmMute by remember { mutableStateOf(false) }
  var confirmBlock by remember { mutableStateOf(false) }   // [#963]
  // [#319] 削除リクエストの確認。取り消せない発行なので必ず挟む。
  var confirmDelete by remember { mutableStateOf(false) }
  val toast = rememberToaster()
  // [#6] NIP-56 通報ダイアログ。
  var showReport by remember { mutableStateOf(false) }
  // [#351] 開発者モード: イベントJSONビューア。
  var showJson by remember { mutableStateOf(false) }
  // [#356] オンデバイス翻訳。結果はノート単位に保持し、メニューで表示/非表示をトグルする。
  var translation by remember(note.event.id) { mutableStateOf<String?>(null) }
  var translating by remember(note.event.id) { mutableStateOf(false) }
  var showTranslation by remember(note.event.id) { mutableStateOf(false) }
  // [#5] NIP-36 コンテンツ警告: 既定は折りたたみ、タップで開く。
  var cwRevealed by remember(note.event.id) { mutableStateOf(false) }
  // 著者(アバター/名前)タップでプロフィールを開く。
  val authorTap: Modifier = if (onAuthorClick != null) Modifier.clickable { onAuthorClick(note.event.pubkey) } else Modifier
  // [#14] 選択ハイライト（背景 Surface2 ＋ 左 3dp アクセントバー）。キー操作時のみ true。
  val selFill = DeckColors.Surface2
  val selBar = DeckColors.Accent
  val base = if (onClick != null) modifier.fillMaxWidth().clickable(onClick = onClick) else modifier.fillMaxWidth()
  // [#256][#257] ノート種別の視覚表示（既定 NONE=従来の見た目）。
  // 種別判定は NoteUi が持つ情報から: リポスト > 引用 > リアクション > リプライ の優先順で1つに決める
  // （リポストされた引用など複数該当し得るため、外側の行為＝リポストを優先する）。
  val accentStyle by (repo?.noteAccentStyleFlow()?.collectAsState() ?: remember { mutableStateOf(NoteAccentStyle.NONE) })
  val accentKind: NoteAccentKind? = when {
      note.repostedBy != null -> NoteAccentKind.REPOST
      note.quoted != null -> NoteAccentKind.QUOTE
      note.event.kind == 7 -> NoteAccentKind.REACTION
      note.isReply -> NoteAccentKind.REPLY
      else -> null
  }
  val accentColor = accentKind?.let { DeckColors.kindColor(it) }
  val withAccent = if (accentColor == null || accentStyle == NoteAccentStyle.NONE) {
      base
  } else {
      base.drawBehind {
          when (accentStyle) {
              // 塗りは薄く（本文の可読性を落とさない）。ライトでもダークでも同じ alpha で成立する濃さ。
              NoteAccentStyle.BACKGROUND -> drawRect(accentColor.copy(alpha = 0.14f))
              // ラインは選択バー(3dp)と紛れないよう 2dp・左端。
              NoteAccentStyle.LINE -> drawRect(color = accentColor, size = Size(2.dp.toPx(), size.height))
              NoteAccentStyle.NONE -> Unit
          }
      }
  }
  // 選択ハイライトは種別表示より前面（キー操作のフィードバックを潰さない）。
  val rootModifier = if (selected) withAccent.drawBehind {
      drawRect(selFill)
      drawRect(color = selBar, size = Size(3.dp.toPx(), size.height))
  } else withAccent
  Column(rootModifier) {
    if (showPinnedLabel) PinnedHeader(Modifier.padding(start = DeckSpace.Md, top = DeckSpace.Sm))
    note.repostedBy?.let {  // [M8-repost][#254] 🔁 (アバター) 名前
        RepostHeader(it, Modifier.padding(start = DeckSpace.Md, top = DeckSpace.Sm))
    }
    // [#793] パブリックチャットの発言は、どのチャンネルでの発言かを返信元と同じ体裁の1行で上に出す
    // （# が印になるので ◁ は付けない）。名前（kind:40）が届くまでは仮の文言。タップでルームを開く。
    note.chatChannel?.let { ch ->
        ReplyContextLine(
            name = null,
            content = ch.name?.let { stringResource(Res.string.feed_chat_in_channel_fmt, it) }
                ?: stringResource(Res.string.feed_chat_in_channel_unknown),
            showIcon = false,
            onClick = onChannelClick?.let { open -> { open(ch.id) } },
            modifier = Modifier.padding(start = DeckSpace.Md, end = DeckSpace.Md, top = DeckSpace.Sm),
        )
    }
    // [#254] 返信(NIP-10)の返信元は**アバター/名前の上**に1行プレビュー（◁ 名前: 本文…）。
    // 「◁ 返信元の内容」→「(アイコン) 名前…」の順に読めるようにする。リポストヘッダと同じ位置。
    note.replyParent?.let { parent ->
        // [#254] 引用カード同様、タップで親ノート（返信元）を開ける。
        val nav = LocalNoteNav.current
        ReplyContextLine(
            name = parent.author.name,
            // [#1133] 注意書き（NIP-36）つきの返信元は、本文を出さず「センシティブな内容」だけ。
            content = replyPreviewContent(parent, stringResource(Res.string.cw_sensitive)),
            avatarSeed = parent.event.pubkey,
            avatarUrl = parent.author.pictureUrl,
            onClick = nav?.let { { it.onEvent(parent.event.id) } },
            modifier = Modifier.padding(start = DeckSpace.Md, end = DeckSpace.Md, top = DeckSpace.Sm),
        )
    }
    // [#380] NIP-22 コメント(kind:1111)で親を NoteUi に解決できていない間の汎用文脈行。
    // 外部URLルートはホスト名、それ以外はルート kind、どちらも無ければ取得中の表示。
    if (note.replyParent == null) note.commentRoot?.let { ref ->
        val nav = LocalNoteNav.current
        val label = when {
            ref.external != null -> stringResource(Res.string.comment_root_url_fmt, externalRefLabel(ref.external!!))
            ref.kind != null -> stringResource(Res.string.comment_root_kind_fmt, ref.kind.toString())
            else -> stringResource(Res.string.comment_root_loading)
        }
        ReplyContextLine(
            name = null, content = label,
            onClick = ref.eventId?.let { id -> nav?.let { { it.onEvent(id) } } },
            modifier = Modifier.padding(start = DeckSpace.Md, end = DeckSpace.Md, top = DeckSpace.Sm),
        )
    }
    // [#675] 廃人モードは「1行目 = アバター + 名前 + 時刻、本文・メディア・アクション行はその下に全幅」。
    // アバターを外側の Row から名前行の先頭へ移すだけで、本文側の構造は通常と共通にする。
    val dense = DeckDensity.isDense
    Row(Modifier.fillMaxWidth().padding(horizontal = DeckDensity.NotePadX, vertical = DeckDensity.NotePadY)) {
        if (!dense) {
            // アバターを少し下げて名前の文字位置に揃える。
            Avatar(note.author.name, note.author.pictureUrl, Modifier.padding(top = DeckSpace.Xs).then(authorTap),
                size = DeckDimens.AvatarSize, pubkey = note.event.pubkey)   // [#378] 猫耳判定用
            Spacer(Modifier.width(DeckSpace.Sm))
        }
        Column(Modifier.weight(1f)) {
            if (dense) {
                // [#675] 名前はアバターの縦中央に揃える（Web は上端揃え。ネイティブは行を低くできる中央揃え）。
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(note.author.name, note.author.pictureUrl, authorTap,
                        size = DeckDensity.AvatarSize, pubkey = note.event.pubkey)
                    Spacer(Modifier.width(DeckDensity.NoteGap))
                    NoteMetaLine(note, authorTap, Modifier.weight(1f))
                }
            } else {
                NoteMetaLine(note, authorTap)
            }
            // [施策4] 名前行(ヘッダ群)↔本文は Sm で段差を付け、テキスト羅列→UIブロック化。
            Spacer(Modifier.size(DeckDensity.NoteGap))
            // [#5] NIP-36 コンテンツ警告: 未開封なら本文/メディアを隠して警告のみ表示。
            val cw = note.contentWarning
            if (cw != null && !cwRevealed) {
                ContentWarningFold(cw) { cwRevealed = true }
            } else {
            // メディアURLを除去した本文（画像/動画は下にカードで表示する）。NIP-30 絵文字は画像化。
            // [#326] カードを出した一般リンク(OGP/YouTube/Spotify)の URL も設定に従って畳む。
            // 判定は LinkEmbeds と同じ visibleEmbeds 由来なので、カードが出ないものは残る。
            val embedPrefs by (repo?.embedPrefsFlow()?.collectAsState()
                ?: remember { mutableStateOf(app.nostrdeck.model.EmbedPrefs()) })
            val bodyText = remember(note.text, note.event.content, embedPrefs) {
                val base = note.text ?: note.event.content
                val hide = cardedUrlsToHide(note.event.content, embedPrefs)
                if (hide.isEmpty()) base else removeUrls(base, hide) ?: ""
            }
            // メディアのみの投稿は本文が空文字になる。空の Text を描くと無駄な行高が出るので飛ばす。
            if (bodyText.isNotBlank()) {
                CollapsibleText(bodyText, emojis = note.customEmojis, authorPubkey = note.event.pubkey) // [M8-collapse][#378]
            }

            // [#356] 翻訳は原文の下に別ブロックで表示する（原文は残し、突き合わせて読めるように）。
            // 初回はモデルのダウンロードが走り数秒かかることがあるため、その間はスピナーを出す。
            if (translating || (showTranslation && translation != null)) {
                Spacer(Modifier.size(DeckDensity.NoteGap))
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(DeckRadius.Sm))
                        .background(DeckColors.Surface2)
                        .padding(DeckSpace.Sm),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(Res.string.note_translation_caption),
                            color = DeckColors.Text3, fontSize = DeckType.Label,
                        )
                        if (translating) {
                            Spacer(Modifier.width(DeckSpace.Xs))
                            CircularProgressIndicator(
                                color = DeckColors.Text3, strokeWidth = 1.5.dp, modifier = Modifier.size(12.dp),
                            )
                        }
                    }
                    translation?.takeIf { showTranslation }?.let {
                        Spacer(Modifier.size(DeckSpace.Xs))
                        CollapsibleText(it, emojis = note.customEmojis, authorPubkey = note.event.pubkey)
                    }
                }
            }

            // [M8-repost] 引用リポスト（q タグ）の埋め込みカード（従来どおり）
            note.quoted?.let {
                Spacer(Modifier.size(DeckDensity.NoteGap))
                QuotedNoteCard(it)
            }

            // 画像: 1枚=単一 / 複数=グリッド / 10枚以上=カルーセル。タップで Lightbox。
            if (note.images.isNotEmpty()) {
                Spacer(Modifier.size(DeckDensity.NoteGap))
                NoteImages(note.images, imeta = note.imeta)
            }
            // [M14] リンク埋め込み（YouTube/Spotify/OGP）。設定で表示可否/画像読込を制御。
            // [#140] imeta はタイムライン経路だと event.tags が空のため NoteUi.imeta から渡す。
            // [#326] 検出には**元の本文**を渡す。note.text は動画URLが剥がれているので、
            // そちらを渡すとインラインプレイヤーが出なくなる。
            LinkEmbeds(
                note.event.content, tags = note.event.tags,
                imeta = note.imeta, modifier = Modifier.padding(top = DeckDensity.NoteGap),
            )
            // [#217] 本文が参照する naddr(kind:30023 長文記事)を OGP 風カードで展開。
            NoteNaddrEmbeds(note.event.content)
            }
            // [#423] 自分の投稿で受理を確認できていないもの。アクション行は幅が埋まっている(#348)ので
            // 別の行に出す。押すと [再送] [下書きに戻す]。
            if (note.unsent && note.event.pubkey == me && repo != null) {
                Spacer(Modifier.size(DeckDensity.NoteGap))
                UnsentChip(note.event.id, repo)
            }
            // [施策4] 本文/メディア↔アクション群は Md で明確に分離（別ブロック化）。
            // [#675] = NoteGap + ActionRowMy（通常 8+4=12dp / 廃人 4+0=4dp。Web の .main gap + .footer margin-top）。
            Spacer(Modifier.size(DeckDensity.NoteGap + DeckDensity.ActionRowMy))
            // アクションはアイコンのみ・左揃え。返信/リポスト/♡/絵文字を左に密に、Zap だけ右端へ。
            // 40dpタッチ箱の内側余白ぶん左へ寄せ、先頭アイコンの左端を本文テキストに光学的に揃える。
            // [#695][#675] 廃人モードは返信〜Zap を右寄せ（左に隙間）にして右手の親指で届くようにし、
            // ⋯ は右端のまま。ボタン群と ⋯ の間は Xs（Web と同じ）。光学合わせは右側（⋯ の右端を本文の右端へ）。
            val iconInset = (DeckDensity.ActionSize - DeckDimens.IconMd) / 2
            // [reaction] アクションボタンの左右間隔を +20%（DeckSpace.Xs）広げる。
            Row(
                Modifier.fillMaxWidth().offset(x = if (dense) iconInset else -iconInset),
                horizontalArrangement = Arrangement.spacedBy(DeckSpace.Xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (dense) Spacer(Modifier.weight(1f))
                // 返信〜Zap。廃人モードは中心間隔を通常（TouchTargetSm + Xs）と同じにして詰めすぎない。
                Row(
                    horizontalArrangement = Arrangement.spacedBy(if (dense) DeckDensity.DenseActionGap else DeckSpace.Xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionButton(Icons.AutoMirrored.Outlined.Reply, DeckColors.Text3, onClick = onReply)
                    Box {
                        ActionButton(
                            Icons.Outlined.Repeat,
                            if (note.mineReposted) DeckColors.Boost else DeckColors.Text3,
                            onClick = { repostMenu = true },
                        )
                        DeckDropdownMenu(expanded = repostMenu, onDismissRequest = { repostMenu = false }) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.note_repost)) },
                                onClick = { repostMenu = false; launchSigned { repo?.publishRepost(note.event) } },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.note_quote_repost)) },
                                onClick = { repostMenu = false; onQuote?.invoke() },
                            )
                        }
                    }
                    // デフォルトリアクション（設定で ♡/☆/絵文字を変更可）。押すと送信し、押下状態になる。
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        DefaultReactionButton(
                            content = defaultReaction.first, active = note.mineReacted,
                            // [#1139] 処理中は押せなくする。素早く 2 回押すと、2 回目が手元に入った自分の kind:7 を見つけて
                            // 確認なしで取り消し（kind:5）を出していた（署名が遅いと、逆に kind:7 を 2 つ出していた）。
                            enabled = !reactGate.busy(note.mineReacted),
                            onClick = {
                                // 付与済み→取り消し(kind:5)は確認を挟む。未付与→即送信。絵文字ピッカーは別途何度でも可。
                                when (reactionTap(note.mineReacted, reactGate.busy(note.mineReacted))) {
                                    ReactionTap.IGNORE -> Unit
                                    ReactionTap.CONFIRM_UNREACT -> confirmUnreact = true
                                    ReactionTap.SEND -> {
                                        val shown = note.mineReacted
                                        launchSigned { reactGate.run(shown, expect = true) { repo?.reactWithDefault(note.event) } }
                                    }
                                }
                            },
                        )
                        // [#932] 付いたリアクションの数（すべての絵文字の合計）。ボタンの余白の分だけ左へ寄せ、
                        // 寄せた分は幅からも引く（offset だけだと右に空きが残り、隣のボタンとの間隔が広がる）
                        if (showReactionCounts && reactionCount > 0) {
                            Text(
                                formatSats(reactionCount.toLong()), color = DeckColors.Text3, fontSize = DeckType.Label,
                                modifier = Modifier.layout { measurable, constraints ->
                                    val p = measurable.measure(constraints)
                                    val shift = DeckSpace.Xs.roundToPx()
                                    layout((p.width - shift).coerceAtLeast(0), p.height) { p.place(-shift, 0) }
                                },
                            )
                        }
                    }
                    // 絵文字リアクション（ピッカーから任意の Unicode/カスタム絵文字で kind:7）。
                    ActionButton(Icons.Outlined.AddReaction, DeckColors.Text3, onClick = { showReactionPicker = true })
                    // Zap は絵文字の隣。lud16 があれば送信可、Zap 受領があれば合計 sats を表示。
                    if (!note.author.lud16.isNullOrBlank() || zapSats > 0) {
                        ZapAction(
                            sats = zapSats,
                            tint = if (zapSats > 0) DeckColors.Zap else DeckColors.Text3,
                            onClick = if (!note.author.lud16.isNullOrBlank()) ({ showZap = true }) else null,
                        )
                    }
                }
                if (!dense) Spacer(Modifier.weight(1f))
                // 3点リーダー（追加操作）は右端。ミュート/各種コピー。
                Box {
                    ActionButton(Icons.Outlined.MoreHoriz, DeckColors.Text3, onClick = { moreMenu = true })
                    val note1 = remember(note.event.id) { runCatching { Nip19.hexToNote(note.event.id) }.getOrNull() }
                    // [#411] 共有用 nevent にはリレーヒントを1本入れる。ヒントの解決は Repository 側
                    // （suspend）なので、まずヒント無しで出しておき、取れ次第差し替える。
                    val neventState = produceState(
                        runCatching { Nip19.hexToNevent(note.event.id, author = note.event.pubkey, kind = note.event.kind) }.getOrNull(),
                        note.event.id,
                    ) {
                        val relays = runCatching { repo?.relayHintsFor(note.event.id) }.getOrNull().orEmpty()
                        if (relays.isNotEmpty()) {
                            runCatching {
                                Nip19.hexToNevent(note.event.id, author = note.event.pubkey, relays = relays, kind = note.event.kind)
                            }.getOrNull()?.let { value = it }
                        }
                    }
                    val nevent = neventState.value
                    val isBookmarked = note.event.id in bookmarks
                    val isPinned = note.event.id in pinned
                    val isMine = note.event.pubkey == me
                    DeckDropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                        // [#312] 投稿元クライアント（NIP-89 client タグ）。一覧の行に文字を足すと
                        // カラム幅が固定の Deck では必ず幅の奪い合いになるので、幅が内容に追従する
                        // メニューの見出しとして出す。タップ対象ではないので項目にはしない。
                        note.clientName?.let { client ->
                            Text(
                                stringResource(Res.string.note_posted_via_fmt, client),
                                color = DeckColors.Text3, fontSize = DeckType.Label,
                                modifier = Modifier.padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                            )
                            HorizontalDivider(color = DeckColors.Border)
                        }
                        // --- 操作系 ---
                        // [#93] 他人の投稿はフォロー状態に応じてトグル表示。フォローは即実行、
                        // 解除は kind:3 の再発行で破壊的なため確認ダイアログを挟む。
                        if (!isMine) {
                            val isFollowing by (repo?.isFollowingFlow(note.event.pubkey)?.collectAsState(false)
                                ?: remember { mutableStateOf(false) })
                            DropdownMenuItem(
                                text = { Text(if (isFollowing) stringResource(Res.string.note_unfollow) else stringResource(Res.string.note_follow)) },
                                onClick = {
                                    moreMenu = false
                                    if (isFollowing) confirmUnfollow = true
                                    else repo?.setFollowing(note.event.pubkey, follow = true)   // [#1032] 処理中の 2 回目は無視される
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(if (isBookmarked) stringResource(Res.string.note_unbookmark) else stringResource(Res.string.note_bookmark)) },
                            onClick = {
                                moreMenu = false
                                // [#1139] 発行の前に自分のリストを取り直すので数秒かかる。この行のスコープは行と一緒に止まり、
                                // 行が画面から外れると黙って中断されていたので、最後までやりきる（ミュートと同じ）。
                                scope.launch { withContext(NonCancellable) { repo?.toggleBookmark(note.event.id) } }
                            },
                        )
                        // 自分の投稿だけ「プロフィールに固定」。他人はミュート。
                        if (isMine) {
                            DropdownMenuItem(
                                text = { Text(if (isPinned) stringResource(Res.string.note_unpin_profile) else stringResource(Res.string.note_pin_profile)) },
                                onClick = {
                                    moreMenu = false
                                    // [#1139] ブックマークと同じく、行が画面から外れても最後までやりきる。
                                    scope.launch { withContext(NonCancellable) { repo?.togglePinned(note.event.id) } }
                                },
                            )
                            // [#319] NIP-09 削除リクエスト。自分の投稿だけ。確実に消える操作では
                            // ないので Warn 色にし、確認ダイアログでその旨を明示する。
                            DropdownMenuItem(
                                text = {
                                    Text(stringResource(Res.string.note_request_delete), color = DeckColors.Warn)
                                },
                                onClick = { moreMenu = false; confirmDelete = true },
                            )
                        } else {
                            // [#94] ミュート済みなら「ミュートを解除」に切替。ミュートは確認してから実行する。
                            // [#963] ミュート（非公開）とブロック（公開）の両方を出す。ブロック中なら解除だけ。
                            val mutedUsers by (repo?.mutedUsersFlow()?.collectAsState(emptySet())
                                ?: remember { mutableStateOf(emptySet<String>()) })
                            val blockedUsers by (repo?.blockedUsersFlow()?.collectAsState(emptySet())
                                ?: remember { mutableStateOf(emptySet<String>()) })
                            val isBlocked = note.event.pubkey in blockedUsers
                            val isMuted = !isBlocked && note.event.pubkey in mutedUsers
                            if (isBlocked) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.note_unblock_user)) },
                                    onClick = {
                                        moreMenu = false
                                        // 行がすぐ消えてもやりきる（この行のスコープは行と一緒に止まる）
                                        scope.launch {
                                            withContext(NonCancellable) {
                                                toast(
                                                    if (repo?.unmuteUser(note.event.pubkey) == true) getString(Res.string.note_unblocked_toast)
                                                    else getString(Res.string.note_mute_locked)
                                                )
                                            }
                                        }
                                    },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text(if (isMuted) stringResource(Res.string.note_unmute_user) else stringResource(Res.string.note_mute_user)) },
                                    onClick = {
                                        moreMenu = false
                                        if (isMuted) scope.launch {
                                            withContext(NonCancellable) {
                                                toast(
                                                    if (repo?.unmuteUser(note.event.pubkey) == true) getString(Res.string.note_unmuted_toast)
                                                    else getString(Res.string.note_mute_locked)
                                                )
                                            }
                                        } else confirmMute = true
                                    },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.note_block_user)) },
                                    onClick = { moreMenu = false; confirmBlock = true },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.note_report), color = DeckColors.Warn) },
                                onClick = { moreMenu = false; showReport = true },
                            )
                        }
                        HorizontalDivider(color = DeckColors.Border)
                        // [#356] ワンタップ翻訳(端末の表示言語へ)。対応プラットフォームのみ。
                        // 結果は保持するので、2回目以降のトグルは翻訳し直さない。
                        if (translationSupported && (note.text ?: note.event.content).isNotBlank()) {
                            val targetLang = androidx.compose.ui.text.intl.Locale.current.language
                            DropdownMenuItem(
                                text = {
                                    Text(stringResource(if (showTranslation) Res.string.note_hide_translation else Res.string.note_translate))
                                },
                                onClick = {
                                    moreMenu = false
                                    when {
                                        showTranslation -> showTranslation = false
                                        translation != null -> showTranslation = true
                                        !translating -> scope.launch {
                                            translating = true
                                            val result = translateText(
                                                note.text?.takeIf { it.isNotBlank() } ?: note.event.content,
                                                targetLang,
                                            )
                                            translating = false
                                            if (result == null) toast(getString(Res.string.note_translate_failed))
                                            else { translation = result; showTranslation = true }
                                        }
                                    }
                                },
                            )
                        }
                        // --- コピー系 ---
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.note_copy_text)) },
                            onClick = {
                                moreMenu = false
                                clipboard(note.text?.takeIf { it.isNotBlank() } ?: note.event.content)   // [#326] メディアのみでも空をコピーしない
                            },
                        )
                        if (nevent != null || note1 != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.note_copy_link)) },
                                onClick = {
                                    moreMenu = false
                                    clipboard("https://njump.me/${nevent ?: note1}")
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.note_copy_id)) },
                            onClick = { moreMenu = false; clipboard(note.event.id) },
                        )
                        if (note1 != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.note_copy_fmt, note1.take(12))) },
                                onClick = { moreMenu = false; clipboard(note1) },
                            )
                        }
                        if (nevent != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.note_copy_fmt, nevent.take(12))) },
                                onClick = { moreMenu = false; clipboard(nevent) },
                            )
                        }
                        // [#1061] フォロー中に出ているパブリックチャットの発言: そのチャットをフォロー中に出さない
                        // （この端末だけの設定。戻すのはルームの ⋯ か、設定 > ミュート）。
                        val chat = note.chatChannel
                        if (chat != null && repo != null) {
                            val hiddenMsg = stringResource(Res.string.chat_following_hidden_toast_fmt, hiddenChatLabel(chat.id, chat.name))
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.chat_hide_in_following)) },
                                onClick = {
                                    moreMenu = false
                                    repo.setChatHiddenFromFollowing(chat.id, chat.name, hidden = true)
                                    toast(hiddenMsg)
                                },
                            )
                        }
                        // [#351] 開発者モード ON のときだけ生JSONの導線を出す（通常利用者には出さない）。
                        val devMode by (repo?.developerModeFlow()?.collectAsState()
                            ?: remember { mutableStateOf(false) })
                        if (devMode) {
                            HorizontalDivider(color = DeckColors.Border)
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.note_view_json)) },
                                onClick = { moreMenu = false; showJson = true },
                            )
                        }
                    }
                }
            }
        }
    }
  }

  // リアクション取り消しの確認。NIP-09 削除イベント(kind:5)を発行するため一旦止める。
  // [#319] NIP-09 削除リクエスト。**消える保証はない**ことを本文で明示する。
  if (confirmDelete) {
      DeckConfirmDialog(
          title = stringResource(Res.string.note_delete_title),
          text = stringResource(Res.string.note_delete_text),
          confirmLabel = stringResource(Res.string.note_delete_confirm), destructive = true,
          onConfirm = {
              confirmDelete = false
              // [#1139] 手元から消すとこの行も無くなる（スコープが止まる）ので、トーストまで最後までやりきる。
              scope.launch {
                  withContext(NonCancellable) {
                      val ok = repo?.requestDelete(note.event) == true
                      toast(getString(if (ok) Res.string.note_delete_sent else Res.string.note_delete_failed))
                  }
              }
          },
          onDismiss = { confirmDelete = false },
      )
  }

  if (confirmUnreact) {
      DeckConfirmDialog(
          title = stringResource(Res.string.unreact_title),
          text = stringResource(Res.string.unreact_text),
          confirmLabel = stringResource(Res.string.unreact_confirm), destructive = true,
          onConfirm = {
              confirmUnreact = false
              // [#1139] 取り消しも、結果が表示に届くまでは ♡ を受け付けない（その間に確認して取り消すと、付け直しになる）。
              val shown = note.mineReacted
              launchSigned { reactGate.run(shown, expect = false) { repo?.toggleReaction(note.event) } }
          },
          onDismiss = { confirmUnreact = false },
      )
  }

  // [#93] フォロー解除の確認。kind:3（フォローリスト）を再発行するため一旦止める。
  if (confirmUnfollow) {
      DeckConfirmDialog(
          title = stringResource(Res.string.unfollow_title),
          text = stringResource(Res.string.unfollow_text_fmt, note.author.name),
          confirmLabel = stringResource(Res.string.unfollow_confirm), destructive = true,
          onConfirm = { confirmUnfollow = false; repo?.setFollowing(note.event.pubkey, follow = false) },
          onDismiss = { confirmUnfollow = false },
      )
  }

  // [#94] ミュートの確認（非公開。通報なし）。実行結果はトーストで知らせる。
  if (confirmMute) {
      DeckConfirmDialog(
          title = stringResource(Res.string.mute_confirm_title),
          text = stringResource(Res.string.mute_confirm_text),
          confirmLabel = stringResource(Res.string.mute_confirm), destructive = true,
          onConfirm = {
              confirmMute = false
              // ミュートした行はすぐ消える。この行のスコープは行と一緒に止まるので、保存とトーストは最後までやりきる
              scope.launch {
                  withContext(NonCancellable) {
                      toast(
                          if (repo?.muteUserPrivate(note.event.pubkey) == true) getString(Res.string.muted_toast)
                          else getString(Res.string.mute_change_failed)
                      )
                  }
              }
          },
          onDismiss = { confirmMute = false },
      )
  }

  // [#951][#963] ブロック: その人を公開でミュートする（[EventRepository.blockUser]。[#961] 通報は送らない）。
  // この行はすぐ消えるので、結果のトーストは App が [EventRepository.blockResultFlow] を受けて出す。
  if (confirmBlock) {
      DeckConfirmDialog(
          title = stringResource(Res.string.block_confirm_title),
          text = stringResource(Res.string.block_confirm_text),
          confirmLabel = stringResource(Res.string.block_confirm), destructive = true,
          onConfirm = {
              confirmBlock = false
              repo?.blockUser(note.event.pubkey, note.event)   // [#961] 開発者への知らせに押した投稿も添える
          },
          onDismiss = { confirmBlock = false },
      )
  }

  // [M13] Zap: NIP-57 で invoice を作り、lightning: URI で外部ウォレットへ。⚡は lud16 がある時だけ表示。
  if (showZap) {
      ZapSheet(note, onDismiss = { showZap = false })
  }

  // 絵文字リアクションピッカー（NIP-25/30）。選択で kind:7 を送る。
  if (showReactionPicker) {
      ReactionPickerSheet(
          onPick = { content, imageUrl -> launchSigned { repo?.publishReaction(note.event, content, imageUrl, announce = true) } },   // [#732]
          onDismiss = { showReactionPicker = false },
          targetNote = note,
          onMake = { made -> launchSigned { repo?.publishMadeReaction(note.event, made) } },   // [#775]
      )
  }

  // [#6] 通報（NIP-56 kind:1984）。理由を選んで報告イベントを発行する。
  if (showReport) {
      ReportDialog(
          onPick = { type -> showReport = false; launchSigned { repo?.reportNote(note.event, type); toast(getString(Res.string.reported_toast)) } },
          onDismiss = { showReport = false },
      )
  }

  // [#351] 開発者モード: イベントの生JSON。
  if (showJson) {
      EventJsonDialog(note.event.id, onDismiss = { showJson = false })
  }
}

/** [#5] NIP-36 コンテンツ警告の折りたたみ。理由（あれば）＋「表示」。タップで開く。 */
@Composable
private fun ContentWarningFold(reason: String, onReveal: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Md))
            .background(DeckColors.Surface2).clickable { onReveal() }.padding(DeckSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.VisibilityOff, null, tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd))
        Spacer(Modifier.width(DeckSpace.Sm))
        Column(Modifier.weight(1f)) {
            Text(stringResource(Res.string.cw_sensitive), color = DeckColors.Text2, fontSize = DeckType.Sub, fontWeight = DeckWeight.Name)
            if (reason.isNotBlank()) {
                Text(reason, color = DeckColors.Text3, fontSize = DeckType.Label, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(DeckSpace.Sm))
        Text(stringResource(Res.string.common_show), color = DeckColors.Accent, fontSize = DeckType.Label, fontWeight = DeckWeight.Name)
    }
}

/**
 * [#6] 通報の理由ピッカー。NIP-56 のレポートタイプを選ぶ。児童の安全は「違法」を使う。
 * [#95] プロフィールからのユーザー通報でも再利用する（[title] で見出しを差し替え）。
 */
@Composable
fun ReportDialog(onPick: (String) -> Unit, onDismiss: () -> Unit, title: String = stringResource(Res.string.report_title)) {
    val reasons = listOf(
        "illegal" to stringResource(Res.string.report_illegal),
        "nudity" to stringResource(Res.string.report_nudity),
        "spam" to stringResource(Res.string.report_spam),
        "impersonation" to stringResource(Res.string.report_impersonation),
        "profanity" to stringResource(Res.string.report_profanity),
        "other" to stringResource(Res.string.report_other),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = DeckColors.Surface,
        shape = RoundedCornerShape(DeckRadius.Lg),
        title = { TitleText(title) },
        text = {
            Column {
                HintText(stringResource(Res.string.report_pick_reason))
                Spacer(Modifier.height(DeckSpace.Sm))
                reasons.forEach { (type, label) ->
                    Text(
                        label, color = DeckColors.Text, fontSize = DeckType.Sub,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(type) }.padding(vertical = DeckSpace.Sm),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { DeckTextButton(stringResource(Res.string.common_cancel), onClick = onDismiss, color = DeckColors.Text3) },
    )
}

/** ⚡Zap ボタン。受領 sats があればアイコンの右に金額（k 表記）を出す。Zap 不可なら表示のみ。 */
@Composable
private fun ZapAction(sats: Long, tint: Color, onClick: (() -> Unit)?) {
    Row(
        Modifier.clip(CircleShape).let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = if (sats > 0) DeckSpace.Xs else 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(DeckDensity.ActionSize), contentAlignment = Alignment.Center) {   // [#348] 領域は40dpのまま（[#675] 廃人 28dp）
            Icon(Icons.Outlined.Bolt, contentDescription = "Zap", tint = tint, modifier = Modifier.size(DeckDimens.IconMd.scaledByText()))
        }
        if (sats > 0) {
            Text(
                formatSats(sats), color = tint, fontSize = DeckType.Label,
                modifier = Modifier.offset(x = -DeckSpace.Xs),
            )
        }
    }
}

/** sats を短く整形（1234→1.2k / 1000000→1.0M）。[#932] リアクションの数も同じ表記。 */
private fun formatSats(sats: Long): String = when {
    sats >= 1_000_000 -> "${(sats / 100_000) / 10.0}M"
    sats >= 1_000 -> "${(sats / 100) / 10.0}k"
    else -> "$sats"
}

/** アイコンのみのアクションボタン。タッチ領域は 40dp の実ボックス、グリフは気持ち小さめ(IconMd)。 */
@Composable
internal fun ActionButton(icon: ImageVector, tint: Color, onClick: (() -> Unit)? = null) {
    Box(
        // [#339][#348] グリフだけ文字サイズに追従させ、タッチ領域は 40dp のまま。
        // 領域ごと拡大するとアクション行(元々264/270dpで満杯 #312)が fontScale 1.3 で
        // 344dp まで膨らみ、Zap のある投稿で末尾の ⋯ が押し出されて押せなくなる。
        Modifier.size(DeckDensity.ActionSize)   // [#675] 廃人モードは 28dp
            .let { if (onClick != null) it.clip(CircleShape).clickable(onClick = onClick) else it },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(DeckDimens.IconMd.scaledByText()))   // グリフのみ拡大(最大23.4dp<40dp)
    }
}

// [reaction] リアクション付与時の色。モノクロUIの例外として、判別性を上げるため
// ♡＝ピンク / ☆＝ゴールド にする（明/暗どちらの背景でも視認できる鮮色）。
private val ReactHeartColor = Color(0xFFE0245E)
private val ReactStarColor = Color(0xFFF5B301)

/**
 * デフォルトリアクションのボタン。設定に応じて ♡（ハート）か ☆（スター）を出す。
 * [reaction] タップ直後に色を反映（楽観的更新でラグ体感を消す）。kind:7 送信中はスピナー、
 * リレーからのエコーで [active]=true になったら pending 解除（remember(active) の再初期化）。
 * 送信失敗時は数秒で pending を解除して元に戻す。付与済み＝塗り＋鮮色、未付与＝枠線＋淡色。
 * [#1139] [enabled] = false の間は押しても何もしない（前の操作の処理中。[DefaultReactionGate]）。
 */
@Composable
internal fun DefaultReactionButton(content: String, active: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val isStar = content == "⭐" || content == "★"
    var pending by remember(active) { mutableStateOf(false) }
    LaunchedEffect(pending) { if (pending && !active) { delay(6000); pending = false } }
    val on = active || pending
    val color = when {
        !on -> DeckColors.Text3
        isStar -> ReactStarColor
        else -> ReactHeartColor
    }
    val icon = when {
        isStar && on -> Icons.Filled.Star
        isStar -> Icons.Outlined.StarBorder
        on -> Icons.Filled.Favorite
        else -> Icons.Outlined.FavoriteBorder
    }
    Box(
        Modifier.size(DeckDensity.ActionSize).clip(CircleShape).clickable {   // [#675]
            // [#1139] 処理中のタップは、ここで受けて捨てる（clickable ごと無効にすると、タップが行に抜けて投稿が開く）。
            if (!enabled) return@clickable
            if (!active) pending = true   // 楽観的に押下状態へ
            onClick()
        },
        contentAlignment = Alignment.Center,
    ) {
        if (pending && !active) {
            // 送信中はスピナー（色は反映済みなので「押せてない?」の連打を防ぐ）。
            CircularProgressIndicator(Modifier.size(DeckDimens.IconMd), color = color, strokeWidth = 2.dp)
        } else {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(DeckDimens.IconMd))
        }
    }
}

/**
 * ノートの名前行（名前 + ハンドルを左、時刻は右端に固定。残り幅はグループが占有）。
 * [#675] 通常はアバターの右の列の先頭、廃人モードはアバターと同じ行に置くので切り出している。
 */
@Composable
private fun NoteMetaLine(note: NoteUi, authorTap: Modifier, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.Bottom) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.Bottom) {
            // [#1040] ニックネームがあれば「ニックネーム 元の名前」。幅が足りなければ元の名前から省く。
            ProfileNameText(
                note.author.name, note.author.realName,
                modifier = Modifier.weight(1f, fill = false), nameModifier = authorTap,
            )
            Spacer(Modifier.width(DeckSpace.Xs))
            Text(
                Nip05Display.label(note.author.handle), color = DeckColors.Text3, fontSize = DeckType.Label,   // [#931]
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(DeckSpace.Sm))
        HintText(timeLabel(note.event.createdAt))   // [#930] 設定に従って経過時間か日時
    }
}

/**
 * [#380] NIP-22 の外部識別子(I タグ)の表示用ラベル。URL ならホスト名だけに縮める
 * （文脈行は1行なのでフルURLだと本文を圧迫する）。URL 以外（podcast guid 等）はそのまま。
 */
internal fun externalRefLabel(value: String): String =
    Regex("^https?://([^/]+)").find(value)?.groupValues?.get(1) ?: value

/**
 * [#423] 「未送信」の表示と操作。どのリレーにも受理を確認できなかった自分の投稿に出す。
 *  - 再送: 同じ署名済みイベントを送り直す（同じ id なので二重投稿にならない）
 *  - 下書きに戻す: 本文を投稿画面の下書きへ移し、手元の未送信投稿は消す
 *    （時間が経ってからの再送は created_at が古いままタイムラインの過去に埋もれるため、
 *    書き直したい人向け。返信先などの文脈は戻らない）
 */
@Composable
private fun UnsentChip(eventId: String, repo: app.nostrdeck.data.EventRepository) {
    var menu by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val toast = rememberToaster()
    val movedMsg = stringResource(Res.string.unsent_moved_to_draft)
    Box {
        Text(
            stringResource(Res.string.unsent_label), color = DeckColors.Warn,
            fontSize = DeckType.Label, fontWeight = DeckWeight.Name,
            modifier = Modifier.clip(RoundedCornerShape(DeckRadius.Sm))
                .background(DeckColors.Surface2).clickable { menu = true }
                .padding(horizontal = DeckSpace.Sm, vertical = DeckSpace.Xs),
        )
        DeckDropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.unsent_retry)) },
                onClick = { menu = false; repo.retryUnsentNow(eventId) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.unsent_to_draft)) },
                onClick = {
                    menu = false
                    scope.launch { if (repo.unsentToDraft(eventId)) toast(movedMsg) }
                },
            )
        }
    }
}
