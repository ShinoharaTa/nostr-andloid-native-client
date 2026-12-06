package app.nostrdeck.data

/** [#1109] 受け取った自分の kind:10002 をリレー表へ反映するときの規則（純関数）。 */
object RelayListApply {
    /**
     * 表から消す行の URL。[rows] は表の（URL, source）、[listed] は受け入れた版に載っているリレー（正規化済み）。
     * NIP-65 由来（source = "nip65"）で、その版に載っていない行だけを消す。手で足した行（manual）と、
     * 既定の行（default。別の規則で扱う）は対象外。
     */
    fun staleNip65Rows(rows: List<Pair<String, String>>, listed: Set<String>, normalize: (String) -> String): List<String> =
        rows.filter { (url, source) -> source == "nip65" && normalize(url) !in listed }.map { it.first }
}
