package tachiyomi.data

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import kotlinx.coroutines.asCoroutineDispatcher
import java.util.Properties
import java.util.concurrent.Executors

class TestDatabase : AutoCloseable {
    private val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { put("foreign_keys", "true") })
    val handler: DatabaseHandler

    init {
        Database.Schema.create(driver)
        val database = Database(
            driver = driver,
            historyAdapter = History.Adapter(last_readAdapter = DateColumnAdapter),
            mangasAdapter = Mangas.Adapter(
                genreAdapter = StringListColumnAdapter,
                update_strategyAdapter = UpdateStrategyColumnAdapter,
                memoAdapter = MemoColumnAdapter,
            ),
            chaptersAdapter = Chapters.Adapter(memoAdapter = MemoColumnAdapter),
            reading_sessionsAdapter = Reading_sessions.Adapter(read_atAdapter = DateColumnAdapter),
        )
        handler = AndroidDatabaseHandler(database, driver, dispatcher)
    }

    override fun close() {
        driver.close()
        dispatcher.close()
    }
}
