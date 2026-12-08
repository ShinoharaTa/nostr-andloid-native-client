package app.nostrdeck.store

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.nostrdeck.model.SearchHighlights
import app.nostrdeck.theme.DeckColors
import app.nostrdeck.theme.DeckSpace
import app.nostrdeck.theme.DeckType
import app.nostrdeck.ui.CollapsibleText
import app.nostrdeck.ui.LocalSearchHighlights
import java.io.File
import kotlin.test.Test

/**
 * [#1201] 本文のリンクの色と、検索で当たった箇所の下地を画像で確かめる（見た目の確認用。ふだんのテストでは何もしない）。
 *
 *   LINK_SHOTS_DIR=/path/to/out ./gradlew :composeApp:desktopTest --tests 'app.nostrdeck.store.LinkColorShots' --rerun --no-build-cache
 *
 * ダーク・ライトそれぞれ、ふつうの本文と、検索結果の中（検索語 "nostr"・ハッシュタグ #週報）の本文を並べる。
 */
class LinkColorShots {
    private val sample = "今日は Nostr のクライアントを触った。 #nostr #週報\n" +
        "リレーの話はここ https://example.com/nostr/relays にまとめた。\n" +
        "ハッシュタグの無い行と、#NostrDeck のような別のタグ。"

    @Test
    fun render() {
        val dir = System.getenv("LINK_SHOTS_DIR")?.let(::File) ?: return
        dir.mkdirs()
        for (dark in listOf(true, false)) {
            val scene = ImageComposeScene(760, 520, Density(2f)) {
                DeckColors.apply(dark)
                Column(Modifier.fillMaxSize().background(DeckColors.Bg).padding(DeckSpace.Lg)) {
                    Text("ふつうの本文", color = DeckColors.Text3, fontSize = DeckType.Caption)
                    CollapsibleText(sample)
                    Text("検索結果の中（nostr / #週報）", color = DeckColors.Text3, fontSize = DeckType.Caption, modifier = Modifier.padding(top = 16.dp))
                    CompositionLocalProvider(LocalSearchHighlights provides SearchHighlights(listOf("nostr"), listOf("週報"))) {
                        CollapsibleText(sample)
                    }
                }
            }
            try {
                repeat(5) { scene.render(System.nanoTime()); Thread.sleep(40) }
                File(dir, if (dark) "link-color-dark.png" else "link-color-light.png")
                    .writeBytes(scene.render(System.nanoTime()).encodeToData()!!.bytes)
            } finally {
                scene.close()
            }
        }
        DeckColors.apply(true)
    }
}
