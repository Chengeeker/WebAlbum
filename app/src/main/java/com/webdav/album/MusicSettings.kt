package com.webdav.album

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistPlay
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*

internal fun musicSettingsBottomPadding(miniVisible: Boolean) =
    28.dp + selectionBarClearance(miniVisible)

@Composable
internal fun MusicSettingsPage(
    prefs: AlbumPreferences, onBack: () -> Unit,
    requestNotificationPermission: () -> Unit, miniVisible: Boolean,
) {
    val context = LocalContext.current
    var refresh by remember { mutableIntStateOf(0) }
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val listener = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh++
        }
        owner.lifecycle.addObserver(listener)
        onDispose { owner.lifecycle.removeObserver(listener) }
    }
    val canNotify = remember(refresh) {
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    }
    BackdropHost(overlay = { LucentHeader("音乐播放设置", onBack) }) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = musicSettingsBottomPadding(miniVisible)),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            LucentSection("播放与交互") {
                LucentToggle("显示迷你播放器", prefs.musicMiniPlayer, prefs::updateMusicMiniPlayer,
                    "显示封面、歌曲信息和歌词，可横滑切歌",
                    icon = Icons.Outlined.Smartphone)
                LucentToggle("点歌时展开播放页", !prefs.musicMiniPlayer || prefs.musicOpenPlayer, prefs::updateMusicOpenPlayer,
                    if (prefs.musicMiniPlayer) "从列表点歌时直接打开完整播放器" else "关闭迷你播放器时始终展开，收起后可从顶栏重新打开",
                    enabled = prefs.musicMiniPlayer, icon = Icons.Outlined.OpenInFull)
                LucentToggle("允许后台继续播放", prefs.musicKeepBackground, prefs::updateMusicKeepBackground,
                    "关闭后，切到其他应用或锁屏时暂停播放",
                    icon = Icons.Outlined.Headphones)
                LucentToggle("划掉应用时停止播放", prefs.musicStopOnTaskRemoved, prefs::updateMusicStopOnTaskRemoved,
                    "从最近任务中划掉 WebAlbum 时暂停音乐并取消睡眠定时",
                    icon = Icons.Outlined.StopCircle)
                LucentToggle("预加载相邻歌曲", prefs.musicPreloadEnabled, prefs::updateMusicPreloadEnabled,
                    "为相邻歌曲各预读最多 768 KiB，减少 WebDAV 切歌等待，会使用额外流量",
                    icon = Icons.Outlined.Download)
                LucentToggle("跳过静音", prefs.musicSkipSilence, prefs::updateMusicSkipSilence,
                    "缩短音频中较长的安静片段，可能改变音乐的停顿节奏",
                    icon = Icons.Outlined.VolumeOff)
                LucentToggle("播放时保持亮屏", prefs.musicKeepScreenOn, prefs::updateMusicKeepScreenOn,
                    "仅在完整播放页生效，暂停或收起后恢复系统设置",
                    icon = Icons.Outlined.LightMode)
                LucentChoiceRow(
                    title = "收起后重新显示迷你播放器",
                    value = prefs.musicMiniRecovery,
                    icon = Icons.Outlined.MusicNote,
                    enabled = prefs.musicMiniPlayer,
                    options = MiniPlayerRecovery.entries.map { mode ->
                        LucentChoice(mode, mode.label, mode.description)
                    },
                    onSelect = prefs::updateMusicMiniRecovery,
                    supportingText = "顶栏音乐按钮始终可以手动恢复",
                )
            }
            LucentSection("列表与外观") {
                LucentToggle("在列表中显示下一首播放", prefs.musicShowPlayNext, prefs::updateMusicShowPlayNext,
                    "播放后，在歌曲右侧显示快捷按钮，支持顺序播放和列表循环",
                    icon = Icons.AutoMirrored.Outlined.PlaylistPlay)
                LucentToggle("列表显示文件名", prefs.musicListFilename, prefs::updateMusicListFilename,
                    "用包含扩展名的文件名代替歌曲标题", icon = Icons.Outlined.Description)
                LucentChoiceRow(
                    title = "播放页封面",
                    value = prefs.musicRoundCover,
                    icon = Icons.Outlined.Album,
                    options = listOf(LucentChoice(false, "圆角方形（默认）"), LucentChoice(true, "圆形")),
                    onSelect = prefs::updateMusicRoundCover,
                )
                LucentChoiceRow(
                    title = "播放进度条样式",
                    value = prefs.musicProgressWavy,
                    icon = Icons.Outlined.Tune,
                    options = listOf(
                        LucentChoice(false, "直线（默认）", "原有线性轨道及拖动体验"),
                        LucentChoice(true, "波浪线", "已播放部分为波浪，未播放部分为直线"),
                    ),
                    onSelect = prefs::updateMusicProgressWavy,
                )
                LucentRow("主题与动画", "沿用 WebAlbum 个性化中的主题色、动效和触感设置",
                    Icons.Outlined.Palette)
            }
            MusicLyricSettings(prefs)
            LucentSection("后台通知") {
                LucentRow("播放通知权限",
                    if (canNotify) "已授权或系统无需单独授权" else "未授权，点此请求",
                    Icons.Outlined.Notifications, onClick = {
                        refresh++
                        requestNotificationPermission()
                    })
                LucentRow("系统媒体控制", "通知、锁屏、耳机和蓝牙控制由 Android MediaSession 提供",
                    Icons.Outlined.Headphones)
            }
            Text("在播放页右上角可设置睡眠定时，底部可调整速度、音调和歌词。优先读取 WebDAV 同目录 LRC，找不到时读取 ID3 或 FLAC 内嵌歌词。音频格式支持取决于设备解码器。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun MusicLyricSettings(prefs: AlbumPreferences) {
    LucentSection("歌词界面") {
        LucentToggle("封面下方显示歌词", prefs.musicCoverLyrics, prefs::updateMusicCoverLyrics,
            "关闭后仍可点击封面查看完整歌词", icon = Icons.Outlined.Subtitles)
        LucentToggle("显示歌词翻译", prefs.musicShowTranslation, prefs::updateMusicShowTranslation,
            "歌词含有译文时，在原文下方显示", icon = Icons.Outlined.Translate)
        LucentToggle("居中显示歌词", prefs.musicLyricsCenter, prefs::updateMusicLyricsCenter,
            icon = Icons.Outlined.FormatAlignCenter)
        LucentToggle("非当前行降低对比度", prefs.musicLyricsBlur, prefs::updateMusicLyricsBlur,
            "突出当前播放的歌词",
            icon = Icons.Outlined.BlurOn)
        LucentToggle("歌词滚动动画", prefs.musicLyricsStagger, prefs::updateMusicLyricsStagger,
            "跟随播放进度平滑切换歌词行",
            icon = Icons.Outlined.AutoAwesome)
        LucentChoiceRow(
            title = "歌词字体大小",
            value = prefs.musicLyricsFontSize,
            icon = Icons.Outlined.TextFields,
            options = listOf(16, 18, 20, 24, 28, 32, 36, 40)
                .map { LucentChoice(it, "$it sp") },
            onSelect = prefs::updateMusicLyricsFontSize,
        )
        LucentChoiceRow(
            title = "歌词文字粗细",
            value = prefs.musicLyricsWeight,
            icon = Icons.Outlined.FormatBold,
            options = (100..900 step 100)
                .map { LucentChoice(it, "$it") },
            onSelect = prefs::updateMusicLyricsWeight,
        )

        LucentChoiceRow(
            title = "卡拉 OK 逐字歌词",
            value = prefs.musicLyricKaraoke,
            icon = Icons.Outlined.Lyrics,
            options = MusicKaraokeMode.entries.map { mode ->
                LucentChoice(mode, mode.label, mode.description)
            },
            onSelect = prefs::updateMusicLyricKaraoke,
            supportingText = "优先使用真实逐字时间；估算动画不代表实际演唱时间",
        )
    }
    LyricOffsetSetting(prefs)
}
