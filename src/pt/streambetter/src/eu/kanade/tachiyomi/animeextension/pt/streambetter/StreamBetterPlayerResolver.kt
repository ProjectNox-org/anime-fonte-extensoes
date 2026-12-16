package eu.kanade.tachiyomi.animeextension.pt.streambetter

import android.annotation.SuppressLint
import android.app.Application
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

internal data class ResolvedStream(
    val url: String,
    val label: String,
)

internal object StreamBetterStreamExtractor {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun decodePayload(raw: String?): Map<String, JsonElement>? {
        if (raw.isNullOrBlank() || raw == "null") return null
        return runCatching {
            val content = json.parseToJsonElement(raw).jsonPrimitive.contentOrNull ?: raw
            json.parseToJsonElement(content).jsonObject
        }.getOrNull()
    }

    fun capturePayload(payload: Map<String, JsonElement>, sink: (String, String) -> Unit) {
        payload["hlsUrl"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isHttp() }?.let {
            sink(it, labelFor(it, hlsInstance = true))
        }
        payload["videoState"]?.jsonObject?.get("currentSrc")?.jsonPrimitive?.contentOrNull?.trim()
            ?.takeIf { it.isHttp() }
            ?.let { sink(it, labelFor(it, hlsInstance = false)) }
        payload["videos"]?.jsonArray?.forEach { element ->
            val obj = element.jsonObject
            listOfNotNull(obj["src"]?.jsonPrimitive?.contentOrNull, obj["currentSrc"]?.jsonPrimitive?.contentOrNull)
                .map { it.trim() }
                .filter { it.isHttp() }
                .forEach { sink(it, labelFor(it, hlsInstance = false)) }
            obj["sources"]?.jsonArray?.forEach { source ->
                val src = source.jsonPrimitive.contentOrNull.orEmpty().trim()
                if (src.isHttp()) sink(src, labelFor(src, hlsInstance = false))
            }
        }
        payload["resources"]?.jsonArray?.forEach { element ->
            val url = element.jsonPrimitive.contentOrNull.orEmpty().trim()
            if (isMediaUrl(url)) sink(url, labelFor(url, hlsInstance = false))
        }
    }

    fun labelFor(url: String, hlsInstance: Boolean = false): String {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return when {
            hlsInstance || path.endsWith(".m3u8") -> "StreamBetter - HLS"
            path.endsWith(".mpd") -> "StreamBetter - DASH"
            else -> "StreamBetter - MP4"
        }
    }

    fun isMediaUrl(url: String): Boolean {
        val path = url.substringBefore('?').substringBefore('#').lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".mpd")
    }

    private fun String?.isHttp(): Boolean {
        val value = this?.trim().orEmpty()
        return value.startsWith("https://") || value.startsWith("http://")
    }
}

internal class StreamBetterPlayerResolver(
    @Suppress("unused") private val client: OkHttpClient,
) {
    private val context by lazy { Injekt.get<Application>().applicationContext }

    @Volatile
    private var cachedUserAgent: String? = null

    fun resolveUserAgent(): String = cachedUserAgent ?: runCatching {
        WebSettings.getDefaultUserAgent(context)
    }.getOrDefault(FALLBACK_UA).also { cachedUserAgent = it }

    suspend fun resolve(embedUrl: String): List<ResolvedStream> = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) {
        suspendCancellableCoroutine { continuation ->
            Handler(Looper.getMainLooper()).post {
                if (!continuation.isActive) return@post
                startResolution(embedUrl, continuation)
            }
        }
    } ?: emptyList()

    @SuppressLint("SetJavaScriptEnabled")
    private fun startResolution(
        embedUrl: String,
        continuation: kotlinx.coroutines.CancellableContinuation<List<ResolvedStream>>,
    ) {
        val handler = Handler(Looper.getMainLooper())
        val finished = AtomicBoolean(false)
        val mediaUrls = ConcurrentHashMap.newKeySet<String>()
        val mediaLabels = ConcurrentHashMap<String, String>()
        val seenRequests = ConcurrentHashMap.newKeySet<String>()
        val loggedVerified = AtomicBoolean(false)
        var loggedFirstPoll = false

        var webView: WebView? = null
        var verifiedAt = 0L
        var mediaFoundAt = 0L

        fun cleanup() {
            handler.removeCallbacksAndMessages(null)
            runCatching { webView?.stopLoading() }
            runCatching { webView?.destroy() }
            webView = null
        }

        fun finishWith(streams: List<ResolvedStream>) {
            if (!finished.compareAndSet(false, true)) return
            cleanup()
            if (continuation.isActive) continuation.resume(streams)
        }

        fun capture(url: String, label: String) {
            if (mediaUrls.add(url)) {
                mediaLabels[url] = label
                Log.d(TAG, "captured label=$label url=${url.take(180)}")
            }
        }

        fun streamsFromCaptured(): List<ResolvedStream> = mediaUrls
            .toList()
            .sortedBy { if (mediaLabels[it]?.contains("MP4", true) == true) 1 else 0 }
            .map { url -> ResolvedStream(url, mediaLabels[url] ?: StreamBetterStreamExtractor.labelFor(url)) }

        fun logDiagnostic(view: WebView, reason: String) {
            Log.d(TAG, "diagnostic reason=$reason url=${view.url} media=${mediaUrls.size}")
            runCatching {
                view.evaluateJavascript(DIAGNOSTIC_JS) { raw ->
                    val payload = StreamBetterStreamExtractor.decodePayload(raw) ?: return@evaluateJavascript
                    val href = payload["href"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val title = payload["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val hls = payload["hlsUrl"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val video = payload["videoState"]?.toString().orEmpty().take(500)
                    val selects = payload["selects"]?.toString().orEmpty().take(800)
                    Log.d(
                        TAG,
                        "diagnostic-state href=${href.take(200)} title=${title.take(100)} " +
                            "hls=${hls.take(200)} video=$video selects=$selects",
                    )
                }
            }
        }

        fun schedulePoll(view: WebView) {
            if (finished.get()) return
            val runnable = object : Runnable {
                override fun run() {
                    if (finished.get() || webView !== view) return
                    view.evaluateJavascript(DIAGNOSTIC_JS) { raw ->
                        if (finished.get()) return@evaluateJavascript
                        val payload = StreamBetterStreamExtractor.decodePayload(raw)
                        if (payload != null) {
                            val href = payload["href"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            val title = payload["title"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            val verified = href.contains("tsv=", true) || (title.isNotBlank() && !title.contains("Verificando", true))
                            if (verified && loggedVerified.compareAndSet(false, true)) {
                                verifiedAt = System.currentTimeMillis()
                                Log.d(TAG, "verified title=${title.take(100)} href=${href.take(240)}")
                                logDiagnostic(view, "verified")
                            }
                            StreamBetterStreamExtractor.capturePayload(payload) { url, label ->
                                capture(url, label)
                            }
                            if (mediaUrls.isNotEmpty() && mediaFoundAt == 0L) {
                                mediaFoundAt = System.currentTimeMillis()
                                logDiagnostic(view, "media-found")
                            }
                            if (!loggedFirstPoll) {
                                loggedFirstPoll = true
                                Log.d(TAG, "first-poll title=${title.take(100)} href=${href.take(200)} verified=$verified")
                            }
                            val now = System.currentTimeMillis()
                            if (mediaUrls.isNotEmpty() && now - mediaFoundAt >= MEDIA_SETTLE_MS) {
                                Log.d(TAG, "media-settled streams=${streamsFromCaptured().map { "${it.label}:${it.url.take(120)}" }}")
                                finishWith(streamsFromCaptured())
                                return@evaluateJavascript
                            }
                            if (verified && verifiedAt > 0 && now - verifiedAt >= POST_VERIFY_TIMEOUT_MS && mediaUrls.isEmpty()) {
                                Log.d(TAG, "post-verify-timeout url=${href.take(200)}")
                                finishWith(emptyList())
                                return@evaluateJavascript
                            }
                        }
                        handler.postDelayed(this, POLL_INTERVAL_MS)
                    }
                }
            }
            handler.postDelayed(runnable, POLL_INTERVAL_MS)
        }

        try {
            val ua = resolveUserAgent()
            val view = WebView(context)
            webView = view
            view.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                userAgentString = ua
                blockNetworkImage = false
                loadsImagesAutomatically = true
            }
            CookieManager.getInstance().apply {
                setAcceptCookie(true)
                setAcceptThirdPartyCookies(view, true)
            }
            view.measure(
                View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 1280, 720)
            view.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                    val url = request.url.toString()
                    if (url == WRAPPER_URL) {
                        return WebResourceResponse(
                            "text/html",
                            "utf-8",
                            ByteArrayInputStream(wrapperHtml(embedUrl).toByteArray(Charsets.UTF_8)),
                        )
                    }
                    if (isInteresting(url)) {
                        val key = url.substringBefore('?')
                        if (seenRequests.add(key)) {
                            Log.d(TAG, "request ${request.method} url=${url.take(180)}")
                        }
                    }
                    return null
                }

                override fun onPageFinished(view: WebView, url: String) {
                    Log.d(TAG, "page-finished url=${url.take(180)}")
                    schedulePoll(view)
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                    if (request.isForMainFrame) {
                        Log.d(TAG, "main-frame-error code=${error.errorCode} desc=${error.description} url=${request.url}")
                    }
                }
            }
            Log.d(TAG, "load url=${embedUrl.take(200)} ua=${ua.take(120)}")
            view.loadUrl(WRAPPER_URL)
            handler.postDelayed(
                Runnable {
                    if (!finished.get()) {
                        Log.d(TAG, "timeout url=${view.url} media=${mediaUrls.size}")
                        finishWith(streamsFromCaptured())
                    }
                },
                RESOLVE_TIMEOUT_MS,
            )
        } catch (t: Throwable) {
            Log.e(TAG, "resolver-start-error", t)
            finishWith(emptyList())
        }

        continuation.invokeOnCancellation {
            handler.post {
                finished.set(true)
                cleanup()
            }
        }
    }

    private fun wrapperHtml(embedUrl: String): String {
        val safeUrl = embedUrl
            .replace("&", "&amp;")
            .replace("\"", "&quot;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
        return """
            <!doctype html>
            <html><head><meta charset="utf-8"><style>html,body{margin:0;background:#000;width:100%;height:100%;overflow:hidden}iframe{border:0;width:100vw;height:100vh}</style></head>
            <body><iframe id="sb-frame" src="$safeUrl" allow="autoplay; encrypted-media; picture-in-picture" allowfullscreen></iframe></body></html>
        """.trimIndent()
    }

    private fun isInteresting(url: String): Boolean {
        if (url.contains("cloudflare", true) || url.contains("google", true) || url.contains("gstatic", true)) return false
        val path = url.substringBefore('?').lowercase()
        return StreamBetterStreamExtractor.isMediaUrl(url) ||
            path.contains("/api/") || path.contains("player") || path.contains("embed") || path.contains("stream")
    }

    companion object {
        private const val TAG = "STREAMBETTER_RESOLVER"
        private const val WRAPPER_URL = "https://streambetter.me/__sb_embed_wrapper"
        private const val RESOLVE_TIMEOUT_MS = 70_000L
        private const val POST_VERIFY_TIMEOUT_MS = 35_000L
        private const val MEDIA_SETTLE_MS = 2_500L
        private const val POLL_INTERVAL_MS = 1_200L
        private const val FALLBACK_UA =
            "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Mobile Safari/537.36"

        private const val DIAGNOSTIC_JS = """
(function() {
  try {
    var topDoc = document;
    var doc = topDoc;
    var win = window;
    var frame = topDoc.getElementById('sb-frame');
    try {
      if (frame && frame.contentDocument) {
        doc = frame.contentDocument;
        win = frame.contentWindow || window;
      }
    } catch (e) {}
    var videos = Array.prototype.slice.call(doc.querySelectorAll('video')).map(function(v) {
      return {
        src: v.src || '',
        currentSrc: v.currentSrc || '',
        sources: Array.prototype.slice.call(v.querySelectorAll('source')).map(function(s) { return s.src || ''; })
      };
    });
    var resources = [];
    try {
      resources = (win.performance ? win.performance.getEntriesByType('resource') : []).map(function(e) { return e.name || ''; });
    } catch (e) {}
    var selects = Array.prototype.slice.call(doc.querySelectorAll('select')).map(function(s) {
      return {
        id: s.id || '',
        value: s.value || '',
        options: Array.prototype.slice.call(s.options).map(function(o) {
          return { value: o.value || '', text: o.textContent || '', hidden: !!o.hidden };
        })
      };
    });
    var videoState = {};
    var v = doc.getElementById('video') || doc.querySelector('video');
    if (v) {
      videoState = {
        src: v.src || '',
        currentSrc: v.currentSrc || '',
        readyState: v.readyState,
        paused: !!v.paused,
        currentTime: v.currentTime,
        duration: v.duration,
        error: v.error ? { code: v.error.code || 0, message: v.error.message || '' } : null
      };
    }
    var hlsUrl = '';
    var hlsLevels = [];
    try {
      var h = win.hlsInstance;
      if (h) {
        hlsUrl = String(h.url || '');
        hlsLevels = (h.levels || []).map(function(l) {
          return { height: l.height || 0, width: l.width || 0, bitrate: l.bitrate || 0 };
        });
      }
    } catch (e) {}
    var href = '';
    var title = '';
    try { href = win.location.href || ''; } catch (e) {}
    try { title = doc.title || ''; } catch (e) {}
    res = JSON.stringify({
      href: href,
      title: title,
      videos: videos,
      resources: resources.slice(-120),
      selects: selects,
      videoState: videoState,
      hlsUrl: hlsUrl,
      hlsLevels: hlsLevels
    });
  } catch (e) {
    res = JSON.stringify({href: location.href, title: document.title, videos: [], resources: [], selects: [], videoState: {}, hlsUrl: '', hlsLevels: []});
  }
  return res;
})()
"""
    }
}
