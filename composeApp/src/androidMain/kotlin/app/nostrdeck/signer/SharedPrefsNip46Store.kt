package app.nostrdeck.signer

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * [#41] NIP-46 セッション（クライアント鍵を含む）の Android 保存。
 * [app.nostrdeck.wallet.KeystoreNwcStore]・[KeystoreKeyVault] と同じ envelope encryption:
 * AndroidKeyStore の AES-256 鍵で AES/GCM 暗号化し、暗号文 + IV を SharedPreferences に置く。
 * 以前の版が平文で置いたセッションは、最初に読んだときに暗号化して置き直す。
 */
class SharedPrefsNip46Store(private val appContext: Context) : Nip46Store {
    private fun prefs() = appContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /**
     * 保存する。Keystore が使えない端末では保存できないが、例外は投げない（接続の途中で呼ばれるので、投げると
     * 署名者だけ切り替わった中途半端な状態になる）。保存できなかったセッションは、今回の起動のあいだだけ使える。
     */
    override fun save(json: String) {
        runCatching { saveEncrypted(json) }
    }

    private fun saveEncrypted(json: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, wrapKey())
        val ciphertext = cipher.doFinal(json.encodeToByteArray())
        prefs().edit()
            .putString(KEY_CIPHERTEXT, b64(ciphertext))
            .putString(KEY_IV, b64(cipher.iv))
            .remove(KEY_LEGACY)
            .apply()
    }

    override fun load(): String? {
        val p = prefs()
        val ct = p.getString(KEY_CIPHERTEXT, null)
        val iv = p.getString(KEY_IV, null)
        if (ct != null && iv != null) {
            return runCatching {
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, wrapKey(), GCMParameterSpec(GCM_TAG_BITS, unb64(iv)))
                cipher.doFinal(unb64(ct)).decodeToString()
            }.getOrNull()
        }
        // 以前の版の平文。暗号化して置き直す（置き直せなくても、今回の起動ではそのまま使う）。
        val legacy = p.getString(KEY_LEGACY, null) ?: return null
        save(legacy)
        return legacy
    }

    override fun clear() = prefs().edit().remove(KEY_CIPHERTEXT).remove(KEY_IV).remove(KEY_LEGACY).apply()

    private fun wrapKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun b64(bytes: ByteArray): String =
        android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP)

    private fun unb64(s: String): ByteArray =
        android.util.Base64.decode(s, android.util.Base64.NO_WRAP)

    private companion object {
        const val PREF = "nip46_session"
        const val KEY_LEGACY = "session"          // 以前の版（平文）
        const val KEY_CIPHERTEXT = "session_ct"
        const val KEY_IV = "session_iv"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "nip46_session_wrap"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
    }
}
