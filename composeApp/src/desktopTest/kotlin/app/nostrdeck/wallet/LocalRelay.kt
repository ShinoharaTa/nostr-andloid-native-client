package app.nostrdeck.wallet

import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.DefaultWebSocketServerSession
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.close
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * [#855] テスト内で立てる最小のリレー（NIP-01 の EVENT / REQ / CLOSE だけ）。
 * EVENT は保持して OK を返し、合う購読へ流す。REQ は保持分を流して EOSE。フィルタは kinds / authors / ids / #p / #e / limit。
 * 署名は検証しない。外部リレーに依存していたテストを、回線が無くても同じ経路で通すためのもの。
 */
class LocalRelay {
    private val json = Json { ignoreUnknownKeys = true }
    private val events = ArrayList<JsonObject>()
    private class Sub(val session: DefaultWebSocketServerSession, val id: String, val filters: List<JsonObject>)
    private val subs = ArrayList<Sub>()
    private val lock = Any()
    private var server: EmbeddedServer<*, *>? = null

    /** 受け取って保持しているイベント（受け取った順）。発行された中身をテストから確かめる。 */
    fun stored(): List<JsonObject> = synchronized(lock) { events.toList() }

    /** [#1084] 受け取った REQ（subId とフィルタ。受け取った順）。どの購読が送られてきたかをテストから確かめる。 */
    fun requests(): List<Pair<String, List<JsonObject>>> = synchronized(lock) { reqLog.toList() }
    private val reqLog = ArrayList<Pair<String, List<JsonObject>>>()

    /** [#1084] これまでに受けた接続の数と、いま開いている接続の数。 */
    val connectionCount: Int get() = synchronized(lock) { accepted }
    val openConnections: Int get() = synchronized(lock) { open }
    private var accepted = 0
    private var open = 0

    /** [#1084] 発行を通さずにイベントを置く（このリレーにだけあるイベントを作る）。 */
    fun seed(e: JsonObject) { synchronized(lock) { events += e } }

    /** [#1093] イベントを置き、合う購読へ流す（張ったままの購読に、このリレーから新しく届く形を作る）。 */
    suspend fun broadcast(e: JsonObject) {
        val targets: List<Sub>
        synchronized(lock) {
            events += e
            targets = subs.filter { sub -> sub.filters.any { matches(it, e) } }
        }
        targets.forEach { sub -> sub.session.send(Frame.Text(eventMessage(sub.id, e))) }
    }

    /** `ws://127.0.0.1:<port>`。[start] 後に決まる。 */
    var url: String = ""
        private set

    suspend fun start() {
        val s = embeddedServer(CIO, port = 0) {
            install(WebSockets)
            routing { webSocket("/") { serve(this) } }
        }
        s.start(wait = false)
        val port = s.engine.resolvedConnectors().first().port
        url = "ws://127.0.0.1:$port"
        server = s
    }

    fun stop() {
        server?.stop(gracePeriodMillis = 100, timeoutMillis = 1_000)
        server = null
    }

    /** [#1107] 開いている接続をすべて閉じる（サーバーは動かしたまま。クライアントの再接続と張り直しを確かめる）。 */
    suspend fun dropConnections() {
        val sessions = synchronized(lock) { live.toList() }
        sessions.forEach { s -> runCatching { s.close(CloseReason(CloseReason.Codes.GOING_AWAY, "test")) } }
    }
    private val live = ArrayList<DefaultWebSocketServerSession>()

    private suspend fun serve(session: DefaultWebSocketServerSession) {
        synchronized(lock) { accepted++; open++; live += session }
        try {
            for (frame in session.incoming) {
                if (frame !is Frame.Text) continue
                val arr = runCatching { json.parseToJsonElement(frame.readText()).jsonArray }.getOrNull() ?: continue
                when (arr.getOrNull(0)?.jsonPrimitive?.contentOrNull) {
                    "EVENT" -> {
                        val e = arr[1].jsonObject
                        val id = e["id"]?.jsonPrimitive?.contentOrNull ?: continue
                        val targets: List<Sub>
                        synchronized(lock) {
                            events += e
                            targets = subs.filter { sub -> sub.filters.any { matches(it, e) } }
                        }
                        session.send(Frame.Text("""["OK","$id",true,""]"""))
                        targets.forEach { sub -> sub.session.send(Frame.Text(eventMessage(sub.id, e))) }
                    }
                    "REQ" -> {
                        val subId = arr[1].jsonPrimitive.content
                        val filters = arr.drop(2).map { it.jsonObject }
                        val stored: List<JsonObject>
                        synchronized(lock) {
                            reqLog += subId to filters
                            subs.removeAll { it.session === session && it.id == subId }
                            subs += Sub(session, subId, filters)
                            stored = events.filter { e -> filters.any { matches(it, e) } }
                        }
                        stored.forEach { session.send(Frame.Text(eventMessage(subId, it))) }
                        // [#1101] 頼まれていないイベントを、頼まれた購読の id を付けて送る（行儀の悪いリレーの再現）
                        unsolicited.forEach { session.send(Frame.Text(eventMessage(subId, it))) }
                        session.send(Frame.Text("""["EOSE","$subId"]"""))
                    }
                    "CLOSE" -> {
                        val subId = arr[1].jsonPrimitive.content
                        synchronized(lock) { subs.removeAll { it.session === session && it.id == subId } }
                    }
                }
            }
        } finally {
            synchronized(lock) { open--; live -= session; subs.removeAll { it.session === session } }
        }
    }

    private fun eventMessage(subId: String, e: JsonObject): String = """["EVENT","$subId",$e]"""

    /** [#1101] REQ のたびに、フィルタに関係なく送りつけるイベント（頼んでいないものを送ってくるリレー）。 */
    @Volatile var unsolicited: List<JsonObject> = emptyList()

    private fun matches(f: JsonObject, e: JsonObject): Boolean {
        fun strings(key: String): List<String>? = (f[key] as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull }
        val kind = e["kind"]?.jsonPrimitive?.contentOrNull?.toIntOrNull()
        strings("kinds")?.let { ks -> if (kind == null || kind.toString() !in ks) return false }
        strings("authors")?.let { if (e["pubkey"]?.jsonPrimitive?.contentOrNull !in it) return false }
        strings("ids")?.let { if (e["id"]?.jsonPrimitive?.contentOrNull !in it) return false }
        // [#1107] since（再接続の張り直しで、受け取り済みのものが返らないことを確かめる）
        f["since"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let { since ->
            val at = e["created_at"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: return false
            if (at < since) return false
        }
        val tags = (e["tags"] as? JsonArray)?.mapNotNull { t -> (t as? JsonArray)?.mapNotNull { it.jsonPrimitive.contentOrNull } }.orEmpty()
        for (name in listOf("p", "e")) {
            strings("#$name")?.let { wanted ->
                if (tags.none { it.size >= 2 && it[0] == name && it[1] in wanted }) return false
            }
        }
        return true
    }
}
