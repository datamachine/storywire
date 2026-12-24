package app.storywire.data.local

import androidx.room.withTransaction
import app.storywire.data.local.db.ProgressSyncDao
import app.storywire.data.local.db.ProgressSyncEntity
import app.storywire.data.local.db.ProgressSyncSnapshot
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.model.source.BookProgressSyncState
import app.storywire.model.source.SyncBaseline
import app.storywire.model.source.SyncConflict
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Device-owned sync bookkeeping and pending-push outbox without exposing Room entities. */
interface ProgressSyncRepository {
    fun observe(bookId: String): Flow<BookProgressSyncState?>
    fun observePendingForAccount(connectionId: String): Flow<List<BookProgressSyncState>>
    suspend fun state(bookId: String): BookProgressSyncState?
    suspend fun pendingForAccount(connectionId: String): List<BookProgressSyncState>
    suspend fun pendingConnectionIds(): List<String>
    suspend fun markPendingPush(bookId: String, connectionId: String, localUpdatedAtMs: Long)
    suspend fun recordSynced(
        bookId: String,
        connectionId: String,
        positionMs: Long,
        isComplete: Boolean,
        syncedAtMs: Long,
        pushedLocalUpdatedAtMs: Long?,
    )
    suspend fun recordConflict(
        bookId: String,
        connectionId: String,
        remotePositionMs: Long,
        remoteIsComplete: Boolean,
        remoteUpdatedAtMs: Long,
    )
    suspend fun clearConflict(bookId: String)
    suspend fun clearPending(bookId: String)
    suspend fun recordError(bookId: String, message: String)
    suspend fun clearError(bookId: String)
    suspend fun cancelForAccount(connectionId: String)
    suspend fun deleteForAccount(connectionId: String)
}

class RoomProgressSyncRepository(
    private val database: StorywireDatabase,
) : ProgressSyncRepository {
    private val sync: ProgressSyncDao = database.progressSyncDao()
    private val catalog = database.catalogDao()

    override fun observe(bookId: String): Flow<BookProgressSyncState?> =
        sync.observe(bookId).map { it?.toDomain() }

    override fun observePendingForAccount(connectionId: String): Flow<List<BookProgressSyncState>> =
        sync.observePendingForAccount(connectionId).map { rows -> rows.map { it.toDomain() } }

    override suspend fun state(bookId: String): BookProgressSyncState? =
        sync.snapshot(bookId)?.toDomain()

    override suspend fun pendingForAccount(connectionId: String): List<BookProgressSyncState> =
        sync.pendingForAccount(connectionId).map { it.toDomain() }

    override suspend fun pendingConnectionIds(): List<String> = sync.pendingConnectionIds()

    override suspend fun markPendingPush(bookId: String, connectionId: String, localUpdatedAtMs: Long) {
        database.withTransaction {
            if (!catalog.bookExists(bookId)) return@withTransaction
            val updated = sync.updatePendingPush(bookId, connectionId, localUpdatedAtMs)
            if (updated == 0) {
                sync.insert(
                    ProgressSyncEntity(
                        bookId = bookId,
                        accountConnectionId = connectionId,
                        lastSyncedPositionMs = null,
                        lastSyncedIsComplete = null,
                        lastSyncedAtMs = null,
                        pendingPush = true,
                        pendingLocalUpdatedAtMs = localUpdatedAtMs,
                        conflictRemotePositionMs = null,
                        conflictRemoteIsComplete = null,
                        conflictRemoteUpdatedAtMs = null,
                        lastError = null,
                    ),
                )
            }
        }
    }

    override suspend fun recordSynced(
        bookId: String,
        connectionId: String,
        positionMs: Long,
        isComplete: Boolean,
        syncedAtMs: Long,
        pushedLocalUpdatedAtMs: Long?,
    ) {
        database.withTransaction {
            if (!catalog.bookExists(bookId)) return@withTransaction
            val updated = sync.updateSynced(
                bookId = bookId,
                connectionId = connectionId,
                positionMs = positionMs,
                isComplete = isComplete,
                syncedAtMs = syncedAtMs,
                pushedLocalUpdatedAtMs = pushedLocalUpdatedAtMs,
            )
            if (updated == 0) {
                sync.insert(
                    ProgressSyncEntity(
                        bookId = bookId,
                        accountConnectionId = connectionId,
                        lastSyncedPositionMs = positionMs,
                        lastSyncedIsComplete = isComplete,
                        lastSyncedAtMs = syncedAtMs,
                        pendingPush = false,
                        pendingLocalUpdatedAtMs = null,
                        conflictRemotePositionMs = null,
                        conflictRemoteIsComplete = null,
                        conflictRemoteUpdatedAtMs = null,
                        lastError = null,
                    ),
                )
            }
        }
    }

    override suspend fun recordConflict(
        bookId: String,
        connectionId: String,
        remotePositionMs: Long,
        remoteIsComplete: Boolean,
        remoteUpdatedAtMs: Long,
    ) {
        database.withTransaction {
            if (!catalog.bookExists(bookId)) return@withTransaction
            val updated = sync.updateConflict(
                bookId = bookId,
                connectionId = connectionId,
                remotePositionMs = remotePositionMs,
                remoteIsComplete = remoteIsComplete,
                remoteUpdatedAtMs = remoteUpdatedAtMs,
            )
            if (updated == 0) {
                sync.insert(
                    ProgressSyncEntity(
                        bookId = bookId,
                        accountConnectionId = connectionId,
                        lastSyncedPositionMs = null,
                        lastSyncedIsComplete = null,
                        lastSyncedAtMs = null,
                        pendingPush = false,
                        pendingLocalUpdatedAtMs = null,
                        conflictRemotePositionMs = remotePositionMs,
                        conflictRemoteIsComplete = remoteIsComplete,
                        conflictRemoteUpdatedAtMs = remoteUpdatedAtMs,
                        lastError = null,
                    ),
                )
            }
        }
    }

    override suspend fun clearConflict(bookId: String) {
        sync.clearConflict(bookId)
    }

    override suspend fun clearPending(bookId: String) {
        sync.clearPending(bookId)
    }

    override suspend fun recordError(bookId: String, message: String) {
        val trimmed = message.take(MAX_ERROR_LENGTH)
        database.withTransaction {
            if (!catalog.bookExists(bookId)) return@withTransaction
            val updated = sync.updateError(bookId, trimmed)
            if (updated == 0) {
                val connectionId = catalog.bookWithRelations(bookId)?.book?.sourceConnectionId ?: return@withTransaction
                sync.insert(
                    ProgressSyncEntity(
                        bookId = bookId,
                        accountConnectionId = connectionId,
                        lastSyncedPositionMs = null,
                        lastSyncedIsComplete = null,
                        lastSyncedAtMs = null,
                        pendingPush = false,
                        pendingLocalUpdatedAtMs = null,
                        conflictRemotePositionMs = null,
                        conflictRemoteIsComplete = null,
                        conflictRemoteUpdatedAtMs = null,
                        lastError = trimmed,
                    ),
                )
            }
        }
    }

    override suspend fun clearError(bookId: String) {
        sync.clearError(bookId)
    }

    override suspend fun cancelForAccount(connectionId: String) {
        sync.cancelForAccount(connectionId)
    }

    override suspend fun deleteForAccount(connectionId: String) {
        sync.deleteForAccount(connectionId)
    }

    private fun ProgressSyncSnapshot.toDomain(): BookProgressSyncState {
        val baseline = if (sync.lastSyncedPositionMs != null && sync.lastSyncedIsComplete != null) {
            SyncBaseline(
                positionMs = sync.lastSyncedPositionMs,
                isComplete = sync.lastSyncedIsComplete,
                syncedAtMs = sync.lastSyncedAtMs ?: 0L,
            )
        } else {
            null
        }
        val conflict = if (
            sync.conflictRemotePositionMs != null &&
            sync.conflictRemoteIsComplete != null &&
            sync.conflictRemoteUpdatedAtMs != null
        ) {
            SyncConflict(
                localPositionMs = progressPositionMs ?: 0L,
                localIsComplete = progressIsComplete == 1,
                remotePositionMs = sync.conflictRemotePositionMs,
                remoteIsComplete = sync.conflictRemoteIsComplete,
                remoteUpdatedAtMs = sync.conflictRemoteUpdatedAtMs,
            )
        } else {
            null
        }
        return BookProgressSyncState(
            bookId = sync.bookId,
            accountConnectionId = sync.accountConnectionId,
            baseline = baseline,
            pendingPush = sync.pendingPush,
            pendingLocalUpdatedAtMs = sync.pendingLocalUpdatedAtMs,
            conflict = conflict,
            lastError = sync.lastError,
        )
    }

    private companion object {
        const val MAX_ERROR_LENGTH = 500
    }
}
