package app.nostrdeck.signer

import app.nostrdeck.crypto.EventCrypto
import app.nostrdeck.model.NostrEvent
import app.nostrdeck.model.UnsignedEvent

/** 外部の署名者（NIP-46 / NIP-55）が返したイベントを確かめられなかった。 */
class SignerResultException(message: String) : RuntimeException(message)

/**
 * 外部の署名者（NIP-46 のリモート署名・NIP-55 の署名アプリ）が返したイベントの確認。
 * 返ってきたものをそのまま発行せず、頼んだアカウントの・頼んだ内容の・署名の通るイベントであることを確かめる
 * （署名アプリ側でアカウントが切り替わっていた、別の内容に署名していた、署名が壊れている、を発行の前に止める）。
 */
internal object SignedResult {
    /**
     * [signed] が、[pubkey] のアカウントで [unsigned] に署名したものか。合っていればそのまま返し、違えば [SignerResultException]。
     * 確かめるのは公開鍵・kind・本文と、id・署名（[verify]）。タグと created_at は、署名アプリが補うことがあるので比べない。
     */
    fun require(
        signed: NostrEvent,
        pubkey: String,
        unsigned: UnsignedEvent,
        verify: (NostrEvent) -> Boolean = { EventCrypto.verify(it) },
    ): NostrEvent {
        if (signed.pubkey != pubkey) throw SignerResultException("signer returned an event of another account")
        if (signed.kind != unsigned.kind || signed.content != unsigned.content) {
            throw SignerResultException("signer returned a different event")
        }
        if (!verify(signed)) throw SignerResultException("signer returned an event with an invalid signature")
        return signed
    }
}
