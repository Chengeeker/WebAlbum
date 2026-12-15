package com.webdav.album

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal interface PlayerDrag {
    fun start(): Boolean
    fun move(deltaY: Float)
    fun end(velocityY: Float?)
}

internal fun playerReleaseTarget(progress: Float, velocityDp: Float?, expanded: Boolean): Boolean =
    when {
        velocityDp == null -> expanded
        velocityDp <= -650f -> true
        velocityDp >= 650f -> false
        else -> progress >= .5f
    }

private fun Float.window(start: Float, end: Float): Float {
    val t = ((this - start) / (end - start)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

internal fun miniContentAlpha(progress: Float) = 1f - progress.window(0f, .18f)
internal fun fullContentAlpha(progress: Float) = progress.window(.53f, .84f)
internal fun playerTintAlpha(progress: Float) = progress.window(0f, .21f)

/** The cover grows early while the card's upper edge stays directly under the finger.
 * Both endpoints are layout measurements, including insets and multi-line titles. */
internal fun playerArtworkFrame(mini: Rect, full: Rect, progress: Float): Rect {
    val p = progress.coerceIn(0f, 1f)
    val arc = p * (1f - p)
    val growth = full.width - mini.width
    val side = mini.width + growth * (p + arc)
    val left = mini.left + (full.left - mini.left) * p + growth * .28f * arc
    val top = mini.top + (full.top - mini.top) * p + growth * .29f * arc
    return Rect(left, top, left + side, top + side)
}

/** One writer at a time. Drags write synchronously, only the remaining distance
 * animates on release. A tap or Back can reverse a settling animation in place. */
@Stable
internal class PlayerExpansion(
    expanded: Boolean,
    private val motion: Boolean,
    private val density: Float,
    private val scope: CoroutineScope,
    private val onTarget: (Boolean) -> Unit,
) : PlayerDrag {
    var progress by mutableFloatStateOf(if (expanded) 1f else 0f)
        private set
    var moving by mutableStateOf(false)
        private set
    var travelPx by mutableFloatStateOf(0f)
    var miniArtwork by mutableStateOf(Rect.Zero)
    var fullArtwork by mutableStateOf(Rect.Zero)
    val top get() = travelPx * (1f - progress)
    val artworkFrame get() = playerArtworkFrame(miniArtwork, fullArtwork, progress)
    val headerOffset get() = if (moving && fullArtwork.width > 0f && miniArtwork.width > 0f)
        minOf(top, artworkFrame.top - fullArtwork.top) else top
    // The title follows the cover. Reveal the toolbar only once its icons
    // clear the rounded upper edge, independently of the title's opacity.
    val toolbarAlpha get() = fullContentAlpha(progress) *
        (1f - (top - headerOffset) / (16f * density)).coerceIn(0f, 1f)
    val miniTextOffset get() = if (moving && fullArtwork.width > 0f && miniArtwork.width > 0f)
        artworkFrame.right - miniArtwork.right else 0f

    private var target = expanded
    var isDragging by mutableStateOf(false)
        private set
    private var dragged = progress
    private var settle: Job? = null

    override fun start(): Boolean {
        if (isDragging || travelPx <= 0f) return false
        settle?.cancel()
        isDragging = true
        dragged = progress
        moving = motion
        return true
    }

    override fun move(deltaY: Float) {
        if (!isDragging || travelPx <= 0f) return
        dragged = (dragged - deltaY / travelPx).coerceIn(0f, 1f)
        if (motion) progress = dragged
    }

    override fun end(velocityY: Float?) {
        if (isDragging) request(playerReleaseTarget(dragged, velocityY?.div(density), target))
    }

    fun request(open: Boolean) {
        settle?.cancel()
        isDragging = false
        if (target != open) {
            target = open
            onTarget(open)
        }
        val destination = if (open) 1f else 0f
        val remaining = abs(progress - destination)
        if (!motion || remaining < .001f) {
            progress = destination
            moving = false
            return
        }
        moving = true
        settle = scope.launch {
            val duration = (100 + 320 * remaining).roundToInt()
            animate(progress, destination, animationSpec = tween(
                duration, easing = CubicBezierEasing(.22f, .66f, .31f, 1f),
            )) { value, _ -> progress = value }
            progress = destination
            moving = false
        }
    }
}
