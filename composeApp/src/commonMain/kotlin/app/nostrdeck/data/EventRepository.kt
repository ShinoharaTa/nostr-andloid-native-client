package app.nostrdeck.data

import app.cash.sqldelight.coroutines.asFlow
import app.cash.sqldelight.coroutines.mapToList
import app.cash.sqldelight.coroutines.mapToOneOrNull
import app.nostrdeck.crypto.Bech32
import app.nostrdeck.crypto.EventCrypto
import app.nostrdeck.crypto.Nip01
import app.nostrdeck.crypto.Nip04
import app.nostrdeck.crypto.Nip17
import app.nostrdeck.crypto.currentUnixTime
import kotlin.random.Random
import app.nostrdeck.db.Event
import app.nostrdeck.db.NostrDb
import app.nostrdeck.crypto.Nip19
import app.nostrdeck.crypto.Nip57
import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.head
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.prepareGet
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import app.nostrdeck.model.EmojiMaker
import app.nostrdeck.model.MadeEmoji
import app.nostrdeck.model.Nicknames
import io.ktor.http.Headers
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.isSuccess
import io.ktor.http.encodeURLParameter
import io.ktor.util.encodeBase64
import io.ktor.utils.io.cancel
import io.ktor.utils.io.readAvailable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.putJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import app.nostrdeck.ui.extractMedia
import app.nostrdeck.model.ProfileEdit
import app.nostrdeck.model.UserStatuses
import app.nostrdeck.model.Yo
import app.nostrdeck.model.ChannelMessage
import app.nostrdeck.model.ColumnKind
import app.nostrdeck.model.ContentLang
import app.nostrdeck.model.ColumnRenderer
import app.nostrdeck.model.ColumnSpec
import app.nostrdeck.model.CustomEmoji
import app.nostrdeck.model.CustomEmojiOrder
import app.nostrdeck.model.dTag
import app.nostrdeck.model.EmojiListEdit
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import app.nostrdeck.model.TextScale
import app.nostrdeck.model.ThemeMode
import app.nostrdeck.model.UiScale
import app.nostrdeck.model.NoteAccentStyle
import app.nostrdeck.model.NyanMode
import app.nostrdeck.model.CustomThemePrefs
import app.nostrdeck.model.ThemeEntry
import app.nostrdeck.model.ImageCompressionPrefs
import app.nostrdeck.model.VideoCompressionPrefs
import app.nostrdeck.model.DmConversation
import app.nostrdeck.model.DmSource
import app.nostrdeck.model.HiddenChat
import app.nostrdeck.model.HiddenChats
import app.nostrdeck.model.MuteMatcher
import app.nostrdeck.model.MuteCategory
import app.nostrdeck.model.EmbedPrefs
import app.nostrdeck.model.MuteEntry
import app.nostrdeck.model.MuteList
import app.nostrdeck.model.NetworkTier
import app.nostrdeck.model.Nip96Upload
import app.nostrdeck.model.OgpData
import app.nostrdeck.ui.ImageProxy
import app.nostrdeck.model.FeedEntry
import app.nostrdeck.model.ContentToken
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.latestByDTag
import app.nostrdeck.model.Nip51Set
import app.nostrdeck.model.PinnedCache
import app.nostrdeck.model.PinnedHashtags
import app.nostrdeck.model.PublicChatList
import app.nostrdeck.model.PinnedReconcile
import app.nostrdeck.model.reconcile
import app.nostrdeck.model.UsedHashtag
import app.nostrdeck.model.parseNip51Sets
import app.nostrdeck.model.NoteUi
import app.nostrdeck.model.tokenizeNostrContent
import app.nostrdeck.model.AuthPolicy
import app.nostrdeck.model.FeedNoticeCategory
import app.nostrdeck.model.Blossom
import app.nostrdeck.model.UploadProtocol
import app.nostrdeck.model.NotificationKind
import app.nostrdeck.model.NotificationUi
import app.nostrdeck.model.Profile
import app.nostrdeck.model.ReactionUi
import app.nostrdeck.model.Reposts
import app.nostrdeck.model.RelayPref
import app.nostrdeck.model.nip65PrefsFromTags
import app.nostrdeck.model.ReqFilter
import app.nostrdeck.model.XPosts
import app.nostrdeck.model.withHexProfileAuthors
import app.nostrdeck.model.ThreadEntry
import app.nostrdeck.model.UnsignedEvent
import app.nostrdeck.model.UsedEmoji
import app.nostrdeck.nostr.Filter
import app.nostrdeck.nostr.RelayClient
import app.nostrdeck.nostr.RelayConn
import app.nostrdeck.nostr.RelayConnState
import app.nostrdeck.nostr.RelayMessage
import app.nostrdeck.nostr.RelayProtocol
import app.nostrdeck.nostr.RelayTraffic
import app.nostrdeck.signer.Nip46Manager
import app.nostrdeck.signer.SignerCap
import app.nostrdeck.signer.SignerProvider
import app.nostrdeck.wallet.NwcManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

/**
 * SSOT リポジトリ。リレー購読→検証→DB 書き込み、読みは DB の Flow。
 * 各カラムは [subscribeColumn]/[unsubscribeColumn] で自分のフィルタを REQ（= カラム=REQ ライフサイクル）。
 */
/** [#364] 開発者モードの接続モニタに渡すスナップショット。 */
data class ConnMonitorSnapshot(
    val tier: NetworkTier,
    val bgPausedCount: Int,
    val lastBgPausedAtSec: Long,
    val relays: List<RelayTraffic>,
    val reqs: List<ActiveReqUi>,
)

/** [#364] 生きている購読(REQ)1件。[targets]=null は全リレー向け。 */
data class ActiveReqUi(val subId: String, val targets: List<String>?, val filters: List<Filter>)

class EventRepository(
    private val db: NostrDb,
    private val scope: CoroutineScope,
    relayUrls: List<String>,
    /**
     * [store] リレーへ一切つながない（ストア用スクリーンショットのデモ描画）。購読・発行の要求は受け付けるが、
     * 接続を作らないので外のイベントが混ざらない。データは [ingestLocal] で入れる。通常は false。
     */
    private val offline: Boolean = false,
    /**
     * [#1090] 自分の置換可能イベントの取り直し（[refetchOwnReplaceable]）を打ち切るまでの時間。通常は [OwnRefetch.TIMEOUT_MS]。
     * テストは短くする: リレーにつながないテストでは誰も EOSE を返さず、取り直しのたびに上限まで待つ。
     */
    private val ownRefetchTimeoutMs: Long = OwnRefetch.TIMEOUT_MS,
    /**
     * [#1090] 相手の DM リレー（kind:10050）を引くときに返事を待つ時間（[fetchDmRelaysFor]）。通常は [DM_RELAYS_FETCH_WAIT_MS]。
     * テストは短くする: リレーにつながないテストでは返事が来ず、引くたびに上限まで待つ。
     */
    private val dmRelaysFetchWaitMs: Long = DM_RELAYS_FETCH_WAIT_MS,
    /**
     * [#1090] ログインしてから、保存できていないブロックを最初にやり直すまでの時間。通常は [MODERATION_RETRY_FIRST_MS]。
     * テストは短くする（「やり直しが走っても通報は出ない」を、本番の 15 秒を待たずに見るため）。
     */
    private val moderationRetryFirstMs: Long = MODERATION_RETRY_FIRST_MS,
    /**
     * [#1112] リアクションを全件で聞いてから、差分（since つき）に切り替えるまでの時間（秒）。通常は [ReactionRequest.SETTLE_SEC]。
     * テストは 0 にする（張り直しのフィルタを、待たずに見るため）。
     */
    private val reactionSettleSec: Long = ReactionRequest.SETTLE_SEC,
    /**
     * [#1101] 他人のイベントに書かれたリレー（リレーヒント・チャンネルのリレー・相手の DM リレー）として、
     * `ws://` や手元のアドレスも受け付ける。**テスト専用**（テスト内で立てるリレーは ws://127.0.0.1）。通常は false。
     */
    private val allowLocalRelayHints: Boolean = false,
    /**
     * [#1040] 自分のリストの取り直し・プロフィールの解決で聞きに行くインデクサ。通常は [INDEXER_RELAYS]。
     * テストは空にする: 取り直しのあいだインデクサに一時接続が残り、そこへも発行が届く（発行先 = write ∪ 接続中）ので、
     * テスト内のリレーだけを使うつもりのテストが、テスト用の鍵のイベントを公開のリレーへ出してしまう。
     */
    private val indexerRelays: List<String> = INDEXER_RELAYS,
    /**
     * [#1084] ヒントのリレーへの取得 REQ を開けておく時間（接続と返事を待つ）。通常は [HINT_FETCH_OPEN_MS]。
     * [#1111] 固定投稿の取得（1 回取れば足りる REQ）を開けておく時間にも使う。
     * テストは短くする（用の済んだ一時接続が閉じるのを待つため）。
     */
    private val hintFetchOpenMs: Long = HINT_FETCH_OPEN_MS,
) {
    private val q = db.nostrQueries
    private val bootstrapUrls = relayUrls
    /** 接続中リレー（url→client）。NIP-65/手動で動的に増減する。 */
    private val relays = LinkedHashMap<String, RelayClient>()
    /**
     * [#50] 設定リストで read(Inbox) 有効なリレー（=常設接続すべき集合、正規化 URL）。
     * 接続数(N/M)・ステータス一覧はこの集合だけを対象にし、インデクサ/ヒント等の一時接続は数えない。
     */
    @kotlin.concurrent.Volatile private var listRelays: Set<String> = emptySet()
    /** 新規リレー接続時に張り直すための購読中フィルタ（subId→filters）。 */
    private val activeSubs = mutableMapOf<String, List<Filter>>()
    /** relays / activeSubs への全アクセスを直列化する単一スレッド相当のディスパッチャ（CME 回避）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val relayDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * [#20/#21] KV(app_setting) 書き込みを UI スレッドから外す。
     * SQLite 書き込みは取り込みトランザクションと DB ロックを奪い合い、UI スレッドで同期実行すると
     * タップ応答が詰まる。呼び出し側で StateFlow を即時更新し、永続化はここで後追いする。
     * relayDispatcher(単一スレッド) 上で直列化して実行する。
     */
    private fun putSettingAsync(key: String, value: String) {
        scope.launch(relayDispatcher) { q.putSetting(key, value) }
    }

    /** 解決済みプロフィール（pubkey→Profile 行）。各フィードと combine して名前/アバターを反映。 */
    /**
     * [#1040] ニックネームの版（変わるたびに進む）。[profilesFlow] を流し直すためだけに使う
     * （ニックネームの本体 nicknamesRep はこの下で初期化されるので、ここからは参照できない）。
     */
    private val nicknameEpoch = MutableStateFlow(0)

    // [#1040] ニックネームが変わったときも流し直す（行は同じ。下流が [nick] で名前を付け替えて組み直す）。
    private val profilesFlow = q.allProfiles().asFlow().mapToList(Dispatchers.Default)
        .combine(nicknameEpoch) { rows, _ -> rows }

    /**
     * [#96] ユーザーリスト（フォロー中/フォロワー一覧）用の共有プロフィールマップ。
     * 一覧表示直後は kind:0 が数百件届く。行ごとに DB クエリ listener を張ると
     * profile テーブル変更のたびに全行が再クエリ→UI 更新の嵐になるため、
     * 全体テーブルの1本を 400ms サンプリングして「まとめて」流す。
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class)
    fun profilesMapSampled(): Flow<Map<String, app.nostrdeck.db.Profile>> =
        profilesFlow.sample(400).map { list -> list.associateBy { it.pubkey } }
            .flowOn(Dispatchers.Default)

    /**
     * [#388-review] 指定 pubkey 群のプロフィール（pubkey→行）。プロフィールの「リスト」タブで
     * 展開中セットのメンバー（高々数百）を引くのに使う。全プロフィール表を流す
     * [profilesMapSampled] と違い、対象外の kind:0 受信では発火しない。
     */
    fun profilesByPubkeysFlow(pubkeys: List<String>): Flow<Map<String, app.nostrdeck.db.Profile>> =
        if (pubkeys.isEmpty()) flowOf(emptyMap())
        else SqlInList.flow(pubkeys) { q.profilesByPubkeys(it).asFlow().mapToList(Dispatchers.Default) }
            .map { list -> list.associateBy { it.pubkey } }
            .flowOn(Dispatchers.Default)

    // [M10] リアクション数/リプライ数/リポスト数の集約はタイムライン表示に不要（数字は出さない）。
    // 集計クエリ(reactionsForTargets/engagementForTargets)は購読/DBを無駄に使うため使用しない。
    // 自分宛のリアクション/リポストは通知としてタイムラインに混ぜ込む（notificationsFeed）。

    /** ログイン中ユーザーの公開鍵（kind:3 の自分判定とフォロー解決に使う）。 */
    private var myPubkey: String? = null
    /** [M8-counts] 自分の公開鍵を Flow でも公開（♡/リポスト済み判定が鍵切替に追従するため）。 */
    private val myPubkeyFlow = MutableStateFlow<String?>(null)
    /** [#772] ログイン中の公開鍵（ステータスのミュート判定で自分を除くため）。 */
    fun myPubkeyState(): StateFlow<String?> = myPubkeyFlow.asStateFlow()

    /** 自分の全 kind:7 行（note_id / content / tags_json）。♡状態と自分リアクション表示の元。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val myReactionRowsFlow = myPubkeyFlow.flatMapLatest { pk ->
        if (pk == null) flowOf(emptyList()) else q.myReactionsForNotes(pk).asFlow().mapToList(Dispatchers.Default)
    }

    /** ユーザー設定のデフォルトリアクション（content, imageUrl）。♡ボタンで送る内容。 */
    private val defaultReactionState = MutableStateFlow("+" to null as String?)
    fun defaultReactionFlow(): StateFlow<Pair<String, String?>> = defaultReactionState
    /** デフォルトリアクションの正規化 content（"+"/空→"❤️"、それ以外はそのまま）。DB照合・表示判定用。 */
    private fun normalizedDefaultReaction(): String =
        defaultReactionState.value.first.let { if (it == "+" || it.isEmpty()) "❤️" else it }

    /**
     * [M8/M16] ♡が押された状態＝「自分がデフォルトリアクションを付けたノート」集合。
     * デフォルトの content を変えると追従する（設定で☆等に変更しても正しくハイライト）。
     */
    private val myReactedFlow: Flow<Set<String>> =
        combine(myReactionRowsFlow, defaultReactionState) { rows, def ->
            val target = if (def.first == "+" || def.first.isEmpty()) "❤️" else def.first
            rows.filter { it.content == target }.map { it.note_id }.toSet()
        }

    /** [M8-counts] 自分がリポスト済みのノート id 集合。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val myRepostedFlow: Flow<Set<String>> = myPubkeyFlow.flatMapLatest { pk ->
        if (pk == null) flowOf(emptySet())
        else q.myRepostedNoteIds(pk).asFlow().mapToList(Dispatchers.Default).map { it.toSet() }
    }

    /** 自分が各ノートに付けたリアクション（note_id→ReactionUi）。集約表示等に使う。 */
    private val myReactionMapFlow: Flow<Map<String, ReactionUi>> = myReactionRowsFlow.map { rows ->
        rows.associate { it.note_id to normalizeReaction(it.content, parseTags(it.tags_json)) }
    }

    /** [M10] フィードに載せるメタ: 自分が♡/リポスト済みか + 自分のリアクション絵文字。 */
    /** [#423] 画面上で「未送信」と出す行の id（確認待ちの間は含めない）。noteMetaFlow より前に置く。 */
    private val unsentIdsFlow: Flow<Set<String>> =
        q.unsentLocalIds().asFlow().mapToList(Dispatchers.Default).map { it.toSet() }

    private val noteMetaFlow: Flow<NoteMeta> =
        combine(myReactedFlow, myRepostedFlow, myReactionMapFlow, unsentIdsFlow) { mr, mp, rx, unsent ->
            NoteMeta(mr, mp, rx, unsent)
        }

    /**
     * [#1084] 自分の kind:3 の購読。置換可能イベントなので最新の 1 件で足りる（EOSE のあとの更新は limit に関係なく届く）。
     * limit が無いと、過去の版を残すリレーが全部返す（フォロー 556 人で 1 件 41 KB、20 件返すリレーがあった）。
     */
    private fun ownContactsFilter(me: String) = Filter(kinds = listOf(3), authors = listOf(me), limit = 1)

    /** 自分の kind:3 由来のフォロー集合（p タグ）。FOLLOWING カラムの authors。 */
    private val follows = MutableStateFlow<List<String>>(emptyList())
    @kotlin.concurrent.Volatile private var followsAt = 0L
    /** [#475] 自分の最新の kind:3（再発行時に他クライアントのタグ・content を残すため丸ごと持つ）。 */
    @kotlin.concurrent.Volatile private var ownContacts: NostrEvent? = null

    // ---- [#396] 自分の replaceable リスト（購読・受信ゲート・State+KV・リセットを OwnReplaceable に共通化）----

    private val ownListStore = object : OwnListStore {
        override fun get(key: String): String? = q.getSetting(key).executeAsOneOrNull()
        override fun put(key: String, value: String) = putSettingAsync(key, value)
    }

    /**
     * 自分の kind:10002（NIP-65）。State は受信/発行した版の r タグから導出（Settings の編集は DB の relay 表）。
     * [#1109] 反映した版（生タグ + created_at）は [saveRelayListVersion] で KV に控える。控えが無いと起動のたびに
     * 「版なし」から始まり、古い版を返すリレーが先に応答すると、その版でリレー表を巻き戻していた（外したリレーが戻る）。
     * ほかのリストと違って [OwnReplaceable] の KV 保存（別スレッドからの後追い書き込み）は使わない: 受信は取り込みの
     * トランザクションの中でリレー表を書き換えるので、別の接続から同時に書くと SQLITE_BUSY で反映が途中で止まる。
     */
    private val relayListRep = OwnReplaceable(kind = 10002, subId = "relaylist") { tags ->
        // [#390] 他人の 10002 表示と同じ解釈（marker の trim+lowercase / URL の重複畳み）。
        // 自分の設定はローカル開発リレー（ws://）を壊さないよう wss:// 以外も従来どおり通す。
        nip65PrefsFromTags(tags, requireWss = false) { normalizeRelayUrl(it) }
    }

    /** 自分の kind:10002（NIP-65）由来のリレーリスト（受信/発行した版の r タグから導出）。 */
    val relayList: StateFlow<List<RelayPref>> get() = relayListRep.state

    /**
     * 自分の kind:10030（NIP-51 絵文字リスト）。[#287] 生タグを保持して再発行時に a タグ等の未知タグを
     * 失わない。KV に永続し起動時に復元（旧形式＝タグ配列のみ、も読める）。
     */
    private val emojiListRep = OwnReplaceable(
        kind = 10030, subId = "emojilist",
        backupKey = EMOJI_LIST_TAGS_KEY, store = ownListStore, json = json,
        legacyDecode = { raw -> OwnListBackup(json.decodeFromString(ListSerializer(ListSerializer(String.serializer())), raw), 0L) },
        derive = ::emojiTagsToList,
    )

    /**
     * [#393] 自分のピン留めハッシュタグ（kind:30015 / d=pinned）。KV に永続し起動時に復元
     * （旧形式＝PinnedCache も読める）。楽観更新では発行前に at を「今」へ進める。
     */
    private val pinnedRep = OwnReplaceable(
        kind = PinnedHashtags.KIND, subId = "pinnedtags", dTag = PinnedHashtags.D_TAG,
        backupKey = PINNED_HASHTAGS_KEY, store = ownListStore, json = json,
        legacyDecode = { raw ->
            json.decodeFromString(PinnedCache.serializer(), raw).let { OwnListBackup(PinnedHashtags.toTags(it.tags), it.at) }
        },
        derive = { PinnedHashtags.fromTags(it) },
    )
    /**
     * [#421] 参加中のパブリックチャット（NIP-51 kind:10005）。KV に永続し起動時に復元する。
     * 生タグを保持して、参加・退出のたびに他のクライアントのタグや content を失わない（[PublicChatList]）。
     */
    private val publicChatsRep = OwnReplaceable(
        kind = PublicChatList.KIND, subId = "publicchats",
        backupKey = PUBLIC_CHATS_KEY, store = ownListStore, json = json,
        derive = PublicChatList::channelIds,
    )
    /**
     * [#1040] ニックネーム（kind:30078 / d=[Nicknames.D_TAG]）。content は自分宛ての NIP-44 暗号文なので、
     * ここで持つ「タグ」は**復号した平文のタグの配列**（[Nicknames]）。KV に控えて起動時に復元する
     * （起動のたびに署名アプリへ復号を頼まない。端末の中のアプリ専用の保存場所で、DM の本文と同じ扱い）。
     */
    private val nicknamesRep = OwnReplaceable(
        kind = Nicknames.KIND, subId = "nicknames", dTag = Nicknames.D_TAG,
        backupKey = NICKNAMES_KEY, store = ownListStore, json = json,
        derive = Nicknames::fromTags,
    )
    private val ownLists: List<OwnReplaceable<*>> get() =
        listOf(relayListRep, emojiListRep, pinnedRep, publicChatsRep, nicknamesRep)

    init {
        // [#1040] ニックネームが変わったら、名前を出しているフィードを組み直す（復元・受信・保存・アカウント切替）。
        scope.launch { nicknamesRep.state.collect { nicknameEpoch.update { n -> n + 1 } } }
    }

    private var pinnedPublishJob: Job? = null
    /** デバウンス発行が失敗したときに戻す版（未発行の編集が始まった時点の確定版）。発行成功で null。 */
    private var pinnedRollback: PinnedCache? = null
    /** KV 復元直後は「ローカルが正」の可能性がある（未発行のまま終了）。初回受信で1回だけ再発行を許す。 */
    private var pinnedRepublishArmed = false
    private val pinnedHashtagsErrors = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    // [#359] 回線種別（Wi-Fi/モバイル）。画質・埋め込みの節約分岐が購読する。
    private val networkPolicy = NetworkPolicy()
    private val _networkTier = MutableStateFlow(NetworkTier.UNMETERED)

    /** [#359] 現在の回線種別。UNMETERED=Wi-Fi等 / METERED=モバイル / CONSTRAINED=データセーバー。 */
    fun networkTierFlow(): StateFlow<NetworkTier> = _networkTier.asStateFlow()

    fun start() {
        // [#359] 回線種別を監視し、従量制回線では画像プロキシの幅/品質を自動で下げる。
        scope.launch {
            networkPolicy.tier.collect { tier ->
                _networkTier.value = tier
                ImageProxy.dataSaver = tier == NetworkTier.METERED || tier == NetworkTier.CONSTRAINED
            }
        }
        // [M15] 過去タイムラインはキャッシュしない: 起動毎に DM 以外のイベントを解放し、
        // リレーから読み直す。コールド起動を軽く保ち、DB を溜め込まない。
        // [#423] 未送信（publish_queue にあるもの）は消さない。消すと画面から消え、再送も下書きへの
        // 戻しもできなくなる。前回の確認待ちのまま終了した分は再送の対象に入れる。
        q.transaction { q.clearTimelineEvents(); q.clearOrphanTags(); q.clearOrphanEventRelays(); q.promoteOrphanPublishes() }
        // 末尾スラッシュ違い（例: nos.lol と nos.lol/）で二重登録された既存行を一度だけ統合する。
        dedupeRelayUrls()
        // [#368] 古い OGP キャッシュを掃除（14日超。TL に流れた URL の数だけ増えるため）。
        q.purgeOgpCache(currentUnixTime() - OGP_PURGE_SEC)
        // ブートストラップ・リレーは**初回（リレー表が空）のみ** seed する。
        // 以前は毎回 insert+接続していたため、設定で削除した default リレーが再起動で復活していた。
        if (q.allRelays().executeAsList().isEmpty()) {
            bootstrapUrls.forEach { url ->
                val u = normalizeRelayUrl(url)
                q.insertRelayIfAbsent(u, 1, 1, "default")
                ensureRelay(u)
            }
        }
        // 永続化済みリレーのうち read(Inbox) を有効にしたものだけ購読接続する。
        // write 専用(Outbox)リレーは購読せず、配信時に一時接続して EVENT を送る（NIP-65 outbox）。
        scope.launch {
            q.allRelays().asFlow().mapToList(Dispatchers.Default).collect { rows ->
                // [#50] 常設接続すべき集合＝read 有効なリスト由来リレー。N/M 表示の分母もこれ。
                val read = rows.filter { it.read != 0L }.map { normalizeRelayUrl(it.url) }.toSet()
                listRelays = read
                rows.forEach { if (it.read != 0L) ensureRelay(it.url) }
                // リストが変わったらステータス表示を更新（外れたリレーは一覧から消す）。
                // カラムの購読（読み込みリレーだけに張る分）も新しい読み込みリレーへ張り替える。
                withContext(relayDispatcher) {
                    // [#1084] 読み込みリレーだと分かる前につないだもの（起動直後・一時接続から昇格したもの）へ、限定しない購読を補う
                    read.forEach { serveUnlimitedIfNeeded(it) }
                    retargetReadSubs(read); refreshRelayConns()
                }
                reevaluateAuth()   // [#887] 自分のリレーが変わった（AUTH に応答する相手の判定に効く）
            }
        }
        // [M11] 既定のメディアサーバ(NIP-96)を投入（既にあれば触らない）。
        DEFAULT_MEDIA_SERVERS.forEachIndexed { i, url -> q.insertMediaServerIfAbsent(url, 1, i.toLong(), UploadProtocol.NIP96.id) }
        // NIP-28 チャンネル一覧を取得（ピン留めルームが起動直後にチャンネルのリレーへ繋げるよう先に）。
        scope.launch { refreshChannels() }
        scope.launch { profileBatchLoop() }
        scope.launch { reactionBatchLoop() }   // [#932]
        // ミュートリスト(kind:10000)を常時購読（フィルタは全カラムで常に有効）。
        subscribeMuteList("mute_global")
        // 端末ローカルの設定（KV）を読む。[#953] アカウント削除で消したあとも読み直す。
        loadLocalSettings()
        // [#287][#393] 絵文字リスト / ピン留めハッシュタグを KV から復元（リレーから届く前・オフラインでも使える）。
        restoreOwnLists()
        // [NIP-42] AUTH 応答ポリシーを KV から復元。
        loadAuthPolicy()
        // [#887] ログインして鍵が使えるようになったら、見送っていた AUTH のチャレンジに応答する。
        scope.launch { myPubkeyFlow.filterNotNull().collect { reevaluateAuth() } }
        // [#951] 保存できていないブロックを、ログイン中は一定の間隔でやり直す
        // （リレーにつながらなかった分が、つながったあとに届くように）。
        scope.launch {
            myPubkeyFlow.filterNotNull().collectLatest {
                delay(moderationRetryFirstMs)
                while (true) {
                    retryPendingBlocks()
                    delay(MODERATION_RETRY_INTERVAL_MS)
                }
            }
        }
        // [#9] 通知/DM の最終閲覧時刻を KV から復元。
        loadUnreadSeen()
        scope.launch { eventBatchLoop() }
        scope.launch { hintedEventBatchLoop() }   // [#1084]
        scope.launch(coverageDispatcher) { runCoverage() }   // [#955]
        // 受信イベントの取り込みループ（バッチ検証＋1トランザクション書き込み）。
        scope.launch { ingestLoop() }
        // 自分の kind:3（フォロー）と kind:10002（NIP-65 リレーリスト）を取得する。
        // TODO: Settings で別 nsec に切替えたら myPubkey を更新して再購読する。
        scope.launch {
            // 未ログイン時は自分の識別子が無いので、identity 依存の購読はしない。
            // ログイン後に reloadForNewIdentity() から張り直す（#login: 勝手に鍵を作らない）。
            if (!SignerProvider.hasSession()) return@launch
            val me = SignerProvider.current().publicKeyHex()
            // [#1102] ログアウトして起動し直したあとも「前のアカウント」が分かるように控える。変わったときだけ、
            // 公開鍵を知らせる前にその場で書く（あとから別スレッドで書くと、起動直後の取り込みと書き込みが重なる）。
            if (q.getSetting(LAST_ACCOUNT_KEY).executeAsOneOrNull() != me) q.putSetting(LAST_ACCOUNT_KEY, me)
            myPubkey = me; myPubkeyFlow.value = me
            subscribeAll("contacts", ownContactsFilter(me))
            subscribeOwnLists(me)   // [#396] 10002 / 10030 / 30015
            // 自分の固定投稿(kind:10001) / ブックマーク(kind:10003)（NIP-51）。
            subscribeAll("pinnedlist", Filter(kinds = listOf(10001), authors = listOf(me), limit = 1))
            subscribeAll("bookmarklist", Filter(kinds = listOf(10003), authors = listOf(me), limit = 1))
            // NIP-17 DM: 自分の DM リレーリスト(kind:10050)と、自分宛 gift wrap(kind:1059)を購読。
            // 10050 が届いたら updateDmRelayList が DM リレーへも追加購読する（broad は維持）。
            subscribeAll("dmrelays", Filter(kinds = listOf(10050), authors = listOf(me), limit = 1))
            // [#970] DM は読み込みリレーだけで購読する（自分の DM リレーへは updateDmRelayList が別に張る。Web と同じ範囲）。
            // 以前は subscribeAll で、プロフィールなどを引くために一時的につなぐインデクサにも流れ、使っていない
            // リレーに置かれたスパムの DM まで届いていた。
            subscribeRead("dm_inbox", Filter(kinds = listOf(1059), pTags = listOf(me)))
            // NIP-04 旧型DM(kind:4): 受信(自分宛)・送信(自分発)の両方を購読して統合表示。
            subscribeRead("dm4_in", Filter(kinds = listOf(4), pTags = listOf(me)))
            subscribeRead("dm4_out", Filter(kinds = listOf(4), authors = listOf(me)))
            // [M16] 自分のリアクション(kind:7)を購読し、宛先ノートと共に TL へ混ぜる。
            subscribeRead("myreactions", Filter(kinds = listOf(7), authors = listOf(me), limit = 100))
        }
    }

    /** 端末ローカルの設定（KV = app_setting）を手元の状態へ読む。無いものは既定に戻る。 */
    private fun loadLocalSettings() {
        // カラム別「ミュートを表示」設定を KV から復元。
        revealMutedFlow.value = q.settingsByPrefix(REVEAL_MUTED_PREFIX).executeAsList()
            .filter { it.value_ == "1" }
            .map { it.key.removePrefix(REVEAL_MUTED_PREFIX) }.toSet()
        // カラム別「自分への反応を隠す」設定を KV から復元。
        hideSelfNoticesFlow.value = q.settingsByPrefix(HIDE_SELF_NOTICES_PREFIX).executeAsList()
            .filter { it.value_ == "1" }
            .map { it.key.removePrefix(HIDE_SELF_NOTICES_PREFIX) }.toSet()
        // [#970] DM カラム別「フォローしていない人の DM も出す」を KV から復元。
        dmShowOthersFlow.value = q.settingsByPrefix(DM_SHOW_OTHERS_PREFIX).executeAsList()
            .filter { it.value_ == "1" }
            .map { it.key.removePrefix(DM_SHOW_OTHERS_PREFIX) }.toSet()
        // [#1067] 通知カラム別「フォロー中のみ」を KV から復元。
        notifFollowingOnlyFlow.value = q.settingsByPrefix(NOTIF_FOLLOWING_ONLY_PREFIX).executeAsList()
            .filter { it.value_ == "1" }
            .map { it.key.removePrefix(NOTIF_FOLLOWING_ONLY_PREFIX) }.toSet()
        // [M18] カラム別「非表示にする通知系カテゴリ」を KV から復元。
        loadHiddenCategories()
        // [#10] カラム別の幅を KV から復元。
        loadColumnWidths()
        // [#772] ステータスカラムの「表示」を KV から復元。
        loadColumnStatusTypes()
        // [#27] 検索履歴を KV から復元。
        loadSearchHistory()
        // リンク埋め込み設定（OGP/YouTube/Spotify）を KV から復元。
        loadEmbedPrefs()
        // 文字サイズ（小/中/大）を KV から復元。
        loadTextScale()
        // [#993] Zap の請求書を開くウォレットを KV から復元。
        loadZapWallet()
        // 表示サイズ（標準/大きめ/最大）を KV から復元。
        loadUiScale()
        loadBoldText()   // [#327]
        loadDenseMode()  // [#675]
        loadKansaiMode() // [#710]
        loadTermsAccepted()   // [#951]
        loadPendingBlocks()   // [#951]
        discardDeveloperOutbox()   // [#961]
        loadYoStyle()   // [#1024]
        loadStatusButtonPlace()   // [#1044]
        loadSingleColumnNav()   // [#1057]
        loadYoEmojiUrl()   // [#1024]
        loadNyanMode()   // [#378]
        loadTimeDisplay()   // [#930]
        loadHiddenChats()   // [#1061]
        loadNostrConnectRelay()   // [#886]
        loadTtsVoice()   // [#948]
        loadDeveloperMode()   // [#351]
        loadShowReactionCounts()   // [#932]
        loadNoteAccentStyle()
        loadCustomTheme()
        loadImageCompression()
        loadVideoCompression()
        // テーマ（OSに合わせる/ライト/ダーク）を KV から復元。
        loadThemeMode()
        // デフォルトリアクション（♡ボタンの送信内容）を KV から復元。
        loadDefaultReaction()
    }

    /**
     * リレー URL を正規化する。末尾スラッシュの有無は同一リレーとして扱う
     * （例: wss://nos.lol と wss://nos.lol/ を統一 → 二重接続と N/M 水増しを防ぐ）。
     */
    private fun normalizeRelayUrl(url: String): String = url.trim().trimEnd('/')

    /**
     * 末尾スラッシュ違いで二重登録された既存 DB 行を統合する（起動時に一度だけ）。
     * read/write は OR で束ね、正規化 URL の 1 行にまとめる。
     */
    private fun dedupeRelayUrls() {
        val rows = q.allRelays().executeAsList()
        val hasDup = rows.any { normalizeRelayUrl(it.url) != it.url }
        if (!hasDup) return
        val merged = LinkedHashMap<String, app.nostrdeck.db.Relay>()
        for (r in rows) {
            val norm = normalizeRelayUrl(r.url)
            val prev = merged[norm]
            merged[norm] = if (prev == null) r.copy(url = norm)
            else prev.copy(
                read = if (prev.read != 0L || r.read != 0L) 1 else 0,
                write = if (prev.write != 0L || r.write != 0L) 1 else 0,
            )
        }
        q.transaction {
            rows.forEach { q.deleteRelay(it.url) }
            merged.values.forEach { q.upsertRelay(it.url, it.read, it.write, it.source) }
        }
    }

    /**
     * リレーへ接続（未接続なら）。接続済みの購読を張り直して取りこぼしを防ぐ。
     * relays/activeSubs の読み書きは relayDispatcher（単一スレッド相当）に直列化する。
     */
    private fun ensureRelay(url: String) {
        if (offline) return   // [store]
        val key = normalizeRelayUrl(url)
        scope.launch(relayDispatcher) {
            if (relays.containsKey(key)) return@launch
            val client = RelayClient(key, scope, holdReconnect = { inBackground })   // [#853]
            relays[key] = client
            client.start()
            scope.launch { client.messages.collect { onMessage(it, client) } }
            // 接続状態の変化を集約フローへ反映（レール/カラムのステータス表示用）。
            // [NIP-42/#16][#887] 切断時は AUTH の状態（チャレンジ・応答済み）を捨て、再接続で確実に再 AUTH する。
            //   （再接続時は RelayClient が activeReqs を自動で張り直すため購読は自己修復する）
            scope.launch {
                client.state.collect { st ->
                    // [#423] つながったら未送信を送り直す（間隔の制限つき。立て続けの再接続で暴発させない）。
                    if (st == RelayConnState.CONNECTED) retryUnsent()
                    withContext(relayDispatcher) {
                        if (st == RelayConnState.DISCONNECTED) authTracker.onDisconnected(key)
                        refreshRelayConns()
                    }
                }
            }
            // 新リレーが配信先に含まれる限定 REQ を張り直す。配信先を限定しない購読は、読み込みリレーと
            // カラムが掴んだ接続にだけ張り直す（[#1084] ヒントやインデクサへの一時接続には張らない）。
            val unlimited = servesUnlimited(key)
            if (unlimited) unlimitedServed += key
            activeSubs.forEach { (subId, filters) ->
                if (RelayRouting.replaysOnConnect(key, subTargets[subId], unlimited)) client.subscribe(subId, *filters.toTypedArray())
            }
        }
    }

    /**
     * [#1084] 配信先を限定しない購読を張り直してあるリレー（読み込みリレー・カラムが掴んだ接続）。
     * 一時接続としてつないだあとで読み込みリレーになった・カラムに掴まれたリレーへ、張り直しを 1 度だけ補うために覚える。
     * relayDispatcher 上でだけ触る。
     */
    private val unlimitedServed = mutableSetOf<String>()

    /** [#1084] [RelayRouting.servesUnlimited]（relayDispatcher 上で呼ぶ）。 */
    private fun servesUnlimited(url: String): Boolean =
        RelayRouting.servesUnlimited(url, listRelays, transientPins.filterValues { it.isNotEmpty() }.keys)

    /**
     * [#1084] つないだあとで読み込みリレーになった・カラムに掴まれたリレーへ、配信先を限定しない購読を張る
     * （つないだ時点では一時接続だったので、まだ張っていない）。relayDispatcher 上で呼ぶ。
     */
    private fun serveUnlimitedIfNeeded(url: String) {
        val client = relays[url] ?: return
        if (url in unlimitedServed || !servesUnlimited(url)) return
        unlimitedServed += url
        activeSubs.forEach { (subId, filters) ->
            if (subTargets[subId] == null) client.subscribe(subId, *filters.toTypedArray())
        }
    }

    // ---- リレー接続ステータス（UI 表示用・モノクロ ●/◑/○）----
    private val _relayConns = MutableStateFlow<List<RelayConn>>(emptyList())
    /** 各リレーの接続状態（url 昇順）。レール集約インジケータ/カラムヘッダが購読する。 */
    fun relayConnFlow(): StateFlow<List<RelayConn>> = _relayConns.asStateFlow()

    // [#358] バックグラウンド滞在で全リレーを一時停止するジョブ。フォアグラウンド復帰でキャンセル。
    private var bgPauseJob: Job? = null
    // [#853] 裏にいるか（onBackground から onForeground まで）。裏で切れたリレーは前面に戻るまで再接続しない。
    @kotlin.concurrent.Volatile private var inBackground = false

    /**
     * アプリがフォアグラウンド復帰したときに呼ぶ。バックオフ待機中のリレーを即再接続させる。
     * （バックグラウンドで OS がソケットを切ると最大30秒のバックオフに入るため、復帰時に短縮する）
     * [#358] バックグラウンドで一時停止([onBackground])したリレーもここで再開する。
     */
    fun onForeground() {
        inBackground = false   // [#853] wake より先に下ろす（裏で止めていた再接続を wake で 1 回だけ起こす）
        bgPauseJob?.cancel()
        bgPauseJob = null
        readerInstance?.onAppForeground()   // [#948]
        scope.launch(relayDispatcher) {
            relays.values.forEach {
                it.start()   // pause 済みなら再開（購読中の REQ は接続時に自動で張り直される）。未 pause なら no-op
                it.wake()    // バックオフ待機中・[#849] ぶら下がった接続試行中なら即リトライ（後退も 1 秒へ戻る）
            }
        }
        // [#886] 署名（NIP-46）とウォレット（NWC）の中継リレーも同じく再開する（以前は対象外で、裏でも繋ぎ続けていた）。
        Nip46Manager.onForeground()
        NwcManager.onForeground()
        retryUnsent()   // [#423] 未送信を送り直す
    }

    /**
     * [#358] アプリがバックグラウンドへ移ったときに呼ぶ。[delayMs] 経過後に全リレー接続を
     * 一時停止し、グローバルTL・検索などのストリームの垂れ流しを止める（モバイル通信量対策）。
     * 復帰([onForeground])で即座に再接続・購読復元される。5分は「アプリ切替や割り込みでは
     * 切らず、置きっぱなしだけを止める」ための猶予。
     */
    fun onBackground(delayMs: Long = BG_PAUSE_DELAY_MS) {
        inBackground = true   // [#853] 切れなければ 5 分は繋いだまま。切れたら前面に戻るまで繋ぎ直さない
        readerInstance?.onAppBackground()   // [#948] 読み上げのエンジンは読み上げ側の猶予で片付ける
        bgPauseJob?.cancel()
        bgPauseJob = scope.launch {
            delay(delayMs)
            withContext(relayDispatcher) {
                relays.values.forEach { it.pause() }
                // [#364] モニタ表示用の記録（切断が実際に発火しているかの確証に使う）。
                bgPausedCount++
                lastBgPausedAtSec = currentUnixTime()
            }
            Nip46Manager.onBackground()   // [#886]
            NwcManager.onBackground()
        }
    }

    // [#364] バックグラウンド一時停止の実績（セッション内・モニタ表示用）。
    private var bgPausedCount = 0
    private var lastBgPausedAtSec = 0L

    /** [#364] 接続・通信量・購読のスナップショット（開発者モードのモニタが定期取得する）。 */
    suspend fun connMonitorSnapshot(): ConnMonitorSnapshot = withContext(relayDispatcher) {
        ConnMonitorSnapshot(
            tier = _networkTier.value,
            bgPausedCount = bgPausedCount,
            lastBgPausedAtSec = lastBgPausedAtSec,
            relays = relays.entries.map { (url, c) -> c.trafficSnapshot().copy(auth = authTracker.describe(url)) },
            reqs = activeSubs.map { (id, filters) -> ActiveReqUi(id, subTargets[id]?.toList(), filters) }
                .sortedBy { it.subId },
        )
    }

    /**
     * [#14] 既存のリレー接続を破棄して即再接続し、購読中の REQ を張り直す（タイムライン再構築）。
     * Cmd+R 等から呼ぶ。各接続が切れて張り直るため、取りこぼしや詰まりをリセットできる。
     */
    fun reconnectAll() {
        scope.launch(relayDispatcher) { relays.values.forEach { it.forceReconnect() } }
    }

    /** relays の現在状態をスナップショットして集約フローへ流す（relayDispatcher 上で呼ぶ）。 */
    private fun refreshRelayConns() {
        // [store] オフライン（デモ描画）では、設定リストのリレーを接続中として出す（接続を作らないので 0/0 になるため）。
        if (offline) {
            _relayConns.value = listRelays.sorted().map { RelayConn(it, RelayConnState.CONNECTED) }
            return
        }
        // [#50] N/M と一覧は設定リスト(read 有効)のリレーだけを対象にする。
        // インデクサ/ヒント等の一時接続は「リストに無いリレー」なので除外（数えない・出さない）。
        _relayConns.value = relays.entries.filter { it.key in listRelays }.sortedBy { it.key }
            .map { RelayConn(it.key, it.value.state.value) }
    }

    /**
     * [#50] 一時接続（設定リストに無いインデクサ/ヒント接続）のうち、限定 REQ の配信先に
     * なっていない＝用が済んだものを閉じる。余剰接続の常駐（“リストに無いリレーが繋がったまま”）を防ぐ。
     * relayDispatcher 上で呼ぶこと。
     */
    private fun closeIdleTransientRelays() {
        val closable = RelayRouting.idleTransients(
            connected = relays.keys,
            listRelays = listRelays,
            targeted = subTargets.values.flatten().toSet(),
            pinned = transientPins.filterValues { it.isNotEmpty() }.keys,
        )
        if (closable.isEmpty()) return
        closable.forEach { url ->
            relays.remove(url)?.stop()
            hintRelays.remove(url)
            unlimitedServed.remove(url)
        }
        refreshRelayConns()
    }

    /**
     * [#50] 一時 REQ（インデクサへのプロフィール/DMリレー問い合わせ等）を一定時間後に閉じる。
     * REQ を CLOSE し、どの限定 REQ にも使われなくなった一時接続を切る（アイドルで閉じる）。
     */
    private fun scheduleTransientCleanup(subId: String, delayMs: Long = 20_000L) {
        scope.launch {
            delay(delayMs)
            withContext(relayDispatcher) {
                activeSubs.remove(subId)
                untrackSub(subId)
                // [#1084] CLOSE は REQ を送ったリレーにだけ送る（限定 REQ を、送っていない全リレーへ CLOSE していた）
                val targets = subTargets.remove(subId)
                relays.filterKeys { RelayRouting.sendsTo(it, targets) }.values.forEach { it.unsubscribe(subId) }
                closeIdleTransientRelays()
            }
        }
    }

    /** 全リレーへ購読（subId 上書き）。新規リレー接続時の張り直し用に記録する。 */
    private fun subscribeAll(subId: String, vararg filters: Filter) {
        val list = filters.toList()
        scope.launch(relayDispatcher) {
            activeSubs[subId] = list
            subTargets.remove(subId)  // 全リレー対象（限定なし）
            trackSub(subId, list, null)
            relays.values.forEach { it.subscribe(subId, *list.toTypedArray()) }
        }
    }

    /** subId ごとの配信先リレー限定（グローバルの複数リレー選択用）。未登録=全リレー。 */
    private val subTargets = mutableMapOf<String, Set<String>>()

    /**
     * [#1101] いま張っている購読（subId → フィルタと配信先）の写し。受信スレッド（[onMessage]）から読むために、
     * [activeSubs] / [subTargets] を書き換えるたびに差し替える（書くのは relayDispatcher 上だけ）。
     */
    private class SubSpec(val filters: List<Filter>, val targets: Set<String>?)
    @kotlin.concurrent.Volatile private var subSpecs: Map<String, SubSpec> = emptyMap()
    private fun trackSub(subId: String, filters: List<Filter>, targets: Set<String>?) {
        subSpecs = subSpecs + (subId to SubSpec(filters, targets))
    }
    private fun untrackSub(subId: String) { subSpecs = subSpecs - subId }

    /**
     * [#1101] 他人のイベントに書かれたリレーへつないでよいか。公開の `wss://` だけ（[RelayHints.isPublic]）。
     * `ws://` や localhost・プライベートアドレスを通すと、投稿を表示しただけで、見た人の端末から LAN 内の機器へ
     * 接続を出させられる（Android は平文を許可、iOS は ArbitraryLoads）。
     */
    /** [#1101] 自分の読み込みリレーか（受信スレッドやディスパッチャの外から見てよい）。 */
    private fun relayKnown(url: String): Boolean = url in listRelays

    private fun externalRelayAllowed(url: String): Boolean =
        if (allowLocalRelayHints) url.startsWith("wss://") || url.startsWith("ws://") else RelayHints.isPublic(url)

    /**
     * [#1101] [relayKey] から届いたイベントを取り込んでよいか。自分の読み込みリレー（自分で選んだリレー）は今までどおり。
     * それ以外（リレーヒント・インデクサ・アウトボックス・チャンネルなどで一時的につないだ先）からは、
     * **そのリレーへ送った購読**の id が付いていて、**そのフィルタに合う**ものだけを取り込む。
     * つないだ先は何でも送ってこられるので、確かめないと、ids を 1 件頼んだだけの相手から自分宛ての kind:1059
     * （DM のスパム。外部署名なら復号の要求も通数ぶん飛ぶ）や無関係な投稿を流し込める。
     */
    private fun acceptsEventFrom(relayKey: String, subId: String, e: NostrEvent): Boolean {
        if (relayKey in listRelays) return true
        val spec = subSpecs[subId] ?: return false
        if (!RelayRouting.sendsTo(relayKey, spec.targets)) return false
        return FilterMatch.matchesAny(spec.filters, e)
    }

    /**
     * 指定リレーだけへ購読（未接続なら接続する）。[targets] が空なら全リレーへ。
     * REQ の配信先のみを絞る簡易版（DB 読み出しは全リレー混在のまま）。
     */
    private fun subscribeTargeted(subId: String, targets: Set<String>, vararg filters: Filter) {
        val norm = targets.map { normalizeRelayUrl(it) }.filter { it.isNotBlank() }.toSet()
        if (norm.isEmpty()) { subscribeAll(subId, *filters); return }
        val list = filters.toList()
        scope.launch(relayDispatcher) {
            activeSubs[subId] = list
            subTargets[subId] = norm
            trackSub(subId, list, norm)
            norm.forEach { ensureRelay(it) }  // 選択リレーへ接続保証
            relays.filterKeys { it in norm }.values.forEach { it.subscribe(subId, *list.toTypedArray()) }
        }
    }

    /**
     * 自分の読み込みリレーだけへ張る購読の subId（カラムのタイムライン用。Web の `ctx.relays` と同じ送り先）。
     * relayDispatcher 上でだけ触る。
     */
    private val readSubs = mutableSetOf<String>()

    /**
     * カラムのタイムラインの購読。**自分の読み込みリレーだけ**へ張る（Web と同じ）。
     * [subscribeAll] は接続中の全リレー（検索用・チャンネル・DM・アウトボックス・インデクサなど一時的に繋いだものも含む）へ
     * 張り、後から繋いだリレーにも張り直すため、拾う範囲が使い方で変わって Web と件数がずれていた。
     * 読み込みリレーが変わったら [retargetReadSubs] が張り替える。読み込みリレーがまだ分からない間（起動直後）は張らず、
     * 分かった時点で張る（全リレーへは広げない）。
     */
    private fun subscribeRead(subId: String, vararg filters: Filter) {
        val list = filters.toList()
        scope.launch(relayDispatcher) {
            val targets = listRelays
            activeSubs[subId] = list
            subTargets[subId] = targets
            trackSub(subId, list, targets)
            readSubs += subId
            relays.filterKeys { it in targets }.values.forEach { it.subscribe(subId, *list.toTypedArray()) }
        }
    }

    /** 読み込みリレーが変わったとき（relayDispatcher 上）。外れたリレーでは CLOSE し、加わったリレーへ REQ を送る。 */
    private fun retargetReadSubs(read: Set<String>) {
        // [#1085] 加わったリレーには差分のフィルタしか届かないので、次は全件を聞き直す
        if (readSubs.any { subTargets[it].orEmpty() != read }) zapRequests.clear()
        readSubs.forEach { subId ->
            val filters = activeSubs[subId] ?: return@forEach
            val old = subTargets[subId].orEmpty()
            if (old == read) return@forEach
            subTargets[subId] = read
            trackSub(subId, filters, read)
            val (close, open) = RelayRouting.retarget(old, read)
            close.forEach { relays[it]?.unsubscribe(subId) }
            coverageSubs.value[subId]?.let { sub ->   // [#955] 外れたリレーは下限の計算に残さない
                close.forEach { coverageSignals.trySend(CoverageSignal.DropRelay(sub.columnId, normalizeRelayUrl(it))) }
            }
            open.forEach { url -> relays[url]?.subscribe(subId, *filters.toTypedArray()) }
        }
    }

    /**
     * [#885] 開いているカラムが掴んでいる一時接続（url → 掴んでいる購読 id）。チャンネルの content.relays は
     * 限定 REQ ではなく全リレー向けの REQ で読むので [subTargets] に出ない。カラムを閉じる（[unsubscribeAll]）まで閉じない。
     * relayDispatcher 上でだけ触る。
     */
    private val transientPins = mutableMapOf<String, MutableSet<String>>()

    private fun unsubscribeAll(subId: String) {
        scope.launch(relayDispatcher) {
            activeSubs.remove(subId)
            subTargets.remove(subId)
            untrackSub(subId)
            readSubs.remove(subId)
            zapRequests.remove(subId)   // [#1085] 張り直すときは全件から
            relays.values.forEach { it.unsubscribe(subId) }
            // [#885] この購読が掴んでいた一時接続を放し、用済みの一時接続（インデクサ・ヒント）を閉じる。
            // 以前は REQ だけ閉じて接続を残していたため、起動時に繋いだインデクサ（nos.lol など）が
            // セッション中ずっと繋がったまま（切れても再接続し続ける）だった。
            transientPins.values.forEach { it.remove(subId) }
            transientPins.entries.removeAll { it.value.isEmpty() }
            closeIdleTransientRelays()
        }
    }

    // ---- リレー設定（NIP-65 / 手動）: Settings から編集する明示的な置き場 ----

    /** DB に保存されたリレー一覧（Inbox/Outbox + source）。Settings はこれを表示・編集する。 */
    fun relaysFlow(): Flow<List<app.nostrdeck.db.Relay>> =
        q.allRelays().asFlow().mapToList(Dispatchers.Default)

    /** リレーを手動追加（read/write 既定 true）。 */
    fun addRelay(url: String) {
        val u = normalizeRelayUrl(url)
        if (u.isBlank()) return
        q.upsertRelay(u, 1, 1, "manual")
        ensureRelay(u)
    }

    /** リレーを設定から外す（次回起動で接続対象から除外。現セッションの接続は維持）。 */
    fun removeRelay(url: String) {
        val u = normalizeRelayUrl(url)
        q.deleteRelay(u)
        // 購読接続中なら閉じる（write 専用は元から接続していないので無害）。
        scope.launch(relayDispatcher) {
            relays.remove(u)?.let { it.stop(); unlimitedServed.remove(u); refreshRelayConns() }
        }
    }

    /**
     * Settings の Read/Write チェック切替。DB の read/write を更新し、接続を追従させる。
     *  - read=true へ  : 未接続なら購読接続する（Inbox として読む）。
     *  - read=false へ : 購読接続を閉じる（write 専用は配信時のみ一時接続）。
     * write は配信先の選別に使うだけで、ここでは接続を張らない（NIP-65 outbox）。
     */
    fun setRelayReadWrite(url: String, read: Boolean, write: Boolean) {
        val u = normalizeRelayUrl(url)
        q.setRelayReadWrite(if (read) 1 else 0, if (write) 1 else 0, u)
        scope.launch(relayDispatcher) {
            if (read) {
                if (!relays.containsKey(u)) ensureRelay(u)
            } else {
                relays.remove(u)?.let { it.stop(); unlimitedServed.remove(u); refreshRelayConns() }
            }
        }
    }

    /**
     * 現在のリレー設定（DB）を kind:10002（NIP-65）として署名・配信する。
     * `r` タグは read+write=マーカー無し / read のみ="read" / write のみ="write"。
     * 配信先は [publishTargets]（write リレー ∪ 接続中リレー）。Settings の「保存して公開」から呼ぶ。
     * 返り値は配信できたか（署名鍵が無い等で失敗したら false）。
     */
    suspend fun publishRelayList(): Boolean {
        // [#478] 設定のリレー表は受け取った 10002 で置き換わる。保存時点の版より新しい版がリレーにあれば発行しない
        // （他の端末で変えたリレーリストを消さない。取り直した版は取り込み経路でリレー表に反映される）。
        val basedOnAt = relayListRep.at
        val r = refreshOwn(10002) { relayListRep.at } as? OwnRefetch.Result.Reached ?: return false
        if (OwnRefetch.isStale(r.latest, basedOnAt)) { ownListErrors.tryEmit(OwnListError.STALE); return false }
        val rows = q.allRelays().executeAsList()
        val tags = rows.mapNotNull { r ->
            val read = r.read != 0L
            val write = r.write != 0L
            when {
                read && write -> listOf("r", r.url)
                read -> listOf("r", r.url, "read")
                write -> listOf("r", r.url, "write")
                else -> null  // read/write 両方オフのリレーは公開リストに出さない
            }
        }
        return runCatching {
            val signed = publishSigned(UnsignedEvent(kind = 10002, content = "", tags = tags))
            // 自分の最新版として記録し、購読エコーで古い扱いされないようにする。
            relayListRep.commit(tags, signed.createdAt)
            // [#1109] 自分の発行のエコーは反映しない（同じ版）ので、ここで「公開した一覧に載っている行」に揃える。
            // 手で足した行のままにすると、ほかの端末でそのリレーを外しても消えず、次の公開で復活する。
            q.transaction {
                rows.filter { it.read != 0L || it.write != 0L }.forEach { q.upsertRelay(it.url, it.read, it.write, "nip65") }
                saveRelayListVersion()
                q.putSetting(RELAY_LIST_PRUNE_KEY, "")
            }
            true
        }.getOrElse { false }
    }

    /**
     * [#953] アカウント削除: 端末内のデータを消し、入れたばかりと同じ状態に戻す。
     * 鍵・外部署名・ウォレットの接続は呼び出し側が消す（ログアウトと同じ手順）。ここは DB と、それを読んだ手元の状態。
     * 前のアカウントの購読と、既定以外のリレーへの接続も閉じる（開いたままだと、消したそばから DM 等を取り込み直してしまう）。
     * DB の消去は KV の書き込み（[putSettingAsync]）と同じ [relayDispatcher] で行う（先に積まれた書き込みが消去の後に着地しないように）。
     * カラムは [defaultColumns]（初回と同じ既定）に戻し、画面にも反映する（[remoteDeckColumnsFlow]）。
     */
    suspend fun wipeLocalData(defaultColumns: List<ColumnSpec>) {
        wiping = true          // 鍵を捨てるのは呼ぶ側がこのあと。その間に届く DM を復号して、消した DB に書かないように
        identityGeneration++   // 復号中の DM を、消したあとに書かないように（[storeDm] の前で比べる）
        readerInstance?.stop()   // [#948] 消したアカウントのフィードを読み続けない（エンジンも捨てる）
        resetReactionFetches()
        resetZapRequests()   // [#1085]
        IDENTITY_SUBS.forEach { unsubscribeAll(it) }
        // ブックマーク・固定投稿の中身の購読（id は動的）も閉じる。開けたままだと消したアカウントの投稿を取り直してしまう
        withContext(relayDispatcher) { activeSubs.keys.filter { it == "bookmark_items" || it.startsWith("pins_") || it.startsWith("pinitems_") } }
            .forEach { unsubscribeAll(it) }
        ownLists.forEach { unsubscribeAll(it.subId) }
        unsubscribeAll("mute_global")
        myPubkey = null; myPubkeyFlow.value = null
        follows.value = emptyList(); followsAt = 0L; ownContacts = null; myProfileAt = 0L
        resetOwnLists()
        // ブックマーク・固定投稿も空に戻す（残すと、次のアカウントで最初に足したときに前のアカウントの分ごと発行してしまう）
        bookmarkList.reset(); pinnedList.reset(); pinsAtByAuthor.clear()
        pendingBlocks.value = emptySet()   // [#951] KV は下で消す。手元の分も捨てる
        legacyMutes.value = emptySet()     // [#965] 同上
        syncEventByD.value = emptyMap(); remoteUnknownColumns = emptyList()   // [#778]
        muteListAt = 0L; muteFlow.value = null
        muteOtherPublic = emptyList(); muteOtherPrivate = emptyList()
        processedWraps.clear(); processedLegacyDm.clear(); dmRelaysAtByAuthor.clear()
        contactsByAuthor.value = emptyMap(); statuses.value = emptyMap(); pinsByAuthor.value = emptyMap()
        dmRelaysByAuthor.value = emptyMap(); ogpCache.clear()
        withContext(relayDispatcher) {
            q.transaction {
                q.clearEvents(); q.clearTags(); q.clearEventRelays(); q.clearProfiles(); q.clearChannels(); q.clearPublishQueue(); q.clearDmSources()
                q.clearPinnedColumns(); q.clearAllRelays(); q.clearRelayStatus(); q.clearUsedHashtags()
                q.clearMediaServers(); q.clearSettings(); q.clearUsedEmojis(); q.clearCustomEmojis()
                q.clearDeletedEvents(); q.clearDeletedAddrs(); q.clearOgpCache()
                // 既定のリレーとアップロード先は、初回（[start]）と同じく入れ直す。
                bootstrapUrls.forEach { q.insertRelayIfAbsent(normalizeRelayUrl(it), 1, 1, "default") }
                DEFAULT_MEDIA_SERVERS.forEachIndexed { i, url -> q.insertMediaServerIfAbsent(url, 1, i.toLong(), UploadProtocol.NIP96.id) }
            }
            // 前のアカウントの NIP-65・手動・DM のリレーへの接続を切る（既定のリレーだけ残す）。
            val keep = bootstrapUrls.map { normalizeRelayUrl(it) }.toSet()
            relays.keys.filter { it !in keep }.forEach { url -> relays.remove(url)?.stop(); hintRelays.remove(url); unlimitedServed.remove(url) }
            refreshRelayConns()
        }
        resetFetchMemos()    // [#1102] 消した**あと**で捨てる
        loadLocalSettings()
        loadAuthPolicy()
        loadUnreadSeen()
        applySyncedColumns(defaultColumns)
    }

    /**
     * ログイン中の鍵が変わったとき（nsec 取り込み / 新規生成）に呼ぶ。
     * 旧アカウントに紐づく履歴・キャッシュ・フォロー/リレーリスト(NIP-65)を破棄し、
     * 新しい公開鍵で kind:3 / kind:10002 と各カラムを取り直す（=「全部飛ばして読み直し」）。
     * default/manual のリレー設定は残す。
     */
    fun reloadForNewIdentity() {
        readerInstance?.stop()   // [#948] 前のアカウントのフィードを読み続けない
        identityGeneration++     // [#1102] 前の鍵で復号中の DM を、切り替えたあとに書かない（[storeDm] の前で比べる）
        resetReactionFetches()
        resetZapRequests()
        scope.launch {
            // [#1102] 前のアカウント。ログアウトしてアプリを起動し直してから別のアカウントで入ると、手元の myPubkey は
            // 空なので、最後にログインしていた公開鍵の控え（KV）と比べる。
            val previous = myPubkey ?: q.getSetting(LAST_ACCOUNT_KEY).executeAsOneOrNull()?.ifBlank { null }
            val me = SignerProvider.current().publicKeyHex()
            myPubkey = me; myPubkeyFlow.value = me

            // [#1102] 前のアカウント用の購読を閉じる（自分宛ての DM・自分のリスト。新しい鍵の分は下で張り直す）。
            // DM リレー用（dm_inbox_relays / dm4_relays）は、新しいアカウントの kind:10050 が届いたときに張られる。
            // 閉じないと、前のアカウント宛ての REQ が前のアカウントの DM リレーへ出続ける。
            IDENTITY_SUBS.forEach { unsubscribeAll(it) }
            withContext(relayDispatcher) { activeSubs.keys.filter { it == "bookmark_items" || it.startsWith("pins_") || it.startsWith("pinitems_") } }
                .forEach { unsubscribeAll(it) }

            // 旧アカウント依存の解決済み状態をリセット。
            follows.value = emptyList(); followsAt = 0L; ownContacts = null; myProfileAt = 0L
            // [#1102] ブックマーク・固定投稿も空に戻す。残すと、新しいアカウントで 1 件足す・外すだけで、前のアカウントの
            // 中身（非公開分の content ごと）を新しい鍵で発行し、新しいアカウントのリストを上書きする（[wipeLocalData] と同じ）。
            bookmarkList.reset(); pinnedList.reset(); pinsAtByAuthor.clear()
            updateLegacyMutes { emptySet() }
            // [#1102] DM の処理済みの印も捨てる。下で kind:14 を消すので、残すと取り直した gift wrap / kind:4 を復号せず、
            // 同じアカウントに入り直したとき・署名方法を切り替えたときに DM が再起動まで出ない（[purgeCache] と同じ）。
            processedWraps.clear(); processedLegacyDm.clear()
            dmRelaysAtByAuthor.clear(); dmRelaysByAuthor.value = emptyMap()
            // [#1102] 別のアカウントに替わったら、端末に残した書きかけ・履歴・会話ごとの既読も捨てる（次の人に見せない）。
            if (previous != null && previous != me) clearAccountLocalState()
            if (previous != me) q.putSetting(LAST_ACCOUNT_KEY, me)
            yoSentAt.value = emptyMap()   // [#1024] 前のアカウントで送った Yo を「返しました」に数えない
            // [#396] 自分のリスト（10002/10030/30015）は State・at・KV ごと空に戻す（旧アカウントの版を見せない）。
            resetOwnLists()
            wiping = false
            // [#951] 前のアカウントで保存できていなかったブロックを、新しいアカウントのミュートリストに入れない。
            // 前のアカウントのミュートリストも捨てる（新しい鍵の分は mute_global の張り直しで届く）。
            updatePendingBlocks { emptySet() }
            muteListAt = 0L; muteFlow.value = null
            muteOtherPublic = emptyList(); muteOtherPrivate = emptyList()
            // [#374] 旧アカウントの 30078 スナップショットを新アカウントで見せないように。
            syncEventByD.value = emptyMap(); remoteUnknownColumns = emptyList()   // [#778]

            // 履歴・キャッシュを全消去（NIP-65 リレーも。default/manual は維持）。
            q.transaction {
                q.clearEvents()
                q.clearTags()
                q.clearEventRelays()   // [#1093]
                q.clearProfiles()
                q.clearChannels()
                q.clearPublishQueue()
                q.clearDmSources()   // [#969]
                q.clearNip65Relays()
                q.clearCustomEmojis()  // カスタム絵文字リストはアカウント別なので消す。
                // [#1102] 前のアカウントの NIP-65 を消して読み込みリレーが 1 つも無くなったら、既定のリレーを入れ直す。
                // 空のままだと購読が張られず、発行先も無く、再起動するまで何も読めない・送れない（受信した 10002 が
                // default の行を置き換えているので、NIP-65 を持つアカウントから替えると空になる）。
                if (RelayTable.needsBootstrap(q.allRelays().executeAsList().map { it.read != 0L })) {
                    bootstrapUrls.forEach { q.insertRelayIfAbsent(normalizeRelayUrl(it), 1, 1, "default") }
                }
            }
            // [#1102] profile / event を消した**あと**で、取得済みの記録を捨てる（消したものを取り直せるように）。
            // 消す前に捨てると、その間に聞いて届いた分が直後の消去で消え、新しい記録には「聞いた」と残って取り直されない。
            resetFetchMemos()

            restartAllCoverage()   // [#955]
            // 新しい鍵でフォロー(kind:3)と自分のリスト(10002/10030/30015)を取り直す。
            subscribeAll("contacts", ownContactsFilter(me))
            subscribeOwnLists(me)   // [#396]
            subscribeAll("pinnedlist", Filter(kinds = listOf(10001), authors = listOf(me), limit = 1))
            subscribeAll("bookmarklist", Filter(kinds = listOf(10003), authors = listOf(me), limit = 1))
            subscribeAll("dmrelays", Filter(kinds = listOf(10050), authors = listOf(me), limit = 1))
            subscribeRead("dm_inbox", Filter(kinds = listOf(1059), pTags = listOf(me)))   // [#970] 読み込みリレーだけ
            subscribeRead("dm4_in", Filter(kinds = listOf(4), pTags = listOf(me)))
            subscribeRead("dm4_out", Filter(kinds = listOf(4), authors = listOf(me)))
            subscribeRead("myreactions", Filter(kinds = listOf(7), authors = listOf(me), limit = 100))

            // 開いているカラムの REQ を張り直して取りこぼしを防ぐ（relayDispatcher で直列化）。
            withContext(relayDispatcher) {
                // 配信先を限定した購読（読み込みリレーだけ・検索・チャンネル等）は、その対象のリレーにだけ張り直す。
                activeSubs.forEach { (subId, filters) ->
                    val t = subTargets[subId]
                    relays.filterKeys { RelayRouting.sendsTo(it, t) }.values.forEach { it.subscribe(subId, *filters.toTypedArray()) }
                }
            }
        }
    }

    /**
     * [safety] ローカルキャッシュ（イベント/タグ/プロフィール/チャンネル/送信待ち）を強制消去して
     * 取り直す。鍵・リレー設定(default/manual/NIP-65)・使用ハッシュタグは保持する。
     * stale なプロフィール（後から追加した kind:0 の列が空のまま等）や、不要に溜まった
     * キャッシュを安全に掃除・リセットするための手動操作。
     */
    fun purgeCache() {
        resetReactionFetches()   // [#932]
        resetZapRequests()   // [#1085]
        restartAllCoverage()   // [#955] 張り直す購読の最初の取得から数え直す
        scope.launch {
            // 解決済みフォロー集合(in-memory)は保持。イベント/プロフィール等のキャッシュのみ全消去。
            q.transaction {
                q.clearEvents()
                q.clearTags()
                q.clearEventRelays()   // [#1093]
                q.clearProfiles()
                q.clearChannels()
                q.clearPublishQueue()
                q.clearDmSources()   // [#969]
            }
            resetFetchMemos()    // [#1102] 消した**あと**で捨てる（消したプロフィール・引用元を取り直せるように）
            // [#969] DM は張り直した購読で届く gift wrap / kind:4 を復号し直して保存し直す。処理済みの印を残すと
            // 同じ起動のあいだは復号されず、消した DM が開き直すまで戻らなかった。
            processedWraps.clear(); processedLegacyDm.clear()
            // 自分のフォロー(kind:3)・自分のリスト(10002/10030/30015)と開いているカラムを張り直して再構築。
            // [#396] 従来は emojilist だけ張り直していなかった（漏れ）。
            val me = myPubkey
            if (me != null) {
                subscribeAll("contacts", ownContactsFilter(me))
                subscribeOwnLists(me)
            }
            withContext(relayDispatcher) {
                // 配信先を限定した購読（読み込みリレーだけ・検索・チャンネル等）は、その対象のリレーにだけ張り直す。
                activeSubs.forEach { (subId, filters) ->
                    val t = subTargets[subId]
                    relays.filterKeys { RelayRouting.sendsTo(it, t) }.values.forEach { it.subscribe(subId, *filters.toTypedArray()) }
                }
            }
        }
    }

    // ---- ピン留めカラムの永続化（SSOT = pinned_column）----

    /**
     * 永続化済みのピン留めカラムを読み出す（起動時に DeckState の初期値へ）。
     * 壊れた行（未知の kind/renderer・不正 JSON）はスキップする。
     */
    fun loadPinnedColumns(): List<ColumnSpec> =
        q.pinnedColumns().executeAsList().mapNotNull { row ->
            runCatching {
                ColumnSpec(
                    id = row.id, title = row.title, subtitle = row.subtitle,
                    kind = ColumnKind.valueOf(row.kind),
                    renderer = ColumnRenderer.valueOf(row.renderer),
                    filter = json.decodeFromString(ReqFilter.serializer(), row.filter_json),
                    pinned = true, order = row.sort_order.toInt(),
                ).withHexProfileAuthors()   // [#578] 旧版で npub のまま保存された PROFILE を直す
            }.getOrNull()
        }

    /**
     * 現在のピン留めカラム集合を丸ごと保存する（全消し→並び順で再INSERT）。
     * 追加/固定/解除/並べ替えのたびに呼ぶ。順序は引数のリスト順。
     * [#374] リレー(kind:30078)への保存は自動では行わない（設定画面の「リレーへ保存」のみ）。
     */
    fun persistPinnedColumns(specs: List<ColumnSpec>) {
        persistPinnedLocal(specs)
    }

    private fun persistPinnedLocal(specs: List<ColumnSpec>) {
        q.transaction {
            q.clearPinnedColumns()
            specs.forEachIndexed { i, s ->
                q.pinColumn(
                    s.id, s.title, s.subtitle, s.kind.name, s.renderer.name,
                    json.encodeToString(ReqFilter.serializer(), s.filter), i.toLong(),
                )
            }
        }
    }

    // ---- [#374] リレー同期（NIP-78 kind:30078 の手動保存/読み込み）----
    //
    // #122 の「常時購読 + 確認UIなしの単純LWW」は廃止し、明示操作だけで動くフローに置き換えた。
    //  - 保存: 設定画面の「リレーへ保存」で、設定スナップショット（d=SETTINGS_SYNC_D）と
    //    カラム構成（d=DECK_COLUMNS_D）の2イベントを発行する。自動発行はしない。
    //  - 読み込み: 「リレーから読み込む」で一時REQにより最新1件ずつ取得し、UI 側で
    //    ローカル現在値との差分を確認 → チェックした項目だけ適用する。常時購読はしない。

    // content の形（DeckColumnDto）と読み書きは SettingsSync.kt（[decodeDeckColumnsContent] / [encodeDeckColumnsContent]）。

    // 適用したカラム構成。App が collect して DeckState へ反映する（UI 反映の既存経路）。
    private val remoteColumnsFlow = MutableSharedFlow<List<ColumnSpec>>(replay = 1)
    fun remoteDeckColumnsFlow(): SharedFlow<List<ColumnSpec>> = remoteColumnsFlow

    // 受信/発行した自分の 30078 スナップショット（d タグ → 最新イベント）。in-memory のみ。
    private val syncEventByD = MutableStateFlow<Map<String, NostrEvent>>(emptyMap())
    private var syncFetchSeq = 0
    // [#778] 最後に読み込んだカラム構成のうち、このビルドが知らない種別の行（表示しない）。保存のとき元の位置へ書き戻す。
    private var remoteUnknownColumns: List<UnknownDeckColumn> = emptyList()

    /** リレーから取得した同期スナップショット。null のフィールド = リレーに未保存。 */
    data class RelaySyncSnapshot(
        val settings: Map<String, String>?,
        val columns: List<ColumnSpec>?,
    )

    /**
     * ingest から: 自分の 30078（対象 d タグ）を新しい版だけメモリへ控える。
     * ここでは適用しない（適用は差分確認 UI でユーザーが選んだ項目のみ）。
     */
    private fun captureSyncEvent(e: NostrEvent) {
        if (e.pubkey != myPubkey) return
        val d = e.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: return
        if (d != DECK_COLUMNS_D && d != SETTINGS_SYNC_D) return
        val prev = syncEventByD.value[d]
        if (prev != null && prev.createdAt >= e.createdAt) return
        syncEventByD.value = syncEventByD.value + (d to e)
    }

    /**
     * 自分の 30078（設定 + カラム構成）を一時REQで取得する（手動ロード）。
     * 両方揃うか [timeoutMs] で打ち切り。未ログインなら null。
     */
    suspend fun fetchRelaySync(timeoutMs: Long = 6_000): RelaySyncSnapshot? {
        val me = myPubkey ?: return null
        val subId = "syncfetch-${syncFetchSeq++}"
        subscribeAll(
            subId,
            Filter(kinds = listOf(30078), authors = listOf(me), dTags = listOf(SETTINGS_SYNC_D), limit = 1),
            Filter(kinds = listOf(30078), authors = listOf(me), dTags = listOf(DECK_COLUMNS_D), limit = 1),
        )
        withTimeoutOrNull(timeoutMs) {
            while (syncEventByD.value[SETTINGS_SYNC_D] == null || syncEventByD.value[DECK_COLUMNS_D] == null) {
                delay(200)
            }
        }
        unsubscribeAll(subId)
        val settings = syncEventByD.value[SETTINGS_SYNC_D]?.let { e ->
            runCatching { json.decodeFromString(SettingsSyncPayload.serializer(), e.content).settings }.getOrNull()
        }
        val decoded = syncEventByD.value[DECK_COLUMNS_D]?.let { decodeDeckColumnsContent(it.content) }
        remoteUnknownColumns = decoded?.unknown.orEmpty()   // [#778] 読み込み直したら入れ替える
        return RelaySyncSnapshot(settings, decoded?.columns)
    }

    /** ホワイトリスト設定の現在値スナップショット（正規化済み文字列）。差分計算・発行に使う。 */
    fun currentSyncSettings(): Map<String, String> =
        SETTINGS_SYNC_WHITELIST.associate { it.key to it.read(this) }

    /** ホワイトリスト設定のスナップショットを kind:30078（d=SETTINGS_SYNC_D）として発行する。 */
    suspend fun publishSettingsSync(): Boolean = runCatching {
        val content = json.encodeToString(
            SettingsSyncPayload.serializer(),
            SettingsSyncPayload(version = 1, settings = currentSyncSettings()),
        )
        val signed = publishSigned(
            UnsignedEvent(kind = 30078, content = content, tags = listOf(listOf("d", SETTINGS_SYNC_D))),
        )
        captureSyncEvent(signed)   // 直後のロードで「差分なし」になるように控えも更新
        true
    }.getOrElse { println("Nostrism publishSettingsSync failed: $it"); false }

    /**
     * 現在のピン留めカラム構成を kind:30078（d=DECK_COLUMNS_D）として発行する。
     * [#778] 最後に読み込んだ版にあった知らない種別の行は、消さずに元の位置へそのまま書き戻す。
     */
    suspend fun publishDeckColumnsSync(): Boolean = runCatching {
        val content = encodeDeckColumnsContent(loadPinnedColumns().sortedBy { it.order }, remoteUnknownColumns)
        val signed = publishSigned(
            UnsignedEvent(kind = 30078, content = content, tags = listOf(listOf("d", DECK_COLUMNS_D))),
        )
        captureSyncEvent(signed)
        true
    }.getOrElse { println("Nostrism publishDeckColumnsSync failed: $it"); false }

    /**
     * 差分適用後のカラム構成を反映する（ローカル保存 + [remoteColumnsFlow] 経由で DeckState へ）。
     * 差分確認 UI で「適用」されたときだけ呼ばれる。
     */
    fun applySyncedColumns(specs: List<ColumnSpec>) {
        persistPinnedLocal(specs)
        scope.launch { remoteColumnsFlow.emit(specs) }
    }

    // ---- [#396] 自分のリストの共通操作（起動 / アカウント切替 / キャッシュ消去はこれを呼ぶだけ）----

    /** 自分の replaceable リスト（10002 / 10030 / 30015 / 10005）を購読する。 */
    private fun subscribeOwnLists(me: String) {
        ownLists.forEach { subscribeAll(it.subId, it.filter(me)) }
    }

    /** KV バックアップを復元する（リレーリストの版 / 絵文字リスト / ピン留め / 参加中のルーム）。 */
    private fun restoreOwnLists() {
        restoreRelayListVersion()   // [#1109] 反映済みの版の時刻を戻す（リレー表そのものは relay テーブルにある）
        emojiListRep.restore()
        restoreEmojiSets()       // [#1049]
        nicknamesRep.restore()   // [#1040]
        if (publicChatsRep.restore()) requestJoinedChannels()   // [#421]
        if (pinnedRep.restore()) {
            // [#393] 未発行のまま終了していた場合に備え、初回受信でローカルが新しければ1回だけ再発行する。
            pinnedRepublishArmed = pinnedRep.at > 0L
        }
    }

    /** アカウント切替: State・at・KV を空に戻し、ピン留めの未発行編集も捨てる。 */
    private fun resetOwnLists() {
        pinnedPublishJob?.cancel()
        pinnedRollback = null
        pinnedRepublishArmed = false
        nicknamesLockedAt = 0L   // [#1040]
        ownLists.forEach { it.reset() }
        putSettingAsync(RELAY_LIST_KEY, "")   // [#1109] リレーリストの版の控えも捨てる（前のアカウントの版と比べない）
        putSettingAsync(RELAY_LIST_PRUNE_KEY, "")
        // [#1049] 絵文字セットの控えもアカウント別（custom_emoji 表は呼び出し側が消す）。
        emojiSets.value = emptyMap()
        saveEmojiSets()
    }

    // ---- カラム = REQ ライフサイクル ----
    private val openColumns = mutableSetOf<String>()

    /**
     * [#388-review] 購読中カラム → 著者（少数著者のフィルタのみ）。プロフィール画面/カラムが
     * いま見ている著者の集合で、メモリ保持マップ（NIP-65）の上限退避から守る。
     */
    private val columnAuthors = mutableMapOf<String, List<String>>()

    /** 現在プロフィール系で購読中の著者集合（退避の保護対象）。 */
    private fun protectedAuthors(): Set<String> = columnAuthors.values.flatten().toSet()

    /**
     * [#388-review] 著者キーのメモリマップを上限まで縮める。投入順に古いものから捨てるが、
     * 購読中（表示中）の著者は飛ばす。全員が保護対象なら上限を超えたままにする（消える方が害）。
     */
    private fun <V> evictAuthors(map: MutableMap<String, V>, cap: Int, onEvict: (String) -> Unit = {}) {
        if (map.size <= cap) return
        val keep = protectedAuthors()
        val victims = map.keys.filter { it !in keep }.take(map.size - cap)
        victims.forEach { map.remove(it); onEvict(it) }
    }

    /** カラム表示時に購読開始（subId = columnId）。filter.relays 指定時はそのリレーだけへ配信。 */
    fun subscribeColumn(columnId: String, filter: ReqFilter) {
        if (!openColumns.add(columnId)) return
        // [#388-review] 少数著者（プロフィール系）の購読中は、その著者のメモリ保持情報
        // （NIP-65）を上限退避の対象から外す。表示中に消えないようにするため。
        if (filter.authors.isNotEmpty() && filter.authors.size <= 3) columnAuthors[columnId] = filter.authors
        columnLoadedState.value = columnLoadedState.value - columnId  // [#17] 再購読でロード中に戻す
        // [#17] EOSE が来ない/遅いリレーでも無限ロードにしない安全網（8秒でロード済み扱い）。
        scope.launch {
            delay(8000)
            if (columnId in openColumns) columnLoadedState.value = columnLoadedState.value + columnId
        }
        // [#135] 複合検索: 条件ごとの複数フィルタ（同一 REQ 内の複数フィルタ = OR）。
        // 単語条件を含むため NIP-50 対応リレーへ投げる（タグ/著者フィルタも同リレーで解決できる）。
        if (filter.words.isNotEmpty()) {
            clearCoverage(columnId)   // [#955]
            subscribeTargeted(columnId, SEARCH_RELAYS.toSet(), *filter.toSearchProtocols(limit = SEARCH_FETCH_LIMIT))
            return
        }
        // [#1036] フォロー中の人の投稿も出すカラム（「日本語」）: 指定リレーに無い投稿も届くよう、読み込みリレーにも
        // フォローの kind:1 を購読する。購読 id は本体と分ける（本体の遡り・取得範囲の計算に混ぜない）。
        if (filter.withFollows) {
            followingJobs[columnId] = scope.launch {
                follows.collect { authors ->
                    if (authors.isNotEmpty()) {
                        subscribeRead("$columnId~follows", Filter(kinds = listOf(1), authors = authors, limit = COLUMN_FETCH_LIMIT))
                    }
                }
            }
        }
        val proto = filter.toProtocol(limit = COLUMN_FETCH_LIMIT)
        if (filter.search.isNullOrBlank()) startCoverage(columnId, key = filter) else clearCoverage(columnId)   // [#955]
        when {
            // [#8] 検索カラムは NIP-50 対応リレーへ（接続中リレーが未対応でも結果を取れるように）。
            // [#210] 検索は取りこぼしが多いので取得上限を増やす（表示は feedBySearch 側で LIMIT）。
            !filter.search.isNullOrBlank() -> subscribeTargeted(columnId, SEARCH_RELAYS.toSet(), filter.toProtocol(limit = SEARCH_FETCH_LIMIT))
            filter.relays.isNotEmpty() -> subscribeTargeted(columnId, filter.relays.toSet(), proto)
            // [#209] プロフィール/指定npub（少数著者）は著者の書き込みリレー(NIP-65)からも取得（アウトボックス）。
            filter.authors.isNotEmpty() && filter.authors.size <= 3 -> subscribeAuthorOutbox(columnId, filter, proto)
            else -> subscribeRead(columnId, proto)
        }
    }

    /**
     * [#209] 少数著者フィード（プロフィール等）のアウトボックス購読。
     * まず自分のリレーで即購読し、並行して著者の kind:10002(NIP-65) を取得→その write リレーからも
     * 同じ投稿を購読する。著者が実際に使うリレーの投稿を拾えるので、自分の購読リレーに無い/古い分の
     * 取りこぼし（中間抜け）が減る。追加購読はカラム ID に紐づけ、カラム閉時にまとめて CLOSE する。
     */
    private fun subscribeAuthorOutbox(columnId: String, filter: ReqFilter, proto: Filter) {
        subscribeRead(columnId, proto)   // 自分の読み込みリレーで即購読
        // [#388-review] 10002 待ちのジョブをカラム id で記録し、unsubscribeColumn で取り消す。
        // これが無いと、閉じた後に最大10秒遅れて「~outbox」購読が張られて漏れる。
        outboxJobs.remove(columnId)?.cancel()
        outboxJobs[columnId] = scope.launch {
            // 著者の NIP-65 を indexer + 自分のリレーから取得。
            // [#254-profile] 旧実装の2つの穴を塞ぐ:
            //  1. 同じ subId で subscribeTargeted → subscribeAll を呼んでいたため、subscribeAll が
            //     subTargets を消してターゲット指定が壊れていた → subId を分離
            //  2. 固定 delay(4000) はインデクサへの新規接続(TLS+WS)が間に合わないと 10002 を
            //     取り逃し、write リレー不明のまま終了 → 到着をポーリングで待つ（最大10秒）
            val needs = filter.authors.filter { authorWriteRelays(it).isEmpty() }
            if (needs.isNotEmpty()) {
                val f = Filter(kinds = listOf(10002), authors = needs, limit = needs.size)
                subscribeTargeted("$columnId~relaylist", indexerRelays.toSet(), f)
                subscribeAll("$columnId~relaylist2", f)
                try {
                    withTimeoutOrNull(10_000) {
                        while (needs.any { authorWriteRelays(it).isEmpty() }) delay(500)
                    }
                } finally {
                    // キャンセル（カラム閉）でも一時 REQ を残さない。
                    unsubscribeAll("$columnId~relaylist")
                    unsubscribeAll("$columnId~relaylist2")
                }
            }
            // DB から write リレーを取り出し、著者の投稿を outbox リレーからも購読（自分の読み込みリレーにあるものは上で張った）。
            // [#1065] 以前は「接続中のリレー」（relays.keys）を除いていた。プロフィール名の取得などで一時的に繋いだリレーも
            // 外れるので、著者がそこに書いていても、自分の読み込みリレーでなければどちらの経路でも取りに行かなかった。
            val own = withContext(relayDispatcher) { listRelays }
            val writeRelays = RelayRouting.outboxTargets(filter.authors.flatMap { authorWriteRelays(it) }.map { normalizeRelayUrl(it) }, own)
            if (writeRelays.isNotEmpty() && columnId in openColumns) {
                val outboxId = "$columnId~outbox"
                columnLoadedState.update { it - outboxId }   // 前に開いたときの EOSE を数えない
                trackCoverageSub(outboxId, columnId)   // [#955]
                subscribeTargeted(outboxId, writeRelays, proto)
                // [#1065] 書き込み先リレーの最初の返事（EOSE）までは「取得中」として出す（[columnFetchingFlow]）。
                withTimeoutOrNull(OUTBOX_FETCH_WAIT_MS) { columnLoadedState.first { outboxId in it } }
            }
        }.also { job ->
            // [#1065] 待っているジョブごと持ち、終わったらそのジョブのときだけ外す（張り直しで次のジョブが入っていれば残す）。
            // outboxJobs（同期なしの map）は終わったスレッドから読まない。
            outboxPending.update { it + (columnId to job) }
            job.invokeOnCompletion { outboxPending.update { m -> if (m[columnId] === job) m - columnId else m } }
        }
    }

    /** [#1065] 書き込み先リレー（アウトボックス）の解決と最初の取得を待っているカラム（→ 待っているジョブ）。 */
    private val outboxPending = MutableStateFlow<Map<String, Job>>(emptyMap())

    /**
     * [#1065] カラムがまだ最初の取得中か（自分の読み込みリレーの EOSE 待ち、または著者の書き込み先リレーの解決・EOSE 待ち）。
     * 0 件のときに「投稿がありません」と「読み込み中」を分けるのと、取得中の細いバーに使う。
     */
    fun columnFetchingFlow(columnId: String): Flow<Boolean> =
        combine(columnLoadedState, outboxPending) { loaded, pending -> columnId !in loaded || columnId in pending.keys }
            .distinctUntilChanged()

    /**
     * [#209] 著者の kind:10002 から write リレー URL を取り出す。
     * [#254-profile] 旧実装は event テーブル（eventsByKindAuthor）を読んでいたが、ingest の
     * kind:10002 は captureNip65（メモリ）にのみ保存し event へは書かないため**常に空**で、
     * アウトボックス購読は導入時から一度も機能していなかった。captureNip65 と同じ置き場を読む。
     */
    private fun authorWriteRelays(pubkey: String): List<String> =
        nip65WriteByAuthor[pubkey].orEmpty()

    /**
     * [#135] キーワード・タグフィードの REQ フィルタ群。
     * 単語は NIP-50（1語=1フィルタ）・タグは #t（複数値=OR）で、同一 REQ 内の
     * 複数フィルタ = リレー側 OR として届く（単語とタグで REQ の仕組みが違うため分ける）。
     */
    private fun ReqFilter.toSearchProtocols(limit: Int): Array<Filter> = buildList {
        words.forEach { add(Filter(kinds = listOf(1), search = it, limit = limit)) }
        if (hashtags.isNotEmpty()) add(Filter(kinds = listOf(1), hashtags = hashtags, limit = limit))
    }.toTypedArray()

    // [#3] 過去方向の追い読み用の一発 REQ 連番。
    private var olderReqSeq = 0

    /**
     * [#3] 無限スクロール: [untilSec] より古いイベントを1回だけ取得する（過去へ継ぎ足し）。
     * カラムと同じ配信先へ until 付き REQ を投げ、少し待って CLOSE（sub を溜めない）。
     * 取り込まれた古いイベントは feedBy* クエリ(降順・上限)に載って表示される。
     */
    fun loadOlderColumn(columnId: String, filter: ReqFilter, untilSec: Long) {
        // [#1065] プロフィール（投稿 + リポスト）は手元の行数の上限も広げる（遡って取った分が上限で切れないように）。
        if (filter.isAuthorsWithReposts()) {
            authorRowLimits.update { m ->
                m + (filter to minOf(AUTHOR_ROWS_MAX, (m[filter] ?: AUTHOR_ROWS_INITIAL) + AUTHOR_ROWS_STEP))
            }
        }
        // [#955] 検索以外は、リレーごとに自分の境界から遡る（[untilSec] で全リレーに聞くと、取れた幅の差で歯抜けが出る）。
        if (filter.words.isEmpty() && filter.search.isNullOrBlank()) {
            pageOlder(columnId) { until -> filter.toProtocol(limit = COLUMN_FETCH_LIMIT).copy(until = until) }
            return
        }
        val proto = filter.toProtocol(limit = 100).copy(until = untilSec)
        val subId = "older-$columnId-${olderReqSeq++}"
        when {
            // [#135] 複合検索: 条件フィルタ群に until を付けて NIP-50 リレーへ。
            filter.words.isNotEmpty() -> subscribeTargeted(
                subId, SEARCH_RELAYS.toSet(),
                *filter.toSearchProtocols(limit = SEARCH_FETCH_LIMIT).map { it.copy(until = untilSec) }.toTypedArray(),
            )
            !filter.search.isNullOrBlank() -> subscribeTargeted(subId, SEARCH_RELAYS.toSet(), filter.toProtocol(limit = SEARCH_FETCH_LIMIT).copy(until = untilSec))
            filter.relays.isNotEmpty() -> subscribeTargeted(subId, filter.relays.toSet(), proto)
            else -> subscribeRead(subId, proto)
        }
        scope.launch { delay(6000); unsubscribeAll(subId); openColumns.remove(subId) }
    }

    /** [#955] フォロー中カラムの遡り（フォロー中 + 自分の投稿を、リレーごとに自分の境界から）。 */
    fun loadOlderFollowing(columnId: String) {
        val withMe = (follows.value + listOfNotNull(myPubkey)).distinct()
        if (withMe.isEmpty()) return
        pageOlder(columnId) { until ->
            Filter(kinds = FOLLOWING_KINDS, authors = withMe, limit = COLUMN_FETCH_LIMIT, until = until)
        }
    }

    // ---- [#955] リレーごとの取得範囲（遡ったタイムラインの歯抜けを防ぐ。[TimelineCoverage]） ----

    /** 購読がどのカラムのものか。[olderSeq] は遡りの要求なら [TimelineCoverage.OlderRequest.seq]、カラムの購読そのものなら null。 */
    private data class CoverageSub(val columnId: String, val olderSeq: Int? = null)

    /** 購読 id → [CoverageSub]。各リレーの受信（[onMessage]）から読むので、丸ごと差し替えて持つ。 */
    private val coverageSubs = MutableStateFlow<Map<String, CoverageSub>>(emptyMap())

    private sealed interface CoverageSignal {
        val columnId: String
        /** 数え始める。同じ条件（[key]）で張り直すだけなら、それまでの境界を引き継ぐ（[force] なら数え直す）。 */
        data class Start(override val columnId: String, val key: Any, val force: Boolean = false) : CoverageSignal
        /** DB の投稿を消したので、閉じているカラムの分も含めて境界をすべて捨てる。 */
        data object ForgetAll : CoverageSignal { override val columnId: String = "" }
        data class Received(override val columnId: String, val relay: String, val createdAt: Long, val older: Boolean) : CoverageSignal
        data class Eose(override val columnId: String, val relay: String, val olderSeq: Int?) : CoverageSignal
        /** 遡りの要求の時間切れ。[coverage] はその要求を出した数え手（張り直して別の数え手になっていたら無視する）。 */
        data class OlderTimeout(override val columnId: String, val relay: String, val seq: Int, val coverage: TimelineCoverage) : CoverageSignal
        data class DropRelay(override val columnId: String, val relay: String) : CoverageSignal
        /** 出している遡りの要求を取り下げる（カラムを閉じた・張り直した。返事はもう数えないので、時間切れで「応えない」扱いにしない）。 */
        data class CancelOlder(override val columnId: String) : CoverageSignal
        /** 数えるのをやめて境界も捨てる（単語・全文検索のカラムになった。検索は遡り方を変えないので下限を掛けない）。 */
        data class Clear(override val columnId: String) : CoverageSignal
    }

    /** 受信・EOSE・購読の開始と終わりを、届いた順に 1 本で数える（[coverages] は [coverageDispatcher] 上でだけ触る）。 */
    private val coverageSignals = Channel<CoverageSignal>(Channel.UNLIMITED)
    @OptIn(ExperimentalCoroutinesApi::class)
    private val coverageDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val coverages = mutableMapOf<String, TimelineCoverage>()
    /** [coverages] を数え始めたときの条件（フィルタ・フォロー）。同じなら張り直しでも引き継ぐ。 */
    private val coverageKeys = mutableMapOf<String, Any>()
    /** [#962] カラム id → 遡りの要求のフィルタ（最後の [pageOlder] のもの）。下限に追いつくまで続けて聞くときに使う。 */
    private val olderFilters = mutableMapOf<String, (until: Long) -> Filter>()

    /** カラム id → 画面に並べてよい下限（created_at）。無いカラムは下限なし。 */
    private val floorsState = MutableStateFlow<Map<String, Long>>(emptyMap())
    fun timelineFloorFlow(): StateFlow<Map<String, Long>> = floorsState

    /**
     * カラムの購読（購読 id = カラムの id）を張る・張り直す前に呼ぶ。[key] はその購読の条件（フィルタ・フォローの一覧）。
     * 条件が同じなら、それまでの境界を引き継ぐ（スマホ表示でカラムを切り替えると張り直しになるが、遡って取った分は DB に残っている）。
     */
    private fun startCoverage(columnId: String, key: Any) {
        coverageSubs.update { m -> m.filterValues { it.columnId != columnId } + (columnId to CoverageSub(columnId)) }
        coverageSignals.trySend(CoverageSignal.CancelOlder(columnId))
        coverageSignals.trySend(CoverageSignal.Start(columnId, key))
    }

    /** 単語・全文検索のカラムになった（検索の購読は数えない。前の条件の下限が残らないよう捨てる）。 */
    private fun clearCoverage(columnId: String) {
        coverageSubs.update { m -> m.filterValues { it.columnId != columnId } }
        coverageSignals.trySend(CoverageSignal.Clear(columnId))
    }

    /** カラムに付随する購読（アウトボックスなど）も、そのカラムの取得範囲として数える。 */
    private fun trackCoverageSub(subId: String, columnId: String) {
        coverageSubs.update { m -> if (m[columnId] == null) m else m + (subId to CoverageSub(columnId)) }
    }

    /** カラムを閉じた（境界は残す。同じ条件で開き直したら引き継ぐ）。 */
    private fun stopCoverage(columnId: String) {
        coverageSubs.update { m -> m.filterValues { it.columnId != columnId } }
        coverageSignals.trySend(CoverageSignal.CancelOlder(columnId))
    }

    /** キャッシュを消して購読を張り直すとき（[purgeCache] / [reloadForNewIdentity]）。DB の投稿が消えるので、最初の取得から数え直す。 */
    private fun restartAllCoverage() {
        coverageSubs.update { m -> m.filterValues { it.olderSeq == null } }
        coverageSignals.trySend(CoverageSignal.ForgetAll)
        coverageSubs.value.values.map { it.columnId }.distinct().forEach { id ->
            coverageSignals.trySend(CoverageSignal.Start(id, key = Unit, force = true))
        }
    }

    private suspend fun runCoverage() {
        for (signal in coverageSignals) {
            if (signal is CoverageSignal.ForgetAll) {
                coverages.clear(); coverageKeys.clear(); olderFilters.clear(); floorsState.value = emptyMap()
                continue
            }
            val id = signal.columnId
            when (signal) {
                is CoverageSignal.ForgetAll -> Unit
                is CoverageSignal.Start -> if (signal.force || coverages[id] == null || coverageKeys[id] != signal.key) {
                    coverages[id] = TimelineCoverage(COLUMN_FETCH_LIMIT)
                    if (!signal.force) coverageKeys[id] = signal.key
                }
                is CoverageSignal.Received -> coverages[id]?.onEvent(signal.relay, signal.createdAt, signal.older)
                is CoverageSignal.Eose -> coverages[id]?.let { counted ->
                    // [#962] まだ下限より浅ければ、そのリレーにだけ続けて聞く（[TimelineCoverage.onEose]）
                    val next = counted.onEose(signal.relay, signal.olderSeq) ?: return@let
                    val filterAt = olderFilters[id] ?: return@let
                    requestOlder(id, counted, signal.relay, next, filterAt)
                }
                is CoverageSignal.OlderTimeout -> if (coverages[id] === signal.coverage) signal.coverage.onOlderTimeout(signal.relay, signal.seq)
                is CoverageSignal.DropRelay -> coverages[id]?.dropRelay(signal.relay)
                is CoverageSignal.CancelOlder -> coverages[id]?.cancelOlder()
                is CoverageSignal.Clear -> { coverages.remove(id); coverageKeys.remove(id); olderFilters.remove(id) }
            }
            val floor = coverages[id]?.floor()
            floorsState.update { m ->
                when {
                    m[id] == floor -> m
                    floor == null -> m - id
                    else -> m + (id to floor)
                }
            }
        }
    }

    /**
     * 遡る。下限の近くで止まっているリレーにだけ、それぞれの境界を until にして 1 リレーずつ聞く（[TimelineCoverage.olderRequests]）。
     * EOSE は数えるだけで、購読は [OLDER_TIMEOUT_MS] たってから閉じる。
     * [#962] 返事のあともまだ下限より浅いリレーには、[runCoverage] が続けて聞く（[TimelineCoverage.CATCH_UP_LIMIT] 回まで）。
     */
    private fun pageOlder(columnId: String, filterAt: (until: Long) -> Filter) {
        scope.launch(coverageDispatcher) {
            val counted = coverages[columnId] ?: return@launch
            olderFilters[columnId] = filterAt
            counted.olderRequests(currentUnixTime()).forEach { (relay, request) ->
                requestOlder(columnId, counted, relay, request, filterAt)
            }
        }
    }

    /** 1 リレーへ遡りの要求を出す（[coverageDispatcher] 上で呼ぶ）。購読は [OLDER_TIMEOUT_MS] たってから閉じる。 */
    private fun requestOlder(
        columnId: String,
        counted: TimelineCoverage,
        relay: String,
        request: TimelineCoverage.OlderRequest,
        filterAt: (until: Long) -> Filter,
    ) {
        val subId = "older-$columnId-${olderReqSeq++}"
        coverageSubs.update { it + (subId to CoverageSub(columnId, olderSeq = request.seq)) }
        subscribeTargeted(subId, setOf(relay), filterAt(request.until))
        scope.launch {
            delay(OLDER_TIMEOUT_MS)
            coverageSignals.trySend(CoverageSignal.OlderTimeout(columnId, relay, request.seq, counted))
            coverageSubs.update { it - subId }
            unsubscribeAll(subId)
        }
    }

    /** [#388-review] カラム id → アウトボックス解決ジョブ（subscribeAuthorOutbox）。閉じたら cancel。 */
    private val outboxJobs = mutableMapOf<String, Job>()

    /** カラム除去/オフスクリーン時に CLOSE。 */
    fun unsubscribeColumn(columnId: String) = closeColumn(columnId, zaps = true)

    /**
     * カラムの購読を閉じる。[zaps] = 表示中の投稿の Zap の受領の購読も閉じるか。
     * プルリフレッシュ（閉じてすぐ張り直す）では閉じない: Zap の購読を張り直すのは画面側で、表示中の先頭の投稿と件数が
     * 変わったときだけなので、ここで閉じると、新しい投稿が来ないカラムでは Zap の受領が届かなくなる。
     */
    private fun closeColumn(columnId: String, zaps: Boolean) {
        followingJobs.remove(columnId)?.cancel()
        notifJobs.remove(columnId)?.cancel()
        outboxJobs.remove(columnId)?.cancel()
        columnAuthors.remove(columnId)
        columnLoadedState.value = columnLoadedState.value - columnId  // [#17]
        stopCoverage(columnId)   // [#955]
        if (openColumns.remove(columnId)) unsubscribeAll(columnId)
        // [#209] アウトボックスの追加購読も CLOSE。
        unsubscribeAll("$columnId~outbox")
        unsubscribeAll("$columnId~relaylist")
        unsubscribeAll("$columnId~relaylist2")
        unsubscribeAll("$columnId~follows")   // [#1036]
        // [#1111] 表示中の投稿の Zap の受領の購読（[subscribeZaps] が `<columnId>_zaps` で張る）も閉じる。閉じる箇所が
        // 無く、カラムごと・開いたスレッドごとに 1 本ずつ残って、再接続のたびに張り直されていた。
        if (zaps) unsubscribeAll("${columnId}_zaps")
    }

    // ---- FOLLOWING（フォロー中）: 自分の kind:3 を authors にした購読/読み出し ----
    private val followingJobs = mutableMapOf<String, Job>()

    /**
     * フォロー中カラムの購読。フォロー集合が解決/更新されるたびに REQ を貼り直す
     * （authors = 自分のフォロー）。GLOBAL と違い「タイトル＝フォロー中」と中身が一致する。
     */
    fun subscribeFollowing(columnId: String) {
        if (!openColumns.add(columnId)) return
        // [#17][#254] 他カラム(subscribeColumn)と同じ安全網。EOSE が来ない/遅いリレーだけの状況でも
        // 「読み込み中」を出し続けない（8秒でロード済み扱い。キャッシュ表示はその間も生きている）。
        columnLoadedState.value = columnLoadedState.value - columnId
        scope.launch {
            delay(8000)
            if (columnId in openColumns) columnLoadedState.value = columnLoadedState.value + columnId
        }
        followingJobs[columnId] = scope.launch {
            follows.collect { authors ->
                // [M10] 自分の投稿もフォロー中タイムラインに出す（authors に自分を含める）。
                val withMe = (authors + listOfNotNull(myPubkey)).distinct()
                if (withMe.isNotEmpty()) {
                    // kind:1 本文 + kind:6/16 リポスト[M8-repost]（リアクション数は出さないので kind:7 は購読しない）。
                    // [#319] kind:5 削除リクエストも取る。これが無いと、別端末で消した自分の投稿が
                    // こちらに残り続ける（フォロー先が消したものも同じ）。件数は少なく負荷にならない。
                    // [#380] kind:1111 NIP-22 コメントも流す（ルート文脈の1行プレビュー付きで表示）。
                    // [#793] kind:42 パブリックチャットの発言も流す（「#チャンネル名 で発言」の1行付きで表示）。
                    startCoverage(columnId, key = withMe)   // [#955] フォローが変わったら数え直す
                    subscribeRead(columnId, Filter(kinds = FOLLOWING_KINDS, authors = withMe, limit = COLUMN_FETCH_LIMIT))
                }
            }
        }
    }

    /**
     * [#772] ステータスカラム（NIP-38）の購読。フォロー中 + 自分の general / music を、**自分の読み込みリレーだけ**に
     * 1 回で取り切る（置き換え可能で 1 人 2 件までなので過去読みしない。期限の無い何年も前のものは since で取りに行かない）。
     * Web と同じく読み込みリレーに限る（全リレー宛てだと、一時的に繋いだアウトボックス・チャンネル・DM のリレーにも
     * 広がって Web と件数がずれる。[subscribeRead]）。フォローや読み込みリレーが変わったら張り直す。
     */
    fun subscribeStatuses(columnId: String) {
        if (!openColumns.add(columnId)) return
        columnLoadedState.value = columnLoadedState.value - columnId
        scope.launch {
            delay(8000)
            if (columnId in openColumns) columnLoadedState.value = columnLoadedState.value + columnId
        }
        followingJobs[columnId] = scope.launch {
            follows.collect { authors ->
                val withMe = (authors + listOfNotNull(myPubkey)).distinct()
                if (withMe.isNotEmpty()) {
                    subscribeRead(
                        columnId,
                        Filter(
                            kinds = listOf(UserStatuses.KIND), authors = withMe,
                            dTags = UserStatuses.Type.entries.map { it.d },
                            since = currentUnixTime() - UserStatuses.MAX_AGE_SEC,
                            limit = UserStatuses.FETCH_LIMIT,
                        ),
                    )
                }
            }
        }
    }

    /** [#772] ステータスカラムのプルリフレッシュ（REQ を張り直す）。 */
    fun refreshStatuses(columnId: String) {
        closeColumn(columnId, zaps = false)
        subscribeStatuses(columnId)
    }

    /**
     * [#772] フォロー中 + 自分のステータス（1 人・1 種類につき最新の 1 件）。表示条件（空・期限切れ・古すぎる）は
     * 呼び出し側が今の時刻で見る（時間が経って切れたものを落とすため）。
     */
    fun statusesFlow(): Flow<List<NostrEvent>> =
        combine(statuses, follows) { all, authors ->
            val who = (authors + listOfNotNull(myPubkey)).toSet()
            all.values.filter { it.pubkey in who }
        }.flowOn(Dispatchers.Default)

    /**
     * [#835] プロフィールのヘッダに出す本人のステータス（Web #821 の useProfileFeed と同じ）。general / music の最新版を
     * 自分の読み込みリレーと、本人の書き込みリレー（アウトボックス。自分の読み込みリレーに無いものだけ）から取る。
     * 本人の kind:10002 は一緒に張るプロフィールの購読（[subscribeAuthorOutbox] / [loadProfile]）が取りに行くので、
     * ここでは届くのを待つだけ（最大 10 秒）。[subId] はカラムの id と分けること（`"$columnId~status"`）。
     * 閉じるときは [unsubscribeColumn]（アウトボックスの追加購読と待ちのジョブもまとめて止まる）。
     */
    fun subscribeProfileStatuses(subId: String, pubkey: String) {
        if (!openColumns.add(subId)) return
        columnAuthors[subId] = listOf(pubkey)  // 表示中は本人の NIP-65 を退避させない
        val filter = Filter(
            kinds = listOf(UserStatuses.KIND), authors = listOf(pubkey),
            dTags = UserStatuses.Type.entries.map { it.d }, limit = UserStatuses.Type.entries.size,
        )
        subscribeRead(subId, filter)
        outboxJobs.remove(subId)?.cancel()
        outboxJobs[subId] = scope.launch {
            withTimeoutOrNull(10_000) { while (authorWriteRelays(pubkey).isEmpty()) delay(500) }
            val own = withContext(relayDispatcher) { listRelays }
            val targets = authorWriteRelays(pubkey).map { normalizeRelayUrl(it) }
                .filter { it.isNotBlank() && it !in own }.toSet()
            if (targets.isNotEmpty() && subId in openColumns) subscribeTargeted("$subId~outbox", targets, filter)
        }
    }

    /**
     * [#835] 本人のステータス（手元にある general / music の最新版。この順）。表示条件（空・期限切れ・古すぎる）は
     * 呼び出し側が今の時刻で見る（[statusesFlow] と同じ）。
     */
    fun statusesOfFlow(pubkey: String): Flow<List<NostrEvent>> =
        statuses.map { all -> UserStatuses.Type.entries.mapNotNull { all["$pubkey:${it.d}"] } }.distinctUntilChanged()

    /**
     * [#53] カラムのプルリフレッシュ: 今の REQ を破棄して張り直す（取りこぼし解消・最新化）。
     * ソケットは張り直さず、同一接続上で unsubscribe→subscribe する（用途は最新化なので十分）。
     * 再購読で columnLoadedState もロード中に戻り、DB Flow 経由でタイムラインが再構成される。
     */
    fun refreshColumn(columnId: String, filter: ReqFilter) {
        closeColumn(columnId, zaps = false)
        subscribeColumn(columnId, filter)
    }

    /** [#53] フォロー中カラムのプルリフレッシュ。本体＋混ぜ込む自分宛通知の REQ を張り直す。 */
    fun refreshFollowing(columnId: String) {
        closeColumn(columnId, zaps = false)
        closeColumn("home_notif", zaps = false)
        subscribeFollowing(columnId)
        subscribeNotifications("home_notif")
    }

    /** フォロー中フィード（フォロー集合の更新に追従。自分の投稿も含む）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun followingFeed(): Flow<List<NoteUi>> =
        // [#1061] 「フォロー中に出さない」にしたチャットが変わったら、発言の取り直しから組み直す。
        combine(follows, hiddenChatIds) { follows, hidden -> follows to hidden }.flatMapLatest { (follows, hiddenChannels) ->
            // [M10] 自分の投稿も表示するため authors に自分を含める。
            val authors = (follows + listOfNotNull(myPubkey)).distinct()
            if (authors.isEmpty()) flowOf(emptyList())
            else combine(
                // [M8-repost] kind:1 + kind:6/16 リポストを含めて取得し、表示用に展開する。
                // [#1122] フォローが多いと IN の変数が SQLite の上限を超えるので、分けて引く（LIMIT は SQL と同じ）。
                SqlInList.flow(authors, SqlInList.newestEvents(300)) { q.feedFollowingWithReposts(it, 0L).asFlow().mapToList(Dispatchers.Default) },
                // [#793] パブリックチャットの発言（kind:42）。件数の枠は投稿と別（Nostr.sq の feedFollowingChat）。
                SqlInList.flow(authors, SqlInList.newestEvents(100)) { q.feedFollowingChat(it, hiddenChannels).asFlow().mapToList(Dispatchers.Default) },
                profilesFlow,
                noteMetaFlow,  // [M10] 自分の♡/リポスト済み状態（ボタンのハイライト用）
                channelNamesFlow(),  // [#793] 発言先のチャンネル名（kind:40 が届けば組み直す）
            ) { rows, chatRows, profiles, meta, channelNames -> FollowingRows(rows, chatRows, profiles, meta, channelNames) }
                // conflate: 変換は重いので rapid な profiles/rows 更新は最新だけ処理して間引く。
                .conflate()
                .map { (rows, chatRows, profiles, meta, channelNames) ->
                    val byPubkey = profiles.associateBy { it.pubkey }
                    // [M8-repost] リポストは元ノートに展開。メタ（反応/数/自分の状態）を表示ノートに付与。
                    // [#61] 重複排除は「完全な同一エントリ」だけを畳む。元投稿は event.id、リポストの
                    // コピーは repostId で一意化 → 元 vs リポストは別々に残り、複数人のリポストも各々残る。
                    val notes = rows.mapNotNull { row -> toFollowingNoteUi(row, byPubkey)?.let { applyMeta(it, meta) } }
                    // [#793] 発言は投稿と同じ列に時刻順で混ぜる（並びはリポストと同じく「その行の時刻」）。
                    val chats = chatRows.mapNotNull { row -> toChatNoteUi(row, byPubkey, channelNames)?.let { applyMeta(it, meta) } }
                    (if (chats.isEmpty()) notes else (notes + chats).sortedByDescending { it.repostAt ?: it.event.createdAt })
                        .distinctBy { it.repostId ?: it.event.id }
                // 変換（eventById 解決・集約付与）は重いので Default に載せ、UI スレッドを塞がない（ANR 対策）。
                }.flowOn(Dispatchers.Default)
        }

    /** [#793] フォロー中フィードの材料（combine は5本までなので名前付きでまとめる）。 */
    private data class FollowingRows(
        val rows: List<Event>,
        val chatRows: List<Event>,
        val profiles: List<app.nostrdeck.db.Profile>,
        val meta: NoteMeta,
        val channelNames: Map<String, String>,
    )

    /**
     * [#793] チャンネル id → 名前（空の名前は除く）。発言のたびに進む最終活動時刻（touchChannelActivity）では
     * 中身が変わらないので distinctUntilChanged で止め、フィードを組み直さない。
     */
    private fun channelNamesFlow(): Flow<Map<String, String>> =
        q.channelNames().asFlow().mapToList(Dispatchers.Default)
            .map { rows -> rows.filter { it.name.isNotBlank() }.associate { it.id to it.name } }
            .distinctUntilChanged()

    /**
     * [#793] フォロー中のタイムラインに混ぜるパブリックチャットの発言（kind:42）。投稿と同じ NoteUi に、
     * 発言先のチャンネル（[NoteUi.chatChannel]）と返信元（[resolveReplyParent] の 42）を載せる。
     * チャンネルの分からない発言は出さない（開く先が無い）。名前が手元に無ければ kind:40 を id で取りに行く
     * （届けば ingest がチャンネル一覧に入れ、[channelNamesFlow] 経由で名前が出る）。
     */
    private fun toChatNoteUi(
        row: Event, byPubkey: Map<String, app.nostrdeck.db.Profile>, channelNames: Map<String, String>,
    ): NoteUi? {
        val tags = parseTags(row.tags_json)
        val channelId = Nip28.channelIdOf(tags) ?: return null
        val name = channelNames[channelId]
        if (name == null) requestEvent(channelId, listOfNotNull(Nip28.relayHintOf(tags, channelId)))
        val note = withQuoteAndReply(toNoteUi(row, byPubkey[row.pubkey]), row, byPubkey)
        return note.copy(
            chatChannel = app.nostrdeck.model.ChatChannelRef(channelId, name),
            // 返信の発言は投稿の返信と同じ種別表示（アクセント）にする。
            isReply = note.replyParent != null || Nip28.replyToOf(tags) != null,
        )
    }

    /**
     * 画面遷移（タブ切替・詳細表示）で都度フィードが空に戻る問題を避けるため、
     * フィードを共有ホット StateFlow にして「直近の値」を保持する。
     * WhileSubscribed(5s): 離脱しても 5 秒は上流を生かし、最後の値を再購読へ即返す。
     */
    private val feedSharing = SharingStarted.WhileSubscribed(5_000)

    /**
     * [M10] ホームタイムラインの混在フィード。フォロー中の投稿に、自分宛の
     * リアクション/リポスト通知をコンパクトに混ぜて新しい順に返す（nostter 風）。
     * 遷移で空に戻らないよう StateFlow にキャッシュ（[feedSharing]）。
     */
    private val followingMixedCache: StateFlow<List<FeedEntry>> by lazy {
        buildFollowingFeedMixed().stateIn(scope, feedSharing, emptyList())
    }
    fun followingFeedMixed(): StateFlow<List<FeedEntry>> = followingMixedCache

    private fun buildFollowingFeedMixed(): Flow<List<FeedEntry>> =
        combine(followingFeed(), notificationsFeed(), myReactionsFeed(), follows) { notes, notifs, myReactions, follows ->
            val followSet = follows.toSet()
            // 件数表示は不要。混ぜ込むのは「自分へのリアクション/リポスト」だけ
            //（リプライ/メンションは本文ノートとして既に流れるため重複させない）。
            val notices = notifs.filter { n ->
                when (n.kind) {
                    // [#1024] Yo は相手のプロフィールへのリアクション。リアクションと同じく出す。
                    NotificationKind.REACTION, NotificationKind.YO -> true
                    // リポスト/返信はフォロー中の人のものだと本文側で展開表示され重複するので、フォロー外のみ。
                    NotificationKind.REPOST -> n.actor.pubkey !in followSet
                    NotificationKind.REPLY, NotificationKind.MENTION -> n.actor.pubkey !in followSet
                    // [#419] DM 受信は相手がフォロー中かに関わらず出す（見逃すと困る種別）。
                    NotificationKind.DM -> true
                    else -> false
                }
            }
            // [#337] 以前は対象がフォロー中の本文として TL に流れている場合を除外していたが
            // （#83 の二重表示回避）、「フォロー中TLでリアクションしても何も出ない」ため
            // 自分の操作が確認できなかった。他者からのリアクション通知も同じく元投稿と
            // 併存するので、そちらに合わせて**常に出す**。
            val myRx = myReactions
            (notes.map { FeedEntry.Post(it) } + notices.map { FeedEntry.Notice(it) } + myRx)
                .sortedByDescending { it.sortAt }
        }.flowOn(Dispatchers.Default)

    /** [#12] ふぁぼ欄カラム用: 自分のリアクション＋宛先ノートのフィード（cache-first）。 */
    private val favsFeedCache: StateFlow<List<FeedEntry>> by lazy {
        myReactionsFeed().stateIn(scope, feedSharing, emptyList())
    }
    fun favsFeed(): StateFlow<List<FeedEntry>> = favsFeedCache

    /** [M16] 自分が付けた kind:7 リアクションと、その宛先ノートを TL エントリにする。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun myReactionsFeed(): Flow<List<FeedEntry>> = myPubkeyFlow.flatMapLatest { me ->
        if (me == null) flowOf(emptyList())
        else combine(
            q.myReactionsAll(me).asFlow().mapToList(Dispatchers.Default), profilesFlow, noteMetaFlow,
        ) { rows, profiles, meta ->
            val byPk = profiles.associateBy { it.pubkey }
            val now = currentUnixTime()
            rows.mapNotNull { r ->
                val rowTags = parseTags(r.tags_json)
                // [#1024] 自分が送った Yo。対象は相手のプロフィール（kind:0）で投稿ではないので「〇〇 さんに Yo」の行にする。
                val asEvent = NostrEvent(r.id, me, 7, r.created_at, r.content, rowTags)
                Yo.recipientOf(asEvent, now)?.let { to ->
                    if (to !in byPk) requestProfile(to)
                    return@mapNotNull FeedEntry.MyYo(r.id, profileFor(to, byPk), r.created_at, Yo.imageUrlOf(asEvent))
                }
                // プロフィール（kind:0）へのリアクションは、対象を投稿として出せない（event テーブルに無い）。取りにも行かない。
                if (Yo.reactsToProfile(rowTags)) return@mapNotNull null
                val targetId = r.target_id ?: return@mapNotNull null
                val targetRow = q.eventById(targetId).executeAsOneOrNull()
                if (targetRow == null) { requestEvent(targetId); return@mapNotNull null }  // 未取得なら取りに行く
                val target = applyMeta(withQuoteAndReply(toNoteUi(targetRow, byPk[targetRow.pubkey]), targetRow, byPk), meta)
                FeedEntry.MyReaction(normalizeReaction(r.content, rowTags), target, r.created_at)
            }
        }.flowOn(Dispatchers.Default)
    }

    /**
     * [#80] 上限付きの簡易 LRU（アクセス順）。フィードの StateFlow キャッシュは「直近の値」
     * ごと保持し続けるため、無制限だとプロフィール閲覧等でフィルタの数だけ NoteUi リストが
     * 溜まり続けて OOM に至る。上限超過時は最も古くアクセスされたものを捨てる
     * （捨てても再訪時に DB から再構築されるだけ。WhileSubscribed なので購読中の上流は
     * 参照を握る UI 側が生かしており、退避は表示に影響しない）。
     */
    private class LruCache<K, V>(private val cap: Int) {
        private val map = LinkedHashMap<K, V>()  // mutableMapOf と同じ挿入順。触れたら入れ直して末尾へ
        fun getOrPut(key: K, create: () -> V): V {
            map.remove(key)?.let { map[key] = it; return it }
            val v = create()
            map[key] = v
            if (map.size > cap) map.remove(map.keys.first())
            return v
        }
        /** 触れずに読む（順序は変えない）。 */
        operator fun get(key: K): V? = map[key]
        /** 入れ直して末尾へ（最近使ったものとして残す）。 */
        fun put(key: K, value: V) {
            map.remove(key)
            map[key] = value
            if (map.size > cap) map.remove(map.keys.first())
        }
    }

    /** カラムのフィルタに対応する DB フィードを NoteUi で返す（cache-first）。
     *  遷移で空に戻らないよう filter ごとに StateFlow をキャッシュ（[feedSharing]、上限つき #80）。 */
    private val columnFeedCache = LruCache<ReqFilter, StateFlow<List<NoteUi>>>(32)
    fun columnFeed(filter: ReqFilter): StateFlow<List<NoteUi>> =
        columnFeedCache.getOrPut(filter) {
            buildColumnFeed(filter).stateIn(scope, feedSharing, emptyList())
        }

    private fun buildColumnFeed(filter: ReqFilter): Flow<List<NoteUi>> =
        // combine は入力が変わる度に発火する。profilesFlow は kind:0 受信の度に流れるため、
        // 重い変換（200件×引用/返信の DB 解決）を毎回やると Default/SQLite が飽和して
        // ライブ更新が遅延する。conflate() で「最新だけ処理」して無駄な再構築を間引く（遅延は増えない）。
        combine(rowsFlow(filter), profilesFlow, noteMetaFlow) { rows, profiles, meta -> Triple(rows, profiles, meta) }
            .conflate()
            .map { (rows, profiles, meta) ->
                val byPubkey = profiles.associateBy { it.pubkey }
                // [#134] kind:6/16 の行（プロフィールの投稿+リポスト）も扱えるよう
                // フォロー中と同じ変換に統一する（kind:1 は従来と同じ経路に落ちる）。
                rows.mapNotNull { row ->
                    toFollowingNoteUi(row, byPubkey)?.let { applyMeta(it, meta) }
                }
            }.flowOn(Dispatchers.Default)

    // ---- NIP-28 パブリックチャット（kind:40/41 一覧 + kind:42 メッセージ） ----

    /** チャンネルごとのリレー（thread.nchan.vip の content.relays 由来）。購読/配信のヒント。 */
    private val channelRelays = mutableMapOf<String, List<String>>()

    /** チャンネル一覧（最終活動が新しい順）。DB キャッシュを流す（HTTP 取得は [refreshChannels]）。 */
    fun channelsFlow(): Flow<List<app.nostrdeck.model.Channel>> =
        q.channelsByActivity().asFlow().mapToList(Dispatchers.Default).map { rows ->
            rows.map { app.nostrdeck.model.Channel(it.id, it.name, it.about, it.picture_url) }
        }

    /**
     * チャンネル一覧を HTTP エンドポイント（運用中の thread.nchan.vip）から取得して DB へ upsert。
     * content(JSON) から name/about/picture/relays を展開し、relays は購読/配信ヒントに控える。
     */
    suspend fun refreshChannels() = withContext(Dispatchers.Default) {
        runCatching {
            val body = uploadHttp.get(CHANNELS_ENDPOINT).bodyAsText()
            val data = json.parseToJsonElement(body).jsonObject["data"]?.jsonArray ?: return@runCatching
            val parsed = data.mapNotNull { el ->
                val o = el.jsonObject
                val id = o["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val meta = o["content"]?.jsonPrimitive?.contentOrNull
                    ?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }
                val name = meta?.get("name")?.jsonPrimitive?.contentOrNull?.ifBlank { null }
                    ?: o["name"]?.jsonPrimitive?.contentOrNull ?: ""
                val about = meta?.get("about")?.jsonPrimitive?.contentOrNull ?: ""
                val picture = meta?.get("picture")?.jsonPrimitive?.contentOrNull?.ifBlank { null }
                val createdAt = o["created_at"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
                val lastAt = o["latest_update"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: createdAt
                val relays = meta?.get("relays")?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
                if (relays.isNotEmpty()) channelRelays[id] = relays
                ChannelRow(id, name, about, picture, createdAt, lastAt)
            }
            q.transaction {
                parsed.forEach { q.upsertChannel(it.id, it.name, it.about, it.picture, it.createdAt, it.lastAt) }
            }
        }
        Unit
    }

    private data class ChannelRow(
        val id: String, val name: String, val about: String,
        val picture: String?, val createdAt: Long, val lastAt: Long,
    )

    /**
     * [#793] 届いた kind:40（チャンネル作成）をチャンネル一覧（channel）へ入れる。フォロー中 TL の発言は
     * thread.nchan.vip の一覧に無いチャンネルのものもあり、名前を出すために id で取りに行く。
     * 一覧に名前つきで既にあれば触らない（HTTP 由来は kind:41 の編集を反映済みで、kind:40 の名前は古いことがある）。
     * 最終活動は既存の値を残し、無ければ作成時刻（以後の発言で touchChannelActivity が進める）。
     */
    private fun ingestChannelCreate(e: NostrEvent) {
        val meta = Nip28.channelMetaOf(e.content) ?: return
        val prev = q.channelById(e.id).executeAsOneOrNull()
        if (prev != null && prev.name.isNotBlank()) return
        q.upsertChannel(e.id, meta.name, meta.about, meta.picture, e.createdAt, prev?.last_message_at ?: e.createdAt)
    }

    /** チャンネルルーム表示時に購読開始（kind:42 #e=channelId）。チャンネルのリレーへも接続する。 */
    fun subscribeChannel(columnId: String, channelId: String) {
        if (!openColumns.add(columnId)) return
        connectChannelRelays(channelId, owner = columnId)
        subscribeAll(columnId, Filter(kinds = listOf(42), eTags = listOf(channelId), limit = 200))
    }

    /**
     * チャンネルの content.relays へ一時接続して REQ/EVENT が届くようにする（上限つき）。
     * [#885] [owner]（カラムの購読 id）が閉じるまで接続を掴む（[transientPins]）。
     */
    private fun connectChannelRelays(channelId: String, owner: String) {
        val urls = channelRelays[channelId] ?: return
        scope.launch(relayDispatcher) {
            for (raw in urls) {
                val url = normalizeRelayUrl(raw)
                // [#1101] チャンネルのリレーはチャンネルを作った人が書いたもの。つないである先か、公開の wss:// だけ
                if (!relays.containsKey(url) && !externalRelayAllowed(url)) continue
                transientPins.getOrPut(url) { mutableSetOf() }.add(owner)
                // [#1084] 一時接続としてつないであったリレーを掴んだら、限定しない購読（チャンネルの REQ など）を補う
                if (relays.containsKey(url)) { serveUnlimitedIfNeeded(url); continue }
                if (hintRelays.size >= HINT_RELAY_CAP) break
                if (hintRelays.add(url)) ensureRelay(url)
            }
        }
    }

    /**
     * このチャンネルの kind:42 メッセージへの kind:7 リアクションを対象別に集約（絵文字→件数）。
     * 対象を当該チャンネルのメッセージに限定（SQL 側）＝全 kind:7 の走査を避ける。
     */
    private fun channelReactionsFlow(channelId: String): Flow<Map<String, List<ReactionUi>>> =
        q.reactionsForChannel(channelId).asFlow().mapToList(Dispatchers.Default).map { rows ->
            rows.groupBy { it.note_id }.mapValues { (_, rs) ->
                rs.groupBy {
                    val r = normalizeReaction(it.content, parseTags(it.tags_json))
                    r.display to r.imageUrl
                }.map { (k, list) -> ReactionUi(k.first, k.first, list.size, k.second) }
                    .sortedByDescending { it.count }
            }
        }

    /** チャンネルの kind:42 メッセージを ChannelMessage（時系列昇順・連投まとめ・集約リアクション付き）で流す。 */
    private val channelFeedCache = LruCache<String, StateFlow<List<ChannelMessage>>>(12)  // 上限つき(#80)
    fun channelMessagesFeed(channelId: String): StateFlow<List<ChannelMessage>> =
        channelFeedCache.getOrPut(channelId) {
            combine(
                // クエリは新しい順（LIMIT を最新側から効かせる #110）。表示は昇順なので反転する。
                q.messagesByChannel(channelId, 300L).asFlow().mapToList(Dispatchers.Default)
                    .map { it.asReversed() },
                profilesFlow, myPubkeyFlow, channelReactionsFlow(channelId),
            ) { rows, profiles, me, reactions ->
                val byPk = profiles.associateBy { it.pubkey }
                rows.mapIndexed { i, row ->
                    val prev = rows.getOrNull(i - 1)
                    val prof = byPk[row.pubkey]
                    ChannelMessage(
                        // tags を保持（リプライ元 #e の解決に使う）。
                        event = NostrEvent(row.id, row.pubkey, row.kind.toInt(), row.created_at, row.content, parseTags(row.tags_json), row.sig),
                        author = Profile(
                            row.pubkey, prof?.name?.takeIf { it.isNotBlank() } ?: row.pubkey.take(10),
                            prof?.handle ?: "", prof?.picture_url, lud16 = prof?.lud16,
                        ).nick(),
                        isMine = row.pubkey == me,
                        continuation = prev != null && prev.pubkey == row.pubkey && row.created_at - prev.created_at < 300,
                        reactions = reactions[row.id].orEmpty(),
                    )
                }
            }.flowOn(Dispatchers.Default).stateIn(scope, feedSharing, emptyList())
        }

    /**
     * 表示中メッセージ群への kind:7 リアクションを購読（Slack 風集約表示のため）。id 群が変わるたび貼り直す。
     * [#1112] 聞いた id は差分だけ、加わった id だけ全件（[ReactionRequest]）。送り先は今までどおり全リレー
     * （発言の購読 [subscribeChannel] と同じ。チャンネルのリレーにしか無いリアクションを落とさないため）。
     */
    fun subscribeChannelReactions(subId: String, messageIds: List<String>) {
        if (messageIds.isEmpty()) return
        openColumns.add(subId)
        subscribeReactionsPlanned(subId, messageIds, listOf(7), readOnly = false)
    }

    /**
     * 指定チャンネルへ kind:42 メッセージを投稿（NIP-28）。ルート #e にチャンネルid を付ける。
     * [replyTo] があれば NIP-10 の返信（reply マーカー付き #e ＋ 相手 #p）も添える。
     * [#109] 通常投稿と同様、本文中の :shortcode: は NIP-30 emoji タグに、
     * nostr:npub… メンションは p タグにして送る。
     */
    /**
     * [#291] NIP-28 チャンネル作成（kind:40）。content は {name, about, picture} の JSON。
     * 一覧は thread.nchan.vip 由来のため、外部が拾うまで待たずに済むようローカルへ即 upsert し、
     * 返した id でそのままルームを開ける。
     */
    suspend fun createChannel(name: String, about: String, picture: String?): String? = runCatching {
        val content = buildJsonObject {
            put("name", name)
            put("about", about)
            if (!picture.isNullOrBlank()) put("picture", picture)
        }.toString()
        val signed = publishSigned(UnsignedEvent(kind = 40, content = content, tags = emptyList()))
        q.upsertChannel(signed.id, name, about, picture?.takeIf { it.isNotBlank() }, signed.createdAt, signed.createdAt)
        signed.id
    }.getOrNull()

    /**
     * [#291] チャンネル情報の編集（kind:41、e タグで kind:40 を指す）。
     * NIP-28 では作成者の最新 kind:41 を正とするのが通例のため、UI は自分が作成した
     * チャンネル（[myChannelIdsFlow]）にだけ編集導線を出す。
     */
    suspend fun updateChannel(channelId: String, name: String, about: String, picture: String?): Boolean = runCatching {
        val content = buildJsonObject {
            put("name", name)
            put("about", about)
            if (!picture.isNullOrBlank()) put("picture", picture)
        }.toString()
        publishSigned(UnsignedEvent(kind = 41, content = content, tags = listOf(listOf("e", channelId))))
        // last_message_at（一覧の並び順）は保持したまま名前等だけ更新する。
        val prev = q.channelById(channelId).executeAsOneOrNull()
        q.upsertChannel(
            channelId, name, about, picture?.takeIf { it.isNotBlank() },
            currentUnixTime(), prev?.last_message_at ?: 0L,
        )
        true
    }.getOrDefault(false)

    // ---- [#421] 参加中のパブリックチャット（NIP-51 kind:10005）----

    /** 参加中のチャンネル id（kind:10005 の e タグの順）。 */
    fun joinedChannelIdsFlow(): StateFlow<List<String>> = publicChatsRep.state

    private fun updatePublicChats(e: NostrEvent) {
        if (!publicChatsRep.accept(e, myPubkey)) return
        requestJoinedChannels()
    }

    /**
     * 参加中なのにチャンネル一覧（channel 表）に無いルームの kind:40 を id で取りに行く。thread.nchan.vip の
     * 一覧に無いルームもあるため。届けば取り込みが一覧に入れ（[ingestChannelCreate]）、名前と画像が出る。
     */
    private fun requestJoinedChannels() {
        val tags = publicChatsRep.tags
        PublicChatList.channelIds(tags).forEach { id ->
            if (q.channelById(id).executeAsOneOrNull() == null) {
                requestEvent(id, listOfNotNull(PublicChatList.relayHintOf(tags, id)))
            }
        }
    }

    /** [#421] チャット一覧を開いたときに、参加中で名前の分からないルームを取りに行く。 */
    suspend fun ensureJoinedChannels() = withContext(Dispatchers.Default) { requestJoinedChannels() }

    /** [#421] 参加・退出の結果。UNREACHABLE は App が共通のトーストで知らせる（[OwnListError.UNREACHABLE]）。 */
    enum class ChannelJoinResult { DONE, UNREACHABLE, FAILED }

    /**
     * [#421] ルームに参加する（[join] = true）／参加をやめる。
     * [#478] 最新版を取り直してから 1 件だけ当てて発行する（取れなければ発行しない。他の端末で参加したルームを
     * 消さないため）。取り直した結果、既に参加中（退出なら未参加）だったら発行せずに DONE。
     */
    suspend fun setChannelJoined(channelId: String, join: Boolean): ChannelJoinResult {
        val r = refreshOwn(PublicChatList.KIND) { publicChatsRep.at } as? OwnRefetch.Result.Reached
            ?: return ChannelJoinResult.UNREACHABLE
        val content = r.latest?.content.orEmpty()
        val next = if (join) {
            PublicChatList.join(publicChatsRep.tags, content, channelId, channelRelays[channelId]?.firstOrNull())
        } else {
            PublicChatList.leave(publicChatsRep.tags, content, channelId)
        } ?: return ChannelJoinResult.DONE
        return runCatching {
            val signed = publishSigned(next)
            // 自分の最新版として確定（State/at/KV）。購読のエコーで古い版に戻されないようにする。
            publicChatsRep.commit(next.tags, signed.createdAt)
            ChannelJoinResult.DONE
        }.getOrDefault(ChannelJoinResult.FAILED)
    }

    /** [#291] 自分が作成したチャンネル id（編集導線の出し分け用）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun myChannelIdsFlow(): Flow<Set<String>> =
        myPubkeyFlow.flatMapLatest { me ->
            if (me == null) flowOf(emptySet())
            else q.myChannelCreateIds(me).asFlow().mapToList(Dispatchers.Default).map { it.toSet() }
        }

    suspend fun publishChannelMessage(channelId: String, text: String, replyTo: NostrEvent? = null) {
        if (text.isBlank()) return
        val hint = channelRelays[channelId]?.firstOrNull().orEmpty()
        val tags = buildList {
            add(listOf("e", channelId, hint, "root"))
            if (replyTo != null) {
                add(listOf("e", replyTo.id, hint, "reply"))
                add(listOf("p", replyTo.pubkey, hint))
            }
            addAll(hashtagsIn(text).map { listOf("t", it) })
            addAll(emojiTagsIn(text))
            // メンション先へ p タグ（返信相手と重複したら付けない）。
            mentionPubkeysIn(text).forEach { pk ->
                if (pk != replyTo?.pubkey) add(listOf("p", pk))
            }
        }
        publishSigned(UnsignedEvent(kind = 42, content = text, tags = tags))
    }

    // ---- [M10-notif] 通知（自分=#p 宛のリプライ/メンション/リアクション/リポスト） ----
    private val notifJobs = mutableMapOf<String, Job>()

    /** 通知の購読。自分の公開鍵が定まるたびに #p=自分 の REQ を貼り直す。 */
    fun subscribeNotifications(columnId: String) {
        if (!openColumns.add(columnId)) return
        notifJobs[columnId] = scope.launch {
            myPubkeyFlow.collect { me ->
                if (me != null) {
                    // 返信/メンション(1)・リポスト(6/16)・リアクション(7)・Zap受領(9735)・
                    // NIP-22 コメント(1111)[#380] を自分宛(#p)で購読（1111 は P/p 必須なので #p で拾える）。
                    subscribeRead(columnId, Filter(kinds = listOf(1, 6, 16, 7, 9735, 1111), pTags = listOf(me), limit = 200))
                }
            }
        }
    }

    /** 通知フィード（自分宛イベントを種別ごとに整形して新しい順に）。
     *  ホーム混在フィードと通知タブの双方が購読するので StateFlow にキャッシュ（[feedSharing]）。 */
    private val notificationsCache: StateFlow<List<NotificationUi>> by lazy {
        buildNotificationsFeed().stateIn(scope, feedSharing, emptyList())
    }
    fun notificationsFeed(): StateFlow<List<NotificationUi>> = notificationsCache

    /**
     * [#1131] 「フォロー中のみ」（[followingOnly]）・ミュートを隠す（[hideMuted]）の通知。相手で絞ってから 200 件を取る
     * （[NotificationWindow]）。Zap の受領は相手で絞らずに入るので、画面側の絞り込みはそのまま掛ける。
     */
    fun notificationsFeed(followingOnly: Boolean, hideMuted: Boolean): StateFlow<List<NotificationUi>> =
        if (!followingOnly && !hideMuted) notificationsCache
        else notificationsScopedCache.getValue(followingOnly to hideMuted).value
    private val notificationsScopedCache: Map<Pair<Boolean, Boolean>, Lazy<StateFlow<List<NotificationUi>>>> =
        listOf(true to false, false to true, true to true).associateWith { (f, m) ->
            lazy { buildNotificationsFeed(f, m).stateIn(scope, feedSharing, emptyList()) }
        }

    // ---- [#9] DM の未読（最終閲覧時刻方式）。[#405] 通知の未読カウントは廃止した ----
    //
    // [#416] 既読は**会話ごと**に持つ。以前はアプリ全体で1つの時刻しか無く、DM 画面を
    // 開いた瞬間に全会話が既読になっていた（3人から来ていて1人ぶん読んでも残り2人も既読）。
    // 会話ごとの記録が無い相手は [dmLastSeen]（初回起動時刻）を基準にする。これが無いと
    // 過去の全 DM が未読として出る。
    private val dmLastSeen = MutableStateFlow(0L)
    private val dmSeenByPeer = MutableStateFlow<Map<String, Long>>(emptyMap())

    private fun loadUnreadSeen() {
        // 初回は「今」を既読基準にする（過去の全 DM でバッジが巨大化するのを防ぐ）。
        val now = currentUnixTime()
        dmLastSeen.value = q.getSetting(DM_LAST_SEEN).executeAsOneOrNull()?.toLongOrNull()
            ?: now.also { q.putSetting(DM_LAST_SEEN, it.toString()) }
        dmSeenByPeer.value = q.settingsByPrefix(DM_SEEN_PREFIX).executeAsList()
            .mapNotNull { r -> r.value_.toLongOrNull()?.let { r.key.removePrefix(DM_SEEN_PREFIX) to it } }
            .toMap()
    }

    /** 相手ごとの既読基準時刻（未記録なら初回起動時刻 [firstSeen]）。 */
    private fun dmSeenOf(peer: String, byPeer: Map<String, Long>, firstSeen: Long): Long =
        byPeer[peer] ?: firstSeen

    /**
     * DM の未読件数（全会話の合計）。レール/ナビのバッジ用。
     * 会話一覧（[dmConversationsFlow]）の unread を足すだけにして、未読の判定規則を1か所に保つ。
     * [#970] 「その他」（フォローしていない人から届いただけ）の会話は数えない（スパムでバッジが点かないように）。
     */
    private val dmUnreadCache: StateFlow<Int> by lazy {
        dmConversationsCache.map { list -> list?.filter { it.accepted }?.sumOf { it.unread } ?: 0 }
            .stateIn(scope, feedSharing, 0)
    }
    fun dmUnreadFlow(): StateFlow<Int> = dmUnreadCache

    /**
     * [#416] 指定の会話を既読にする（その相手ぶんだけ進める）。会話を開いたとき・開いている
     * 会話に新着が来たときに呼ぶ。
     *
     * 基準は「今」と「その相手の最新発言時刻」の大きいほう。相手の時計が進んでいると
     * created_at が未来になり、今を基準にすると開いたのに未読のまま残るため。
     */
    fun markDmSeen(peer: String) {
        val me = myPubkey ?: return
        // UI から呼ばれるので DB 読み出しはメインスレッドから外す。
        scope.launch(Dispatchers.Default) {
            val newest = q.dmNewestFrom(peer, me).executeAsOneOrNull()?.newest ?: 0L
            val mark = maxOf(currentUnixTime(), newest)
            if (mark <= (dmSeenByPeer.value[peer] ?: 0L)) return@launch
            dmSeenByPeer.value = dmSeenByPeer.value + (peer to mark)
            putSettingAsync(DM_SEEN_PREFIX + peer, mark.toString())
        }
    }

    /**
     * [#1053] 未読のある会話をすべて既読にする（「フォロー中」も「その他」も）。終わったら、既読にした会話の数を返す。
     * 基準は [markDmSeen] と同じ（「今」と相手の最新発言時刻の大きいほう）。
     */
    suspend fun markAllDmSeen(): Int = withContext(Dispatchers.Default) {
        val unread = withTimeoutOrNull(5_000) { dmConversationsFlow().first { it != null } }
            .orEmpty().filter { it.unread > 0 }
        if (unread.isEmpty()) return@withContext 0
        val now = currentUnixTime()
        val marks = unread.associate { it.pubkey to maxOf(now, it.lastIncomingAt) }
            .filter { (peer, mark) -> mark > (dmSeenByPeer.value[peer] ?: 0L) }
        dmSeenByPeer.update { it + marks }
        marks.forEach { (peer, mark) -> putSettingAsync(DM_SEEN_PREFIX + peer, mark.toString()) }
        unread.size
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun buildNotificationsFeed(followingOnly: Boolean = false, hideMuted: Boolean = false): Flow<List<NotificationUi>> =
        myPubkeyFlow.flatMapLatest { me ->
            if (me == null) flowOf(emptyList())
            else combine(
                notificationRows(me, followingOnly, hideMuted),
                profilesFlow,
                noteMetaFlow,  // [#403] 自分の♡/リポスト状態。無いと通知内の投稿でボタン押下が反映されない
                dmConversationsCache,  // [#419] 未読のある DM 会話を1件ずつ混ぜる
                // [#1024] 自分が送った Yo（「返しました」の判定）。event テーブルが変わるたびに流れてくるので、中身が同じなら止める
                //（止めないと、取り込みのたびに通知を 2 回組み直す）。
                q.yoEventsBy(me).asFlow().mapToList(Dispatchers.Default).distinctUntilChanged(),
            ) { rows, profiles, meta, convos, myYos ->
                val byPubkey = profiles.associateBy { it.pubkey }
                val now = currentUnixTime()
                // [#1024] 同じ人からの Yo は 1 行にまとめ、こちらがそれ以降に Yo を送っていれば「返しました」にする。
                val notices = Yo.collapse(rows.map { toNotification(it, byPubkey, meta, me, now) }, myLatestYoTo(myYos, now))
                (notices + dmNotices(convos.orEmpty())).sortedByDescending { it.createdAt }
            }.flowOn(Dispatchers.Default)
        }

    /** [#1131] 通知の窓の行。相手の条件（フォロー中・ミュート）を SQL に渡してから 200 件を取る。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun notificationRows(me: String, followingOnly: Boolean, hideMuted: Boolean): Flow<List<Event>> =
        combine(
            if (followingOnly) follows else flowOf(emptyList()),
            if (hideMuted) mutedUsersFlow() else flowOf(emptySet()),
        ) { f, m -> NotificationWindow.plan(followingOnly, hideMuted, f, m) }
            .distinctUntilChanged()
            .flatMapLatest { plan ->
                val flows = (plan.authorChunks ?: listOf(null)).map { authors ->
                    q.notificationsFor(
                        me, NotificationWindow.FUTURE_TOLERANCE_SEC, plan.muted, if (authors == null) 1L else 0L, authors.orEmpty(),
                    ).asFlow().mapToList(Dispatchers.Default)
                }
                flows.singleOrNull() ?: combine(flows) { lists ->
                    NotificationWindow.newest(lists.toList(), NotificationWindow.LIMIT, { it.created_at }, { it.id })
                }
            }

    /** [#1024] 自分が送った Yo（[Yo.recipientOf] を満たすもの）の、相手ごとのいちばん新しい時刻。 */
    private fun myLatestYoTo(rows: List<Event>, now: Long): Map<String, Long> {
        val latest = mutableMapOf<String, Long>()
        rows.forEach { r ->
            val to = Yo.recipientOf(r.toNostrEvent(), now) ?: return@forEach
            if (r.created_at > (latest[to] ?: Long.MIN_VALUE)) latest[to] = r.created_at
        }
        return latest
    }

    private fun Event.toNostrEvent(): NostrEvent =
        NostrEvent(id, pubkey, kind.toInt(), created_at, content, parseTags(tags_json), sig)

    /**
     * 自分宛イベント1件を通知行へ整形。種別は kind と #e の有無で判定（NIP-10/18/25）。
     * [#1024] [me] 宛ての Yo は YO の行にする（[now] は Yo の判定に使う時計）。
     */
    private fun toNotification(
        row: Event, byPubkey: Map<String, app.nostrdeck.db.Profile>, meta: NoteMeta, me: String, now: Long,
    ): NotificationUi {
        val tags = parseTags(row.tags_json)
        // [#1024] Yo（nostr-yo）。対象は自分のプロフィールなので、引用カードも対象の解決も要らない。
        // 送り主が指定した絵文字の画像 URL は持たない（取りに行かない）。
        if (row.kind.toInt() == Yo.KIND && Yo.recipientOf(row.toNostrEvent(), now) == me) {
            return NotificationUi(
                row.id, NotificationKind.YO, profileFor(row.pubkey, byPubkey), row.created_at, targetIsProfile = true,
                yoImageUrl = Yo.imageUrlOf(row.toNostrEvent()),
            )
        }
        // 直接の対象ノート＝最後の #e（NIP-10 では末尾が reply 先になりがち）。
        val target = tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
        // 9735(Zap 受領) の「相手」は receipt 発行者(LNURLサーバ)ではなく Zap 送信者(P タグ/描述)。
        val actorPubkey = if (row.kind.toInt() == 9735)
            (tags.firstOrNull { it.size >= 2 && it[0] == "P" }?.get(1) ?: zapSenderFrom(tags) ?: row.pubkey)
        else row.pubkey
        val actor = profileFor(actorPubkey, byPubkey)
        // 対象イベント本体（抜粋＋種別判定に使う）。
        // [#901] 対象が自分のリアクション（kind:7）なら、その e タグを辿った元の投稿（P）を本体にし、
        // リアクションの絵文字は [NotificationUi.targetReaction] に分けて持つ（kind:7 を投稿として描かない）。
        // [#1024] 対象が自分のプロフィール（kind:0）のリアクションは、対象を出さない。自分の kind:0 は発行のとき event テーブルに
        // 入るので、そのままだと引用カードにプロフィールの JSON が出てしまう。
        val found = target?.let { q.eventById(it).executeAsOneOrNull() }
            ?.takeUnless { PrivateKinds.isPrivate(it.kind.toInt()) }   // [#1133] DM の行は通知の対象カードに出さない
        val targetIsProfile = row.kind.toInt() == 7 && (found?.kind?.toInt() == 0 || (found == null && Yo.reactsToProfile(tags)))
        val rawTarget = found?.takeUnless { targetIsProfile }
        val targetReaction = rawTarget?.takeIf { it.kind.toInt() == 7 }?.let { normalizeReaction(it.content, parseTags(it.tags_json)) }
        val targetEvent = if (rawTarget != null && rawTarget.kind.toInt() == 7) {
            val postId = parseTags(rawTarget.tags_json).lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)
            postId?.let { pid -> q.eventById(pid).executeAsOneOrNull() ?: run { requestEvent(pid); null } }
        } else rawTarget
        // [#380] 対象が記事(30023)ならタイトルを抜粋に（Markdown 全文の先頭より文脈になる）。
        val snippet = targetEvent?.let { t ->
            if (t.kind.toInt() == 30023) {
                parseTags(t.tags_json).firstOrNull { it.size >= 2 && it[0] == "title" }?.get(1)
                    ?: (extractMedia(t.content).first ?: t.content).take(80)
            } else {
                (extractMedia(t.content).first ?: t.content).take(80)
            }
        }
        // [#254] 対象の著者（通知行の1行プレビューにアバターを出す）。
        val targetAuthor = targetEvent?.let { profileFor(it.pubkey, byPubkey) }
        // [#298] 通知の本体に使うノート。
        //  - 対象（自分の投稿）は引用カードで出すので NoteUi 化しておく（引用/返信の再解決はしない＝安い）
        //  - 返信/メンションは相手の投稿そのものを投稿フォーマットで出す。返信元は見出し行が担うため
        //    replyParent は落とす（NoteItem の ◁ 行と二重になる）
        // [#403] 他フィードと同じく applyMeta で自分の♡/リポスト状態を載せる（通知からのリアクション反映）。
        val targetNote = targetEvent?.let { applyMeta(toNoteUi(it, byPubkey[it.pubkey]), meta) }
        // [#380] kind:1111（NIP-22 コメント）も返信と同じく相手の投稿そのものを本体に出す。
        val selfNote = if (row.kind.toInt() == 1 || row.kind.toInt() == Nip22.KIND) {
            applyMeta(withQuoteAndReply(toNoteUi(row, byPubkey[row.pubkey]), row, byPubkey), meta).copy(replyParent = null)
        } else {
            null
        }
        // 対象が kind:42（パブリックチャット）なら、そのルート #e＝チャンネル id をリンク先に。
        val channelId = targetEvent
            ?.takeIf { it.kind.toInt() == 42 }
            ?.let { rootOf(parseTags(it.tags_json)) }
        return when (row.kind.toInt()) {
            9735 -> NotificationUi(
                row.id, NotificationKind.ZAP, actor, row.created_at,
                zapSats = zapAmountSats(tags), targetNoteId = target, targetSnippet = snippet, targetAuthor = targetAuthor,
                note = selfNote, targetNote = targetNote,
                targetChannelId = channelId,
            )
            7 -> {
                // NIP-25/30: "+"/空→❤️、":shortcode:" は emoji タグから画像URLを解決。
                val rx = normalizeReaction(row.content, tags)
                NotificationUi(row.id, NotificationKind.REACTION, actor, row.created_at,
                    reaction = rx.display, reactionImageUrl = rx.imageUrl,
                    targetNoteId = target, targetSnippet = snippet, targetChannelId = channelId,
                    targetAuthor = targetAuthor, note = selfNote, targetNote = targetNote,
                    targetReaction = targetReaction,
                    targetIsProfile = targetIsProfile,   // [#1024]
                    // [#875] リアクションそのもの（kind:7）。行からリアクション・リポストする対象。押した状態も載せる。
                    reactionNote = applyMeta(toNoteUi(row, byPubkey[row.pubkey]), meta))
            }
            6, 16 -> NotificationUi(row.id, NotificationKind.REPOST, actor, row.created_at,
                targetNoteId = target, targetSnippet = snippet, targetChannelId = channelId,
                targetAuthor = targetAuthor, note = selfNote, targetNote = targetNote)
            else -> {
                // [#380] kind:1111 は常にコメント=返信扱い（トップレベルコメントは小文字 e を
                // 持たないことがあるが、メンションではない）。
                val isReply = row.kind.toInt() == Nip22.KIND || tags.any { it.size >= 2 && it[0] == "e" }
                NotificationUi(
                    row.id, if (isReply) NotificationKind.REPLY else NotificationKind.MENTION,
                    actor, row.created_at,
                    text = extractMedia(row.content).first ?: row.content,
                    targetNoteId = target, targetSnippet = snippet, targetChannelId = channelId,
                    targetAuthor = targetAuthor, note = selfNote, targetNote = targetNote,
                )
            }
        }
    }

    // ---- [M9-thread] NIP-10 スレッド ----

    /**
     * スレッド購読：起点ノートとその root を id 指定で取得し、root/起点宛の返信(#e)を購読する。
     * [#380] NIP-22 コメント(kind:1111)も購読する。#E=ルート指定でツリー全体（孫コメント含む）が
     * 一括で取れる。ルートが記事等の addressable なら #A とルート本体（座標）も購読する。
     */
    fun subscribeThread(columnId: String, focusId: String) {
        if (!openColumns.add(columnId)) return
        val ids = threadAnchorIds(focusId)
        val filters = mutableListOf(
            Filter(ids = ids),
            Filter(kinds = listOf(1, 1111), eTags = ids, limit = 200),
            Filter(kinds = listOf(1111), rootETags = ids, limit = 200),
        )
        threadRootAddress(focusId)?.let { addr ->
            filters += Filter(kinds = listOf(1111), rootATags = listOf(addr), limit = 200)
            // ルート本体（記事 30023 等）を座標で取得。根カード/記事リーダーの表示に使う。
            val parts = addr.split(":")
            val kind = parts.getOrNull(0)?.toIntOrNull()
            if (kind != null && parts.size >= 3) {
                filters += Filter(
                    kinds = listOf(kind), authors = listOf(parts[1]),
                    dTags = listOf(parts.drop(2).joinToString(":")), limit = 1,
                )
            }
        }
        subscribeAll(columnId, *filters.toTypedArray())
    }

    /** [#901] 単一イベントを DB から同期で読む（スレッドの起点の付け替え。手元に無ければ null）。 */
    fun eventByIdNow(id: String): NostrEvent? = q.eventById(id).executeAsOneOrNull()?.let {
        NostrEvent(it.id, it.pubkey, it.kind.toInt(), it.created_at, it.content, parseTags(it.tags_json), it.sig)
    }

    /** [#901] kind:7 の見た目（"+"/空→❤️、:shortcode: は emoji タグから画像）。 */
    fun reactionOf(e: NostrEvent): ReactionUi = normalizeReaction(e.content, e.tags)

    /** [#124] 単一イベントの DB 監視（記事ビューワー等、id 参照の表示用）。未取得なら null を流す。 */
    fun eventByIdFlow(id: String): Flow<NostrEvent?> =
        q.eventById(id).asFlow().mapToOneOrNull(Dispatchers.Default).map { row ->
            row?.let { NostrEvent(it.id, it.pubkey, it.kind.toInt(), it.created_at, it.content, parseTags(it.tags_json), it.sig) }
        }

    /** スレッド表示（深さ付きで root→返信を並べる）。DB の差分に追従する。
     *  [#380] ルートがアドレス（記事等）のときは A タグ参照のコメント群もマージする。 */
    fun threadFeed(focusId: String): Flow<List<ThreadEntry>> {
        val ids = threadAnchorIds(focusId)
        val rootId = ids.lastOrNull() ?: focusId
        val addr = threadRootAddress(focusId)
        val rowsFlow: Flow<List<Event>> =
            if (addr == null) {
                q.threadEvents(ids).asFlow().mapToList(Dispatchers.Default)
            } else {
                combine(
                    q.threadEvents(ids).asFlow().mapToList(Dispatchers.Default),
                    q.commentsByRootAddress(addr).asFlow().mapToList(Dispatchers.Default),
                ) { a, b -> (a + b).distinctBy { it.id }.sortedBy { it.created_at } }
            }
        return combine(rowsFlow, profilesFlow) { rows, profiles ->
            buildThread(rows, focusId, rootId, profiles.associateBy { it.pubkey })
        }.flowOn(Dispatchers.Default)
    }

    /** 起点 id とその root id（DB の focus イベントの e タグから解決。無ければ focus 自身）。
     *  [#380] kind:1111 は NIP-22 のルート E タグで解決する。 */
    private fun threadAnchorIds(focusId: String): List<String> {
        val focus = q.eventById(focusId).executeAsOneOrNull()
        val rootId = focus?.let {
            val tags = parseTags(it.tags_json)
            if (it.kind.toInt() == Nip22.KIND) Nip22.rootEventIdOf(tags) else rootOf(tags)
        } ?: focusId
        return listOf(focusId, rootId).distinct()
    }

    /**
     * [#380] スレッドのルートがアドレス（記事等の addressable）ならその座標 "kind:pubkey:d"。
     *  - focus が kind:1111 … ルート A タグ
     *  - focus 自身が addressable（記事リーダーから開いたコメント欄）… 自分の座標
     */
    private fun threadRootAddress(focusId: String): String? {
        val focus = q.eventById(focusId).executeAsOneOrNull() ?: return null
        val kind = focus.kind.toInt()
        return when {
            kind == Nip22.KIND -> Nip22.rootAddressOf(parseTags(focus.tags_json))
            kind in 30_000..39_999 -> {
                val d = parseTags(focus.tags_json).firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: ""
                "$kind:${focus.pubkey}:$d"
            }
            else -> null
        }
    }

    /** 取得済みイベント群から深さ優先のスレッドを組む（NIP-10 の e マーカー/位置で親を決める）。
     *  [#380] kind:1111 は NIP-22 解釈（小文字 e=親、無ければルート E/A 直下）で並立させる。 */
    private fun buildThread(
        rows: List<Event>, focusId: String, rootId: String,
        byPubkey: Map<String, app.nostrdeck.db.Profile>,
    ): List<ThreadEntry> {
        // アドレス→id（1111 の親 a 解決用）。ルートの記事等が取得済みならここに載る。
        val addrToId = rows.filter { it.kind in 30_000..39_999 }.associate { row ->
            val d = parseTags(row.tags_json).firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: ""
            "${row.kind}:${row.pubkey}:$d" to row.id
        }
        // ノートとして並べるのは kind:1/1111 のみ。記事本体等の非ノートルートは
        // 行として出さない（根カード/記事リーダー側が担う。全文がノート面に出るのを防ぐ）。
        val notes = rows.filter { it.kind.toInt() == 1 || it.kind.toInt() == Nip22.KIND }
        val byId = notes.associateBy { it.id }
        val parentOf = notes.associate { row ->
            val tags = parseTags(row.tags_json)
            row.id to if (row.kind.toInt() == Nip22.KIND) Nip22.threadParentOf(tags, addrToId)
            else replyParentOf(tags)
        }
        val children = HashMap<String, MutableList<Event>>()
        notes.forEach { row ->
            val p = parentOf[row.id]
            if (p != null && byId.containsKey(p)) children.getOrPut(p) { mutableListOf() }.add(row)
        }
        val out = ArrayList<ThreadEntry>()
        fun visit(row: Event, depth: Int) {
            val parentId = parentOf[row.id]
            val replyToName = parentId?.let { byId[it] }?.let { parent ->
                byPubkey[parent.pubkey]?.name?.takeIf { it.isNotBlank() } ?: parent.pubkey.take(8)
            }
            out.add(
                ThreadEntry(
                    note = withQuoteAndReply(toNoteUi(row, byPubkey[row.pubkey]), row, byPubkey),
                    depth = depth, replyToName = replyToName,
                    isRoot = row.id == rootId, isFocused = row.id == focusId,
                ),
            )
            children[row.id]?.sortedBy { it.created_at }?.forEach { visit(it, depth + 1) }
        }
        // 親が取得集合に居ない（=スレッドの起点）行から DFS。
        notes.filter { parentOf[it.id] == null || parentOf[it.id] !in byId }
            .sortedBy { it.created_at }
            .forEach { visit(it, 0) }
        return out
    }

    // [#314] NIP-10 の読み取り/組み立ては Nip10 に集約（純関数なので単体テストできる）。
    private fun replyParentOf(tags: List<List<String>>): String? = Nip10.replyParentOf(tags)

    private fun rootOf(tags: List<List<String>>): String? = Nip10.rootOf(tags)

    /** [M10] 自分の♡/リポスト/リアクション状態を NoteUi に反映（ボタンのハイライト・絵文字表示用）。 */
    private fun applyMeta(ui: NoteUi, meta: NoteMeta): NoteUi = ui.copy(
        mineReacted = ui.event.id in meta.myReacted,
        mineReaction = meta.myReaction[ui.event.id],
        mineReposted = ui.event.id in meta.myReposted,
        unsent = ui.event.id in meta.unsent,
    )

    /**
     * [#384] 指定ユーザーの addressable イベント（記事 kind:30023 等）を新しい順で流す。
     * replaceable なので同一 `d` タグは最新版だけに畳む（リレーには古い版も残っている）。
     * 購読は呼び出し側が [subscribeColumn] で行う（ここは DB の読み出しのみ）。
     */
    fun addressableEventsFlow(kind: Int, pubkey: String, limit: Long = 100): Flow<List<NostrEvent>> =
        q.eventsByKindAuthorLimit(kind.toLong(), pubkey, limit).asFlow().mapToList(Dispatchers.Default)
            .map { rows ->
                latestByDTag(
                    rows.map {
                        NostrEvent(it.id, it.pubkey, it.kind.toInt(), it.created_at, it.content, parseTags(it.tags_json), it.sig)
                    },
                )
            }.flowOn(Dispatchers.Default)

    // ---- [M9-profile] プロフィール表示 / フォロー操作 ----

    /** 指定 pubkey の解決済みプロフィール（kind:0）を流す。未取得なら null。 */
    // [#244] プロフィール明示オープン時の一時 sub 連番（UI スレッドからのみ触る。
    // バッチループ側の profileReqSeq とは分離してレースを避ける）。
    private var profileOpenSeq = 0

    fun profileFlow(pubkey: String): Flow<Profile?> =
        // [#1040] ニックネームが変わったら流し直す。
        q.profileByPubkey(pubkey).asFlow().mapToList(Dispatchers.Default).combine(nicknamesRep.state) { rows, _ ->
            rows.firstOrNull()?.let {
                Profile(it.pubkey, it.name, it.handle, it.picture_url, it.updated_at, it.about, it.website, it.lud16, it.banner).nick()
            // プロフィールが未取得でも、ニックネームを付けている相手はそれを名前に出す。
            } ?: nicknamesRep.state.value[pubkey]?.let { Profile(pubkey, it, "") }
        }

    /**
     * プロフィール画面を開いたとき等に kind:0 の取得を促す。
     * [#244] バッチ REQ（セッション内 dedup あり）に加えて、明示的に開いた相手は
     * 毎回強制再取得する（接続中リレー全体 + インデクサ）。キャッシュ済みでも
     * 相手が kind:0 を更新していれば updateProfileIfNewer で反映される。
     */
    fun loadProfile(pubkey: String) {
        requestProfile(pubkey)
        val subId = "profile-open-${profileOpenSeq++}"
        subscribeAll(subId, Filter(kinds = listOf(0, 10002), authors = listOf(pubkey), limit = 4))
        scope.launch { delay(10_000); unsubscribeAll(subId) }
        requestProfileFromIndexers(listOf(pubkey))
    }

    /**
     * NIP-05 検証。`nip05`（kind:0 の handle, 例: name@example.com）を
     * `https://<domain>/.well-known/nostr.json?name=<local>` で引き、
     * 返ってきた pubkey が当該ユーザーの hex と一致するか確認する。
     * 一致 → true（OK）／不一致・取得失敗・不正形式 → false（異常）。
     */
    suspend fun verifyNip05(pubkey: String, nip05: String): Boolean = withContext(Dispatchers.Default) {
        runCatching {
            val id = nip05.trim()
            if (id.isEmpty()) return@runCatching false
            val at = id.indexOf('@')
            // 「name@domain」。@ が無い場合はドメインのみとみなし local="_"（ルート識別子）。
            val local = if (at >= 0) id.substring(0, at) else "_"
            val domain = (if (at >= 0) id.substring(at + 1) else id).lowercase()
            // nip05 は相手がプロフィールに書いた値。公開のホスト名だけ（ポート・パス・IP アドレスを書かれても取りに行かない）。
            if (!app.nostrdeck.model.OutboundUrl.isPublicHost(domain)) return@runCatching false
            val url = "https://$domain/.well-known/nostr.json?name=${local.encodeURLParameter()}"
            // 転送は、同じサイトの中（www の有無・パスの正規化）だけ追う。別のホストへの転送は追わない（NIP-05:
            // 転送先が名前を保証することになるため）。応答は上限まで読む。
            val body = getPublicText(url, cap = NIP05_MAX_BYTES, maxHops = 2, sameSiteOnly = true) ?: return@runCatching false
            val names = json.parseToJsonElement(body).jsonObject["names"]?.jsonObject ?: return@runCatching false
            val resolved = names[local]?.jsonPrimitive?.contentOrNull ?: return@runCatching false
            resolved.equals(pubkey, ignoreCase = true)
        }.getOrDefault(false)
    }

    /** [M10] 本文メンション解決用に pubkey(hex)→表示名 のマップを流す（名前が空のものは除外）。 */
    fun profileNames(): Flow<Map<String, String>> =
        // [#1040] ニックネームを優先する（プロフィールが未取得の相手にも付けていれば出す）。
        profilesFlow.map { rows ->
            rows.filter { it.name.isNotBlank() }.associate { it.pubkey to it.name } + nicknamesRep.state.value
        }

    /** [M11-compose] ログイン中の公開鍵（アバターのシード等に使う。未確定なら null）。 */
    fun loggedInPubkey(): Flow<String?> = myPubkeyFlow

    /** [M11-compose] ログイン中アカウント自身の解決済みプロフィール（投稿モーダルのヘッダ表示用）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun myProfileFlow(): Flow<Profile?> =
        myPubkeyFlow.flatMapLatest { me -> if (me == null) flowOf(null) else profileFlow(me) }

    /**
     * [M11] メンション補完用：キャッシュ済みプロフィールを name / handle(nip05) の前方一致で検索。
     * 大文字小文字を無視し、name が非空のものを優先して最大 [limit] 件返す（同期・キャッシュのみ）。
     */
    suspend fun searchProfiles(prefix: String, limit: Int = 8): List<Profile> {
        val p = prefix.trim().lowercase()
        if (p.isEmpty()) return emptyList()
        // [#250] SQL 側で前方一致 + LIMIT。従来は全プロフィールをメモリへ読んでから filter して
        // おり、入力1文字ごとにメインスレッドが数十〜数百ms 止まっていた（キーボードのフリーズ）。
        // 実行も Default へ退避してメインスレッドを塞がない。
        return withContext(Dispatchers.Default) {
            val found = q.searchProfilesByPrefix(p, limit.toLong()).executeAsList()
                .map { Profile(it.pubkey, it.name, it.handle, it.picture_url, it.updated_at).nick() }
            // [#1040] ニックネームでも引ける（ニックネームの一致を先に並べる）。
            (profilesByNickname(p) { name, q0 -> name.startsWith(q0) } + found).distinctBy { it.pubkey }.take(limit)
        }
    }

    /**
     * [#1040] ニックネームが [query]（小文字）に [matches] する相手のプロフィール（ニックネームの順）。
     * プロフィールが未取得の相手も、ニックネームだけで出す。
     */
    private fun profilesByNickname(query: String, matches: (String, String) -> Boolean): List<Profile> {
        val hits = nicknamesRep.state.value.filter { (_, name) -> matches(name.lowercase(), query) }
        if (hits.isEmpty()) return emptyList()
        val rows = SqlInList.list(hits.keys.toList()) { q.profilesByPubkeys(it).executeAsList() }.associateBy { it.pubkey }
        return hits.entries.sortedBy { it.value.lowercase() }.map { (pubkey, _) ->
            val r = rows[pubkey]
            Profile(
                pubkey, r?.name?.takeIf { it.isNotBlank() } ?: pubkey.take(10), r?.handle ?: "", r?.picture_url,
                r?.updated_at ?: 0L, about = r?.about ?: "", website = r?.website, lud16 = r?.lud16, banner = r?.banner,
            ).nick()
        }
    }

    /**
     * [#310] ユーザー検索（kind:0）。検索画面の「ユーザー」タブが使う。
     *
     * NIP-50 対応リレーへ kind:0 の全文検索を投げる。届いた kind:0 は ingest が profile 表へ
     * 入れるので、表示は [searchProfilesFlow] がローカルを読むだけでよい（他の検索と同じ
     * cache-first の流れ）。購読は検索語ごとに張り替える。
     */
    fun subscribeProfileSearch(subId: String, query: String) {
        val q0 = query.trim()
        if (q0.isEmpty()) return
        closeColumn(subId, zaps = false)
        openColumns.add(subId)
        subscribeTargeted(
            subId, SEARCH_RELAYS.toSet(),
            Filter(kinds = listOf(0), search = q0, limit = 100),
        )
    }

    /**
     * [#310] ローカルの profile 表から検索語に一致するユーザーを流す。
     * 部分一致（名前 / NIP-05 / 自己紹介）で、前方一致を上位に寄せる。
     */
    fun searchProfilesFlow(query: String, limit: Int = 50): Flow<List<Profile>> {
        val q0 = query.trim().lowercase()
        if (q0.isEmpty()) return flowOf(emptyList())
        return q.searchProfilesByText(q0, limit.toLong()).asFlow().mapToList(Dispatchers.Default)
            .map { rows ->
                rows.map {
                    Profile(
                        it.pubkey, it.name, it.handle, it.picture_url, it.updated_at,
                        about = it.about, website = it.website, lud16 = it.lud16, banner = it.banner,
                    ).nick()
                }
            }
            // [#1040] ニックネームでも引ける（部分一致。ニックネームの一致を先に並べる）。
            .combine(nicknamesRep.state) { found, _ ->
                (profilesByNickname(q0) { name, text -> text in name } + found.map { it.nick() }).distinctBy { it.pubkey }
            }
            .flowOn(Dispatchers.Default)
    }

    /** 自分がこの pubkey をフォロー中か（kind:3 の更新に追従）。 */
    fun isFollowingFlow(pubkey: String): Flow<Boolean> = follows.map { pubkey in it }

    /** [#264] フォロー中の pubkey 一覧（テーマストアの「フォロー中」絞り込み等）。 */
    fun followsFlow(): StateFlow<List<String>> = follows

    /**
     * [#1032] フォロー / フォロー解除を処理している相手。押してから反映されるまで数秒かかる（直前に自分の kind:3 を
     * リレーから取り直すため。#475）ので、ボタンはこの間「処理中」にして押せなくする。
     */
    private val followPending = MutableStateFlow<Set<String>>(emptySet())
    fun followPendingFlow(): StateFlow<Set<String>> = followPending

    /** [#1032] フォローの書き換えに失敗した（署名できない・発行できない）。App がトーストで知らせる。 */
    private val followFailures = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    fun followFailureFlow(): SharedFlow<Unit> = followFailures.asSharedFlow()

    /**
     * [#1032] フォローする（[follow] = true）/ フォローを外す。画面から呼ぶ入口。
     * 処理は Repository のスコープで続ける（押した行や画面が消えても止まらない）。処理中の相手への 2 回目は無視する。
     * 取り直しに失敗したときは [ownListErrorFlow]、署名・発行に失敗したときは [followFailureFlow] で知らせる。
     */
    fun setFollowing(pubkey: String, follow: Boolean) {
        var started = false
        followPending.update { started = pubkey !in it; it + pubkey }
        if (!started) return
        scope.launch {
            try {
                if (follow) follow(pubkey) else unfollow(pubkey)
            } finally {
                followPending.update { it - pubkey }
            }
        }
    }

    /** フォロー追加（kind:3 を発行）。戻り値=フォロー済みになったか（既にフォロー済みも true）。 */
    suspend fun follow(pubkey: String): Boolean = editContacts { ContactListEdit.follow(it, pubkey) }

    /** フォロー解除。戻り値=フォローしていない状態になったか（元からしていないも true）。 */
    suspend fun unfollow(pubkey: String): Boolean = editContacts { ContactListEdit.unfollow(it, pubkey) }

    /**
     * [#475] フォローリストを 1 件だけ変えて発行する。以前は手元の pubkey 集合から p タグだけで作り直していたため、
     *  - 他クライアントのリレーヒント・ペットネーム（p タグの 3〜4 要素目）・t タグ・content が消えていた
     *  - 自分の kind:3 をまだ受け取っていないと、1 人だけのリストでリレー上のリストを上書きしていた
     * 直前に自分の kind:3 を取り直し（取れなければ発行しない）、その版のタグと content を残して p タグだけ足し引きする。
     *
     * [#1032] 取り直し → 書き換え → 発行は 1 つずつ順に行う（[contactsLock]）。並行して走ると、あとから発行した方が
     * 先の変更を知らない版を土台にして、先のフォローを消してしまう（一覧から続けて何人もフォローできるようになったため）。
     */
    private suspend fun editContacts(edit: (List<List<String>>) -> List<List<String>>?): Boolean = contactsLock.withLock {
        if (myPubkey == null) return@withLock false
        if (refreshOwn(3) { followsAt } is OwnRefetch.Result.Unreachable) return@withLock false
        val base = ownContacts
        val next = edit(base?.tags ?: emptyList()) ?: return@withLock true   // 既に望む状態（他の端末で済んでいる等）
        try {
            val signed = publishSigned(UnsignedEvent(kind = 3, content = base?.content ?: "", tags = next))
            ownContacts = signed
            followsAt = signed.createdAt
            follows.value = ContactListEdit.follows(next)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            println("Nostrism editContacts failed: ${e.message}")
            followFailures.tryEmit(Unit)
            false
        }
    }

    /** [#1032] フォローリスト（kind:3）の書き換えを 1 つずつ順に行うための鍵。 */
    private val contactsLock = Mutex()

    /**
     * フィルターに一致するキャッシュ済みノートを破棄する（カラムのフィルター編集時）。
     * UI は DB Flow を読むため一旦空になり、貼り直した REQ の受信で埋め直される（=リロード）。
     */
    fun purgeFeedCache(filter: ReqFilter) {
        val ids = if (filter.hashtags.isEmpty() && filter.authors.isNotEmpty()) {
            // [#1122] 著者が多いと IN の変数が SQLite の上限を超えるので、分けて引く。
            SqlInList.list(filter.authors, SqlInList.newestEvents(300)) { q.feedByAuthors(it, 0L).executeAsList() }.map { it.id }
        } else when {
            filter.hashtags.isNotEmpty() -> hashtagQuery(filter.hashtags)
            !filter.search.isNullOrBlank() -> q.feedBySearch(filter.search)
            // [#1093] リレーを指定したグローバルは、そのカラムに並ぶ分（指定リレーから届いた投稿）だけを破棄する。
            else -> columnRelays(filter).let { relays ->
                if (relays.isEmpty()) q.recentNotes(300L) else q.recentNotesFromRelays(relays, 300L)
            }
        }.executeAsList().map { it.id }.distinct()
        q.transaction { ids.forEach { id -> q.deleteEventById(id); q.deleteTagsForEvent(id); q.deleteRelaysForEvent(id) } }
    }

    /** [#134] プロフィール（本人の投稿 + リポスト）の読み出しか。 */
    private fun ReqFilter.isAuthorsWithReposts(): Boolean =
        authors.isNotEmpty() && kinds.any { it == 6 || it == 16 }

    /** [#1065] プロフィールの行数の上限（フィルタごと。[loadOlderColumn] で遡るたびに広げ、閉じたら [resetAuthorRowLimit] で戻す）。 */
    private val authorRowLimits = MutableStateFlow<Map<ReqFilter, Int>>(emptyMap())

    /**
     * [#1065] 遡って広げた行数の上限を最初の大きさに戻す（プロフィールを閉じたとき）。
     * 戻さないと、一度深く遡った人のプロフィールは開き直すたびに最大 [AUTHOR_ROWS_MAX] 行を読み、表も大きくなり続ける。
     */
    fun resetAuthorRowLimit(filter: ReqFilter) {
        authorRowLimits.update { it - filter }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun rowsFlow(filter: ReqFilter): Flow<List<Event>> {
        // [#135] 複合検索: SQL では広めに取り、AND/OR の締めは Kotlin 側で行う。
        if (filter.words.isNotEmpty()) return compositeSearchRows(filter)
        // [#1036] 「日本語」カラム: かなを含む投稿（＋フォロー中の人の投稿）を SQL で直接引く。
        if (filter.lang == ContentLang.JA && filter.hashtags.isEmpty() && filter.authors.isEmpty() &&
            filter.search.isNullOrBlank()
        ) return japaneseRows(filter)
        // [#1120] タグだけのカラム。タグが複数なら、どれかが付いた投稿を出す（REQ は全部のタグを聞いているのに、
        // 表示は最初のタグしか読んでいなかった）。2 つ以上のタグが付いた投稿は JOIN で重複するので 1 件にまとめる。
        if (filter.hashtags.isNotEmpty()) {
            return hashtagQuery(filter.hashtags).asFlow().mapToList(Dispatchers.Default).map { rows -> rows.distinctBy { it.id } }
        }
        return when {
            // [#134] プロフィール（投稿+リポスト）: kind:6/16 を含む要求は専用クエリで。
            filter.isAuthorsWithReposts() -> return authorRowLimits
                .map { it[filter] ?: AUTHOR_ROWS_INITIAL }
                .distinctUntilChanged()
                .flatMapLatest { limit ->
                    SqlInList.flow(filter.authors, SqlInList.newestEvents(limit)) {
                        q.feedAuthorsWithReposts(it, 0L, limit.toLong()).asFlow().mapToList(Dispatchers.Default)
                    }
                }
            // [#1122] リストのカラムなど、著者が多いと IN の変数が SQLite の上限を超えるので、分けて引く。
            filter.authors.isNotEmpty() -> return SqlInList.flow(filter.authors, SqlInList.newestEvents(300)) {
                q.feedByAuthors(it, 0L).asFlow().mapToList(Dispatchers.Default)
            }
            !filter.search.isNullOrBlank() -> q.feedBySearch(filter.search)
            // [#1093] リレーを指定したグローバルは、指定したリレーから届いた投稿だけ（ほかのカラムが別のリレーから
            // 受け取った投稿を混ぜない）。指定が無ければ DB の kind:1 全部。
            else -> columnRelays(filter).let { relays ->
                if (relays.isEmpty()) q.recentNotes(300L) else q.recentNotesFromRelays(relays, 300L)
            }
        }.asFlow().mapToList(Dispatchers.Default)
    }

    /** [#1120] タグのカラムの読み出し。1 つならそのタグ、複数ならどれか（t タグは小文字で索引している）。 */
    private fun hashtagQuery(hashtags: List<String>): app.cash.sqldelight.Query<Event> {
        val tags = hashtags.map { it.lowercase() }.distinct()
        return if (tags.size == 1) q.feedByHashtag(tags.single()) else q.feedByHashtagsAny(tags, 300L)
    }

    /**
     * [#1093] カラムの表示を「届いたリレー」で絞るなら、そのリレー（[ColumnRelayScope.of]）。
     * オフラインのデモ（ストア用スクリーンショット）はリレーから受け取らないので絞らない。
     */
    private fun columnRelays(filter: ReqFilter): List<String> =
        if (offline) emptyList() else ColumnRelayScope.of(filter)

    /**
     * [#1036] 「日本語」カラムのローカル読み出し。本文にかな（ひらがな・カタカナ・長音）を含む投稿を新しい順に。
     * [ReqFilter.withFollows] なら、自分のフォローの投稿はかなが無くても出す（フォローが変われば引き直す）。
     * [#1093] リレーを指定したカラムでは、かなを含む投稿は指定したリレーから届いたものだけ。フォローの投稿は、
     * 指定リレーに無くても届くよう読み込みリレーにも購読を張っている（[subscribeColumn]）ので、どのリレーから届いても出す。
     */
    private fun japaneseRows(filter: ReqFilter): Flow<List<Event>> {
        val relays = columnRelays(filter)
        return (if (filter.withFollows) follows else flowOf(emptyList())).flatMapLatest { followed ->
            // [#1122] フォローが多いと IN の変数が SQLite の上限を超えるので、分けて引く。
            SqlInList.flow(followed, SqlInList.newestEvents(LANG_ROWS.toInt())) { authors ->
                val query = when {
                    relays.isEmpty() && authors.isEmpty() -> q.notesByGlob(ContentLang.KANA_GLOB, LANG_ROWS)
                    relays.isEmpty() -> q.notesByGlobOrAuthors(ContentLang.KANA_GLOB, authors, LANG_ROWS)
                    authors.isEmpty() -> q.notesByGlobFromRelays(ContentLang.KANA_GLOB, relays, LANG_ROWS)
                    else -> q.notesByGlobFromRelaysOrAuthors(ContentLang.KANA_GLOB, relays, authors, LANG_ROWS)
                }
                query.asFlow().mapToList(Dispatchers.Default)
            }
        }
    }

    /**
     * [#135] キーワード・タグフィードのローカル読み出し（条件は OR）。
     *
     * [#259] 以前は `recentNotes(600)`＝「**全ノートの最新600件**」という共通の窓から Kotlin 側で
     * 絞り込んでいた。そのため他カラム（フォロー中/グローバル等）の新着が流れ込むと、検索リレーから
     * 取得した該当イベントが窓の外へ押し出され、**検索を繰り返すほど結果が数件に減る**不具合があった。
     * 窓をやめて、単語は `content LIKE`・タグは `event_tag` 索引で **SQL 側から直接**引き、
     * 各クエリ結果を id で重複排除して新しい順に並べる（母集合が窓に依存しなくなる）。
     */
    private fun compositeSearchRows(filter: ReqFilter): Flow<List<Event>> {
        val perQuery = SEARCH_ROWS_PER_QUERY
        val sources = buildList<Flow<List<Event>>> {
            filter.words.forEach { w ->
                add(q.searchNotesByWord(w.lowercase(), perQuery).asFlow().mapToList(Dispatchers.Default))
            }
            if (filter.hashtags.isNotEmpty()) {
                add(
                    q.feedByHashtagsAny(filter.hashtags.map { it.lowercase() }, perQuery)
                        .asFlow().mapToList(Dispatchers.Default),
                )
            }
        }
        if (sources.isEmpty()) return flowOf(emptyList())
        if (sources.size == 1) {
            return sources.first().map { it.take(SEARCH_ROWS_TOTAL) }.flowOn(Dispatchers.Default)
        }
        // 複数条件は OR。各クエリの結果を結合し、id で重複排除して新しい順に。
        return combine(sources) { lists ->
            lists.asSequence().flatMap { it.asSequence() }
                .distinctBy { it.id }
                .sortedByDescending { it.created_at }
                .take(SEARCH_ROWS_TOTAL)
                .toList()
        }.flowOn(Dispatchers.Default)
    }

    private fun ReqFilter.toProtocol(limit: Int) = Filter(
        authors = authors.ifEmpty { null },
        kinds = kinds.ifEmpty { listOf(1) },
        hashtags = hashtags.ifEmpty { null },
        eTags = channelId?.let { listOf(it) },  // NIP-28: kind:42 を #e でチャンネルに絞る
        search = search,
        limit = limit,
    )

    /**
     * kind:1 ノートを投稿（NIP-01）。
     * 署名 → 楽観的にローカル DB へ挿入（即時表示）→ publish_queue へ積み、各リレーへ送信。
     */
    suspend fun publishNote(content: String, contentWarning: String? = null) {
        // NIP-24/NIP-12: 本文中の #ハッシュタグ を 't' タグ / NIP-30: :shortcode: を emoji タグに。
        // [#5] NIP-36: センシティブ指定時は content-warning タグを付与（理由は任意）。
        // [#350] NIP-27: nostr:npub/nprofile メンションへ p タグ（無いと Bot 等の #p 購読に届かない）。
        val tags = hashtagsIn(content).map { listOf("t", it) } + emojiTagsIn(content) +
            Nip27.mentionPTags(content) +
            (if (contentWarning != null) listOf(listOf("content-warning", contentWarning)) else emptyList())
        val signed = publishSigned(UnsignedEvent(kind = 1, content = content, tags = withRelayHints(tags)))
        recordHashtags(content, signed.createdAt)
    }

    /**
     * [#13] 連投スレッド。[segments] を先頭から順に投稿し、2件目以降は NIP-10 で
     * root(先頭) と reply(直前) を e タグに付けて自己スレッド化する。
     */
    suspend fun publishThread(segments: List<String>, contentWarning: String? = null) {
        val segs = segments.map { it.trim() }.filter { it.isNotEmpty() }
        if (segs.isEmpty()) return
        var rootId: String? = null
        var prevId: String? = null
        var myPk: String? = null
        for (seg in segs) {
            val tags = buildList {
                if (rootId != null) {
                    // [#314] e タグ5番目に作者を入れる。自己スレッドなので root も直前も自分。
                    val me = myPk
                    add(if (me != null) listOf("e", rootId!!, "", "root", me) else listOf("e", rootId!!, "", "root"))
                    if (prevId != null && prevId != rootId) {
                        add(if (me != null) listOf("e", prevId!!, "", "reply", me) else listOf("e", prevId!!, "", "reply"))
                    }
                    me?.let { add(listOf("p", it)) }
                }
                addAll(hashtagsIn(seg).map { listOf("t", it) })
                addAll(emojiTagsIn(seg))
                // [#350] NIP-27 メンションの p タグ（自己スレッド用に積んだ自分の p と重複させない）。
                addAll(Nip27.mentionPTags(seg, mapNotNull { if (it.size >= 2 && it[0] == "p") it[1] else null }))
                // [#315] CW は全セグメントに付ける。1本目だけだと後続が素通しになり、
                // タイムラインでは各セグメントが独立したノートとして流れるため意味を成さない。
                if (contentWarning != null) add(listOf("content-warning", contentWarning))
            }
            val signed = publishSigned(UnsignedEvent(kind = 1, content = seg, tags = withRelayHints(tags)))
            recordHashtags(seg, signed.createdAt)
            if (rootId == null) { rootId = signed.id; myPk = signed.pubkey }
            prevId = signed.id
        }
    }

    // [#13] 投稿の下書き（未送信テキスト）を1枠だけ KV に保持。閉じたら保存/次回開いたら復元。
    fun saveDraft(text: String) = putSettingAsync(COMPOSE_DRAFT, text)
    fun loadDraft(): String = q.getSetting(COMPOSE_DRAFT).executeAsOneOrNull().orEmpty()
    fun clearDraft() = putSettingAsync(COMPOSE_DRAFT, "")

    /**
     * [#316] 連投で積んだセグメントの下書き。本文1枠の [saveDraft] とは別枠。
     *
     * 積んだぶんが保存されないと、5本書いたところでシートを閉じただけで全部消える。
     * 区切り文字ではなく JSON 配列で持つ（本文に何が入っていても壊れないため）。
     * [editIndex] は「本文がスレッドの何番目か」。復元時に順序を保つのに要る。
     */
    fun saveThreadDraft(segments: List<String>, editIndex: Int) {
        if (segments.isEmpty()) { clearThreadDraft(); return }
        val payload = buildJsonObject {
            put("edit", JsonPrimitive(editIndex))
            put("segs", JsonArray(segments.map { JsonPrimitive(it) }))
        }
        putSettingAsync(COMPOSE_THREAD_DRAFT, payload.toString())
    }

    /** 保存済みの連投下書き（セグメント列と本文の位置）。無ければ null。 */
    fun loadThreadDraft(): Pair<List<String>, Int>? = runCatching {
        val raw = q.getSetting(COMPOSE_THREAD_DRAFT).executeAsOneOrNull().orEmpty()
        if (raw.isBlank()) return null
        val o = json.parseToJsonElement(raw).jsonObject
        val segs = (o["segs"] as? JsonArray)?.map { it.jsonPrimitive.content } ?: return null
        if (segs.isEmpty()) return null
        segs to (o["edit"]?.jsonPrimitive?.content?.toIntOrNull() ?: segs.size).coerceIn(0, segs.size)
    }.getOrNull()

    fun clearThreadDraft() = putSettingAsync(COMPOSE_THREAD_DRAFT, "")

    /**
     * [#1137] 返信・引用の下書き（新規投稿とは別の 1 枠。相手の投稿の id を付ける）。規則は [ComposeDraft.nextSlot]。
     * 今の枠を読んでから書くので、KV の書き込みと同じ [relayDispatcher] で読む（先に積まれた書き込みを読み落とさない）。
     */
    internal fun saveContextDraft(target: ComposeDraft.Target, text: String) {
        scope.launch(relayDispatcher) {
            val next = ComposeDraft.nextSlot(q.getSetting(COMPOSE_CONTEXT_DRAFT).executeAsOneOrNull(), target, text)
            if (next != null) q.putSetting(COMPOSE_CONTEXT_DRAFT, next)
        }
    }
    internal fun loadContextDraft(target: ComposeDraft.Target): String =
        ComposeDraft.textFor(q.getSetting(COMPOSE_CONTEXT_DRAFT).executeAsOneOrNull(), target).orEmpty()
    internal fun clearContextDraft(target: ComposeDraft.Target) = saveContextDraft(target, "")

    /**
     * [#1102] アカウントごとに持つべき端末内の状態を捨てる: 投稿の下書き・検索履歴・会話ごとの DM の既読。
     * どれも公開鍵と結び付けずに KV に置いているので、アカウントが替わったら消す（前の人の書きかけを次の人に出さない）。
     * KV の書き込みと同じ [relayDispatcher] で消す（先に積まれた書き込みがあとから着地しないように）。
     */
    private fun clearAccountLocalState() {
        clearDraft(); clearThreadDraft()
        putSettingAsync(COMPOSE_CONTEXT_DRAFT, "")   // [#1137] 返信・引用の下書き
        clearSearchHistory()
        dmSeenByPeer.value = emptyMap()
        scope.launch(relayDispatcher) { q.deleteSettingsByPrefix(DM_SEEN_PREFIX) }
    }

    /**
     * [M8] NIP-25 リアクション（kind:7）。デフォルトは "+"（♡=いいね）。即時にカウント反映。
     * カスタム絵文字は [emoji]=":shortcode:" + [imageUrl] を渡すと NIP-30 の `emoji` タグを付ける。
     * "+" 以外はピッカーの「最近」（used_emoji）に記録する。
     */
    /**
     * kind:7 を送る。[announce] は絵文字ピッカーから送ったとき true にする（[#732] 送れたら
     * [reactionSentFlow] に流し、App が「◯◯ でリアクションしました」とトーストで知らせる）。
     * ♡ボタン（既定リアクション）はボタン自体の押下表示があるので知らせない。
     */
    suspend fun publishReaction(
        target: NostrEvent,
        emoji: String = "+",
        imageUrl: String? = null,
        announce: Boolean = false,
        announceAsMade: Boolean = false,
    ) {
        val tags = buildList {
            add(listOf("e", target.id))
            add(listOf("p", target.pubkey))
            add(listOf("k", target.kind.toString()))   // [#875] NIP-25: 対象の kind（kind:7 へのリアクションもある）
            if (imageUrl != null && emoji.length >= 2 && emoji.startsWith(":") && emoji.endsWith(":")) {
                add(listOf("emoji", emoji.substring(1, emoji.length - 1), imageUrl))
            }
        }
        publishSigned(UnsignedEvent(kind = 7, content = emoji, tags = withRelayHints(tags)))
        recordUsedEmoji(emoji, imageUrl)
        if (announce) reactionSent.tryEmit(ReactionSent(if (emoji == "+" || emoji.isEmpty()) "❤️" else emoji, made = announceAsMade))
    }

    /**
     * [#732] 絵文字ピッカーからのリアクションを送れた（署名して送信キューに積んだ）ときの表示名。App がトーストに出す。
     * [#775] [made] = 「絵文字を作る」で作った絵文字で、名前が自動（nostrism_…）。名前が意味をなさないので「作った絵文字で」と出す。
     */
    data class ReactionSent(val emoji: String, val made: Boolean = false)
    private val reactionSent = MutableSharedFlow<ReactionSent>(extraBufferCapacity = 4)
    fun reactionSentFlow(): SharedFlow<ReactionSent> = reactionSent.asSharedFlow()

    // ---- [#1024] Yo（nostr-yo）を送る・返す ----

    /** [#1024] Yo を送った結果。App がトーストで知らせる（通知の行はスクロールで消えるので、行では待たない）。 */
    enum class YoResult {
        /** 署名して送信待ちに積んだ（ほかのリアクションと同じ。受理できなければ未送信の再送に載る） */
        SENT,
        /** 相手の kind:0 が見つからなかった（Yo の対象が無いので送らない） */
        NO_PROFILE,
        /** 署名できなかった・ログインしていない など */
        FAILED,
    }
    private val yoResults = MutableSharedFlow<YoResult>(extraBufferCapacity = 4)
    fun yoResultFlow(): SharedFlow<YoResult> = yoResults.asSharedFlow()

    /** [#1024] いま Yo を送っている相手（ボタンを押せなくする）。 */
    private val yoSending = MutableStateFlow<Set<String>>(emptySet())
    fun yoSendingFlow(): StateFlow<Set<String>> = yoSending.asStateFlow()

    /**
     * [#1024] このセッションで Yo を送った相手 → その Yo の `created_at`。
     * 「返しました」は通知の組み直し（DB の変化 → 最大 200 行の整形）を待って付くので、送った直後は間が空く。その間に
     * 「Yo を返す」がまた押せると二重に返せてしまう。発行できた時点でここに入れ、ボタンはこれも見て「返しました」にする。
     */
    private val yoSentAt = MutableStateFlow<Map<String, Long>>(emptyMap())
    fun yoSentAtFlow(): StateFlow<Map<String, Long>> = yoSentAt.asStateFlow()

    /**
     * [#1024] [recipient] に Yo を送る（通知の「Yo を返す」・プロフィールの「Yo を送る」）。押したときだけ送る（自動では返さない）。
     * 処理は Repository のスコープで続け、結果は [yoResultFlow] に流す。同じ相手へ送っている間の 2 回目は無視する。
     */
    fun sendYo(recipient: String) {
        var started = false
        yoSending.update { started = recipient !in it; if (started) it + recipient else it }
        if (!started) return
        scope.launch {
            val result = try {
                sendYoNow(recipient)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                YoResult.FAILED
            } finally {
                yoSending.update { it - recipient }
            }
            yoResults.emit(result)
        }
    }

    /**
     * [#1024] 相手の最新の kind:0 を取りに行き、それへのリアクションとして Yo を発行する（SPEC: 対象は「署名の通る最新の kind:0」）。
     * 手元の DB は kind:0 を profile の表に展開して持ち、イベントの id を持っていないので、送るたびに取り直す。
     */
    internal suspend fun sendYoNow(recipient: String, fetchTimeoutMs: Long = Yo.FETCH_TIMEOUT_MS): YoResult {
        val me = myPubkey ?: return YoResult.FAILED
        if (recipient == me) return YoResult.FAILED
        val (profile, seenOn) = fetchLatestProfileEvent(recipient, fetchTimeoutMs) ?: return YoResult.NO_PROFILE
        // 取りに行っている間（数秒）にログアウト・アカウントの切り替えがあったら送らない（別の鍵で署名しない）。
        if (myPubkey != me) return YoResult.FAILED
        publishYo(recipient, profile.id, seenOn)
        return YoResult.SENT
    }

    /**
     * [#1024] Yo を署名して発行する。ほかのリアクションと同じ経路（[publishSigned]: DB に入れ、送信待ちに積む。`client` タグも付く）。
     *  - リレーヒントは、対象の kind:0 を受け取ったリレー（[seenOn]。公開のリレーのときだけ）。無ければ相手の書き込みリレー
     *  - 絵文字の画像は、設定の「Yo の絵文字」で選んだもの（[yoEmojiUrlFlow]。標準は nostr-yo の絵）
     *  - `created_at` は、その人から届いているいちばん新しい Yo より前にしない（[Yo.replyCreatedAt]）。相手の時計が進んでいる
     *    ときだけ未来の時刻になる（最大 10 分）。未来の時刻を受け付けないリレーでは、未送信の再送に回る
     */
    internal suspend fun publishYo(recipient: String, profileEventId: String, seenOn: String? = null): NostrEvent {
        val me = myPubkey
        val now = currentUnixTime()
        val receivedAt = withContext(Dispatchers.Default) {
            q.yoEventsBy(recipient).executeAsList().firstOrNull { Yo.recipientOf(it.toNostrEvent(), now) == me }?.created_at
        }
        val seenHint = seenOn?.let { normalizeRelayUrl(it) }?.takeIf { RelayHints.isPublic(it) }
        val hint = seenHint ?: withRelayHints(listOf(listOf("p", recipient))).first().getOrNull(2).orEmpty()
        val signed = publishSigned(
            Yo.unsigned(recipient, profileEventId, hint, Yo.replyCreatedAt(now, receivedAt), imageUrl = yoEmojiUrlState.value),
        )
        yoSentAt.update { it + (recipient to signed.createdAt) }
        return signed
    }

    /**
     * [#1024] [pubkey] の最新の kind:0（署名を確かめたもの）と、それを届けたリレー。見つからなければ null。
     * 送り先は 自分の読み込みリレー ∪ インデクサ ∪ 相手の書き込みリレー（手元に NIP-65 があれば）。
     * 1 件届いたら [Yo.FETCH_SETTLE_MS] だけ他のリレーを待ち、全リレーの EOSE が揃うか [timeoutMs] で打ち切る。
     * 届いた版は通常の取り込み経路にも流れる（プロフィールの表も新しくなる）。
     */
    private suspend fun fetchLatestProfileEvent(pubkey: String, timeoutMs: Long): Pair<NostrEvent, String?>? {
        val subId = "yo_profile_${pubkey.take(8)}_${Random.nextInt(1_000_000)}"
        val collector = OwnRefetchCollector()
        val mine = withContext(Dispatchers.Default) { q.allRelays().executeAsList().filter { it.read != 0L }.map { it.url } }
        val theirs = withContext(relayDispatcher) { nip65WriteByAuthor[pubkey].orEmpty().take(YO_AUTHOR_RELAYS) }
        val targets = (mine + indexerRelays + theirs).map { normalizeRelayUrl(it) }.filter { it.isNotBlank() }.toSet()
        ownRefetches.update { it + (subId to collector) }
        try {
            subscribeTargeted(subId, targets, Filter(kinds = listOf(0), authors = listOf(pubkey), limit = 1))
            withTimeoutOrNull(timeoutMs) {
                // 「1 件届いた」は、その人の kind:0 の形をしたものだけ数える（関係ないイベントを返すリレーで早く打ち切らない）
                combine(collector.events, collector.eose) { events, eose ->
                    events.any { it.kind == 0 && it.pubkey == pubkey } to (eose.size >= targets.size)
                }.first { (got, done) -> got || done }
                withTimeoutOrNull(Yo.FETCH_SETTLE_MS) { collector.eose.first { it.size >= targets.size } }
            }
        } finally {
            ownRefetches.update { it - subId }
            scheduleTransientCleanup(subId, delayMs = 3_000L)   // REQ と、インデクサなどへの一時接続を閉じる
        }
        val latest = withContext(Dispatchers.Default) {
            Yo.latestProfile(collector.events.value, pubkey) { EventCrypto.verify(it) }
        } ?: return null
        return latest to collector.seenOn.value[latest.id]
    }

    /**
     * [#775] ピッカーの「絵文字を作る」で作った絵文字でリアクションする（NIP-25 / NIP-30: content `:shortcode:` + emoji タグ）。
     * 絵文字リストへの登録は要らない。「自分の絵文字リストにも保存」がオンなら、送った後に足し、結果を [madeEmojiSavedFlow] に流す。
     */
    suspend fun publishMadeReaction(target: NostrEvent, made: MadeEmoji) {
        publishReaction(target, ":${made.shortcode}:", made.url, announce = true, announceAsMade = made.autoName)
        if (made.save) madeEmojiSaved.tryEmit(appendToEmojiList(CustomEmoji(made.shortcode, made.url)))
    }

    private val madeEmojiSaved = MutableSharedFlow<EmojiAppend>(extraBufferCapacity = 4)
    /** [#775] ピッカーで作った絵文字を自分の絵文字リストに足した結果（リアクションの成否とは別に App がトーストで知らせる）。 */
    fun madeEmojiSavedFlow(): SharedFlow<EmojiAppend> = madeEmojiSaved.asSharedFlow()

    /**
     * [#6] NIP-56 通報。kind:1984 で対象の投稿/ユーザーを報告する。
     * [type] は "illegal"/"spam"/"nudity"/"profanity"/"impersonation"/"malware"/"other"。
     * 児童の安全に関わる内容は "illegal" を用いる。[reason] は任意の補足。
     * [#961] 送り先はほかの発行と同じ（書き込みリレー ∪ 接続中のリレー。[publishSigned]）。開発者のリレーへ特別には送らない。
     */
    suspend fun reportNote(target: NostrEvent, type: String, reason: String = "") {
        val tags = listOf(
            listOf("e", target.id, type),
            listOf("p", target.pubkey),
        )
        publishSigned(UnsignedEvent(kind = 1984, content = reason, tags = tags))
        notifyDeveloper(DeveloperNotice.report(target.pubkey, target.id, type, reason))   // [#961]
    }

    /** [#95] NIP-56 ユーザー通報。対象イベントの無い通報は p タグにレポートタイプを付す。 */
    suspend fun reportUser(pubkey: String, type: String, reason: String = "") {
        publishSigned(UnsignedEvent(kind = 1984, content = reason, tags = listOf(listOf("p", pubkey, type))))
        notifyDeveloper(DeveloperNotice.report(pubkey, null, type, reason))   // [#961]
    }

    /**
     * [#961] 開発者へ、暗号化した DM（NIP-17）でブロック・通報を知らせる（[DeveloperNotice]）。相手からは見えない。
     *  - 送り先は開発者の DM リレー（kind:10050）と [DeveloperNotice.FALLBACK_RELAY]。自分宛ての控えは作らない
     *    （自分の DM の一覧に出さない）
     *  - NIP-44 を使えない署名者では送らない（諦める。2026-11-05 決定）。開発者自身の操作でも送らない
     *  - 送信待ち（publish_queue）に積むので、受理を確認できなければ未送信の再送（[retryUnsent]。回数の上限つき）に任せる
     *  - 呼び出し側を待たせない（隠す・トーストは先に済ませる）。失敗は握る
     */
    private fun notifyDeveloper(text: String) {
        scope.launch {
            try {
                val signer = SignerProvider.current()
                if (SignerCap.NIP44 !in signer.capabilities) return@launch
                val me = myPubkey ?: signer.publicKeyHex()
                if (me == DeveloperNotice.PUBKEY) return@launch
                val now = currentUnixTime()
                val tags = listOf(listOf("p", DeveloperNotice.PUBKEY))
                val rumorJson = buildJsonObject {
                    put("id", Nip01.eventId(me, now, 14, tags, text)); put("pubkey", me); put("created_at", now); put("kind", 14)
                    putJsonArray("tags") { tags.forEach { t -> add(buildJsonArray { t.forEach { add(it) } }) } }
                    put("content", text)
                }.toString()
                // NIP-17: seal / wrap の created_at は直近 2 日内でずらす（DM の送信と同じ）
                fun rnd() = now - Random.nextLong(0, 2 * 24 * 3600)
                val wrap = Nip17.wrap(signer, rumorJson, DeveloperNotice.PUBKEY, rnd(), rnd())
                val relays = (fetchDmRelaysFor(DeveloperNotice.PUBKEY) + DeveloperNotice.FALLBACK_RELAY)
                    .map { normalizeRelayUrl(it) }.distinct()
                val payload = RelayProtocol.event(wrap)
                q.enqueuePublishTo(wrap.id, payload, now, 0, json.encodeToString(relays), null)
                registerAck(wrap.id)
                publishToRelays(payload, relays)
                confirmPublish(wrap.id, notify = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                println("Nostrism notifyDeveloper failed: $e")
            }
        }
    }

    /** [#961] 設定の「ミュート・ブロック」でブロックに変えた人を、開発者に知らせる（⋯ のブロックと同じ）。 */
    fun notifyDeveloperOfBlocks(pubkeys: Collection<String>) {
        pubkeys.forEach { notifyDeveloper(DeveloperNotice.block(it, null)) }
    }

    /**
     * [#961] 開発者のリレーへの送信待ち（#951。[DEVELOPER_OUTBOX_KEY]）はもう使わない。
     * 前の版で溜まった分は送らずに捨てる（起動のたびに消す。無ければ何もしない）。
     */
    private fun discardDeveloperOutbox() {
        scope.launch(relayDispatcher) { q.deleteSetting(DEVELOPER_OUTBOX_KEY) }
    }

    /** リアクションピッカーの「最近」用に、飛ばした絵文字を記録（"+"/空は対象外）。 */
    private fun recordUsedEmoji(content: String, imageUrl: String?) {
        if (content == "+" || content.isEmpty()) return
        val now = currentUnixTime()
        q.insertUsedEmojiIfAbsent(content, imageUrl, now)
        q.touchUsedEmoji(now, imageUrl, content)
    }

    /** リアクションピッカー: 自分のカスタム絵文字（NIP-51 kind:10030/30030 由来）一覧。 */
    fun customEmojisFlow(): Flow<List<CustomEmoji>> =
        q.allCustomEmojis().asFlow().mapToList(Dispatchers.Default).map { rows ->
            rows.map { CustomEmoji(it.shortcode, it.image_url) }
        }

    /** リアクションピッカー: 過去に飛ばした絵文字（最近/よく使う順）。 */
    fun recentEmojisFlow(): Flow<List<UsedEmoji>> =
        q.usedEmojisByRecency().asFlow().mapToList(Dispatchers.Default).map { rows ->
            rows.map { UsedEmoji(it.content, it.image_url) }
        }

    /**
     * [M8-counts] ♡ のトグル。未リアクションなら "+" を送信、既にリアクション済みなら
     * NIP-09 削除イベント(kind:5)で取り消し、ローカルからも除去する（ハイライト/数が即反映）。
     */
    suspend fun toggleReaction(target: NostrEvent) = reactWithDefault(target)

    /**
     * [M16] ♡ボタン＝デフォルトリアクションのトグル。未リアクションなら設定のデフォルト内容で kind:7、
     * 既に同じデフォルト内容で付けていれば NIP-09 削除(kind:5)で取り消す。
     * （絵文字ピッカーからのリアクションは publishReaction で何度でも重ねられる＝ここでは触らない）
     */
    suspend fun reactWithDefault(target: NostrEvent) {
        val pk = myPubkey ?: SignerProvider.current().publicKeyHex().also {
            myPubkey = it; myPubkeyFlow.value = it
        }
        val (content, img) = defaultReactionState.value
        val stored = normalizedDefaultReaction()
        val mineId = q.myReactionIdForContent(pk, target.id, stored).executeAsOneOrNull()
        if (mineId != null) {
            // [#319] k タグを付けて NIP-09 の推奨形に揃える。ローカルは deleted_event にも
            // 残す（消したリアクションが再取得で戻り、押した状態に見えるのを防ぐ）。
            publishSigned(
                UnsignedEvent(kind = 5, content = "", tags = listOf(listOf("e", mineId), listOf("k", "7"))),
            )
            q.transaction { forgetEventLocally(mineId, currentUnixTime()) }
        } else {
            publishReaction(target, content, img)
        }
    }

    /** デフォルトリアクションを KV から復元（未設定は "+"＝❤️）。start() から呼ぶ。 */
    private fun loadDefaultReaction() {
        val c = q.getSetting(DEFAULT_REACTION_CONTENT).executeAsOneOrNull()?.ifBlank { null } ?: "+"
        val img = q.getSetting(DEFAULT_REACTION_IMAGE).executeAsOneOrNull()?.ifBlank { null }
        defaultReactionState.value = c to img
    }

    /** デフォルトリアクションを設定（設定画面のピッカーから）。content=":shortcode:" のときは imageUrl も保存。 */
    fun setDefaultReaction(content: String, imageUrl: String?) {
        defaultReactionState.value = content to imageUrl
        putSettingAsync(DEFAULT_REACTION_CONTENT, content)
        putSettingAsync(DEFAULT_REACTION_IMAGE, imageUrl ?: "")
    }

    /**
     * [M8] NIP-18 リポスト（kind:6）。content は空でよく、表示側は e タグから元ノートを解決する。
     * [#411] e タグの relay URL は NIP-18 で MUST（"That tag MUST include a relay URL as its third entry"）。
     */
    suspend fun publishRepost(target: NostrEvent) {
        // [#805][#875] kind:1 以外（リアクション・チャットの発言・コメント等）は kind:16 + k タグ（NIP-18）。
        publishSigned(
            UnsignedEvent(
                kind = Reposts.kindFor(target.kind), content = "",
                tags = withRelayHints(listOf(listOf("e", target.id), listOf("p", target.pubkey))) + Reposts.extraTags(target.kind),
            ),
        )
    }

    /**
     * [M10] NIP-18 引用リポスト（kind:1）。q タグ + p タグで参照し、本文末尾に nostr:nevent… を添える。
     * 表示側は q タグから引用元を解決して埋め込みカードにする（toFollowingNoteUi）。
     */
    suspend fun publishQuote(target: NostrEvent, text: String, contentWarning: String? = null) {
        // [#350] NIP-27 メンションの p タグ（引用先の作者と重複させない）。
        // [#411] q タグは NIP-18 の `["q", id, relay, pubkey]`。ヒントを埋めてから、本文の参照にも
        // 同じヒントを入れた nevent を使う（以前は note1 でリレー情報を持てなかった）。
        val tags = withRelayHints(
            listOf(listOf("q", target.id, "", target.pubkey), listOf("p", target.pubkey)) +
                hashtagsIn(text).map { listOf("t", it) } + emojiTagsIn(text) +
                Nip27.mentionPTags(text, listOf(target.pubkey)) +
                (if (contentWarning != null) listOf(listOf("content-warning", contentWarning)) else emptyList()),
        )
        val hint = tags.first().getOrNull(2)?.takeIf { it.isNotEmpty() }
        val ref = runCatching {
            Nip19.hexToNevent(target.id, author = target.pubkey, relays = listOfNotNull(hint), kind = target.kind)
        }.getOrNull()
        val body = if (ref != null) (if (text.isBlank()) "nostr:$ref" else "$text\nnostr:$ref") else text
        val signed = publishSigned(UnsignedEvent(kind = 1, content = body, tags = tags))
        recordHashtags(text, signed.createdAt)
    }

    /**
     * [M8] NIP-10 返信（kind:1）。本文の #タグも 't' 化する。
     *
     * [#314] 以前は返信先が何であっても `["e", id, "", "reply"]` 1本を付けていた。
     * そのためトップレベル投稿への返信が他クライアントから「ルート不明の返信」に見え、
     * スレッド途中への返信では root が落ちて元スレッドから切り離されていた。
     * 組み立ては Nip10.replyTags に移し、root を解決したうえで仕様どおりに並べる。
     */
    // ---- [#319] NIP-09 削除リクエスト（kind:5）----

    /**
     * 自分のイベントに削除リクエストを出す。
     *
     * **これは「消してください」という依頼であって、消えたことの保証ではない。**
     * リレーが尊重するかは相手次第で、既に取り込んだクライアントが表示を続けることもある。
     * UI 側でもその旨を明示すること。
     *
     * タグは `["e", <id>]` ＋ `["k", <kind>]`。addressable(30000-39999) は id だけだと
     * 版が変わると効かないので `["a", "<kind>:<pubkey>:<d>"]` も付ける。
     * [reason] は content に入る（任意。空でよい）。
     *
     * ローカルは即座に消す。リレーが尊重しなくても手元からは見えなくなるほうが期待に近い。
     * 消した id は [deleted_event] に残し、再取得しても復活させない。
     */
    suspend fun requestDelete(event: NostrEvent, reason: String = ""): Boolean = runCatching {
        val me = myPubkey ?: SignerProvider.current().publicKeyHex().also {
            myPubkey = it; myPubkeyFlow.value = it
        }
        // 他人のイベントに削除リクエストを出しても無意味（リレーは作者一致を見る）。
        if (event.pubkey != me) return false
        val tags = buildList {
            add(listOf("e", event.id))
            add(listOf("k", event.kind.toString()))
            if (event.kind in 30_000..39_999) {
                val d = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: ""
                add(listOf("a", "${event.kind}:${event.pubkey}:$d"))
            }
        }
        publishSigned(UnsignedEvent(kind = 5, content = reason, tags = tags))
        forgetEventLocally(event.id, currentUnixTime())
        if (event.kind in 30_000..39_999) {
            val d = event.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: ""
            forgetAddrLocally(event.kind, event.pubkey, d, currentUnixTime())
        }
        true
    }.getOrElse {
        println("Nostrism requestDelete failed: $it")
        false
    }

    /**
     * 受信した削除リクエストを反映する。
     *
     * **作者本人のものだけ効かせる。** そうしないと、他人が `["e", <あなたの投稿>]` を含む
     * kind:5 を投げるだけで手元から消せてしまう。
     * [#1132] 手元に対象が無いとき（起動時に取り直すと、新しい順に返すリレーでは kind:5 が先に届く）は、
     * 「id + 依頼者の公開鍵」で覚えておき、あとで届いた本体の作者が依頼者と一致したときだけ [ingest] で捨てる。
     */
    private fun ingestDeletion(e: NostrEvent) {
        e.tags.forEach { t ->
            if (t.size < 2) return@forEach
            when (t[0]) {
                "e" -> {
                    val row = q.eventById(t[1]).executeAsOneOrNull()
                    if (row == null) {
                        if (DeletionRequests.isEventId(t[1])) q.markEventDeleted(DeletionRequests.pendingKey(t[1], e.pubkey), e.createdAt)
                        return@forEach
                    }
                    if (row.pubkey == e.pubkey) forgetEventLocally(t[1], e.createdAt)
                }
                "a" -> {
                    // "<kind>:<pubkey>:<d>"。pubkey が座標に入っているので作者を確認できる。
                    val parts = t[1].split(":")
                    if (parts.size < 3) return@forEach
                    val kind = parts[0].toIntOrNull() ?: return@forEach
                    if (parts[1] != e.pubkey) return@forEach
                    forgetAddrLocally(kind, parts[1], parts.drop(2).joinToString(":"), e.createdAt)
                }
            }
        }
    }

    /**
     * 手元から消し、再取得で復活しないよう id を覚える。
     * [#1103] 送信待ちからも外す。外さないと、未送信のまま消した投稿・リアクションを [retryUnsent] があとで送り、
     * 手元には出ないまま（届いたエコーは削除済みとして捨てる）公開される。
     */
    private fun forgetEventLocally(id: String, deletedAt: Long) {
        q.markEventDeleted(id, deletedAt)
        q.dequeuePublish(id)
        q.deleteTagsForEvent(id)
        q.deleteRelaysForEvent(id)   // [#1093]
        q.deleteEventById(id)
    }

    /** addressable を座標で消す。削除リクエストより新しい版は残す（再公開したものまで消さない）。 */
    private fun forgetAddrLocally(kind: Int, pubkey: String, d: String, deletedAt: Long) {
        q.markAddrDeleted("$kind:$pubkey:$d", deletedAt)
        // [#1132] d はタグ索引に無いので、版の tags_json で照合する。
        q.addrVersionsUpTo(kind.toLong(), pubkey, deletedAt).executeAsList()
            .filter { DeletionRequests.dTagOf(parseTags(it.tags_json)) == d }
            .forEach { q.deleteTagsForEvent(it.id); q.deleteEventById(it.id) }
    }

    suspend fun publishReply(target: NostrEvent, text: String, contentWarning: String? = null) {
        // [#314] 返信先のタグは **DB から引き直す**。タイムライン経路の NoteUi は再コンポーズ
        // 最適化のため event.tags を空で持つ（toFollowingNoteUi の [#140]）ので、渡ってきた
        // target.tags をそのまま信じると root が解決できず、スレッド途中への返信でも
        // 「返信先＝ルート」と誤って組み立ててしまう（＝元スレッドから切り離される）。
        val targetTags = target.tags.ifEmpty {
            q.eventById(target.id).executeAsOneOrNull()?.let { parseTags(it.tags_json) }.orEmpty()
        }
        // [#380] NIP-22 コメント(kind:1111)への返信は kind:1111 で発行してツリーの一貫性を保つ。
        // それ以外（新規コメント・kind:1 への返信）は従来どおり kind:1（旧クライアント互換）。
        if (target.kind == Nip22.KIND) {
            val nip22Tags = Nip22.replyTags(target.id, target.pubkey, targetTags)
            val inheritedPs22 = nip22Tags.mapNotNull { if (it.size >= 2 && (it[0] == "p" || it[0] == "P")) it[1] else null }
            val tags = nip22Tags +
                hashtagsIn(text).map { listOf("t", it) } + emojiTagsIn(text) +
                Nip27.mentionPTags(text, inheritedPs22) +
                (if (contentWarning != null) listOf(listOf("content-warning", contentWarning)) else emptyList())
            val signed = publishSigned(UnsignedEvent(kind = Nip22.KIND, content = text, tags = withRelayHints(tags)))
            recordHashtags(text, signed.createdAt)
            return
        }
        // ルート作者は e タグ5番目に入れる。ローカルに無ければ省く（無理に埋めない）。
        val rootId = rootOf(targetTags)
        val rootAuthor = if (rootId == null || rootId == target.id) target.pubkey
        else q.eventById(rootId).executeAsOneOrNull()?.pubkey
        val nip10Tags = Nip10.replyTags(
            targetId = target.id, targetPubkey = target.pubkey, targetTags = targetTags,
            rootAuthor = rootAuthor, selfPubkey = myPubkey,
        )
        // [#350] NIP-27 メンションの p タグ。NIP-10 で継承済みの p（返信相手・スレッド参加者）
        // とは重複させない。返信文中で新たに呼んだ相手にだけ足す。
        val inheritedPs = nip10Tags.mapNotNull { if (it.size >= 2 && it[0] == "p") it[1] else null }
        val tags = nip10Tags +
            hashtagsIn(text).map { listOf("t", it) } + emojiTagsIn(text) +
            Nip27.mentionPTags(text, inheritedPs) +
            (if (contentWarning != null) listOf(listOf("content-warning", contentWarning)) else emptyList())
        val signed = publishSigned(UnsignedEvent(kind = 1, content = text, tags = withRelayHints(tags)))
        recordHashtags(text, signed.createdAt)
    }

    /**
     * 署名 → 楽観的にローカル DB へ挿入（即時表示）→ publish_queue へ積み、各リレーへ送信。
     * 署名済みイベントを返す（ハッシュタグ記録の createdAt 等に使う）。
     */
    /**
     * NIP-89: 公開コンテンツイベントに `["client","Nostrism"]` を付与する（既にあれば触らない）。
     * 対象は投稿/返信/引用(1)・リポスト(6/16)・リアクション(7)・パブリックチャット(42) のみ。
     * プロフィール(0)/フォロー(3)/削除(5)/各種リスト(10000/10002/10030)/DM 等には付けない。
     */
    private fun withClientTag(unsigned: UnsignedEvent): UnsignedEvent {
        if (unsigned.kind !in CLIENT_TAG_KINDS) return unsigned
        if (unsigned.tags.any { it.firstOrNull() == "client" }) return unsigned
        return unsigned.copy(tags = unsigned.tags + listOf(listOf("client", CLIENT_NAME)))
    }

    private suspend fun publishSigned(unsigned: UnsignedEvent, notify: Boolean = true): NostrEvent {
        val signed = SignerProvider.current().sign(withClientTag(unsigned))
        val payload = RelayProtocol.event(signed)
        // kind:7 は ingest と同じ正規化("+"/空→❤️)でローカル保存し、集約表示と整合させる。
        val storedContent =
            if (signed.kind == 7) (if (signed.content == "+" || signed.content.isEmpty()) "❤️" else signed.content)
            else signed.content
        // 本体とタグ索引を原子的に書く。別々だと索引前の瞬間を読んだクエリが
        // 「e タグの無い kind:7」を観測してしまう(#78)。
        q.transaction {
            q.insertEvent(signed.id, signed.pubkey, signed.kind.toLong(), signed.createdAt, storedContent, tagsToJson(signed.tags), signed.sig)
            indexTags(signed)
            q.enqueuePublish(signed.id, payload, signed.createdAt, 0)
        }
        // NIP-65 outbox: write(Outbox) リレー ∪ 接続中(Inbox)リレーへ配信する。
        // [#423] 送る前に受理待ちを登録する（先に OK が返ってきても取りこぼさない）。
        registerAck(signed.id)
        publishTo(payload)
        scope.launch { confirmPublish(signed.id, notify = notify) }
        return signed
    }

    // ---- [#423] 送信の受理確認（NIP-01 OK）と未送信の再送 ----

    /**
     * 自分が送ったイベントがリレーから返ってきたら、それも受理の証拠とみなす。
     * NIP-01 はリレーに OK を返すよう求めているが、返さないリレーもある。そういうリレーだけに
     * 書いている人は、届いているのに毎回「未送信」になってしまう。
     *  - 待っている id なら受理として記録（[recordAck] は待っていない id を無視する）
     *  - 自分のイベントなら未送信からも外す（再起動をまたいで待っていない分）
     */
    private fun confirmByEcho(origins: List<Pair<NostrEvent, String>>) {
        val me = myPubkey
        origins.forEach { (e, url) ->
            recordAck(e.id, url)
            if (e.pubkey == me) q.dequeuePublish(e.id)
        }
    }

    /** 受理を待っている event id → 受理したリレー。待っていない id の OK は記録しない。 */
    private val ackWaiters = MutableStateFlow<Map<String, Set<String>>>(emptyMap())

    /** 受理待ちを登録する。**送る前に**呼ぶ（先に OK が返ってきても取りこぼさないように）。 */
    private fun registerAck(id: String) = ackWaiters.update { it + (id to (it[id] ?: emptySet())) }

    private fun recordAck(id: String, relay: String) =
        ackWaiters.update { m -> m[id]?.let { m + (id to (it + relay)) } ?: m }

    /** どれかのリレーが受理するのを最大 [timeoutMs] 待つ。受理されたら true。終わったら登録を外す。 */
    private suspend fun awaitAck(id: String, timeoutMs: Long = PublishAck.TIMEOUT_MS): Boolean = try {
        withTimeoutOrNull(timeoutMs) { ackWaiters.first { !it[id].isNullOrEmpty() } } != null
    } finally {
        ackWaiters.update { it - id }
    }

    /**
     * 受理を確認できたら未送信から外し、できなければ試行回数を増やして残す。
     * [notify] なら確認できなかったことを画面へ知らせる（トースト）。
     */
    private suspend fun confirmPublish(id: String, notify: Boolean): Boolean {
        val ok = awaitAck(id)
        if (ok) q.dequeuePublish(id) else {
            q.bumpPublishAttempts(id)
            if (notify) notifyPublishUnconfirmed()
        }
        return ok
    }

    /** 未送信の通知（画面側でトーストにする）。オフラインで連投したときに何度も出さないよう間引く。 */
    private val _publishUnconfirmed = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    fun publishUnconfirmedFlow(): SharedFlow<Unit> = _publishUnconfirmed.asSharedFlow()
    private var lastUnconfirmedNoticeAt = 0L
    private fun notifyPublishUnconfirmed() {
        val now = currentUnixTime()
        if (now - lastUnconfirmedNoticeAt < PublishAck.RETRY_MIN_INTERVAL_SEC) return
        lastUnconfirmedNoticeAt = now
        _publishUnconfirmed.tryEmit(Unit)
    }

    /** 1件を送り直して受理を確認する。配信先が決まっているもの（DM の gift wrap）はそこへ送る。 */
    private suspend fun resend(row: app.nostrdeck.db.Publish_queue): Boolean {
        // [#1103] 一覧を読んだあとに消されたものは送らない（削除と再送が重なったとき）
        if (q.isEventDeleted(row.event_id).executeAsOne() > 0L) { q.dequeuePublish(row.event_id); return false }
        registerAck(row.event_id)
        val targets = row.relays?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() }
        if (targets != null) publishToRelays(row.payload, targets) else publishTo(row.payload)
        return confirmPublish(row.event_id, notify = false)
    }

    @kotlin.concurrent.Volatile private var lastRetryAt = 0L

    /**
     * 未送信を送り直す（復帰時・再接続時）。同じ署名済みイベントを送るので二重投稿にならない。
     * 間隔の制限と試行回数の上限つき（上限を超えたものは手動の [retryUnsentNow] でだけ送る）。
     */
    fun retryUnsent() {
        val now = currentUnixTime()
        val previous = lastRetryAt
        if (now - previous < PublishAck.RETRY_MIN_INTERVAL_SEC) return
        lastRetryAt = now   // 続けて呼ばれても 1 回だけ走るよう、先に起点を進める
        scope.launch(Dispatchers.Default) {
            // [#1125] つながっているリレーが無いあいだは再送しない（送れない試行で回数を使い切らない）。
            // 走らせなかったので、間隔の起点は戻す（つながった時点ですぐ試せるように）。
            val connected = withContext(relayDispatcher) { relays.values.count { it.state.value == RelayConnState.CONNECTED } }
            if (!PublishAck.canRetryNow(connected, now, previous)) { lastRetryAt = previous; return@launch }
            q.pendingPublishes().executeAsList()
                .filter { PublishAck.shouldAutoRetry(it.attempts) }
                .forEach { row -> launch { resend(row) } }
        }
    }

    /** 画面の「再送」。[localId] は画面上の行の id（投稿は event id、DM は rumor id）。上限に関係なく送る。 */
    fun retryUnsentNow(localId: String) {
        scope.launch(Dispatchers.Default) {
            q.publishesByLocalId(localId).executeAsList().forEach { row -> launch { resend(row) } }
        }
    }

    /**
     * 画面の「下書きに戻す」。未送信の投稿の本文を投稿画面の下書きへ移し、手元の投稿と未送信を消す。
     * 既に下書きがあれば後ろに足す（上書きしない）。本文は publish_queue の署名済み JSON から取る
     * （起動時のタイムライン消去は未送信を残すが、念のため event 表には頼らない）。
     */
    suspend fun unsentToDraft(localId: String): Boolean = withContext(Dispatchers.Default) {
        val row = q.publishesByLocalId(localId).executeAsList().firstOrNull() ?: return@withContext false
        val content = runCatching {
            json.parseToJsonElement(row.payload).jsonObject["content"]?.jsonPrimitive?.contentOrNull
        }.getOrNull() ?: return@withContext false
        val existing = loadDraft()
        saveDraft(if (existing.isBlank()) content else "$existing\n\n$content")
        q.transaction {
            q.dequeuePublish(row.event_id)
            q.deleteTagsForEvent(localId); q.deleteRelaysForEvent(localId); q.deleteEventById(localId)
        }
        true
    }

    /**
     * 署名済みイベント JSON を配信する。配信先は write リレー ∪ 接続中リレー。
     * 接続中(=Inbox/read)のものはそのまま送り、未接続の write 専用リレーへは
     * 一時接続を張って送信し、フラッシュ後に閉じる（購読は張らない）。
     */
    private suspend fun publishTo(payload: String) = withContext(relayDispatcher) {
        val writeUrls = q.allRelays().executeAsList().filter { it.write != 0L }.map { it.url }
        val connectedUrls = relays.keys.toList()
        (writeUrls + connectedUrls).toSet().forEach { url ->
            val c = relays[url]
            if (c != null) c.publish(payload) else scope.launch { publishTransient(url, payload) }
        }
    }

    /** 指定リレー**のみ**へ配信する（NIP-17 DM: 受信者/自分の kind:10050 リレーへ届けるため）。 */
    private suspend fun publishToRelays(payload: String, urls: Collection<String>) = withContext(relayDispatcher) {
        urls.map { normalizeRelayUrl(it) }.filter { it.startsWith("wss://") || it.startsWith("ws://") }.toSet()
            .forEach { url ->
                val c = relays[url]
                if (c != null) c.publish(payload) else scope.launch { publishTransient(url, payload) }
            }
    }

    /** 未接続の write 専用リレーへ一時接続で1イベントを配信する（購読なし・送信後に閉じる）。 */
    private suspend fun publishTransient(url: String, payload: String) {
        if (offline) return   // [store]
        val c = RelayClient(url, scope)
        // [#423] 一時接続でも OK を拾う。以前は受信を誰も読んでおらず、書き込み専用リレーや
        // 相手の DM リレー（ほぼ常に一時接続）の受理が見えなかった。DM は毎回「未送信」になっていた。
        val okJob = scope.launch {
            c.messages.collect { m ->
                if (m is RelayMessage.Ok && PublishAck.isAccepted(m.accepted, m.message)) recordAck(m.eventId, c.url)
            }
        }
        c.start()
        c.publish(payload)  // outgoing は BUFFERED。接続確立後にフラッシュされる。
        delay(PublishAck.TIMEOUT_MS)   // 受理を待つ間は開けておく（送信フレームを流す猶予も兼ねる）
        okJob.cancel()
        c.stop()
    }

    /** レコメンド用に使用したハッシュタグを記録（最近順）。 */
    private fun recordHashtags(content: String, ts: Long) {
        hashtagsIn(content).forEach { tag ->
            q.insertHashtagIfAbsent(tag, ts)
            q.touchHashtag(ts, tag)
        }
    }

    /** [#393] 使ったことのあるハッシュタグ（最終使用日つき・新しい順）。整理画面の一覧用。 */
    fun usedHashtagsWithTimeFlow(): Flow<List<UsedHashtag>> =
        q.usedHashtagsWithTime().asFlow().mapToList(Dispatchers.Default)
            .map { rows -> rows.map { UsedHashtag(it.tag, it.last_used) } }

    /** 投稿で使ったハッシュタグ（最近順・タグのみ）。ComposeSheet のサジェスト/チップに使う。[#395] 同じクエリから導出。 */
    fun usedHashtagsFlow(): Flow<List<String>> =
        usedHashtagsWithTimeFlow().map { rows -> rows.map { it.tag } }

    /**
     * [#399] 使ったタグの履歴を1件消す（整理画面のゴミ箱）。ピン留め（kind:30015）は別管理なので影響しない。
     * 再度そのタグで投稿すれば履歴には戻る。
     */
    fun deleteUsedHashtag(tag: String) {
        val t = tag.trim().removePrefix("#").lowercase()
        if (t.isNotBlank()) q.deleteUsedHashtag(t)
    }

    // ---- [#393] ピン留めハッシュタグ（NIP-51 kind:30015 / d=pinned）----
    // 購読・受信ゲート・State+KV は [pinnedRep]（OwnReplaceable）。ここは発行方式（楽観+デバウンス）だけ。

    /** 自分のピン留めハッシュタグ（表示順）。KV キャッシュ → 受信した 30015 で更新。 */
    fun pinnedHashtagsFlow(): StateFlow<List<String>> = pinnedRep.state

    /** 手元の版（一覧 + at）。reconcile とロールバックの単位。 */
    private fun pinnedCache() = PinnedCache(pinnedRep.state.value, pinnedRep.at)

    private fun commitPinned(cache: PinnedCache) = pinnedRep.commit(PinnedHashtags.toTags(cache.tags), cache.at)

    /** デバウンス発行の失敗通知（ComposeSheet がトーストする）。 */
    fun pinnedHashtagsErrors(): SharedFlow<Unit> = pinnedHashtagsErrors

    /**
     * ピン留めを置き換える（チップ長押し用）。正規化・重複除去・上限 [PinnedHashtags.MAX] で切り詰めて
     * 即時に StateFlow/KV へ反映し、30015 の発行は連打対策に 300ms デバウンスする。
     *
     * 楽観更新では created_at も「今」へ進める。これで 300ms 内に届く古い 30015 のエコーが
     * [updatePinnedHashtags] のゲートで弾かれ、編集を上書き・再発行する競合が起きない。
     * 発行は呼び出し時に捕捉した一覧を使う（発行時に State を読み直さない）。
     * 発行に失敗したら（署名不可等）編集前の版へ戻し、[pinnedHashtagsErrors] へ通知する。
     */
    fun setPinnedHashtags(tags: List<String>) {
        val norm = PinnedHashtags.normalizeList(tags)
        if (norm == pinnedRep.state.value) return
        if (pinnedRollback == null) pinnedRollback = pinnedCache()
        commitPinned(PinnedCache(norm, maxOf(currentUnixTime(), pinnedRep.at)))
        pinnedPublishJob?.cancel()
        pinnedPublishJob = scope.launch {
            delay(300)
            // [#478] 発行前に取り直す。楽観更新の前の版（rollback）より新しい版がリレーにあれば、この編集は捨てて
            // 最新版を採る（他の端末で変えたピン留めを消さない）。楽観更新中は受信を止めているので
            // 手元への反映は待たず、取り直した版を直接使う。
            val basedOnAt = pinnedRollback?.at ?: 0L
            val r = refetchOwnReplaceable(PinnedHashtags.KIND, PinnedHashtags.D_TAG, haveLocal = basedOnAt > 0L)
            val latest = (r as? OwnRefetch.Result.Reached)?.latest
            if (r is OwnRefetch.Result.Reached && latest != null && OwnRefetch.isStale(latest, basedOnAt)) {
                pinnedRollback = null
                pinnedRep.commit(latest.tags, latest.createdAt)
                ownListErrors.tryEmit(OwnListError.STALE)
                return@launch
            }
            if (r is OwnRefetch.Result.Unreachable) ownListErrors.tryEmit(OwnListError.UNREACHABLE)
            val ok = r is OwnRefetch.Result.Reached && publishPinnedHashtagsNow(norm)
            if (ok) {
                pinnedRollback = null
            } else {
                pinnedRollback?.let { commitPinned(it) }
                pinnedRollback = null
                pinnedHashtagsErrors.tryEmit(Unit)
            }
        }
    }

    /** 整理画面の「保存」。即時に 30015 を発行し、成否を返す（成功時はキャッシュも更新）。 */
    suspend fun savePinnedHashtags(tags: List<String>): Boolean {
        val norm = PinnedHashtags.normalizeList(tags)
        pinnedPublishJob?.cancel()
        pinnedRollback = null
        // [#478] 整理画面の下書きも新しい版が届くと置き換わる。保存時点の手元の版より新しい版があれば止める。
        val basedOnAt = pinnedRep.at
        val r = refreshOwn(PinnedHashtags.KIND, PinnedHashtags.D_TAG) { pinnedRep.at } as? OwnRefetch.Result.Reached
            ?: return false
        if (OwnRefetch.isStale(r.latest, basedOnAt)) { ownListErrors.tryEmit(OwnListError.STALE); return false }
        return publishPinnedHashtagsNow(norm)
    }

    /** 30015 を発行し、成功なら署名時刻でキャッシュを確定する。 */
    private suspend fun publishPinnedHashtagsNow(tags: List<String>): Boolean = runCatching {
        if (!SignerProvider.hasSession()) return@runCatching false
        val signed = publishSigned(
            UnsignedEvent(kind = PinnedHashtags.KIND, content = "", tags = PinnedHashtags.toTags(tags)),
        )
        // 自分の最新版として記録し、購読エコーで古い扱いされないようにする。
        commitPinned(PinnedCache(tags, signed.createdAt))
        pinnedRepublishArmed = false
        true
    }.getOrDefault(false)

    /**
     * 受信した自分の 30015（d=pinned）。新しい版ならキャッシュを置き換え、古い版は無視する。
     * KV 復元直後の初回受信でローカルの方が新しく内容も違えば（未発行のまま終了した等）、
     * ローカルを正として1回だけ再発行する（2回目以降は古いエコーが来ても無視＝再発行ループを防ぐ）。
     * 共通ゲート（[OwnReplaceable.accept]）ではなく [PinnedHashtags.reconcile] を使うのは、この再発行判定のため。
     */
    private fun updatePinnedHashtags(e: NostrEvent) {
        val cache = pinnedCache()
        when (PinnedHashtags.reconcile(cache, e, myPubkey)) {
            is PinnedReconcile.Accept -> {
                pinnedRepublishArmed = false
                // 楽観更新中（未発行）の編集を、同時刻以降の受信で潰さない。
                if (pinnedRollback != null && pinnedPublishJob?.isActive == true) return
                pinnedRep.commit(e.tags, e.createdAt)
            }
            PinnedReconcile.Republish -> {
                if (!pinnedRepublishArmed) return
                pinnedRepublishArmed = false
                val local = cache.tags
                scope.launch { publishPinnedHashtagsNow(local) }
            }
            PinnedReconcile.Ignore -> Unit
        }
    }

    /**
     * 本文から #ハッシュタグ を抽出（小文字化・重複除去・順序保持）。
     * Unicode 対応（日本語タグも可）：'#' の後、letter/digit/'_' が続く範囲を1タグとする。
     */
    private fun hashtagsIn(content: String): List<String> {
        val out = LinkedHashSet<String>()
        var i = 0
        while (i < content.length) {
            if (content[i] == '#') {
                val start = i + 1
                var j = start
                while (j < content.length && (content[j].isLetterOrDigit() || content[j] == '_')) j++
                if (j > start) out.add(content.substring(start, j).lowercase())
                i = j
            } else i++
        }
        return out.toList()
    }

    /**
     * 本文中の `:shortcode:` を自分の既知カスタム絵文字と照合し、NIP-30 `["emoji", code, url]` を返す。
     * 未知の shortcode は無視（画像 URL が無いとタグにできないため）。投稿/返信/引用に付与する。
     */
    private fun emojiTagsIn(content: String): List<List<String>> {
        val codes = Regex(""":([A-Za-z0-9_+-]+):""").findAll(content).map { it.groupValues[1] }.toSet()
        if (codes.isEmpty()) return emptyList()
        val known = q.allCustomEmojis().executeAsList().associate { it.shortcode to it.image_url }
        return codes.mapNotNull { code -> known[code]?.let { url -> listOf("emoji", code, url) } }
    }

    /** [#109][#350] 本文中の `nostr:npub/nprofile` メンションを hex pubkey へ復号（重複除去・復号失敗は無視）。 */
    private fun mentionPubkeysIn(content: String): List<String> = Nip27.mentionPubkeys(content)

    // ---- kind:0 バッチ解決 ----
    private val authorRequests = Channel<String>(Channel.UNLIMITED)

    private fun requestProfile(pubkey: String) {
        authorRequests.trySend(pubkey)
    }

    /**
     * kind:0 を**インデクサ系リレー**からも確実に取得する（DM相手のアイコン/名前が接続中リレーに
     * 無い場合の取りこぼし対策）。一時接続で kind:0/10002 を要求し、通常の profile 解決と統合する。
     */
    private fun requestProfileFromIndexers(pubkeys: List<String>) {
        val targets = pubkeys.filter { it.isNotBlank() }.distinct()
        if (targets.isEmpty()) return
        scope.launch(relayDispatcher) {
            indexerRelays.forEach { url ->
                val u = normalizeRelayUrl(url)
                if (!relays.containsKey(u) && hintRelays.size < HINT_RELAY_CAP && hintRelays.add(u)) ensureRelay(u)
            }
        }
        // kind:0（プロフィール）と kind:10002（NIP-65 リレーリスト）をインデクサ集合へ要求。
        val subId = "idx_profiles_${targets.first().take(6)}"
        subscribeTargeted(subId, indexerRelays.toSet(),
            Filter(kinds = listOf(0, 10002), authors = targets, limit = targets.size * 2))
        // [#50] 用が済んだらインデクサへの一時接続を閉じる（リストに無いリレーの常駐を防ぐ）。
        scheduleTransientCleanup(subId)
    }

    /**
     * [#1112] DM を復号したときの、相手のプロフィールのインデクサへの要求。一度聞いた公開鍵は聞き直さない
     * （以前は 1 通ごとに同じ相手の REQ をインデクサへ出し直していた）。DM 画面を開いたときは [fetchProfilesNow] が毎回聞く。
     */
    private fun requestDmProfilesOnce(pubkeys: List<String>) {
        scope.launch(relayDispatcher) {
            val fresh = DmProfileAsk.fresh(dmProfileAsked, pubkeys)
            if (fresh.isEmpty()) return@launch
            dmProfileAsked += fresh
            while (dmProfileAsked.size > DmProfileAsk.CAP) dmProfileAsked.remove(dmProfileAsked.first())
            requestProfileFromIndexers(fresh)
        }
    }

    /** [#1112] DM の復号でインデクサへプロフィールを聞いた公開鍵（古いものから忘れる）。relayDispatcher 上でだけ触る。 */
    private val dmProfileAsked = LinkedHashSet<String>()

    /** 本文中の `nostr:npub/nprofile`（接頭辞任意）を hex に復号し、表示名解決のため kind:0 を要求する。 */
    private fun requestMentionedProfiles(content: String) {
        Nip27.mentionPubkeys(content).forEach { requestProfile(it) }
    }

    // ---- [M10] イベント id バッチ解決（返信先の親ノートなど未キャッシュ分を取得） ----
    private val eventRequests = Channel<String>(Channel.UNLIMITED)

    /**
     * 引用/返信の解決のために一時接続したリレーヒント集合（NIP-19/NIP-10 の relay ヒント）。
     * 重複接続と接続数の暴発を防ぐため上限つき。ステータス表示からは除外する（設定リレーのみ表示）。
     */
    private val hintRelays = mutableSetOf<String>()

    // ---- [#411] 発行イベントに載せるリレーヒント ----

    /** 受信元の記録: event id → 受け取ったリレー（正規化 URL・重複なし）。relayDispatcher 上でのみ触る。 */
    private val seenOnByEvent = LruCache<String, MutableList<String>>(SEEN_ON_CAP)
    /** 著者 pubkey → 最後にその人のイベントを受け取ったリレー。`p` タグのヒントの最後の手がかり。 */
    private val lastSeenByAuthor = LruCache<String, String>(SEEN_ON_CAP)
    /** AUTH を要求してきたリレー。制限付きで他人が読めない可能性があるのでヒントには出さない。 */
    private val authRequestedRelays = mutableSetOf<String>()

    private suspend fun recordSeenOn(origins: List<Pair<NostrEvent, String>>) = withContext(relayDispatcher) {
        for ((e, url) in origins) {
            val list = seenOnByEvent[e.id] ?: mutableListOf<String>().also { seenOnByEvent.put(e.id, it) }
            if (url !in list) list.add(url)
            lastSeenByAuthor.put(e.pubkey, url)
        }
    }

    /**
     * タグ列の空いているヒント枠を埋める（[RelayHints.fill]）。ヒント元は
     * 受信元∩著者write → 著者write → 受信元 の順（[RelayHints.pick]）。
     * 自分のイベント/自分の p は、自分のリレー表で write 有効なものを著者 write として使う
     * （自分の投稿は ingest を通らないので受信元の記録が無い）。
     * 3要素目がヒントでないタグを持つイベント（kind:1984 通報の `["e", id, <type>]` 等）には使わない。
     */
    private suspend fun withRelayHints(tags: List<List<String>>): List<List<String>> {
        val me = myPubkey
        val myWrite = q.allRelays().executeAsList().filter { it.write != 0L }.map { normalizeRelayUrl(it.url) }
        return withContext(relayDispatcher) {
            val excluded = authRequestedRelays + SEARCH_RELAYS.map { normalizeRelayUrl(it) }
            fun writeOf(pk: String) = if (pk == me) myWrite else nip65WriteByAuthor[pk].orEmpty()
            fun eventHint(id: String): String {
                val author = q.eventById(id).executeAsOneOrNull()?.pubkey
                return RelayHints.pick(seenOnByEvent[id].orEmpty(), author?.let(::writeOf).orEmpty(), excluded)
            }
            fun pubkeyHint(pk: String) = RelayHints.pick(listOfNotNull(lastSeenByAuthor[pk]), writeOf(pk), excluded)
            RelayHints.fill(tags, ::eventHint, ::pubkeyHint)
        }
    }

    /** [#411] 共有用 nevent に入れるリレーヒント（最大1本）。取れなければ空。 */
    suspend fun relayHintsFor(eventId: String): List<String> =
        listOfNotNull(withRelayHints(listOf(listOf("e", eventId))).first().getOrNull(2)?.takeIf { it.isNotEmpty() })

    /**
     * [#124] naddr（kind+著者+dタグ）を event id へ解決する。
     * DB に既存ならそれを返し、無ければ接続中リレー + リレーヒントへ #d 付き REQ を投げて
     * 取り込まれるのを最大 [timeoutMs] 待つ。見つからなければ null。
     */
    // [#124] resolveAddress 実行中の kind。addressable(3xxxx) は基本 whitelist 外なので、
    // 解決の間だけ ingest が event テーブルへ保存できるようにする。
    private val addressKindsWanted = mutableSetOf<Int>()

    suspend fun resolveAddress(
        kind: Int,
        author: String,
        dTag: String,
        hints: List<String> = emptyList(),
        timeoutMs: Long = 6000,
    ): String? {
        fun dbLookup(): String? = q.eventsByKindAuthor(kind.toLong(), author).executeAsList()
            .firstOrNull { row ->
                runCatching { parseTags(row.tags_json).any { it.size >= 2 && it[0] == "d" && it[1] == dTag } }
                    .getOrDefault(false)
            }?.id
        dbLookup()?.let { return it }

        // ヒントリレーへ一時接続（requestEvent と同じ規則・接続数上限つき）。
        if (hints.isNotEmpty()) {
            withContext(relayDispatcher) {
                for (raw in hints) {
                    val url = normalizeRelayUrl(raw)
                    if (relays.containsKey(url)) continue
                    if (!externalRelayAllowed(url)) continue   // [#1101]
                    if (hintRelays.size >= HINT_RELAY_CAP) break
                    if (hintRelays.add(url)) ensureRelay(url)
                }
            }
        }
        val subId = "addr_${kind}_${author.take(8)}_${dTag.hashCode()}"
        addressKindsWanted.add(kind)
        subscribeAll(subId, Filter(kinds = listOf(kind), authors = listOf(author), dTags = listOf(dTag), limit = 1))
        var found: String? = null
        var waited = 0L
        while (found == null && waited < timeoutMs) {
            delay(300); waited += 300
            found = dbLookup()
        }
        unsubscribeAll(subId)
        addressKindsWanted.remove(kind)
        return found
    }

    /**
     * イベント id の取得を要求する。[hints] があれば、そのリレー（未接続なら上限内で一時接続）
     * にも REQ が届くようにする。接続済み/ヒント無しなら従来どおり接続中リレーへ問い合わせる。
     * [#101] nostr:nevent1… ディープリンク（リレーヒント付き）からも呼ぶため公開。
     */
    fun requestEvent(id: String, hints: List<String> = emptyList()) {
        // [#1084] ヒントのリレーには、そのリレーへの限定 REQ で聞く（[hintedEventBatchLoop]）。
        if (hints.isNotEmpty()) hintedEventRequests.trySend(id to hints)
        eventRequests.trySend(id)
    }

    // ---- [#1084] ヒントのリレーへのイベント取得 ----
    private val hintedEventRequests = Channel<Pair<String, List<String>>>(Channel.UNLIMITED)
    private val hintFetchPlanner = HintFetchPlanner()
    private var hintReqSeq = 0

    /**
     * [#1084] ヒント付きの取得要求をまとめ、リレーごとに ids の限定 REQ を送る。
     *  - 同じ（リレー, id）は 1 度しか聞かない。聞くものが無いリレーにはつながない（[HintFetchPlanner]）
     *  - 一時接続の数は [HINT_RELAY_CAP] まで（あふれた分は、次に要求されたときに聞く）
     *  - REQ は [hintFetchOpenMs] で閉じ、用の済んだ一時接続も閉じる（[scheduleTransientCleanup]）
     * フィードを組み直すたびに同じ要求が来るので、以前はそのたびにつなぎ直していた。
     */
    private suspend fun hintedEventBatchLoop() {
        val pending = ArrayList<Pair<String, List<String>>>()
        while (true) {
            pending.add(hintedEventRequests.receive())
            withTimeoutOrNull(400) {
                while (true) pending.add(hintedEventRequests.receive())
            }
            val batch = pending.map { (id, hints) ->
                // [#1101] もうつないであるリレー（自分のリレーなど）はそのまま。新しくつなぐ先は公開の wss:// だけ
                id to hints.map { normalizeRelayUrl(it) }.filter { relayKnown(it) || externalRelayAllowed(it) }
            }
            pending.clear()
            if (offline) continue   // [store]
            withContext(relayDispatcher) {
                val plan = hintFetchPlanner.plan(
                    batch, listRelays = listRelays, connected = relays.keys,
                    openSlots = HINT_RELAY_CAP - hintRelays.size,
                )
                plan.forEach { (url, ids) ->
                    if (!relays.containsKey(url)) hintRelays.add(url)
                    ids.chunked(HINT_FETCH_CHUNK).forEach { chunk ->
                        val subId = "evhint-${hintReqSeq++}"
                        subscribeTargeted(subId, setOf(url), Filter(ids = chunk, limit = chunk.size))
                        scheduleTransientCleanup(subId, delayMs = hintFetchOpenMs)
                    }
                }
            }
        }
    }

    /**
     * [#791] イベント 1 件を取って待つ（本文リンクの kind で開き先を決めるため）。
     * 手元（event テーブル）にあればそれを返す。無ければ接続中リレー + [hints] へ ids 指定の一時 REQ を投げ、
     * 届くのを最大 [timeoutMs] 待つ。問い合わせた接続中のリレーがすべて EOSE を返しても届かなければ、
     * そこで諦めて null（無いイベントのために上限まで待たせない）。
     *
     * kind:40（チャンネル作成）は取り込みで event テーブルに保存しないので、DB ではなく届いたイベントを
     * 直接受け取る（[OwnRefetchCollector] の受け口を借りる）。届いたものは通常の取り込み経路にも流れる。
     */
    suspend fun fetchEvent(id: String, hints: List<String> = emptyList(), timeoutMs: Long = 6_000): NostrEvent? {
        withContext(Dispatchers.Default) { q.eventById(id).executeAsOneOrNull() }?.let {
            return NostrEvent(it.id, it.pubkey, it.kind.toInt(), it.created_at, it.content, parseTags(it.tags_json), it.sig)
        }
        val subId = "evone_${id.take(16)}_${Random.nextInt(1_000_000)}"
        val collector = OwnRefetchCollector()
        ownRefetches.update { it + (subId to collector) }
        try {
            // ヒントリレーへ一時接続（requestEvent と同じ規則・接続数上限つき）。EOSE を待つ数は
            // 「いま繋がっているリレー + 今回繋ぎに行くヒント」（落ちているリレーの EOSE は来ないので数えない）。
            val asked = withContext(relayDispatcher) {
                var added = 0
                for (raw in hints) {
                    val url = normalizeRelayUrl(raw)
                    if (relays.containsKey(url)) continue
                    if (!externalRelayAllowed(url)) continue   // [#1101]
                    if (hintRelays.size >= HINT_RELAY_CAP) break
                    if (hintRelays.add(url)) { ensureRelay(url); added++ }
                }
                relays.values.count { it.state.value == RelayConnState.CONNECTED } + added
            }
            subscribeAll(subId, Filter(ids = listOf(id), limit = 1))
            withTimeoutOrNull(timeoutMs) {
                combine(collector.events, collector.eose) { events, eose -> events to eose }
                    .first { (events, eose) -> events.any { it.id == id } || (asked > 0 && eose.size >= asked) }
            }
        } finally {
            ownRefetches.update { it - subId }
            unsubscribeAll(subId)
        }
        return withContext(Dispatchers.Default) {
            collector.events.value.firstOrNull { it.id == id && EventCrypto.verify(it) }
        }
    }

    private var eventReqSeq = 0

    /**
     * [#1102] 「一度聞いた公開鍵・id は聞き直さない」記録の世代。キャッシュの消去・アカウントの切り替えで進める。
     * 記録そのものは各ループの中にあるので、ループが世代の変化を見て自分で捨てる。記録を残したまま profile / event を
     * 消すと、消したものへの [requestProfile] / [requestEvent] が無視され、名前・アイコン・引用元が再起動まで戻らない。
     */
    @kotlin.concurrent.Volatile private var fetchMemoGeneration = 0

    /** [#1102] 取得済みの記録（プロフィール・id・ヒントのリレー）を捨てる。手元のキャッシュを消したときに呼ぶ。 */
    private fun resetFetchMemos() {
        fetchMemoGeneration++
        scope.launch(relayDispatcher) { hintFetchPlanner.reset() }
    }

    private suspend fun eventBatchLoop() {
        val requested = mutableSetOf<String>()
        val pending = mutableSetOf<String>()
        var generation = fetchMemoGeneration
        while (true) {
            val first = eventRequests.receive()
            if (generation != fetchMemoGeneration) { generation = fetchMemoGeneration; requested.clear() }   // [#1102]
            if (first !in requested) pending.add(first)
            withTimeoutOrNull(400) {
                while (true) {
                    val next = eventRequests.receive()
                    if (next !in requested) pending.add(next)
                }
            }
            if (pending.isEmpty()) continue
            val batch = pending.toList()
            requested.addAll(pending)
            pending.clear()
            // 「今回の新規 id だけ」を一意の subId で取得する。
            // 累積 id を1つの sub に積み続けるとフィルタが肥大化し、リレーの ids 上限
            // （strfry/Damus は ~1000）を超えた時点で REQ ごと拒否され、以降の id 解決が
            // 全滅する（引用元/返信元が一切展開されなくなる）。バッチ毎に新しい sub にする。
            batch.chunked(500).forEach { chunk ->
                val subId = "events-${eventReqSeq++}"
                subscribeAll(subId, Filter(ids = chunk, limit = chunk.size))
                // 蓄積イベントは EOSE 後すぐ届く。一定時間で CLOSE して sub を溜めない。
                scope.launch { delay(10_000); unsubscribeAll(subId) }
            }
        }
    }

    private var profileReqSeq = 0

    private suspend fun profileBatchLoop() {
        val requested = mutableSetOf<String>()
        val pending = mutableSetOf<String>()
        var generation = fetchMemoGeneration
        while (true) {
            val first = authorRequests.receive()
            if (generation != fetchMemoGeneration) { generation = fetchMemoGeneration; requested.clear() }   // [#1102]
            if (first !in requested) pending.add(first)
            withTimeoutOrNull(400) {
                while (true) {
                    val next = authorRequests.receive()
                    if (next !in requested) pending.add(next)
                }
            }
            if (pending.isEmpty()) continue
            val batch = pending.toList()
            requested.addAll(pending)
            pending.clear()
            // 「今回の新規 pubkey だけ」を一意の subId で取得する（id 解決ループと同じ理由）。
            // 累積 authors を1つの "profiles" sub に積み続けるとフィルタが肥大化し、リレーの
            // フィルタ要素上限（strfry 等 ~1000）を超えた時点で REQ ごと拒否され、以降の
            // kind:0 解決が全滅する＝プロフィールが二度と更新されなくなる（実報告 #244）。
            batch.chunked(500).forEach { chunk ->
                val subId = "profiles-${profileReqSeq++}"
                subscribeAll(subId, Filter(kinds = listOf(0), authors = chunk, limit = chunk.size))
                // 蓄積イベント（kind:0）は EOSE 後すぐ届く。一定時間で CLOSE して sub を溜めない。
                scope.launch { delay(10_000); unsubscribeAll(subId) }
            }
        }
    }

    // 受信イベントの取り込みキュー。ソケット読取スレッドを塞がないよう trySend で流し込み、
    // [ingestLoop] がまとめて署名検証＋1トランザクション書き込みする。
    // [#411] 受信元リレー URL を添える（発行イベントに載せるリレーヒントの元）。
    private val ingestChannel = Channel<Pair<NostrEvent, String>>(Channel.UNLIMITED)

    // ---- [NIP-42] AUTH ----
    /** AUTH 応答ポリシー（既定=自分/DMリレーのみ）。KV 永続。 */
    private val authPolicyState = MutableStateFlow(AuthPolicy.DM_AND_MINE)
    fun authPolicyFlow(): StateFlow<AuthPolicy> = authPolicyState
    private fun loadAuthPolicy() {
        authPolicyState.value = when (q.getSetting(AUTH_POLICY).executeAsOneOrNull()) {
            "off" -> AuthPolicy.OFF; "always" -> AuthPolicy.ALWAYS; else -> AuthPolicy.DM_AND_MINE
        }
    }
    fun setAuthPolicy(p: AuthPolicy) {
        authPolicyState.value = p
        putSettingAsync(AUTH_POLICY, when (p) { AuthPolicy.OFF -> "off"; AuthPolicy.ALWAYS -> "always"; AuthPolicy.DM_AND_MINE -> "dm" })
        reevaluateAuth()   // [#887] 見送っていたチャレンジに応答する（OFF → 常に、など）
    }

    /** [#887] リレーごとの AUTH の状態（チャレンジ・送信済み・成立・失敗・成立後に送り直すもの）。relayDispatcher 上でだけ触る。 */
    private val authTracker = RelayAuthTracker()
    /** [#887] 送った kind:22242 の id → その OK を待つ側。relayDispatcher 上でだけ触る。 */
    private val authOkWaiters = mutableMapOf<String, CompletableDeferred<Pair<Boolean, String>>>()
    /** ポリシー判定: この URL の AUTH 要求に応答するか。 */
    private fun shouldAuth(url: String): Boolean = when (authPolicyState.value) {
        AuthPolicy.OFF -> false
        AuthPolicy.ALWAYS -> true
        AuthPolicy.DM_AND_MINE -> {
            val u = normalizeRelayUrl(url)
            val mine = q.allRelays().executeAsList().map { normalizeRelayUrl(it.url) }.toSet()
            val dm = myPubkey?.let { dmRelaysByAuthor.value[it] }?.map { normalizeRelayUrl(it) }?.toSet() ?: emptySet()
            u in mine || u in dm
        }
    }

    /**
     * [NIP-42][#887] 保留中のチャレンジに kind:22242 で応答する（relayDispatcher 上）。
     * 「応答済み」は OK true を受けてから。署名できなかったら保留のまま残し、次の契機（[reevaluateAuth]）で試す。
     * 成立したら購読を since 無しで張り直し（制限で届いていなかった kind:1059 等を取り直す）、
     * auth-required で弾かれていた EVENT を送り直す。以前は署名の前に応答済みにし、OK を待たず 300ms で張り直していた。
     */
    private suspend fun tryAuth(client: RelayClient) {
        val key = normalizeRelayUrl(client.url)
        val challenge = authTracker.challengeToAnswer(key) ?: return
        if (!shouldAuth(key)) { authTracker.onSkipped(key); return }
        authTracker.onSigning(key)
        val signed = try {
            SignerProvider.current().sign(
                UnsignedEvent(
                    kind = 22242, content = "",
                    tags = listOf(listOf("relay", client.url), listOf("challenge", challenge)),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            authTracker.onSignFailed(key, (t.message ?: t::class.simpleName ?: "sign failed").take(80))
            return
        }
        // 署名を待つ間に切断された・別のチャレンジが来たなら、この署名は送らない
        if (relays[key] !== client || authTracker.status(key)?.challenge != challenge) return
        val waiter = CompletableDeferred<Pair<Boolean, String>>()
        authOkWaiters[signed.id] = waiter
        authTracker.onSent(key, signed.id)
        client.publish(RelayProtocol.auth(signed))
        val result = try {
            withTimeoutOrNull(AUTH_OK_TIMEOUT_MS) { waiter.await() }
        } finally {
            authOkWaiters.remove(signed.id)
        }
        when {
            // OK を返さないリレーでも、従来どおり購読は張り直す（制限イベントの取り直し）
            result == null -> { authTracker.onNoOk(key); if (relays[key] === client) client.resendSubscriptions(authConfirmed = false) }
            result.first -> afterAuth(client, key)
            else -> Unit   // 失敗の理由は onOkForAuth が記録済み（接続モニタに出る）
        }
    }

    /** [#887] AUTH 成立後: 購読を since 無しで張り直し、auth-required で弾かれていた EVENT を送り直す。 */
    private fun afterAuth(client: RelayClient, key: String) {
        if (relays[key] !== client) return
        client.resendSubscriptions()
        authTracker.takeDeferredPublishes(key).forEach { id -> publishPayloadOf(id)?.let { client.publish(it) } }
    }

    /**
     * [#887] 送った EVENT の JSON。publish_queue にある間だけ（受理されて消えていれば null）。
     * DB の event 行からは作らない（kind:7 は保存時に content を正規化していて、組み立て直すと署名が合わない）。
     */
    private fun publishPayloadOf(eventId: String): String? = q.publishPayloadById(eventId).executeAsOneOrNull()

    /** [#887] この接続で受けた OK。送った kind:22242 への OK なら待ち側へ渡す。auth-required で弾かれた EVENT は成立後に送り直すよう覚える。 */
    private suspend fun onOkForAuth(client: RelayClient, msg: RelayMessage.Ok) {
        val key = normalizeRelayUrl(client.url)
        if (authTracker.onOk(key, msg.eventId, msg.accepted, msg.message)) {
            authOkWaiters[msg.eventId]?.complete(msg.accepted to msg.message)
            return
        }
        if (msg.accepted || !RelayAuthTracker.isAuthRequired(msg.message)) return
        if (authTracker.status(key)?.authed == true) return   // 認証済みでも弾かれた＝そのリレーの制限。送り直さない
        authTracker.onPublishAuthRequired(key, msg.eventId)
        tryAuth(client)
    }

    /** [#887] auth-required で閉じられた REQ。成立前なら応答を試みる（成立後に全部張り直す）。成立後なら 1 回だけその REQ を張り直す。 */
    private suspend fun onClosedAuthRequired(client: RelayClient, subId: String) {
        val key = normalizeRelayUrl(client.url)
        val first = authTracker.onClosedAuthRequired(key, subId)
        if (authTracker.status(key)?.authed == true) {
            if (first) client.resubscribe(subId)
        } else {
            tryAuth(client)
        }
    }

    /** [#887] 条件が変わった（ログイン・ポリシー・自分のリレー・DM リレー）ので、見送っていたチャレンジに応答し直す。 */
    private fun reevaluateAuth() {
        scope.launch(relayDispatcher) {
            authTracker.pending().forEach { url ->
                relays[url]?.let { c -> scope.launch(relayDispatcher) { tryAuth(c) } }
            }
        }
    }

    private fun onMessage(msg: RelayMessage, client: RelayClient) {
        when (msg) {
            is RelayMessage.Event -> {
                // [#1101] 一時的につないだリレーからは、頼んだ購読に合うイベントだけを取り込む
                if (!acceptsEventFrom(normalizeRelayUrl(client.url), msg.subscriptionId, msg.event)) return
                ingestChannel.trySend(msg.event to client.url)
                coverageSubs.value[msg.subscriptionId]?.let {   // [#955]
                    coverageSignals.trySend(
                        CoverageSignal.Received(it.columnId, normalizeRelayUrl(client.url), msg.event.createdAt, older = it.olderSeq != null),
                    )
                }
                // [#478] 取り直しの一時 REQ は結果を直接集める（取り込み経路にも流すので手元の状態も追いつく）。
                ownRefetches.value[msg.subscriptionId]?.let { c ->
                    c.seenOn.update { if (msg.event.id in it) it else it + (msg.event.id to client.url) }   // [#1024]
                    c.events.update { it + msg.event }
                }
            }
            // [NIP-42][#887] AUTH は relayDispatcher(直列)で処理し、同じチャレンジへの重複応答を防ぐ。
            is RelayMessage.Auth -> scope.launch(relayDispatcher) {
                val key = normalizeRelayUrl(client.url)
                authRequestedRelays.add(key)   // [#411] ヒントには出さない
                if (msg.challenge.isNotBlank() && authTracker.onChallenge(key, msg.challenge)) tryAuth(client)
            }
            // [#17] EOSE = 蓄積イベント送信完了。どこか1リレーから来たらそのカラムを「読込済み」に。
            is RelayMessage.Eose -> {
                columnLoadedState.value = columnLoadedState.value + msg.subscriptionId
                coverageSubs.value[msg.subscriptionId]?.let {   // [#955]
                    coverageSignals.trySend(CoverageSignal.Eose(it.columnId, normalizeRelayUrl(client.url), it.olderSeq))
                }
                ownRefetches.value[msg.subscriptionId]?.eose?.update { it + client.url }   // [#478]
            }
            // [#423] 送信の受理確認。待っている id だけ記録する。[#887] AUTH の OK と auth-required は別に扱う。
            is RelayMessage.Ok -> {
                if (PublishAck.isAccepted(msg.accepted, msg.message)) recordAck(msg.eventId, client.url)
                scope.launch(relayDispatcher) { onOkForAuth(client, msg) }
            }
            // [#887] 認証が要ると閉じられた REQ は、AUTH 成立後に張り直す。
            is RelayMessage.Closed -> if (RelayAuthTracker.isAuthRequired(msg.message)) {
                scope.launch(relayDispatcher) { onClosedAuthRequired(client, msg.subscriptionId) }
            }
            else -> {}
        }
    }

    // [#17] カラム(サブスク)別の「初期読込完了(EOSE受信済み)」集合。空表示とロード表示の判別に使う。
    private val columnLoadedState = MutableStateFlow<Set<String>>(emptySet())
    fun columnLoadedFlow(): StateFlow<Set<String>> = columnLoadedState

    // ---- [#475][#478] 自分の置換可能イベントを書き換える直前の取り直し ----

    /** 取り直し用の一時 REQ で届いたイベントと、EOSE を返したリレー（[onMessage] から積む）。 */
    private class OwnRefetchCollector {
        val events = MutableStateFlow<List<NostrEvent>>(emptyList())
        val eose = MutableStateFlow<Set<String>>(emptySet())
        /** [#1024] イベント id → 最初に届けたリレー（Yo のリレーヒントに使う） */
        val seenOn = MutableStateFlow<Map<String, String>>(emptyMap())
    }
    private val ownRefetches = MutableStateFlow<Map<String, OwnRefetchCollector>>(emptyMap())

    /** [#478] 自分のリストの編集を止めた理由。App がトーストで知らせる。 */
    enum class OwnListError {
        /** 最新版を取り直せなかった（どのリレーからも応答が無い）。手元の古い版で上書きしないよう止めた */
        UNREACHABLE,
        /** 編集を始めた後に、他の端末・クライアントで更新されていた。最新版を読み込んだので操作し直してもらう */
        STALE,
    }
    private val ownListErrors = MutableSharedFlow<OwnListError>(extraBufferCapacity = 4)
    fun ownListErrorFlow(): SharedFlow<OwnListError> = ownListErrors.asSharedFlow()

    /**
     * [#475][#478] 自分の置換可能イベントを read ∪ write ∪ インデクサから取り直す（規則は [OwnRefetch]）。
     * 全リレーの EOSE が揃うか [ownRefetchTimeoutMs]（通常は [OwnRefetch.TIMEOUT_MS]）で打ち切る。届いた版は通常の取り込み経路にも流れる。
     */
    private suspend fun refetchOwnReplaceable(kind: Int, dTag: String? = null, haveLocal: Boolean = true): OwnRefetch.Result {
        val me = myPubkey ?: return OwnRefetch.Result.Unreachable
        val subId = "ownref_${kind}_${Random.nextInt(1_000_000)}"
        val collector = OwnRefetchCollector()
        val rows = q.allRelays().executeAsList()
        val targets = (rows.filter { it.read != 0L || it.write != 0L }.map { it.url } + indexerRelays)
            .map { normalizeRelayUrl(it) }.filter { it.isNotBlank() }.toSet()
        val writeRelays = rows.filter { it.write != 0L }.map { normalizeRelayUrl(it.url) }.toSet()
        ownRefetches.update { it + (subId to collector) }
        try {
            subscribeTargeted(
                subId, targets,
                Filter(kinds = listOf(kind), authors = listOf(me), dTags = dTag?.let { listOf(it) }, limit = 1),
            )
            withTimeoutOrNull(ownRefetchTimeoutMs) { collector.eose.first { it.size >= targets.size } }
        } finally {
            ownRefetches.update { it - subId }
            scheduleTransientCleanup(subId, delayMs = 3_000L)   // REQ と、インデクサへの一時接続を閉じる
        }
        val latest = withContext(Dispatchers.Default) {
            OwnRefetch.latest(collector.events.value, me, kind, dTag) { EventCrypto.verify(it) }
        }
        // [#1108] 手元に一度も版が無いときは、書き込みリレーの半数以上が応答していなければ「リストが無い」と決めない
        val eose = collector.eose.value.mapTo(HashSet()) { normalizeRelayUrl(it) }
        return OwnRefetch.outcome(eose, latest, haveLocal, targets, writeRelays)
    }

    /**
     * [#475][#478] 取り直し、取り直した版が手元の状態（[localAt] = 手元の版の created_at）に反映されるまで待つ。
     * 発行してよいときだけ [OwnRefetch.Result.Reached] を返す。応答が無い・反映されないときは
     * [OwnRefetch.Result.Unreachable]（[notify] なら理由をトーストで知らせる）。
     */
    private suspend fun refreshOwn(
        kind: Int,
        dTag: String? = null,
        notify: Boolean = true,
        localAt: () -> Long,
    ): OwnRefetch.Result {
        // [#1108] 手元に版があるか（無ければ、取り直しの「どこにも無い」の判断を厳しくする）
        val r = refetchOwnReplaceable(kind, dTag, haveLocal = localAt() > 0L)
        val latest = (r as? OwnRefetch.Result.Reached)?.latest
        val caughtUp = latest == null || localAt() >= latest.createdAt ||
            withTimeoutOrNull(OwnRefetch.CATCH_UP_MS) { while (localAt() < latest.createdAt) delay(50); true } == true
        if (r is OwnRefetch.Result.Unreachable || !caughtUp) {
            if (notify) ownListErrors.tryEmit(OwnListError.UNREACHABLE)
            return OwnRefetch.Result.Unreachable
        }
        return r
    }

    /**
     * 取り込みループ。短時間到着分をまとめて（最大 [INGEST_BATCH]）、
     *  1. 署名検証（ソケット読取パス外で・重い JNI をここに集約）
     *  2. **1トランザクション**で DB 書き込み（commit/クエリ通知の回数を激減）
     * を行う。これで「1件ずつ autocommit → fsync」による TL 構築の遅延を解消する。
     */
    private suspend fun ingestLoop() {
        val batch = ArrayList<NostrEvent>(INGEST_BATCH)
        val seen = HashSet<String>()
        // [#411] このバッチの受信元。同じイベントが複数リレーから届いたら全部覚える（dedup 前に積む）。
        val origins = ArrayList<Pair<NostrEvent, String>>(INGEST_BATCH)
        while (true) {
            batch.clear(); seen.clear(); origins.clear()
            val first = ingestChannel.receive()
            origins.add(first)
            if (seen.add(first.first.id)) batch.add(first.first)
            // 連続到着分を短い窓でまとめる。
            withTimeoutOrNull(80) {
                while (batch.size < INGEST_BATCH) {
                    val e = ingestChannel.receive()
                    origins.add(e)
                    if (seen.add(e.first.id)) batch.add(e.first)
                }
            }
            val valid = withContext(Dispatchers.Default) {
                val valid = batch.filter { EventCrypto.verify(it) }   // 重い署名検証は Default で
                if (valid.isNotEmpty()) {
                    val ok = valid.mapTo(HashSet()) { it.id }
                    ingestInTransaction(valid) {
                        // [#1093] 投稿が届いたリレーを残す（リレーを指定したグローバルカラムの表示で引く）。
                        // 手元にある投稿がほかのリレーから重ねて届いたときも書く（dedup 前の origins を見る）。
                        origins.forEach { (e, url) -> if (e.id in ok) recordEventRelay(e, url) }
                    }
                }
                valid
            }
            // 署名の通ったものだけ受信元を記録（ヒントに使うのは表示できるイベントだけ）。
            if (valid.isNotEmpty()) {
                val ok = valid.mapTo(HashSet()) { it.id }
                recordSeenOn(origins.filter { it.first.id in ok })
                confirmByEcho(origins.filter { it.first.id in ok })
            }
        }
    }

    /**
     * [store] リレーを介さずにイベントを取り込む（ストア用スクリーンショットのデモデータ）。署名を確かめ、
     * リレーから届いたときと同じ [ingest] を通す（通知・リアクションの集計・プロフィールなどが同じ規則で作られる）。
     */
    internal fun ingestLocal(events: List<NostrEvent>) {
        val valid = events.filter { EventCrypto.verify(it) }
        ingestInTransaction(valid)
    }

    /**
     * 検証済みのイベントを 1 つのトランザクションで取り込む。
     *
     * 先頭で書き込みロックを取る（[app.nostrdeck.db.NostrQueries.takeWriteLock]）。取り込みは「読んでから書く」ので、
     * 読んだあとに別の接続（Desktop はスレッドごとに接続が違う。設定の保存など）が書き込むと、書き込みに移れずに失敗する。
     * 失敗は下の runCatching が握りつぶすので、そのバッチのイベントが黙って消えていた。先にロックを取っておけば、
     * ほかの書き込みは終わるまで待つ。
     */
    private fun ingestInTransaction(valid: List<NostrEvent>, after: () -> Unit = {}) {
        q.transaction {
            runCatching { q.takeWriteLock() }
            valid.forEach { runCatching { ingest(it) } }
            after()   // 同じトランザクションの中で続けて書くもの（[#1093] 届いたリレーの記録）
        }
    }

    /**
     * [#1093] 投稿（kind:1）が [url] のリレーから届いたことを DB に残す。取り込みと同じトランザクションの中で呼ぶ。
     * 取り込みで弾かれて手元に無いもの（削除済みなど）には付かない（`insertEventRelay` が event の行を見る）。
     */
    private fun recordEventRelay(e: NostrEvent, url: String) {
        if (e.kind != 1) return
        val relay = ColumnRelayScope.normalize(url)
        if (relay.isNotEmpty()) q.insertEventRelay(relay, e.id)
    }

    /** 1イベントの取り込み（署名検証は [ingestLoop] で済ませ、ここは DB 書き込み＋副作用のみ）。 */
    private fun ingest(e: NostrEvent) {
        // [#319] 削除済みは取り込まない。リレーは削除を尊重しないことがあり、消したはずのものが
        // 再取得で戻ってくる。個々の insert 箇所ではなくここ1箇所で弾く。
        // [#1132] 対象より先に届いた削除リクエスト（作者が一致するもの）も、ここで弾く。
        if (e.kind != 5 && q.isEventDeletedFor(e.id, DeletionRequests.pendingKey(e.id, e.pubkey)).executeAsOne() > 0L) return
        // addressable は版が変わると id も変わるので、座標でも見る。削除リクエストより
        // 新しい版は通す（消したあとに同じ名前で公開し直したものまで消さないため）。
        if (e.kind in 30_000..39_999) {
            val d = e.tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: ""
            val at = q.addrDeletedAt("${e.kind}:${e.pubkey}:$d").executeAsOneOrNull()
            if (at != null && e.createdAt <= at) return
        }
        when (e.kind) {
            5 -> ingestDeletion(e)   // [#319] NIP-09 削除リクエスト
            // [#380] 1111=NIP-22 コメント。kind:1 と同じ扱いで保存する（タグ索引に E/A も入る）。
            1, 1111 -> {
                q.insertEvent(e.id, e.pubkey, e.kind.toLong(), e.createdAt, e.content, tagsToJson(e.tags), e.sig)
                indexTags(e)
                requestProfile(e.pubkey)
            }
            7 -> {
                // [M8-react] NIP-25 リアクション。content を正規化("+"/空→❤️)して保存し e タグを索引化。
                val content = when (e.content) { "+", "" -> "❤️"; else -> e.content }
                q.insertEvent(e.id, e.pubkey, e.kind.toLong(), e.createdAt, content, tagsToJson(e.tags), e.sig)
                indexTags(e)
                // [M16] 自分のリアクションは宛先ノートも TL に出すため、対象イベントの取得を促す。
                // [#1024] 対象がプロフィール（kind:0。Yo など）なら取りに行かない（event テーブルに入らないので、出せない）。
                if (e.pubkey == myPubkey && !Yo.reactsToProfile(e.tags)) {
                    e.tags.lastOrNull { it.size >= 2 && it[0] == "e" }?.get(1)?.let { requestEvent(it) }
                }
            }
            // [M8-repost] NIP-18 リポスト(kind:6) / 汎用リポスト(kind:16)。
            //   本体を保存し q/e を索引、リポスト主の profile を要求。content に元イベント JSON が
            //   埋め込まれていれば元も保存して eventById で解決可能にする（無ければ e タグの id を参照）。
            6, 16 -> {
                q.insertEvent(e.id, e.pubkey, e.kind.toLong(), e.createdAt, e.content, tagsToJson(e.tags), e.sig)
                indexTags(e)
                requestProfile(e.pubkey)
                // [#1100] 埋め込みはリポストした人が書いた文字列。リレーから届いた投稿と同じ確認（署名・種別・
                // 削除済みかどうか）を通してから取り込む。確かめずに保存すると、他人名義の投稿や DM に見える行を作れる。
                // 手元にある元投稿は検証し直さない（同じリポストが複数のリレーから届くたびに署名を確かめない）。
                parseEmbeddedEvent(e.content)?.let { orig ->
                    if (RepostEmbed.acceptable(e, orig) && q.eventById(orig.id).executeAsOneOrNull() == null &&
                        EventCrypto.verify(orig)
                    ) ingest(orig)
                }
            }
            42 -> {
                // NIP-28 チャンネルメッセージ。保存して #e を索引し、著者 profile を要求。
                // ルート #e（=チャンネルid）で一覧の最終活動時刻を前進させる。
                q.insertEvent(e.id, e.pubkey, e.kind.toLong(), e.createdAt, e.content, tagsToJson(e.tags), e.sig)
                indexTags(e)
                requestProfile(e.pubkey)
                // 本文中の nostr:npub… メンションの表示名も引けるよう kind:0 を要求。
                requestMentionedProfiles(e.content)
                rootOf(e.tags)?.let { q.touchChannelActivity(e.createdAt, it, e.createdAt) }
            }
            // [#793] NIP-28 チャンネル作成。フォロー中 TL の発言に「#名前」を出すため id で取りに行ったものを一覧へ。
            // [#839] 本文の引用（nevent / note）・記事の埋め込み・通知の対象として id で引けるよう event テーブルにも入れる
            // （引用の解決は eventById しか見ないので、入れないと他人のチャンネルの引用はカードにならずリンクのままだった）。
            Nip28.KIND_CHANNEL_CREATE -> {
                q.insertEvent(e.id, e.pubkey, e.kind.toLong(), e.createdAt, e.content, tagsToJson(e.tags), e.sig)
                indexTags(e)
                ingestChannelCreate(e)
            }
            0 -> upsertProfile(e)
            3 -> { updateFollows(e); captureContacts(e) }  // 自分のフォロー更新＋全 pubkey の集計[#96/#97/#98]
            10002 -> {
                captureNip65(e)
                // [#1109] リレー表へ反映するのは、反映済みの版より**新しい**版だけ。同じ版（発行のエコー・取り直し・
                // 再接続のたびに届く）を当て直すと、設定画面で変えてまだ公開していない Read / Write を発行済みの内容で
                // 書き戻し、そのあとの「保存して公開」が変更前の内容を発行していた。
                val appliedAt = relayListRep.at
                if (relayListRep.accept(e, myPubkey) && e.createdAt > appliedAt) {
                    // 反映済みの版の控えがまだ無い（更新後の最初の起動・ログイン直後）ときは、足すだけにする。
                    // 最初に届くのが最新の版とは限らない。古い版で行を消して接続を閉じると、新しい版を持つリレーを
                    // 受け取る前に切ってしまい、追いつけなくなる。外れた行は、次の版か次の起動で消す（[pruneRelayListOnStart]）。
                    val first = appliedAt == 0L
                    applyRelayList(relayListRep.state.value, prune = !first)
                    saveRelayListVersion()   // 取り込みと同じトランザクションの中で控える
                    q.putSetting(RELAY_LIST_PRUNE_KEY, if (first) "1" else "")
                }
            }
            10000 -> updateMuteList(e)    // NIP-51 ミュートリスト
            10001 -> updatePinnedList(e)  // NIP-51 固定投稿（プロフィール上部）
            10003 -> updateBookmarkList(e) // NIP-51 ブックマーク
            4 -> ingestLegacyDm(e)        // NIP-04 旧型DM（kind:4）を復号して kind:14 に統合保存
            1059 -> ingestGiftWrap(e)     // NIP-17 DM（gift wrap を復号して kind:14 保存）
            9735 -> ingestZapReceipt(e)   // NIP-57 Zap 受領（#e 集計・受信通知に使う）
            10050 -> updateDmRelayList(e) // NIP-17 DM リレーリスト
            10030 -> updateEmojiList(e)   // NIP-51 自分の絵文字リスト
            PublicChatList.KIND -> updatePublicChats(e)   // [#421] NIP-51 参加中のパブリックチャット
            30030 -> updateEmojiSet(e)    // NIP-51 絵文字セット（10030 の a タグ参照先）
            UserStatuses.KIND -> captureStatus(e)   // [#772] NIP-38 ステータス（メモリだけに持つ）
            30078 -> {
                captureSyncEvent(e) // [#374] NIP-78 アプリデータ（設定/カラム構成の手動同期用の控え）
                updateNicknames(e)  // [#1040] 自分のニックネーム（復号して控える）
                // [#288] 配布テーマ（t=nostrism-theme）は **他人の分も** event テーブルへ保存する。
                // themeEntriesFlow は event テーブルを読むので、保存しないとストア一覧に出ない。
                // 自分のテーマだけ出ていたのは publishSigned がローカル保存していたから。
                if (e.tags.any { it.size >= 2 && it[0] == "t" && it[1] == ThemeEntry.DISCOVERY_TAG }) {
                    // 本体とタグ索引は原子的に（索引前を読むと t タグ無しに見え、一覧から漏れる #78）。
                    q.transaction {
                        q.insertEvent(
                            e.id, e.pubkey, e.kind.toLong(), e.createdAt, e.content, tagsToJson(e.tags), e.sig,
                        )
                        indexTags(e)
                    }
                    requestProfile(e.pubkey)   // 一覧に作者名を出すため
                }
            }
            // [#124] NIP-23 長文記事。nevent 参照から記事ビューワーで開けるよう本体を保存する。
            // [#389] NIP-51 セット（30000 フォローセット / 30003 ブックマークセット）も同じ経路。
            // p タグ数百件のセットで event_tag が肥大しないよう、索引は kind 別に絞る（indexTags）。
            // [#393] 30015 Interest set（自分の d=pinned はピン留めハッシュタグとして取り込む）。
            30000, 30003, 30015, 30023 -> {
                q.insertEvent(e.id, e.pubkey, e.kind.toLong(), e.createdAt, e.content, tagsToJson(e.tags), e.sig)
                indexTags(e)
                requestProfile(e.pubkey)
                if (e.kind == PinnedHashtags.KIND) updatePinnedHashtags(e)
            }
            // [#124] naddr 解決中の addressable kind（3xxxx）だけ一時的に保存する。
            else -> if (e.kind in 30000..39999 && e.kind in addressKindsWanted) {
                q.insertEvent(e.id, e.pubkey, e.kind.toLong(), e.createdAt, e.content, tagsToJson(e.tags), e.sig)
                indexTags(e)
                requestProfile(e.pubkey)
            }
        }
    }

    // ---- NIP-51 ミュートリスト（kind:10000）----

    // ---- [#1040] ニックネーム（相手に付ける、自分だけに見える呼び名）----

    /** 公開鍵 → ニックネーム。名前を出すところはこれを優先する。 */
    fun nicknamesFlow(): StateFlow<Map<String, String>> = nicknamesRep.state

    /**
     * ニックネームがあれば [Profile.name] をニックネームにし、元の名前を [Profile.realName] に控える。
     * Profile を組み立てるところは最後にこれを通す。
     */
    private fun Profile.nick(): Profile =
        nicknamesRep.state.value[pubkey]?.let { if (realName != null) this else copy(name = it, realName = name) } ?: this

    /**
     * 復号できなかった版の created_at（無ければ 0）。手元の版（[nicknamesRep]）より新しければ「ロック中」で、
     * その版を読めないまま書き戻すと中身を失うので、編集しない（ミュートリストの nip44Locked と同じ）。
     */
    private var nicknamesLockedAt = 0L
    /** いま発行している版の created_at（発行していなければ 0）。そのエコーは復号しない。 */
    private var nicknamesPublishingAt = 0L
    private val nicknameLock = Mutex()

    enum class NicknameResult {
        /** 保存した（変える必要が無かった場合も含む）。 */
        SAVED,
        /** この署名方法では暗号化できない（保存していない）。 */
        UNSUPPORTED,
        /** 最新版を取り直せない・復号できない版がある・署名や発行の失敗（保存していない）。 */
        FAILED,
    }

    /** ingest から: 自分のニックネームの新しい版を復号して控える。 */
    private fun updateNicknames(e: NostrEvent) {
        if (!nicknamesRep.isMine(e, myPubkey)) return
        // 手元の版以下は見ない。いま自分が発行している版のエコーも見ない（署名アプリへ復号を頼み直さない）。
        if (e.createdAt <= nicknamesRep.at || e.createdAt <= nicknamesLockedAt) return
        if (e.createdAt == nicknamesPublishingAt) return
        scope.launch {
            val tags = if (e.content.isBlank()) emptyList() else runCatching {
                parseTags(SignerProvider.current().nip44Decrypt(e.pubkey, e.content))
            }.getOrNull()
            // 復号を待つ間に、より新しい版を控えていたら捨てる。
            if (e.pubkey != myPubkey || e.createdAt <= nicknamesRep.at) return@launch
            if (tags == null) nicknamesLockedAt = maxOf(nicknamesLockedAt, e.createdAt)
            else nicknamesRep.commit(tags, e.createdAt)
        }
    }

    /**
     * [pubkey] のニックネームを [nickname] にする（null・空なら消す）。
     * 直前にリレーから最新版を取り直し（別の端末の変更を消さない。取れなければ保存しない）、その人の分だけ差し替えて
     * 自分宛てに NIP-44 で暗号化して発行する。知らないタグは残す。
     */
    suspend fun setNickname(pubkey: String, nickname: String?): NicknameResult = nicknameLock.withLock {
        val me = myPubkey ?: return@withLock NicknameResult.FAILED
        // 取り直せなかったときの知らせは呼び出し側が出す（ニックネーム用の文言）。
        val reached = refreshOwn(Nicknames.KIND, Nicknames.D_TAG, notify = false) { maxOf(nicknamesRep.at, nicknamesLockedAt) }
        if (reached is OwnRefetch.Result.Unreachable) return@withLock NicknameResult.FAILED
        if (nicknamesLockedAt > nicknamesRep.at) return@withLock NicknameResult.FAILED   // 読めない版を上書きしない
        val next = Nicknames.edit(nicknamesRep.tags, pubkey, nickname) ?: return@withLock NicknameResult.SAVED
        val content = runCatching { SignerProvider.current().nip44Encrypt(me, tagsToJson(next)) }
            .getOrElse { return@withLock NicknameResult.UNSUPPORTED }
        // 置き換えなので、手元の版より必ず後の時刻にする（同じ秒に続けて保存しても、あとの版が残る）。
        val at = maxOf(currentUnixTime(), nicknamesRep.at + 1)
        nicknamesPublishingAt = at
        try {
            val signed = runCatching {
                publishSigned(
                    UnsignedEvent(kind = Nicknames.KIND, content = content, tags = listOf(listOf("d", Nicknames.D_TAG)), createdAt = at),
                )
            }.getOrElse { return@withLock NicknameResult.FAILED }
            nicknamesRep.commit(next, signed.createdAt)
        } finally {
            nicknamesPublishingAt = 0L
        }
        NicknameResult.SAVED
    }

    private var muteListAt = 0L
    private val muteFlow = MutableStateFlow<MuteList?>(null)
    // 再発行（編集）時に失わないよう、p/word/t/e 以外の未知タグを公開/非公開それぞれ保持する。
    private var muteOtherPublic: List<List<String>> = emptyList()
    private var muteOtherPrivate: List<List<String>> = emptyList()

    /** 解析済みミュートリスト（公開 + 復号済み非公開）。未取得は null。 */
    fun muteListFlow(): StateFlow<MuteList?> = muteFlow

    /**
     * [#951] ブロックしたが、まだミュートリストに保存できていない人（KV に残す）。
     * 保存の前にリレーから取り直すので数秒かかり、リレーに届かなければ保存できない。その間も、保存できなくても、
     * フィードからはすぐ消したままにする（App Store ガイドライン 1.2）。保存できたら外す（[saveBlock]）。
     */
    private val pendingBlocks = MutableStateFlow<Set<String>>(emptySet())

    /**
     * [#965] rc3 までの版（ブロック = 非公開と案内していた）が残した保存待ちのブロック。同意した内容に合わせ、
     * **非公開**の `p`（ミュート）として保存する（[saveLegacyMute]。通報は送らない）。保存できるまでフィードからは隠したまま。
     */
    private val legacyMutes = MutableStateFlow<Set<String>>(emptySet())

    private fun loadPendingBlocks() {
        fun pubkeys(key: String) = q.getSetting(key).executeAsOneOrNull()
            ?.split('\n')?.filter { it.isNotBlank() }?.toSet() ?: emptySet()
        val blocks = pubkeys(BLOCK_PENDING_KEY)
        val legacy = pubkeys(MUTE_PENDING_LEGACY_KEY)
        // [#965] 同意した規約の版が、ブロックが公開になった版（[BLOCK_PUBLIC_TERMS_VERSION]）より前なら、保存待ちは rc3 までの版が
        // 残したもの。[acceptTerms] が KV を上書きする前の値で見分け、非公開で保存する方へ移す（移したあとは block_pending が空なので一度きり）。
        // 「今の版（[TERMS_VERSION]）と違う」では見分けない（規約を更新するたびに、公開のブロックの保存待ちまで非公開に移してしまう）。
        val accepted = q.getSetting(TERMS_ACCEPTED_KEY).executeAsOneOrNull()
        if (accepted != null && accepted < BLOCK_PUBLIC_TERMS_VERSION && blocks.isNotEmpty()) {
            pendingBlocks.value = emptySet()
            legacyMutes.value = legacy + blocks
            putSettingAsync(MUTE_PENDING_LEGACY_KEY, legacyMutes.value.joinToString("\n"))
            putSettingAsync(BLOCK_PENDING_KEY, "")
        } else {
            pendingBlocks.value = blocks
            legacyMutes.value = legacy
        }
    }
    private fun updatePendingBlocks(change: (Set<String>) -> Set<String>) {
        val next = pendingBlocks.updateAndGet(change)
        putSettingAsync(BLOCK_PENDING_KEY, next.joinToString("\n"))
    }
    private fun updateLegacyMutes(change: (Set<String>) -> Set<String>) {
        val next = legacyMutes.updateAndGet(change)
        putSettingAsync(MUTE_PENDING_LEGACY_KEY, next.joinToString("\n"))
    }

    /**
     * 画面で隠す判定に使うミュート（[muteListFlow] ＋ 保存待ちのブロック [pendingBlocks] ＋ rc3 の保存待ち [legacyMutes]）。
     * ミュートの編集画面は [muteListFlow] を使う（保存待ちの人を編集のついでに保存してしまわないように）。
     */
    private val muteFilterState: StateFlow<MuteList?> = combine(muteFlow, pendingBlocks, legacyMutes) { m, blocking, legacy ->
        val extra = blocking.filter { pk -> m?.entries?.none { it.category == MuteCategory.USER && it.value == pk && it.isPublic } ?: true }
        val extraLegacy = legacy.filter { pk -> pk !in blocking && m?.entries?.none { it.category == MuteCategory.USER && it.value == pk } ?: true }
        if (extra.isEmpty() && extraLegacy.isEmpty()) m
        // [#963] ブロックは公開の p。保存待ちの間も「ブロック中」として見せる。[#965] rc3 の分は非公開（「ミュート中」）
        else (m ?: MuteList()).let {
            it.copy(entries = it.entries + extra.map { pk -> MuteEntry(MuteCategory.USER, pk, isPublic = true, isPrivate = false) } +
                extraLegacy.map { pk -> MuteEntry(MuteCategory.USER, pk, isPublic = false, isPrivate = true) })
        }
    }.stateIn(scope, SharingStarted.Eagerly, null)
    fun muteFilterFlow(): StateFlow<MuteList?> = muteFilterState

    // カラム別「ミュートを表示（フィルタ解除）」の集合。KV(app_setting)に永続。
    private val revealMutedFlow = MutableStateFlow<Set<String>>(emptySet())
    fun revealMutedColumns(): StateFlow<Set<String>> = revealMutedFlow

    /** カラムでミュートを表示するか（目アイコン）を切り替え、KV に保存する。 */
    fun setColumnRevealMuted(columnId: String, reveal: Boolean) {
        revealMutedFlow.value = if (reveal) revealMutedFlow.value + columnId else revealMutedFlow.value - columnId
        putSettingAsync(REVEAL_MUTED_PREFIX + columnId, if (reveal) "1" else "0")
    }

    // フォロー中カラムで「自分への反応（kind:7/フォロー外リポスト）」を隠すカラム集合。KV 永続。
    private val hideSelfNoticesFlow = MutableStateFlow<Set<String>>(emptySet())
    fun hideSelfNoticesColumns(): StateFlow<Set<String>> = hideSelfNoticesFlow

    fun setColumnHideSelfNotices(columnId: String, hide: Boolean) {
        hideSelfNoticesFlow.value = if (hide) hideSelfNoticesFlow.value + columnId else hideSelfNoticesFlow.value - columnId
        putSettingAsync(HIDE_SELF_NOTICES_PREFIX + columnId, if (hide) "1" else "0")
    }

    // [#970] DM カラムで「フォローしていない人の DM（その他）も出す」カラムの集合。KV 永続。既定は出さない。
    /**
     * [#1067] 「フォロー中のみ」にしている通知カラムの id（下タブの通知画面は [NOTIFICATIONS_SCREEN_ID]）。
     * 相手がフォロー中の人の通知だけを出す（DM は除かない）。この端末だけの設定。
     */
    private val notifFollowingOnlyFlow = MutableStateFlow<Set<String>>(emptySet())
    fun notifFollowingOnlyColumns(): StateFlow<Set<String>> = notifFollowingOnlyFlow
    fun setNotifFollowingOnly(columnId: String, on: Boolean) {
        notifFollowingOnlyFlow.update { if (on) it + columnId else it - columnId }
        putSettingAsync(NOTIF_FOLLOWING_ONLY_PREFIX + columnId, if (on) "1" else "0")
    }

    private val dmShowOthersFlow = MutableStateFlow<Set<String>>(emptySet())
    fun dmShowOthersColumns(): StateFlow<Set<String>> = dmShowOthersFlow
    fun setColumnDmShowOthers(columnId: String, show: Boolean) {
        dmShowOthersFlow.value = if (show) dmShowOthersFlow.value + columnId else dmShowOthersFlow.value - columnId
        putSettingAsync(DM_SHOW_OTHERS_PREFIX + columnId, if (show) "1" else "0")
    }

    // [M18] フォロー中カラムで「非表示にする通知系カテゴリ」をカラム別に持つ。KV 永続（カンマ区切り）。
    private val hiddenCategoriesFlow = MutableStateFlow<Map<String, Set<FeedNoticeCategory>>>(emptyMap())
    fun columnHiddenCategoriesFlow(): StateFlow<Map<String, Set<FeedNoticeCategory>>> = hiddenCategoriesFlow

    fun setColumnCategoryHidden(columnId: String, category: FeedNoticeCategory, hidden: Boolean) {
        val next = hiddenCategoriesFlow.value[columnId].orEmpty().let { if (hidden) it + category else it - category }
        hiddenCategoriesFlow.value = hiddenCategoriesFlow.value.toMutableMap().apply {
            if (next.isEmpty()) remove(columnId) else put(columnId, next)
        }
        putSettingAsync(FEED_CAT_HIDDEN_PREFIX + columnId, next.joinToString(",") { it.name })
    }

    // [#10] カラム幅（"S"/"M"/"L"）をカラム別に持つ。KV 永続。未設定は既定(M)。
    private val columnWidthsState = MutableStateFlow<Map<String, String>>(emptyMap())
    fun columnWidthsFlow(): StateFlow<Map<String, String>> = columnWidthsState
    fun setColumnWidth(columnId: String, size: String) {
        columnWidthsState.value = columnWidthsState.value + (columnId to size)
        putSettingAsync(COL_WIDTH_PREFIX + columnId, size)
    }
    private fun loadColumnWidths() {
        columnWidthsState.value = q.settingsByPrefix(COL_WIDTH_PREFIX).executeAsList()
            .associate { it.key.removePrefix(COL_WIDTH_PREFIX) to it.value_ }
    }

    // ---- [#772] NIP-38 ステータス（kind:30315）----

    /**
     * 「pubkey:d」→ 最新版（general / music だけ）。DB には保存しない（起動のたびにカラムの REQ で取り直す。
     * 置き換え可能で古い版が溜まるうえ、ステータスは今のものだけ要るため）。
     */
    private val statuses = MutableStateFlow<Map<String, NostrEvent>>(emptyMap())

    private fun captureStatus(e: NostrEvent) {
        val type = UserStatuses.typeOf(e) ?: return
        val key = "${e.pubkey}:${type.d}"
        statuses.update { m -> if (UserStatuses.replaces(m[key], e)) m + (key to e) else m }
        requestProfile(e.pubkey)
    }

    /**
     * [#1019] 自分の 1 行のステータス（`d=general`）を出す。[text] が空なら消す（NIP-38: 空の本文でクリア）。
     * [expiration] は NIP-40 の期限（unix 秒。null は期限なし）。
     * 書き込みリレーへ送り、どれかが受理するのを待つ（受理を確かめられなければ false）。受理を確かめてから手元のステータスに
     * 反映する（確かめられないうちに反映すると、画面は消えたのにリレーには残っている、という食い違いになり、やり直せない）。
     * DB と未送信の再送には載せない（ステータスはメモリだけで持つ）。ただし接続が切れている間に送ったものは、つなぎ直した
     * ときにそのリレーへ届くことがある（リレーごとの送信待ちに残るため）。そのときは購読から戻ってきて手元に反映される。
     * `music`（Now Playing）には触らない。
     */
    suspend fun publishUserStatus(text: String, expiration: Long?): Boolean =
        publishStatus(UserStatuses.Type.GENERAL) { replacing ->
            UserStatuses.generalEvent(text, expiration, currentUnixTime(), replacing)
        }

    /**
     * [#1021] 聴いている曲を、自分のステータス（`d=music`）として出す。利用者がボタンを押して選んだときだけ呼ぶ
     * （自動では出さない）。期限は曲が終わる時刻（[app.nostrdeck.model.NowPlaying.expiration]）。
     * 送り方は [publishUserStatus] と同じ。`general`（手で打つ 1 行）には触らない。
     */
    suspend fun publishMusicStatus(track: app.nostrdeck.model.NowPlayingTrack): Boolean =
        publishStatus(UserStatuses.Type.MUSIC) { replacing ->
            app.nostrdeck.model.NowPlaying.statusEvent(track, currentUnixTime(), replacing)
        }

    /** [#1021] 聴いている曲のステータス（`d=music`）を消す（NIP-38: 空の本文でクリア）。`general` には触らない。 */
    suspend fun clearMusicStatus(): Boolean =
        publishStatus(UserStatuses.Type.MUSIC) { replacing ->
            app.nostrdeck.model.NowPlaying.clearEvent(currentUnixTime(), replacing)
        }

    /**
     * 自分のステータスを 1 つ出す（[type] ごとに置き換え）。[build] には、いま手元にある同じ種類の版の created_at を渡す
     * （それより後の時刻で出すため）。書き込みリレーへ送り、どれかの受理を確かめてから手元に反映する。
     */
    private suspend fun publishStatus(type: UserStatuses.Type, build: (replacing: Long?) -> UnsignedEvent): Boolean = runCatching {
        val replacing = myPubkey?.let { statuses.value["$it:${type.d}"]?.createdAt }
        val signed = SignerProvider.current().sign(build(replacing))
        registerAck(signed.id)
        publishTo(RelayProtocol.event(signed))
        awaitAck(signed.id).also { ok -> if (ok) captureStatus(signed) }
    }.getOrElse { false }

    /** [#772] ステータスカラムの「表示」（カラム別。端末だけに保存し、同期しない）。無ければすべて。 */
    private val columnStatusTypesState = MutableStateFlow<Map<String, UserStatuses.Type>>(emptyMap())
    fun columnStatusTypesFlow(): StateFlow<Map<String, UserStatuses.Type>> = columnStatusTypesState
    fun setColumnStatusType(columnId: String, type: UserStatuses.Type?) {
        columnStatusTypesState.value =
            if (type == null) columnStatusTypesState.value - columnId else columnStatusTypesState.value + (columnId to type)
        putSettingAsync(COL_STATUS_TYPE_PREFIX + columnId, type?.d ?: "all")
    }
    private fun loadColumnStatusTypes() {
        columnStatusTypesState.value = q.settingsByPrefix(COL_STATUS_TYPE_PREFIX).executeAsList()
            .mapNotNull { row -> UserStatuses.Type.entries.firstOrNull { it.d == row.value_ }?.let { row.key.removePrefix(COL_STATUS_TYPE_PREFIX) to it } }
            .toMap()
    }

    // [#27] 検索履歴（新しい順・上限30・KV 永続）。検索タブの履歴一覧に使う。
    private val searchHistoryState = MutableStateFlow<List<String>>(emptyList())
    fun searchHistoryFlow(): StateFlow<List<String>> = searchHistoryState
    fun addSearchHistory(term: String) {
        val t = term.trim()
        if (t.isEmpty()) return
        val next = (listOf(t) + searchHistoryState.value.filter { it != t }).take(30)
        searchHistoryState.value = next
        putSettingAsync(SEARCH_HISTORY, next.joinToString("\n"))
    }
    fun removeSearchHistory(term: String) {
        val next = searchHistoryState.value.filter { it != term }
        searchHistoryState.value = next
        putSettingAsync(SEARCH_HISTORY, next.joinToString("\n"))
    }
    fun clearSearchHistory() {
        searchHistoryState.value = emptyList()
        putSettingAsync(SEARCH_HISTORY, "")
    }
    private fun loadSearchHistory() {
        searchHistoryState.value = q.getSetting(SEARCH_HISTORY).executeAsOneOrNull()
            ?.split("\n")?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
    }

    private fun loadHiddenCategories() {
        hiddenCategoriesFlow.value = q.settingsByPrefix(FEED_CAT_HIDDEN_PREFIX).executeAsList()
            .associate { row ->
                row.key.removePrefix(FEED_CAT_HIDDEN_PREFIX) to
                    row.value_.split(",").mapNotNull { runCatching { FeedNoticeCategory.valueOf(it) }.getOrNull() }.toSet()
            }.filterValues { it.isNotEmpty() }
    }

    /**
     * 自分の kind:10000 を購読する（設定 > ミュートの表示中）。
     * 接続中の全リレーへ REQ を張り、最新の1件を [updateMuteList] で解析する。
     */
    fun subscribeMuteList(columnId: String = "mute_list") {
        if (!openColumns.add(columnId)) return
        // 購読ジョブの管理は notifJobs を流用（unsubscribeColumn で cancel される）。
        notifJobs[columnId] = scope.launch {
            myPubkeyFlow.collect { me ->
                if (me != null) {
                    subscribeAll(columnId, Filter(kinds = listOf(10000), authors = listOf(me), limit = 1))
                }
            }
        }
    }

    /**
     * kind:10000 を解析して [muteFlow] へ。公開タグ（p/word/t/e）に加え、
     * 非公開分は content を復号して統合する:
     *  - "?iv=" を含む → NIP-04（レガシー）。自分自身との ECDH で復号。
     *  - 含まない     → NIP-44。自分自身の会話鍵で復号。
     * 復号に失敗した場合のみ nip44Locked=true（編集は不可＝上書きで失うのを防ぐ）。
     * 解析後、ミュート対象ユーザーの kind:0 をバッチ REQ（接続中の全リレー）で解決する。
     */
    private fun updateMuteList(e: NostrEvent) {
        if (e.pubkey != myPubkey) return
        if (e.createdAt <= muteListAt) return
        muteListAt = e.createdAt
        scope.launch {
            var locked = false
            val priv: List<List<String>> = when {
                e.content.isBlank() -> emptyList()
                else -> runCatching {
                    val signer = SignerProvider.current()
                    val json = if ("?iv=" in e.content) signer.nip04Decrypt(e.pubkey, e.content)
                    else signer.nip44Decrypt(e.pubkey, e.content)
                    parseTags(json)
                }.getOrElse { locked = true; emptyList() }
            }
            // 公開/非公開を (category,value) でマージして1件に統合する。
            val merged = LinkedHashMap<Pair<MuteCategory, String>, MuteEntry>()
            fun ingestTags(tags: List<List<String>>, private: Boolean, other: MutableList<List<String>>) {
                tags.forEach { t ->
                    val cat = if (t.size >= 2) MuteCategory.fromTag(t[0]) else null
                    if (cat == null) { other.add(t); return@forEach }
                    val key = cat to t[1]
                    val cur = merged[key]
                    merged[key] = MuteEntry(
                        category = cat, value = t[1],
                        isPublic = (cur?.isPublic ?: false) || !private,
                        isPrivate = (cur?.isPrivate ?: false) || private,
                    )
                }
            }
            val otherPub = mutableListOf<List<String>>()
            val otherPriv = mutableListOf<List<String>>()
            ingestTags(e.tags, private = false, other = otherPub)
            ingestTags(priv, private = true, other = otherPriv)
            // [#1123] 復号のあいだに新しい版（ほかの版の復号・自分の発行）が入っていたら反映しない。アカウントが替わっていても
            val next = MuteList(entries = merged.values.toList(), nip44Locked = locked, updatedAt = e.createdAt)
            var applied = false
            muteFlow.update { cur ->
                applied = e.pubkey == myPubkey && MuteDraft.shouldApply(cur?.updatedAt, e.createdAt)
                if (applied) next else cur
            }
            if (!applied) return@launch
            muteOtherPublic = otherPub
            muteOtherPrivate = otherPriv
            merged.values.filter { it.category == MuteCategory.USER }.forEach { requestProfile(it.value) }
        }
    }

    /**
     * ミュートリストを再発行する（NIP-51 編集）。[draft] を最新の版へ当て直したもの（[MuteDraft.rebase]）のうち公開分は tags、非公開分は
     * NIP-44 で暗号化して content に載せる。両フラグ false の項目は含めない（＝解除）。
     * 未知タグ（[muteOtherPublic]/[muteOtherPrivate]）は失わないよう引き継ぐ。
     * replaceable なので最新の created_at で上書きされる。
     */
    suspend fun publishMuteList(draft: List<MuteEntry>, base: List<MuteEntry>): Boolean = muteListLock.withLock {
        // [#478] 設定 > ミュートの編集。取り直して最新の版に追いついてから出す。
        // [#1123] 下書きを丸ごと出さず、下書きを作った時点の版 [base] から変えたところだけを最新の版へ当てる
        // （編集中に足したワードや、ほかの端末での変更を消さない）。
        refreshMute() ?: return@withLock false
        val current = muteFlow.value
        if (current?.nip44Locked == true) return@withLock false   // 編集不可（NIP-44 ロック中）
        publishMuteListNow(MuteDraft.rebase(base, draft, current?.entries ?: emptyList()))
    }

    /** [#478] ミュートリストを取り直し、手元（[muteFlow]）に反映されるまで待つ。発行してはいけなければ null。 */
    private suspend fun refreshMute(notify: Boolean = true): OwnRefetch.Result.Reached? =
        refreshOwn(10000, notify = notify) { muteFlow.value?.updatedAt ?: 0L } as? OwnRefetch.Result.Reached

    private suspend fun publishMuteListNow(entries: List<MuteEntry>): Boolean = runCatching {
        val me = myPubkey ?: SignerProvider.current().publicKeyHex().also { myPubkey = it; myPubkeyFlow.value = it }
        val publicTags = entries.filter { it.isPublic }.map { listOf(it.category.tag, it.value) } + muteOtherPublic
        val privateTags = entries.filter { it.isPrivate }.map { listOf(it.category.tag, it.value) } + muteOtherPrivate
        val content = if (privateTags.isEmpty()) ""
        else SignerProvider.current().nip44Encrypt(me, tagsToJson(privateTags))
        val signed = publishSigned(UnsignedEvent(kind = 10000, content = content, tags = publicTags))
        // 楽観反映（購読エコーの取りこぼしに備える）。
        muteListAt = signed.createdAt
        muteFlow.value = MuteList(entries = entries.filter { it.isPublic || it.isPrivate }, updatedAt = signed.createdAt)
        true
    }.getOrElse { false }

    /**
     * 指定ユーザーを**非公開**でミュートする（NIP-51 の private "p"）。
     * 現在のミュートリストに `p:pubkey` を isPrivate=true でマージして再発行する。
     * 既に公開ミュート済みならその公開フラグは維持したまま非公開も立てる。
     * 復号できない非公開項目がある（[MuteList.nip44Locked]）と再発行で失う恐れがあるため中止する。
     * 戻り値: 発行できたか（既にミュート済み/ロック中/失敗は false）。
     */
    suspend fun muteUserPrivate(pubkey: String, notify: Boolean = true): Boolean =
        muteListLock.withLock { muteUserPrivateLocked(pubkey, notify) }

    private suspend fun muteUserPrivateLocked(pubkey: String, notify: Boolean): Boolean {
        refreshMute(notify) ?: return false   // [#478] 受信前の空のリストで上書きしない
        val current = muteFlow.value
        if (current?.nip44Locked == true) return false          // 編集不可（NIP-44 ロック中）
        val entries = current?.entries ?: emptyList()
        val existing = entries.find { it.category == MuteCategory.USER && it.value == pubkey }
        if (existing?.isPrivate == true) return false            // 既に非公開ミュート済み
        val merged = if (existing != null) {
            entries.map { if (it === existing) it.copy(isPrivate = true) else it }
        } else {
            entries + MuteEntry(MuteCategory.USER, pubkey, isPublic = false, isPrivate = true)
        }
        return publishMuteListNow(merged)
    }

    /**
     * [#963] 指定ユーザーを**公開**でブロックする（NIP-51 の公開 "p"）。ブロックしていることは見えてよい（意思表示になる）。
     * 非公開（ミュート）で入っていれば公開に変える。
     * 復号できない非公開項目がある（[MuteList.nip44Locked]）と再発行で失う恐れがあるため中止する。
     * 戻り値: 発行できたか（既にブロック済み/ロック中/失敗は false）。
     */
    suspend fun muteUserPublic(pubkey: String, notify: Boolean = true): Boolean =
        muteListLock.withLock { muteUserPublicLocked(pubkey, notify) }

    private suspend fun muteUserPublicLocked(pubkey: String, notify: Boolean): Boolean {
        refreshMute(notify) ?: return false   // [#478] 受信前の空のリストで上書きしない
        val current = muteFlow.value
        if (current?.nip44Locked == true) return false          // 編集不可（NIP-44 ロック中）
        val entries = current?.entries ?: emptyList()
        val existing = entries.find { it.category == MuteCategory.USER && it.value == pubkey }
        if (existing?.isPublic == true) return false             // 既にブロック済み
        val merged = if (existing != null) {
            entries.map { if (it === existing) it.copy(isPublic = true, isPrivate = false) else it }
        } else {
            entries + MuteEntry(MuteCategory.USER, pubkey, isPublic = true, isPrivate = false)
        }
        return publishMuteListNow(merged)
    }

    /** [#94/#95] 自分がミュート中・ブロック中のユーザー pubkey 集合（公開/非公開の別を問わない。隠す判定用）。 */
    fun mutedUsersFlow(): Flow<Set<String>> =
        muteFilterState.map { m -> m?.entries?.filter { it.category == MuteCategory.USER }?.map { it.value }?.toSet() ?: emptySet() }

    /** [#963] 自分がブロック中（公開の `p`。保存待ちを含む）のユーザー pubkey 集合。[mutedUsersFlow] にあってここに無ければミュート中。 */
    fun blockedUsersFlow(): Flow<Set<String>> =
        muteFilterState.map { m -> m?.entries?.filter { it.category == MuteCategory.USER && it.isPublic }?.map { it.value }?.toSet() ?: emptySet() }

    /** [#951] ブロックの結果。画面はこれを受けてトーストで知らせる。 */
    enum class BlockResult {
        /** ミュートリストに保存できた（すでに入っていた場合も）。 */
        SAVED,

        /** 隠したが、ミュートリストにはまだ保存できていない（リレーに届かない・ロック中など）。あとでやり直す。 */
        PENDING,
    }
    private val blockResults = MutableSharedFlow<BlockResult>(extraBufferCapacity = 4)
    fun blockResultFlow(): SharedFlow<BlockResult> = blockResults.asSharedFlow()

    /**
     * [#951][#963] ブロック = **公開**のミュート（kind:10000 の公開 `p`。[muteUserPublic]）。押したらすぐフィードから消す（[pendingBlocks]）。
     * ブロックしていることは見えてよい（意思表示になる）。見えないように隠したいだけならミュート（[muteUserPrivate]）。
     * [#961] 公開の通報（NIP-56）は送らない（Damus / Amethyst / Primal / Nostur と同じ。通報は ⋯ の「通報」から別に送る）。
     * 開発者には暗号化した DM で知らせる（[notifyDeveloper]。App Store 1.2）。[note] は投稿の ⋯ から押したときの、その投稿。
     * 押した投稿の行はすぐ消え、その行のコルーチンも止まるので、処理はこのスコープで続け、結果は [blockResultFlow] で知らせる。
     */
    fun blockUser(pubkey: String, note: NostrEvent? = null) {
        updatePendingBlocks { it + pubkey }
        if (pubkey in legacyMutes.value) updateLegacyMutes { it - pubkey }   // [#965] 今ブロックした方を優先（公開で保存する）
        scope.launch { blockResults.emit(if (saveBlock(pubkey)) BlockResult.SAVED else BlockResult.PENDING) }
        notifyDeveloper(DeveloperNotice.block(pubkey, note?.id))
    }

    /**
     * ミュートリストの「読んで → 変えて → 出し直す」を直列にする（[muteUserPublic] / [muteUserPrivate] / [unmuteUser]。
     * [#1123] 設定 > ミュートの保存 [publishMuteList] とミュートワードの追加・削除も）。
     * 並べて出し直すと、後から出したミュートリストが先の分を消してしまう（A をブロックした直後に B をミュート、など）。
     */
    private val muteListLock = Mutex()

    /** [pubkey] を公開 `p` としてミュートリストに保存する。保存できた（すでに入っていた）ら保存待ちから外す。 */
    private suspend fun saveBlock(pubkey: String): Boolean {
        // 取り直せなかったときのトースト（「最新のリストを取れませんでした」）は出さない。ブロックの結果は
        // [blockResultFlow] で伝えるし、保存待ちのやり直しは 1 分おきに裏で走る（毎回出すと画面がトーストだらけになる）
        val saved = runCatching { muteUserPublic(pubkey, notify = false) }.getOrDefault(false) ||
            muteFlow.value?.entries?.any { it.category == MuteCategory.USER && it.value == pubkey && it.isPublic } == true
        if (saved) updatePendingBlocks { it - pubkey }
        return saved
    }

    /**
     * [#965] rc3 が残した保存待ち（[legacyMutes]）を、非公開 `p` としてミュートリストに保存する。通報は送らない。
     * 保存できた（公開・非公開のどちらかで、すでに入っていた）ら外す。NIP-44 が使えないときは保存できないので残す。
     */
    private suspend fun saveLegacyMute(pubkey: String): Boolean {
        val saved = runCatching { muteUserPrivate(pubkey, notify = false) }.getOrDefault(false) ||
            muteFlow.value?.entries?.any { it.category == MuteCategory.USER && it.value == pubkey } == true
        if (saved) updateLegacyMutes { it - pubkey }
        return saved
    }

    /** 保存待ちのブロックをやり直す（ログインしてしばらく後。リレーに繋がってから）。[#965] rc3 の保存待ちも同じときに。 */
    private suspend fun retryPendingBlocks() {
        pendingBlocks.value.forEach { saveBlock(it) }
        legacyMutes.value.forEach { saveLegacyMute(it) }
    }

    /**
     * [#94/#95] 指定ユーザーのミュートを解除する（公開/非公開の両方の USER エントリを除いて再発行）。
     * 戻り値: 発行できたか（未ミュート/NIP-44 ロック中/失敗は false）。
     */
    suspend fun unmuteUser(pubkey: String): Boolean = muteListLock.withLock { unmuteUserLocked(pubkey) }

    private suspend fun unmuteUserLocked(pubkey: String): Boolean {
        // [#951] 保存待ちのブロックは手元で外す。ミュートリストに入っていなければそれで終わり（リレーに届かなくても外せる）。
        // [#965] rc3 の保存待ち（[legacyMutes]）も同じ。
        val pending = pubkey in pendingBlocks.value
        val legacy = pubkey in legacyMutes.value
        if (pending || legacy) {
            if (pending) updatePendingBlocks { it - pubkey }
            if (legacy) updateLegacyMutes { it - pubkey }
            if (muteFlow.value?.entries?.none { it.category == MuteCategory.USER && it.value == pubkey } != false) return true
        }
        refreshMute() ?: return false   // [#478]
        val current = muteFlow.value ?: return false
        if (current.nip44Locked) return false                    // 編集不可（NIP-44 ロック中）
        val filtered = current.entries.filterNot { it.category == MuteCategory.USER && it.value == pubkey }
        if (filtered.size == current.entries.size) return false  // ミュートしていない
        return publishMuteListNow(filtered)
    }

    /** [#4] 自分のミュートワード一覧（NIP-51 kind:10000 の private "word"）。 */
    fun muteWordsFlow(): Flow<List<String>> =
        muteFlow.map { m -> m?.entries?.filter { it.category == MuteCategory.WORD }?.map { it.value } ?: emptyList() }

    /** ミュートワードを追加（非公開＝NIP-44 で暗号化）。空/重複は false。/.../ で正規表現。 */
    suspend fun addMuteWord(word: String): Boolean = muteListLock.withLock { addMuteWordLocked(word) }

    private suspend fun addMuteWordLocked(word: String): Boolean {
        val w = word.trim()
        if (w.isEmpty()) return false
        refreshMute() ?: return false   // [#478]
        val current = muteFlow.value
        if (current?.nip44Locked == true) return false
        val entries = current?.entries ?: emptyList()
        if (entries.any { it.category == MuteCategory.WORD && it.value.equals(w, ignoreCase = true) }) return false
        return publishMuteListNow(entries + MuteEntry(MuteCategory.WORD, w, isPublic = false, isPrivate = true))
    }

    /** ミュートワードを削除。 */
    suspend fun removeMuteWord(word: String): Boolean = muteListLock.withLock { removeMuteWordLocked(word) }

    private suspend fun removeMuteWordLocked(word: String): Boolean {
        refreshMute() ?: return false   // [#478]
        val current = muteFlow.value ?: return false
        if (current.nip44Locked) return false
        return publishMuteListNow(current.entries.filterNot { it.category == MuteCategory.WORD && it.value == word })
    }

    // ---- NIP-51 固定投稿(kind:10001) / ブックマーク(kind:10003) ----

    /** 自分の編集可能な e-id リスト（公開 e タグ）。非公開/未知タグは content/other で温存し再発行で失わない。 */
    private class EIdList {
        var at = 0L
        var content: String = ""
        var other: List<List<String>> = emptyList()
        val ids = MutableStateFlow<List<String>>(emptyList())  // 追加順を保持

        /** アカウントを消したとき（[wipeLocalData]）に空へ戻す。 */
        fun reset() {
            at = 0L; content = ""; other = emptyList(); ids.value = emptyList()
        }
    }
    private val bookmarkList = EIdList()
    private val pinnedList = EIdList()

    /** 自分のブックマーク(kind:10003)の event id（追加順）。 */
    fun bookmarkIdsFlow(): StateFlow<List<String>> = bookmarkList.ids
    /** 自分の固定投稿(kind:10001)の event id（追加順）。 */
    fun pinnedIdsFlow(): StateFlow<List<String>> = pinnedList.ids

    /** 他ユーザーも含む固定投稿リスト（author→ordered event id）。プロフィール表示用。 */
    private val pinsByAuthor = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private val pinsAtByAuthor = mutableMapOf<String, Long>()

    private fun updateBookmarkList(e: NostrEvent) {
        if (e.pubkey != myPubkey || e.createdAt <= bookmarkList.at) return
        bookmarkList.at = e.createdAt
        bookmarkList.content = e.content
        val ids = ArrayList<String>(); val other = ArrayList<List<String>>()
        e.tags.forEach { t -> if (t.size >= 2 && t[0] == "e") ids.add(t[1]) else other.add(t) }
        bookmarkList.other = other
        bookmarkList.ids.value = ids.distinct()
        if (ids.isNotEmpty()) subscribeAll("bookmark_items", Filter(ids = ids.distinct(), limit = ids.size))
    }

    private fun updatePinnedList(e: NostrEvent) {
        if ((pinsAtByAuthor[e.pubkey] ?: 0L) >= e.createdAt) return
        pinsAtByAuthor[e.pubkey] = e.createdAt
        val ids = e.tags.filter { it.size >= 2 && it[0] == "e" }.map { it[1] }.distinct()
        pinsByAuthor.value = pinsByAuthor.value + (e.pubkey to ids)
        if (ids.isNotEmpty()) {
            // [#1111] 固定投稿の中身は 1 回取れば足りる。取り終えたら閉じる（開いたプロフィールの数だけ残さない）。
            val subId = "pinitems_${e.pubkey.take(8)}"
            subscribeAll(subId, Filter(ids = ids, limit = ids.size))
            scheduleTransientCleanup(subId, delayMs = hintFetchOpenMs)
        }
        if (e.pubkey == myPubkey) {   // 自分の分は編集用リストにも反映（other/content を温存）。
            pinnedList.at = e.createdAt
            pinnedList.content = e.content
            pinnedList.other = e.tags.filterNot { it.size >= 2 && it[0] == "e" }
            pinnedList.ids.value = ids
        }
    }

    private suspend fun publishEIdList(target: EIdList, kind: Int, ids: List<String>): Boolean = runCatching {
        val tags = ids.map { listOf("e", it) } + target.other
        val signed = publishSigned(UnsignedEvent(kind = kind, content = target.content, tags = tags))
        target.at = signed.createdAt
        target.ids.value = ids
        true
    }.getOrElse { false }

    /** ブックマークをトグル（NIP-51 kind:10003 の公開 e タグ）。戻り値=操作後にブックマーク済みか。 */
    suspend fun toggleBookmark(eventId: String): Boolean = toggleEId(bookmarkList, 10003, eventId)

    /** 固定投稿をトグル（NIP-51 kind:10001、自分のノートのみ）。戻り値=操作後に固定済みか。 */
    suspend fun togglePinned(eventId: String): Boolean {
        val now = toggleEId(pinnedList, 10001, eventId)
        // pinsByAuthor（自分の分）も即時反映。受信の判定時刻も進め、発行前の古い版が後から届いても戻さない。
        myPubkey?.let {
            pinsAtByAuthor[it] = maxOf(pinsAtByAuthor[it] ?: 0L, pinnedList.at)
            pinsByAuthor.value = pinsByAuthor.value + (it to pinnedList.ids.value)
        }
        return now
    }

    /**
     * [#478] e-id リストの 1 件をトグルする。直前に自分の最新版を取り直し（取れなければ発行しない）、その版に当てる。
     * 押した時点の状態と取り直した版での状態が違えば、既に同じ操作が（他の端末で）済んでいるので発行しない（Web と同じ）。
     */
    private suspend fun toggleEId(target: EIdList, kind: Int, eventId: String): Boolean {
        val was = eventId in target.ids.value
        if (refreshOwn(kind) { target.at } is OwnRefetch.Result.Unreachable) return was
        val cur = target.ids.value
        if ((eventId in cur) != was) return eventId in cur
        val ok = publishEIdList(target, kind, if (was) cur - eventId else cur + eventId)
        return if (ok) !was else was
    }

    /** id リスト順に DB から NoteUi を解決する（未取得 id はスキップ）。ブックマーク/固定表示用。 */
    private fun notesByIds(ids: List<String>): Flow<List<NoteUi>> =
        if (ids.isEmpty()) flowOf(emptyList())
        else combine(
            // [#1122] ブックマークが多いと IN の変数が SQLite の上限を超えるので、分けて引く（並びは下で ids に合わせる）。
            SqlInList.flow(ids) { q.eventsByIds(it).asFlow().mapToList(Dispatchers.Default) }, profilesFlow, noteMetaFlow,
        ) { rows, profiles, meta ->
            val byPubkey = profiles.associateBy { it.pubkey }
            val byId = rows.associateBy { it.id }
            ids.mapNotNull { id ->
                byId[id]?.let { r -> applyMeta(withQuoteAndReply(toNoteUi(r, byPubkey[r.pubkey]), r, byPubkey), meta) }
            }
        }.flowOn(Dispatchers.Default)

    /** 自分のブックマーク済みノート（追加順の新しい方が上＝逆順表示）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun bookmarkedNotesFlow(): Flow<List<NoteUi>> =
        bookmarkList.ids.flatMapLatest { notesByIds(it.asReversed()) }.flowOn(Dispatchers.Default)

    /** 指定ユーザーの固定投稿を購読し、固定 note を追加順で返す（ProfileColumn 上部用）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun pinnedNotesFor(pubkey: String): Flow<List<NoteUi>> {
        // [#1111] 固定投稿の一覧（kind:10001）は置き換え可能な 1 件。取り終えたら閉じる。張ったままだと、開いた
        // プロフィールの数だけ購読が残り、再接続のたびに全読み込みリレーへ張り直される（閉じるのはアカウント削除のときだけだった）。
        // 自分の固定投稿の変化は、別の購読（pinnedlist）が拾う。
        val subId = "pins_${pubkey.take(8)}"
        subscribeAll(subId, Filter(kinds = listOf(10001), authors = listOf(pubkey), limit = 1))
        scheduleTransientCleanup(subId, delayMs = hintFetchOpenMs)
        return pinsByAuthor.map { it[pubkey] ?: emptyList() }.distinctUntilChanged()
            .flatMapLatest { notesByIds(it) }.flowOn(Dispatchers.Default)
    }

    /**
     * 自分の kind:10030（NIP-51 絵文字リスト）。直接の `emoji` タグを取り込み、
     * `a`(=30030:pubkey:dtag) 参照のセット作者へ購読を張って kind:30030 を取りに行く。古い版は無視。
     */
    /** [#287] 自分の絵文字リスト（kind:10030 直下の emoji タグのみ。30030 セット由来は含まない）。 */
    fun myEmojiListFlow(): StateFlow<List<CustomEmoji>> = emojiListRep.state

    // [#838] 一覧に出す emoji タグの判定は保存時の差分計算（EmojiListEdit）と同じものを使う。
    private fun emojiTagsToList(tags: List<List<String>>): List<CustomEmoji> = EmojiListEdit.emojis(tags)

    /**
     * [#287] 絵文字エディタからの再発行。
     * [#838] emoji タグを作り直さず、取り直した最新版のタグに画面の一覧 [emojis] との差分（削除・追加・URL の差し替え）
     * だけを当てる（規則は [EmojiListEdit]）。4 要素目付き・一覧に出さない emoji タグ、並び順、a タグ等、content は保つ。
     */
    suspend fun publishEmojiList(emojis: List<CustomEmoji>): Boolean {
        // [#478] エディタの下書きはリレーから新しい版が届くと置き換わるので、保存時点の手元の版が編集の土台。
        // 取り直してそれより新しい版があれば発行しない（他の端末で編集した絵文字を消さない）。
        val basedOnAt = emojiListRep.at
        val r = refreshOwn(10030) { emojiListRep.at } as? OwnRefetch.Result.Reached ?: return false
        if (OwnRefetch.isStale(r.latest, basedOnAt)) { ownListErrors.tryEmit(OwnListError.STALE); return false }
        return publishEmojiListNow(EmojiListEdit.edit(emojiListRep.tags, r.latest?.content.orEmpty(), emojis))
    }

    /** [#775] 絵文字を 1 つ自分の絵文字リストに足した結果。 */
    enum class EmojiAppend { SAVED, DUPLICATE, UNREACHABLE, FAILED }

    /**
     * [#775] 自分の絵文字リスト（kind:10030）に 1 つ足して公開する（ピッカーで作った絵文字の「保存」）。
     * [#478] 最新版を取り直してから、その版に足す（取れなければ公開しない。他の端末で足した絵文字を消さないため）。
     * 同じショートコードが既にあれば足さない。
     * [#838] 足し方はエディタの保存と同じ [EmojiListEdit]（最新版のタグ・content はそのまま、末尾に 1 つ足す）。
     * 同じショートコードの判定は一覧に出さない形の emoji タグも含める（Web と同じ）。
     */
    suspend fun appendToEmojiList(emoji: CustomEmoji): EmojiAppend = emojiListLock.withLock {
        val r = refreshOwn(10030, notify = false) { emojiListRep.at } as? OwnRefetch.Result.Reached
            ?: return@withLock EmojiAppend.UNREACHABLE
        val next = EmojiListEdit.append(emojiListRep.tags, r.latest?.content.orEmpty(), emoji)
            ?: return@withLock EmojiAppend.DUPLICATE
        if (publishEmojiListNow(next)) EmojiAppend.SAVED else EmojiAppend.FAILED
    }

    /**
     * [#1071] 絵文字リストへの追加を 1 つずつ行う（ピッカーの保存と通知の拡大ダイアログが同時に足すと、
     * 同じ土台から 2 回発行して片方が消えるため）。
     */
    private val emojiListLock = Mutex()

    /**
     * [#1071] [appendToEmojiList] をリポジトリのスコープで走らせる（画面を閉じても止めない）。
     * 画面側のスコープで走らせると、閉じたときに取り直しの途中で黙って止まったり、発行した後に手元の版を
     * 記録する前に止まったりする（[publishEmojiListNow] の runCatching がキャンセルを握るため）。
     */
    fun appendToEmojiListDetached(emoji: CustomEmoji): Deferred<EmojiAppend> = scope.async { appendToEmojiList(emoji) }

    /**
     * [#838] [EmojiListEdit] で組み立てた [next] を発行する。
     * [#1049] custom_emoji 表は発行した版のタグから並べ直す（[rebuildCustomEmojis]）。
     */
    private suspend fun publishEmojiListNow(next: UnsignedEvent): Boolean = runCatching {
        val tags = next.tags
        val signed = publishSigned(next)
        // 自分の最新版として記録（State/at/KV を同時に確定）し、購読エコーで古い扱いされないようにする。
        emojiListRep.commit(tags, signed.createdAt)
        // 発行は済んでいるので、並べ直しに失敗しても保存は成功として返す（やり直しは裏で）。
        withContext(relayDispatcher) { runCatching { rebuildCustomEmojis() } }.onFailure { scheduleEmojiRebuild() }
        true
    }.getOrDefault(false)

    private fun updateEmojiList(e: NostrEvent) {
        // [#396] 受信ゲート（自分の・手元の版以上）と State/at/KV の更新は共通処理。
        if (!emojiListRep.accept(e, myPubkey)) return
        // [#1049] 参照しなくなったセットの控えを捨ててから、リストの順に並べ直す。
        val coords = CustomEmojiOrder.setCoords(e.tags)
        val kept = emojiSets.value.filterKeys { it in coords }
        if (kept.size != emojiSets.value.size) { emojiSets.value = kept; saveEmojiSets() }
        scheduleEmojiRebuild()
        // 参照しているセットだけを、作者ごとに d で絞って取りに行く。
        coords.mapNotNull(CustomEmojiOrder::authorAndD).groupBy({ it.first }, { it.second }).forEach { (author, ds) ->
            subscribeAll("emojiset_$author", Filter(kinds = listOf(CustomEmojiOrder.SET_KIND), authors = listOf(author), dTags = ds.distinct()))
        }
    }

    /**
     * kind:30030 絵文字セット。[#1049] 自分の絵文字リストが参照しているセットの、手元より新しい版だけを取り込む
     * （以前は届いたセットを全部・版も見ずに取り込んでいた）。
     */
    private fun updateEmojiSet(e: NostrEvent) {
        val coord = CustomEmojiOrder.coordOf(e.pubkey, e.dTag())
        if (coord !in CustomEmojiOrder.setCoords(emojiListRep.tags)) return
        val known = emojiSets.value[coord]
        if (known != null && e.createdAt <= known.at) return
        emojiSets.update { it + (coord to EmojiSetCache(e.createdAt, EmojiListEdit.emojis(e.tags).map { c -> listOf(c.shortcode, c.url) })) }
        saveEmojiSets()
        scheduleEmojiRebuild()
    }

    /** [#1049] 届いている絵文字セットの控え 1 件（[at] = その版の created_at、[emojis] = [shortcode, url] をセットの中の順で）。 */
    @kotlinx.serialization.Serializable
    private data class EmojiSetCache(val at: Long = 0L, val emojis: List<List<String>> = emptyList())

    /**
     * [#1049] 自分の絵文字リストが参照しているセットの控え（座標 `30030:<pubkey>:<d>` → 中身）。KV に保存して起動時に復元する。
     * リストの順に並べるには、リストのタグ（[emojiListRep]）とセットの中身の両方が要る。
     */
    private val emojiSets = MutableStateFlow<Map<String, EmojiSetCache>>(emptyMap())
    private val emojiSetsSerializer = MapSerializer(String.serializer(), EmojiSetCache.serializer())

    private fun saveEmojiSets() = putSettingAsync(EMOJI_SETS_KEY, json.encodeToString(emojiSetsSerializer, emojiSets.value))

    private fun restoreEmojiSets() {
        val raw = q.getSetting(EMOJI_SETS_KEY).executeAsOneOrNull() ?: return
        emojiSets.value = runCatching { json.decodeFromString(emojiSetsSerializer, raw) }.getOrDefault(emptyMap())
    }

    /**
     * [#1049] custom_emoji 表を、絵文字リストの順（[CustomEmojiOrder]）に入れ直す。並べ替えない。
     * 参照しているセットがまだ届いていないあいだ（列を足す前の DB・ログイン直後）は、表に残っている絵文字を消さずに
     * 末尾に今の順で残す（届いた時点で正しい位置に入る）。全部届いていれば、表はリストとセットの中身だけになる。
     *
     * 必ず [relayDispatcher] の上で呼ぶ（取り込みの中からは [scheduleEmojiRebuild]）。取り込みのトランザクションの
     * 中で入れ子にすると、Desktop（スレッドごとに接続を持つ）では設定の保存と書き込みがぶつかったときに
     * 取り込みごと巻き戻る。読むのはトランザクションの外、トランザクションは書き込みから始める
     * （読んでから書くと、他の書き込みと重なったときに待てずに失敗する）。
     */
    private fun rebuildCustomEmojis() {
        val built = CustomEmojiOrder.build(
            emojiListRep.tags,
            emojiSets.value.mapValues { (_, set) -> set.emojis.filter { it.size >= 2 }.map { CustomEmoji(it[0], it[1]) } },
        )
        val current = q.allCustomEmojis().executeAsList().map { CustomEmoji(it.shortcode, it.image_url) }
        val listed = built.emojis.map { it.shortcode }.toSet()
        val next = built.emojis + (if (built.missing) current.filter { it.shortcode !in listed } else emptyList())
        // 変わっていなければ書かない（セットが届くたびに一覧を流し直さない）。
        if (current == next) return
        val now = currentUnixTime()
        q.transaction {
            q.clearCustomEmojis()
            next.forEachIndexed { i, e -> q.upsertCustomEmoji(e.shortcode, e.url, now, i.toLong()) }
        }
    }

    /** [#1049] 取り込みの中から: 並べ直しを [relayDispatcher] に回す（失敗したら少し待ってやり直す）。 */
    private fun scheduleEmojiRebuild() {
        scope.launch(relayDispatcher) {
            repeat(3) { attempt ->
                if (runCatching { rebuildCustomEmojis() }.isSuccess) return@launch
                delay(300L * (attempt + 1))
            }
        }
    }

    /** 自分の kind:3 から p タグ（フォロー先）を取り出す。古い版は無視（created_at で判定）。 */
    private fun updateFollows(e: NostrEvent) {
        if (e.pubkey != myPubkey) return
        if (e.createdAt < followsAt) return
        ownContacts = e   // [#475] 再発行でタグ・content を失わないよう版ごと持つ
        followsAt = e.createdAt
        follows.value = ContactListEdit.follows(e.tags)   // [#1117] 同じ p が 2 回あっても 1 つに（一覧の key が重複して落ちる）
    }

    // ---- [#96/#97/#98] ソーシャルグラフ（任意 pubkey の kind:3 集計） ----

    /** 全 pubkey の kind:3 をメモリに集計（pubkey → 最新の created_at と p タグ）。DB には入れない。 */
    // [#80-OOM] kind:3 は1通で数百〜数千の p タグを持つ巨大イベント。届いた全員分の
    // 全リストを保持すると、フォロワー集計（kind:3 を最大500通引き込む）で 100MB 級に
    // 膨らみ heap(256MB) が枯渇する。全リストは「明示的に要求した対象（閲覧中の
    // プロフィール）」だけ LRU（最大8人）で保持し、フォロワー集計には真偽値しか積まない。
    private val contactsByAuthor = MutableStateFlow<Map<String, Pair<Long, List<String>>>>(emptyMap())
    private val contactsInterest = ArrayDeque<String>()  // 全リスト保持を許可した pubkey（挿入順・最大8）

    /** 進行中のフォロワー集計（target → 発行者 → (createdAt, 対象を含むか)）。フェッチ中のみ登録。 */
    private val followerScans = mutableMapOf<String, MutableMap<String, Pair<Long, Boolean>>>()

    /** kind:3 の取り込み。発行者ごと最新版のみ・保持は要求済み対象と進行中集計に限定。 */
    private fun captureContacts(e: NostrEvent) {
        if (e.pubkey in contactsInterest) {
            val prev = contactsByAuthor.value[e.pubkey]
            if (prev == null || prev.first < e.createdAt) {
                val ps = ContactListEdit.follows(e.tags)   // [#1117] 重複を除く（「フォロー中」一覧の key が重複して落ちる）
                contactsByAuthor.value = contactsByAuthor.value + (e.pubkey to (e.createdAt to ps))
            }
        }
        // 進行中のフォロワー集計へは「対象を含むかどうか」だけ記録（リスト本体は保持しない）。
        followerScans.forEach { (target, seen) ->
            val prev = seen[e.pubkey]
            if (prev == null || prev.first < e.createdAt) {
                seen[e.pubkey] = e.createdAt to e.tags.any { it.size >= 2 && it[0] == "p" && it[1] == target }
            }
        }
    }

    /**
     * [#96/#98] 対象ユーザーのフォロー先（kind:3 の p タグ）。
     * 呼び出し時に接続中リレー＋インデクサへ単発 REQ を投げ、届き次第 flow が更新される。
     * 自分は publish の楽観反映も追う既存 [follows] をそのまま返す。
     */
    fun followsOf(pubkey: String): Flow<List<String>> {
        if (pubkey == myPubkey) return follows
        requestContactsOf(pubkey)
        return contactsByAuthor.map { it[pubkey]?.second.orEmpty() }
    }

    /** 対象の kind:3 を単発 REQ し、全リスト保持の許可（LRU 最大8）を与える。 */
    private fun requestContactsOf(pubkey: String) {
        if (pubkey in contactsInterest) return  // 取得済み（更新は通常の受信で追える範囲でよい）
        contactsInterest.addLast(pubkey)
        if (contactsInterest.size > 8) {
            val evicted = contactsInterest.removeFirst()
            contactsByAuthor.value = contactsByAuthor.value - evicted
        }
        val subId = "contacts_of_${pubkey.take(12)}"
        subscribeAll(subId, Filter(kinds = listOf(3), authors = listOf(pubkey), limit = 1))
        subscribeTargeted("${subId}_idx", indexerRelays.toSet(), Filter(kinds = listOf(3), authors = listOf(pubkey), limit = 1))
        scope.launch { delay(6000); unsubscribeAll(subId); unsubscribeAll("${subId}_idx") }
    }

    /** ページング付きフォロワー集計の1ページ分。[hasMore]=true なら続きを取れる見込みがある。 */
    data class FollowersPage(val followers: List<String>, val hasMore: Boolean)

    // フォロワー集計の累積（対象1人分のみ保持）と続きカーソル（観測済み kind:3 の最古 created_at - 1）。
    private var followerAccumTarget: String? = null
    private var followerAccum = mutableMapOf<String, Pair<Long, Boolean>>()
    private var followerCursor: Long? = null

    /**
     * [#97] 対象を p タグに含む kind:3 の発行者＝フォロワーを1ページ分収集する
     * （リレーで観測できた範囲のみ・全数ではない）。
     * [#80-OOM 続報] kind:3 は1通で数百〜数千 p タグの巨大イベントで、全接続リレーに
     * limit 500 で投げるとパース洪水だけで heap が枯渇する（プロフィールを開くと OOM）。
     *  - 自動では実行しない（フォロワー一覧を開いた時のみ呼ぶ）
     *  - インデクサリレーだけに投げる（全接続リレーへの重複 REQ をやめる）
     *  - limit [pageSize] のページング（観測した created_at を until カーソルに続きを取る）
     * 同一発行者は最新の kind:3 だけ採用し、対象を含まない発行者は除外（アンフォロー検出）。
     * メモリには「含むか」の真偽値しか積まない（[captureContacts] の followerScans 経由）。
     */
    suspend fun fetchFollowersPage(pubkey: String, reset: Boolean, pageSize: Int = 100): FollowersPage {
        if (reset || followerAccumTarget != pubkey) {
            followerAccumTarget = pubkey
            followerAccum = mutableMapOf()
            followerCursor = null
        }
        val seen = followerAccum
        val before = seen.size
        followerScans[pubkey] = seen
        val subId = "followers_of_${pubkey.take(12)}"
        subscribeTargeted(
            subId, indexerRelays.toSet(),
            Filter(kinds = listOf(3), pTags = listOf(pubkey), limit = pageSize, until = followerCursor),
        )
        try {
            delay(2500)
        } finally {
            // 画面離脱等でキャンセルされても REQ と集計テーブルを残さない。
            followerScans.remove(pubkey)
            unsubscribeAll(subId)
        }
        followerCursor = seen.values.minOfOrNull { it.first }?.let { it - 1 }
        return FollowersPage(
            followers = seen.filterValues { it.second }.keys.toList(),
            hasMore = seen.size > before,
        )
    }

    /** [#99] 対象ユーザーの NIP-65 リレー（受信済みキャッシュから最大 [max] 件）。nprofile のリレーヒント用。 */
    fun nip65RelaysOf(pubkey: String, max: Int = 3): List<String> =
        nip65ByAuthor[pubkey]?.second?.take(max).orEmpty()

    /**
     * 自分の kind:10002（NIP-65）から `r` タグを取り出してリレーリストへ。
     * マーカー無し=read+write、"read"=Inbox のみ、"write"=Outbox のみ。
     * DB に 'nip65' として保存し、read(Inbox) のものだけ購読接続する。古い版は無視。
     * write 専用(Outbox)は購読せず、配信時に一時接続する（NIP-65 outbox）。
     */
    // ---- [#relay-recs] リレーのオススメ（フォロー中の NIP-65 集計） ----

    /** フォロー中の kind:10002 をメモリに集計（pubkey → 最新の r タグ URL 群）。DB には入れない。 */
    private val nip65ByAuthor = mutableMapOf<String, Pair<Long, List<String>>>()

    private fun captureNip65(e: NostrEvent) {
        val prev = nip65ByAuthor[e.pubkey]
        if (prev != null && prev.first >= e.createdAt) return
        val urls = e.tags.filter { it.size >= 2 && it[0] == "r" }
            .map { normalizeRelayUrl(it[1]) }
            .filter { it.startsWith("wss://") }
        nip65ByAuthor[e.pubkey] = e.createdAt to urls
        // [#254-profile] write リレー（marker 無し=両用 / "write"）も保持。アウトボックス購読が使う。
        val writeUrls = e.tags.filter { it.size >= 2 && it[0] == "r" && (it.size < 3 || it[2] == "write") }
            .map { normalizeRelayUrl(it[1]) }
            .filter { it.startsWith("wss://") }
        nip65WriteByAuthor[e.pubkey] = writeUrls
        // [#386] プロフィールの「使用リレー」表示用に read/write マーカー付きで保持する
        // （上の2つは購読先の解決用で、マーカーを落としてしまっている）。
        val prefs = nip65PrefsFromTags(e.tags) { normalizeRelayUrl(it) }
        if (prefs.isNotEmpty()) {
            val next = nip65PrefsByAuthor.value.toMutableMap()
            next[e.pubkey] = prefs
            evictAuthors(next, NIP65_PREFS_AUTHOR_CAP)   // 表示中の著者は残す [#388-review]
            nip65PrefsByAuthor.value = next
        }
    }

    /** [#386] 著者 → NIP-65 の `r` タグ（read/write マーカー込み）。メモリのみ・セッション内。 */
    private val nip65PrefsByAuthor = MutableStateFlow<Map<String, List<RelayPref>>>(emptyMap())

    /**
     * [#386] 指定ユーザーの使用リレー（kind:10002）。未受信なら空。
     * 購読はプロフィール画面が張っている kind:10002 の REQ に相乗りする。
     */
    fun nip65PrefsOf(pubkey: String): Flow<List<RelayPref>> =
        nip65PrefsByAuthor.map { it[pubkey].orEmpty() }.distinctUntilChanged()


    /** [#254-profile] 著者 → write リレー（captureNip65 が更新。メモリのみ・セッション内）。 */
    private val nip65WriteByAuthor = mutableMapOf<String, List<String>>()

    // ---- [#385] NIP-51 セット（kind:30000 フォローセット / 30003 ブックマークセット）----

    /**
     * [#385][#389] 指定ユーザーの公開 NIP-51 セット（新しい順）。記事(30023)と同じく
     * event テーブルを読む（版の畳み込みは addressableEventsFlow / parseNip51Sets）。
     * 購読は [subscribeColumn] 側で行う。
     */
    fun listSetsOf(pubkey: String): Flow<List<Nip51Set>> =
        combine(
            addressableEventsFlow(30000, pubkey),
            addressableEventsFlow(30003, pubkey),
        ) { follows, bookmarks -> parseNip51Sets(follows + bookmarks) }
            .flowOn(Dispatchers.Default)

    /** [#385] ブックマークセットの中身表示用（id 順に DB から解決。未取得はスキップ）。 */
    fun notesByIdsFlow(ids: List<String>): Flow<List<NoteUi>> = notesByIds(ids)

    /**
     * 「フォロー中でよく使われているリレー」を返す（url → 使用人数、多い順）。
     * フォロー先の kind:10002 を接続中リレー＋インデクサへ一括要求し、数秒集めて集計する。
     * 常に“いまの”有力候補が出る nostr ネイティブなレコメンド（静的リストは新規垢向けフォールバック）。
     */
    suspend fun fetchRelayRecommendations(): List<Pair<String, Int>> {
        val authors = follows.value.take(300)  // REQ の肥大化を避けて直近300人まで
        if (authors.isEmpty()) return emptyList()
        val subId = "recs_nip65"
        subscribeAll(subId, Filter(kinds = listOf(10002), authors = authors))
        subscribeTargeted("${subId}_idx", indexerRelays.toSet(), Filter(kinds = listOf(10002), authors = authors))
        try {
            delay(3500)
        } finally {
            // 画面離脱等で呼び出し元コルーチンがキャンセルされても REQ を残さない
            // （unsubscribeAll は repo スコープへ enqueue するのでキャンセル中でも安全）。
            unsubscribeAll(subId)
            unsubscribeAll("${subId}_idx")
        }
        val followSet = authors.toSet()
        val registered = q.allRelays().executeAsList().map { normalizeRelayUrl(it.url) }.toSet()
        return nip65ByAuthor.filterKeys { it in followSet }
            .values.flatMap { it.second.distinct() }
            .groupingBy { it }.eachCount()
            .filterKeys { it !in registered }
            .entries.sortedByDescending { it.value }
            .take(12)
            .map { it.key to it.value }
    }

    /**
     * [#74] 「フォロー中が DM 受信に使っているリレー」を返す（url → 使用人数、多い順）。
     * フォロー先の kind:10050 を接続中リレー＋インデクサへ一括要求し、数秒集めて集計する。
     * DM リレーには適性（NIP-42 AUTH・gift wrap 保持）が要るため、静的リストではなく
     * 実際に DM 受信に使われているリレーを提示する（ingest の updateDmRelayList が
     * 全 pubkey の 10050 を保持しているのでそれを集計する）。
     */
    suspend fun fetchDmRelayRecommendations(): List<Pair<String, Int>> {
        val authors = follows.value.take(300)  // REQ の肥大化を避けて直近300人まで
        if (authors.isEmpty()) return emptyList()
        val subId = "recs_10050"
        subscribeAll(subId, Filter(kinds = listOf(10050), authors = authors))
        subscribeTargeted("${subId}_idx", indexerRelays.toSet(), Filter(kinds = listOf(10050), authors = authors))
        try {
            delay(3500)
        } finally {
            // 画面離脱等でキャンセルされても REQ を残さない（fetchRelayRecommendations と同じ）。
            unsubscribeAll(subId)
            unsubscribeAll("${subId}_idx")
        }
        val followSet = authors.toSet()
        val registered = myPubkey?.let { dmRelaysByAuthor.value[it] }.orEmpty().toSet()
        return dmRelaysByAuthor.value.filterKeys { it in followSet && it != myPubkey }
            .values.flatMap { it.distinct() }
            .groupingBy { it }.eachCount()
            .filterKeys { it !in registered }
            .entries.sortedByDescending { it.value }
            .take(12)
            .map { it.key to it.value }
    }

    /**
     * 受信した自分の kind:10002 を relay 表と接続に反映する（受信ゲートと State は [relayListRep]）。
     * [entries] は受け入れた版の r タグから導出したリレー設定。
     */
    private fun applyRelayList(entries: List<RelayPref>, prune: Boolean = true) {
        entries.forEach {
            q.upsertRelay(it.url, if (it.read) 1 else 0, if (it.write) 1 else 0, "nip65")
            if (it.read) ensureRelay(it.url)
        }
        // [#1109] この版から外れた NIP-65 の行を消す。残すと、ほかの端末で外したリレーを読み書きし続け、
        // この端末の「保存して公開」（表の全行から作る）で復活する。手で足した行（manual）は残す。
        if (prune) dropStaleNip65Rows(entries)
        // [#default-purge] 自分の NIP-65 が取れたら、ブートストラップ用 default リレーは用済み。
        // 一覧から削除し接続も閉じる（同じ URL が NIP-65 にあれば upsert で nip65 へ昇格済みなので対象外）。
        // read できるリレーが1つも無いリストの場合だけは、接続手段を失わないよう default を残す。
        if (entries.any { it.read }) {
            val keep = entries.map { it.url }.toSet()
            q.allRelays().executeAsList()
                .filter { it.source == "default" && normalizeRelayUrl(it.url) !in keep }
                .forEach { row -> dropRelayRow(row.url) }
        }
        // [#1109] 外した結果、読み込みリレーが 1 つも無くなる版（空・書き込みだけの一覧）では、既定のリレーを戻す。
        if (q.allRelays().executeAsList().none { it.read != 0L }) {
            bootstrapUrls.forEach { q.insertRelayIfAbsent(normalizeRelayUrl(it), 1, 1, "default") }
        }
    }

    /**
     * [#1109] リレー表に反映済みの自分の kind:10002 の版（生タグ + created_at）を KV に控える。
     * **呼び出したスレッドでそのまま書く**（受信のときは取り込みのトランザクションの中。リレー表の書き換えと同時に確定する）。
     */
    private fun saveRelayListVersion() {
        q.putSetting(RELAY_LIST_KEY, json.encodeToString(OwnListBackup.serializer(), OwnListBackup(relayListRep.tags, relayListRep.at)))
    }

    /** [#1109] 起動時: 控えた版を戻す（これより古い版が届いても、リレー表を巻き戻さない）。 */
    private fun restoreRelayListVersion() {
        val raw = q.getSetting(RELAY_LIST_KEY).executeAsOneOrNull()?.ifBlank { null } ?: return
        val b = runCatching { json.decodeFromString(OwnListBackup.serializer(), raw) }.getOrNull() ?: return
        relayListRep.commit(b.tags, b.at)
        pruneRelayListOnStart()
    }

    /**
     * [#1109] 前回、控えが無い状態で足すだけにした版（[RELAY_LIST_PRUNE_KEY]）の後始末。そのセッションの間に届いた
     * いちばん新しい版が控えに残っているので、起動時にその版から外れた NIP-65 の行を消す。
     */
    private fun pruneRelayListOnStart() {
        if (q.getSetting(RELAY_LIST_PRUNE_KEY).executeAsOneOrNull() != "1") return
        dropStaleNip65Rows(relayListRep.state.value)
        if (q.allRelays().executeAsList().none { it.read != 0L }) {
            bootstrapUrls.forEach { q.insertRelayIfAbsent(normalizeRelayUrl(it), 1, 1, "default") }
        }
        q.putSetting(RELAY_LIST_PRUNE_KEY, "")
    }

    /** [#1109] [entries]（反映する版）に載っていない NIP-65 の行を消す。 */
    private fun dropStaleNip65Rows(entries: List<RelayPref>) {
        val listed = entries.map { normalizeRelayUrl(it.url) }.toSet()
        RelayListApply.staleNip65Rows(q.allRelays().executeAsList().map { it.url to it.source }, listed) { normalizeRelayUrl(it) }
            .forEach { url -> dropRelayRow(url) }
    }

    /**
     * リレー表から 1 行消す。接続は、ほかの用途で使っていなければ閉じる。
     *
     * 受け取ったリレーリストから外れたリレーでも、自分の DM リレー・リレーを指定したカラム・チャンネルの接続として
     * 使っていることがある。無条件に閉じると、つなぎ直す経路が無く、そのセッションの間 DM やカラムが届かなくなる。
     *  - 開いているカラムが掴んでいる（[transientPins]）: そのまま残す
     *  - リレーを限定した購読の送り先になっている: 接続は残し、全リレー向けの購読だけ外す（読み込みリレーではなくなった）
     *  - どちらでもない: 閉じる
     * 読み込みリレー向けの購読は、リレー表の変化を見て [retargetReadSubs] が外す。
     */
    private fun dropRelayRow(url: String) {
        val u = normalizeRelayUrl(url)
        q.deleteRelay(url)
        scope.launch(relayDispatcher) {
            val client = relays[u] ?: return@launch
            val pinned = transientPins[u]?.isNotEmpty() == true
            val targeted = subTargets.any { (subId, targets) -> subId !in readSubs && u in targets }
            when (RelayListApply.onDropped(pinned = pinned, targeted = targeted)) {
                RelayListApply.Dropped.KEEP -> Unit
                RelayListApply.Dropped.DEMOTE -> {
                    activeSubs.keys.filter { it !in subTargets }.forEach { client.unsubscribe(it) }
                    unlimitedServed.remove(u)
                }
                RelayListApply.Dropped.CLOSE -> {
                    relays.remove(u)
                    client.stop()
                    hintRelays.remove(u)
                    unlimitedServed.remove(u)
                    refreshRelayConns()
                }
            }
        }
    }

    /** #t/#e/#p をタグ索引へ（ハッシュタグ等のカラム検索用）。't' は小文字化。
     *  [#389] 索引するタグ名は kind 別（[indexableTagKeys]）。 */
    private fun indexTags(e: NostrEvent) {
        val keys = indexableTagKeys(e.kind)
        e.tags.forEach { tag ->
            if (tag.size >= 2 && tag[0] in keys) {
                val value = if (tag[0] == "t") tag[1].lowercase() else tag[1]
                q.insertTag(e.id, tag[0], value)
            }
        }
    }

    /**
     * 自分の最新 kind:0 の生 content(JSON)。未取得なら null。編集時の未知フィールド温存に使う。
     * イベント表は起動時 purge で消える & 受信 kind:0 は profile 表にしか入らないため、
     * 自分の分だけ KV(MY_PROFILE_JSON)に退避したものを優先で読む（無ければイベント表）。
     * [#920] KV は公開鍵ごとに分ける。以前は 1 つだけで、鍵を切り替えても前のアカウントの版が残り、
     * 新しい鍵で初めて保存したプロフィールに前のアカウントの項目（アイコン・自己紹介など）が混ざっていた。
     */
    fun myProfileContent(): String? {
        val pk = myPubkey ?: return null
        return q.getSetting(ownProfileKey(MY_PROFILE_JSON, pk)).executeAsOneOrNull()?.ifBlank { null }
            ?: q.myProfileContent(pk).executeAsOneOrNull()
    }

    /**
     * [#921] 自分の最新 kind:0 のタグ（カスタム絵文字など）。保存時にそのまま引き継ぐ。
     * KV（公開鍵ごと）を優先し、無ければイベント表。どちらにも無ければ空。
     */
    internal fun myProfileTags(pk: String): List<List<String>> {
        val raw = q.getSetting(ownProfileKey(MY_PROFILE_TAGS, pk)).executeAsOneOrNull()?.ifBlank { null }
            ?: q.myProfileTags(pk).executeAsOneOrNull()
        return raw?.let { parseTags(it) } ?: emptyList()
    }

    /** [#920] 自分の kind:0 を退避する KV のキー（公開鍵ごと）。 */
    private fun ownProfileKey(base: String, pk: String) = "$base:$pk"

    /**
     * [M18-#2] プロフィール(kind:0)を発行。既存 content の**未知フィールドは保持**し、標準キーだけ上書き。
     * 空文字のキーは削除。組み立ては [ProfileEdit.buildContent]。
     * [#920] name と display_name は別の項目として、変えたキーだけを書き換える（以前は表示名を name にも書き、name が消えていた）。
     * [#921] タグ（カスタム絵文字など）は取り直した最新版のものを引き継ぐ（以前は空で発行して消えていた）。
     * [fields] は [ProfileEdit.FIELDS] のうち変えた項目だけ。
     *
     * [#171] 署名（Keychain/外部署名等）や配信の失敗を握って **成否を Boolean で返す**。
     * 以前は例外を投げ、呼び出し側が捕捉せず「保存成功」表示のまま実発行されない不具合があった
     * （iOS で顕在化。署名がキャンセル/失敗しても更新されない）。
     */
    suspend fun publishProfile(fields: Map<String, String>): Boolean {
        return try {
            val pk = myPubkey ?: SignerProvider.current().publicKeyHex().also { myPubkey = it; myPubkeyFlow.value = it }
            // [#478] 受け取っていない・古い kind:0 を土台にすると、他の端末で変えた項目や未知フィールドを消す。
            // 取り直して手元（KV）に反映させてから、変えた項目（[fields]）だけ差し替える。取れなければ発行しない。
            if (refreshOwn(0) { myProfileAt } is OwnRefetch.Result.Unreachable) return false
            // KV優先(purge耐性)で生JSONを読む。イベント表は起動時purgeで消えるため直読みは不可。
            val content = ProfileEdit.buildContent(myProfileContent(), fields)
            val tags = myProfileTags(pk)
            val signed = publishSigned(UnsignedEvent(kind = 0, content = content, tags = tags))
            // 次回編集の温存元を更新（purge 耐性のため KV に保持）
            q.putSetting(ownProfileKey(MY_PROFILE_JSON, pk), content)
            q.putSetting(ownProfileKey(MY_PROFILE_TAGS, pk), tagsToJson(tags))
            upsertProfile(signed)  // ローカル projection を即更新
            true
        } catch (e: CancellationException) {
            throw e  // コルーチンのキャンセルは握らない
        } catch (e: Throwable) {
            println("Nostrism publishProfile failed: ${e.message}")
            false
        }
    }

    /** [#478] 手元（[MY_PROFILE_JSON]）にある自分の kind:0 の created_at（このプロセスで受け取った・発行した最新）。 */
    @kotlin.concurrent.Volatile private var myProfileAt = 0L

    private fun upsertProfile(e: NostrEvent) {
        // NIP-01 kind:0 の content は JSON 文字列（user metadata）。標準フィールドを整理して取り込む。
        val o = runCatching { json.parseToJsonElement(e.content).jsonObject }.getOrNull()
        fun str(vararg keys: String): String? =
            keys.firstNotNullOfOrNull { k -> o?.get(k)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } }
        // 表示名は display_name(または displayName) を優先、無ければ name。
        val name = str("display_name", "displayName", "name") ?: ""
        val nip05 = str("nip05") ?: ""                        // NIP-05 認証ID(name@domain)
        val picture = str("picture")                          // アバター
        val about = str("about") ?: ""                        // 自己紹介(bio)
        val website = str("website")                          // ウェブサイト
        val lud16 = str("lud16", "lud06")                     // Lightning アドレス(NIP-57)
        val banner = str("banner")                            // ヘッダ画像
        q.insertProfileIfAbsent(e.pubkey, name, nip05, picture, e.createdAt, about, website, lud16, banner)
        q.updateProfileIfNewer(name, nip05, picture, e.createdAt, about, website, lud16, banner, e.pubkey, e.createdAt)
        // 自分の kind:0 は生JSONを KV に退避（編集時の未知フィールド温存。purge で消えないように）。
        // [#478] 後から届いた古い版で退避を戻さない（編集の土台が古くなる）。
        if (e.pubkey == myPubkey && e.createdAt >= myProfileAt) {
            myProfileAt = e.createdAt
            q.putSetting(ownProfileKey(MY_PROFILE_JSON, e.pubkey), e.content)
            q.putSetting(ownProfileKey(MY_PROFILE_TAGS, e.pubkey), tagsToJson(e.tags))   // [#921]
        }
    }

    private fun toNoteUi(row: Event, prof: app.nostrdeck.db.Profile?): NoteUi {
        val name = prof?.name?.takeIf { it.isNotBlank() } ?: row.pubkey.take(10)
        // [#326] extractMedia の null は「表示する本文が残らなかった」。NoteUi.text の null は
        // 「未処理（content を表示せよ）」なので、ここで空文字に落とさないと消費側の
        // フォールバックが剥がしたはずの URL を復活させる（動画のみの投稿で実際に起きた）。
        val (strippedText, images) = extractMedia(row.content)
        val text = strippedText ?: ""
        val tags = parseTags(row.tags_json)
        // NIP-10: kind:1 が #e を持てば返信（プロフィールの「投稿/リプライ」振り分け用）。
        // [#380] kind:1111 NIP-22 コメントは常に返信扱い。
        val isReply = (row.kind.toInt() == 1 && tags.any { it.size >= 2 && it[0] == "e" }) ||
            row.kind.toInt() == Nip22.KIND
        // NIP-30: 本文中の :shortcode: → 画像URL のマップ。
        val emojis = tags.filter { it.size >= 3 && it[0] == "emoji" }.associate { it[1] to it[2] }
        // NIP-36: content-warning タグ（あれば表示前に折りたたむ）。2要素目が理由（任意）。
        val cw = tags.firstOrNull { it.isNotEmpty() && it[0] == "content-warning" }
            ?.let { if (it.size >= 2) it[1] else "" }
        // [#312] NIP-89 client タグ（どのアプリから投稿されたか）。
        // 形は ["client", "<名前>", "<31990:...>"?, "<relay>"?]。名前だけの2要素が大半。
        // 名前が空のものは表示しても意味がないので落とす。極端に長い名前は行を壊すため丸める。
        val client = tags.firstOrNull { it.size >= 2 && it[0] == "client" }
            ?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
            ?.let { if (it.length > 24) it.take(24) + "…" else it }
        return NoteUi(
            event = NostrEvent(row.id, row.pubkey, row.kind.toInt(), row.created_at, row.content, emptyList(), row.sig),
            author = Profile(row.pubkey, name, prof?.handle ?: "", prof?.picture_url, lud16 = prof?.lud16).nick(),
            text = text, images = images, isReply = isReply, customEmojis = emojis, contentWarning = cw,
            clientName = client,
            // [#140] event.tags は再コンポーズ最適化のため空で持つ（従来仕様）。表示に必要な
            // imeta（dim/blurhash/thumb）だけをここで抽出して NoteUi に載せる。
            imeta = app.nostrdeck.model.imetaInfo(tags),
            // [#1129] ミュートの判定（ハッシュタグ・スレッド）に要るタグの値だけを写す。
            hashtags = tags.filter { it.size >= 2 && it[0] == "t" }.map { it[1].lowercase() }.distinct(),
            refEventIds = tags.filter { it.size >= 2 && it[0] == "e" }.map { it[1] }.distinct(),
        )
    }

    // ---- [M8-repost] フォロー中タイムラインのリポスト/引用展開 ----

    /**
     * [M8-repost] フォロー中の1行を表示用 NoteUi に。
     *  - kind:6/16 … 元ノートを表示し repostedBy にリポスト主を設定（元が解決できなければ null=非表示）。
     *  - kind:1    … q タグがあれば quoted に引用元を解決して載せる。
     */
    private fun toFollowingNoteUi(row: Event, byPubkey: Map<String, app.nostrdeck.db.Profile>): NoteUi? {
        return when (row.kind.toInt()) {
            6, 16 -> {
                val tags = parseTags(row.tags_json)
                val eTag = tags.firstOrNull { it.size >= 2 && it[0] == "e" }
                val origId = eTag?.getOrNull(1)
                // 元ノートも通常表示と同じく引用/返信を解決する（俳句bot 等の nevent 引用が
                // リポスト経由だと生リンクのまま残っていた）。
                // [#1100] 埋め込みを直接は表示しない。確かめて取り込んだもの（[ingest] の 6 / 16）だけが手元にある。
                // 手元に無ければ、下で元投稿を取りに行く（削除済みの投稿は取り込まれないので、出ないまま）。
                val origRow = origId?.let { q.eventById(it).executeAsOneOrNull() }
                    ?.takeUnless { PrivateKinds.isPrivate(it.kind.toInt()) }   // [#1133] DM の id を指すリポストで本文を出さない
                val original = origRow?.let { withQuoteAndReply(toNoteUi(it, byPubkey[it.pubkey]), it, byPubkey) }
                if (original == null) {
                    // 元ノートが未取得ならリポストを捨てず、リレーヒント(e タグ3要素目)付きで取得を促す。
                    // 届き次第フィードが再解決され、フォロー中の人のリポストが表示される。
                    if (origId != null) requestEvent(origId, eTag?.getOrNull(2)?.let { listOf(it) }.orEmpty())
                    return null
                }
                // [#61] リポストは元投稿のコピーとして別エントリで出す。リポストイベント自身の id を
                // 持たせ、元投稿(repostId=null)と id 衝突しない一意キーにする（元は元の位置に残す）。
                original.copy(
                    repostedBy = profileFor(row.pubkey, byPubkey),
                    repostAt = row.created_at,
                    repostId = row.id,
                )
            }
            else -> withQuoteAndReply(toNoteUi(row, byPubkey[row.pubkey]), row, byPubkey)
        }
    }

    /**
     * 引用(本文中の nostr:nevent・note / q タグ)と返信親を解決して NoteUi に載せる。
     *  - 本文の参照は「解決できたときだけ」カード化し、その参照トークンを本文から取り除く。
     *    解決できない（未取得の）参照はリンク(↗note1…)のまま残す（届けば次の再解決で展開）。
     *  - 本文に参照が無い場合は q タグから引用元を補完する。
     */
    private fun withQuoteAndReply(
        base: NoteUi, row: Event, byPubkey: Map<String, app.nostrdeck.db.Profile>,
    ): NoteUi {
        // 画像が無いノートは base.text が null（表示は event.content）。それでも本文中の nevent/note を
        // カード化できるよう、実際に表示される本文（base.text ?: content）を対象に参照を解決する。
        val src = base.text ?: row.content
        val (cleaned, inlineQuoted) = resolveInlineQuote(src, byPubkey)
        val quoted = inlineQuoted ?: run {
            // 本文に解決できる参照が無い → q タグから補完（relay ヒント= 3要素目。未取得なら取得を促す）。
            val qtag = parseTags(row.tags_json).firstOrNull { it.size >= 2 && it[0] == "q" }
            val quotedId = qtag?.getOrNull(1)
            val hints = qtag?.getOrNull(2)?.let { listOf(it) }.orEmpty()
            quotedId?.let { resolveNoteUi(it, byPubkey) ?: run { requestEvent(it, hints); null } }
        }
        // インライン参照を解決してテキストを削った場合のみ text を差し替える。未解決なら元の base.text を維持
        // （null のままにして event.content 表示に委ねる＝挙動を変えない）。
        val newText = if (inlineQuoted != null) cleaned else base.text
        // マーカー無しの旧式引用（e タグ＋本文 nevent 併記）では返信親と引用先が同じ id になる。
        // 引用カードで表示済みのものを返信文脈でも出すと二重表示になるので抑止する。
        val replyParent = resolveReplyParent(row, byPubkey)
            ?.takeIf { it.event.id != quoted?.event?.id }
        // [#380] 1111 で親を NoteUi に解決できなかった場合は、ルート参照（K/E/A/I）から
        // 汎用の文脈行（「kind X へのコメント」等）を出せるよう構造情報を渡す。
        val commentRoot = if (row.kind.toInt() == Nip22.KIND && replyParent == null) {
            val tags = parseTags(row.tags_json)
            app.nostrdeck.model.CommentRootRef(
                eventId = Nip22.parentEventIdOf(tags) ?: Nip22.rootEventIdOf(tags),
                address = Nip22.rootAddressOf(tags),
                external = Nip22.rootExternalOf(tags),
                kind = Nip22.rootKindOf(tags),
            )
        } else {
            null
        }
        return base.copy(text = newText, quoted = quoted, replyParent = replyParent, commentRoot = commentRoot)
    }

    /**
     * 本文中の最初の nostr:nevent1.../note1... を引用元 NoteUi に解決する。
     *  - 解決できれば (参照を除いた本文, 引用 NoteUi) を返す。
     *  - 未取得なら requestEvent で取得を促し、(本文はそのまま=リンクを残す, null) を返す。
     */
    private fun resolveInlineQuote(
        text: String?, byPubkey: Map<String, app.nostrdeck.db.Profile>,
    ): Pair<String?, NoteUi?> {
        if (text.isNullOrEmpty()) return text to null
        val ref = findEventRef(text) ?: return text to null
        val quoted = resolveNoteUi(ref.id, byPubkey)
        if (quoted == null) {
            requestEvent(ref.id, ref.relays)  // nevent のリレーヒントも使って取得を促す
            return text to null  // 未解決はリンクのまま残す
        }
        val cleaned = (text.substring(0, ref.start) + text.substring(ref.end)).trim()
        return cleaned to quoted
    }

    /** 本文中の nevent/note 参照1件（位置・id・埋め込みリレーヒント）。 */
    private class EventRef(val start: Int, val end: Int, val id: String, val relays: List<String>)

    /**
     * 本文を走査し最初の解決可能な nevent1.../note1... を返す（id と nevent TLV のリレーヒント付き）。
     * `nostr:` 接頭辞付き・素の表記の両方に対応（接頭辞があれば開始位置に含めて除去する）。
     *
     * [#369] 走査は共通トークナイザ [tokenizeNostrContent] に一本化。URL が先に1トークンとして
     * 確定するので、`https://…/post/note1…` のような URL パス中の bech32 は引用扱いにならない
     * （URL は表示側の OGP カードに委ねる。njump.me 等の例外ドメインも作らない）。
     * 以前は独自 Regex（直前が英数字の場合のみ除外）で、`/` 区切りの URL 内 note1 を拾っていた。
     */
    private fun findEventRef(text: String): EventRef? {
        for (tok in tokenizeNostrContent(text)) {
            if (tok !is ContentToken.NostrRef) continue
            if (!tok.bech.startsWith("note1") && !tok.bech.startsWith("nevent1")) continue
            Nip19.eventBechToIdAndRelays(tok.bech)?.let { (id, relays) ->
                return EventRef(tok.start, tok.end, id, relays)
            }
        }
        return null
    }

    /** [M8-repost] イベント id を DB から解決して表示用 NoteUi に（無ければ null）。 */
    private fun resolveNoteUi(eventId: String, byPubkey: Map<String, app.nostrdeck.db.Profile>): NoteUi? {
        val row = q.eventById(eventId).executeAsOneOrNull() ?: return null
        // [#1133] 復号済みの DM の行（kind:14。kind:4 の id は公開）は、引用カード・返信元に出さない（スレッドは #419）。
        if (PrivateKinds.isPrivate(row.kind.toInt())) return null
        return toNoteUi(row, byPubkey[row.pubkey])
    }

    /**
     * [M10] kind:1 が返信(#e)なら、その親ノートを解決して返す（返信の文脈表示用）。
     * キャッシュに無ければ id 指定で取得を促し、届き次第フィードが再解決される。
     * [#380] kind:1111（NIP-22）は 小文字 e=親 → ルート E → 親 a(ローカル解決のみ) の順で引く。
     * 親が記事(30023)なら1行プレビューにタイトルを出す（本文 Markdown 全文を流し込まない）。
     */
    private fun resolveReplyParent(row: Event, byPubkey: Map<String, app.nostrdeck.db.Profile>): NoteUi? {
        val kind = row.kind.toInt()
        val tags = parseTags(row.tags_json)
        val parentId = when (kind) {
            1 -> replyParentOf(tags)
            Nip22.KIND -> Nip22.parentEventIdOf(tags)
                ?: Nip22.rootEventIdOf(tags)
                ?: Nip22.parentAddressOf(tags)?.let { addressToIdLocal(it) }
            // [#793] パブリックチャットの発言は reply マーカーの e だけが返信先（root はチャンネル）。
            Nip28.KIND_MESSAGE -> Nip28.replyToOf(tags)
            else -> null
        } ?: return null
        // 返信先 e タグの relay ヒント（3要素目）があれば取得に使う。
        val hints = tags.firstOrNull { it.size >= 3 && it[0] == "e" && it[1] == parentId }?.get(2)
            ?.takeIf { it.isNotEmpty() }?.let { listOf(it) }.orEmpty()
        val parent = resolveNoteUi(parentId, byPubkey) ?: run { requestEvent(parentId, hints); return null }
        if (parent.event.kind != 30023) return parent
        // 記事: 1行プレビュー用にタイトル（無ければ summary → 本文の最初の非空行）を text へ。
        val parentRow = q.eventById(parentId).executeAsOneOrNull()
        val ptags = parentRow?.let { parseTags(it.tags_json) }.orEmpty()
        fun tagOf(name: String) = ptags.firstOrNull { it.size >= 2 && it[0] == name }?.get(1)?.takeIf { it.isNotBlank() }
        val title = tagOf("title") ?: tagOf("summary")
            ?: parent.event.content.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
        return parent.copy(text = title ?: parent.text)
    }

    /**
     * [#380] アドレス "kind:pubkey:d" をローカル DB だけで event id へ解決する（能動取得はしない。
     * フィードの変換ループから呼ばれるため。取得込みの解決は resolveAddress）。
     */
    private fun addressToIdLocal(address: String): String? {
        val parts = address.split(":")
        val kind = parts.getOrNull(0)?.toLongOrNull() ?: return null
        if (parts.size < 3) return null
        val author = parts[1]
        val d = parts.drop(2).joinToString(":")
        return q.eventsByKindAuthor(kind, author).executeAsList().firstOrNull { row ->
            runCatching { parseTags(row.tags_json).any { it.size >= 2 && it[0] == "d" && it[1] == d } }
                .getOrDefault(false)
        }?.id
    }

    /** [M8-repost] pubkey → 表示用 Profile（未解決なら短縮 pubkey を名前に）。 */
    private fun profileFor(pubkey: String, byPubkey: Map<String, app.nostrdeck.db.Profile>): Profile {
        val p = byPubkey[pubkey]
        return Profile(pubkey, p?.name?.takeIf { it.isNotBlank() } ?: pubkey.take(10), p?.handle ?: "", p?.picture_url).nick()
    }

    /** [M8-repost] NIP-18: kind:6 の content に埋め込まれた元イベント JSON を NostrEvent へ（無ければ null）。 */
    private fun parseEmbeddedEvent(content: String): NostrEvent? = runCatching {
        val o = json.parseToJsonElement(content).jsonObject
        NostrEvent(
            id = o["id"]!!.jsonPrimitive.content,
            pubkey = o["pubkey"]!!.jsonPrimitive.content,
            kind = o["kind"]!!.jsonPrimitive.int,
            createdAt = o["created_at"]!!.jsonPrimitive.long,
            content = o["content"]!!.jsonPrimitive.content,
            tags = (o["tags"] as? JsonArray)?.map { t -> t.jsonArray.map { it.jsonPrimitive.content } } ?: emptyList(),
            sig = o["sig"]?.jsonPrimitive?.contentOrNull ?: "",
        )
    }.getOrNull()

    // 画像抽出は UI と共通実装（app.nostrdeck.ui.extractMedia）を使う。

    private fun tagsToJson(tags: List<List<String>>): String = buildJsonArray {
        tags.forEach { tag -> add(buildJsonArray { tag.forEach { add(it) } }) }
    }.toString()

    // ---- [M8] 集約ヘルパ ----

    /** [M10] フィードに載せるメタ（自分が♡/リポスト済みか + 自分のリアクション絵文字）。 */
    private data class NoteMeta(
        val myReacted: Set<String>,
        val myReposted: Set<String>,
        val myReaction: Map<String, ReactionUi> = emptyMap(),
        /** [#423] 受理を確認できていない自分のイベント id（画面に「未送信」を出す）。 */
        val unsent: Set<String> = emptySet(),
    )

    /** tags_json（[[..],[..]]）を List<List<String>> に復元。壊れていれば空。 */
    private fun parseTags(tagsJson: String): List<List<String>> = runCatching {
        json.parseToJsonElement(tagsJson).jsonArray.map { arr ->
            arr.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }
        }
    }.getOrDefault(emptyList())

    /**
     * kind:7 の content を集約キー/表示/カスタム絵文字 URL へ正規化する。
     *  - "+"/空 → ❤️（like）、"-" → 👎
     *  - ":shortcode:" → NIP-30 カスタム絵文字。emoji タグから URL を解決（無ければ文字表示）
     *  - それ以外 → unicode 絵文字をそのままキーにする
     */
    private fun normalizeReaction(content: String, tags: List<List<String>>): ReactionUi {
        val c = content.trim()
        if (c == "+" || c.isEmpty()) return ReactionUi("❤️", "❤️", 0)
        if (c == "-") return ReactionUi("👎", "👎", 0)
        if (c.length >= 2 && c.startsWith(":") && c.endsWith(":")) {
            val shortcode = c.substring(1, c.length - 1)
            val url = tags.firstOrNull { it.size >= 3 && it[0] == "emoji" && it[1] == shortcode }?.get(2)
            return ReactionUi(c, c, 0, url)
        }
        return ReactionUi(c, c, 0)
    }

    // ---- [M11] media upload (NIP-96/98) ----

    /**
     * 画像アップロードと NIP-96 探索に使う HttpClient（リレーの WebSocket とは別系統）。
     * [#55] タイムアウトを設定: スリープ復帰後に TCP が黙って死んでいても無限ハングせず失敗させ、
     * ComposeSheet の sendError 経路（＝送信ボタン再有効化・再送）へ確実に乗せる。
     */
    private val uploadHttp = HttpClient {
        install(HttpTimeout) {
            requestTimeoutMillis = 60_000   // 1リクエスト全体（大きめ画像も許容）
            connectTimeoutMillis = 15_000   // 接続確立
            socketTimeoutMillis = 30_000    // 無通信（ソケット黙殺の検出）
        }
    }

    /**
     * 他人が書いた URL（リンクカード・NIP-05・LNURL）を端末から取りに行くための HttpClient。
     * リダイレクトを自動で追わない: 行き先を 1 つずつ確かめてから取りに行く（[getPublicText]）。
     */
    private val publicHttp = HttpClient {
        followRedirects = false
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 15_000
        }
    }

    /**
     * 他人が書いた URL から、本文の先頭 [cap] バイトを取る。取りに行くのは公開の https のホストだけ
     * （[app.nostrdeck.model.OutboundUrl.isPublicHttps]）。リダイレクトは [maxHops] 回まで、行き先を毎回確かめてから追う。
     * 確かめずに取りに行くと、投稿を表示しただけで、利用者の端末から手元のネットワークの機器へリクエストを出させられる。
     * 行き先が条件に合わない・取れないときは null。
     */
    private suspend fun getPublicText(
        url: String,
        cap: Int,
        maxHops: Int = 3,
        anyPort: Boolean = false,
        sameSiteOnly: Boolean = false,
        configure: io.ktor.client.request.HttpRequestBuilder.() -> Unit = {},
    ): String? {
        var target = url
        repeat(maxHops + 1) {
            if (!app.nostrdeck.model.OutboundUrl.isPublicHttps(target, anyPort)) return null
            // [sameSiteOnly]: 転送は、同じサイトの中（www の有無の違いまで）だけ追う
            if (sameSiteOnly && !app.nostrdeck.model.OutboundUrl.sameSite(url, target)) return null
            var next: String? = null
            val text: String? = publicHttp.prepareGet(target, configure).execute { resp ->
                val code = resp.status.value
                if (code in 300..399) {
                    next = resp.headers[HttpHeaders.Location]?.let { app.nostrdeck.model.OutboundUrl.resolveRedirect(target, it) }
                    return@execute null
                }
                if (code !in 200..299) return@execute null
                val ch = resp.bodyAsChannel()
                val buf = ByteArray(cap)
                var read = 0
                while (read < cap) {
                    val n = ch.readAvailable(buf, read, cap - read)
                    if (n == -1) break
                    read += n
                }
                runCatching { ch.cancel(null) }   // 残りは読まない（execute を抜けると接続ごと破棄される）
                // 途中で切れた多バイト文字は decodeToString が置換文字にするだけで走査には影響しない。
                buf.decodeToString(0, read)
            }
            if (text != null) return text
            target = next ?: return null
        }
        return null
    }

    /** [#879] 文字から作る絵文字のフォント（作成フォームのプレビューを端末で描く。初回だけ取ってくる）。 */
    val emojiFonts = EmojiFonts(uploadHttp, scope)

    // ---- [#948] フォロー中フィードの読み上げ（ZEN-TTS）----
    /** 声のモデル（設定画面からダウンロードする）。 */
    val ttsModels: TtsModels by lazy { TtsModels(uploadHttp, scope) }

    /** 読み上げに使う声（端末ローカル設定）。 */
    private val ttsVoiceState = MutableStateFlow(app.nostrdeck.model.TtsVoice.DEFAULT)
    fun ttsVoiceFlow(): StateFlow<app.nostrdeck.model.TtsVoice> = ttsVoiceState
    fun setTtsVoice(voice: app.nostrdeck.model.TtsVoice) {
        ttsVoiceState.value = voice
        putSettingAsync(TTS_VOICE_KEY, voice.id)
    }
    private fun loadTtsVoice() {
        ttsVoiceState.value = app.nostrdeck.model.TtsVoice.fromId(q.getSetting(TTS_VOICE_KEY).executeAsOneOrNull())
        // [#1008] 話し方（トーン・速さ・高さ）
        ttsStyleState.value = app.nostrdeck.model.TtsStyle(
            tone = app.nostrdeck.model.TtsTone.fromId(q.getSetting(TTS_TONE_KEY).executeAsOneOrNull()),
            speedTenths = q.getSetting(TTS_SPEED_KEY).executeAsOneOrNull()?.toIntOrNull() ?: app.nostrdeck.model.TtsStyle.DEFAULT.speedTenths,
            pitch = q.getSetting(TTS_PITCH_KEY).executeAsOneOrNull()?.toIntOrNull() ?: app.nostrdeck.model.TtsStyle.DEFAULT.pitch,
        ).clamped()
    }

    /** [#1008] 読み上げの話し方（トーン・速さ・高さ。端末ローカル設定）。 */
    private val ttsStyleState = MutableStateFlow(app.nostrdeck.model.TtsStyle.DEFAULT)
    fun ttsStyleFlow(): StateFlow<app.nostrdeck.model.TtsStyle> = ttsStyleState
    fun setTtsStyle(style: app.nostrdeck.model.TtsStyle) {
        val s = style.clamped()
        ttsStyleState.value = s
        putSettingAsync(TTS_TONE_KEY, s.tone.id)
        putSettingAsync(TTS_SPEED_KEY, s.speedTenths.toString())
        putSettingAsync(TTS_PITCH_KEY, s.pitch.toString())
    }

    private var readerInstance: TimelineReader? = null
    /** フォロー中フィードの読み上げ（ON / OFF は投稿ボタンの上から。読む投稿はカラムの描画から [TimelineReader.onFeedRendered] で受け取る）。 */
    val timelineReader: TimelineReader
        get() = readerInstance ?: TimelineReader(
            scope = scope,
            ready = { ttsModels.isReady(it) },
            voice = { ttsVoiceState.value },
            style = { ttsStyleState.value },   // [#1008]
            // 読む投稿はフォロー中のカラムが描く一覧から受け取る（DeckScreen → TimelineReader.onFeedRendered）。
            // フィードを別に組み立てて見張らない（画面に出たものと読むものを一致させる・重い変換を二重に走らせない）
            mutes = muteFilterFlow(),   // [#951] 保存待ちのブロックも含めて読まない（画面で隠す判定と同じ）
            personName = { pubkey ->
                // [#1040] ニックネームがあればそれで読む。
                nicknamesRep.state.value[pubkey]
                    ?: withContext(Dispatchers.Default) { q.profileByPubkey(pubkey).executeAsOneOrNull()?.name?.takeIf { it.isNotBlank() } }
            },
            me = { myPubkey },
        ).also { readerInstance = it }

    /** [M11] DB のメディアサーバ一覧（Settings 用）。enabled/順序つき。 */
    fun mediaServersFlow(): Flow<List<app.nostrdeck.db.Media_server>> =
        q.allMediaServers().asFlow().mapToList(Dispatchers.Default)

    /** [M11] メディアサーバを手動追加（末尾に。enabled 既定 true）。[#872] 方式（NIP-96 / Blossom）も持つ。 */
    fun addMediaServer(url: String, protocol: UploadProtocol = UploadProtocol.NIP96) {
        val u = url.trim().trimEnd('/')
        if (u.isBlank()) return
        val next = q.allMediaServers().executeAsList().size.toLong()
        q.insertMediaServerIfAbsent(u, 1, next, protocol.id)
    }

    /** [M11] メディアサーバを設定から除去。 */
    fun removeMediaServer(url: String) = q.deleteMediaServer(url)

    /** [M11] メディアサーバの有効/無効を切替え。 */
    fun setMediaServerEnabled(url: String, enabled: Boolean) =
        q.setMediaServerEnabled(if (enabled) 1 else 0, url)

    // ---- [M14] リンク埋め込み（OGP / YouTube / Spotify）の設定 + OGP 取得 ----

    private val embedPrefsFlow = MutableStateFlow(EmbedPrefs())
    /** リンク埋め込み設定（設定 > 表示）。 */
    fun embedPrefsFlow(): StateFlow<EmbedPrefs> = embedPrefsFlow

    /** KV から埋め込み設定を復元（未設定は既定=有効）。start() から呼ぶ。 */
    private fun loadEmbedPrefs() {
        fun b(key: String, def: Boolean) = q.getSetting(EMBED_PREFIX + key).executeAsOneOrNull()?.let { it == "1" } ?: def
        embedPrefsFlow.value = EmbedPrefs(
            youtube = b("youtube", true), spotify = b("spotify", true),
            ogp = b("ogp", true), ogpImages = b("ogp_images", true),
            video = b("video", true),
            hideCardedUrls = b("hide_carded_urls", true),   // [#326] 既定は畳む
        )
    }

    fun setEmbedPrefs(prefs: EmbedPrefs) {
        embedPrefsFlow.value = prefs
        putSettingAsync(EMBED_PREFIX + "youtube", if (prefs.youtube) "1" else "0")
        putSettingAsync(EMBED_PREFIX + "spotify", if (prefs.spotify) "1" else "0")
        putSettingAsync(EMBED_PREFIX + "ogp", if (prefs.ogp) "1" else "0")
        putSettingAsync(EMBED_PREFIX + "ogp_images", if (prefs.ogpImages) "1" else "0")
        putSettingAsync(EMBED_PREFIX + "video", if (prefs.video) "1" else "0")
        putSettingAsync(EMBED_PREFIX + "hide_carded_urls", if (prefs.hideCardedUrls) "1" else "0")
    }

    // ---- [#appearance] 文字サイズ（小/中/大。小=従来）----

    private val textScaleState = MutableStateFlow(TextScale.SMALL)
    /** 文字サイズ設定（設定 > 表示）。fontScale への乗算係数として App ルートで適用する。 */
    fun textScaleFlow(): StateFlow<TextScale> = textScaleState

    fun setTextScale(scale: TextScale) {
        textScaleState.value = scale
        putSettingAsync(TEXT_SCALE_KEY, scale.id)
    }

    /** KV から文字サイズを復元（未設定は小=従来サイズ）。start() から呼ぶ。 */
    private fun loadTextScale() {
        textScaleState.value = TextScale.fromId(q.getSetting(TEXT_SCALE_KEY).executeAsOneOrNull())
    }

    // ---- [#993] Zap の請求書を開くウォレット（iOS の設定 → ウォレット。端末の中だけ）----

    private val zapWalletState = MutableStateFlow<app.nostrdeck.wallet.ZapWallet?>(null)
    /**
     * Zap の請求書を開くウォレット。NWC を使わないとき ZapSheet が読む（iOS 以外は常に端末の既定）。
     * [#1011] null は「毎回選ぶ」（Zap の画面で、入っているウォレットから選ぶ）。
     */
    fun zapWalletFlow(): StateFlow<app.nostrdeck.wallet.ZapWallet?> = zapWalletState

    /** null で「毎回選ぶ」。 */
    fun setZapWallet(wallet: app.nostrdeck.wallet.ZapWallet?) {
        zapWalletState.value = wallet
        putSettingAsync(ZAP_WALLET_KEY, wallet?.id ?: app.nostrdeck.wallet.ZapWallet.ASK_ID)
    }

    /** KV から復元（未設定は「毎回選ぶ」）。start() から呼ぶ。 */
    private fun loadZapWallet() {
        zapWalletState.value = app.nostrdeck.wallet.ZapWallet.fromSetting(q.getSetting(ZAP_WALLET_KEY).executeAsOneOrNull())
    }

    // ---- [#247] 画像アップロード圧縮（低/中の長辺px + 再エンコード品質）----

    private val imageCompressionState = MutableStateFlow(ImageCompressionPrefs.DEFAULT)
    /** 画像圧縮設定（設定 > メディアサーバー）。投稿の圧縮パラメータとして ComposeSheet が参照。 */
    fun imageCompressionFlow(): StateFlow<ImageCompressionPrefs> = imageCompressionState

    fun setImageCompression(prefs: ImageCompressionPrefs) {
        // 範囲外はここでクランプして保存（UI 側の入力検証に依存しない）。
        val clamped = ImageCompressionPrefs(
            lowMaxDim = prefs.lowMaxDim.coerceIn(ImageCompressionPrefs.MIN_DIM, ImageCompressionPrefs.MAX_DIM),
            midMaxDim = prefs.midMaxDim.coerceIn(ImageCompressionPrefs.MIN_DIM, ImageCompressionPrefs.MAX_DIM),
            quality = prefs.quality.coerceIn(ImageCompressionPrefs.MIN_QUALITY, ImageCompressionPrefs.MAX_QUALITY),
        )
        imageCompressionState.value = clamped
        putSettingAsync(IMG_LOW_DIM_KEY, clamped.lowMaxDim.toString())
        putSettingAsync(IMG_MID_DIM_KEY, clamped.midMaxDim.toString())
        putSettingAsync(IMG_QUALITY_KEY, clamped.quality.toString())
    }

    /** KV から画像圧縮設定を復元（未設定/不正値は既定）。start() から呼ぶ。 */
    private fun loadImageCompression() {
        imageCompressionState.value = ImageCompressionPrefs.from(
            q.getSetting(IMG_LOW_DIM_KEY).executeAsOneOrNull(),
            q.getSetting(IMG_MID_DIM_KEY).executeAsOneOrNull(),
            q.getSetting(IMG_QUALITY_KEY).executeAsOneOrNull(),
        )
    }

    // ---- [#248] 動画アップロード圧縮（低/中の縦解像度p）----

    private val videoCompressionState = MutableStateFlow(VideoCompressionPrefs.DEFAULT)
    /** 動画圧縮設定（設定 > メディアサーバー）。投稿のトランスコード先解像度として ComposeSheet が参照。 */
    fun videoCompressionFlow(): StateFlow<VideoCompressionPrefs> = videoCompressionState

    fun setVideoCompression(prefs: VideoCompressionPrefs) {
        val clamped = VideoCompressionPrefs(
            lowHeight = prefs.lowHeight.coerceIn(VideoCompressionPrefs.MIN_HEIGHT, VideoCompressionPrefs.MAX_HEIGHT),
            midHeight = prefs.midHeight.coerceIn(VideoCompressionPrefs.MIN_HEIGHT, VideoCompressionPrefs.MAX_HEIGHT),
        )
        videoCompressionState.value = clamped
        putSettingAsync(VIDEO_LOW_H_KEY, clamped.lowHeight.toString())
        putSettingAsync(VIDEO_MID_H_KEY, clamped.midHeight.toString())
    }

    /** KV から動画圧縮設定を復元（未設定/不正値は既定）。start() から呼ぶ。 */
    private fun loadVideoCompression() {
        videoCompressionState.value = VideoCompressionPrefs.from(
            q.getSetting(VIDEO_LOW_H_KEY).executeAsOneOrNull(),
            q.getSetting(VIDEO_MID_H_KEY).executeAsOneOrNull(),
        )
    }

    // ---- [#256][#257] ノート種別の視覚表示（なし/縦ライン/背景色）----

    private val noteAccentState = MutableStateFlow(NoteAccentStyle.NONE)
    /** 種別の視覚表示スタイル（設定 > 表示）。NoteItem が参照する。既定 NONE=従来の見た目。 */
    fun noteAccentStyleFlow(): StateFlow<NoteAccentStyle> = noteAccentState

    fun setNoteAccentStyle(style: NoteAccentStyle) {
        noteAccentState.value = style
        putSettingAsync(NOTE_ACCENT_STYLE_KEY, style.id)
    }

    /** KV から復元（未設定は NONE）。start() から呼ぶ。 */
    private fun loadNoteAccentStyle() {
        noteAccentState.value = NoteAccentStyle.fromId(q.getSetting(NOTE_ACCENT_STYLE_KEY).executeAsOneOrNull())
    }

    // ---- [#258] カスタムテーマ（背景/文字/アクセントの3色）----

    private val customThemeState = MutableStateFlow(CustomThemePrefs.DEFAULT)
    /** カスタムテーマの3色（設定 > 表示）。ThemeMode.CUSTOM のときに適用される。 */
    fun customThemeFlow(): StateFlow<CustomThemePrefs> = customThemeState

    fun setCustomTheme(prefs: CustomThemePrefs) {
        customThemeState.value = prefs
        putSettingAsync(THEME_CUSTOM_BG, CustomThemePrefs.toHex(prefs.bg))
        putSettingAsync(THEME_CUSTOM_TEXT, CustomThemePrefs.toHex(prefs.text))
        putSettingAsync(THEME_CUSTOM_ACCENT, CustomThemePrefs.toHex(prefs.accent))
    }

    /** KV から復元（未設定/不正値は既定）。start() から呼ぶ。 */
    private fun loadCustomTheme() {
        customThemeState.value = CustomThemePrefs.from(
            q.getSetting(THEME_CUSTOM_BG).executeAsOneOrNull(),
            q.getSetting(THEME_CUSTOM_TEXT).executeAsOneOrNull(),
            q.getSetting(THEME_CUSTOM_ACCENT).executeAsOneOrNull(),
        )
    }

    // ---- [#264] テーマの配布（NIP-78 kind:30078 + t タグで一覧取得）----

    /**
     * 配布テーマの一覧。イベント表の kind:30078（t=nostrism-theme）を ThemeEntry へ復元する。
     * 同一 (pubkey, d) は最新1件だけ採用（addressable の重複除去）。
     */
    fun themeEntriesFlow(): Flow<List<ThemeEntry>> =
        q.themeEvents(ThemeEntry.DISCOVERY_TAG).asFlow().mapToList(Dispatchers.Default)
            .map { rows ->
                val seen = mutableSetOf<Pair<String, String>>()
                rows.mapNotNull { row ->
                    val tags = parseTags(row.tags_json)
                    val d = tags.firstOrNull { it.size >= 2 && it[0] == "d" }?.get(1) ?: return@mapNotNull null
                    // created_at 降順で来るので、最初に見た (pubkey,d) が最新。
                    if (!seen.add(row.pubkey to d)) return@mapNotNull null
                    parseThemeContent(row.content)?.copy(author = row.pubkey, dTag = d)
                }
            }
            .flowOn(Dispatchers.Default)

    /** 30078 の content(JSON) を ThemeEntry へ。想定外の形は null（壊れた配布物で落ちない）。 */
    private fun parseThemeContent(content: String): ThemeEntry? = runCatching {
        val o = json.parseToJsonElement(content).jsonObject
        // 他アプリの 30078 を誤って読まないよう app を確認する。
        val app = o["app"]?.jsonPrimitive?.contentOrNull
        if (app != null && app != ThemeEntry.APP) return null
        val name = o["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val colors = o["colors"]?.jsonObject ?: return null
        fun col(key: String): Int? =
            CustomThemePrefs.parseHex(colors[key]?.jsonPrimitive?.contentOrNull)
        val bg = col("bg") ?: return null
        val text = col("text") ?: return null
        val accent = col("accent") ?: return null
        ThemeEntry(
            name = name,
            colors = CustomThemePrefs(bg, text, accent),
            minAppVersion = o["minAppVersion"]?.jsonPrimitive?.contentOrNull ?: "0.3.0",
            schema = o["schema"]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: ThemeEntry.SCHEMA,
        )
    }.getOrNull()

    /**
     * [#319] 自分が公開したテーマに削除リクエストを出す。
     *
     * addressable なので id と座標の両方を [requestDelete] が付ける。手元の一覧からは
     * 即座に消えるが、既に適用した人の配色はその人の端末に残る（配色は取り込み済みのため）。
     */
    suspend fun requestDeleteTheme(entry: ThemeEntry): Boolean {
        val author = entry.author ?: return false
        val d = entry.dTag ?: return false
        val row = q.themeEvents(ThemeEntry.DISCOVERY_TAG).executeAsList().firstOrNull { r ->
            r.pubkey == author && parseTags(r.tags_json).any { it.size >= 2 && it[0] == "d" && it[1] == d }
        } ?: return false
        return requestDelete(
            NostrEvent(row.id, row.pubkey, row.kind.toInt(), row.created_at, row.content, parseTags(row.tags_json), row.sig),
        )
    }

    /** 他ユーザーの配布テーマを取得する（t タグで検索。#d は完全一致しか引けないため）。 */
    fun requestThemes() {
        val subId = "themes"
        subscribeAll(subId, Filter(kinds = listOf(30078), hashtags = listOf(ThemeEntry.DISCOVERY_TAG), limit = 200))
        scope.launch { delay(10_000); unsubscribeAll(subId) }
    }

    /**
     * 自分のテーマを配布イベントとして発行する（同名は d が同じなので上書き＝更新）。
     * content は他クライアントからも読める素直な JSON。
     */
    suspend fun publishTheme(entry: ThemeEntry): Boolean = runCatching {
        val content = buildJsonObject {
            put("app", ThemeEntry.APP)
            put("schema", entry.schema)
            put("name", entry.name)
            put("minAppVersion", entry.minAppVersion)
            putJsonObject("colors") {
                put("bg", CustomThemePrefs.toHex(entry.colors.bg))
                put("text", CustomThemePrefs.toHex(entry.colors.text))
                put("accent", CustomThemePrefs.toHex(entry.colors.accent))
            }
        }.toString()
        publishSigned(
            UnsignedEvent(
                kind = 30078,
                content = content,
                tags = listOf(
                    listOf("d", ThemeEntry.D_PREFIX + entry.slug()),
                    listOf("t", ThemeEntry.DISCOVERY_TAG),   // 一覧取得用
                    listOf("title", entry.name),
                ),
            ),
        )
        true
    }.getOrElse {
        println("Nostrism publishTheme failed: $it")
        false
    }

    // ---- [#appearance] 表示サイズ（標準/大きめ/最大。標準=従来）----

    private val uiScaleState = MutableStateFlow(UiScale.SMALL)
    /** 表示サイズ設定（設定 > 表示）。density への乗算係数として App ルートで適用する。 */
    fun uiScaleFlow(): StateFlow<UiScale> = uiScaleState

    fun setUiScale(scale: UiScale) {
        uiScaleState.value = scale
        putSettingAsync(UI_SCALE_KEY, scale.id)
    }

    /** KV から表示サイズを復元（未設定は標準=従来サイズ）。start() から呼ぶ。 */
    // ---- [#327] 文字を太くする（既定OFF） ----
    private val boldTextState = MutableStateFlow(false)
    fun boldTextFlow(): StateFlow<Boolean> = boldTextState
    fun setBoldText(enabled: Boolean) {
        boldTextState.value = enabled
        putSettingAsync(BOLD_TEXT_KEY, if (enabled) "1" else "0")
    }
    private fun loadBoldText() {
        boldTextState.value = q.getSetting(BOLD_TEXT_KEY).executeAsOneOrNull() == "1"
    }

    // ---- [#951] 利用規約の同意 ----
    // App Store ガイドライン 1.2: 登録・ログインの前に利用規約に同意してもらう。同意した版を端末に覚え、
    // 規約の版（[TERMS_VERSION]）が変わったら取り直す。
    private val termsAcceptedState = MutableStateFlow(false)
    fun termsAcceptedFlow(): StateFlow<Boolean> = termsAcceptedState
    fun acceptTerms() {
        termsAcceptedState.value = true
        putSettingAsync(TERMS_ACCEPTED_KEY, TERMS_VERSION)
    }
    private fun loadTermsAccepted() {
        // [store] スクリーンショット用の描画には同意の画面を出さない。
        termsAcceptedState.value = offline || q.getSetting(TERMS_ACCEPTED_KEY).executeAsOneOrNull() == TERMS_VERSION
    }

    // ---- [#710] うにゅうと握手（関西弁 UI。既定OFF）----
    // 日本語表示のときだけ UI の文言を関西弁にする演出（i18n.Dialect）。Web の nostrism.kansaiMode と同じく
    // 端末ローカル設定で、#374 の SettingsSync ホワイトリストには入れない。値も Web と同じ on/off。
    private val kansaiModeState = MutableStateFlow(false)
    fun kansaiModeFlow(): StateFlow<Boolean> = kansaiModeState
    fun setKansaiMode(enabled: Boolean) {
        kansaiModeState.value = enabled
        putSettingAsync(KANSAI_MODE_KEY, if (enabled) "on" else "off")
    }
    private fun loadKansaiMode() {
        kansaiModeState.value = q.getSetting(KANSAI_MODE_KEY).executeAsOneOrNull() == "on"
    }

    // ---- [#675] 廃人モード（密度。既定OFF）----
    // カラムの間隔・余白・行の高さを詰めて情報量を増やす。Web（#674）の density と同じく
    // 端末ローカル設定で、#374 の SettingsSync ホワイトリストには入れない。値も Web と同じ normal/dense。
    private val denseModeState = MutableStateFlow(false)
    fun denseModeFlow(): StateFlow<Boolean> = denseModeState
    fun setDenseMode(enabled: Boolean) {
        denseModeState.value = enabled
        putSettingAsync(DENSITY_KEY, if (enabled) "dense" else "normal")
    }
    private fun loadDenseMode() {
        denseModeState.value = q.getSetting(DENSITY_KEY).executeAsOneOrNull() == "dense"
    }

    // ---- [#378] にゃにゃにゃウイルス（オフ/自分のみ/全員。既定オフ）----
    // お遊びの猫化モード。**この端末の表示だけ**の演出で、発行イベントには一切影響しない。
    // 端末ローカル設定（#374 の SettingsSync ホワイトリストには入れない）。
    private val nyanModeState = MutableStateFlow(NyanMode.OFF)
    fun nyanModeFlow(): StateFlow<NyanMode> = nyanModeState
    fun setNyanMode(mode: NyanMode) {
        nyanModeState.value = mode
        putSettingAsync(NYAN_MODE_KEY, mode.id)
    }
    private fun loadNyanMode() {
        nyanModeState.value = NyanMode.fromId(q.getSetting(NYAN_MODE_KEY).executeAsOneOrNull())
    }

    // ---- [#1024] Yo の通知の見た目（紫 / 白黒。既定は紫）----
    // 端末ローカル設定（時刻の表示と同じく、SettingsSync ホワイトリストには入れない）。
    private val yoStyleState = MutableStateFlow(app.nostrdeck.model.YoStyle.COLOR)
    fun yoStyleFlow(): StateFlow<app.nostrdeck.model.YoStyle> = yoStyleState
    fun setYoStyle(style: app.nostrdeck.model.YoStyle) {
        yoStyleState.value = style
        putSettingAsync(YO_STYLE_KEY, style.id)
    }
    private fun loadYoStyle() {
        yoStyleState.value = app.nostrdeck.model.YoStyle.fromId(q.getSetting(YO_STYLE_KEY).executeAsOneOrNull())
    }

    // ---- [#1061] フォロー中のタイムラインに出さないパブリックチャット ----
    // 端末ローカル設定（同期しない・ミュートリスト kind:10000 には入れない）。ルームを開く・通知・ほかのカラムには関係しない。
    private val hiddenChatsState = MutableStateFlow<List<HiddenChat>>(emptyList())
    fun hiddenChatsFlow(): StateFlow<List<HiddenChat>> = hiddenChatsState
    /** [followingFeed] が発言を除くのに使う id の集合（一覧の名前だけが変わったときは流さない）。 */
    private val hiddenChatIds: Flow<Set<String>> = hiddenChatsState.map { list -> list.map { it.id }.toSet() }.distinctUntilChanged()

    /**
     * チャンネル [channelId] の発言をフォロー中のタイムラインに出さない（[hidden] = true）／出す（false）。
     * [name] は設定の一覧に出す名前（分からなければ null。手元のチャンネル一覧にあればそれを使う）。
     */
    fun setChatHiddenFromFollowing(channelId: String, name: String?, hidden: Boolean) {
        val current = hiddenChatsState.value
        val next = if (hidden) HiddenChats.hide(current, channelId, name) else HiddenChats.show(current, channelId)
        if (next == current) return
        hiddenChatsState.value = next
        putSettingAsync(HIDDEN_CHATS_KEY, HiddenChats.encode(next))
    }
    private fun loadHiddenChats() {
        hiddenChatsState.value = HiddenChats.decode(q.getSetting(HIDDEN_CHATS_KEY).executeAsOneOrNull())
    }

    // ---- [#1044] 「ステータスを更新」をどこから開くか（投稿ボタンの上 / 自分のアイコンのメニュー。既定はボタン）----
    // 端末ローカル設定（Yo の見た目と同じく、SettingsSync ホワイトリストには入れない）。
    private val statusButtonPlaceState = MutableStateFlow(app.nostrdeck.model.StatusButtonPlace.BUTTON)
    fun statusButtonPlaceFlow(): StateFlow<app.nostrdeck.model.StatusButtonPlace> = statusButtonPlaceState
    fun setStatusButtonPlace(place: app.nostrdeck.model.StatusButtonPlace) {
        statusButtonPlaceState.value = place
        putSettingAsync(STATUS_BUTTON_PLACE_KEY, place.id)
    }
    private fun loadStatusButtonPlace() {
        statusButtonPlaceState.value =
            app.nostrdeck.model.StatusButtonPlace.fromId(q.getSetting(STATUS_BUTTON_PLACE_KEY).executeAsOneOrNull())
    }

    // ---- [#1057] シングルカラムのナビゲーションの置き場所（幅に合わせる / 下のバー。既定は幅に合わせる）----
    // 端末ローカル設定（画面の大きさで決めるものなので、SettingsSync ホワイトリストには入れない）。
    private val singleColumnNavState = MutableStateFlow(app.nostrdeck.model.SingleColumnNav.AUTO)
    fun singleColumnNavFlow(): StateFlow<app.nostrdeck.model.SingleColumnNav> = singleColumnNavState
    fun setSingleColumnNav(nav: app.nostrdeck.model.SingleColumnNav) {
        singleColumnNavState.value = nav
        putSettingAsync(SINGLE_COLUMN_NAV_KEY, nav.id)
    }
    private fun loadSingleColumnNav() {
        singleColumnNavState.value =
            app.nostrdeck.model.SingleColumnNav.fromId(q.getSetting(SINGLE_COLUMN_NAV_KEY).executeAsOneOrNull())
    }

    // ---- [#1024] Yo に付ける絵文字の画像（標準は nostr-yo の絵。自分のカスタム絵文字に替えられる）----
    // 端末ローカル設定。値は画像の URL（ショートコードは Yo の決まりで `yo` のまま）。使えない URL は標準に戻す。
    private val yoEmojiUrlState = MutableStateFlow(Yo.IMAGE_URL)
    fun yoEmojiUrlFlow(): StateFlow<String> = yoEmojiUrlState
    fun setYoEmojiUrl(url: String) {
        val next = Yo.sendImageUrl(url)
        yoEmojiUrlState.value = next
        putSettingAsync(YO_EMOJI_URL_KEY, next)
    }
    private fun loadYoEmojiUrl() {
        yoEmojiUrlState.value = Yo.sendImageUrl(q.getSetting(YO_EMOJI_URL_KEY).executeAsOneOrNull())
    }

    // ---- [#930] 時刻の表示（経過時間 / 日時 / 日時を秒まで。既定は経過時間）----
    // 端末ローカル設定（#374 の SettingsSync ホワイトリストには入れない）。
    private val timeDisplayState = MutableStateFlow(app.nostrdeck.model.TimeDisplay.RELATIVE)
    fun timeDisplayFlow(): StateFlow<app.nostrdeck.model.TimeDisplay> = timeDisplayState
    fun setTimeDisplay(mode: app.nostrdeck.model.TimeDisplay) {
        timeDisplayState.value = mode
        putSettingAsync(TIME_DISPLAY_KEY, mode.id)
    }
    private fun loadTimeDisplay() {
        timeDisplayState.value = app.nostrdeck.model.TimeDisplay.fromId(q.getSetting(TIME_DISPLAY_KEY).executeAsOneOrNull())
    }

    // ---- [#886] nostrconnect:// の中継リレー（既定 relay.nsec.app）----
    // Web（#899）の nostrism.nip46.relay と同じく端末ローカル設定で、#374 の SettingsSync ホワイトリストには入れない。
    // 値は wss:// の URL（末尾の / なし）。読めなければ既定。保存済みの接続（Nip46Store）はこの値で張り直さない。
    private val nostrConnectRelayState = MutableStateFlow(Nip46Manager.DEFAULT_RELAY)
    fun nostrConnectRelayFlow(): StateFlow<String> = nostrConnectRelayState
    /** 中継リレーを変える。wss:// の URL でなければ保存せず false。 */
    fun setNostrConnectRelay(input: String): Boolean {
        val relay = app.nostrdeck.signer.parseNostrConnectRelay(input) ?: return false
        nostrConnectRelayState.value = relay
        putSettingAsync(NOSTRCONNECT_RELAY_KEY, relay)
        return true
    }
    private fun loadNostrConnectRelay() {
        nostrConnectRelayState.value = q.getSetting(NOSTRCONNECT_RELAY_KEY).executeAsOneOrNull()
            ?.let { app.nostrdeck.signer.parseNostrConnectRelay(it) } ?: Nip46Manager.DEFAULT_RELAY
    }

    // ---- [#351] 開発者モード（既定OFF）----
    // ON にすると投稿/チャットの ⋯ メニューに「イベントJSONを表示」が出る。
    private val developerModeState = MutableStateFlow(false)
    fun developerModeFlow(): StateFlow<Boolean> = developerModeState
    fun setDeveloperMode(enabled: Boolean) {
        developerModeState.value = enabled
        putSettingAsync(DEVELOPER_MODE_KEY, if (enabled) "1" else "0")
    }
    private fun loadDeveloperMode() {
        developerModeState.value = q.getSetting(DEVELOPER_MODE_KEY).executeAsOneOrNull() == "1"
    }

    private fun loadUiScale() {
        uiScaleState.value = UiScale.fromId(q.getSetting(UI_SCALE_KEY).executeAsOneOrNull())
    }

    // ---- [#152] テーマ（OSに合わせる/ライト/ダーク。既定=ダーク）----

    private val themeModeState = MutableStateFlow(ThemeMode.DARK)
    /** テーマ設定（設定 > 表示）。App ルートで DeckTheme に渡す。 */
    fun themeModeFlow(): StateFlow<ThemeMode> = themeModeState

    fun setThemeMode(mode: ThemeMode) {
        themeModeState.value = mode
        putSettingAsync(THEME_MODE_KEY, mode.id)
    }

    /** KV からテーマを復元（未設定はダーク=従来）。start() から呼ぶ。 */
    private fun loadThemeMode() {
        themeModeState.value = ThemeMode.fromId(q.getSetting(THEME_MODE_KEY).executeAsOneOrNull())
    }

    private val ogpCache = mutableMapOf<String, OgpData?>()
    private val ogpMutex = Mutex()

    // [#136] YouTube 動画情報（タイトル/チャンネル名）。oEmbed は API キー不要・軽量 JSON。
    private val ytInfoCache = mutableMapOf<String, Pair<String, String>?>()

    /**
     * YouTube 動画のタイトルとチャンネル名を oEmbed から取得する（videoId 単位でキャッシュ・失敗も記憶）。
     * 埋め込みカードに YouTube 標準風のタイトル帯を出すために使う。
     */
    suspend fun fetchYouTubeInfo(videoId: String): Pair<String, String>? {
        ogpMutex.withLock { if (ytInfoCache.containsKey(videoId)) return ytInfoCache[videoId] }
        val info = runCatching {
            withContext(Dispatchers.Default) {
                val body = uploadHttp.get(
                    "https://www.youtube.com/oembed?url=https%3A%2F%2Fwww.youtube.com%2Fwatch%3Fv%3D$videoId&format=json",
                ).bodyAsText()
                val o = json.parseToJsonElement(body).jsonObject
                val title = o["title"]?.jsonPrimitive?.contentOrNull
                title?.let { it to (o["author_name"]?.jsonPrimitive?.contentOrNull ?: "") }
            }
        }.getOrNull()
        ogpMutex.withLock {
            ytInfoCache[videoId] = info
            if (ytInfoCache.size > 256) ytInfoCache.remove(ytInfoCache.keys.first())
        }
        return info
    }

    /**
     * [#834] 絵文字作成フォームの前回の設定（文字色・縁取り・フォント。JSON は [EmojiMaker.encodeLast] の形）。
     * 端末ごと（アカウントに紐付けない）で、同期しない（[SETTINGS_SYNC_WHITELIST] に入れない）。
     * KV への書き込みは後追い（[putSettingAsync]）なので、保存した値は手元にも持ち、直後に開き直しても読めるようにする。
     */
    private var emojiMakerLast: String? = null

    fun loadEmojiMakerLast(): String? =
        emojiMakerLast ?: q.getSetting(EMOJI_MAKER_LAST).executeAsOneOrNull().also { emojiMakerLast = it }

    fun saveEmojiMakerLast(value: String) {
        emojiMakerLast = value
        putSettingAsync(EMOJI_MAKER_LAST, value)
    }

    /** [#733] X 公式の oEmbed から取れたもの。[date] は投稿の日時、[ogp] は OGP が取れなかったときの代わり（本文・名前・ハンドル）。 */
    data class XOembed(val date: String?, val ogp: OgpData?)

    /**
     * [#733] X の投稿の oEmbed（publish.x.com、認証不要）。OGP に無い日時（ja「2026年10月4日」/ en「October 4, 2026」。
     * [XPosts.dateFromOembedHtml]）と、OGP が取れなかったときにカードを作るための本文・名前・ハンドル
     * （[XPosts.ogpFromOembed]。X はブラウザの UA に OGP を返さなくなったので、取れないときの代わりにする）を返す。
     * 削除済み・非公開は 404 で null。OGP と同じ DB キャッシュ（キー `x-oembed2:<lang>:<url>`。title に日時、
     * description に本文、site_name に名前、image に author_url）に同じ TTL で持ち、カードを出すたびに取りに行かない。
     * （日時だけを持っていた前のキー `x-oembed:` の行は読まない。）
     */
    suspend fun fetchXOembed(url: String, lang: String): XOembed? {
        val key = "x-oembed2:$lang:$url"
        fun unpack(row: OgpData?): XOembed? =
            row?.let { XOembed(it.title, XPosts.ogpFromOembed(url, it.siteName, it.image, it.description)) }
        ogpMutex.withLock { if (ogpCache.containsKey(key)) return unpack(ogpCache[key]) }
        val cached = withContext(Dispatchers.Default) { q.getOgpCache(key).executeAsOneOrNull() }
        if (cached != null) {
            val ttl = if (cached.ok != 0L) OGP_TTL_OK_SEC else OGP_TTL_NG_SEC
            if (currentUnixTime() - cached.fetched_at < ttl) {
                val data = if (cached.ok == 0L) null else OgpData(
                    key, title = cached.title, description = cached.description, image = cached.image, siteName = cached.site_name,
                )
                ogpMutex.withLock { putOgpMemory(key, data) }
                return unpack(data)
            }
        }
        val data = try {
            withContext(Dispatchers.Default) {
                val resp = uploadHttp.get(
                    "https://publish.x.com/oembed?url=${url.encodeURLParameter()}&omit_script=1&hide_thread=1&lang=$lang",
                ) { header(HttpHeaders.UserAgent, OGP_UA) }
                if (resp.status.value != 200) return@withContext null
                val obj = runCatching { json.parseToJsonElement(resp.bodyAsText()).jsonObject }.getOrNull()
                    ?: return@withContext null
                fun str(name: String) = (obj[name] as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull
                val html = str("html") ?: return@withContext null
                val date = XPosts.dateFromOembedHtml(html)
                val text = XPosts.textFromOembedHtml(html)
                if (date == null && text == null) null
                else OgpData(key, title = date, description = text, image = str("author_url"), siteName = str("author_name"))
            }
        } catch (e: CancellationException) {
            // カードが画面の外に出て取得が止まったときは、何も覚えない（次に出たときに取り直す）
            throw e
        } catch (_: Throwable) {
            // 通信できなかった（オフライン等）ときは DB に残さない（[fetchSpotifyOembed] と同じ。次の起動で取り直す）。
            // OGP が取れないときのカードの中身でもあるので、失敗として 1 日覚えるとその間カードが出なくなる。
            ogpMutex.withLock { putOgpMemory(key, null) }
            return null
        }
        ogpMutex.withLock { putOgpMemory(key, data) }
        scope.launch(relayDispatcher) {
            q.putOgpCache(key, currentUnixTime(), if (data != null) 1L else 0L, data?.title, data?.description, data?.image, data?.siteName)
        }
        return unpack(data)
    }

    /**
     * [#836] Spotify の曲・アルバム等のリンクカードの中身（Web #820 の移植）。open.spotify.com は OGP の取得に
     * 中身の無いページ（title「Spotify – Web Player」、og:image 無し）を返すので、公式 oEmbed（認証不要）の
     * title / thumbnail_url / provider_name から作る（[app.nostrdeck.model.SpotifyLinks.fromOembed]）。
     * [canonical] は [app.nostrdeck.model.SpotifyLinks.canonicalUrl] で正規化した URL。
     * OGP と同じ DB キャッシュ（キー `spotify-oembed:<canonical>`）に同じ TTL（成功 7 日・失敗 1 日）で持つ。
     * 通信できなかったとき（オフライン等）は DB に残さない（Web と同じ。次の起動で取り直す）。
     * 取れなければ null（呼び出し側は従来の OGP に落とす）。
     */
    suspend fun fetchSpotifyOembed(canonical: String): OgpData? {
        val key = app.nostrdeck.model.SpotifyLinks.cacheKey(canonical)
        ogpMutex.withLock { if (ogpCache.containsKey(key)) return ogpCache[key] }
        val cached = withContext(Dispatchers.Default) { q.getOgpCache(key).executeAsOneOrNull() }
        if (cached != null) {
            val ttl = if (cached.ok != 0L) OGP_TTL_OK_SEC else OGP_TTL_NG_SEC
            if (currentUnixTime() - cached.fetched_at < ttl) {
                val data = if (cached.ok == 0L) null else OgpData(
                    canonical, title = cached.title, image = cached.image,
                    siteName = cached.site_name ?: app.nostrdeck.model.SpotifyLinks.SITE_NAME,
                )
                ogpMutex.withLock { putOgpMemory(key, data) }
                return data
            }
        }
        val data = try {
            withContext(Dispatchers.Default) {
                val resp = uploadHttp.get(app.nostrdeck.model.SpotifyLinks.oembedUrl(canonical))
                if (resp.status.value != 200) return@withContext null
                val o = runCatching { json.parseToJsonElement(resp.bodyAsText()).jsonObject }.getOrNull()
                    ?: return@withContext null
                fun str(name: String) = o[name]?.jsonPrimitive?.contentOrNull
                app.nostrdeck.model.SpotifyLinks.fromOembed(canonical, str("title"), str("thumbnail_url"), str("provider_name"))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Throwable) {
            ogpMutex.withLock { putOgpMemory(key, null) }
            return null
        }
        ogpMutex.withLock { putOgpMemory(key, data) }
        // 失敗（404 等）も記録して、取れない URL の再試行を TTL(1日)に抑える。
        scope.launch(relayDispatcher) {
            q.putOgpCache(
                key, currentUnixTime(), if (data != null) 1L else 0L,
                data?.title, null, data?.image, data?.siteName,
            )
        }
        return data
    }

    /**
     * URL の OGP(OpenGraph) メタを取得する。成功/失敗ともメモリキャッシュ（null もキャッシュ）。
     * HTML 先頭のみを走査して og:title/og:description/og:image/og:site_name を拾う簡易実装。
     * [#368] ボディは先頭のみ読んで打ち切り（通常200KB / Amazonは画像JSONが後半のため512KB）、
     * 結果は DB にも TTL 付きで永続化する（成功7日・失敗1日。再起動時の全URL再取得を防ぐ）。
     */
    suspend fun fetchOgp(url: String): OgpData? {
        ogpMutex.withLock { if (ogpCache.containsKey(url)) return ogpCache[url] }
        // [#368] DB キャッシュ。TTL 内ならネットワークへ行かない。
        val cached = withContext(Dispatchers.Default) { q.getOgpCache(url).executeAsOneOrNull() }
        // X はブラウザの UA に OGP の無いページ（題名「X」だけ）を返すようになった。前の版がそれを「取れた」として
        // 7 日持っているので、その行は使わずに取り直す（[XPosts.isShell]）。
        val staleXShell = cached != null && cached.ok != 0L && XPosts.isXUrl(url) &&
            XPosts.isShell(cached.title, cached.description, cached.image)
        if (cached != null && !staleXShell) {
            val ttl = if (cached.ok != 0L) OGP_TTL_OK_SEC else OGP_TTL_NG_SEC
            if (currentUnixTime() - cached.fetched_at < ttl) {
                val data = if (cached.ok == 0L) null else OgpData(
                    url, title = cached.title, description = cached.description,
                    image = cached.image, siteName = cached.site_name,
                )
                ogpMutex.withLock { putOgpMemory(url, data) }
                return data
            }
        }
        val data = runCatching {
            withContext(Dispatchers.Default) {
                // [#368] 全量ダウンロードをやめ、先頭 cap バイトで打ち切る（数MBのページ対策）。
                // OG タグは <head> にあるため通常は 200KB で足りる。Amazon の商品画像 JSON は
                // ページ後半に来る構成があるため 512KB まで緩和（それでも無ければ画像なしに劣化）。
                val cap = if (isAmazonUrl(url)) 512_000 else 200_000
                // [#137] ブラウザ風 UA を名乗らないと Amazon 等がボット扱いで 404/簡易ページを返す。
                // リンクは他人が書いたもの。公開の https のホストだけを、リダイレクト先も確かめながら取りに行く。
                val html = getPublicText(url, cap) {
                    header(HttpHeaders.UserAgent, ogpUserAgentFor(url))
                    header(HttpHeaders.AcceptLanguage, "ja-JP,ja;q=0.9,en;q=0.5")
                } ?: return@withContext null
                val head = html.take(200_000)  // <head> を含む先頭のみ
                fun meta(prop: String): String? {
                    // property="og:x" content="..." と content="..." property="og:x" の両順序に対応。
                    val a = Regex(
                        """<meta[^>]+(?:property|name)=["']$prop["'][^>]*content=["']([^"']*)["']""",
                        RegexOption.IGNORE_CASE,
                    ).find(head)?.groupValues?.get(1)
                    val b = Regex(
                        """<meta[^>]+content=["']([^"']*)["'][^>]*(?:property|name)=["']$prop["']""",
                        RegexOption.IGNORE_CASE,
                    ).find(head)?.groupValues?.get(1)
                    return (a ?: b)?.let { decodeHtmlEntities(it) }?.ifBlank { null }
                }
                val title = meta("og:title")
                    ?: Regex("""<title[^>]*>([^<]*)</title>""", RegexOption.IGNORE_CASE).find(head)?.groupValues?.get(1)
                        ?.let { decodeHtmlEntities(it.trim()) }?.ifBlank { null }
                // [#137] Amazon は OG タグを載せないため、商品ページ特有の画像フィールドから補完する。
                // 画像 JSON はページ後半に来る構成もあるので head ではなく全文を走査する。
                val image = meta("og:image") ?: if (isAmazonUrl(url)) {
                    Regex(""""hiRes"\s*:\s*"(https:[^"]+)"""").find(html)?.groupValues?.get(1)
                        ?: Regex("""id="landingImage"[^>]*\bsrc="(https:[^"]+)"""").find(html)?.groupValues?.get(1)
                        ?: Regex(""""large"\s*:\s*"(https:[^"]+)"""").find(html)?.groupValues?.get(1)
                } else null
                val description = meta("og:description")
                // X が OGP を返さなかったページ（題名「X」だけ）は、取れなかった扱いにする（「X」とだけ書いたカードを出さない）。
                if (title == null && image == null) null
                else if (XPosts.isXUrl(url) && XPosts.isShell(title, description, image)) null
                else OgpData(url, title = title, description = description, image = image, siteName = meta("og:site_name"))
            }
        }.getOrNull()
        ogpMutex.withLock { putOgpMemory(url, data) }
        // [#368] DB へも保存。失敗も記録して、取れない URL の再試行を TTL(1日)に抑える。
        scope.launch(relayDispatcher) {
            q.putOgpCache(
                url, currentUnixTime(), if (data != null) 1L else 0L,
                data?.title, data?.description, data?.image, data?.siteName,
            )
        }
        return data
    }

    /** [#80] メモリ側 OGP キャッシュへの追加（呼び出し側で ogpMutex を取ること）。上限256件。 */
    private fun putOgpMemory(url: String, data: OgpData?) {
        ogpCache[url] = data
        if (ogpCache.size > 256) ogpCache.remove(ogpCache.keys.first())
    }

    private fun decodeHtmlEntities(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'").replace("&nbsp;", " ")

    // ---- [M13] NIP-57 Zap（LNURL-pay → invoice → 外部ウォレット起動） ----

    /** LNURL-pay の payRequest メタ（NIP-57 の allowsNostr/nostrPubkey を含む）。 */
    data class LnurlPay(
        val callback: String, val minSats: Long, val maxSats: Long,
        val commentAllowed: Int, val allowsNostr: Boolean, val nostrPubkey: String?,
    )

    /** lud16(name@domain) から LNURL-pay メタを取得。取得/解析失敗は null。 */
    suspend fun fetchLnurlPay(lud16: String): LnurlPay? = runCatching {
        withContext(Dispatchers.Default) {
            val at = lud16.indexOf('@'); if (at <= 0) return@withContext null
            // lud16 は相手がプロフィールに書いた値。公開のホスト名だけ。
            val domain = lud16.substring(at + 1).trim().lowercase()
            if (!app.nostrdeck.model.OutboundUrl.isPublicHost(domain)) return@withContext null
            val url = "https://$domain/.well-known/lnurlp/${lud16.substring(0, at).trim().encodeURLParameter()}"
            val body = getPublicText(url, cap = LNURL_MAX_BYTES) ?: return@withContext null
            val o = json.parseToJsonElement(body).jsonObject
            if (o["tag"]?.jsonPrimitive?.contentOrNull != "payRequest") return@withContext null
            LnurlPay(
                // callback はサーバーの応答で決まる（署名済みの Zap リクエストを付けて取りに行く先）。公開の https だけ。
                callback = o["callback"]?.jsonPrimitive?.contentOrNull
                    ?.takeIf { app.nostrdeck.model.OutboundUrl.isPublicHttps(it, anyPort = true) } ?: return@withContext null,
                minSats = (o["minSendable"]?.jsonPrimitive?.long ?: 1000L) / 1000,
                maxSats = (o["maxSendable"]?.jsonPrimitive?.long ?: 100_000_000L) / 1000,
                commentAllowed = o["commentAllowed"]?.jsonPrimitive?.intOrNull ?: 0,
                allowsNostr = o["allowsNostr"]?.jsonPrimitive?.booleanOrNull ?: false,
                nostrPubkey = o["nostrPubkey"]?.jsonPrimitive?.contentOrNull,
            )
        }
    }.getOrNull()

    /**
     * Zap invoice(bolt11) を取得する。allowsNostr のサーバには NIP-57 zap request(kind:9734)を
     * 署名して `nostr` パラメータで添付する。返り値の invoice を `lightning:` URI で外部ウォレットへ渡す。
     * [eventId] を渡すとノートへの Zap（e タグ付き）、null ならプロフィール Zap。
     * [#1098] 返ってきた請求書の額が頼んだ額と違えば [ZapInvoiceResult.AmountMismatch]（払わせない）。
     */
    suspend fun requestZapInvoice(
        recipientPubkey: String, lud16: String, amountSats: Long, comment: String,
        eventId: String?, targetKind: Int? = null,
    ): ZapInvoiceResult = runCatching {
        if (amountSats <= 0 || amountSats > Long.MAX_VALUE / 1000) return ZapInvoiceResult.Failed
        val pay = fetchLnurlPay(lud16) ?: return ZapInvoiceResult.Failed
        val msat = amountSats * 1000
        val lnurl = lnurlEncode(lud16)
        val sep = if ('?' in pay.callback) '&' else '?'
        val sb = StringBuilder(pay.callback).append(sep).append("amount=").append(msat)
        if (pay.allowsNostr && !pay.nostrPubkey.isNullOrBlank()) {
            // NIP-57 zap request(kind:9734)。e タグ付きなら「投稿への Zap」、無ければプロフィール Zap。
            val relays = q.allRelays().executeAsList().filter { it.read != 0L }.map { it.url }.take(6)
            val tags = buildList {
                add(listOf("relays") + relays)
                add(listOf("amount", msat.toString()))
                if (lnurl != null) add(listOf("lnurl", lnurl))
                add(listOf("p", recipientPubkey))
                if (eventId != null) add(listOf("e", eventId))
                if (eventId != null && targetKind != null) add(listOf("k", targetKind.toString()))
            }
            val zapReq = SignerProvider.current().sign(UnsignedEvent(kind = 9734, content = comment, tags = tags))
            sb.append("&nostr=").append(RelayProtocol.eventJson(zapReq).encodeURLParameter())
            if (lnurl != null) sb.append("&lnurl=").append(lnurl)
        } else if (comment.isNotBlank() && pay.commentAllowed > 0) {
            sb.append("&comment=").append(comment.take(pay.commentAllowed).encodeURLParameter())
        }
        val resp = json.parseToJsonElement(uploadHttp.get(sb.toString()).bodyAsText()).jsonObject
        ZapInvoiceCheck.verify(resp["pr"]?.jsonPrimitive?.contentOrNull, msat)
    }.getOrElse { ZapInvoiceResult.Failed }

    /** lud16 を LNURL(bech32, hrp=lnurl) に符号化する（NIP-57 zap request の `lnurl` タグ/パラメータ用）。 */
    private fun lnurlEncode(lud16: String): String? = runCatching {
        val at = lud16.indexOf('@'); if (at <= 0) return null
        val url = "https://${lud16.substring(at + 1)}/.well-known/lnurlp/${lud16.substring(0, at)}"
        Bech32.encode("lnurl", Bech32.convertBits(url.encodeToByteArray(), 8, 5, true))
    }.getOrNull()

    // ---- [M13] NIP-57 Zap 受領(kind:9735) 集計（投稿ごとの合計 sats を表示する） ----

    private fun ingestZapReceipt(e: NostrEvent) {
        // [#1127] 中身を確かめた受領だけを取り込む（合計・通知・スレッドの表示は、ここを通ったものだけを見る）。
        if (!ZapReceiptCheck.accept(e) { EventCrypto.verify(it) }) return
        q.insertEvent(e.id, e.pubkey, 9735, e.createdAt, e.content, tagsToJson(e.tags), e.sig)
        indexTags(e)  // e/p タグを索引化（#e 集計・受信 Zap 通知に使う）
    }

    /**
     * 投稿ごとの Zap 合計 sats。kind:9735 の `description`(=zap request JSON)の amount タグ(msats)を
     * 合算する。amount が無ければ 0 として無視（bolt11 解析は行わない簡易実装）。
     */
    private val zapTotals: StateFlow<Map<String, Long>> by lazy {
        q.zapReceiptsForTargets().asFlow().mapToList(Dispatchers.Default).map { rows ->
            val totals = HashMap<String, Long>()
            rows.forEach { row ->
                val sats = zapAmountSats(parseTags(row.tags_json))
                if (sats > 0) totals[row.note_id] = (totals[row.note_id] ?: 0) + sats
            }
            totals as Map<String, Long>
        }.flowOn(Dispatchers.Default).stateIn(scope, feedSharing, emptyMap())
    }
    fun zapTotalsFlow(): StateFlow<Map<String, Long>> = zapTotals

    // ---- [#932] 投稿に付いたリアクションの数 ----
    // いま画面に出ている投稿（NoteItem）の kind:7 を取りに行き、手元の DB で数える。設定で切ったら出さず、取得もしない
    // （表示中の投稿の id で `{"kinds":[7],"#e":[…]}` を引く分だけ通信量が増えるため）。端末ローカル設定。
    private val showReactionCountsState = MutableStateFlow(true)
    fun showReactionCountsFlow(): StateFlow<Boolean> = showReactionCountsState
    fun setShowReactionCounts(enabled: Boolean) {
        showReactionCountsState.value = enabled
        putSettingAsync(REACTION_COUNTS_KEY, if (enabled) "on" else "off")
    }
    private fun loadShowReactionCounts() {
        showReactionCountsState.value = q.getSetting(REACTION_COUNTS_KEY).executeAsOneOrNull() != "off"
    }

    /**
     * 数える対象: いま画面に出ている投稿の id → それを出している項目の数（参照カウント）。
     * 上限付きの「最近出た順」にすると、Deck で別のカラムを長くスクロールしたときに、見えたままの投稿が押し出されて
     * 数が消えていた。出ている間だけ対象にすれば、対象の数は見えている項目の数で自然に抑えられる。
     */
    private val reactionCountRefs = MutableStateFlow<Map<String, Int>>(emptyMap())
    private val reactionRequests = Channel<String>(Channel.UNLIMITED)
    private var reactionReqSeq = 0

    /** 投稿が画面に出た（NoteItem）。数える対象に加え、まだ取っていなければ kind:7 を取りに行く。設定で切っていれば何もしない。 */
    fun acquireReactionCount(noteId: String) {
        if (!showReactionCountsState.value || noteId.isBlank()) return
        reactionCountRefs.update { it + (noteId to ((it[noteId] ?: 0) + 1)) }
        reactionRequests.trySend(noteId)
    }

    /** 投稿が画面から外れた。[acquireReactionCount] と対にして呼ぶ。 */
    fun releaseReactionCount(noteId: String) {
        reactionCountRefs.update { m ->
            val n = (m[noteId] ?: return@update m) - 1
            if (n <= 0) m - noteId else m + (noteId to n)
        }
    }

    /**
     * 対象の投稿ごとのリアクション数（対象＝最後の e タグ。数え方は投稿の詳細と同じ）。設定で切っていれば空。
     * スクロール中も 300ms ごとに数え直す（debounce だと止まるまで新しい投稿の数が出なかった）。
     */
    @OptIn(kotlinx.coroutines.FlowPreview::class, ExperimentalCoroutinesApi::class)
    private val reactionCounts: StateFlow<Map<String, Int>> by lazy {
        val ids = reactionCountRefs.map { it.keys }.distinctUntilChanged().sample(300)
        combine(showReactionCountsState, ids) { on, set -> if (on) set else emptySet() }
            .distinctUntilChanged()
            .flatMapLatest { set ->
                if (set.isEmpty()) flowOf(emptyMap())
                // SQLite の変数の上限（古い Android は 999）を超えないように絞る。見えている項目の数なので普段は届かない
                else q.reactionCountsForNotes(set.take(REACTION_QUERY_MAX)).asFlow().mapToList(Dispatchers.Default)
                    .map { rows -> rows.associate { it.note_id to it.cnt.toInt() } }
            }
            .flowOn(Dispatchers.Default)
            .stateIn(scope, feedSharing, emptyMap())
    }
    fun reactionCountsFlow(): StateFlow<Map<String, Int>> = reactionCounts

    /** 取りに行った id → 取りに行った時刻（秒）。古いものから捨てる。[reactionFetchLock] の中で触る。 */
    private val reactionFetchedAt = LinkedHashMap<String, Long>()
    private val reactionFetchLock = Mutex()
    /** 同時に開く取得用の購読の数（リレーの同時購読数の上限に当たらないように）。 */
    private val reactionFetchGate = kotlinx.coroutines.sync.Semaphore(REACTION_FETCH_PARALLEL)

    /**
     * [#932] 画面に出た投稿の kind:7 をまとめて取りに行く。
     *  - 読み込みリレーだけに送る（一時接続のインデクサ・ヒントにまで送ると、同じイベントを接続の数だけ受け取る）
     *  - 20 件ずつ・limit は 500。limit は REQ 全体にかかるので、人気の投稿と同じ REQ に入った投稿の分が落ちないよう小さく分ける
     *  - 同時に開く購読は [REACTION_FETCH_PARALLEL] 本まで。EOSE が来たら少し待って閉じる（来なければ 10 秒で閉じ、取り直せるようにする）
     *  - 取った id は [REACTION_REFETCH_SEC] 秒は取り直さない
     */
    private suspend fun reactionBatchLoop() {
        val pending = LinkedHashSet<String>()
        while (true) {
            pending.add(reactionRequests.receive())
            withTimeoutOrNull(REACTION_BATCH_WINDOW_MS) {
                while (true) pending.add(reactionRequests.receive())
            }
            if (!showReactionCountsState.value) { pending.clear(); continue }
            val now = currentUnixTime()
            val batch = reactionFetchLock.withLock {
                val due = pending.filter { id -> reactionFetchedAt[id]?.let { now - it >= REACTION_REFETCH_SEC } ?: true }
                due.forEach { reactionFetchedAt.remove(it); reactionFetchedAt[it] = now }
                while (reactionFetchedAt.size > REACTION_REQUESTED_CAP) reactionFetchedAt.remove(reactionFetchedAt.keys.first())
                due
            }
            pending.clear()
            batch.chunked(REACTION_FETCH_CHUNK).forEach { chunk ->
                val subId = "reactions-${reactionReqSeq++}"
                scope.launch {
                    val reached = reactionFetchGate.withPermit { fetchReactionsOnce(subId, chunk) }
                    // 応答が無かった（オフライン・復帰直後で未接続など）分は、次に画面に出たときに取り直す
                    if (!reached) reactionFetchLock.withLock { chunk.forEach { reactionFetchedAt.remove(it) } }
                }
            }
        }
    }

    /** 1 回分の取得。EOSE を受けたら true。購読は閉じ、読み込み済みの記録（columnLoadedState）からも外す。 */
    private suspend fun fetchReactionsOnce(subId: String, ids: List<String>): Boolean {
        subscribeRead(subId, Filter(kinds = listOf(7), eTags = ids, limit = REACTION_FETCH_LIMIT))
        val reached = withTimeoutOrNull(REACTION_FETCH_TIMEOUT_MS) { columnLoadedState.first { subId in it } } != null
        if (reached) delay(REACTION_EOSE_GRACE_MS)   // ほかの読み込みリレーの分を少し待つ
        unsubscribeAll(subId)
        columnLoadedState.update { it - subId }
        return reached
    }

    /** キャッシュを消したら、取った記録も消す（数が 0 のまま戻らなくなるため）。 */
    private fun resetReactionFetches() {
        scope.launch { reactionFetchLock.withLock { reactionFetchedAt.clear() } }
        // [#1112] リアクションの差分購読と、DM の相手のプロフィールを聞いた記録も消す（手元のイベント・プロフィールが消えるため）
        scope.launch(relayDispatcher) { reactionPlans.clear(); dmProfileAsked.clear() }
    }

    /** 9735 のタグ群から zap 額(sats)を取り出す（純関数 [Nip57] に委譲・単体テスト可能）。 */
    private fun zapAmountSats(tags: List<List<String>>): Long = Nip57.zapAmountSats(tags)

    /** 9735 のタグから Zap 送信者/コメントを取り出して ZapUi を組み立てる。 */
    private fun toZapUi(row: Event, byPk: Map<String, app.nostrdeck.db.Profile>): app.nostrdeck.model.ZapUi? {
        val tags = parseTags(row.tags_json)
        val sats = zapAmountSats(tags)
        val zapper = (tags.firstOrNull { it.size >= 2 && it[0] == "P" }?.get(1) ?: zapSenderFrom(tags)) ?: return null
        val comment = runCatching {
            tags.firstOrNull { it.size >= 2 && it[0] == "description" }?.get(1)
                ?.let { json.parseToJsonElement(it).jsonObject["content"]?.jsonPrimitive?.contentOrNull }
        }.getOrNull().orEmpty()
        val prof = byPk[zapper]
        return app.nostrdeck.model.ZapUi(
            id = row.id, sats = sats, comment = comment, createdAt = row.created_at,
            zapper = Profile(zapper, prof?.name?.takeIf { it.isNotBlank() } ?: zapper.take(10),
                prof?.handle ?: "", prof?.picture_url, lud16 = prof?.lud16).nick(),
        )
    }

    /** 指定ノートへの Zap（受領 9735）をリプライ風に列挙する（スレッド表示用）。 */
    fun zapsForNote(noteId: String): Flow<List<app.nostrdeck.model.ZapUi>> =
        combine(
            q.zapReceiptsForNote(noteId).asFlow().mapToList(Dispatchers.Default), profilesFlow,
        ) { rows, profiles ->
            val byPk = profiles.associateBy { it.pubkey }
            rows.mapNotNull { toZapUi(it, byPk) }
        }.flowOn(Dispatchers.Default)

    /** 9735 の description(zap request) から Zap 送信者 pubkey を取り出す（P タグが無い時のフォールバック）。 */
    private fun zapSenderFrom(tags: List<List<String>>): String? {
        val desc = tags.firstOrNull { it.size >= 2 && it[0] == "description" }?.get(1) ?: return null
        return runCatching { json.parseToJsonElement(desc).jsonObject["pubkey"]?.jsonPrimitive?.contentOrNull }.getOrNull()
    }

    /** 表示中ノート群の Zap 受領(kind:9735)を購読する（#e 集計のため）。 */
    fun subscribeZaps(subId: String, noteIds: List<String>) {
        if (noteIds.isEmpty()) return
        openColumns.add(subId)
        val now = currentUnixTime()
        scope.launch(relayDispatcher) {
            // [#1085] 聞いた id は差分だけ、新しく加わった id だけ全件（[ZapReceiptRequest]）。加わった id が無ければ聞き直さない。
            val plan = ZapReceiptRequest.plan(zapRequests[subId], noteIds, now) ?: return@launch
            zapRequests[subId] = plan.state
            // [#1085] 読み込みリレーだけに張る（カラムのタイムラインと同じ。Web の useZapReceipts と同じ送り先）。
            // 以前は接続中の全リレー向けで、一時的につないだリレーにも id 300 件のフィルタを送っていた。
            subscribeRead(subId, *plan.filters.toTypedArray())
        }
    }

    /** [#1085] Zap の受け取りの購読ごとに、直前に聞いた内容。relayDispatcher 上でだけ触る。 */
    private val zapRequests = mutableMapOf<String, ZapReceiptRequest.State>()

    /** [#1085] 次は全件を聞き直す（キャッシュを消した・読み込みリレーが変わった）。 */
    private fun resetZapRequests() {
        scope.launch(relayDispatcher) { zapRequests.clear() }
    }

    // ---- [#270] 投稿詳細の反応集計（リアクション内訳 / リプライ・リポスト数） ----

    /** 対象ノートのリアクション内訳（絵文字ごとの数。カスタム絵文字は画像URL付き）。多い順。 */
    fun noteReactionsFlow(noteId: String): Flow<List<ReactionUi>> =
        q.reactionsForNote(noteId).asFlow().mapToList(Dispatchers.Default)
            .map { rows ->
                rows.groupBy {
                    val r = normalizeReaction(it.content, parseTags(it.tags_json))
                    r.display to r.imageUrl
                }.map { (k, list) -> ReactionUi(k.first, k.first, list.size, k.second) }
                    .sortedByDescending { it.count }
            }
            .flowOn(Dispatchers.Default)

    /**
     * [#254] 対象ノートのリアクション内訳＋した人（新しい順・pubkey 重複なし）。多い順。
     * 名前未取得の人は kind:0 を要求しつつ npub 短縮で出す（届き次第 DB Flow で差し替わる）。
     */
    fun noteReactionPeopleFlow(noteId: String): Flow<List<app.nostrdeck.model.ReactionGroupUi>> =
        q.reactionsForNoteWithAuthors(noteId).asFlow().mapToList(Dispatchers.Default)
            .map { rows ->
                rows.filter { it.pname.isNullOrBlank() }.map { it.pubkey }.distinct().forEach { requestProfile(it) }
                rows.groupBy {
                    val r = normalizeReaction(it.content, parseTags(it.tags_json))
                    r.display to r.imageUrl
                }.map { (k, list) ->
                    app.nostrdeck.model.ReactionGroupUi(
                        display = k.first, imageUrl = k.second,
                        people = list.distinctBy { it.pubkey }.map { row ->
                            Profile(
                                pubkey = row.pubkey,
                                name = row.pname?.takeIf { it.isNotBlank() } ?: shortNpub(row.pubkey),
                                handle = "", pictureUrl = row.ppicture,
                            ).nick()
                        },
                    )
                }.sortedByDescending { it.people.size }
            }
            .flowOn(Dispatchers.Default)

    /** [#903] 対象（最後の e）が [targetIds] のどれかである kind:7 / 16（名前解決込み）。名前未取得の人は kind:0 を要求する。 */
    private fun reactionNodesFlow(targetIds: List<String>): Flow<List<ReactionTree.Node>> =
        if (targetIds.isEmpty()) flowOf(emptyList())
        // [#1122] 反応が多い投稿は、次の段の対象 id が SQLite の変数の上限を超えるので、分けて引く。
        else SqlInList.flow(targetIds, SqlInList.oldestFirst({ it.id }, { it.created_at })) {
            q.reactionNodesForTargets(it).asFlow().mapToList(Dispatchers.Default)
        }
            .map { rows ->
                rows.filter { it.pname.isNullOrBlank() }.map { it.pubkey }.distinct().forEach { requestProfile(it) }
                rows.map { row ->
                    val rx = if (row.kind.toInt() == 7) normalizeReaction(row.content, parseTags(row.tags_json)) else null
                    ReactionTree.Node(
                        id = row.id, pubkey = row.pubkey, kind = row.kind.toInt(),
                        display = rx?.display ?: "", imageUrl = rx?.imageUrl, createdAt = row.created_at, targetId = row.target,
                        author = Profile(
                            pubkey = row.pubkey,
                            name = row.pname?.takeIf { it.isNotBlank() } ?: shortNpub(row.pubkey),
                            handle = "", pictureUrl = row.ppicture,
                        ).nick(),
                    )
                }
            }

    /**
     * [#903] 起点ノートのリアクションの木。L1（起点に付いた kind:7）→ L2 → L3 と段ごとに DB を読み、
     * 段の対象 id が変わったときだけ次の段を読み直す（[ReactionTree.build] が組み立てる）。
     * リレーからの取得は UI 側が [subscribeReactionBranches] で段ごとに張る（この Flow は DB を見るだけ）。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun noteReactionTreeFlow(focusId: String): Flow<ReactionTree.Tree> =
        reactionNodesFlow(listOf(focusId)).flatMapLatest { l1 ->
            val l1Ids = l1.filter { it.kind == 7 }.map { it.id }.distinct()
            reactionNodesFlow(l1Ids).flatMapLatest { l2 ->
                val l2Ids = l2.filter { it.kind == 7 }.map { it.id }.distinct()
                reactionNodesFlow(l2Ids).map { l3 -> ReactionTree.build(l1, l2 + l3) }
            }
        }.flowOn(Dispatchers.Default)

    /**
     * [#903] リアクションの木の 1 段分をリレーから取る（kind:7 / 16 のうち対象が [targetIds]）。
     * 同じ [subId] で呼び直すと REQ が置き換わる（対象が増えたとき）。#e は 300 件まで（[subscribeZaps] と同じ上限）。
     */
    fun subscribeReactionBranches(subId: String, targetIds: List<String>) {
        if (targetIds.isEmpty()) return
        openColumns.add(subId)
        // [#1112] 差分だけ聞き直し、読み込みリレーだけに張る（スレッドの Zap の受領 [subscribeZaps] と同じ送り先）
        subscribeReactionsPlanned(subId, targetIds, listOf(7, 16), readOnly = true)
    }

    /**
     * [#1112] リアクションの購読を [ReactionRequest] の計画どおりに張る。[readOnly] = 読み込みリレーだけに張る。
     * 聞いた内容は購読を閉じても覚えておく（スクロールで出し入れしても全件を取り直さない）。
     */
    private fun subscribeReactionsPlanned(subId: String, ids: List<String>, kinds: List<Int>, readOnly: Boolean) {
        val now = currentUnixTime()
        scope.launch(relayDispatcher) {
            val plan = ReactionRequest.plan(
                reactionPlans[subId], ids, kinds, now, open = subId in activeSubs, relays = if (readOnly) listRelays else null,
                settleSec = reactionSettleSec,
            ) ?: return@launch
            reactionPlans.remove(subId)
            reactionPlans[subId] = plan.state
            while (reactionPlans.size > ReactionRequest.STATE_CAP) reactionPlans.remove(reactionPlans.keys.first())
            if (readOnly) subscribeRead(subId, *plan.filters.toTypedArray()) else subscribeAll(subId, *plan.filters.toTypedArray())
        }
    }

    /** [#1112] リアクションの購読ごとに、直前に聞いた内容（古いものから忘れる）。relayDispatcher 上でだけ触る。 */
    private val reactionPlans = LinkedHashMap<String, ReactionRequest.State>()

    /** [#254] 対象ノートをリポストした人（新しい順・重複なし）。 */
    fun noteRepostersFlow(noteId: String): Flow<List<Profile>> =
        q.repostersForNote(noteId).asFlow().mapToList(Dispatchers.Default)
            .map { rows ->
                rows.filter { it.pname.isNullOrBlank() }.forEach { requestProfile(it.pubkey) }
                rows.map { row ->
                    Profile(
                        pubkey = row.pubkey,
                        name = row.pname?.takeIf { it.isNotBlank() } ?: shortNpub(row.pubkey),
                        handle = "", pictureUrl = row.ppicture,
                    ).nick()
                }
            }
            .flowOn(Dispatchers.Default)

    private fun shortNpub(pubkey: String): String =
        runCatching { Nip19.hexToNpub(pubkey).take(12) + "…" }.getOrDefault(pubkey.take(12))

    /** 対象ノートへのリプライ数・リポスト数（kind:1 / kind:6,16 を kind 別に集計）。 */
    fun noteEngagementFlow(noteId: String): Flow<app.nostrdeck.model.NoteEngagement> =
        q.engagementCountsForNote(noteId).asFlow().mapToList(Dispatchers.Default)
            .map { rows ->
                var replies = 0
                var reposts = 0
                rows.forEach { r ->
                    when (r.kind) {
                        1L, 1111L -> replies += r.cnt.toInt()   // [#380] NIP-22 コメントもリプライに合算
                        6L, 16L -> reposts += r.cnt.toInt()
                    }
                }
                app.nostrdeck.model.NoteEngagement(replies = replies, reposts = reposts)
            }
            .flowOn(Dispatchers.Default)

    /** 対象ノートへの反応（kind:7/6/16）を購読する。リプライ(kind:1)は subscribeThread が担う。 */
    fun subscribeNoteEngagement(subId: String, noteId: String) {
        if (!openColumns.add(subId)) return
        subscribeAll(subId, Filter(kinds = listOf(7, 6, 16), eTags = listOf(noteId), limit = 500))
    }

    // ---- [M12] NIP-17 プライベートDM（gift wrap kind:1059 → seal kind:13 → rumor kind:14） ----

    private val processedWraps = mutableSetOf<String>()

    /** [#953] アカウントを消すたびに進める。復号を待つ間に消されたら、その DM は保存しない。 */
    @kotlin.concurrent.Volatile private var identityGeneration = 0
    /**
     * [#953] アカウントを消している（[wipeLocalData] から、次にログインする [reloadForNewIdentity] まで）。
     * 鍵はこのあと呼ぶ側が捨てるので、その間は [SignerProvider.hasSession] がまだ true。届いた DM を復号して
     * 消した DB に書き戻したり、[myPubkey] を立て直して購読を張り直したりしないよう、ここで止める。
     */
    @kotlin.concurrent.Volatile private var wiping = false

    /** 受信 gift wrap(1059) を復号し、DM本体(kind:14)としてローカル保存。重複/失敗は無視。 */
    private fun ingestGiftWrap(e: NostrEvent) {
        if (wiping || !SignerProvider.hasSession()) return   // [#953] 未ログイン（消した直後など）は復号できない
        if (!processedWraps.add(e.id)) return
        val generation = identityGeneration
        scope.launch {
            val rumor = Nip17.unwrap(SignerProvider.current(), e) ?: return@launch
            if (generation != identityGeneration) return@launch
            requestProfile(rumor.sender); rumor.recipient?.let { requestProfile(it) }
            // DM相手のアイコン/名前は接続中リレーに無いことが多いのでインデクサからも確実に取る。
            requestDmProfilesOnce(listOfNotNull(rumor.sender, rumor.recipient))
            storeDm(
                rumor.id, rumor.sender, rumor.tags, rumor.content, rumor.createdAt,
                eventJson = RelayProtocol.eventJson(e), sealJson = rumor.sealJson, rumorJson = rumor.rumorJson,
            )
        }
    }

    private val processedLegacyDm = mutableSetOf<String>()

    /**
     * NIP-04 旧型DM（kind:4）を復号して NIP-17 と同じ kind:14 として保存し、DM 画面に統合表示する。
     * content は「自分↔相手」の ECDH 共有鍵で AES-CBC 暗号（"?iv=" 形式）。相手＝
     * 自分が送信者なら p タグ(受信者)、そうでなければ送信者。復号失敗は無視。
     */
    private fun ingestLegacyDm(e: NostrEvent) {
        if (wiping || !SignerProvider.hasSession()) return   // [#953]
        if (!processedLegacyDm.add(e.id)) return
        // [#967] 暗号文の形でないもの（平文など）は、署名者に復号を頼まずに捨てる。
        if (!Nip04.isPayload(e.content)) return
        val generation = identityGeneration
        scope.launch {
            val me = myPubkey ?: SignerProvider.current().publicKeyHex().also { myPubkey = it; myPubkeyFlow.value = it }
            val recipient = e.tags.firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)
            // [#967] 相手からのものは宛先が自分のときだけ（他人宛てのものは復号できない。Web decryptLegacy と同じ）。
            if (e.pubkey != me && recipient != me) return@launch
            val peer = if (e.pubkey == me) recipient else e.pubkey
            if (peer.isNullOrBlank()) return@launch
            val plain = runCatching { SignerProvider.current().nip04Decrypt(peer, e.content) }.getOrNull() ?: return@launch
            if (generation != identityGeneration) return@launch
            requestProfile(e.pubkey); recipient?.let { requestProfile(it) }
            requestDmProfilesOnce(listOfNotNull(e.pubkey, recipient))
            storeDm(e.id, e.pubkey, e.tags, plain, e.createdAt, eventJson = RelayProtocol.eventJson(e))
        }
    }

    /**
     * 復号した DM を kind:14 の行として保存する。[tags] は受け取ったものをそのまま残す（[#969] 以前は
     * `[["p", 相手]]` に作り直していて、JSON を見ても受け取った DM を調べられなかった）。
     * 署名は無い（rumor は署名しない。kind:4 の署名は暗号文に対するもの）ので sig は空。
     * 索引に入るのは振り分けに使う p / e だけ（[indexableTagKeys]）。
     *
     * [#969] 行はアプリが組み立てたもの（kind:4 も kind:14 にして持つ）なので、元も [dm_source] に残す:
     * [eventJson] = リレー上のイベント（gift wrap か kind:4）、[sealJson] / [rumorJson] = 復号した文字列そのもの。
     */
    private fun storeDm(
        id: String, sender: String, tags: List<List<String>>, content: String, createdAt: Long,
        eventJson: String, sealJson: String? = null, rumorJson: String? = null,
    ) {
        q.transaction {
            q.insertEvent(id, sender, 14, createdAt, content, tagsToJson(tags), "")
            indexTags(NostrEvent(id, sender, 14, createdAt, content, tags, ""))
            q.insertDmSource(id, eventJson, sealJson, rumorJson)
        }
    }

    /**
     * [#969] 復号した DM の元（イベントの JSON の画面用）。元を残す前に保存された DM は null
     * （キャッシュを強制消去して取り直すと残る）。
     */
    suspend fun dmSource(id: String): DmSource? = withContext(Dispatchers.Default) {
        q.dmSourceById(id).executeAsOneOrNull()?.let { DmSource(it.event_json, it.seal_json, it.rumor_json) }
    }

    /** [#417] DM 送信の結果。UI はこれを見てトーストを出す。 */
    enum class DmSendResult {
        /** 相手の DM リレーへ送れた。 */
        SENT,

        /** 送れたが、相手が kind:10050 を公開しておらず read リレーへのフォールバックになった。
         *  相手がそのリレーを見ていなければ届かない。 */
        SENT_NO_PEER_RELAYS,

        /** [#423] 送ったが、相手の DM リレーが受理したことを確認できなかった。未送信として残し、
         *  復帰時・再接続時に送り直す（バブルに「未送信」が出る）。 */
        PENDING,

        /** 署名/暗号化/配信に失敗した。 */
        FAILED,
    }

    /**
     * DM を送る（NIP-17）。受信者宛＋自分宛の2通を gift wrap する。
     * NIP-17 仕様に従い、gift wrap は**受信者の kind:10050 リレー**へ（自分宛は自分の 10050 へ）配信。
     * 相手/自分の 10050 が未取得なら接続中の read リレーへフォールバックする。
     *
     * [#417] 結果を返す。以前は例外が呼び出し側で握り潰され、失敗しても送れたように見えていた。
     *
     * 送信本体はアプリのスコープで走らせる。画面のスコープで走らせると、相手の DM リレーを
     * 引いている最中（最大 2.5 秒）に画面を離れただけで送信が中断され、楽観挿入したバブルだけが
     * 残っていた。呼び出し元が先にいなくなっても送信は最後まで進む（結果の通知だけが届かない）。
     *
     * [#612] [replyTo] があれば rumor に reply マーカー付き #e を付ける（以前は返信元を捨てていた）。
     */
    suspend fun sendDm(peerPubkey: String, text: String, replyTo: NostrEvent? = null): DmSendResult =
        scope.async { sendDmNow(peerPubkey, text, replyTo) }.await()

    private suspend fun sendDmNow(peerPubkey: String, text: String, replyTo: NostrEvent?): DmSendResult {
        if (text.isBlank()) return DmSendResult.FAILED
        // 楽観挿入した行。送れなかったときに戻す（送れていないのに履歴に残り続けないように）。
        var storedId: String? = null
        try {
            val me = myPubkey ?: SignerProvider.current().publicKeyHex().also { myPubkey = it; myPubkeyFlow.value = it }
            val signer = SignerProvider.current()
            val now = currentUnixTime()
            val rumorTags = Nip17.rumorTags(peerPubkey, replyTo?.id)
            val rumorId = Nip01.eventId(me, now, 14, rumorTags, text)
            val rumorJson = buildJsonObject {
                put("id", rumorId); put("pubkey", me); put("created_at", now); put("kind", 14)
                putJsonArray("tags") { rumorTags.forEach { t -> add(buildJsonArray { t.forEach { add(it) } }) } }
                put("content", text)
            }.toString()
            // メタデータ曖昧化のため seal/wrap の created_at を直近2日内でランダム化（NIP-17）。
            fun rnd() = now - Random.nextLong(0, 2 * 24 * 3600)
            val toPeer = Nip17.wrap(signer, rumorJson, peerPubkey, rnd(), rnd())
            val toSelf = Nip17.wrap(signer, rumorJson, me, rnd(), rnd())
            // 楽観反映（[#612] 返信の引用も出す）。[#969] 元は自分宛ての控え（復号できる方）と、送った rumor。
            storeDm(rumorId, me, rumorTags, text, now, eventJson = RelayProtocol.eventJson(toSelf), rumorJson = rumorJson)
            storedId = rumorId
            processedWraps.add(toPeer.id); processedWraps.add(toSelf.id)
            // 配信先を DM リレーへ限定（NIP-17）。無ければ接続 read リレーへ。
            val fallback = connectedReadRelays()
            val peerDmRelays = fetchDmRelaysFor(peerPubkey)
            val peerRelays = peerDmRelays.ifEmpty { fallback }
            val myRelays = myDmRelaysOrSeed().ifEmpty { fallback }
            if (peerRelays.isEmpty()) {   // 配信先が1つも無い
                dropLocalDm(rumorId)
                return DmSendResult.FAILED
            }
            // [#423] 未送信として積んでから送り、相手宛の受理を確認する。配信先は wrap ごとに決まって
            // いるので一緒に持つ。相手宛は画面の行（rumor id）と対応させ、確認できなければバブルに
            // 「未送信」が出る。自分宛（他端末への控え）は画面に出さず裏で確認・再送する。
            val peerPayload = RelayProtocol.event(toPeer)
            val selfPayload = RelayProtocol.event(toSelf)
            q.transaction {
                q.enqueuePublishTo(toPeer.id, peerPayload, now, 0, json.encodeToString(peerRelays), rumorId)
                q.enqueuePublishTo(toSelf.id, selfPayload, now, 0, json.encodeToString(myRelays), null)
            }
            // 積んだあとは未送信として追跡・再送されるので、以降で例外が出てもバブルは消さない
            // （消すと、裏で再送が成功しても手元に残らない）。
            storedId = null
            registerAck(toPeer.id); registerAck(toSelf.id)
            publishToRelays(peerPayload, peerRelays)
            publishToRelays(selfPayload, myRelays)
            scope.launch { confirmPublish(toSelf.id, notify = false) }
            if (!confirmPublish(toPeer.id, notify = false)) return DmSendResult.PENDING
            return if (peerDmRelays.isEmpty()) DmSendResult.SENT_NO_PEER_RELAYS else DmSendResult.SENT
        } catch (e: CancellationException) {
            throw e   // キャンセルは失敗として握らない（協調キャンセルを壊さない）
        } catch (e: Throwable) {
            println("Nostrism sendDm failed: $e")
            storedId?.let { dropLocalDm(it) }
            return DmSendResult.FAILED
        }
    }

    /** 楽観挿入した DM を取り消す（送れなかったもの）。削除リクエストではないので deleted_event には残さない。 */
    private fun dropLocalDm(id: String) {
        q.transaction { q.deleteTagsForEvent(id); q.deleteEventById(id) }
    }

    // ---- NIP-17 DM リレーリスト（kind:10050） ----

    private val dmRelaysByAuthor = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    private val dmRelaysAtByAuthor = mutableMapOf<String, Long>()

    private fun updateDmRelayList(e: NostrEvent) {
        if ((dmRelaysAtByAuthor[e.pubkey] ?: 0L) >= e.createdAt) return
        dmRelaysAtByAuthor[e.pubkey] = e.createdAt
        // [#1101] 相手の DM リレーは相手が書いたもの（そこへ gift wrap を送りに行く）。公開の wss:// だけ。
        // 自分の DM リレーは自分で選んだものなので、今までどおり ws:// も通す。
        val urls = e.tags.filter { it.size >= 2 && it[0] == "relay" }.map { normalizeRelayUrl(it[1]) }
            .filter { if (e.pubkey == myPubkey) it.startsWith("wss://") || it.startsWith("ws://") else externalRelayAllowed(it) }
            .distinct()
        dmRelaysByAuthor.value = dmRelaysByAuthor.value + (e.pubkey to urls)
        // 自分の DM リレーが判明したら、そこへも接続して追加購読する（読み込みリレーの dm_inbox は維持。[#970] 合わせて Web と同じ範囲）。
        if (e.pubkey == myPubkey && urls.isNotEmpty()) {
            subscribeTargeted("dm_inbox_relays", urls.toSet(), Filter(kinds = listOf(1059), pTags = listOf(e.pubkey)))
            subscribeTargeted("dm4_relays", urls.toSet(), Filter(kinds = listOf(4), pTags = listOf(e.pubkey)))
        }
        if (e.pubkey == myPubkey) reevaluateAuth()   // [#887] 自分の DM リレーが分かった（AUTH に応答する相手の判定に効く）
    }

    private fun connectedReadRelays(): List<String> =
        q.allRelays().executeAsList().filter { it.read != 0L }.map { it.url }

    /** 相手の DM リレー(kind:10050)を取得。既知なら即返し、未知ならインデクサ等へ問い合わせて短時間待つ。 */
    private suspend fun fetchDmRelaysFor(pubkey: String): List<String> {
        dmRelaysByAuthor.value[pubkey]?.let { if (it.isNotEmpty()) return it }
        val idxSub = "dmrl_${pubkey.take(6)}"
        val broadSub = "dmrl2_${pubkey.take(6)}"
        subscribeTargeted(idxSub, indexerRelays.toSet(),
            Filter(kinds = listOf(10050), authors = listOf(pubkey), limit = 1))
        subscribeAll(broadSub, Filter(kinds = listOf(10050), authors = listOf(pubkey), limit = 1))
        withTimeoutOrNull(dmRelaysFetchWaitMs) {
            while (dmRelaysByAuthor.value[pubkey].isNullOrEmpty()) delay(150)
        }
        // [#50] DMリレー問い合わせ用の一時 REQ／接続を後始末（リストに無いインデクサを常駐させない）。
        scheduleTransientCleanup(idxSub)
        scheduleTransientCleanup(broadSub)
        return dmRelaysByAuthor.value[pubkey].orEmpty()
    }

    /** 自分の DM リレー。未設定なら初回 DM 時に read リレーからシードして kind:10050 を発行する。 */
    private suspend fun myDmRelaysOrSeed(): List<String> {
        val me = myPubkey ?: return emptyList()
        dmRelaysByAuthor.value[me]?.let { if (it.isNotEmpty()) return it }
        // [#478] 自分の 10050 をまだ受け取っていないだけかもしれない。取り直してから決める（シードで上書きしない）。
        // DM の送信中なので、取れなくてもトーストは出さず、シードもしない（送信先は read リレーで代用）。
        val r = refreshOwn(10050, notify = false) { dmRelaysAtByAuthor[me] ?: 0L }
        dmRelaysByAuthor.value[me]?.let { if (it.isNotEmpty()) return it }
        val reads = connectedReadRelays().take(4)
        if (r is OwnRefetch.Result.Reached && reads.isNotEmpty()) runCatching { publishDmRelaysNow(reads) }   // 初回のみ自動シード
        return reads
    }

    /** 自分の DM リレー一覧（設定 UI 用）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun myDmRelaysFlow(): Flow<List<String>> = myPubkeyFlow.flatMapLatest { me ->
        if (me == null) flowOf(emptyList()) else dmRelaysByAuthor.map { it[me].orEmpty() }
    }.distinctUntilChanged()

    /**
     * DM リレー(kind:10050)を発行して自分の一覧を更新する（設定画面。丸ごと置き換え）。
     * [#478] 直前に取り直し、取れない・操作した時点の版より新しい版があるときは発行しない。戻り値=発行できたか。
     */
    suspend fun publishDmRelays(urls: List<String>): Boolean {
        val me = myPubkey ?: return false
        val basedOnAt = dmRelaysAtByAuthor[me] ?: 0L
        val r = refreshOwn(10050) { dmRelaysAtByAuthor[me] ?: 0L } as? OwnRefetch.Result.Reached ?: return false
        if (OwnRefetch.isStale(r.latest, basedOnAt)) { ownListErrors.tryEmit(OwnListError.STALE); return false }
        return runCatching { publishDmRelaysNow(urls); true }.getOrElse { if (it is CancellationException) throw it; false }
    }

    private suspend fun publishDmRelaysNow(urls: List<String>) {
        val clean = urls.map { normalizeRelayUrl(it) }.filter { it.startsWith("wss://") || it.startsWith("ws://") }.distinct()
        val tags = clean.map { listOf("relay", it) }
        val signed = publishSigned(UnsignedEvent(kind = 10050, content = "", tags = tags))
        myPubkey?.let {
            dmRelaysAtByAuthor[it] = signed.createdAt
            dmRelaysByAuthor.value = dmRelaysByAuthor.value + (it to clean)
        }
    }

    /** 指定ユーザーの kind:0 を通常＋インデクサから取得（DM 画面表示時など、確実に欲しい場面用）。 */
    fun fetchProfilesNow(pubkeys: List<String>) {
        pubkeys.filter { it.isNotBlank() }.forEach { requestProfile(it) }
        requestProfileFromIndexers(pubkeys)
    }

    /**
     * DM 会話一覧（相手ごとに最新1件）。null = まだ読み込んでいない（空と区別する）。
     *
     * DM 画面・Deck の DM カラム・レールのバッジが同時に購読するので、通知フィードと同じく
     * 共有の StateFlow にする（[feedSharing]）。以前は呼び出しごとに Flow を作っており、
     * DB クエリと相手ごとの集計が購読者の数だけ、プロフィール更新のたびに走っていた。
     */
    private val dmConversationsCache: StateFlow<List<DmConversation>?> by lazy {
        buildDmConversations().stateIn(scope, feedSharing, null)
    }
    fun dmConversationsFlow(): StateFlow<List<DmConversation>?> = dmConversationsCache

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun buildDmConversations(): Flow<List<DmConversation>> = myPubkeyFlow.flatMapLatest { me ->
        if (me == null) flowOf(emptyList())
        else combine(
            q.dmAllForMe(me).asFlow().mapToList(Dispatchers.Default), profilesFlow, dmSeenByPeer, dmLastSeen,
            combine(mutedUsersFlow(), follows, muteFilterState) { blocked, follows, mute ->
                Triple(blocked, follows.toSet(), MuteMatcher.from(mute))
            },
        ) { allRows, profiles, seenByPeer, firstSeen, (blocked, followSet, matcher) ->
            // [#971] ミュートワードに当たる相手の DM は無かったものとして扱う（一覧・未読・通知のどれにも出さない。
            // 全部当たった会話は一覧から消える）。自分が送った DM は対象外。
            val rows = allRows.filter { r -> r.pubkey == me || !matcher.mutedDmText(r.content) }
            val byPk = profiles.associateBy { it.pubkey }
            // [#970] 自分が送ったことのある相手（宛先の先頭の p。下の会話の相手と同じ決め方）。
            val sentTo = rows.mapNotNullTo(HashSet()) { r ->
                if (r.pubkey == me) parseTags(r.tags_json).firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1) else null
            }
            // [#416] 相手ごとの未読数（相手の発言のうち、その会話の既読基準より新しいもの）。
            val unreadByPeer = rows
                .filter { r -> r.pubkey != me && r.created_at > dmSeenOf(r.pubkey, seenByPeer, firstSeen) }
                .groupingBy { it.pubkey }.eachCount()
            // [#419] 相手の最新発言の時刻（rows は新しい順なので最初に出てきたもの）。
            val lastIncomingByPeer = HashMap<String, Long>()
            rows.forEach { r -> if (r.pubkey != me) lastIncomingByPeer.getOrPut(r.pubkey) { r.created_at } }
            val seen = LinkedHashSet<String>()
            rows.mapNotNull { row ->
                val other = if (row.pubkey == me)
                    parseTags(row.tags_json).firstOrNull { it.size >= 2 && it[0] == "p" }?.get(1)
                else row.pubkey
                if (other == null || !seen.add(other)) return@mapNotNull null
                if (other in blocked) return@mapNotNull null   // [#951] ブロックした相手の会話は出さない（未読数にも数えない）
                val p = byPk[other]
                DmConversation(
                    pubkey = other,
                    name = p?.name?.takeIf { it.isNotBlank() } ?: other.take(10),
                    handle = p?.handle.orEmpty(),
                    lastMessage = row.content,
                    pictureUrl = p?.picture_url,
                    unread = unreadByPeer[other] ?: 0,
                    lastIncomingAt = lastIncomingByPeer[other] ?: 0L,
                    // [#970] フォローしている・自分が送ったことがある・自分宛てのメモなら「フォロー中」。
                    // それ以外（フォローしていない人から届いただけ）は「その他」（Web の dm と同じ規則）。
                    accepted = other in followSet || other in sentTo || other == me,
                )
            }
        }.flowOn(Dispatchers.Default)
    }

    /** 指定相手との DM メッセージ（時系列昇順・連投まとめ）。 */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun dmMessagesFlow(peer: String): Flow<List<ChannelMessage>> = myPubkeyFlow.flatMapLatest { me ->
        if (me == null) flowOf(emptyList())
        else combine(
            q.dmMessagesWith(me, peer).asFlow().mapToList(Dispatchers.Default), profilesFlow, unsentIdsFlow, muteFilterState,
        ) { allRows, profiles, unsent, mute ->
            // [#971] ミュートワードに当たる相手の DM は出さない（会話の一覧と同じ規則）。
            val matcher = MuteMatcher.from(mute)
            val rows = allRows.filter { r -> r.pubkey == me || !matcher.mutedDmText(r.content) }
            val byPk = profiles.associateBy { it.pubkey }
            rows.mapIndexed { i, row ->
                val prev = rows.getOrNull(i - 1)
                val prof = byPk[row.pubkey]
                ChannelMessage(
                    event = NostrEvent(row.id, row.pubkey, 14, row.created_at, row.content, parseTags(row.tags_json), row.sig),
                    author = Profile(
                        row.pubkey, prof?.name?.takeIf { it.isNotBlank() } ?: row.pubkey.take(10),
                        prof?.handle ?: "", prof?.picture_url, lud16 = prof?.lud16,
                    ).nick(),
                    isMine = row.pubkey == me,
                    continuation = prev != null && prev.pubkey == row.pubkey && row.created_at - prev.created_at < 300,
                    unsent = row.id in unsent,   // [#423] 相手宛の wrap の受理を確認できていない
                )
            }
        }.flowOn(Dispatchers.Default)
    }

    /**
     * [M11] 画像をアップロードして表示用 URL を返す。
     * 有効なメディアサーバを順に試し、最初に成功した URL を返す。全滅なら null。
     * [#685] noTransform = true は NIP-96 の no_transform を送り、サーバ側の再変換を断る
     * （端末でトランスコード済みの動画用。nostrcheck.me は再変換で動画を 640x480 に潰していた）。
     * [#872] [server] を渡すと、その送信先だけに送る（投稿画面で一時的に選んだ送信先。無効にしてあっても使う）。
     */
    suspend fun uploadImage(
        bytes: ByteArray,
        mime: String,
        filename: String = "image",
        noTransform: Boolean = false,
        server: String? = null,
    ): String? =
        withContext(Dispatchers.Default) {
            // [#1105] 送る直前に、取り除けるメタデータ（撮影場所など）を必ず落とす。画面側の加工を通らずに来たもの
            // （プロフィールのアイコン・圧縮が終わる前に送った添付・動画）も、ここで止める。
            val payload = app.nostrdeck.model.UploadSanitizer.clean(bytes, mime)
            val targets = if (server != null) listOfNotNull(q.mediaServerByUrl(server).executeAsOneOrNull())
            else q.enabledMediaServers().executeAsList()
            for (s in targets) {
                val url = runCatching {
                    uploadToServer(s.url, UploadProtocol.of(s.protocol), payload, mime, filename, noTransform)
                }.getOrNull()
                if (!url.isNullOrBlank()) return@withContext url
            }
            null
        }

    /**
     * [M11] NIP-96 サーバへ1ファイルをアップロードする。
     *  1. `<server>/.well-known/nostr/nip96.json` を引いて api_url を解決（失敗時は既定パス）。
     *  2. api_url へ multipart/form-data（part 名 `file`）を POST。Authorization は NIP-98。
     *  3. レスポンス JSON から URL を抽出（nip94_event.tags の "url" / トップレベル "url"）。
     *  4. [#894] 202 / processing_url なら処理が終わるまで待ち、最終 URL が実際に配られているか確かめる（[Nip96Upload]）。
     *     以前はステータスも processing_url も見ずに URL を返していたため、nostrcheck.me の変換が終わる前に投稿が流れ、
     *     受け取った側で「FILE NOT FOUND」のバナーになっていた。
     */
    private suspend fun uploadToServer(
        server: String,
        protocol: UploadProtocol,
        bytes: ByteArray,
        mime: String,
        filename: String,
        noTransform: Boolean,
    ): String? {
        if (protocol == UploadProtocol.BLOSSOM) return uploadToBlossom(server, bytes, mime, filename)
        val base = server.trim().trimEnd('/')
        val apiUrl = discoverApiUrl(base) ?: "$base/api/v1/media"
        val parts = formData {
            if (noTransform) append("no_transform", "true")
            append(
                "file", bytes,
                Headers.build {
                    append(HttpHeaders.ContentType, mime)
                    append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                },
            )
        }
        val resp = uploadHttp.post(apiUrl) {
            header(HttpHeaders.Authorization, nip98Header(apiUrl, "POST"))
            setBody(MultiPartFormDataContent(parts))
        }
        val url = when (val first = Nip96Upload.parseUpload(resp.status.value, resp.bodyAsText())) {
            is Nip96Upload.Outcome.Done -> first.url
            is Nip96Upload.Outcome.Processing -> awaitProcessing(first.processingUrl, apiUrl) ?: return null
            is Nip96Upload.Outcome.Failed -> {
                println("Nostrism NIP-96 upload rejected by $server: ${resp.status.value} ${first.message}")
                return null
            }
            Nip96Upload.Outcome.Pending -> return null
        }
        awaitAvailable(url, mime)
        return url
    }

    /**
     * [#894] NIP-96 の遅延処理。processing_url を 1 秒おきに最大 15 秒ポーリングし、処理が終わった応答の URL を返す
     * （最初の応答の URL と変わることがある）。失敗・時間切れは null（次のサーバーへ）。
     * 同じオリジンのときだけ NIP-98 を付ける（別のサーバーに署名を渡さない。eHagaki と同じ）。
     */
    private suspend fun awaitProcessing(processingUrl: String, apiUrl: String): String? {
        var waited = 0L
        while (true) {
            val outcome = try {
                val r = uploadHttp.get(processingUrl) {
                    if (Nip96Upload.sameOrigin(processingUrl, apiUrl)) header(HttpHeaders.Authorization, nip98Header(processingUrl, "GET"))
                }
                Nip96Upload.parsePoll(r.status.value, r.bodyAsText())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                Nip96Upload.Outcome.Pending   // 一時的な通信エラーは待つ側に倒す
            }
            when (outcome) {
                is Nip96Upload.Outcome.Done -> return outcome.url
                is Nip96Upload.Outcome.Failed -> {
                    println("Nostrism NIP-96 processing failed at $processingUrl: ${outcome.message}")
                    return null
                }
                else -> Unit
            }
            if (waited >= Nip96Upload.PROCESSING_MAX_MS) {
                println("Nostrism NIP-96 processing still not done after ${waited}ms: $processingUrl")
                return null
            }
            delay(Nip96Upload.POLL_INTERVAL_MS)
            waited += Nip96Upload.POLL_INTERVAL_MS
        }
    }

    /**
     * [#894] 最終 URL が実際に配られているか HEAD で確かめ、まだなら 1 秒おきに最大 15 秒待つ。
     * nostrcheck は処理中も 200 + image/webp で「FILE NOT FOUND」のバナーを返すので、X-Reason と Content-Type を見る。
     * 判断できないサーバー（HEAD を受けない等）と時間切れはそのまま通す（サーバーは成功と言っている）。
     */
    private suspend fun awaitAvailable(url: String, mime: String) {
        var waited = 0L
        while (true) {
            val a = try {
                val r = uploadHttp.head(url)
                Nip96Upload.availability(r.status.value, r.headers[HttpHeaders.ContentType], r.headers["X-Reason"], mime)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                Nip96Upload.Availability.INCONCLUSIVE
            }
            if (a != Nip96Upload.Availability.UNAVAILABLE) return
            if (waited >= Nip96Upload.AVAILABILITY_MAX_MS) {
                println("Nostrism NIP-96: $url is still not served after ${waited}ms; using it anyway")
                return
            }
            delay(Nip96Upload.POLL_INTERVAL_MS)
            waited += Nip96Upload.POLL_INTERVAL_MS
        }
    }

    /**
     * [#872] Blossom（BUD-02）へ 1 ファイルを送る。本文をそのまま `<server>/upload` へ PUT し、
     * kind:24242（t=upload・x=sha256・expiration）で認証する（[Blossom]。eHagaki と同じ形）。
     * 返ってきた記述子の sha256 と size が送ったものと一致するときだけ url を返す。
     * Blossom はサーバーで作り直さないので、no_transform は無い（送った動画がそのまま配られる）。
     */
    private suspend fun uploadToBlossom(server: String, bytes: ByteArray, mime: String, filename: String): String? {
        val sha = Blossom.sha256Hex(bytes)
        val signed = SignerProvider.current().sign(Blossom.uploadAuth(sha, filename, currentUnixTime()))
        val auth = Blossom.authorizationHeader(eventToJson(signed).encodeToByteArray().encodeBase64())
        val resp = uploadHttp.put(Blossom.uploadUrl(server)) {
            header(HttpHeaders.Authorization, auth)
            setBody(ByteArrayContent(bytes, runCatching { ContentType.parse(mime) }.getOrDefault(ContentType.Application.OctetStream)))
        }
        if (!resp.status.isSuccess()) {
            println("Nostrism Blossom upload rejected by $server: ${resp.status.value} ${resp.headers["X-Reason"].orEmpty()}")
            return null
        }
        val descriptor = Blossom.parseDescriptor(resp.bodyAsText()) ?: return null
        if (!Blossom.matches(descriptor, sha, bytes.size.toLong())) return null
        awaitAvailable(descriptor.url, mime)   // [#894] 配られるまで待つ（nostrcheck の CDN も同じバナーを返す）
        return descriptor.url
    }

    /** [M11] NIP-96 ディスカバリ。api_url（絶対/相対）を返す。失敗時 null。 */
    private suspend fun discoverApiUrl(base: String): String? = runCatching {
        val body = uploadHttp.get("$base/.well-known/nostr/nip96.json").bodyAsText()
        val api = json.parseToJsonElement(body).jsonObject["api_url"]?.jsonPrimitive?.contentOrNull
        when {
            api.isNullOrBlank() -> null
            api.startsWith("http") -> api
            else -> base + (if (api.startsWith("/")) api else "/$api")
        }
    }.getOrNull()

    /**
     * [M11] NIP-98 Authorization ヘッダ値（"Nostr <base64(署名済み kind:27235)>"）。
     * content="", tags=[["u",url],["method",method]] の kind:27235 を署名し JSON を base64 化。
     */
    private suspend fun nip98Header(url: String, method: String): String {
        val signed = SignerProvider.current().sign(
            UnsignedEvent(kind = 27235, content = "", tags = listOf(listOf("u", url), listOf("method", method))),
        )
        return "Nostr " + eventToJson(signed).encodeToByteArray().encodeBase64()
    }

    /** [M11] 署名済みイベントを NIP-01 の単体イベント JSON 文字列にする。 */
    private fun eventToJson(e: NostrEvent): String = buildJsonObject {
        put("id", e.id)
        put("pubkey", e.pubkey)
        put("created_at", e.createdAt)
        put("kind", e.kind)
        putJsonArray("tags") { e.tags.forEach { tag -> add(buildJsonArray { tag.forEach { add(it) } }) } }
        put("content", e.content)
        put("sig", e.sig)
    }.toString()

    // [#374] SettingsSync（ホワイトリスト定義）と単体テストから KV キー定数を参照するため internal。
    internal companion object {
        // [M8-repost] "q"=NIP-18 引用参照を索引。
        // [#380] "E"/"A"=NIP-22 コメントのルート参照（スレッド/記事コメント欄のローカル検索用）。
        val TAG_KEYS = setOf("t", "e", "p", "q", "E", "A")

        /**
         * [#389] kind 別にタグ索引を絞る。NIP-51 セット（30000/30003）の `p` はメンバー列挙で
         * 数百件になり得るうえ「この人を含むリスト」の逆引きは使っていないので索引しない。
         * 30003 の `e` は件数が少なく、将来「誰がブックマークしたか」に使えるので残す。
         */
        fun indexableTagKeys(kind: Int): Set<String> = when (kind) {
            30000, 30003 -> TAG_KEYS - "p"
            // [#393] ピン留め(30015)の t は一覧そのもので、「このタグをピン留めした人」の逆引きは使わない。
            30015 -> TAG_KEYS - "t"
            // [#969] DM（復号した中身）は受け取った tags をそのまま保存する。索引は振り分け（相手・返信元）に
            // 使う p / e だけにして、中身の t などで公開のカラム（ハッシュタグ等）に出さない。
            14 -> setOf("p", "e")
            else -> TAG_KEYS
        }

        /** [M11] 既定のメディアサーバ(NIP-96)。start() で insert-if-absent して投入する。 */
        val DEFAULT_MEDIA_SERVERS = listOf("https://nostrcheck.me", "https://nostr.build")

        /** 引用/返信ヒント + インデクサで一時接続するリレーの上限（接続数の暴発防止）。 */
        const val HINT_RELAY_CAP = 16
        /** [#1084] ヒントのリレーへの取得 REQ 1 本あたりの id の数。 */
        const val HINT_FETCH_CHUNK = 100
        /** [#1084] ヒントのリレーへの取得 REQ を開けておく時間の既定（[hintFetchOpenMs]）。 */
        const val HINT_FETCH_OPEN_MS = 10_000L

        /** [#1024] Yo の対象（相手の kind:0）を取りに行くとき、相手の書き込みリレーから足す本数の上限。 */
        const val YO_AUTHOR_RELAYS = 3

        /** [#411] 受信元リレーの記録（event id / 著者）を保持する上限。画面に出ている分が入れば足りる。 */
        const val SEEN_ON_CAP = 4096

        /** [#386] メモリに保持する他人の NIP-65 リレーリストの著者数上限。 */
        const val NIP65_PREFS_AUTHOR_CAP = 128

        /** 取り込みループが1トランザクションでまとめる最大イベント数。 */
        const val INGEST_BATCH = 400

        /**
         * kind:0/10002 を確実に引くためのインデクサ系リレー。DM相手のアイコン/名前が
         * 接続中リレーに無い場合の取りこぼし対策として一時接続して問い合わせる。
         */
        val INDEXER_RELAYS = listOf(
            "wss://purplepag.es",
            "wss://relay.nostr.band",
            "wss://relay.damus.io",
            "wss://relay.primal.net",
        )

        /**
         * [#8/#23] NIP-50 検索対応リレー。検索カラムはここへ問い合わせる（接続中リレーが未対応でも動くように）。
         * 到達性のばらつきに備えて複数へ投げ、どれか通れば結果が出るようにする。
         */
        val SEARCH_RELAYS = listOf(
            "wss://relay.nostr.band",
            "wss://relay.noswhere.sh",
            "wss://search.nos.today",
        )
        /** [#955] カラムの 1 回の取得で各リレーに頼む件数（最初の取得・遡りとも）。 */
        const val COLUMN_FETCH_LIMIT = 100
        /**
         * [#1065] プロフィール（投稿 + リポスト）の表示件数。最初は 150（300 だとスクロール中の全件再構築でカクつく [#134]）、
         * 遡るたびに [AUTHOR_ROWS_STEP] ずつ広げ、[AUTHOR_ROWS_MAX] で止める。
         */
        const val AUTHOR_ROWS_INITIAL = 150
        const val AUTHOR_ROWS_STEP = 100
        const val AUTHOR_ROWS_MAX = 1_500
        /** [#1065] 書き込み先リレーへの最初の取得を「取得中」として待つ上限。 */
        const val OUTBOX_FETCH_WAIT_MS = 8_000L
        /** [#1036] 言語で絞るカラムの表示件数（recentNotes の窓と同じ）。 */
        const val LANG_ROWS = 300L
        /** [#955] 遡りの要求で、リレーの返事（EOSE）を待つ時間。過ぎたら閉じて、何も返さなかったリレーは下限の計算から外す。 */
        const val OLDER_TIMEOUT_MS = 6_000L
        /** フォロー中カラムで取る種類: 本文・リポスト・削除・コメント（NIP-22）・パブリックチャットの発言。 */
        val FOLLOWING_KINDS = listOf(1, 6, 16, 5, 1111, 42)
        // [#210] 検索の取得上限。ローカル LIKE 表示（feedBySearch, LIMIT 300）に十分載るよう多めに取る。
        const val SEARCH_FETCH_LIMIT = 300
        // [#358] バックグラウンドでリレーを一時停止するまでの猶予（5分）。
        const val BG_PAUSE_DELAY_MS = 5 * 60 * 1000L
        /** [#887] kind:22242 の OK を待つ上限。過ぎたら OK を返さないリレーとみなして購読だけ張り直す。 */
        const val AUTH_OK_TIMEOUT_MS = 10_000L
        // [#368] OGP の DB キャッシュ TTL（秒）。成功は7日、失敗は1日で取り直す。
        const val OGP_TTL_OK_SEC = 7L * 24 * 3600
        const val OGP_TTL_NG_SEC = 24L * 3600
        // [#368] 起動時に消す古い OGP キャッシュのしきい値（14日）。
        const val OGP_PURGE_SEC = 14L * 24 * 3600
        // [#259] キーワード検索のローカル読み出し上限。1条件あたり / 合成後の総数。
        const val SEARCH_ROWS_PER_QUERY = 300L
        const val SEARCH_ROWS_TOTAL = 300

        /** NIP-28 チャンネル一覧の取得元（運用中のインデクサ。latest 順・上限つきを返す）。 */
        const val CHANNELS_ENDPOINT = "https://thread.nchan.vip/channels"

        /** NIP-89 client タグに載せるアプリ名。 */
        const val CLIENT_NAME = "Nostrism"

        /** [#137] OGP 取得時に名乗るブラウザ風 UA（Amazon 等のボット拒否を避ける）。 */
        /** NIP-05（nostr.json）・LNURL のメタの応答として読む大きさの上限。 */
        const val NIP05_MAX_BYTES = 4_000_000   // 全員分を 1 つの nostr.json で返すサイトがある
        const val LNURL_MAX_BYTES = 512_000     // metadata に画像（base64）を入れるサービスがある
        const val OGP_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Safari/605.1.15"

        /**
         * X（x.com / twitter.com）のページの OGP を取るときの UA。X はブラウザの UA には OGP の無いページを返し、
         * リンクのプレビュー用のクローラーにだけ OGP を返す（2026-12 に確認。独自の名前の UA では返らない）。
         */
        const val X_PREVIEW_UA = "Twitterbot/1.0"

        /** OGP を取りに行くときの UA。X のページだけ [X_PREVIEW_UA]、ほかは [OGP_UA]。 */
        fun ogpUserAgentFor(url: String): String = if (XPosts.isXUrl(url)) X_PREVIEW_UA else OGP_UA

        /** [#137] Amazon の商品 URL か（画像フォールバックの対象判定）。 */
        fun isAmazonUrl(url: String): Boolean =
            Regex("""^https?://(www\.)?amazon\.[a-z.]+/""", RegexOption.IGNORE_CASE).containsMatchIn(url) ||
                Regex("""^https?://amzn\.(to|asia)/""", RegexOption.IGNORE_CASE).containsMatchIn(url)
        /** client タグを付与する公開コンテンツ kind（投稿/リポスト/リアクション/パブリックチャット/
         *  NIP-22 コメント[#380]）。 */
        val CLIENT_TAG_KINDS = setOf(1, 6, 16, 7, 42, 1111)

        /** カラム別「ミュートを表示」設定の KV キー接頭辞（app_setting）。 */
        const val REVEAL_MUTED_PREFIX = "col_reveal_muted:"

        /** フォロー中カラム別「自分への反応を隠す」設定の KV キー接頭辞。 */
        const val HIDE_SELF_NOTICES_PREFIX = "col_hide_self_notices:"

        /** [#970] DM カラム別「フォローしていない人の DM も出す」設定の KV キー接頭辞。 */
        const val DM_SHOW_OTHERS_PREFIX = "col_dm_show_others:"
        /** [#1067] 通知カラム別「フォロー中のみ」（"1"/"0"）。 */
        const val NOTIF_FOLLOWING_ONLY_PREFIX = "col_notif_following_only:"
        /** [#1067] 下タブの通知画面（カラムではない）の「フォロー中のみ」の置き場所の id。 */
        const val NOTIFICATIONS_SCREEN_ID = "notifications"

        /** [M18] フォロー中カラム別「非表示にする通知系カテゴリ」の KV キー接頭辞（カンマ区切り）。 */
        const val FEED_CAT_HIDDEN_PREFIX = "col_feedcat_hidden:"

        /** [#10] カラム別の幅（"S"/"M"/"L"）の KV キー接頭辞。 */
        const val COL_WIDTH_PREFIX = "col_width:"

        /** [#772] ステータスカラム別の「表示」（"all" / "music" / "general"）の KV キー接頭辞。同期しない。 */
        const val COL_STATUS_TYPE_PREFIX = "col_status_type:"

        /** [#27] 検索履歴（改行区切り・新しい順）の KV キー。 */
        const val SEARCH_HISTORY = "search_history"

        /** [#953] 自分の鍵に結びついた購読（[start] / [reloadForNewIdentity] で張るもの）。アカウント削除で閉じる。 */
        val IDENTITY_SUBS = listOf(
            "contacts", "pinnedlist", "bookmarklist", "dmrelays", "dm_inbox", "dm4_in", "dm4_out", "myreactions",
            "dm_inbox_relays", "dm4_relays",
        )

        /** [#951] まだミュートリストに保存できていないブロック（pubkey の改行区切り）の KV キー。 */
        const val BLOCK_PENDING_KEY = "block_pending"
        /**
         * [#965] ブロックが公開になった規約の版（[#963]）。これより前の版に同意した端末の保存待ちは、非公開（ミュート）で保存する。
         * 版は日付（yyyy-MM-dd）なので、文字列の大小で前後を比べられる。
         */
        const val BLOCK_PUBLIC_TERMS_VERSION = "2026-10-31"

        /** [#965] rc3 までの版が残した保存待ちのブロック（非公開で保存する。pubkey の改行区切り）の KV キー。 */
        const val MUTE_PENDING_LEGACY_KEY = "mute_pending_legacy"
        /** 相手の DM リレー（kind:10050）を引くときに返事を待つ時間の既定（[dmRelaysFetchWaitMs]）。 */
        const val DM_RELAYS_FETCH_WAIT_MS = 2_500L
        const val MODERATION_RETRY_FIRST_MS = 15_000L
        const val MODERATION_RETRY_INTERVAL_MS = 60_000L
        /** [#951] 開発者のリレーに届いていない通報（"id\t送る JSON" の改行区切り）の KV キー。[#961] もう使わず、起動時に消す。 */
        const val DEVELOPER_OUTBOX_KEY = "developer_outbox"

        /** [#951] 同意した利用規約の版の KV キー。規約を変えて同意を取り直すときは [TERMS_VERSION] を上げる。 */
        const val TERMS_ACCEPTED_KEY = "terms_accepted_version"
        // [#963] ブロックが公開になった版（2026-10-31）。[#961] ブロックで公開の通報を出さず、通報とブロックは
        // 開発者に暗号化した DM で届く版（2026-11-05）。前の版の同意は取り直す。
        const val TERMS_VERSION = "2026-11-05"

        /** [#13] 投稿の下書き（未送信テキスト）の KV キー。 */
        const val COMPOSE_DRAFT = "compose_draft"
        const val COMPOSE_THREAD_DRAFT = "compose_thread_draft"   // [#316] 連投で積んだセグメント
        const val COMPOSE_CONTEXT_DRAFT = "compose_context_draft"   // [#1137] 返信・引用の下書き（相手の id 付き）

        /** リンク埋め込み設定の KV キー接頭辞。 */
        const val EMBED_PREFIX = "embed:"
        const val TEXT_SCALE_KEY = "ui:text_scale"   // [#appearance] 文字サイズ（s/m/l）
        const val ZAP_WALLET_KEY = "zap:wallet"   // [#993] Zap の請求書を開くウォレット（ZapWallet.id。[#1011] "ask" は毎回選ぶ）
        const val UI_SCALE_KEY = "ui:ui_scale"
        const val BOLD_TEXT_KEY = "appearance_bold_text"   // [#327]       // [#appearance] 表示サイズ（s/m/l）
        const val DEVELOPER_MODE_KEY = "developer_mode"   // [#351]
        const val YO_STYLE_KEY = "ui:yo_style"   // [#1024] Yo の通知の見た目（block/color）
        const val STATUS_BUTTON_PLACE_KEY = "ui:status_button_place"   // [#1044] ステータスの更新の入口（button/menu）
        const val SINGLE_COLUMN_NAV_KEY = "ui:single_column_nav"   // [#1057] シングルカラムのナビゲーションの置き場所
        const val YO_EMOJI_URL_KEY = "ui:yo_emoji_url"   // [#1024] Yo に付ける絵文字の画像の URL
        const val NYAN_MODE_KEY = "ui:nyan_mode"   // [#378] にゃにゃにゃウイルス（off/self/all）
        const val TIME_DISPLAY_KEY = "ui:time_display"   // [#930] 時刻の表示（relative/absolute/absolute_seconds）
        const val HIDDEN_CHATS_KEY = "feed:hidden_chats"   // [#1061] フォロー中に出さないパブリックチャット（端末ごと）
        const val NOSTRCONNECT_RELAY_KEY = "nip46:relay"   // [#886] nostrconnect:// の中継リレー（wss:// の URL）
        const val TTS_VOICE_KEY = "tts:voice"   // [#948] 読み上げの声（marine/hashiro/kai/kikka）
        const val TTS_TONE_KEY = "tts:tone"     // [#1008] 読み上げのトーン（neutral/happy/sad/angry/apologetic）
        const val TTS_SPEED_KEY = "tts:speed"   // [#1008] 読み上げの速さ（10 分の 1 倍。5〜15）
        const val TTS_PITCH_KEY = "tts:pitch"   // [#1008] 読み上げの高さ（半音。−6〜+12）
        const val DENSITY_KEY = "ui:density"       // [#675] 廃人モード（normal/dense）
        const val KANSAI_MODE_KEY = "ui:kansai_mode" // [#710] うにゅうと握手（on/off）
        const val NOTE_ACCENT_STYLE_KEY = "ui:note_accent"  // [#256][#257] 種別の視覚表示（none/line/bg）
        const val THEME_CUSTOM_BG = "ui:theme_custom_bg"         // [#258] カスタムテーマ 背景色
        const val THEME_CUSTOM_TEXT = "ui:theme_custom_text"     // [#258] カスタムテーマ 文字色
        const val THEME_CUSTOM_ACCENT = "ui:theme_custom_accent" // [#258] カスタムテーマ アクセント
        const val IMG_LOW_DIM_KEY = "media:img_low_dim"   // [#247] 画像圧縮「低」長辺px
        const val IMG_MID_DIM_KEY = "media:img_mid_dim"   // [#247] 画像圧縮「中」長辺px
        const val IMG_QUALITY_KEY = "media:img_quality"   // [#247] 画像圧縮 品質%（30-100）
        const val VIDEO_LOW_H_KEY = "media:video_low_h"   // [#248] 動画圧縮「低」縦解像度p
        const val VIDEO_MID_H_KEY = "media:video_mid_h"   // [#248] 動画圧縮「中」縦解像度p
        const val THEME_MODE_KEY = "ui:theme"        // [#152] テーマ（system/light/dark）

        /** デフォルトリアクション（♡ボタンの送信内容）の KV キー。 */
        const val DEFAULT_REACTION_CONTENT = "default_reaction:content"
        const val DEFAULT_REACTION_IMAGE = "default_reaction:image"


        const val EMOJI_LIST_TAGS_KEY = "emoji_list_tags"
        const val RELAY_LIST_KEY = "relay_list_tags"   // [#1109] 反映済みの kind:10002 の生タグ + created_at（OwnListBackup）
        const val RELAY_LIST_PRUNE_KEY = "relay_list_prune_pending"   // [#1109] "1" = 次の起動で、控えた版から外れた行を消す
        const val EMOJI_SETS_KEY = "emoji_sets"   // [#1049] 参照している絵文字セット（kind:30030）の控え
        const val EMOJI_MAKER_LAST = "emoji_maker_last"   // [#834] 絵文字作成フォームの前回の設定（端末ごと・同期しない）
        const val NICKNAMES_KEY = "nicknames_tags"         // [#1040] 復号したニックネームのタグ + created_at（OwnListBackup）
        const val PUBLIC_CHATS_KEY = "public_chats_tags"   // [#421] kind:10005 の生タグ + created_at（OwnListBackup）
        const val PINNED_HASHTAGS_KEY = "pinned_hashtags"   // [#393] kind:30015(d=pinned) の t タグ順キャッシュ
        /** [#122][#374] 30078 の d タグ（このアプリのカラム構成を示す識別子）。#122 発行分と互換。 */
        const val DECK_COLUMNS_D = "app.nostrdeck:deck-columns"
        /** [#374] 30078 の d タグ（設定スナップショット）。 */
        const val SETTINGS_SYNC_D = "nostrism-settings"

        /** 自分の最新 kind:0 生JSON（プロフィール編集の未知フィールド温存・purge 耐性用）。 */
        const val MY_PROFILE_JSON = "my_profile_json"
        /** [#921] 自分の kind:0 のタグ（公開鍵ごと）。保存時に引き継ぐ。 */
        const val MY_PROFILE_TAGS = "my_profile_tags"
        /** [#932] タイムラインのリアクション数（on/off。既定 on）。 */
        const val REACTION_COUNTS_KEY = "ui:reaction_counts"
        /** [#932] 一度に数える投稿の上限（SQLite の変数の上限 999 より小さく）。 */
        const val REACTION_QUERY_MAX = 900
        /** [#932] 取りに行った id を覚えておく上限と、取り直すまでの時間（秒）。 */
        const val REACTION_REQUESTED_CAP = 3000
        const val REACTION_REFETCH_SEC = 600L
        /** [#932] 取得の要求をためる時間・1 回の REQ に入れる投稿の数・limit・同時に開く購読の数。 */
        const val REACTION_BATCH_WINDOW_MS = 500L
        const val REACTION_FETCH_CHUNK = 20
        const val REACTION_FETCH_LIMIT = 500
        const val REACTION_FETCH_PARALLEL = 2
        /** [#932] EOSE を待つ上限と、EOSE のあとほかのリレーの分を待つ時間。 */
        const val REACTION_FETCH_TIMEOUT_MS = 10_000L
        const val REACTION_EOSE_GRACE_MS = 1_500L

        /** [NIP-42] AUTH 応答ポリシーの KV キー（"off"/"dm"/"always"）。 */
        const val AUTH_POLICY = "nip42_auth_policy"

        /** [#9] 通知/DM の最終閲覧時刻（未読件数算出用）の KV キー。 */
        const val DM_LAST_SEEN = "dm_last_seen"

        /** [#416] 会話ごとの既読基準時刻（`dm_seen:<pubkey>` = unix 秒）。 */
        const val DM_SEEN_PREFIX = "dm_seen:"
        const val LAST_ACCOUNT_KEY = "last_account_pubkey"   // [#1102] 最後にログインしていた公開鍵（端末内の状態の持ち主）
    }
}
