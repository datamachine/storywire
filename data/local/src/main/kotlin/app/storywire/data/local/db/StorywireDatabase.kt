package app.storywire.data.local.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        BookEntity::class,
        BookPartEntity::class,
        ChapterEntity::class,
        ProgressEntity::class,
        RecordBookEntity::class,
        RecordLayoutEntity::class,
        RecordLinkEntity::class,
        BookmarkEntity::class,
        HistorySessionEntity::class,
        HistoryEventEntity::class,
        DownloadBookEntity::class,
        DownloadPartEntity::class,
        SourceIndexBookEntity::class,
        SourceIndexSyncEntity::class,
        SourceIndexLibraryEntity::class,
        ContextRewindEntity::class,
        ProgressSyncEntity::class,
    ],
    version = 13,
    exportSchema = true,
)
abstract class StorywireDatabase : RoomDatabase() {
    abstract fun catalogDao(): CatalogDao
    abstract fun recordsDao(): RecordsDao
    abstract fun downloadDao(): DownloadDao
    abstract fun sourceIndexDao(): SourceIndexDao
    abstract fun sourceIndexLibraryDao(): SourceIndexLibraryDao
    abstract fun progressSyncDao(): ProgressSyncDao

    companion object {
        val MIGRATION_1_2 = object : androidx.room.migration.Migration(1, 2) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE progress ADD COLUMN partIndex INTEGER")
                db.execSQL("ALTER TABLE progress ADD COLUMN partPositionMs INTEGER")
            }
        }
        val MIGRATION_2_3 = object : androidx.room.migration.Migration(2, 3) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE books ADD COLUMN sourceConnectionId TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN sourceUserId TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN sourceLibraryId TEXT")
                db.execSQL("ALTER TABLE books ADD COLUMN sourceItemId TEXT")
            }
        }
        val MIGRATION_3_4 = object : androidx.room.migration.Migration(3, 4) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS record_books (
                        id TEXT NOT NULL,
                        catalogBookId TEXT,
                        title TEXT NOT NULL,
                        author TEXT,
                        currentLayoutRevision TEXT NOT NULL,
                        historyGeneration INTEGER NOT NULL,
                        nextSessionOrdinal INTEGER NOT NULL,
                        legacyPartId TEXT,
                        legacyOffsetMs INTEGER,
                        legacyWholeBookMs INTEGER,
                        legacyLayoutRevision TEXT,
                        legacyUpdatedAtMs INTEGER,
                        PRIMARY KEY(id)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_record_books_catalogBookId " +
                        "ON record_books(catalogBookId)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS record_layouts (
                        recordBookId TEXT NOT NULL,
                        revision TEXT NOT NULL,
                        partsEncoded TEXT NOT NULL,
                        PRIMARY KEY(recordBookId, revision),
                        FOREIGN KEY(recordBookId) REFERENCES record_books(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_record_layouts_recordBookId " +
                        "ON record_layouts(recordBookId)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS bookmarks (
                        id TEXT NOT NULL,
                        recordBookId TEXT NOT NULL,
                        partId TEXT NOT NULL,
                        offsetMs INTEGER NOT NULL,
                        wholeBookMs INTEGER,
                        layoutRevision TEXT NOT NULL,
                        title TEXT,
                        note TEXT,
                        createdAtMs INTEGER NOT NULL,
                        updatedAtMs INTEGER NOT NULL,
                        PRIMARY KEY(id),
                        FOREIGN KEY(recordBookId) REFERENCES record_books(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_bookmarks_recordBookId_createdAtMs " +
                        "ON bookmarks(recordBookId, createdAtMs)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS history_sessions (
                        id TEXT NOT NULL,
                        recordBookId TEXT NOT NULL,
                        startedAtMs INTEGER NOT NULL,
                        endedAtMs INTEGER,
                        interrupted INTEGER NOT NULL,
                        navigationOnly INTEGER NOT NULL,
                        sessionOrdinal INTEGER NOT NULL,
                        PRIMARY KEY(id),
                        FOREIGN KEY(recordBookId) REFERENCES record_books(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_history_sessions_recordBookId " +
                        "ON history_sessions(recordBookId)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS " +
                        "index_history_sessions_recordBookId_sessionOrdinal " +
                        "ON history_sessions(recordBookId, sessionOrdinal)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS history_events (
                        id TEXT NOT NULL,
                        sessionId TEXT NOT NULL,
                        sequence INTEGER NOT NULL,
                        atMs INTEGER NOT NULL,
                        kind TEXT NOT NULL,
                        originRecordBookId TEXT NOT NULL,
                        originPartId TEXT NOT NULL,
                        originOffsetMs INTEGER NOT NULL,
                        originWholeBookMs INTEGER,
                        originLayoutRevision TEXT NOT NULL,
                        requestedRecordBookId TEXT,
                        requestedPartId TEXT,
                        requestedOffsetMs INTEGER,
                        requestedWholeBookMs INTEGER,
                        requestedLayoutRevision TEXT,
                        actualRecordBookId TEXT,
                        actualPartId TEXT,
                        actualOffsetMs INTEGER,
                        actualWholeBookMs INTEGER,
                        actualLayoutRevision TEXT,
                        status TEXT NOT NULL,
                        reason TEXT,
                        relatedEventId TEXT,
                        PRIMARY KEY(id),
                        FOREIGN KEY(sessionId) REFERENCES history_sessions(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_history_events_sessionId " +
                        "ON history_events(sessionId)",
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_history_events_sessionId_sequence " +
                        "ON history_events(sessionId, sequence)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_history_events_relatedEventId " +
                        "ON history_events(relatedEventId)",
                )
            }
        }

        val MIGRATION_4_5 = object : androidx.room.migration.Migration(4, 5) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS record_links (
                        recordBookId TEXT NOT NULL,
                        catalogBookId TEXT NOT NULL,
                        sourceRevision TEXT NOT NULL,
                        targetRevision TEXT NOT NULL,
                        partMappingEncoded TEXT NOT NULL,
                        PRIMARY KEY(recordBookId),
                        FOREIGN KEY(recordBookId) REFERENCES record_books(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_record_links_catalogBookId " +
                        "ON record_links(catalogBookId)",
                )
            }
        }

        val MIGRATION_5_6 = object : androidx.room.migration.Migration(5, 6) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS download_books (
                        bookId TEXT NOT NULL,
                        accountConnectionId TEXT NOT NULL,
                        generation TEXT NOT NULL,
                        state TEXT NOT NULL,
                        networkPolicy TEXT NOT NULL,
                        bytesDownloaded INTEGER NOT NULL,
                        totalBytes INTEGER,
                        completedParts INTEGER NOT NULL,
                        totalParts INTEGER NOT NULL,
                        errorCategory TEXT,
                        errorMessage TEXT,
                        createdAtMs INTEGER NOT NULL,
                        updatedAtMs INTEGER NOT NULL,
                        PRIMARY KEY(bookId),
                        FOREIGN KEY(bookId) REFERENCES books(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_download_books_state ON download_books(state)")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_download_books_accountConnectionId " +
                        "ON download_books(accountConnectionId)",
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS download_parts (
                        bookId TEXT NOT NULL,
                        generation TEXT NOT NULL,
                        sourcePartId TEXT NOT NULL,
                        partIndex INTEGER NOT NULL,
                        expectedBytes INTEGER,
                        etag TEXT,
                        lastModified TEXT,
                        relativePath TEXT NOT NULL,
                        bytesDownloaded INTEGER NOT NULL,
                        complete INTEGER NOT NULL,
                        sha256 TEXT,
                        PRIMARY KEY(bookId, sourcePartId),
                        FOREIGN KEY(bookId) REFERENCES download_books(bookId)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_download_parts_bookId ON download_parts(bookId)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_download_parts_generation ON download_parts(generation)")
            }
        }

        val MIGRATION_6_7 = object : androidx.room.migration.Migration(6, 7) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS source_index_books (
                        connectionId TEXT NOT NULL,
                        userId TEXT NOT NULL,
                        libraryId TEXT NOT NULL,
                        itemId TEXT NOT NULL,
                        title TEXT NOT NULL,
                        author TEXT,
                        seriesName TEXT,
                        seriesPosition REAL,
                        tags TEXT NOT NULL,
                        searchText TEXT NOT NULL,
                        indexedAtMs INTEGER NOT NULL,
                        PRIMARY KEY(connectionId, userId, libraryId, itemId)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS source_index_sync (
                        connectionId TEXT NOT NULL,
                        userId TEXT NOT NULL,
                        libraryId TEXT NOT NULL,
                        lastSuccessAtMs INTEGER NOT NULL,
                        PRIMARY KEY(connectionId, userId, libraryId)
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_7_8 = object : androidx.room.migration.Migration(7, 8) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS context_rewind_state (
                        bookId TEXT NOT NULL PRIMARY KEY,
                        lastActiveAtMs INTEGER NOT NULL,
                        FOREIGN KEY(bookId) REFERENCES books(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_8_9 = object : androidx.room.migration.Migration(8, 9) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS source_index_libraries (
                        connectionId TEXT NOT NULL,
                        userId TEXT NOT NULL,
                        libraryId TEXT NOT NULL,
                        name TEXT NOT NULL,
                        connectionName TEXT NOT NULL,
                        enabled INTEGER NOT NULL,
                        discoveredAtMs INTEGER NOT NULL,
                        PRIMARY KEY(connectionId, userId, libraryId)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_source_index_libraries_enabled_connectionId_userId_libraryId " +
                        "ON source_index_libraries(enabled, connectionId, userId, libraryId)",
                )
            }
        }

        val MIGRATION_9_10 = object : androidx.room.migration.Migration(9, 10) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE source_index_books ADD COLUMN sourceAddedAtSeconds INTEGER")
                db.execSQL("ALTER TABLE source_index_books ADD COLUMN releaseDate TEXT")
                // Refresh old indexes on next browse, retaining the offline catalog until success.
                db.execSQL("UPDATE source_index_sync SET lastSuccessAtMs = 0")
            }
        }

        val MIGRATION_10_11 = object : androidx.room.migration.Migration(10, 11) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE source_index_books ADD COLUMN genres TEXT")
                db.execSQL("UPDATE source_index_sync SET lastSuccessAtMs = 0")
            }
        }

        val MIGRATION_11_12 = object : androidx.room.migration.Migration(11, 12) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE source_index_books ADD COLUMN narrators TEXT")
                db.execSQL("ALTER TABLE source_index_books ADD COLUMN collections TEXT")
                db.execSQL("ALTER TABLE source_index_books ADD COLUMN durationMs INTEGER")
                db.execSQL("ALTER TABLE source_index_books ADD COLUMN releaseYear INTEGER")
                db.execSQL("UPDATE source_index_sync SET lastSuccessAtMs = 0")
            }
        }

        val MIGRATION_12_13 = object : androidx.room.migration.Migration(12, 13) {
            override fun migrate(db: androidx.sqlite.db.SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS progress_sync (
                        bookId TEXT NOT NULL,
                        accountConnectionId TEXT NOT NULL,
                        lastSyncedPositionMs INTEGER,
                        lastSyncedIsComplete INTEGER,
                        lastSyncedAtMs INTEGER,
                        pendingPush INTEGER NOT NULL,
                        pendingLocalUpdatedAtMs INTEGER,
                        conflictRemotePositionMs INTEGER,
                        conflictRemoteIsComplete INTEGER,
                        conflictRemoteUpdatedAtMs INTEGER,
                        lastError TEXT,
                        PRIMARY KEY(bookId),
                        FOREIGN KEY(bookId) REFERENCES books(id)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_progress_sync_accountConnectionId " +
                        "ON progress_sync(accountConnectionId)",
                )
            }
        }

        fun create(context: Context): StorywireDatabase =
            Room.databaseBuilder(context, StorywireDatabase::class.java, "storywire.db")
                .addMigrations(
                    MIGRATION_1_2,
                    MIGRATION_2_3,
                    MIGRATION_3_4,
                    MIGRATION_4_5,
                    MIGRATION_5_6,
                    MIGRATION_6_7,
                    MIGRATION_7_8,
                    MIGRATION_8_9,
                    MIGRATION_9_10,
                    MIGRATION_10_11,
                    MIGRATION_11_12,
                    MIGRATION_12_13,
                )
                .build()
    }
}
