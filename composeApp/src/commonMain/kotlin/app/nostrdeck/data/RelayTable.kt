package app.nostrdeck.data

/** [#1102] リレー表（relay テーブル）の状態の判定。 */
object RelayTable {
    /**
     * 既定のリレーを入れ直す必要があるか。[readFlags] は表の各行の read。
     * 読み込みリレーが 1 つも無いと、カラムも DM も購読が張られず、発行先（書き込みリレー ∪ 接続中）も無くなる。
     */
    fun needsBootstrap(readFlags: List<Boolean>): Boolean = readFlags.none { it }
}
