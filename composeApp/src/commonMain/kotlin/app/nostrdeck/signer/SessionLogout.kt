package app.nostrdeck.signer

import app.nostrdeck.wallet.NwcManager

/**
 * ログアウトの手順。アカウントに結び付いた永続の接続をすべて破棄してから、未ログインに戻す（次回起動もログイン画面になる）。
 *  - 外部の署名アプリ（NIP-55）・リモート署名（NIP-46）・パスキー保護のセッション
 *  - ウォレットの接続（NWC）。残すと、次にログインしたアカウントが、前のアカウントのウォレットで支払える状態になる
 *    （Web はログアウトで切断している）
 * 端末内のデータ（DB）を消すのはアカウント削除のときだけで、ここでは触らない。
 */
object SessionLogout {
    fun run() {
        ExternalSignerHost.provider?.logout()
        Nip46Manager.disconnect()
        NosskeyHost.provider?.logout()
        NwcManager.disconnect()
        SignerProvider.logout()
    }
}
