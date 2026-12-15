package com.webdav.album

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal fun supportsMediaPanes(width: Dp, height: Dp) =
    width >= 840.dp && height >= 480.dp && width > height

// Zero means automatic. Explicit user choices always win, even in a split window.
internal fun mediaColumns(choice: Int, paneWidth: Dp, folders: Boolean): Int {
    if (choice > 0) return choice.coerceAtMost(5)
    return if (folders) (paneWidth.value / 210f).toInt().coerceIn(2, 5)
    else (paneWidth.value / 150f).toInt().coerceIn(3, 8)
}

internal fun columnChoiceLabel(value: Int) = if (value == 0) "自动" else "$value 列"

internal fun mixedGridUnits(media: Int, folders: Int): Int =
    (1..media * folders).first { it % media == 0 && it % folders == 0 }
