package com.webdav.album

import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.*
import dev.chengeeker.lucent.review.hapticClick
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal enum class MusicTool(val title: String) {
    TIMER("睡眠定时"), SOUND("速度与音调"), LYRICS("歌词设置")
}

// Keep the source timestamps intact, including any embedded LRC offset.
// A positive correction makes lyrics appear earlier and seeks earlier by the same amount.
internal fun lyricClock(playbackMs: Long, offsetMs: Int): Long = playbackMs + offsetMs
internal fun lyricSeek(lineMs: Long, offsetMs: Int): Long = (lineMs - offsetMs).coerceAtLeast(0L)

internal fun MusicLyrics.forDisplay(showTranslation: Boolean): MusicLyrics =
    if (showTranslation || lines.none { it.translation.isNotEmpty() }) this
    else copy(lines = lines.map { if (it.translation.isEmpty()) it else it.copy(translation = "") })

@Composable
internal fun MusicScreenAwake(active: Boolean) {
    if (!active) return
    val view = LocalView.current
    DisposableEffect(view) {
        val previous = view.keepScreenOn
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = previous }
    }
}

internal fun timerLabel(timer: SleepTimerState, nowMs: Long): String {
    if (timer.waitingForEnd) return "本曲结束后暂停"
    val seconds = ((timer.deadlineMs - nowMs).coerceAtLeast(0L) + 999) / 1000
    return "定时 %d:%02d".format(seconds / 60, seconds % 60)
}

@Composable
internal fun PlayerTimerTitle(timer: SleepTimerState?) {
    val title = if (timer == null) "正在播放" else {
        val now by produceState(SystemClock.elapsedRealtime(), timer) {
            do {
                value = SystemClock.elapsedRealtime()
                if (timer.waitingForEnd || value >= timer.deadlineMs) break
                delay((timer.deadlineMs - value - 1) % 1000 + 1)
            } while (true)
        }
        timerLabel(timer, now)
    }
    Text(title, style = MaterialTheme.typography.labelMedium,
        color = if (timer == null) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.primary)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MusicToolSheet(
    tool: MusicTool, music: WebAlbumMusicPlayback, prefs: AlbumPreferences, dismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(tool.title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = hapticClick(dismiss)) { Icon(Icons.Rounded.Close, "关闭") }
            }
            when (tool) {
                MusicTool.TIMER -> SleepTimerControls(music, dismiss)
                MusicTool.SOUND -> MusicSoundControls(music, prefs)
                MusicTool.LYRICS -> MusicLyricSettings(prefs)
            }
        }
    }
}

@Composable
private fun SleepTimerControls(music: WebAlbumMusicPlayback, dismiss: () -> Unit) {
    val timer = music.sleepTimer
    var minutes by rememberSaveable { mutableIntStateOf(15) }
    var finish by rememberSaveable { mutableStateOf(timer?.finishTrack ?: true) }
    if (timer != null) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                PlayerTimerTitle(timer)
                if (!timer.waitingForEnd) Text(if (timer.finishTrack) "到时播完当前歌曲" else "到时立即暂停",
                    style = MaterialTheme.typography.bodySmall)
            }
            LucentAction("取消定时", { music.cancelSleepTimer(); dismiss() }, primary = false)
        }
    }
    MusicAdjustment("时长", minutes, 1..120, { "$it 分钟" }) { minutes = it }
    MusicPresets(listOf(15, 30, 45, 60), minutes, { "$it 分钟" }) { minutes = it }
    LucentCard {
        LucentToggle("播完当前歌曲再暂停", finish, { finish = it },
            "到时继续播放至曲末，期间切歌会暂停", icon = Icons.Rounded.Timer)
    }
    var failed by remember { mutableStateOf(false) }
    if (failed) Text("请先播放一首歌曲，再开启定时。", color = MaterialTheme.colorScheme.error)
    LucentAction(if (timer == null) "开始定时" else "重新计时", {
        music.startSleepTimer(minutes, finish)
        if (music.sleepTimer == null) failed = true else dismiss()
    }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp))
}

@Composable
private fun MusicSoundControls(music: WebAlbumMusicPlayback, prefs: AlbumPreferences) {
    val state by music.state.collectAsState()
    val scope = rememberCoroutineScope()
    val speed = (state.speed * 20).roundToInt().coerceIn(10, 40)
    val label: (Int) -> String = { "${it / 20f}×" }
    val setSpeed: (Int) -> Unit = { scope.launch { music.setSpeed(it / 20f) } }
    MusicAdjustment("播放速度", speed, 10..40, label, setSpeed)
    MusicPresets(listOf(10, 15, 20, 25, 30, 40), speed, label, setSpeed)
    MusicAdjustment("音调", music.pitchSemitones, -12..12, {
        when {
            it == 0 -> "原调"
            it > 0 -> "+$it 半音"
            else -> "$it 半音"
        }
    }) { scope.launch { music.setPitchSemitones(it) } }
    LucentCard {
        LucentToggle("跳过静音", prefs.musicSkipSilence, prefs::updateMusicSkipSilence,
            "缩短音频中较长的安静片段", icon = Icons.Rounded.VolumeOff)
    }
    LucentAction("恢复原速和原调", {
        scope.launch { music.setSpeed(1f); music.setPitchSemitones(0) }
    }, modifier = Modifier.fillMaxWidth(), primary = false,
        enabled = speed != 20 || music.pitchSemitones != 0)
}

@Composable
internal fun LyricOffsetSetting(prefs: AlbumPreferences) {
    LucentCard {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            MusicAdjustment("歌词时间校准", prefs.musicLyricOffsetMs / 100, -50..50, {
                when {
                    it == 0 -> "同步"
                    it > 0 -> "提前 ${it / 10f} 秒"
                    else -> "延后 ${-it / 10f} 秒"
                }
            }) { prefs.updateMusicLyricOffsetMs(it * 100) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("适用于所有带时间轴的歌词，每次微调 0.1 秒", Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LucentAction("重置", { prefs.updateMusicLyricOffsetMs(0) },
                    primary = false, enabled = prefs.musicLyricOffsetMs != 0)
            }
        }
    }
}

// Only commit the final slider value. This avoids media commands and preference
// writes on every pointer sample while keeping the label responsive.
@Composable
private fun MusicAdjustment(
    title: String, value: Int, range: IntRange, label: (Int) -> String, onChange: (Int) -> Unit,
) {
    var draft by remember(value) { mutableStateOf<Int?>(null) }
    val current = draft ?: value
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Text(label(current), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = hapticClick { onChange(current - 1) }, enabled = current > range.first) {
            Icon(Icons.Rounded.Remove, "减少$title")
        }
        Slider(value = current.toFloat(), valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = range.last - range.first - 1,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = title
                stateDescription = label(current)
            },
            onValueChange = { draft = it.roundToInt().coerceIn(range) },
            onValueChangeFinished = { draft?.let(onChange); draft = null })
        IconButton(onClick = hapticClick { onChange(current + 1) }, enabled = current < range.last) {
            Icon(Icons.Rounded.Add, "增加$title")
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MusicPresets(
    values: List<Int>, current: Int, label: (Int) -> String, onChange: (Int) -> Unit,
) {
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        values.forEach { item ->
            FilterChip(selected = current == item, onClick = hapticClick { onChange(item) },
                label = { Text(label(item)) },
                leadingIcon = if (current == item) {
                    { Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }
                } else null)
        }
    }
}
