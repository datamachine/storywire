package com.omnitome.app.di

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteRemovalLifecycleTest {
    @Test
    fun removalIsScopedToOneAccountAndPreservesOnlyVerifiedOfflineBooks() = runTest {
        val events = mutableListOf<String>()
        val catalog = linkedSetOf("a-remote", "b-remote", "c-remote", "c-offline")
        val index = linkedSetOf("a-library", "b-library", "c-library")
        val artwork = linkedSetOf("a-art", "b-art", "c-art")
        val configuration = linkedSetOf("a", "b", "c")
        val incompleteTransfers = linkedSetOf("c-incomplete")
        val scheduler = linkedSetOf("a", "b", "c")
        val sessions = linkedSetOf("a-session", "c-session")

        val preserved = RemoteRemovalLifecycle(
            cancelEntryWork = {
                events += "cancel-entry:c"
                sessions.remove("c-session")
            },
            closeSessions = {
                events += "close-sessions:c"
                assertTrue("c-session" !in sessions)
            },
            preserveCompletedForAccount = {
                events += "preserve-completed:c"
                incompleteTransfers.remove("c-incomplete")
                scheduler.remove("c")
                setOf("c-offline")
            },
            detachRecords = { events += "detach-records:c" },
            deleteCatalog = { preservedIds ->
                events += "delete-catalog:c"
                catalog.remove("c-remote")
                assertEquals(setOf("c-offline"), preservedIds)
            },
            invalidateRefreshes = { events += "invalidate-refreshes:c" },
            deleteIndex = {
                events += "delete-index:c"
                index.remove("c-library")
            },
            clearArtwork = {
                events += "clear-artwork:c"
                artwork.remove("c-art")
            },
            deleteCredentials = { events += "delete-credentials:c" },
            deleteConfiguration = {
                events += "delete-config:c"
                configuration.remove("c")
            },
            removeRouting = { events += "remove-routing:c" },
        ).run()

        assertEquals(setOf("c-offline"), preserved)
        assertEquals(setOf("a-remote", "b-remote", "c-offline"), catalog)
        assertEquals(setOf("a-library", "b-library"), index)
        assertEquals(setOf("a-art", "b-art"), artwork)
        assertEquals(setOf("a", "b"), configuration)
        assertTrue(incompleteTransfers.isEmpty())
        assertEquals(setOf("a", "b"), scheduler)
        assertEquals(setOf("a-session"), sessions)
        assertEquals(
            listOf(
                "cancel-entry:c",
                "close-sessions:c",
                "preserve-completed:c",
                "detach-records:c",
                "delete-catalog:c",
                "invalidate-refreshes:c",
                "delete-index:c",
                "clear-artwork:c",
                "delete-credentials:c",
                "delete-config:c",
                "remove-routing:c",
            ),
            events,
        )
    }
}
