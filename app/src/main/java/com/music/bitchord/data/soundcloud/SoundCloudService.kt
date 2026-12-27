package com.music.bitchord.data.soundcloud

import com.music.bitchord.data.Http
import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.settings.SoundCloudStreamFormat
import com.music.bitchord.data.sources.SourceRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.Locale

private class BoundedLruMap<K, V>(private val maxSize: Int) {
    private val map = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxSize
    }

    @Synchronized
    operator fun get(key: K): V? = map[key]

    @Synchronized
    operator fun set(key: K, value: V) {
        map[key] = value
    }

    @Synchronized
    fun clear() {
        map.clear()
    }
}

const val SOUNDCLOUD_PLAYLIST_PREFIX = "bitchord:sc:playlist:"
const val SOUNDCLOUD_ARTIST_PREFIX = "bitchord:sc:artist:"
const val SOUNDCLOUD_GENRE_PREFIX = "bitchord:sc:genre:"
const val SOUNDCLOUD_RELATED_PREFIX = "bitchord:sc:related:"

data class SoundCloudUser(
    val id: String,
    val name: String,
    val handle: String,
    val avatarUrl: String?,
    val followersCount: Int? = null,
    val followingsCount: Int? = null,
    val trackCount: Int? = null,
    val playlistCount: Int? = null,
    val likesCount: Int? = null,
    val repostsCount: Int? = null,
    val verified: Boolean = false,
    val city: String? = null,
    val countryCode: String? = null,
    val description: String? = null,
    val permalinkUrl: String? = null,
    val visualUrl: String? = null,
)

data class SoundCloudPublisherMetadata(
    val artist: String? = null,
    val albumTitle: String? = null,
    val releaseTitle: String? = null,
    val writerComposer: String? = null,
    val isrc: String? = null,
    val pLine: String? = null,
    val cLine: String? = null,
    val upcOrEan: String? = null,
    val publisher: String? = null,
    val explicit: Boolean = false,
)

data class SoundCloudTrack(
    val id: String,
    val title: String,
    val artist: String,
    val artistId: String?,
    val artistAvatarUrl: String?,
    val artworkUrl: String?,
    val durationSec: Int?,
    val permalinkUrl: String?,
    val genre: String?,
    val playbackCount: Long?,
    val snipped: Boolean,
    val likesCount: Long? = null,
    val repostsCount: Long? = null,
    val commentCount: Int? = null,
    val createdAt: String? = null,
    val releaseDate: String? = null,
    val displayDate: String? = null,
    val lastModified: String? = null,
    val description: String? = null,
    val tagList: String? = null,
    val waveformUrl: String? = null,
    val license: String? = null,
    val bpm: Int? = null,
    val keySignature: String? = null,
    val labelName: String? = null,
    val uploaderName: String? = null,
    val artistHandle: String? = null,
    val artistVerified: Boolean = false,
    val artistFollowersCount: Int? = null,
    val artistCity: String? = null,
    val artistCountryCode: String? = null,
    val purchaseUrl: String? = null,
    val purchaseTitle: String? = null,
    val sharing: String? = null,
    val downloadable: Boolean = false,
    val commentable: Boolean? = null,
    val publisherMetadata: SoundCloudPublisherMetadata? = null,
    val drmOnly: Boolean = false,
) {
    fun toSong(albumNameOverride: String? = null): Song {
        val scArtistBrowseId = artistId?.takeIf { it.isNotBlank() }?.let { SOUNDCLOUD_ARTIST_PREFIX + it }
        val artistNames = SoundCloudService.splitArtistNames(artist)
        val artistRefs = when {
            scArtistBrowseId == null -> artistNames.map { ArtistRef(it, null) }
            artistNames.isEmpty() -> emptyList()
            else -> {
                val uploaderIdx = uploaderName?.let { uploader ->
                    artistNames.indexOfFirst { it.equals(uploader, ignoreCase = true) }
                }?.takeIf { it >= 0 } ?: 0
                artistNames.mapIndexed { idx, name ->
                    ArtistRef(name, if (idx == uploaderIdx) scArtistBrowseId else null)
                }
            }
        }
        return Song(
            videoId = SourceRegistry.trackKey(SourceRegistry.SOUNDCLOUD_CONFIG_ID, id),
            title = title,
            artist = artist,
            artistId = scArtistBrowseId,
            artists = artistRefs,
            albumName = albumNameOverride ?: publisherMetadata?.albumTitle?.takeIf { it.isNotBlank() },
            thumbnailUrl = artworkUrl,
            durationText = durationSec?.takeIf { it > 0 }?.let { sec ->
                String.format(Locale.ROOT, "%d:%02d", sec / 60, sec % 60)
            },
            sourceQuality = if (snipped) "PREVIEW" else "HIGH",
        )
    }
}

data class SoundCloudPlaylist(
    val id: String,
    val title: String,
    val owner: String?,
    val ownerId: String?,
    val artworkUrl: String?,
    val trackCount: Int,
    val permalinkUrl: String?,
    val isAlbum: Boolean,
    val description: String? = null,
    val isPublic: Boolean? = null,
    val likesCount: Long? = null,
    val createdAt: String? = null,
    val releaseDate: String? = null,
    val setType: String? = null,
    val tracks: List<SoundCloudTrack> = emptyList(),
)

data class SoundCloudSelection(
    val id: String,
    val title: String,
    val description: String?,
    val playlists: List<SoundCloudPlaylist>,
)

data class SoundCloudSearchResults(
    val tracks: List<SoundCloudTrack>,
    val playlists: List<SoundCloudPlaylist>,
    val albums: List<SoundCloudPlaylist> = emptyList(),
    val users: List<SoundCloudUser>,
    val hasMore: Boolean = false,
    val nextOffset: Int = 0,
)

data class SoundCloudFeedPage(
    val tracks: List<SoundCloudTrack>,
    val playlists: List<SoundCloudPlaylist>,
    val nextHref: String?,
)

data class SoundCloudChartPage(
    val tracks: List<SoundCloudTrack>,
    val nextOffset: Int?,
)

data class SoundCloudPlaylistPage(
    val playlist: SoundCloudPlaylist,
    val nextHref: String?,
)

data class SoundCloudUserProfile(
    val user: SoundCloudUser,
    val tracks: List<SoundCloudTrack>,
    val topTracks: List<SoundCloudTrack> = emptyList(),
    val playlists: List<SoundCloudPlaylist>,
    val likes: List<SoundCloudTrack> = emptyList(),
    val likedPlaylists: List<SoundCloudPlaylist> = emptyList(),
    val reposts: List<SoundCloudTrack> = emptyList(),
    val repostedPlaylists: List<SoundCloudPlaylist> = emptyList(),
    val followers: List<SoundCloudUser> = emptyList(),
    val followings: List<SoundCloudUser> = emptyList(),
    val relatedArtists: List<SoundCloudUser> = emptyList(),
)

data class SoundCloudComment(
    val id: String,
    val body: String,
    val author: String,
    val authorAvatarUrl: String?,
    val timestampMs: Long?,
    val createdAt: String? = null,
)

sealed interface SoundCloudResolved {
    data class Track(val track: SoundCloudTrack) : SoundCloudResolved
    data class Playlist(val playlist: SoundCloudPlaylist) : SoundCloudResolved
    data class User(val user: SoundCloudUser) : SoundCloudResolved
}

data class SoundCloudStream(
    val url: String,
    val isHls: Boolean,
    val codec: String?,
    val kbps: Int?,
    val snipped: Boolean,
)

open class SoundCloudHttpException(
    val statusCode: Int,
    message: String,
) : IOException(message)

class SoundCloudChallengeException(
    message: String,
    val challengeUrl: String? = null,
) : SoundCloudHttpException(403, message)

class SoundCloudAuthException(message: String) : IOException(message)

/**
 * SoundCloud public & authenticated v2 API client.
 *
 * Supports full catalogue discovery (charts, genres, mixed selections, search with
 * filters/suggestions/pagination, related tracks, artist profiles, comments),
 * authenticated library/stream/history sync, and write actions (likes, reposts,
 * follow/unfollow, playlist create/edit/delete).
 */
object SoundCloudService {

    private const val TAG = "BitChord"
    private const val API_V2 = "https://api-v2.soundcloud.com"
    private const val WEB_ORIGIN = "https://soundcloud.com"
    private const val CLIENT_ID_TTL_MS = 6L * 60L * 60L * 1000L
    private const val FOLLOWS_SIGNATURE_SECRET = "5Dpr3ubBw8LFtbvQcd4Hx6hU"
    private const val FOLLOWS_SIGNATURE_VERSION = "1"
    private const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    private val EMPTY_REQUEST_BODY: RequestBody = ByteArray(0).toRequestBody(null)

    private val json = Json { ignoreUnknownKeys = true }
    private val bundlePattern = Regex("""https://a-v2\.sndcdn\.com/assets/[a-zA-Z0-9._-]+\.js""")
    private val clientIdPattern = Regex("""client_id\s*:\s*"([a-zA-Z0-9]{32})"""")

    private val clientIdMutex = Mutex()

    @Volatile
    private var cachedClientId: String? = null

    @Volatile
    private var cachedClientIdAt: Long = 0L

    data class RawHttpResponse(val code: Int, val body: String)

    /**
     * Installed by the Android application layer to refresh an expired/rotated
     * SoundCloud `oauth_token` from WebView cookies or a silent WebView load
     * when `api-v2` rejects the saved token with HTTP 401.
     */
    @Volatile
    var tokenRefresher: (suspend (failedToken: String) -> String?)? = null

    /**
     * Installed by the Android application layer to execute authenticated
     * SoundCloud write requests (`POST`, `PUT`, `DELETE`) inside the signed-in
     * `soundcloud.com` WebView session so cookies and browser transport match
     * the real web app.
     */
    @Volatile
    var webRequestExecutor: (suspend (
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
    ) -> RawHttpResponse?)? = null

    /** Optional User-Agent provider matching [webRequestExecutor] (used for follow signatures). */
    @Volatile
    var webUserAgentProvider: (() -> String?)? = null

    private val trackCache = BoundedLruMap<String, SoundCloudTrack>(500)
    private val userCache = BoundedLruMap<String, SoundCloudUser>(250)
    private val playlistCache = BoundedLruMap<String, SoundCloudPlaylist>(200)
    private val waveformCache = BoundedLruMap<String, List<Float>>(120)

    fun cachedTrack(trackId: String): SoundCloudTrack? = trackCache[trackId]
    fun cachedUser(userId: String): SoundCloudUser? = userCache[userId]
    fun cachedPlaylist(playlistId: String): SoundCloudPlaylist? = playlistCache[playlistId]

    fun extractTrackId(videoId: String?): String? {
        val parsed = SourceRegistry.parseTrackKey(videoId ?: return null) ?: return null
        return if (parsed.first == SourceRegistry.SOUNDCLOUD_CONFIG_ID) parsed.second else null
    }

    fun isSoundCloudTrack(videoId: String?): Boolean = extractTrackId(videoId) != null

    fun isTrackCommentable(videoId: String?): Boolean {
        val id = extractTrackId(videoId) ?: return false
        return trackCache[id]?.commentable != false
    }

    fun contextUrnForSource(sourceId: String?): String? {
        val raw = sourceId?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (raw.startsWith(SOUNDCLOUD_PLAYLIST_PREFIX)) {
            val id = raw.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
            if (id == "likes" || id == "reposts" || id == "history" || id == "stream") return null
            if (id.startsWith("soundcloud:")) return id
            if (id.isNotEmpty() && id.all { it.isDigit() }) return "soundcloud:playlists:$id"
            return null
        }
        if (raw.startsWith(SOUNDCLOUD_ARTIST_PREFIX)) {
            val id = raw.removePrefix(SOUNDCLOUD_ARTIST_PREFIX)
            if (id.isNotEmpty() && id.all { it.isDigit() }) return "soundcloud:users:$id"
        }
        return null
    }

    fun trackShareUrl(videoId: String): String? {
        val trackId = extractTrackId(videoId) ?: return null
        return cachedTrack(trackId)?.permalinkUrl ?: "$WEB_ORIGIN/tracks/$trackId"
    }

    internal fun parseTimestampMs(url: String?): Long? {
        val raw = url?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val fragment = raw.substringAfter('#', missingDelimiterValue = "").trim()
        if (fragment.isEmpty()) return null
        val match = Regex("""(?:^|[&?])t=([0-9hms:]+)""", RegexOption.IGNORE_CASE).find(fragment)
            ?: return null
        val value = match.groupValues[1].lowercase(Locale.ROOT)
        if (value.all { it.isDigit() }) {
            return value.toLongOrNull()?.takeIf { it > 0 }?.times(1000L)
        }
        if (':' in value) {
            val parts = value.split(':').map { it.toLongOrNull() ?: return null }
            val seconds = when (parts.size) {
                2 -> parts[0] * 60L + parts[1]
                3 -> parts[0] * 3600L + parts[1] * 60L + parts[2]
                else -> return null
            }
            return seconds.takeIf { it > 0 }?.times(1000L)
        }
        val h = Regex("""(\d+)h""").find(value)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val m = Regex("""(\d+)m""").find(value)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val s = Regex("""(\d+)s""").find(value)?.groupValues?.get(1)?.toLongOrNull() ?: 0L
        val total = h * 3600L + m * 60L + s
        return total.takeIf { it > 0 }?.times(1000L)
    }

    fun formatTimestampTag(positionMs: Long): String {
        val totalSec = (positionMs / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) {
            String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.ROOT, "%d:%02d", m, s)
        }
    }

    fun trackShareUrlAt(videoId: String, positionMs: Long): String? {
        val base = trackShareUrl(videoId) ?: return null
        if (positionMs < 1000L) return base
        return "$base#t=${formatTimestampTag(positionMs)}"
    }

    fun playlistShareUrl(browseId: String): String? {
        if (!browseId.startsWith(SOUNDCLOUD_PLAYLIST_PREFIX)) return null
        val id = browseId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        if (id == "likes") return "$WEB_ORIGIN/you/likes"
        if (id == "reposts") return "$WEB_ORIGIN/you/sets"
        if (id == "history") return "$WEB_ORIGIN/you/history"
        if (id == "stream") return "$WEB_ORIGIN/feed"
        return cachedPlaylist(id)?.permalinkUrl
    }

    fun artistShareUrl(browseId: String): String? {
        if (!browseId.startsWith(SOUNDCLOUD_ARTIST_PREFIX)) return null
        val id = browseId.removePrefix(SOUNDCLOUD_ARTIST_PREFIX)
        return cachedUser(id)?.permalinkUrl
    }

    internal fun isSystemPlaylistId(playlistId: String): Boolean =
        playlistId.startsWith("soundcloud:system-playlists:") || playlistId.contains(":system-playlists:")

    private fun encodePathSegment(segment: String): String =
        URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

    internal fun normalizeOAuthToken(raw: String?): String? {
        var token = raw?.trim().orEmpty()
        if (token.isEmpty()) return null
        if (Regex("%[0-9A-Fa-f]{2}").containsMatchIn(token)) {
            token = runCatching { URLDecoder.decode(token, "UTF-8").trim() }.getOrDefault(token)
        }
        if ((token.startsWith("\"") && token.endsWith("\"")) || (token.startsWith("'") && token.endsWith("'"))) {
            if (token.length >= 2) token = token.substring(1, token.length - 1).trim()
        }
        token = token.replaceFirst(Regex("^OAuth\\s+", RegexOption.IGNORE_CASE), "").trim()
        if (token.isEmpty() || token == "null" || token == "undefined" || token == "false") return null
        return token
    }

    fun isSoundCloudUrl(input: String): Boolean {
        val trimmed = input.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return false
        }
        val host = trimmed.toHttpUrlOrNull()?.host?.lowercase(Locale.ROOT) ?: return false
        return host == "soundcloud.com" || host.endsWith(".soundcloud.com") || host == "on.soundcloud.com"
    }

    fun invalidateClientId() {
        cachedClientId = null
        cachedClientIdAt = 0L
        runCatching { AppSettings.setSoundCloudClientId("", 0L) }
    }

    private suspend fun getClientId(forceRefresh: Boolean = false): String = clientIdMutex.withLock {
        val now = System.currentTimeMillis()
        val existing = cachedClientId
        if (!forceRefresh && existing != null && (now - cachedClientIdAt) < CLIENT_ID_TTL_MS) {
            return existing
        }
        if (!forceRefresh) {
            val savedId = runCatching { AppSettings.soundCloudClientId.value.trim() }.getOrDefault("")
            val savedAt = runCatching { AppSettings.soundCloudClientIdFetchedAt.value }.getOrDefault(0L)
            if (savedId.isNotEmpty() && (now - savedAt) < CLIENT_ID_TTL_MS) {
                cachedClientId = savedId
                cachedClientIdAt = savedAt
                return savedId
            }
        }
        return withContext(Dispatchers.IO) {
            val html = fetchText(WEB_ORIGIN)
            val assets = bundlePattern.findAll(html).map { it.value }.toList()
            for (assetUrl in assets.asReversed().take(12)) {
                val script = runCatching { fetchText(assetUrl) }.getOrNull() ?: continue
                val found = clientIdPattern.find(script)?.groupValues?.getOrNull(1)
                if (!found.isNullOrBlank()) {
                    val fetchedAt = System.currentTimeMillis()
                    cachedClientId = found
                    cachedClientIdAt = fetchedAt
                    runCatching { AppSettings.setSoundCloudClientId(found, fetchedAt) }
                    TrackLog.d(TAG, "SoundCloud client_id refreshed")
                    return@withContext found
                }
            }
            throw IOException("Could not extract SoundCloud client_id")
        }
    }

    private fun fetchText(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "*/*")
            .build()
        Http.transportClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("SoundCloud HTTP ${response.code} for $url")
            return response.body?.string().orEmpty()
        }
    }

    internal fun trackRepostPath(trackId: String): String = "/me/track_reposts/$trackId"

    internal fun playlistRepostPath(playlistId: String): String = "/me/playlist_reposts/$playlistId"

    internal fun buildCommentFormParams(body: String, timestampMs: Long?): Map<String, String> = buildMap {
        put("body", body)
        if (timestampMs != null && timestampMs >= 0L) {
            put("timestamp", timestampMs.toString())
        }
    }

    private val CHALLENGE_HOST_SUFFIXES = listOf(
        "captcha-delivery.com",
        "datadome.co",
        "soundcloud.com",
    )

    internal fun isDataDomeBlock(statusCode: Int, rawBody: String?): Boolean {
        if (statusCode != 403) return false
        val lower = rawBody?.lowercase(Locale.ROOT).orEmpty()
        return "captcha-delivery" in lower || "datadome" in lower || "x-dd-" in lower
    }

    internal fun extractDataDomeChallengeUrl(rawBody: String?): String? {
        val body = rawBody?.trim().orEmpty()
        if (body.isEmpty()) return null
        val candidate = runCatching {
            val root = json.parseToJsonElement(body) as? JsonObject ?: return@runCatching null
            root.str("url")?.trim()?.takeIf { it.isNotEmpty() }
        }.getOrNull() ?: return null
        val parsed = candidate.toHttpUrlOrNull() ?: return null
        if (!parsed.scheme.equals("https", ignoreCase = true)) return null
        val host = parsed.host.lowercase(Locale.ROOT)
        if (CHALLENGE_HOST_SUFFIXES.none { host == it || host.endsWith(".$it") }) return null
        return candidate
    }

    internal fun parseApiErrorMessage(statusCode: Int, rawBody: String?): String {
        val body = rawBody?.trim().orEmpty()
        if (body.isNotEmpty()) {
            val jsonMessage = runCatching {
                val root = json.parseToJsonElement(body) as? JsonObject ?: return@runCatching null
                root.str("error_message")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: root.str("message")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: root.str("error")?.trim()?.takeIf { it.isNotEmpty() }
                    ?: (root["errors"] as? JsonArray)
                        ?.firstOrNull()
                        ?.let { it as? JsonObject }
                        ?.str("error_message")
                        ?.trim()
                        ?.takeIf { it.isNotEmpty() }
            }.getOrNull()
            if (jsonMessage != null) return "SoundCloud API HTTP $statusCode: $jsonMessage"
            val lower = body.lowercase(Locale.ROOT)
            if (statusCode == 403 && ("captcha-delivery" in lower || "datadome" in lower || "x-dd-" in lower)) {
                return "SoundCloud blocked this action (HTTP 403)"
            }
            if (statusCode == 403 && ("cloudfront" in lower || "request could not be satisfied" in lower)) {
                return "SoundCloud gateway blocked this request (HTTP 403)"
            }
            if (!lower.startsWith("<!doctype") && !lower.startsWith("<html") && body.length <= 200) {
                return "SoundCloud API HTTP $statusCode: $body"
            }
        }
        return "SoundCloud API HTTP $statusCode"
    }

    private suspend fun apiRequest(
        method: String,
        path: String,
        params: Map<String, String> = emptyMap(),
        includeAuth: Boolean = true,
        bodyJson: String? = null,
        formParams: Map<String, String>? = null,
        preferWebSession: Boolean = method != "GET",
    ): JsonElement? = withContext(Dispatchers.IO) {
        var token = if (includeAuth) AppSettings.soundCloudOAuthToken.value.trim() else ""
        if (method != "GET" && token.isEmpty()) {
            throw SoundCloudAuthException("Not signed in to SoundCloud")
        }
        var clientId = getClientId(forceRefresh = false)
        var clientIdRefreshed = false
        var tokenRefreshed = false
        for (attempt in 0 until 3) {
            val urlBuilder = (if (path.startsWith("http")) path else "$API_V2$path").toHttpUrl().newBuilder()
                .setQueryParameter("client_id", clientId)
            params.forEach { (k, v) -> urlBuilder.setQueryParameter(k, v) }
            val builtUrl = urlBuilder.build()
            val serializedForm = formParams?.entries?.joinToString("&") { (k, v) ->
                "${URLEncoder.encode(k, "UTF-8")}=${URLEncoder.encode(v, "UTF-8")}"
            }
            val webExecutor = if (preferWebSession && includeAuth && token.isNotEmpty()) webRequestExecutor else null
            val rawResponse: RawHttpResponse = if (webExecutor != null) {
                val webHeaders = buildMap {
                    put("Accept", "application/json")
                    put("Authorization", "OAuth $token")
                    when {
                        formParams != null -> put("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                        bodyJson != null -> put("Content-Type", "application/json; charset=utf-8")
                    }
                }
                val webBody = when {
                    method == "GET" || method == "DELETE" -> null
                    serializedForm != null -> serializedForm
                    else -> bodyJson
                }
                val fromWeb = try {
                    webExecutor(method, builtUrl.toString(), webHeaders, webBody)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    TrackLog.w(TAG, "SoundCloud web bridge threw for $method $path: ${e.message}")
                    null
                }
                if (fromWeb != null) {
                    RawHttpResponse(fromWeb.code, fromWeb.body.trim())
                } else {
                    executeOkHttp(method, builtUrl, token, bodyJson, formParams)
                }
            } else {
                executeOkHttp(method, builtUrl, token, bodyJson, formParams)
            }
            val statusCode = rawResponse.code
            val responseText = rawResponse.body
            if (statusCode in 200..299) {
                if (responseText.isEmpty()) return@withContext null
                return@withContext runCatching { json.parseToJsonElement(responseText) }.getOrNull()
            }
            val errorSnippet = responseText.take(300).replace(Regex("""\s+"""), " ")
            TrackLog.w(TAG, "SoundCloud $method $path -> HTTP $statusCode${if (errorSnippet.isNotEmpty()) ": $errorSnippet" else ""}")
            if (isDataDomeBlock(statusCode, responseText)) {
                throw SoundCloudChallengeException(
                    message = parseApiErrorMessage(statusCode, responseText),
                    challengeUrl = extractDataDomeChallengeUrl(responseText),
                )
            }
            if (statusCode == 401 && includeAuth && token.isNotEmpty() && !tokenRefreshed) {
                val latestSaved = AppSettings.soundCloudOAuthToken.value.trim()
                if (latestSaved.isNotEmpty() && latestSaved != token) {
                    token = latestSaved
                    tokenRefreshed = true
                    continue
                }
                if (!clientIdRefreshed) {
                    clientIdRefreshed = true
                    val nextClientId = runCatching { getClientId(forceRefresh = true) }.getOrNull()
                    if (!nextClientId.isNullOrBlank()) {
                        clientId = nextClientId
                        continue
                    }
                }
                tokenRefreshed = true
                val refreshed = try {
                    tokenRefresher?.invoke(token)?.trim()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (!refreshed.isNullOrEmpty() && refreshed != token) {
                    token = refreshed
                    continue
                }
                throw SoundCloudAuthException("SoundCloud authorization failed")
            }
            if (statusCode == 403 && includeAuth && token.isNotEmpty() && !tokenRefreshed) {
                val latestSaved = AppSettings.soundCloudOAuthToken.value.trim()
                if (latestSaved.isNotEmpty() && latestSaved != token) {
                    token = latestSaved
                    tokenRefreshed = true
                    continue
                }
            }
            if ((statusCode == 401 || statusCode == 403) && !clientIdRefreshed) {
                clientIdRefreshed = true
                clientId = getClientId(forceRefresh = true)
                continue
            }
            if (statusCode == 401) {
                throw SoundCloudAuthException("SoundCloud authorization failed")
            }
            throw SoundCloudHttpException(statusCode, parseApiErrorMessage(statusCode, responseText))
        }
        throw IOException("SoundCloud request failed after refresh")
    }

    private fun executeOkHttp(
        method: String,
        url: okhttp3.HttpUrl,
        token: String,
        bodyJson: String?,
        formParams: Map<String, String>?,
    ): RawHttpResponse {
        val body: RequestBody? = when {
            method == "GET" || method == "DELETE" -> null
            formParams != null -> FormBody.Builder().apply {
                formParams.forEach { (k, v) -> add(k, v) }
            }.build()
            bodyJson != null -> bodyJson.toRequestBody(JSON_MEDIA)
            else -> EMPTY_REQUEST_BODY
        }
        val effectiveUserAgent = webUserAgentProvider?.invoke()?.takeIf { it.isNotBlank() } ?: USER_AGENT
        val req = Request.Builder()
            .url(url)
            .method(method, body)
            .header("User-Agent", effectiveUserAgent)
            .header("Accept", "application/json")
            .header("Origin", WEB_ORIGIN)
            .header("Referer", "$WEB_ORIGIN/")
            .apply {
                if (token.isNotEmpty()) header("Authorization", "OAuth $token")
            }
            .build()
        return Http.transportClient.newCall(req).execute().use { response ->
            RawHttpResponse(response.code, response.body?.string().orEmpty().trim())
        }
    }

    private suspend fun apiGet(
        path: String,
        params: Map<String, String> = emptyMap(),
        includeAuth: Boolean = true,
    ): JsonElement = apiRequest("GET", path, params, includeAuth)
        ?: throw IOException("Empty SoundCloud API response for $path")

    suspend fun me(): SoundCloudUser {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) throw SoundCloudAuthException("Not signed in to SoundCloud")
        val obj = apiGet("/me", includeAuth = true).jsonObject
        return parseUser(obj) ?: throw IOException("Could not parse SoundCloud profile")
    }

    suspend fun searchTracks(query: String, limit: Int = 25, offset: Int = 0): List<SoundCloudTrack> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val obj = apiGet(
            "/search/tracks",
            mapOf("q" to trimmed, "limit" to limit.toString(), "offset" to offset.toString()),
            includeAuth = false,
        ).jsonObject
        return obj["collection"]?.jsonArray?.mapNotNull(::parseTrack).orEmpty()
    }

    suspend fun searchSuggestions(query: String, limit: Int = 8): List<String> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val obj = runCatching {
            apiGet(
                "/search/queries",
                mapOf("q" to trimmed, "limit" to limit.toString()),
                includeAuth = false,
            ).jsonObject
        }.getOrNull() ?: return emptyList()
        return obj["collection"]?.jsonArray?.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            item.str("output")?.trim()?.takeIf { it.isNotEmpty() }
                ?: item.str("query")?.trim()?.takeIf { it.isNotEmpty() }
        }.orEmpty().distinct()
    }

    suspend fun searchPaged(
        query: String,
        filter: SearchFilter = SearchFilter.ALL,
        limit: Int = 25,
        offset: Int = 0,
    ): SoundCloudSearchResults {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return SoundCloudSearchResults(emptyList(), emptyList(), emptyList(), emptyList())
        if (offset == 0 && isSoundCloudUrl(trimmed)) {
            return when (val resolved = resolveUrl(trimmed)) {
                is SoundCloudResolved.Track -> SoundCloudSearchResults(
                    tracks = listOf(resolved.track),
                    playlists = emptyList(),
                    users = emptyList(),
                )
                is SoundCloudResolved.Playlist -> SoundCloudSearchResults(
                    tracks = resolved.playlist.tracks,
                    playlists = if (resolved.playlist.isAlbum) emptyList() else listOf(resolved.playlist),
                    albums = if (resolved.playlist.isAlbum) listOf(resolved.playlist) else emptyList(),
                    users = emptyList(),
                )
                is SoundCloudResolved.User -> SoundCloudSearchResults(
                    tracks = emptyList(),
                    playlists = emptyList(),
                    users = listOf(resolved.user),
                )
                null -> SoundCloudSearchResults(emptyList(), emptyList(), emptyList(), emptyList())
            }
        }
        return when (filter) {
            SearchFilter.SONGS -> {
                val obj = apiGet(
                    "/search/tracks",
                    mapOf("q" to trimmed, "limit" to limit.toString(), "offset" to offset.toString()),
                    includeAuth = true,
                ).jsonObject
                val tracks = obj["collection"]?.jsonArray?.mapNotNull(::parseTrack).orEmpty()
                val hasMore = obj.str("next_href")?.isNotBlank() == true && tracks.isNotEmpty()
                SoundCloudSearchResults(
                    tracks = tracks,
                    playlists = emptyList(),
                    users = emptyList(),
                    hasMore = hasMore,
                    nextOffset = offset + tracks.size,
                )
            }
            SearchFilter.ARTISTS -> {
                val obj = apiGet(
                    "/search/users",
                    mapOf("q" to trimmed, "limit" to limit.toString(), "offset" to offset.toString()),
                    includeAuth = true,
                ).jsonObject
                val users = obj["collection"]?.jsonArray?.mapNotNull(::parseUser).orEmpty()
                val hasMore = obj.str("next_href")?.isNotBlank() == true && users.isNotEmpty()
                SoundCloudSearchResults(
                    tracks = emptyList(),
                    playlists = emptyList(),
                    users = users,
                    hasMore = hasMore,
                    nextOffset = offset + users.size,
                )
            }
            SearchFilter.ALBUMS -> {
                val obj = apiGet(
                    "/search/albums",
                    mapOf("q" to trimmed, "limit" to limit.toString(), "offset" to offset.toString()),
                    includeAuth = true,
                ).jsonObject
                val albums = obj["collection"]?.jsonArray?.mapNotNull { parsePlaylist(it, hydrate = false) }
                    ?.map { it.copy(isAlbum = true) }.orEmpty()
                val hasMore = obj.str("next_href")?.isNotBlank() == true && albums.isNotEmpty()
                SoundCloudSearchResults(
                    tracks = emptyList(),
                    playlists = emptyList(),
                    albums = albums,
                    users = emptyList(),
                    hasMore = hasMore,
                    nextOffset = offset + albums.size,
                )
            }
            SearchFilter.PLAYLISTS -> {
                val obj = apiGet(
                    "/search/playlists_without_albums",
                    mapOf("q" to trimmed, "limit" to limit.toString(), "offset" to offset.toString()),
                    includeAuth = true,
                ).let { res -> res as? JsonObject } ?: run {
                    apiGet(
                        "/search/playlists",
                        mapOf("q" to trimmed, "limit" to limit.toString(), "offset" to offset.toString()),
                        includeAuth = true,
                    ).jsonObject
                }
                val playlists = obj["collection"]?.jsonArray?.mapNotNull { parsePlaylist(it, hydrate = false) }.orEmpty()
                val hasMore = obj.str("next_href")?.isNotBlank() == true && playlists.isNotEmpty()
                SoundCloudSearchResults(
                    tracks = emptyList(),
                    playlists = playlists,
                    users = emptyList(),
                    hasMore = hasMore,
                    nextOffset = offset + playlists.size,
                )
            }
            else -> coroutineScope {
                val tracksDef = async {
                    runCatching {
                        apiGet("/search/tracks", mapOf("q" to trimmed, "limit" to limit.toString()), includeAuth = true).jsonObject
                    }.getOrNull()
                }
                val usersDef = async {
                    runCatching {
                        apiGet("/search/users", mapOf("q" to trimmed, "limit" to limit.coerceAtMost(10).toString()), includeAuth = true).jsonObject
                    }.getOrNull()
                }
                val albumsDef = async {
                    runCatching {
                        apiGet("/search/albums", mapOf("q" to trimmed, "limit" to limit.coerceAtMost(10).toString()), includeAuth = true).jsonObject
                    }.getOrNull()
                }
                val playlistsDef = async {
                    runCatching {
                        apiGet("/search/playlists_without_albums", mapOf("q" to trimmed, "limit" to limit.coerceAtMost(12).toString()), includeAuth = true).jsonObject
                    }.getOrElse {
                        runCatching {
                            apiGet("/search/playlists", mapOf("q" to trimmed, "limit" to limit.coerceAtMost(12).toString()), includeAuth = true).jsonObject
                        }.getOrNull()
                    }
                }
                val tracksObj = tracksDef.await()
                val tracks = tracksObj?.get("collection")?.jsonArray?.mapNotNull(::parseTrack).orEmpty()
                val users = usersDef.await()?.get("collection")?.jsonArray?.mapNotNull(::parseUser).orEmpty()
                val albums = albumsDef.await()?.get("collection")?.jsonArray?.mapNotNull { parsePlaylist(it, hydrate = false) }
                    ?.map { it.copy(isAlbum = true) }.orEmpty()
                val playlists = playlistsDef.await()?.get("collection")?.jsonArray?.mapNotNull { parsePlaylist(it, hydrate = false) }.orEmpty()
                val hasMore = tracksObj?.str("next_href")?.isNotBlank() == true && tracks.isNotEmpty()
                SoundCloudSearchResults(
                    tracks = tracks,
                    playlists = playlists,
                    albums = albums,
                    users = users,
                    hasMore = hasMore,
                    nextOffset = tracks.size,
                )
            }
        }
    }

    suspend fun searchAll(query: String, limit: Int = 20): SoundCloudSearchResults =
        searchPaged(query = query, filter = SearchFilter.ALL, limit = limit, offset = 0)

    suspend fun resolveUrl(url: String): SoundCloudResolved? {
        val obj = runCatching {
            apiGet("/resolve", mapOf("url" to url.trim()), includeAuth = true).jsonObject
        }.getOrNull() ?: return null
        return when (obj.str("kind")) {
            "track" -> parseTrack(obj)?.let { SoundCloudResolved.Track(it) }
            "playlist", "system-playlist" -> parsePlaylist(obj, hydrate = true)?.let { SoundCloudResolved.Playlist(it) }
            "user" -> parseUser(obj)?.let { SoundCloudResolved.User(it) }
            else -> null
        }
    }

    private suspend fun fetchPaged(
        path: String,
        params: Map<String, String> = emptyMap(),
        includeAuth: Boolean = true,
        maxPages: Int = 30,
    ): List<JsonElement> {
        val out = ArrayList<JsonElement>()
        val seenHrefs = HashSet<String>()
        var nextUrl: String? = path
        for (page in 0 until maxPages) {
            val current = nextUrl ?: break
            val pageParams = if (page == 0) {
                mapOf("limit" to "200", "linked_partitioning" to "1") + params
            } else {
                emptyMap()
            }
            val obj = apiGet(current, pageParams, includeAuth = includeAuth).jsonObject
            val items = obj["collection"]?.jsonArray.orEmpty()
            out.addAll(items)
            val candidate = obj.str("next_href")?.trim()?.takeIf { it.isNotEmpty() }
            if (candidate == null || !candidate.startsWith(API_V2) || !seenHrefs.add(candidate) || items.isEmpty()) {
                break
            }
            nextUrl = candidate
        }
        return out
    }

    private suspend fun resolveCurrentUser(): SoundCloudUser =
        SoundCloudRepository.me.value ?: me()

    suspend fun playlistPage(
        id: String,
        cursor: String? = null,
        limit: Int = 50,
    ): SoundCloudPlaylistPage {
        val safeCursor = cursor?.trim()?.takeIf { it.startsWith(API_V2) }
        if (id == "likes") {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view Liked Tracks")
            val user = resolveCurrentUser()
            val path = safeCursor ?: "/users/${user.id}/track_likes"
            val params = if (safeCursor != null) emptyMap() else mapOf("limit" to limit.toString(), "linked_partitioning" to "1")
            val obj = apiGet(path, params, includeAuth = true).jsonObject
            val seen = HashSet<String>()
            val tracks = obj["collection"]?.jsonArray.orEmpty()
                .mapNotNull { entry -> (entry as? JsonObject)?.get("track")?.let(::parseTrack) }
                .filter { seen.add(it.id) }
            val nextHref = obj.str("next_href")?.trim()?.takeIf { it.startsWith(API_V2) }
            return SoundCloudPlaylistPage(
                playlist = SoundCloudPlaylist(
                    id = "likes",
                    title = "Liked Tracks",
                    owner = user.name,
                    ownerId = user.id,
                    artworkUrl = tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl ?: user.avatarUrl,
                    trackCount = tracks.size,
                    permalinkUrl = "$WEB_ORIGIN/you/likes",
                    isAlbum = false,
                    tracks = tracks,
                ),
                nextHref = nextHref,
            )
        }
        if (id == "reposts") {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view Reposts")
            val user = resolveCurrentUser()
            val page = repostsPage(cursor = safeCursor, limit = limit)
            val art = page.tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl
                ?: page.playlists.firstOrNull { it.artworkUrl != null }?.artworkUrl
                ?: user.avatarUrl
            return SoundCloudPlaylistPage(
                playlist = SoundCloudPlaylist(
                    id = "reposts",
                    title = "Reposts",
                    owner = user.name,
                    ownerId = user.id,
                    artworkUrl = art,
                    trackCount = page.tracks.size + page.playlists.size,
                    permalinkUrl = "$WEB_ORIGIN/${user.handle}/reposts",
                    isAlbum = false,
                    tracks = page.tracks,
                ),
                nextHref = page.nextHref,
            )
        }
        if (id == "history") {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view Listening History")
            val user = resolveCurrentUser()
            val page = playHistoryPage(cursor = safeCursor, limit = limit)
            return SoundCloudPlaylistPage(
                playlist = SoundCloudPlaylist(
                    id = "history",
                    title = "Recently Played",
                    owner = user.name,
                    ownerId = user.id,
                    artworkUrl = page.tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl ?: user.avatarUrl,
                    trackCount = page.tracks.size,
                    permalinkUrl = "$WEB_ORIGIN/you/history",
                    isAlbum = false,
                    tracks = page.tracks,
                ),
                nextHref = page.nextHref,
            )
        }
        if (id == "stream") {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view your Stream")
            val user = resolveCurrentUser()
            val feed = streamFeed(nextHref = safeCursor, limit = limit)
            return SoundCloudPlaylistPage(
                playlist = SoundCloudPlaylist(
                    id = "stream",
                    title = "Following Stream",
                    owner = user.name,
                    ownerId = user.id,
                    artworkUrl = feed.tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl ?: user.avatarUrl,
                    trackCount = feed.tracks.size,
                    permalinkUrl = "$WEB_ORIGIN/feed",
                    isAlbum = false,
                    tracks = feed.tracks,
                ),
                nextHref = feed.nextHref,
            )
        }
        return SoundCloudPlaylistPage(playlist = playlist(id), nextHref = null)
    }

    suspend fun playlist(id: String): SoundCloudPlaylist {
        if (id == "likes") {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view Liked Tracks")
            val user = me()
            val seen = HashSet<String>()
            val tracks = fetchPaged("/users/${user.id}/track_likes", includeAuth = true, maxPages = 15)
                .mapNotNull { entry ->
                    (entry as? JsonObject)?.get("track")?.let(::parseTrack)
                }
                .filter { seen.add(it.id) }
            return SoundCloudPlaylist(
                id = "likes",
                title = "Liked Tracks",
                owner = user.name,
                ownerId = user.id,
                artworkUrl = tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl ?: user.avatarUrl,
                trackCount = tracks.size,
                permalinkUrl = "$WEB_ORIGIN/you/likes",
                isAlbum = false,
                tracks = tracks,
            )
        }
        if (id == "reposts") {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view Reposts")
            val user = me()
            val page = repostsPage(cursor = null, limit = 200)
            val art = page.tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl
                ?: page.playlists.firstOrNull { it.artworkUrl != null }?.artworkUrl
                ?: user.avatarUrl
            return SoundCloudPlaylist(
                id = "reposts",
                title = "Reposts",
                owner = user.name,
                ownerId = user.id,
                artworkUrl = art,
                trackCount = page.tracks.size + page.playlists.size,
                permalinkUrl = "$WEB_ORIGIN/${user.handle}/reposts",
                isAlbum = false,
                tracks = page.tracks,
            )
        }
        if (id == "history") {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view Listening History")
            val user = me()
            val tracks = playHistory(limit = 100)
            return SoundCloudPlaylist(
                id = "history",
                title = "Recently Played",
                owner = user.name,
                ownerId = user.id,
                artworkUrl = tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl ?: user.avatarUrl,
                trackCount = tracks.size,
                permalinkUrl = "$WEB_ORIGIN/you/history",
                isAlbum = false,
                tracks = tracks,
            )
        }
        if (id == "stream") {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view your Stream")
            val user = me()
            val feed = streamFeed(limit = 50)
            return SoundCloudPlaylist(
                id = "stream",
                title = "Following Stream",
                owner = user.name,
                ownerId = user.id,
                artworkUrl = feed.tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl ?: user.avatarUrl,
                trackCount = feed.tracks.size,
                permalinkUrl = "$WEB_ORIGIN/feed",
                isAlbum = false,
                tracks = feed.tracks,
            )
        }
        val rawId = id.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        val path = if (isSystemPlaylistId(rawId)) {
            "/system-playlists/${encodePathSegment(rawId)}"
        } else {
            "/playlists/${encodePathSegment(rawId)}"
        }
        val obj = apiGet(path, mapOf("representation" to "full"), includeAuth = true).jsonObject
        return parsePlaylist(obj, hydrate = true) ?: throw IOException("SoundCloud playlist not found")
    }

    internal suspend fun collectActivity(collection: List<JsonElement>): Pair<List<SoundCloudTrack>, List<SoundCloudPlaylist>> {
        if (collection.isEmpty()) return emptyList<SoundCloudTrack>() to emptyList()
        val seenTracks = HashSet<String>()
        val seenPlaylists = HashSet<String>()
        val tracks = ArrayList<SoundCloudTrack>()
        val playlists = ArrayList<SoundCloudPlaylist>()
        for (el in collection) {
            val obj = el as? JsonObject ?: continue
            val kind = obj.str("kind")
            val trackObj = obj["track"] ?: if (kind == "track") obj else null
            trackObj?.let(::parseTrack)?.let { track ->
                if (seenTracks.add(track.id)) tracks += track
            }
            val playlistObj = obj["playlist"]
                ?: if (kind == "playlist" || kind == "system-playlist") obj else null
            playlistObj?.let { parsePlaylist(it, hydrate = false) }?.let { playlist ->
                if (seenPlaylists.add(playlist.id)) playlists += playlist
            }
        }
        return tracks to playlists
    }

    suspend fun repostsPage(cursor: String? = null, limit: Int = 50): SoundCloudFeedPage {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) throw SoundCloudAuthException("Sign in to SoundCloud to view Reposts")
        val user = resolveCurrentUser()
        val safeCursor = cursor?.trim()?.takeIf { it.startsWith(API_V2) }
        val streamResult = runCatching {
            val path = safeCursor ?: "/stream/users/${user.id}/reposts"
            val params = if (safeCursor != null) emptyMap() else mapOf("limit" to limit.toString(), "linked_partitioning" to "1")
            apiGet(path, params, includeAuth = true).jsonObject
        }.getOrElse { err ->
            if (err is SoundCloudAuthException || err is kotlinx.coroutines.CancellationException) throw err
            null
        }
        val (streamTracks, streamPlaylists) = collectActivity(streamResult?.get("collection")?.jsonArray.orEmpty())
        val nextHref = streamResult?.str("next_href")?.trim()?.takeIf { it.startsWith(API_V2) }
        if (safeCursor != null) {
            return SoundCloudFeedPage(tracks = streamTracks, playlists = streamPlaylists, nextHref = nextHref)
        }

        // Fallback/merge with /me/track_reposts/ids and /me/playlist_reposts/ids so
        // reposted tracks/albums/playlists appear even when /stream/users/:id/reposts lags or returns empty.
        val seenTrackIds = streamTracks.mapTo(HashSet()) { it.id }
        val mergedTracks = ArrayList(streamTracks)
        val repostedTrackIds = runCatching { myRepostedTrackIds() }.getOrDefault(emptySet())
        val missingTrackIds = repostedTrackIds.filter { it !in seenTrackIds }.take(100)
        for (batch in missingTrackIds.chunked(50)) {
            val arr = runCatching {
                apiGet("/tracks", mapOf("ids" to batch.joinToString(",")), includeAuth = true).jsonArray
            }.getOrNull() ?: continue
            for (el in arr) {
                parseTrack(el)?.let { track ->
                    if (seenTrackIds.add(track.id)) mergedTracks += track
                }
            }
        }

        val seenPlaylistIds = streamPlaylists.mapTo(HashSet()) { it.id }
        val mergedPlaylists = ArrayList(streamPlaylists)
        val repostedPlaylistIds = runCatching { myRepostedPlaylistIds() }.getOrDefault(emptySet())
        val missingPlaylistIds = repostedPlaylistIds.filter { it !in seenPlaylistIds }.take(20)
        for (pid in missingPlaylistIds) {
            val pl = runCatching {
                val obj = apiGet("/playlists/${encodePathSegment(pid)}", includeAuth = true).jsonObject
                parsePlaylist(obj, hydrate = false)
            }.getOrNull() ?: continue
            if (seenPlaylistIds.add(pl.id)) mergedPlaylists += pl
        }

        return SoundCloudFeedPage(tracks = mergedTracks, playlists = mergedPlaylists, nextHref = nextHref)
    }

    suspend fun userProfile(userId: String): SoundCloudUserProfile = coroutineScope {
        val userDeferred = async {
            val userObj = apiGet("/users/$userId", includeAuth = true).jsonObject
            parseUser(userObj) ?: throw IOException("SoundCloud artist not found")
        }
        val topTracksDeferred = async {
            runCatching { userTopTracks(userId, limit = 25) }.getOrDefault(emptyList())
        }
        val tracksDeferred = async {
            runCatching {
                val seen = HashSet<String>()
                fetchPaged("/users/$userId/tracks", includeAuth = true, maxPages = 10)
                    .mapNotNull(::parseTrack)
                    .filter { seen.add(it.id) }
            }.getOrDefault(emptyList())
        }
        val playlistsDeferred = async {
            runCatching {
                val seen = HashSet<String>()
                fetchPaged("/users/$userId/playlists", includeAuth = true, maxPages = 5)
                    .mapNotNull { parsePlaylist(it, hydrate = false) }
                    .filter { seen.add(it.id) }
            }.getOrDefault(emptyList())
        }
        val likesDeferred = async {
            runCatching {
                collectActivity(fetchPaged("/users/$userId/likes", includeAuth = true, maxPages = 1))
            }.getOrDefault(emptyList<SoundCloudTrack>() to emptyList())
        }
        val repostsDeferred = async {
            runCatching {
                collectActivity(fetchPaged("/stream/users/$userId/reposts", includeAuth = true, maxPages = 1))
            }.getOrDefault(emptyList<SoundCloudTrack>() to emptyList())
        }
        val followersDeferred = async {
            runCatching { userFollowers(userId, limit = 25) }.getOrDefault(emptyList())
        }
        val followingsDeferred = async {
            runCatching { userFollowings(userId, limit = 25) }.getOrDefault(emptyList())
        }
        val relatedArtistsDeferred = async {
            runCatching { relatedArtists(userId, limit = 16) }.getOrDefault(emptyList())
        }
        val (likedTracks, likedPlaylists) = likesDeferred.await()
        val (repostedTracks, repostedPlaylists) = repostsDeferred.await()
        SoundCloudUserProfile(
            user = userDeferred.await(),
            tracks = tracksDeferred.await(),
            topTracks = topTracksDeferred.await(),
            playlists = playlistsDeferred.await(),
            likes = likedTracks,
            likedPlaylists = likedPlaylists,
            reposts = repostedTracks,
            repostedPlaylists = repostedPlaylists,
            followers = followersDeferred.await(),
            followings = followingsDeferred.await(),
            relatedArtists = relatedArtistsDeferred.await(),
        )
    }

    suspend fun relatedArtists(userId: String, limit: Int = 16): List<SoundCloudUser> {
        val obj = runCatching {
            apiGet("/users/$userId/relatedartists", mapOf("limit" to limit.toString()), includeAuth = true).jsonObject
        }.getOrElse {
            apiGet("/users/$userId/relatedartists", mapOf("limit" to limit.toString()), includeAuth = false).jsonObject
        }
        val seen = HashSet<String>()
        return obj["collection"]?.jsonArray?.mapNotNull(::parseUser).orEmpty().filter { seen.add(it.id) }
    }

    suspend fun userFollowers(userId: String, limit: Int = 25, offset: Int = 0): List<SoundCloudUser> {
        val obj = apiGet(
            "/users/$userId/followers",
            mapOf("limit" to limit.toString(), "offset" to offset.toString(), "linked_partitioning" to "1"),
            includeAuth = true,
        ).jsonObject
        val seen = HashSet<String>()
        return obj["collection"]?.jsonArray?.mapNotNull(::parseUser).orEmpty().filter { seen.add(it.id) }
    }

    suspend fun userFollowings(userId: String, limit: Int = 25, offset: Int = 0): List<SoundCloudUser> {
        val obj = apiGet(
            "/users/$userId/followings",
            mapOf("limit" to limit.toString(), "offset" to offset.toString(), "linked_partitioning" to "1"),
            includeAuth = true,
        ).jsonObject
        val seen = HashSet<String>()
        return obj["collection"]?.jsonArray?.mapNotNull(::parseUser).orEmpty().filter { seen.add(it.id) }
    }

    suspend fun userTopTracks(userId: String, limit: Int = 25): List<SoundCloudTrack> {
        val obj = apiGet(
            "/users/$userId/toptracks",
            mapOf("limit" to limit.toString()),
            includeAuth = true,
        ).jsonObject
        val seen = HashSet<String>()
        return obj["collection"]?.jsonArray?.mapNotNull(::parseTrack).orEmpty()
            .filter { seen.add(it.id) }
    }

    suspend fun myPlaylists(): List<SoundCloudPlaylist> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        return fetchPaged("/me/library/all", includeAuth = true, maxPages = 10).mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val playlistObj = obj["playlist"] ?: obj["system_playlist"] ?: obj
            parsePlaylist(playlistObj, hydrate = false)
        }.filter { seen.add(it.id) }
    }

    suspend fun myCreatedPlaylists(userId: String): List<SoundCloudPlaylist> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        return fetchPaged("/users/$userId/playlists", includeAuth = true, maxPages = 10)
            .mapNotNull { parsePlaylist(it, hydrate = false) }
            .filter { seen.add(it.id) }
    }

    suspend fun myLikedPlaylists(userId: String): List<SoundCloudPlaylist> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        return fetchPaged("/users/$userId/playlist_likes", includeAuth = true, maxPages = 10).mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val playlistObj = obj["playlist"] ?: obj
            parsePlaylist(playlistObj, hydrate = false)
        }.filter { seen.add(it.id) }
    }

    suspend fun myFollowingUsers(userId: String): List<SoundCloudUser> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptyList()
        val seen = HashSet<String>()
        return fetchPaged("/users/$userId/followings", includeAuth = true, maxPages = 10)
            .mapNotNull(::parseUser)
            .filter { seen.add(it.id) }
    }

    suspend fun myLikedTrackIds(): Set<String> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptySet()
        val obj = apiGet("/me/track_likes/ids", mapOf("limit" to "5000", "linked_partitioning" to "1"), includeAuth = true).jsonObject
        return obj["collection"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotBlank) }?.toSet().orEmpty()
    }

    suspend fun myLikedPlaylistIds(): Set<String> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptySet()
        return coroutineScope {
            val regularDef = async {
                runCatching {
                    fetchPaged("/me/playlist_likes/ids", mapOf("limit" to "5000"), includeAuth = true, maxPages = 10)
                        .mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotBlank) }
                }.getOrDefault(emptyList())
            }
            val systemDef = async {
                runCatching {
                    fetchPaged("/me/system_playlist_likes/urns", mapOf("limit" to "5000"), includeAuth = true, maxPages = 10)
                        .mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotBlank) }
                }.getOrDefault(emptyList())
            }
            (regularDef.await() + systemDef.await()).toSet()
        }
    }

    suspend fun myRepostedTrackIds(): Set<String> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptySet()
        return fetchPaged("/me/track_reposts/ids", includeAuth = true, maxPages = 10)
            .mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotBlank) }
            .toSet()
    }

    suspend fun myRepostedPlaylistIds(): Set<String> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptySet()
        return fetchPaged("/me/playlist_reposts/ids", includeAuth = true, maxPages = 10)
            .mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotBlank) }
            .toSet()
    }

    suspend fun myFollowingIds(userId: String? = null): Set<String> {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return emptySet()
        val meId = userId?.takeIf { it.isNotBlank() } ?: runCatching { me().id }.getOrNull() ?: return emptySet()
        val obj = apiGet(
            "/users/$meId/followings/ids",
            mapOf("limit" to "5000", "linked_partitioning" to "1"),
            includeAuth = true,
        ).jsonObject
        return obj["collection"]?.jsonArray?.mapNotNull { it.jsonPrimitive.content.takeIf(String::isNotBlank) }?.toSet().orEmpty()
    }

    suspend fun streamFeed(nextHref: String? = null, limit: Int = 35): SoundCloudFeedPage {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return SoundCloudFeedPage(emptyList(), emptyList(), null)
        val obj = if (nextHref != null && nextHref.startsWith(API_V2)) {
            apiGet(nextHref, includeAuth = true).jsonObject
        } else {
            apiGet("/stream", mapOf("limit" to limit.toString(), "linked_partitioning" to "1"), includeAuth = true).jsonObject
        }
        val items = obj["collection"]?.jsonArray.orEmpty()
        val (tracks, playlists) = collectActivity(items)
        val next = obj.str("next_href")?.trim()?.takeIf { it.isNotEmpty() }
        return SoundCloudFeedPage(tracks = tracks, playlists = playlists, nextHref = next)
    }

    suspend fun playHistoryPage(cursor: String? = null, limit: Int = 50): SoundCloudFeedPage {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return SoundCloudFeedPage(emptyList(), emptyList(), null)
        val safeCursor = cursor?.trim()?.takeIf { it.startsWith(API_V2) }
        val obj = if (safeCursor != null) {
            apiGet(safeCursor, includeAuth = true).jsonObject
        } else {
            apiGet("/me/play-history/tracks", mapOf("limit" to limit.toString(), "linked_partitioning" to "1"), includeAuth = true).jsonObject
        }
        val seen = HashSet<String>()
        val tracks = obj["collection"]?.jsonArray?.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            (item["track"] ?: item).let(::parseTrack)
        }.orEmpty().filter { seen.add(it.id) }
        val next = obj.str("next_href")?.trim()?.takeIf { it.startsWith(API_V2) }
        return SoundCloudFeedPage(tracks = tracks, playlists = emptyList(), nextHref = next)
    }

    suspend fun playHistory(limit: Int = 50): List<SoundCloudTrack> =
        playHistoryPage(cursor = null, limit = limit).tracks

    suspend fun recordPlay(trackId: String, contextUrn: String? = null): Boolean {
        val id = trackId.trim()
        if (id.isEmpty()) return false
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return false
        val body = buildJsonObject {
            put("track_urn", "soundcloud:tracks:$id")
            val ctx = contextUrn?.trim()?.takeIf { it.isNotEmpty() }
            if (ctx != null) put("context_urn", ctx)
        }
        apiRequest("POST", "/me/play-history", includeAuth = true, bodyJson = body.toString(), preferWebSession = false)
        return true
    }

    private fun dedupeChartCollection(collection: JsonArray?): List<SoundCloudTrack> {
        if (collection == null) return emptyList()
        val seen = HashSet<String>()
        return collection.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            (item["track"] ?: item).let(::parseTrack)
        }.filter { seen.add(it.id) }
    }

    suspend fun chartsPage(
        kind: String = "top",
        genre: String = "soundcloud:genres:all-music",
        limit: Int = 30,
        offset: Int = 0,
    ): SoundCloudChartPage {
        val slug = genre.removePrefix("soundcloud:genres:").ifBlank { "all-music" }

        // 1. Live SoundCloud /charts serves kind=trending for all-music.
        if (slug == "all-music" && kind == "trending") {
            val res = runCatching {
                apiGet(
                    "/charts",
                    mapOf(
                        "kind" to "trending",
                        "genre" to "soundcloud:genres:all-music",
                        "limit" to limit.toString(),
                        "offset" to offset.toString(),
                        "linked_partitioning" to "1",
                    ),
                    includeAuth = false,
                ).jsonObject
            }.getOrNull()
            val tracks = dedupeChartCollection(res?.get("collection")?.jsonArray)
            if (tracks.isNotEmpty()) {
                val hasNext = res?.str("next_href")?.isNotBlank() == true
                return SoundCloudChartPage(tracks = tracks, nextOffset = if (hasNext) offset + tracks.size else null)
            }
        }

        // 2. For specific genres on page 0, try /featured_tracks/:kind/:slug.
        if (slug != "all-music" && offset == 0) {
            val featured = runCatching {
                apiGet(
                    "/featured_tracks/$kind/$slug",
                    mapOf("limit" to limit.toString()),
                    includeAuth = false,
                ).jsonObject
            }.getOrNull()
            val rawEntries = featured?.get("collection")?.jsonArray?.mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                (obj["track"] as? JsonObject) ?: obj
            }.orEmpty()
            if (rawEntries.isNotEmpty()) {
                val hydrated = hydrateTracks(JsonArray(rawEntries))
                val seen = HashSet<String>()
                val tracks = hydrated.filter { seen.add(it.id) }.take(limit)
                if (tracks.isNotEmpty()) {
                    val hasMore = featured?.str("next_href")?.isNotBlank() == true ||
                        tracks.size >= limit
                    return SoundCloudChartPage(
                        tracks = tracks,
                        nextOffset = if (hasMore) offset + tracks.size else null,
                    )
                }
            }
        }

        // 3. Universal v2 fallback via /search/tracks.
        val searchParams = buildMap {
            put("q", "*")
            if (slug != "all-music") put("filter.genre_or_tag", slug)
            put("sort", if (kind == "trending") "newest" else "popular")
            put("limit", limit.toString())
            put("offset", offset.toString())
            put("linked_partitioning", "1")
        }
        var res = runCatching { apiGet("/search/tracks", searchParams, includeAuth = true).jsonObject }.getOrNull()
        var tracks = dedupeChartCollection(res?.get("collection")?.jsonArray)

        if (tracks.isEmpty() && slug != "all-music") {
            val fallbackQuery = slug.replace('-', ' ').replace('_', ' ')
            res = runCatching {
                apiGet(
                    "/search/tracks",
                    mapOf(
                        "q" to fallbackQuery,
                        "sort" to "popular",
                        "limit" to limit.toString(),
                        "offset" to offset.toString(),
                        "linked_partitioning" to "1",
                    ),
                    includeAuth = true,
                ).jsonObject
            }.getOrNull()
            tracks = dedupeChartCollection(res?.get("collection")?.jsonArray)
        }

        if (tracks.isEmpty() && slug == "all-music") {
            res = runCatching {
                apiGet(
                    "/charts",
                    mapOf(
                        "kind" to "trending",
                        "genre" to "soundcloud:genres:all-music",
                        "limit" to limit.toString(),
                        "offset" to offset.toString(),
                        "linked_partitioning" to "1",
                    ),
                    includeAuth = false,
                ).jsonObject
            }.getOrNull()
            tracks = dedupeChartCollection(res?.get("collection")?.jsonArray)
        }

        val hasNext = res?.str("next_href")?.isNotBlank() == true && tracks.isNotEmpty()
        return SoundCloudChartPage(tracks = tracks, nextOffset = if (hasNext) offset + tracks.size else null)
    }

    suspend fun charts(
        kind: String = "top",
        genre: String = "soundcloud:genres:all-music",
        limit: Int = 30,
        offset: Int = 0,
    ): List<SoundCloudTrack> = chartsPage(kind = kind, genre = genre, limit = limit, offset = offset).tracks

    suspend fun relatedTracks(trackId: String, limit: Int = 25): List<SoundCloudTrack> {
        val obj = apiGet(
            "/tracks/$trackId/related",
            mapOf("limit" to limit.toString(), "offset" to "0"),
            includeAuth = true,
        ).jsonObject
        val seen = HashSet<String>()
        return obj["collection"]?.jsonArray?.mapNotNull(::parseTrack).orEmpty().filter { seen.add(it.id) }
    }

    suspend fun trackDetails(trackId: String): SoundCloudTrack? {
        val obj = apiGet("/tracks/$trackId", includeAuth = true).jsonObject
        return parseTrack(obj)
    }

    const val DEFAULT_COMMENTS_LIMIT = 60

    suspend fun trackComments(trackId: String, limit: Int = DEFAULT_COMMENTS_LIMIT): List<SoundCloudComment> {
        val obj = runCatching {
            apiGet("/tracks/$trackId/comments", mapOf("limit" to limit.toString(), "threaded" to "0"), includeAuth = true).jsonObject
        }.getOrNull() ?: return emptyList()
        return obj["collection"]?.jsonArray?.mapNotNull { el ->
            val item = el as? JsonObject ?: return@mapNotNull null
            val id = item.str("id") ?: return@mapNotNull null
            val body = item.str("body")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val user = item["user"] as? JsonObject
            val author = user?.str("username")?.trim().orEmpty().ifBlank { "Listener" }
            val avatar = artwork500(user?.str("avatar_url"))
            val ts = item["timestamp"]?.jsonPrimitive?.longOrNull
            val createdAt = item.str("created_at")?.trim()?.takeIf { it.isNotEmpty() }
            SoundCloudComment(
                id = id,
                body = body,
                author = author,
                authorAvatarUrl = avatar,
                timestampMs = ts,
                createdAt = createdAt,
            )
        }.orEmpty()
    }

    suspend fun postComment(trackId: String, body: String, timestampMs: Long? = null): SoundCloudComment {
        val text = body.trim().take(1000)
        if (text.isEmpty()) throw IllegalArgumentException("Comment cannot be empty")
        val form = buildCommentFormParams(text, timestampMs)
        val resp = try {
            apiRequest("POST", "/tracks/$trackId/comments", includeAuth = true, formParams = form) as? JsonObject
        } catch (e: IOException) {
            if (e.message?.contains("403") == true) {
                val commentable = runCatching {
                    apiGet("/tracks/$trackId", includeAuth = true).jsonObject["commentable"]?.jsonPrimitive?.booleanOrNull
                }.getOrNull()
                if (commentable == false) {
                    throw IOException("Comments are disabled for this track", e)
                }
            }
            throw e
        } ?: throw IOException("Empty response posting SoundCloud comment")
        val id = resp.str("id") ?: System.currentTimeMillis().toString()
        val user = resp["user"] as? JsonObject
        val author = user?.str("username")?.trim()?.takeIf { it.isNotEmpty() }
            ?: SoundCloudRepository.me.value?.name
            ?: "You"
        val avatar = artwork500(user?.str("avatar_url"))
            ?: SoundCloudRepository.me.value?.avatarUrl
        val ts = resp["timestamp"]?.jsonPrimitive?.longOrNull ?: timestampMs
        val createdAt = resp.str("created_at")?.trim()?.takeIf { it.isNotEmpty() }
        return SoundCloudComment(
            id = id,
            body = resp.str("body")?.trim()?.takeIf { it.isNotEmpty() } ?: text,
            author = author,
            authorAvatarUrl = avatar,
            timestampMs = ts,
            createdAt = createdAt,
        )
    }

    internal fun downsampleWaveform(samples: List<Int>, height: Int = 140, targetBars: Int = 110): List<Float> {
        if (samples.isEmpty() || targetBars <= 0) return emptyList()
        val maxVal = if (height > 0) height.toFloat() else 140f
        val count = minOf(targetBars, samples.size)
        val out = ArrayList<Float>(count)
        for (i in 0 until count) {
            val start = (i * samples.size) / count
            val end = maxOf(start + 1, ((i + 1) * samples.size) / count)
            var peak = 0
            var sum = 0L
            var n = 0
            for (j in start until end) {
                val v = samples[j]
                if (v < 0) continue
                if (v > peak) peak = v
                sum += v.toLong()
                n++
            }
            val blended = if (n > 0) peak * 0.65f + (sum.toFloat() / n) * 0.35f else 0f
            out += (blended / maxVal).coerceIn(0.08f, 1f)
        }
        return out
    }

    internal fun normalizeWaveformJsonUrl(rawUrl: String?): String? {
        val raw = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val parsed = runCatching { URI(raw.replaceFirst(Regex("^http://", RegexOption.IGNORE_CASE), "https://")) }.getOrNull()
            ?: return null
        if (!parsed.scheme.equals("https", ignoreCase = true)) return null
        val host = parsed.host?.lowercase() ?: return null
        if (host != "sndcdn.com" && !host.endsWith(".sndcdn.com")) return null
        val path = parsed.rawPath ?: return null
        val jsonPath = when {
            path.endsWith(".json", ignoreCase = true) -> path
            path.endsWith(".png", ignoreCase = true) -> path.dropLast(4) + ".json"
            else -> return null
        }
        return URI(parsed.scheme, parsed.rawAuthority, jsonPath, parsed.rawQuery, null).toString()
    }

    suspend fun waveformSamples(trackId: String, waveformUrl: String? = null, targetBars: Int = 110): List<Float> =
        withContext(Dispatchers.IO) {
            waveformCache[trackId]?.let { return@withContext it }
            var jsonUrl = normalizeWaveformJsonUrl(waveformUrl ?: trackCache[trackId]?.waveformUrl)
            if (jsonUrl == null) {
                val details = runCatching { trackDetails(trackId) }.getOrNull()
                jsonUrl = normalizeWaveformJsonUrl(details?.waveformUrl)
            }
            val targetUrl = jsonUrl ?: return@withContext emptyList()
            val bars = runCatching {
                val req = Request.Builder().url(targetUrl).header("User-Agent", USER_AGENT).get().build()
                val text = Http.transportClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@runCatching emptyList()
                    resp.body?.string().orEmpty()
                }
                val root = json.parseToJsonElement(text).jsonObject
                val height = root["height"]?.jsonPrimitive?.intOrNull ?: 140
                val samples = root["samples"]?.jsonArray?.mapNotNull { it.jsonPrimitive.intOrNull }.orEmpty()
                downsampleWaveform(samples, height, targetBars)
            }.getOrDefault(emptyList())
            if (bars.isNotEmpty()) waveformCache[trackId] = bars
            bars
        }

    suspend fun selections(limit: Int = 15): List<SoundCloudSelection> {
        val hasAuth = AppSettings.soundCloudOAuthToken.value.trim().isNotEmpty()
        val obj = apiGet("/mixed-selections", mapOf("limit" to limit.toString()), includeAuth = hasAuth).jsonObject
        return parseSelections(obj["collection"] as? JsonArray)
    }

    internal suspend fun parseSelections(collection: JsonArray?): List<SoundCloudSelection> {
        val seenSelections = HashSet<String>()
        return collection?.mapNotNull { raw ->
            val s = raw as? JsonObject ?: return@mapNotNull null
            val id = s.str("id")?.trim()?.takeIf { it.isNotEmpty() }
                ?: s.str("urn")?.trim()?.takeIf { it.isNotEmpty() }
                ?: return@mapNotNull null
            if (id in seenSelections) return@mapNotNull null
            val title = s.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val description = s.str("description")?.trim()?.takeIf { it.isNotEmpty() }
            val itemsCollection = (s["items"] as? JsonObject)?.get("collection") as? JsonArray
            val seenPlaylists = HashSet<String>()
            val playlists = itemsCollection?.mapNotNull { item ->
                parsePlaylist(item, hydrate = false)
            }.orEmpty().filter { seenPlaylists.add(it.id) }
            if (playlists.isEmpty()) return@mapNotNull null
            seenSelections.add(id)
            SoundCloudSelection(id = id, title = title, description = description, playlists = playlists)
        }.orEmpty()
    }

    // ---- Authenticated Write Operations ----

    suspend fun playlistTrackIds(playlistId: String): List<String> {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        val obj = apiGet("/playlists/${encodePathSegment(rawId)}", includeAuth = true).jsonObject
        return (obj["tracks"] as? JsonArray)
            ?.mapNotNull { el -> (el as? JsonObject)?.str("id")?.takeIf { it.isNotBlank() } }
            .orEmpty()
    }

    suspend fun setTrackLike(meId: String, trackId: String, liked: Boolean) {
        val method = if (liked) "PUT" else "DELETE"
        try {
            apiRequest(method, "/users/$meId/track_likes/$trackId", includeAuth = true)
        } catch (e: SoundCloudHttpException) {
            // Unliking a track that is already absent from likes returns 404 {}.
            if (!liked && e.statusCode == 404) return
            throw e
        }
    }

    suspend fun setTrackRepost(meId: String, trackId: String, reposted: Boolean) {
        val method = if (reposted) "PUT" else "DELETE"
        try {
            apiRequest(method, trackRepostPath(trackId), includeAuth = true)
        } catch (e: SoundCloudHttpException) {
            if (!reposted && e.statusCode == 404) return
            throw e
        }
    }

    suspend fun setPlaylistLike(meId: String, playlistId: String, liked: Boolean) {
        val method = if (liked) "PUT" else "DELETE"
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        val encoded = encodePathSegment(rawId)
        val path = if (isSystemPlaylistId(rawId)) {
            "/users/$meId/system_playlist_likes/$encoded"
        } else {
            "/users/$meId/playlist_likes/$encoded"
        }
        try {
            apiRequest(method, path, includeAuth = true)
        } catch (e: SoundCloudHttpException) {
            if (!liked && e.statusCode == 404) return
            throw e
        }
    }

    suspend fun setPlaylistRepost(meId: String, playlistId: String, reposted: Boolean) {
        val method = if (reposted) "PUT" else "DELETE"
        try {
            apiRequest(method, playlistRepostPath(playlistId), includeAuth = true)
        } catch (e: SoundCloudHttpException) {
            if (!reposted && e.statusCode == 404) return
            throw e
        }
    }

    internal fun computeFollowSignature(
        currentUserId: String,
        targetUserId: String,
        clientId: String,
        userAgent: String = USER_AGENT,
    ): String {
        val uaParts = userAgent.split(Regex("[ /]"))
        val firstLen = uaParts.firstOrNull()?.length ?: 0
        val uaToken = if (uaParts.isNotEmpty()) uaParts[firstLen % uaParts.size] else ""
        val raw = buildString {
            append(FOLLOWS_SIGNATURE_VERSION)
            append(FOLLOWS_SIGNATURE_SECRET)
            append(clientId)
            append(FOLLOWS_SIGNATURE_SECRET)
            append(targetUserId)
            append(currentUserId)
            append(uaToken)
        }
        val bytes = raw.toByteArray(Charsets.UTF_8)
        var hash = 7996111
        for (b in bytes) {
            hash = (hash ushr 1) + ((1 and hash) shl 23)
            hash += (b.toInt() and 0xFF)
            hash = hash and 16777215
        }
        return "$FOLLOWS_SIGNATURE_VERSION:${hash.toString(16)}"
    }

    suspend fun setFollowUser(userId: String, follow: Boolean) {
        val method = if (follow) "PUT" else "DELETE"
        if (!follow) {
            apiRequest(method, "/me/followings/$userId", includeAuth = true)
            return
        }
        val meUser = me()
        val clientId = getClientId(forceRefresh = false)
        val ua = webUserAgentProvider?.invoke()?.takeIf { it.isNotBlank() } ?: USER_AGENT
        val sig = computeFollowSignature(meUser.id, userId, clientId, ua)
        apiRequest(method, "/me/followings/$userId", params = mapOf("signature" to sig), includeAuth = true)
    }

    suspend fun createPlaylist(
        title: String,
        isPublic: Boolean,
        trackIds: List<String> = emptyList(),
    ): SoundCloudPlaylist? {
        val body = buildJsonObject {
            put(
                "playlist",
                buildJsonObject {
                    put("title", title)
                    put("sharing", if (isPublic) "public" else "private")
                    put(
                        "tracks",
                        buildJsonArray {
                            trackIds.mapNotNull { it.toLongOrNull() }.forEach { add(JsonPrimitive(it)) }
                        },
                    )
                },
            )
        }.toString()
        val resp = apiRequest("POST", "/playlists", includeAuth = true, bodyJson = body) as? JsonObject ?: return null
        return parsePlaylist(resp, hydrate = false)
    }

    suspend fun updatePlaylistTracks(playlistId: String, trackIds: List<String>): SoundCloudPlaylist? {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        val body = buildJsonObject {
            put(
                "playlist",
                buildJsonObject {
                    put(
                        "tracks",
                        buildJsonArray {
                            trackIds.mapNotNull { it.toLongOrNull() }.forEach { add(JsonPrimitive(it)) }
                        },
                    )
                },
            )
        }.toString()
        val resp = apiRequest("PUT", "/playlists/$rawId", includeAuth = true, bodyJson = body) as? JsonObject
            ?: return null
        return parsePlaylist(resp, hydrate = true)
    }

    suspend fun renamePlaylist(playlistId: String, title: String, isPublic: Boolean? = null) {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        val body = buildJsonObject {
            put(
                "playlist",
                buildJsonObject {
                    put("title", title)
                    if (isPublic != null) {
                        put("sharing", if (isPublic) "public" else "private")
                    }
                },
            )
        }.toString()
        apiRequest("PUT", "/playlists/$rawId", includeAuth = true, bodyJson = body)
    }

    suspend fun deletePlaylist(playlistId: String) {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        apiRequest("DELETE", "/playlists/$rawId", includeAuth = true)
    }

    // ---- Stream Resolution ----

    fun preferredFormatForDownload(
        current: SoundCloudStreamFormat = AppSettings.soundCloudStreamFormat.value,
    ): SoundCloudStreamFormat =
        if (current == SoundCloudStreamFormat.OPUS) SoundCloudStreamFormat.AUTO else current

    fun filterVisibleTracks(
        tracks: List<SoundCloudTrack>,
        hidePreviews: Boolean = AppSettings.hideSoundCloudPreviews.value,
    ): List<SoundCloudTrack> = if (hidePreviews) tracks.filterNot { it.snipped } else tracks

    internal fun isUnencryptedProtocol(protocol: String): Boolean =
        protocol == "hls" || protocol == "progressive"

    internal fun isExpiringMediaUrl(url: String): Boolean {
        val parsed = url.toHttpUrlOrNull() ?: return false
        val host = parsed.host.lowercase(Locale.ROOT)
        val path = parsed.encodedPath.lowercase(Locale.ROOT)
        val isSoundCloudMediaHost =
            host == "playback.media-streaming.soundcloud.cloud" ||
                host == "cf-hls-media.sndcdn.com" ||
                host.endsWith(".sndcdn.com")
        if (!isSoundCloudMediaHost) return false
        val isSegmentedOrManifest =
            path.endsWith(".m3u8") ||
                path.endsWith(".m4s") ||
                path.endsWith(".ts") ||
                path.endsWith("/init.mp4")
        if (!isSegmentedOrManifest) return false
        return parsed.queryParameter("expires") != null ||
            parsed.queryParameter("Policy") != null ||
            parsed.queryParameter("Signature") != null
    }

    suspend fun getStream(
        trackId: String,
        preferredFormat: SoundCloudStreamFormat = AppSettings.soundCloudStreamFormat.value,
    ): SoundCloudStream? {
        var usedAuth = AppSettings.soundCloudOAuthToken.value.trim().isNotEmpty()
        val trackObj = try {
            apiGet("/tracks/$trackId", includeAuth = usedAuth).jsonObject
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: SoundCloudAuthException) {
            if (!usedAuth) throw SoundCloudAuthException("SoundCloud authorization failed")
            usedAuth = false
            TrackLog.w(TAG, "SoundCloud auth failed for /tracks/$trackId; retrying unauthenticated")
            apiGet("/tracks/$trackId", includeAuth = false).jsonObject
        } catch (e: SoundCloudHttpException) {
            if (usedAuth && e.statusCode == 403) {
                usedAuth = false
                TrackLog.w(TAG, "SoundCloud auth got 403 for /tracks/$trackId; retrying unauthenticated")
                apiGet("/tracks/$trackId", includeAuth = false).jsonObject
            } else {
                throw e
            }
        }
        parseTrack(trackObj)
        val trackAuth = trackObj.str("track_authorization")
        val transcodings = trackObj["media"]?.jsonObject?.get("transcodings")?.jsonArray
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        if (transcodings.isEmpty()) {
            TrackLog.w(TAG, "SoundCloud track $trackId returned no media transcodings")
            return null
        }

        val ranked = transcodings
            .filter { t ->
                val url = t.str("url").orEmpty()
                val protocol = t["format"]?.jsonObject?.str("protocol").orEmpty()
                url.isNotBlank() && isUnencryptedProtocol(protocol)
            }
            .sortedByDescending { transcodingScore(it, preferredFormat) }

        if (ranked.isEmpty()) {
            val protocols = transcodings
                .mapNotNull { it["format"]?.jsonObject?.str("protocol")?.takeIf(String::isNotBlank) }
                .distinct()
                .joinToString(", ")
            TrackLog.w(
                TAG,
                "SoundCloud track $trackId only offers unsupported/DRM transcodings ($protocols); falling back",
            )
            return null
        }

        for (candidate in ranked) {
            val transcodeUrl = candidate.str("url") ?: continue
            val snipped = candidate["snipped"]?.jsonPrimitive?.booleanOrNull == true
            val preset = candidate.str("preset").orEmpty()
            val formatObj = candidate["format"]?.jsonObject
            val protocol = formatObj?.str("protocol").orEmpty()
            val mimeType = formatObj?.str("mime_type").orEmpty()
            val params = buildMap {
                if (!trackAuth.isNullOrBlank()) put("track_authorization", trackAuth)
            }
            val resolvedObj = try {
                apiGet(transcodeUrl, params, includeAuth = usedAuth).jsonObject
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: SoundCloudAuthException) {
                if (!usedAuth) continue
                usedAuth = false
                try {
                    apiGet(transcodeUrl, params, includeAuth = false).jsonObject
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    continue
                }
            } catch (_: Exception) {
                continue
            }
            val streamUrl = resolvedObj.str("url")?.trim()?.takeIf { it.isNotBlank() && it.toHttpUrlOrNull() != null }
                ?: continue
            val codec = when {
                mimeType.contains("mp4") || mimeType.contains("mp4a") -> "m4a"
                preset.startsWith("aac") -> "aac"
                (mimeType.contains("mpeg") && !mimeType.contains("mpegurl")) || preset.startsWith("mp3") -> "mp3"
                mimeType.contains("opus") || preset.startsWith("opus") -> "opus"
                else -> "aac"
            }
            val kbps = when {
                preset.contains("160") -> 160
                preset.contains("128") -> 128
                preset.contains("96") -> 96
                preset.contains("64") -> 64
                codec == "mp3" -> 128
                else -> 160
            }
            return SoundCloudStream(
                url = streamUrl,
                isHls = protocol == "hls",
                codec = codec,
                kbps = kbps,
                snipped = snipped,
            )
        }
        return null
    }

    internal fun transcodingScore(
        t: JsonObject,
        preferredFormat: SoundCloudStreamFormat = SoundCloudStreamFormat.AUTO,
    ): Int {
        val snipped = t["snipped"]?.jsonPrimitive?.booleanOrNull == true
        val preset = t.str("preset").orEmpty()
        val formatObj = t["format"]?.jsonObject
        val protocol = formatObj?.str("protocol").orEmpty()
        val mime = formatObj?.str("mime_type").orEmpty()
        var score = if (snipped) 0 else 1000
        score += when (preferredFormat) {
            SoundCloudStreamFormat.AUTO -> when {
                preset == "aac_160k" && protocol == "hls" -> 500
                protocol == "progressive" && mime.contains("mpeg") -> 400
                preset == "aac_96k" && protocol == "hls" -> 300
                preset.startsWith("opus") && protocol == "hls" -> 200
                preset == "abr_sq" -> 10
                protocol == "hls" -> 100
                else -> 50
            }
            SoundCloudStreamFormat.MP3 -> when {
                preset == "abr_sq" -> 10
                protocol == "progressive" && mime.contains("mpeg") && !mime.contains("mpegurl") -> 500
                mime.contains("mpeg") && !mime.contains("mpegurl") && protocol == "hls" -> 450
                preset == "aac_160k" && protocol == "hls" -> 350
                preset == "aac_96k" && protocol == "hls" -> 250
                preset.startsWith("opus") && protocol == "hls" -> 150
                protocol == "hls" -> 100
                else -> 50
            }
            SoundCloudStreamFormat.OPUS -> when {
                preset.startsWith("opus") && protocol == "hls" -> 500
                preset == "aac_96k" && protocol == "hls" -> 420
                protocol == "progressive" && mime.contains("mpeg") -> 300
                preset == "aac_160k" && protocol == "hls" -> 200
                preset == "abr_sq" -> 10
                protocol == "hls" -> 100
                else -> 50
            }
        }
        return score
    }

    private val ARTIST_SEPARATOR = Regex("""\s*,\s*|\s*，\s*|\s+&\s+|\s+＆\s+|\s*•\s*|\s*·\s*|\s*・\s*|\s*、\s*""")

    internal fun splitArtistNames(raw: String): List<String> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        val parts = trimmed.split(ARTIST_SEPARATOR)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
        return parts.ifEmpty { listOf(trimmed) }
    }

    internal fun resolveTrackArtist(obj: JsonObject, user: JsonObject?): String {
        val publisherArtist = (obj["publisher_metadata"] as? JsonObject)
            ?.get("artist")
            ?.let { it as? JsonPrimitive }
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val metadataArtist = obj["metadata_artist"]
            ?.let { it as? JsonPrimitive }
            ?.contentOrNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
        val chosenMetadata = when {
            publisherArtist != null && metadataArtist != null -> {
                if (splitArtistNames(metadataArtist).size > splitArtistNames(publisherArtist).size) {
                    metadataArtist
                } else {
                    publisherArtist
                }
            }
            publisherArtist != null -> publisherArtist
            metadataArtist != null -> metadataArtist
            else -> null
        }
        return chosenMetadata
            ?: user?.get("username")?.let { it as? JsonPrimitive }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: user?.get("full_name")?.let { it as? JsonPrimitive }?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }
            ?: "Unknown Artist"
    }

    private suspend fun hydrateTracks(rawTracks: JsonArray?): List<SoundCloudTrack> {
        if (rawTracks == null || rawTracks.isEmpty()) return emptyList()
        val parsed = HashMap<String, SoundCloudTrack>()
        val fallbackRaw = HashMap<String, JsonObject>()
        val ids = ArrayList<String>(rawTracks.size)
        for (el in rawTracks) {
            val obj = el as? JsonObject ?: continue
            val id = obj["id"]?.let { it as? JsonPrimitive }?.contentOrNull ?: continue
            ids.add(id)
            val userObj = obj["user"] as? JsonObject
            val hasArtist = !userObj?.get("username")?.let { it as? JsonPrimitive }?.contentOrNull.isNullOrBlank()
            val hasArtistMetadata = obj.containsKey("publisher_metadata") || obj.containsKey("metadata_artist")
            if (obj["title"] != null && hasArtist) {
                if (hasArtistMetadata) {
                    parseTrack(obj)?.let { parsed[id] = it }
                } else {
                    fallbackRaw[id] = obj
                }
            }
        }
        val missingIds = ids.filter { it !in parsed }.distinct()
        for (batch in missingIds.chunked(50)) {
            val arr = runCatching {
                apiGet("/tracks", mapOf("ids" to batch.joinToString(",")), includeAuth = true).jsonArray
            }.getOrNull() ?: continue
            for (el in arr) {
                parseTrack(el)?.let { parsed[it.id] = it }
            }
        }
        return ids.mapNotNull { id -> parsed[id] ?: fallbackRaw[id]?.let(::parseTrack) }
    }

    internal fun parseUser(el: JsonElement): SoundCloudUser? {
        val obj = el as? JsonObject ?: return null
        val id = obj.str("id") ?: return null
        val name = obj.str("username")?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: obj.str("full_name")?.trim()
            ?: return null
        val handle = obj.str("permalink").orEmpty()
        val visualUrl = (obj["visuals"] as? JsonObject)
            ?.get("visuals")?.let { it as? JsonArray }
            ?.firstOrNull()?.let { (it as? JsonObject)?.str("visual_url") }
            ?.takeIf { it.isNotBlank() }
        return SoundCloudUser(
            id = id,
            name = name,
            handle = handle,
            avatarUrl = artwork500(obj.str("avatar_url")),
            followersCount = obj["followers_count"]?.jsonPrimitive?.intOrNull,
            followingsCount = obj["followings_count"]?.jsonPrimitive?.intOrNull,
            trackCount = obj["track_count"]?.jsonPrimitive?.intOrNull,
            playlistCount = obj["playlist_count"]?.jsonPrimitive?.intOrNull,
            likesCount = obj["likes_count"]?.jsonPrimitive?.intOrNull,
            repostsCount = obj["reposts_count"]?.jsonPrimitive?.intOrNull,
            verified = obj["verified"]?.jsonPrimitive?.booleanOrNull == true,
            city = obj.str("city")?.trim()?.takeIf { it.isNotEmpty() },
            countryCode = obj.str("country_code")?.trim()?.takeIf { it.isNotEmpty() },
            description = obj.str("description")?.trim()?.takeIf { it.isNotEmpty() },
            permalinkUrl = obj.str("permalink_url"),
            visualUrl = visualUrl,
        ).also { userCache[id] = it }
    }

    internal fun parseTrack(el: JsonElement): SoundCloudTrack? {
        val obj = el as? JsonObject ?: return null
        val id = obj.str("id") ?: return null
        val title = obj.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val user = obj["user"] as? JsonObject
        val uploaderName = user?.str("username")?.trim()?.takeIf { it.isNotEmpty() }
            ?: user?.str("full_name")?.trim()?.takeIf { it.isNotEmpty() }
        val artist = resolveTrackArtist(obj, user)
        val artistId = user?.str("id")
        val artistAvatarUrl = artwork500(user?.str("avatar_url"))
        val artworkUrl = artwork500(obj.str("artwork_url")) ?: artistAvatarUrl
        val durationMs = obj["duration"]?.jsonPrimitive?.longOrNull
        val durationSec = durationMs?.let { (it / 1000L).toInt().coerceAtLeast(0) }
        val policy = obj.str("policy").orEmpty()
        val transcodings = (obj["media"] as? JsonObject)
            ?.get("transcodings")?.let { it as? JsonArray }
            ?.mapNotNull { it as? JsonObject }
            .orEmpty()
        val allSnipped = transcodings.isNotEmpty() && transcodings.all {
            it["snipped"]?.jsonPrimitive?.booleanOrNull == true
        }
        val drmOnly = transcodings.isNotEmpty() && transcodings.none {
            isUnencryptedProtocol((it["format"] as? JsonObject)?.str("protocol").orEmpty())
        }
        val snipped = obj["snipped"]?.jsonPrimitive?.booleanOrNull == true || policy == "SNIP" || allSnipped
        val bpm = obj["bpm"]?.jsonPrimitive?.doubleOrNull?.let { kotlin.math.round(it).toInt() }?.takeIf { it > 0 }
        val labelName = obj.str("label_name")?.trim()?.takeIf { it.isNotEmpty() }
        val createdAt = obj.str("created_at")?.take(10)
        val displayDate = obj.str("display_date")?.trim()?.takeIf { it.isNotEmpty() }?.take(10)
        val lastModified = obj.str("last_modified")?.trim()?.takeIf { it.isNotEmpty() }?.take(10)
        val releaseDate = obj.str("release_date")?.trim()?.takeIf { it.isNotEmpty() }?.take(10)
            ?: displayDate
            ?: createdAt
        val keySignature = obj.str("key_signature")?.trim()?.takeIf { it.isNotEmpty() }
        val purchaseUrl = obj.str("purchase_url")?.trim()?.takeIf {
            it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
        }
        val purchaseTitle = obj.str("purchase_title")?.trim()?.takeIf { it.isNotEmpty() }
        val sharing = obj.str("sharing")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        val downloadable = obj["downloadable"]?.jsonPrimitive?.booleanOrNull == true
        val commentable = obj["commentable"]?.jsonPrimitive?.booleanOrNull
        val pmObj = obj["publisher_metadata"] as? JsonObject
        val publisherMetadata = pmObj?.let { pm ->
            val parsedPm = SoundCloudPublisherMetadata(
                artist = pm.str("artist")?.trim()?.takeIf { it.isNotEmpty() },
                albumTitle = pm.str("album_title")?.trim()?.takeIf { it.isNotEmpty() },
                releaseTitle = pm.str("release_title")?.trim()?.takeIf { it.isNotEmpty() },
                writerComposer = pm.str("writer_composer")?.trim()?.takeIf { it.isNotEmpty() },
                isrc = pm.str("isrc")?.trim()?.takeIf { it.isNotEmpty() },
                pLine = pm.str("p_line")?.trim()?.takeIf { it.isNotEmpty() },
                cLine = pm.str("c_line")?.trim()?.takeIf { it.isNotEmpty() },
                upcOrEan = pm.str("upc_or_ean")?.trim()?.takeIf { it.isNotEmpty() },
                publisher = pm.str("publisher")?.trim()?.takeIf { it.isNotEmpty() },
                explicit = pm["explicit"]?.jsonPrimitive?.booleanOrNull == true,
            )
            if (
                parsedPm.artist != null ||
                parsedPm.albumTitle != null ||
                parsedPm.releaseTitle != null ||
                parsedPm.writerComposer != null ||
                parsedPm.isrc != null ||
                parsedPm.pLine != null ||
                parsedPm.cLine != null ||
                parsedPm.upcOrEan != null ||
                parsedPm.publisher != null ||
                parsedPm.explicit
            ) parsedPm else null
        }
        return SoundCloudTrack(
            id = id,
            title = title,
            artist = artist,
            artistId = artistId,
            artistAvatarUrl = artistAvatarUrl,
            artworkUrl = artworkUrl,
            durationSec = durationSec,
            permalinkUrl = obj.str("permalink_url"),
            genre = obj.str("genre")?.trim()?.takeIf { it.isNotEmpty() },
            playbackCount = obj["playback_count"]?.jsonPrimitive?.longOrNull,
            snipped = snipped,
            likesCount = obj["likes_count"]?.jsonPrimitive?.longOrNull,
            repostsCount = obj["reposts_count"]?.jsonPrimitive?.longOrNull,
            commentCount = obj["comment_count"]?.jsonPrimitive?.intOrNull,
            createdAt = createdAt,
            releaseDate = releaseDate,
            displayDate = displayDate,
            lastModified = lastModified,
            description = obj.str("description")?.trim()?.takeIf { it.isNotEmpty() },
            tagList = obj.str("tag_list")?.trim()?.takeIf { it.isNotEmpty() },
            waveformUrl = obj.str("waveform_url"),
            license = obj.str("license")?.trim()?.takeIf { it.isNotEmpty() },
            bpm = bpm,
            keySignature = keySignature,
            labelName = labelName,
            uploaderName = uploaderName,
            artistHandle = user?.str("permalink")?.trim()?.takeIf { it.isNotEmpty() },
            artistVerified = user?.get("verified")?.jsonPrimitive?.booleanOrNull == true,
            artistFollowersCount = user?.get("followers_count")?.jsonPrimitive?.intOrNull,
            artistCity = user?.str("city")?.trim()?.takeIf { it.isNotEmpty() },
            artistCountryCode = user?.str("country_code")?.trim()?.takeIf { it.isNotEmpty() },
            purchaseUrl = purchaseUrl,
            purchaseTitle = purchaseTitle,
            sharing = sharing,
            downloadable = downloadable,
            commentable = commentable,
            publisherMetadata = publisherMetadata,
            drmOnly = drmOnly,
        ).also { trackCache[id] = it }
    }

    internal suspend fun parsePlaylist(el: JsonElement, hydrate: Boolean): SoundCloudPlaylist? {
        val obj = el as? JsonObject ?: return null
        val id = obj.str("id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: obj.str("urn")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val title = obj.str("title")?.trim()?.takeIf { it.isNotEmpty() }
            ?: obj.str("short_title")?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val isSystem = obj.str("kind") == "system-playlist" || isSystemPlaylistId(id)
        val user = obj["user"] as? JsonObject
        val owner = user?.str("username")?.trim()?.takeIf { it.isNotEmpty() }
            ?: user?.str("permalink")?.trim()?.takeIf { it.isNotEmpty() }
            ?: if (isSystem) "SoundCloud" else null
        val ownerId = user?.str("id")
        val rawTracks = obj["tracks"] as? JsonArray
        val tracks = if (hydrate) hydrateTracks(rawTracks) else emptyList()
        val rawTrackArtwork = rawTracks
            ?.asSequence()
            ?.mapNotNull { it as? JsonObject }
            ?.mapNotNull { trackObj -> artwork500(trackObj.str("artwork_url")) }
            ?.firstOrNull()
        val artworkUrl = artwork500(obj.str("artwork_url"))
            ?: artwork500(obj.str("calculated_artwork_url"))
            ?: tracks.firstOrNull { it.artworkUrl != null }?.artworkUrl
            ?: rawTrackArtwork
            ?: artwork500(user?.str("avatar_url"))
        val trackCount = obj["track_count"]?.jsonPrimitive?.intOrNull ?: tracks.size
        val sharing = when (obj.str("sharing")?.lowercase(Locale.ROOT)) {
            "public" -> true
            "private" -> false
            else -> null
        }
        val createdAt = obj.str("created_at")?.take(10)
        val releaseDate = obj.str("release_date")?.trim()?.takeIf { it.isNotEmpty() }?.take(10)
            ?: obj.str("display_date")?.trim()?.takeIf { it.isNotEmpty() }?.take(10)
            ?: createdAt
        val setType = obj.str("set_type")?.trim()?.lowercase(Locale.ROOT)?.takeIf { it.isNotEmpty() }
        return SoundCloudPlaylist(
            id = id,
            title = title,
            owner = owner,
            ownerId = ownerId,
            artworkUrl = artworkUrl,
            trackCount = trackCount,
            permalinkUrl = obj.str("permalink_url"),
            isAlbum = obj["is_album"]?.jsonPrimitive?.booleanOrNull == true,
            description = obj.str("description")?.trim()?.takeIf { it.isNotEmpty() },
            isPublic = sharing,
            likesCount = obj["likes_count"]?.jsonPrimitive?.longOrNull,
            createdAt = createdAt,
            releaseDate = releaseDate,
            setType = setType,
            tracks = tracks,
        ).also { playlistCache[id] = it }
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    internal fun artwork500(raw: String?): String? {
        val url = raw?.trim()?.takeIf { it.isNotEmpty() && !it.equals("null", ignoreCase = true) } ?: return null
        if (url.contains("default_avatar")) return null
        val https = if (url.startsWith("http://", ignoreCase = true)) "https://" + url.substring(7) else url
        return https.replace("-large.", "-t500x500.")
    }

    private val ISO_DATE_PREFIX = Regex("""^\d{4}-\d{2}-\d{2}$""")

    private fun String?.isoDateOrNull(): String? =
        this?.trim()?.take(10)?.takeIf { ISO_DATE_PREFIX.matches(it) }

    /**
     * Picks the newest release for a SoundCloud artist profile: either an
     * album/EP/single set or a standalone track, whichever has the later
     * release date (preferring an album/EP on same-day ties).
     */
    internal fun latestReleaseShelfItem(
        tracks: List<SoundCloudTrack>,
        playlists: List<SoundCloudPlaylist>,
    ): ShelfItem? {
        val albums = playlists.filter { it.isAlbum }
        val newestAlbum = albums.maxByOrNull { it.releaseDate.isoDateOrNull() ?: it.createdAt.isoDateOrNull().orEmpty() }
            ?: albums.firstOrNull()
        val newestTrack = tracks.maxByOrNull { it.releaseDate.isoDateOrNull() ?: it.createdAt.isoDateOrNull().orEmpty() }
            ?: tracks.firstOrNull()

        val albumDate = newestAlbum?.let { it.releaseDate.isoDateOrNull() ?: it.createdAt.isoDateOrNull() }
        val trackDate = newestTrack?.let { it.releaseDate.isoDateOrNull() ?: it.createdAt.isoDateOrNull() }

        val pickAlbum = when {
            newestAlbum == null -> false
            newestTrack == null -> true
            albumDate != null && trackDate != null -> albumDate >= trackDate
            albumDate != null -> true
            trackDate != null -> false
            else -> true
        }

        return if (pickAlbum && newestAlbum != null) {
            val year = albumDate?.take(4)
            val kindLabel = when (newestAlbum.setType) {
                "ep" -> "EP"
                "single" -> "Single"
                else -> "Album"
            }
            ShelfItem(
                title = newestAlbum.title,
                subtitle = listOfNotNull(kindLabel, year).joinToString(" • "),
                thumbnailUrl = newestAlbum.artworkUrl,
                videoId = null,
                browseId = SOUNDCLOUD_PLAYLIST_PREFIX + newestAlbum.id,
            )
        } else {
            newestTrack?.let { track ->
                val year = trackDate?.take(4)
                val song = track.toSong()
                ShelfItem(
                    title = song.title,
                    subtitle = listOfNotNull("Single", year).joinToString(" • "),
                    thumbnailUrl = song.thumbnailUrl,
                    videoId = song.videoId,
                    browseId = null,
                    isPreview = track.snipped,
                    artist = song.artist.takeIf { it.isNotBlank() },
                )
            }
        }
    }
}
