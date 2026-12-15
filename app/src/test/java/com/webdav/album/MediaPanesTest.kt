package com.webdav.album

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test

class MediaPanesTest {
    @Test fun splitOnlyOnWideLandscapeWindows() {
        assertFalse(supportsMediaPanes(839.dp, 600.dp))
        assertFalse(supportsMediaPanes(900.dp, 479.dp))
        assertFalse(supportsMediaPanes(1024.dp, 1280.dp))
        assertTrue(supportsMediaPanes(840.dp, 480.dp))
    }

    @Test fun densityUsesPaneWidthAndKeepsManualChoices() {
        assertEquals(3, mediaColumns(0, 412.dp, false))
        assertEquals(2, mediaColumns(0, 412.dp, true))
        assertEquals(8, mediaColumns(0, 1280.dp, false))
        assertEquals(5, mediaColumns(0, 768.dp, false))
        assertEquals(5, mediaColumns(5, 320.dp, true))
        assertEquals(1, mediaColumns(1, 1280.dp, false))
    }

    @Test fun mixedGridCanFitAllAutomaticAndManualDensities() {
        for (media in 1..8) for (folders in 1..5) {
            val units = mixedGridUnits(media, folders)
            assertEquals(0, units % media)
            assertEquals(0, units % folders)
        }
        assertEquals(30, mixedGridUnits(6, 5))
    }
}
