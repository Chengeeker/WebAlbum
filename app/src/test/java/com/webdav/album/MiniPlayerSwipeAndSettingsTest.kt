package com.webdav.album

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class MiniPlayerSwipeAndSettingsTest {
    private class RecordingDrag(private val enabled: Boolean = true) : PlayerDrag {
        var starts = 0
        val deltas = mutableListOf<Float>()
        val releases = mutableListOf<Float?>()
        override fun start(): Boolean {
            starts++
            return enabled
        }
        override fun move(deltaY: Float) { deltas.add(deltaY) }
        override fun end(velocityY: Float?) { releases.add(velocityY) }
    }

    @Test fun miniPullDeductsSlopOnceAndStaysLockedThroughReversal() {
        val drag = RecordingDrag()
        val pull = PlayerPullGesture(drag, 7f, onDismissMove = { error("Unexpected dismissal") })
        assertEquals(PlayerPullGesture.Action.Pending, pull.move(Offset(3f, -5f)))
        assertEquals(0, drag.starts)
        assertEquals(PlayerPullGesture.Action.Pull, pull.move(Offset(1f, -5f)))
        pull.move(Offset(0f, -20f))
        pull.move(Offset(0f, 60f))
        pull.end(840f)
        assertEquals(1, drag.starts)
        assertEquals(listOf(-3f, -20f, 60f), drag.deltas)
        assertEquals(listOf(840f), drag.releases)
    }

    @Test fun fullscreenOnlyClaimsDownAndForwardsCancellation() {
        val drag = RecordingDrag()
        for (delta in listOf(Offset(0f, -25f), Offset(22f, 10f), Offset(-22f, 10f))) {
            val rejected = PlayerPullGesture(drag, 7f)
            assertEquals(PlayerPullGesture.Action.Pass, rejected.move(delta))
            assertEquals(PlayerPullGesture.Action.Pass, rejected.move(Offset(0f, 90f)))
            rejected.end(null)
        }
        assertEquals(0, drag.starts)
        assertTrue(drag.releases.isEmpty())
        val pull = PlayerPullGesture(drag, 7f)
        pull.move(Offset(0f, 12f))
        pull.move(Offset(0f, -4f))
        pull.end(null)
        assertEquals(listOf(5f, -4f), drag.deltas)
        assertEquals(listOf<Float?>(null), drag.releases)
    }

    @Test fun disabledPullDoesNotClaimOrFinishADrag() {
        val drag = RecordingDrag(enabled = false)
        val pull = PlayerPullGesture(drag, 7f)
        assertEquals(PlayerPullGesture.Action.Pass, pull.move(Offset(0f, 30f)))
        pull.end(null)
        assertEquals(1, drag.starts)
        assertTrue(drag.deltas.isEmpty())
        assertTrue(drag.releases.isEmpty())
    }

    @Test fun downwardMiniGesturePreservesFullThresholdDistanceAndNeverStartsExpansion() {
        val drag = RecordingDrag()
        val positions = mutableListOf<Float>()
        var cancelled = false
        val pull = PlayerPullGesture(
            drag, 7f,
            onDismissMove = { positions.add(it) },
            onDismissEnd = { _, _, velocity -> cancelled = velocity == null },
        )
        pull.move(Offset(0f, 15f))
        pull.move(Offset(0f, -45f))
        pull.end(null)
        assertEquals(listOf(15f, -30f), positions)
        assertTrue(cancelled)
        assertEquals(0, drag.starts)
        assertTrue(drag.releases.isEmpty())
    }

    @Test fun downSwipeDismissesWhenItDominatesHorizontalMotion() {
        assertTrue(isMiniPlayerDismissSwipe(4f, 58f, 56f))
        assertTrue(isMiniPlayerDismissSwipe(-8f, 120f, 56f))
    }

    @Test fun horizontalSkipOrUpSwipeNeverDismissesTheMiniBar() {
        assertFalse(isMiniPlayerDismissSwipe(140f, 60f, 56f))
        assertFalse(isMiniPlayerDismissSwipe(-180f, 12f, 56f))
        assertFalse(isMiniPlayerDismissSwipe(0f, -110f, 56f))
        assertFalse(isMiniPlayerDismissSwipe(12f, 35f, 56f))
        assertFalse(isMiniPlayerDismissSwipe(60f, 60f, 56f))
    }

    @Test fun shortDownSwipeWorksNearBottomNavigationBar() {
        // The physical space below the bar is too short for the former 56dp.
        assertTrue(isMiniPlayerDismissSwipe(8f, 29f, 28f))
        assertTrue(isMiniPlayerDismissSwipe(5f, 17f, 28f,
            velocityY = 1100f, minimumFling = 650f))
        assertFalse(isMiniPlayerDismissSwipe(30f, 29f, 28f))
        assertFalse(isMiniPlayerDismissSwipe(5f, 12f, 28f,
            velocityY = 1100f, minimumFling = 650f))
        assertFalse(isMiniPlayerDismissSwipe(2f, -60f, 28f))
    }

    @Test fun smallScreenDismissAcceptsShortIntentionalDownSwipe() {
        assertTrue(isMiniPlayerDismissSwipe(3f, 15f, 14f))
        assertTrue(isMiniPlayerDismissSwipe(2f, 9f, 14f,
            velocityY = 900f, minimumFling = 550f))
        assertFalse(isMiniPlayerDismissSwipe(3f, 4f, 14f,
            velocityY = 900f, minimumFling = 550f))
        assertFalse(isMiniPlayerDismissSwipe(25f, 15f, 14f))
    }

    @Test fun dragGestureIsAnchoredOutsideMovingSurfaceAndNeverOscillatesAlpha() {
        val mini = listOf(
            java.io.File("src/main/java/com/webdav/album/GreenMusicPlayerUi.kt"),
            java.io.File("app/src/main/java/com/webdav/album/GreenMusicPlayerUi.kt"),
        ).first { it.isFile }.readText().substringAfter("internal fun GreenMusicMiniPlayer(")
            .substringBefore("/** Glyph boxes")
        assertTrue(mini.contains("val dismissThreshold = 14.dp.toPx()"))
        assertTrue(mini.contains(".then(miniBarSwipe)"))
        assertTrue(mini.contains("translationY = dismissDrag"))
        assertTrue(mini.contains("dismissDrag = (dy.coerceAtLeast(0f)"))
        assertFalse(mini.contains("modifier = miniBarSwipe"))
        assertFalse(mini.contains("alpha = (1f - offsetY"))
        assertFalse(mini.contains("targetValue = if (isDismissing)"))
        assertTrue(mini.contains("down.position.y < size.height - barTouchHeight"))
        assertTrue(mini.contains("velocity != null && isMiniPlayerDismissSwipe("))
    }

    @Test fun swipedAlbumCoverRemainsUnfadedAfterNewTrackComposes() {
        val file = listOf(
            java.io.File("src/main/java/com/webdav/album/GreenMusicPlayerUi.kt"),
            java.io.File("app/src/main/java/com/webdav/album/GreenMusicPlayerUi.kt"),
        ).first { it.isFile }.readText()
        val mini = file.substringAfter("internal fun GreenMusicMiniPlayer(")
            .substringBefore("/** Glyph boxes")
        assertTrue(mini.contains("fadeArtwork = false"))
        assertTrue(file.contains("if (listArtworkReady || !fadeArtwork)"))
        assertTrue(file.contains("entry.first.contentEquals(bytes)"))
        assertTrue(file.contains("SharedMusicCoverCache.get(track.scopeId)"))
    }

    @Test fun diagonalStartDoesNotPermanentlyBlockDownSwipe() {
        assertEquals(0, miniPlayerSwipeIntent(17f, 16f, 14f))
        assertEquals(1, miniPlayerSwipeIntent(17f, 25f, 14f))
        assertEquals(0, miniPlayerSwipeIntent(17f, -16f, 14f))
        assertEquals(1, miniPlayerSwipeIntent(17f, -25f, 14f))
        assertEquals(-1, miniPlayerSwipeIntent(25f, 11f, 14f))
        assertEquals(0, miniPlayerSwipeIntent(4f, 7f, 14f))
        assertEquals(1, miniPlayerSwipeIntent(7f, 22f, 14f))
    }

    @Test fun swipeCommitWaitsForNewTrackInsteadOfFlashingOldSong() {
        val source = listOf(
            java.io.File("src/main/java/com/webdav/album/GreenMusicSwipeFrame.kt"),
            java.io.File("app/src/main/java/com/webdav/album/GreenMusicSwipeFrame.kt"),
        ).first { it.isFile }.readText()
        val committed = source.substringAfter("if (commit) {")
            .substringBefore("} else {")
        assertTrue(committed.contains("awaitingTrack = true"))
        assertFalse(committed.contains("progress.snapTo(0f)"))
        assertTrue(source.contains("if (key != previousKey) 0f"))
        val cover = listOf(
            java.io.File("src/main/java/com/webdav/album/GreenMusicPlayerUi.kt"),
            java.io.File("app/src/main/java/com/webdav/album/GreenMusicPlayerUi.kt"),
        ).first { it.isFile }.readText()
        assertTrue(cover.contains("SharedMusicCoverCache.get(track.scopeId, artwork)"))
        assertTrue(cover.contains("remember(track.scopeId, artwork, listArtworkReady)"))
    }

    @Test fun hiddenMiniPlayerFreesScreenButActiveTrackCanStillExpand() {
        assertTrue(shouldShowMiniPlayer(true, true, true, false, false))
        assertFalse(shouldShowMiniPlayer(true, true, true, false, true))
        assertFalse(shouldShowMiniPlayer(true, true, true, true, false))
        assertFalse(shouldShowMiniPlayer(false, true, true, false, false))
        assertFalse(shouldShowMiniPlayer(true, false, true, false, false))
        assertFalse(shouldShowMiniPlayer(true, true, false, false, false))
        // The main-screen restore action clears dismissed and opens fullscreen.
        assertTrue(shouldShowMiniPlayer(true, true, true, false, false))
    }

    @Test fun wavySliderThumbIsHalfTheStraightHeight() {
        assertEquals(44.dp, musicWaveThumbHeight(false))
        assertEquals(22.dp, musicWaveThumbHeight(true))
        assertEquals(musicWaveThumbHeight(false).value / 2f, musicWaveThumbHeight(true).value)
    }
}
