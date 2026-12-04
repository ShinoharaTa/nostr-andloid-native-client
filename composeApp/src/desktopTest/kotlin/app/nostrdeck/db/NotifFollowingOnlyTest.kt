package app.nostrdeck.db

import app.nostrdeck.data.EventRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/** [#1067] 通知の「フォロー中のみ」はカラムごと（下タブの通知画面は専用の id）に覚え、起動し直しても残る。 */
class NotifFollowingOnlyTest {
    @Test
    fun remembers_per_column_across_restarts(): Unit = runBlocking {
        val dbFile = File.createTempFile("notif-following-only", ".db").apply { deleteOnExit() }
        val db = createDatabase(DriverFactory(dbFile))
        val first = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repo = EventRepository(db, first, emptyList(), offline = true)
        repo.start()
        repo.setNotifFollowingOnly("c_notif", true)
        repo.setNotifFollowingOnly(EventRepository.NOTIFICATIONS_SCREEN_ID, true)
        repo.setNotifFollowingOnly(EventRepository.NOTIFICATIONS_SCREEN_ID, false)
        assertEquals(setOf("c_notif"), repo.notifFollowingOnlyColumns().value)
        delay(500)   // putSettingAsync の書き込みを待つ
        first.cancel()

        val second = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val again = EventRepository(createDatabase(DriverFactory(dbFile)), second, emptyList(), offline = true)
            again.start()
            withTimeout(5_000) { again.notifFollowingOnlyColumns().first { it == setOf("c_notif") } }
        } finally {
            second.cancel()
        }
    }
}
