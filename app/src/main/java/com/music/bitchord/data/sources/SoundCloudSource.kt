package com.music.bitchord.data.sources

import com.music.bitchord.data.TrackLog
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.soundcloud.SoundCloudService
import com.music.bitchord.playback.StreamContainer

private const val TAG = "BitChord"

class SoundCloudSource(
    override val config: SourceConfig,
) : MusicSource, SourceRegistry.ConfigBacked {

    override val configId: String get() = config.id
    override val kind: SourceKind get() = SourceKind.SOUNDCLOUD
    override val displayName: String get() = config.label.ifBlank { SourceKind.SOUNDCLOUD.label }

    override suspend fun health(): SourceHealth = SourceHealth.Ok()

    override suspend fun search(
        query: String,
        limit: Int,
        waitForAll: Boolean,
        request: StreamRequest?,
        target: TrackMatcher.Target?,
    ): List<Song> {
        TrackLog.d(TAG, "▶ SoundCloud searchTracks() query=\"$query\" limit=$limit")
        val tracks = SoundCloudService.searchTracks(query, limit = limit)
        // When matching on behalf of another catalogue's song, skip previews and DRM-only tracks.
        // When previews are hidden in browse/search, hide 30s Go+ previews.
        val usable = when {
            target != null -> tracks.filterNot { it.snipped || it.drmOnly }
            AppSettings.hideSoundCloudPreviews.value -> tracks.filterNot { it.snipped }
            else -> tracks
        }
        TrackLog.d(TAG, "  ✓ SoundCloud returned ${usable.size} tracks")
        return usable.take(limit).map { it.toSong() }
    }

    override suspend fun stream(trackId: String, request: StreamRequest): SourceStream? =
        stream(trackId, request, forDownload = false)

    suspend fun stream(
        trackId: String,
        request: StreamRequest,
        forDownload: Boolean,
    ): SourceStream? {
        TrackLog.d(TAG, "▶ SoundCloud getStream() trackId=$trackId request=$request forDownload=$forDownload")
        val format = if (forDownload) {
            SoundCloudService.preferredFormatForDownload()
        } else {
            AppSettings.soundCloudStreamFormat.value
        }
        val stream = SoundCloudService.getStream(trackId, preferredFormat = format)
        if (stream == null || stream.url.isBlank()) {
            TrackLog.w(TAG, "  ✗ SoundCloud had no stream URL for $trackId")
            return null
        }
        if (stream.isHls) {
            StreamContainer.declare(stream.url, "hls")
        }
        TrackLog.d(TAG, "  ✓ SoundCloud ${stream.codec ?: "aac"} ${stream.kbps ?: "?"}kbps hls=${stream.isHls}")
        return SourceStream(
            url = stream.url,
            format = StreamFormat(
                codec = stream.codec ?: "aac",
                kbps = stream.kbps,
            ),
            isPreview = stream.snipped,
        )
    }
}
