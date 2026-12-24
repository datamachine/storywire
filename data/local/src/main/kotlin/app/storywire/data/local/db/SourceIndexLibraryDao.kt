package app.storywire.data.local.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SourceIndexLibraryDao {
    @Query("SELECT * FROM source_index_libraries ORDER BY connectionName COLLATE NOCASE, name COLLATE NOCASE")
    fun observeAll(): Flow<List<SourceIndexLibraryEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM source_index_libraries)")
    fun observeHasLibraries(): Flow<Boolean>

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
