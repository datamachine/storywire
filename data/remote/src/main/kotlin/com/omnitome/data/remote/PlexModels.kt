package com.omnitome.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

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
    val key: String? = null,
    val title: String? = null,
    val type: String? = null,
    val ratingKey: String? = null,
    val parentKey: String? = null,
    val parentTitle: String? = null,
    val summary: String? = null,
    val thumb: String? = null,
    val Genre: List<PlexTag> = emptyList(),
    val Collection: List<PlexTag> = emptyList(),
)
@Serializable internal data class PlexMetadata(
    val ratingKey: String? = null,
    val parentRatingKey: String? = null,
    val parentKey: String? = null,
    val title: String? = null,
    val parentTitle: String? = null,
    val summary: String? = null,
    val thumb: String? = null,
    val index: Int? = null,
    val parentIndex: Int? = null,
    val duration: Long? = null,
    val Genre: List<PlexTag> = emptyList(),
    val Collection: List<PlexTag> = emptyList(),
    val Media: List<PlexMedia> = emptyList(),
)
@Serializable internal data class PlexTag(val tag: String? = null)
@Serializable internal data class PlexMedia(val id: String? = null, val Part: List<PlexPart> = emptyList())
@Serializable internal data class PlexPart(
    val id: String? = null,
    val key: String? = null,
    val file: String? = null,
    val duration: Long? = null,
)
