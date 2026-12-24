package app.storywire.playback

import app.storywire.model.Book
import app.storywire.model.records.RecordsRepository

/** Application-owned local data supplied to the service without exposing Room implementation. */
interface PlaybackRecordDependencies {
    fun recordsRepository(): RecordsRepository
    suspend fun recordingBook(catalogBookId: String): Book?
}
