package eu.kanade.tachiyomi.animeextension.pt.anistream

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
class SuccessEnvelope(
    val success: Boolean = false,
    val message: String? = null,
)

@Serializable
class ItemListEnvelope(
    val success: Boolean = false,
    val message: String? = null,
    val data: ItemListDto? = null,
)

@Serializable
class ItemEnvelope(
    val success: Boolean = false,
    val message: String? = null,
    val data: ItemDto? = null,
)

@Serializable
class ItemArrayEnvelope(
    val success: Boolean = false,
    val message: String? = null,
    val data: List<ItemDto>? = null,
)

@Serializable
class ItemListDto(
    @SerialName("Items") val items: List<ItemDto> = emptyList(),
    @SerialName("StartIndex") val startIndex: Int = 0,
    @SerialName("TotalRecordCount") val total: Int = 0,
)

@Serializable
class ItemDto(
    @SerialName("Name") val name: String = "",
    @SerialName("Id") val id: String = "",
    @SerialName("Type") val type: String? = null,
    @SerialName("Overview") val overview: String? = null,
    @SerialName("Genres") val genres: List<String> = emptyList(),
    @SerialName("ProductionYear") val productionYear: Int? = null,
    @SerialName("PremiereDate") val premiereDate: String? = null,
    @SerialName("CommunityRating") val communityRating: Double? = null,
    @SerialName("Status") val status: String? = null,
    @SerialName("IndexNumber") val indexNumber: Int? = null,
    @SerialName("SeriesId") val seriesId: String? = null,
    @SerialName("SeriesPrimaryImageTag") val seriesPrimaryImageTag: String? = null,
    @SerialName("ImageTags") val imageTags: ImageTagsDto? = null,
    @SerialName("BackdropImageTags") val backdropImageTags: List<String> = emptyList(),
    @SerialName("Studios") val studios: List<NameDto> = emptyList(),
    @SerialName("MediaSources") val mediaSources: List<MediaSourceDto> = emptyList(),
    @SerialName("HasSubtitles") val hasSubtitles: Boolean = false,
) {
    val primaryTag: String? get() = imageTags?.primary

    fun posterUrl(): String? = primaryTag?.let { "$MEDIA_URL/Items/$id/Images/Primary?tag=$it" }

    fun backdropUrl(): String? = backdropImageTags.firstOrNull()
        ?.let { "$MEDIA_URL/Items/$id/Images/Backdrop/0?tag=$it" }
}

@Serializable
class ImageTagsDto(@SerialName("Primary") val primary: String? = null)

@Serializable
class NameDto(@SerialName("Name") val name: String = "")

@Serializable
class MediaSourceDto(
    @SerialName("Id") val id: String? = null,
    @SerialName("Container") val container: String? = null,
    @SerialName("Bitrate") val bitrate: Long? = null,
    @SerialName("MediaStreams") val mediaStreams: List<MediaStreamDto> = emptyList(),
    @SerialName("DirectStreamUrl") val directStreamUrl: String? = null,
    @SerialName("TranscodingUrl") val transcodingUrl: String? = null,
)

@Serializable
class MediaStreamDto(
    @SerialName("Type") val type: String = "",
    @SerialName("Index") val index: Int = -1,
    @SerialName("Codec") val codec: String? = null,
    @SerialName("Language") val language: String? = null,
    @SerialName("DisplayTitle") val displayTitle: String? = null,
    @SerialName("Title") val title: String? = null,
    @SerialName("IsDefault") val isDefault: Boolean = false,
    @SerialName("IsExternal") val isExternal: Boolean = false,
    @SerialName("Height") val height: Int? = null,
    @SerialName("BitRate") val bitRate: Int? = null,
)

@Serializable
class PlaybackInfoDto(
    @SerialName("MediaSources") val mediaSources: List<MediaSourceDto> = emptyList(),
    @SerialName("PlaySessionId") val playSessionId: String? = null,
)

@Serializable
class JellyfinAuthEnvelope(
    val success: Boolean = false,
    val message: String? = null,
    val data: JellyfinAuthDto? = null,
)

@Serializable
class JellyfinAuthDto(
    @SerialName("AccessToken") val accessToken: String? = null,
    @SerialName("User") val user: JellyfinUserDto? = null,
)

@Serializable
class JellyfinUserDto(@SerialName("Id") val id: String? = null)

internal const val MEDIA_URL = "https://app.anistream.biz"
