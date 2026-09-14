package com.omnitome.data.remote

import android.net.Uri
import com.omnitome.model.Book
import com.omnitome.model.source.RemoteProvider
import com.omnitome.model.source.SourceAccount
import com.omnitome.model.source.SourceBookRef
import com.omnitome.model.source.SourceLibrary
import com.omnitome.model.source.SourcePage
import com.omnitome.playback.RemotePlaybackResolver

/** Account-bound provider capabilities used by source routing. */
interface RemoteSourceAdapter {
    val provider: RemoteProvider
    val account: SourceAccount

    suspend fun libraries(): List<SourceLibrary>
    suspend fun books(libraryId: String, page: Int): SourcePage
    suspend fun book(ref: SourceBookRef): Book
    suspend fun cover(ref: SourceBookRef): Uri?

    val playbackResolver: RemotePlaybackResolver
    val downloadBackend: RemoteDownloadBackend
}
