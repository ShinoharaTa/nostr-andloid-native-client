package app.nostrdeck.ui

import app.nostrdeck.model.Nip05Display
import app.nostrdeck.model.ImageTransform
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Mood
import androidx.compose.material.icons.outlined.Movie
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import app.nostrdeck.data.ComposeDraft
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.nostrdeck.crypto.Nip19
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.PinnedHashtags
import app.nostrdeck.model.Profile
import app.nostrdeck.theme.DeckColors
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.i18n.getString
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * ノート投稿モーダル（NIP-01 kind:1）。デッキ画面と一体感のある配色（DeckColors）。
 *  - **画面中央に浮く Dialog**（下部固定シートではない）。フォルダブルのフローティング
 *    キーボードが下端に浮いても投稿フォームが裏に隠れない。送信ボタンはモーダル右下。
 *  - 画像は本文に URL を差し込まず、サムネイル・カルーセルとして保持し、送信時に
 *    まとめて圧縮(NIP-96)アップロード → 本文末尾へ URL を付与する（入力中の飛びを防ぐ）。
 *  - 画像は複数選択可。圧縮は 低/中/高（高=原寸）から選択。
 *  - 返信(replyTo)/引用(quoting)時は文脈カードで対象を明示。
 *  - 本文末尾の "@…"/"#…" でメンション/ハッシュタグ候補を出す。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ComposeSheet(
    onDismiss: () -> Unit,
    replyTo: NostrEvent? = null,
    quoting: NostrEvent? = null,
    // [#100] 共有ターゲット等からの初期本文（非null なら下書き復元より優先）。
    initialText: String? = null,
    // [#201] 共有ターゲットからの初期添付画像（content URI 文字列）。空なら添付なし（iOS は当面常に空）。
    initialImageUris: List<String> = emptyList(),
) {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val platformContext = LocalPlatformContext.current
    // カーソル位置を知るため TextFieldValue で保持（任意位置へメンション/絵文字を挿入するため）。
    var field by remember {
        val init = initialText.orEmpty()
        mutableStateOf(TextFieldValue(init, selection = TextRange(init.length)))
    }
    val text = field.text
    var showEmojiPicker by remember { mutableStateOf(false) }
    // [#5] NIP-36 センシティブ投稿トグル。ON で content-warning を付けて投稿。
    var sensitive by remember { mutableStateOf(false) }
    // [#315] NIP-36 の理由（任意）。空なら `["content-warning", ""]`＝理由なしで付ける。
    var cwReason by remember { mutableStateOf("") }
    // [#13] 連投スレッドの先行セグメント（＋で積む。送信時に自己スレッド化）。
    val threadSegments = remember { mutableStateListOf<String>() }
    // [#316] 本文がスレッドの何番目か。既定は末尾＝新しく書き足していく位置。
    // 積んだ行をタップして書き直すとここが動く。**これがあるおかげで順序が保たれる**
    // （引き戻して末尾に積み直す方式だと、直そうとした段落が最後尾へ飛んでしまう）。
    var editIdx by remember { mutableStateOf(0) }
    // 一覧に出すスレッド全体（積んだぶん＋いま書いている本文）。空の本文はまだ書いていない
    // だけなので並びに入れない（入れると番号が1つずれて読みにくい）。
    val threadParts: List<String> = buildList {
        addAll(threadSegments.take(editIdx))
        if (text.isNotBlank()) add(text)
        addAll(threadSegments.drop(editIdx))
    }
    // 一覧の行 index → threadSegments の index。本文が並びに居るかで1つずれる。
    val bodyRow = if (text.isNotBlank()) editIdx else -1
    val toSegmentIndex: (Int) -> Int = { i -> if (bodyRow >= 0 && i > bodyRow) i - 1 else i }
    // [#13] 送信済みなら閉じても下書き保存しない。
    var sentOk by remember { mutableStateOf(false) }
    // [#120] 破棄確認で「破棄する」を選んだ（＝下書きも消して閉じる）。
    // rememberUpdatedState は再コンポーズで値を運ぶため、フラグを立てた直後に onDismiss で
    // コンポジションが破棄されると間に合わない。MutableState を直接読めばスナップショットの
    // 最新値が onDispose 時点で見える。
    val discarded = remember { mutableStateOf(false) }
    val latestText by rememberUpdatedState(field.text)
    // [#13] 未送信で閉じたら下書き保存。空なら消す。[#1137] 返信・引用も（相手の id を付けて）。
    // [#120] 「破棄する」で閉じたときは保存せず既存の下書きも消す（従来はここで再保存され、
    // 破棄したはずの本文が次回復元されていた）。
    val latestSegments by rememberUpdatedState(threadSegments.toList())
    val latestEditIdx by rememberUpdatedState(editIdx)
    // [#1137] 返信・引用の下書きは、新規投稿とは別の枠に相手の投稿の id を付けて置く（同じ相手を開いたときだけ戻す）。
    val draftTarget = remember(replyTo, quoting) {
        replyTo?.let { ComposeDraft.Target(ComposeDraft.Kind.REPLY, it.id) }
            ?: quoting?.let { ComposeDraft.Target(ComposeDraft.Kind.QUOTE, it.id) }
    }
    // 下書きを保存する（閉じたとき・入力が止まったとき）。本文が空なら消す。
    // [#316] 新規投稿は積んだセグメントも保存する。ここが無いと、連投を5本書いた状態で
    // 誤ってシートを閉じただけで積んだぶんが丸ごと消える（本文1枠しか残らない）。
    fun saveDraftNow(text: String, segments: List<String>, idx: Int) {
        if (draftTarget != null) { repo?.saveContextDraft(draftTarget, text); return }
        if (text.isNotBlank()) repo?.saveDraft(text) else repo?.clearDraft()
        repo?.saveThreadDraft(segments, idx)
    }
    fun clearDraftNow() {
        if (draftTarget != null) { repo?.clearContextDraft(draftTarget); return }
        repo?.clearDraft(); repo?.clearThreadDraft()
    }
    DisposableEffect(Unit) {
        onDispose {
            if (!sentOk) {
                if (discarded.value) clearDraftNow() else saveDraftNow(latestText, latestSegments, latestEditIdx)
            }
        }
    }

    // 添付画像。選択した時点で（送信を待たず）バックグラウンドで圧縮を開始する。
    val images = remember { mutableStateListOf<ComposeAttachment>() }
    var resolution by remember { mutableStateOf(ImageResolution.MID) }
    // [#247] 圧縮パラメータ（低/中の長辺px・品質%）は設定から。repo 無し（プレビュー等）は既定値。
    val imgPrefs by (repo?.imageCompressionFlow()?.collectAsState()
        ?: remember { mutableStateOf(app.nostrdeck.model.ImageCompressionPrefs.DEFAULT) })
    // [#202] 添付動画。送信時に画像の後で NIP-96 アップロード。
    // [#248] 低/中は選択時にトランスコード（H.264/mp4）。高は無変換（従来挙動）。
    val videos = remember { mutableStateListOf<VideoAttachment>() }
    var videoResolution by remember { mutableStateOf(ImageResolution.MID) }
    // [#872] この投稿だけの送信先（null = 設定の送信先）。閉じたら捨てる（設定は変えない）。
    var uploadTarget by remember { mutableStateOf<String?>(null) }
    val mediaServers by (repo?.mediaServersFlow() ?: kotlinx.coroutines.flow.flowOf(emptyList()))
        .collectAsState(emptyList())
    val videoProcessor = rememberVideoProcessor()
    val videoPrefs by (repo?.videoCompressionFlow()?.collectAsState()
        ?: remember { mutableStateOf(app.nostrdeck.model.VideoCompressionPrefs.DEFAULT) })
    var sending by remember { mutableStateOf(false) }
    var sendJob by remember { mutableStateOf<Job?>(null) }        // 送信ジョブ（強制キャンセル用）
    val uploadProgress = remember { MutableStateFlow(0) }          // アップロード完了枚数（並列更新するので Flow）
    var sendError by remember { mutableStateOf<String?>(null) }    // 失敗表示（判定するまで再入力させない）
    val bodyFocus = remember { FocusRequester() }                  // 起動時に本文へフォーカス
    val keyboard = LocalSoftwareKeyboardController.current
    // 画像/動画ピッカー（システムモーダル）から戻るとキーボードが消えるが、本文は「フォーカス継続」
    // 判定のままなので requestFocus だけでは再表示されない（iOS で顕著、Android でも起きうる）。
    // このカウンタを上げたら一度クリア→再フォーカス＋show でキーボードを確実に戻す。
    var reassertKb by remember { mutableStateOf(0) }

    // 添付リストへ追加し、即圧縮を走らせる（アップロードは送信時）。ピッカー・共有シート・貼り付けで共用。
    val addImages: (List<PickedImage>) -> Unit = { picked ->
        picked.forEach { p ->
            val att = ComposeAttachment(p)
            images.add(att)
            scope.launch { att.compress(resolution, imgPrefs) }
        }
    }
    // 複数選択ピッカー → 添付リストへ追加。
    val picker = rememberImagePicker { picked ->
        addImages(picked)
        reassertKb++   // 選択後にキーボードを戻す
    }
    // [#202] 動画ピッカー → 添付リストへ追加（1本ずつ）。[#248] 追加時に即トランスコード開始。
    // [#224] キャンセル(null)でも reassertKb は上げてキーボード復帰だけは走らせる。
    val videoPicker = rememberVideoPicker { picked ->
        picked?.let { p ->
            val att = VideoAttachment(p)
            videos.add(att)
            scope.launch { att.compress(videoProcessor, videoPrefs.heightFor(videoResolution)) }
        }
        reassertKb++
    }
    // [#248] 動画の解像度チップや設定を変えたら添付済み全件を再トランスコード。
    LaunchedEffect(videoResolution, videoPrefs) {
        videos.forEach { att -> scope.launch { att.compress(videoProcessor, videoPrefs.heightFor(videoResolution)) } }
    }

    // [#224] ピッカー復帰後のキーボード復帰は Dialog コンテンツ内（cardFocus の傍）で行う。
    // 解像度を変えたら添付済み全件を新しい解像度で圧縮し直す（初回構成時は no-op）。
    LaunchedEffect(resolution, imgPrefs) {
        images.forEach { att -> scope.launch { att.compress(resolution, imgPrefs) } }
    }
    // [#201] 共有シート経由の初期画像を添付する。content URI を PickedImage に読み出し、
    // ピッカー選択時と同じく即圧縮を開始する（読み出しは重いので Default へ退避）。iOS は常に空。
    LaunchedEffect(initialImageUris) {
        if (initialImageUris.isEmpty()) return@LaunchedEffect
        val picked = withContext(Dispatchers.Default) {
            initialImageUris.mapNotNull { readSharedImage(platformContext, it) }
        }
        addImages(picked)
    }
    // 起動時に本文へフォーカス（＝キーボードが出てすぐ入力できる）。[#13] 新規は下書きを復元。
    // [#172] iOS はモーダル表示直後の requestFocus が無視されることがあるためリトライ式に。
    LaunchedEffect(Unit) {
        if (draftTarget != null && field.text.isEmpty()) {
            // [#1137] 同じ相手への返信・引用の書きかけを戻す
            val d = repo?.loadContextDraft(draftTarget).orEmpty()
            if (d.isNotBlank()) field = TextFieldValue(d, selection = TextRange(d.length))
        } else if (draftTarget == null && field.text.isEmpty()) {
            val d = repo?.loadDraft().orEmpty()
            if (d.isNotBlank()) field = TextFieldValue(d, selection = TextRange(d.length))
            // [#316] 連投の途中で閉じていたら積んだぶんも戻す（本文の位置も含めて）。
            repo?.loadThreadDraft()?.let { (segs, idx) ->
                threadSegments.clear(); threadSegments.addAll(segs); editIdx = idx
            }
        }
    }
    // [#1137] 入力が止まったら下書きを保存する（閉じたときだけだと、裏で OS にプロセスを止められると消える）。
    // 送信中・送信後・破棄したあとは書かない（送信できて消した下書きを書き戻さない）。
    LaunchedEffect(Unit) {
        ComposeDraft.autosave(snapshotFlow { Triple(field.text, threadSegments.toList(), editIdx) }) { (t, segs, idx) ->
            if (!sending && !sentOk && !discarded.value) saveDraftNow(t, segs, idx)
        }
    }
    AutoFocusOnShown(bodyFocus)

    // ログイン中アカウント（ヘッダ表示）。DB キャッシュの Flow。
    // remember しないと再コンポーズごとに新しい Flow を購読し直し、表示ラグ/ちらつきが出る。
    val myPubkey = repo?.let { remember(it) { it.loggedInPubkey() } }?.collectAsState(null)?.value
    val myProfile = repo?.let { remember(it) { it.myProfileFlow() } }?.collectAsState(null)?.value

    // 文脈対象（返信先 or 引用元）。
    val parent = replyTo ?: quoting

    // 補完はカーソル直前のトークンに対して行う（任意位置での入力に追従）。
    val before = text.substring(0, field.selection.start.coerceIn(0, text.length))

    // 過去に使ったハッシュタグ（最近順）。最近5件 + 前方一致レコメンドに使う。
    // [#250] Flow を remember しないと、入力1文字ごと（再コンポーズごと）に新しい Flow を
    // 作って購読し直し、その都度 SQLite クエリが走る（実測 2000字入力で 500回超）。
    // [#250] Flow を remember しないと、入力1文字ごと（再コンポーズごと）に新しい Flow を
    // 作って購読し直し、その都度 SQLite クエリが走る（実測 2000字入力で 500回超）。
    val used = (repo?.let { r -> remember(r) { r.usedHashtagsFlow() } })?.collectAsState(emptyList())?.value ?: emptyList()
    // [#393] ピン留め（kind:30015 / d=pinned の順）。チップ常時表示 + 前方一致候補の先頭。
    val pinned = repo?.pinnedHashtagsFlow()?.collectAsState()?.value ?: emptyList()
    val activeTagPrefix: String? = run {
        val idx = before.lastIndexOf('#')
        if (idx < 0) return@run null
        val frag = before.substring(idx + 1)
        if (frag.all { it.isLetterOrDigit() || it == '_' }) frag.lowercase() else null
    }
    val tagSuggestions = if (activeTagPrefix != null) {
        (pinned + used).distinct().filter { it.startsWith(activeTagPrefix) && it != activeTagPrefix }.take(8)
    } else {
        emptyList()
    }
    // [#393] チップのタップ: 入力中の "#…" に前方一致するなら補完、そうでなければ末尾に足す。
    val insertTag: (String) -> Unit = { tag ->
        field = if (activeTagPrefix != null && tag.startsWith(activeTagPrefix)) completeHashtag(field, tag) else appendHashtag(field, tag)
    }
    var showTagManage by remember { mutableStateOf(false) }
    val toast = rememberToaster()
    val pinLimitMsg = stringResource(Res.string.tag_pin_limit_fmt, PinnedHashtags.MAX)
    // [#393] 長押しピン留めのデバウンス発行が失敗したら（署名不可等）、Repository が編集前に戻す。ここは通知だけ。
    val pinFailedMsg = stringResource(Res.string.hashtags_save_failed)
    LaunchedEffect(repo) { repo?.pinnedHashtagsErrors()?.collect { toast(pinFailedMsg) } }

    // 入力中のメンション（カーソル直前の "@…" 断片）。
    val activeMention: String? = run {
        val idx = before.lastIndexOf('@')
        if (idx < 0) return@run null
        if (idx > 0 && !before[idx - 1].isWhitespace()) return@run null
        val frag = before.substring(idx + 1)
        if (frag.isNotEmpty() && frag.all { it.isLetterOrDigit() || it == '_' || it == '.' }) frag else null
    }
    // [#250] メンション補完はメインスレッドで同期 DB を叩かない（キーボードのフリーズ対策）。
    // 入力が続いている間はデバウンスし、確定した断片だけを Default で検索する。
    var mentionCandidates by remember { mutableStateOf(emptyList<Profile>()) }
    LaunchedEffect(activeMention) {
        if (activeMention == null) { mentionCandidates = emptyList(); return@LaunchedEffect }
        delay(120)   // 連続入力中は検索しない
        mentionCandidates = repo?.searchProfiles(activeMention).orEmpty()
    }

    // 入力中のカスタム絵文字（カーソル直前の ":shortcode" 断片）。`:n` で n から始まる候補を出す。
    val customEmojis = (repo?.let { r -> remember(r) { r.customEmojisFlow() } })?.collectAsState(emptyList())?.value ?: emptyList()
    val activeEmoji: String? = run {
        val idx = before.lastIndexOf(':')
        if (idx < 0) return@run null
        if (idx > 0 && !before[idx - 1].isWhitespace()) return@run null   // http:// 等を誤検出しない
        val frag = before.substring(idx + 1)
        if (frag.isNotEmpty() && frag.all { it.isLetterOrDigit() || it == '_' || it == '+' || it == '-' }) frag else null
    }
    val emojiCandidates = if (activeEmoji != null) {
        customEmojis.filter { it.shortcode.startsWith(activeEmoji, ignoreCase = true) }.take(12)
    } else emptyList()

    val canSend = !sending && (text.isNotBlank() || images.isNotEmpty() || videos.isNotEmpty() || quoting != null || threadSegments.isNotEmpty())
    val doSend: () -> Unit = {
        if (canSend) {
            sending = true; sendError = null; uploadProgress.value = 0
            sendJob = scope.launch {
                try {
                    // 画像は最大5並列でアップロード（スロット式: 空いたら次が入る）。順序は awaitAll で保持。
                    val slots = Semaphore(5)
                    val urls = images.map { att ->
                        async {
                            slots.withPermit {
                                val p = att.processed ?: processImage(att.src, imgPrefs.maxDimFor(resolution), imgPrefs.quality, att.edit)
                                val url = repo?.uploadImage(p.bytes, p.mime, p.name, server = uploadTarget)
                                uploadProgress.update { n -> n + 1 }  // 完了枚数（並列でも CAS で安全）
                                url
                            }
                        }
                    }.awaitAll()
                    // [#202] 動画は同じ NIP-96 経路でアップロード（画像と同スロット）。
                    // [#248] トランスコード済みがあればそれを使う。未完了なら送信時に変換して待つ。
                    val videoUrls = videos.map { v ->
                        async {
                            slots.withPermit {
                                val p = v.processed
                                    ?: videoProcessor(v.src, videoPrefs.heightFor(videoResolution))
                                // [#685] 端末で変換済み（低/中）ならサーバの再変換を断る。高・変換失敗は従来どおり。
                                val url = repo?.uploadImage(p.bytes, p.mime, p.name, noTransform = p !== v.src, server = uploadTarget)
                                uploadProgress.update { n -> n + 1 }
                                url
                            }
                        }
                    }.awaitAll()
                    // 画像/動画があるのに1件でも失敗したら投稿を中止（メディア欠けの投稿を避ける）。
                    if (images.isNotEmpty() && urls.any { it.isNullOrBlank() }) {
                        throw RuntimeException("image upload failed")
                    }
                    if (videos.isNotEmpty() && videoUrls.any { it.isNullOrBlank() }) {
                        throw RuntimeException("video upload failed")
                    }
                    val parts = buildList {
                        if (text.isNotBlank()) add(text.trimEnd())
                        addAll(urls.filterNotNull())
                        // TODO(#202): NIP-92 imeta（動画の m=video/... や dim/blurhash）を tags に付与。
                        //   現状は本文末尾に URL を並べるだけ（画像と同じ扱い）。
                        addAll(videoUrls.filterNotNull())
                    }
                    val body = parts.joinToString("\n")
                    // [#5][#315] センシティブONなら content-warning を付ける。
                    // 以前は publishNote（通常投稿）だけが見ており、返信・引用・連投では
                    // トグルが ON でも CW なしで発行されていた（設定できたように見えて効かない）。
                    val cw = if (sensitive) cwReason.trim() else null
                    when {
                        replyTo != null -> repo?.publishReply(replyTo, body, cw)
                        quoting != null -> repo?.publishQuote(quoting, body, cw)
                        // [#13] 先行セグメントがあれば自己スレッドとして連投。
                        // [#316] 本文は末尾とは限らない（積んだ行を書き直すと途中に入る）ので
                        // editIdx の位置へ差し込んで渡す。body は添付URLを足した後の本文。
                        threadSegments.isNotEmpty() -> repo?.publishThread(
                            buildList {
                                addAll(threadSegments.take(editIdx)); add(body); addAll(threadSegments.drop(editIdx))
                            },
                            cw,
                        )
                        else -> repo?.publishNote(body, cw)
                    }
                    // [#13][#316] 送信できたら下書き破棄。[#1137] 返信・引用はその枠だけ（新規投稿の書きかけは残す）
                    sentOk = true; clearDraftNow()
                    sending = false
                    onDismiss()
                } catch (c: CancellationException) {
                    sending = false          // 強制キャンセル → 入力状態へ戻す（本文/添付は保持）
                    throw c
                } catch (_: Throwable) {
                    // [#55] タイムアウト等でハングが失敗に変わってもここに落ちる。本文・添付・下書きは
                    // 保持したまま（clearDraft は成功時のみ）、送信ボタンを再有効化してワンタップ再送できる。
                    sendError = getString(Res.string.compose_send_failed)
                    sending = false          // 失敗判定 → 送信ボタン再有効化
                }
            }
        }
    }

    // 閉じる操作の入り口を一本化: 入力内容があれば破棄確認を挟む（オーバーレイ/✗/戻る共通）。
    var confirmDiscard by remember { mutableStateOf(false) }
    val attemptClose: () -> Unit = {
        if (!sending) {
            if (text.isNotBlank() || images.isNotEmpty() || videos.isNotEmpty()) confirmDiscard = true else onDismiss()
        }
    }

    Dialog(
        onDismissRequest = attemptClose,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,        // 幅は自前で制御（大画面では中央に最大560dp）
            dismissOnClickOutside = !sending,       // オーバーレイタップで閉じる（→ attemptClose）
            dismissOnBackPress = !sending,
        ),
    ) {
      // [#196] Dialog は LocalDensity を再供給するので、老眼スケールを再適用する。
      DeckScaled {
        // 画面上部に固定して浮くカード。safeDrawingPadding で「ステータスバー/ノッチ + IME」の
        // 両方を避ける（[#226] iOS 実機でカード上端が時計/セーフエリアへ潜り込んでいた。
        // 旧 imePadding はキーボードしか避けないため上端が無防備だった）。
        // フローティングキーボードは下端に浮くだけなので、上寄せのこのカードには重ならない。
        // コンテンツが Dialog ウィンドウ全面を占めるため dismissOnClickOutside は発火しない。
        // オーバーレイ（カード外）のタップは自前で拾って attemptClose する。
        BoxWithConstraints(
            Modifier.fillMaxSize().safeDrawingPadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = attemptClose,
                ),
            contentAlignment = Alignment.TopCenter,
        ) {
            val cardMaxHeight = maxHeight - 24.dp   // 上下の余白ぶんを確保
            // [#177] カード内の空白（本文余白など）タップでキーボードを閉じる。Dialog は
            // ルートの背景タップ処理が届かないため、ここにも入れる。
            val cardFocus = LocalFocusManager.current
            // [#224] ピッカー（システムモーダル）復帰後のキーボード復帰。
            // iOS: 本文の入力セッションは生きたまま（キャレット・文脈メニューは出る）キーボード
            // だけが出ない。フォーカス変化が無いと becomeFirstResponder が再要求されないため、
            // requestFocus/show() をいくら叩いても無視される（実機動画で「別ダイアログの開閉＝
            // フォーカスの喪失→復帰」だけが復旧させることを確認）。そこで本物のフォーカス
            // サイクル（clearFocus→requestFocus）を再現する。ピッカー側は dismiss アニメ完了後に
            // 通知してくる（ImagePicker.ios.kt）ので、ここの待ちは短い保険のみ。
            // Android: clearFocus すると requestFocus で戻せなくなる実測（#225）のため、
            // 従来どおりフォーカス維持のまま show() リトライ。
            LaunchedEffect(reassertKb) {
                if (reassertKb == 0) return@LaunchedEffect
                delay(if (isIosPlatform) 150 else 450)
                if (isIosPlatform) {
                    runCatching { cardFocus.clearFocus(force = true) }
                    delay(100)   // フォーカス喪失を1フレーム以上定着させてから取り直す
                }
                repeat(6) {
                    runCatching { bodyFocus.requestFocus() }
                    runCatching { keyboard?.show() }
                    delay(150)
                }
            }
            Column(
                Modifier
                    .padding(horizontal = DeckSpace.Lg, vertical = DeckSpace.Md)
                    .widthIn(max = 460.dp)          // 大画面でも広がりすぎないよう最大幅を制限
                    .fillMaxWidth()                 // 制限内で幅いっぱい（狭い端末では画面幅に追従）
                    .heightIn(max = cardMaxHeight)
                    .clip(RoundedCornerShape(DeckRadius.Lg))
                    .background(DeckColors.Surface)
                    .pointerInput(Unit) { detectTapGestures { cardFocus.clearFocus() } }
                    // カード内のタップがオーバーレイの clickable に抜けないよう消費する。
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) {},
            ) {
                // 上段: 投稿者アカウント + ✗（タイトル/境界線は置かない）。
                Row(
                    Modifier.fillMaxWidth().padding(start = DeckSpace.Lg, end = DeckSpace.Sm, top = DeckSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AccountHeader(pubkey = myPubkey, profile = myProfile, modifier = Modifier.weight(1f))
                    HeaderIconButton(
                        Icons.Outlined.Close, stringResource(Res.string.common_close), tint = DeckColors.Text2,
                        onClick = if (sending) null else attemptClose,
                    )
                }

                // 中段: 内容が増えても収まるようスクロール領域（カード高は画面内に収める）。
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = DeckSpace.Lg).padding(top = DeckSpace.Xs, bottom = DeckSpace.Md),
                ) {
                    // [#316] 積んだ段落の一覧。一度積むと本文欄から消えるため、以前は
                    // 件数しか出ておらず、読み返す・直す・1件だけ取り消すのいずれもできなかった。
                    // いま書いている本文もこの並びの中に入れて出す（＝スレッド全体が見える）。
                    if (threadSegments.isNotEmpty()) {
                        ThreadSegmentList(
                            parts = threadParts, editIndex = bodyRow,
                            onEdit = { i ->
                                // タップした行を本文へ。いま書いていた本文はその行が居た位置に残るので
                                // **並び順は変わらず**、「編集中」の行だけが移る。
                                val si = toSegmentIndex(i)
                                val picked = threadSegments.removeAt(si)
                                if (text.isNotBlank()) {
                                    // 取り出したぶん詰まるので、本文を戻す位置も1つ手前に寄る。
                                    threadSegments.add(if (si < editIdx) editIdx - 1 else editIdx, text.trimEnd())
                                    editIdx = i
                                } else {
                                    // 空の本文は並びに居ないので、その1行ぶんだけ index が詰まる。
                                    editIdx = if (i > editIdx) i - 1 else i
                                }
                                field = TextFieldValue(picked, selection = TextRange(picked.length))
                                runCatching { bodyFocus.requestFocus() }
                            },
                            onDelete = { i ->
                                val si = toSegmentIndex(i)
                                threadSegments.removeAt(si)
                                if (si < editIdx) editIdx -= 1   // 本文より前が消えたぶん詰める
                            },
                            modifier = Modifier.fillMaxWidth().padding(bottom = DeckSpace.Sm),
                        )
                    }
                    BodyField(field, onChange = { field = it }, focusRequester = bodyFocus, modifier = Modifier.fillMaxWidth(),
                        onSubmit = { if (canSend) doSend() },
                        // [#795] 本文欄への貼り付けでクリップボードの画像を添付（ピッカーと同じ経路）。送信中は横取りしない。
                        onPasteImages = addImages, pasteEnabled = !sending)

                    // 入力中の候補（本文直下）。絵文字 > メンション > ハッシュタグ の優先で1種のみ出す。
                    if (emojiCandidates.isNotEmpty()) {
                        Spacer(Modifier.height(DeckSpace.Sm))
                        HintText(stringResource(Res.string.compose_emoji_suggest))
                        Spacer(Modifier.height(DeckSpace.Xs))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            emojiCandidates.forEach { e -> EmojiSuggestChip(e) { field = insertEmojiShortcode(field, e.shortcode) } }
                        }
                    } else if (mentionCandidates.isNotEmpty()) {
                        Spacer(Modifier.height(DeckSpace.Sm))
                        HintText(stringResource(Res.string.compose_mention_suggest))
                        Spacer(Modifier.height(DeckSpace.Xs))
                        Column {
                            mentionCandidates.forEach { p ->
                                MentionRow(p) { field = completeMention(field, Nip19.hexToNpub(p.pubkey)) }
                            }
                        }
                    } else {
                        if (tagSuggestions.isNotEmpty()) {
                            Spacer(Modifier.height(DeckSpace.Sm))
                            HintText(stringResource(Res.string.compose_suggest))
                            Spacer(Modifier.height(DeckSpace.Xs))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                tagSuggestions.forEach { tag -> TagChip(tag) { field = completeHashtag(field, tag) } }
                            }
                        }
                        // [#393] 「📌 ピン留め」→「最近使った」の2段。長押しでピン留め/解除、末尾に「整理…」。
                        HashtagChipRows(
                            pinned = pinned, used = used, onTap = insertTag,
                            onPin = { tag ->
                                // 上限到達時はピン留めせず、整理画面へ案内する。
                                if (pinned.size >= PinnedHashtags.MAX) { toast(pinLimitMsg); showTagManage = true }
                                else repo?.setPinnedHashtags(pinned + tag)
                            },
                            onUnpin = { tag -> repo?.setPinnedHashtags(pinned - tag) },
                            onManage = { showTagManage = true },
                        )
                    }

                    // 添付画像カルーセル + 解像度（画像があるときだけ表示）。
                    if (images.isNotEmpty()) {
                        Spacer(Modifier.height(DeckSpace.Md))
                        ImageCarousel(
                            images,
                            onRemove = { images.removeAt(it) },
                            // [#739] ライトボックスで向きを編集したら、その 1 枚だけ送信用の画像を作り直す。
                            onEdit = { att, edit ->
                                att.edit = edit
                                scope.launch { att.compress(resolution, imgPrefs) }
                            },
                        )
                        Spacer(Modifier.height(DeckSpace.Sm))
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            HintText(stringResource(Res.string.compose_resolution))
                            Spacer(Modifier.width(DeckSpace.Sm))
                            ResolutionSelector(resolution, onSelect = { resolution = it })
                        }
                    }

                    // [#202] 添付動画カルーセル（サムネは出さず、アイコン + 容量のプレースホルダ）。
                    if (videos.isNotEmpty()) {
                        Spacer(Modifier.height(DeckSpace.Md))
                        VideoCarousel(videos, onRemove = { videos.removeAt(it) })
                        // [#248] 動画の解像度チップ（対応プラットフォームのみ。高=無変換）。
                        if (videoCompressionSupported) {
                            Spacer(Modifier.height(DeckSpace.Sm))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(Res.string.video_resolution_label),
                                    color = DeckColors.Text3, fontSize = DeckType.Label)
                                Spacer(Modifier.width(DeckSpace.Sm))
                                ResolutionSelector(videoResolution, onSelect = { videoResolution = it })
                            }
                        }
                    }

                    // [#872] 送信先（添付があるときだけ）。選んだ送信先はこの投稿だけに効く。
                    if (repo != null && (images.isNotEmpty() || videos.isNotEmpty())) {
                        Spacer(Modifier.height(DeckSpace.Sm))
                        UploadTargetSelector(mediaServers, uploadTarget, onSelect = { uploadTarget = it })
                    }
                }

                // 返信先/引用元は入力フォームの外、下部に固定して文脈を明示する（境界は余白で）。
                // [#254] 返信は1行プレビュー（◁ 名前: 本文…）、引用は従来のカード。
                if (replyTo != null) {
                    val replyProfile = LocalRepository.current?.profileFlow(replyTo.pubkey)
                        ?.collectAsState(null)?.value
                    ReplyContextLine(
                        name = replyProfile?.name?.takeIf { it.isNotBlank() },
                        content = replyTo.content,
                        avatarSeed = replyTo.pubkey,
                        avatarUrl = replyProfile?.pictureUrl,
                        modifier = Modifier.padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                    )
                } else if (quoting != null) {
                    ContextCard(
                        parent = quoting,
                        label = stringResource(Res.string.compose_quote_of),
                        modifier = Modifier.padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                    )
                }

                // 失敗表示（判定するまで再送信ボタンは押せる状態に戻すが、エラーを明示）。
                sendError?.let { msg ->
                    Text(
                        msg, color = DeckColors.Text, fontSize = DeckType.Caption,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Lg, vertical = DeckSpace.Sm),
                    )
                }
                // [#315] センシティブ ON のときだけ理由欄を出す。NIP-36 の reason は任意なので
                // 空のままでもよいが、受け手には「何が warning なのか」が分かるほうが親切。
                // ここに出すこと自体がトグル ON の強いフィードバックにもなる。
                if (sensitive && !sending) {
                    DeckTextField(
                        value = cwReason, onValueChange = { cwReason = it },
                        placeholder = stringResource(Res.string.compose_cw_reason_hint),
                        modifier = Modifier.fillMaxWidth()
                            .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs),
                    )
                }
                // 下部バー: 送信中は「進捗 + キャンセル」、通常は「画像添付 + 送信」。
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (sending) {
                        CircularProgressIndicator(Modifier.size(15.dp), strokeWidth = 2.dp, color = DeckColors.Text2)
                        Spacer(Modifier.width(DeckSpace.Sm))
                        val done by uploadProgress.collectAsState()
                        val mediaCount = images.size + videos.size
                        Text(
                            if (mediaCount > 0) stringResource(Res.string.compose_uploading_fmt, done, mediaCount) else stringResource(Res.string.compose_posting),
                            color = DeckColors.Text2, fontSize = DeckType.Caption,
                        )
                        Spacer(Modifier.weight(1f))
                        // 投稿中の強制キャンセル。
                        DeckTextButton(stringResource(Res.string.common_cancel), color = DeckColors.Text2, onClick = { sendJob?.cancel() })
                    } else {
                      // [#315] ツールバーは折り返す。40dp のアイコン5個＋連投カウントで 200dp 超を使い、
                      // 素の Row だと狭い端末幅や表示サイズ「最大」で入り切らない。Row は入り切らない子を
                      // 幅0で測るので、後ろに置いた送信ボタンが潰れて押せなくなる。
                      // FlowRow に weight を掛けると、weight 無しの送信ボタンが先に確保され、
                      // 溢れたアイコンだけが2段目へ回る（＝送信ボタンは必ず残る）。
                      FlowRow(
                          Modifier.weight(1f),
                          verticalArrangement = Arrangement.Center,
                          itemVerticalAlignment = Alignment.CenterVertically,
                      ) {
                        // 画像添付（ツールバー操作・40dp 実タップ領域）。
                        Box(
                            Modifier.size(DeckDimens.TouchTargetSm).clip(RoundedCornerShape(DeckRadius.Sm))
                                .clickable { picker.launch() },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Outlined.Image, stringResource(Res.string.compose_attach_image), tint = DeckColors.Text, modifier = Modifier.size(DeckDimens.IconLg)) }
                        // [#202] 動画添付（システムの動画ピッカー・1本ずつ）。iOS は当面 no-op。
                        Box(
                            Modifier.size(DeckDimens.TouchTargetSm).clip(RoundedCornerShape(DeckRadius.Sm))
                                .clickable { videoPicker.launch() },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Outlined.Videocam, stringResource(Res.string.compose_attach_video), tint = DeckColors.Text, modifier = Modifier.size(DeckDimens.IconLg)) }
                        // 絵文字ピッカー（Unicode + 自分のカスタム絵文字）。カーソル位置に挿入。
                        Box(
                            Modifier.size(DeckDimens.TouchTargetSm).clip(RoundedCornerShape(DeckRadius.Sm))
                                .clickable { showEmojiPicker = true },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Outlined.Mood, stringResource(Res.string.compose_insert_emoji), tint = DeckColors.Text, modifier = Modifier.size(DeckDimens.IconLg)) }
                        // [#5][#315] センシティブ(NIP-36 content-warning)トグル。
                        // 以前は ON で tint を Accent にするだけだったが、既定パレットは
                        // モノクロ基調で Accent と Text がほぼ同色（ライトに至っては
                        // どちらも #16171C で**完全に同じ**）。そのため押しても見た目が変わらず、
                        // 「押せない」と受け取られていた。ON は面で塗り、色も Warn に変える。
                        Box(
                            Modifier.size(DeckDimens.TouchTargetSm).clip(RoundedCornerShape(DeckRadius.Sm))
                                .background(if (sensitive) DeckColors.Warn.copy(alpha = 0.18f) else Color.Transparent)
                                .clickable { sensitive = !sensitive },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Outlined.VisibilityOff,
                                if (sensitive) stringResource(Res.string.compose_sensitive_on) else stringResource(Res.string.compose_sensitive),
                                tint = if (sensitive) DeckColors.Warn else DeckColors.Text,
                                modifier = Modifier.size(DeckDimens.IconLg),
                            )
                        }
                        // [#13] 連投: 現在の本文をスレッドに積んで次を書く（新規投稿のみ）。
                        if (replyTo == null && quoting == null) {
                            Box(
                                Modifier.size(DeckDimens.TouchTargetSm).clip(RoundedCornerShape(DeckRadius.Sm))
                                    .clickable(enabled = text.isNotBlank()) {
                                        // [#316] 末尾ではなく「いま書いている位置」へ積む。
                                        // 途中の段落を書き直していた場合もその場に戻る。
                                        threadSegments.add(editIdx, text.trimEnd())
                                        editIdx += 1
                                        field = TextFieldValue("")
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    Icons.AutoMirrored.Outlined.PlaylistAdd, stringResource(Res.string.compose_add_thread),
                                    tint = if (text.isNotBlank()) DeckColors.Text else DeckColors.Text3,
                                    modifier = Modifier.size(DeckDimens.IconLg),
                                )
                            }
                            if (threadSegments.isNotEmpty()) {
                                Text(
                                    stringResource(Res.string.compose_thread_count_fmt, editIdx + 1), color = DeckColors.Accent, fontSize = DeckType.Label,
                                    modifier = Modifier.padding(start = DeckSpace.Xs),
                                )
                            }
                        }
                      }
                        DeckButton(
                            when {
                                replyTo != null -> stringResource(Res.string.compose_reply); quoting != null -> stringResource(Res.string.compose_quote)
                                threadSegments.isNotEmpty() -> stringResource(Res.string.compose_thread); else -> stringResource(Res.string.compose_send)
                            },
                            onClick = doSend, enabled = canSend,
                        )
                    }
                }
            }
        }
      }
    }

    // 絵文字ピッカー（リアクションと同じ UI）。選択したものをカーソル位置へ挿入する。
    // Unicode はその文字を、カスタムは ":shortcode:"（投稿時に NIP-30 emoji タグ化）を挿入。
    if (showEmojiPicker) {
        ReactionPickerSheet(
            onPick = { content, _ -> field = insertAtCursor(field, if (content.endsWith(":")) "$content " else content) },
            onDismiss = { showEmojiPicker = false },
        )
    }

    // [#393] ハッシュタグ整理画面（「整理…」チップ / 上限到達時の案内）。
    if (showTagManage) {
        HashtagManageSheet(onDismiss = { showTagManage = false })
    }

    // 入力内容がある状態で閉じようとしたら破棄確認（オーバーレイ/✗/戻る共通）。
    if (confirmDiscard) {
        DeckConfirmDialog(
            title = stringResource(Res.string.compose_discard_title),
            text = stringResource(Res.string.compose_discard_text),
            confirmLabel = stringResource(Res.string.compose_discard_confirm), destructive = true,
            // [#120] discarded を立ててから閉じる → onDispose が下書きを保存せず消す。
            onConfirm = { confirmDiscard = false; discarded.value = true; onDismiss() },
            onDismiss = { confirmDiscard = false },
        )
    }
}

/**
 * ログイン中アカウントのアイコン + 名前（1行・NIP-05 は出さない）。
 * アバターは名前の行高(LineTitle=22)に合わせた小型。プロフィール未取得でも npub から仮名を出す。
 */
@Composable
private fun AccountHeader(pubkey: String?, profile: Profile?, modifier: Modifier = Modifier) {
    val name = profile?.name?.takeIf { it.isNotBlank() }
        ?: pubkey?.let { runCatching { Nip19.hexToNpub(it).take(12) + "…" }.getOrNull() }
        ?: stringResource(Res.string.compose_you)
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Avatar(seed = pubkey ?: "me", pictureUrl = profile?.pictureUrl, size = 22.dp, pubkey = pubkey)
        Spacer(Modifier.width(DeckSpace.Sm))
        Text(name, color = DeckColors.Text, fontSize = DeckType.Body, fontWeight = DeckWeight.Name,
            lineHeight = DeckType.LineTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * 本文入力欄。**枠なし**（カード面そのものに書く見た目）。約5行から始まり、
 * 最大10行（[BODY_MAX_HEIGHT]）まで伸び、以降は内部スクロール。
 */
/**
 * [#316] 連投で積んだ段落の一覧。[parts] はスレッド全体（いま書いている本文を含む）で、
 * [editIndex] がその本文の位置。
 *
 * 行をタップすると本文欄へ移して書き直せる（[onEdit]）。✗ で1件だけ取り消せる（[onDelete]）。
 * **編集中の行も並びの中に出す**ので、何件目を書いているのかと前後の文脈が同時に見える。
 * 空の本文はまだ書いていないだけなので行を出さない。
 */
@Composable
private fun ThreadSegmentList(
    parts: List<String>,
    editIndex: Int,
    onEdit: (Int) -> Unit,
    onDelete: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(DeckSpace.Xs)) {
        parts.forEachIndexed { i, part ->
            val editing = i == editIndex
            if (editing && part.isBlank()) return@forEachIndexed
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(DeckRadius.Sm))
                    .background(if (editing) DeckColors.AccentWeak else DeckColors.Surface2)
                    .let { if (editing) it else it.clickable { onEdit(i) } }
                    .padding(start = DeckSpace.Sm, end = DeckSpace.Xs, top = DeckSpace.Xs, bottom = DeckSpace.Xs),
                verticalAlignment = Alignment.Top,
            ) {
                Text(
                    "${i + 1}", color = DeckColors.Text3, fontSize = DeckType.Micro,
                    modifier = Modifier.width(16.dp).padding(top = 2.dp),
                )
                Text(
                    part, color = if (editing) DeckColors.Text else DeckColors.Text2,
                    fontSize = DeckType.Caption, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                // 編集中の行は本文欄そのものなので、✗ ではなく状態ラベルを出す。
                if (editing) {
                    Text(
                        stringResource(Res.string.compose_thread_editing), color = DeckColors.Text3,
                        fontSize = DeckType.Micro, modifier = Modifier.padding(start = DeckSpace.Xs, top = 2.dp),
                    )
                } else {
                    Box(
                        Modifier.size(DeckDimens.TouchTargetSm).clip(CircleShape).clickable { onDelete(i) },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            Icons.Outlined.Close, stringResource(Res.string.compose_thread_remove),
                            tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconMd),
                        )
                    }
                }
            }
        }
    }
}

private val BODY_MIN_HEIGHT = 108.dp  // 約5行（lineHeight 21.sp × 5 + 余白）
private val BODY_MAX_HEIGHT = 210.dp  // 約10行

@Composable
private fun BodyField(
    value: TextFieldValue,
    onChange: (TextFieldValue) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
    onSubmit: () -> Unit = {},   // [#14] Cmd/Ctrl+Enter で投稿
    // [#795] 貼り付けで受け取ったクリップボードの画像。テキストの貼り付けはそのまま本文へ入る。
    onPasteImages: (List<PickedImage>) -> Unit = {},
    pasteEnabled: Boolean = true,
) {
    Box(modifier.padding(vertical = DeckSpace.Sm)) {
        if (value.text.isEmpty()) {
            Text(stringResource(Res.string.compose_placeholder), color = DeckColors.Text3, fontSize = DeckType.Title)
        }
        PasteImageHost(onImages = onPasteImages, enabled = pasteEnabled) { pasteModifier ->
            BasicTextField(
                value = value, onValueChange = onChange,
                textStyle = TextStyle(color = DeckColors.Text, fontSize = DeckType.Title, lineHeight = 21.sp),
                cursorBrush = SolidColor(DeckColors.Text),
                modifier = Modifier.fillMaxWidth().heightIn(min = BODY_MIN_HEIGHT, max = BODY_MAX_HEIGHT)
                    .focusRequester(focusRequester)
                    .then(pasteModifier)
                    // [#14] Cmd(Mac)/Ctrl+Enter で送信。改行は素の Enter のまま。
                    .onPreviewKeyEvent { e ->
                        if (e.type == KeyEventType.KeyDown && (e.isMetaPressed || e.isCtrlPressed) &&
                            (e.key == Key.Enter || e.key == Key.NumPadEnter)
                        ) {
                            onSubmit(); true
                        } else {
                            false
                        }
                    },
            )
        }
    }
}

/** 絵文字候補チップ（カスタム絵文字の画像 + :shortcode:）。タップで本文へ挿入。チャット Composer と共用。 */
@Composable
internal fun EmojiSuggestChip(emoji: app.nostrdeck.model.CustomEmoji, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(DeckRadius.Full)).background(DeckColors.Surface2)
            .clickable(onClick = onClick).padding(horizontal = DeckSpace.Sm, vertical = DeckSpace.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // [#861] 高さ固定・幅は縦横比どおり（横長の絵文字を正方形に縮めない）。
        AnimatedEmoji(emoji.url, contentDescription = emoji.shortcode, modifier = Modifier.emojiSize(emoji.url, 20.dp))
        Spacer(Modifier.width(DeckSpace.Xs))
        Text(":${emoji.shortcode}:", color = DeckColors.Text2, fontSize = DeckType.Caption, maxLines = 1)
    }
}

/**
 * 添付画像の横スクロール・カルーセル。各サムネに削除(×)。
 * サムネ下部に圧縮の進捗/結果（例: 1.5MB→293KB）を表示する。
 * [#739] サムネのタップでライトボックス（[AttachmentLightbox]）を開き、向きを編集できる。サムネにも編集後の向きで出す。
 */
@Composable
private fun ImageCarousel(
    images: List<ComposeAttachment>,
    onRemove: (Int) -> Unit,
    onEdit: (ComposeAttachment, ImageTransform) -> Unit,
) {
    val ctx = LocalPlatformContext.current
    var lightboxIndex by remember { mutableStateOf<Int?>(null) }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(images.size) { i ->
            val att = images[i]
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(84.dp).clip(RoundedCornerShape(DeckRadius.Sm)).background(DeckColors.Surface3)
                        .clickable { lightboxIndex = i },
                ) {
                    AsyncImage(
                        model = ImageRequest.Builder(ctx).data(att.src.bytes).build(),
                        contentDescription = stringResource(Res.string.compose_attachment),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize().orientedLayer(att.edit),
                    )
                    // 添付削除（インライン補助操作・32dp 実タップ領域）。
                    Box(
                        Modifier.align(Alignment.TopEnd).size(DeckDimens.TouchTargetXs)
                            .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                            .clickable { onRemove(i) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Outlined.Close, stringResource(Res.string.common_delete), tint = Color.White, modifier = Modifier.size(DeckDimens.IconSm)) }
                }
                Spacer(Modifier.height(DeckSpace.Xs))
                val processed = att.processed
                Box(Modifier.width(84.dp), contentAlignment = Alignment.Center) {
                    when {
                        att.processing -> Text(stringResource(Res.string.compose_compressing), color = DeckColors.Text3, fontSize = DeckType.Micro, maxLines = 1)
                        processed != null && processed.bytes.size < att.src.bytes.size -> Text(
                            "${humanSize(att.src.bytes.size)}→${humanSize(processed.bytes.size)}",
                            color = DeckColors.Text3, fontSize = DeckType.Micro, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        else -> Text(humanSize(att.src.bytes.size), color = DeckColors.Text3, fontSize = DeckType.Micro, maxLines = 1)
                    }
                }
            }
        }
    }
    lightboxIndex?.let { idx ->
        AttachmentLightbox(images, idx, onEdit = onEdit, onDismiss = { lightboxIndex = null })
    }
}

/**
 * [#202] 添付動画の横スクロール・カルーセル。
 * [#248] トランスコード対応: 変換中はスピナー、完了後は「元→変換後」の容量を表示。
 * サムネイル生成はしていない（TODO: 先頭フレーム抽出）。アイコン + 容量のプレースホルダ。
 */
@Composable
private fun VideoCarousel(videos: List<VideoAttachment>, onRemove: (Int) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(videos.size) { i ->
            val v = videos[i]
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier.size(84.dp).clip(RoundedCornerShape(DeckRadius.Sm)).background(DeckColors.Surface3),
                    contentAlignment = Alignment.Center,
                ) {
                    if (v.processing) {
                        CircularProgressIndicator(
                            color = DeckColors.Text3, strokeWidth = 2.dp,
                            modifier = Modifier.size(DeckDimens.IconLg),
                        )
                    } else {
                        Icon(Icons.Outlined.Movie, stringResource(Res.string.compose_attach_video), tint = DeckColors.Text3, modifier = Modifier.size(DeckDimens.IconLg))
                    }
                    // 添付削除（インライン補助操作・32dp 実タップ領域）。
                    Box(
                        Modifier.align(Alignment.TopEnd).size(DeckDimens.TouchTargetXs)
                            .clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))
                            .clickable { onRemove(i) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Outlined.Close, stringResource(Res.string.common_delete), tint = Color.White, modifier = Modifier.size(DeckDimens.IconSm)) }
                }
                Spacer(Modifier.height(DeckSpace.Xs))
                Box(Modifier.width(84.dp), contentAlignment = Alignment.Center) {
                    val p = v.processed
                    val label = when {
                        v.processing -> humanSize(v.src.bytes.size)
                        p != null && p.bytes.size < v.src.bytes.size ->
                            "${humanSize(v.src.bytes.size)}→${humanSize(p.bytes.size)}"
                        else -> humanSize(v.src.bytes.size)
                    }
                    Text(label, color = DeckColors.Text3, fontSize = DeckType.Micro, maxLines = 1)
                }
            }
        }
    }
}

/**
 * [#248] 添付動画1本の状態。選択時・チップ/設定変更時に [compress]（トランスコード）を走らせ、
 * 結果と変換中フラグを Compose 状態で保持する。アップロードは [processed]（無ければ src）を使う。
 */
@Stable
class VideoAttachment(val src: PickedImage) {
    var processed by mutableStateOf<PickedImage?>(null)
        private set
    var processing by mutableStateOf(false)
        private set

    /** 指定の縦解像度でトランスコードし直す。null（高）は無変換。失敗時は原バイトを保持。 */
    suspend fun compress(
        processor: suspend (PickedImage, Int?) -> PickedImage,
        targetHeight: Int?,
    ) {
        processing = true
        processed = processor(src, targetHeight)
        processing = false
    }
}

/**
 * 添付画像1枚の状態。選択時に [compress] を走らせ、結果と圧縮中フラグを Compose 状態で保持する。
 * カルーセルの容量表示と送信時のアップロードはこの [processed] を使う。
 */
@Stable
class ComposeAttachment(val src: PickedImage) {
    var processed by mutableStateOf<PickedImage?>(null)
        private set
    var processing by mutableStateOf(true)
        private set

    /** [#739] 投稿前に付けた向きの編集（回転・左右反転）。変えたら [compress] で送信用の画像を作り直す。 */
    var edit by mutableStateOf(ImageTransform.IDENTITY)

    /** 最後に始めた [compress] の番号。古い圧縮が後から終わっても結果を上書きさせない。 */
    private var generation = 0

    /**
     * 指定解像度と今の向きの編集で圧縮し直す（解像度変更・設定変更・編集・追加時に呼ぶ）。失敗時は原画像を保持。
     * 作り直している間は [processed] を空にする（送信時は空なら今の条件でその場で圧縮するので、古い向きで送らない）。
     */
    suspend fun compress(resolution: ImageResolution, prefs: app.nostrdeck.model.ImageCompressionPrefs) {
        val gen = ++generation
        processing = true
        processed = null
        val result = processImage(src, prefs.maxDimFor(resolution), prefs.quality, edit)
        if (gen == generation) {
            processed = result
            processing = false
        }
    }
}

/** バイト数を 1.5MB / 293KB / 512B のように人間可読へ（KMP 共通実装）。 */
internal fun humanSize(bytes: Int): String = when {
    bytes >= 1024 * 1024 -> {
        val mb = (bytes * 10L / (1024 * 1024)) / 10.0  // 小数第1位まで
        "${mb}MB"
    }
    bytes >= 1024 -> "${bytes / 1024}KB"
    else -> "${bytes}B"
}

/** 解像度プリセット選択（低/中/高 = 長辺リサイズ）。モノクロのセグメント風。 */
@Composable
private fun ResolutionSelector(selected: ImageResolution, onSelect: (ImageResolution) -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(DeckRadius.Sm)).background(DeckColors.Surface2),
    ) {
        ImageResolution.entries.forEach { r ->
            val active = r == selected
            Text(
                stringResource(r.label),
                color = if (active) DeckColors.Bg else DeckColors.Text2,
                fontSize = DeckType.Caption, fontWeight = if (active) DeckWeight.Strong else DeckWeight.Body,
                modifier = Modifier
                    .clickable { onSelect(r) }
                    .background(if (active) DeckColors.Text else Color.Transparent)
                    .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Xs),
            )
        }
    }
}

/** 返信先/引用元の文脈カード。著者名・アバター・本文プレビュー(最大3行)をモノクロで表示。 */
@Composable
private fun ContextCard(parent: NostrEvent, label: String, modifier: Modifier = Modifier) {
    val repo = LocalRepository.current
    val profile = repo?.profileFlow(parent.pubkey)?.collectAsState(null)?.value
    val name = profile?.name?.takeIf { it.isNotBlank() }
        ?: runCatching { Nip19.hexToNpub(parent.pubkey).take(12) + "…" }.getOrDefault(parent.pubkey.take(12))

    Column(
        modifier.fillMaxWidth()
            .clip(RoundedCornerShape(DeckRadius.Md))
            .background(DeckColors.Surface2)
            .padding(DeckSpace.Md),
    ) {
        HintText(label)
        Spacer(Modifier.height(DeckSpace.Sm))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(seed = parent.pubkey, pictureUrl = profile?.pictureUrl, size = 28.dp)
            Spacer(Modifier.width(DeckSpace.Sm))
            Text(
                name, color = DeckColors.Text, fontSize = DeckType.Sub, fontWeight = DeckWeight.Name,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        if (parent.content.isNotBlank()) {
            Spacer(Modifier.height(DeckSpace.Sm))
            Text(
                noteAnnotated(parent.content), color = DeckColors.Text2, fontSize = DeckType.Sub,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** メンション候補1行（アバター + 表示名 + nip05）。タップで本文へ挿入。チャット Composer と共用。 */
@Composable
internal fun MentionRow(profile: Profile, onClick: () -> Unit) {
    val name = profile.name.takeIf { it.isNotBlank() }
        ?: runCatching { Nip19.hexToNpub(profile.pubkey).take(12) + "…" }.getOrDefault(profile.pubkey.take(12))
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(DeckRadius.Sm))
            .clickable(onClick = onClick)
            .padding(vertical = DeckSpace.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(seed = profile.pubkey, pictureUrl = profile.pictureUrl, size = 28.dp)
        Spacer(Modifier.width(DeckSpace.Sm))
        Column {
            ProfileNameText(name, profile.realName)   // [#1040] ニックネームがあれば元の名前を添える
            if (profile.handle.isNotBlank()) {
                Text(Nip05Display.label(profile.handle), color = DeckColors.Text3, fontSize = DeckType.Label,   // [#931]
                    lineHeight = DeckType.LineDesc, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** カーソル位置に文字列を挿入し、カーソルを挿入後の末尾へ移す。チャット Composer と共用。 */
internal fun insertAtCursor(field: TextFieldValue, s: String): TextFieldValue {
    val cur = field.selection.start.coerceIn(0, field.text.length)
    val newText = field.text.substring(0, cur) + s + field.text.substring(cur)
    return field.copy(text = newText, selection = TextRange(cur + s.length))
}

/** カーソル直前のトリガ文字 [trigger] 以降のトークンを [replacement] で置換する。 */
private fun replaceTokenBeforeCursor(field: TextFieldValue, trigger: Char, replacement: String): TextFieldValue {
    val cur = field.selection.start.coerceIn(0, field.text.length)
    val before = field.text.substring(0, cur)
    val idx = before.lastIndexOf(trigger)
    if (idx < 0) return insertAtCursor(field, replacement)
    val newText = field.text.substring(0, idx) + replacement + field.text.substring(cur)
    return field.copy(text = newText, selection = TextRange(idx + replacement.length))
}

/** カーソル位置に "#tag " を足す（直前が空白でなければ区切りスペースを入れる）。重複時はそのまま。 */
private fun appendHashtag(field: TextFieldValue, tag: String): TextFieldValue {
    if (Regex("(^|\\s)#" + Regex.escape(tag) + "(\\s|$)").containsMatchIn(field.text)) return field
    val cur = field.selection.start.coerceIn(0, field.text.length)
    val prev = field.text.getOrNull(cur - 1)
    val sep = if (prev == null || prev == ' ' || prev == '\n') "" else " "
    return insertAtCursor(field, "$sep#$tag ")
}

/** 入力中の "#…" を選んだタグで置き換える（カーソル直前）。 */
private fun completeHashtag(field: TextFieldValue, tag: String): TextFieldValue =
    replaceTokenBeforeCursor(field, '#', "#$tag ")

/** 入力中の "@…" を "nostr:<npub> " で置き換える（メンション補完・カーソル直前）。チャット Composer と共用。 */
internal fun completeMention(field: TextFieldValue, npub: String): TextFieldValue =
    replaceTokenBeforeCursor(field, '@', "nostr:$npub ")

/** 入力中の ":…" を ":shortcode: " で置き換える（カスタム絵文字補完・カーソル直前）。チャット Composer と共用。 */
internal fun insertEmojiShortcode(field: TextFieldValue, shortcode: String): TextFieldValue =
    replaceTokenBeforeCursor(field, ':', ":$shortcode: ")
