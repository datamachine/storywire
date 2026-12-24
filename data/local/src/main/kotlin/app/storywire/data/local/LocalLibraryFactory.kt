package app.storywire.data.local

import android.content.Context
import app.storywire.data.local.db.StorywireDatabase
import app.storywire.data.local.metadata.ChapterExtractor
import app.storywire.data.local.metadata.MetadataExtractor
import app.storywire.data.local.records.RoomRecordsRepository
import app.storywire.data.local.records.RecordLinker
import app.storywire.data.local.records.RecordsArchive
import app.storywire.data.local.saf.SafBookImporter
import app.storywire.model.records.RecordsRepository

data class LocalData(
    val library: LocalLibraryRepository,
    val downloads: OfflineDownloadRepository,
    val progressSync: ProgressSyncRepository,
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
    val database = StorywireDatabase.create(appContext)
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
        progressSync = RoomProgressSyncRepository(database),
        remoteIndex = RemoteLibraryIndexRepository(database.sourceIndexDao(), database.sourceIndexLibraryDao()),
        offlineFiles = offlineFiles,
        records = RoomRecordsRepository(database),
        recordLinker = RecordLinker(database),
        recordsArchive = RecordsArchive(database),
    )
}
