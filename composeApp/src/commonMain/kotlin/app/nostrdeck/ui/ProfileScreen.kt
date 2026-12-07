package app.nostrdeck.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.nostrdeck.crypto.Nip19
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.request.crossfade
import app.nostrdeck.model.Nip05Display
import app.nostrdeck.model.ColumnKind
import app.nostrdeck.model.ColumnRenderer
import app.nostrdeck.model.ColumnSpec
import app.nostrdeck.model.FeedEntry
import app.nostrdeck.model.NIP51_SET_KINDS
import app.nostrdeck.model.Nip51Set
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.buildListColumn
import app.nostrdeck.model.NoteUi
import app.nostrdeck.model.Profile
import app.nostrdeck.model.ReqFilter
import app.nostrdeck.model.UserStatuses
import app.nostrdeck.state.DeckState
import app.nostrdeck.state.NavDest
import nostr_deck_client.composeapp.generated.resources.Res
import nostr_deck_client.composeapp.generated.resources.*
import nostr_deck_client.composeapp.generated.resources.tab_media
import nostr_deck_client.composeapp.generated.resources.tab_posts
import org.jetbrains.compose.resources.StringResource
import app.nostrdeck.i18n.getString
import app.nostrdeck.i18n.stringResource
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckDimens
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckRadius
import app.nostrdeck.theme.DeckType
import app.nostrdeck.theme.DeckWeight
import kotlinx.coroutines.launch
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.LinearProgressIndicator
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * プロフィールのタブ（投稿 / メディア / 記事 / リスト）。
 * [#383] 「投稿」と「投稿とリプライ」は中身がほぼ重複していた（前者は後者から返信を抜いただけ）ので
 * **返信込みの1つ**に統合した。[#384][#385] そこへ本人の長文記事と公開リストを足している。
 * ふぁぼ/ブックマークは「公開プロフ」ではなく私的リストなので、ここではなく
 * 独立の目的地（レール自分ゾーン / コンパクトの自分シート）で開く。
 */
// [#149] ラベルは文字列リソース（UI 層で解決）。internal は profileTabOf の単体テスト用。
internal enum class ProfileTab(val label: StringResource) {
    POSTS(Res.string.tab_posts),
    MEDIA(Res.string.tab_media),
    // [#384] 本人の長文記事(NIP-23 kind:30023)。0件でもタブは出す（購読前と0件を区別できないため）。
    ARTICLES(Res.string.tab_articles),
    // [#385] 本人が公開している NIP-51 セット（フォローセット/ブックマークセット）。
    LISTS(Res.string.tab_lists),
}

private val ALL_TABS = ProfileTab.entries.toList()

/**
 * [#383] 保存済みタブ名 → タブ。タブ構成が変わっても壊れないよう、
 * 知らない名前（統合で消えた REPLIES 等）は既定の「投稿」へ倒す。
 */
internal fun profileTabOf(name: String?): ProfileTab =
    ProfileTab.entries.firstOrNull { it.name == name } ?: ProfileTab.POSTS

/**
 * [M9-profile] ユーザー名タップで開く全幅プロフィール。
 *  - Expanded(展開): 左=プロフィール詳細（固定幅）/ 右=タブ付きの投稿リスト の2ペイン
 *  - Compact(畳み) : 上にヘッダ、その下にタブ、本文はタブ切替で1カラム
 *
 * 投稿は kind:1（+リポスト 6/16）を購読してクライアント側でタブ（メディア有無）に振り分ける。
 * 記事(30023)と NIP-51 セット(30000/30003)は、そのタブを開いている間だけ購読する。
 */
@Composable
fun ProfileScreen(state: DeckState, isCompact: Boolean, pubkey: String) {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()

    // kind:0 取得 + 本人の kind:0/1 を購読（画面を出ている間だけ）。
    // [#99] kind:10002（NIP-65）も併せて購読し、nprofile のリレーヒントに使う。
    val postsSubId = "profile_overlay_$pubkey"
    val postsFilter = remember(pubkey) { profilePostsFilter(pubkey) }
    androidx.compose.runtime.DisposableEffect(pubkey) {
        repo?.loadProfile(pubkey)
        subscribeProfile(repo, postsSubId, pubkey)
        onDispose {
            unsubscribeProfile(repo, postsSubId)
            repo?.resetAuthorRowLimit(postsFilter)   // [#1065] 遡って広げた行数を戻す
        }
    }

    val profile = repo?.let { remember(pubkey) { it.profileFlow(pubkey) } }?.collectAsState(null)?.value
    val following = repo?.let { remember(pubkey) { it.isFollowingFlow(pubkey) } }?.collectAsState(false)?.value ?: false
    val notes = repo?.let { remember(pubkey) { it.columnFeed(postsFilter) } }
        ?.collectAsState(emptyList())?.value ?: emptyList()
    // [#1065][#955] 画面に並べてよい下限（リレーごとに取れた幅の差でできる穴を出さない。フォロー中のカラムと同じ）。
    val floor = repo?.let { r ->
        remember(postsSubId) { r.timelineFloorFlow().map { it[postsSubId] }.distinctUntilChanged() }.collectAsState(null).value
    }
    // [#1065] 過去を遡っている間（下端の「過去を読み込み中…」）。フィードのカラムと同じく、頼んでから少しの間だけ出す。
    var olderRequestedAt by remember(pubkey) { mutableStateOf(0L) }
    var loadingOlder by remember(pubkey) { mutableStateOf(false) }
    LaunchedEffect(olderRequestedAt) { if (olderRequestedAt != 0L) { delay(4000); loadingOlder = false } }
    val onLoadOlder: (Long) -> Unit = { oldest ->
        if (repo != null && oldest != olderRequestedAt) {
            olderRequestedAt = oldest; loadingOlder = true
            repo.loadOlderColumn(postsSubId, postsFilter, oldest)
        }
    }

    val pinnedNotes = repo?.let { remember(pubkey) { it.pinnedNotesFor(pubkey) } }
        ?.collectAsState(emptyList())?.value ?: emptyList()

    // 自分のプロフィールかどうか（編集/設定ボタンの出し分けに使う）。
    val me = repo?.let { remember(it) { it.loggedInPubkey() } }?.collectAsState(null)?.value
    val isMe = me != null && me == pubkey
    val tabs = ALL_TABS

    // [#96/#98] 対象ユーザーのフォロー先（kind:3）。単発 REQ 済みの flow を購読し、
    // 件数表示・一覧・相互フォロー（フォローされています）判定に使う。
    val followingList = repo?.let { remember(pubkey) { it.followsOf(pubkey) } }
        ?.collectAsState(emptyList())?.value ?: emptyList()
    val followsMe = me != null && !isMe && me in followingList
    // [#97→#followers-oom] フォロワー（kind:3 逆引き）は重いので自動では集計しない。
    // 「フォロワーを確認」で一覧を開いた時に、インデクサのみ・ページングで取得する。
    var followers by remember(pubkey) { mutableStateOf<List<String>?>(null) }   // null=未集計/集計中
    var followersHasMore by remember(pubkey) { mutableStateOf(false) }
    var followersLoading by remember(pubkey) { mutableStateOf(false) }
    // [#95][#963] ミュート・ブロックの状態（NIP-51 kind:10000 の p。公開 = ブロック、非公開 = ミュート）。
    val blocked = repo?.let { remember(it) { it.blockedUsersFlow() } }
        ?.collectAsState(emptySet())?.value?.contains(pubkey) ?: false
    // どちらの集合も常に集める（短絡で外すと、解除した直後に空から集め直して 1 フレームちらつく）
    val mutedSet = repo?.let { remember(it) { it.mutedUsersFlow() } }?.collectAsState(emptySet())?.value ?: emptySet()
    val muted = !blocked && pubkey in mutedSet
    // [#96/#97] フォロー中/フォロワーの一覧表示。null なら通常のプロフィール表示。
    var userList by remember(pubkey) { mutableStateOf<UserListMode?>(null) }

    // [#383] タブ状態は**enum ではなく名前**で保存する。タブ構成を変えたときに
    // 保存済みの旧値（序数/削除された値）がそのまま復元されて落ちないよう、知らない名前は既定へ倒す。
    var tabName by rememberSaveable(pubkey) { mutableStateOf(ProfileTab.POSTS.name) }
    val tab = remember(tabName) { profileTabOf(tabName) }
    // [#1065] 下限より新しい投稿（タブで絞る前）。遡りのきっかけはこの最古で決める。
    // メディアタブで絞った後の最古にすると、遡ったページに画像が無ければ最古が変わらず、二度と頼まなくなる。
    val shown: List<NoteUi> = remember(notes, floor) {
        if (floor == null) notes else notes.filter { (it.repostAt ?: it.event.createdAt) >= floor }
    }
    val shownOldest = shown.lastOrNull()?.let { it.repostAt ?: it.event.createdAt }
    val visible: List<NoteUi> = remember(shown, tab) {
        when (tab) {
            // [#383] 投稿タブは返信込み（統合前の「投稿とリプライ」相当）。
            ProfileTab.POSTS -> shown
            ProfileTab.MEDIA -> shown.filter { it.images.isNotEmpty() }
            // ノート一覧ではないタブ（記事/リスト）は別ソースを使うのでここでは空。
            ProfileTab.ARTICLES, ProfileTab.LISTS -> emptyList()
        }
    }
    // 固定投稿は統合後の「投稿」タブの最上部に出す [#383]。重複を避けるため通常一覧からは除外。
    val pinnedIds = remember(pinnedNotes) { pinnedNotes.map { it.event.id }.toSet() }
    val pinnedForTab = if (tab == ProfileTab.POSTS) pinnedNotes else emptyList()
    val visibleNoPins = if (pinnedForTab.isEmpty()) visible else visible.filterNot { it.event.id in pinnedIds }
    // [#1065] メディアタブで、画像の行が増えないまま続けて遡った回数（画像が増えたら数え直す）。
    // 画像の無い人で最大 [app.nostrdeck.data.EventRepository.AUTHOR_ROWS_MAX] 行まで遡り続けないよう、続けて
    // [MEDIA_DRY_PAGES_MAX] 回で止める（さらに下へスクロールし直せば、最古が変わったときにまた頼む）。
    var mediaDryPages by remember(pubkey, tab) { mutableStateOf(0) }
    LaunchedEffect(pubkey, tab, visible.size) { mediaDryPages = 0 }
    val onLoadOlderForTab: (Long) -> Unit = { oldest ->
        if (tab != ProfileTab.MEDIA) onLoadOlder(oldest)
        else if (mediaDryPages < MEDIA_DRY_PAGES_MAX) { mediaDryPages++; onLoadOlder(oldest) }
    }

    // [#384/#385] 記事(kind:30023)と NIP-51 セット(30000/30003)は**開いているタブでだけ**購読する
    // （プロフィールを開くたびに REQ が増えないように）。タブを離れたら CLOSE。
    // 表示はどちらも DB キャッシュ経由なので、往復しても内容は消えない。
    // subId はタブごとに分ける（同じ id を使い回すと、前タブの CLOSE と次タブの REQ が
    // 同一 id で交錯し、アウトボックスの追加購読の取り消しも噛み合わない）。
    val (tabSubId, tabKinds) = when (tab) {
        ProfileTab.ARTICLES -> "profile_articles_$pubkey" to listOf(30023)
        ProfileTab.LISTS -> "profile_lists_$pubkey" to NIP51_SET_KINDS
        else -> null to emptyList()
    }
    androidx.compose.runtime.DisposableEffect(pubkey, tab) {
        val subId = tabSubId
        val kinds = tabKinds
        if (subId != null) {
            repo?.subscribeColumn(subId, ReqFilter(kinds = kinds, authors = listOf(pubkey)))
        }
        // 張っていないときに CLOSE を送らない（購読しないタブへの切り替えで無駄な往復を作らない）。
        onDispose { if (subId != null) repo?.unsubscribeColumn(subId) }
    }
    // [#1065] 開いているタブの最初の取得がまだ終わっていない（タブの下の細いバーと、0 件のときの「読み込み中」）。
    val fetching = repo?.let { r ->
        val id = tabSubId ?: postsSubId
        remember(id) { r.columnFetchingFlow(id) }.collectAsState(true).value
    } ?: false
    // 記事の DB Flow も記事タブを開いている間だけ collect する（listProfiles と同じ形）。
    val articles: List<NostrEvent> =
        if (tab == ProfileTab.ARTICLES && repo != null) {
            remember(pubkey) { repo.addressableEventsFlow(30023, pubkey) }.collectAsState(emptyList()).value
        } else {
            emptyList()
        }
    // [#389] セットも記事と同じ DB Flow（addressableEventsFlow + parseNip51Sets）。リストタブ表示中だけ collect。
    val listSets: List<Nip51Set> =
        if (tab == ProfileTab.LISTS && repo != null) {
            remember(pubkey) { repo.listSetsOf(pubkey) }.collectAsState(emptyList()).value
        } else {
            emptyList()
        }
    // 展開中のリスト（アコーディオン。1つだけ開く）。
    var openedList by remember(pubkey) { mutableStateOf<String?>(null) }
    // リストタブで展開中のセットのメンバー（表示分だけ）の名前/アバター。
    // 全プロフィール表ではなく、そのメンバーだけを引く（他の kind:0 受信で発火しない）。
    val openedMembers: List<String> = remember(listSets, openedList) {
        listSets.firstOrNull { it.address == openedList }?.members?.take(LIST_MEMBERS_SHOWN).orEmpty()
    }
    val listProfiles: Map<String, app.nostrdeck.db.Profile> =
        if (tab == ProfileTab.LISTS && repo != null) {
            remember(openedMembers) { repo.profilesByPubkeysFlow(openedMembers) }.collectAsState(emptyMap()).value
        } else {
            emptyMap()
        }

    // [#1032] 切り替えは Repository に頼む（処理中の表示・二重押しの無視は FollowButton と Repository が持つ）
    val onFollowToggle: () -> Unit = { repo?.setFollowing(pubkey, follow = !following) }
    val onAuthorClick: (String) -> Unit = { state.openProfile(it) }
    val onNoteClick: (NoteUi) -> Unit = { state.openThreadDetail(it.event.id) }
    val onReply: (NoteUi) -> Unit = { state.replyTo = it.event; state.showCompose = true }
    val onQuote: (NoteUi) -> Unit = { state.quoting = it.event; state.showCompose = true }
    val onBack: () -> Unit = { state.popDetail() }
    // [#hub] 自分のプロフィールの「編集」→ プロフィール編集（kind:0）へ。[#806] 戻るでこのプロフィールに戻る。
    val onEdit: () -> Unit = { state.openSettingsSection("account") }

    // [#96/#97] フォロー中/フォロワーの一覧はプロフィールを丸ごと差し替えて表示（戻るで復帰）。
    // Compact/Expanded 共通。フォロワーの集計はこのタブを開いた時に初めて走る。
    userList?.let { mode ->
        if (mode == UserListMode.FOLLOWERS) {
            androidx.compose.runtime.LaunchedEffect(pubkey) {
                if (followers == null && !followersLoading) {
                    followersLoading = true
                    val page = repo?.fetchFollowersPage(pubkey, reset = true)
                    followers = page?.followers.orEmpty()
                    followersHasMore = page?.hasMore == true
                    followersLoading = false
                }
            }
        }
        UserListScreen(
            mode = mode,
            pubkeys = if (mode == UserListMode.FOLLOWING) followingList else followers.orEmpty(),
            loading = mode == UserListMode.FOLLOWERS && followers == null,
            hasMore = mode == UserListMode.FOLLOWERS && followersHasMore,
            loadingMore = followersLoading && followers != null,
            onLoadMore = {
                if (!followersLoading) {
                    scope.launch {
                        followersLoading = true
                        repo?.fetchFollowersPage(pubkey, reset = false)?.let {
                            followers = it.followers
                            followersHasMore = it.hasMore
                        }
                        followersLoading = false
                    }
                }
            },
            onBack = { userList = null },
            onOpen = { state.openProfile(it) },
        )
        return
    }

    // ヘッダに渡す社会グラフ系の状態（フォロー中件数・相互バッジ・ミュート）。
    val social = ProfileSocial(
        followingCount = followingList.size,
        followsMe = followsMe,
        muted = muted,
        blocked = blocked,
        onShowFollowing = { userList = UserListMode.FOLLOWING },
        onShowFollowers = { userList = UserListMode.FOLLOWERS },
    )

    // [#254] 引っ張って更新: REQ を張り直してリレーから取り直す（キャッシュ止まり対策）。
    val onRefresh: () -> Unit = {
        // [#835] ステータス・プロフィール（kind:0/10002）も取り直す（Web の refresh と同じ）。
        unsubscribeProfile(repo, postsSubId)
        subscribeProfile(repo, postsSubId, pubkey)
        // [#1065] 前の遡りが時間切れなどで最古を変えられなかったときも、引っ張って更新したら頼み直せるように
        olderRequestedAt = 0L
    }
    // [#384] タブごとに中身の型が違う（ノート / 記事）ので、本文は LazyListScope の
    // ブロックとして組み立てて Compact/Expanded の両レイアウトへ渡す。
    val tabBody: LazyListScope.() -> Unit = when (tab) {
        ProfileTab.POSTS, ProfileTab.MEDIA -> ({
            notesItems(
                visibleNoPins, onNoteClick, onReply, onQuote, onAuthorClick, pinnedForTab,
                fetching = fetching, loadingOlder = loadingOlder, oldest = shownOldest, onLoadOlder = onLoadOlderForTab,
            )
        })
        ProfileTab.ARTICLES -> ({ articleItems(articles) { state.openThreadDetail(it.id) } })
        ProfileTab.LISTS -> ({
            listSetItems(
                sets = listSets,
                opened = openedList,
                profiles = listProfiles,
                onToggle = { addr -> openedList = if (openedList == addr) null else addr },
                onOpenProfile = onAuthorClick,
                onNoteClick = onNoteClick,
                onReply = onReply,
                onQuote = onQuote,
                onOpenAsColumn = { set ->
                    // 既存のカラム機構にそのまま載せる（authors 指定の一時カラム）。
                    state.clearDetail()
                    state.openTransient(buildListColumn(set.title, set.members))
                },
            )
        })
    }
    // [#401] 戻ってきたときのスクロール位置の再適用に使う、本文の item 数。
    val bodyItemCount = when (tab) {
        ProfileTab.POSTS, ProfileTab.MEDIA -> profileBodyItemCount(visibleNoPins.size, pinnedForTab.size)
        ProfileTab.ARTICLES -> articles.size
        ProfileTab.LISTS -> listSets.size
    }
    if (isCompact) {
        ProfileCompact(
            pubkey, profile, following, tab, tabs, isMe,
            onTab = { tabName = it.name }, onFollowToggle = onFollowToggle, onEdit = onEdit, onBack = onBack,
            social = social, onRefresh = onRefresh, bodyItemCount = bodyItemCount, fetching = fetching, body = tabBody,
        )
    } else {
        ProfileExpanded(
            pubkey, profile, following, tab, tabs, isMe,
            onTab = { tabName = it.name }, onFollowToggle = onFollowToggle, onEdit = onEdit, onBack = onBack,
            social = social, onRefresh = onRefresh, bodyItemCount = bodyItemCount, fetching = fetching, body = tabBody,
        )
    }
}

/** [#95-#98] ヘッダに表示する社会グラフ系のまとめ（引数の膨張を避ける）。 */
private data class ProfileSocial(
    val followingCount: Int,
    val followsMe: Boolean,           // 相手が自分をフォローしているか [#98]
    val muted: Boolean,               // 自分が相手をミュート中か（非公開）[#95]
    val blocked: Boolean,             // 自分が相手をブロック中か（公開の p）[#963]
    val onShowFollowing: () -> Unit,
    val onShowFollowers: () -> Unit,  // 「フォロワーを確認」→ 一覧タブで初めて集計する
)

/* ---------- Compact: ヘッダ + タブ（スティッキー） + リスト ---------- */

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProfileCompact(
    pubkey: String,
    profile: Profile?,
    following: Boolean,
    tab: ProfileTab,
    tabs: List<ProfileTab>,
    isMe: Boolean,
    onTab: (ProfileTab) -> Unit,
    onFollowToggle: () -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    social: ProfileSocial? = null,
    listState: LazyListState = rememberLazyListState(),
    onRefresh: (() -> Unit)? = null,   // [#254] 引っ張って更新
    bodyItemCount: Int,                // [#401] スクロール位置の再適用判定に使う本文の件数
    fetching: Boolean = false,         // [#1065] 最初の取得中（タブの下に細いバー）
    // [#384] 選択中タブの中身（投稿 / 記事 …）。タブごとに要素の型が違うので呼び出し側で組む。
    body: LazyListScope.() -> Unit,
) {
    // [#401] ヘッダ + スティッキータブのぶんを足した実 item 数で判定する（本文が空なら再適用しない）。
    RestoreScrollOnFirstData(listState, if (bodyItemCount == 0) 0 else bodyItemCount + PROFILE_COMPACT_HEADER_ITEMS)
    Column(Modifier.fillMaxSize().background(DeckColors.Surface)) {
        ProfileTopBar(profile?.name?.takeIf { it.isNotBlank() } ?: pubkey.take(10), onBack)
        HorizontalDivider(color = DeckColors.Border)
        RefreshableBox(onRefresh) {
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            item {
                ProfileHeaderCard(pubkey, profile, following, isMe, onFollowToggle, onEdit, social)
                HorizontalDivider(color = DeckColors.Border)
            }
            stickyHeader {
                ProfileTabs(tab, tabs, onTab)
                FetchingDivider(fetching)
            }
            body()
        }
        }
    }
}

/* ---------- Expanded: 左=詳細(固定幅) / 右=タブ+リスト ---------- */

@Composable
private fun ProfileExpanded(
    pubkey: String,
    profile: Profile?,
    following: Boolean,
    tab: ProfileTab,
    tabs: List<ProfileTab>,
    isMe: Boolean,
    onTab: (ProfileTab) -> Unit,
    onFollowToggle: () -> Unit,
    onEdit: () -> Unit,
    onBack: () -> Unit,
    social: ProfileSocial? = null,
    listState: LazyListState = rememberLazyListState(),
    onRefresh: (() -> Unit)? = null,   // [#254] 引っ張って更新
    bodyItemCount: Int,                // [#401] スクロール位置の再適用判定に使う本文の件数
    fetching: Boolean = false,         // [#1065] 最初の取得中（タブの下に細いバー）
    body: LazyListScope.() -> Unit,    // [#384] 選択中タブの中身
) {
    // [#401] 右ペインのリストは本文だけ（ヘッダ item は無い）。
    RestoreScrollOnFirstData(listState, bodyItemCount)
    Row(Modifier.fillMaxSize().background(DeckColors.Surface)) {
        // 左ペイン: プロフィール詳細（縦スクロール）
        Column(
            Modifier.width(340.dp).fillMaxHeight().verticalScroll(rememberScrollState()),
        ) {
            ProfileTopBar(stringResource(Res.string.profile_section), onBack)
            HorizontalDivider(color = DeckColors.Border)
            ProfileHeaderCard(pubkey, profile, following, isMe, onFollowToggle, onEdit, social)
        }
        Box(Modifier.width(1.dp).fillMaxHeight().background(DeckColors.Bg))
        // 右ペイン: タブ + 投稿リスト
        Column(Modifier.weight(1f).fillMaxHeight()) {
            ProfileTabs(tab, tabs, onTab)
            FetchingDivider(fetching)
            RefreshableBox(onRefresh) {
                LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                    body()
                }
            }
        }
    }
}

/* ---------- 共通パーツ ---------- */

/** [#401] Compact レイアウトが本文の前に置く item 数（プロフィールヘッダ + スティッキータブ）。 */
private const val PROFILE_COMPACT_HEADER_ITEMS = 2

/**
 * [#401] 投稿/メディアタブの本文 item 数（固定投稿 + 時系列）。0件のときに出る「投稿がありません」・
 * 「読み込み中」の行と、下端の遡りの行は**数えない**（データ未着とみなして、スクロール位置の再適用を待たせるため）。
 * [#1073] 固定投稿の見出し行はやめた（各投稿の上に「📌 固定された投稿」を出す）。
 */
internal fun profileBodyItemCount(visibleCount: Int, pinnedCount: Int): Int = visibleCount + pinnedCount

/** [#1065] メディアタブで、画像の行が増えないまま続けて遡る回数の上限。 */
internal const val MEDIA_DRY_PAGES_MAX = 5

/** [#1065] プロフィールの投稿タブで購読・表示するもの（本人の投稿 + リポスト）。遡りの行数の上限もこの条件ごとに持つ。 */
internal fun profilePostsFilter(pubkey: String) = ReqFilter(kinds = listOf(1, 6, 16), authors = listOf(pubkey))

/**
 * プロフィールを開いている間の購読（投稿・プロフィールの kind:0/10002・ステータス）。
 * [#1065] kind:0/10002 は投稿と購読を分ける。同じ購読に入れると、何年も前の kind:0 がそのリレーの
 * 「いちばん古い投稿」に数えられ、取れた範囲（[#955] の下限）が実際より深く見えて穴が出る。
 * [#99] kind:10002 は nprofile のリレーヒントに使う。
 */
private fun subscribeProfile(repo: app.nostrdeck.data.EventRepository?, subId: String, pubkey: String) {
    repo ?: return
    repo.subscribeColumn(subId, profilePostsFilter(pubkey))   // [#134] リポスト(kind:6/16)も投稿タブに混ぜる
    repo.subscribeColumn("$subId~meta", ReqFilter(kinds = listOf(0, 10002), authors = listOf(pubkey)))
    // [#835] 本人のステータス（NIP-38。ヘッダの自己紹介の下）。購読 id はプロフィールの購読と分ける。
    repo.subscribeProfileStatuses("$subId~status", pubkey)
}

private fun unsubscribeProfile(repo: app.nostrdeck.data.EventRepository?, subId: String) {
    repo ?: return
    repo.unsubscribeColumn(subId)
    repo.unsubscribeColumn("$subId~meta")
    repo.unsubscribeColumn("$subId~status")
}

/**
 * [#1065] タブの下の区切り線。最初の取得中は細いバーにする（フィードのカラムのヘッダ下と同じ形）。
 * 色はフィードのカラム（Accent）より薄くする。すぐ上に選択中のタブの下線（Accent）があり、同じ色だと
 * 下線が 2 本あるように見えるため。
 */
@Composable
private fun FetchingDivider(fetching: Boolean) {
    if (fetching) {
        LinearProgressIndicator(
            Modifier.fillMaxWidth().height(2.dp),
            color = DeckColors.Text3, trackColor = DeckColors.Surface2,
        )
    } else {
        HorizontalDivider(color = DeckColors.Border)
    }
}

private fun LazyListScope.notesItems(
    visible: List<NoteUi>,
    onNoteClick: (NoteUi) -> Unit,
    onReply: (NoteUi) -> Unit,
    onQuote: (NoteUi) -> Unit,
    onAuthorClick: (String) -> Unit,
    pinnedNotes: List<NoteUi> = emptyList(),
    fetching: Boolean = false,
    loadingOlder: Boolean = false,
    // [#1065] 遡りのきっかけ（タブで絞る前の、下限より新しい投稿の最古）。null なら遡りの行を出さない。
    oldest: Long? = null,
    onLoadOlder: ((oldest: Long) -> Unit)? = null,
) {
    // 固定投稿（NIP-51 kind:10001）を最上部に。[#1073] 投稿ごとに「📌 固定された投稿」の 1 行を付ける。
    if (pinnedNotes.isNotEmpty()) {
        items(pinnedNotes, key = { "pin_" + it.event.id }) { note ->
            NoteItem(
                note, onClick = { onNoteClick(note) },
                onReply = { onReply(note) }, onQuote = { onQuote(note) }, onAuthorClick = onAuthorClick,
                showPinnedLabel = true,
            )
            HorizontalDivider(color = DeckColors.Border)
        }
    }
    if (visible.isEmpty() && pinnedNotes.isEmpty()) {
        // [#1065] 取得中は「読み込み中」。取り終えて 0 件のときだけ「投稿がありません」。
        item(key = "posts_state") { ColumnStateView(fetching, stringResource(Res.string.profile_no_posts)) }
    } else {
        // [#134] セルフリポストで元投稿と id が衝突しないよう、リポストは rp_<リポストid> をキーに。
        items(visible, key = { noteRowKey(it) }) { note ->
            NoteItem(
                note, onClick = { onNoteClick(note) },
                onReply = { onReply(note) }, onQuote = { onQuote(note) }, onAuthorClick = onAuthorClick,
            )
        }
    }
    // [#1065] 下端の行。並べられる直前（末尾近くまでスクロールした）に過去を頼む。最古の投稿が変わらない限り頼み直さない。
    // メディアタブで画像が 0 件でも、投稿があれば出す（画像のある古い投稿まで遡れるように）。
    if (oldest != null && onLoadOlder != null) {
        item(key = "load_older") {
            LaunchedEffect(oldest) { onLoadOlder(oldest) }
            if (loadingOlder) LoadMoreFooter() else Spacer(Modifier.height(DeckSpace.Xl))
        }
    }
}

/**
 * [#384] 記事タブ（NIP-23 kind:30023）の行。本文中の naddr 展開と同じ記事カードを流用し、
 * タップで記事リーダー（ThreadDetail が kind:30023 を見て切り替える）へ。
 */
private fun LazyListScope.articleItems(articles: List<NostrEvent>, onClick: (NostrEvent) -> Unit) {
    if (articles.isEmpty()) {
        item(key = "articles_empty") {
            Box(Modifier.fillMaxWidth().padding(DeckSpace.Xl), contentAlignment = Alignment.Center) {
                Text(stringResource(Res.string.profile_no_articles), color = DeckColors.Text3, fontSize = DeckType.Caption)
            }
        }
        return
    }
    items(articles, key = { it.id }) { ev ->
        Box(Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm)) {
            ArticleCardBody(
                ev,
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(DeckRadius.Md))
                    .clickable { onClick(ev) }
                    .background(DeckColors.Surface2, RoundedCornerShape(DeckRadius.Md)),
            )
        }
    }
}

/**
 * [#385] リストタブ（NIP-51 セット）の行。名前 + 件数を並べ、タップで中身を展開する。
 *  - フォローセット(30000) … メンバーのプロフィール一覧 + 「カラムで開く」
 *  - ブックマークセット(30003) … ブックマークされたイベント
 * 他人の非公開項目（暗号化 content）は復号できないので、その旨だけ添えて公開タグのみ出す。
 */
private fun LazyListScope.listSetItems(
    sets: List<Nip51Set>,
    opened: String?,
    profiles: Map<String, app.nostrdeck.db.Profile>,
    onToggle: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
    onNoteClick: (NoteUi) -> Unit,
    onReply: (NoteUi) -> Unit,
    onQuote: (NoteUi) -> Unit,
    onOpenAsColumn: (Nip51Set) -> Unit,
) {
    if (sets.isEmpty()) {
        item(key = "lists_empty") {
            Box(Modifier.fillMaxWidth().padding(DeckSpace.Xl), contentAlignment = Alignment.Center) {
                Text(stringResource(Res.string.profile_no_lists), color = DeckColors.Text3, fontSize = DeckType.Caption)
            }
        }
        return
    }
    sets.forEach { set ->
        item(key = "set_${set.address}") {
            ListSetRow(set, expanded = opened == set.address, onClick = { onToggle(set.address) })
            HorizontalDivider(color = DeckColors.Border)
        }
        if (opened != set.address) return@forEach
        // --- 展開: フォローセットは「カラムで開く」+ メンバー一覧 ---
        if (set.members.isNotEmpty()) {
            item(key = "set_col_${set.address}") {
                Box(Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Lg, vertical = DeckSpace.Sm)) {
                    DeckGhostButton(stringResource(Res.string.list_open_as_column), onClick = { onOpenAsColumn(set) })
                }
            }
            items(set.members.take(LIST_MEMBERS_SHOWN), key = { "m_${set.address}_$it" }) { pk ->
                UserListRow(pk, profiles[pk], onClick = { onOpenProfile(pk) })
                HorizontalDivider(color = DeckColors.Border)
            }
        }
        // --- 展開: ブックマークセットは対象イベント ---
        if (set.eventIds.isNotEmpty()) {
            item(key = "set_notes_${set.address}") {
                ListSetNotes(set.eventIds.take(LIST_NOTES_SHOWN), onNoteClick, onReply, onQuote, onOpenProfile)
            }
        }
        if (set.hasPrivate) {
            item(key = "set_private_${set.address}") {
                Text(
                    stringResource(Res.string.list_private_note),
                    color = DeckColors.Text3, fontSize = DeckType.Label,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = DeckSpace.Lg, vertical = DeckSpace.Sm),
                )
                HorizontalDivider(color = DeckColors.Border)
            }
        }
    }
}

/** 展開時に一度に描くメンバー/ノートの上限（巨大なセットで固まらないように）。 */
private const val LIST_MEMBERS_SHOWN = 200
private const val LIST_NOTES_SHOWN = 30

@Composable
private fun ListSetRow(set: Nip51Set, expanded: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = DeckSpace.Lg, vertical = DeckSpace.Md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                set.title, color = DeckColors.Text, fontSize = DeckType.Sub, fontWeight = DeckWeight.Name,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                stringResource(Res.string.list_count_fmt, set.count.toString()),
                color = DeckColors.Text3, fontSize = DeckType.Label,
            )
        }
        Text(if (expanded) "\u25BE" else "\u25B8", color = DeckColors.Text3, fontSize = DeckType.Caption)
    }
}

/** ブックマークセットの中身（イベント id を DB から解決して投稿として並べる）。 */
@Composable
private fun ListSetNotes(
    ids: List<String>,
    onNoteClick: (NoteUi) -> Unit,
    onReply: (NoteUi) -> Unit,
    onQuote: (NoteUi) -> Unit,
    onAuthorClick: (String) -> Unit,
) {
    val repo = LocalRepository.current
    // 未取得のものはリレーへ要求（届いたら DB Flow 経由で行が埋まる）。
    androidx.compose.runtime.LaunchedEffect(ids) { ids.forEach { repo?.requestEvent(it) } }
    val notes = repo?.let { remember(ids) { it.notesByIdsFlow(ids) } }
        ?.collectAsState(emptyList())?.value ?: emptyList()
    if (notes.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(DeckSpace.Lg), contentAlignment = Alignment.Center) {
            Text(stringResource(Res.string.md_resolving), color = DeckColors.Text3, fontSize = DeckType.Caption)
        }
        return
    }
    Column(Modifier.fillMaxWidth()) {
        notes.forEach { note ->
            NoteItem(
                note, onClick = { onNoteClick(note) },
                onReply = { onReply(note) }, onQuote = { onQuote(note) }, onAuthorClick = onAuthorClick,
            )
            HorizontalDivider(color = DeckColors.Border)
        }
    }
}

@Composable
private fun ProfileTopBar(title: String, onBack: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(DeckColors.Surface).padding(horizontal = DeckSpace.Xs, vertical = DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HeaderBackButton(onClick = onBack)
        Spacer(Modifier.width(DeckSpace.Xs))
        Text(title, color = DeckColors.Text, fontSize = DeckType.Title, fontWeight = DeckWeight.Name, maxLines = 1)
    }
}

@Composable
private fun ProfileHeaderCard(
    pubkey: String,
    profile: Profile?,
    following: Boolean,
    isMe: Boolean,
    onFollowToggle: () -> Unit,
    onEdit: () -> Unit,
    social: ProfileSocial? = null,
) {
    val repo = LocalRepository.current
    val scope = rememberCoroutineScope()
    val toast = rememberToaster()
    val clipboard = rememberClipboardCopy()
    // [#162] 非コルーチンの onClick で使うトースト文言はコンポジション中に解決しておく。
    val nprofileCopiedMsg = stringResource(Res.string.nprofile_copied)
    val linkCopiedMsg = stringResource(Res.string.link_copied)
    val npubCopiedMsg = stringResource(Res.string.npub_copied)
    val npub = remember(pubkey) { runCatching { Nip19.hexToNpub(pubkey) }.getOrNull() }
    // [#95] …メニューとミュート/通報の確認ダイアログ。
    var moreMenu by remember { mutableStateOf(false) }
    var confirmMute by remember { mutableStateOf(false) }
    var confirmBlock by remember { mutableStateOf(false) }   // [#963] ブロック / ブロック解除の確認
    var showReport by remember { mutableStateOf(false) }
    var editNickname by remember { mutableStateOf(false) }   // [#1040]
    var savingNickname by remember { mutableStateOf(false) }
    // [#1024] 「Yo を送る」はログインしているときだけ。送っている間は押せなくする（結果は App がトーストで知らせる）。
    val loggedIn = repo?.let { r -> remember(r) { r.loggedInPubkey() }.collectAsState(null).value } != null
    val yoSending = repo?.let { r -> remember(r) { r.yoSendingFlow() }.collectAsState().value }.orEmpty()
    var showZap by remember { mutableStateOf(false) }
    val muted = social?.muted == true
    val blocked = social?.blocked == true
    // [#413] タップで拡大表示する画像（null=閉）。アイコン/バナーのどちらも原寸 URL を渡す。
    var zoomUrl by remember { mutableStateOf<String?>(null) }
    val picture = profile?.pictureUrl?.takeIf { it.isNotBlank() }
    val banner = profile?.banner?.takeIf { it.isNotBlank() }
    val viewImageLabel = stringResource(Res.string.img_view)
    Column(Modifier.fillMaxWidth().background(DeckColors.Surface)) {
        // --- バナー（kind:0 banner）の上にアバターを重ねる ---
        Box(Modifier.fillMaxWidth()) {
            Column {
                ProfileBanner(profile?.banner, onClick = banner?.let { url -> { zoomUrl = url } })
                Spacer(Modifier.height(DeckSpace.Xl))  // アバター下半分 + フォローボタンの帯
            }
            // アバター: バナー下端に重ねる（リング付き）。
            // clickable は clip の後に置く（リップルが円に収まる）。未設定（イニシャル表示）は押せない。
            // 押せないときもタップは**ここで受け止める**。リングの上 7 割ほどがバナーに重なっており、
            // 何も付けないとタップが下のバナーへ抜けてバナーが拡大表示されてしまう。
            Box(
                Modifier.align(Alignment.BottomStart).padding(start = DeckSpace.Lg)
                    .clip(CircleShape)
                    .then(
                        if (picture != null) {
                            Modifier.clickable(onClickLabel = viewImageLabel) { zoomUrl = picture }
                        } else {
                            Modifier.pointerInput(Unit) { detectTapGestures { } }
                        },
                    )
                    .background(DeckColors.Surface).padding(DeckSpace.Xs),
            ) {
                Avatar(profile?.name ?: pubkey, profile?.pictureUrl, size = 72.dp, pubkey = pubkey)
            }
            // 右下ボタン: 自分は「編集」（プロフ札の上＝プロフ編集）、他人は「… + フォロー」。
            // 設定はトップバー右上の⚙️へ分離（編集との誤読を避ける）。
            Row(
                Modifier.align(Alignment.BottomEnd).padding(end = DeckSpace.Lg, bottom = DeckSpace.Xs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                // [#zap] プロフィール Zap: lud16 がある他人にだけ表示（e タグ無しのユーザー宛 Zap）。
                if (!isMe && !profile?.lud16.isNullOrBlank()) {
                    CircleIconButton(Icons.Outlined.Bolt, "Zap", tint = DeckColors.Zap) { showZap = true }
                    Spacer(Modifier.width(DeckSpace.Xs))
                }
                // [#95/#99] …メニュー: 共有用コピー（自分にも有用）＋ 他人にはミュート/通報。
                Box {
                    CircleIconButton(Icons.Outlined.MoreHoriz, stringResource(Res.string.menu)) { moreMenu = true }
                    DeckDropdownMenu(expanded = moreMenu, onDismissRequest = { moreMenu = false }) {
                        // nprofile は対象の NIP-65 リレー（受信済みキャッシュ・最大3件）をヒントに含める。
                        val nprofile = {
                            runCatching {
                                Nip19.hexToNprofile(pubkey, repo?.nip65RelaysOf(pubkey).orEmpty())
                            }.getOrNull()
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.copy_nprofile)) },
                            onClick = {
                                moreMenu = false
                                nprofile()?.let { clipboard(it); toast(nprofileCopiedMsg) }
                            },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.note_copy_link)) },
                            onClick = {
                                moreMenu = false
                                val bech = nprofile() ?: runCatching { Nip19.hexToNpub(pubkey) }.getOrNull()
                                bech?.let {
                                    clipboard("https://njump.me/$it")
                                    toast(linkCopiedMsg)
                                }
                            },
                        )
                        // [#1040] ニックネーム（自分だけに見える呼び名）。自分には付けない。
                        if (!isMe && loggedIn) {
                            DropdownMenuItem(
                                text = { Text(stringResource(if (profile?.realName != null) Res.string.nick_change else Res.string.nick_set)) },
                                onClick = { moreMenu = false; editNickname = true },
                            )
                        }
                        // [#1024] Yo を送る（nostr-yo。相手のプロフィールへの `:yo:` のリアクション）。自分と、ブロック中の人には出さない。
                        if (!isMe && loggedIn && !blocked) {
                            DropdownMenuItem(
                                text = { Text(stringResource(Res.string.yo_send)) },
                                enabled = pubkey !in yoSending,
                                onClick = { moreMenu = false; repo?.sendYo(pubkey) },
                            )
                        }
                        if (!isMe) {
                            // [#963] ミュート（非公開）とブロック（公開）の両方。ブロック中なら解除だけ
                            if (blocked) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.note_unblock_user)) },
                                    onClick = { moreMenu = false; confirmBlock = true },
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text(if (muted) stringResource(Res.string.note_unmute_user) else stringResource(Res.string.note_mute_user)) },
                                    onClick = { moreMenu = false; confirmMute = true },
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
                    }
                }
                Spacer(Modifier.width(DeckSpace.Xs))
                if (isMe) DeckGhostButton(stringResource(Res.string.edit), onClick = onEdit) else FollowButton(pubkey, following, onFollowToggle)
            }
        }
        zoomUrl?.let { url -> Lightbox(listOf(url), 0) { zoomUrl = null } }
        // --- テキスト情報 ---
        Column(Modifier.fillMaxWidth().padding(start = DeckSpace.Lg, end = DeckSpace.Lg, top = DeckSpace.Sm, bottom = DeckSpace.Md)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    profile?.name?.takeIf { it.isNotBlank() } ?: pubkey.take(10),
                    color = DeckColors.Text, fontSize = DeckType.Emoji, fontWeight = DeckWeight.Name,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                // [#98] 相互フォロー: 相手の kind:3 に自分が含まれていればバッジ。
                if (social?.followsMe == true) {
                    Spacer(Modifier.width(DeckSpace.Sm))
                    ProfileBadge(stringResource(Res.string.follows_you))
                }
                // [#95][#963] ブロック中 / ミュート中の控えめなバッジ。
                if (blocked || muted) {
                    Spacer(Modifier.width(DeckSpace.Sm))
                    ProfileBadge(stringResource(if (blocked) Res.string.blocked_badge else Res.string.muted_badge))
                }
            }
            // [#1040] ニックネームを付けている相手は、元の名前を薄く添える。
            profile?.realName?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(DeckSpace.Xs))
                Text(it, color = DeckColors.Text3, fontSize = DeckType.Sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            profile?.handle?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(DeckSpace.Xs))
                Nip05Handle(pubkey, it, fontSize = DeckType.Sub)
            }
            // [#99] npub は表示専用にし、横の明示的なコピーボタンで即コピーする
            // （テキストタップでメニューが出るのは発見性・誤タップの点で不親切）。
            // nprofile / njump リンクのコピーは…メニュー側に置く。
            npub?.let { bech ->
                Spacer(Modifier.height(DeckSpace.Xs))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        bech.take(20) + "…" + bech.takeLast(6),
                        color = DeckColors.Text3, fontSize = DeckType.Label,
                    )
                    Spacer(Modifier.width(DeckSpace.Xs))
                    CircleIconButton(Icons.Outlined.ContentCopy, stringResource(Res.string.npub_copy), tint = DeckColors.Text3) {
                        clipboard(bech); toast(npubCopiedMsg)
                    }
                }
            }
            // [#96/#97] フォロー中の件数（タップで一覧へ）と「フォロワーを確認」ボタン。
            // [#followers-oom] フォロワー数の常時表示は kind:3 逆引き集計が重すぎるため廃止。
            // ボタンから一覧を開いた時に初めて集計する。
            social?.let { s ->
                Spacer(Modifier.height(DeckSpace.Sm))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.clip(RoundedCornerShape(DeckRadius.Sm)).clickable(onClick = s.onShowFollowing),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        Text("${s.followingCount}", color = DeckColors.Text, fontSize = DeckType.Sub, fontWeight = DeckWeight.Strong)
                        Spacer(Modifier.width(DeckSpace.Xs))
                        HintText(stringResource(Res.string.tpl_following))
                    }
                    Spacer(Modifier.width(DeckSpace.Lg))
                    Text(
                        stringResource(Res.string.followers_check),
                        color = DeckColors.Text3, fontSize = DeckType.Label,
                        modifier = Modifier
                            .clip(RoundedCornerShape(DeckRadius.Sm))
                            .border(1.dp, DeckColors.Border, RoundedCornerShape(DeckRadius.Sm))
                            .clickable(onClick = s.onShowFollowers)
                            .padding(horizontal = DeckSpace.Sm, vertical = DeckSpace.Xs),
                    )
                }
            }
            profile?.about?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(DeckSpace.Md))
                // bio もリッチテキスト（URL/メンション/ハッシュタグをリンク化）。
                Text(noteAnnotated(it), color = DeckColors.Text, fontSize = DeckType.Sub, lineHeight = 19.sp)
            }
            // [#835] 本人のステータス（NIP-38）。無ければ何も出さない（余白も出さない）。
            ProfileStatuses(pubkey, Modifier.padding(top = DeckSpace.Md))
            profile?.lud16?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(DeckSpace.Sm))
                Text("⚡ $it", color = DeckColors.Zap, fontSize = DeckType.Caption, maxLines = 1)
            }
            profile?.website?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(DeckSpace.Xs))
                Text(noteAnnotated(it), color = DeckColors.Accent, fontSize = DeckType.Caption, maxLines = 1)
            }
            // [#386] 使用リレー（NIP-65 kind:10002）。件数が少ないのでタブではなく
            // プロフィール詳細の折りたたみに置く（Compact/Expanded 共通のこのカード内）。
            ProfileRelaysSection(pubkey)
        }
    }

    // [#95] ミュート/解除の確認。ミュートは非公開（NIP-51 private p）で保存する（通報なし）。
    if (confirmMute) {
        DeckConfirmDialog(
            title = if (muted) stringResource(Res.string.unmute_confirm_title) else stringResource(Res.string.mute_confirm_title),
            text = if (muted) stringResource(Res.string.unmute_confirm_text)
            else stringResource(Res.string.mute_confirm_text2),
            confirmLabel = if (muted) stringResource(Res.string.lift_confirm) else stringResource(Res.string.mute_confirm_action),
            destructive = !muted,
            onConfirm = {
                confirmMute = false
                scope.launch {
                    val ok = if (muted) repo?.unmuteUser(pubkey) == true else repo?.muteUserPrivate(pubkey) == true
                    toast(
                        if (!ok) getString(Res.string.mute_change_failed)
                        else if (muted) getString(Res.string.note_unmuted_toast) else getString(Res.string.muted_toast)
                    )
                }
            },
            onDismiss = { confirmMute = false },
        )
    }

    // [#951][#963] ブロック/解除の確認。ブロック = 公開の p（[#961] 通報は送らない）。結果のトーストは App が出す（[EventRepository.blockResultFlow]）。
    if (confirmBlock) {
        DeckConfirmDialog(
            title = if (blocked) stringResource(Res.string.unblock_confirm_title) else stringResource(Res.string.block_confirm_title),
            text = if (blocked) stringResource(Res.string.unblock_confirm_text) else stringResource(Res.string.block_confirm_text),
            confirmLabel = if (blocked) stringResource(Res.string.note_unblock_user) else stringResource(Res.string.block_confirm),
            destructive = !blocked,
            onConfirm = {
                confirmBlock = false
                if (!blocked) repo?.blockUser(pubkey)
                else scope.launch {
                    toast(
                        if (repo?.unmuteUser(pubkey) == true) getString(Res.string.note_unblocked_toast)
                        else getString(Res.string.mute_change_failed)
                    )
                }
            },
            onDismiss = { confirmBlock = false },
        )
    }

    // [#95] ユーザー通報（NIP-56 kind:1984、p タグのみ）。投稿の通報 UI を再利用する。
    // [#zap] プロフィール Zap（e タグ無し）。lud16 がある場合のみ⚡ボタンから開く。
    if (showZap) {
        ProfileZapSheet(
            pubkey = pubkey,
            name = profile?.name?.takeIf { it.isNotBlank() } ?: pubkey.take(10),
            lud16 = profile?.lud16.orEmpty(),
            onDismiss = { showZap = false },
        )
    }
    // [#1040] ニックネームの入力。保存できたら閉じる（できなければ開いたまま理由を出す）。
    if (editNickname) {
        NicknameDialog(
            name = profile?.realName ?: profile?.name?.takeIf { it.isNotBlank() } ?: pubkey.take(10),
            current = profile?.realName?.let { profile.name },
            saving = savingNickname,
            onSave = { nickname ->
                savingNickname = true
                scope.launch {
                    val result = repo?.setNickname(pubkey, nickname)
                    savingNickname = false
                    when (result) {
                        app.nostrdeck.data.EventRepository.NicknameResult.SAVED -> {
                            editNickname = false
                            toast(getString(if (nickname == null) Res.string.nick_removed else Res.string.nick_saved))
                        }
                        app.nostrdeck.data.EventRepository.NicknameResult.UNSUPPORTED -> toast(getString(Res.string.nick_unsupported))
                        else -> toast(getString(Res.string.nick_failed))
                    }
                }
            },
            onDismiss = { editNickname = false },
        )
    }
    if (showReport) {
        ReportDialog(
            title = stringResource(Res.string.report_user_title),
            onPick = { type ->
                showReport = false
                // [#1117] 署名できなかったら「通報しました」を出さず、失敗を知らせる（投げっぱなしだと落ちる）。
                scope.launch {
                    toast(getString(if (signedOrFalse { repo?.reportUser(pubkey, type) }) Res.string.reported_toast else Res.string.signed_action_failed))
                }
            },
            onDismiss = { showReport = false },
        )
    }
}

/**
 * [#835] 本人のステータス（NIP-38 kind:30315。Web #821 の ProfileStatuses と同じ）。有効なもの（[UserStatuses.isVisible]）を
 * general → music の順に各 1 件、種類の印・本文・リンク行・残り時間だけ出す（[StatusBody]。アバター・名前・リンクカードは出さない）。
 * 無ければ何も出さない（余白も出さない）。期限が過ぎたら時計（10 秒ごと）でその場で消える。
 * 本人のプロフィールなのでミュートは当てない。購読は呼び出し側（[EventRepository.subscribeProfileStatuses]）。
 */
@Composable
internal fun ProfileStatuses(pubkey: String, modifier: Modifier = Modifier) {
    val repo = LocalRepository.current ?: return
    val all by remember(repo, pubkey) { repo.statusesOfFlow(pubkey) }.collectAsState(emptyList())
    val now by rememberStatusClock()
    val visible = remember(all, now) { profileStatusesOf(all, now) }
    if (visible.isEmpty()) return
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(DeckSpace.Sm)) {
        visible.forEach { e -> key(e.id) { StatusBody(e, now, linkCard = false) } }
    }
}

/**
 * [#835] プロフィールのヘッダに出す本人のステータス。種類ごとに最新版（置き換え可能の規則 [UserStatuses.replaces]）を選び、
 * 表示条件を満たすものだけを general → music の順で返す（最新版が空 = クリアなら、古い版が手元にあっても出さない）。
 */
internal fun profileStatusesOf(events: List<NostrEvent>, now: Long): List<NostrEvent> =
    UserStatuses.Type.entries.mapNotNull { type ->
        val latest = events.filter { UserStatuses.typeOf(it) == type }
            .fold(null as NostrEvent?) { cur, e -> if (UserStatuses.replaces(cur, e)) e else cur }
        latest?.takeIf { UserStatuses.isVisible(it, type, now) }
    }

/**
 * [#386] そのユーザーが使っているリレー（NIP-65 kind:10002 の `r` タグ）の折りたたみ。
 * read/write マーカーも併記し、各行から自分の接続先へ追加できる。
 * kind:10002 を受信していないユーザーでは何も出さない（「未設定」も出さない）。
 */
@Composable
private fun ProfileRelaysSection(pubkey: String) {
    val repo = LocalRepository.current ?: return
    val relays = remember(pubkey) { repo.nip65PrefsOf(pubkey) }.collectAsState(emptyList()).value
    if (relays.isEmpty()) return
    // 自分の接続先（重複追加のガードに使う）。
    val mine = remember(repo) { repo.relaysFlow() }.collectAsState(emptyList()).value
        .map { it.url }.toSet()
    val toast = rememberToaster()
    val addedMsg = stringResource(Res.string.relay_added)
    var expanded by rememberSaveable(pubkey) { mutableStateOf(false) }
    Spacer(Modifier.height(DeckSpace.Md))
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(DeckRadius.Sm))
            .clickable { expanded = !expanded }
            .padding(vertical = DeckSpace.Xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(Res.string.profile_relays_fmt, relays.size.toString()),
            color = DeckColors.Text2, fontSize = DeckType.Caption, fontWeight = DeckWeight.Strong,
        )
        Spacer(Modifier.width(DeckSpace.Xs))
        Text(if (expanded) "\u25BE" else "\u25B8", color = DeckColors.Text3, fontSize = DeckType.Caption)
    }
    if (!expanded) return
    relays.forEach { r ->
        Row(
            Modifier.fillMaxWidth().padding(vertical = DeckSpace.Xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    r.url.removePrefix("wss://"),
                    color = DeckColors.Text, fontSize = DeckType.Caption,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                // マーカー（第3要素）。無印は read+write の両用。
                Text(
                    listOfNotNull("read".takeIf { r.read }, "write".takeIf { r.write }).joinToString(" · "),
                    color = DeckColors.Text3, fontSize = DeckType.Label,
                )
            }
            Spacer(Modifier.width(DeckSpace.Sm))
            if (r.url in mine) {
                Text(stringResource(Res.string.relay_already_added), color = DeckColors.Text3, fontSize = DeckType.Label)
            } else {
                // 既存のリレー追加処理を再利用（read/write 既定 true で手動追加扱い）。
                DeckGhostButton(stringResource(Res.string.relay_add_to_mine), onClick = {
                    repo.addRelay(r.url)
                    toast(addedMsg)
                })
            }
        }
    }
}

/** [#95/#98] 名前の横に出す控えめなチップ（「フォローされています」「ミュート中」）。 */
@Composable
private fun CircleIconButton(
    icon: ImageVector, desc: String,
    tint: Color = DeckColors.Text2,
    onClick: () -> Unit,
) {
    // 丸い小さなアイコンボタン。素のアイコンだと押せることが伝わらないため、
    // ゴーストボタンと同じ面材(Surface2)を敷いて「ボタン」に見せる。
    Box(
        Modifier.size(DeckDimens.TouchTargetSm).clip(CircleShape)
            .background(DeckColors.Surface2).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, desc, tint = tint, modifier = Modifier.size(DeckDimens.IconMd))
    }
}

@Composable
private fun ProfileBadge(label: String) {
    Text(
        label, color = DeckColors.Text3, fontSize = DeckType.Label, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(DeckRadius.Sm)).background(DeckColors.Surface2)
            .padding(horizontal = DeckSpace.Sm, vertical = 2.dp),
    )
}

/**
 * kind:0 banner。あれば画像、無ければモノクロのプレースホルダ帯。
 * [#413] [onClick] があればタップで拡大表示（未設定のプレースホルダ帯は押せない）。
 */
@Composable
private fun ProfileBanner(url: String?, onClick: (() -> Unit)? = null) {
    if (!url.isNullOrBlank()) {
        AsyncImage(
            model = ImageRequest.Builder(LocalPlatformContext.current)
                .data(ImageProxy.proxied(url, width = 900, quality = 80, animated = true))
                .crossfade(true).build(),
            contentDescription = "banner",
            modifier = Modifier.fillMaxWidth().height(120.dp).background(DeckColors.Surface3)
                .then(
                    if (onClick != null) {
                        Modifier.clickable(onClickLabel = stringResource(Res.string.img_view), onClick = onClick)
                    } else {
                        Modifier
                    },
                ),
            contentScale = ContentScale.Crop,
        )
    } else {
        Box(Modifier.fillMaxWidth().height(120.dp).background(DeckColors.Surface3))
    }
}

@Composable
private fun ProfileTabs(selected: ProfileTab, tabs: List<ProfileTab>, onSelect: (ProfileTab) -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(DeckColors.Surface),
        horizontalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        tabs.forEach { t ->
            val active = t == selected
            Column(
                Modifier.weight(1f).clickable { onSelect(t) }
                    .padding(horizontal = DeckSpace.Xs, vertical = DeckSpace.Md),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // [#383-#385] タブが4つ（投稿/メディア/記事/リスト）になったので、狭い端末や
                // 長いロケール文字列（"Articles"）でも等幅の枠に収まるよう折り返さず省略する。
                Text(
                    stringResource(t.label),
                    color = if (active) DeckColors.Text else DeckColors.Text3,
                    fontSize = DeckType.Caption,
                    fontWeight = if (active) DeckWeight.Strong else DeckWeight.Body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(DeckSpace.Sm))
                Box(
                    Modifier.width(26.dp).height(2.dp)
                        .background(if (active) DeckColors.Accent else DeckColors.Surface),
                )
            }
        }
    }
}

/* ---------- [#96/#97] フォロー中/フォロワーのユーザーリスト ---------- */

/** ユーザーリストの種別。FOLLOWERS はリレーで観測できた範囲のみ（全数ではない）。 */
private enum class UserListMode(val title: StringResource) { FOLLOWING(Res.string.tpl_following), FOLLOWERS(Res.string.list_followers) }

/**
 * pubkey のリストをアバター/名前/nip05 で列挙する（タップでプロフィールへ）。
 * 大量フォロー（1000+）でも重くならないよう LazyColumn ＋ 行の表示時に kind:0 を要求する。
 */
@Composable
private fun UserListScreen(
    mode: UserListMode,
    pubkeys: List<String>,
    loading: Boolean,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
    hasMore: Boolean = false,
    loadingMore: Boolean = false,
    onLoadMore: () -> Unit = {},
) {
    Column(Modifier.fillMaxSize().background(DeckColors.Surface)) {
        ProfileTopBar(stringResource(mode.title), onBack)
        HorizontalDivider(color = DeckColors.Border)
        // [#97] フォロワーは kind:3 逆引きのページング集計＝観測できた範囲である旨を明示する。
        if (mode == UserListMode.FOLLOWERS) {
            Text(
                stringResource(Res.string.followers_scope_note),
                color = DeckColors.Text3, fontSize = DeckType.Label,
                modifier = Modifier.padding(horizontal = DeckSpace.Lg, vertical = DeckSpace.Sm),
            )
            HorizontalDivider(color = DeckColors.Border)
        }
        when {
            loading -> Box(Modifier.fillMaxWidth().padding(DeckSpace.Xl), contentAlignment = Alignment.Center) {
                Text(stringResource(Res.string.aggregating), color = DeckColors.Text3, fontSize = DeckType.Caption)
            }
            pubkeys.isEmpty() -> Box(Modifier.fillMaxWidth().padding(DeckSpace.Xl), contentAlignment = Alignment.Center) {
                Text(stringResource(Res.string.not_found), color = DeckColors.Text3, fontSize = DeckType.Caption)
            }
            else -> {
                // [#96-perf] 行ごとに DB クエリ listener を張ると、kind:0 が届くたびに
                // 全行分の再クエリ＋再構成が走って数百件で破綻する。共有マップ1本を
                // 400ms サンプリングで読み、変化のあった行だけ再構成させる（key + 値の等価判定）。
                val repo = LocalRepository.current
                val profiles by remember(repo) {
                    repo?.profilesMapSampled() ?: kotlinx.coroutines.flow.flowOf(emptyMap())
                }.collectAsState(emptyMap())
                // [#1032] 行のフォローボタン用: 自分（自分の行には出さない。ログインしていなければ出さない）と、フォロー中の集合
                val me by remember(repo) {
                    repo?.loggedInPubkey() ?: kotlinx.coroutines.flow.flowOf<String?>(null)
                }.collectAsState(null)
                val followList by remember(repo) {
                    repo?.followsFlow() ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())
                }.collectAsState()
                val followSet = remember(followList) { followList.toHashSet() }
                LazyColumn(Modifier.fillMaxSize()) {
                    items(pubkeys, key = { it }) { pk ->
                        UserListRow(
                            pk, profiles[pk], onClick = { onOpen(pk) },
                            following = if (me == null || me == pk) null else pk in followSet,
                        )
                        HorizontalDivider(color = DeckColors.Border)
                    }
                    // [#followers-oom] ページング: 続きがあり得る間だけ「さらに読み込む」を出す。
                    if (hasMore || loadingMore) {
                        item(key = "load_more") {
                            Box(
                                Modifier.fillMaxWidth().padding(DeckSpace.Md),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    if (loadingMore) stringResource(Res.string.aggregating) else stringResource(Res.string.load_more),
                                    color = DeckColors.Text3, fontSize = DeckType.Caption,
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(DeckRadius.Sm))
                                        .border(1.dp, DeckColors.Border, RoundedCornerShape(DeckRadius.Sm))
                                        .clickable(enabled = !loadingMore, onClick = onLoadMore)
                                        .padding(horizontal = DeckSpace.Md, vertical = DeckSpace.Sm),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * ユーザーリストの1行。プロフィール未取得なら表示されたときに kind:0 を要求する。
 * [#1032] [following] が null でなければ、右にフォローのボタンを出す（null = 自分の行・ログインしていない）。
 */
@Composable
private fun UserListRow(
    pubkey: String,
    profile: app.nostrdeck.db.Profile?,
    onClick: () -> Unit,
    following: Boolean? = null,
) {
    val repo = LocalRepository.current
    // 可視化されたタイミングで取得を促す（バッチ REQ に乗るので大量でも先頭から順に埋まる）。
    androidx.compose.runtime.LaunchedEffect(pubkey) { if (profile == null) repo?.loadProfile(pubkey) }
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(horizontal = DeckSpace.Lg, vertical = DeckSpace.Sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(profile?.name ?: pubkey, profile?.picture_url, size = 40.dp, pubkey = pubkey)
        Spacer(Modifier.width(DeckSpace.Sm))
        // [#1040] ここは DB の行をじかに描くので、ニックネームは LocalNicknames から引く。
        val original = profile?.name?.takeIf { it.isNotBlank() }
        val nickname = LocalNicknames.current[pubkey]
        val shown = nickname ?: original ?: pubkey.take(10)
        Column(Modifier.weight(1f)) {
            ProfileNameText(shown, if (nickname != null) original else null)
            profile?.handle?.takeIf { it.isNotBlank() }?.let {
                Text(Nip05Display.label(it), color = DeckColors.Text3, fontSize = DeckType.Label, maxLines = 1, overflow = TextOverflow.Ellipsis)   // [#931]
            }
        }
        if (following != null) {
            Spacer(Modifier.width(DeckSpace.Sm))
            // 一覧の行は、スクロール中に触って外してしまいやすいので、外す前に確かめる
            FollowButton(pubkey, following, confirmUnfollowName = shown)
        }
    }
}

/* ---------- スレッド詳細（プロフィール内のノートタップで開く全幅スレッド） ---------- */

@Composable
fun ThreadDetail(state: DeckState, openedId: String) {
    val repo = LocalRepository.current
    // [#901] kind:7 / 16 で開かれたら元の投稿に付け替え、そのリアクションを統計行で光らせる。
    val anchor = rememberThreadAnchor(repo, openedId)
    val eventId = anchor.focusId
    val subId = "overlay_thread_$eventId"
    androidx.compose.runtime.DisposableEffect(eventId) {
        repo?.subscribeThread(subId, eventId)
        // [#270] 起点ノートへの反応（kind:7/6/16）も購読して集計を出す。
        repo?.subscribeNoteEngagement("${subId}_engage", eventId)
        onDispose {
            repo?.unsubscribeColumn(subId)
            repo?.unsubscribeColumn("${subId}_engage")
        }
    }
    val spec = remember(eventId) {
        ColumnSpec(
            id = subId, title = "スレッド", subtitle = "NIP-10",  // 正準キー（表示時にローカライズ）
            kind = ColumnKind.THREAD, renderer = ColumnRenderer.THREAD,
            filter = ReqFilter(kinds = listOf(1), eventId = eventId), pinned = false,
        )
    }
    val allEntries = repo?.let { remember(eventId) { it.threadFeed(eventId) } }
        ?.collectAsState(emptyList())?.value ?: emptyList()
    // [#1129] スレッド詳細（投稿をタップして開くスレッド・記事のコメント）でもミュートを当てる。起点の投稿は残す
    // （デッキのスレッドカラムと同じ規則）。当てないと、ブロックした人の返信がここでだけ出る。
    val matcher = rememberMuteMatcher()
    val entries = allEntries.filterNot { it.note.event.id != eventId && matcher.muted(it.note) }
    // [#124] 参照先が長文記事(kind:30023)なら、スレッドではなく記事ビューワーで開く。
    // subscribeThread は ids 指定（kind 制限なし）なので 30023 本体も取得・保存される。
    val rootEvent = repo?.let { remember(eventId) { it.eventByIdFlow(eventId) } }
        ?.collectAsState(null)?.value
    if (rootEvent?.kind == 30023) {
        ArticleReader(
            state, rootEvent,
            // コメント = スレッド構築済みエントリから記事本体を除いた返信(kind:1)群。
            comments = entries.filter { it.note.event.id != eventId },
        )
        return
    }
    // 起点ノートへの Zap を購読して「リプライ風」に列挙。
    androidx.compose.runtime.LaunchedEffect(eventId) { repo?.subscribeZaps("${subId}_zaps", listOf(eventId)) }
    val zaps = repo?.let { remember(eventId) { it.zapsForNote(eventId) } }
        ?.collectAsState(emptyList())?.value ?: emptyList()
    // [#270] 起点ノートのリアクション内訳とリプライ/リポスト数。
    val focusReactions = repo?.let { remember(eventId) { it.noteReactionsFlow(eventId) } }
        ?.collectAsState(emptyList())?.value ?: emptyList()
    val focusEngagement = repo?.let { remember(eventId) { it.noteEngagementFlow(eventId) } }
        ?.collectAsState(null)?.value
    // [#380] 起点が NIP-22 コメント(kind:1111)なら、ルート（記事/外部URL等）の根カードを先頭に。
    val rootCard: (@Composable () -> Unit)? =
        if (rootEvent != null && rootEvent.kind == 1111) ({ CommentRootCard(rootEvent) }) else null
    ThreadColumn(
        spec, entries, Modifier.fillMaxSize(), zaps = zaps,
        focusReactions = focusReactions, focusEngagement = focusEngagement,
        onBack = { state.popDetail() },
        onReply = { state.replyTo = it.event; state.showCompose = true },
        onQuote = { state.quoting = it.event; state.showCompose = true },
        onAuthorClick = { state.openProfile(it) },
        rootCard = rootCard,
        highlight = anchor.highlight,
    )
}
