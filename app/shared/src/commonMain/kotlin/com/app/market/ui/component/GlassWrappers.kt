package com.app.market.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.app.market.ui.component.effect.BgEffectBackground
import com.app.market.ui.theme.LocalEnableOs4Glass
import top.yukonga.miuix.kmp.basic.BasicComponentColors
import top.yukonga.miuix.kmp.basic.BasicComponentDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardColors
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.TabRow
import top.yukonga.miuix.kmp.basic.TabRowColors
import top.yukonga.miuix.kmp.basic.TabRowDefaults
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassBottomSheet
import top.yukonga.miuix.kmp.glass.GlassBottomSheetDefaults
import top.yukonga.miuix.kmp.glass.GlassCardDefaults
import top.yukonga.miuix.kmp.glass.GlassDialog
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.glass.GlassTabRow
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.material.GlassDefaults
import top.yukonga.miuix.kmp.material.GlassEdgeStrokes
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.layout.BottomSheetDefaults
import top.yukonga.miuix.kmp.layout.DialogDefaults
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.preference.WindowDropdownPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import top.yukonga.miuix.kmp.window.WindowDialog

/** 全局环境背景采样源，供全应用卡片、磁砖、导航栏与芯片折射（不采样前景，避免循环）。 */
val LocalPageBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

/** 弹窗/抽屉/下拉菜单等覆盖层采样源：优先采样所在页面滚动内容，否则回退全局环境背景。 */
val LocalOverlayBackdrop = staticCompositionLocalOf<LayerBackdrop?> { null }

@Composable
@ReadOnlyComposable
fun isOs4GlassActive(): Boolean = LocalEnableOs4Glass.current && isRuntimeShaderSupported()

@Composable
@ReadOnlyComposable
fun isDarkSurface(): Boolean = MiuixTheme.colorScheme.background.luminance() < 0.5f

/**
 * 全局环境网格背景 + 离屏 backdrop 记录层。
 * 开启液态玻璃时，所有透明 Scaffold 之下的空间均折射该柔和主题渐变层。
 */
@Composable
fun PageBackdropBox(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val bgColor = MiuixTheme.colorScheme.background
    if (!isOs4GlassActive()) {
        Box(modifier = modifier.fillMaxSize().background(bgColor)) {
            content()
        }
        return
    }
    val primary = MiuixTheme.colorScheme.primary
    val isDark = isDarkSurface()
    val pageBackdrop = rememberLayerBackdrop(backgroundColor = bgColor)
    val accentCyan = remember(primary, isDark) {
        lerp(primary, Color(if (isDark) 0xFF1EC8E8 else 0xFF4CC9F0), 0.48f)
    }
    val accentViolet = remember(primary, isDark) {
        lerp(primary, Color(if (isDark) 0xFF8B5CF6 else 0xFFA78BFA), 0.52f)
    }
    val ambientBrush = remember(bgColor, primary, isDark) {
        Brush.verticalGradient(
            0f to primary.copy(alpha = if (isDark) 0.28f else 0.16f),
            0.48f to bgColor,
            1f to primary.copy(alpha = if (isDark) 0.22f else 0.13f),
        )
    }
    Box(modifier = modifier.fillMaxSize()) {
        // 仅记录背景层：保证所有玻璃组件有丰富的色彩与光影可折射，且绝不发生自采样死循环。
        Box(
            modifier = Modifier
                .fillMaxSize()
                .layerBackdrop(pageBackdrop)
                .background(bgColor)
                .background(ambientBrush)
                .drawBehind {
                    val w = size.width
                    val h = size.height
                    val radius = maxOf(w, h) * 0.62f
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to primary.copy(alpha = if (isDark) 0.36f else 0.22f),
                            1f to Color.Transparent,
                            center = Offset(w * 0.16f, h * 0.14f),
                            radius = radius,
                        ),
                        radius = radius,
                        center = Offset(w * 0.16f, h * 0.14f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to accentCyan.copy(alpha = if (isDark) 0.28f else 0.20f),
                            1f to Color.Transparent,
                            center = Offset(w * 0.88f, h * 0.28f),
                            radius = radius * 0.9f,
                        ),
                        radius = radius * 0.9f,
                        center = Offset(w * 0.88f, h * 0.28f),
                    )
                    drawCircle(
                        brush = Brush.radialGradient(
                            0f to accentViolet.copy(alpha = if (isDark) 0.28f else 0.18f),
                            1f to Color.Transparent,
                            center = Offset(w * 0.56f, h * 0.86f),
                            radius = radius,
                        ),
                        radius = radius,
                        center = Offset(w * 0.56f, h * 0.86f),
                    )
                },
        ) {
            BgEffectBackground(
                dynamicBackground = false,
                effectBackground = true,
                isFullSize = true,
                drawSurface = false,
                alpha = { if (isDark) 0.66f else 0.44f },
                modifier = Modifier.fillMaxSize(),
            ) {}
        }
        CompositionLocalProvider(LocalPageBackdrop provides pageBackdrop) {
            content()
        }
    }
}

/** 对任意圆角容器施加真实 `miuix-glass` 液态玻璃折射、高光描边与柔和阴影。 */
@Composable
fun Modifier.liquidGlassPanel(
    cornerRadius: Dp = GlassCardDefaults.CornerRadius,
    topCorner: Dp = cornerRadius,
    bottomCorner: Dp = cornerRadius,
    backdrop: Backdrop? = LocalPageBackdrop.current,
    withStroke: Boolean = true,
    withShadow: Boolean = true,
    shading: Boolean = true,
): Modifier {
    if (!isOs4GlassActive() || backdrop == null) return this
    val isDark = isDarkSurface()
    val shape = remember(topCorner, bottomCorner) {
        GlassShape(topStart = topCorner, topEnd = topCorner, bottomEnd = bottomCorner, bottomStart = bottomCorner)
    }
    val stroke = if (withStroke) {
        if (isDark) GlassEdgeStrokes.BigDark else GlassEdgeStrokes.BigLight
    } else {
        null
    }
    return this.glassPanel(
        backdrop = backdrop,
        shape = shape,
        style = GlassDefaults.style(isDark),
        material = GlassMaterials.puredThinGlass(isDark),
        stroke = stroke,
        shadow = if (withShadow) GlassShadows.Regular else null,
        shading = shading,
    )
}

/** 统一卡片包装：开启液态玻璃时启用真实 backdrop 折射与边缘高光。 */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = CardDefaults.CornerRadius,
    insideMargin: PaddingValues = CardDefaults.InsideMargin,
    colors: CardColors = CardDefaults.defaultColors(),
    pressFeedbackType: PressFeedbackType = PressFeedbackType.None,
    showIndication: Boolean = false,
    holdDownState: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongPress: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val pageBackdrop = LocalPageBackdrop.current
    val glassActive = isOs4GlassActive() && pageBackdrop != null
    val effectiveRadius = if (glassActive) GlassCardDefaults.CornerRadius else cornerRadius
    val effectiveColors = if (glassActive) {
        CardDefaults.defaultColors(color = Color.Transparent, contentColor = colors.contentColor)
    } else {
        colors
    }
    val glassModifier = if (glassActive) {
        modifier.liquidGlassPanel(cornerRadius = effectiveRadius, backdrop = pageBackdrop)
    } else {
        modifier
    }
    if (onClick != null || onLongPress != null) {
        Card(
            modifier = glassModifier,
            cornerRadius = effectiveRadius,
            insideMargin = insideMargin,
            colors = effectiveColors,
            pressFeedbackType = pressFeedbackType,
            showIndication = showIndication,
            holdDownState = holdDownState,
            onClick = onClick,
            onLongPress = onLongPress,
            content = content,
        )
    } else {
        Card(
            modifier = glassModifier,
            cornerRadius = effectiveRadius,
            insideMargin = insideMargin,
            colors = effectiveColors,
            content = content,
        )
    }
}

/** 统一弹窗包装：位于 Scaffold 内且开启液态玻璃时自动渲染 `GlassDialog`，否则回退 `WindowDialog`。 */
@Composable
fun AppDialog(
    show: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    summary: String? = null,
    insideMargin: DpSize = DialogDefaults.insideMargin,
    insideScaffold: Boolean = true,
    content: @Composable () -> Unit,
) {
    // GlassDialog delegates to OverlayDialog, which requires an enclosing Scaffold; require LocalOverlayBackdrop
    // (provided inside MarketScaffold/MainTabScaffold/SearchScreen Scaffolds) and fall back to WindowDialog otherwise.
    val overlayBackdrop = LocalOverlayBackdrop.current
    if (insideScaffold && isOs4GlassActive() && overlayBackdrop != null) {
        GlassDialog(
            show = show,
            onDismissRequest = onDismissRequest,
            backdrop = overlayBackdrop,
            modifier = modifier,
            title = title,
            summary = summary,
            content = content,
        )
    } else {
        WindowDialog(
            show = show,
            title = title,
            summary = summary,
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            insideMargin = insideMargin,
            content = content,
        )
    }
}

/** 统一底部抽屉包装：开启液态玻璃时切换为 `GlassBottomSheet`。 */
@Composable
fun AppBottomSheet(
    show: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    allowDismiss: Boolean = true,
    enableNestedScroll: Boolean = true,
    dragHandleColor: Color = BottomSheetDefaults.dragHandleColor(),
    sheetMaxWidth: Dp = BottomSheetDefaults.maxWidth,
    insideMargin: DpSize = GlassBottomSheetDefaults.InsideMargin,
    content: @Composable () -> Unit,
) {
    val overlayBackdrop = LocalOverlayBackdrop.current
    if (isOs4GlassActive() && overlayBackdrop != null) {
        GlassBottomSheet(
            show = show,
            onDismissRequest = onDismissRequest,
            backdrop = overlayBackdrop,
            modifier = modifier,
            allowDismiss = allowDismiss,
            enableNestedScroll = enableNestedScroll,
            progressiveBlur = true,
            title = title,
            sheetMaxWidth = sheetMaxWidth,
            insideMargin = insideMargin,
            dragHandleColor = dragHandleColor,
            content = { content() },
        )
    } else {
        OverlayBottomSheet(
            show = show,
            title = title,
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            allowDismiss = allowDismiss,
            enableNestedScroll = enableNestedScroll,
            dragHandleColor = dragHandleColor,
            sheetMaxWidth = sheetMaxWidth,
            insideMargin = insideMargin,
            content = content,
        )
    }
}

/** 统一下拉偏好包装：开启液态玻璃时切换为 `GlassDropdownPreference`。 */
@Composable
fun AppDropdownPreference(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    onSelectedIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    summary: String? = null,
    titleColor: BasicComponentColors = BasicComponentDefaults.titleColor(),
    summaryColor: BasicComponentColors = BasicComponentDefaults.summaryColor(),
    startAction: @Composable (() -> Unit)? = null,
) {
    val overlayBackdrop = LocalOverlayBackdrop.current
    if (isOs4GlassActive() && overlayBackdrop != null) {
        GlassDropdownPreference(
            title = title,
            items = items,
            selectedIndex = selectedIndex,
            onSelectedIndexChange = onSelectedIndexChange,
            backdrop = overlayBackdrop,
            modifier = modifier,
            enabled = enabled,
            titleColor = titleColor,
            summary = summary,
            summaryColor = summaryColor,
            startAction = startAction,
        )
    } else {
        WindowDropdownPreference(
            title = title,
            items = items,
            selectedIndex = selectedIndex,
            onSelectedIndexChange = onSelectedIndexChange,
            modifier = modifier,
            enabled = enabled,
            titleColor = titleColor,
            summary = summary,
            summaryColor = summaryColor,
            startAction = startAction,
        )
    }
}

/** 统一分段标签栏包装：开启液态玻璃时切换为 `GlassTabRow`。 */
@Composable
fun AppTabRow(
    tabs: List<String>,
    selectedTabIndex: Int,
    onTabSelected: (Int) -> Unit,
    modifier: Modifier = Modifier,
    colors: TabRowColors = TabRowDefaults.tabRowColors(),
    minWidth: Dp = TabRowDefaults.TabRowMinWidth,
    maxWidth: Dp = TabRowDefaults.TabRowMaxWidth,
    height: Dp = TabRowDefaults.TabRowHeight,
) {
    val pageBackdrop = LocalPageBackdrop.current
    if (isOs4GlassActive() && pageBackdrop != null) {
        GlassTabRow(
            tabs = tabs,
            selectedIndex = selectedTabIndex,
            onSelect = onTabSelected,
            backdrop = pageBackdrop,
            modifier = modifier,
            height = height,
        )
    } else {
        TabRow(
            tabs = tabs,
            selectedTabIndex = selectedTabIndex,
            onTabSelected = onTabSelected,
            modifier = modifier,
            colors = colors,
            minWidth = minWidth,
            maxWidth = maxWidth,
            height = height,
        )
    }
}
