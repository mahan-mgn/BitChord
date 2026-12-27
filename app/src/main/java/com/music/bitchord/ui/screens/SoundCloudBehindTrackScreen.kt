package com.music.bitchord.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Explicit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.ShoppingBag
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.data.compactCount
import com.music.bitchord.data.model.Song
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.soundcloud.SoundCloudComment
import com.music.bitchord.data.soundcloud.SoundCloudRepository
import com.music.bitchord.data.soundcloud.SoundCloudService
import com.music.bitchord.data.soundcloud.SoundCloudTrack
import com.music.bitchord.data.sources.SourceRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.Locale

private val ScOrange = Color(0xFFFF5500)
private val ScOrangeSoft = Color(0x28FF5500)
private val CardShape = RoundedCornerShape(18.dp)
private val TagShape = CircleShape

private val UrlPattern = Regex("""https?://[^\s<>"'`]+""", RegexOption.IGNORE_CASE)
private val TagTokenPattern = Regex(""""[^"]+"|\S+""")

internal fun parseSoundCloudTags(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return TagTokenPattern.findAll(raw)
        .map { it.value.trim().trim('"').trim() }
        .filter { it.isNotBlank() }
        .distinctBy { it.lowercase(Locale.ROOT) }
        .toList()
}

internal fun formatSoundCloudLicense(raw: String?): String? {
    val value = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return when (value.lowercase(Locale.ROOT)) {
        "all-rights-reserved" -> "All Rights Reserved"
        "cc-by" -> "Creative Commons BY"
        "cc-by-sa" -> "Creative Commons BY-SA"
        "cc-by-nd" -> "Creative Commons BY-ND"
        "cc-by-nc" -> "Creative Commons BY-NC"
        "cc-by-nc-sa" -> "Creative Commons BY-NC-SA"
        "cc-by-nc-nd" -> "Creative Commons BY-NC-ND"
        "cc0", "public-domain" -> "Public Domain (CC0)"
        else -> value.replace('-', ' ').replaceFirstChar { it.uppercase(Locale.ROOT) }
    }
}

private fun formatDurationSec(durationSec: Int?): String? {
    val sec = durationSec?.takeIf { it > 0 } ?: return null
    val h = sec / 3600
    val m = (sec % 3600) / 60
    val s = sec % 60
    return if (h > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s)
    } else {
        String.format(Locale.ROOT, "%d:%02d", m, s)
    }
}

private fun formatTimestampMs(ms: Long): String {
    val s = (ms / 1000L).coerceAtLeast(0L)
    return String.format(Locale.ROOT, "%d:%02d", s / 60L, s % 60L)
}

private fun formatRelativeTime(iso: String?): String? {
    if (iso.isNullOrBlank()) return null
    val ms = runCatching { java.time.Instant.parse(iso).toEpochMilli() }.getOrNull() ?: return null
    val diffSec = ((System.currentTimeMillis() - ms) / 1000L).coerceAtLeast(0L)
    return when {
        diffSec < 60L -> "now"
        diffSec < 3600L -> "${diffSec / 60L}m"
        diffSec < 86400L -> "${diffSec / 3600L}h"
        diffSec < 2592000L -> "${diffSec / 86400L}d"
        diffSec < 31536000L -> "${diffSec / 2592000L}mo"
        else -> "${diffSec / 31536000L}y"
    }
}

private fun hostOf(url: String): String =
    runCatching { Uri.parse(url).host?.removePrefix("www.")?.ifBlank { url } ?: url }.getOrDefault(url)

private fun copyToClipboard(context: Context, label: String, value: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, context.getString(R.string.soundcloud_copied_value, label), Toast.LENGTH_SHORT).show()
}

private fun openUrl(context: Context, url: String) {
    runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }.onFailure {
        copyToClipboard(context, "URL", url)
    }
}

private fun linkifyDescription(text: String, linkColor: Color): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    for (match in UrlPattern.findAll(text)) {
        val raw = match.value
        val cleaned = raw.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '"', '\'')
        if (match.range.first > cursor) append(text.substring(cursor, match.range.first))
        if (cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true)) {
            pushLink(
                LinkAnnotation.Url(
                    url = cleaned,
                    styles = TextLinkStyles(
                        style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline),
                    ),
                ),
            )
            append(cleaned)
            pop()
            if (cleaned.length < raw.length) append(raw.substring(cleaned.length))
        } else {
            append(raw)
        }
        cursor = match.range.last + 1
    }
    if (cursor < text.length) append(text.substring(cursor))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SoundCloudBehindTrackScreen(
    trackId: String,
    fallbackTitle: String?,
    currentVideoId: String?,
    onPlayTrack: (Song) -> Unit,
    onPlayRelated: (songs: List<Song>, index: Int) -> Unit,
    onStartRadio: (Song) -> Unit,
    onOpenArtist: (artistId: String, name: String, subtitle: String, artworkUrl: String?) -> Unit,
    onOpenRelated: (trackId: String, title: String, artist: String) -> Unit,
    onSeekCurrentTrack: (positionMs: Long) -> Unit,
    onSearchTag: ((tag: String) -> Unit)? = null,
    onRequireSignIn: () -> Unit,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scToken by AppSettings.soundCloudOAuthToken.collectAsStateWithLifecycle()
    val scSignedIn = scToken.isNotBlank()
    val likedIds by SoundCloudRepository.likedTrackIds.collectAsStateWithLifecycle()
    val repostedIds by SoundCloudRepository.repostedTrackIds.collectAsStateWithLifecycle()
    val followingIds by SoundCloudRepository.followingIds.collectAsStateWithLifecycle()

    var retry by remember(trackId) { mutableIntStateOf(0) }
    var track by remember(trackId) { mutableStateOf(SoundCloudService.cachedTrack(trackId)) }
    var comments by remember(trackId) { mutableStateOf<List<SoundCloudComment>>(emptyList()) }
    var related by remember(trackId) { mutableStateOf<List<SoundCloudTrack>>(emptyList()) }
    var loading by remember(trackId) { mutableStateOf(track == null) }
    var error by remember(trackId) { mutableStateOf<String?>(null) }
    var descriptionExpanded by remember(trackId) { mutableStateOf(false) }
    var commentsExpanded by remember(trackId) { mutableStateOf(false) }
    var pendingSeekMs by remember(trackId) { mutableStateOf<Long?>(null) }

    LaunchedEffect(trackId, retry) {
        if (track == null) loading = true
        error = null
        coroutineScope {
            val detailsDef = async { runCatching { SoundCloudService.trackDetails(trackId) } }
            val commentsDef = async {
                runCatching { SoundCloudService.trackComments(trackId, limit = SoundCloudService.DEFAULT_COMMENTS_LIMIT) }
                    .getOrDefault(emptyList())
            }
            val relatedDef = async {
                runCatching {
                    SoundCloudService.filterVisibleTracks(SoundCloudService.relatedTracks(trackId, limit = 8))
                }.getOrDefault(emptyList())
            }
            val detailsRes = detailsDef.await()
            detailsRes.onSuccess { loaded ->
                if (loaded != null) {
                    track = loaded
                } else if (track == null) {
                    error = context.getString(R.string.soundcloud_behind_load_error)
                }
            }.onFailure { err ->
                if (track == null) {
                    error = err.message ?: context.getString(R.string.soundcloud_behind_load_error)
                }
            }
            comments = commentsDef.await()
            related = relatedDef.await()
            loading = false
        }
    }

    val surfaceColor = MaterialTheme.colorScheme.surface
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
    val onSurface = MaterialTheme.colorScheme.onSurface
    val muted = onSurface.copy(alpha = 0.62f)
    val dividerColor = onSurface.copy(alpha = 0.08f)

    if (loading && track == null) {
        Box(
            modifier = modifier.fillMaxSize().padding(contentPadding),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = ScOrange)
        }
        return
    }

    val currentTrack = track
    if (currentTrack == null) {
        Box(
            modifier = modifier.fillMaxSize().padding(contentPadding).padding(horizontal = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = muted, modifier = Modifier.size(36.dp))
                Text(
                    text = error ?: fallbackTitle ?: stringResource(R.string.soundcloud_behind_load_error),
                    style = MaterialTheme.typography.bodyLarge,
                    color = onSurface,
                    textAlign = TextAlign.Center,
                )
                Button(
                    onClick = { retry++ },
                    colors = ButtonDefaults.buttonColors(containerColor = ScOrange, contentColor = Color.White),
                ) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
        return
    }

    val trackKey = remember(currentTrack.id) {
        SourceRegistry.trackKey(SourceRegistry.SOUNDCLOUD_CONFIG_ID, currentTrack.id)
    }
    val isCurrentPlaying = currentVideoId == trackKey
    LaunchedEffect(isCurrentPlaying, pendingSeekMs) {
        val target = pendingSeekMs
        if (isCurrentPlaying && target != null) {
            pendingSeekMs = null
            onSeekCurrentTrack(target)
        }
    }
    val isLiked = currentTrack.id in likedIds
    val isReposted = currentTrack.id in repostedIds
    val artistId = currentTrack.artistId
    val isFollowing = artistId != null && artistId in followingIds
    val tags = remember(currentTrack.tagList) { parseSoundCloudTags(currentTrack.tagList) }
    val pm = currentTrack.publisherMetadata
    val releaseYear = remember(currentTrack.releaseDate, currentTrack.createdAt) {
        (currentTrack.releaseDate ?: currentTrack.createdAt)?.take(4)?.takeIf { it.length == 4 && it.all(Char::isDigit) }
    }
    val relatedSongs = remember(related) { related.map { it.toSong() } }
    val song = remember(currentTrack) { currentTrack.toSong() }

    val creditRows = remember(currentTrack) {
        buildList {
            val artistNames = SoundCloudService.splitArtistNames(currentTrack.artist)
            if (artistNames.isNotEmpty()) add(Triple("Artist", artistNames.joinToString(", "), false))
            currentTrack.uploaderName?.takeIf {
                it.isNotBlank() && !it.equals(currentTrack.artist, ignoreCase = true)
            }?.let { add(Triple("Uploaded by", it, false)) }
            pm?.writerComposer?.let { add(Triple("Writer / Composer", it, false)) }
            currentTrack.labelName?.let { add(Triple("Label", it, false)) }
            pm?.publisher?.let { add(Triple("Publisher", it, false)) }
        }
    }

    val specRows = remember(currentTrack) {
        buildList {
            (pm?.albumTitle ?: pm?.releaseTitle)?.let { add(Triple("Release / Album", it, false)) }
            currentTrack.genre?.let { add(Triple("Genre", it, false)) }
            currentTrack.releaseDate?.let { add(Triple("Release date", it, false)) }
            currentTrack.createdAt?.takeIf { it != currentTrack.releaseDate }?.let { add(Triple("Uploaded", it, false)) }
            currentTrack.lastModified?.takeIf { it != currentTrack.createdAt && it != currentTrack.releaseDate }
                ?.let { add(Triple("Last updated", it, false)) }
            formatDurationSec(currentTrack.durationSec)?.let { add(Triple("Duration", it, false)) }
            currentTrack.bpm?.let { add(Triple("BPM", "$it", false)) }
            currentTrack.keySignature?.let { add(Triple("Key", it, false)) }
            formatSoundCloudLicense(currentTrack.license)?.let { add(Triple("License", it, false)) }
            pm?.pLine?.let { add(Triple("℗ Line", it, false)) }
            pm?.cLine?.let { add(Triple("© Line", it, false)) }
            pm?.isrc?.let { add(Triple("ISRC", it, true)) }
            pm?.upcOrEan?.let { add(Triple("UPC / EAN", it, true)) }
            currentTrack.sharing?.let {
                add(Triple("Visibility", it.replaceFirstChar { c -> c.uppercase(Locale.ROOT) }, false))
            }
            if (currentTrack.downloadable) add(Triple("Downloads", "Enabled on SoundCloud", false))
            if (pm?.explicit == true) add(Triple("Content rating", "Explicit", false))
            add(Triple("Track ID", currentTrack.id, true))
            currentTrack.permalinkUrl?.let { add(Triple("SoundCloud URL", it, true)) }
        }
    }

    val sortedComments = remember(comments) {
        comments.sortedWith(compareBy<SoundCloudComment> { it.timestampMs == null }.thenBy { it.timestampMs ?: Long.MAX_VALUE })
    }

    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Hero header
        item(key = "hero") {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0f to ScOrange.copy(alpha = 0.16f),
                            0.75f to surfaceColor.copy(alpha = 0f),
                            1f to surfaceColor.copy(alpha = 0f),
                        ),
                    )
                    .padding(
                        start = 20.dp,
                        end = 20.dp,
                        top = contentPadding.calculateTopPadding() + 12.dp,
                        bottom = 12.dp,
                    ),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier
                            .size(164.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (!currentTrack.artworkUrl.isNullOrBlank()) {
                            AsyncImage(
                                model = currentTrack.artworkUrl,
                                contentDescription = currentTrack.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(Icons.Rounded.Album, contentDescription = null, tint = muted, modifier = Modifier.size(56.dp))
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    Text(
                        text = currentTrack.title,
                        style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.Bold),
                        color = onSurface,
                        textAlign = TextAlign.Center,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )

                    Spacer(Modifier.height(4.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !artistId.isNullOrBlank()) {
                                if (!artistId.isNullOrBlank()) {
                                    onOpenArtist(
                                        artistId,
                                        currentTrack.uploaderName ?: currentTrack.artist,
                                        context.getString(R.string.artist),
                                        currentTrack.artistAvatarUrl,
                                    )
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = currentTrack.artist,
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                            color = onSurface.copy(alpha = 0.8f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (currentTrack.artistVerified) {
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                Icons.Rounded.Verified,
                                contentDescription = null,
                                tint = ScOrange,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }

                    // Compact metadata pills
                    FlowRow(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        currentTrack.genre?.let {
                            MetaPill(label = it, container = ScOrangeSoft, content = ScOrange)
                        }
                        releaseYear?.let {
                            MetaPill(label = it, container = surfaceVariant, content = onSurface.copy(alpha = 0.82f))
                        }
                        formatDurationSec(currentTrack.durationSec)?.let {
                            MetaPill(label = it, container = surfaceVariant, content = onSurface.copy(alpha = 0.82f))
                        }
                        if (currentTrack.snipped) {
                            MetaPill(label = "30s Preview", container = Color(0x33F59E0B), content = Color(0xFFF59E0B))
                        }
                        if (pm?.explicit == true) {
                            Row(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(surfaceVariant)
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Icon(Icons.Rounded.Explicit, contentDescription = null, tint = onSurface.copy(alpha = 0.82f), modifier = Modifier.size(13.dp))
                                Text("Explicit", style = MaterialTheme.typography.labelSmall, color = onSurface.copy(alpha = 0.82f))
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    // Action buttons row
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Button(
                            onClick = { onPlayTrack(song) },
                            colors = ButtonDefaults.buttonColors(containerColor = ScOrange, contentColor = Color.White),
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 10.dp),
                        ) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(4.dp))
                            Text(stringResource(R.string.play), fontWeight = FontWeight.SemiBold)
                        }

                        CircleActionButton(
                            icon = if (isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                            contentDescription = stringResource(if (isLiked) R.string.soundcloud_liked else R.string.like),
                            active = isLiked,
                            onClick = {
                                if (!scSignedIn) {
                                    onRequireSignIn()
                                } else {
                                    scope.launch {
                                        SoundCloudRepository.setTrackLike(currentTrack.id, !isLiked).onFailure { err ->
                                            val msg = err.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.failed)
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                }
                            },
                        )

                        CircleActionButton(
                            icon = Icons.Rounded.Repeat,
                            contentDescription = stringResource(if (isReposted) R.string.soundcloud_reposted else R.string.soundcloud_repost),
                            active = isReposted,
                            onClick = {
                                if (!scSignedIn) {
                                    onRequireSignIn()
                                } else {
                                    scope.launch {
                                        SoundCloudRepository.setTrackRepost(currentTrack.id, !isReposted).fold(
                                            onSuccess = {
                                                Toast.makeText(
                                                    context,
                                                    context.getString(
                                                        if (isReposted) R.string.soundcloud_repost_removed
                                                        else R.string.soundcloud_repost_added,
                                                    ),
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            },
                                            onFailure = { err ->
                                                val msg = err.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.failed)
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            },
                                        )
                                    }
                                }
                            },
                        )

                        CircleActionButton(
                            icon = Icons.Rounded.Radio,
                            contentDescription = stringResource(R.string.start_radio),
                            active = false,
                            onClick = { onStartRadio(song) },
                        )

                        CircleActionButton(
                            icon = Icons.Rounded.Share,
                            contentDescription = stringResource(R.string.share),
                            active = false,
                            onClick = {
                                val url = currentTrack.permalinkUrl ?: SoundCloudService.trackShareUrl(trackKey)
                                val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, url)
                                }
                                context.startActivity(Intent.createChooser(sendIntent, currentTrack.title))
                            },
                        )
                    }
                }
            }
        }

        // Engagement stats card
        item(key = "stats") {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                shape = CardShape,
                color = surfaceVariant,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp, horizontal = 8.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    StatCell(
                        label = stringResource(R.string.soundcloud_plays),
                        value = currentTrack.playbackCount?.let { compactCount(it.toString()) } ?: "—",
                        modifier = Modifier.weight(1f),
                    )
                    StatCell(
                        label = stringResource(R.string.song_info_likes),
                        value = currentTrack.likesCount?.let { compactCount(it.toString()) } ?: "—",
                        modifier = Modifier.weight(1f),
                    )
                    StatCell(
                        label = stringResource(R.string.soundcloud_reposts),
                        value = currentTrack.repostsCount?.let { compactCount(it.toString()) } ?: "—",
                        modifier = Modifier.weight(1f),
                    )
                    StatCell(
                        label = stringResource(R.string.song_info_comments),
                        value = currentTrack.commentCount?.let { compactCount(it.toString()) } ?: "—",
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        // Artist / Creator card
        if (!artistId.isNullOrBlank()) {
            item(key = "artist") {
                val location = listOfNotNull(currentTrack.artistCity, currentTrack.artistCountryCode).joinToString(", ")
                val subtitle = buildList {
                    currentTrack.artistFollowersCount?.let {
                        add(context.getString(R.string.soundcloud_followers_format, compactCount(it.toString())))
                    }
                    if (location.isNotBlank()) add(location)
                    currentTrack.artistHandle?.let { add("@$it") }
                }.joinToString(" · ")

                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(CardShape)
                        .clickable {
                            onOpenArtist(
                                artistId,
                                currentTrack.uploaderName ?: currentTrack.artist,
                                subtitle.ifBlank { context.getString(R.string.artist) },
                                currentTrack.artistAvatarUrl,
                            )
                        },
                    shape = CardShape,
                    color = surfaceVariant,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(onSurface.copy(alpha = 0.08f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (!currentTrack.artistAvatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = currentTrack.artistAvatarUrl,
                                    contentDescription = currentTrack.artist,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            } else {
                                Icon(Icons.Rounded.Person, contentDescription = null, tint = muted)
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = currentTrack.uploaderName ?: currentTrack.artist,
                                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (currentTrack.artistVerified) {
                                    Spacer(Modifier.width(4.dp))
                                    Icon(Icons.Rounded.Verified, contentDescription = null, tint = ScOrange, modifier = Modifier.size(16.dp))
                                }
                            }
                            if (subtitle.isNotBlank()) {
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        if (scSignedIn) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        SoundCloudRepository.setFollowUser(artistId, !isFollowing).onFailure { err ->
                                            val msg = err.message?.takeIf { it.isNotBlank() } ?: context.getString(R.string.failed)
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                                modifier = Modifier.height(34.dp),
                            ) {
                                Text(
                                    text = stringResource(if (isFollowing) R.string.soundcloud_following else R.string.soundcloud_follow),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (isFollowing) onSurface else ScOrange,
                                )
                            }
                        } else {
                            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = muted)
                        }
                    }
                }
            }
        }

        // Description ("Behind this track" story)
        currentTrack.description?.let { desc ->
            item(key = "description") {
                SectionCard(title = stringResource(R.string.soundcloud_description), surfaceVariant = surfaceVariant) {
                    val linkified = remember(desc, ScOrange) { linkifyDescription(desc, ScOrange) }
                    val canExpand = desc.length > 260 || desc.count { it == '\n' } >= 5
                    Text(
                        text = linkified,
                        style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
                        color = onSurface.copy(alpha = 0.88f),
                        maxLines = if (descriptionExpanded) Int.MAX_VALUE else 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (canExpand) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(
                                if (descriptionExpanded) R.string.soundcloud_show_less else R.string.soundcloud_read_more,
                            ),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = ScOrange,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { descriptionExpanded = !descriptionExpanded }
                                .padding(vertical = 4.dp),
                        )
                    }
                }
            }
        }

        // Purchase / Buy Link card
        currentTrack.purchaseUrl?.let { purchaseUrl ->
            item(key = "purchase") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(CardShape)
                        .clickable { openUrl(context, purchaseUrl) },
                    shape = CardShape,
                    color = ScOrangeSoft,
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(
                            modifier = Modifier.size(40.dp).clip(CircleShape).background(ScOrange.copy(alpha = 0.2f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(Icons.Rounded.ShoppingBag, contentDescription = null, tint = ScOrange, modifier = Modifier.size(20.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = currentTrack.purchaseTitle ?: stringResource(R.string.soundcloud_buy_link),
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = hostOf(purchaseUrl),
                                style = MaterialTheme.typography.bodySmall,
                                color = ScOrange,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = ScOrange, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }

        // Tags
        if (tags.isNotEmpty()) {
            item(key = "tags") {
                SectionCard(title = stringResource(R.string.soundcloud_tags), surfaceVariant = surfaceVariant) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        tags.forEach { tag ->
                            Box(
                                modifier = Modifier
                                    .clip(TagShape)
                                    .background(onSurface.copy(alpha = 0.08f))
                                    .clickable {
                                        if (onSearchTag != null) onSearchTag(tag)
                                        else copyToClipboard(context, "Tag", tag)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text(
                                    text = "#$tag",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = onSurface.copy(alpha = 0.88f),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Credits card
        if (creditRows.isNotEmpty()) {
            item(key = "credits") {
                SectionCard(title = stringResource(R.string.soundcloud_credits), surfaceVariant = surfaceVariant) {
                    creditRows.forEachIndexed { idx, (label, value, copyable) ->
                        if (idx > 0) HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 8.dp))
                        DetailKeyValueRow(
                            label = label,
                            value = value,
                            copyable = copyable,
                            onCopy = { copyToClipboard(context, label, value) },
                        )
                    }
                }
            }
        }

        // Track Specifications & Licensing card
        item(key = "specs") {
            SectionCard(title = stringResource(R.string.soundcloud_track_details), surfaceVariant = surfaceVariant) {
                specRows.forEachIndexed { idx, (label, value, copyable) ->
                    if (idx > 0) HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 8.dp))
                    DetailKeyValueRow(
                        label = label,
                        value = value,
                        copyable = copyable,
                        onCopy = { copyToClipboard(context, label, value) },
                    )
                }
            }
        }

        // Timed Comments preview
        if (sortedComments.isNotEmpty()) {
            item(key = "comments") {
                val displayedComments = if (commentsExpanded) sortedComments else sortedComments.take(10)
                val headerCount = currentTrack.commentCount?.takeIf { it >= comments.size } ?: comments.size
                SectionCard(
                    title = "${stringResource(R.string.song_info_comments)} ($headerCount)",
                    surfaceVariant = surfaceVariant,
                    trailing = if (sortedComments.size > 10) {
                        {
                            Text(
                                text = if (commentsExpanded) "Show less" else "Show all (${sortedComments.size})",
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                color = ScOrange,
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .clickable { commentsExpanded = !commentsExpanded }
                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    } else null,
                ) {
                    displayedComments.forEachIndexed { idx, comment ->
                        if (idx > 0) HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.Top,
                        ) {
                            if (!comment.authorAvatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = comment.authorAvatarUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(30.dp).clip(CircleShape).background(onSurface.copy(alpha = 0.08f)),
                                )
                            } else {
                                Box(
                                    modifier = Modifier.size(30.dp).clip(CircleShape).background(onSurface.copy(alpha = 0.1f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = comment.author.take(1).uppercase(Locale.ROOT),
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = onSurface.copy(alpha = 0.78f),
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = comment.author,
                                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                                        color = onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    comment.timestampMs?.let { ts ->
                                        Text(
                                            text = "at ${formatTimestampMs(ts)}",
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                            color = ScOrange,
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(ScOrangeSoft)
                                                .clickable {
                                                    if (isCurrentPlaying) {
                                                        onSeekCurrentTrack(ts)
                                                    } else {
                                                        pendingSeekMs = ts
                                                        onPlayTrack(song)
                                                    }
                                                }
                                                .padding(horizontal = 6.dp, vertical = 1.dp),
                                        )
                                    }
                                    formatRelativeTime(comment.createdAt)?.let { rel ->
                                        Text(
                                            text = rel,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = muted,
                                        )
                                    }
                                }
                                Text(
                                    text = comment.body,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        textDirection = TextDirection.Content,
                                    ),
                                    color = onSurface.copy(alpha = 0.84f),
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                        }
                    }
                }
            }
        }

        // Related tracks section
        if (relatedSongs.isNotEmpty()) {
            item(key = "related") {
                SectionCard(
                    title = stringResource(R.string.soundcloud_related_tracks),
                    surfaceVariant = surfaceVariant,
                    trailing = {
                        Text(
                            text = stringResource(R.string.soundcloud_see_all),
                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = ScOrange,
                            modifier = Modifier
                                .clip(CircleShape)
                                .clickable { onOpenRelated(currentTrack.id, currentTrack.title, currentTrack.artist) }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    },
                ) {
                    relatedSongs.take(6).forEachIndexed { idx, relSong ->
                        if (idx > 0) HorizontalDivider(color = dividerColor, modifier = Modifier.padding(vertical = 6.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPlayRelated(relatedSongs, idx) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)).background(onSurface.copy(alpha = 0.08f)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (!relSong.thumbnailUrl.isNullOrBlank()) {
                                    AsyncImage(
                                        model = relSong.thumbnailUrl,
                                        contentDescription = relSong.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = muted, modifier = Modifier.size(20.dp))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = relSong.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = listOfNotNull(relSong.artist.takeIf { it.isNotBlank() }, relSong.durationText)
                                        .joinToString(" • "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = muted,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = muted, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }

        // Open on SoundCloud button
        currentTrack.permalinkUrl?.let { url ->
            item(key = "open_sc") {
                OutlinedButton(
                    onClick = { openUrl(context, url) },
                    shape = CircleShape,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                ) {
                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, tint = ScOrange, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.soundcloud_open_on_soundcloud), color = ScOrange, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun MetaPill(label: String, container: Color, content: Color) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(container)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
            color = content,
            maxLines = 1,
        )
    }
}

@Composable
private fun CircleActionButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .size(42.dp)
            .clip(CircleShape)
            .background(if (active) ScOrangeSoft else onSurface.copy(alpha = 0.08f))
            .then(if (active) Modifier.border(1.dp, ScOrange.copy(alpha = 0.45f), CircleShape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = if (active) ScOrange else onSurface.copy(alpha = 0.85f),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun StatCell(label: String, value: String, modifier: Modifier = Modifier) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
            color = onSurface,
            maxLines = 1,
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = onSurface.copy(alpha = 0.6f),
            maxLines = 1,
        )
    }
}

@Composable
private fun SectionCard(
    title: String,
    surfaceVariant: Color,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        shape = CardShape,
        color = surfaceVariant,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                trailing?.invoke()
            }
            content()
        }
    }
}

@Composable
private fun DetailKeyValueRow(
    label: String,
    value: String,
    copyable: Boolean,
    onCopy: () -> Unit,
) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (copyable) Modifier.clickable(onClick = onCopy) else Modifier),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = onSurface.copy(alpha = 0.6f),
            modifier = Modifier.widthIn(min = 76.dp, max = 104.dp),
        )
        Spacer(Modifier.width(10.dp))
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                color = onSurface,
                textAlign = TextAlign.End,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (copyable) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    imageVector = Icons.Rounded.ContentCopy,
                    contentDescription = "Copy $label",
                    tint = onSurface.copy(alpha = 0.45f),
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}
