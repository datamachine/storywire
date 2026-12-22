package com.omnitome.app.ui.remote

import com.omnitome.app.di.RemoteConnectionState
import com.omnitome.model.Book
import com.omnitome.model.source.RemoteLibraryKey
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceLibrary
import com.omnitome.model.source.SourcePage
import kotlinx.coroutines.flow.StateFlow

interface RemoteCatalogGateway {
    val connections: StateFlow<RemoteConnectionState>
    suspend fun libraries(connectionId: String): Result<List<SourceLibrary>>
    suspend fun books(account: SourceAccount, libraryId: String, page: Int): Result<SourcePage>
    suspend fun cover(ref: SourceBookRef): Result<String?>
    suspend fun prepareBook(ref: SourceBookRef): Result<Book>
    suspend fun setLibraryEnabled(key: RemoteLibraryKey, enabled: Boolean): Result<Unit>
}
