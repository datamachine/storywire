package app.storywire.player.ui.remote

import app.storywire.player.di.RemoteConnectionState
import app.storywire.model.Book
import app.storywire.model.source.RemoteLibraryKey
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef
import app.storywire.model.source.SourceLibrary
import app.storywire.model.source.SourcePage
import kotlinx.coroutines.flow.StateFlow

interface RemoteCatalogGateway {
    val connections: StateFlow<RemoteConnectionState>
    suspend fun libraries(connectionId: String): Result<List<SourceLibrary>>
    suspend fun books(account: SourceAccount, libraryId: String, page: Int): Result<SourcePage>
    suspend fun cover(ref: SourceBookRef): Result<String?>
    suspend fun prepareBook(ref: SourceBookRef): Result<Book>
    suspend fun setLibraryEnabled(key: RemoteLibraryKey, enabled: Boolean): Result<Unit>
}
