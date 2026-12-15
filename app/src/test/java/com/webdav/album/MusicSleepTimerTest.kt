package com.webdav.album

import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.Proxy
import java.time.Duration
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicSleepTimerTest {
    private val timer = MusicSleepTimer()
    private var listener: Player.Listener? = null
    private var playing = true
    private var count = 2
    private var pauseAtEnd = false
    // Accept only the service calls needed by the timer. In particular it must
    // never change repeat mode, seek a song or clear the active playlist.
    private val player = Proxy.newProxyInstance(
        ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java),
    ) { _, method, args ->
        when (method.name) {
            "addListener" -> { listener = args!![0] as Player.Listener; null }
            "removeListener" -> { listener = null; null }
            "getMediaItemCount" -> count
            "getPlayWhenReady" -> playing
            "getPlaybackState" -> Player.STATE_READY
            "setPauseAtEndOfMediaItems" -> { pauseAtEnd = args!![0] as Boolean; null }
            "pause" -> { playing = false; null }
            else -> error("Unexpected player command: ${method.name}")
        }
    } as ExoPlayer

    @Before fun attach() = timer.attach(player)

    private fun advance(seconds: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
    }

    @Test fun emptyQueueCannotArmAndDurationIsBounded() {
        count = 0
        timer.start(1, true)
        assertNull(timer.state)
        count = 1
        val now = SystemClock.elapsedRealtime()
        timer.start(999, false)
        assertEquals(now + 120 * 60_000L, timer.state!!.deadlineMs)
        timer.start(0, false)
        assertEquals(now + 60_000L, timer.state!!.deadlineMs)
        timer.cancel()
        advance(61)
        assertTrue(playing)
    }

    @Test fun replacingTheCountdownRemovesTheOldDeadline() {
        timer.start(1, true)
        advance(30)
        timer.start(1, false)
        advance(59)
        assertTrue(playing)
        assertFalse(pauseAtEnd)
        advance(1)
        assertFalse(playing)
        assertNull(timer.state)
    }

    @Test fun finishTrackArmsTheRendererOnceAndResetsAfterItsPause() {
        timer.start(1, true)
        advance(59)
        assertFalse(pauseAtEnd)
        listener!!.onMediaItemTransition(MediaItem.EMPTY, Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        advance(1)
        assertTrue(timer.state!!.waitingForEnd)
        assertTrue(pauseAtEnd)
        assertTrue(playing)
        listener!!.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM)
        assertFalse(pauseAtEnd)
        assertNull(timer.state)
    }

    @Test fun manualOrRepeatTransitionWhileFinishingCannotStartAnotherTrack() {
        for (reason in listOf(Player.MEDIA_ITEM_TRANSITION_REASON_SEEK, Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)) {
            playing = true
            timer.start(1, true)
            advance(60)
            listener!!.onMediaItemTransition(MediaItem.EMPTY, reason)
            assertFalse(playing)
            assertFalse(pauseAtEnd)
            assertNull(timer.state)
        }
    }

    @Test fun pausedAtDeadlineOrPausedWhileWaitingDoesNotAffectFuturePlayback() {
        timer.start(1, true)
        playing = false
        listener!!.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        advance(60)
        assertNull(timer.state)
        playing = true
        timer.start(1, true)
        advance(60)
        assertTrue(pauseAtEnd)
        listener!!.onPlayWhenReadyChanged(false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        assertFalse(pauseAtEnd)
        assertNull(timer.state)
    }

    @Test fun queueEndRestartAndServiceReleaseRestoreNormalAdvancement() {
        timer.start(1, true)
        advance(60)
        timer.start(1, false)
        assertFalse(pauseAtEnd)
        listener!!.onPlaybackStateChanged(Player.STATE_ENDED)
        assertNull(timer.state)
        timer.start(1, true)
        listener!!.onMediaItemTransition(null, Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED)
        assertNull(timer.state)
        timer.start(1, true)
        advance(60)
        timer.detach(player)
        assertNull(listener)
        assertNull(timer.state)
        assertFalse(pauseAtEnd)
    }

    @Test fun pitchAndSpeedAreIndependentAndPitchRoundTripsInSemitones() {
        val original = PlaybackParameters(1.25f)
        for (n in -12..12) {
            val tuned = original.musicPitch(n)
            assertEquals(1.25f, tuned.speed, 0f)
            assertEquals(n, musicPitchSemitones(tuned.pitch))
            assertEquals(tuned.pitch, tuned.musicSpeed(.75f).pitch, 0f)
        }
        assertEquals(.5f, original.musicPitch(-20).pitch, 0f)
        assertEquals(2f, original.musicPitch(20).pitch, 0f)
        assertEquals(1f, original.musicSpeed(Float.NaN).speed, 0f)
        assertEquals(.5f, original.musicSpeed(0f).speed, 0f)
        assertEquals(2f, original.musicSpeed(5f).speed, 0f)
    }
}
