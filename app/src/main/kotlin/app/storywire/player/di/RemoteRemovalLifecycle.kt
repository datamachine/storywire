package app.storywire.player.di

import app.storywire.model.source.SourceBookRef

/**
 * Runs the destructive half of connection removal in one explicit, testable order.
 *
 * The callbacks are deliberately account/entry scoped.  In particular, preserving
 * completed transfers must happen after the entry has stopped producing work and its
 * playback sessions have been drained, but before remote catalog rows are deleted.
 */
internal class RemoteRemovalLifecycle(
    private val cancelEntryWork: suspend () -> Unit,
    private val closeSessions: suspend () -> Unit,
    private val preserveCompletedForAccount: suspend () -> Set<String>,
    private val detachRecords: suspend () -> Unit,
    private val deleteCatalog: suspend (preservedBookIds: Set<String>) -> Unit,
    private val invalidateRefreshes: suspend () -> Unit,
    private val deleteIndex: suspend () -> Unit,
    private val clearArtwork: suspend (preservedRefs: Set<SourceBookRef>) -> Unit,
    private val deleteCredentials: suspend () -> Unit,
    private val deleteConfiguration: suspend () -> Unit,
    private val removeRouting: suspend () -> Unit,
    private val preservedArtworkRefs: suspend (preservedBookIds: Set<String>) -> Set<SourceBookRef> = { emptySet() },
    private val deleteProgressSync: suspend () -> Unit = {},
) {
    suspend fun run(): Set<String> {
        var firstFailure: Throwable? = null
        suspend fun step(action: suspend () -> Unit) {
            try {
                action()
            } catch (error: Throwable) {
                if (firstFailure == null) firstFailure = error
            }
        }

        step(cancelEntryWork)
        step(closeSessions)
        val preserved = try {
            preserveCompletedForAccount()
        } catch (error: Throwable) {
            // Preservation is the one preparation step that cannot be safely continued after a
            // failure: deleting the catalog with an unknown preserved set could lose offline data.
            throw RemoteRemovalPreparationException(error)
        }
        val preservedRefs = try {
            preservedArtworkRefs(preserved)
        } catch (error: Throwable) {
            throw RemoteRemovalPreparationException(error)
        }
        step(detachRecords)
        step { deleteCatalog(preserved) }
        step(deleteProgressSync)
        step(invalidateRefreshes)
        step(deleteIndex)
        step { clearArtwork(preservedRefs) }
        step(deleteCredentials)
        step(deleteConfiguration)
        // Routing/state teardown is deliberately last but must run even when an earlier local
        // cleanup callback failed, otherwise a cancelled entry can remain visibly active.
        step(removeRouting)
        firstFailure?.let { throw it }
        return preserved
    }
}

/** Signals that removal must be rolled back before any durable source data is deleted. */
internal class RemoteRemovalPreparationException(cause: Throwable) : IllegalStateException(
    "Remote connection removal could not prepare preserved offline state",
    cause,
)
