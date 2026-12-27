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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.glass.GlassCardDefaults
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.LocalContentColor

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
    val os4Glass = isOs4GlassActive() && LocalPageBackdrop.current != null
    val isDark = isDarkSurface()
    val colors = if (os4Glass) {
        CardDefaults.defaultColors(color = Color.Transparent, contentColor = CardDefaults.defaultColors().contentColor)
    } else {
        CardDefaults.defaultColors()
    }
    val cornerRadius = if (os4Glass) GlassCardDefaults.CornerRadius else CardDefaults.CornerRadius
    val topCorner = if (isFirst) cornerRadius else 0.dp
    val bottomCorner = if (isLast) cornerRadius else 0.dp
    val isStandalone = isFirst && isLast
    val surfaceModifier = if (os4Glass) {
        Modifier.liquidGlassPanel(
            topCorner = topCorner,
            bottomCorner = bottomCorner,
            withStroke = isStandalone,
            withShadow = isStandalone,
            shading = isStandalone,
        )
    } else if (topCorner == 0.dp && bottomCorner == 0.dp) {
        Modifier.background(colors.color)
    } else {
        Modifier.squircleSurface(colors.color, topCorner, topCorner, bottomCorner, bottomCorner)
    }
    // 分段卡片不逐行画四边描边和垂直明暗渐变，改为绘制连续外轮廓高光描边与细分隔线，避免行间割裂。
    val groupedRimModifier = if (os4Glass && !isStandalone) {
        Modifier.drawWithContent {
            drawContent()
            val strokePx = 1.dp.toPx()
            val half = strokePx / 2f
            val w = size.width
            val h = size.height
            val rimBrush = Brush.linearGradient(
                0f to Color.White.copy(alpha = if (isDark) 0.30f else 0.85f),
                0.5f to Color.White.copy(alpha = if (isDark) 0.14f else 0.50f),
                1f to Color.White.copy(alpha = if (isDark) 0.22f else 0.65f),
                start = Offset.Zero,
                end = Offset(w, h),
            )
            if (isFirst) {
                val r = topCorner.toPx().coerceAtMost(minOf(w / 2f, h - half))
                val path = Path().apply {
                    moveTo(half, h)
                    lineTo(half, r)
                    arcTo(Rect(half, half, r * 2f - half, r * 2f - half), 180f, 90f, false)
                    lineTo(w - r, half)
                    arcTo(Rect(w - r * 2f + half, half, w - half, r * 2f - half), 270f, 90f, false)
                    lineTo(w - half, h)
                }
                drawPath(path, brush = rimBrush, style = Stroke(width = strokePx))
            } else if (isLast) {
                val r = bottomCorner.toPx().coerceAtMost(minOf(w / 2f, h - half))
                val path = Path().apply {
                    moveTo(half, 0f)
                    lineTo(half, h - r)
                    arcTo(Rect(half, h - r * 2f + half, r * 2f - half, h - half), 180f, -90f, false)
                    lineTo(w - r, h - half)
                    arcTo(Rect(w - r * 2f + half, h - r * 2f + half, w - half, h - half), 90f, -90f, false)
                    lineTo(w - half, 0f)
                }
                drawPath(path, brush = rimBrush, style = Stroke(width = strokePx))
            } else {
                drawLine(rimBrush, Offset(half, 0f), Offset(half, h), strokeWidth = strokePx)
                drawLine(rimBrush, Offset(w - half, 0f), Offset(w - half, h), strokeWidth = strokePx)
            }
            if (!isLast) {
                val insetPx = 16.dp.toPx()
                if (w > insetPx * 2f) {
                    drawLine(
                        color = if (isDark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f),
                        start = Offset(insetPx, h - 0.5f),
                        end = Offset(w - insetPx, h - 0.5f),
                        strokeWidth = 0.8.dp.toPx(),
                    )
                }
            }
        }
    } else {
        Modifier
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
                .then(surfaceModifier)
                .then(groupedRimModifier),
            content = content,
        )
    }
}
