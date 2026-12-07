package app.nostrdeck.ui

import app.nostrdeck.model.NoteUi

/**
 * [#1117] 投稿の一覧（LazyColumn）の行の key。
 * リポストの行は「元投稿と同じ `event.id` で、`repostId`（リポストのイベント自身の id）だけが違う」コピーなので、
 * `event.id` だけを key にすると、元投稿とそのリポスト・同じ投稿への 2 人のリポストが同じ画面に並んだときに
 * key が重複して落ちる（`Key ... was already used`）。リポストは `rp_<リポストの id>` にして分ける（[#61][#134] と同じ形）。
 */
internal fun noteRowKey(note: NoteUi): String = note.repostId?.let { "rp_$it" } ?: note.event.id
