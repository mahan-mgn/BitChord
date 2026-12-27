package com.music.bitchord.auth

import android.annotation.SuppressLint
import android.net.Uri
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.music.bitchord.R
import com.music.bitchord.data.web.QuietWebChromeClient
import kotlinx.coroutines.delay

internal const val SOUNDCLOUD_LOGIN_URL = "https://soundcloud.com/signin"
private val SOUNDCLOUD_ORANGE = Color(0xFFFF5500)
private val LOGIN_COMPLETE_GREEN = Color(0xFF1DB954)

internal val SOUNDCLOUD_COOKIE_URLS = listOf(
    "https://soundcloud.com",
    "https://www.soundcloud.com",
    "https://secure.soundcloud.com",
    "https://m.soundcloud.com",
)

private val SOUNDCLOUD_LOGIN_HOST_SUFFIXES = listOf(
    "soundcloud.com",
    "sndcdn.com",
    "google.com",
    "gstatic.com",
    "facebook.com",
    "apple.com",
)

internal fun isSoundCloudLoginHost(uri: Uri?): Boolean {
    if (uri?.scheme != "https") return false
    val host = uri.host?.lowercase() ?: return false
    return SOUNDCLOUD_LOGIN_HOST_SUFFIXES.any { host == it || host.endsWith(".$it") }
}

internal fun isSoundCloudWebUrl(url: String?): Boolean {
    if (url.isNullOrBlank()) return false
    val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase() ?: return false
    return host == "soundcloud.com" ||
        host == "www.soundcloud.com" ||
        host == "m.soundcloud.com"
}

internal fun extractSoundCloudOAuthTokensFromCookieHeader(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return raw.split(";")
        .map { it.trim() }
        .filter { it.startsWith("oauth_token=") }
        .mapNotNull { entry ->
            com.music.bitchord.data.soundcloud.SoundCloudService.normalizeOAuthToken(
                entry.substringAfter("="),
            )
        }
        .distinct()
}

internal fun extractSoundCloudOAuthToken(excludeToken: String? = null): String? {
    val cookies = CookieManager.getInstance()
    val candidates = buildList {
        for (url in SOUNDCLOUD_COOKIE_URLS) {
            addAll(extractSoundCloudOAuthTokensFromCookieHeader(cookies.getCookie(url)))
        }
    }.distinct()
    if (!excludeToken.isNullOrBlank()) {
        return candidates.firstOrNull { it != excludeToken }
    }
    return candidates.firstOrNull()
}

fun clearSoundCloudWebSession() {
    SoundCloudToken.resetCooldown()
    SoundCloudWebBridge.reset()
    val cookies = CookieManager.getInstance()
    for (url in SOUNDCLOUD_COOKIE_URLS) {
        val names = cookies.getCookie(url)?.split(";")
            ?.map { it.substringBefore("=").trim() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        for (name in names) {
            val expired = "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/"
            cookies.setCookie(url, expired)
            cookies.setCookie(url, "$expired; Domain=.soundcloud.com")
        }
    }
    cookies.flush()
    runCatching {
        val storage = WebStorage.getInstance()
        SOUNDCLOUD_COOKIE_URLS.forEach { storage.deleteOrigin(it) }
    }
}

/**
 * In-app SoundCloud sign-in overlay. Extracts the `oauth_token` cookie once the
 * browser session finishes signing in and shows a Return to BitChord button.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SoundCloudLoginScreen(
    onConnected: (String) -> Unit,
    onReturnToApp: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    var canGoBack by remember { mutableStateOf(false) }
    var capturedToken by remember { mutableStateOf<String?>(null) }
    var currentUrl by remember { mutableStateOf(SOUNDCLOUD_LOGIN_URL) }
    val initialToken = remember { extractSoundCloudOAuthToken() }
    val savedToken = remember { com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value.trim() }
    var leftSigninAtMs by remember { mutableStateOf(0L) }

    fun captureToken(token: String) {
        runCatching { CookieManager.getInstance().flush() }
        SoundCloudToken.resetCooldown()
        capturedToken = token
        onConnected(token)
    }

    fun checkCompleted(url: String?) {
        if (capturedToken != null) return
        val activeUrl = url ?: currentUrl
        if (!isSoundCloudWebUrl(activeUrl)) return
        val landedOutsideSignin = !activeUrl.contains("/signin", ignoreCase = true)
        if (landedOutsideSignin && leftSigninAtMs == 0L) {
            leftSigninAtMs = System.currentTimeMillis()
        }
        // Prefer any token different from the initial cookie immediately.
        if (initialToken != null) {
            extractSoundCloudOAuthToken(excludeToken = initialToken)?.let { fresh ->
                captureToken(fresh)
                return
            }
            if (!landedOutsideSignin) return
            val staleMatchesSaved = initialToken == savedToken &&
                com.music.bitchord.data.soundcloud.SoundCloudRepository.me.value == null
            if (staleMatchesSaved && (System.currentTimeMillis() - leftSigninAtMs) < 2_500L) {
                return
            }
        }
        val token = extractSoundCloudOAuthToken() ?: return
        captureToken(token)
    }

    LaunchedEffect(capturedToken) {
        while (capturedToken == null) {
            delay(500)
            checkCompleted(currentUrl)
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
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
                        ): Boolean = !isSoundCloudLoginHost(request.url)

                        override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                            super.doUpdateVisitedHistory(view, url, isReload)
                            canGoBack = view.canGoBack()
                            if (!url.isNullOrBlank()) currentUrl = url
                            checkCompleted(url)
                        }

                        override fun onPageFinished(view: WebView, url: String?) {
                            canGoBack = view.canGoBack()
                            if (!url.isNullOrBlank()) currentUrl = url
                            checkCompleted(url)
                        }
                    }
                    webView = this
                    loadUrl(SOUNDCLOUD_LOGIN_URL)
                }
            },
            onRelease = {
                runCatching { CookieManager.getInstance().flush() }
                it.destroy()
            },
        )

        AnimatedVisibility(
            visible = capturedToken != null,
            enter = fadeIn() + slideInVertically { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 20.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(999.dp),
                color = Color(0xF0121214),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)),
                shadowElevation = 12.dp,
            ) {
                Row(
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(LOGIN_COMPLETE_GREEN),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                    Text(
                        text = stringResource(R.string.soundcloud_login_complete),
                        color = Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Button(
                        onClick = onReturnToApp,
                        shape = RoundedCornerShape(999.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = SOUNDCLOUD_ORANGE,
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.soundcloud_return_to_app),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }

    BackHandler(enabled = capturedToken != null || canGoBack) {
        if (capturedToken != null) {
            onReturnToApp()
        } else {
            webView?.goBack()
        }
    }
}
