package app.nostrdeck.data

import app.nostrdeck.model.ReqFilter

/**
 * [#1093] リレーを指定したグローバルカラムが並べる投稿の範囲。
 *
 * 取得（REQ）は指定したリレーだけに送る（[EventRepository.subscribeColumn]）。表示も、指定したリレーから届いた
 * 投稿だけにする。DB はアプリ全体で 1 つなので、届いたリレーで絞らないと、フォロー中などほかのカラムが別のリレーから
 * 受け取った投稿まで並ぶ。
 */
object ColumnRelayScope {
    /**
     * 表示を「届いたリレー」で絞るカラムなら、そのリレー（正規化済み・重複なし）。絞らないカラムは空。
     *
     * 絞るのは、REQ を指定リレーへ送るカラムのうち、本文の kind:1 をそのまま並べるもの（グローバル・「日本語」）。
     *  - 語句で探すカラム（[ReqFilter.words] / [ReqFilter.search]）は検索用のリレーへ送るので、指定リレーで絞ると何も出ない
     *  - タグ・著者で絞るカラムは、専用の読み出し（タグ索引・著者）を使う。リレー指定は画面から付けられない
     */
    fun of(filter: ReqFilter): List<String> {
        if (filter.relays.isEmpty()) return emptyList()
        if (filter.words.isNotEmpty() || !filter.search.isNullOrBlank()) return emptyList()
        if (filter.hashtags.isNotEmpty() || filter.authors.isNotEmpty()) return emptyList()
        return filter.relays.map(::normalize).filter { it.isNotEmpty() }.distinct()
    }

    /** リレー URL の比較用（前後の空白と末尾の / を除く）。届いたリレーを記録するときと、引くときで同じ形にする。 */
    fun normalize(url: String): String = url.trim().trimEnd('/')
}
