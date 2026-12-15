package com.webdav.album

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MusicPlayNextTest {
    private val songs = (0..4).map { MusicTrack("https://example.test/dav/a/$it.flac", "v1", "$it.flac") }
    private val other = MusicTrack("https://example.test/dav/b/other.flac", "v1", "other.flac")

    private fun item(track: MusicTrack) = MediaItem.Builder().setMediaId(track.scopeId).build()

    // Only the three queue edits are permitted. Play, seek, stop, mode changes and
    // replacing the playlist would all interrupt playback or override user choices.
    private inner class Queue(start: Int) {
        val state = MusicPlaybackState(songs = songs, index = start)
        val items = songs.map { item(it) }.toMutableList()
        var repeat = Player.REPEAT_MODE_OFF
        var shuffle = false
        var playback = Player.STATE_READY
        var allow = true
        var edits = 0
        val player = Proxy.newProxyInstance(
            Player::class.java.classLoader, arrayOf(Player::class.java),
        ) { _, method, args ->
            when (method.name) {
                "isCommandAvailable" -> allow
                "getPlaybackState" -> playback
                "getRepeatMode" -> repeat
                "getShuffleModeEnabled" -> shuffle
                "getCurrentMediaItemIndex" -> items.indexOfFirst { it.mediaId == songs[start].scopeId }
                "getMediaItemCount" -> items.size
                "getMediaItemAt" -> items[args!![0] as Int]
                "moveMediaItem" -> {
                    val from = args!![0] as Int
                    assertTrue(from > start)
                    items.add(args[1] as Int, items.removeAt(from))
                    edits++
                }
                "moveMediaItems" -> {
                    val block = items.subList(args!![0] as Int, args[1] as Int)
                    val moved = block.toList()
                    block.clear()
                    items.addAll(args[2] as Int, moved)
                    edits++
                }
                "addMediaItem" -> {
                    items.add(args!![0] as Int, args[1] as MediaItem)
                    edits++
                }
                else -> error("Unexpected player command: " + method.name)
            }
        } as Player
        fun enqueue(track: MusicTrack, finishing: Boolean = false) =
            player.queueMusicNext(state, track, finishing) { item(it) }
    }

    @Test fun movingAnExistingSongKeepsEveryOtherSongInOrder() {
        for (mode in listOf(Player.REPEAT_MODE_OFF, Player.REPEAT_MODE_ALL)) {
            for (current in songs.indices) for (from in songs.indices) {
                val queue = Queue(current)
                queue.repeat = mode
                val target = songs[from]
                val result = queue.enqueue(target)
                val expected = when {
                    from == current -> PlayNextResult.CURRENT
                    from == current + 1 -> PlayNextResult.NEXT
                    current == songs.lastIndex && from == 0 && mode == Player.REPEAT_MODE_ALL ->
                        PlayNextResult.NEXT
                    else -> PlayNextResult.QUEUED
                }
                assertEquals(expected, result)
                val order = songs.toMutableList()
                if (expected == PlayNextResult.QUEUED) {
                    order.remove(target)
                    order.add(order.indexOf(songs[current]) + 1, target)
                    assertEquals(1, queue.edits)
                } else assertEquals(0, queue.edits)
                assertEquals(order.map { it.scopeId }, queue.items.map { it.mediaId })
            }
        }
    }

    @Test fun queuesAnExternalFolderTrackOnceIncludingAfterLastSong() {
        for (current in songs.indices) {
            val queue = Queue(current)
            assertEquals(PlayNextResult.QUEUED, queue.enqueue(other))
            val expected = songs.toMutableList().apply { add(current + 1, other) }
            assertEquals(expected.map { it.scopeId }, queue.items.map { it.mediaId })
            val updated = queue.state.copy(songs = expected)
            assertEquals(PlayNextResult.NEXT, queue.player.queueMusicNext(updated, other, false) { item(it) })
            assertEquals(1, queue.edits)
        }
    }

    @Test fun unsupportedModesAndStaleQueuesLeavePlaybackUntouched() {
        val queue = Queue(2)
        queue.shuffle = true
        assertEquals(PlayNextResult.SHUFFLE, queue.enqueue(other))
        queue.shuffle = false
        queue.repeat = Player.REPEAT_MODE_ONE
        assertEquals(PlayNextResult.REPEAT_ONE, queue.enqueue(other))
        queue.repeat = Player.REPEAT_MODE_OFF
        assertEquals(PlayNextResult.FINISHING, queue.enqueue(other, finishing = true))
        queue.playback = Player.STATE_ENDED
        assertEquals(PlayNextResult.NO_TRACK, queue.enqueue(other))
        queue.playback = Player.STATE_IDLE
        assertEquals(PlayNextResult.NO_TRACK, queue.enqueue(other))
        queue.playback = Player.STATE_READY
        queue.allow = false
        assertEquals(PlayNextResult.FAILED, queue.enqueue(other))
        queue.allow = true
        assertEquals(PlayNextResult.UPDATED, queue.enqueue(songs[1].copy(version = "v2")))
        queue.items[0] = item(other)
        assertEquals(PlayNextResult.CHANGED, queue.enqueue(songs[1]))
        assertEquals(0, queue.edits)
    }

    @Test fun locateHandlesNestedAndRootSongsAndRejectsOtherConnections() {
        val conn = Connection("https://example.test/dav/", "a", "a")
        fun path(value: String, scope: String? = conn.videoScope) =
            musicFolderPath(conn, scope, conn, other.copy(url = value))
        assertEquals(emptyList<String>(), path(conn.url + "track.mp3"))
        val folder = conn.url + "a/%E9%9F%B3%20%E4%B9%90/"
        assertEquals(listOf(conn.url + "a/", folder), path(folder + "track.mp3"))
        assertNull(path(conn.url))
        assertNull(path(other.url, null))
        assertNull(path(other.url, conn.copy(user = "b").videoScope))
        assertNull(path(conn.url + "a%2Fb/song.flac"))
        assertNull(path(conn.url + "a/song.flac?token=private"))
        assertNull(path("https://example.test/outside/song.flac"))
    }

    @Test fun queueStaysBoundToTheActiveAccountAndRoot() {
        val conn = Connection("https://example.test/dav/", "a", "a")
        val switched = conn.copy(user = "b")
        assertTrue(canQueueMusic(conn, conn.videoScope, conn, other))
        assertFalse(canQueueMusic(null, conn.videoScope, conn, other))
        assertFalse(canQueueMusic(switched, conn.videoScope, conn, other))
        assertFalse(canQueueMusic(conn, switched.videoScope, conn, other))
        for (url in listOf("https://other.test/dav/x.flac", "https://example.test/dav-2/x.flac",
            "https://example.test/dav/a%2Fb.flac", "http://example.test/dav/a.flac")) {
            assertFalse(canQueueMusic(conn, conn.videoScope, conn, other.copy(url = url)))
        }
    }
}
