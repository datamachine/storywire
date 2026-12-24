package app.storywire.data.remote

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonPrimitive

internal object PlexStringSerializer : KSerializer<String> {
    override val descriptor: SerialDescriptor = PrimitiveSerialDescriptor("PlexString", PrimitiveKind.STRING)
    override fun serialize(encoder: Encoder, value: String) = encoder.encodeString(value)
    override fun deserialize(decoder: Decoder): String {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement()
        return (element as? JsonPrimitive)?.content ?: decoder.decodeString()
    }
}

data class PlexAlbumSummary(
    val ratingKey: String,
    val sectionKey: String,
    val title: String,
    val artist: String?,
    val summary: String?,
    val thumb: String?,
    val tags: List<String>,
    val sortTitle: String = title,
)

data class PlexTrack(
    val ratingKey: String,
    val parentAlbumKey: String,
    val discNumber: Int?,
    val trackNumber: Int?,
    val title: String,
    val durationMs: Long,
    val mediaPartId: String,
)

@Serializable internal data class PlexEnvelope(val MediaContainer: PlexContainer = PlexContainer())
@Serializable internal data class PlexContainer(
    val size: Int? = null,
    val totalSize: Int? = null,
    val offset: Int? = null,
    val machineIdentifier: String? = null,
    val Directory: List<PlexDirectory> = emptyList(),
    val Metadata: List<PlexMetadata> = emptyList(),
)
@Serializable internal data class PlexDirectory(
    @Serializable(with = PlexStringSerializer::class) val key: String? = null,
    val title: String? = null,
    val type: String? = null,
    @Serializable(with = PlexStringSerializer::class) val ratingKey: String? = null,
    @Serializable(with = PlexStringSerializer::class) val parentKey: String? = null,
    val parentTitle: String? = null,
    val summary: String? = null,
    val thumb: String? = null,
    val Genre: List<PlexTag> = emptyList(),
    val Collection: List<PlexTag> = emptyList(),
    val titleSort: String? = null,
    val addedAt: Long? = null,
    val originallyAvailableAt: String? = null,
    val year: Int? = null,
    val Style: List<PlexTag> = emptyList(),
)
@Serializable internal data class PlexMetadata(
    @Serializable(with = PlexStringSerializer::class) val ratingKey: String? = null,
    @Serializable(with = PlexStringSerializer::class) val librarySectionID: String? = null,
    val type: String? = null,
    @Serializable(with = PlexStringSerializer::class) val parentRatingKey: String? = null,
    @Serializable(with = PlexStringSerializer::class) val parentKey: String? = null,
    val title: String? = null,
    val parentTitle: String? = null,
    val summary: String? = null,
    val thumb: String? = null,
    val index: Int? = null,
    val parentIndex: Int? = null,
    val duration: Long? = null,
    val Genre: List<PlexTag> = emptyList(),
    val Collection: List<PlexTag> = emptyList(),
    val titleSort: String? = null,
    val addedAt: Long? = null,
    val originallyAvailableAt: String? = null,
    val year: Int? = null,
    val Style: List<PlexTag> = emptyList(),
    val Mood: List<PlexTag> = emptyList(),
    val content: String? = null,
    val subtype: String? = null,
    val Media: List<PlexMedia> = emptyList(),
)
@Serializable internal data class PlexTag(
    val tag: String? = null,
    @Serializable(with = PlexStringSerializer::class) val id: String? = null,
)
@Serializable internal data class PlexMedia(@Serializable(with = PlexStringSerializer::class) val id: String? = null, val Part: List<PlexPart> = emptyList())
@Serializable internal data class PlexPart(
    @Serializable(with = PlexStringSerializer::class) val id: String? = null,
    val key: String? = null,
    val file: String? = null,
    val duration: Long? = null,
)
