package com.webdav.album

import android.content.ComponentName
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

internal fun PlaybackParameters.musicSpeed(value: Float) =
    PlaybackParameters(if (value.isFinite()) value.coerceIn(.5f, 2f) else 1f, pitch)

internal fun PlaybackParameters.musicPitch(semitones: Int) =
    PlaybackParameters(speed, 2.0.pow(semitones.coerceIn(-12, 12) / 12.0).toFloat())

internal fun musicPitchSemitones(pitch: Float): Int =
    if (pitch.isFinite() && pitch > 0f) (12f * log2(pitch)).roundToInt().coerceIn(-12, 12) else 0

data class MusicPlaybackState(
    val songs: List<MusicTrack> = emptyList(), val index: Int = -1,
    val playing: Boolean = false, val loading: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF, val shuffle: Boolean = false,
    val speed: Float = 1f, val error: String? = null,
) { val current: MusicTrack? get() = songs.getOrNull(index) }

/** GreenMusic MediaController controls, adapted to WebAlbum's existing WebDAV auth. */
@UnstableApi
class WebAlbumMusicPlayback(private val app: AlbumApplication) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutable = MutableStateFlow(MusicPlaybackState())
    val state = mutable.asStateFlow()
    internal val timer = MusicSleepTimer()
    val sleepTimer: SleepTimerState? get() = timer.state
    fun startSleepTimer(minutes: Int, finishTrack: Boolean) = timer.start(minutes, finishTrack)
    fun cancelSleepTimer() = timer.cancel()
    var pitchSemitones by mutableIntStateOf(0)
        private set
    val position = MutableStateFlow(0L)
    val duration = MutableStateFlow(0L)
    val lyrics = MutableStateFlow(MusicLyrics())
    val lyricsLoading = MutableStateFlow(false)
    // Cache small metadata/artwork for rows before the user starts playback.
    private val metadata = MutableStateFlow<Map<String, EmbeddedMusicTags>>(emptyMap())
    val discoveredTags = metadata.asStateFlow()
    private val metadataSlots = Semaphore(2)
    // Concurrent list rows and player callbacks must await the SAME probe,
    // rather than treating a second caller as already loaded.
    private val pendingTags = mutableMapOf<String, CompletableDeferred<Boolean>>()
    private var neighborJob: Job? = null
    private var lastNeighborSignature: String? = null
    private var insertingTrack: MusicTrack? = null
    private var controller: MediaController? = null
    private var positionJob: Job? = null
    private var connecting: Deferred<MediaController>? = null
    private var connectionScope: String? = null
    private var metadataJob: Job? = null
    private var lastMetadataKey: String? = null
    private val musicReader = WebDavMusicMetadata(app)

    private fun media(track: MusicTrack): MediaItem = MediaItem.Builder()
        .setUri(track.url).setMediaId(track.scopeId)
        .setCustomCacheKey(app.connection?.let { WebAlbumMusicStreamCache.key(track, it) }
            ?: track.scopeId)
        .setMediaMetadata(MediaMetadata.Builder().setTitle(track.title).setArtist(track.artist)
            .setAlbumTitle(track.album).apply {
                track.artwork?.takeIf { it.size in 64..786432 }?.let { art ->
                    setArtworkData(art, 3) // front cover, matches GreenMusic's tag writing
                }
            }.build()).build()

    private fun tagKey(track: MusicTrack, connection: Connection) =
        connection.videoScope + "|" + track.scopeId

    fun cachedTags(track: MusicTrack, connection: Connection): EmbeddedMusicTags? =
        metadata.value[tagKey(track, connection)]

    private fun enriched(track: MusicTrack, connection: Connection): MusicTrack {
        val tag = cachedTags(track, connection) ?: return track
        return track.copy(
            title = tag.title.ifBlank { track.title },
            artist = tag.artist.ifBlank { track.artist },
            album = tag.album.ifBlank { track.album },
            artwork = tag.cover ?: track.artwork,
        )
    }

    internal fun currentSongLocation(connection: Connection): MusicLocation? {
        val track = mutable.value.current ?: return null
        val path = musicFolderPath(app.connection, connectionScope, connection, track) ?: return null
        return MusicLocation(path, track.scopeId)
    }

    /** A queue row owns its enriched snapshot only while composed. Scrolling must
     * not pin every cover in the playback list or rewrite the Media3 timeline. */
    internal suspend fun queueSong(track: MusicTrack): MusicTrack {
        val connection = app.connection ?: return track
        if (track.artwork != null || !canQueueMusic(app.connection, connectionScope, connection, track))
            return track
        warmTags(track, connection, updateQueue = false)
        if (app.connection != connection || connection.videoScope != connectionScope) return track
        return enriched(track, connection)
    }

    /** A cancelled row releases its slot and lets one remaining consumer take over.
     * Failed probes end this attempt and can be retried when a row is shown again. */
    suspend fun warmTags(track: MusicTrack, connection: Connection, updateQueue: Boolean = true) {
        val key = tagKey(track, connection)
        while (app.connection == connection && !metadata.value.containsKey(key)) {
            currentCoroutineContext().ensureActive()
            val (probe, started) = synchronized(pendingTags) {
                val existing = pendingTags[key]
                if (existing != null) existing to false else {
                    val created = CompletableDeferred<Boolean>()
                    pendingTags[key] = created
                    created to true
                }
            }
            if (!started) {
                if (probe.await()) return
                continue
            }
            var completed = true
            try {
                metadataSlots.withPermit {
                    if (app.connection != connection) return@withPermit
                    val tags = musicReader.read(track, connection)
                    if (app.connection != connection) return@withPermit
                    val updated = metadata.value + (key to tags)
                    metadata.value = if (updated.size > 64) updated.entries.toList().takeLast(64)
                        .associate { it.key to it.value } else updated
                    if (!updateQueue) return@withPermit
                    // Preserve the existing browser/player updates without replacing a MediaItem.
                    val playing = mutable.value
                    if (playing.songs.any { it.scopeId == track.scopeId }) {
                        mutable.value = playing.copy(songs = playing.songs.map {
                            if (it.scopeId == track.scopeId) enriched(it, connection) else it
                        })
                    }
                }
            } catch (cancelled: CancellationException) {
                completed = false
                throw cancelled
            } catch (error: Exception) {
                android.util.Log.w("WebAlbumMusic", "Optional tag probe failed", error)
            } finally {
                // Remove before resuming waiters, even for immediate dispatchers.
                synchronized(pendingTags) { pendingTags.remove(key) }
                probe.complete(completed)
            }
            return
        }
    }

    private fun prefetchAdjacent() {
        val connection = app.connection ?: return
        if (connection.videoScope != connectionScope) return
        if (!AlbumPreferences(app).musicPreloadEnabled) {
            neighborJob?.cancel()
            lastNeighborSignature = null
            return
        }
        val snapshot = mutable.value
        val signature = connection.videoScope + "|" + snapshot.current?.scopeId +
            "|" + snapshot.index + "|" + snapshot.songs.size +
            "|" + snapshot.songs.getOrNull(snapshot.index + 1)?.scopeId +
            "|" + snapshot.songs.getOrNull(snapshot.index - 1)?.scopeId
        // The Media3 transition callback and explicit next/previous actions can
        // both fire; never restart the very same warm-up unnecessarily.
        if (signature == lastNeighborSignature) return
        lastNeighborSignature = signature
        neighborJob?.cancel()
        neighborJob = scope.launch {
            app.musicStreamCache.warmNeighbors(snapshot.songs, snapshot.index, connection)
        }
    }

    fun connect() {
        if (controller != null || connecting != null) return
        val future = MediaController.Builder(app, SessionToken(app,
            ComponentName(app, WebAlbumMusicService::class.java)))
            .setListener(object : MediaController.Listener {
                override fun onDisconnected(player: MediaController) {
                    if (controller === player) {
                        controller = null
                        connecting = null
                        positionJob?.cancel()
                        mutable.value = mutable.value.copy(
                            playing = false, loading = false,
                            error = "播放服务连接中断，点击播放可重新连接",
                        )
                    }
                }
            }).buildAsync()
        val ready = CompletableDeferred<MediaController>()
        connecting = ready
        future.addListener({
            try {
                val player = future.get()
                controller = player
                player.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        try {
                            val queueChanged = events.contains(Player.EVENT_TIMELINE_CHANGED)
                            val songChanged = events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)
                            refresh(queueChanged)
                            if (songChanged) updateMetadata()
                            if (songChanged || queueChanged) prefetchAdjacent()
                        } catch (error: Exception) {
                            android.util.Log.e("WebAlbumMusic", "MediaController event failed", error)
                            mutable.value = mutable.value.copy(
                                error = "播放状态更新失败：" + (error.localizedMessage ?: "请重试"),
                            )
                        }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        mutable.value = mutable.value.copy(error = error.localizedMessage ?: "无法播放此音频")
                    }
                })
                refresh()
                positionJob?.cancel()
                positionJob = scope.launch {
                    while (isActive) {
                        try {
                            if (controller === player) refreshPosition()
                            else break
                        } catch (error: Exception) {
                            // A stale controller may disconnect between frames:
                            // this poller must never take down the main process.
                            android.util.Log.w("WebAlbumMusic",
                                "Playback position poll failed", error)
                            if (controller === player) {
                                controller = null
                                connecting = null
                                mutable.value = mutable.value.copy(
                                    playing = false, loading = false,
                                    error = "播放服务暂时不可用，请重试",
                                )
                            }
                            break
                        }
                        delay(250)
                    }
                }
                connecting = null
                ready.complete(player)
            } catch (error: Exception) {
                mutable.value = mutable.value.copy(error = "无法连接播放服务：" + error.message)
                connecting = null
                ready.completeExceptionally(error)
            }
        }, ContextCompat.getMainExecutor(app))
    }

    private suspend fun ready(): MediaController {
        connect()
        return controller ?: requireNotNull(connecting).await()
    }
    private fun refreshPosition() {
        val p = controller ?: return
        position.value = p.currentPosition.coerceAtLeast(0)
        duration.value = p.duration.takeIf { it > 0 } ?: 0
    }
    private fun refresh(queueChanged: Boolean = false) {
        val p = controller ?: return
        val previous = mutable.value
        val recovered = if (queueChanged || p.mediaItemCount != previous.songs.size ||
            (p.mediaItemCount > 0 && previous.songs.getOrNull(p.currentMediaItemIndex)?.scopeId != p.currentMediaItem?.mediaId)) {
            // Moves can leave the same number of songs and the same current index.
            // Keep artwork and metadata even if a controller omits localConfiguration.
            val known = previous.songs.associateBy { it.scopeId }
            (0 until p.mediaItemCount).map { n ->
                val item = p.getMediaItemAt(n)
                known[item.mediaId]?.let { return@map it }
                insertingTrack?.takeIf { it.scopeId == item.mediaId }?.let { return@map it }
                val url = item.localConfiguration?.uri?.toString().orEmpty()
                val rawName = android.net.Uri.decode(url.substringAfterLast('/'))
                val version = item.mediaId.removePrefix(url + "|")
                MusicTrack(url, version, rawName,
                    item.mediaMetadata.title?.toString()?.ifBlank { rawName } ?: rawName,
                    item.mediaMetadata.artist?.toString().orEmpty(),
                    item.mediaMetadata.albumTitle?.toString().orEmpty())
            }
        } else previous.songs
        if (connectionScope == null && recovered.isNotEmpty() && app.connection != null &&
            recovered.all { track -> track.url.toHttpUrlOrNull()?.let { sameOrigin(app.connection!!.root,it) } == true })
            connectionScope = app.connection?.videoScope
        val index = if (p.mediaItemCount == 0) -1 else p.currentMediaItemIndex
        pitchSemitones = musicPitchSemitones(p.playbackParameters.pitch)
        mutable.value = previous.copy(songs = recovered,
            index = index.coerceIn(-1, recovered.lastIndex),
            playing = p.playWhenReady && p.playbackState != Player.STATE_ENDED,
            loading = p.playbackState == Player.STATE_BUFFERING,
            repeat = p.repeatMode, shuffle = p.shuffleModeEnabled, speed = p.playbackParameters.speed,
        )
        refreshPosition()
    }

    fun playNext(track: MusicTrack, connection: Connection): String {
        val player = controller ?: return PlayNextResult.NO_TRACK.message
        return try {
            if (!canQueueMusic(app.connection, connectionScope, connection, track))
                return "连接或歌曲已变化，请刷新目录"
            val candidate = enriched(track, connection)
            insertingTrack = candidate
            val result = player.queueMusicNext(mutable.value, candidate, sleepTimer?.waitingForEnd == true, ::media)
            if (result == PlayNextResult.QUEUED || result == PlayNextResult.CHANGED) {
                refresh(queueChanged = true)
                prefetchAdjacent()
            }
            result.message
        } catch (_: Exception) {
            PlayNextResult.FAILED.message
        } finally {
            insertingTrack = null
        }
    }

    suspend fun playQueue(tracks: List<MusicTrack>, start: Int, connection: Connection) {
        if (tracks.isEmpty() || start !in tracks.indices || app.connection != connection) return
        require(tracks.all { it.url.toHttpUrlOrNull()?.let { url -> sameOrigin(connection.root, url) } == true })
        val p = ready()
        if (app.connection != connection) return
        connectionScope = connection.videoScope
        lastMetadataKey = null
        mutable.value = MusicPlaybackState(songs = tracks, index = start, loading = true)
        val prepared = tracks.map { enriched(it, connection) }
        mutable.value = MusicPlaybackState(songs = prepared, index = start, loading = true)
        p.switchTrack {
            setMediaItems(prepared.map(::media), start, 0L)
            prepare()
        }
        refresh()
        updateMetadata()
        prefetchAdjacent()
    }

    /** A user skip after the deadline ends the grace period. Avoid sending a
     * second play command behind the service's end-of-item pause. */
    private inline fun MediaController.switchTrack(change: MediaController.() -> Unit) {
        val expired = sleepTimer?.waitingForEnd == true
        if (expired) {
            cancelSleepTimer()
            pause()
        }
        change()
        if (playbackState == Player.STATE_IDLE) prepare()
        if (!expired) play()
    }
    /** MediaController can disconnect during foreground/background transitions.
     * Never let a Media3 command exception escape an onClick coroutine on main. */
    private suspend fun safeControl(action: String, operation: suspend () -> Unit) {
        try {
            operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            android.util.Log.e("WebAlbumMusic", "MediaController action failed: $action", error)
            mutable.value = mutable.value.copy(
                loading = false,
                error = "播放控制失败，请重试：" + (error.localizedMessage ?: error.javaClass.simpleName),
            )
            // Reconnect on the NEXT action instead of reusing a disconnected
            // controller. A stale completed Deferred must be cleared as well.
            positionJob?.cancel()
            runCatching { controller?.release() }
            controller = null
            connecting = null
        }
    }

    suspend fun toggle() = safeControl("toggle") {
        val p = ready()
        if (p.playWhenReady && p.playbackState != Player.STATE_ENDED) p.pause() else {
            if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
            if (p.playbackState == Player.STATE_IDLE) p.prepare()
            mutable.value = mutable.value.copy(error = null)
            p.play()
        }
        refresh()
    }
    suspend fun pause() = safeControl("pause") { controller?.pause(); refresh() }
    fun pauseForBackground() { scope.launch { pause() } }
    suspend fun seek(ms: Long) = safeControl("seek") {
        val p = ready()
        p.seekTo(ms.coerceIn(0L, duration.value.coerceAtLeast(0L)))
        refreshPosition()
    }
    suspend fun next() = safeControl("next") {
        val p = ready()
        if (p.mediaItemCount > 0) {
            p.switchTrack {
                if (hasNextMediaItem()) seekToNextMediaItem() else seekTo(0, 0L)
            }
            refresh(); updateMetadata(); prefetchAdjacent()
        }
    }
    suspend fun previous() = safeControl("previous") {
        val p = ready()
        if (p.currentPosition > 3000L) p.seekTo(0L) else if (p.mediaItemCount > 0) {
            p.switchTrack {
                if (hasPreviousMediaItem()) seekToPreviousMediaItem() else seekTo(mediaItemCount - 1, 0L)
            }
        }
        refresh(); updateMetadata(); prefetchAdjacent()
    }
    suspend fun select(index: Int) = safeControl("select") {
        val p = ready()
        if (index in 0 until p.mediaItemCount) {
            p.switchTrack { seekTo(index, 0L) }
            refresh(); updateMetadata(); prefetchAdjacent()
        }
    }
    suspend fun cycleRepeat() = safeControl("repeat") {
        val p = ready()
        p.repeatMode = when (p.repeatMode) {
            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
            else -> Player.REPEAT_MODE_OFF
        }
        refresh()
    }
    suspend fun toggleShuffle() = safeControl("shuffle") {
        val p = ready()
        p.shuffleModeEnabled = !p.shuffleModeEnabled
        refresh()
    }
    suspend fun setSpeed(value: Float) = safeControl("speed") {
        val p = ready()
        p.playbackParameters = p.playbackParameters.musicSpeed(value)
        refresh()
    }
    suspend fun setPitchSemitones(value: Int) = safeControl("pitch") {
        val p = ready()
        p.playbackParameters = p.playbackParameters.musicPitch(value)
        refresh()
    }
    suspend fun stop(clear: Boolean = false) = safeControl("stop") {
        cancelSleepTimer()
        controller?.stop()
        if (clear) {
            controller?.clearMediaItems()
            metadataJob?.cancel()
            neighborJob?.cancel()
            lastNeighborSignature = null
            lastMetadataKey = null
            mutable.value = MusicPlaybackState()
            position.value = 0L; duration.value = 0L; lyrics.value = MusicLyrics()
        } else refresh()
    }
    fun onConnectionChanged(connection: Connection?) {
        val next = connection?.videoScope
        if (connectionScope != null && connectionScope != next) {
            connectionScope = null
            neighborJob?.cancel()
            lastNeighborSignature = null
            metadata.value = emptyMap()
            scope.launch { stop(clear = true) }
        }
    }
    private fun updateMetadata() {
        val track = mutable.value.current ?: return
        val conn = app.connection ?: return
        if (conn.videoScope != connectionScope) return
        val key = conn.videoScope + "/" + track.scopeId
        if (key == lastMetadataKey) return
        lastMetadataKey = key
        metadataJob?.cancel()
        lyrics.value = MusicLyrics()
        metadataJob = scope.launch {
            lyricsLoading.value = true
            try {
                warmTags(track, conn)
                val tags = cachedTags(track, conn) ?: EmbeddedMusicTags()
                if (app.connection != conn || mutable.value.current?.scopeId != track.scopeId) return@launch
                val updated = track.copy(title = tags.title.ifBlank { track.title },
                    artist = tags.artist.ifBlank { track.artist }, album = tags.album.ifBlank { track.album },
                    artwork = tags.cover ?: track.artwork)
                val index = mutable.value.index
                mutable.value = mutable.value.copy(songs = mutable.value.songs.toMutableList().apply {
                    if (index in indices) set(index, updated)
                })
                // Never replace the currently playing MediaItem. Media3 would
                // reprepare its source, causing an audible pause on each song.
                val words = withContext(Dispatchers.IO) { musicReader.lyrics(track, conn, tags) }
                if (app.connection == conn && mutable.value.current?.scopeId == track.scopeId) lyrics.value = words
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { /* Missing tags or lyrics cannot prevent playback. */ }
            finally { lyricsLoading.value = false }
        }
    }
}
