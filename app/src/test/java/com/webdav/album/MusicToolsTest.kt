package com.webdav.album

import org.junit.Assert.*
import org.junit.Test

class MusicToolsTest {
    @Test fun calibrationIsReversibleAndRespectsFileOffsetAndWordTiming() {
        val original = parseMusicLyrics("[offset:200]\n[00:02.00]<00:02.00>One<00:02.50> two")
        val line = original.lines.single()
        assertEquals(2200L, line.timeMs)
        for (offset in listOf(-5000, -100, 0, 300, 1000)) {
            val playAt = lyricSeek(line.timeMs, offset)
            assertEquals(line.timeMs, lyricClock(playAt, offset))
            assertNull(currentMusicLyricLine(original, lyricClock(playAt - 1, offset)))
            assertSame(line, currentMusicLyricLine(original, lyricClock(playAt, offset)))
            assertEquals(line.words.last().timeMs, lyricClock(playAt + 500, offset))
        }
        assertEquals(0L, lyricSeek(line.timeMs, 5000))
        assertEquals(-5000L, lyricClock(0L, -5000))
    }

    @Test fun hidingTranslationDoesNotMutateWordsOrRawLyrics() {
        val raw = parseMusicLyrics("[00:01.00]<00:01.00>Hello\n[00:01.00]你好\n[00:03.00]End")
        val shown = raw.forDisplay(false)
        assertEquals(listOf("Hello", "End"), shown.lines.map { it.text })
        assertEquals("", shown.lines.first().translation)
        assertEquals("你好", raw.lines.first().translation)
        assertSame(raw.lines.first().words, shown.lines.first().words)
        assertSame(raw, raw.forDisplay(true))
        assertSame(shown, shown.forDisplay(false))
        val plain = MusicLyrics(plain = "No timestamps")
        assertSame(plain, plain.forDisplay(false))
    }

    @Test fun timerRoundsUpAndReplacesCountdownAtTheTrackBoundary() {
        val state = SleepTimerState(120 * 60_000L, finishTrack = true)
        assertEquals("定时 120:00", timerLabel(state, 0L))
        assertEquals("定时 0:01", timerLabel(state, state.deadlineMs - 1))
        assertEquals("定时 0:00", timerLabel(state, state.deadlineMs + 10))
        assertEquals("本曲结束后暂停", timerLabel(state.copy(waitingForEnd = true), state.deadlineMs))
    }
}
