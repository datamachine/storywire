package com.omnitome.data.local

import android.content.Context
import com.omnitome.data.local.db.OmnitomeDatabase
import com.omnitome.data.local.metadata.ChapterExtractor
import com.omnitome.data.local.metadata.MetadataExtractor
import com.omnitome.data.local.records.RoomRecordsRepository
import com.omnitome.data.local.records.RecordLinker
import com.omnitome.data.local.records.RecordsArchive
import com.omnitome.data.local.saf.SafBookImporter
import com.omnitome.model.records.RecordsRepository

data class LocalData(
    val library: LocalLibraryRepository,
    val downloads: OfflineDownloadRepository,
    val remoteIndex: RemoteLibraryIndex,
    val offlineFiles: OfflineDownloadFileStore,
    val records: RecordsRepository,
    val recordLinker: RecordLinker,
    /** App-facing archive facade; Room and staging details remain internal to this module. */
    val recordsArchive: RecordsArchive,
)

/**
 * Assembles the local data stack, keeping Room and its DAO types internal to `:data:local` so
 * consumers (the app module) only ever see [LocalLibraryRepository].
 */
fun createLocalData(context: Context): LocalData {
    val appContext = context.applicationContext
    val database = OmnitomeDatabase.create(appContext)
    val metadataExtractor = MetadataExtractor(appContext)
    val offlineFiles = OfflineDownloadFileStore(
        java.io.File(appContext.noBackupFilesDir, "offline-audio"),
    )
    val downloads = RoomOfflineDownloadRepository(database.downloadDao(), offlineFiles)
    val library = LocalLibraryRepository(
        context = appContext,
        dao = database.catalogDao(),
        importer = SafBookImporter(appContext, metadataExtractor),
        chapterExtractor = ChapterExtractor(appContext),
    )
    return LocalData(
        library = library,
        downloads = downloads,
        remoteIndex = RemoteLibraryIndexRepository(database.sourceIndexDao(), database.sourceIndexLibraryDao()),
        offlineFiles = offlineFiles,
        records = RoomRecordsRepository(database),
        recordLinker = RecordLinker(database),
        recordsArchive = RecordsArchive(database),
    )
}
