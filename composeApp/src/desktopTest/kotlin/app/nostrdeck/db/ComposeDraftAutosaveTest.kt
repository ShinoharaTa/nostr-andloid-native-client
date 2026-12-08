package app.nostrdeck.db

import app.nostrdeck.crypto.toHex
import app.nostrdeck.data.ComposeDraft
import app.nostrdeck.data.EventRepository
import app.nostrdeck.signer.InMemoryKeyVault
import app.nostrdeck.signer.LocalSigner
import app.nostrdeck.signer.SignerProvider
import fr.acinq.secp256k1.Secp256k1
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.kotlincrypto.hash.sha2.SHA256
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1137] 書きかけの投稿は、シートを閉じなくても（裏でプロセスを止められても）残る。
 * 返信・引用の書きかけも、相手の投稿の id を付けて残し、同じ相手を開いたときだけ戻す。アカウントが替わったら消す。
 */
class ComposeDraftAutosaveTest {

    private val aSecret = SHA256().digest("compose-draft-a".encodeToByteArray())
    private val bSecret = SHA256().digest("compose-draft-b".encodeToByteArray())
    private fun xOnly(secret: ByteArray) = Secp256k1.pubKeyCompress(Secp256k1.pubkeyCreate(secret)).copyOfRange(1, 33).toHex()
    private fun signerOf(secret: ByteArray) = LocalSigner(InMemoryKeyVault().apply { importPrivateKey(secret) })

    private val replyX = ComposeDraft.Target(ComposeDraft.Kind.REPLY, "1".repeat(64))
    private val quoteY = ComposeDraft.Target(ComposeDraft.Kind.QUOTE, "2".repeat(64))

    private suspend fun open(dbFile: File, scope: CoroutineScope, secret: ByteArray = aSecret): EventRepository {
        SignerProvider.use(signerOf(secret))
        val repo = EventRepository(createDatabase(DriverFactory(dbFile)), scope, emptyList(), offline = true)
        repo.start()
        withTimeout(5_000) { repo.loggedInPubkey().first { it == xOnly(secret) } }
        return repo
    }

    @Test
    fun typing_is_saved_without_closing_the_sheet(): Unit = runBlocking {
        val dbFile = File.createTempFile("compose-autosave", ".db").apply { deleteOnExit() }
        val first = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(dbFile, first)
            // 投稿シートの中身（本文・返信の本文）。シートは閉じない（onDispose は走らない）
            val body = MutableStateFlow("")
            val reply = MutableStateFlow("")
            val sheet = first.launch {
                launch { ComposeDraft.autosave(body, delayMs = 100) { repo.saveDraft(it) } }
                launch { ComposeDraft.autosave(reply, delayMs = 100) { repo.saveContextDraft(replyX, it) } }
            }
            delay(50)
            body.value = "書きかけ"; delay(20); body.value = "書きかけの投稿"
            reply.value = "返信の書きかけ"
            delay(500)   // 入力が止まってから保存するまで（100 ms）と KV の書き込みを待つ
            // ここで OS にプロセスを止められた（シートの onDispose は走らない）
            sheet.cancelAndJoin()
        } finally {
            first.cancel()
        }

        val second = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(dbFile, second)
            assertEquals("書きかけの投稿", repo.loadDraft())
            assertEquals("返信の書きかけ", repo.loadContextDraft(replyX))
            assertEquals("", repo.loadContextDraft(quoteY), "別の相手には出さない")
        } finally {
            second.cancel()
        }
    }

    @Test
    fun reply_and_quote_drafts_do_not_carry_over_to_another_account(): Unit = runBlocking {
        val dbFile = File.createTempFile("compose-context-switch", ".db").apply { deleteOnExit() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(dbFile, scope)
            repo.saveContextDraft(quoteY, "A の引用の書きかけ")
            delay(300)   // KV の書き込み（putSettingAsync）を待つ
            assertEquals("A の引用の書きかけ", repo.loadContextDraft(quoteY))

            SignerProvider.use(signerOf(bSecret))
            repo.reloadForNewIdentity()
            withTimeout(5_000) { repo.loggedInPubkey().first { it == xOnly(bSecret) } }
            delay(300)
            assertEquals("", repo.loadContextDraft(quoteY))
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun clearing_an_empty_reply_keeps_another_targets_draft(): Unit = runBlocking {
        val dbFile = File.createTempFile("compose-context-keep", ".db").apply { deleteOnExit() }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = open(dbFile, scope)
            repo.saveContextDraft(replyX, "X への返信")
            repo.saveContextDraft(quoteY, "")   // Y の引用を開いて、何も書かずに閉じた
            delay(300)
            assertEquals("X への返信", repo.loadContextDraft(replyX))
            repo.clearContextDraft(replyX)       // X に返信を送った
            delay(300)
            assertEquals("", repo.loadContextDraft(replyX))
        } finally {
            scope.cancel()
        }
    }
}
