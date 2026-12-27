package com.app.market.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.glass.GlassCardDefaults
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.LocalContentColor
import com.app.market.ui.theme.LocalEnableOs4Glass

/**
 * One slice of a visual card that has been split into independent lazy items: the first
 * segment carries the top corners, the last one the bottom corners, and middle segments a
 * plain background, so consecutive items read as a single [top.yukonga.miuix.kmp.basic.Card].
 * Splitting keeps composition/measure incremental per row instead of one big card item.
 *
 * Uses [squircleSurface] (not `squircleBackground`) so full-row click indication is masked
 * to the rounded corners, matching how content is clipped inside a real Card.
 */
@Composable
fun CardSegmentContainer(
    isFirst: Boolean,
    isLast: Boolean,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 12.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    val os4Glass = LocalEnableOs4Glass.current && isRuntimeShaderSupported()
    val colors = if (os4Glass) GlassCardDefaults.colors() else CardDefaults.defaultColors()
    val cornerRadius = if (os4Glass) GlassCardDefaults.CornerRadius else CardDefaults.CornerRadius
    val topCorner = if (isFirst) cornerRadius else 0.dp
    val bottomCorner = if (isLast) cornerRadius else 0.dp
    val surfaceModifier = if (topCorner == 0.dp && bottomCorner == 0.dp) {
        Modifier.background(colors.color)
    } else {
        Modifier.squircleSurface(colors.color, topCorner, topCorner, bottomCorner, bottomCorner)
    }
    val seamBleed = if (!isLast && bottomCorner == 0.dp && colors.color.alpha == 1f) {
        Modifier.drawBehind {
            // 向下延伸 2px，避免 0.5x 降采样光栅化或非整数 DPI 下相邻分段间漏出细缝。
            val bleedTop = (size.height - 2f).coerceAtLeast(0f)
            drawRect(
                color = colors.color,
                topLeft = Offset(0f, bleedTop),
                size = Size(size.width, size.height - bleedTop + 2f),
            )
        }
    } else {
        Modifier
    }
    CompositionLocalProvider(LocalContentColor provides colors.contentColor) {
        Column(
            modifier = modifier
                .fillMaxWidth()
                .padding(horizontal = horizontalPadding)
                .then(seamBleed)
                .then(surfaceModifier),
            content = content,
        )
    }
}
