package com.webdav.album

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.LocalLucentStyle
import dev.chengeeker.lucent.review.hapticClick

internal fun shouldShowMiniPlayer(
    available: Boolean, hasTrack: Boolean, miniEnabled: Boolean,
    expanded: Boolean, dismissed: Boolean,
): Boolean = available && hasTrack && miniEnabled && !expanded && !dismissed

/** One coordinated timeline: only the MINI moves; action bar only fades. */
internal object MiniSelectionMotionTiming {
    const val MINI_RISE_MS = 160
    const val BAR_FADE_IN_DELAY_MS = 120
    const val BAR_FADE_IN_MS = 105
    const val BAR_FADE_OUT_MS = 90
    const val MINI_LOWER_DELAY_MS = 100
    const val MINI_LOWER_MS = 160
}

/**
 * This is an ABSOLUTE mini destination, shared by mini, fullscreen return
 * and the interruption hit target. Do not derive it from AnimatedVisibility:
 * while fullscreen is open, the mini is hidden but its destination must still
 * be at the selected/raised position.
 */
internal val miniPlayerBottomClearance = 16.dp

/** Additional displacement while the selection bottom bar is present. */
internal fun miniSelectionLift(
    selecting: Boolean, miniAvailable: Boolean, navigationInset: Boolean,
): androidx.compose.ui.unit.Dp =
    if (!selecting || !miniAvailable) 0.dp
    else if (navigationInset) 48.dp else 56.dp

/** Bottom position in dp relative to the system navigation safe area. */
internal fun miniPlayerAnchorBottom(
    selecting: Boolean, miniAvailable: Boolean, navigationInset: Boolean,
): androidx.compose.ui.unit.Dp =
    miniPlayerBottomClearance + miniSelectionLift(selecting, miniAvailable, navigationInset)

internal fun canInterruptMusicCollapse(
    available: Boolean,
    hasTrack: Boolean,
    miniEnabled: Boolean,
    expanded: Boolean,
    fullscreenStillPresent: Boolean,
): Boolean = available && hasTrack && miniEnabled && !expanded && fullscreenStillPresent

/**
 * Pixel-perfect bounds of the morphing playback background. The starting
 * rectangle is the ACTUAL 24dp-radius mini Surface (not its padded wrapper):
 *
 * bottom = screenBottom - navBar - 16dp clearance - selectionLift - 6dp
 * top    = bottom - 58dp
 *
 * The top edge travels almost a full screen, while the bottom has only a
 * short distance to grow. Separate coordinated easing keeps them natural.
 */
internal data class CapsuleFillGeometry(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val radius: Float,
)

internal fun capsuleFillGeometry(
    width: Float, height: Float, density: Float,
    navBottomPx: Float, liftPx: Float,
    head: Float, foot: Float, sides: Float, corners: Float = head,
): CapsuleFillGeometry {
    val safeWidth = width.coerceAtLeast(1f)
    val safeHeight = height.coerceAtLeast(1f)
    val miniBottom = (safeHeight - navBottomPx - liftPx - 22f * density)
        .coerceIn(0f, safeHeight)
    val miniTop = (miniBottom - miniPlayerCompactRowHeight.value * density)
        .coerceAtLeast(0f)
    val h = head.coerceIn(0f, 1f)
    val f = foot.coerceIn(0f, 1f)
    val t = sides.coerceIn(0f, 1f)
    val margin = (12f * density).coerceAtMost(safeWidth * .45f)
    return CapsuleFillGeometry(
        left = margin * (1f - t),
        top = miniTop * (1f - h),
        right = safeWidth - margin * (1f - t),
        bottom = miniBottom + (safeHeight - miniBottom) * f,
        radius = 24f * density * (1f - corners.coerceIn(0f, 1f)),
    )
}

/** Keep the rounded leading edge until the card reaches the top inset. */
internal fun playerCapsule(
    width: Float, height: Float, density: Float, navPx: Float, liftPx: Float, progress: Float,
): CapsuleFillGeometry {
    val p = progress.coerceIn(0f, 1f)
    return capsuleFillGeometry(
        width, height, density, navPx, liftPx,
        head = p, foot = p, sides = p, corners = ((p - .88f) / .12f).coerceIn(0f, 1f),
    )
}

@Composable
internal fun GreenMusicPlayerTransition(
    music: WebAlbumMusicPlayback,
    prefs: AlbumPreferences,
    expanded: Boolean,
    available: Boolean,
    miniDismissed: Boolean,
    selecting: Boolean,
    player: PlayerExpansion,
    revealFromBottom: Boolean,
    onDismissMini: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by music.state.collectAsState()
    val hasTrack = state.current != null
    // The first fullscreen open previously initialized palette and both
    // album/lyric pages together. Precompute the per-cover tonal palette
    // while the mini-player is idle; no GL layers or fullscreen UI are kept
    // rendering in the background.
    val paletteTrack = state.current
    val dark = MaterialTheme.colorScheme.background.luminance() < .5f
    LaunchedEffect(paletteTrack?.scopeId, paletteTrack?.artwork, dark) {
        val artwork = paletteTrack?.artwork ?: return@LaunchedEffect
        MusicArtworkPaletteCache.getOrPrepare(paletteTrack.scopeId, artwork, dark)
    }
    val motion = LocalLucentStyle.current.motion
    val miniTarget = shouldShowMiniPlayer(
        available, hasTrack, prefs.musicMiniPlayer, expanded, miniDismissed,
    )
    val fullTarget = available && hasTrack && expanded
    val density = LocalDensity.current
    val moving = player.moving
    val ease = remember { CubicBezierEasing(.215f, .61f, .355f, 1f) }
    val inset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() > 0.dp
    // Keep this position stable throughout expansion and return. Previously it
    // became zero while fullscreen was visible, so shared elements flew to the
    // selection action bar instead of the raised mini-player.
    val liftTarget = miniSelectionLift(
        selecting, hasTrack && prefs.musicMiniPlayer, inset,
    )
    val lift by animateDpAsState(
        targetValue = liftTarget,
        animationSpec = if (!motion) tween(0) else if (selecting)
            tween(MiniSelectionMotionTiming.MINI_RISE_MS, easing = ease)
        else tween(
            MiniSelectionMotionTiming.MINI_LOWER_MS,
            delayMillis = MiniSelectionMotionTiming.MINI_LOWER_DELAY_MS,
            easing = ease,
        ),
        label = "mini-lifts-for-bottom-selection-bar",
    )
    val enterMini = if (!motion || moving) EnterTransition.None
        else if (revealFromBottom) slideInVertically(tween(300, easing = ease)) { height ->
            height + with(density) { liftTarget.roundToPx() }
        } + fadeIn(tween(200, easing = ease))
        else fadeIn(tween(260, easing = ease))
    val exitMini = if (motion && !fullTarget) fadeOut(tween(160)) +
        slideOutVertically(tween(220, easing = ease)) { if (miniDismissed) it else 0 }
        else ExitTransition.None
    val reopen by rememberUpdatedState(hapticClick { player.request(true) })
    val fillBackground = MaterialTheme.colorScheme.surface
    val miniTokens = rememberMiniPlayerGlassTokens()
    val navPx = WindowInsets.navigationBars.getBottom(density).toFloat()
    val liftPx = with(density) { lift.toPx() }
    val pixelDensity = density.density
    val outline = remember { Path() }

    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val travel = playerCapsule(width, height, pixelDensity, navPx, liftPx, 0f).top
        SideEffect { player.travelPx = travel }
        // Draw one outline over a fixed full-size layout. Only drawing and layer
        // transforms read per-frame progress, never the artwork decoder or GPU lens.
        if (fullTarget || moving) {
            GreenMusicPlayerScreen(
                music, prefs, onBack = { player.request(false) }, expanded = fullTarget,
                player = player,
                modifier = Modifier.fillMaxSize()
                    // Keep blank areas of the full player from routing taps to WebDAV actions.
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
                    .then(if (moving) Modifier.clearAndSetSemantics { } else Modifier)
                    .drawWithContent {
                        val p = player.progress
                        if (p == 1f) {
                            drawContent()
                        } else {
                            val frame = playerCapsule(size.width, size.height, pixelDensity, navPx, liftPx, p)
                            outline.reset()
                            outline.addRoundRect(RoundRect(
                                Rect(frame.left, frame.top, frame.right, frame.bottom),
                                CornerRadius(frame.radius, frame.radius),
                            ))
                            clipPath(outline) {
                                drawRect(androidx.compose.ui.graphics.lerp(
                                    miniTokens.fill, fillBackground, playerTintAlpha(p),
                                ))
                                this@drawWithContent.drawContent()
                            }
                        }
                    },
            )
        }
        AnimatedVisibility(
            visible = miniTarget || moving,
            modifier = Modifier.align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = miniPlayerBottomClearance)
                .offset(y = -lift),
            enter = enterMini,
            exit = exitMini,
        ) {
            GreenMusicMiniPlayer(
                music, { player.request(true) }, onDismissMini, prefs,
                modifier = Modifier.fillMaxWidth()
                    .then(if (moving) Modifier.clearAndSetSemantics { } else Modifier)
                    .drawWithContent {
                        // The observer and both measured anchors stay in window coordinates.
                        translate(top = -player.travelPx * player.progress) {
                            this@drawWithContent.drawContent()
                        }
                    }
                    .graphicsLayer { alpha = miniContentAlpha(player.progress) },
                artworkModifier = Modifier.onGloballyPositioned {
                    player.miniArtwork = Rect(it.positionInRoot(), it.size.toSize())
                }.drawWithContent { if (!moving) drawContent() },
                metadataModifier = Modifier.graphicsLayer { translationX = player.miniTextOffset },
                renderGlassBackground = !moving,
                drag = player,
            )
        }

        if (moving) {
            // New pointers cannot hit invisible controls or the library underneath.
            // The pointer that began this gesture retains its original hit path.
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false).consume()
                    if (player.isDragging) player.end(null)
                    do {
                        val event = awaitPointerEvent()
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            })
            BackHandler { player.request(false) }
        }
        if (canInterruptMusicCollapse(
                available, hasTrack, prefs.musicMiniPlayer && !miniDismissed, expanded,
                moving && !player.isDragging,
            )
        ) {
            Box(
                Modifier.align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = miniPlayerBottomClearance)
                    .offset(y = -lift)
                    .fillMaxWidth()
                    .height(miniPlayerCompactRowHeight + 10.dp)
                    .pointerInput(Unit) {
                        awaitEachGesture {
                            awaitFirstDown(false, PointerEventPass.Initial).consume()
                            reopen()
                        }
                    }
                    .semantics {
                        role = Role.Button
                        contentDescription = "立即重新展开音乐播放器"
                        onClick { reopen(); true }
                    },
            )
        }
    }
}
