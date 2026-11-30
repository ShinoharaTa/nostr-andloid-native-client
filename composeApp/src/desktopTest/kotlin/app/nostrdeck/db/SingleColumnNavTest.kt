package app.nostrdeck.db

import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.SingleColumnNav
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * [#1057] シングルカラムのナビゲーションの置き場所（幅に合わせる / 下のバー）。
 * 既定は今までどおり幅に合わせる。選んだ値は端末に覚えて、起動し直しても同じ。
 */
class SingleColumnNavTest {

    private fun newDb(name: String): NostrDb =
        createDatabase(DriverFactory(File.createTempFile(name, ".db").apply { deleteOnExit() }))

    private fun openRepo(scope: CoroutineScope, db: NostrDb): EventRepository =
        EventRepository(db, scope, emptyList(), offline = true).also { it.start() }

    @Test
    fun the_setting_defaults_to_auto_and_is_remembered_across_restarts(): Unit = runBlocking {
        val db = newDb("single-nav")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = openRepo(scope, db)
            assertEquals(SingleColumnNav.AUTO, repo.singleColumnNavFlow().value, "既定は今までどおり幅に合わせる")
            repo.setSingleColumnNav(SingleColumnNav.BOTTOM)
            assertEquals(SingleColumnNav.BOTTOM, repo.singleColumnNavFlow().value)
            withTimeout(2_000) {
                while (db.nostrQueries.getSetting(EventRepository.SINGLE_COLUMN_NAV_KEY).executeAsOneOrNull() != SingleColumnNav.BOTTOM.id) delay(50)
            }
        } finally {
            scope.cancel()
        }
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = openRepo(scope2, db)
            assertEquals(SingleColumnNav.BOTTOM, repo.singleColumnNavFlow().value)
            repo.setSingleColumnNav(SingleColumnNav.AUTO)
            assertEquals(SingleColumnNav.AUTO, repo.singleColumnNavFlow().value)
        } finally {
            scope2.cancel()
        }
    }
}
