package com.omnitome.data.local.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert

@Dao
interface SourceIndexLibraryDao {
    @Upsert
    suspend fun upsert(entity: SourceIndexLibraryEntity)

    @Query(
        "UPDATE source_index_libraries SET enabled = :enabled " +
            "WHERE connectionId = :connectionId AND userId = :userId AND libraryId = :libraryId",
    )
    suspend fun setEnabled(connectionId: String, userId: String, libraryId: String, enabled: Boolean)

    @Query("DELETE FROM source_index_libraries WHERE connectionId = :connectionId")
    suspend fun deleteForAccount(connectionId: String)
}
