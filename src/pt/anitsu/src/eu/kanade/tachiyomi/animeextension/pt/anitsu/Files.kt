package eu.kanade.tachiyomi.animeextension.pt.anitsu

import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import kotlin.time.Instant

@Serializable
class Directory(val files: List<FileItem>)

@Serializable
class FileItem(
    val name: String,
    @SerialName("is_directory") val isDirectory: Boolean,
    val modified: String? = null,
)

fun cloudUrl(endpoint: String, path: String) = endpoint.toHttpUrl().newBuilder()
    .addQueryParameter("path", path)
    .build()

fun locked(code: Int) = code == 401 || code == 403

private val digits = Regex("""\d+""")

fun naturalKey(name: String) = digits.replace(name.lowercase()) { it.value.padStart(12, '0') }

private val videos = setOf("mp4", "mkv", "avi", "webm", "m4v", "mov", "ts", "ogm")

fun isVideo(name: String) = name.substringAfterLast('.', "").lowercase() in videos

@OptIn(kotlin.time.ExperimentalTime::class)
fun fileTime(value: String?) = value?.let { Instant.parseOrNull(it)?.toEpochMilliseconds() } ?: 0L

fun playbackHeaders(sent: Request, url: HttpUrl) = sent.takeIf { it.url == url }?.headers?.newBuilder()
    ?.removeAll("Range")
    ?.removeAll("Host")
    ?.removeAll("Connection")
    ?.build()

private val seasonPattern = Regex("""(?i)\b(?:s|t|season|temporada)[ ._-]*(\d{1,2})(?=\b|e\d)|\b(\d{1,2})[ªºa]?\s*temporada""")
private val episodePattern = Regex("""(?i)(?:\b[st]\d{1,2}[ ._-]*e|\be(?:p(?:is[oó]dio|isode)?)?[ ._-]*|\bova[ ._-]+|^| - )(\d{1,4}(?:[.,]\d+)?)(?:v\d+)?(?=$|[ _\-\[\]])""")

fun seasonNumber(name: String) = seasonPattern.find(name)?.groupValues?.drop(1)?.firstNotNullOfOrNull { it.toIntOrNull() }

fun episodeNumber(name: String) = episodePattern.find(name.substringAfterLast('/'))?.groupValues?.get(1)?.replace(',', '.')?.toFloatOrNull()

fun audioOptions(value: String?) = when (value) {
    "por" -> listOf("alang" to "por,pt,pt-BR")
    "jpn" -> listOf("alang" to "jpn,ja")
    "eng" -> listOf("alang" to "eng,en")
    "spa" -> listOf("alang" to "spa,es")
    "1", "2", "3", "4" -> listOf("aid" to value)
    else -> emptyList()
}

private val subtitleFormats = setOf("srt", "ass", "ssa", "vtt")
private val subtitleFolders = setOf("legenda", "legendas", "sub", "subs", "subtitle", "subtitles")
private val languageTag = Regex("""(?i)(?:[a-z]{2}|por|eng|spa|jpn|fra|ita|deu)(?:[-_][a-z]{2})?""")

fun isSubtitleFolder(path: String) = path.substringAfterLast('/').lowercase() in subtitleFolders

fun isSubtitle(path: String) = path.substringAfterLast('.', "").lowercase() in subtitleFormats

fun externalSubtitles(endpoint: String, video: String, files: List<String>): List<Pair<String, String>> {
    val folder = video.substringBeforeLast('/')
    val stem = video.substringAfterLast('/').substringBeforeLast('.')
    return files.distinct().mapNotNull { path ->
        if (!isSubtitle(path)) return@mapNotNull null
        val parent = path.substringBeforeLast('/')
        if (parent != folder && !(isSubtitleFolder(parent) && parent.substringBeforeLast('/') == folder)) return@mapNotNull null
        val name = path.substringAfterLast('/').substringBeforeLast('.')
        val language = when {
            name.equals(stem, true) -> "Externa"
            name.startsWith("$stem.", true) -> name.drop(stem.length + 1).takeIf(languageTag::matches) ?: return@mapNotNull null
            else -> return@mapNotNull null
        }
        val format = path.substringAfterLast('.').uppercase()
        cloudUrl(endpoint, path).toString() to "$language ($format)"
    }
}

private val temporaryErrors = setOf(408, 429, 500, 502, 503, 504)

// Retry the failed listing only. Never restart a large series or return a partial episode list.
suspend fun listingRequest(
    wait: suspend (Long) -> Unit = { delay(it) },
    request: suspend () -> Response,
): Response {
    for (backoff in listOf(2000L, 5000L)) {
        val response = try {
            request()
        } catch (e: IOException) {
            if (e !is SocketTimeoutException && e !is SocketException && e !is EOFException) throw e
            wait(backoff)
            continue
        }
        if (response.code !in temporaryErrors) return response
        val retryAfter = response.header("Retry-After")
        val pause = when {
            retryAfter != null -> {
                val seconds = retryAfter.toLongOrNull()?.takeIf { it in 0L..30L } ?: return response
                maxOf(backoff, seconds * 1000L)
            }
            response.code == 429 -> backoff * 2
            else -> backoff
        }
        response.close()
        wait(pause)
    }
    return request()
}
