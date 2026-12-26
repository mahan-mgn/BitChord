package com.music.bitchord.auth

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.music.bitchord.data.web.QuietWebChromeClient

private val VERIFICATION_HOST_SUFFIXES = listOf(
    "soundcloud.com",
    "sndcdn.com",
    "datadome.co",
    "captcha-delivery.com",
)

private fun isAllowedVerificationHost(uri: Uri?): Boolean {
    if (uri?.scheme != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return VERIFICATION_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
}

/**
 * Displays a SoundCloud / DataDome verification URL directly to the user so
 * they can complete it themselves inside the app's WebView cookie jar.
 *
 * Does not automate, solve, or bypass any challenge. Closing or releasing the
 * view flushes updated cookies and resets [SoundCloudWebBridge] so the next
 * user action runs with the refreshed WebView session.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SoundCloudVerificationScreen(
    challengeUrl: String,
    modifier: Modifier = Modifier,
) {
    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.userAgentString = browserUserAgent(settings.userAgentString)
                setBackgroundColor(0xFF121212.toInt())
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                webChromeClient = QuietWebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean = !isAllowedVerificationHost(request.url)

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        runCatching { CookieManager.getInstance().flush() }
                    }
                }
                val parsed = runCatching { Uri.parse(challengeUrl) }.getOrNull()
                if (isAllowedVerificationHost(parsed)) {
                    loadUrl(challengeUrl)
                }
            }
        },
        onRelease = {
            runCatching { CookieManager.getInstance().flush() }
            SoundCloudWebBridge.reset()
            it.destroy()
        },
    )
}
