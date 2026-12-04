package app.nostrdeck

import nostr_deck_client.composeapp.generated.resources.publish_unconfirmed
import nostr_deck_client.composeapp.generated.resources.own_list_stale
import nostr_deck_client.composeapp.generated.resources.own_list_unreachable
import nostr_deck_client.composeapp.generated.resources.reaction_sent_fmt
import nostr_deck_client.composeapp.generated.resources.emoji_save_failed
import nostr_deck_client.composeapp.generated.resources.emoji_saved
import nostr_deck_client.composeapp.generated.resources.emoji_no_base
import nostr_deck_client.composeapp.generated.resources.picker_make_save_duplicate
import nostr_deck_client.composeapp.generated.resources.reaction_sent_made
import nostr_deck_client.composeapp.generated.resources.blocked_toast
import nostr_deck_client.composeapp.generated.resources.block_pending_toast
import nostr_deck_client.composeapp.generated.resources.follow_failed
import nostr_deck_client.composeapp.generated.resources.yo_failed
import nostr_deck_client.composeapp.generated.resources.yo_no_profile
import nostr_deck_client.composeapp.generated.resources.yo_sent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.Density
import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.NyanMode
import app.nostrdeck.model.TextScale
import app.nostrdeck.model.ThemeMode
import app.nostrdeck.model.UiScale
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import app.nostrdeck.theme.DeckDensity
import app.nostrdeck.i18n.Dialect
import app.nostrdeck.data.SampleData
import app.nostrdeck.signer.SignerProvider
import app.nostrdeck.state.DeckState
import app.nostrdeck.state.ExternalIntent
import app.nostrdeck.state.ExternalIntents
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckTheme
import app.nostrdeck.ui.AppScaffold
import app.nostrdeck.ui.LocalDeckDensity
import app.nostrdeck.ui.LocalNoteNav
import app.nostrdeck.ui.LocalProfileNames
import app.nostrdeck.ui.LocalRepository
import app.nostrdeck.ui.LoginGate
import app.nostrdeck.ui.TermsGate
import app.nostrdeck.ui.InAppToastHost
import app.nostrdeck.ui.NoteNav
import app.nostrdeck.ui.Nyan
import app.nostrdeck.state.DetailRoute
import app.nostrdeck.state.EventLink
import app.nostrdeck.state.resolveEventLinkRoute
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * アプリのルート（Android/iOS 共通の入口）。
 * [repository] が渡されれば実データ、null なら SampleData にフォールバック。
 */
@Composable
fun App(
    repository: EventRepository? = null,
    // [#14] Desktop が Window レベルでキーを拾えるよう、生成した DeckState を渡す（既定は無視）。
    onDeckState: (DeckState) -> Unit = {},
) {
    // [#152] テーマ設定（OSに合わせる/ライト/ダーク）。既定はダーク（従来挙動）。
    val themeMode by (repository?.themeModeFlow()?.collectAsState()
        ?: remember { mutableStateOf(ThemeMode.DARK) })
    // [#258] カスタムテーマの3色（ThemeMode.CUSTOM のときだけ効く）。
    val customTheme by (repository?.customThemeFlow()?.collectAsState()
        ?: remember { mutableStateOf(app.nostrdeck.model.CustomThemePrefs.DEFAULT) })
    DeckTheme(themeMode, customTheme) {
        // カラム構成は pinned_column に永続化する。初回（空）のみ既定をseedして保存し、
        // 以降は保存済みを復元。追加/固定/解除/並べ替えのたびに DeckState から保存する。
        val state = remember {
            val persisted = repository?.loadPinnedColumns().orEmpty()
            val initial = persisted.ifEmpty { SampleData.columns }
            if (persisted.isEmpty()) repository?.persistPinnedColumns(SampleData.columns.filter { it.pinned })
            DeckState(initial, onPinnedChanged = { cols -> repository?.persistPinnedColumns(cols) })
        }
        LaunchedEffect(state) { onDeckState(state) }
        // 本文メンション(@npub…)解決用の pubkey→name マップを供給（実データ時のみ）。
        val names by (repository?.profileNames()?.collectAsState(emptyMap<String, String>())
            ?: remember { mutableStateOf(emptyMap<String, String>()) })
        // [#1040] 自分が付けたニックネーム（DB の行をじかに描く画面が引く）
        val nicknames by (repository?.nicknamesFlow()?.collectAsState()
            ?: remember { mutableStateOf(emptyMap<String, String>()) })
        // 本文リンクのタップ遷移: @→プロフィール / #→ハッシュタグカラム / note・nevent→スレッド
        // （[#791] パブリックチャットの kind:40/42 はルームを重ねる）。
        val navScope = rememberCoroutineScope()
        val noteNav = remember(state, repository) {
            // [#791] 開き先の判定中（取得待ち）に別のリンクを押したら前の判定は捨てる（後から古いほうが開かないように）。
            var pendingEventLink: Job? = null
            NoteNav(
                onMention = { hex -> state.openProfile(hex) },
                onHashtag = { tag -> state.openHashtag(tag) },
                onEventLink = { link ->
                    pendingEventLink?.cancel()
                    pendingEventLink = navScope.launch { openEventLink(state, repository, link) }
                },
                // naddr は kind+著者+dTag から実イベント id を解決してスレッドを開く（Markdown 記事と同じ経路）。
                onAddr = { addr ->
                    navScope.launch {
                        repository?.resolveAddress(addr.kind, addr.pubkey, addr.dTag, addr.relays)
                            ?.let { id -> state.openThreadDetail(id) }
                    }
                },
            )
        }
        // [#login] 未ログイン（鍵を自動生成しない）ならログインゲートを出す。
        // ログイン成立の瞬間だけ identity を読み直す（起動時に既ログインなら start() 済みなので二重取得しない）。
        val loggedIn by SignerProvider.session.collectAsState()
        val termsAccepted by (repository?.termsAcceptedFlow()?.collectAsState() ?: remember { mutableStateOf(true) })
        var wasLoggedIn by remember { mutableStateOf(loggedIn) }
        LaunchedEffect(loggedIn) {
            if (loggedIn && !wasLoggedIn) repository?.reloadForNewIdentity()
            wasLoggedIn = loggedIn
        }
        // [#374] リレー同期の差分適用で確定したカラム構成を UI に反映（ローカル保存は Repository 側で済み）。
        LaunchedEffect(state, repository) {
            repository?.remoteDeckColumnsFlow()?.collect { specs -> state.applyPinnedColumns(specs) }
        }
        // [#423] 送信の受理を確認できなかったことを知らせる（投稿・リアクション等。間引きは Repository 側）。
        val toast = app.nostrdeck.ui.rememberToaster()
        val unconfirmedMsg = app.nostrdeck.i18n.stringResource(
            nostr_deck_client.composeapp.generated.resources.Res.string.publish_unconfirmed,
        )
        LaunchedEffect(repository) {
            repository?.publishUnconfirmedFlow()?.collect { toast(unconfirmedMsg) }
        }
        // [#951] ブロックの結果を知らせる（押した投稿の行はすぐ消えるので、行ではなくここで出す）。
        LaunchedEffect(repository) {
            repository?.blockResultFlow()?.collect { result ->
                val r = nostr_deck_client.composeapp.generated.resources.Res.string
                toast(app.nostrdeck.i18n.getString(
                    if (result == app.nostrdeck.data.EventRepository.BlockResult.SAVED) r.blocked_toast else r.block_pending_toast,
                ))
            }
        }
        // [#1032] フォローの書き換えに失敗した（署名・発行）。押したボタンは元に戻るだけなので、ここで知らせる。
        LaunchedEffect(repository) {
            repository?.followFailureFlow()?.collect {
                toast(app.nostrdeck.i18n.getString(nostr_deck_client.composeapp.generated.resources.Res.string.follow_failed))
            }
        }
        // [#1024] Yo を送った結果を知らせる（通知の行はスクロールで消え、プロフィールのメニューは閉じているので、ここで出す）。
        LaunchedEffect(repository) {
            repository?.yoResultFlow()?.collect { result ->
                val r = nostr_deck_client.composeapp.generated.resources.Res.string
                toast(app.nostrdeck.i18n.getString(
                    when (result) {
                        app.nostrdeck.data.EventRepository.YoResult.SENT -> r.yo_sent
                        app.nostrdeck.data.EventRepository.YoResult.NO_PROFILE -> r.yo_no_profile
                        app.nostrdeck.data.EventRepository.YoResult.FAILED -> r.yo_failed
                    },
                ))
            }
        }
        // [#732] 絵文字ピッカーからリアクションを送ったことを知らせる（投稿の行には出さない方針）。
        LaunchedEffect(repository) {
            repository?.reactionSentFlow()?.collect { sent ->
                val r = nostr_deck_client.composeapp.generated.resources.Res.string
                // [#775] 作った絵文字で名前が自動（nostrism_…）のときは、名前を出しても意味をなさないので「作った絵文字で」。
                toast(
                    if (sent.made) app.nostrdeck.i18n.getString(r.reaction_sent_made)
                    else app.nostrdeck.i18n.getString(r.reaction_sent_fmt, sent.emoji),
                )
            }
        }
        // [#775] ピッカーで作った絵文字を「自分の絵文字リストにも保存」した結果（リアクションの成否とは別に知らせる）。
        LaunchedEffect(repository) {
            repository?.madeEmojiSavedFlow()?.collect { result ->
                val r = nostr_deck_client.composeapp.generated.resources.Res.string
                toast(
                    app.nostrdeck.i18n.getString(
                        when (result) {
                            app.nostrdeck.data.EventRepository.EmojiAppend.SAVED -> r.emoji_saved
                            app.nostrdeck.data.EventRepository.EmojiAppend.DUPLICATE -> r.picker_make_save_duplicate
                            app.nostrdeck.data.EventRepository.EmojiAppend.UNREACHABLE -> r.emoji_no_base
                            app.nostrdeck.data.EventRepository.EmojiAppend.FAILED -> r.emoji_save_failed
                        },
                    ),
                )
            }
        }
        // [#478] 自分のリスト（フォロー・ミュート等）の編集を止めた理由。どの画面から操作しても同じ文言で知らせる。
        val ownListUnreachableMsg = app.nostrdeck.i18n.stringResource(
            nostr_deck_client.composeapp.generated.resources.Res.string.own_list_unreachable,
        )
        val ownListStaleMsg = app.nostrdeck.i18n.stringResource(
            nostr_deck_client.composeapp.generated.resources.Res.string.own_list_stale,
        )
        LaunchedEffect(repository) {
            repository?.ownListErrorFlow()?.collect { err ->
                toast(
                    when (err) {
                        EventRepository.OwnListError.UNREACHABLE -> ownListUnreachableMsg
                        EventRepository.OwnListError.STALE -> ownListStaleMsg
                    },
                )
            }
        }
        // [#100][#101] 外部 Intent（共有/ディープリンク）の消費。未ログイン中は値を保持したまま
        // 待ち、ログイン成立（session=true）で combine が再発火して処理される。
        LaunchedEffect(state, repository) {
            combine(ExternalIntents.pending, SignerProvider.session) { intent, session -> intent to session }
                .collect { (intent, session) ->
                    if (intent == null || !session) return@collect
                    when (intent) {
                        is ExternalIntent.ShareText -> {
                            // [#1021] 音楽サービスのリンクが入っていれば、投稿するかステータスに出すかを選んでもらう
                            // （選ぶ画面は AppScaffold の SharedMusicDialog）。
                            val music = app.nostrdeck.model.NowPlaying.musicLinkIn(intent.text)
                            if (music != null) {
                                state.sharedMusic = app.nostrdeck.state.SharedMusic(intent.text, music)
                            } else {
                                // 共有テキストをコンポーザー初期値に。返信/引用モードの残骸はクリア。
                                state.replyTo = null
                                state.quoting = null
                                state.composeInitialText = intent.text
                                state.showCompose = true
                            }
                        }
                        is ExternalIntent.ShareImage -> {
                            // [#201] 共有画像をコンポーザーの初期添付に。返信/引用モードの残骸はクリア。
                            state.replyTo = null
                            state.quoting = null
                            state.composeInitialImageUris = intent.uris
                            state.showCompose = true
                        }
                        is ExternalIntent.OpenProfile -> state.openProfile(intent.pubkeyHex)
                        is ExternalIntent.OpenEvent -> {
                            // 未取得でも requestEvent で取得を促してからスレッドを開く
                            // （ThreadDetail 側も未キャッシュ分は自前で解決を試みる）。
                            repository?.requestEvent(intent.id, intent.relays)
                            state.openThreadDetail(intent.id)
                        }
                        is ExternalIntent.OpenAddr -> {
                            // [#200] naddr は kind+著者+dタグ を実イベント id へ解決してから開く
                            // （本文中 naddr タップ=NoteNav.onAddr と同じ経路）。resolveAddress は
                            // DB 未取得なら #d 付き REQ をリレーへ投げて取り込みを待つ（=未取得も自動 fetch）。
                            repository?.resolveAddress(intent.kind, intent.pubkey, intent.dTag, intent.relays)
                                ?.let { id -> state.openThreadDetail(id) }
                        }
                    }
                    ExternalIntents.consume()
                }
        }
        // [#appearance] 表示サイズと文字サイズを LocalDensity へ反映（独立2軸）。
        //  - 表示サイズ(uiScale): density に乗算 → dp を含む UI 全体（アイコン・余白・
        //    カラム幅・下部ナビのアイコン）と文字がまとめて拡大する。
        //  - 文字サイズ(textScale): fontScale に乗算 → sp 指定の文字だけ追加で拡大する。
        // 両者は掛け合わせて効く（Android の「表示サイズ」×「フォントサイズ」と同じ考え方）。
        val textScale by (repository?.textScaleFlow()?.collectAsState()
            ?: remember { mutableStateOf(TextScale.SMALL) })
        val uiScale by (repository?.uiScaleFlow()?.collectAsState()
            ?: remember { mutableStateOf(UiScale.SMALL) })
        // [#327] 太字モード。DeckWeight は snapshot state なので apply するだけで全体に効く。
        val boldText by (repository?.boldTextFlow()?.collectAsState()
            ?: remember { mutableStateOf(false) })
        DeckWeight.apply(boldText)
        // [#675] 廃人モード。DeckDensity も snapshot state なので apply するだけで全体に効く。
        val denseMode by (repository?.denseModeFlow()?.collectAsState()
            ?: remember { mutableStateOf(false) })
        DeckDensity.apply(denseMode)
        // [#710] うにゅうと握手（関西弁 UI）。Dialect も snapshot state なので apply するだけで全画面の文言に効く。
        val kansaiMode by (repository?.kansaiModeFlow()?.collectAsState()
            ?: remember { mutableStateOf(false) })
        Dialect.apply(kansaiMode)
        LaunchedEffect(Unit) {
            // 同梱の辞書（Web と共通の ja-kansai.json）を読む。読めなくても日本語のまま動く。
            runCatching {
                Dialect.load(Dialect.parse(nostr_deck_client.composeapp.generated.resources.Res.readBytes(Dialect.DICT_PATH).decodeToString()))
            }.onFailure { println("Nostrism kansai dict load failed: ${it.message}") }
        }
        // [#378] にゃにゃにゃウイルス。Nyan は snapshot state なので apply するだけで
        // 猫耳(Avatar)とにゃいず(noteAnnotated)の両方に効く。表示専用・発行には無関係。
        val nyanMode by (repository?.nyanModeFlow()?.collectAsState()
            ?: remember { mutableStateOf(NyanMode.OFF) })
        val nyanMe by (repository?.loggedInPubkey()?.collectAsState(null)
            ?: remember { mutableStateOf<String?>(null) })
        Nyan.apply(nyanMode, nyanMe)
        // [#930] 時刻の表示。TimeDisplaySetting も snapshot state なので apply するだけで時刻を出す全箇所に効く。
        val timeDisplay by (repository?.timeDisplayFlow()?.collectAsState()
            ?: remember { mutableStateOf(app.nostrdeck.model.TimeDisplay.RELATIVE) })
        app.nostrdeck.ui.TimeDisplaySetting.apply(timeDisplay)
        // [#1024] Yo の通知の見た目。YoStyleSetting も snapshot state（Yo の行と通知の見出しが読む）。
        val yoStyle by (repository?.yoStyleFlow()?.collectAsState()
            ?: remember { mutableStateOf(app.nostrdeck.model.YoStyle.COLOR) })
        app.nostrdeck.ui.YoStyleSetting.apply(yoStyle)
        // [#1044] 「ステータスを更新」の置き場所（右下・レールのボタンか、自分のアイコンのメニューか）。
        val statusButtonPlace by (repository?.statusButtonPlaceFlow()?.collectAsState()
            ?: remember { mutableStateOf(app.nostrdeck.model.StatusButtonPlace.BUTTON) })
        app.nostrdeck.ui.StatusButtonSetting.apply(statusButtonPlace)
        // [#1057] シングルカラムのナビゲーションの置き場所（幅に合わせる / 下のバー）。
        val singleColumnNav by (repository?.singleColumnNavFlow()?.collectAsState()
            ?: remember { mutableStateOf(app.nostrdeck.model.SingleColumnNav.AUTO) })
        app.nostrdeck.ui.SingleColumnNavSetting.apply(singleColumnNav)
        val density = LocalDensity.current
        // [#196] スケール込み density を1つ作り、LocalDensity と（Dialog へ伝播させる用の）
        // LocalDeckDensity の両方へ供給する。Dialog/Popup 内では DeckScaled で再適用する。
        val scaledDensity = Density(
            density.density * uiScale.factor,
            density.fontScale * textScale.factor,
        )
        // [#984] 文字の最小（8）を判定する倍率。端末の設定 × 文字サイズの倍率（スーパーハッカーなら ×0.75）。
        DeckType.apply(scaledDensity.fontScale)
        CompositionLocalProvider(
            LocalRepository provides repository,
            LocalProfileNames provides names,
            app.nostrdeck.ui.LocalNicknames provides nicknames,
            LocalNoteNav provides noteNav,
            LocalDensity provides scaledDensity,
            LocalDeckDensity provides scaledDensity,
        ) {
            // システムバー裏まで暗色で塗る（iOS はウィンドウ既定が白でステータスバー裏が白帯に
            // なるため）。子は systemBars 分を padding するので、この背景が最上端まで敷かれる。
            // [#177] 背景（フォーム外）タップで入力フォーカス/キーボードを閉じる。iOS はフィールド
            // 外タップで自動解除されず、キーボードが残って更新ボタン等が押せなくなるため。
            // detectTapGestures は子（ボタン/TextField）が消費したタップでは発火せず、スクロールは
            // 移動を伴うので tap 扱いにならない → 通常操作と競合しない。Dialog は別ウィンドウのため
            // 各 Dialog 側にも同処理を入れる。
            val rootFocus = LocalFocusManager.current
            Box(
                Modifier.fillMaxSize().background(DeckColors.Bg)
                    .pointerInput(Unit) { detectTapGestures { rootFocus.clearFocus() } },
            ) {
                // 実データ運用（repository あり）で未ログインならゲート。SampleData プレビュー時は素通し。
                // [#951] その前に利用規約の同意（ログイン済みでも、同意していない版なら一度出す）。
                when {
                    repository != null && !termsAccepted -> TermsGate(onAgree = { repository.acceptTerms() })
                    repository != null && !loggedIn -> LoginGate()
                    else -> AppScaffold(state)
                }
                // 画面の中に出すトースト（iOS）。ゲートの外に置き、画面が切り替わっても出せるように（削除の完了など）。
                // 下のナビバーに重ならない高さに出す。
                InAppToastHost(
                    Modifier.align(Alignment.BottomCenter)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
                        .padding(bottom = 72.dp),
                )
            }
        }
    }
}

/**
 * [#791] 本文の note・nevent を開く。kind:40/42（パブリックチャット）ならルームを重ね、それ以外はスレッド。
 * kind は nevent → 手元のイベント → 手元のチャンネル一覧 → 取得（最大 6 秒）の順で決める（[resolveEventLinkRoute]）。
 * 取得しても分からなければスレッド（従来どおり）。
 */
private suspend fun openEventLink(state: DeckState, repo: EventRepository?, link: EventLink) {
    val route = resolveEventLinkRoute(
        link,
        local = { id -> repo?.eventByIdFlow(id)?.first() },
        isKnownChannel = { id -> repo?.channelsFlow()?.first()?.any { it.id == id } == true },
        fetch = { id, relays -> repo?.fetchEvent(id, relays) },
    )
    // スレッドで開くときもリレーヒントは取得に使う（スレッド表示は ids で取り直すがヒントを知らない）。
    if (route is DetailRoute.ThreadView && link.relays.isNotEmpty()) repo?.requestEvent(link.id, link.relays)
    state.openDetail(route)
}
