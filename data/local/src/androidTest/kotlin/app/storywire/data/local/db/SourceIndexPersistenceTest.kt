package app.storywire.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.storywire.data.local.DirectoryKind
import app.storywire.data.local.RecentShelf
import app.storywire.data.local.RemoteLibraryIndexRepository
import app.storywire.model.source.RemoteBrowseFilter
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.SourceAccount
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
    private lateinit var db: StorywireDatabase
    private lateinit var dao: SourceIndexDao
    private lateinit var libraryDao: SourceIndexLibraryDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, StorywireDatabase::class.java).build()
        dao = db.sourceIndexDao()
        libraryDao = db.sourceIndexLibraryDao()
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

    @Test
    fun combinedQueryFiltersEnabledLibrariesAndEscapesSearchWithStablePaging() = runBlocking {
        val accountA = SourceAccount("conn-a", "user")
        val accountB = SourceAccount("conn-b", "user")
        dao.replaceLibrary(
            listOf(
                book("conn-a", "user", "lib-a", "item-2", "The Zebra", null, null, emptyList()),
                book("conn-a", "user", "lib-a", "item-1", "100% Complete", "Writer", null, emptyList()),
            ),
            sync("conn-a", "user", "lib-a"),
        )
        dao.replaceLibrary(listOf(book("conn-b", "user", "lib-b", "item-1", "100% Complete", null, null, emptyList())), sync("conn-b", "user", "lib-b"))
        libraryDao.upsert(SourceIndexLibraryEntity("conn-a", "user", "lib-a", "A Library", "Alpha", enabled = true, discoveredAtMs = 1))
        libraryDao.upsert(SourceIndexLibraryEntity("conn-b", "user", "lib-b", "B Library", "Beta", enabled = false, discoveredAtMs = 1))

        val all = dao.observeCombined(
            filter = RemoteBrowseFilter.All,
            pattern = "%100\\%%",
            offset = 0,
            limit = 10,
        ).first()
        assertEquals(listOf("conn-a:item-1"), all.map { "${it.book.connectionId}:${it.book.itemId}" })
        assertEquals("Alpha", all.single().connectionName)
        assertEquals("A Library", all.single().libraryName)

        val library = dao.observeCombined(
            filter = RemoteBrowseFilter.Library(RemoteLibraryKey(accountA, "lib-a")),
            pattern = null,
            offset = 1,
            limit = 1,
        ).first()
        assertEquals(listOf("The Zebra"), library.map { it.book.title })
        assertTrue(
            dao.observeCombined(
                filter = RemoteBrowseFilter.Connection(accountB.connectionId),
                pattern = null,
                offset = 0,
                limit = 10,
            ).first().isEmpty(),
        )
    }

    @Test
    fun disablingLibraryRetainsRowsWhileHidingThemAndAccountCleanupIsIsolated() = runBlocking {
        dao.replaceLibrary(listOf(book("conn-a", "user", "lib", "item", "A", null, null, emptyList())), sync("conn-a", "user", "lib"))
        dao.replaceLibrary(listOf(book("conn-b", "user", "lib", "item", "B", null, null, emptyList())), sync("conn-b", "user", "lib"))
        libraryDao.upsert(SourceIndexLibraryEntity("conn-a", "user", "lib", "Library A", "A", enabled = true, discoveredAtMs = 1))
        libraryDao.upsert(SourceIndexLibraryEntity("conn-b", "user", "lib", "Library B", "B", enabled = true, discoveredAtMs = 1))

        libraryDao.setEnabled("conn-a", "user", "lib", false)

        assertEquals(listOf("A"), dao.observeLibrary("conn-a", "user", "lib").first().map { it.title })
        assertEquals(listOf("B"), dao.observeCombined(RemoteBrowseFilter.All, null, 0, 10).first().map { it.book.title })

        dao.deleteForAccount("conn-a")

        assertTrue(dao.observeLibrary("conn-a", "user", "lib").first().isEmpty())
        assertEquals(listOf("B"), dao.observeCombined(RemoteBrowseFilter.All, null, 0, 10).first().map { it.book.title })
    }

    @Test
    fun deviceTitlesIncludeFilesAndOnlyDownloadsMissingFromTheEnabledIndex() = runBlocking {
        val file = BookEntity("file", "A", null, null, null, null, null, 10, 1, null)
        val remote = file.copy(
            id = "remote", title = "B", sourceConnectionId = "conn", sourceUserId = "user",
            sourceLibraryId = "lib", sourceItemId = "item",
        )
        db.catalogDao().upsertBook(file)
        db.catalogDao().upsertBook(remote)
        assertEquals(listOf("file"), dao.deviceTitles().first().map { it.id })
        db.downloadDao().upsertBook(
            DownloadBookEntity("remote", "conn", "gen", "DOWNLOADED", "ANY", 10, 10, 1, 1, null, null, 1, 1),
        )
        assertEquals(listOf("file", "remote"), dao.deviceTitles().first().map { it.id })
        dao.replaceLibrary(listOf(book("conn", "user", "lib", "item", "B", null, null, emptyList())), sync("conn", "user", "lib"))
        libraryDao.upsert(SourceIndexLibraryEntity("conn", "user", "lib", "Library", "Server", true, 1))
        assertEquals(listOf("file"), dao.deviceTitles().first().map { it.id })
        libraryDao.setEnabled("conn", "user", "lib", false)
        assertEquals(listOf("file", "remote"), dao.deviceTitles().first().map { it.id })
    }

    @Test
    fun genresUseWholeNamesAndKeepUntaggedTitlesVisible() = runBlocking {
        val repo = RemoteLibraryIndexRepository(dao, libraryDao)
        val account = SourceAccount("conn", "user")
        val filter = RemoteBrowseFilter.All
        val kind = DirectoryKind.GENRE
        libraryDao.upsert(SourceIndexLibraryEntity("conn", "user", "lib", "Library", "Server", true, 1))
        val titles = listOf("A", "B", "C").map {
            app.storywire.data.local.SourceIndexMapper.toDomain(book("conn", "user", "lib", it, it, null, null, listOf("Favorites")))
        }
        repo.replaceLibrary(account, "lib", listOf(
            titles[0].copy(genres = listOf(" Fiction ", "fiction", "Mystery, Thriller")),
            titles[1].copy(genres = listOf("Science Fiction")),
            titles[2],
        ), 100)
        assertEquals(
            mapOf("Fiction" to 1, "Mystery, Thriller" to 1, "Science Fiction" to 1, "Uncategorized" to 1),
            repo.groups(filter, kind).first().associate { it.name to it.bookCount },
        )
        assertEquals("A", repo.groupBooks(filter, kind, "fiction").first().single().summary.title)
        assertEquals("C", repo.groupBooks(filter, kind, "Uncategorized").first().single().summary.title)
        assertEquals("A", repo.search(account, "lib", "Thriller").first().single().title)
        libraryDao.setEnabled("conn", "user", "lib", false)
        assertTrue(repo.groups(filter, kind).first().isEmpty())
        assertTrue(repo.groupBooks(filter, kind, "Fiction").first().isEmpty())
    }

    @Test
    fun directoriesCoverAllPagesAndPreserveSeriesOrderAndScope() = runBlocking {
        val repo = RemoteLibraryIndexRepository(dao, libraryDao)
        val series = DirectoryKind.SERIES
        val account = SourceAccount("conn", "user")
        val filter = RemoteBrowseFilter.Library(RemoteLibraryKey(account, "lib"))
        val books = (1..130).map { n ->
            book("conn", "user", "lib", "$n", "Title $n", "A Writer", "Saga", emptyList())
                .copy(seriesPosition = n.toDouble())
        }
        dao.replaceLibrary(books.reversed(), sync("conn", "user", "lib"))
        dao.replaceLibrary(listOf(books.first().copy(libraryId = "other")), sync("conn", "user", "other"))
        for (id in listOf("lib", "other")) {
            libraryDao.upsert(SourceIndexLibraryEntity("conn", "user", id, id, "Server", true, 1))
        }
        assertEquals(131, repo.groups(RemoteBrowseFilter.All, series).first().single().bookCount)
        assertEquals(130, repo.groups(filter, DirectoryKind.AUTHOR).first().single().bookCount)
        assertEquals(books.map { it.itemId }, repo.groupBooks(filter, series, "saga").first().map { it.summary.ref.itemId })
        assertTrue(repo.groupBooks(filter, series, "Sag").first().isEmpty())
        libraryDao.setEnabled("conn", "user", "lib", false)
        assertTrue(repo.groups(filter, series).first().isEmpty())
        assertEquals(1, repo.groupBooks(RemoteBrowseFilter.All, DirectoryKind.AUTHOR, "A Writer").first().size)
    }

    @Test
    fun recentShelvesOrderTheEntireEnabledIndexAndExcludeUnknownDates() = runBlocking {
        val repo = RemoteLibraryIndexRepository(dao, libraryDao)
        val books = (1..130).map { n ->
            book("conn", "user", "lib", "$n", "Title $n", null, null, emptyList())
                .copy(sourceAddedAtSeconds = n.toLong(), releaseDate = "${2026 - n}-01-01")
        }
        val unknown = books.first().copy(itemId = "unknown", releaseDate = null, sourceAddedAtSeconds = null)
        dao.replaceLibrary(books + unknown, sync("conn", "user", "lib"))
        libraryDao.upsert(SourceIndexLibraryEntity("conn", "user", "lib", "Library", "Server", true, 1))
        val added = repo.recent(RemoteBrowseFilter.All, RecentShelf.ADDED, 24).first()
        assertEquals(24, added.size)
        assertEquals("130", added.first().summary.ref.itemId)
        val released = repo.recent(RemoteBrowseFilter.All, RecentShelf.RELEASED, 200).first()
        assertEquals(130, released.size)
        assertEquals("1", released.first().summary.ref.itemId)
        libraryDao.setEnabled("conn", "user", "lib", false)
        assertTrue(repo.recent(RemoteBrowseFilter.All, RecentShelf.ADDED, 24).first().isEmpty())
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
        val summary = app.storywire.model.source.SourceBookSummary(
            ref = app.storywire.model.source.SourceBookRef(
                app.storywire.model.source.SourceAccount(connectionId, userId),
                libraryId,
                itemId,
            ),
            title = title,
            author = author,
            seriesName = seriesName,
            tags = tags,
        )
        return app.storywire.data.local.SourceIndexMapper.toEntity(summary, indexedAtMs = 1L)
    }
}
