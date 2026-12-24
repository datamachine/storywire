package app.storywire.data.remote

import app.storywire.model.source.RemoteBookProgress
import app.storywire.model.source.SourceAccount
import app.storywire.model.source.SourceBookRef

/** Provider-neutral playback progress exchange bound to one configured server account. */
interface RemoteProgressSync {
    val account: SourceAccount

    /** Returns null when the server has no progress record yet for [ref]. */
    suspend fun fetchProgress(ref: SourceBookRef): RemoteBookProgress?

    suspend fun pushProgress(ref: SourceBookRef, progress: RemoteBookProgress)
}
