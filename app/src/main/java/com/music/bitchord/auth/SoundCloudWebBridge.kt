package com.music.bitchord.auth

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.soundcloud.SoundCloudService
import com.music.bitchord.data.web.QuietWebChromeClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Executes authenticated SoundCloud write requests (`POST`, `PUT`, `DELETE`)
 * inside a reusable offscreen WebView on `https://soundcloud.com/`.
 *
 * Bare OkHttp calls only carry the extracted `oauth_token` string without the
 * rest of the WebView's cookies, browser headers, or Chromium transport stack,
 * which SoundCloud rejects on state-changing `api-v2` requests. Running those
 * requests via `fetch(..., { credentials: 'include' })` from the user's own
 * signed-in `soundcloud.com` session keeps cookies and session headers aligned
 * with the real web app while surfacing any 401/403 verification response back
 * to the caller without trying to bypass challenges.
 */
object SoundCloudWebBridge {

    private const val TAG = "SoundCloudWebBridge"
    private const val BRIDGE_NAME = "BitChordScBridge"
    private const val ORIGIN_URL = "https://soundcloud.com/"
    private const val ALLOWED_API_HOST = "api-v2.soundcloud.com"
    private const val PAGE_READY_TIMEOUT_MS = 20_000L
    private const val REQUEST_TIMEOUT_MS = 20_000L
    private const val IDLE_DISPOSE_MS = 90_000L

    private val FORBIDDEN_FETCH_HEADERS = setOf(
        "user-agent",
        "origin",
        "referer",
        "host",
        "content-length",
        "cookie",
    )

    private val bridgeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutex = Mutex()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<SoundCloudService.RawHttpResponse?>>()
    private val activePageUrl = AtomicReference<String?>(null)

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var cachedUserAgent: String? = null

    private var pageReady: CompletableDeferred<Boolean>? = null
    private var idleDisposeJob: Job? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    /** Returns the WebView's browser User-Agent if known (used for follow signatures). */
    fun userAgent(): String? {
        cachedUserAgent?.let { return it }
        val ctx = appContext ?: return null
        return runCatching { browserUserAgent(WebSettings.getDefaultUserAgent(ctx)) }
            .getOrNull()
            ?.also { cachedUserAgent = it }
    }

    /** Destroys the cached WebView (for example, on explicit SoundCloud sign-out). */
    fun reset() {
        bridgeScope.launch {
            idleDisposeJob?.cancel()
            idleDisposeJob = null
            destroyWebViewLocked()
            pending.values.forEach { it.complete(null) }
            pending.clear()
        }
    }

    suspend fun execute(
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
    ): SoundCloudService.RawHttpResponse? {
        val context = appContext ?: return null
        val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            !uri.host.equals(ALLOWED_API_HOST, ignoreCase = true)
        ) {
            Log.w(TAG, "Refused non-SoundCloud API request: $url")
            return null
        }

        return mutex.withLock {
            withContext(Dispatchers.Main.immediate) {
                idleDisposeJob?.cancel()
                idleDisposeJob = null
                try {
                    val ready = ensureReadyLocked(context)
                    if (!ready) {
                        Log.w(TAG, "SoundCloud WebView did not reach ready state for $method ${uri.encodedPath}")
                        return@withContext null
                    }
                    val view = webView ?: return@withContext null
                    val requestId = UUID.randomUUID().toString()
                    val deferred = CompletableDeferred<SoundCloudService.RawHttpResponse?>()
                    pending[requestId] = deferred

                    val safeHeaders = JSONObject()
                    headers.forEach { (k, v) ->
                        if (k.lowercase() !in FORBIDDEN_FETCH_HEADERS && v.isNotBlank()) {
                            safeHeaders.put(k, v)
                        }
                    }

                    val script = buildFetchScript(
                        requestId = requestId,
                        url = url,
                        method = method,
                        headers = safeHeaders,
                        body = body,
                    )
                    view.evaluateJavascript(script, null)

                    val result = withTimeoutOrNull(REQUEST_TIMEOUT_MS) { deferred.await() }
                    if (result == null) {
                        Log.w(TAG, "WebView fetch timed out for $method ${uri.encodedPath}")
                    }
                    runCatching { CookieManager.getInstance().flush() }
                    result
                } catch (e: Exception) {
                    Log.w(TAG, "WebView fetch threw for $method ${uri.encodedPath}: ${e.message}")
                    null
                } finally {
                    pending.entries.removeIf { it.value.isCompleted }
                    scheduleIdleDisposeLocked()
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureReadyLocked(context: Context): Boolean {
        val existing = webView
        if (existing != null && isSoundCloudWebUrl(activePageUrl.get())) {
            return true
        }
        val ready = CompletableDeferred<Boolean>()
        pageReady = ready

        if (existing == null) {
            val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return false
            val created = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                val ua = browserUserAgent(settings.userAgentString)
                settings.userAgentString = ua
                cachedUserAgent = ua
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(FetchBridge(), BRIDGE_NAME)
                webChromeClient = QuietWebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean = !isSoundCloudLoginHost(request.url)

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        activePageUrl.set(url)
                        if (isSoundCloudWebUrl(url)) {
                            pageReady?.complete(true)
                        }
                    }
                }
                loadUrl(ORIGIN_URL)
            }
            webView = created
        } else {
            existing.loadUrl(ORIGIN_URL)
        }

        val ok = withTimeoutOrNull(PAGE_READY_TIMEOUT_MS) { ready.await() } == true
        if (!ok) {
            destroyWebViewLocked()
        } else {
            // Give SoundCloud's initial page scripts a brief moment to settle cookies.
            delay(250L)
        }
        return ok
    }

    private fun scheduleIdleDisposeLocked() {
        idleDisposeJob?.cancel()
        idleDisposeJob = bridgeScope.launch {
            delay(IDLE_DISPOSE_MS)
            if (mutex.tryLock()) {
                try {
                    destroyWebViewLocked()
                } finally {
                    mutex.unlock()
                }
            }
        }
    }

    private fun destroyWebViewLocked() {
        val current = webView ?: return
        webView = null
        activePageUrl.set(null)
        pageReady?.complete(false)
        pageReady = null
        pending.values.forEach { it.complete(null) }
        pending.clear()
        runCatching { CookieManager.getInstance().flush() }
        runCatching {
            current.removeJavascriptInterface(BRIDGE_NAME)
            current.stopLoading()
            current.destroy()
        }
    }

    private fun buildFetchScript(
        requestId: String,
        url: String,
        method: String,
        headers: JSONObject,
        body: String?,
    ): String {
        val reqIdJson = JSONObject.quote(requestId)
        val urlJson = JSONObject.quote(url)
        val methodJson = JSONObject.quote(method)
        val bodyJson = if (body != null) JSONObject.quote(body) else "null"
        return """
            (function() {
              var reqId = $reqIdJson;
              var opts = {
                method: $methodJson,
                credentials: 'include',
                headers: $headers
              };
              var payload = $bodyJson;
              if (payload !== null) {
                opts.body = payload;
              }
              fetch($urlJson, opts)
                .then(function(res) {
                  return res.text().then(function(text) {
                    if (window.$BRIDGE_NAME) {
                      window.$BRIDGE_NAME.onResponse(reqId, res.status, text || '');
                    }
                  });
                })
                .catch(function(err) {
                  if (window.$BRIDGE_NAME) {
                    window.$BRIDGE_NAME.onResponse(reqId, -1, String((err && err.message) || err || 'fetch failed'));
                  }
                });
            })();
        """.trimIndent()
    }

    private class FetchBridge {
        @JavascriptInterface
        fun onResponse(requestId: String, status: Int, body: String) {
            val deferred = pending.remove(requestId) ?: return
            if (!isSoundCloudWebUrl(activePageUrl.get())) {
                deferred.complete(null)
                return
            }
            if (status <= 0) {
                Log.w(TAG, "WebView fetch network error: $body")
                deferred.complete(null)
                return
            }
            deferred.complete(SoundCloudService.RawHttpResponse(code = status, body = body))
        }
    }
}
