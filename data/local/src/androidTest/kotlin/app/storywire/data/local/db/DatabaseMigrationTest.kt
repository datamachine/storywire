package app.storywire.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatabaseMigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        StorywireDatabase::class.java,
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

        helper.runMigrationsAndValidate(TEST_DB, 3, true, StorywireDatabase.MIGRATION_2_3).use { db ->
            db.query("SELECT sourceConnectionId, sourceUserId, sourceLibraryId, sourceItemId FROM books WHERE id = 'local-1'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertTrue(cursor.isNull(0))
                assertTrue(cursor.isNull(1))
                assertTrue(cursor.isNull(2))
                assertTrue(cursor.isNull(3))
            }
        }
    }

    @Test
    @Throws(IOException::class)
    fun migration3To4PreservesMultipartResumeAndAddsEmptyPersonalRecords() {
        helper.createDatabase(TEST_DB, 3).apply {
            insertMultipartFixture(this)
            close()
        }

        helper.runMigrationsAndValidate(TEST_DB, 4, true, StorywireDatabase.MIGRATION_3_4).use { db ->
            db.query(
                "SELECT positionMs, durationMs, isComplete, updatedAtMs, partIndex, partPositionMs " +
                    "FROM progress WHERE bookId = 'local-1'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(65_000L, cursor.getLong(0))
                assertEquals(180_000L, cursor.getLong(1))
                assertEquals(0, cursor.getInt(2))
                assertEquals(42L, cursor.getLong(3))
                assertEquals(1, cursor.getInt(4))
                assertEquals(5_000L, cursor.getLong(5))
            }
            db.query("SELECT COUNT(*) FROM record_books").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test
    @Throws(IOException::class)
    fun migration2To4RunsEveryAvailableStep() {
        helper.createDatabase(TEST_DB, 2).apply {
            execSQL(
                """
                INSERT INTO books (id, title, author, seriesName, seriesPosition, description,
                    coverUri, totalDurationMs, addedAtMs, lastPlayedAtMs)
                VALUES ('local-2', 'Old Local Book', NULL, NULL, NULL, NULL, NULL, 1000, 10, NULL)
                """.trimIndent(),
            )
            close()
        }

        helper.runMigrationsAndValidate(
            TEST_DB,
            4,
            true,
            StorywireDatabase.MIGRATION_2_3,
            StorywireDatabase.MIGRATION_3_4,
        ).use { db ->
            db.query("SELECT title, sourceConnectionId FROM books WHERE id = 'local-2'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Old Local Book", cursor.getString(0))
                assertTrue(cursor.isNull(1))
            }
        }
    }

    @Test
    fun migration1ToCurrentRunsTheFullRegisteredPath() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.deleteDatabase(V1_TEST_DB)
        context.openOrCreateDatabase(V1_TEST_DB, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL(
                """
                CREATE TABLE books (
                    id TEXT NOT NULL PRIMARY KEY, title TEXT NOT NULL, author TEXT,
                    seriesName TEXT, seriesPosition REAL, description TEXT, coverUri TEXT,
                    totalDurationMs INTEGER NOT NULL, addedAtMs INTEGER NOT NULL,
                    lastPlayedAtMs INTEGER
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                CREATE TABLE book_parts (
                    id TEXT NOT NULL PRIMARY KEY, bookId TEXT NOT NULL, title TEXT NOT NULL,
                    partIndex INTEGER NOT NULL, durationMs INTEGER NOT NULL,
                    resourceKind TEXT NOT NULL, resourceUri TEXT NOT NULL,
                    resourceHeadersJson TEXT,
                    FOREIGN KEY(bookId) REFERENCES books(id) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX index_book_parts_bookId ON book_parts(bookId)")
            db.execSQL(
                """
                CREATE TABLE chapters (
                    id TEXT NOT NULL PRIMARY KEY, bookId TEXT NOT NULL, title TEXT NOT NULL,
                    startMs INTEGER NOT NULL, endMs INTEGER NOT NULL, chapterIndex INTEGER NOT NULL,
                    FOREIGN KEY(bookId) REFERENCES books(id) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            db.execSQL("CREATE INDEX index_chapters_bookId ON chapters(bookId)")
            db.execSQL(
                """
                CREATE TABLE progress (
                    bookId TEXT NOT NULL PRIMARY KEY, positionMs INTEGER NOT NULL,
                    durationMs INTEGER NOT NULL, isComplete INTEGER NOT NULL,
                    updatedAtMs INTEGER NOT NULL,
                    FOREIGN KEY(bookId) REFERENCES books(id) ON UPDATE NO ACTION ON DELETE CASCADE
                )
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO books (id, title, totalDurationMs, addedAtMs)
                VALUES ('v1-book', 'Version One', 1000, 5)
                """.trimIndent(),
            )
            db.execSQL(
                """
                INSERT INTO progress (bookId, positionMs, durationMs, isComplete, updatedAtMs)
                VALUES ('v1-book', 250, 1000, 0, 6)
                """.trimIndent(),
            )
            db.version = 1
        }

        val migrated = Room.databaseBuilder(context, StorywireDatabase::class.java, V1_TEST_DB)
            .addMigrations(
                StorywireDatabase.MIGRATION_1_2,
                StorywireDatabase.MIGRATION_2_3,
                StorywireDatabase.MIGRATION_3_4,
                StorywireDatabase.MIGRATION_4_5,
                StorywireDatabase.MIGRATION_5_6,
                StorywireDatabase.MIGRATION_6_7,
                StorywireDatabase.MIGRATION_7_8,
                StorywireDatabase.MIGRATION_8_9,
                StorywireDatabase.MIGRATION_9_10,
                StorywireDatabase.MIGRATION_10_11,
                StorywireDatabase.MIGRATION_11_12,
                StorywireDatabase.MIGRATION_12_13,
            )
            .build()
        try {
            migrated.openHelper.writableDatabase.query(
                "SELECT positionMs, partIndex, partPositionMs FROM progress WHERE bookId = 'v1-book'",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(250L, cursor.getLong(0))
                assertTrue(cursor.isNull(1))
                assertTrue(cursor.isNull(2))
            }
            migrated.openHelper.writableDatabase.query("SELECT COUNT(*) FROM progress_sync").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        } finally {
            migrated.close()
        }
        context.deleteDatabase(V1_TEST_DB)
    }

    @Test
    @Throws(IOException::class)
    fun migration6To7AddsIndexTablesWithoutTouchingExistingData() {
        helper.createDatabase(TEST_DB, 6).apply {
            execSQL(
                """
                INSERT INTO books (id, title, author, seriesName, seriesPosition, description,
                    coverUri, totalDurationMs, addedAtMs, lastPlayedAtMs)
                VALUES ('local-1', 'Local Book', NULL, NULL, NULL, NULL, NULL, 1000, 10, NULL)
                """.trimIndent(),
            )
            close()
        }

        helper.runMigrationsAndValidate(TEST_DB, 7, true, StorywireDatabase.MIGRATION_6_7).use { db ->
            db.query("SELECT COUNT(*) FROM books").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(1, cursor.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM source_index_books").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM source_index_sync").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test
    @Throws(IOException::class)
    fun migration7To8AddsContextRewindStateWithoutFabricatingRows() {
        helper.createDatabase(TEST_DB, 7).use { }

        helper.runMigrationsAndValidate(TEST_DB, 8, true, StorywireDatabase.MIGRATION_7_8).use { db ->
            db.query("SELECT COUNT(*) FROM context_rewind_state").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test
    @Throws(IOException::class)
    fun migration8To9PreservesIndexRowsAndAddsLibraryLabels() {
        helper.createDatabase(TEST_DB, 8).apply {
            execSQL(
                """
                INSERT INTO source_index_books (
                    connectionId, userId, libraryId, itemId, title, author, seriesName,
                    seriesPosition, tags, searchText, indexedAtMs
                ) VALUES ('conn', 'user', 'library', 'item', 'Indexed title', NULL, NULL,
                    NULL, '', 'indexed title', 42)
                """.trimIndent(),
            )
            close()
        }

        helper.runMigrationsAndValidate(TEST_DB, 9, true, StorywireDatabase.MIGRATION_8_9).use { db ->
            db.query("SELECT title FROM source_index_books WHERE connectionId = 'conn'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("Indexed title", cursor.getString(0))
            }
            db.query("SELECT COUNT(*) FROM source_index_libraries").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(0, cursor.getInt(0))
            }
        }
    }

    @Test
    fun migration9To10PreservesCachedTitlesAndRequestsFreshDates() {
        helper.createDatabase(TEST_DB, 9).use { db ->
            db.execSQL("INSERT INTO source_index_books VALUES ('c','u','l','b','Classic',NULL,NULL,NULL,'','classic',42)")
            db.execSQL("INSERT INTO source_index_sync VALUES ('c','u','l',42)")
        }
        helper.runMigrationsAndValidate(TEST_DB, 10, true, StorywireDatabase.MIGRATION_9_10).use { db ->
            db.query("SELECT title, sourceAddedAtSeconds, releaseDate FROM source_index_books").use {
                assertTrue(it.moveToFirst())
                assertEquals("Classic", it.getString(0))
                assertTrue(it.isNull(1) && it.isNull(2))
            }
            db.query("SELECT lastSuccessAtMs FROM source_index_sync").use {
                assertTrue(it.moveToFirst())
                assertEquals(0L, it.getLong(0))
            }
        }
    }

    @Test
    fun migrate11To12KeepsProgressAndSchedulesCatalogRefresh() {
        helper.createDatabase(TEST_DB, 11).use { db ->
            insertMultipartFixture(db)
            db.execSQL("INSERT INTO source_index_sync VALUES ('one', 'user', 'library', 123)")
        }
        helper.runMigrationsAndValidate(TEST_DB, 12, true, StorywireDatabase.MIGRATION_11_12).use { db ->
            db.query("SELECT positionMs FROM progress WHERE bookId = 'local-1'").use {
                assertTrue(it.moveToFirst())
                assertEquals(65000L, it.getLong(0))
            }
            db.query("SELECT lastSuccessAtMs FROM source_index_sync").use {
                assertTrue(it.moveToFirst())
                assertEquals(0L, it.getLong(0))
            }
        }
    }

    @Test
    fun migration12To13AddsEmptyProgressSyncTable() {
        helper.createDatabase(TEST_DB, 12).use { db ->
            insertMultipartFixture(db)
        }
        helper.runMigrationsAndValidate(TEST_DB, 13, true, StorywireDatabase.MIGRATION_12_13).use { db ->
            db.query("SELECT title FROM books WHERE id = 'local-1'").use {
                assertTrue(it.moveToFirst())
                assertEquals("Multipart Book", it.getString(0))
            }
            db.query("SELECT positionMs, partIndex, partPositionMs FROM progress WHERE bookId = 'local-1'").use {
                assertTrue(it.moveToFirst())
                assertEquals(65_000L, it.getLong(0))
                assertEquals(1, it.getInt(1))
                assertEquals(5_000L, it.getLong(2))
            }
            db.query("SELECT COUNT(*) FROM progress_sync").use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }
        }
    }

    private fun insertMultipartFixture(db: androidx.sqlite.db.SupportSQLiteDatabase) {
        db.execSQL(
            """
            INSERT INTO books (id, title, author, seriesName, seriesPosition, description,
                coverUri, totalDurationMs, addedAtMs, lastPlayedAtMs,
                sourceConnectionId, sourceUserId, sourceLibraryId, sourceItemId)
            VALUES ('local-1', 'Multipart Book', 'Author', NULL, NULL, NULL,
                NULL, 180000, 10, 42, NULL, NULL, NULL, NULL)
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO book_parts (id, bookId, title, partIndex, durationMs,
                resourceKind, resourceUri, resourceHeadersJson)
            VALUES ('part-1', 'local-1', 'Part 1', 0, 60000, 'LOCAL', 'content://fixture/part-1', NULL),
                   ('part-2', 'local-1', 'Part 2', 1, 120000, 'LOCAL', 'content://fixture/part-2', NULL)
            """.trimIndent(),
        )
        db.execSQL(
            """
            INSERT INTO progress (bookId, positionMs, durationMs, isComplete, updatedAtMs,
                partIndex, partPositionMs)
            VALUES ('local-1', 65000, 180000, 0, 42, 1, 5000)
            """.trimIndent(),
        )
    }

    private companion object {
        const val TEST_DB = "migration-test.db"
        const val V1_TEST_DB = "migration-v1-test.db"
    }
}
