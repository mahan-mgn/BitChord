package com.music.bitchord.ui.player

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.music.bitchord.playback.PlaybackPosition
import com.music.bitchord.ui.components.MENU_FROST_ALPHA
import com.music.bitchord.ui.components.MenuFrostDark
import com.music.bitchord.ui.components.liveMenuFrost
import com.music.bitchord.ui.haptics.Haptic
import com.music.bitchord.ui.haptics.rememberHaptics
import com.music.bitchord.ui.utils.containSheetGestures
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private val SheetShape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
private val ScrimColor = Color.Black.copy(alpha = 0.5f)
private val SheetMaxWidth = 640.dp
private const val DismissDragFraction = 0.25f

private fun formatCommentTimestamp(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return String.format(Locale.ROOT, "%d:%02d", min, sec)
}

@Composable
internal fun CommentsPill(
    count: Int,
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    overlayOpen: () -> Boolean = { false },
    showWhenEmpty: Boolean = false,
) {
    if (count <= 0 && !showWhenEmpty) return
    val reduceDynamicBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val autoMixHold = rememberAutoMixFrostHold()
    val haptics = rememberHaptics()
    val shape = CircleShape
    val chrome = LocalPlayerChrome.current
    Box(
        modifier = modifier
            .padding(top = 8.dp)
            .clip(shape)
            .glassFrost(hazeState, flat = reduceDynamicBlur || overlayOpen() || autoMixHold())
            .clickable(role = Role.Button) {
                haptics.play(Haptic.Tap)
                onClick()
            },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .vibrantChrome(chrome)
                .background(discFill(chrome)),
        )
        Box(Modifier.matchParentSize().glassRim(shape))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 14.dp, top = 7.dp, bottom = 7.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.ChatBubbleOutline,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (count > 0) "$count" else "Comment",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.W700,
                color = Color.White,
                maxLines = 1,
            )
        }
    }
}

@Composable
internal fun LiveCommentPill(
    comments: List<TimedCommentUi>,
    position: PlaybackPosition,
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    overlayOpen: () -> Boolean = { false },
) {
    val active = remember(comments, position.positionMs / 500L) {
        comments
            .filter { it.timestampMs != null }
            .map { it to abs(position.positionMs - it.timestampMs!!) }
            .filter { (_, delta) -> delta <= 3500L }
            .minByOrNull { (_, delta) -> delta }
            ?.first
    } ?: return
    val ts = active.timestampMs ?: return
    val reduceDynamicBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val autoMixHold = rememberAutoMixFrostHold()
    val haptics = rememberHaptics()
    val shape = CircleShape
    val chrome = LocalPlayerChrome.current
    Box(
        modifier = modifier
            .padding(top = 6.dp)
            .widthIn(max = 320.dp)
            .clip(shape)
            .glassFrost(hazeState, flat = reduceDynamicBlur || overlayOpen() || autoMixHold())
            .clickable(role = Role.Button) {
                haptics.play(Haptic.Tap)
                onClick()
            },
    ) {
        Box(
            Modifier
                .matchParentSize()
                .vibrantChrome(chrome)
                .background(discFill(chrome)),
        )
        Box(Modifier.matchParentSize().glassRim(shape))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            if (!active.authorAvatarUrl.isNullOrBlank()) {
                AsyncImage(
                    model = active.authorAvatarUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(18.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)),
                )
            } else {
                Box(
                    modifier = Modifier.size(18.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = active.author.take(1).uppercase(Locale.ROOT),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                }
            }
            Text(
                text = formatCommentTimestamp(ts),
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFFFB38F),
                modifier = Modifier
                    .clip(CircleShape)
                    .background(Color(0xFFFF5500).copy(alpha = 0.30f))
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            )
            Text(
                text = active.body,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                color = Color.White.copy(alpha = 0.92f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
    }
}

@Composable
internal fun TimedCommentsSheet(
    comments: List<TimedCommentUi>,
    position: PlaybackPosition,
    hazeState: HazeState,
    onSeek: (Long) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    canPostComments: Boolean = false,
    commentsDisabled: Boolean = false,
    onPostComment: (suspend (String, Long?) -> Result<TimedCommentUi>)? = null,
) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    var drag by remember { mutableFloatStateOf(0f) }
    var height by remember { mutableIntStateOf(0) }
    val drawerOffset by animateFloatAsState(
        targetValue = drag,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
        label = "commentsDrawerOffset",
    )
    val scrimAlpha = if (height > 0) (1f - drawerOffset / height).coerceIn(0f, 1f) else 1f
    var shown by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val dismissAnimated: () -> Unit = {
        if (!closing) {
            closing = true
            shown = false
            scope.launch {
                delay(180)
                onDismiss()
            }
        }
    }
    val reduceDynamicBlur by PlayerSettings.reduceDynamicBlur.collectAsStateWithLifecycle()
    val frost = LocalPlayerFrost.current
    var sortTimeline by remember { mutableStateOf(true) }
    var draft by remember { mutableStateOf("") }
    var attachTimestamp by remember { mutableStateOf(true) }
    var posting by remember { mutableStateOf(false) }
    var postError by remember { mutableStateOf<String?>(null) }

    val displayed = remember(comments, sortTimeline) {
        if (!sortTimeline) comments
        else comments.sortedWith(compareBy<TimedCommentUi> { it.timestampMs == null }.thenBy { it.timestampMs ?: Long.MAX_VALUE })
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .containSheetGestures()
            .background(ScrimColor.copy(alpha = ScrimColor.alpha * scrimAlpha))
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() },
                onClick = dismissAnimated,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        AnimatedVisibility(
            visible = shown,
            enter = slideInVertically(tween(260, easing = FastOutSlowInEasing)) { it },
            exit = slideOutVertically(tween(180)) { it },
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = SheetMaxWidth)
                    .fillMaxWidth()
                    .heightIn(max = 520.dp)
                    .onSizeChanged { height = it.height }
                    .offset { IntOffset(0, drawerOffset.roundToInt()) }
                    .clip(SheetShape)
                    .then(
                        when {
                            reduceDynamicBlur -> Modifier.background(MenuFrostDark)
                            frost != null -> with(frost) {
                                Modifier.frostPanel(SheetShape, MenuFrostDark.copy(alpha = MENU_FROST_ALPHA))
                            }
                            else -> Modifier.liveMenuFrost(hazeState, MenuFrostDark)
                        },
                    )
                    .clickable(
                        indication = null,
                        interactionSource = remember { MutableInteractionSource() },
                        onClick = {},
                    )
                    .pointerInput(height) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                if (height > 0 && drag > height * DismissDragFraction) dismissAnimated()
                                else drag = 0f
                            },
                            onDragCancel = { drag = 0f },
                        ) { _, delta -> drag = (drag + delta).coerceAtLeast(0f) }
                    }
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp)
                    .padding(top = 10.dp, bottom = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier
                        .padding(bottom = 12.dp)
                        .size(width = 36.dp, height = 4.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.25f)),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Comments (${comments.size})",
                        style = MaterialTheme.typography.titleLarge.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold),
                        color = Color.White,
                    )
                    Row(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.1f))
                            .padding(2.dp),
                    ) {
                        listOf(true to "Timeline", false to "Recent").forEach { (timeline, label) ->
                            val selected = sortTimeline == timeline
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(if (selected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                                    .clickable { sortTimeline = timeline }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) Color.White else Color.White.copy(alpha = 0.65f),
                                )
                            }
                        }
                    }
                }

                if (displayed.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ChatBubbleOutline,
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.45f),
                                modifier = Modifier.size(28.dp),
                            )
                            Text(
                                text = if (commentsDisabled) "Comments are disabled for this track" else "No comments yet",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.7f),
                            )
                            if (!commentsDisabled && canPostComments) {
                                Text(
                                    text = "Be the first to leave a comment",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color.White.copy(alpha = 0.48f),
                                )
                            }
                        }
                    }
                } else LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false).padding(top = 8.dp),
                    contentPadding = PaddingValues(bottom = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(displayed, key = { it.id }) { comment ->
                        val active = comment.timestampMs != null && abs(position.positionMs - comment.timestampMs) <= 3500L
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (active) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f),
                                )
                                .then(
                                    if (active) Modifier.border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(14.dp))
                                    else Modifier,
                                )
                                .padding(10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            if (!comment.authorAvatarUrl.isNullOrBlank()) {
                                AsyncImage(
                                    model = comment.authorAvatarUrl,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.12f)),
                                )
                            } else {
                                Box(
                                    modifier = Modifier.size(32.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.14f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = comment.author.take(1).uppercase(Locale.ROOT),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = Color.White,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = comment.author,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color.White.copy(alpha = 0.92f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    comment.timestampMs?.let { ts ->
                                        Box(
                                            modifier = Modifier
                                                .clip(CircleShape)
                                                .background(
                                                    if (active) Color(0xFFFF5500) else Color(0xFFFF5500).copy(alpha = 0.24f),
                                                )
                                                .clickable {
                                                    haptics.play(Haptic.Tap)
                                                    onSeek(ts)
                                                }
                                                .padding(horizontal = 7.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                text = "at ${formatCommentTimestamp(ts)}",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (active) Color.White else Color(0xFFFF9E6D),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = comment.body,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                        textDirection = TextDirection.Content,
                                    ),
                                    color = Color.White.copy(alpha = 0.82f),
                                    modifier = Modifier.padding(top = 3.dp),
                                )
                            }
                        }
                    }
                }

                if (commentsDisabled) {
                    Text(
                        text = "Comments are disabled for this track",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.55f),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                } else if (canPostComments && onPostComment != null) {
                    val trimmed = draft.trim()
                    val canSend = trimmed.isNotEmpty() && !posting
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(CircleShape)
                                    .background(
                                        if (attachTimestamp) Color(0xFFFF5500).copy(alpha = 0.28f)
                                        else Color.White.copy(alpha = 0.1f),
                                    )
                                    .clickable { attachTimestamp = !attachTimestamp }
                                    .padding(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text(
                                    text = if (attachTimestamp) "at ${formatCommentTimestamp(position.positionMs)}" else "No timestamp",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (attachTimestamp) Color(0xFFFFB38F) else Color.White.copy(alpha = 0.65f),
                                )
                            }
                        }
                        if (postError != null) {
                            Text(
                                text = postError ?: "",
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFFF8A80),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(18.dp))
                                    .background(Color.White.copy(alpha = 0.1f))
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(18.dp))
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                            ) {
                                if (draft.isEmpty()) {
                                    Text(
                                        text = "Write a comment...",
                                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp),
                                        color = Color.White.copy(alpha = 0.45f),
                                    )
                                }
                                BasicTextField(
                                    value = draft,
                                    onValueChange = { if (it.length <= 1000) draft = it },
                                    textStyle = TextStyle(
                                        color = Color.White,
                                        fontSize = 13.sp,
                                        lineHeight = 18.sp,
                                    ),
                                    cursorBrush = SolidColor(Color(0xFFFF7733)),
                                    maxLines = 3,
                                    enabled = !posting,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (canSend) Color(0xFFFF5500) else Color.White.copy(alpha = 0.14f),
                                    )
                                    .clickable(enabled = canSend) {
                                        haptics.play(Haptic.Tap)
                                        val ts = if (attachTimestamp) position.positionMs.coerceAtLeast(0L) else null
                                        posting = true
                                        postError = null
                                        scope.launch {
                                            val result = onPostComment(trimmed, ts)
                                            posting = false
                                            result.onSuccess {
                                                draft = ""
                                            }.onFailure { err ->
                                                postError = err.message ?: "Failed to post comment"
                                            }
                                        }
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                if (posting) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = Color.White,
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = "Post comment",
                                        tint = if (canSend) Color.White else Color.White.copy(alpha = 0.45f),
                                        modifier = Modifier.size(18.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
