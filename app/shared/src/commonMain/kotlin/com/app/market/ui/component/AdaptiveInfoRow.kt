package com.app.market.ui.component

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

// 参考 InstallerX-Revived AdaptiveInfoRow：宽度充裕时单行展示「标签 旧版本 → 新版本」，
// 窄屏或文案过长时自动折叠为双行对齐，避免版本号被过度截断。
@Composable
fun AdaptiveInfoRow(
    label: String,
    newValue: String,
    modifier: Modifier = Modifier,
    oldValue: String? = null,
    hideIdenticalComparison: Boolean = false,
) {
    val showComparison = !oldValue.isNullOrEmpty() && (!hideIdenticalComparison || newValue != oldValue)
    val spacingPx = 12.dp
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Text(
                text = label,
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                softWrap = false,
            )
            if (showComparison) {
                Text(
                    text = oldValue,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "→",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(horizontal = 4.dp),
                    maxLines = 1,
                    softWrap = false,
                )
                Text(
                    text = newValue,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Text(
                    text = newValue,
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
    ) { measurables, constraints ->
        val spacing = spacingPx.roundToPx()
        val labelPlaceable = measurables[0].measure(constraints.copy(minWidth = 0))
        if (showComparison) {
            val oldMeasurable = measurables[1]
            val arrowMeasurable = measurables[2]
            val newMeasurable = measurables[3]

            val oldMaxWidthReq = oldMeasurable.maxIntrinsicWidth(constraints.maxHeight)
            val arrowMaxWidthReq = arrowMeasurable.maxIntrinsicWidth(constraints.maxHeight)
            val newMaxWidthReq = newMeasurable.maxIntrinsicWidth(constraints.maxHeight)
            val totalSingleLineWidth = labelPlaceable.width + spacing + oldMaxWidthReq + arrowMaxWidthReq + newMaxWidthReq

            if (totalSingleLineWidth <= constraints.maxWidth) {
                val oldPlaceable = oldMeasurable.measure(Constraints(minWidth = 0, maxWidth = oldMaxWidthReq))
                val arrowPlaceable = arrowMeasurable.measure(Constraints(minWidth = 0, maxWidth = arrowMaxWidthReq))
                val newPlaceable = newMeasurable.measure(Constraints(minWidth = 0, maxWidth = newMaxWidthReq))
                val height = maxOf(labelPlaceable.height, oldPlaceable.height, arrowPlaceable.height, newPlaceable.height)
                layout(constraints.maxWidth, height) {
                    labelPlaceable.placeRelative(
                        x = 0,
                        y = Alignment.CenterVertically.align(labelPlaceable.height, height),
                    )
                    var currentX = constraints.maxWidth
                    currentX -= newPlaceable.width
                    newPlaceable.placeRelative(
                        x = currentX,
                        y = Alignment.CenterVertically.align(newPlaceable.height, height),
                    )
                    currentX -= arrowPlaceable.width
                    arrowPlaceable.placeRelative(
                        x = currentX,
                        y = Alignment.CenterVertically.align(arrowPlaceable.height, height),
                    )
                    currentX -= oldPlaceable.width
                    oldPlaceable.placeRelative(
                        x = currentX,
                        y = Alignment.CenterVertically.align(oldPlaceable.height, height),
                    )
                }
            } else {
                val oldMaxWidth = maxOf(0, constraints.maxWidth - labelPlaceable.width - spacing)
                val oldPlaceable = oldMeasurable.measure(Constraints(minWidth = 0, maxWidth = oldMaxWidth))
                val arrowPlaceable = arrowMeasurable.measure(Constraints())
                val newMaxWidth = maxOf(0, constraints.maxWidth - arrowPlaceable.width)
                val newPlaceable = newMeasurable.measure(Constraints(minWidth = 0, maxWidth = newMaxWidth))
                val verticalSpacing = 4.dp.roundToPx()
                val line1Height = maxOf(labelPlaceable.height, oldPlaceable.height)
                val line2Height = maxOf(arrowPlaceable.height, newPlaceable.height)
                val totalHeight = line1Height + verticalSpacing + line2Height
                layout(constraints.maxWidth, totalHeight) {
                    labelPlaceable.placeRelative(
                        x = 0,
                        y = Alignment.CenterVertically.align(labelPlaceable.height, line1Height),
                    )
                    oldPlaceable.placeRelative(
                        x = constraints.maxWidth - oldPlaceable.width,
                        y = Alignment.CenterVertically.align(oldPlaceable.height, line1Height),
                    )
                    val line2Y = line1Height + verticalSpacing
                    newPlaceable.placeRelative(
                        x = constraints.maxWidth - newPlaceable.width,
                        y = line2Y + Alignment.CenterVertically.align(newPlaceable.height, line2Height),
                    )
                    arrowPlaceable.placeRelative(
                        x = constraints.maxWidth - newPlaceable.width - arrowPlaceable.width,
                        y = line2Y + Alignment.CenterVertically.align(arrowPlaceable.height, line2Height),
                    )
                }
            }
        } else {
            val valueMaxWidth = maxOf(0, constraints.maxWidth - labelPlaceable.width - spacing)
            val valuePlaceable = measurables[1].measure(Constraints(minWidth = 0, maxWidth = valueMaxWidth))
            val height = maxOf(labelPlaceable.height, valuePlaceable.height)
            layout(constraints.maxWidth, height) {
                labelPlaceable.placeRelative(
                    x = 0,
                    y = Alignment.CenterVertically.align(labelPlaceable.height, height),
                )
                valuePlaceable.placeRelative(
                    x = constraints.maxWidth - valuePlaceable.width,
                    y = Alignment.CenterVertically.align(valuePlaceable.height, height),
                )
            }
        }
    }
}
