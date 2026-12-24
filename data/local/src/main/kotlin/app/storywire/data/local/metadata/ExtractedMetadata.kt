package app.storywire.data.local.metadata

/**
 * Metadata extracted from a single audio file. All fields except [durationMs] are optional;
 * missing tags are `null` rather than throw or fabricate values.
 */
data class ExtractedMetadata(
    val title: String?,
    val artist: String?,
    val album: String?,
    val trackNumber: Int?,
    val discNumber: Int?,
    val durationMs: Long,
    val artworkBytes: ByteArray?,
)
