package app.storywire.player.download

import android.content.SharedPreferences
import androidx.core.content.edit
import app.storywire.data.local.LocalLibraryRepository
import app.storywire.data.local.OfflineDownloadRepository
import app.storywire.model.OfflineNetworkPolicy
import app.storywire.model.source.SourceIdentity
import app.storywire.player.catalog.ListeningCatalog
import app.storywire.player.catalog.automaticBooks
import app.storywire.player.di.RemoteConnectionAuthState
import app.storywire.player.di.RemoteConnectionRegistry
import app.storywire.playback.PlaybackController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

internal class ManagedDownloadStore(private val preferences: SharedPreferences) {
    fun generation(bookId: String): String? = preferences.getString(bookId, null)

    fun isRemoved(bookId: String): Boolean = generation(bookId) == REMOVED

    fun markRemoved(bookId: String) {
        preferences.edit { putString(bookId, REMOVED) }
    }

    fun markGeneration(bookId: String, generation: String) {
        preferences.edit { putString(bookId, generation) }
    }

    private companion object {
        const val REMOVED = "removed"
    }
}

/** Schedules queue downloads and expires old automatic downloads as listening changes. */
internal class AutoDownloadManager(
    private val listening: ListeningCatalog,
    private val libraryRepository: LocalLibraryRepository,
    private val offlineDownloads: OfflineDownloadRepository,
    private val playbackController: PlaybackController,
    private val remoteConnections: RemoteConnectionRegistry,
    private val networkRevision: Flow<Int>,
    private val networkAllowed: (OfflineNetworkPolicy) -> Boolean,
    private val managed: ManagedDownloadStore,
) {
    suspend fun observe(downloadCoordinator: DownloadCoordinator) {
        listening.settings.map { it.queue }.distinctUntilChanged().collectLatest { policy ->
            if (policy.count == 0 && !policy.series && policy.cleanupSince == 0L) return@collectLatest
            val connected = remoteConnections.connections.map { state ->
                state.connections.filter { it.authState == RemoteConnectionAuthState.CONNECTED }
                    .map { it.config.connectionId }.toSet()
            }.distinctUntilChanged()
            combine(listening.snapshots, playbackController.currentBook, connected, networkRevision) { rows, current, ids, _ ->
                val order = listening.saved.value.later
                val requests = automaticBooks(rows, order, current?.id, policy)
                    .mapNotNull { it.summary?.ref }.filter { it.account.connectionId in ids }
                    .filter { networkAllowed(OfflineNetworkPolicy.UNMETERED) }
                val cutoff = System.currentTimeMillis() - 7 * 86400000L
                val expired = if (policy.cleanupSince !in 1..cutoff) emptyList() else rows.filter {
                    it.finished && it.state?.downloaded == true && it.library?.account?.connectionId in ids &&
                        it.item.id != current?.id && !it.profile.pinned && (it.state.lastPlayedAtMs ?: 0L) in 1..cutoff
                }.map { it.item.id }
                requests to expired
            }.distinctUntilChanged().collect { (requests, expired) ->
                for (id in expired) {
                    downloadCoordinator.removeManaged(id) { row ->
                        val cutoff = System.currentTimeMillis() - 7 * 86400000L
                        val book = libraryRepository.book(id)
                        managed.generation(id) == row.generation && row.createdAtMs in 1..cutoff &&
                            book?.progress?.isComplete == true && book.progress!!.updatedAtMs in 1..cutoff &&
                            (book.lastPlayedAtMs ?: 0L) in 1..cutoff &&
                            remoteConnections.connections.value.connections.any {
                                it.config.connectionId == row.accountConnectionId &&
                                    it.authState == RemoteConnectionAuthState.CONNECTED
                            } && playbackController.currentBookId() != id &&
                            listening.settings.value.profiles[id]?.pinned != true &&
                            listening.settings.value.queue == policy
                    }
                }
                for (ref in requests) {
                    val id = SourceIdentity.bookId(ref)
                    if (managed.isRemoved(id) || offlineDownloads.find(id) != null) continue
                    if (!networkAllowed(OfflineNetworkPolicy.UNMETERED)) break
                    val used = withContext(Dispatchers.IO) { offlineDownloads.offlineBytes() }
                    if (used >= policy.budgetMb * 1048576L) break
                    val book = libraryRepository.book(id) ?: remoteConnections.prepareBook(ref).getOrNull() ?: continue
                    downloadCoordinator.enqueue(book, OfflineNetworkPolicy.UNMETERED) { generation ->
                        managed.markGeneration(id, generation)
                    }
                }
            }
        }
    }
}
