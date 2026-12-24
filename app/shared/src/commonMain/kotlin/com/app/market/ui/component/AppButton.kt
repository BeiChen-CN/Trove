package com.app.market.ui.component

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.app.market.domain.model.download.DownloadPhase
import com.app.market.domain.model.download.DownloadState
import com.app.market.resources.Res
import com.app.market.resources.action_cancel_download
import com.app.market.resources.action_resume_download
import com.app.market.resources.download_paused
import com.app.market.resources.downloading_short
import com.app.market.resources.finalizing_short
import com.app.market.resources.install
import com.app.market.resources.installing_short
import com.app.market.resources.waiting_install_confirmation
import com.app.market.ui.model.AppActionKind
import org.jetbrains.compose.resources.stringResource
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonColors
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButtonColors
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.theme.MiuixTheme

// App-wide replacement for miuix Button/TextButton: same API surface, but labels render at
// body2 (14.sp) instead of the stock 17.sp button style, shrinking down to 10.sp before
// ellipsizing when the button is narrower than its text.
private val AppButtonMinFontSize = 10.sp

@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cornerRadius: Dp = ButtonDefaults.CornerRadius,
    minWidth: Dp = ButtonDefaults.MinWidth,
    minHeight: Dp = ButtonDefaults.MinHeight,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    insideMargin: PaddingValues = ButtonDefaults.InsideMargin,
) {
    AppButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        cornerRadius = cornerRadius,
        minWidth = minWidth,
        minHeight = minHeight,
        colors = colors,
        insideMargin = insideMargin,
    ) {
        AppButtonText(text)
    }
}

@Composable
fun AppButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cornerRadius: Dp = ButtonDefaults.CornerRadius,
    minWidth: Dp = ButtonDefaults.MinWidth,
    minHeight: Dp = ButtonDefaults.MinHeight,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    insideMargin: PaddingValues = ButtonDefaults.InsideMargin,
    content: @Composable RowScope.() -> Unit,
) {
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        cornerRadius = cornerRadius,
        minWidth = minWidth,
        minHeight = minHeight,
        colors = colors,
        insideMargin = insideMargin,
        content = content,
    )
}

@Composable
fun AppTextButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    cornerRadius: Dp = ButtonDefaults.CornerRadius,
    minWidth: Dp = ButtonDefaults.MinWidth,
    minHeight: Dp = ButtonDefaults.MinHeight,
    colors: TextButtonColors = ButtonDefaults.textButtonColors(),
    insideMargin: PaddingValues = ButtonDefaults.InsideMargin,
) {
    val mappedColors = remember(colors) {
        ButtonColors(
            color = colors.color,
            disabledColor = colors.disabledColor,
            contentColor = colors.textColor,
            disabledContentColor = colors.disabledTextColor,
        )
    }
    AppButton(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        cornerRadius = cornerRadius,
        minWidth = minWidth,
        minHeight = minHeight,
        colors = mappedColors,
        insideMargin = insideMargin,
    ) {
        AppButtonText(text)
    }
}

/** Standalone button label for custom [AppButton] content; color defaults to the button's content color. */
@Composable
fun AppButtonText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color? = null,
) {
    val style = MiuixTheme.textStyles.body2
    val maxFontSize = style.fontSize.takeUnless { it == TextUnit.Unspecified } ?: 14.sp
    val minFontSize = if (maxFontSize.value < AppButtonMinFontSize.value) maxFontSize else AppButtonMinFontSize
    Text(
        text = text,
        modifier = modifier,
        color = color ?: Color.Unspecified,
        autoSize = DescendingSpAutoSize(minFontSize = minFontSize, maxFontSize = maxFontSize),
        style = style,
        maxLines = 1,
        softWrap = false,
        overflow = TextOverflow.Ellipsis,
    )
}

private data class DescendingSpAutoSize(
    val minFontSize: TextUnit,
    val maxFontSize: TextUnit,
) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(
        constraints: Constraints,
        text: AnnotatedString,
    ): TextUnit {
        val step = 0.5f
        val maxSteps = ((maxFontSize.value - minFontSize.value) / step).toInt().coerceAtLeast(0)
        if (maxSteps == 0) return minFontSize
        // Check max size first so normal buttons only perform a single layout pass.
        if (!overflows(constraints, text, maxFontSize.value)) return maxFontSize
        var low = 0
        var high = maxSteps - 1
        var best = 0
        while (low <= high) {
            val mid = (low + high) ushr 1
            val candidate = minFontSize.value + mid * step
            if (!overflows(constraints, text, candidate)) {
                best = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return (minFontSize.value + best * step).sp
    }

    private fun TextAutoSizeLayoutScope.overflows(
        constraints: Constraints,
        text: AnnotatedString,
        fontSizeSp: Float,
    ): Boolean {
        val result = performLayout(constraints, text, fontSizeSp.sp)
        return result.hasVisualOverflow || (result.lineCount > 0 && result.isLineEllipsized(0))
    }
}

// Compact action-button metrics, matching the payload_extract_gui look.
private val ActionButtonMinHeight = 32.dp
private val ActionButtonInsideMargin = PaddingValues(horizontal = 14.dp, vertical = 4.dp)
private val ActiveDownloadPhases = setOf(
    DownloadPhase.QUEUED,
    DownloadPhase.DOWNLOADING,
    DownloadPhase.FINALIZING,
    DownloadPhase.PAUSED,
    DownloadPhase.INSTALLING,
    DownloadPhase.AWAITING_USER_ACTION,
)
private val CancelableDownloadPhases = setOf(
    DownloadPhase.QUEUED,
    DownloadPhase.DOWNLOADING,
    DownloadPhase.FINALIZING,
    DownloadPhase.AWAITING_USER_ACTION,
)

@Composable
fun AppCompactButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: ButtonColors = appTintedButtonColors(),
    minHeight: Dp = ActionButtonMinHeight,
    insideMargin: PaddingValues = ActionButtonInsideMargin,
) {
    AppButton(
        text = text,
        onClick = onClick,
        enabled = enabled,
        colors = colors,
        cornerRadius = 100.dp,
        minHeight = minHeight,
        insideMargin = insideMargin,
        modifier = modifier,
    )
}

@Composable
private fun tintedContainerColor(): Color {
    val isDark = MiuixTheme.colorScheme.surface.luminance() < 0.5f
    return MiuixTheme.colorScheme.primary.copy(alpha = if (isDark) 0.2f else 0.08f)
}

@Composable
private fun appTintedButtonColors(): ButtonColors = ButtonDefaults.buttonColors(
    color = tintedContainerColor(),
    contentColor = MiuixTheme.colorScheme.primary,
)

@Composable
fun AppActionButton(
    packageName: String,
    actionText: String,
    actionKind: AppActionKind,
    downloadState: DownloadState?,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    minHeight: Dp = ActionButtonMinHeight,
    insideMargin: PaddingValues = ActionButtonInsideMargin,
    onAction: () -> Unit,
    onResumeDownload: () -> Unit,
    onInstallDownloaded: (String) -> Unit,
    onCancel: (String) -> Unit,
) {
    // 无账号体系可执行预约,按钮仅作状态展示。
    if (actionKind == AppActionKind.RESERVE) {
        AppCompactButton(
            text = actionText,
            onClick = {},
            enabled = false,
            modifier = modifier,
            minHeight = minHeight,
            insideMargin = insideMargin,
        )
        return
    }

    val activePhase = downloadState?.phase in ActiveDownloadPhases
    // Active transfer or install: the button itself becomes the progress indicator.
    if (downloadState != null && activePhase) {
        val percent = downloadState.progress
        val canResume = downloadState.isPaused
        val canCancel = downloadState.phase in CancelableDownloadPhases
        val clickLabel = when {
            canResume -> stringResource(Res.string.action_resume_download)
            canCancel -> stringResource(Res.string.action_cancel_download)
            else -> null
        }
        DownloadProgressButton(
            label = when (downloadState.phase) {
                DownloadPhase.PAUSED -> stringResource(Res.string.download_paused)
                DownloadPhase.FINALIZING -> stringResource(Res.string.finalizing_short)
                DownloadPhase.INSTALLING -> stringResource(Res.string.installing_short)
                DownloadPhase.AWAITING_USER_ACTION -> stringResource(Res.string.waiting_install_confirmation)
                else -> percent?.let { "$it%" } ?: stringResource(Res.string.downloading_short)
            },
            fraction = (percent ?: 0).coerceIn(0, 100) / 100f,
            interactive = canResume || canCancel,
            onClickLabel = clickLabel,
            onClick = {
                if (canResume) {
                    onResumeDownload()
                } else if (canCancel) {
                    onCancel(packageName)
                }
            },
            modifier = modifier,
            minHeight = minHeight,
            insideMargin = insideMargin,
        )
        return
    }

    val buttonText = when {
        // Downloaded and waiting for the user to install it.
        downloadState?.isComplete == true -> stringResource(Res.string.install)
        else -> actionText
    }
    val click: () -> Unit =
        if (downloadState?.isComplete == true) ({ onInstallDownloaded(packageName) }) else onAction
    // "Open" (already installed) keeps the neutral look; actionable states use the primary style.
    val neutral = downloadState == null && actionKind == AppActionKind.OPEN
    AppCompactButton(
        text = buttonText,
        onClick = click,
        enabled = enabled,
        modifier = modifier,
        colors = if (neutral) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColorsPrimary(),
        minHeight = minHeight,
        insideMargin = insideMargin,
    )
}

/**
 * Download button whose solid-primary fill grows left -> right with [fraction] over a translucent
 * base. The percentage label is rendered twice — once in the base-contrast color, once in the
 * fill-contrast color clipped to the filled region — so the text auto-splits between black/white
 * at the moving fill boundary. The fast-changing [fraction] is read only inside draw blocks.
 */
@Composable
private fun DownloadProgressButton(
    label: String,
    fraction: Float,
    modifier: Modifier = Modifier,
    minHeight: Dp = ActionButtonMinHeight,
    insideMargin: PaddingValues = ActionButtonInsideMargin,
    interactive: Boolean = true,
    onClickLabel: String? = null,
    onClick: () -> Unit,
) {
    val primary = MiuixTheme.colorScheme.primary
    val base = tintedContainerColor()
    val compositedBase = base.compositeOver(MiuixTheme.colorScheme.surface)
    val baseTextColor = preferredContrastColor(primary, compositedBase)
    val fillTextColor = preferredContrastColor(MiuixTheme.colorScheme.onPrimary, primary)
    val clampedFraction = fraction.coerceIn(0f, 1f)
    val animatedFraction = animateFloatAsState(
        targetValue = clampedFraction,
        animationSpec = tween(durationMillis = 300),
        label = "downloadFill",
    )
    Box(
        modifier = modifier
            .widthIn(min = ButtonDefaults.MinWidth)
            .heightIn(min = minHeight)
            .squircleSurface(color = base, cornerRadius = 100.dp)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(clampedFraction, 0f..1f)
            }
            .clickable(
                enabled = interactive,
                role = Role.Button,
                onClickLabel = onClickLabel,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // Solid fill (draw phase reads the animated fraction).
        Box(
            Modifier.matchParentSize().drawBehind {
                val filledWidth = size.width * animatedFraction.value
                if (filledWidth > 0f) drawRect(
                    color = primary,
                    size = Size(filledWidth, size.height)
                )
            },
        )
        // Base label — visible over the translucent (unfilled) area. Size-defining child.
        AppButtonText(
            text = label,
            color = baseTextColor,
            modifier = Modifier.padding(insideMargin),
        )
        // Same label in the fill-contrast color, clipped to the filled region so it covers the
        // base label only where the fill has reached.
        Box(
            modifier = Modifier
                .matchParentSize()
                .drawWithContent {
                    clipRect(right = size.width * animatedFraction.value) {
                        this@drawWithContent.drawContent()
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            AppButtonText(
                text = label,
                color = fillTextColor,
                modifier = Modifier.padding(insideMargin),
            )
        }
    }
}

/** Prefers [candidate] when it meets 4.5:1 contrast over [background]; otherwise picks black or white. */
private fun preferredContrastColor(candidate: Color, background: Color): Color {
    if (contrastRatio(candidate, background) >= 4.5f) return candidate
    return if (contrastRatio(Color.Black, background) >= contrastRatio(Color.White, background)) {
        Color.Black
    } else {
        Color.White
    }
}

private fun contrastRatio(first: Color, second: Color): Float {
    val l1 = first.luminance() + 0.05f
    val l2 = second.luminance() + 0.05f
    return if (l1 > l2) l1 / l2 else l2 / l1
}
