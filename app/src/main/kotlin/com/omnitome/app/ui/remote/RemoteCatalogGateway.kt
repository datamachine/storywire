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
    suspend fun cover(ref: SourceBookRef): Result<String?>
    suspend fun selectLibrary(libraryId: String?): Result<Unit>
    suspend fun importBook(ref: SourceBookRef): Result<Book>
}
