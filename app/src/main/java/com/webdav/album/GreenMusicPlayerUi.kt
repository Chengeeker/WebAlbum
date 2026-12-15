package com.webdav.album

import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.outlined.Lyrics
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.media3.common.Player

/**
 * Share decoded covers between the outgoing and pre-rendered incoming swipe
 * frames. Compose creates separate slots for content(0) and content(step);
 * without a shared cache the incoming cover briefly becomes a placeholder
 * again after Media3 confirms the song change.
 */
private object SharedMusicCoverCache {
    private val covers = object : LinkedHashMap<String, Pair<ByteArray, ImageBitmap>>(
        16, .75f, true,
    ) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Pair<ByteArray, ImageBitmap>>?,
        ): Boolean = size > 12
    }
    // Media3 may materialize the same JPEG/PNG as a new ByteArray instance
    // after a track change. Reference-only comparison discarded a decoded
    // neighbor and caused the album art to pop in a second time.
    @Synchronized fun get(id: String, bytes: ByteArray? = null): ImageBitmap? {
        val entry = covers[id] ?: return null
        return entry.second.takeIf {
            bytes == null || entry.first === bytes || entry.first.contentEquals(bytes)
        }
    }
    @Synchronized fun put(id: String, bytes: ByteArray, image: ImageBitmap) {
        covers[id] = bytes to image
    }
}

/** Bounded off-main-thread decoding for both player and list artwork. */
internal fun decodeMusicArtwork(artwork: ByteArray?): androidx.compose.ui.graphics.ImageBitmap? {
    if (artwork == null || artwork.size !in 64..(768 * 1024)) return null
    return runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(artwork, 0, artwork.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) null else {
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 640) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(artwork, 0, artwork.size, opts)?.asImageBitmap()
        }
    }.getOrNull()
}

/** List cells can supply predecoded art so icon/title/artist appear together. */
@Composable
internal fun GreenMusicCover(
    track: MusicTrack,
    modifier: Modifier = Modifier,
    radius: Dp = 16.dp,
    decodedForList: androidx.compose.ui.graphics.ImageBitmap? = null,
    listArtworkReady: Boolean = false,
    fadeArtwork: Boolean = true,
) {
    val artwork = track.artwork
    val cachedCover = remember(track.scopeId, artwork, listArtworkReady) {
        if (!listArtworkReady)
            SharedMusicCoverCache.get(track.scopeId, artwork)
        else null
    }
    // The state itself must be keyed by track. produceState(initialValue=...)
    // keeps the previous value across key changes, causing a wrong-cover
    // flash even if the next cover had already been decoded next door.
    val decoded = remember(track.scopeId, artwork, listArtworkReady) {
        mutableStateOf(cachedCover)
    }
    LaunchedEffect(track.scopeId, artwork, listArtworkReady) {
        decoded.value = if (listArtworkReady) null
            else if (artwork == null) SharedMusicCoverCache.get(track.scopeId)
            else SharedMusicCoverCache.get(track.scopeId, artwork)
                ?: withContext(Dispatchers.Default) { decodeMusicArtwork(artwork) }
                    ?.also { SharedMusicCoverCache.put(track.scopeId, artwork, it) }
    }
    val image = if (listArtworkReady) decodedForList else decoded.value
    Box(modifier.clip(RoundedCornerShape(radius))
        .background(MaterialTheme.colorScheme.secondaryContainer), contentAlignment = Alignment.Center) {
        if (listArtworkReady || !fadeArtwork) {
            // Mini swipe already moves the complete artwork into position.
            // Fading it again when it becomes content(0) made the cover blink.
            // Lists also display their predecoded artwork without a fade.
            if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            else Icon(Icons.Rounded.MusicNote, null, Modifier.fillMaxSize(.46f),
                tint = MaterialTheme.colorScheme.onSecondaryContainer)
        } else {
            Crossfade(targetState = image, animationSpec = tween(180), label = "song-artwork-fade") { picture ->
                if (picture != null) Image(picture, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(Icons.Rounded.MusicNote, null, Modifier.fillMaxSize(.46f),
                    tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        }
    }
}

private fun elapsed(ms: Long): String {
    val seconds = ms.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) "%d:%02d:%02d".format(seconds / 3600, seconds / 60 % 60, seconds % 60)
    else "%d:%02d".format(seconds / 60, seconds % 60)
}
private fun currentLyric(lyrics: MusicLyrics, now: Long, fallback: String): String =
    lyrics.lines.lastOrNull { it.timeMs <= now }?.text
        ?: lyrics.plain.takeUnless { lyrics.isTimed }?.lineSequence()?.firstOrNull { it.isNotBlank() }
        ?: fallback.ifBlank { "暂无歌词" }

/** Compact mini-player: no progress rail; only metadata and playback actions. */
internal val miniPlayerCompactRowHeight = 58.dp

@Composable
internal fun GreenMusicMiniPlayer(
    music: WebAlbumMusicPlayback, onOpen: () -> Unit,
    onDismiss: () -> Unit,
    prefs: AlbumPreferences,
    modifier: Modifier = Modifier, artworkModifier: Modifier = Modifier,
    metadataModifier: Modifier = Modifier,
    renderGlassBackground: Boolean = true,
    drag: PlayerDrag,
) {
    val state by music.state.collectAsState()
    val track = state.current ?: return
    val glassTokens = rememberMiniPlayerGlassTokens()
    val rawLyric by music.lyrics.collectAsState()
    val lyric = remember(rawLyric, prefs.musicShowTranslation) {
        rawLyric.forDisplay(prefs.musicShowTranslation)
    }
    val playbackPosition by music.position.collectAsState()
    val position = lyricClock(playbackPosition, prefs.musicLyricOffsetMs)
    val scope = rememberCoroutineScope()
    var showMiniQueue by remember { mutableStateOf(false) }
    val nextIndex = remember(state.index, state.songs.size, state.shuffle) {
        if (state.songs.isEmpty()) 0 else (state.index + 1) % state.songs.size
    }
    // Vertical gestures belong to the bar; horizontal gestures stay in the song frame.
    val latestDismiss by rememberUpdatedState(hapticClick(onDismiss))
    // Gesture coordinates must stay anchored while the glass moves. The old
    // pointerInput lived INSIDE this translating Surface: local pointer
    // coordinates changed as it moved, feeding back into the offset and
    // making the player shake violently halfway through a downward drag.
    var dismissDrag by remember { mutableFloatStateOf(0f) }
    var restoreJob by remember { mutableStateOf<Job?>(null) }
    fun springBack() {
        restoreJob?.cancel()
        restoreJob = scope.launch {
            Animatable(dismissDrag).animateTo(0f, tween(160)) {
                dismissDrag = value
            }
        }
    }
    val screenHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp
    BackHandler(enabled = showMiniQueue) { showMiniQueue = false }
    // Attach this observer to the STATIC outer Box, not to the translating
    // Surface. Only touches beginning in the compact bottom row can pull;
    // the inline queue above remains free for normal vertical scrolling.
    val miniBarSwipe = Modifier.pointerInput(drag) {
        val touchSlop = 7.dp.toPx()
        val dismissThreshold = 14.dp.toPx()
        val minimumFling = 550.dp.toPx()
        val barTouchHeight = miniPlayerCompactRowHeight.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Initial,
            )
            if (down.position.y < size.height - barTouchHeight) return@awaitEachGesture
            trackPlayerPull(down, PlayerPullGesture(
                drag, touchSlop,
                onPullStart = {
                    restoreJob?.cancel()
                    dismissDrag = 0f
                    showMiniQueue = false
                },
                onDismissMove = { dy ->
                    restoreJob?.cancel()
                    dismissDrag = (dy.coerceAtLeast(0f) * .65f)
                        .coerceAtMost(44.dp.toPx())
                },
                onDismissEnd = { dx, dy, velocity ->
                    if (velocity != null && isMiniPlayerDismissSwipe(
                            dx, dy, dismissThreshold,
                            velocityY = velocity,
                            minimumFling = minimumFling,
                        )
                    ) {
                        latestDismiss() // hide the mini, keep media playing
                    } else if (dismissDrag > 0f) {
                        springBack()
                    }
                },
            ))
        }
    }
    // The moving outline owns the background until the compact glass takes over.
    val glassDecoration = if (renderGlassBackground)
        Modifier.miniPlayerGlassBackground(glassTokens)
    else Modifier
    Box(
        modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 6.dp)
            .then(miniBarSwipe)
    ) {
        Surface(
            modifier = Modifier.fillMaxWidth().graphicsLayer {
                translationY = dismissDrag
            }.then(glassDecoration),
            shape = RoundedCornerShape(24.dp),
            color = Color.Transparent,
            contentColor = glassTokens.primary,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
        ) {
            Column {
                AnimatedVisibility(
                    visible = showMiniQueue,
                    enter = expandVertically(
                        expandFrom = Alignment.Bottom,
                        animationSpec = tween(280, easing = CubicBezierEasing(.215f, .61f, .355f, 1f)),
                    ) + fadeIn(tween(150)),
                    exit = shrinkVertically(
                        shrinkTowards = Alignment.Bottom,
                        animationSpec = tween(260, easing = CubicBezierEasing(.215f, .61f, .355f, 1f)),
                    ) + fadeOut(tween(140)),
                ) {
                    InlineMiniMusicQueue(
                        music = music,
                        songs = state.songs,
                        selectedIndex = state.index,
                        tokens = glassTokens,
                        height = inlineMiniQueueHeight(state.songs.size, screenHeight),
                        onSelect = { index ->
                            showMiniQueue = false
                            scope.launch { music.select(index) }
                        },
                        onClose = { showMiniQueue = false },
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    GreenMusicSwipeFrame(
                    key = track.scopeId,
                    hasNeighbor = { state.songs.size > 1 },
                    onChange = { step ->
                        val next = if (step > 0) nextIndex else (state.index - 1 + state.songs.size) % state.songs.size
                        scope.launch { music.select(next) }
                    },
                    modifier = Modifier.weight(1f).height(miniPlayerCompactRowHeight)
                ) { step ->
                    val song = state.songs.getOrNull(if (step == 0) state.index else
                        (state.index + step + state.songs.size) % state.songs.size) ?: track
                    Row(Modifier.fillMaxSize().clickable(onClick = hapticClick(onOpen))
                        .padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        GreenMusicCover(
                            song,
                            (if (step == 0) artworkModifier else Modifier).size(38.dp),
                            radius = 10.dp,
                            fadeArtwork = false,
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f).then(if (step == 0) metadataModifier else Modifier)) {
                            Text(song.title,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = glassTokens.primary)
                            Text(if (step == 0) {
                                    val currentLine = currentMusicLyricLine(lyric, position)
                                    val original = currentLyric(lyric, position, song.artist)
                                    currentLine?.translation?.takeIf { it.isNotBlank() }
                                        ?.let { original + " / " + it } ?: original
                                } else song.artist,
                                color = glassTokens.secondary,
                                style = MaterialTheme.typography.bodySmall, maxLines = 1,
                                overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                IconButton(onClick = hapticClick { scope.launch { music.toggle() } },
                    modifier = Modifier.size(48.dp)) {
                    if (state.loading) CircularProgressIndicator(Modifier.size(22.dp),
                        strokeWidth = 2.dp, color = glassTokens.primary)
                    else Icon(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        if (state.playing) "暂停" else "播放", Modifier.size(28.dp),
                        tint = glassTokens.primary)
                }
                IconButton(onClick = hapticClick { showMiniQueue = !showMiniQueue },
                    modifier = Modifier.size(44.dp)) {
                    Icon(Icons.Rounded.QueueMusic, "打开播放队列", tint = glassTokens.primary)
                }
                Spacer(Modifier.width(4.dp))
                } // compact playback controls
            } // one unified glass Surface: queue + mini player
        }
    }
}

/** Glyph boxes returned by Compose may have reversed horizontal bounds (RTL).
 * A negative width must never be passed as the upper bound of coerceIn(). */
internal fun karaokeGlyphWidth(width: Float): Float =
    if (width.isFinite()) kotlin.math.abs(width) else 0f

internal fun karaokeGlyphFill(remaining: Float, glyphWidth: Float): Float =
    if (remaining.isFinite()) remaining.coerceIn(0f, karaokeGlyphWidth(glyphWidth)) else 0f

/**
 * The reference GreenMusic parser and karaoke painter use one primary line
 * with its translated companion, not two competing active indices.
 */
@Composable
private fun KaraokeMusicLine(
    text: String,
    words: List<MusicLyricWord>,
    positionMs: Float,
    fontSize: Int,
    weight: Int,
    center: Boolean,
    base: Color,
    accent: Color,
) {
    if (words.isEmpty()) {
        Text(text, Modifier.fillMaxWidth(),
            textAlign = if (center) TextAlign.Center else TextAlign.Start,
            fontSize = fontSize.sp,
            lineHeight = (fontSize * 1.3f).sp,
            fontWeight = FontWeight(weight),
            color = base)
        return
    }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val measurer = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 0)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val width = with(density) { maxWidth.roundToPx().coerceAtLeast(1) }
        val style = androidx.compose.ui.text.TextStyle(
            fontSize = fontSize.sp, lineHeight = (fontSize * 1.3f).sp,
            fontWeight = FontWeight(weight),
            textAlign = if (center) TextAlign.Center else TextAlign.Start,
        )
        val layout = remember(text, style, width, measurer) {
            measurer.measure(
                androidx.compose.ui.text.AnnotatedString(text), style = style,
                constraints = androidx.compose.ui.unit.Constraints(minWidth = width, maxWidth = width),
            )
        }
        val ranges = remember(words, text) {
            var cursor = 0
            words.map { word ->
                val begin = cursor
                cursor = (cursor + word.text.length).coerceAtMost(text.length)
                begin until cursor
            }
        }
        Canvas(Modifier.fillMaxWidth().height(with(density) { layout.size.height.toDp() })) {
            drawText(layout, color = base.copy(alpha = .55f))
            val mask = Path()
            words.forEachIndexed { wordIndex, word ->
                val endMs = word.endMs ?: word.timeMs
                val fraction = when {
                    positionMs <= word.timeMs -> 0f
                    endMs <= word.timeMs -> 1f
                    else -> ((positionMs - word.timeMs) / (endMs - word.timeMs)).coerceIn(0f, 1f)
                }
                if (fraction <= 0f) return@forEachIndexed
                val range = ranges[wordIndex]
                if (range.isEmpty()) return@forEachIndexed
                if (fraction >= 1f) {
                    mask.addPath(layout.getPathForRange(range.first, range.last + 1))
                } else {
                    val boxes = range.map { layout.getBoundingBox(it) }
                    var remaining = boxes.sumOf { karaokeGlyphWidth(it.width).toDouble() }.toFloat() * fraction
                    boxes.forEachIndexed { i, rect ->
                        // Compose can return a reversed-width box for bidirectional
                        // glyphs; coerceIn(0f, rect.width) previously crashed here.
                        val fill = karaokeGlyphFill(remaining, rect.width)
                        if (fill > 0f) {
                            val rtl = layout.getBidiRunDirection((range.first + i)
                                .coerceAtMost(text.lastIndex)) == androidx.compose.ui.text.style.ResolvedTextDirection.Rtl
                            val left = minOf(rect.left, rect.right)
                            val right = maxOf(rect.left, rect.right)
                            mask.addRect(androidx.compose.ui.geometry.Rect(
                                if (rtl) right - fill else left,
                                rect.top,
                                if (rtl) right else left + fill,
                                rect.bottom,
                            ))
                        }
                        remaining -= fill
                    }
                }
            }
            clipPath(mask) { drawText(layout, color = accent) }
        }
    }
}

/**
 * The target is an ABSOLUTE scroll distance measured from the start of the
 * lyric list. Positive scroll means the list moves UP. The previous
 * scrollToItem(current, -centerPx) did the opposite, placing the active
 * lyric at the bottom.
 *
 * Layout model: measured row heights + the real 14dp inter-row gap. Both
 * content paddings are explicitly included. This is an independent
 * implementation of cumulative lyric centering, not copied source code.
 */
internal data class LyricScrollGeometry(
    val targetPx: Float,
    val topPaddingPx: Float,
    val bottomPaddingPx: Float,
    val startsPx: List<Float>,
)

internal fun lyricScrollGeometry(
    viewportPx: Int,
    rowHeightsPx: List<Int>,
    rowGapPx: Int,
    current: Int,
): LyricScrollGeometry {
    if (rowHeightsPx.isEmpty()) return LyricScrollGeometry(0f, 0f, 0f, emptyList())
    val h = viewportPx.coerceAtLeast(1).toFloat()
    val heights = rowHeightsPx.map { it.coerceAtLeast(1).toFloat() }
    val center = h / 2f
    val before = (center - heights.first() / 2f).coerceAtLeast(0f)
    val after = (center - heights.last() / 2f).coerceAtLeast(0f)
    val gap = rowGapPx.coerceAtLeast(0).toFloat()
    var cumulative = 0f
    val starts = heights.mapIndexed { index, height ->
        val start = cumulative
        cumulative += height + if (index < heights.lastIndex) gap else 0f
        start
    }
    val i = current.coerceIn(0, heights.lastIndex)
    val desired = before + starts[i] + heights[i] / 2f - center
    val maxScroll = (before + cumulative + after - h).coerceAtLeast(0f)
    return LyricScrollGeometry(
        targetPx = desired.coerceIn(0f, maxScroll),
        topPaddingPx = before,
        bottomPaddingPx = after,
        startsPx = starts,
    )
}

/**
 * Stable follow behavior: adjacent and short sequential transitions animate
 * even when the optional per-line stagger effect is disabled. Large seeking
 * jumps snap so the UI never scrolls through an entire song.
 */
internal fun lyricAutoScrollDurationMs(
    previous: Int,
    current: Int,
    motionEnabled: Boolean,
    staggerEnabled: Boolean,
): Int {
    val moved = kotlin.math.abs(current - previous)
    if (!motionEnabled || moved == 0 || moved > 4) return 0
    return if (staggerEnabled) 300 else 260
}

/** Get the absolute current scroll in the same units as LyricScrollGeometry. */
internal fun lyricCurrentScrollPx(
    geometry: LyricScrollGeometry,
    index: Int,
    firstVisibleItemScrollOffset: Int,
): Float = (geometry.startsPx.getOrNull(index) ?: 0f) +
    firstVisibleItemScrollOffset.coerceAtLeast(0)

@Composable
private fun GreenMusicLyricPanel(
    lyric: MusicLyrics, position: Long, duration: Long,
    prefs: AlbumPreferences, onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (lyric.lines.isEmpty()) {
        Box(modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            contentAlignment = Alignment.Center) {
            Text(lyric.plain.ifBlank { "这首歌没有可读取的歌词" },
                textAlign = if (prefs.musicLyricsCenter) TextAlign.Center else TextAlign.Start,
                fontSize = prefs.musicLyricsFontSize.sp,
                lineHeight = (prefs.musicLyricsFontSize * 1.5f).sp,
                fontWeight = FontWeight(prefs.musicLyricsWeight),
                color = MaterialTheme.colorScheme.onSurface)
        }
        return
    }
    val current = remember(lyric.lines, position) {
        lyric.lines.indexOfLast { it.timeMs <= position }.coerceAtLeast(0)
    }
    val karaokeTime by animateFloatAsState(
        targetValue = position.toFloat(),
        animationSpec = if (prefs.style.motion) tween(220, easing = androidx.compose.animation.core.LinearEasing)
            else snap(),
        label = "karaoke-playback-time",
    )
    val density = androidx.compose.ui.platform.LocalDensity.current
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    BoxWithConstraints(modifier.clipToBounds()) {
        val viewportPx = constraints.maxHeight.coerceAtLeast(1)
        val widthPx = with(density) { (maxWidth - 24.dp).roundToPx().coerceAtLeast(1) }
        val gapPx = with(density) { 14.dp.roundToPx() }
        val rowPadPx = with(density) { 8.dp.roundToPx() }
        val translationGapPx = with(density) { 5.dp.roundToPx() }
        val mainStyle = androidx.compose.ui.text.TextStyle(
            fontSize = prefs.musicLyricsFontSize.sp,
            lineHeight = (prefs.musicLyricsFontSize * 1.3f).sp,
            fontWeight = FontWeight(prefs.musicLyricsWeight),
            textAlign = if (prefs.musicLyricsCenter) TextAlign.Center else TextAlign.Start,
        )
        val translationStyle = androidx.compose.ui.text.TextStyle(
            fontSize = (prefs.musicLyricsFontSize * .68f).sp,
            lineHeight = (prefs.musicLyricsFontSize * .95f).sp,
            textAlign = if (prefs.musicLyricsCenter) TextAlign.Center else TextAlign.Start,
        )
        val rowEstimates = remember(lyric.lines, widthPx, mainStyle, translationStyle, density) {
            lyric.lines.map { line ->
                val width = androidx.compose.ui.unit.Constraints(maxWidth = widthPx)
                val mainHeight = measurer.measure(
                    androidx.compose.ui.text.AnnotatedString(line.text.ifBlank { " " }),
                    style = mainStyle, constraints = width,
                ).size.height
                val translated = line.translation.takeIf { it.isNotBlank() }
                    ?.let {
                        measurer.measure(
                            androidx.compose.ui.text.AnnotatedString(it),
                            style = translationStyle, constraints = width,
                            maxLines = 3,
                        ).size.height + translationGapPx
                    } ?: 0
                (mainHeight + translated + rowPadPx).coerceAtLeast(1)
            }
        }
        val observedRowHeights = remember(rowEstimates, widthPx) {
            mutableStateMapOf<Int, Int>()
        }
        // Rows are independently measured when materialized. The current
        // line's real height wins over estimates, including bilingual lines.
        val rowHeights = remember(rowEstimates, observedRowHeights.toMap()) {
            rowEstimates.mapIndexed { i, predicted ->
                observedRowHeights[i] ?: predicted
            }
        }
        val geometry = remember(rowHeights, viewportPx, gapPx, current) {
            lyricScrollGeometry(viewportPx, rowHeights, gapPx, current)
        }
        val scrollState = remember(lyric.lines, widthPx, viewportPx, mainStyle) {
            val i = geometry.startsPx.indexOfLast { it <= geometry.targetPx }
                .coerceIn(0, lyric.lines.lastIndex)
            val offset = (geometry.targetPx - geometry.startsPx[i]).toInt()
                .coerceAtLeast(0)
            androidx.compose.foundation.lazy.LazyListState(i, offset)
        }
        val dragged by scrollState.interactionSource.collectIsDraggedAsState()
        // Row measurements can change as the active lyric gains weight or
        // translations become visible. Do NOT key the animation to rowHeights:
        // that canceled an in-flight scroll, then the restart snapped the row
        // to its destination with no visible scrolling.
        val latestGeometry by rememberUpdatedState(geometry)
        val lastAutoIndex = remember(lyric.lines) { mutableIntStateOf(current) }
        LaunchedEffect(lyric.lines, current, viewportPx, prefs.style.motion) {
            val previous = lastAutoIndex.intValue
            lastAutoIndex.intValue = current
            if (dragged) return@LaunchedEffect
            val durationMs = lyricAutoScrollDurationMs(
                previous, current, prefs.style.motion, prefs.musicLyricsStagger,
            )
            // Allow the selected row's size to settle for one rendering frame
            // without making its measurements a cancellation key.
            androidx.compose.runtime.withFrameNanos { }
            val layout = latestGeometry
            val actual = lyricCurrentScrollPx(
                layout, scrollState.firstVisibleItemIndex,
                scrollState.firstVisibleItemScrollOffset,
            )
            val delta = layout.targetPx - actual
            if (kotlin.math.abs(delta) > 1.5f) {
                if (durationMs > 0) {
                    scrollState.animateScrollBy(
                        delta, animationSpec = tween(
                            durationMillis = durationMs,
                            easing = CubicBezierEasing(.215f, .61f, .355f, 1f),
                        ),
                    )
                } else scrollState.scrollBy(delta)
            }
            // If bilingual lines remeasured during the animation, make only
            // a short final correction; never interrupt the main flight.
            val settled = latestGeometry
            val residual = settled.targetPx - lyricCurrentScrollPx(
                settled, scrollState.firstVisibleItemIndex,
                scrollState.firstVisibleItemScrollOffset,
            )
            if (kotlin.math.abs(residual) > 2f && !dragged) {
                if (durationMs > 0 && kotlin.math.abs(residual) < 90f) {
                    scrollState.animateScrollBy(
                        residual, animationSpec = tween(
                            durationMillis = 90,
                            easing = CubicBezierEasing(.215f, .61f, .355f, 1f),
                        ),
                    )
                } else scrollState.scrollBy(residual)
            }
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = scrollState,
            contentPadding = PaddingValues(
                start = 12.dp, end = 12.dp,
                top = with(density) { geometry.topPaddingPx.toDp() },
                bottom = with(density) { geometry.bottomPaddingPx.toDp() },
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(lyric.lines) { i, line ->
                val selected = i == current
                val alpha by animateFloatAsState(
                    if (selected) 1f else if (prefs.musicLyricsBlur) .48f else .65f,
                    animationSpec = tween(280, easing = CubicBezierEasing(.645f,.045f,.355f,1f)),
                    label = "GreenMusic lyric fade",
                )
                val scale by animateFloatAsState(
                    if (selected) 1f else .94f,
                    animationSpec = tween(280),
                    label = "GreenMusic lyric scale",
                )
                val words = remember(lyric.lines, i, selected, duration,
                    prefs.musicLyricKaraoke, prefs.style.motion) {
                    if (selected && prefs.style.motion)
                        musicKaraokeWords(lyric.lines, i, duration, prefs.musicLyricKaraoke)
                    else emptyList()
                }
                Column(
                    Modifier.fillMaxWidth()
                        .onSizeChanged { size ->
                            if (size.height > 0 && observedRowHeights[i] != size.height)
                                observedRowHeights[i] = size.height
                        }
                        .graphicsLayer { this.alpha = alpha; scaleX = scale; scaleY = scale }
                        .clickable(onClick = hapticClick { onSeek(line.timeMs) })
                        .padding(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    KaraokeMusicLine(
                        text = line.text, words = words, positionMs = karaokeTime,
                        fontSize = prefs.musicLyricsFontSize,
                        weight = if (selected) prefs.musicLyricsWeight
                            else (prefs.musicLyricsWeight - 100).coerceAtLeast(100),
                        center = prefs.musicLyricsCenter,
                        base = MaterialTheme.colorScheme.onSurface,
                        accent = MaterialTheme.colorScheme.primary,
                    )
                    if (line.translation.isNotBlank()) {
                        Text(
                            line.translation, Modifier.fillMaxWidth(),
                            textAlign = if (prefs.musicLyricsCenter) TextAlign.Center else TextAlign.Start,
                            fontSize = (prefs.musicLyricsFontSize * .68f).sp,
                            lineHeight = (prefs.musicLyricsFontSize * .95f).sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MusicPlayerButtons(music: WebAlbumMusicPlayback, state: MusicPlaybackState) {
    val scope = rememberCoroutineScope()
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(
            onClick = hapticClick { scope.launch { music.toggleShuffle() } },
            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor =
                if (state.shuffle) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
        ) { Icon(Icons.Rounded.Shuffle, "随机播放") }
        IconButton(onClick = hapticClick { scope.launch { music.previous() } }) {
            Icon(Icons.Rounded.SkipPrevious, "上一首", Modifier.size(32.dp))
        }
        Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.primary)
            .clickable(onClick = hapticClick { scope.launch { music.toggle() } }),
            contentAlignment = Alignment.Center) {
            Icon(if (state.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "播放或暂停",
                Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onPrimary)
            if (state.loading) CircularProgressIndicator(
                Modifier.size(57.dp), strokeWidth = 1.5.dp,
                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = .45f)
            )
        }
        IconButton(onClick = hapticClick { scope.launch { music.next() } }) {
            Icon(Icons.Rounded.SkipNext, "下一首", Modifier.size(32.dp))
        }
        FilledTonalIconButton(
            onClick = hapticClick { scope.launch { music.cycleRepeat() } },
            colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor =
                if (state.repeat == Player.REPEAT_MODE_OFF) Color.Transparent else MaterialTheme.colorScheme.secondaryContainer)
        ) { Icon(if (state.repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
            "循环模式") }
    }
}

private fun Modifier.playerArtwork(player: PlayerExpansion) = graphicsLayer {
    val full = player.fullArtwork
    val mini = player.miniArtwork
    if (player.moving && full.width > 0f && mini.width > 0f) {
        val frame = player.artworkFrame
        transformOrigin = TransformOrigin(0f, 0f)
        translationX = frame.left - full.left
        translationY = frame.top - full.top
        scaleX = frame.width / full.width
        scaleY = scaleX
        // Compensate for layer scale so the small cover retains its 10dp corners.
        val radius = (10f + 18f * player.progress).dp.toPx() / scaleX
        shape = RoundedCornerShape(radius)
        clip = true
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GreenMusicPlayerScreen(music: WebAlbumMusicPlayback, prefs: AlbumPreferences,
    onBack: () -> Unit, modifier: Modifier = Modifier,
    expanded: Boolean,
    player: PlayerExpansion,
) {
    val state by music.state.collectAsState()
    val track = state.current
    val rawLyric by music.lyrics.collectAsState()
    val lyric = remember(rawLyric, prefs.musicShowTranslation) {
        rawLyric.forDisplay(prefs.musicShowTranslation)
    }
    val loadingLyrics by music.lyricsLoading.collectAsState()
    val position by music.position.collectAsState()
    val lyricPosition = lyricClock(position, prefs.musicLyricOffsetMs)
    val duration by music.duration.collectAsState()
    val scope = rememberCoroutineScope()
    var showLyrics by remember(track?.scopeId) { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var tool by remember { mutableStateOf<MusicTool?>(null) }
    MusicScreenAwake(expanded && state.playing && prefs.musicKeepScreenOn)
    var draggedPosition by remember { mutableStateOf<Float?>(null) }
    val controls = Modifier.graphicsLayer {
        translationY = player.top
        alpha = fullContentAlpha(player.progress)
    }
    val header = Modifier.graphicsLayer {
        translationY = player.headerOffset
        alpha = fullContentAlpha(player.progress)
    }
    LaunchedEffect(expanded) {
        if (!expanded) {
            showQueue = false
            tool = null
            showLyrics = false // ensure the album cover is the shared mini-player endpoint
        }
    }
    val base = MaterialTheme.colorScheme
    val dark = base.background.luminance() < .5f
    val prewarmed = remember(track?.scopeId, track?.artwork, dark) {
        track?.artwork?.let { artwork ->
            MusicArtworkPaletteCache.cached(track.scopeId, artwork, dark)
        }
    }
    val artworkSchemeByTrack by produceState<ColorScheme?>(
        initialValue = prewarmed,
        key1 = track?.scopeId, key2 = track?.artwork, key3 = dark,
    ) {
        value = track?.artwork?.let { artwork ->
            MusicArtworkPaletteCache.getOrPrepare(track.scopeId, artwork, dark)
        }
    }
    val artworkScheme = artworkSchemeByTrack ?: base
    MaterialTheme(colorScheme = artworkScheme) {
    val gradient = Brush.verticalGradient(listOf(
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = .46f)
            .compositeOver(MaterialTheme.colorScheme.surface),
        MaterialTheme.colorScheme.surface
    ))
    BoxWithConstraints(modifier.fillMaxSize()
        .drawBehind { drawRect(gradient, alpha = playerTintAlpha(player.progress)) }
        .safeDrawingPadding()) {
        val dual = useLandscapePlayer(maxWidth, maxHeight)
        val pullDown = if ((!dual && showLyrics) || showQueue || tool != null) Modifier
            else Modifier.playerPullDown(player)
        BackHandler(enabled = expanded) { if (showLyrics && !dual) showLyrics = false else onBack() }
        if (track == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("选择一首歌曲开始聆听")
            }
            return@BoxWithConstraints
        }
        Column(Modifier.fillMaxSize().padding(horizontal = if (dual) 0.dp else 24.dp)) {
            Row(Modifier.fillMaxWidth().padding(horizontal = if (dual) 16.dp else 0.dp).height(if (dual) 48.dp else 56.dp).then(pullDown).graphicsLayer {
                translationY = player.headerOffset
                alpha = player.toolbarAlpha
            },
                verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = hapticClick(onBack)) { Icon(Icons.Rounded.KeyboardArrowDown, "收起播放器") }
                Spacer(Modifier.weight(1f))
                PlayerTimerTitle(music.sleepTimer)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = hapticClick { tool = MusicTool.TIMER }) {
                    Icon(Icons.Rounded.Timer, "睡眠定时")
                }
            }
            val songTitle: @Composable (Boolean) -> Unit = { compact ->
                Column(Modifier.fillMaxWidth().then(pullDown).then(header)
                    .padding(top = if (dual) 0.dp else 10.dp, bottom = if (dual) 0.dp else 12.dp)) {
                    Text(track.title, fontSize = if (compact) 18.sp else 24.sp, lineHeight = if (compact) 22.sp else 29.sp,
                        fontWeight = FontWeight.Bold, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(4.dp))
                    Text(track.artist.ifBlank { "未知歌手" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            val artwork: @Composable (Dp, Modifier) -> Unit = { coverSize, coverInput ->
                // The outer box is never transformed. Scaling its child leaves
                // the measured destination stable even during a reversal.
                Box(Modifier.size(coverSize).onGloballyPositioned {
                    player.fullArtwork = Rect(it.positionInRoot(), it.size.toSize())
                }) {
                    Crossfade(targetState = track, animationSpec = tween(220),
                        modifier = Modifier.playerArtwork(player),
                        label = "fullscreen-song-crossfade") { song ->
                        GreenMusicCover(song, Modifier.fillMaxSize().then(coverInput),
                            if (prefs.musicRoundCover) coverSize / 2 else minOf(28.dp, coverSize / 4))
                    }
                }
            }
            val lyricsPanel: @Composable () -> Unit = {
                if (dual && loadingLyrics) CircularProgressIndicator(Modifier.then(controls))
                else GreenMusicLyricPanel(lyric, lyricPosition, lyricClock(duration, prefs.musicLyricOffsetMs), prefs,
                        onSeek = { ms -> scope.launch { music.seek(lyricSeek(ms, prefs.musicLyricOffsetMs)) } },
                        modifier = Modifier.fillMaxSize().then(controls))
            }
            val transport: @Composable () -> Unit = {
                // Keep its layout measured so the album cover and title do not jump.
                Column(controls) {
                Spacer(Modifier.height(12.dp))
                val sliderInteractionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
                Slider(
                    interactionSource = sliderInteractionSource,
                    value = draggedPosition ?: (if (duration > 0) position.toFloat().coerceIn(0f,duration.toFloat()) else 0f),
                    onValueChange = { draggedPosition = it },
                    valueRange = 0f..duration.coerceAtLeast(1L).toFloat(),
                    onValueChangeFinished = {
                        draggedPosition?.let { scope.launch { music.seek(it.toLong()) } }
                        draggedPosition = null
                    },
                    enabled = duration > 0,
                    modifier = Modifier.fillMaxWidth().height(32.dp),
                    thumb = { _ ->
                        if (prefs.musicProgressWavy) {
                            Box(
                                Modifier.width(4.dp).height(musicWaveThumbHeight(true))
                                    .clip(RoundedCornerShape(50))
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                        } else {
                            SliderDefaults.Thumb(sliderInteractionSource)
                        }
                    },
                    track = { sliderState ->
                        if (prefs.musicProgressWavy) {
                            val fraction = musicSliderProgress(
                                sliderState.value, sliderState.valueRange.start,
                                sliderState.valueRange.endInclusive,
                            )
                            MusicWavyProgressTrack(
                                fraction, Modifier.fillMaxWidth().height(20.dp),
                                active = state.playing && prefs.style.motion,
                                stroke = 4.dp,
                            )
                        } else {
                            SliderDefaults.Track(sliderState)
                        }
                    },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(elapsed((draggedPosition?.toLong() ?: position)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(elapsed(duration), style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(12.dp))
                MusicPlayerButtons(music, state)
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceAround) {
                    if (!dual) IconButton(onClick = hapticClick { showLyrics = !showLyrics }) {
                        Icon(Icons.Outlined.Lyrics, if (showLyrics) "封面" else "歌词")
                    }
                    IconButton(onClick = hapticClick { tool = MusicTool.LYRICS }) {
                        Icon(Icons.Rounded.Tune, "歌词设置")
                    }
                    IconButton(onClick = hapticClick { tool = MusicTool.SOUND }) {
                        Icon(Icons.Rounded.Speed, "速度与音调")
                    }
                    IconButton(onClick = hapticClick { showQueue = true }) {
                        Icon(Icons.Rounded.QueueMusic, "播放队列")
                    }
                }
                state.error?.let { Text(it, Modifier.padding(vertical = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (!dual) Spacer(Modifier.height(16.dp))
                }
            }
            if (dual) {
                LandscapePlayer(
                    artwork = { size -> artwork(size, pullDown) },
                    title = songTitle,
                    transport = transport,
                    lyrics = lyricsPanel,
                    modifier = Modifier.weight(1f),
                    moving = player.moving,
                )
            } else {
                songTitle(false)
                GreenMusicAlbumLyricsSwitcher(
                    trackKey = track.scopeId,
                    lyricsVisible = showLyrics,
                    expanded = expanded,
                    onChange = { showLyrics = it },
                    moving = player.moving,
                    modifier = Modifier.weight(1f).fillMaxWidth().then(pullDown),
                    album = {
                        // Keep this node mounted even while lyrics are displayed.
                        // Decoding the cover again on return caused a brief placeholder flash.
                        // Album and bilingual subtitle occupy two independent fixed
                        // zones.  A 320dp cover plus the former verticalScroll used
                        // to push the translated line offscreen until a manual swipe.
                        Column(Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(Modifier.fillMaxWidth().weight(1f).padding(vertical = 8.dp),
                                contentAlignment = Alignment.Center) {
                                BoxWithConstraints(Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center) {
                                    val coverSize = minOf(maxWidth, maxHeight, 320.dp)
                                        .coerceAtLeast(1.dp)
                                    artwork(coverSize, Modifier.clickable(onClick = hapticClick { showLyrics = true }))
                                }
                            }
                            if (prefs.musicCoverLyrics) {
                                // Exactly the same position for monolingual and bilingual
                                // lyrics: reserve enough height for two lines of each.
                                Box(Modifier.fillMaxWidth().height(112.dp),
                                    contentAlignment = Alignment.Center) {
                                    Column(Modifier.fillMaxWidth().then(controls)
                                        .clickable(onClick = hapticClick { showLyrics = true })
                                        .padding(horizontal = 8.dp, vertical = 5.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(if (loadingLyrics) "正在读取歌词…"
                                            else currentLyric(lyric, lyricPosition, track.artist),
                                            textAlign = TextAlign.Center,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        if (!loadingLyrics) currentMusicLyricLine(lyric, lyricPosition)
                                            ?.translation?.takeIf { it.isNotBlank() }?.let { translation ->
                                                Text(translation, textAlign = TextAlign.Center,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    lineHeight = 19.sp,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                    }
                                }
                            }
                        }
                    },
                    lyrics = { lyricsPanel() },
                )
                transport()
            }
        }
    }
    if (showQueue) GreenMusicQueueSheet(music) { showQueue = false }
    tool?.let { MusicToolSheet(it, music, prefs) { tool = null } }
    }
}

/** Both queue surfaces resolve only composed rows. A new item must never
 * inherit an earlier row's image while the WebDAV probe is in flight. */
@Composable
internal fun rememberQueueSong(music: WebAlbumMusicPlayback, song: MusicTrack): MusicTrack {
    var displayed by remember(music, song) { mutableStateOf(song) }
    LaunchedEffect(music, song) {
        displayed = music.queueSong(song)
    }
    return displayed
}

@Composable
internal fun MusicQueueLocateButton(
    music: WebAlbumMusicPlayback,
    songs: List<MusicTrack>,
    list: LazyListState,
    tint: Color = LocalContentColor.current,
) {
    IconButton(
        modifier = Modifier.size(48.dp),
        onClick = hapticClick {
            // Use the live index, not a captured value from when the sheet opened.
            music.state.value.queuePosition(songs)?.let { list.requestScrollToItem(it) }
        },
    ) {
        Icon(Icons.Outlined.MyLocation, "定位到当前歌曲", tint = tint)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun GreenMusicQueueSheet(music: WebAlbumMusicPlayback, onDismiss: () -> Unit) {
    val state by music.state.collectAsState()
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState(state.index.coerceAtLeast(0))
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 16.dp, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("播放队列 · " + state.songs.size + " 首",
                Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (state.current != null) MusicQueueLocateButton(music, state.songs, list)
            IconButton(onClick = hapticClick(onDismiss)) {
                Icon(Icons.Rounded.Close, "关闭队列")
            }
        }
        if (state.songs.isEmpty()) {
            Text("当前没有播放中的歌曲", Modifier.padding(horizontal = 24.dp, vertical = 24.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else LazyColumn(
            Modifier.fillMaxWidth().heightIn(max = 520.dp).navigationBarsPadding(), state = list
        ) {
            itemsIndexed(state.songs, key = { i, song -> song.scopeId + "#" + i }) { index, raw ->
                val song = rememberQueueSong(music, raw)
                ListItem(
                    headlineContent = {
                        Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    supportingContent = {
                        Text(song.artist.ifBlank { "未知歌手" },
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    leadingContent = { GreenMusicCover(song, Modifier.size(42.dp), 12.dp) },
                    trailingContent = {
                        if (index == state.index)
                            Icon(Icons.Rounded.GraphicEq, "正在播放",
                                tint = MaterialTheme.colorScheme.primary)
                    },
                    colors = ListItemDefaults.colors(containerColor = if (index == state.index)
                        MaterialTheme.colorScheme.primary.copy(alpha = .09f) else Color.Transparent),
                    modifier = Modifier.clickable(onClick = hapticClick {
                        onDismiss()
                        scope.launch { music.select(index) }
                    }),
                )
            }
        }
    }
}
