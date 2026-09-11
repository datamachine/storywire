package com.omnitome.data.local.db

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        OmnitomeDatabase::class.java,
    )

    @Test
    @Throws(IOException::class)
    fun migration2To3AddsNullableSourceIdentityWithoutChangingLocalRows() {
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL(
                """
                INSERT INTO books (id, title, author, seriesName, seriesPosition, description,
                    coverUri, totalDurationMs, addedAtMs, lastPlayedAtMs)
                VALUES ('local-1', 'Local Book', NULL, NULL, NULL, NULL, NULL, 1000, 10, NULL)
                """.trimIndent(),
            )
            close()
        }

        helper.runMigrationsAndValidate(TEST_DB, 3, true, OmnitomeDatabase.MIGRATION_2_3).use { db ->
            db.query("SELECT sourceConnectionId, sourceUserId, sourceLibraryId, sourceItemId FROM books WHERE id = 'local-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertTrue(cursor.isNull(0))
                assertTrue(cursor.isNull(1))
                assertTrue(cursor.isNull(2))
                assertTrue(cursor.isNull(3))
            }
        }
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
    }
}
