package app.nostrdeck.signer

import app.nostrdeck.wallet.NwcManager
import app.nostrdeck.wallet.NwcStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ログアウトで、アカウントに結び付いた接続（ウォレットを含む）が残らないこと。 */
class SessionLogoutTest {
    private class MemoryNwcStore(var uri: String?) : NwcStore {
        override fun save(uri: String) { this.uri = uri }
        override fun load(): String? = uri
        override fun clear() { uri = null }
    }

    @Test
    fun logout_disconnects_the_wallet_and_forgets_the_connection() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            // つながらないリレーを指す保存済みの接続（復元は接続の成否を待たない）。
            val store = MemoryNwcStore("nostr+walletconnect://${"a".repeat(64)}?relay=ws://127.0.0.1:9&secret=${"b".repeat(64)}")
            NwcManager.init(scope, store)
            assertTrue(NwcManager.restore())
            assertNotNull(NwcManager.stateFlow.value)
            SignerProvider.use(LocalSigner(InMemoryKeyVault().apply { importPrivateKey(ByteArray(32) { 5 }) }))
            assertTrue(SignerProvider.hasSession())

            SessionLogout.run()

            assertFalse(SignerProvider.hasSession())
            assertNull(NwcManager.stateFlow.value, "ログアウトしてもウォレットの接続が残っている")
            assertFalse(NwcManager.isConfigured)
            assertEquals(null, store.uri, "ログアウトしてもウォレットの接続文字列が保存されたまま")
        } finally {
            NwcManager.disconnect()
            scope.cancel()
        }
    }
}
