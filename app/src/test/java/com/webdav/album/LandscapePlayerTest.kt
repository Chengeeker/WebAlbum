package com.webdav.album

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LandscapePlayerTest {
    @Test fun onlySplitWideLandscapeWindows() {
        assertFalse(useLandscapePlayer(599.dp, 360.dp))
        assertTrue(useLandscapePlayer(600.dp, 360.dp))
        assertTrue(useLandscapePlayer(900.dp, 400.dp))
        assertTrue(useLandscapePlayer(1280.dp, 800.dp))
        assertFalse(useLandscapePlayer(1000.dp, 1000.dp))
        assertFalse(useLandscapePlayer(900.dp, 1200.dp))
    }
}
