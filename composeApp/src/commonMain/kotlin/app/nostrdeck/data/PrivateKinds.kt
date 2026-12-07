package app.nostrdeck.data

/**
 * [#1133] 公開の投稿の文脈（引用カード・返信元の 1 行・リポストの元・通知の対象）に出してはいけない kind。
 *
 * DM は復号した本文を kind:14 の行として event テーブルに持つ（kind:4 も kind:14 にして、kind:4 の id で保存する）。
 * kind:4 の id はリレーで誰でも見られるので、その id を引用（q タグ・本文の nevent）・返信先・リポストの対象にした
 * 投稿を送られると、id から行を引いただけでは復号済みの本文がタイムラインに出てしまう。
 * スレッドの起点は SQL（threadEvents。[#419]）で除いている。
 */
internal object PrivateKinds {
    /** DM の本体（NIP-17 の rumor = 14、NIP-04 = 4）。 */
    fun isPrivate(kind: Int): Boolean = kind == 14 || kind == 4
}
