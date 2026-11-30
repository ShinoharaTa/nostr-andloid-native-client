package app.nostrdeck.db

import app.nostrdeck.data.EventRepository
import app.nostrdeck.model.StatusButtonPlace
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
 * [#1044] 「ステータスを更新」の置き場所（投稿ボタンの上 / 自分のアイコンのメニュー）。
 * 既定は今までどおりボタン。選んだ値は端末に覚えて、起動し直しても同じ。
 */
class StatusButtonPlaceTest {

    private fun newDb(name: String): NostrDb =
        createDatabase(DriverFactory(File.createTempFile(name, ".db").apply { deleteOnExit() }))

    private fun openRepo(scope: CoroutineScope, db: NostrDb): EventRepository =
        EventRepository(db, scope, emptyList(), offline = true).also { it.start() }

    @Test
    fun the_place_defaults_to_the_button_and_is_remembered_across_restarts(): Unit = runBlocking {
        val db = newDb("status-place")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = openRepo(scope, db)
            assertEquals(StatusButtonPlace.BUTTON, repo.statusButtonPlaceFlow().value, "既定は今までどおりボタン")
            repo.setStatusButtonPlace(StatusButtonPlace.MENU)
            assertEquals(StatusButtonPlace.MENU, repo.statusButtonPlaceFlow().value)
            withTimeout(2_000) {
                while (db.nostrQueries.getSetting(EventRepository.STATUS_BUTTON_PLACE_KEY).executeAsOneOrNull() != StatusButtonPlace.MENU.id) delay(50)
            }
        } finally {
            scope.cancel()
        }
        val scope2 = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val repo = openRepo(scope2, db)
            assertEquals(StatusButtonPlace.MENU, repo.statusButtonPlaceFlow().value)
            repo.setStatusButtonPlace(StatusButtonPlace.BUTTON)
            assertEquals(StatusButtonPlace.BUTTON, repo.statusButtonPlaceFlow().value)
        } finally {
            scope2.cancel()
        }
    }
}
