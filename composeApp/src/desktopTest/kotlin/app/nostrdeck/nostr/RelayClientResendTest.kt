package app.nostrdeck.nostr

import app.nostrdeck.wallet.LocalRelay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * [#1107] 接続と張り直しで、同じものを余分に送らない・受け取らない。
 *  - 繋がる前に張った購読の REQ は、接続時に 1 回だけ送る
 *  - 繋がっていない間に張って閉じた購読は、送らない
 *  - 自分のフォローリストのような「最新版」の購読は、再接続で受け取り済みの版を受け取り直さない
 */
class RelayClientResendTest {

    private val me = "a".repeat(64)
    private val t = 1_700_000_000L

    private fun event(id: String, kind: Int, at: Long, pubkey: String = me): JsonObject = buildJsonObject {
        put("id", id.padEnd(64, '0')); put("pubkey", pubkey); put("created_at", at); put("kind", kind)
        put("tags", JsonArray(emptyList())); put("content", "x".repeat(200)); put("sig", "0".repeat(128))
    }

    private fun List<Pair<String, List<JsonObject>>>.of(subId: String) = filter { it.first == subId }.map { it.second.single() }
    private fun JsonObject.since(): Long? = this["since"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()

    @Test
    fun requests_are_sent_once_on_connect_and_only_new_versions_are_asked_on_reconnect() = runBlocking {
        val relay = LocalRelay().apply { start() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            relay.seed(event("c1", 3, t))            // 自分のフォローリスト
            relay.seed(event("n1", 1, t + 10)); relay.seed(event("n2", 1, t + 20))

            val client = RelayClient(relay.url, scope)
            // 繋がる前に張る（起動直後の自分のリスト類・カラム、一時接続と同じ順序）。張って閉じたものもある。
            client.subscribe("contacts", Filter(kinds = listOf(3), authors = listOf(me), limit = 1))
            client.subscribe("feed", Filter(kinds = listOf(1), limit = 100))
            client.subscribe("closed-before-connect", Filter(kinds = listOf(7), limit = 10))
            client.unsubscribe("closed-before-connect")
            client.start()
            withTimeout(10_000) { client.state.first { it == RelayConnState.CONNECTED } }
            withTimeout(10_000) { while (client.trafficSnapshot().eventsIn < 3) delay(50) }
            delay(500)

            // 接続時: それぞれ 1 回だけ。閉じた購読は送らない。
            val first = relay.requests()
            assertEquals(1, first.of("contacts").size, "contacts の REQ: ${first.map { it.first }}")
            assertEquals(1, first.of("feed").size, "feed の REQ: ${first.map { it.first }}")
            assertEquals(0, first.of("closed-before-connect").size)
            assertEquals(null, first.of("contacts").single().since())

            // 繋がっている間に張った購読は、すぐ 1 回送る。
            client.subscribe("late", Filter(kinds = listOf(1), authors = listOf(me), limit = 5))
            withTimeout(5_000) { while (relay.requests().of("late").isEmpty()) delay(50) }

            // 切断 → 再接続（後退 1 秒 + ゆらぎ）。
            val before = client.trafficSnapshot()
            relay.dropConnections()
            withTimeout(15_000) { while (relay.connectionCount < 2) delay(100) }
            withTimeout(10_000) { while (relay.requests().of("feed").size < 2) delay(50) }
            delay(800)

            val second = relay.requests()
            // フォローリスト: 受け取った版（t）より新しいものだけを聞く → 同じ版は返ってこない。
            assertEquals(listOf<Long?>(null, t + 1), second.of("contacts").map { it.since() })
            // ふつうの購読: 今までどおり「最後に受けた時刻 − 60 秒」から。
            assertEquals(listOf<Long?>(null, t + 20 - 60), second.of("feed").map { it.since() })
            assertEquals(2, second.of("late").size)
            assertEquals(0, second.of("closed-before-connect").size)
            val contacts = client.trafficSnapshot().subs.single { it.subId == "contacts" }
            assertEquals(1L, contacts.events, "フォローリストは 1 回しか受け取らない")
            assertTrue(client.trafficSnapshot().eventsIn > before.eventsIn, "feed はマージンの範囲を受け取り直す")

            // 新しい版が出れば届く。
            client.publish("""["EVENT",${event("c2", 3, t + 100)}]""")
            withTimeout(5_000) { while (client.trafficSnapshot().subs.single { it.subId == "contacts" }.events < 2) delay(50) }
        } finally {
            scope.cancel()
            relay.stop()
        }
    }
}
