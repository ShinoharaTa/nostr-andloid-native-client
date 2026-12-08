package app.nostrdeck.signer

import app.nostrdeck.wallet.DesktopNwcStore
import java.io.File

/**
 * [#1116] NIP-46 セッション（クライアント鍵を含む）の Desktop 保存。ウォレット接続の保存（[DesktopNwcStore]）と同じ方式:
 * macOS は Keychain（`security` CLI。値は hex にして渡す）、それ以外は平文ファイル（`<appDir>/nip46.session`）。
 * 保存に失敗しても例外は投げない（接続の途中で呼ばれるので、投げると署名者だけ切り替わった中途半端な状態になる）。
 * 保存できなかったセッションは、今回の起動のあいだだけ使える。
 */
class DesktopNip46Store(
    appDir: File,
    service: String = "net.shino3.nostrism.nip46",
    account: String = "nip46-session",
) : Nip46Store {
    private val store = DesktopNwcStore(appDir, service = service, account = account, fallbackName = "nip46.session")

    override fun save(json: String) {
        runCatching { store.save(json) }.onFailure { println("Nostrism [#1116] NIP-46 session not saved: $it") }
    }

    override fun load(): String? = runCatching { store.load() }.getOrNull()

    override fun clear() {
        runCatching { store.clear() }
    }
}
