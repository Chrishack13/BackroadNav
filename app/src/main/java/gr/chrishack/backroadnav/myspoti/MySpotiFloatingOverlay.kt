package gr.chrishack.backroadnav.myspoti

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

enum class MySpotiOverlayMode {
    MINIMIZED,
    COMPACT,
    EXPANDED,
}

private val SpotiGreen = Color(0xFF1DB954)
private val GlassBg = Color(0xE8101824)
private val GlassBorder = Color(0x33FFFFFF)

/**
 * Floating MySpoti / Orpheon mini-player overlaid on top of the navigation map.
 * Never interrupts or leaves the map! Supports vertical swipe UP (Next) / DOWN (Previous)
 * and horizontal swipe LEFT (Next) / RIGHT (Previous), plus an expanded Queue mini-window.
 */
@Composable
fun MySpotiFloatingOverlay(
    state: MySpotiState,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleLike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onSkipToQueueItem: (Long) -> Unit,
    onReconnect: () -> Unit,
    onLaunchMySpoti: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var mode by remember { mutableStateOf(MySpotiOverlayMode.COMPACT) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    var swipeHint by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current

    LaunchedEffect(swipeHint) {
        if (swipeHint != null) {
            kotlinx.coroutines.delay(900L)
            swipeHint = null
        }
    }

    Box(modifier = modifier) {
        when (mode) {
            MySpotiOverlayMode.MINIMIZED -> {
                MinimizedMySpotiPill(
                    state = state,
                    onClick = {
                        if (state.status != MySpotiConnectionStatus.CONNECTED) onReconnect()
                        mode = MySpotiOverlayMode.COMPACT
                    },
                )
            }

            MySpotiOverlayMode.COMPACT -> {
                val dragModifier = if (state.status == MySpotiConnectionStatus.CONNECTED) {
                    Modifier
                        .offset { IntOffset(0, (dragOffsetY * 0.3f).roundToInt()) }
                        .pointerInput(state.title) {
                            var totalDragY = 0f
                            detectVerticalDragGestures(
                                onDragStart = { totalDragY = 0f },
                                onVerticalDrag = { _, dragAmount ->
                                    totalDragY += dragAmount
                                    dragOffsetY = totalDragY.coerceIn(-90f, 90f)
                                },
                                onDragEnd = {
                                    when {
                                        totalDragY < -55f -> {
                                            swipeHint = "Επόμενο ⏭"
                                            onNext()
                                        }
                                        totalDragY > 55f -> {
                                            swipeHint = "Προηγούμενο ⏮"
                                            onPrevious()
                                        }
                                    }
                                    dragOffsetY = 0f
                                },
                                onDragCancel = { dragOffsetY = 0f },
                            )
                        }
                        .pointerInput(state.title) {
                            var totalDragX = 0f
                            detectHorizontalDragGestures(
                                onDragStart = { totalDragX = 0f },
                                onHorizontalDrag = { _, dragAmount -> totalDragX += dragAmount },
                                onDragEnd = {
                                    when {
                                        totalDragX < -65f -> {
                                            swipeHint = "Επόμενο ⏭"
                                            onNext()
                                        }
                                        totalDragX > 65f -> {
                                            swipeHint = "Προηγούμενο ⏮"
                                            onPrevious()
                                        }
                                    }
                                },
                            )
                        }
                } else {
                    Modifier
                }

                Column(
                    modifier = dragModifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(18.dp))
                        .background(GlassBg)
                        .border(1.dp, if (state.isPlaying) SpotiGreen.copy(alpha = 0.55f) else GlassBorder, RoundedCornerShape(18.dp))
                        .animateContentSize(),
                ) {
                    when (state.status) {
                        MySpotiConnectionStatus.CONNECTED -> {
                            CompactConnectedBar(
                                state = state,
                                swipeHint = swipeHint,
                                onExpand = { mode = MySpotiOverlayMode.EXPANDED },
                                onMinimize = { mode = MySpotiOverlayMode.MINIMIZED },
                                onPlayPause = onPlayPause,
                                onNext = onNext,
                                onPrevious = onPrevious,
                                onToggleLike = onToggleLike,
                            )
                        }

                        MySpotiConnectionStatus.CONNECTING -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = SpotiGreen,
                                )
                                Text(
                                    text = "Σύνδεση με MySpoti...",
                                    color = Color.White,
                                    fontSize = 13.sp,
                                    modifier = Modifier.weight(1f),
                                )
                                IconButton(onClick = { mode = MySpotiOverlayMode.MINIMIZED }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Ελαχιστοποίηση", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                                }
                            }
                        }

                        MySpotiConnectionStatus.INSTALLED_IDLE -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(SpotiGreen.copy(alpha = 0.18f)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = SpotiGreen, modifier = Modifier.size(20.dp))
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("MySpoti Plugin", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Πατήστε σύνδεση ή άνοιγμα", color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
                                }
                                TextButton(onClick = onReconnect, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                    Text("Σύνδεση", color = SpotiGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                                IconButton(onClick = onLaunchMySpoti, modifier = Modifier.size(32.dp)) {
                                    Icon(Icons.Rounded.OpenInNew, contentDescription = "Άνοιγμα MySpoti", tint = Color.White, modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { mode = MySpotiOverlayMode.MINIMIZED }, modifier = Modifier.size(28.dp)) {
                                    Icon(Icons.Rounded.ExpandMore, contentDescription = "Ελαχιστοποίηση", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                                }
                            }
                        }

                        MySpotiConnectionStatus.NOT_INSTALLED -> {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(Icons.Rounded.LibraryMusic, contentDescription = null, tint = SpotiGreen, modifier = Modifier.size(20.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("MySpoti / Orpheon Plugin", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                    Text("Δεν βρέθηκε εγκατεστημένο", color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp)
                                }
                                TextButton(
                                    onClick = {
                                        runCatching {
                                            context.startActivity(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(MySpotiFilter.ORPHEON_GITHUB_URL)).apply {
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                                }
                                            )
                                        }
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text("GitHub", color = SpotiGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                                IconButton(onClick = { mode = MySpotiOverlayMode.MINIMIZED }, modifier = Modifier.size(26.dp)) {
                                    Icon(Icons.Rounded.Close, contentDescription = "Απόκρυψη", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
                                }
                            }
                        }
                    }
                }
            }

            MySpotiOverlayMode.EXPANDED -> {
                ExpandedMySpotiWindow(
                    state = state,
                    onCollapse = { mode = MySpotiOverlayMode.COMPACT },
                    onMinimize = { mode = MySpotiOverlayMode.MINIMIZED },
                    onPlayPause = onPlayPause,
                    onNext = onNext,
                    onPrevious = onPrevious,
                    onSeek = onSeek,
                    onToggleLike = onToggleLike,
                    onToggleShuffle = onToggleShuffle,
                    onSkipToQueueItem = onSkipToQueueItem,
                    onLaunchMySpoti = onLaunchMySpoti,
                )
            }
        }
    }
}

@Composable
private fun MinimizedMySpotiPill(
    state: MySpotiState,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(GlassBg)
            .border(1.dp, if (state.isPlaying) SpotiGreen else GlassBorder, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Rounded.MusicNote, contentDescription = "MySpoti", tint = SpotiGreen, modifier = Modifier.size(18.dp))
        Text(
            text = if (state.hasTrack) state.title.take(16) else "MySpoti",
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (state.isPlaying) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(SpotiGreen),
            )
        }
    }
}

@Composable
private fun CompactConnectedBar(
    state: MySpotiState,
    swipeHint: String?,
    onExpand: () -> Unit,
    onMinimize: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onToggleLike: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onExpand)
                .padding(start = 8.dp, end = 4.dp, top = 7.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Cover art
            if (state.artworkBitmap != null) {
                Image(
                    bitmap = state.artworkBitmap.asImageBitmap(),
                    contentDescription = "Εξώφυλλο",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(SpotiGreen.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = SpotiGreen, modifier = Modifier.size(22.dp))
                }
            }

            // Title & artist with animated vertical track swap
            AnimatedContent(
                targetState = "${state.title}|${state.artist}|${swipeHint.orEmpty()}",
                transitionSpec = {
                    (slideInVertically { it / 2 } + fadeIn()) togetherWith
                        (slideOutVertically { -it / 2 } + fadeOut())
                },
                label = "trackText",
                modifier = Modifier.weight(1f),
            ) { _ ->
                Column(verticalArrangement = Arrangement.Center) {
                    if (swipeHint != null) {
                        Text(
                            text = swipeHint,
                            color = SpotiGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                        )
                    } else {
                        Text(
                            text = state.title.ifBlank { "MySpoti Έτοιμο" },
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = state.artist.ifBlank { "Σύρετε ↑/↓ για αλλαγή τραγουδιού" },
                        color = Color.White.copy(alpha = 0.68f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            IconButton(onClick = onToggleLike, modifier = Modifier.size(32.dp)) {
                Icon(
                    imageVector = if (state.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Like",
                    tint = if (state.isLiked) SpotiGreen else Color.White.copy(alpha = 0.72f),
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = onPrevious, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Προηγούμενο", tint = Color.White, modifier = Modifier.size(22.dp))
            }
            IconButton(
                onClick = onPlayPause,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(SpotiGreen),
            ) {
                Icon(
                    imageVector = if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Αναπαραγωγή/Παύση",
                    tint = Color.Black,
                    modifier = Modifier.size(22.dp),
                )
            }
            IconButton(onClick = onNext, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Επόμενο", tint = Color.White, modifier = Modifier.size(22.dp))
            }
            IconButton(onClick = onMinimize, modifier = Modifier.size(26.dp)) {
                Icon(Icons.Rounded.ExpandMore, contentDescription = "Ελαχιστοποίηση", tint = Color.White.copy(alpha = 0.6f), modifier = Modifier.size(17.dp))
            }
        }

        // Thin live playback progress strip
        LinearProgressIndicator(
            progress = { state.progressFraction },
            modifier = Modifier
                .fillMaxWidth()
                .height(2.5.dp),
            color = SpotiGreen,
            trackColor = Color.White.copy(alpha = 0.14f),
        )
    }
}

@Composable
private fun ExpandedMySpotiWindow(
    state: MySpotiState,
    onCollapse: () -> Unit,
    onMinimize: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onPrevious: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleLike: () -> Unit,
    onToggleShuffle: () -> Unit,
    onSkipToQueueItem: (Long) -> Unit,
    onLaunchMySpoti: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(GlassBg)
            .border(1.dp, SpotiGreen.copy(alpha = 0.45f), RoundedCornerShape(22.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Header row
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.MusicNote, contentDescription = null, tint = SpotiGreen, modifier = Modifier.size(18.dp))
                Text("MySpoti Mini-Window", color = SpotiGreen, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onLaunchMySpoti, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Άνοιγμα", color = Color.White, fontSize = 11.sp)
                }
                IconButton(onClick = onCollapse, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.CloseFullscreen, contentDescription = "Σύμπτυξη", tint = Color.White, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = onMinimize, modifier = Modifier.size(30.dp)) {
                    Icon(Icons.Rounded.ExpandMore, contentDescription = "Ελαχιστοποίηση", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
                }
            }
        }

        // Artwork + track metadata
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.artworkBitmap != null) {
                Image(
                    bitmap = state.artworkBitmap.asImageBitmap(),
                    contentDescription = "Εξώφυλλο",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(14.dp)),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(SpotiGreen.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Album, contentDescription = null, tint = SpotiGreen, modifier = Modifier.size(32.dp))
                }
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = state.title.ifBlank { "Χωρίς κομμάτι" },
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = state.artist,
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (state.album.isNotBlank()) {
                    Text(
                        text = state.album,
                        color = Color.White.copy(alpha = 0.5f),
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Seek bar
        if (state.durationMs > 0L) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Slider(
                    value = state.progressFraction,
                    onValueChange = { frac -> onSeek((frac * state.durationMs).toLong()) },
                    colors = SliderDefaults.colors(
                        thumbColor = SpotiGreen,
                        activeTrackColor = SpotiGreen,
                        inactiveTrackColor = Color.White.copy(alpha = 0.2f),
                    ),
                    modifier = Modifier.height(24.dp),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(formatDurationMs(state.positionMs), color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp)
                    Text(formatDurationMs(state.durationMs), color = Color.White.copy(alpha = 0.65f), fontSize = 10.sp)
                }
            }
        }

        // Controls row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onToggleShuffle) {
                Icon(
                    Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    tint = if (state.isShuffle) SpotiGreen else Color.White.copy(alpha = 0.65f),
                )
            }
            IconButton(onClick = onPrevious, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Rounded.SkipPrevious, contentDescription = "Προηγούμενο", tint = Color.White, modifier = Modifier.size(30.dp))
            }
            IconButton(
                onClick = onPlayPause,
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(SpotiGreen),
            ) {
                Icon(
                    if (state.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = "Αναπαραγωγή/Παύση",
                    tint = Color.Black,
                    modifier = Modifier.size(30.dp),
                )
            }
            IconButton(onClick = onNext, modifier = Modifier.size(44.dp)) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Επόμενο", tint = Color.White, modifier = Modifier.size(30.dp))
            }
            IconButton(onClick = onToggleLike) {
                Icon(
                    if (state.isLiked) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = "Like",
                    tint = if (state.isLiked) SpotiGreen else Color.White.copy(alpha = 0.65f),
                )
            }
        }

        // Up Next Queue
        if (state.queue.isNotEmpty()) {
            HorizontalDivider(color = Color.White.copy(alpha = 0.12f))
            Text(
                text = "Στη σειρά (${state.queue.size})",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 140.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                items(state.queue.take(20), key = { it.id }) { item ->
                    val isCurrent = item.id == state.activeQueueId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isCurrent) SpotiGreen.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { onSkipToQueueItem(item.id) }
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            if (isCurrent) Icons.Rounded.GraphicEq else Icons.Rounded.QueueMusic,
                            contentDescription = null,
                            tint = if (isCurrent) SpotiGreen else Color.White.copy(alpha = 0.5f),
                            modifier = Modifier.size(16.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                color = if (isCurrent) SpotiGreen else Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.artist,
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 10.sp,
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

private fun formatDurationMs(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val min = totalSec / 60L
    val sec = totalSec % 60L
    return "%d:%02d".format(min, sec)
}
