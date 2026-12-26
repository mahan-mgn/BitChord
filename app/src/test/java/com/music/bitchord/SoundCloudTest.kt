package com.music.bitchord

import com.music.bitchord.data.innertube.InnertubeParser
import com.music.bitchord.data.model.ArtistRef
import com.music.bitchord.data.settings.AudioQuality
import com.music.bitchord.data.settings.SoundCloudStreamFormat
import com.music.bitchord.data.settings.permits
import com.music.bitchord.data.soundcloud.SoundCloudService
import com.music.bitchord.data.soundcloud.SoundCloudTrack
import com.music.bitchord.data.sources.SourceConfig
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.SourceRegistry
import com.music.bitchord.ui.screens.formatSoundCloudLicense
import com.music.bitchord.ui.screens.parseSoundCloudTags
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundCloudTest {

    @Test
    fun sourceKind_hasExpectedOrderAndPermissions() {
        assertTrue(SourceKind.JIOSAAVN.rank < SourceKind.SOUNDCLOUD.rank)
        assertTrue(SourceKind.SOUNDCLOUD.rank < SourceKind.YOUTUBE.rank)
        assertFalse(SourceKind.SOUNDCLOUD.canServeLossless)
        assertTrue(SourceKind.SOUNDCLOUD.worthPrefetching)
        assertFalse(SourceKind.SOUNDCLOUD.needsServer)
        assertTrue(AudioQuality.LOSSLESS.permits(SourceKind.SOUNDCLOUD))
        assertTrue(AudioQuality.HIGH.permits(SourceKind.SOUNDCLOUD))
        assertFalse(AudioQuality.MEDIUM.permits(SourceKind.SOUNDCLOUD))
        assertFalse(AudioQuality.LOW.permits(SourceKind.SOUNDCLOUD))
    }

    @Test
    fun sourceRegistry_seedsSoundCloudDisabledForSubstitution() {
        assertFalse(SourceConfig(kind = SourceKind.SOUNDCLOUD).enabled)
        val seeded = SourceRegistry.sourcesForInit(emptyList(), forceJioSaavnOff = true)
        val sc = seeded.single { it.kind == SourceKind.SOUNDCLOUD }
        assertEquals(SourceRegistry.SOUNDCLOUD_CONFIG_ID, sc.id)
        assertFalse(sc.enabled)

        val enabledByUser = seeded.map {
            if (it.kind == SourceKind.SOUNDCLOUD) it.copy(enabled = true) else it
        }
        val nextLaunch = SourceRegistry.sourcesForInit(enabledByUser, forceJioSaavnOff = false)
        assertTrue(nextLaunch.single { it.kind == SourceKind.SOUNDCLOUD }.enabled)
    }

    @Test
    fun trackMappingAndUrlDetection() {
        val track = SoundCloudTrack(
            id = "2054032840",
            title = "Night Ride",
            artist = "Synthwave Radio",
            artistId = "998877",
            artistAvatarUrl = null,
            artworkUrl = "https://i1.sndcdn.com/artworks-0001-t500x500.jpg",
            durationSec = 214,
            permalinkUrl = "https://soundcloud.com/synthwave/night-ride",
            genre = "Electronic",
            playbackCount = 45200L,
            snipped = false,
        )
        val song = track.toSong()
        assertEquals("src:soundcloud::2054032840", song.videoId)
        assertEquals("3:34", song.durationText)
        assertEquals("HIGH", song.sourceQuality)
        assertNull(song.albumName)
        assertEquals("soundcloud" to "2054032840", SourceRegistry.parseTrackKey(song.videoId))

        val withPublisherAlbum = track.copy(
            publisherMetadata = com.music.bitchord.data.soundcloud.SoundCloudPublisherMetadata(
                albumTitle = "Midnight Signals",
            ),
        ).toSong()
        assertEquals("Midnight Signals", withPublisherAlbum.albumName)
        assertEquals("Album Override", track.toSong(albumNameOverride = "Album Override").albumName)

        val preview = track.copy(snipped = true).toSong()
        assertEquals("PREVIEW", preview.sourceQuality)

        assertTrue(SoundCloudService.isSoundCloudUrl("https://soundcloud.com/artist/track"))
        assertTrue(SoundCloudService.isSoundCloudUrl("https://on.soundcloud.com/abc123"))
        assertFalse(SoundCloudService.isSoundCloudUrl("https://music.youtube.com/watch?v=123"))
        assertFalse(SoundCloudService.isSoundCloudUrl("search query"))
    }

    @Test
    fun collectActivity_parsesAndDeduplicatesLikesAndReposts() {
        val raw = Json.parseToJsonElement(
            """
            [
              {
                "type": "track-repost",
                "track": {
                  "id": 101,
                  "title": "First Repost",
                  "duration": 195000,
                  "user": { "id": 1, "username": "Artist A" }
                }
              },
              {
                "type": "track-repost",
                "track": {
                  "id": 101,
                  "title": "First Repost",
                  "duration": 195000,
                  "user": { "id": 1, "username": "Artist A" }
                }
              },
              {
                "type": "playlist-repost",
                "playlist": {
                  "id": 202,
                  "title": "Curated Mix",
                  "track_count": 12,
                  "user": { "id": 2, "username": "Artist B" }
                }
              }
            ]
            """.trimIndent(),
        ).jsonArray

        val (tracks, playlists) = runBlocking { SoundCloudService.collectActivity(raw) }
        assertEquals(1, tracks.size)
        assertEquals("101", tracks[0].id)
        assertEquals("Artist A", tracks[0].artist)
        assertEquals(1, playlists.size)
        assertEquals("202", playlists[0].id)
        assertEquals("Curated Mix", playlists[0].title)
        assertEquals("Artist A", InnertubeParser.artistFromSubtitle("Artist A • 3:15"))
    }

    @Test
    fun collectActivity_handlesUnwrappedTracksAndAlbums() {
        val raw = Json.parseToJsonElement(
            """
            [
              {
                "id": 303,
                "kind": "track",
                "title": "Direct Track",
                "duration": 120000,
                "user": { "id": 3, "username": "Artist C" }
              },
              {
                "id": 404,
                "kind": "playlist",
                "title": "Direct Album",
                "is_album": true,
                "track_count": 8,
                "user": { "id": 4, "username": "Artist D" }
              }
            ]
            """.trimIndent(),
        ).jsonArray

        val (tracks, playlists) = runBlocking { SoundCloudService.collectActivity(raw) }
        assertEquals(listOf("303"), tracks.map { it.id })
        assertEquals(listOf("404"), playlists.map { it.id })
        assertTrue(playlists[0].isAlbum)
    }

    @Test
    fun contextUrnForSource_mapsPlaylistsArtistsAndSystemPlaylists() {
        assertEquals(
            "soundcloud:playlists:12345",
            SoundCloudService.contextUrnForSource("bitchord:sc:playlist:12345"),
        )
        assertEquals(
            "soundcloud:system-playlists:your-mix:1",
            SoundCloudService.contextUrnForSource("bitchord:sc:playlist:soundcloud:system-playlists:your-mix:1"),
        )
        assertEquals(
            "soundcloud:users:969015769",
            SoundCloudService.contextUrnForSource("bitchord:sc:artist:969015769"),
        )
        assertEquals(null, SoundCloudService.contextUrnForSource("bitchord:sc:playlist:likes"))
        assertEquals(null, SoundCloudService.contextUrnForSource("bitchord:sc:playlist:history"))
        assertEquals(null, SoundCloudService.contextUrnForSource("VLPL123"))
        assertEquals(null, SoundCloudService.contextUrnForSource(null))
    }

    @Test
    fun waveformHelpers_normalizeSndcdnUrlsAndDownsample() {
        assertEquals(
            "https://wave.sndcdn.com/abc_m.json",
            SoundCloudService.normalizeWaveformJsonUrl("http://wave.sndcdn.com/abc_m.png"),
        )
        assertEquals(null, SoundCloudService.normalizeWaveformJsonUrl("https://evil.example.com/wf.json"))
        val bars = SoundCloudService.downsampleWaveform(listOf(0, 70, 140, 28), height = 140, targetBars = 2)
        assertEquals(2, bars.size)
        assertEquals(0.4125f, bars[0], 0.002f)
        assertEquals(0.86f, bars[1], 0.002f)
    }

    @Test
    fun computeFollowSignature_matchesSoundCloudV1Format() {
        val sig = SoundCloudService.computeFollowSignature(
            currentUserId = "122170088",
            targetUserId = "969015769",
            clientId = "7TU25ksePHAUljYcNwlDpH2HcSuW6ILQ",
            userAgent = "Mozilla/5.0",
        )
        assertEquals("1:4d5ca8", sig)
        val other = SoundCloudService.computeFollowSignature(
            currentUserId = "122170088",
            targetUserId = "999999",
            clientId = "7TU25ksePHAUljYcNwlDpH2HcSuW6ILQ",
            userAgent = "Mozilla/5.0",
        )
        assertTrue(other != sig)
    }

    @Test
    fun systemPlaylistIdAndOAuthTokenNormalization() {
        assertTrue(SoundCloudService.isSystemPlaylistId("soundcloud:system-playlists:your-mix:1"))
        assertFalse(SoundCloudService.isSystemPlaylistId("123456789"))

        assertEquals("abc-123", SoundCloudService.normalizeOAuthToken("abc-123"))
        assertEquals("abc-123", SoundCloudService.normalizeOAuthToken("%22abc-123%22"))
        assertEquals("abc-123", SoundCloudService.normalizeOAuthToken("OAuth abc-123"))
        assertEquals(null, SoundCloudService.normalizeOAuthToken(""))
        assertEquals(null, SoundCloudService.normalizeOAuthToken("null"))
        assertEquals(null, SoundCloudService.normalizeOAuthToken("undefined"))
        assertEquals(null, SoundCloudService.normalizeOAuthToken("false"))
    }

    @Test
    fun parseTimestampMs_parsesAllSoundCloudFragmentFormats() {
        assertEquals(90_000L, SoundCloudService.parseTimestampMs("https://soundcloud.com/a/b#t=1:30"))
        assertEquals(3_723_000L, SoundCloudService.parseTimestampMs("https://soundcloud.com/a/b#t=1:02:03"))
        assertEquals(75_000L, SoundCloudService.parseTimestampMs("https://soundcloud.com/a/b#t=75"))
        assertEquals(3_723_000L, SoundCloudService.parseTimestampMs("https://soundcloud.com/a/b#t=1h2m3s"))
        assertEquals(null, SoundCloudService.parseTimestampMs("https://soundcloud.com/a/b"))
        assertEquals(null, SoundCloudService.parseTimestampMs("https://soundcloud.com/a/b#t=0:00"))
    }

    @Test
    fun transcodingScore_respectsPreferredStreamFormatAndSnippedFlag() {
        val aac160 = Json.parseToJsonElement(
            """{"preset":"aac_160k","snipped":false,"format":{"protocol":"hls","mime_type":"audio/mp4; codecs=\"mp4a.40.2\""}}""",
        ) as kotlinx.serialization.json.JsonObject
        val mp3Prog = Json.parseToJsonElement(
            """{"preset":"mp3_1_0","snipped":false,"format":{"protocol":"progressive","mime_type":"audio/mpeg"}}""",
        ) as kotlinx.serialization.json.JsonObject
        val opus64 = Json.parseToJsonElement(
            """{"preset":"opus_0_0","snipped":false,"format":{"protocol":"hls","mime_type":"audio/ogg; codecs=\"opus\""}}""",
        ) as kotlinx.serialization.json.JsonObject
        val snippedAac = Json.parseToJsonElement(
            """{"preset":"aac_160k","snipped":true,"format":{"protocol":"hls","mime_type":"audio/mp4; codecs=\"mp4a.40.2\""}}""",
        ) as kotlinx.serialization.json.JsonObject

        assertTrue(
            SoundCloudService.transcodingScore(aac160, SoundCloudStreamFormat.AUTO) >
                SoundCloudService.transcodingScore(mp3Prog, SoundCloudStreamFormat.AUTO),
        )
        assertTrue(
            SoundCloudService.transcodingScore(mp3Prog, SoundCloudStreamFormat.MP3) >
                SoundCloudService.transcodingScore(aac160, SoundCloudStreamFormat.MP3),
        )
        assertTrue(
            SoundCloudService.transcodingScore(opus64, SoundCloudStreamFormat.OPUS) >
                SoundCloudService.transcodingScore(mp3Prog, SoundCloudStreamFormat.OPUS),
        )
        assertTrue(
            SoundCloudService.transcodingScore(opus64, SoundCloudStreamFormat.AUTO) >
                SoundCloudService.transcodingScore(snippedAac, SoundCloudStreamFormat.AUTO),
        )
    }

    @Test
    fun filterVisibleTracks_hidesOnlySnippedPreviewsAndPreservesShortFullTracks() {
        val base = SoundCloudTrack(
            id = "1",
            title = "Short Interlude",
            artist = "Artist",
            artistId = "10",
            artistAvatarUrl = null,
            artworkUrl = null,
            durationSec = 24,
            permalinkUrl = null,
            genre = null,
            playbackCount = null,
            snipped = false,
        )
        val preview = base.copy(id = "2", title = "Go+ Preview", durationSec = 30, snipped = true)
        val list = listOf(base, preview)

        assertEquals(listOf("1", "2"), SoundCloudService.filterVisibleTracks(list, hidePreviews = false).map { it.id })
        assertEquals(listOf("1"), SoundCloudService.filterVisibleTracks(list, hidePreviews = true).map { it.id })
        assertFalse(base.toSong().isPreview)
        assertTrue(preview.toSong().isPreview)

        assertEquals(SoundCloudStreamFormat.AUTO, SoundCloudService.preferredFormatForDownload(SoundCloudStreamFormat.OPUS))
        assertEquals(SoundCloudStreamFormat.MP3, SoundCloudService.preferredFormatForDownload(SoundCloudStreamFormat.MP3))
        assertEquals(SoundCloudStreamFormat.AUTO, SoundCloudService.preferredFormatForDownload(SoundCloudStreamFormat.AUTO))
    }

    @Test
    fun parseTrack_preservesAllArtistsFromPublisherAndMetadataArtist() {
        val publisherJson = Json.parseToJsonElement(
            """
            {
              "id": 2459072883,
              "title": "Run Up",
              "duration": 180000,
              "user": { "id": 87676594, "username": "Ali Geramy", "full_name": "Ali Geramy" },
              "publisher_metadata": { "id": 2459072883, "artist": "Ali Geramy, Gucciflame" }
            }
            """.trimIndent(),
        )
        val track = SoundCloudService.parseTrack(publisherJson)!!
        assertEquals("Ali Geramy, Gucciflame", track.artist)
        assertEquals("Ali Geramy", track.uploaderName)
        val song = track.toSong()
        assertEquals("Ali Geramy, Gucciflame", song.artist)
        assertEquals(
            listOf(
                ArtistRef("Ali Geramy", "bitchord:sc:artist:87676594"),
                ArtistRef("Gucciflame", null),
            ),
            song.artists,
        )

        val uploaderSecondJson = Json.parseToJsonElement(
            """
            {
              "id": 123,
              "title": "Collab",
              "duration": 180000,
              "user": { "id": 555, "username": "Gucciflame" },
              "publisher_metadata": { "id": 123, "artist": "Ali Geramy, Gucciflame" }
            }
            """.trimIndent(),
        )
        val secondSong = SoundCloudService.parseTrack(uploaderSecondJson)!!.toSong()
        assertEquals(
            listOf(
                ArtistRef("Ali Geramy", null),
                ArtistRef("Gucciflame", "bitchord:sc:artist:555"),
            ),
            secondSong.artists,
        )

        val nullPublisherWithMetaJson = Json.parseToJsonElement(
            """
            {
              "id": 456,
              "title": "Meta Track",
              "duration": 180000,
              "user": { "id": 87676594, "username": "Ali Geramy" },
              "publisher_metadata": { "id": 456, "artist": null },
              "metadata_artist": "Ali Geramy, Gucciflame"
            }
            """.trimIndent(),
        )
        val metaTrack = SoundCloudService.parseTrack(nullPublisherWithMetaJson)!!
        assertEquals("Ali Geramy, Gucciflame", metaTrack.artist)

        val richerMetaJson = Json.parseToJsonElement(
            """
            {
              "id": 789,
              "title": "Richer Meta Track",
              "duration": 180000,
              "user": { "id": 87676594, "username": "Ali Geramy" },
              "publisher_metadata": { "id": 789, "artist": "Ali Geramy" },
              "metadata_artist": "Ali Geramy, Gucciflame"
            }
            """.trimIndent(),
        )
        assertEquals("Ali Geramy, Gucciflame", SoundCloudService.parseTrack(richerMetaJson)!!.artist)
    }

    @Test
    fun parsePlaylist_fallsBackPastJsonNullArtworkToCalculatedTrackOrAvatar() = runBlocking {
        // System playlist case ("Trending by genre", "More of what you like"): artwork_url is JSON null
        val systemPlaylistJson = Json.parseToJsonElement(
            """
            {
              "urn": "soundcloud:system-playlists:trending-by-genre:trap",
              "kind": "system-playlist",
              "title": "Trap",
              "description": null,
              "artwork_url": null,
              "calculated_artwork_url": "https://i1.sndcdn.com/artworks-icJvxy1LxoKcGa5y-pPebUA-large.jpg",
              "user": { "id": 100, "username": "SoundCloud", "avatar_url": "https://i1.sndcdn.com/avatars-69H9MhsAT5XDDltu-1X6yHw-large.jpg" }
            }
            """.trimIndent(),
        )
        val systemPlaylist = SoundCloudService.parsePlaylist(systemPlaylistJson, hydrate = false)!!
        assertEquals(
            "https://i1.sndcdn.com/artworks-icJvxy1LxoKcGa5y-pPebUA-t500x500.jpg",
            systemPlaylist.artworkUrl,
        )
        assertEquals(null, systemPlaylist.description)

        // User playlist with hydrate = false and no artwork_url / calculated_artwork_url: uses inline track artwork
        val userPlaylistWithInlineTrackArt = Json.parseToJsonElement(
            """
            {
              "id": 999001,
              "kind": "playlist",
              "title": "LOVE6BOYZ",
              "artwork_url": null,
              "calculated_artwork_url": null,
              "tracks": [
                { "id": 1, "artwork_url": null },
                { "id": 2, "artwork_url": "https://a1.sndcdn.com/images/default_avatar_large.png" },
                { "id": 3, "artwork_url": "http://i1.sndcdn.com/artworks-wyMpWqmHyaveVq8z-1w0Cag-large.jpg" }
              ],
              "user": { "id": 200, "username": "Creator", "avatar_url": "https://i1.sndcdn.com/avatars-owner-large.jpg" }
            }
            """.trimIndent(),
        )
        val inlinePlaylist = SoundCloudService.parsePlaylist(userPlaylistWithInlineTrackArt, hydrate = false)!!
        assertEquals(
            "https://i1.sndcdn.com/artworks-wyMpWqmHyaveVq8z-1w0Cag-t500x500.jpg",
            inlinePlaylist.artworkUrl,
        )

        // User playlist with no track artwork falls back to owner avatar
        val ownerFallbackJson = Json.parseToJsonElement(
            """
            {
              "id": 999002,
              "kind": "playlist",
              "title": "Empty Cover",
              "artwork_url": null,
              "tracks": [{ "id": 10 }],
              "user": { "id": 200, "username": "Creator", "avatar_url": "https://i1.sndcdn.com/avatars-owner-large.jpg" }
            }
            """.trimIndent(),
        )
        val ownerFallbackPlaylist = SoundCloudService.parsePlaylist(ownerFallbackJson, hydrate = false)!!
        assertEquals(
            "https://i1.sndcdn.com/avatars-owner-t500x500.jpg",
            ownerFallbackPlaylist.artworkUrl,
        )

        // When everything is null or default_avatar, artworkUrl must be null (never the string "null")
        val noArtJson = Json.parseToJsonElement(
            """
            {
              "id": 999003,
              "kind": "playlist",
              "title": "No Art",
              "artwork_url": null,
              "calculated_artwork_url": null,
              "tracks": [{ "id": 11, "artwork_url": null }],
              "user": { "id": 201, "username": "Anon", "avatar_url": "https://a1.sndcdn.com/images/default_avatar_large.png" }
            }
            """.trimIndent(),
        )
        assertEquals(null, SoundCloudService.parsePlaylist(noArtJson, hydrate = false)!!.artworkUrl)
    }

    @Test
    fun parseTrackAndUser_neverReturnLiteralNullArtworkOrAvatar() {
        val trackJson = Json.parseToJsonElement(
            """
            {
              "id": 555001,
              "title": "Null Art Track",
              "duration": 120000,
              "artwork_url": null,
              "description": null,
              "user": { "id": 300, "username": "Tester", "avatar_url": "https://i1.sndcdn.com/avatars-tester-large.jpg" }
            }
            """.trimIndent(),
        )
        val track = SoundCloudService.parseTrack(trackJson)!!
        assertEquals("https://i1.sndcdn.com/avatars-tester-t500x500.jpg", track.artworkUrl)
        assertEquals(null, track.description)

        val userNullAvatar = Json.parseToJsonElement(
            """
            {
              "id": 301,
              "username": "H",
              "avatar_url": null,
              "description": null
            }
            """.trimIndent(),
        )
        val parsedNullUser = SoundCloudService.parseUser(userNullAvatar)!!
        assertEquals(null, parsedNullUser.avatarUrl)
        assertEquals(null, parsedNullUser.description)

        val userDefaultAvatar = Json.parseToJsonElement(
            """
            {
              "id": 302,
              "username": ">_<",
              "avatar_url": "https://a1.sndcdn.com/images/default_avatar_large.png"
            }
            """.trimIndent(),
        )
        assertEquals(null, SoundCloudService.parseUser(userDefaultAvatar)!!.avatarUrl)
    }

    @Test
    fun parseSelections_deduplicatesSelectionsAndPlaylistsAndSkipsMalformedEntries() {
        val raw = Json.parseToJsonElement(
            """
            [
              "not-an-object",
              {
                "id": "sel-empty",
                "title": "Empty Duplicate",
                "items": { "collection": [] }
              },
              {
                "id": "sel-empty",
                "title": "Valid Selection",
                "items": {
                  "collection": [
                    { "id": "pl-1", "title": "First", "track_count": 3 },
                    { "id": "pl-1", "title": "First Duplicate", "track_count": 3 },
                    { "id": "pl-2", "title": "Second", "track_count": 5 }
                  ]
                }
              },
              {
                "id": "sel-empty",
                "title": "Duplicate Selection",
                "items": {
                  "collection": [
                    { "id": "pl-3", "title": "Should Be Dropped", "track_count": 1 }
                  ]
                }
              },
              {
                "id": "   ",
                "urn": "soundcloud:selections:fallback",
                "title": "Fallback URN",
                "items": {
                  "collection": [
                    { "id": " ", "urn": "soundcloud:playlists:9", "title": "URN Playlist" }
                  ]
                }
              }
            ]
            """.trimIndent(),
        ).jsonArray

        val selections = runBlocking { SoundCloudService.parseSelections(raw) }
        assertEquals(2, selections.size)
        assertEquals("sel-empty", selections[0].id)
        assertEquals("Valid Selection", selections[0].title)
        assertEquals(listOf("pl-1", "pl-2"), selections[0].playlists.map { it.id })
        assertEquals("soundcloud:selections:fallback", selections[1].id)
        assertEquals(listOf("soundcloud:playlists:9"), selections[1].playlists.map { it.id })
    }

    @Test
    fun parseTrackAndPlaylist_extractReleaseDateAndSetType() = runBlocking {
        val trackJson = Json.parseToJsonElement(
            """
            {
              "id": 777001,
              "title": "SPOOKY",
              "duration": 180000,
              "created_at": "2026-01-10T12:00:00Z",
              "release_date": "2026-02-14T00:00:00Z",
              "user": { "id": 10, "username": "Dorcci" }
            }
            """.trimIndent(),
        )
        val track = SoundCloudService.parseTrack(trackJson)!!
        assertEquals("2026-01-10", track.createdAt)
        assertEquals("2026-02-14", track.releaseDate)

        val epJson = Json.parseToJsonElement(
            """
            {
              "id": 777002,
              "title": "Night Tape",
              "is_album": true,
              "set_type": "ep",
              "created_at": "2025-11-01T00:00:00Z",
              "display_date": "2025-12-20T00:00:00Z",
              "user": { "id": 10, "username": "Dorcci" }
            }
            """.trimIndent(),
        )
        val ep = SoundCloudService.parsePlaylist(epJson, hydrate = false)!!
        assertEquals("2025-11-01", ep.createdAt)
        assertEquals("2025-12-20", ep.releaseDate)
        assertEquals("ep", ep.setType)
    }

    @Test
    fun latestReleaseShelfItem_picksNewestTrackOrAlbumAndFormatsLabel() {
        val oldTrack = SoundCloudTrack(
            id = "1",
            title = "Old Single",
            artist = "Dorcci",
            artistId = "10",
            artistAvatarUrl = null,
            artworkUrl = "https://i1.sndcdn.com/old.jpg",
            durationSec = 180,
            permalinkUrl = null,
            genre = null,
            playbackCount = 100L,
            snipped = false,
            createdAt = "2024-05-01",
            releaseDate = "2024-05-01",
        )
        val newTrack = oldTrack.copy(
            id = "2",
            title = "SPOOKY",
            artworkUrl = "https://i1.sndcdn.com/spooky.jpg",
            createdAt = "2026-01-15",
            releaseDate = "2026-02-01",
        )
        val album2025 = com.music.bitchord.data.soundcloud.SoundCloudPlaylist(
            id = "100",
            title = "YOUNG MORVARID",
            owner = "Dorcci",
            ownerId = "10",
            artworkUrl = "https://i1.sndcdn.com/album.jpg",
            trackCount = 10,
            permalinkUrl = null,
            isAlbum = true,
            createdAt = "2025-08-01",
            releaseDate = "2025-08-01",
            setType = "album",
        )
        val epSameDay = album2025.copy(
            id = "101",
            title = "Winter EP",
            createdAt = "2026-02-01",
            releaseDate = "2026-02-01",
            setType = "ep",
        )
        val playlist2026 = album2025.copy(
            id = "102",
            title = "My Playlist",
            isAlbum = false,
            createdAt = "2026-12-01",
            releaseDate = "2026-12-01",
            setType = null,
        )

        // Newer single beats older album and ignores non-album playlists
        val latestSingle = SoundCloudService.latestReleaseShelfItem(
            tracks = listOf(oldTrack, newTrack),
            playlists = listOf(album2025, playlist2026),
        )!!
        assertEquals("SPOOKY", latestSingle.title)
        assertEquals("Single • 2026", latestSingle.subtitle)
        assertEquals("Dorcci", latestSingle.artist)
        assertEquals("src:soundcloud::2", latestSingle.videoId)
        assertEquals(null, latestSingle.browseId)

        // Same-day tie prefers album/EP over standalone track
        val latestEp = SoundCloudService.latestReleaseShelfItem(
            tracks = listOf(oldTrack, newTrack),
            playlists = listOf(album2025, epSameDay, playlist2026),
        )!!
        assertEquals("Winter EP", latestEp.title)
        assertEquals("EP • 2026", latestEp.subtitle)
        assertEquals("bitchord:sc:playlist:101", latestEp.browseId)
        assertEquals(null, latestEp.videoId)
    }

    @Test
    fun extractSoundCloudOAuthTokensFromCookieHeader_returnsAllDistinctNormalizedTokens() {
        val header =
            "sc_anonymous_id=123; oauth_token=old-token; foo=bar; oauth_token=%22new-token%22; oauth_token=old-token; oauth_token=null"
        assertEquals(
            listOf("old-token", "new-token"),
            com.music.bitchord.auth.extractSoundCloudOAuthTokensFromCookieHeader(header),
        )
        assertEquals(
            emptyList<String>(),
            com.music.bitchord.auth.extractSoundCloudOAuthTokensFromCookieHeader(null),
        )
    }

    @Test
    fun unencryptedProtocolAndDrmOnlyDetection() {
        assertTrue(SoundCloudService.isUnencryptedProtocol("hls"))
        assertTrue(SoundCloudService.isUnencryptedProtocol("progressive"))
        assertFalse(SoundCloudService.isUnencryptedProtocol("cbc-encrypted-hls"))
        assertFalse(SoundCloudService.isUnencryptedProtocol("ctr-encrypted-hls"))

        val drmOnlyJson = Json.parseToJsonElement(
            """
            {
              "id": 284056452,
              "title": "Starboy (feat. Daft Punk)",
              "duration": 230499,
              "policy": "MONETIZE",
              "user": { "id": 1, "username": "The Weeknd" },
              "media": {
                "transcodings": [
                  { "preset": "aac_160k", "snipped": false, "format": { "protocol": "cbc-encrypted-hls", "mime_type": "audio/mp4" } },
                  { "preset": "aac_160k", "snipped": false, "format": { "protocol": "ctr-encrypted-hls", "mime_type": "audio/mp4" } }
                ]
              }
            }
            """.trimIndent(),
        )
        val drmTrack = SoundCloudService.parseTrack(drmOnlyJson)!!
        assertTrue(drmTrack.drmOnly)
        assertFalse(drmTrack.snipped)

        val playableJson = Json.parseToJsonElement(
            """
            {
              "id": 292470749,
              "title": "Starboy (Kygo Remix)",
              "duration": 244584,
              "policy": "MONETIZE",
              "user": { "id": 2, "username": "Kygo" },
              "media": {
                "transcodings": [
                  { "preset": "aac_160k", "snipped": false, "format": { "protocol": "hls", "mime_type": "audio/mp4" } }
                ]
              }
            }
            """.trimIndent(),
        )
        assertFalse(SoundCloudService.parseTrack(playableJson)!!.drmOnly)
    }

    @Test
    fun transcodingScore_ranksAbrSqBelowStandardHls() {
        val abrSq = Json.parseToJsonElement(
            """{"preset":"abr_sq","snipped":false,"format":{"protocol":"hls","mime_type":"audio/mpegurl"}}""",
        ) as kotlinx.serialization.json.JsonObject
        val otherHls = Json.parseToJsonElement(
            """{"preset":"aac_64k","snipped":false,"format":{"protocol":"hls","mime_type":"audio/mp4"}}""",
        ) as kotlinx.serialization.json.JsonObject

        assertTrue(
            SoundCloudService.transcodingScore(otherHls, SoundCloudStreamFormat.AUTO) >
                SoundCloudService.transcodingScore(abrSq, SoundCloudStreamFormat.AUTO),
        )
        assertTrue(
            SoundCloudService.transcodingScore(otherHls, SoundCloudStreamFormat.MP3) >
                SoundCloudService.transcodingScore(abrSq, SoundCloudStreamFormat.MP3),
        )
        assertTrue(
            SoundCloudService.transcodingScore(otherHls, SoundCloudStreamFormat.OPUS) >
                SoundCloudService.transcodingScore(abrSq, SoundCloudStreamFormat.OPUS),
        )
    }

    @Test
    fun isExpiringMediaUrl_matchesSignedSoundCloudHlsAssetsOnly() {
        assertTrue(
            SoundCloudService.isExpiringMediaUrl(
                "https://playback.media-streaming.soundcloud.cloud/abc/aac_160k/id/playlist.m3u8?expires=1798&Policy=x&Signature=y",
            ),
        )
        assertTrue(
            SoundCloudService.isExpiringMediaUrl(
                "https://playback.media-streaming.soundcloud.cloud/abc/aac_160k/id/data000.m4s?expires=1798&Policy=x",
            ),
        )
        assertTrue(
            SoundCloudService.isExpiringMediaUrl(
                "https://playback.media-streaming.soundcloud.cloud/abc/aac_160k/id/init.mp4?expires=1798",
            ),
        )
        assertFalse(
            SoundCloudService.isExpiringMediaUrl(
                "https://cf-media.sndcdn.com/track.128.mp3?Policy=x&Signature=y",
            ),
        )
        assertFalse(
            SoundCloudService.isExpiringMediaUrl(
                "https://example.com/playlist.m3u8?expires=123",
            ),
        )
    }

    @Test
    fun repostPaths_useMeEndpointsAndCommentFormParamsAreFlat() {
        assertEquals("/me/track_reposts/12345", SoundCloudService.trackRepostPath("12345"))
        assertEquals("/me/playlist_reposts/67890", SoundCloudService.playlistRepostPath("67890"))

        val timed = SoundCloudService.buildCommentFormParams("Fire drop!", 42_500L)
        assertEquals(mapOf("body" to "Fire drop!", "timestamp" to "42500"), timed)

        val untimed = SoundCloudService.buildCommentFormParams("Great track", null)
        assertEquals(mapOf("body" to "Great track"), untimed)
    }

    @Test
    fun parseApiErrorMessage_extractsJsonAndDetectsBlocks() {
        assertEquals(
            "SoundCloud API HTTP 403: Comments disabled",
            SoundCloudService.parseApiErrorMessage(403, """{"error_message":"Comments disabled"}"""),
        )
        assertEquals(
            "SoundCloud API HTTP 403: Not allowed",
            SoundCloudService.parseApiErrorMessage(403, """{"errors":[{"error_message":"Not allowed"}]}"""),
        )
        assertEquals(
            "SoundCloud blocked this action (HTTP 403)",
            SoundCloudService.parseApiErrorMessage(403, """<html>captcha-delivery.com</html>"""),
        )
        assertEquals(
            "SoundCloud gateway blocked this request (HTTP 403)",
            SoundCloudService.parseApiErrorMessage(403, """<html>CloudFront: The request could not be satisfied</html>"""),
        )
        assertEquals(
            "SoundCloud API HTTP 403",
            SoundCloudService.parseApiErrorMessage(403, ""),
        )
    }

    @Test
    fun parseTrack_extractsBehindThisTrackMetadataAndTags() {
        val raw = Json.parseToJsonElement(
            """
            {
              "id": 778899,
              "title": "Echoes",
              "duration": 245000,
              "created_at": "2025-12-01T10:00:00Z",
              "display_date": "2025-12-10T00:00:00Z",
              "release_date": "2025-12-15T00:00:00Z",
              "last_modified": "2026-01-02T08:00:00Z",
              "key_signature": "F minor",
              "bpm": 128.4,
              "license": "cc-by-nc-sa",
              "tag_list": "synthwave \"lo-fi hip hop\" ambient Synthwave",
              "purchase_url": "https://artist.bandcamp.com/track/echoes",
              "purchase_title": "Buy on Bandcamp",
              "sharing": "public",
              "downloadable": true,
              "commentable": true,
              "user": {
                "id": 42,
                "username": "Luna",
                "permalink": "luna-music",
                "verified": true,
                "followers_count": 15400,
                "city": "Berlin",
                "country_code": "DE"
              },
              "publisher_metadata": {
                "artist": "Luna & Kai",
                "album_title": "Midnight Signals",
                "writer_composer": "Luna Doe, Kai Roe",
                "isrc": "USRC17607839",
                "p_line": "2025 Luna Records",
                "c_line": "2025 Luna Records",
                "upc_or_ean": "012345678901",
                "explicit": true
              }
            }
            """.trimIndent(),
        )

        val track = SoundCloudService.parseTrack(raw)!!
        assertEquals("F minor", track.keySignature)
        assertEquals("2025-12-10", track.displayDate)
        assertEquals("2026-01-02", track.lastModified)
        assertEquals("https://artist.bandcamp.com/track/echoes", track.purchaseUrl)
        assertEquals("Buy on Bandcamp", track.purchaseTitle)
        assertEquals("public", track.sharing)
        assertTrue(track.downloadable)
        assertEquals(true, track.commentable)
        assertTrue(track.artistVerified)
        assertEquals(15400, track.artistFollowersCount)
        assertEquals("luna-music", track.artistHandle)
        assertEquals("Berlin", track.artistCity)
        assertEquals("DE", track.artistCountryCode)
        assertEquals("Midnight Signals", track.publisherMetadata?.albumTitle)
        assertEquals("Luna Doe, Kai Roe", track.publisherMetadata?.writerComposer)
        assertEquals("USRC17607839", track.publisherMetadata?.isrc)
        assertEquals("2025 Luna Records", track.publisherMetadata?.pLine)
        assertEquals("012345678901", track.publisherMetadata?.upcOrEan)
        assertEquals(true, track.publisherMetadata?.explicit)

        assertEquals(listOf("synthwave", "lo-fi hip hop", "ambient"), parseSoundCloudTags(track.tagList))
        assertEquals("Creative Commons BY-NC-SA", formatSoundCloudLicense(track.license))
        assertEquals("All Rights Reserved", formatSoundCloudLicense("all-rights-reserved"))
    }

    @Test
    fun authenticatedWrites_routeThroughWebRequestExecutorWithAuthAndPayload() = runBlocking {
        val prevToken = com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value
        val prevClientId = com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value
        val prevFetchedAt = com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value
        val prevExecutor = SoundCloudService.webRequestExecutor
        val captured = mutableListOf<Triple<String, String, Pair<Map<String, String>, String?>>>()
        try {
            com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value = "test-token"
            com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value = "12345678901234567890123456789012"
            com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value = System.currentTimeMillis()
            SoundCloudService.webRequestExecutor = { method, url, headers, body ->
                captured += Triple(method, url, headers to body)
                if (method == "POST") {
                    SoundCloudService.RawHttpResponse(
                        201,
                        """{"id":999,"title":"My Set","sharing":"public","track_count":1,"tracks":[{"id":123}]}""",
                    )
                } else {
                    SoundCloudService.RawHttpResponse(204, "")
                }
            }

            SoundCloudService.setTrackLike("55", "123", true)
            SoundCloudService.setTrackRepost("55", "123", true)
            val created = SoundCloudService.createPlaylist("My Set", isPublic = true, trackIds = listOf("123"))

            assertEquals("999", created?.id)
            assertEquals(3, captured.size)
            assertEquals("PUT", captured[0].first)
            assertTrue(captured[0].second.contains("/users/55/track_likes/123"))
            assertEquals("OAuth test-token", captured[0].third.first["Authorization"])

            assertEquals("PUT", captured[1].first)
            assertTrue(captured[1].second.contains("/me/track_reposts/123"))

            assertEquals("POST", captured[2].first)
            assertTrue(captured[2].second.contains("/playlists"))
            assertEquals("application/json; charset=utf-8", captured[2].third.first["Content-Type"])
            assertTrue(captured[2].third.second.orEmpty().contains("\"title\":\"My Set\""))
            assertTrue(captured[2].third.second.orEmpty().contains("\"tracks\":[123]"))
        } finally {
            SoundCloudService.webRequestExecutor = prevExecutor
            com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value = prevToken
            com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value = prevClientId
            com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value = prevFetchedAt
        }
    }

    @Test
    fun dataDomeChallenge_detectedWithoutRetryAndUrlValidated() = runBlocking {
        val challengeUrl = "https://geo.captcha-delivery.com/captcha/?initialCid=abc"
        val ddBody = """{"url":"$challengeUrl"}"""
        assertTrue(SoundCloudService.isDataDomeBlock(403, ddBody))
        assertFalse(SoundCloudService.isDataDomeBlock(404, ddBody))
        assertEquals(challengeUrl, SoundCloudService.extractDataDomeChallengeUrl(ddBody))
        assertEquals(null, SoundCloudService.extractDataDomeChallengeUrl("""{"url":"https://evil.example.com/x"}"""))
        assertEquals(null, SoundCloudService.extractDataDomeChallengeUrl("""{"url":"http://geo.captcha-delivery.com/x"}"""))

        val prevToken = com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value
        val prevClientId = com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value
        val prevFetchedAt = com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value
        val prevExecutor = SoundCloudService.webRequestExecutor
        var calls = 0
        try {
            com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value = "test-token"
            com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value = "12345678901234567890123456789012"
            com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value = System.currentTimeMillis()
            SoundCloudService.webRequestExecutor = { _, _, _, _ ->
                calls++
                SoundCloudService.RawHttpResponse(403, ddBody)
            }
            val caught = try {
                SoundCloudService.setTrackLike("55", "123", true)
                null
            } catch (e: com.music.bitchord.data.soundcloud.SoundCloudChallengeException) {
                e
            }
            assertEquals(1, calls)
            assertEquals(challengeUrl, caught?.challengeUrl)
        } finally {
            SoundCloudService.webRequestExecutor = prevExecutor
            com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value = prevToken
            com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value = prevClientId
            com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value = prevFetchedAt
        }
    }

    @Test
    fun setTrackLike_treatsUnlike404AsSuccessButThrowsOnLike404() = runBlocking {
        val prevToken = com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value
        val prevClientId = com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value
        val prevFetchedAt = com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value
        val prevExecutor = SoundCloudService.webRequestExecutor
        try {
            com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value = "test-token"
            com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value = "12345678901234567890123456789012"
            com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value = System.currentTimeMillis()
            SoundCloudService.webRequestExecutor = { _, _, _, _ ->
                SoundCloudService.RawHttpResponse(404, "{}")
            }

            // DELETE 404 means already unliked — should not throw.
            SoundCloudService.setTrackLike("55", "123", false)

            // PUT 404 is a real failure — must still throw.
            var threwOnPut = false
            try {
                SoundCloudService.setTrackLike("55", "123", true)
            } catch (e: com.music.bitchord.data.soundcloud.SoundCloudHttpException) {
                threwOnPut = e.statusCode == 404
            }
            assertTrue(threwOnPut)
        } finally {
            SoundCloudService.webRequestExecutor = prevExecutor
            com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value = prevToken
            com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value = prevClientId
            com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value = prevFetchedAt
        }
    }

    @Test
    fun playlistAddAndUnrepost_deduplicateAndRejectNonSoundCloudTracks() = runBlocking {
        val prevToken = com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value
        val prevClientId = com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value
        val prevFetchedAt = com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value
        val prevExecutor = SoundCloudService.webRequestExecutor
        val captured = mutableListOf<Triple<String, String, String?>>()
        try {
            com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value = "test-token"
            com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value = "12345678901234567890123456789012"
            com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value = System.currentTimeMillis()
            SoundCloudService.webRequestExecutor = { method, url, _, body ->
                captured += Triple(method, url, body)
                if (method == "PUT" && url.contains("/playlists/")) {
                    SoundCloudService.RawHttpResponse(
                        200,
                        """{"id":700,"title":"Test List","sharing":"public","track_count":2,"tracks":[{"id":10},{"id":20}]}""",
                    )
                } else {
                    SoundCloudService.RawHttpResponse(204, "")
                }
            }

            // Unrepost sends DELETE /me/track_reposts/123
            SoundCloudService.setTrackRepost("55", "123", false)
            assertEquals("DELETE", captured.last().first)
            assertTrue(captured.last().second.contains("/me/track_reposts/123"))

            // updatePlaylistTracks sends PUT /playlists/700 with numeric IDs
            val updated = SoundCloudService.updatePlaylistTracks("700", listOf("10", "20"))
            assertEquals("700", updated?.id)
            assertEquals("PUT", captured.last().first)
            assertTrue(captured.last().second.contains("/playlists/700"))
            assertTrue(captured.last().third.orEmpty().contains("\"tracks\":[10,20]"))

            // Non-SoundCloud songs fail fast with a clear message instead of returning 0 to 0
            val ytSong = com.music.bitchord.data.model.Song(
                videoId = "dQw4w9WgXcQ",
                title = "Not SC",
                artist = "Artist",
                thumbnailUrl = null,
                fromAutoplay = false,
            )
            val addRes = com.music.bitchord.data.soundcloud.SoundCloudRepository.addSongsToPlaylist("700", listOf(ytSong))
            assertTrue(addRes.isFailure)
            assertTrue(addRes.exceptionOrNull()?.message.orEmpty().contains("Only SoundCloud tracks"))
        } finally {
            SoundCloudService.webRequestExecutor = prevExecutor
            com.music.bitchord.data.settings.AppSettings.soundCloudOAuthToken.value = prevToken
            com.music.bitchord.data.settings.AppSettings.soundCloudClientId.value = prevClientId
            com.music.bitchord.data.settings.AppSettings.soundCloudClientIdFetchedAt.value = prevFetchedAt
        }
    }
}
