package com.webdav.album

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*

internal fun musicSettingsBottomPadding(miniVisible: Boolean) =
    28.dp + selectionBarClearance(miniVisible)

@Composable
private fun MusicPreferences(
    title: String, miniVisible: Boolean, onBack: () -> Unit, content: @Composable ColumnScope.() -> Unit,
) {
    BackdropHost(overlay = { LucentHeader(title, onBack) }) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 72.dp, bottom = musicSettingsBottomPadding(miniVisible)),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun MusicSettingsPage(
    prefs: AlbumPreferences, miniVisible: Boolean, onBack: () -> Unit,
    requestNotificationPermission: () -> Unit, onLyrics: () -> Unit,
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
    MusicPreferences("音乐播放器", miniVisible, onBack) {
        MusicGroup("播放", Icons.Outlined.Headphones) {
            LucentToggle("后台播放", prefs.musicKeepBackground, prefs::updateMusicKeepBackground)
            LucentToggle("划掉应用时暂停", prefs.musicStopOnTaskRemoved, prefs::updateMusicStopOnTaskRemoved,
                "同时取消睡眠定时")
            LucentToggle("跳过静音", prefs.musicSkipSilence, prefs::updateMusicSkipSilence)
        }
        MusicGroup("播放页", Icons.Outlined.Album) {
            LucentToggle("播放时保持亮屏", prefs.musicKeepScreenOn, prefs::updateMusicKeepScreenOn)
            MusicChoice("封面形状", prefs.musicRoundCover,
                listOf(LucentChoice(false, "圆角方形"), LucentChoice(true, "圆形")),
                prefs::updateMusicRoundCover)
            MusicChoice("进度条", prefs.musicProgressWavy,
                listOf(LucentChoice(false, "直线"), LucentChoice(true, "波浪线")),
                prefs::updateMusicProgressWavy)
            LucentRow("歌词设置", onClick = onLyrics)
        }
        MusicGroup("迷你播放器", Icons.Outlined.Smartphone) {
            LucentToggle("显示迷你播放器", prefs.musicMiniPlayer, prefs::updateMusicMiniPlayer,
                if (prefs.musicMiniPlayer) null else "点歌时直接展开播放页")
            if (prefs.musicMiniPlayer) {
                LucentToggle("点歌时展开播放页", prefs.musicOpenPlayer, prefs::updateMusicOpenPlayer)
                MusicChoice("收起后恢复", prefs.musicMiniRecovery,
                    MiniPlayerRecovery.entries.map { LucentChoice(it, it.label, it.description) },
                    prefs::updateMusicMiniRecovery)
            }
        }
        MusicGroup("歌曲列表", Icons.Outlined.QueueMusic) {
            LucentToggle("用文件名作标题", prefs.musicListFilename, prefs::updateMusicListFilename)
            LucentToggle("显示「下一首播放」", prefs.musicShowPlayNext, prefs::updateMusicShowPlayNext)
        }
        MusicGroup("网络与通知", Icons.Outlined.CloudQueue) {
            LucentToggle("预加载相邻歌曲", prefs.musicPreloadEnabled, prefs::updateMusicPreloadEnabled,
                "每首额外使用最多 768 KiB 流量")
            if (Build.VERSION.SDK_INT >= 33) {
                if (canNotify) {
                    LucentRow("播放通知权限", trailing = {
                        Text("已授权", style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    })
                } else {
                    LucentRow("允许播放通知", onClick = {
                        refresh++
                        requestNotificationPermission()
                    })
                }
            }
        }
    }
}

@Composable
internal fun LyricSettingsPage(prefs: AlbumPreferences, miniVisible: Boolean, onBack: () -> Unit) {
    MusicPreferences("歌词设置", miniVisible, onBack) { MusicLyricSettings(prefs) }
}

// The player sheet and the settings route expose exactly the same options.
@Composable
internal fun MusicLyricSettings(prefs: AlbumPreferences) {
    MusicGroup("显示与排版", Icons.Outlined.TextFields) {
        LucentToggle("封面下显示歌词", prefs.musicCoverLyrics, prefs::updateMusicCoverLyrics)
        LucentToggle("显示译文", prefs.musicShowTranslation, prefs::updateMusicShowTranslation)
        LucentToggle("居中对齐", prefs.musicLyricsCenter, prefs::updateMusicLyricsCenter)
        MusicChoice("字号", prefs.musicLyricsFontSize,
            listOf(16, 18, 20, 24, 28, 32, 36, 40).map { LucentChoice(it, "$it sp") },
            prefs::updateMusicLyricsFontSize)
        MusicChoice("字重", prefs.musicLyricsWeight,
            (100..900 step 100).map { LucentChoice(it, it.toString()) },
            prefs::updateMusicLyricsWeight)
    }
    MusicGroup("播放效果", Icons.Outlined.Lyrics) {
        LucentToggle("淡化其他行", prefs.musicLyricsBlur, prefs::updateMusicLyricsBlur)
        LucentToggle("滚动动画", prefs.musicLyricsStagger, prefs::updateMusicLyricsStagger)
        MusicChoice("逐字高亮", prefs.musicLyricKaraoke,
            MusicKaraokeMode.entries.map { LucentChoice(it, it.label, it.description) },
            prefs::updateMusicLyricKaraoke)
    }
    LyricOffsetSetting(prefs)
}

@Composable
private fun MusicGroup(title: String, icon: ImageVector, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.padding(horizontal = 16.dp).semantics { heading() },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
        }
        LucentCard(content = content)
    }
}

@Composable
private fun <T> MusicChoice(
    title: String, value: T, options: List<LucentChoice<T>>, onSelect: (T) -> Unit,
) {
    var choosing by rememberSaveable(title) { mutableStateOf(false) }
    val label = lucentSelectedChoice(value, options)?.label ?: "请选择"
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // In a narrow pane or at large font scales, let the value wrap below the title.
        if (maxWidth < 252.dp * LocalDensity.current.fontScale) {
            LucentRow(title, label, onClick = { choosing = true })
        } else {
            LucentRow(title, onClick = { choosing = true }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Icon(Icons.Outlined.ChevronRight, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(title) },
            text = {
                Column(Modifier.fillMaxWidth().heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()).selectableGroup()) {
                    options.forEach { option ->
                        LucentOptionRow(option.label, option.value == value, option.description) {
                            onSelect(option.value)
                            choosing = false
                        }
                    }
                }
            },
            confirmButton = { LucentAction("取消", { choosing = false }, primary = false) },
        )
    }
}
