package com.webdav.album

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Guards layout conventions that are easy to accidentally regress while editing Composables. */
class MiniSettingsLayoutContractTest {
    private fun source(file: String): String {
        val path = "src/main/java/com/webdav/album/$file"
        val candidates = listOf(File(path), File("app/$path"), File("../app/$path"))
        return candidates.firstOrNull { it.isFile }?.readText()
            ?: error("Cannot locate Android source: $file")
    }

    private fun segment(body: String, start: String, end: String): String =
        body.substringAfter(start).substringBefore(end)

    @Test fun relatedControlsStayTogetherAndLyricsHaveOneSharedEditor() {
        val page = source("MusicSettings.kt")
        val main = segment(page, "internal fun MusicSettingsPage(", "internal fun LyricSettingsPage(")
        val groups = listOf(
            "播放" to listOf("KeepBackground", "StopOnTaskRemoved", "SkipSilence"),
            "播放页" to listOf("KeepScreenOn", "RoundCover", "ProgressWavy"),
            "迷你播放器" to listOf("MiniPlayer", "OpenPlayer", "MiniRecovery"),
            "歌曲列表" to listOf("ListFilename", "ShowPlayNext"),
            "网络与通知" to listOf("PreloadEnabled"),
            "显示与排版" to listOf("CoverLyrics", "ShowTranslation", "LyricsCenter", "LyricsFontSize", "LyricsWeight"),
            "播放效果" to listOf("LyricsBlur", "LyricsStagger", "LyricKaraoke"),
        )
        for ((name, preferences) in groups) {
            val group = page.substringAfter("MusicGroup(\"$name\"", "").substringBefore("MusicGroup(")
            assertTrue(name, group.isNotEmpty())
            for (preference in preferences) {
                assertTrue("$name / $preference", group.contains("prefs::updateMusic$preference"))
            }
            if ("MusicChoice(" in group) {
                assertTrue(name, group.lastIndexOf("LucentToggle(") < group.indexOf("MusicChoice("))
            }
        }
        assertTrue(main.contains("if (prefs.musicMiniPlayer) {"))
        assertTrue(main.contains("LucentRow(\"歌词设置\", onClick = onLyrics)"))
        assertTrue(main.contains("requestNotificationPermission()"))
        assertFalse(main.contains("LyricOffsetSetting("))
        assertTrue(page.contains("MusicPreferences(\"歌词设置\", miniVisible, onBack) { MusicLyricSettings(prefs) }"))
        assertTrue(page.contains("LyricOffsetSetting(prefs)"))
        assertTrue(source("MusicTools.kt").contains("MusicTool.LYRICS -> MusicLyricSettings(prefs)"))
        assertTrue(source("MainActivity.kt").contains("\"musicLyrics\" -> LyricSettingsPage("))
    }

    @Test fun presetsUseBalancedRowsAndMakeSpaceForLargerLabels() {
        assertEquals(3, musicPresetColumns(6, 379f, 1f))
        assertEquals(4, musicPresetColumns(4, 379f, 1f))
        assertEquals(2, musicPresetColumns(6, 288f, 1.3f))
        assertEquals(2, musicPresetColumns(4, 288f, 1.3f))
        assertEquals(6, musicPresetColumns(6, 600f, 1f))
        for (count in listOf(4, 6)) for (width in 200..650 step 8) {
            val columns = musicPresetColumns(count, width.toFloat(), 1.6f)
            assertTrue(columns in 1..count)
            assertEquals(0, count % columns)
        }
    }

    @Test fun musicSettingsScrollPastTheFloatingMiniPlayer() {
        assertEquals(28.dp, musicSettingsBottomPadding(false))
        assertTrue(musicSettingsBottomPadding(true) >=
            miniPlayerBottomClearance + miniPlayerCompactRowHeight + 10.dp + 16.dp)
    }

    @Test fun miniPlayerDoesNotComposeAnyProgressRail() {
        val s = segment(source("GreenMusicPlayerUi.kt"),
            "internal fun GreenMusicMiniPlayer(", "private fun GreenMusicLyricPanel(")
        assertFalse(s.contains("LinearProgressIndicator("))
        assertFalse(s.contains("MusicWavyProgressTrack("))
        assertFalse(s.contains("playbackProgress"))
        assertTrue(s.contains(".height(miniPlayerCompactRowHeight)"))
    }

    @Test fun selectionActionBarFadesOnlyAndNeverSlides() {
        val s = segment(source("MainActivity.kt"),
            "Bottom action bar is stationary", "ReviewBottomBar(-1, floating = true")
        assertTrue(s.contains("fadeIn("))
        assertTrue(s.contains("fadeOut("))
        assertFalse(s.contains("slideInVertically("))
        assertFalse(s.contains("slideOutVertically("))
    }

    @Test fun miniRisesFirstAndLowersOnlyAfterActionBarDisappears() {
        assertTrue(MiniSelectionMotionTiming.MINI_RISE_MS >
            MiniSelectionMotionTiming.BAR_FADE_IN_DELAY_MS)
        assertTrue(MiniSelectionMotionTiming.BAR_FADE_IN_MS <= 120)
        assertTrue(MiniSelectionMotionTiming.BAR_FADE_OUT_MS <= 100)
        assertTrue(MiniSelectionMotionTiming.MINI_LOWER_DELAY_MS >=
            MiniSelectionMotionTiming.BAR_FADE_OUT_MS)
        assertEquals(0, MiniSelectionMotionTiming.BAR_FADE_IN_DELAY_MS -
            MiniSelectionMotionTiming.BAR_FADE_IN_DELAY_MS)
    }
}
