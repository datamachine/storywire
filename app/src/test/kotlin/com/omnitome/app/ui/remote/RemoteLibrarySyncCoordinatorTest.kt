package com.omnitome.app.ui.remote

import com.omnitome.data.local.RemoteLibraryIndex
import com.omnitome.model.source.RemoteLibraryKey
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookSummary
import com.omnitome.model.source.SourcePage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RemoteLibrarySyncCoordinatorTest {
    @Test
    fun refreshesOnlyStaleEnabledLibrariesAndReportsPartialFailures() = runTest {
        val account = SourceAccount("one", "user")
        val stale = RemoteLibraryKey(account, "stale")
        val fresh = RemoteLibraryKey(account, "fresh")
        val failing = RemoteLibraryKey(account, "failing")
        val now = RemoteLibraryIndexSyncer.DEFAULT_STALE_AFTER_MS + 1L
        val index = FakeIndex(mapOf("stale" to 0L, "fresh" to now, "failing" to null))
        val syncer = RemoteLibraryIndexSyncer(
            index = index,
            fetchPage = { _, library, _ ->
                if (library == "failing") Result.failure(IllegalStateException("offline"))
                else Result.success(SourcePage(emptyList(), null))
            },
            now = { now },
        )
        val coordinator = RemoteLibrarySyncCoordinator(
            index = index,
            syncer = syncer,
            isRefreshAllowed = { true },
        )

        val report = coordinator.refresh(setOf(stale, fresh, failing), force = false).getOrThrow()

        assertEquals(setOf(stale), report.succeeded)
        assertTrue(failing in report.failures)
        assertTrue(fresh in report.skipped)
        assertEquals(listOf("stale"), index.replacedLibraries)
    }

    @Test
    fun refreshCapsConcurrentLibrariesAtTwo() = runTest {
        val account = SourceAccount("one", "user")
        val keys = setOf("a", "b", "c").map { RemoteLibraryKey(account, it) }.toSet()
        val index = FakeIndex(emptyMap())
        val release = CompletableDeferred<Unit>()
        val twoStarted = CompletableDeferred<Unit>()
        var inFlight = 0
        var peak = 0
        val coordinator = RemoteLibrarySyncCoordinator(
            index,
            RemoteLibraryIndexSyncer(index, { _, _, _ ->
                inFlight++
                peak = maxOf(peak, inFlight)
                if (inFlight == 2) twoStarted.complete(Unit)
                try { release.await(); Result.success(SourcePage(emptyList(), null)) }
                finally { inFlight-- }
            }),
        )

        val refresh = async { coordinator.refresh(keys, force = true) }
        runCurrent()
        twoStarted.await()
        assertEquals(2, peak)
        release.complete(Unit)
        refresh.await().getOrThrow()
    }

    @Test
    fun disabledLibraryDoesNotPublishCompletedFetch() = runTest {
        val account = SourceAccount("one", "user")
        val key = RemoteLibraryKey(account, "library")
        val index = FakeIndex(emptyMap())
        var allowed = true
        val coordinator = RemoteLibrarySyncCoordinator(
            index,
            RemoteLibraryIndexSyncer(index, { _, _, _ ->
                allowed = false
                Result.success(SourcePage(emptyList(), null))
            }),
            isRefreshAllowed = { allowed },
        )

        val report = coordinator.refresh(setOf(key), force = true).getOrThrow()

        assertTrue(key in report.skipped)
        assertTrue(index.replacedLibraries.isEmpty())
    }

    @Test
    fun concurrentRefreshCallsShareTheSameLibraryFetch() = runTest {
        val account = SourceAccount("one", "user")
        val key = RemoteLibraryKey(account, "library")
        val index = FakeIndex(emptyMap())
        val release = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var calls = 0
        val coordinator = RemoteLibrarySyncCoordinator(
            index,
            RemoteLibraryIndexSyncer(index, { _, _, _ ->
                calls++
                started.complete(Unit)
                release.await()
                Result.success(SourcePage(emptyList(), null))
            }),
        )

        val first = async { coordinator.refresh(setOf(key), force = true) }
        started.await()
        val second = async { coordinator.refresh(setOf(key), force = true) }
        runCurrent()
        release.complete(Unit)
        first.await().getOrThrow()
        second.await().getOrThrow()

        assertEquals(1, calls)
    }

    @Test
    fun invalidatedOldWorkerCannotRemoveANewerInFlightRefresh() = runTest {
        val account = SourceAccount("one", "user")
        val key = RemoteLibraryKey(account, "library")
        val index = FakeIndex(emptyMap())
        val firstStarted = CompletableDeferred<Unit>()
        val firstRelease = CompletableDeferred<Unit>()
        val secondStarted = CompletableDeferred<Unit>()
        val secondRelease = CompletableDeferred<Unit>()
        var calls = 0
        val coordinator = RemoteLibrarySyncCoordinator(
            index,
            RemoteLibraryIndexSyncer(index, { _, _, _ ->
                when (++calls) {
                    1 -> {
                        firstStarted.complete(Unit)
                        withContext(NonCancellable) { firstRelease.await() }
                    }
                    2 -> {
                        secondStarted.complete(Unit)
                        secondRelease.await()
                    }
                    else -> error("A third refresh must join the second in-flight refresh")
                }
                Result.success(SourcePage(emptyList(), null))
            }),
            workerScope = CoroutineScope(StandardTestDispatcher(testScheduler)),
        )

        val old = async { coordinator.refresh(setOf(key), force = true) }
        runCurrent()
        firstStarted.await()
        coordinator.invalidate(key)
        coordinator.allowLibrary(key)
        val current = async { coordinator.refresh(setOf(key), force = true) }
        runCurrent()
        secondStarted.await()
        firstRelease.complete(Unit)
        runCurrent()
        val joined = async { coordinator.refresh(setOf(key), force = true) }
        runCurrent()
        secondRelease.complete(Unit)
        runCurrent()
        current.await().getOrThrow()
        joined.await().getOrThrow()
        runCatching { old.await() }

        assertEquals(2, calls)
    }

    @Test
    fun retiredAccountRejectsNewRefreshBeforeRegistryStatePublishesAndAllowsVerifiedReactivation() = runTest {
        val account = SourceAccount("retired", "user")
        val key = RemoteLibraryKey(account, "library")
        val index = FakeIndex(emptyMap())
        val coordinator = RemoteLibrarySyncCoordinator(
            index,
            RemoteLibraryIndexSyncer(index, { _, _, _ -> Result.success(SourcePage(emptyList(), null)) }),
            workerScope = CoroutineScope(StandardTestDispatcher(testScheduler)),
        )

        coordinator.invalidate(account.connectionId)
        val retired = coordinator.refresh(setOf(key), force = true).getOrThrow()

        assertTrue(key in retired.skipped)
        assertTrue(index.replacedLibraries.isEmpty())

        coordinator.allowAccount(account.connectionId)
        val active = async { coordinator.refresh(setOf(key), force = true) }
        runCurrent()

        assertTrue(key in active.await().getOrThrow().succeeded)
        assertEquals(listOf("library"), index.replacedLibraries)
    }

    private class FakeIndex(private val timestamps: Map<String, Long?>) : RemoteLibraryIndex {
        val replacedLibraries = mutableListOf<String>()
        override fun observeLibrary(account: SourceAccount, libraryId: String): Flow<List<SourceBookSummary>> = MutableStateFlow(emptyList())
        override fun search(account: SourceAccount, libraryId: String, query: String): Flow<List<SourceBookSummary>> = MutableStateFlow(emptyList())
        override suspend fun lastSuccessAtMs(account: SourceAccount, libraryId: String): Long? = timestamps[libraryId]
        override suspend fun replaceLibrary(account: SourceAccount, libraryId: String, books: List<SourceBookSummary>, syncedAtMs: Long) {
            replacedLibraries += libraryId
        }
        override suspend fun deleteForAccount(connectionId: String) = Unit
    }
}
