package eu.kanade.tachiyomi.animeextension.pt.anitsu

import eu.kanade.tachiyomi.animesource.model.SAnime
import keiyoushi.utils.parseAs
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl.Companion.toHttpUrl

const val PAGE_SIZE = 50

fun catalogUrl(page: Int, query: String) = "https://aniapi.kingvegeta.workers.dev/api/catalog".toHttpUrl().newBuilder()
    .addQueryParameter("page", page.toString())
    .addQueryParameter("limit", PAGE_SIZE.toString())
    .apply { if (query.isNotBlank()) addQueryParameter("q", query.trim()) }
    .build()

@Serializable
class Catalog(private val total: Int, private val animes: List<Series>) {
    fun visible() = animes.filter { it.visible }
    fun hasNext(page: Int, limit: Int = PAGE_SIZE) = page * limit < total
}

private val collectionPrefix = Regex("""^([0-9]{2})[.]\s+(?=\S)""")

@Serializable
class Series(
    private val name: String,
    private val path: String,
    private val hidden: Int,
    @SerialName("media_type") private val mediaType: String,
    private val jikan: String? = null,
) {
    val visible get() = hidden == 0 && mediaType == "anime"
    val folder get() = "$path/$name"

    private val prefix get() = if (path.endsWith("/Monogatari Series")) collectionPrefix.find(name) else null
    val displayTitle get() = prefix?.let { name.removePrefix(it.value) } ?: name
    val collection get() = prefix?.let { "Monogatari Series • Ordem ${it.groupValues[1]}" }

    fun metadata() = try {
        jikan?.parseAs<Metadata>()
    } catch (_: SerializationException) {
        null
    }

    fun toAnime(): SAnime {
        val info = metadata()
        return SAnime.create().apply {
            url = folder
            title = displayTitle
            thumbnail_url = info?.cover
            description = listOfNotNull(collection, info?.synopsis).joinToString("\n\n").ifBlank { null }
            genre = info?.genres?.joinToString { it.name }
            status = when (info?.status?.lowercase()) {
                "finished airing" -> SAnime.COMPLETED
                "currently airing" -> SAnime.ONGOING
                else -> SAnime.UNKNOWN
            }
            initialized = true
        }
    }
}

@Serializable
class Metadata(
    private val images: Images? = null,
    val synopsis: String? = null,
    val genres: List<Genre>? = null,
    val status: String? = null,
) {
    val cover get() = images?.jpg?.let { it.imageUrl ?: it.smallImageUrl }
}

@Serializable
class Genre(val name: String)

@Serializable
class Images(val jpg: Cover? = null)

@Serializable
class Cover(
    @SerialName("image_url") val imageUrl: String? = null,
    @SerialName("small_image_url") val smallImageUrl: String? = null,
)
