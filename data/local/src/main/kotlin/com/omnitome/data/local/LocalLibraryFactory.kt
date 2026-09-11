package com.omnitome.data.local

import android.content.Context
import com.omnitome.data.local.db.OmnitomeDatabase
import com.omnitome.data.local.metadata.ChapterExtractor
import com.omnitome.data.local.metadata.MetadataExtractor
import com.omnitome.data.local.saf.SafBookImporter

/**
 * Assembles the local data stack, keeping Room and its DAO types internal to `:data:local` so
 * consumers (the app module) only ever see [LocalLibraryRepository].
 */
fun createLocalLibraryRepository(context: Context): LocalLibraryRepository {
    val appContext = context.applicationContext
    val database = OmnitomeDatabase.create(appContext)
    val metadataExtractor = MetadataExtractor(appContext)
    return LocalLibraryRepository(
        context = appContext,
        dao = database.catalogDao(),
        importer = SafBookImporter(appContext, metadataExtractor),
        chapterExtractor = ChapterExtractor(appContext),
    )
}
