package com.webdav.album

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Measure the usable player window, before subtracting the song header or side margins.
internal fun useLandscapePlayer(width: Dp, height: Dp): Boolean =
    width >= 600.dp && width > height

@Composable
internal fun LandscapePlayer(
    artwork: @Composable (Dp) -> Unit,
    title: @Composable (compact: Boolean) -> Unit,
    transport: @Composable () -> Unit,
    lyrics: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    moving: Boolean = false,
) {
    Row(modifier.fillMaxSize().padding(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            val reserve = 320.dp + 84.dp * (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
            val art = minOf(maxWidth, maxHeight - reserve, 420.dp)
            // Short landscape windows put title and artwork on one line. The transport
            // remains reachable even with large fonts or a multi-line playback error.
            // During the mini-player flight the cover must be free to draw beyond this pane.
            val scroll = rememberScrollState()
            Column(
                Modifier.widthIn(max = 480.dp).fillMaxSize()
                    .then(if (moving) Modifier else Modifier.verticalScroll(scroll))
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                if (art < 132.dp) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        artwork(56.dp)
                        Spacer(Modifier.width(12.dp))
                        Box(Modifier.weight(1f)) { title(true) }
                    }
                } else {
                    artwork(art)
                    Spacer(Modifier.height(12.dp))
                    title(false)
                }
                transport()
            }
        }
        Box(Modifier.weight(1f).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.Center) {
            Box(Modifier.widthIn(max = 720.dp).fillMaxSize()) { lyrics() }
        }
    }
}
