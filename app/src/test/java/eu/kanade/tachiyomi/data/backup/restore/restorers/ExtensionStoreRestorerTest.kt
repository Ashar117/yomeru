package eu.kanade.tachiyomi.data.backup.restore.restorers

import app.cash.sqldelight.Query
import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import eu.kanade.tachiyomi.data.backup.models.BackupExtensionStore
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import tachiyomi.data.Database
import tachiyomi.data.Extension_store

class ExtensionStoreRestorerTest {

    private val database = mockk<Database>(relaxed = true)
    private val queries = database.extension_storeQueries

    /** What the database finds. */
    private class Rows(private var left: Int) : Query<Extension_store>({ mockk() }) {
        private val cursor = object : SqlCursor by mockk() {
            override fun next() = QueryResult.Value(left-- > 0)
        }

        override fun <R> execute(mapper: (SqlCursor) -> QueryResult<R>) = mapper(cursor)
        override fun addListener(listener: Listener) = Unit
        override fun removeListener(listener: Listener) = Unit
    }

    @Test
    fun `a backup can't swap the key of a store that is there already`() {
        every { queries.get("https://known") } returns Rows(1)
        every { queries.get("https://new") } returns Rows(0)
        listOf("https://known", "https://new").forEach {
            val store = BackupExtensionStore(it, "Store", null, "their key", "https://a", null, false)
            runBlocking { ExtensionStoreRestorer(database)(store) }
        }
        coVerify(exactly = 1) { queries.upsert(any(), any(), any(), any(), any(), any(), any(), any(), any()) }
        coVerify { queries.upsert("https://new", any(), any(), "their key", any(), any(), any(), any(), any()) }
    }
}
