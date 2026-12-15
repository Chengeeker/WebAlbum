package com.webdav.album

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** Down-swipe must dominate horizontal song-switch gestures. */
internal fun isMiniPlayerDismissSwipe(
    deltaX: Float, deltaY: Float, minimumDown: Float,
    velocityY: Float = 0f, minimumFling: Float = Float.POSITIVE_INFINITY,
): Boolean {
    val downDominates = deltaY > 0 && deltaY > kotlin.math.abs(deltaX) * 1.05f
    return downDominates && (deltaY >= minimumDown ||
        (deltaY >= minimumDown * .55f && velocityY >= minimumFling))
}

/** Positive = vertical, negative = horizontal skip, zero = still undecided. */
internal fun miniPlayerSwipeIntent(dx: Float, dy: Float, slop: Float): Int = when {
    abs(dy) > slop && abs(dy) > abs(dx) * 1.05f -> 1
    abs(dx) > slop && abs(dx) > abs(dy) * 1.45f -> -1
    else -> 0
}

/** One lock per pointer stream. Reversing a pull must never turn it into a dismissal. */
internal class PlayerPullGesture(
    private val drag: PlayerDrag,
    private val slop: Float,
    private val onPullStart: () -> Unit = {},
    private val onDismissMove: ((Float) -> Unit)? = null,
    private val onDismissEnd: (Float, Float, Float?) -> Unit = { _, _, _ -> },
) {
    enum class Action { Pending, Pass, Pull, Dismiss }

    private var action = Action.Pending
    var distance = Offset.Zero
        private set

    fun move(delta: Offset): Action {
        distance += delta
        val first = action == Action.Pending
        if (first) {
            val intent = miniPlayerSwipeIntent(distance.x, distance.y, slop)
            action = when {
                intent == 0 -> Action.Pending
                intent == -1 -> Action.Pass
                onDismissMove != null && distance.y > 0f -> Action.Dismiss
                onDismissMove == null && distance.y < 0f -> Action.Pass
                drag.start() -> Action.Pull
                else -> Action.Pass
            }
        }
        when (action) {
            Action.Pull -> {
                if (first) onPullStart()
                val dy = if (first) distance.y - sign(distance.y) * slop else delta.y
                if (dy != 0f) drag.move(dy)
            }
            Action.Dismiss -> onDismissMove?.invoke(distance.y)
            else -> Unit
        }
        return action
    }

    fun end(velocityY: Float?) {
        when (action) {
            Action.Pull -> drag.end(velocityY)
            Action.Dismiss -> onDismissEnd(distance.x, distance.y, velocityY)
            else -> Unit
        }
    }
}

internal suspend fun AwaitPointerEventScope.trackPlayerPull(
    down: PointerInputChange, gesture: PlayerPullGesture,
) {
    if (down.isConsumed || currentEvent.changes.size != 1) return
    val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, Offset.Zero) }
    var velocityY: Float? = null
    try {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.singleOrNull() ?: break
            // Compose delivers cancellation as a consumed UP or coroutine cancellation.
            if (change.id != down.id || change.isConsumed) break
            // Use frame-local deltas so closing the inline queue cannot move the finger.
            val action = gesture.move(change.position - change.previousPosition)
            tracker.addPosition(change.uptimeMillis, gesture.distance)
            when (action) {
                PlayerPullGesture.Action.Pass -> return
                PlayerPullGesture.Action.Pending -> {
                    if (!change.pressed) return
                    awaitPointerEvent(PointerEventPass.Final)
                    if (change.isConsumed) return
                }
                else -> {
                    change.consume()
                    if (!change.pressed) {
                        velocityY = tracker.calculateVelocity().y
                        break
                    }
                }
            }
        }
    } finally {
        gesture.end(velocityY)
    }
}

internal fun Modifier.playerPullDown(drag: PlayerDrag): Modifier = pointerInput(drag) {
    val slop = 7.dp.toPx()
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        trackPlayerPull(down, PlayerPullGesture(drag, slop))
    }
}

/** Elastic horizontal song switching, adapted from GreenMusic.ui.SwipeFrame. */
@Composable
internal fun GreenMusicSwipeFrame(
    key: Any,
    hasNeighbor: (Int) -> Boolean,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val currentHasNeighbor by rememberUpdatedState(hasNeighbor)
    val currentOnChange by rememberUpdatedState(onChange)
    val progress = remember { Animatable(0f) }
    var distance by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var settling by remember { mutableStateOf<Job?>(null) }
    var previousKey by remember { mutableStateOf(key) }
    var awaitingTrack by remember { mutableStateOf(false) }
    LaunchedEffect(key) {
        if (previousKey != key) {
            settling?.cancel()
            awaitingTrack = false
            dragging = false
            distance = 0f
            progress.snapTo(0f)
            // Keep key != previousKey until the progress reset completes.
            // Otherwise a delayed snap could render the old offset once.
            previousKey = key
        }
    }
    // A Media3 selection can take one or more frames. Keep the NEXT
    // song onscreen at the completed swipe position until the model's key
    // advances. This prevents a frame of the old song snapping back.
    LaunchedEffect(awaitingTrack, key) {
        if (awaitingTrack) {
            delay(2500)
            if (awaitingTrack && previousKey == key) {
                awaitingTrack = false
                progress.animateTo(0f, tween(180))
            }
        }
    }
    BoxWithConstraints(modifier.clipToBounds()) {
        val width = with(density) { maxWidth.toPx() }.coerceAtLeast(1f)
        val threshold = with(density) { 50.dp.toPx() }
        fun settle(commit: Boolean) {
            val step = if (distance < 0f) 1 else -1
            dragging = false
            settling?.cancel()
            settling = scope.launch {
                val from = distance
                progress.snapTo(from)
                progress.animateTo(
                    if (commit) -step * width else 0f,
                    tween(220, easing = CubicBezierEasing(.215f, .61f, .355f, 1f)),
                )
                if (commit) {
                    // Do not snap back until the selected track actually changes.
                    awaitingTrack = true
                    currentOnChange(step)
                } else {
                    distance = 0f
                    progress.snapTo(0f)
                }
            }
        }
        // When the NEW key first reaches composition, render it at x=0 even
        // before LaunchedEffect(key) has reset the old Animatable.
        val offset = if (key != previousKey) 0f
            else if (dragging) distance else progress.value
        Box(Modifier.fillMaxSize().pointerInput(key, width) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
                var horizontal = false
                var vertical = false
                var completed = false
                do {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.singleOrNull() ?: break
                    if (change.id != down.id || change.isConsumed) break
                    val delta = change.position - down.position
                    tracker.addPosition(change.uptimeMillis, change.position)
                    if (!horizontal && !vertical) {
                        val intent = miniPlayerSwipeIntent(
                            delta.x, delta.y, 14.dp.toPx(),
                        )
                        horizontal = intent == -1
                        vertical = intent == 1
                        if (horizontal) {
                            settling?.cancel()
                            dragging = true
                        }
                    }
                    if (horizontal) {
                        distance = if (currentHasNeighbor(if (delta.x < 0) 1 else -1))
                            delta.x.coerceIn(-width, width) else 0f
                        change.consume()
                    }
                    if (!change.pressed) {
                        if (horizontal) {
                            val speed = tracker.calculateVelocity().x
                            val allowed = currentHasNeighbor(if (distance < 0) 1 else -1)
                            settle(allowed && abs(distance) >= threshold &&
                                (abs(speed) < 200 || sign(speed) == sign(distance)))
                            completed = true
                        }
                        break
                    }
                    if (vertical) break
                } while (true)
                if (horizontal && !completed) settle(false)
            }
        }) {
            Box(Modifier.fillMaxSize().graphicsLayer { translationX = offset }) { content(0) }
            val step = if (offset < 0f) 1 else -1
            if (offset != 0f && currentHasNeighbor(step)) {
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = offset + step * width }) {
                    content(step)
                }
            }
        }
    }
}
