package app.nostrdeck.signer

import app.nostrdeck.wallet.KeychainNwcStore

/**
 * [#1116] NIP-46 セッション（クライアント鍵を含む）の iOS Keychain 保存。ウォレット接続の保存（[KeychainNwcStore]）と同じ
 * SecItem の実装を、別の service 名で使う（kSecAttrAccessibleWhenUnlockedThisDeviceOnly）。
 * 保存に失敗しても例外は投げない（接続の途中で呼ばれるので、投げると署名者だけ切り替わった中途半端な状態になる）。
 */
class KeychainNip46Store : Nip46Store {
    private val store = KeychainNwcStore(service = "app.nostrdeck.nip46", account = "session")

    override fun save(json: String) {
        runCatching { store.save(json) }.onFailure { println("Nostrism [#1116] NIP-46 session not saved: $it") }
    }

    override fun load(): String? = runCatching { store.load() }.getOrNull()

    override fun clear() {
        runCatching { store.clear() }
    }
}
