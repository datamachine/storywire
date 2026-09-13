# Persisted Remote Library Index Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Persist a searchable local index of the selected remote library so the library screen shows and searches the complete book list offline.

**Architecture:** Extend the generic source summary with series and tags, add a provider-neutral Room index (`source_index_books` + `source_index_sync`) behind a `RemoteLibraryIndex` repository in `:data:local`, sync all pages through the existing generic `BookSource.books` via a new app-layer `RemoteLibraryIndexSyncer`, and drive the existing remote screen from Room with stale/manual refresh and catalog-backed imported state.

**Tech Stack:** Kotlin, Android, Jetpack Compose, Room (KSP), kotlinx.coroutines/Flow, JUnit4, kotlinx-coroutines-test, AndroidX instrumentation (Room MigrationTestHelper).

## Global Constraints

- Only the selected library is indexed; switching libraries re-indexes that library.
- Search fields are exactly title, author, series, and tags.
- Search is case-insensitive; escape `%` and `_` in user input.
- Failed refresh keeps the last good index and shows a stale/error state; never clear rows on failure.
- Stale threshold is 24 hours; triggers are entry-when-missing/stale plus manual Refresh. No background workers.
- Explicit disconnect or account replacement removes that account's index rows, matching existing remote catalog/artwork cleanup.
- Room schema version is 7; the migration is additive and preserves all existing tables/data.
- Index stores only catalog metadata. Never persist tokens, passwords, signed URLs, request headers, or raw server bodies.
- The index, repository, syncer, ViewModel, and UI must not reference any Audiobookshelf type; only the Audiobookshelf adapter maps provider DTOs.
- One sync at a time; sync fetches pages sequentially and writes the selected library's index only after full success.
- Do not add comments to production code.
- Commit style follows the repo: `feat:`, `fix:`, `docs:`, `test:`.

---

### Task 1: Extend the source summary with series and tags

**Files:**
- Modify: `core/model/src/main/kotlin/com/omnitome/model/source/SourceContracts.kt:43-47`
- Modify: `data/remote/src/main/kotlin/com/omnitome/data/remote/AudiobookshelfMapper.kt`
- Test: `data/remote/src/test/kotlin/com/omnitome/data/remote/AudiobookshelfMapperTest.kt`

**Interfaces:**
- Produces: `SourceBookSummary(ref, title, author, seriesName, seriesPosition, tags)` with defaults `seriesName = null`, `seriesPosition = null`, `tags = emptyList()`.

- [ ] **Step 1: Write the failing tests**

Append to `AudiobookshelfMapperTest.kt` (add `assertNotNull` is not needed; keep existing imports):

```kotlin
@Test
fun `compact library items map series and tags`() {
    val page = mapper.mapPage(
        """{"results":[{"id":"book","tags":["Sci-Fi","  Favorites ","Sci-Fi"],
        "media":{"metadata":{"title":"Example","authors":[{"name":"Example Author"}],
        "series":[{"name":"Example Series","sequence":"2.5"}]}}}],"total":1,"limit":20,"page":0}""",
        account,
        "library",
        0,
    )

    val summary = page.items.single()
    assertEquals("Example Series", summary.seriesName)
    assertEquals(2.5, summary.seriesPosition!!, 0.0)
    assertEquals(listOf("Sci-Fi", "Favorites"), summary.tags)
}

@Test
fun `compact library items default series and tags to empty`() {
    val page = mapper.mapPage(
        """{"results":[{"id":"book","media":{"metadata":{"title":"Example"}}}],"total":1,"limit":20,"page":0}""",
        account,
        "library",
        0,
    )

    val summary = page.items.single()
    assertNull(summary.seriesName)
    assertNull(summary.seriesPosition)
    assertTrue(summary.tags.isEmpty())
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :data:remote:testDebugUnitTest --tests "com.omnitome.data.remote.AudiobookshelfMapperTest" --console=plain`
Expected: FAIL to compile because `seriesName`, `seriesPosition`, and `tags` do not exist on `SourceBookSummary`.

- [ ] **Step 3: Extend `SourceBookSummary`**

Replace the `SourceBookSummary` declaration in `SourceContracts.kt`:

```kotlin
data class SourceBookSummary(
    val ref: SourceBookRef,
    val title: String,
    val author: String?,
    val seriesName: String? = null,
    val seriesPosition: Double? = null,
    val tags: List<String> = emptyList(),
)
```

- [ ] **Step 4: Map series and tags in the adapter**

In `AudiobookshelfMapper.kt`, add `tags` to `LibraryItemDto`:

```kotlin
@Serializable
internal data class LibraryItemDto(
    val id: String? = null,
    val libraryId: String? = null,
    val media: MediaDto? = null,
    val tags: List<String> = emptyList(),
)
```

Add `tags` to `MetadataDto`:

```kotlin
@Serializable
internal data class MetadataDto(
    val authorName: String? = null,
    val title: String? = null,
    val description: String? = null,
    val authors: List<AuthorDto> = emptyList(),
    val series: List<SeriesDto> = emptyList(),
    val tags: List<String> = emptyList(),
)
```

Replace `mapSummary` and add the two helpers directly below it:

```kotlin
    private fun mapSummary(item: LibraryItemDto, account: SourceAccount, libraryId: String): SourceBookSummary? {
        val itemId = item.id?.takeIf { it.isNotBlank() } ?: return null
        val metadata = item.media?.metadata
        val title = metadata?.title?.trim().orEmpty().ifBlank { return null }
        val ref = SourceBookRef(account, item.libraryId?.takeIf { it.isNotBlank() } ?: libraryId, itemId)
        return SourceBookSummary(
            ref = ref,
            title = title,
            author = authorName(metadata),
            seriesName = seriesName(metadata),
            seriesPosition = seriesPosition(metadata),
            tags = summaryTags(item, metadata),
        )
    }

    private fun seriesName(metadata: MetadataDto?): String? =
        metadata?.series?.firstOrNull()?.name?.trim()?.takeIf(String::isNotBlank)

    private fun seriesPosition(metadata: MetadataDto?): Double? =
        metadata?.series?.firstOrNull()?.sequence?.trim()?.toDoubleOrNull()

    private fun summaryTags(item: LibraryItemDto, metadata: MetadataDto?): List<String> {
        val source = item.tags.ifEmpty { metadata?.tags.orEmpty() }
        return source.mapNotNull { it.trim().takeIf(String::isNotBlank) }.distinct()
    }
```

- [ ] **Step 5: Run tests to verify they pass**

Run: `./gradlew :data:remote:testDebugUnitTest --tests "com.omnitome.data.remote.AudiobookshelfMapperTest" --console=plain`
Expected: PASS (all existing and new mapper tests).

- [ ] **Step 6: Commit**

```bash
git add core/model/src/main/kotlin/com/omnitome/model/source/SourceContracts.kt \
  data/remote/src/main/kotlin/com/omnitome/data/remote/AudiobookshelfMapper.kt \
  data/remote/src/test/kotlin/com/omnitome/data/remote/AudiobookshelfMapperTest.kt
git commit -m "feat: map source series and tags"
```

---

### Task 2: Search-text and tag codecs

**Files:**
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/db/IndexSearchText.kt`
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/db/IndexTagsCodec.kt`
- Test: `data/local/src/test/kotlin/com/omnitome/data/local/db/IndexSearchTextTest.kt`
- Test: `data/local/src/test/kotlin/com/omnitome/data/local/db/IndexTagsCodecTest.kt`

**Interfaces:**
- Produces: `IndexSearchText.build(summary: SourceBookSummary): String`, `IndexSearchText.build(title, author, seriesName, tags): String`, `IndexSearchText.likePattern(query: String): String`.
- Produces: `IndexTagsCodec.encode(tags: List<String>): String`, `IndexTagsCodec.decode(encoded: String): List<String>`.

- [ ] **Step 1: Write the failing tests**

`IndexSearchTextTest.kt`:

```kotlin
package com.omnitome.data.local.db

import org.junit.Assert.assertEquals
import org.junit.Test

class IndexSearchTextTest {
    @Test
    fun lowercasesAndConcatenatesApprovedFields() {
        val text = IndexSearchText.build(
            title = "Dune",
            author = "Frank Herbert",
            seriesName = "Dune Chronicles",
            tags = listOf("Sci-Fi", "Favorites"),
        )

        assertEquals("dune\u0000frank herbert\u0000dune chronicles\u0000sci-fi\u0000favorites", text)
    }

    @Test
    fun omitsAbsentOptionalFields() {
        val text = IndexSearchText.build(title = "Dune", author = null, seriesName = null, tags = emptyList())

        assertEquals("dune", text)
    }

    @Test
    fun escapesLikeWildcardsInQueries() {
        assertEquals("%100\\%\\_done%", IndexSearchText.likePattern("100%_done"))
    }
}
```

`IndexTagsCodecTest.kt`:

```kotlin
package com.omnitome.data.local.db

import org.junit.Assert.assertEquals
import org.junit.Test

class IndexTagsCodecTest {
    @Test
    fun roundTripsTags() {
        val tags = listOf("Sci-Fi", "Favorites")

        assertEquals(tags, IndexTagsCodec.decode(IndexTagsCodec.encode(tags)))
    }

    @Test
    fun encodesEmptyAsEmpty() {
        assertEquals("", IndexTagsCodec.encode(emptyList()))
        assertEquals(emptyList<String>(), IndexTagsCodec.decode(""))
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :data:local:testDebugUnitTest --tests "com.omnitome.data.local.db.IndexSearchTextTest" --tests "com.omnitome.data.local.db.IndexTagsCodecTest" --console=plain`
Expected: FAIL to compile because the codecs do not exist.

- [ ] **Step 3: Implement the codecs**

`IndexSearchText.kt`:

```kotlin
package com.omnitome.data.local.db

import com.omnitome.model.source.SourceBookSummary

object IndexSearchText {
    private const val SEPARATOR = "\u0000"

    fun build(summary: SourceBookSummary): String =
        build(summary.title, summary.author, summary.seriesName, summary.tags)

    fun build(title: String, author: String?, seriesName: String?, tags: List<String>): String =
        (listOf(title) + listOfNotNull(author, seriesName) + tags)
            .joinToString(SEPARATOR) { it.trim().lowercase() }

    fun escapeQuery(query: String): String = query.trim().lowercase()
        .replace("\\", "\\\\")
        .replace("%", "\\%")
        .replace("_", "\\_")

    fun likePattern(query: String): String = "%${escapeQuery(query)}%"
}
```

`IndexTagsCodec.kt`:

```kotlin
package com.omnitome.data.local.db

object IndexTagsCodec {
    private const val SEPARATOR = "\u001F"

    fun encode(tags: List<String>): String = tags.joinToString(SEPARATOR)

    fun decode(encoded: String): List<String> =
        if (encoded.isEmpty()) emptyList() else encoded.split(SEPARATOR)
}
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :data:local:testDebugUnitTest --tests "com.omnitome.data.local.db.IndexSearchTextTest" --tests "com.omnitome.data.local.db.IndexTagsCodecTest" --console=plain`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add data/local/src/main/kotlin/com/omnitome/data/local/db/IndexSearchText.kt \
  data/local/src/main/kotlin/com/omnitome/data/local/db/IndexTagsCodec.kt \
  data/local/src/test/kotlin/com/omnitome/data/local/db/IndexSearchTextTest.kt \
  data/local/src/test/kotlin/com/omnitome/data/local/db/IndexTagsCodecTest.kt
git commit -m "feat: add index search and tag codecs"
```

---

### Task 3: Index Room schema and mapper

**Files:**
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexBookEntity.kt`
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexSyncEntity.kt`
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexDao.kt`
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/SourceIndexMapper.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/db/OmnitomeDatabase.kt`
- Test: `data/local/src/test/kotlin/com/omnitome/data/local/SourceIndexMapperTest.kt`
- Test: `data/local/src/androidTest/kotlin/com/omnitome/data/local/db/DatabaseMigrationTest.kt`
- Test: `data/local/src/androidTest/kotlin/com/omnitome/data/local/db/SourceIndexPersistenceTest.kt`

**Interfaces:**
- Produces: `SourceIndexDao` with `observeLibrary`, `search`, `lastSuccessAtMs`, `replaceLibrary`, `deleteForAccount`.
- Produces: `SourceIndexMapper.toEntity(summary: SourceBookSummary, indexedAtMs: Long): SourceIndexBookEntity` and `toDomain(entity: SourceIndexBookEntity): SourceBookSummary`.
- Produces: `OmnitomeDatabase.sourceIndexDao()` and `OmnitomeDatabase.MIGRATION_6_7`.

- [ ] **Step 1: Write the failing mapper test**

`data/local/src/test/kotlin/com/omnitome/data/local/SourceIndexMapperTest.kt`:

```kotlin
package com.omnitome.data.local

import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceBookSummary
import org.junit.Assert.assertEquals
import org.junit.Test

class SourceIndexMapperTest {
    private val summary = SourceBookSummary(
        ref = SourceBookRef(SourceAccount("conn", "user"), "library", "item"),
        title = "Dune",
        author = "Frank Herbert",
        seriesName = "Dune Chronicles",
        seriesPosition = 1.0,
        tags = listOf("Sci-Fi", "Favorites"),
    )

    @Test
    fun roundTripsAllFields() {
        val entity = SourceIndexMapper.toEntity(summary, indexedAtMs = 42L)

        assertEquals("conn", entity.connectionId)
        assertEquals("user", entity.userId)
        assertEquals("library", entity.libraryId)
        assertEquals("item", entity.itemId)
        assertEquals("dune\u0000frank herbert\u0000dune chronicles\u0000sci-fi\u0000favorites", entity.searchText)
        assertEquals(42L, entity.indexedAtMs)
        assertEquals(summary, SourceIndexMapper.toDomain(entity))
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :data:local:testDebugUnitTest --tests "com.omnitome.data.local.SourceIndexMapperTest" --console=plain`
Expected: FAIL to compile because the entities and mapper do not exist.

- [ ] **Step 3: Implement entities, DAO, and mapper**

`SourceIndexBookEntity.kt`:

```kotlin
package com.omnitome.data.local.db

import androidx.room.Entity

@Entity(
    tableName = "source_index_books",
    primaryKeys = ["connectionId", "userId", "libraryId", "itemId"],
)
data class SourceIndexBookEntity(
    val connectionId: String,
    val userId: String,
    val libraryId: String,
    val itemId: String,
    val title: String,
    val author: String?,
    val seriesName: String?,
    val seriesPosition: Double?,
    val tags: String,
    val searchText: String,
    val indexedAtMs: Long,
)
```

`SourceIndexSyncEntity.kt`:

```kotlin
package com.omnitome.data.local.db

import androidx.room.Entity

@Entity(
    tableName = "source_index_sync",
    primaryKeys = ["connectionId", "userId", "libraryId"],
)
data class SourceIndexSyncEntity(
    val connectionId: String,
    val userId: String,
    val libraryId: String,
    val lastSuccessAtMs: Long,
)
```

`SourceIndexDao.kt`:

```kotlin
package com.omnitome.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceIndexDao {
    @Query(
        "SELECT * FROM source_index_books WHERE connectionId = :connectionId AND userId = :userId " +
            "AND libraryId = :libraryId ORDER BY title COLLATE NOCASE ASC",
    )
    fun observeLibrary(connectionId: String, userId: String, libraryId: String): Flow<List<SourceIndexBookEntity>>

    @Query(
        "SELECT * FROM source_index_books WHERE connectionId = :connectionId AND userId = :userId " +
            "AND libraryId = :libraryId AND searchText LIKE :pattern ESCAPE '\\' " +
            "ORDER BY title COLLATE NOCASE ASC",
    )
    fun search(
        connectionId: String,
        userId: String,
        libraryId: String,
        pattern: String,
    ): Flow<List<SourceIndexBookEntity>>

    @Query(
        "SELECT lastSuccessAtMs FROM source_index_sync WHERE connectionId = :connectionId " +
            "AND userId = :userId AND libraryId = :libraryId",
    )
    suspend fun lastSuccessAtMs(connectionId: String, userId: String, libraryId: String): Long?

    @Transaction
    suspend fun replaceLibrary(books: List<SourceIndexBookEntity>, sync: SourceIndexSyncEntity) {
        deleteLibrary(sync.connectionId, sync.userId, sync.libraryId)
        insertBooks(books)
        upsertSync(sync)
    }

    @Query(
        "DELETE FROM source_index_books WHERE connectionId = :connectionId " +
            "AND userId = :userId AND libraryId = :libraryId",
    )
    suspend fun deleteLibrary(connectionId: String, userId: String, libraryId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBooks(books: List<SourceIndexBookEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSync(sync: SourceIndexSyncEntity)

    @Query("DELETE FROM source_index_books WHERE connectionId = :connectionId")
    suspend fun deleteBooksForAccount(connectionId: String)

    @Query("DELETE FROM source_index_sync WHERE connectionId = :connectionId")
    suspend fun deleteSyncForAccount(connectionId: String)

    @Transaction
    suspend fun deleteForAccount(connectionId: String) {
        deleteBooksForAccount(connectionId)
        deleteSyncForAccount(connectionId)
    }
}
```

`SourceIndexMapper.kt`:

```kotlin
package com.omnitome.data.local

import com.omnitome.data.local.db.IndexSearchText
import com.omnitome.data.local.db.IndexTagsCodec
import com.omnitome.data.local.db.SourceIndexBookEntity
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceBookSummary

object SourceIndexMapper {
    fun toEntity(summary: SourceBookSummary, indexedAtMs: Long): SourceIndexBookEntity = SourceIndexBookEntity(
        connectionId = summary.ref.account.connectionId,
        userId = summary.ref.account.userId,
        libraryId = summary.ref.libraryId,
        itemId = summary.ref.itemId,
        title = summary.title,
        author = summary.author,
        seriesName = summary.seriesName,
        seriesPosition = summary.seriesPosition,
        tags = IndexTagsCodec.encode(summary.tags),
        searchText = IndexSearchText.build(summary),
        indexedAtMs = indexedAtMs,
    )

    fun toDomain(entity: SourceIndexBookEntity): SourceBookSummary = SourceBookSummary(
        ref = SourceBookRef(
            account = SourceAccount(entity.connectionId, entity.userId),
            libraryId = entity.libraryId,
            itemId = entity.itemId,
        ),
        title = entity.title,
        author = entity.author,
        seriesName = entity.seriesName,
        seriesPosition = entity.seriesPosition,
        tags = IndexTagsCodec.decode(entity.tags),
    )
}
```

- [ ] **Step 4: Run mapper test to verify it passes**

Run: `./gradlew :data:local:testDebugUnitTest --tests "com.omnitome.data.local.SourceIndexMapperTest" --console=plain`
Expected: PASS.

- [ ] **Step 5: Register entities, DAO, and migration**

Edit `OmnitomeDatabase.kt`:

Add to the `entities` list:

```kotlin
        SourceIndexBookEntity::class,
        SourceIndexSyncEntity::class,
```

Change `version = 6` to `version = 7`, and add the DAO accessor after `downloadDao`:

```kotlin
    abstract fun sourceIndexDao(): SourceIndexDao
```

Add this migration inside the `companion object`, after `MIGRATION_5_6`:

```kotlin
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
```

Update `create` to include the new migration:

```kotlin
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7)
                .build()
```

- [ ] **Step 6: Update the existing full migration test list**

In `DatabaseMigrationTest.kt`, add `OmnitomeDatabase.MIGRATION_6_7` to the `.addMigrations(...)` list inside the v1-to-latest test (line ~169-175) so the database can open at schema 7.

- [ ] **Step 7: Write the migration test**

In `DatabaseMigrationTest.kt`, add this method before `insertMultipartFixture`:

```kotlin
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

        helper.runMigrationsAndValidate(TEST_DB, 7, true, OmnitomeDatabase.MIGRATION_6_7).use { db ->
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
```

- [ ] **Step 8: Write the persistence tests**

`data/local/src/androidTest/kotlin/com/omnitome/data/local/db/SourceIndexPersistenceTest.kt`:

```kotlin
package com.omnitome.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SourceIndexPersistenceTest {
    private lateinit var db: OmnitomeDatabase
    private lateinit var dao: SourceIndexDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, OmnitomeDatabase::class.java).build()
        dao = db.sourceIndexDao()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun replaceIsolatesAccountsAndLibraries() = runBlocking {
        val primary = book("conn", "user", "lib", "item-1", "Dune", "Frank Herbert", "Dune", listOf("Sci-Fi"))
        val otherLibrary = book("conn", "user", "other", "item-2", "Other", "Someone", null, emptyList())
        val otherAccount = book("conn-2", "user", "lib", "item-3", "Elsewhere", "Nobody", null, emptyList())

        dao.replaceLibrary(listOf(primary), sync("conn", "user", "lib"))
        dao.replaceLibrary(listOf(otherLibrary), sync("conn", "user", "other"))
        dao.replaceLibrary(listOf(otherAccount), sync("conn-2", "user", "lib"))

        val rows = dao.observeLibrary("conn", "user", "lib").first()
        assertEquals(listOf("Dune"), rows.map { it.title })
    }

    @Test
    fun replaceReplacesRatherThanAppends() = runBlocking {
        dao.replaceLibrary(listOf(book("conn", "user", "lib", "a", "Old", null, null, emptyList())), sync("conn", "user", "lib"))
        dao.replaceLibrary(listOf(book("conn", "user", "lib", "b", "New", null, null, emptyList())), sync("conn", "user", "lib"))

        val rows = dao.observeLibrary("conn", "user", "lib").first()
        assertEquals(listOf("New"), rows.map { it.title })
        assertEquals(1L, dao.lastSuccessAtMs("conn", "user", "lib"))
    }

    @Test
    fun searchMatchesTitleAuthorSeriesAndTagsCaseInsensitively() = runBlocking {
        val dune = book("conn", "user", "lib", "a", "Dune", "Frank Herbert", "Chronicles", listOf("Sci-Fi"))
        dao.replaceLibrary(listOf(dune), sync("conn", "user", "lib"))

        assertEquals(1, dao.search("conn", "user", "lib", pattern("dune")).first().size)
        assertEquals(1, dao.search("conn", "user", "lib", pattern("FRANK")).first().size)
        assertEquals(1, dao.search("conn", "user", "lib", pattern("chronicles")).first().size)
        assertEquals(1, dao.search("conn", "user", "lib", pattern("sci-fi")).first().size)
        assertTrue(dao.search("conn", "user", "lib", pattern("missing")).first().isEmpty())
    }

    @Test
    fun searchTreatsWildcardsLiterally() = runBlocking {
        val book = book("conn", "user", "lib", "a", "100% Done", null, null, emptyList())
        dao.replaceLibrary(listOf(book), sync("conn", "user", "lib"))

        assertEquals(1, dao.search("conn", "user", "lib", "%100\\% done%").first().size)
        assertTrue(dao.search("conn", "user", "lib", "%100x done%").first().isEmpty())
    }

    @Test
    fun deleteForAccountClearsRowsAndSync() = runBlocking {
        dao.replaceLibrary(listOf(book("conn", "user", "lib", "a", "Dune", null, null, emptyList())), sync("conn", "user", "lib"))

        dao.deleteForAccount("conn")

        assertTrue(dao.observeLibrary("conn", "user", "lib").first().isEmpty())
        assertEquals(null, dao.lastSuccessAtMs("conn", "user", "lib"))
    }

    private fun pattern(query: String): String = "%$query%"

    private fun sync(connectionId: String, userId: String, libraryId: String): SourceIndexSyncEntity =
        SourceIndexSyncEntity(connectionId, userId, libraryId, 1L)

    private fun book(
        connectionId: String,
        userId: String,
        libraryId: String,
        itemId: String,
        title: String,
        author: String?,
        seriesName: String?,
        tags: List<String>,
    ): SourceIndexBookEntity {
        val summary = com.omnitome.model.source.SourceBookSummary(
            ref = com.omnitome.model.source.SourceBookRef(
                com.omnitome.model.source.SourceAccount(connectionId, userId),
                libraryId,
                itemId,
            ),
            title = title,
            author = author,
            seriesName = seriesName,
            tags = tags,
        )
        return com.omnitome.data.local.SourceIndexMapper.toEntity(summary, indexedAtMs = 1L)
    }
}
```

- [ ] **Step 9: Generate the Room schema and run unit tests**

Run: `./gradlew :data:local:testDebugUnitTest --console=plain`
Expected: PASS. This also writes `data/local/schemas/com.omnitome.data.local.db.OmnitomeDatabase/7.json`; commit it.

Run (if an emulator/device is available): `./gradlew :data:local:connectedDebugAndroidTest --console=plain`
Expected: PASS, or report that instrumentation requires a device.

- [ ] **Step 10: Commit**

```bash
git add data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexBookEntity.kt \
  data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexSyncEntity.kt \
  data/local/src/main/kotlin/com/omnitome/data/local/db/SourceIndexDao.kt \
  data/local/src/main/kotlin/com/omnitome/data/local/SourceIndexMapper.kt \
  data/local/src/main/kotlin/com/omnitome/data/local/db/OmnitomeDatabase.kt \
  data/local/src/test/kotlin/com/omnitome/data/local/SourceIndexMapperTest.kt \
  data/local/src/androidTest/kotlin/com/omnitome/data/local/db/DatabaseMigrationTest.kt \
  data/local/src/androidTest/kotlin/com/omnitome/data/local/db/SourceIndexPersistenceTest.kt \
  data/local/schemas/com.omnitome.data.local.db.OmnitomeDatabase/7.json
git commit -m "feat: add persisted source index schema"
```

---

### Task 4: Remote library index repository and wiring

**Files:**
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/RemoteLibraryIndex.kt`
- Create: `data/local/src/main/kotlin/com/omnitome/data/local/RemoteLibraryIndexRepository.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryFactory.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`
- Test: `data/local/src/test/kotlin/com/omnitome/data/local/RemoteLibraryIndexRepositoryTest.kt`

**Interfaces:**
- Consumes: `SourceIndexDao`, `SourceIndexMapper`, `IndexSearchText`.
- Produces: `RemoteLibraryIndex` interface and `RemoteLibraryIndexRepository` implementation; `LocalData.remoteIndex`; `AppContainer.remoteLibraryIndex`.

- [ ] **Step 1: Write the failing repository test**

`data/local/src/test/kotlin/com/omnitome/data/local/RemoteLibraryIndexRepositoryTest.kt`:

```kotlin
package com.omnitome.data.local

import com.omnitome.data.local.db.SourceIndexBookEntity
import com.omnitome.data.local.db.SourceIndexDao
import com.omnitome.data.local.db.SourceIndexSyncEntity
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceBookSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class RemoteLibraryIndexRepositoryTest {
    private val account = SourceAccount("conn", "user")
    private val summary = SourceBookSummary(
        ref = SourceBookRef(account, "lib", "item"),
        title = "Dune",
        author = "Frank Herbert",
    )

    @Test
    fun replaceMapsSummariesAndWritesSyncMarker() = runBlocking {
        val dao = RecordingDao()
        val repository = RemoteLibraryIndexRepository(dao)

        repository.replaceLibrary(account, "lib", listOf(summary), syncedAtMs = 99L)

        assertEquals(1, dao.replaced?.first?.size)
        assertEquals("dune\u0000frank herbert", dao.replaced?.first?.single()?.searchText)
        assertEquals(SourceIndexSyncEntity("conn", "user", "lib", 99L), dao.replaced?.second)
    }

    @Test
    fun searchDelegatesWithEscapedPattern() {
        val dao = RecordingDao()
        val repository = RemoteLibraryIndexRepository(dao)

        repository.search(account, "lib", "100%_done")

        assertEquals("%100\\%\\_done%", dao.lastPattern)
    }

    private class RecordingDao : SourceIndexDao {
        var replaced: Pair<List<SourceIndexBookEntity>, SourceIndexSyncEntity>? = null
        var lastPattern: String? = null

        override fun observeLibrary(connectionId: String, userId: String, libraryId: String): Flow<List<SourceIndexBookEntity>> =
            flowOf(emptyList())

        override fun search(
            connectionId: String,
            userId: String,
            libraryId: String,
            pattern: String,
        ): Flow<List<SourceIndexBookEntity>> {
            lastPattern = pattern
            return flowOf(emptyList())
        }

        override suspend fun lastSuccessAtMs(connectionId: String, userId: String, libraryId: String): Long? = null

        override suspend fun replaceLibrary(books: List<SourceIndexBookEntity>, sync: SourceIndexSyncEntity) {
            replaced = books to sync
        }

        override suspend fun deleteLibrary(connectionId: String, userId: String, libraryId: String) = Unit

        override suspend fun insertBooks(books: List<SourceIndexBookEntity>) = Unit

        override suspend fun upsertSync(sync: SourceIndexSyncEntity) = Unit

        override suspend fun deleteBooksForAccount(connectionId: String) = Unit

        override suspend fun deleteSyncForAccount(connectionId: String) = Unit
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :data:local:testDebugUnitTest --tests "com.omnitome.data.local.RemoteLibraryIndexRepositoryTest" --console=plain`
Expected: FAIL to compile because `RemoteLibraryIndexRepository` does not exist.

- [ ] **Step 3: Implement the interface and repository**

`RemoteLibraryIndex.kt`:

```kotlin
package com.omnitome.data.local

import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import kotlinx.coroutines.flow.Flow

interface RemoteLibraryIndex {
    fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>>
    fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>>
    suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long?
    suspend fun replaceLibrary(
        account: SourceAccount,
        libraryId: String,
        books: List<SourceBookSummary>,
        syncedAtMs: Long,
    )
    suspend fun deleteForAccount(connectionId: String)
}
```

`RemoteLibraryIndexRepository.kt`:

```kotlin
package com.omnitome.data.local

import com.omnitome.data.local.db.IndexSearchText
import com.omnitome.data.local.db.SourceIndexDao
import com.omnitome.data.local.db.SourceIndexSyncEntity
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RemoteLibraryIndexRepository(private val dao: SourceIndexDao) : RemoteLibraryIndex {
    override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> =
        dao.observeLibrary(account.connectionId, account.userId, libraryId)
            .map { rows -> rows.map(SourceIndexMapper::toDomain) }

    override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> =
        dao.search(account.connectionId, account.userId, libraryId, IndexSearchText.likePattern(query))
            .map { rows -> rows.map(SourceIndexMapper::toDomain) }

    override suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long? =
        dao.lastSuccessAtMs(account.connectionId, account.userId, libraryId)

    override suspend fun replaceLibrary(
        account: SourceAccount,
        libraryId: String,
        books: List<SourceBookSummary>,
        syncedAtMs: Long,
    ) {
        dao.replaceLibrary(
            books.map { SourceIndexMapper.toEntity(it, syncedAtMs) },
            SourceIndexSyncEntity(account.connectionId, account.userId, libraryId, syncedAtMs),
        )
    }

    override suspend fun deleteForAccount(connectionId: String) {
        dao.deleteForAccount(connectionId)
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `./gradlew :data:local:testDebugUnitTest --tests "com.omnitome.data.local.RemoteLibraryIndexRepositoryTest" --console=plain`
Expected: PASS.

- [ ] **Step 5: Wire into `createLocalData` and `AppContainer`**

In `LocalLibraryFactory.kt`, add `import com.omnitome.data.local.RemoteLibraryIndex` is unnecessary (same package). Add to `LocalData`:

```kotlin
    val remoteIndex: RemoteLibraryIndex,
```

Place it after `downloads`, and in the returned `LocalData(...)` add:

```kotlin
        remoteIndex = RemoteLibraryIndexRepository(database.sourceIndexDao()),
```

In `AppContainer.kt`, add after `val offlineDownloadRepository = localData.downloads`:

```kotlin
    val remoteLibraryIndex = localData.remoteIndex
```

- [ ] **Step 6: Run module tests to verify compilation**

Run: `./gradlew :data:local:testDebugUnitTest --console=plain`
Expected: PASS.

- [ ] **Step 7: Commit**

```bash
git add data/local/src/main/kotlin/com/omnitome/data/local/RemoteLibraryIndex.kt \
  data/local/src/main/kotlin/com/omnitome/data/local/RemoteLibraryIndexRepository.kt \
  data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryFactory.kt \
  data/local/src/test/kotlin/com/omnitome/data/local/RemoteLibraryIndexRepositoryTest.kt \
  app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt
git commit -m "feat: add remote library index repository"
```

---

### Task 5: Catalog-backed imported IDs

**Files:**
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/db/CatalogDao.kt`
- Modify: `data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryRepository.kt`
- Test: `data/local/src/test/kotlin/com/omnitome/data/local/db/ProgressPersistenceTest.kt` (fake must implement the new method)
- Test: `data/local/src/test/kotlin/com/omnitome/data/local/LocalLibraryRepositoryTest.kt`

**Interfaces:**
- Produces: `CatalogDao.observeImportedSourceIds(connectionId: String): Flow<List<String>>` and `LocalLibraryRepository.observeImportedSourceBookIds(connectionId: String): Flow<Set<String>>`.

- [ ] **Step 1: Write the failing instrumented test**

`data/local/src/androidTest/kotlin/com/omnitome/data/local/db/CatalogImportedIdsTest.kt`:

```kotlin
package com.omnitome.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogImportedIdsTest {
    private lateinit var db: OmnitomeDatabase

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, OmnitomeDatabase::class.java).build()
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun returnsOnlyTheRequestedConnectionsSourceBooks() = runBlocking {
        val dao = db.catalogDao()
        dao.upsertBook(book("a", "conn"))
        dao.upsertBook(book("b", "other"))
        dao.upsertBook(book("c", null))

        assertEquals(listOf("a"), dao.observeImportedSourceIds("conn").first())
    }

    private fun book(id: String, connectionId: String?) = BookEntity(
        id = id,
        title = id,
        author = null,
        seriesName = null,
        seriesPosition = null,
        description = null,
        coverUri = null,
        totalDurationMs = 1,
        addedAtMs = 1,
        lastPlayedAtMs = null,
        sourceConnectionId = connectionId,
    )
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `./gradlew :data:local:compileDebugAndroidTestKotlin --console=plain`
Expected: FAIL to compile because `observeImportedSourceIds` does not exist. (Full execution needs a device: `./gradlew :data:local:connectedDebugAndroidTest`.)

- [ ] **Step 3: Add the DAO query**

In `CatalogDao.kt`, add near `booksForSource`:

```kotlin
    @Query("SELECT id FROM books WHERE sourceConnectionId = :connectionId")
    fun observeImportedSourceIds(connectionId: String): Flow<List<String>>
```

- [ ] **Step 4: Update the existing fake DAO**

In `ProgressPersistenceTest.kt` (`RecordingDao`), add an override so the interface compiles:

```kotlin
        override fun observeImportedSourceIds(connectionId: String): Flow<List<String>> = flowOf(emptyList())
```

- [ ] **Step 5: Add the repository method**

In `LocalLibraryRepository.kt`, add below `observeBooks()`:

```kotlin
    fun observeImportedSourceBookIds(connectionId: String): Flow<Set<String>> =
        dao.observeImportedSourceIds(connectionId).map { it.toSet() }
```

- [ ] **Step 6: Run tests to verify they pass**

Run: `./gradlew :data:local:testDebugUnitTest :data:local:compileDebugAndroidTestKotlin --console=plain`
Expected: PASS. Run `./gradlew :data:local:connectedDebugAndroidTest --console=plain` when a device is available.

- [ ] **Step 7: Commit**

```bash
git add data/local/src/main/kotlin/com/omnitome/data/local/db/CatalogDao.kt \
  data/local/src/main/kotlin/com/omnitome/data/local/LocalLibraryRepository.kt \
  data/local/src/test/kotlin/com/omnitome/data/local/db/ProgressPersistenceTest.kt \
  data/local/src/androidTest/kotlin/com/omnitome/data/local/db/CatalogImportedIdsTest.kt
git commit -m "feat: expose catalog imported source ids"
```

---

### Task 6: Remote catalog gateway and index cleanup on detach

**Files:**
- Create: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteCatalogGateway.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/RemoteConnectionCoordinator.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`

**Interfaces:**
- Consumes: `RemoteConnectionState`, `RemoteLibraryIndex`.
- Produces: `RemoteCatalogGateway` implemented by `RemoteConnectionCoordinator`; `RemoteConnectionCoordinator` constructor gains `deleteIndexForAccount: suspend (String) -> Unit = {}`.

- [ ] **Step 1: Create the gateway interface**

`RemoteCatalogGateway.kt`:

```kotlin
package com.omnitome.app.ui.remote

import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.model.Book
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceLibrary
import com.omnitome.model.source.SourcePage
import kotlinx.coroutines.flow.StateFlow

interface RemoteCatalogGateway {
    val connection: StateFlow<RemoteConnectionState>
    suspend fun libraries(): Result<List<SourceLibrary>>
    suspend fun books(libraryId: String, page: Int): Result<SourcePage>
    suspend fun selectLibrary(libraryId: String?): Result<Unit>
    suspend fun importBook(ref: SourceBookRef): Result<Book>
}
```

- [ ] **Step 2: Implement it on the coordinator**

In `RemoteConnectionCoordinator.kt`:

Change the class declaration to implement the interface:

```kotlin
class RemoteConnectionCoordinator(
    context: Context,
    private val scope: CoroutineScope,
    private val localLibrary: LocalLibraryRepository,
    private val recordsRepository: RecordsRepository,
    private val playbackController: PlaybackController,
    private val onResolverChanged: (RemotePlaybackResolver?) -> Unit,
    private val onDownloadBackendChanged: (AudiobookshelfDownloadBackend?) -> Unit = {},
    private val preserveOfflineBooksForAccount: suspend (String) -> Set<String> = { emptySet() },
    private val onPlaybackStopped: () -> Unit = {},
    private val deleteIndexForAccount: suspend (String) -> Unit = {},
) : com.omnitome.app.ui.remote.RemoteCatalogGateway {
```

Add the `connection` alias right after `val state`:

```kotlin
    override val connection: StateFlow<RemoteConnectionState> get() = state
```

Mark the existing methods `override`: `libraries()`, `books(...)`, `selectLibrary(...)`, `importBook(...)`.

In `detachRemoteCatalog`, after the `localLibrary.deleteBooksForSource(...)` call, add:

```kotlin
        try { deleteIndexForAccount(connectionId) } catch (_: Exception) { }
```

- [ ] **Step 3: Wire the cleanup lambda in `AppContainer`**

In `AppContainer.kt`, add to the `RemoteConnectionCoordinator(...)` constructor call:

```kotlin
        deleteIndexForAccount = { connectionId -> localData.remoteIndex.deleteForAccount(connectionId) },
```

- [ ] **Step 4: Verify compilation**

Run: `./gradlew :app:compileDebugKotlin --console=plain`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteCatalogGateway.kt \
  app/src/main/kotlin/com/omnitome/app/di/RemoteConnectionCoordinator.kt \
  app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt
git commit -m "feat: expose remote catalog gateway and clear index on detach"
```

---

### Task 7: Remote library index syncer

**Files:**
- Create: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryIndexSyncer.kt`
- Test: `app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryIndexSyncerTest.kt`

**Interfaces:**
- Consumes: `RemoteLibraryIndex`, `Result<SourcePage>`, `SourcePage`, `SourceAccount`, `SourceBookSummary`.
- Produces: `IndexSyncOutcome(bookCount: Int, syncedAtMs: Long)`, `RemoteLibraryIndexSyncer.isStale(lastSuccessAtMs: Long?): Boolean`, `RemoteLibraryIndexSyncer.sync(account, libraryId): Result<IndexSyncOutcome>`, `DEFAULT_STALE_AFTER_MS`, `DEFAULT_MAX_PAGES`.

- [ ] **Step 1: Write the failing tests**

`RemoteLibraryIndexSyncerTest.kt`:

```kotlin
package com.omnitome.app.ui.remote

import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourcePage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteLibraryIndexSyncerTest {
    private val account = SourceAccount("conn", "user")

    @Test
    fun fetchesEveryPageAndReplacesOnce() = runTest {
        val index = FakeIndex()
        val pages = mapOf(
            0 to Result.success(SourcePage(listOf(summary("a"), summary("b")), nextPage = 1)),
            1 to Result.success(SourcePage(listOf(summary("c")), nextPage = null)),
        )
        val syncer = RemoteLibraryIndexSyncer(index, { _, page -> pages.getValue(page) }, now = { 500L })

        val result = syncer.sync(account, "lib")

        assertEquals(IndexSyncOutcome(bookCount = 3, syncedAtMs = 500L), result.getOrThrow())
        assertEquals(1, index.replaceCalls)
        assertEquals(3, index.replaced.single().size)
    }

    @Test
    fun pageFailureKeepsExistingIndex() = runTest {
        val index = FakeIndex()
        val syncer = RemoteLibraryIndexSyncer(
            index,
            { _, page -> if (page == 0) Result.success(SourcePage(listOf(summary("a")), nextPage = 1)) else Result.failure(IllegalStateException("boom")) },
            now = { 500L },
        )

        val result = syncer.sync(account, "lib")

        assertTrue(result.isFailure)
        assertEquals(0, index.replaceCalls)
    }

    @Test
    fun excessivePagesAbortWithoutWriting() = runTest {
        val index = FakeIndex()
        val syncer = RemoteLibraryIndexSyncer(
            index,
            { _, page -> Result.success(SourcePage(listOf(summary("a")), nextPage = page + 1)) },
            maxPages = 3,
        )

        val result = syncer.sync(account, "lib")

        assertTrue(result.isFailure)
        assertEquals(0, index.replaceCalls)
    }

    @Test
    fun cancelledSyncWritesNothing() = runTest {
        val index = FakeIndex()
        val gate = CompletableDeferred<Result<SourcePage>>()
        val syncer = RemoteLibraryIndexSyncer(index, { _, _ -> gate.await() })
        val job = launch { syncer.sync(account, "lib") }

        job.cancel()
        job.join()

        assertEquals(0, index.replaceCalls)
    }

    @Test
    fun stalenessUsesTheTwentyFourHourThreshold() {
        val now = 1_000_000_000_000L
        val syncer = RemoteLibraryIndexSyncer(FakeIndex(), { _, _ -> Result.success(SourcePage(emptyList(), null)) }, now = { now })

        assertTrue(syncer.isStale(null))
        assertFalse(syncer.isStale(now - RemoteLibraryIndexSyncer.DEFAULT_STALE_AFTER_MS + 1))
        assertTrue(syncer.isStale(now - RemoteLibraryIndexSyncer.DEFAULT_STALE_AFTER_MS - 1))
    }

    private fun summary(itemId: String): SourceBookSummary = SourceBookSummary(
        ref = SourceBookRef(account, "lib", itemId),
        title = itemId,
        author = null,
    )

    private class FakeIndex : RemoteLibraryIndex {
        var replaceCalls = 0
        var replaced: List<List<SourceBookSummary>> = emptyList()
        private val rows = MutableStateFlow<List<SourceBookSummary>>(emptyList())

        override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> = rows
        override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> = rows
        override suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long? = null
        override suspend fun replaceLibrary(
            account: SourceAccount,
            libraryId: String,
            books: List<SourceBookSummary>,
            syncedAtMs: Long,
        ) {
            replaceCalls++
            replaced = replaced + listOf(books)
        }
        override suspend fun deleteForAccount(connectionId: String) = Unit
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "com.omnitome.app.ui.remote.RemoteLibraryIndexSyncerTest" --console=plain`
Expected: FAIL to compile because `RemoteLibraryIndexSyncer` and `IndexSyncOutcome` do not exist.

- [ ] **Step 3: Implement the syncer**

`RemoteLibraryIndexSyncer.kt`:

```kotlin
package com.omnitome.app.ui.remote

import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourcePage
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class IndexSyncOutcome(val bookCount: Int, val syncedAtMs: Long)

class RemoteLibraryIndexSyncer(
    private val index: RemoteLibraryIndex,
    private val fetchPage: suspend (libraryId: String, page: Int) -> Result<SourcePage>,
    private val now: () -> Long = System::currentTimeMillis,
    private val staleAfterMs: Long = DEFAULT_STALE_AFTER_MS,
    private val maxPages: Int = DEFAULT_MAX_PAGES,
) {
    fun isStale(lastSuccessAtMs: Long?): Boolean =
        lastSuccessAtMs == null || now() - lastSuccessAtMs > staleAfterMs

    suspend fun sync(account: SourceAccount, libraryId: String): Result<IndexSyncOutcome> {
        val accumulated = mutableListOf<SourceBookSummary>()
        var page = 0
        while (true) {
            if (page >= maxPages) {
                return Result.failure(IllegalStateException("Remote library index exceeded $maxPages pages"))
            }
            currentCoroutineContext().ensureActive()
            val sourcePage = fetchPage(libraryId, page).getOrElse { return Result.failure(it) }
            accumulated += sourcePage.items
            page = sourcePage.nextPage ?: break
        }
        val syncedAtMs = now()
        index.replaceLibrary(account, libraryId, accumulated, syncedAtMs)
        return Result.success(IndexSyncOutcome(accumulated.size, syncedAtMs))
    }

    companion object {
        const val DEFAULT_STALE_AFTER_MS = 24 * 60 * 60 * 1000L
        const val DEFAULT_MAX_PAGES = 1_000
    }
}
```

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.omnitome.app.ui.remote.RemoteLibraryIndexSyncerTest" --console=plain`
Expected: PASS.

- [ ] **Step 5: Commit**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryIndexSyncer.kt \
  app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryIndexSyncerTest.kt
git commit -m "feat: add remote library index syncer"
```

---

### Task 8: RemoteLibraryViewModel and screen

**Files:**
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModel.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryScreen.kt`
- Modify: `app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt`
- Test: `app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModelTest.kt`
- Test: `app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryScreenTest.kt`

This task changes the ViewModel state contract and the screen that consumes it together, so the app stays compilable after the commit.

**Interfaces:**
- Consumes: `RemoteCatalogGateway`, `RemoteLibraryIndex`, `RemoteLibraryIndexSyncer`, `LocalLibraryRepository.observeImportedSourceBookIds`.
- Produces: `RemoteLibraryViewModel(gateway, index, syncer, observeImportedIds)`, the new `RemoteLibraryUiState` shape with `isSyncing`, `lastSyncedAtMs`, `isStale`, `neverSynced`, `syncErrorMessage`, `books`, `importedIds`, and the helpers `remoteLibraryStatusMessage(state)` / `remoteLibraryEmptyMessage(state, hasQuery)`.

- [ ] **Step 1: Write the failing tests**

`RemoteLibraryViewModelTest.kt`:

```kotlin
package com.omnitome.app.ui.remote

import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.data.remote.ConnectionConfig
import com.omnitome.data.remote.ServerAddress
import com.omnitome.model.Book
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourceLibrary
import com.omnitome.model.source.SourcePage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteLibraryViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun neverSyncedLibraryStartsSync() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = null }
        val vm = viewModel(gateway, index)

        gateway.connection.value = connected()

        advanceUntilIdle()
        assertEquals(1, index.replaceCalls)
        assertFalse(vm.catalog.value.neverSynced)
        assertFalse(vm.catalog.value.isSyncing)
    }

    @Test
    fun freshIndexDoesNotSyncOnEntry() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connection.value = connected()

        advanceUntilIdle()
        assertEquals(0, index.replaceCalls)
        assertFalse(vm.catalog.value.isStale)
    }

    @Test
    fun staleIndexSyncsOnEntry() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 0L }
        val vm = viewModel(gateway, index, now = RemoteLibraryIndexSyncer.DEFAULT_STALE_AFTER_MS + 1)

        gateway.connection.value = connected()

        advanceUntilIdle()
        assertEquals(1, index.replaceCalls)
    }

    @Test
    fun manualRefreshSyncsEvenWhenFresh() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connection.value = connected()
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()

        assertEquals(1, index.replaceCalls)
    }

    @Test
    fun searchPropagatesToIndexAndPublishesRows() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply {
            lastSuccess = 1_000L
            searchRows.value = listOf(summary("dune"))
        }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connection.value = connected()
        advanceUntilIdle()
        vm.setSearchQuery("dune")
        advanceUntilIdle()

        assertTrue(index.searchCalls >= 1)
        assertEquals(listOf("dune"), vm.catalog.value.books.map { it.title })
    }

    @Test
    fun disconnectClearsIndexState() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = viewModel(gateway, index, now = 1_000L)

        gateway.connection.value = connected()
        advanceUntilIdle()
        gateway.connection.value = RemoteConnectionState(errorMessage = "Remote session expired; reconnect required")
        advanceUntilIdle()

        assertEquals(null, vm.catalog.value.selectedLibraryId)
        assertTrue(vm.catalog.value.books.isEmpty())
    }

    @Test
    fun importedIdsAreExposed() = runTest(dispatcher) {
        val gateway = FakeGateway()
        val index = FakeIndex().apply { lastSuccess = 1_000L }
        val vm = RemoteLibraryViewModel(
            gateway = gateway,
            index = index,
            syncer = syncer(index),
            observeImportedIds = { MutableStateFlow(setOf("source:x")) },
        )

        gateway.connection.value = connected()
        advanceUntilIdle()

        assertEquals(setOf("source:x"), vm.catalog.value.importedIds)
    }

    private fun viewModel(
        gateway: FakeGateway,
        index: FakeIndex,
        now: Long = 1_000L,
    ): RemoteLibraryViewModel = RemoteLibraryViewModel(
        gateway = gateway,
        index = index,
        syncer = syncer(index, now),
        observeImportedIds = { MutableStateFlow(emptySet()) },
    )

    private fun syncer(index: FakeIndex, now: Long = 1_000L): RemoteLibraryIndexSyncer =
        RemoteLibraryIndexSyncer(index, { _, _ -> Result.success(SourcePage(emptyList(), null)) }, now = { now })

    private fun summary(title: String): SourceBookSummary = SourceBookSummary(
        ref = SourceBookRef(SourceAccount("conn", "user"), "lib", title),
        title = title,
        author = null,
    )

    private fun connected(): RemoteConnectionState = RemoteConnectionState(
        config = ConnectionConfig(
            connectionId = "conn",
            address = ServerAddress.parse("https://audiobooks.example.test"),
            username = "user",
            userId = "user",
            libraryId = "lib",
        ),
    )

    private class FakeGateway : RemoteCatalogGateway {
        override val connection = MutableStateFlow(RemoteConnectionState())
        override suspend fun libraries(): Result<List<SourceLibrary>> =
            Result.success(listOf(SourceLibrary("lib", "Library")))
        override suspend fun books(libraryId: String, page: Int): Result<SourcePage> =
            Result.success(SourcePage(emptyList(), null))
        override suspend fun selectLibrary(libraryId: String?): Result<Unit> = Result.success(Unit)
        override suspend fun importBook(ref: SourceBookRef): Result<Book> =
            Result.failure(IllegalStateException("unused"))
    }

    private class FakeIndex : RemoteLibraryIndex {
        val libraryRows = MutableStateFlow<List<SourceBookSummary>>(emptyList())
        val searchRows = MutableStateFlow<List<SourceBookSummary>>(emptyList())
        var lastSuccess: Long? = null
        var replaceCalls = 0
        var searchCalls = 0

        override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> = libraryRows
        override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> {
            searchCalls++
            return searchRows
        }
        override suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long? = lastSuccess
        override suspend fun replaceLibrary(
            account: SourceAccount,
            libraryId: String,
            books: List<SourceBookSummary>,
            syncedAtMs: Long,
        ) {
            replaceCalls++
            lastSuccess = syncedAtMs
        }
        override suspend fun deleteForAccount(connectionId: String) = Unit
    }
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "com.omnitome.app.ui.remote.RemoteLibraryViewModelTest" --console=plain`
Expected: FAIL to compile because the ViewModel constructor and state fields differ.

- [ ] **Step 3: Rewrite the ViewModel**

Replace `RemoteLibraryViewModel.kt` with:

```kotlin
package com.omnitome.app.ui.remote

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.app.di.appViewModelFactory
import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.data.remote.NotAuthenticatedException
import com.omnitome.data.remote.RemoteHttpException
import com.omnitome.data.remote.RemoteSecurityException
import com.omnitome.data.remote.RemoteUnsupportedPlaybackException
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourceIdentity
import com.omnitome.model.source.SourceLibrary
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class RemoteLibraryUiState(
    val libraries: List<SourceLibrary> = emptyList(),
    val selectedLibraryId: String? = null,
    val books: List<SourceBookSummary> = emptyList(),
    val searchQuery: String = "",
    val isLoading: Boolean = false,
    val isSyncing: Boolean = false,
    val lastSyncedAtMs: Long? = null,
    val isStale: Boolean = false,
    val neverSynced: Boolean = false,
    val importingIds: Set<String> = emptySet(),
    val importedIds: Set<String> = emptySet(),
    val errorMessage: String? = null,
    val syncErrorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class RemoteLibraryViewModel(
    private val gateway: RemoteCatalogGateway,
    private val index: RemoteLibraryIndex,
    private val syncer: RemoteLibraryIndexSyncer,
    private val observeImportedIds: (String) -> Flow<Set<String>>,
) : ViewModel() {
    private val _catalog = MutableStateFlow(RemoteLibraryUiState())

    val catalog: StateFlow<RemoteLibraryUiState> = _catalog.asStateFlow()
    val connection: StateFlow<RemoteConnectionState> = gateway.connection

    private var loadedConnectionId: String? = null
    private var indexJob: Job? = null
    private var syncJob: Job? = null
    private var importedJob: Job? = null

    init {
        viewModelScope.launch {
            gateway.connection.collectLatest { state ->
                val config = state.config
                if (!state.isConnected || config == null) {
                    reset()
                } else if (loadedConnectionId != config.connectionId) {
                    loadedConnectionId = config.connectionId
                    _catalog.value = RemoteLibraryUiState()
                    loadLibraries(SourceAccount(config.connectionId, config.userId), config.libraryId)
                }
            }
        }
    }

    fun setSearchQuery(query: String) {
        _catalog.update { it.copy(searchQuery = query) }
    }

    fun refresh() {
        val config = connection.value.config ?: return
        val libraryId = _catalog.value.selectedLibraryId ?: return
        if (_catalog.value.isSyncing) return
        startSync(SourceAccount(config.connectionId, config.userId), libraryId)
    }

    fun selectLibrary(libraryId: String) {
        if (_catalog.value.isLoading) return
        val config = connection.value.config ?: return
        viewModelScope.launch {
            val result = gateway.selectLibrary(libraryId)
            if (result.isFailure) {
                showError(result.exceptionOrNull())
                return@launch
            }
            _catalog.update {
                it.copy(
                    selectedLibraryId = libraryId,
                    books = emptyList(),
                    lastSyncedAtMs = null,
                    isStale = false,
                    neverSynced = true,
                    syncErrorMessage = null,
                    errorMessage = null,
                )
            }
            startIndex(SourceAccount(config.connectionId, config.userId), libraryId)
        }
    }

    fun importBook(summary: SourceBookSummary) {
        val id = SourceIdentity.bookId(summary.ref)
        val state = _catalog.value
        if (id in state.importedIds || id in state.importingIds) return
        _catalog.update { it.copy(importingIds = it.importingIds + id, errorMessage = null) }
        viewModelScope.launch {
            try {
                val result = gateway.importBook(summary.ref)
                result.onSuccess {
                    _catalog.update { current ->
                        current.copy(
                            importingIds = current.importingIds - id,
                            importedIds = current.importedIds + id,
                        )
                    }
                }.onFailure { error ->
                    showError(error)
                    _catalog.update { current -> current.copy(importingIds = current.importingIds - id) }
                }
            } catch (cancelled: CancellationException) {
                _catalog.update { current -> current.copy(importingIds = current.importingIds - id) }
                throw cancelled
            }
        }
    }

    fun clearError() {
        _catalog.update { it.copy(errorMessage = null, syncErrorMessage = null) }
    }

    private suspend fun loadLibraries(account: SourceAccount, preferredLibraryId: String?) {
        _catalog.update { it.copy(isLoading = true, errorMessage = null) }
        val result = gateway.libraries()
        result.onSuccess { libraries ->
            val selected = preferredLibraryId?.takeIf { id -> libraries.any { it.id == id } }
                ?: libraries.firstOrNull()?.id
            _catalog.update { it.copy(libraries = libraries, selectedLibraryId = selected, isLoading = false) }
            if (selected != null) startIndex(account, selected)
        }.onFailure { error ->
            _catalog.update { it.copy(isLoading = false, errorMessage = error.toUserMessage()) }
        }
    }

    private fun startIndex(account: SourceAccount, libraryId: String) {
        indexJob?.cancel()
        syncJob?.cancel()
        importedJob?.cancel()
        indexJob = viewModelScope.launch {
            _catalog.map { it.searchQuery }
                .distinctUntilChanged()
                .debounce(SEARCH_DEBOUNCE_MS)
                .flatMapLatest { query ->
                    if (query.isBlank()) index.observeLibrary(account, libraryId)
                    else index.search(account, libraryId, query)
                }
                .collect { books -> _catalog.update { it.copy(books = books) } }
        }
        importedJob = viewModelScope.launch {
            observeImportedIds(account.connectionId).collect { ids ->
                _catalog.update { it.copy(importedIds = ids) }
            }
        }
        viewModelScope.launch {
            val lastSuccess = index.lastSuccessAtMs(account, libraryId)
            if (_catalog.value.selectedLibraryId != libraryId) return@launch
            val stale = syncer.isStale(lastSuccess)
            _catalog.update {
                it.copy(
                    lastSyncedAtMs = lastSuccess,
                    isStale = stale,
                    neverSynced = lastSuccess == null,
                )
            }
            if (stale) startSync(account, libraryId)
        }
    }

    private fun startSync(account: SourceAccount, libraryId: String) {
        if (syncJob?.isActive == true) return
        syncJob = viewModelScope.launch {
            _catalog.update { it.copy(isSyncing = true, syncErrorMessage = null) }
            try {
                syncer.sync(account, libraryId)
                    .onSuccess { outcome ->
                        _catalog.update {
                            it.copy(
                                isSyncing = false,
                                lastSyncedAtMs = outcome.syncedAtMs,
                                isStale = false,
                                neverSynced = false,
                                syncErrorMessage = null,
                            )
                        }
                    }
                    .onFailure { error ->
                        _catalog.update { it.copy(isSyncing = false, syncErrorMessage = error.toUserMessage()) }
                    }
            } catch (cancelled: CancellationException) {
                _catalog.update { it.copy(isSyncing = false) }
                throw cancelled
            }
        }
    }

    private fun reset() {
        loadedConnectionId = null
        indexJob?.cancel()
        syncJob?.cancel()
        importedJob?.cancel()
        _catalog.value = RemoteLibraryUiState()
    }

    private fun showError(error: Throwable?) {
        _catalog.update { it.copy(errorMessage = error.toUserMessage()) }
    }

    private fun Throwable?.toUserMessage(): String = when (this) {
        is NotAuthenticatedException -> "Your Audiobookshelf session expired. Reconnect in Settings."
        is RemoteHttpException -> when (statusCode) {
            401, 403 -> "Audiobookshelf rejected this account or permission."
            404 -> "Audiobookshelf could not find that library."
            else -> "Audiobookshelf returned an HTTP $statusCode error."
        }
        is RemoteSecurityException -> "The server returned an unsafe media address."
        is RemoteUnsupportedPlaybackException -> "This audiobook cannot be played directly by the server."
        is IOException -> "Could not reach Audiobookshelf. Check the address and network path."
        else -> "Audiobookshelf request failed. Try again."
    }.take(180)

    companion object {
        private const val SEARCH_DEBOUNCE_MS = 250L

        val factory = appViewModelFactory { container ->
            RemoteLibraryViewModel(
                gateway = container.remoteCatalogGateway,
                index = container.remoteLibraryIndex,
                syncer = container.remoteLibraryIndexSyncer,
                observeImportedIds = { connectionId ->
                    container.libraryRepository.observeImportedSourceBookIds(connectionId)
                },
            )
        }
    }
}
```

- [ ] **Step 4: Add the gateway and syncer to `AppContainer`**

In `AppContainer.kt`, after `remoteConnectionCoordinator` is declared, add:

```kotlin
    val remoteCatalogGateway: RemoteCatalogGateway get() = remoteConnectionCoordinator

    val remoteLibraryIndexSyncer = RemoteLibraryIndexSyncer(
        index = remoteLibraryIndex,
        fetchPage = { libraryId, page -> remoteConnectionCoordinator.books(libraryId, page) },
    )
```

Add imports: `com.omnitome.app.ui.remote.RemoteCatalogGateway` and `com.omnitome.app.ui.remote.RemoteLibraryIndexSyncer`.

- [ ] **Step 5: Run ViewModel tests to verify they pass**

Run: `./gradlew :app:testDebugUnitTest --tests "com.omnitome.app.ui.remote.RemoteLibraryViewModelTest" --console=plain`
Expected: PASS.

- [ ] **Step 6: Write the failing screen helper tests**

`app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryScreenTest.kt`:

```kotlin
package com.omnitome.app.ui.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteLibraryScreenTest {
    @Test
    fun statusReportsSyncAndStaleAndFreshStates() {
        assertEquals(
            "Updating library index…",
            remoteLibraryStatusMessage(RemoteLibraryUiState(isSyncing = true)),
        )
        assertEquals(
            "Offline — showing the saved library",
            remoteLibraryStatusMessage(RemoteLibraryUiState(lastSyncedAtMs = 1L, isStale = true)),
        )
        assertEquals(
            "Library index up to date",
            remoteLibraryStatusMessage(RemoteLibraryUiState(lastSyncedAtMs = 1L, isStale = false)),
        )
        assertNull(remoteLibraryStatusMessage(RemoteLibraryUiState()))
    }

    @Test
    fun syncErrorTakesPrecedenceInStatus() {
        assertEquals(
            "Could not reach Audiobookshelf.",
            remoteLibraryStatusMessage(RemoteLibraryUiState(syncErrorMessage = "Could not reach Audiobookshelf.")),
        )
    }

    @Test
    fun emptyMessageCoversNeverSyncedEmptyAndNoMatches() {
        assertEquals(
            "Building library index…",
            remoteLibraryEmptyMessage(RemoteLibraryUiState(isSyncing = true, neverSynced = true), hasQuery = false),
        )
        assertEquals(
            "No books in this library.",
            remoteLibraryEmptyMessage(RemoteLibraryUiState(neverSynced = false), hasQuery = false),
        )
        assertEquals(
            "No books match your search.",
            remoteLibraryEmptyMessage(RemoteLibraryUiState(), hasQuery = true),
        )
        assertNull(remoteLibraryEmptyMessage(RemoteLibraryUiState(isLoading = true), hasQuery = false))
    }
}
```

- [ ] **Step 7: Run screen tests to verify they fail**

Run: `./gradlew :app:testDebugUnitTest --tests "com.omnitome.app.ui.remote.RemoteLibraryScreenTest" --console=plain`
Expected: FAIL to compile because the helper functions do not exist.

- [ ] **Step 8: Update the screen and book card**

In `RemoteLibraryScreen.kt`, add these internal functions (top-level, before the composable):

```kotlin
internal fun remoteLibraryStatusMessage(state: RemoteLibraryUiState): String? = when {
    state.isSyncing -> "Updating library index…"
    state.syncErrorMessage != null -> state.syncErrorMessage
    state.lastSyncedAtMs == null -> null
    state.isStale -> "Offline — showing the saved library"
    else -> "Library index up to date"
}

internal fun remoteLibraryEmptyMessage(state: RemoteLibraryUiState, hasQuery: Boolean): String? = when {
    state.isLoading -> null
    hasQuery -> "No books match your search."
    state.neverSynced && state.isSyncing -> "Building library index…"
    state.neverSynced -> "Could not build the library index."
    else -> "No books in this library."
}
```

Replace the list body inside `LazyVerticalGrid` after the library/search header item with:

```kotlin
            val filtered = catalog.books
            remoteLibraryEmptyMessage(catalog, hasQuery = catalog.searchQuery.isNotBlank())?.let { message ->
                if (filtered.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            items(filtered, key = { it.ref.itemId }) { summary ->
                RemoteBookCard(
                    summary = summary,
                    isImporting = SourceIdentity.bookId(summary.ref) in catalog.importingIds,
                    isImported = SourceIdentity.bookId(summary.ref) in catalog.importedIds,
                    onImport = { vm.importBook(summary) },
                    onOpen = {
                        val id = SourceIdentity.bookId(summary.ref)
                        if (id in catalog.importedIds) onImported(id)
                    },
                )
            }
```

In the header item, change the search placeholder to `"Search this library"`, keep the existing `catalog.errorMessage` block (libraries/import errors), and add after it:

```kotlin
                    remoteLibraryStatusMessage(catalog)?.let { message ->
                        Text(message, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    catalog.syncErrorMessage?.let {
                        TextButton(onClick = { vm.clearError(); vm.refresh() }) { Text("Retry") }
                    }
```

Change the progress line to `if (catalog.isLoading || catalog.isSyncing) LinearProgressIndicator(Modifier.fillMaxWidth())`, delete the `Load more` item, and delete the old client-side `filtered` computation. Add `import com.omnitome.model.source.SourceIdentity`.

In `RemoteBookCard`, after the author text, add:

```kotlin
        summary.seriesName?.let { series ->
            Text(
                series,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
```

- [ ] **Step 9: Run all app tests and build**

Run: `./gradlew :app:testDebugUnitTest --console=plain`
Expected: PASS.

Run: `./gradlew :app:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 10: Commit**

```bash
git add app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModel.kt \
  app/src/main/kotlin/com/omnitome/app/ui/remote/RemoteLibraryScreen.kt \
  app/src/main/kotlin/com/omnitome/app/di/AppContainer.kt \
  app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryViewModelTest.kt \
  app/src/test/kotlin/com/omnitome/app/ui/remote/RemoteLibraryScreenTest.kt
git commit -m "feat: drive remote library from the persisted index"
```

---

### Task 9: Full verification

**Files:**
- No production changes expected.

- [ ] **Step 1: Run the full unit test suite**

Run: `./gradlew test --console=plain`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 2: Assemble the debug app**

Run: `./gradlew :app:assembleDebug --console=plain`
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Run instrumentation when a device is available**

Run: `./gradlew :data:local:connectedDebugAndroidTest --console=plain`
Expected: PASS. If no device/emulator is available, record that instrumentation was not executed and why.

- [ ] **Step 4: Confirm the schema file is committed**

Run: `git status --short`
Expected: clean except the pre-existing untracked `.superpowers/brainstorm/` and `handoff.md`. Confirm `data/local/schemas/.../7.json` is tracked.

- [ ] **Step 5: Manual acceptance checklist**

With a configured Audiobookshelf account:

1. Open the remote library: the full library index builds (progress indicator) and shows more than the first page.
2. Switch to airplane mode, reopen the library: the indexed books remain visible and searchable.
3. Search by title, author, series, and tag: matching books appear; unmatched searches show the no-match message.
4. Force a stale index (do not sync for over a day) and enter while offline: last good books remain with the stale status; Retry is offered.
5. Import a book, restart the app: the book still shows "Added to Omnitome".
6. Disconnect: reconnecting and re-entering rebuilds the index for the new account; no rows from the previous account remain.

- [ ] **Step 6: Final commit (only if a step changed files)**

```bash
git status --short
git add -A ':!.superpowers' ':!handoff.md'
git commit -m "test: verify persisted remote library index"
```

---

## Self-Review

**Spec coverage:**
- Selected-library index → Tasks 3, 4, 8.
- Title/author/series/tags search → Tasks 1, 2, 3, 4.
- Failed refresh retains last good index → Task 7 (`sync` writes only on success), Task 8 (`syncErrorMessage`).
- Remove index on disconnect → Task 6.
- Entry-when-stale (24h) + manual refresh, no background work → Tasks 7, 8.
- Provider-agnostic boundaries → Tasks 3, 4, 6, 7, 8 (generic types only).
- Catalog-backed imported state → Tasks 5, 8.
- Screen changes (no Load more, status, series) → Task 8.
- Migration/persistence and regression verification → Tasks 3, 9.

**Placeholder scan:** No TBD/TODO; every code step contains concrete code.

**Type consistency:** `IndexSyncOutcome`, `RemoteLibraryIndexSyncer.isStale/sync`, `RemoteLibraryIndex` methods, `RemoteLibraryUiState` fields, and `RemoteCatalogGateway` signatures are used consistently across Tasks 4, 7, 8, 9.
