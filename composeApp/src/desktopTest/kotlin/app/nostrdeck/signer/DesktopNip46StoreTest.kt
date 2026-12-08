package app.nostrdeck.signer

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * [#1116] NIP-46 セッションの Desktop 保存のラウンドトリップ。macOS では実 Keychain を使うが、
 * 専用の service / account 名で隔離し、終了時に必ず消す（[MacKeychainKeyVaultTest] と同じ）。
 */
class DesktopNip46StoreTest {
    @Test
    fun a_saved_session_is_read_back_and_cleared() {
        val dir = File.createTempFile("nip46-store", "").apply { delete(); mkdirs(); deleteOnExit() }
        val store = DesktopNip46Store(dir, service = "net.shino3.nostrism.test.nip46", account = "nip46-session-test")
        store.clear()
        try {
            assertNull(store.load())
            // セッションは JSON（引用符・コロン・URL を含む）。そのまま読み戻せること
            val session = """{"secret":"${"ab".repeat(32)}","remote":"${"cd".repeat(32)}","relays":["wss://relay.example/?a=1&b=2"],"user":"${"ef".repeat(32)}"}"""
            store.save(session)
            assertEquals(session, store.load())
            // 上書き
            val next = session.replace("relay.example", "other.example")
            store.save(next)
            assertEquals(next, store.load())
        } finally {
            store.clear()
        }
        assertNull(store.load())
    }
}
