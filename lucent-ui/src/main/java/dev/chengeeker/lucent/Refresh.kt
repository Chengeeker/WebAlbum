package dev.chengeeker.lucent

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.chengeeker.lucent.review.hapticClick
import dev.chengeeker.refresh.ReadingRefresh

@Composable
fun LucentRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    LucentRefresh(refreshing, onRefresh,
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 56.dp, content = content)
}

@Composable
fun LucentRefresh(
    refreshing: Boolean,
    onRefresh: () -> Unit,
    topInset: Dp,
    resetKey: Any? = Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    ReadingRefresh(refreshing, hapticClick(onRefresh), Modifier.fillMaxSize(),
        topInset = topInset, resetKey = resetKey, content = content)
}
