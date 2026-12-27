package com.music.bitchord.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RssFeed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.runtime.setValue
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.R
import com.music.bitchord.auth.clearSoundCloudWebSession
import com.music.bitchord.data.compactCount
import com.music.bitchord.data.model.CatalogSource
import com.music.bitchord.data.settings.AppSettings
import com.music.bitchord.data.soundcloud.SoundCloudPlaylist
import com.music.bitchord.data.soundcloud.SoundCloudRepository
import com.music.bitchord.data.soundcloud.SoundCloudSelection
import com.music.bitchord.data.soundcloud.SoundCloudService
import com.music.bitchord.data.soundcloud.SoundCloudUser

/**
 * SoundCloud hub: optional SoundCloud account (Liked Tracks & user playlists)
 * plus curated public SoundCloud selections that work without signing in.
 */
private val ScPlaylistCardShape = RoundedCornerShape(10.dp)

@Composable
fun SoundCloudLibraryScreen(
    onOpenPlaylist: (id: String, title: String, subtitle: String, artworkUrl: String?) -> Unit,
    onOpenArtist: ((artistId: String, name: String, subtitle: String, artworkUrl: String?) -> Unit)? = null,
    onOpenLogin: () -> Unit,
    onSwitchPrimary: (() -> Unit)? = null,
    contentPadding: PaddingValues,
    modifier: Modifier = Modifier,
) {
    val token by AppSettings.soundCloudOAuthToken.collectAsStateWithLifecycle()
    val activeCatalog by AppSettings.catalogSource.collectAsStateWithLifecycle()
    var me by remember { mutableStateOf(SoundCloudRepository.me.value) }
    var myPlaylists by remember { mutableStateOf<List<SoundCloudPlaylist>>(emptyList()) }
    var myAlbums by remember { mutableStateOf<List<SoundCloudPlaylist>>(emptyList()) }
    var selections by remember { mutableStateOf<List<SoundCloudSelection>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { mutableIntStateOf(0) }
    val uniqueMyPlaylists = remember(myPlaylists) { myPlaylists.distinctBy { it.id } }
    val uniqueMyAlbums = remember(myAlbums) { myAlbums.distinctBy { it.id } }
    val uniqueSelections = remember(selections) {
        selections.distinctBy { it.id }.map { sel ->
            sel.copy(playlists = sel.playlists.distinctBy { it.id })
        }
    }

    LaunchedEffect(token, refreshKey) {
        loading = true
        error = null
        var firstError: String? = null
        if (token.isNotBlank()) {
            val meResult = runCatching { SoundCloudService.me() }
            val user = meResult.getOrNull()
            meResult.onFailure { firstError = it.message }
            if (user != null) {
                me = user
                SoundCloudRepository.updateMe(user)
                coroutineScope {
                    val createdDef = async { runCatching { SoundCloudService.myCreatedPlaylists(user.id) } }
                    val likedDef = async { runCatching { SoundCloudService.myLikedPlaylists(user.id) } }
                    val createdRes = createdDef.await()
                    val likedRes = likedDef.await()
                    createdRes.onFailure { if (firstError == null) firstError = it.message }
                    likedRes.onFailure { if (firstError == null) firstError = it.message }
                    val created = createdRes.getOrDefault(emptyList())
                    val liked = likedRes.getOrDefault(emptyList())
                    val all = (created + liked).distinctBy { it.id }
                    myPlaylists = all.filterNot { it.isAlbum }
                    myAlbums = all.filter { it.isAlbum }
                }
            } else {
                me = null
                myPlaylists = emptyList()
                myAlbums = emptyList()
            }
        } else {
            me = null
            myPlaylists = emptyList()
            myAlbums = emptyList()
        }
        runCatching { SoundCloudService.selections() }
            .onSuccess { selections = it }
            .onFailure {
                if (firstError == null) firstError = it.message
            }
        if (myPlaylists.isEmpty() && myAlbums.isEmpty() && selections.isEmpty()) {
            error = firstError
        } else if (token.isNotBlank() && me == null) {
            error = firstError
        }
        loading = false
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 14.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Cloud,
                    contentDescription = null,
                    tint = Color(0xFFFF5500),
                    modifier = Modifier.size(34.dp),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.soundcloud),
                    style = MaterialTheme.typography.displayLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
        }

        item {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 6.dp),
            ) {
                if (token.isBlank()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(
                            text = stringResource(R.string.soundcloud_connect_subtitle),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(Modifier.height(12.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(onClick = onOpenLogin) {
                                Text(stringResource(R.string.soundcloud_sign_in), maxLines = 1, softWrap = false)
                            }
                            if (activeCatalog != CatalogSource.SOUNDCLOUD && onSwitchPrimary != null) {
                                OutlinedButton(onClick = onSwitchPrimary) {
                                    Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.soundcloud_use_primary), maxLines = 1, softWrap = false)
                                }
                            }
                        }
                    }
                } else {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .then(
                                    if (me != null && onOpenArtist != null) {
                                        Modifier.clickable {
                                            val currentMe = me ?: return@clickable
                                            onOpenArtist(
                                                currentMe.id,
                                                currentMe.name,
                                                "@${currentMe.handle}",
                                                currentMe.avatarUrl,
                                            )
                                        }
                                    } else {
                                        Modifier
                                    },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = me?.name ?: stringResource(R.string.connected),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onBackground,
                                )
                                val profileMeta = listOfNotNull(
                                    me?.handle?.takeIf { it.isNotBlank() }?.let { "@$it" },
                                    me?.followersCount?.let { "${compactCount(it.toString())} followers" },
                                    me?.followingsCount?.let { "${compactCount(it.toString())} following" },
                                ).joinToString(" · ")
                                if (profileMeta.isNotBlank()) {
                                    Text(
                                        text = profileMeta,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (me != null && onOpenArtist != null) {
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        val currentMe = me ?: return@OutlinedButton
                                        onOpenArtist(
                                            currentMe.id,
                                            currentMe.name,
                                            "@${currentMe.handle}",
                                            currentMe.avatarUrl,
                                        )
                                    },
                                ) {
                                    Icon(Icons.Rounded.Person, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("My Profile", maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = {
                                    onOpenPlaylist(
                                        "likes",
                                        "Liked Tracks",
                                        me?.name ?: "SoundCloud",
                                        me?.avatarUrl,
                                    )
                                },
                            ) {
                                Icon(Icons.Rounded.Favorite, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.soundcloud_liked_tracks), maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = {
                                    clearSoundCloudWebSession()
                                    AppSettings.setSoundCloudOAuthToken("")
                                },
                            ) {
                                Text(stringResource(R.string.soundcloud_disconnect), maxLines = 1, softWrap = false)
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedButton(
                                onClick = {
                                    onOpenPlaylist("stream", "Stream", me?.name ?: "SoundCloud", me?.avatarUrl)
                                },
                            ) {
                                Icon(Icons.Rounded.RssFeed, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.soundcloud_stream), maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = {
                                    onOpenPlaylist("reposts", "Reposts", me?.name ?: "SoundCloud", me?.avatarUrl)
                                },
                            ) {
                                Icon(Icons.Rounded.Repeat, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.soundcloud_reposts), maxLines = 1, softWrap = false)
                            }
                            OutlinedButton(
                                onClick = {
                                    onOpenPlaylist("history", "Listening History", me?.name ?: "SoundCloud", me?.avatarUrl)
                                },
                            ) {
                                Icon(Icons.Rounded.History, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.soundcloud_history), maxLines = 1, softWrap = false)
                            }
                        }
                        if (activeCatalog != CatalogSource.SOUNDCLOUD && onSwitchPrimary != null) {
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(onClick = onSwitchPrimary) {
                                Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.soundcloud_use_primary), maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
        }

        if (loading) {
            item {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }
        }

        error?.let { message ->
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(12.dp))
                    OutlinedButton(onClick = { refreshKey++ }) {
                        Text(stringResource(R.string.retry), maxLines = 1, softWrap = false)
                    }
                }
            }
        }

        if (uniqueMyPlaylists.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.playlists),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
                )
            }
            items(uniqueMyPlaylists, key = { "mine:${it.id}" }) { playlist ->
                SoundCloudPlaylistRow(playlist) {
                    onOpenPlaylist(
                        playlist.id,
                        playlist.title,
                        playlist.owner ?: "SoundCloud",
                        playlist.artworkUrl,
                    )
                }
            }
        }

        if (uniqueMyAlbums.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.albums),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp),
                )
            }
            items(uniqueMyAlbums, key = { "album:${it.id}" }) { album ->
                SoundCloudPlaylistRow(album, isAlbum = true) {
                    onOpenPlaylist(
                        album.id,
                        album.title,
                        album.owner ?: "SoundCloud",
                        album.artworkUrl,
                    )
                }
            }
        }

        items(uniqueSelections, key = { "sel:${it.id}" }) { selection ->
            Column(Modifier.padding(top = 18.dp)) {
                Text(
                    text = selection.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.padding(horizontal = 20.dp),
                )
                selection.description?.let { desc ->
                    Text(
                        text = desc,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                    )
                }
                Spacer(Modifier.height(10.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(
                        selection.playlists,
                        key = { "${selection.id}:${it.id}" },
                        contentType = { "sc_playlist_card" },
                    ) { playlist ->
                        Column(
                            modifier = Modifier
                                .width(148.dp)
                                .clickable {
                                    onOpenPlaylist(
                                        playlist.id,
                                        playlist.title,
                                        playlist.owner ?: "SoundCloud",
                                        playlist.artworkUrl,
                                    )
                                },
                        ) {
                            Surface(
                                shape = ScPlaylistCardShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(148.dp),
                            ) {
                                if (playlist.artworkUrl != null) {
                                    AsyncImage(
                                        model = playlist.artworkUrl,
                                        contentDescription = null,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Icon(
                                            Icons.Rounded.QueueMusic,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(36.dp),
                                        )
                                    }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = playlist.title,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            playlist.owner?.let { owner ->
                                Text(
                                    text = owner,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SoundCloudPlaylistRow(
    playlist: SoundCloudPlaylist,
    isAlbum: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier.size(54.dp),
        ) {
            if (playlist.artworkUrl != null) {
                AsyncImage(
                    model = playlist.artworkUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(8.dp)),
                )
            } else {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Icon(
                        if (isAlbum) Icons.Rounded.Album else Icons.Rounded.QueueMusic,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(
                playlist.owner,
                playlist.trackCount.takeIf { it > 0 }?.let { "$it tracks" },
            ).joinToString(" · ")
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
