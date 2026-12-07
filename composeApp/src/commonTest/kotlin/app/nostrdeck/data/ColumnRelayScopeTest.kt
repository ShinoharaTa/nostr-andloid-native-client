package app.nostrdeck.data

import app.nostrdeck.model.ContentLang
import app.nostrdeck.model.ReqFilter
import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1093] リレーを指定したグローバルカラムの表示を、届いたリレーで絞る条件。 */
class ColumnRelayScopeTest {

    @Test
    fun a_global_column_with_relays_is_scoped_to_those_relays() {
        assertEquals(listOf("wss://yabu.me"), ColumnRelayScope.of(ReqFilter(relays = listOf("wss://yabu.me"))))
        // 末尾の / と前後の空白はそろえ、重複は 1 つにする（届いたリレーを記録する側と同じ形）
        assertEquals(
            listOf("wss://yabu.me", "wss://r.kojira.io"),
            ColumnRelayScope.of(ReqFilter(relays = listOf("wss://yabu.me/", " wss://r.kojira.io ", "wss://yabu.me"))),
        )
        // 「日本語」カラム（リレー + 言語 + フォロー）も絞る
        assertEquals(
            listOf("wss://yabu.me"),
            ColumnRelayScope.of(ReqFilter(relays = listOf("wss://yabu.me"), lang = ContentLang.JA, withFollows = true)),
        )
    }

    @Test
    fun columns_without_relays_or_with_their_own_lookup_are_not_scoped() {
        val relays = listOf("wss://yabu.me")
        assertEquals(emptyList(), ColumnRelayScope.of(ReqFilter()))
        // 語句で探すカラムは検索用のリレーへ送る。指定リレーで絞ると何も出なくなる
        assertEquals(emptyList(), ColumnRelayScope.of(ReqFilter(relays = relays, words = listOf("nostr"))))
        assertEquals(emptyList(), ColumnRelayScope.of(ReqFilter(relays = relays, search = "nostr")))
        // 空白だけの search は検索として扱わない（REQ も指定リレーへ送る）
        assertEquals(relays, ColumnRelayScope.of(ReqFilter(relays = relays, search = "  ")))
        // タグ・著者のカラムは専用の読み出しを使う
        assertEquals(emptyList(), ColumnRelayScope.of(ReqFilter(relays = relays, hashtags = listOf("nostr"))))
        assertEquals(emptyList(), ColumnRelayScope.of(ReqFilter(relays = relays, authors = listOf("a".repeat(64)))))
        // 空の URL だけなら絞らない
        assertEquals(emptyList(), ColumnRelayScope.of(ReqFilter(relays = listOf(" ", "/"))))
    }
}
