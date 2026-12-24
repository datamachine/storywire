package app.storywire.data.local

import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Owns private, restart-safe audio files. It never stores credentials or server URLs. */
class OfflineDownloadFileStore(private val root: File) {
    init {
        require(root.isAbsolute) { "Offline download root must be absolute" }
    }

    fun generationDirectory(bookId: String, generation: String): File =
        File(File(root, safeSegment(bookId)), safeSegment(generation))

    fun partialFile(bookId: String, generation: String, partIndex: Int): File {
        require(partIndex >= 0) { "Part index must not be negative" }
        return File(generationDirectory(bookId, generation), "$partIndex.part")
    }

    fun publishedFile(bookId: String, generation: String, partIndex: Int): File {
        require(partIndex >= 0) { "Part index must not be negative" }
        return File(generationDirectory(bookId, generation), "$partIndex.audio")
    }

    fun openPartial(file: File): RandomAccessFile {
        file.parentFile?.mkdirs()
        return RandomAccessFile(file, "rw")
    }

    fun writeAt(file: File, offset: Long, bytes: ByteArray) {
        require(offset >= 0L) { "File offset must not be negative" }
        openPartial(file).use { output ->
            output.seek(offset)
            output.write(bytes)
        }
    }

    fun sync(file: File) {
        RandomAccessFile(file, "rw").use { output -> output.fd.sync() }
    }

    fun publishPart(bookId: String, generation: String, partIndex: Int): File {
        val partial = partialFile(bookId, generation, partIndex)
        require(partial.isFile) { "Cannot publish a missing partial download" }
        val published = publishedFile(bookId, generation, partIndex)
        published.parentFile?.mkdirs()
        if (published.exists() && !published.delete()) {
            throw IOException("Cannot replace the existing published audio file")
        }
        if (!partial.renameTo(published)) {
            throw IOException("Cannot publish the downloaded audio file")
        }
        return published
    }

    fun fileUri(file: File): Uri = Uri.fromFile(file)

    fun publishedGenerations(bookId: String): List<String> =
        File(root, safeSegment(bookId)).listFiles()
            .orEmpty()
            .filter { directory ->
                directory.isDirectory && directory.listFiles().orEmpty().any { it.extension == "audio" }
            }
            .map { it.name }
            .sorted()

    fun generationDirectories(bookId: String): List<File> =
        File(root, safeSegment(bookId)).listFiles().orEmpty().filter(File::isDirectory)

    fun bookDirectories(): List<File> = root.listFiles().orEmpty().filter(File::isDirectory)

    fun deleteBook(bookId: String) {
        File(root, safeSegment(bookId)).deleteRecursively()
    }

    fun availableBytes(): Long {
        root.mkdirs()
        // Budget only space available now. Counting reclaimable caches would overstate
        // what this transfer can use without asking Android to evict other data.
        return root.usableSpace
    }

    fun rootDirectory(): File = root

    private fun safeSegment(value: String): String {
        require(value.isNotBlank()) { "Path segment must not be blank" }
        return value.map { character ->
            if (character.isLetterOrDigit() || character == '-' || character == '_') character else '_'
        }.joinToString("").take(120).ifBlank { "download" }
    }
}
