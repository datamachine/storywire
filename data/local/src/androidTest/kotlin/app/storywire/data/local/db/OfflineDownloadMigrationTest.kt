package app.storywire.data.local.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OfflineDownloadMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        StorywireDatabase::class.java,
    )

    @Test
    @Throws(IOException::class)
    fun migration5To6AddsEmptyDownloadTables() {
        helper.createDatabase(TEST_DB, 5).close()

        helper.runMigrationsAndValidate(
            TEST_DB,
            6,
            true,
            StorywireDatabase.MIGRATION_5_6,
        ).use { database ->
            database.query("SELECT COUNT(*) FROM download_books").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
            database.query("SELECT COUNT(*) FROM download_parts").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    private companion object {
        const val TEST_DB = "offline-download-migration.db"
    }
}
