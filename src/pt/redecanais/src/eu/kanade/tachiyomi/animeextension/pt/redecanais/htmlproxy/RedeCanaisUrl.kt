package eu.kanade.tachiyomi.animeextension.pt.redecanais.htmlproxy

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun String.toRedeCanaisHost(baseHost: String): String {
    val url = toHttpUrlOrNull() ?: return this
    if (!url.host.isRedeCanaisHost()) return this
    if (url.host == baseHost) return this
    return url.newBuilder().host(baseHost).build().toString()
}

internal fun String.isRedeCanaisHost(): Boolean {
    val normalized = lowercase().removePrefix("www.")
    return normalized.startsWith("redecanais.") || normalized.startsWith("redecanaisby.")
}
