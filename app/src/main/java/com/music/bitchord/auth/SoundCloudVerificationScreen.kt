package com.music.bitchord.auth

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.music.bitchord.data.DebugLog as Log
import com.music.bitchord.data.web.QuietWebChromeClient
import org.json.JSONObject
import java.util.Locale

private val VERIFICATION_HOST_SUFFIXES = listOf(
    "soundcloud.com",
    "sndcdn.com",
    "datadome.co",
    "captcha-delivery.com",
)

private val CHALLENGE_MESSAGE_ORIGINS = listOf(
    "captcha-delivery.com",
    "datadome.co",
)

private const val VERIFICATION_BRIDGE_NAME = "BitChordVerifyBridge"

private fun isAllowedVerificationHost(uri: Uri?): Boolean {
    if (uri?.scheme != "https") return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    return VERIFICATION_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
}

private fun isAllowedChallengeOrigin(origin: String?): Boolean {
    val uri = runCatching { Uri.parse(origin) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase(Locale.ROOT) ?: return false
    return CHALLENGE_MESSAGE_ORIGINS.any { host == it || host.endsWith(".$it") }
}

private fun sanitizeDataDomeCookie(rawCookie: String?): String? {
    val trimmed = rawCookie?.trim().orEmpty()
    if (!trimmed.startsWith("datadome=")) return null
    val firstPair = trimmed.substringBefore(";").trim()
    val value = firstPair.substringAfter("=", missingDelimiterValue = "").trim()
    if (value.isEmpty() || value.contains("\r") || value.contains("\n")) return null
    return "$firstPair; Domain=.soundcloud.com; Path=/; Secure; SameSite=Lax"
}

private fun buildVerificationHostHtml(challengeUrl: String): String {
    val quotedUrl = JSONObject.quote(challengeUrl)
    return """
        <!DOCTYPE html>
        <html>
        <head>
          <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0">
          <style>
            html, body { margin: 0; padding: 0; width: 100%; height: 100%; background: #121212; overflow: hidden; }
            iframe { border: 0; width: 100%; height: 100%; display: block; background: #fff; }
          </style>
        </head>
        <body>
          <iframe id="dd-frame" allow="fullscreen" referrerpolicy="origin"></iframe>
          <script>
            (function() {
              var frame = document.getElementById('dd-frame');
              frame.src = $quotedUrl;
              window.addEventListener('message', function(event) {
                try {
                  var raw = event.data;
                  var data = (typeof raw === 'string') ? JSON.parse(raw) : raw;
                  if (!data || typeof data !== 'object') return;
                  var cookie = typeof data.cookie === 'string' ? data.cookie : '';
                  var eventType = typeof data.eventType === 'string' ? data.eventType : '';
                  if (cookie && window.$VERIFICATION_BRIDGE_NAME) {
                    window.$VERIFICATION_BRIDGE_NAME.onVerified(String(event.origin || ''), eventType, cookie);
                  }
                } catch (e) {}
              });
            })();
          </script>
        </body>
        </html>
    """.trimIndent()
}

/**
 * Displays a SoundCloud / DataDome verification challenge directly to the user
 * inside an `https://soundcloud.com/` host iframe so the user can complete it
 * themselves and DataDome's `postMessage` cookie handoff writes the verified
 * `datadome` cookie to `.soundcloud.com` just like SoundCloud's web app.
 *
 * Does not automate, solve, or bypass any challenge.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SoundCloudVerificationScreen(
    challengeUrl: String,
    modifier: Modifier = Modifier,
    onVerified: () -> Unit = {},
) {
    val hostHtml = remember(challengeUrl) {
        val parsed = runCatching { Uri.parse(challengeUrl) }.getOrNull()
        if (isAllowedVerificationHost(parsed)) buildVerificationHostHtml(challengeUrl) else null
    }

    if (hostHtml == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(Color(0xFF121212))
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Verification page could not be loaded because the challenge URL is unsupported. Please close this view and try again.",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
            )
        }
        return
    }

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
                val cookieManager = CookieManager.getInstance()
                cookieManager.setAcceptCookie(true)
                cookieManager.setAcceptThirdPartyCookies(this, true)
                addJavascriptInterface(
                    object {
                        @JavascriptInterface
                        fun onVerified(origin: String, eventType: String, rawCookie: String) {
                            if (!isAllowedChallengeOrigin(origin)) return
                            val cookieHeader = sanitizeDataDomeCookie(rawCookie) ?: return
                            Log.d("SoundCloudVerify", "Received DataDome cookie update ($eventType)")
                            cookieManager.setCookie("https://soundcloud.com", cookieHeader)
                            cookieManager.setCookie("https://api-v2.soundcloud.com", cookieHeader)
                            cookieManager.flush()
                            SoundCloudWebBridge.reset()
                            post { onVerified() }
                        }
                    },
                    VERIFICATION_BRIDGE_NAME,
                )
                webChromeClient = QuietWebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(
                        view: WebView,
                        request: WebResourceRequest,
                    ): Boolean = !isAllowedVerificationHost(request.url)

                    override fun onPageFinished(view: WebView, url: String?) {
                        super.onPageFinished(view, url)
                        runCatching { cookieManager.flush() }
                    }
                }
                loadDataWithBaseURL(
                    "https://soundcloud.com/",
                    hostHtml,
                    "text/html",
                    "utf-8",
                    null,
                )
            }
        },
        onRelease = {
            runCatching {
                it.removeJavascriptInterface(VERIFICATION_BRIDGE_NAME)
                CookieManager.getInstance().flush()
            }
            it.destroy()
        },
    )
}
