package com.webdav.album

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer

data class SleepTimerState(
    val deadlineMs: Long,
    val finishTrack: Boolean,
    val waitingForEnd: Boolean = false,
)

/** Owned by the in-process playback service. No activity or controller has to stay connected. */
@UnstableApi
internal class MusicSleepTimer : Player.Listener {
    var state by mutableStateOf<SleepTimerState?>(null)
        private set
    private var player: ExoPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
    private val deadline = Runnable { expire() }

    fun attach(engine: ExoPlayer) {
        player?.let { detach(it) }
        player = engine
        engine.addListener(this)
    }

    fun detach(engine: Player) {
        if (engine !== player) return
        cancel()
        engine.removeListener(this)
        player = null
    }

    fun start(minutes: Int, finishTrack: Boolean) {
        cancel()
        val engine = player ?: return
        if (engine.mediaItemCount == 0) return
        val delayMs = minutes.coerceIn(1, 120) * 60_000L
        state = SleepTimerState(SystemClock.elapsedRealtime() + delayMs, finishTrack)
        handler.postDelayed(deadline, delayMs)
    }

    fun cancel() {
        handler.removeCallbacks(deadline)
        val waiting = state?.waitingForEnd == true
        state = null
        if (waiting) player?.setPauseAtEndOfMediaItems(false)
    }

    private fun expire() {
        val timer = state ?: return
        val engine = player ?: return cancel()
        if (!engine.playWhenReady || engine.mediaItemCount == 0 ||
            engine.playbackState == Player.STATE_IDLE || engine.playbackState == Player.STATE_ENDED
        ) return cancel()
        if (timer.finishTrack) {
            // Stop on the renderer boundary, including repeat-one. Do not estimate
            // the remaining time from duration, speed, silence or buffering.
            state = timer.copy(waitingForEnd = true)
            engine.setPauseAtEndOfMediaItems(true)
        } else {
            cancel()
            engine.pause()
        }
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        val timer = state ?: return
        // Both an explicit pause and ExoPlayer's end-of-item pause finish the timer.
        if (timer.waitingForEnd) {
            if (!playWhenReady) cancel()
            return
        }
        // Handler delays use uptime. If the phone slept while paused, the old
        // deadline must not suddenly interrupt a later, manually resumed session.
        val remaining = timer.deadlineMs - SystemClock.elapsedRealtime()
        if (remaining <= 0L) return cancel()
        if (playWhenReady) {
            handler.removeCallbacks(deadline)
            handler.postDelayed(deadline, remaining)
        }
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        if (playbackState == Player.STATE_ENDED || playbackState == Player.STATE_IDLE) cancel()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        val timer = state ?: return
        if (mediaItem == null) return cancel()
        // Also cover hardware skips and a transition racing the deadline callback.
        if (timer.waitingForEnd || SystemClock.elapsedRealtime() >= timer.deadlineMs) {
            cancel()
            player?.pause()
        }
    }
}
