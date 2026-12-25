package com.music.bitchord.auth

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.web.QuietWebChromeClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Keeps the saved SoundCloud `oauth_token` working when SoundCloud expires or
 * rotates it while the WebView session cookies are still signed in.
 *
 * Mirrors [com.music.bitchord.data.canvas.SpotifyToken]: checks WebView cookies
 * first for zero-cost rotation pickup, and otherwise loads SoundCloud's sign-in
 * redirect once in a short-lived offscreen WebView so SoundCloud mints a fresh
 * `oauth_token` without forcing the user to open the login screen manually.
 */
object SoundCloudToken {

    private const val TAG = "SoundCloudToken"
    private const val REFRESH_TIMEOUT_MS = 18_000L
    private const val POLL_INTERVAL_MS = 350L
    private const val REFRESH_COOLDOWN_MS = 2 * 60_000L

    private val refreshMutex = Mutex()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastFailedAtMs: Long = 0L

    @Volatile
    private var lastFailedToken: String? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    fun resetCooldown() {
        lastFailedAtMs = 0L
        lastFailedToken = null
    }

    /**
     * Checks whether the WebView cookie store already holds a different
     * `oauth_token` than [currentToken] and persists it if found.
     */
    fun syncFromCookies(currentToken: String = AppSettings.soundCloudOAuthToken.value.trim()): String? {
        val cookieToken = runCatching {
            extractSoundCloudOAuthToken(excludeToken = currentToken.takeIf { it.isNotEmpty() })
        }.getOrNull() ?: return null
        if (cookieToken == currentToken) return null
        runCatching { CookieManager.getInstance().flush() }
        AppSettings.setSoundCloudOAuthToken(cookieToken)
        resetCooldown()
        Log.d(TAG, "SoundCloud oauth_token updated from WebView cookies")
        return cookieToken
    }

    /**
     * Attempts to obtain a fresh SoundCloud `oauth_token` when [failedToken] is
     * rejected with HTTP 401. Returns the new token if one was obtained, or null
     * if the session could not be refreshed automatically.
     */
    suspend fun refresh(failedToken: String, force: Boolean = false): String? = refreshMutex.withLock {
        val currentToken = AppSettings.soundCloudOAuthToken.value.trim()
        if (currentToken.isEmpty()) return@withLock null
        // Another caller already updated the token while we were waiting on the lock.
        if (currentToken != failedToken) return@withLock currentToken

        // Fast path: the WebView cookie jar already has a newer token.
        syncFromCookies(failedToken)?.let { return@withLock it }

        val now = System.currentTimeMillis()
        if (!force && lastFailedToken == failedToken && (now - lastFailedAtMs) < REFRESH_COOLDOWN_MS) {
            return@withLock null
        }

        val context = appContext ?: return@withLock null
        val refreshed = withContext(Dispatchers.Main) {
            refreshViaWebView(context, failedToken)
        }
        if (!refreshed.isNullOrBlank() && refreshed != failedToken) {
            AppSettings.setSoundCloudOAuthToken(refreshed)
            resetCooldown()
            Log.d(TAG, "SoundCloud oauth_token refreshed silently via WebView")
            return@withLock refreshed
        }

        lastFailedToken = failedToken
        lastFailedAtMs = System.currentTimeMillis()
        Log.w(TAG, "Silent SoundCloud oauth_token refresh did not produce a new token")
        null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun refreshViaWebView(context: Context, staleToken: String): String? {
        val deferred = CompletableDeferred<String?>()
        var currentUrl = SOUNDCLOUD_LOGIN_URL
        var webView: WebView? = null

        fun checkCookie(url: String?) {
            if (deferred.isCompleted) return
            val activeUrl = url ?: currentUrl
            if (!isSoundCloudWebUrl(activeUrl)) return
            val candidate = runCatching {
                extractSoundCloudOAuthToken(excludeToken = staleToken)
            }.getOrNull() ?: return
            runCatching { CookieManager.getInstance().flush() }
            deferred.complete(candidate)
        }

        return try {
            val cookieManager = runCatching { CookieManager.getInstance() }.getOrNull()
                ?: return null
            webView = WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = browserUserAgent(settings.userAgentString)
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)
                webChromeClient = QuietWebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean = !isSoundCloudLoginHost(request.url)

                    override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                        super.doUpdateVisitedHistory(view, url, isReload)
                        if (!url.isNullOrBlank()) currentUrl = url
                        checkCookie(url)
                    }

                    override fun onPageFinished(view: WebView, url: String?) {
                        if (!url.isNullOrBlank()) currentUrl = url
                        checkCookie(url)
                    }
                }
                loadUrl(SOUNDCLOUD_LOGIN_URL)
            }

            withTimeoutOrNull(REFRESH_TIMEOUT_MS) {
                val poller = launch {
                    while (!deferred.isCompleted) {
                        delay(POLL_INTERVAL_MS)
                        checkCookie(currentUrl)
                    }
                }
                try {
                    deferred.await()
                } finally {
                    poller.cancel()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Silent SoundCloud refresh threw: ${e.message}")
            null
        } finally {
            runCatching { CookieManager.getInstance().flush() }
            runCatching {
                webView?.stopLoading()
                webView?.destroy()
            }
        }
    }
}
