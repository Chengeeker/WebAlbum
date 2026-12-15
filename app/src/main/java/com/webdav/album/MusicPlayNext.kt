package com.webdav.album

import androidx.media3.common.MediaItem
import androidx.media3.common.Player

internal enum class PlayNextResult(val message: String) {
    QUEUED("已设为下一首"),
    CURRENT("这是当前歌曲"),
    NEXT("已经是下一首"),
    NO_TRACK("请先播放一首歌曲"),
    SHUFFLE("请先关闭随机播放"),
    REPEAT_ONE("请先关闭单曲循环"),
    FINISHING("定时将在本曲结束时暂停"),
    CHANGED("队列已变化，请重试"),
    UPDATED("歌曲版本已变化，请重新点播"),
    FAILED("无法调整播放队列，请重试"),
}

/** The last segment represents the file. Only validated ancestors can be browsed. */
internal fun musicFolderPath(
    active: Connection?, queueScope: String?, connection: Connection, track: MusicTrack,
): List<String>? {
    if (active != connection || queueScope != connection.videoScope) return null
    return folderChain(connection.root, track.url)?.takeIf { it.isNotEmpty() }?.dropLast(1)
}

internal fun canQueueMusic(
    active: Connection?, queueScope: String?, connection: Connection, track: MusicTrack,
): Boolean = musicFolderPath(active, queueScope, connection, track) != null

/** Change one place in the live queue. Leave transport state and repeat/shuffle untouched. */
internal fun Player.queueMusicNext(
    snapshot: MusicPlaybackState, target: MusicTrack, finishing: Boolean,
    media: (MusicTrack) -> MediaItem,
): PlayNextResult {
    val current = snapshot.current ?: return PlayNextResult.NO_TRACK
    if (playbackState == Player.STATE_IDLE || playbackState == Player.STATE_ENDED)
        return PlayNextResult.NO_TRACK
    if (finishing) return PlayNextResult.FINISHING
    if (shuffleModeEnabled) return PlayNextResult.SHUFFLE
    if (repeatMode == Player.REPEAT_MODE_ONE) return PlayNextResult.REPEAT_ONE
    if (!isCommandAvailable(Player.COMMAND_CHANGE_MEDIA_ITEMS) ||
        !isCommandAvailable(Player.COMMAND_GET_TIMELINE)) return PlayNextResult.FAILED
    val index = currentMediaItemIndex
    if (index != snapshot.index || mediaItemCount != snapshot.songs.size ||
        snapshot.songs.indices.any { getMediaItemAt(it).mediaId != snapshot.songs[it].scopeId }
    ) return PlayNextResult.CHANGED
    val from = snapshot.songs.indexOfFirst { it.url == target.url }
    if (from >= 0 && snapshot.songs[from].scopeId != target.scopeId) return PlayNextResult.UPDATED
    if (from == index) return PlayNextResult.CURRENT
    if (from == index + 1 || (from == 0 && index == snapshot.songs.lastIndex &&
            repeatMode == Player.REPEAT_MODE_ALL)) return PlayNextResult.NEXT

    when {
        from < 0 -> addMediaItem(index + 1, media(target))
        // In Media3 1.9.2 moving an earlier item *to* index misreports the current
        // window until the session responds. Shift the intervening block left instead.
        from < index -> moveMediaItems(from + 1, index + 1, from)
        else -> moveMediaItem(from, index + 1)
    }
    val after = currentMediaItemIndex
    return if (after >= 0 && after + 1 < mediaItemCount &&
        getMediaItemAt(after).mediaId == current.scopeId && getMediaItemAt(after + 1).mediaId == target.scopeId
    ) PlayNextResult.QUEUED else PlayNextResult.CHANGED
}
