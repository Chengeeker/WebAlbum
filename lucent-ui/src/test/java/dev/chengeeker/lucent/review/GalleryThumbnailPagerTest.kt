package dev.chengeeker.lucent.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryThumbnailPagerTest {
    @Test fun filmstripSkipsInterveningPagesWhileMovingInEitherDirection() {
        for (page in listOf(1, 2, 3, 2, 1)) {
            assertNull(galleryPlaybackCandidate(page, page, 0f, mainMoving = false, stripMoving = true))
        }
        assertEquals(0, galleryPlaybackCandidate(0, 0, 0f, mainMoving = false, stripMoving = false))
    }

    @Test fun mainSwipeDropsPlaybackEvenBeforeLeavingTheVideoPage() {
        assertEquals(2, galleryPlaybackCandidate(2, 2, 0f, mainMoving = false, stripMoving = false))
        assertNull(galleryPlaybackCandidate(2, 2, 0f, mainMoving = true, stripMoving = false))
        assertNull(galleryPlaybackCandidate(3, 2, 0f, mainMoving = false, stripMoving = false))
        assertEquals(3, galleryPlaybackCandidate(3, 3, 0f, mainMoving = false, stripMoving = false))
    }

    @Test fun videoBecomesCandidateOnlyAfterExactCentering() {
        for (offset in listOf(.003f, -.003f, .0008f, -.0008f)) {
            assertNull(galleryPlaybackCandidate(2, 2, offset, mainMoving = false, stripMoving = false))
        }
        assertEquals(2, galleryPlaybackCandidate(2, 2, 0f, mainMoving = false, stripMoving = false))
    }

    @Test fun stoppedStripClearsLeftAndRightEdgeOffsets() {
        for (offset in listOf(.003f, -.003f, .0008f, -.0008f)) {
            assertEquals(0f, galleryThumbnailOffsetToRequest(offset, offset, samePage = true, moving = false))
        }
    }

    @Test fun stopReplacesPendingFractionEvenBeforeItShowsInPagerState() {
        assertEquals(0f, galleryThumbnailOffsetToRequest(.003f, 0f, samePage = true, moving = false))
        assertEquals(0f, galleryThumbnailOffsetToRequest(-.003f, .24f, samePage = false, moving = false))
    }

    @Test fun movingStripKeepsFractionAndSuppressesRedundantUpdates() {
        assertEquals(.24f, galleryThumbnailOffsetToRequest(.24f, .10f, samePage = true, moving = true))
        assertEquals(-.24f, galleryThumbnailOffsetToRequest(-.24f, -.24f, samePage = false, moving = true))
        assertNull(galleryThumbnailOffsetToRequest(.10f, .1005f, samePage = true, moving = true))
    }
}
