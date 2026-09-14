package com.omnitome.app.di

import com.omnitome.data.remote.RemoteSourceAdapter
import com.omnitome.data.remote.RemoteConnectionConfig
import com.omnitome.model.Book
import com.omnitome.model.source.RemoteProvider
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceLibrary
import com.omnitome.model.source.SourcePage
import com.omnitome.playback.RemotePlaybackResolver
import com.omnitome.playback.ResolvedPlaybackSession
import androidx.media3.datasource.DataSource
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class RemoteConnectionRegistryTest {
    @Test
    fun transferErrorsUseConfiguredConnectionNameOrProviderFallback() {
        val named = RemoteConnectionConfig(
            connectionId = "named", provider = RemoteProvider.PLEX, displayName = "Plex at Home",
            address = "https://plex.example", userId = "reader", credentialRef = "credential:named",
        )
        val unnamed = named.copy(provider = RemoteProvider.AUDIOBOOKSHELF, displayName = "")

        assertEquals("Plex at Home", named.downloadSourceLabel())
        assertEquals("Audiobookshelf", unnamed.downloadSourceLabel())
        assertEquals("Remote source", null.downloadSourceLabel())
    }

    @Test
    fun identicalProviderSessionIdsCloseThroughTheirExactOwner() {
        val owners = IdentitySessionOwners<String>()
        val first = session(SourceAccount("first", "reader"))
        val second = session(SourceAccount("second", "reader"))
        owners.put(first, "first-owner")
        owners.put(second, "second-owner")

        assertEquals("second-owner", owners.remove(second))
        assertEquals("first-owner", owners.remove(first))
    }
    @Test
    fun entriesKeepIdenticalItemIdsDistinctAndRouteBySourceAccount() = runTest {
        val router = ConnectionEntryRouter()
        val first = FakeAdapter(SourceAccount("first", "reader"), "first")
        val second = FakeAdapter(SourceAccount("second", "reader"), "second")
        router.install(first)
        router.install(second)

        val firstBook = router.books(first.account, "library", 0).getOrThrow().items.single()
        val secondBook = router.books(second.account, "library", 0).getOrThrow().items.single()

        assertEquals("same-item", firstBook.ref.itemId)
        assertEquals("same-item", secondBook.ref.itemId)
        assertFalse(firstBook.ref == secondBook.ref)
        assertEquals("first", firstBook.title)
        assertEquals("second", secondBook.title)
    }

    @Test
    fun removingOneEntryDoesNotAffectOtherEntries() = runTest {
        val router = ConnectionEntryRouter()
        val first = FakeAdapter(SourceAccount("first", "reader"), "first")
        val second = FakeAdapter(SourceAccount("second", "reader"), "second")
        val third = FakeAdapter(SourceAccount("third", "reader"), "third")
        router.install(first)
        router.install(second)
        router.install(third)

        router.remove("third")

        assertEquals("first", router.books(first.account, "library", 0).getOrThrow().items.single().title)
        assertEquals("second", router.books(second.account, "library", 0).getOrThrow().items.single().title)
        assertNull(router.adapterFor(third.account))
    }

    @Test
    fun lateRequestCannotPublishAfterItsEntryIsRemoved() = runTest {
        val router = ConnectionEntryRouter()
        val adapter = FakeAdapter(SourceAccount("late", "reader"), "late", pauseBooks = true)
        router.install(adapter)
        val request = async { router.books(adapter.account, "library", 0) }
        adapter.awaitBookRequest()

        router.remove("late")
        adapter.releaseBookRequest()

        assertEquals("Remote connection changed while loading books", request.await().exceptionOrNull()?.message)
    }

    private class FakeAdapter(
        override val account: SourceAccount,
        private val name: String,
        private val pauseBooks: Boolean = false,
    ) : RemoteSourceAdapter {
        override val provider = RemoteProvider.AUDIOBOOKSHELF
        private var requested = false
        private var released = false

        override suspend fun libraries(): List<SourceLibrary> = listOf(SourceLibrary("library", name))
        override suspend fun books(libraryId: String, page: Int): SourcePage {
            requested = true
            while (!released && pauseBooks) delay(1)
            return SourcePage(listOf(com.omnitome.model.source.SourceBookSummary(
                SourceBookRef(account, libraryId, "same-item"), name, null,
            )), null)
        }
        override suspend fun book(ref: SourceBookRef): Book = error("unused")
        override suspend fun cover(ref: SourceBookRef) = null
        override val playbackResolver: RemotePlaybackResolver get() = error("unused")
        override val downloadBackend get() = error("unused")

        suspend fun awaitBookRequest() {
            while (!requested) delay(1)
        }
        fun releaseBookRequest() { released = true }
    }

    private fun session(account: SourceAccount) = ResolvedPlaybackSession(
        id = "provider-session-id",
        book = SourceBookRef(account, "library", "book"),
        parts = emptyList(),
        dataSourceFactory = DataSource.Factory { error("unused") },
    )
}
