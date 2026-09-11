package com.omnitome.data.local

import android.content.Context
import com.omnitome.data.local.db.OmnitomeDatabase
import com.omnitome.data.local.metadata.ChapterExtractor
import com.omnitome.data.local.metadata.MetadataExtractor
import com.omnitome.data.local.records.RoomRecordsRepository
import com.omnitome.data.local.saf.SafBookImporter
import com.omnitome.model.records.RecordsRepository

data class LocalData(
    val library: LocalLibraryRepository,
    val records: RecordsRepository,
)

/**
 * Assembles the local data stack, keeping Room and its DAO types internal to `:data:local` so
 * consumers (the app module) only ever see [LocalLibraryRepository].
 */
fun createLocalData(context: Context): LocalData {
    val appContext = context.applicationContext
    val database = OmnitomeDatabase.create(appContext)
    val metadataExtractor = MetadataExtractor(appContext)
    val library = LocalLibraryRepository(
        context = appContext,
        dao = database.catalogDao(),
        importer = SafBookImporter(appContext, metadataExtractor),
        chapterExtractor = ChapterExtractor(appContext),
    )
    return LocalData(
        library = library,
        records = RoomRecordsRepository(database),
    )
}

/** Temporary compatibility entry point until all callers consume the shared [LocalData]. */
fun createLocalLibraryRepository(context: Context): LocalLibraryRepository =
    createLocalData(context).library
