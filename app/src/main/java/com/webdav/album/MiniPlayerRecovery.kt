package com.webdav.album

/**
 * A UI visibility preference, not an audio-playback policy:
 * dismissing the mini-player never pauses or tears down MediaSession.
 */
enum class MiniPlayerRecovery(val key: String, val label: String, val description: String) {
    MANUAL("manual", "手动", "点顶栏的音乐按钮恢复"),
    TRACK("track", "切歌时", "包括自动播放下一首"),
    RESUME("resume", "切歌或续播时", "暂停后继续播放也会恢复");

    companion object {
        fun from(key: String?): MiniPlayerRecovery =
            entries.firstOrNull { it.key == key } ?: MANUAL
    }
}

internal fun shouldRestoreMini(
    setting: MiniPlayerRecovery, isDismissed: Boolean,
    changedTrack: Boolean, resumedPlayback: Boolean,
): Boolean = isDismissed && when (setting) {
    MiniPlayerRecovery.MANUAL -> false
    MiniPlayerRecovery.TRACK -> changedTrack
    MiniPlayerRecovery.RESUME -> changedTrack || resumedPlayback
}
