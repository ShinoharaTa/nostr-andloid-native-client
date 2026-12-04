package app.nostrdeck.state

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.nostrdeck.model.ColumnKind
import app.nostrdeck.model.ColumnSpec
import app.nostrdeck.model.ColumnTemplate
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.build

/** 左レール/下タブのグローバル宛先（アプリ機能）。コンテンツはカラム側。 */
enum class NavDest { HOME, SEARCH, NOTIFICATIONS, DM, CHANNELS, SETTINGS }

/** [#14] キーボードショートカットで選択中の投稿に対して行うアクション。 */
enum class KbAction { OPEN, REPLY, REPOST, REACT, BOOKMARK }

/** [#991] 通知画面（通知カラムが無い人の [NavDest.NOTIFICATIONS]）を先頭へ戻すときの [DeckState.scrollTopTarget]。カラムの id とは重ならない。 */
const val NOTIFICATIONS_SCREEN_SCROLL_ID = "screen:notifications"

/**
 * 全幅で重ねる詳細ルート（どの宛先からでもプロフィール/スレッドを開ける）。
 * Deck の細いカラムではなく、コンテンツ領域いっぱいの adaptive 2ペイン/タブで描く。
 * [DeckState.detailStack] にスタックし、戻るで pop する（プロフィール↔スレッドを行き来できる）。
 */
sealed interface DetailRoute {
    data class ProfileView(val pubkey: String) : DetailRoute
    data class ThreadView(val eventId: String) : DetailRoute
    /**
     * [#791] パブリックチャット（NIP-28）のルーム。本文の kind:40/42 へのリンクから重ねる（タブは移らない）。
     * [messageId] があれば（kind:42 へのリンク）、その発言の位置まで送って強調する。
     */
    data class ChannelRoomView(val channelId: String, val messageId: String? = null) : DetailRoute
}

/**
 * Deck 全体の状態ホルダ（whiteboard「統合モデル」）。
 *
 * フィード/スレッド/ルームをすべて [columns] の ColumnSpec として保持し、
 * pinned の有無だけで永続性とレール表示を制御する。
 *
 * NOTE: 現状は `remember` で保持する想定。Android の折り↔展開は
 *   コンフィグ変更で破棄されるため、本番では ViewModel / rememberSaveable へ
 *   hoist してスクロール位置とともに保持する（whiteboard の TODO）。
 *   [#933] そのときはスマホ表示の開始ページ（CompactPager。いまはホームのカラムから始める）も、
 *   ページ番号ではなくカラム id で戻すよう見直す。
 */
class DeckState(
    initial: List<ColumnSpec>,
    /** ピン留め集合が変化したら呼ばれる（永続化フック）。null ならメモリのみ。 */
    private val onPinnedChanged: ((List<ColumnSpec>) -> Unit)? = null,
) {

    /** ピン留め(永続) + 一時(transient) を順序付きで保持。Deck/レールの SSOT。 */
    val columns = mutableStateListOf<ColumnSpec>().apply { addAll(initial.sortedBy { it.order }) }

    /** ピン留め集合（順序込み）を永続化フックへ通知する。 */
    private fun persistPinned() = onPinnedChanged?.invoke(columns.filter { it.pinned })

    /** レール/下タブの選択中宛先。 */
    var navDest: NavDest
        get() = navDestState
        set(value) {
            // [#806] 設定から離れたら、アイコンのメニューから開いたセクションの戻り先は忘れる。
            if (value != NavDest.SETTINGS) settingsReturn = null
            navDestState = value
        }
    private var navDestState by mutableStateOf(NavDest.HOME)

    // 各 list-detail 宛先で選択中の項目（右ペイン）。Compact では null=一覧 / 非null=詳細。
    var publicChatRoom by mutableStateOf<String?>(null)   // 選択中チャンネル id
    var dmThread by mutableStateOf<String?>(null)         // 選択中の相手 pubkey
    /**
     * [#1053] DM の一覧で「その他」タブを開いているか。一覧の中（remember）で持つと、シングルカラムでは会話を
     * 開いたときに一覧ごと画面から外れて選択が消え、戻ると「フォロー中」タブに戻っていた。
     */
    var dmShowOthers by mutableStateOf(false)
    var settingsSection by mutableStateOf<String?>(null)  // 選択中の設定セクション

    /**
     * [#806] アイコンのメニューから設定のセクション（[section]）を開く前の画面。
     * 宛先・重ねていた詳細・表示中のカラム（Compact のホーム）を覚えて、そのセクションを閉じたらここへ戻す。
     */
    private data class SettingsReturn(
        val section: String,
        val dest: NavDest,
        val details: List<DetailRoute>,
        val columnId: String?,
    )
    private var settingsReturn: SettingsReturn? = null

    /**
     * [#806] アイコンのメニューから設定のセクション（ミュート・リレー等。設定の一覧には並ばない）を直接開く。
     * 設定の外から開いたときは開く前の画面を覚え、[closeSettingsSection] でそこへ戻す。
     * 設定の中から開き直したときは、最初に覚えた戻り先のまま（設定の一覧から入っていたなら一覧へ戻る）。
     */
    fun openSettingsSection(id: String) {
        settingsReturn = if (navDest != NavDest.SETTINGS) {
            SettingsReturn(id, navDest, detailStack.toList(), visibleColumnId)
        } else {
            settingsReturn?.copy(section = id)
        }
        clearDetail()
        settingsSection = id
        navDest = NavDest.SETTINGS
    }

    /**
     * 設定のセクションを閉じる（Compact の ← / システムバック）。設定の一覧から開いたセクションは一覧へ戻る。
     * [#806] アイコンのメニューから開いたセクションは、メニューを開く前の画面へ戻る。
     */
    fun closeSettingsSection() {
        val back = settingsReturn?.takeIf { it.section == settingsSection }
        settingsSection = null
        if (back == null) return
        // ホームはカラムの位置まで戻す（ホームを離れている間に Pager が作り直されてホームのカラムへ戻っているため。#933）。
        val column = back.columnId?.takeIf { id -> back.dest == NavDest.HOME && columns.any { it.id == id } }
        if (column != null) jumpTo(column) else navDest = back.dest
        detailStack.addAll(back.details)
    }

    /** レールアイコン/タブから要求されたジャンプ先カラム id（消費後に null へ）。 */
    var jumpTarget by mutableStateOf<String?>(null)
        private set

    /**
     * [#405] コンパクト表示（Pager）で現在表示中のカラム id。Deck（横並び）では null。
     * 「通知」ナビの選択状態判定に使う（通知カラムを開いている間は通知ボタンを選択表示）。
     */
    var visibleColumnId by mutableStateOf<String?>(null)

    /**
     * [#422] 「ホーム」ナビのタップ。フォロー中カラムへジャンプし、無ければ先頭カラムへ。
     * 以前は「最後に見ていたカラム」に戻るだけで、フォロー中へ一発で戻る手段が無かった。
     */
    fun openHome() {
        clearDetail()
        val target = columns.getOrNull(homeColumnIndex())?.id
        if (target != null) jumpTo(target) else navDest = NavDest.HOME
    }

    /** [#422][#933] ホームのカラム（フォロー中。無ければ先頭）の位置。カラムが無ければ 0。 */
    fun homeColumnIndex(): Int = columns.indexOfFirst { it.kind == ColumnKind.FOLLOWING }.coerceAtLeast(0)

    /**
     * [#917] スマホ表示で先頭へ戻すよう求められたカラム id。CompactPager がスクロールし終えたら null に戻す。
     */
    var scrollTopTarget by mutableStateOf<String?>(null)
        private set
    fun consumeScrollTop() { scrollTopTarget = null }

    /**
     * [#917] スマホ表示（シングルカラム）の「ホーム」のタップ。
     * ホームでカラムを見ているときは、そのカラムを先頭（チャットのルームは最新＝下端）へ戻す。
     * すでに先頭にいるときは従来どおりフォロー中へ（[openHome]。#422 の「フォロー中へ一発で戻る」を 2 回目のタップに残す）。
     * ほかの画面・詳細を重ねているとき・通知カラムを見ているとき（ナビは「通知」が選択表示）も [openHome]。
     * デッキ表示ではカラムが全部見えていて「表示中のカラム」が決まらないので使わない。
     */
    fun tapHomeCompact() {
        val id = visibleColumnId
        if (navDest != NavDest.HOME || hasDetail || notificationsActive || id == null || columns.none { it.id == id }) {
            openHome()
            return
        }
        val list = listStateFor(id)
        if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) openHome() else scrollTopTarget = id
    }

    /**
     * [#794] 「パブリックチャット」ナビのタップ。常にチャンネル一覧へ。
     * #422 の「メッセージ」（DM とチャットを切り替えでまとめた画面）はやめ、DM は自分のアイコンのメニューから開く。
     */
    fun openPublicChat() {
        clearDetail()
        navDest = NavDest.CHANNELS
    }

    /** [#405] 通知カラム（あれば）。「通知」ナビのジャンプ先。 */
    val notificationsColumnId: String? get() = columns.firstOrNull { it.kind == ColumnKind.NOTIFICATIONS }?.id

    /**
     * [#405] 「通知」ナビの選択状態。従来の通知画面を開いているか、コンパクト表示で
     * 通知カラムがいま見えているとき。Deck ではカラムが全部見えるので後者は成立しない。
     */
    val notificationsActive: Boolean
        get() = navDest == NavDest.NOTIFICATIONS ||
            (navDest == NavDest.HOME && visibleColumnId != null && visibleColumnId == notificationsColumnId)

    /**
     * [#409] レールの「ホーム」の選択状態。現在のカラムがピン留め目次で示せるときは目次側だけを
     * 点灯させ（選択箇所は常に1つ。タブを左から押すと目次が上から順に動く）、示せないとき
     * （横スクロールしない Deck、一時カラムを表示中）はホームを点灯する。
     */
    val railHomeActive: Boolean
        get() = navDest == NavDest.HOME &&
            (visibleColumnId == null || pinnedColumns.none { it.id == visibleColumnId })

    /**
     * [#405] 「通知」ナビのタップ。通知カラムがあればそこへジャンプし、無いユーザーだけ
     * 従来の通知画面（同じフィード）を開く。カラム一覧と通知タブの二重表示をやめる。
     */
    fun openNotifications() {
        clearDetail()
        val id = notificationsColumnId
        if (id != null) jumpTo(id) else navDest = NavDest.NOTIFICATIONS
    }

    /**
     * [#991] スマホ表示の「通知」のタップ。通知カラム（無ければ通知画面）へ移り、一番上（最新）まで戻す。
     * 通知カラムをいま見ているときは、ホーム（#917）と同じく滑らせて先頭へ（[scrollTopTarget]）。
     * ほかのカラム・画面から移るときは、移る前に先頭へ置き直す（移り先のカラムはまだ並んでいないので滑らせられない）。
     * 通知画面は開くたびに作り直されて先頭から出るので、見ているときだけ [NOTIFICATIONS_SCREEN_SCROLL_ID] で戻す。
     * デッキ表示（カラムが横に並ぶ）では使わない（[openNotifications] のまま）。
     */
    fun tapNotificationsCompact() {
        val id = notificationsColumnId
        when {
            id == null -> {
                if (navDest == NavDest.NOTIFICATIONS) scrollTopTarget = NOTIFICATIONS_SCREEN_SCROLL_ID
                openNotifications()
            }
            navDest == NavDest.HOME && !hasDetail && visibleColumnId == id -> scrollTopTarget = id
            else -> {
                listStateFor(id).requestScrollToItem(0)
                openNotifications()
            }
        }
    }

    val pinnedColumns: List<ColumnSpec> get() = columns.filter { it.pinned }

    /** カラム追加シート（テンプレ選択）の表示状態。 */
    var showAddColumn by mutableStateOf(false)

    /** ノート投稿シートの表示状態。 */
    var showCompose by mutableStateOf(false)

    /** [#1019] 自分のステータス（NIP-38 の 1 行）を更新する画面の表示状態。 */
    var showStatusEditor by mutableStateOf(false)

    /**
     * [#1021] 音楽アプリの「共有」で受け取った曲（共有された文字に音楽サービスのリンクがあるとき）。
     * 「投稿する / ステータスに出す」を選ぶ画面を出す。選ぶか閉じたら null に戻す。
     */
    var sharedMusic by mutableStateOf<SharedMusic?>(null)

    /** [#100] コンポーザーの初期テキスト（共有ターゲット経由）。閉じたらクリアする。 */
    var composeInitialText by mutableStateOf<String?>(null)

    /** [#1021] 文面を入れた状態で投稿欄を開く（返信・引用の残りは外す。共有で受け取ったときと同じ）。 */
    fun openComposeWith(text: String) {
        replyTo = null
        quoting = null
        composeInitialText = text
        showCompose = true
    }

    /** [#201] コンポーザーの初期添付画像（共有ターゲット経由の content URI 文字列）。閉じたらクリアする。 */
    var composeInitialImageUris by mutableStateOf<List<String>>(emptyList())

    /** 返信対象（非null なら ComposeSheet は返信モード）。送信/破棄でクリアする。 */
    var replyTo by mutableStateOf<NostrEvent?>(null)

    /** 引用リポスト対象（非null なら ComposeSheet は引用モード）。送信/破棄でクリアする。 */
    var quoting by mutableStateOf<NostrEvent?>(null)

    // [#14] キーボードショートカット状態。ハイライトはキー操作で出現（マウス操作の邪魔をしない）。
    /** 選択ハイライトを表示中か（j/k 等の初回操作で true）。 */
    var kbActive by mutableStateOf(false)
    /** キーボードフォーカス中のカラム id（h/l で移動）。 */
    var kbFocusColumnId by mutableStateOf<String?>(null)
    /** カラム id → 選択中インデックス。 */
    val kbSelected = mutableStateMapOf<String, Int>()
    /** カラム id → 可視件数（各カラムが自分の件数を書き込む。クランプ用）。 */
    val kbCount = mutableStateMapOf<String, Int>()
    /** アクション実行要求 (カラム id, 種別)。対象カラムが実行して null に戻す。 */
    var kbAction by mutableStateOf<Pair<String, KbAction>?>(null)
    /** ショートカット一覧オーバーレイの表示（? キー）。 */
    var showShortcutsHelp by mutableStateOf(false)

    /** 選択を delta ぶん動かす（範囲内にクランプ）。件数0なら何もしない。 */
    fun kbMoveSelection(columnId: String, delta: Int) {
        val count = kbCount[columnId] ?: 0
        if (count == 0) return
        val cur = kbSelected[columnId] ?: -1
        kbSelected[columnId] = (cur + delta).coerceIn(0, count - 1)
        kbActive = true
    }

    /** 選択を先頭/末尾へ。 */
    fun kbSelectEdge(columnId: String, toBottom: Boolean) {
        val count = kbCount[columnId] ?: 0
        if (count == 0) return
        kbSelected[columnId] = if (toBottom) count - 1 else 0
        kbActive = true
    }

    /** カラムフォーカスを移動し、そのカラムを表示範囲へスクロールする。 */
    fun kbFocusColumn(index: Int) {
        if (columns.isEmpty()) return
        val i = index.coerceIn(0, columns.lastIndex)
        val id = columns[i].id
        kbFocusColumnId = id
        kbActive = true
        if (kbSelected[id] == null) kbSelected[id] = 0
        jumpTo(id)
    }

    /**
     * 全幅詳細ルートのスタック（プロフィール/スレッド）。非空ならコンテンツ領域に重ねて表示。
     * 末尾が現在表示中。戻る/閉じるで pop。宛先を切り替えると clear する。
     */
    val detailStack = mutableStateListOf<DetailRoute>()
    val hasDetail: Boolean get() = detailStack.isNotEmpty()

    /** プロフィールを全幅で開く（同じ pubkey が末尾なら何もしない）。 */
    fun openProfile(pubkey: String) {
        if ((detailStack.lastOrNull() as? DetailRoute.ProfileView)?.pubkey == pubkey) return
        detailStack.add(DetailRoute.ProfileView(pubkey))
    }

    /** 本文の #タグをタップ → ハッシュタグカラムを一時追加して開く（既にあればジャンプ）。 */
    fun openHashtag(tag: String) {
        val clean = tag.removePrefix("#").lowercase()
        if (clean.isBlank()) return
        val existing = columns.firstOrNull { it.kind == ColumnKind.HASHTAG && it.filter.hashtags.firstOrNull() == clean }
        if (existing != null) { clearDetail(); jumpTo(existing.id); return }
        clearDetail()
        openTransient(ColumnTemplate.HASHTAG.build(clean))
    }

    /** スレッドを全幅で開く（プロフィール内のノートタップ等）。 */
    fun openThreadDetail(eventId: String) {
        if ((detailStack.lastOrNull() as? DetailRoute.ThreadView)?.eventId == eventId) return
        detailStack.add(DetailRoute.ThreadView(eventId))
    }

    /** [#791] パブリックチャットのルームを全幅で重ねる（同じルート＝同じルーム・同じ発言が末尾なら何もしない）。 */
    fun openChannelRoom(channelId: String, messageId: String? = null) {
        val route = DetailRoute.ChannelRoomView(channelId, messageId)
        if (detailStack.lastOrNull() == route) return
        detailStack.add(route)
    }

    /** [#791] 判定済みの詳細ルートを開く（本文リンクの開き先の判定結果をそのまま渡す）。 */
    fun openDetail(route: DetailRoute) = when (route) {
        is DetailRoute.ProfileView -> openProfile(route.pubkey)
        is DetailRoute.ThreadView -> openThreadDetail(route.eventId)
        is DetailRoute.ChannelRoomView -> openChannelRoom(route.channelId, route.messageId)
    }

    /** 詳細ルートを1つ閉じる。閉じたら true（戻る操作で消費）。 */
    fun popDetail(): Boolean {
        if (detailStack.isEmpty()) return false
        detailStack.removeAt(detailStack.lastIndex)
        return true
    }

    /** 宛先切替時に詳細ルートを畳む（下タブ/レールで別機能へ移るとき）。 */
    fun clearDetail() { detailStack.clear() }

    /** テンプレから生成したカラムを末尾に追加（永続=pinned）してジャンプ。 */
    fun addColumn(spec: ColumnSpec) {
        columns.add(spec)
        if (spec.pinned) persistPinned()
        jumpTo(spec.id)
    }

    /** カラムごとのスクロール位置を保持（recomposition を跨いで維持）。 */
    private val listStates = mutableMapOf<String, LazyListState>()
    fun listStateFor(id: String): LazyListState = listStates.getOrPut(id) { LazyListState() }

    /**
     * デッキの対象カラムへジャンプ要求を出す。ジャンプ先は必ずホームのデッキなので、
     * 非ホーム宛先（設定/通知/DM/パブリックチャット等）から呼ばれても [navDest] を HOME に戻す。
     * こうしないと DeckArea の LaunchedEffect（ホーム表示時のみ稼働）にジャンプが消費されず、
     * 切り替えもスクロールも効かない（#49）。レール/タブ/カラム追加など全ジャンプ導線を一括で救う。
     */
    fun jumpTo(columnId: String) { navDest = NavDest.HOME; jumpTarget = columnId }
    fun consumeJump() { jumpTarget = null }

    // (一時カラム id → 開いた元カラム id) の戻りスタック。back の戻り先に使う。
    private val originStack = mutableListOf<Pair<String, String?>>()

    /**
     * 一時カラムを追加（既にあれば既存へジャンプ）。スレッド/ルームを開くときに使う。
     * [originId] を渡すと、戻る操作でその元カラムへ復帰する。
     */
    fun openTransient(spec: ColumnSpec, originId: String? = null) {
        val existing = columns.firstOrNull { it.id == spec.id }
        if (existing == null) columns.add(spec.copy(pinned = false))
        originStack.removeAll { it.first == spec.id }
        originStack.add(spec.id to originId)
        jumpTo(spec.id)
    }

    /** 一時カラムを固定（永続セットへ昇格）。SSOT は SQLDelight の pinned_column。 */
    fun pin(columnId: String) { replace(columnId) { it.copy(pinned = true) }; persistPinned() }

    /**
     * [#122] リレー(kind:30078)から取り込んだ構成で固定カラムを置き換える。
     * 開いている一時カラムは維持し、保存コールバックは呼ばない（再発行ループ防止）。
     */
    fun applyPinnedColumns(specs: List<ColumnSpec>) {
        val transients = columns.filter { !it.pinned && specs.none { s -> s.id == it.id } }
        columns.clear()
        columns.addAll(specs.sortedBy { it.order } + transients)
    }

    /** 固定解除（一時カラムへ降格。開いたままだが閉じられるようになる）。 */
    fun unpin(columnId: String) { replace(columnId) { it.copy(pinned = false) }; persistPinned() }

    /** カラムを閉じる（一時カラムのみ。ピン留めは unpin してから）。 */
    fun close(columnId: String) {
        columns.removeAll { it.id == columnId && !it.pinned }
    }

    /** カラムを削除（⋯メニューの「削除」。ピン留めでも取り除き、永続化にも反映）。 */
    fun removeColumn(columnId: String) {
        val wasPinned = columns.firstOrNull { it.id == columnId }?.pinned == true
        columns.removeAll { it.id == columnId }
        if (wasPinned) persistPinned()
    }

    /** ドラッグ並べ替え（from→to）。 */
    fun move(from: Int, to: Int) {
        if (from in columns.indices && to in columns.indices) {
            columns.add(to, columns.removeAt(from))
            persistPinned()
        }
    }

    /** ⋯メニューの ◀▶ 並べ替え。[delta] = -1(左) / +1(右)。 */
    fun moveColumn(columnId: String, delta: Int) {
        val from = columns.indexOfFirst { it.id == columnId }
        if (from >= 0) move(from, from + delta)
    }

    /** フィルター再設定の対象カラム id（非null なら編集ダイアログを表示）。 */
    var editingColumnId by mutableStateOf<String?>(null)

    /**
     * カラムの内容（タイトル/フィルタ等）を差し替える（フィルター再設定）。
     * id/pinned/order は維持し、購読は spec.filter をキーにした側で貼り直される。
     */
    fun updateColumn(columnId: String, newSpec: ColumnSpec) {
        replace(columnId) { old -> newSpec.copy(id = old.id, pinned = old.pinned, order = old.order) }
        listStates.remove(columnId)  // 内容が変わるのでスクロール位置は先頭から
        if (columns.firstOrNull { it.id == columnId }?.pinned == true) persistPinned()
    }

    /** 戻る操作で閉じられる一時カラムがあるか（システムバック有効判定）。 */
    val hasTransient: Boolean get() = columns.any { !it.pinned }

    /**
     * システムバック（Android の戻る）。最後に開いた一時カラム（スレッド/ルーム/一覧）を閉じ、
     * 直前のカラムへジャンプする。閉じる対象が無ければ false（= アプリ終了に委ねる）。
     */
    fun back(): Boolean {
        // 開いた順に積んだ origin スタックから最後の一時カラムを閉じ、元カラムへ戻る。
        val top = originStack.removeLastOrNull()
        if (top != null) {
            val (transientId, originId) = top
            columns.removeAll { it.id == transientId && !it.pinned }
            val target = originId?.takeIf { id -> columns.any { it.id == id } }
                ?: columns.lastOrNull { it.pinned }?.id
            target?.let { jumpTo(it) }
            return true
        }
        // フォールバック: スタックに無い一時カラムを末尾から閉じる
        val idx = columns.indexOfLast { !it.pinned }
        if (idx < 0) return false
        columns.removeAt(idx)
        (columns.getOrNull(idx - 1) ?: columns.lastOrNull())?.let { jumpTo(it.id) }
        return true
    }

    private inline fun replace(id: String, transform: (ColumnSpec) -> ColumnSpec) {
        val i = columns.indexOfFirst { it.id == id }
        if (i >= 0) columns[i] = transform(columns[i])
    }
}

/** [#1021] 音楽アプリの「共有」で受け取ったもの。[text] は共有された文字の全体、[url] はその中の音楽サービスのリンク。 */
data class SharedMusic(val text: String, val url: String)
