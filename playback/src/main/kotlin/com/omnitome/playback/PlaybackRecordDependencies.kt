package com.omnitome.playback

import com.omnitome.model.Book
import com.omnitome.model.records.RecordsRepository

/** Application-owned local data supplied to the service without exposing Room implementation. */
interface PlaybackRecordDependencies {
    fun recordsRepository(): RecordsRepository
    suspend fun recordingBook(catalogBookId: String): Book?
}
