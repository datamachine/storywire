package app.storywire.data.local.saf

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import app.storywire.data.local.mapping.ImportedFile
import app.storywire.data.local.metadata.MetadataExtractor
import app.storywire.model.PlaybackResource

/** Result of listing a user-selected folder for a single book's files. */
data class FolderImport(
    val files: List<ImportedFile>,
    val containerName: String?,
)

/**
 * Storage Access Framework interaction: lists user-selected files/folders, persists read
 * permission, and hands off to [MetadataExtractor]. Produces [ImportedFile]s — never filesystem
 * paths — so the rest of the stack sees only `content://` URIs.
 */
class SafBookImporter(
    private val context: Context,
    private val metadataExtractor: MetadataExtractor,
) {
    companion object {
        val SUPPORTED_EXTENSIONS = setOf(
            "mp3", "m4a", "m4b", "aac", "ogg", "opus", "flac", "wav",
        )
    }

    /** Persists read access to a user-selected document/tree so it survives app restart. */
    fun takePersistablePermission(uri: Uri) {
            context.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
            )
    }

    fun importSingleFile(uri: Uri): FolderImport {
        val name = displayName(uri) ?: "audiobook"
        val file = importedFile(uri, name)
        return FolderImport(files = listOf(file), containerName = null)
    }

    fun importFolder(treeUri: Uri): FolderImport {
        val doc = DocumentFile.fromTreeUri(context, treeUri) ?: return FolderImport(emptyList(), null)
        val children = doc.listFiles().orEmpty()
            .filter { it.isFile }
            .filter { extension(it.name) in SUPPORTED_EXTENSIONS }
        val files = children.map { child -> importedFile(child.uri, child.name ?: "part") }
        return FolderImport(files = files, containerName = doc.name)
    }

    private fun importedFile(uri: Uri, name: String): ImportedFile = ImportedFile(
        resource = PlaybackResource.Local(uri),
        displayName = name,
        metadata = metadataExtractor.extract(uri),
    )

    private fun displayName(uri: Uri): String? {
        val doc = DocumentFile.fromSingleUri(context, uri)
        return doc?.name ?: uri.lastPathSegment
    }

    private fun extension(name: String?): String =
        name?.substringAfterLast('.', "")?.lowercase().orEmpty()
}
