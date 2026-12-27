package com.music.bitchord.data.soundcloud

import com.music.bitchord.data.LikeState
import com.music.bitchord.data.SongInfo
import com.music.bitchord.data.SongCredit
import com.music.bitchord.data.compactCount
import com.music.bitchord.ui.screens.formatSoundCloudLicense
import com.music.bitchord.data.model.BrowseType
import com.music.bitchord.data.model.HomeChip
import com.music.bitchord.data.model.HomeFeed
import com.music.bitchord.data.model.HomeShelf
import com.music.bitchord.data.model.KeyedMix
import com.music.bitchord.data.model.LibraryPage
import com.music.bitchord.data.model.LikeStatus
import com.music.bitchord.data.model.MoodGenre
import com.music.bitchord.data.model.MoodGenreSection
import com.music.bitchord.data.model.SearchFilter
import com.music.bitchord.data.model.ShelfItem
import com.music.bitchord.data.model.ShelfLayout
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.model.UserPlaylist
import com.music.bitchord.data.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

const val SOUNDCLOUD_STATION_PREFIX = "bitchord:sc:station:"

/**
 * SoundCloud repository paralleling [com.music.bitchord.data.YtMusicRepository].
 *
 * Manages SoundCloud session state (profile, liked tracks/playlists, reposts,
 * following users, owned playlists), rich Home/Explore/Radio/Library feeds,
 * and authenticated write actions with optimistic updates.
 */
object SoundCloudRepository {

    data class GenreSpec(
        val id: String,
        val title: String,
        val genreUrn: String,
        val kind: String = "top",
        val color: Long,
        val searchTerm: String = title,
    )

    val HOME_CHIPS: List<HomeChip> = listOf(
        HomeChip("Following", "following"),
        HomeChip("New & Hot", "trending"),
        HomeChip("Electronic", "soundcloud:genres:electronic"),
        HomeChip("Hip-Hop & Rap", "soundcloud:genres:hiphoprap"),
        HomeChip("Pop", "soundcloud:genres:pop"),
        HomeChip("R&B & Soul", "soundcloud:genres:rbsoul"),
        HomeChip("House", "soundcloud:genres:house"),
        HomeChip("Trap", "soundcloud:genres:trap"),
        HomeChip("Ambient", "soundcloud:genres:ambient"),
        HomeChip("Indie", "soundcloud:genres:indie"),
        HomeChip("Rock", "soundcloud:genres:rock"),
        HomeChip("Techno", "soundcloud:genres:techno"),
        HomeChip("Drum & Bass", "soundcloud:genres:drumbass"),
        HomeChip("Latin", "soundcloud:genres:latin"),
        HomeChip("Jazz & Blues", "soundcloud:genres:jazzblues"),
    )

    val CHART_SPECS: List<GenreSpec> = listOf(
        GenreSpec("chart_top_all", "Top 50 · All Music", "soundcloud:genres:all-music", "top", 0xFFFF5500, "top hits"),
        GenreSpec("chart_trending_all", "New & Hot · All Music", "soundcloud:genres:all-music", "trending", 0xFFE64A19, "trending"),
        GenreSpec("chart_top_electronic", "Top 50 · Electronic", "soundcloud:genres:electronic", "top", 0xFF00897B, "electronic"),
        GenreSpec("chart_top_hiphop", "Top 50 · Hip-Hop & Rap", "soundcloud:genres:hiphoprap", "top", 0xFF6A1B9A, "hip hop"),
        GenreSpec("chart_top_pop", "Top 50 · Pop", "soundcloud:genres:pop", "top", 0xFFD81B60, "pop"),
        GenreSpec("chart_top_rb", "Top 50 · R&B & Soul", "soundcloud:genres:rbsoul", "top", 0xFF3949AB, "r&b soul"),
    )

    val GENRE_SPECS: List<GenreSpec> = listOf(
        GenreSpec("electronic", "Electronic", "soundcloud:genres:electronic", "top", 0xFF00838F),
        GenreSpec("hiphoprap", "Hip-Hop & Rap", "soundcloud:genres:hiphoprap", "top", 0xFF5E35B1),
        GenreSpec("pop", "Pop", "soundcloud:genres:pop", "top", 0xFFC2185B),
        GenreSpec("rbsoul", "R&B & Soul", "soundcloud:genres:rbsoul", "top", 0xFF283593),
        GenreSpec("house", "House", "soundcloud:genres:house", "top", 0xFFEF6C00),
        GenreSpec("deephouse", "Deep House", "soundcloud:genres:deephouse", "top", 0xFF00695C),
        GenreSpec("techno", "Techno", "soundcloud:genres:techno", "top", 0xFF37474F),
        GenreSpec("trap", "Trap", "soundcloud:genres:trap", "top", 0xFFAD1457),
        GenreSpec("danceedm", "Dance & EDM", "soundcloud:genres:danceedm", "top", 0xFF0277BD),
        GenreSpec("drumbass", "Drum & Bass", "soundcloud:genres:drumbass", "top", 0xFF4527A0),
        GenreSpec("dubstep", "Dubstep", "soundcloud:genres:dubstep", "top", 0xFF2E7D32),
        GenreSpec("trance", "Trance", "soundcloud:genres:trance", "top", 0xFF1565C0),
        GenreSpec("ambient", "Ambient", "soundcloud:genres:ambient", "top", 0xFF4E342E),
        GenreSpec("triphop", "Trip-Hop & Lo-Fi", "soundcloud:genres:triphop", "top", 0xFF5D4037, "lofi chill"),
        GenreSpec("indie", "Indie", "soundcloud:genres:indie", "top", 0xFF00796B),
        GenreSpec("rock", "Rock", "soundcloud:genres:rock", "top", 0xFFB71C1C),
        GenreSpec("alternativerock", "Alternative", "soundcloud:genres:alternativerock", "top", 0xFF880E4F),
        GenreSpec("metal", "Metal", "soundcloud:genres:metal", "top", 0xFF212121),
        GenreSpec("latin", "Latin", "soundcloud:genres:latin", "top", 0xFFD84315),
        GenreSpec("reggaeton", "Reggaeton", "soundcloud:genres:reggaeton", "top", 0xFFE65100),
        GenreSpec("dancehall", "Dancehall", "soundcloud:genres:dancehall", "top", 0xFFF57F17),
        GenreSpec("reggae", "Reggae", "soundcloud:genres:reggae", "top", 0xFF558B2F),
        GenreSpec("disco", "Disco & Funk", "soundcloud:genres:disco", "top", 0xFF9C27B0),
        GenreSpec("jazzblues", "Jazz & Blues", "soundcloud:genres:jazzblues", "top", 0xFF455A64),
        GenreSpec("folk", "Folk & Singer-Songwriter", "soundcloud:genres:folk", "top", 0xFF6D4C41, "acoustic folk"),
        GenreSpec("country", "Country", "soundcloud:genres:country", "top", 0xFF8D6E63),
        GenreSpec("classical", "Classical", "soundcloud:genres:classical", "top", 0xFF546E7A),
        GenreSpec("piano", "Piano", "soundcloud:genres:piano", "top", 0xFF3E2723),
        GenreSpec("soundtrack", "Soundtrack", "soundcloud:genres:soundtrack", "top", 0xFF1A237E),
        GenreSpec("world", "World", "soundcloud:genres:world", "top", 0xFF00897B),
    )

    private val genreById: Map<String, GenreSpec> = (CHART_SPECS + GENRE_SPECS).associateBy { it.id }

    private val _me = MutableStateFlow<SoundCloudUser?>(null)
    val me: StateFlow<SoundCloudUser?> = _me.asStateFlow()

    private val _likedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val likedTrackIds: StateFlow<Set<String>> = _likedTrackIds.asStateFlow()

    private val _repostedTrackIds = MutableStateFlow<Set<String>>(emptySet())
    val repostedTrackIds: StateFlow<Set<String>> = _repostedTrackIds.asStateFlow()

    private val _likedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    val likedPlaylistIds: StateFlow<Set<String>> = _likedPlaylistIds.asStateFlow()

    private val _followingIds = MutableStateFlow<Set<String>>(emptySet())
    val followingIds: StateFlow<Set<String>> = _followingIds.asStateFlow()

    private val _ownedPlaylists = MutableStateFlow<List<UserPlaylist>>(emptyList())
    val ownedPlaylists: StateFlow<List<UserPlaylist>> = _ownedPlaylists.asStateFlow()

    private val _ownedPlaylistIds = MutableStateFlow<Set<String>>(emptySet())
    val ownedPlaylistIds: StateFlow<Set<String>> = _ownedPlaylistIds.asStateFlow()

    private val _sessionExpired = MutableStateFlow(false)
    val sessionExpired: StateFlow<Boolean> = _sessionExpired.asStateFlow()

    private val _pendingChallengeUrl = MutableStateFlow<String?>(null)
    val pendingChallengeUrl: StateFlow<String?> = _pendingChallengeUrl.asStateFlow()

    fun clearPendingChallenge() {
        _pendingChallengeUrl.value = null
    }

    private fun recordChallengeIfPresent(error: Throwable) {
        if (error is SoundCloudChallengeException && !error.challengeUrl.isNullOrBlank()) {
            _pendingChallengeUrl.value = error.challengeUrl
        }
    }

    @Volatile
    var onAuthExpired: (() -> Unit)? = null

    fun clearSessionExpiredFlag() {
        _sessionExpired.value = false
    }

    private val syncMutex = Mutex()
    @Volatile
    private var syncedToken: String? = null

    fun isSignedIn(): Boolean = AppSettings.soundCloudOAuthToken.value.trim().isNotEmpty()

    fun isTrackLiked(trackId: String): Boolean =
        (SoundCloudService.extractTrackId(trackId) ?: trackId) in _likedTrackIds.value
    fun isTrackReposted(trackId: String): Boolean =
        (SoundCloudService.extractTrackId(trackId) ?: trackId) in _repostedTrackIds.value
    fun isPlaylistLiked(playlistId: String): Boolean =
        playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX) in _likedPlaylistIds.value
    fun isFollowing(userId: String): Boolean =
        userId.removePrefix(SOUNDCLOUD_ARTIST_PREFIX) in _followingIds.value
    fun isOwnedPlaylist(playlistId: String): Boolean =
        playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX) in _ownedPlaylistIds.value

    fun recordLikedTrackIds(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val normalized = ids.mapNotNull { SoundCloudService.extractTrackId(it) ?: it.trim().takeIf(String::isNotEmpty) }
        if (normalized.isEmpty()) return
        _likedTrackIds.value = _likedTrackIds.value + normalized
        LikeState.seedLiked(
            normalized.mapTo(HashSet(normalized.size)) {
                com.music.bitchord.data.sources.SourceRegistry.trackKey(
                    com.music.bitchord.data.sources.SourceRegistry.SOUNDCLOUD_CONFIG_ID,
                    it,
                )
            },
        )
    }

    fun recordRepostedTrackIds(ids: Collection<String>) {
        if (ids.isEmpty()) return
        val normalized = ids.mapNotNull { SoundCloudService.extractTrackId(it) ?: it.trim().takeIf(String::isNotEmpty) }
        if (normalized.isEmpty()) return
        _repostedTrackIds.value = _repostedTrackIds.value + normalized
    }

    suspend fun refreshTrackReactions() {
        val token = AppSettings.soundCloudOAuthToken.value.trim()
        if (token.isEmpty()) return
        coroutineScope {
            val likesDef = async { runCatching { SoundCloudService.myLikedTrackIds() }.getOrNull() }
            val repostsDef = async { runCatching { SoundCloudService.myRepostedTrackIds() }.getOrNull() }
            likesDef.await()?.let { likes ->
                _likedTrackIds.value = likes
                LikeState.seedLiked(
                    likes.mapTo(HashSet(likes.size)) {
                        com.music.bitchord.data.sources.SourceRegistry.trackKey(
                            com.music.bitchord.data.sources.SourceRegistry.SOUNDCLOUD_CONFIG_ID,
                            it,
                        )
                    },
                )
            }
            repostsDef.await()?.let { reposts ->
                _repostedTrackIds.value = reposts
            }
        }
    }

    suspend fun syncSessionState(force: Boolean = false) {
        val initialToken = AppSettings.soundCloudOAuthToken.value.trim()
        if (initialToken.isEmpty()) {
            clearSessionState()
            return
        }
        if (!force && syncedToken == initialToken && _me.value != null) return
        syncMutex.withLock {
            val token = AppSettings.soundCloudOAuthToken.value.trim()
            if (token.isEmpty()) {
                clearSessionState()
                return
            }
            if (!force && syncedToken == token && _me.value != null) return
            try {
                val user = SoundCloudService.me()
                val activeToken = AppSettings.soundCloudOAuthToken.value.trim().ifEmpty { token }
                _sessionExpired.value = false
                _me.value = user
                coroutineScope {
                    val likesDef = async { runCatching { SoundCloudService.myLikedTrackIds() }.getOrNull() }
                    val plLikesDef = async { runCatching { SoundCloudService.myLikedPlaylistIds() }.getOrNull() }
                    val repostsDef = async { runCatching { SoundCloudService.myRepostedTrackIds() }.getOrNull() }
                    val followingDef = async { runCatching { SoundCloudService.myFollowingIds(user.id) }.getOrNull() }
                    val ownedDef = async { runCatching { SoundCloudService.myCreatedPlaylists(user.id) }.getOrNull() }

                    likesDef.await()?.let { likes ->
                        _likedTrackIds.value = likes
                        LikeState.seedLiked(
                            likes.mapTo(HashSet(likes.size)) {
                                com.music.bitchord.data.sources.SourceRegistry.trackKey(
                                    com.music.bitchord.data.sources.SourceRegistry.SOUNDCLOUD_CONFIG_ID,
                                    it,
                                )
                            },
                        )
                    }
                    plLikesDef.await()?.let { _likedPlaylistIds.value = it }
                    repostsDef.await()?.let { _repostedTrackIds.value = it }
                    followingDef.await()?.let { _followingIds.value = it }
                    ownedDef.await()?.let { owned ->
                        _ownedPlaylistIds.value = owned.mapTo(HashSet()) { it.id }
                        _ownedPlaylists.value = owned.map { it.toUserPlaylist() }
                    }
                }
                // Only mark fully synced after likes/playlists/following complete so a
                // coroutine cancellation mid-sync causes the replacement call to finish them.
                syncedToken = activeToken
            } catch (e: CancellationException) {
                throw e
            } catch (_: SoundCloudAuthException) {
                // Keep the saved token and session state until the user explicitly disconnects.
                _sessionExpired.value = true
                runCatching { onAuthExpired?.invoke() }
            } catch (_: Exception) {
                // Keep existing state on transient errors; auth errors surface on explicit user action.
            }
        }
    }

    fun clearSessionState() {
        syncedToken = null
        _sessionExpired.value = false
        _pendingChallengeUrl.value = null
        _me.value = null
        _likedTrackIds.value = emptySet()
        _repostedTrackIds.value = emptySet()
        _likedPlaylistIds.value = emptySet()
        _followingIds.value = emptySet()
        _ownedPlaylists.value = emptyList()
        _ownedPlaylistIds.value = emptySet()
    }

    fun updateMe(user: SoundCloudUser) {
        _me.value = user
    }

    private suspend fun requireMeId(): String {
        val current = _me.value
        if (current != null) return current.id
        val user = SoundCloudService.me()
        _me.value = user
        return user.id
    }

    // ---- Write Actions ----

    suspend fun setTrackLike(trackIdOrVideoId: String, liked: Boolean): Result<Unit> = runCatching {
        val trackId = SoundCloudService.extractTrackId(trackIdOrVideoId) ?: trackIdOrVideoId
        val meId = requireMeId()
        val prev = _likedTrackIds.value
        _likedTrackIds.value = if (liked) prev + trackId else prev - trackId
        val videoId = com.music.bitchord.data.sources.SourceRegistry.trackKey(
            com.music.bitchord.data.sources.SourceRegistry.SOUNDCLOUD_CONFIG_ID,
            trackId,
        )
        LikeState.set(videoId, if (liked) LikeStatus.LIKE else LikeStatus.INDIFFERENT)
        try {
            SoundCloudService.setTrackLike(meId, trackId, liked)
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            _likedTrackIds.value = prev
            LikeState.set(videoId, if (trackId in prev) LikeStatus.LIKE else LikeStatus.INDIFFERENT)
            com.music.bitchord.data.TrackLog.w("BitChord", "SoundCloud setTrackLike failed: ${e.message}")
            throw e
        }
    }

    suspend fun setTrackRepost(trackIdOrVideoId: String, reposted: Boolean): Result<Unit> = runCatching {
        val trackId = SoundCloudService.extractTrackId(trackIdOrVideoId) ?: trackIdOrVideoId
        val meId = requireMeId()
        val prev = _repostedTrackIds.value
        _repostedTrackIds.value = if (reposted) prev + trackId else prev - trackId
        try {
            SoundCloudService.setTrackRepost(meId, trackId, reposted)
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            _repostedTrackIds.value = prev
            com.music.bitchord.data.TrackLog.w("BitChord", "SoundCloud setTrackRepost failed: ${e.message}")
            throw e
        }
    }

    suspend fun setPlaylistLike(playlistId: String, liked: Boolean): Result<Unit> = runCatching {
        val meId = requireMeId()
        val prev = _likedPlaylistIds.value
        _likedPlaylistIds.value = if (liked) prev + playlistId else prev - playlistId
        try {
            SoundCloudService.setPlaylistLike(meId, playlistId, liked)
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            _likedPlaylistIds.value = prev
            com.music.bitchord.data.TrackLog.w("BitChord", "SoundCloud setPlaylistLike failed: ${e.message}")
            throw e
        }
    }

    suspend fun setFollowUser(userId: String, follow: Boolean): Result<Unit> = runCatching {
        requireMeId()
        val prev = _followingIds.value
        _followingIds.value = if (follow) prev + userId else prev - userId
        try {
            SoundCloudService.setFollowUser(userId, follow)
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            _followingIds.value = prev
            throw e
        }
    }

    suspend fun refreshOwnedPlaylists(): List<UserPlaylist> {
        val meId = requireMeId()
        val owned = SoundCloudService.myCreatedPlaylists(meId)
        _ownedPlaylistIds.value = owned.mapTo(HashSet()) { it.id }
        val mapped = owned.map { it.toUserPlaylist() }
        _ownedPlaylists.value = mapped
        return mapped
    }

    suspend fun createPlaylist(
        title: String,
        isPublic: Boolean,
        songs: List<Song> = emptyList(),
    ): Result<UserPlaylist> = runCatching {
        val trackIds = songs.mapNotNull { SoundCloudService.extractTrackId(it.videoId) }
        val created = try {
            SoundCloudService.createPlaylist(title, isPublic, trackIds)
                ?: error("Could not create SoundCloud playlist")
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            throw e
        }
        val up = created.toUserPlaylist()
        _ownedPlaylistIds.value = _ownedPlaylistIds.value + created.id
        _ownedPlaylists.value = listOf(up) + _ownedPlaylists.value.filterNot {
            it.playlistId == SOUNDCLOUD_PLAYLIST_PREFIX + created.id || it.playlistId == created.id
        }
        up
    }

    suspend fun addSongsToPlaylist(playlistId: String, songs: List<Song>): Result<Pair<Int, Int>> = runCatching {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        val addIds = songs.mapNotNull { SoundCloudService.extractTrackId(it.videoId) }
        if (addIds.isEmpty()) {
            throw IllegalArgumentException("Only SoundCloud tracks can be added to a SoundCloud playlist")
        }
        val existingIds = SoundCloudService.playlistTrackIds(rawId)
        val existingSet = existingIds.toHashSet()
        val toAdd = addIds.filterNot { it in existingSet }
        val already = addIds.size - toAdd.size
        if (toAdd.isNotEmpty()) {
            try {
                SoundCloudService.updatePlaylistTracks(rawId, existingIds + toAdd)
            } catch (e: Exception) {
                recordChallengeIfPresent(e)
                throw e
            }
        }
        toAdd.size to already
    }

    suspend fun removeTrackFromPlaylist(playlistId: String, trackIdOrVideoId: String): Result<Unit> = runCatching {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        val trackId = SoundCloudService.extractTrackId(trackIdOrVideoId) ?: trackIdOrVideoId
        try {
            val existingIds = SoundCloudService.playlistTrackIds(rawId)
            val remaining = existingIds.filterNot { it == trackId }
            SoundCloudService.updatePlaylistTracks(rawId, remaining)
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            throw e
        }
    }

    suspend fun reorderPlaylist(playlistId: String, orderedTrackIds: List<String>): Result<Unit> = runCatching {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        try {
            SoundCloudService.updatePlaylistTracks(rawId, orderedTrackIds)
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            throw e
        }
    }

    suspend fun renamePlaylist(playlistId: String, title: String, isPublic: Boolean? = null): Result<Unit> = runCatching {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        try {
            SoundCloudService.renamePlaylist(rawId, title, isPublic)
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            throw e
        }
        _ownedPlaylists.value = _ownedPlaylists.value.map {
            if (it.playlistId == SOUNDCLOUD_PLAYLIST_PREFIX + rawId || it.playlistId == rawId) {
                it.copy(title = title, isPublic = isPublic ?: it.isPublic)
            } else {
                it
            }
        }
    }

    suspend fun deletePlaylist(playlistId: String): Result<Unit> = runCatching {
        val rawId = playlistId.removePrefix(SOUNDCLOUD_PLAYLIST_PREFIX)
        try {
            SoundCloudService.deletePlaylist(rawId)
        } catch (e: Exception) {
            recordChallengeIfPresent(e)
            throw e
        }
        _ownedPlaylistIds.value = _ownedPlaylistIds.value - rawId
        _ownedPlaylists.value = _ownedPlaylists.value.filterNot {
            it.playlistId == SOUNDCLOUD_PLAYLIST_PREFIX + rawId || it.playlistId == rawId
        }
    }

    // ---- Feeds: Home, Explore, Radio/Mixes, Library ----

    suspend fun homeFeed(chipParams: String? = null): Result<HomeFeed> = runCatching {
        val signedIn = isSignedIn()
        if (signedIn && _me.value == null) {
            runCatching { syncSessionState() }
        }
        when (chipParams) {
            "following" -> {
                if (!signedIn) {
                    return@runCatching HomeFeed(shelves = emptyList(), continuation = null, chips = HOME_CHIPS)
                }
                val stream = SoundCloudService.streamFeed(limit = 40)
                val visibleTracks = SoundCloudService.filterVisibleTracks(stream.tracks)
                val shelves = buildList {
                    if (visibleTracks.isNotEmpty()) {
                        add(HomeShelf(title = "Following Stream", items = visibleTracks.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
                    }
                    if (stream.playlists.isNotEmpty()) {
                        add(HomeShelf(title = "New Playlists & Albums from Following", items = stream.playlists.map { it.toShelfItem() }, layout = ShelfLayout.CARDS))
                    }
                }
                HomeFeed(shelves = shelves, continuation = stream.nextHref, chips = HOME_CHIPS)
            }
            "trending" -> coroutineScope {
                val hotAllDef = async { runCatching { SoundCloudService.chartsPage("trending", "soundcloud:genres:all-music", 24, 0) }.getOrNull() }
                val hotElecDef = async { runCatching { SoundCloudService.charts("trending", "soundcloud:genres:electronic", 20) }.getOrDefault(emptyList()) }
                val hotHipHopDef = async { runCatching { SoundCloudService.charts("trending", "soundcloud:genres:hiphoprap", 20) }.getOrDefault(emptyList()) }
                val hotPopDef = async { runCatching { SoundCloudService.charts("trending", "soundcloud:genres:pop", 20) }.getOrDefault(emptyList()) }
                val hotAll = hotAllDef.await()
                val shelves = buildList {
                    SoundCloudService.filterVisibleTracks(hotAll?.tracks.orEmpty()).takeIf { it.isNotEmpty() }?.let {
                        add(HomeShelf(title = "New & Hot · All Music", items = it.map { t -> t.toShelfItem() }, layout = ShelfLayout.LIST))
                    }
                    SoundCloudService.filterVisibleTracks(hotElecDef.await()).takeIf { it.isNotEmpty() }?.let {
                        add(HomeShelf(title = "New & Hot · Electronic", items = it.map { t -> t.toShelfItem() }, layout = ShelfLayout.LIST))
                    }
                    SoundCloudService.filterVisibleTracks(hotHipHopDef.await()).takeIf { it.isNotEmpty() }?.let {
                        add(HomeShelf(title = "New & Hot · Hip-Hop & Rap", items = it.map { t -> t.toShelfItem() }, layout = ShelfLayout.LIST))
                    }
                    SoundCloudService.filterVisibleTracks(hotPopDef.await()).takeIf { it.isNotEmpty() }?.let {
                        add(HomeShelf(title = "New & Hot · Pop", items = it.map { t -> t.toShelfItem() }, layout = ShelfLayout.LIST))
                    }
                }
                val cont = hotAll?.nextOffset?.let { "sc:chip:trending:$it" }
                HomeFeed(shelves = shelves, continuation = cont, chips = HOME_CHIPS)
            }
            null -> coroutineScope {
                val streamDef = async {
                    if (signedIn) runCatching { SoundCloudService.streamFeed(limit = 24) }.getOrNull() else null
                }
                val historyDef = async {
                    if (signedIn) runCatching { SoundCloudService.playHistory(limit = 20) }.getOrDefault(emptyList()) else emptyList()
                }
                val trendingDef = async {
                    runCatching { SoundCloudService.charts("trending", "soundcloud:genres:all-music", 24) }.getOrDefault(emptyList())
                }
                val topDef = async {
                    runCatching { SoundCloudService.charts("top", "soundcloud:genres:all-music", 24) }.getOrDefault(emptyList())
                }
                val selectionsDef = async {
                    runCatching { SoundCloudService.selections(limit = 15) }.getOrDefault(emptyList())
                }
                val relatedDef = async {
                    val seedId = _likedTrackIds.value.firstOrNull()
                    if (signedIn && seedId != null) {
                        val seedTitle = SoundCloudService.cachedTrack(seedId)?.title
                            ?: runCatching { SoundCloudService.trackDetails(seedId)?.title }.getOrNull()
                        val related = runCatching { SoundCloudService.relatedTracks(seedId, limit = 16) }.getOrDefault(emptyList())
                        seedTitle to SoundCloudService.filterVisibleTracks(related)
                    } else null to emptyList()
                }

                val stream = streamDef.await()
                val streamTracks = SoundCloudService.filterVisibleTracks(stream?.tracks.orEmpty())
                val history = historyDef.await()
                val trending = SoundCloudService.filterVisibleTracks(trendingDef.await())
                val top = SoundCloudService.filterVisibleTracks(topDef.await())
                val selections = selectionsDef.await()
                val (seedTitle, related) = relatedDef.await()

                val shelves = buildList {
                    if (streamTracks.isNotEmpty()) {
                        add(
                            HomeShelf(
                                title = "Following Stream",
                                items = streamTracks.map { it.toShelfItem() },
                                layout = ShelfLayout.LIST,
                            ),
                        )
                    }
                    if (history.isNotEmpty()) {
                        add(
                            HomeShelf(
                                title = "Listen again",
                                items = history.map { it.toShelfItem() },
                                layout = ShelfLayout.LIST,
                            ),
                        )
                    }
                    if (trending.isNotEmpty()) {
                        add(
                            HomeShelf(
                                title = "New & Hot",
                                items = trending.map { it.toShelfItem() },
                                layout = ShelfLayout.LIST,
                            ),
                        )
                    }
                    if (related.isNotEmpty()) {
                        add(
                            HomeShelf(
                                title = if (!seedTitle.isNullOrBlank()) "Similar to $seedTitle" else "Recommended for you",
                                items = related.map { it.toShelfItem() },
                                layout = ShelfLayout.LIST,
                            ),
                        )
                    }
                    if (top.isNotEmpty()) {
                        add(
                            HomeShelf(
                                title = "Top 50 Charts",
                                items = top.map { it.toShelfItem() },
                                layout = ShelfLayout.LIST,
                            ),
                        )
                    }
                    if (stream != null && stream.playlists.isNotEmpty()) {
                        add(
                            HomeShelf(
                                title = "Playlists from Following",
                                items = stream.playlists.map { it.toShelfItem() },
                                layout = ShelfLayout.CARDS,
                            ),
                        )
                    }
                    selections.forEach { sel ->
                        add(
                            HomeShelf(
                                title = sel.title,
                                subtitle = sel.description.orEmpty(),
                                items = sel.playlists.map { it.toShelfItem() },
                                layout = ShelfLayout.CARDS,
                            ),
                        )
                    }
                }
                HomeFeed(shelves = shelves, continuation = stream?.nextHref, chips = HOME_CHIPS)
            }
            else -> coroutineScope {
                val chipTitle = HOME_CHIPS.firstOrNull { it.params == chipParams }?.title ?: "SoundCloud"
                val topDef = async { runCatching { SoundCloudService.chartsPage("top", chipParams, 24, 0) }.getOrNull() }
                val hotDef = async { runCatching { SoundCloudService.charts("trending", chipParams, 24) }.getOrDefault(emptyList()) }
                val playlistsDef = async {
                    runCatching { SoundCloudService.searchPaged(chipTitle, SearchFilter.PLAYLISTS, limit = 16).playlists }.getOrDefault(emptyList())
                }
                val topPage = topDef.await()
                val shelves = buildList {
                    SoundCloudService.filterVisibleTracks(topPage?.tracks.orEmpty()).takeIf { it.isNotEmpty() }?.let {
                        add(HomeShelf(title = "Top 50 · $chipTitle", items = it.map { t -> t.toShelfItem() }, layout = ShelfLayout.LIST))
                    }
                    SoundCloudService.filterVisibleTracks(hotDef.await()).takeIf { it.isNotEmpty() }?.let {
                        add(HomeShelf(title = "New & Hot · $chipTitle", items = it.map { t -> t.toShelfItem() }, layout = ShelfLayout.LIST))
                    }
                    playlistsDef.await().takeIf { it.isNotEmpty() }?.let {
                        add(HomeShelf(title = "$chipTitle Playlists", items = it.map { p -> p.toShelfItem() }, layout = ShelfLayout.CARDS))
                    }
                }
                val cont = topPage?.nextOffset?.let { "sc:chip:genre:$chipParams:$it" }
                HomeFeed(shelves = shelves, continuation = cont, chips = HOME_CHIPS)
            }
        }
    }

    suspend fun loadMoreHome(continuation: String): Result<HomeFeed> = runCatching {
        if (!isSignedIn() || continuation.isBlank()) {
            return@runCatching HomeFeed(emptyList(), null)
        }
        val page = SoundCloudService.streamFeed(nextHref = continuation, limit = 30)
        val visibleTracks = SoundCloudService.filterVisibleTracks(page.tracks)
        val shelves = buildList {
            if (visibleTracks.isNotEmpty()) {
                add(HomeShelf(title = "More from Following", items = visibleTracks.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
            }
            if (page.playlists.isNotEmpty()) {
                add(HomeShelf(title = "More Playlists from Following", items = page.playlists.map { it.toShelfItem() }, layout = ShelfLayout.CARDS))
            }
        }
        HomeFeed(shelves = shelves, continuation = page.nextHref)
    }

    suspend fun loadMoreHomeChip(continuation: String): Result<HomeFeed> = runCatching {
        if (continuation.isBlank()) return@runCatching HomeFeed(emptyList(), null)
        if (continuation.startsWith("https://")) {
            return@runCatching loadMoreHome(continuation).getOrThrow()
        }
        if (continuation.startsWith("sc:chip:trending:")) {
            val offset = continuation.removePrefix("sc:chip:trending:").toIntOrNull() ?: return@runCatching HomeFeed(emptyList(), null)
            val page = SoundCloudService.chartsPage("trending", "soundcloud:genres:all-music", 24, offset)
            val visibleTracks = SoundCloudService.filterVisibleTracks(page.tracks)
            val shelves = if (visibleTracks.isNotEmpty()) {
                listOf(HomeShelf(title = "More New & Hot ($offset+)", items = visibleTracks.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
            } else emptyList()
            val next = page.nextOffset?.takeIf { page.tracks.isNotEmpty() }?.let { "sc:chip:trending:$it" }
            return@runCatching HomeFeed(shelves = shelves, continuation = next)
        }
        if (continuation.startsWith("sc:chip:genre:")) {
            val rest = continuation.removePrefix("sc:chip:genre:")
            val lastColon = rest.lastIndexOf(':')
            if (lastColon <= 0) return@runCatching HomeFeed(emptyList(), null)
            val urn = rest.substring(0, lastColon)
            val offset = rest.substring(lastColon + 1).toIntOrNull() ?: return@runCatching HomeFeed(emptyList(), null)
            val chipTitle = HOME_CHIPS.firstOrNull { it.params == urn }?.title ?: "Charts"
            val page = SoundCloudService.chartsPage("top", urn, 24, offset)
            val visibleTracks = SoundCloudService.filterVisibleTracks(page.tracks)
            val shelves = if (visibleTracks.isNotEmpty()) {
                listOf(HomeShelf(title = "More $chipTitle ($offset+)", items = visibleTracks.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
            } else emptyList()
            val next = page.nextOffset?.takeIf { page.tracks.isNotEmpty() }?.let { "sc:chip:genre:$urn:$it" }
            return@runCatching HomeFeed(shelves = shelves, continuation = next)
        }
        HomeFeed(emptyList(), null)
    }

    fun exploreSections(): List<MoodGenreSection> = listOf(
        MoodGenreSection(
            title = "Charts",
            items = CHART_SPECS.map { spec ->
                MoodGenre(
                    title = spec.title,
                    browseId = SOUNDCLOUD_GENRE_PREFIX + spec.id,
                    params = spec.genreUrn,
                    stripeColor = spec.color,
                )
            },
        ),
        MoodGenreSection(
            title = "Genres & Moods",
            items = GENRE_SPECS.map { spec ->
                MoodGenre(
                    title = spec.title,
                    browseId = SOUNDCLOUD_GENRE_PREFIX + spec.id,
                    params = spec.genreUrn,
                    stripeColor = spec.color,
                )
            },
        ),
    )

    suspend fun genreArtwork(genre: MoodGenre): String? {
        val spec = genreById[genre.browseId.removePrefix(SOUNDCLOUD_GENRE_PREFIX)] ?: return null
        val tracks = runCatching { SoundCloudService.charts(spec.kind, spec.genreUrn, limit = 5) }.getOrNull().orEmpty()
        return tracks.firstNotNullOfOrNull { it.artworkUrl }
    }

    suspend fun genreShelvesPage(genre: MoodGenre): Result<Pair<List<HomeShelf>, String?>> = runCatching {
        val id = genre.browseId.removePrefix(SOUNDCLOUD_GENRE_PREFIX)
        val spec = genreById[id]
        val genreUrn = spec?.genreUrn ?: genre.params ?: "soundcloud:genres:all-music"
        val primaryKind = if (spec?.kind == "trending") "trending" else "top"
        val searchTerm = spec?.searchTerm ?: genre.title
        coroutineScope {
            val topDef = async { runCatching { SoundCloudService.chartsPage("top", genreUrn, limit = 30, offset = 0) }.getOrNull() }
            val hotDef = async { runCatching { SoundCloudService.chartsPage("trending", genreUrn, limit = 30, offset = 0) }.getOrNull() }
            val playlistsDef = async {
                runCatching { SoundCloudService.searchPaged(searchTerm, SearchFilter.PLAYLISTS, limit = 18).playlists }.getOrDefault(emptyList())
            }
            val topPage = topDef.await()
            val hotPage = hotDef.await()
            val top = SoundCloudService.filterVisibleTracks(topPage?.tracks.orEmpty())
            val hot = SoundCloudService.filterVisibleTracks(hotPage?.tracks.orEmpty())
            val playlists = playlistsDef.await()
            val shelves = buildList {
                if (primaryKind == "trending") {
                    if (hot.isNotEmpty()) add(HomeShelf(title = "New & Hot", items = hot.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
                    if (top.isNotEmpty()) add(HomeShelf(title = "Top 50", items = top.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
                } else {
                    if (top.isNotEmpty()) add(HomeShelf(title = "Top 50", items = top.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
                    if (hot.isNotEmpty()) add(HomeShelf(title = "New & Hot", items = hot.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
                }
                if (playlists.isNotEmpty()) {
                    add(HomeShelf(title = "${genre.title} Playlists", items = playlists.map { it.toShelfItem() }, layout = ShelfLayout.CARDS))
                }
            }
            val primaryNext = if (primaryKind == "trending") hotPage?.nextOffset else topPage?.nextOffset
            val cont = primaryNext?.let { "sc:genre:$primaryKind:$genreUrn:$it" }
            shelves to cont
        }
    }

    suspend fun loadMoreGenreShelves(continuation: String): Result<Pair<List<HomeShelf>, String?>> = runCatching {
        if (!continuation.startsWith("sc:genre:")) return@runCatching emptyList<HomeShelf>() to null
        val rest = continuation.removePrefix("sc:genre:")
        val firstColon = rest.indexOf(':')
        val lastColon = rest.lastIndexOf(':')
        if (firstColon <= 0 || lastColon <= firstColon) return@runCatching emptyList<HomeShelf>() to null
        val kind = rest.substring(0, firstColon)
        val urn = rest.substring(firstColon + 1, lastColon)
        val offset = rest.substring(lastColon + 1).toIntOrNull() ?: return@runCatching emptyList<HomeShelf>() to null
        val page = SoundCloudService.chartsPage(kind = kind, genre = urn, limit = 30, offset = offset)
        val visibleTracks = SoundCloudService.filterVisibleTracks(page.tracks)
        val titlePrefix = if (kind == "trending") "More New & Hot" else "More Top Charts"
        val shelves = if (visibleTracks.isNotEmpty()) {
            listOf(HomeShelf(title = "$titlePrefix ($offset+)", items = visibleTracks.map { it.toShelfItem() }, layout = ShelfLayout.LIST))
        } else emptyList()
        val next = page.nextOffset?.takeIf { page.tracks.isNotEmpty() }?.let { "sc:genre:$kind:$urn:$it" }
        shelves to next
    }

    suspend fun genreShelves(genre: MoodGenre): Result<List<HomeShelf>> =
        genreShelvesPage(genre).map { it.first }

    suspend fun loadMoreDetailSongs(continuation: String): Result<Pair<List<Song>, String?>> = runCatching {
        if (!continuation.startsWith("sc:detail:")) return@runCatching emptyList<Song>() to null
        val rest = continuation.removePrefix("sc:detail:")
        val colon = rest.indexOf(':')
        if (colon <= 0) return@runCatching emptyList<Song>() to null
        val kind = rest.substring(0, colon)
        val cursor = rest.substring(colon + 1)
        val page = SoundCloudService.playlistPage(id = kind, cursor = cursor, limit = 50)
        val songs = page.playlist.tracks.map { it.toSong() }
        val next = page.nextHref?.takeIf { songs.isNotEmpty() }?.let { "sc:detail:$kind:$it" }
        songs to next
    }

    suspend fun mixesAndStations(): Result<List<KeyedMix>> = runCatching {
        val signedIn = isSignedIn()
        if (signedIn && _me.value == null) {
            runCatching { syncSessionState() }
        }
        coroutineScope {
            val trendingDef = async { runCatching { SoundCloudService.charts("trending", "soundcloud:genres:all-music", 10) }.getOrDefault(emptyList()) }
            val topDef = async { runCatching { SoundCloudService.charts("top", "soundcloud:genres:all-music", 10) }.getOrDefault(emptyList()) }
            val selectionsDef = async { runCatching { SoundCloudService.selections(limit = 12) }.getOrDefault(emptyList()) }
            val followingDef = async {
                val meId = _me.value?.id
                if (signedIn && meId != null) runCatching { SoundCloudService.myFollowingUsers(meId) }.getOrDefault(emptyList())
                else emptyList()
            }
            val historyDef = async {
                if (signedIn) runCatching { SoundCloudService.playHistory(limit = 10) }.getOrDefault(emptyList())
                else emptyList()
            }

            val trending = trendingDef.await()
            val top = topDef.await()
            val selections = selectionsDef.await()
            val following = followingDef.await()
            val history = historyDef.await()

            val mixes = mutableListOf<KeyedMix>()

            // Top Station tiles (matches MixesScreen's StationGrid!)
            val trendingArt = trending.firstOrNull()?.artworkUrl
            val topArt = top.firstOrNull()?.artworkUrl
            val historyArt = history.firstOrNull()?.artworkUrl ?: _me.value?.avatarUrl

            mixes += KeyedMix(
                item = ShelfItem(
                    title = "Daily Mix",
                    subtitle = "SoundCloud Station",
                    thumbnailUrl = selections.firstOrNull()?.playlists?.firstOrNull()?.artworkUrl ?: topArt,
                    videoId = null,
                    browseId = SOUNDCLOUD_STATION_PREFIX + "daily",
                ),
                englishTitle = "My Supermix",
            )
            mixes += KeyedMix(
                item = ShelfItem(
                    title = "Discovery",
                    subtitle = "Fresh tracks for you",
                    thumbnailUrl = trendingArt,
                    videoId = null,
                    browseId = SOUNDCLOUD_STATION_PREFIX + "discover",
                ),
                englishTitle = "Discover Mix",
            )
            mixes += KeyedMix(
                item = ShelfItem(
                    title = "New & Hot",
                    subtitle = "Rising uploads",
                    thumbnailUrl = trending.drop(1).firstOrNull()?.artworkUrl ?: trendingArt,
                    videoId = null,
                    browseId = SOUNDCLOUD_STATION_PREFIX + "trending",
                ),
                englishTitle = "New Release Mix",
            )
            mixes += KeyedMix(
                item = ShelfItem(
                    title = "Top 50 Radio",
                    subtitle = "SoundCloud Charts",
                    thumbnailUrl = top.drop(1).firstOrNull()?.artworkUrl ?: topArt,
                    videoId = null,
                    browseId = SOUNDCLOUD_STATION_PREFIX + "top",
                ),
                englishTitle = "Archive Mix",
            )
            if (signedIn) {
                mixes += KeyedMix(
                    item = ShelfItem(
                        title = "Recently Played",
                        subtitle = "Based on your history",
                        thumbnailUrl = historyArt,
                        videoId = null,
                        browseId = SOUNDCLOUD_STATION_PREFIX + "history",
                    ),
                    englishTitle = "Replay Mix",
                )
                mixes += KeyedMix(
                    item = ShelfItem(
                        title = "Liked Radio",
                        subtitle = "Based on your likes",
                        thumbnailUrl = _me.value?.avatarUrl ?: topArt,
                        videoId = null,
                        browseId = SOUNDCLOUD_STATION_PREFIX + "likes",
                    ),
                    englishTitle = "Liked Music",
                )
            }

            // Personalized "Your Mixes" carousel: artist stations from Following + featured playlists
            following.take(10).forEach { artist ->
                mixes += KeyedMix(
                    item = ShelfItem(
                        title = "${artist.name} Radio",
                        subtitle = artist.followersCount?.let { "${compactCount(it.toString())} followers" } ?: "Artist Station",
                        thumbnailUrl = artist.avatarUrl,
                        videoId = null,
                        browseId = SOUNDCLOUD_STATION_PREFIX + "artist:${artist.id}",
                    ),
                    englishTitle = "${artist.name} Radio",
                )
            }
            selections.firstOrNull()?.playlists?.take(8)?.forEach { pl ->
                mixes += KeyedMix(
                    item = pl.toShelfItem(),
                    englishTitle = pl.title,
                )
            }

            // Mood & Genre radio shelves
            val genreStations = listOf(
                "Electronic" to ("soundcloud:genres:electronic" to "Electronic Supermix"),
                "Hip-Hop" to ("soundcloud:genres:hiphoprap" to "Hip-Hop Supermix"),
                "Chill" to ("soundcloud:genres:ambient" to "Chill Supermix"),
                "Workout" to ("soundcloud:genres:danceedm" to "Workout Supermix"),
                "Focus" to ("soundcloud:genres:triphop" to "Focus Supermix"),
            )
            genreStations.forEachIndexed { idx, (label, pair) ->
                val (urn, keyTitle) = pair
                val art = selections.getOrNull(idx + 1)?.playlists?.firstOrNull()?.artworkUrl ?: topArt
                mixes += KeyedMix(
                    item = ShelfItem(
                        title = "$label Station",
                        subtitle = "Curated $label mix",
                        thumbnailUrl = art,
                        videoId = null,
                        browseId = SOUNDCLOUD_STATION_PREFIX + "genre:$urn",
                    ),
                    englishTitle = keyTitle,
                )
            }
            selections.drop(1).take(6).forEach { sel ->
                sel.playlists.forEachIndexed { i, pl ->
                    mixes += KeyedMix(
                        item = pl.toShelfItem(),
                        englishTitle = "${sel.title} Mix ${i + 1}",
                    )
                }
            }
            mixes
        }
    }

    suspend fun stationTracks(stationId: String): Pair<String, List<Song>> {
        return when {
            stationId == "daily" -> {
                val seedId = _likedTrackIds.value.firstOrNull()
                val tracks = if (seedId != null) {
                    SoundCloudService.relatedTracks(seedId, limit = 35)
                } else {
                    SoundCloudService.charts("top", "soundcloud:genres:all-music", limit = 35)
                }
                "Daily Mix" to SoundCloudService.filterVisibleTracks(tracks).map { it.toSong() }
            }
            stationId == "discover" -> {
                val tracks = SoundCloudService.charts("trending", "soundcloud:genres:all-music", limit = 35)
                "Discovery Station" to SoundCloudService.filterVisibleTracks(tracks).map { it.toSong() }
            }
            stationId == "trending" -> {
                val tracks = SoundCloudService.charts("trending", "soundcloud:genres:all-music", limit = 40)
                "New & Hot Radio" to SoundCloudService.filterVisibleTracks(tracks).map { it.toSong() }
            }
            stationId == "top" -> {
                val tracks = SoundCloudService.charts("top", "soundcloud:genres:all-music", limit = 50)
                "Top 50 Radio" to SoundCloudService.filterVisibleTracks(tracks).map { it.toSong() }
            }
            stationId == "history" -> {
                val history = SoundCloudService.playHistory(limit = 20)
                val seed = history.firstOrNull()?.id
                val related = if (seed != null) SoundCloudService.relatedTracks(seed, limit = 30) else emptyList()
                val combined = SoundCloudService.filterVisibleTracks((history + related).distinctBy { it.id })
                "Recently Played Radio" to combined.map { it.toSong() }
            }
            stationId == "likes" -> {
                val seedId = _likedTrackIds.value.randomOrNull()
                val related = if (seedId != null) SoundCloudService.relatedTracks(seedId, limit = 35) else emptyList()
                val liked = runCatching { SoundCloudService.playlist("likes").tracks.take(15) }.getOrDefault(emptyList())
                val combined = SoundCloudService.filterVisibleTracks((related + liked).distinctBy { it.id })
                "Liked Tracks Radio" to combined.map { it.toSong() }
            }
            stationId.startsWith("artist:") -> {
                val userId = stationId.removePrefix("artist:")
                val profile = SoundCloudService.userProfile(userId)
                val seed = profile.topTracks.firstOrNull() ?: profile.tracks.firstOrNull()
                val related = if (seed != null) {
                    runCatching { SoundCloudService.relatedTracks(seed.id, limit = 25) }.getOrDefault(emptyList())
                } else emptyList()
                val combined = SoundCloudService.filterVisibleTracks(
                    (profile.topTracks + profile.tracks.take(10) + related).distinctBy { it.id },
                )
                "${profile.user.name} Radio" to combined.map { it.toSong() }
            }
            stationId.startsWith("genre:") -> {
                val urn = stationId.removePrefix("genre:")
                val label = GENRE_SPECS.firstOrNull { it.genreUrn == urn }?.title ?: "SoundCloud"
                val top = SoundCloudService.charts("top", urn, limit = 25)
                val hot = SoundCloudService.charts("trending", urn, limit = 20)
                val combined = SoundCloudService.filterVisibleTracks((hot + top).distinctBy { it.id })
                "$label Station" to combined.map { it.toSong() }
            }
            else -> "SoundCloud Radio" to SoundCloudService.filterVisibleTracks(
                SoundCloudService.charts("top", limit = 30),
            ).map { it.toSong() }
        }
    }

    suspend fun libraryPage(): Result<LibraryPage> = runCatching {
        val user = SoundCloudService.me()
        _me.value = user
        coroutineScope {
            val likedDef = async { runCatching { SoundCloudService.playlist("likes").tracks }.getOrDefault(emptyList()) }
            val createdDef = async { runCatching { SoundCloudService.myCreatedPlaylists(user.id) }.getOrDefault(emptyList()) }
            val likedPlDef = async { runCatching { SoundCloudService.myLikedPlaylists(user.id) }.getOrDefault(emptyList()) }
            val followingDef = async { runCatching { SoundCloudService.myFollowingUsers(user.id) }.getOrDefault(emptyList()) }
            val repostsDef = async { runCatching { SoundCloudService.repostsPage(limit = 50) }.getOrNull() }

            val likedTracks = likedDef.await()
            val createdPlaylists = createdDef.await()
            val likedPlaylists = likedPlDef.await()
            val following = followingDef.await()
            val repostFeed = repostsDef.await()
            val repostCount = (repostFeed?.tracks?.size ?: 0) + (repostFeed?.playlists?.size ?: 0)
            val repostArt = repostFeed?.tracks?.firstOrNull { it.artworkUrl != null }?.artworkUrl
                ?: repostFeed?.playlists?.firstOrNull { it.artworkUrl != null }?.artworkUrl
                ?: user.avatarUrl

            _ownedPlaylistIds.value = createdPlaylists.mapTo(HashSet()) { it.id }
            _ownedPlaylists.value = createdPlaylists.map { it.toUserPlaylist() }
            _followingIds.value = following.mapTo(HashSet()) { it.id }
            _likedPlaylistIds.value = likedPlaylists.mapTo(HashSet()) { it.id }
            val likedIds = likedTracks.mapTo(HashSet()) { it.id }
            if (likedIds.isNotEmpty()) {
                recordLikedTrackIds(likedIds)
            }
            if (repostFeed != null && repostFeed.tracks.isNotEmpty()) {
                recordRepostedTrackIds(repostFeed.tracks.map { it.id })
            }

            val likedSongs = likedTracks.map { it.toSong() }
            val allPlaylists = (createdPlaylists + likedPlaylists.filterNot { it.isAlbum }).distinctBy { it.id }
            val savedAlbums = likedPlaylists.filter { it.isAlbum }.distinctBy { it.id }

            val shelves = buildList {
                add(
                    HomeShelf(
                        title = "Playlists",
                        items = buildList {
                            if (likedSongs.isNotEmpty()) {
                                add(
                                    ShelfItem(
                                        title = "Liked Tracks",
                                        subtitle = "${likedSongs.size} tracks",
                                        thumbnailUrl = likedSongs.firstOrNull { it.thumbnailUrl != null }?.thumbnailUrl ?: user.avatarUrl,
                                        videoId = null,
                                        browseId = SOUNDCLOUD_PLAYLIST_PREFIX + "likes",
                                    ),
                                )
                            }
                            if (repostCount > 0) {
                                add(
                                    ShelfItem(
                                        title = "Reposts",
                                        subtitle = "$repostCount items",
                                        thumbnailUrl = repostArt,
                                        videoId = null,
                                        browseId = SOUNDCLOUD_PLAYLIST_PREFIX + "reposts",
                                    ),
                                )
                            }
                            allPlaylists.forEach { add(it.toShelfItem()) }
                        },
                    ),
                )
                if (savedAlbums.isNotEmpty()) {
                    add(HomeShelf(title = "Albums", items = savedAlbums.map { it.toShelfItem() }))
                }
                if (following.isNotEmpty()) {
                    add(
                        HomeShelf(
                            title = "Subscriptions",
                            items = following.map { artist ->
                                ShelfItem(
                                    title = artist.name,
                                    subtitle = artist.followersCount?.let { "${compactCount(it.toString())} followers" } ?: "Artist",
                                    thumbnailUrl = artist.avatarUrl,
                                    videoId = null,
                                    browseId = SOUNDCLOUD_ARTIST_PREFIX + artist.id,
                                )
                            },
                        ),
                    )
                }
            }
            LibraryPage(
                likedSongs = likedSongs,
                librarySongs = likedSongs,
                shelves = shelves,
            )
        }
    }

    suspend fun songInfoFor(song: Song): SongInfo? {
        val trackId = SoundCloudService.extractTrackId(song.videoId) ?: return null
        val details = runCatching { SoundCloudService.trackDetails(trackId) }.getOrNull()
            ?: SoundCloudService.cachedTrack(trackId)
            ?: return SongInfo(album = song.albumName)
        val artistNames = SoundCloudService.splitArtistNames(details.artist)
        val credits = buildList {
            if (artistNames.isNotEmpty()) {
                add(SongCredit("Artist", artistNames))
            }
            details.genre?.takeIf { it.isNotBlank() }?.let { add(SongCredit("Genre", listOf(it))) }
            details.labelName?.takeIf { it.isNotBlank() }?.let { add(SongCredit("Label", listOf(it))) }
            details.bpm?.let { add(SongCredit("BPM", listOf(it.toString()))) }
            details.repostsCount?.let { add(SongCredit("Reposts", listOf(compactCount(it.toString())))) }
            details.tagList?.takeIf { it.isNotBlank() }?.let { tags ->
                val parsed = Regex(""""[^"]+"|\S+""").findAll(tags)
                    .map { it.value.trim('"').trim() }
                    .filter { it.isNotBlank() }
                    .take(8)
                    .toList()
                if (parsed.isNotEmpty()) add(SongCredit("Tags", parsed))
            }
            details.license?.takeIf { it.isNotBlank() }?.let { raw ->
                add(SongCredit("License", listOf(formatSoundCloudLicense(raw) ?: raw)))
            }
        }
        return SongInfo(
            album = details.publisherMetadata?.albumTitle ?: song.albumName ?: details.labelName,
            releaseDate = details.createdAt,
            views = details.playbackCount?.toString(),
            likes = details.likesCount?.toString(),
            comments = details.commentCount?.toString(),
            credits = credits,
            failed = false,
        )
    }

    // ---- Helpers ----

    fun SoundCloudTrack.toShelfItem(): ShelfItem = ShelfItem(
        title = title,
        subtitle = listOfNotNull(
            artist.takeIf { it.isNotBlank() },
            durationSec?.takeIf { it > 0 }?.let { String.format(java.util.Locale.ROOT, "%d:%02d", it / 60, it % 60) },
        ).joinToString(" • "),
        thumbnailUrl = artworkUrl,
        videoId = toSong().videoId,
        browseId = null,
        isPreview = snipped,
    )

    fun SoundCloudPlaylist.toShelfItem(): ShelfItem = ShelfItem(
        title = title,
        subtitle = listOfNotNull(
            owner ?: "SoundCloud",
            trackCount.takeIf { it > 0 }?.let { "$it tracks" },
        ).joinToString(" · "),
        thumbnailUrl = artworkUrl,
        videoId = null,
        browseId = SOUNDCLOUD_PLAYLIST_PREFIX + id,
    )

    fun SoundCloudPlaylist.toUserPlaylist(): UserPlaylist = UserPlaylist(
        playlistId = SOUNDCLOUD_PLAYLIST_PREFIX + id,
        title = title,
        subtitle = listOfNotNull(
            owner ?: "SoundCloud",
            trackCount.takeIf { it > 0 }?.let { "$it tracks" },
            if (isPublic == false) "Private" else null,
        ).joinToString(" · "),
        thumbnailUrl = artworkUrl,
        isPublic = isPublic,
    )
}
