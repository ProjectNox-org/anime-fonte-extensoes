package eu.kanade.tachiyomi.animeextension.pt.redecanais.htmlproxy

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.util.Locale

class ImageProxy(
    baseUrl: String,
    private val userAgentProvider: () -> String,
) : Interceptor {

    private val baseHost = baseUrl.toHttpUrl().host
    private val referer = "${baseUrl.trimEnd('/')}/"

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.shouldProxyImage()) return chain.proceed(request)

        val protocol = chain.connection()?.protocol() ?: Protocol.HTTP_1_1
        val url = request.url.toString()
        val normalizedUrl = url.toRedeCanaisHost(baseHost)
        val cached = ImageCache.getOrWait(url, IMAGE_WAIT_TIMEOUT_MS)?.toResponse(request, protocol)
            ?: ImageCache.getOrWait(normalizedUrl, IMAGE_WAIT_TIMEOUT_MS)?.toResponse(request, protocol)
        if (cached != null) return cached

        val directRequest = request.newBuilder()
            .header("Referer", referer)
            .header("User-Agent", userAgentProvider())
            .build()
        return chain.proceed(directRequest)
    }

    private fun Request.shouldProxyImage(): Boolean {
        if (method != "GET" || (url.host != baseHost && !url.host.isRedeCanaisHost())) return false

        val path = url.encodedPath.lowercase(Locale.ROOT)
        if (path == "/__rc_thumb") return false

        return header("Accept")?.contains("image/", ignoreCase = true) == true ||
            IMAGE_EXTENSIONS.any(path::endsWith)
    }

    private companion object {
        const val IMAGE_WAIT_TIMEOUT_MS = 15_000L
        val IMAGE_EXTENSIONS = setOf(".jpg", ".jpeg", ".png", ".webp", ".gif")
    }
}
