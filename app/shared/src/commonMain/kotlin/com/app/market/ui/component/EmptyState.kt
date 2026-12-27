package com.app.market.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.symbol.VariableSymbol
import top.yukonga.miuix.kmp.symbol.rememberSymbolPainter
import top.yukonga.miuix.kmp.theme.MiuixTheme

// 参考 Megurine EmptyState：统一空状态图标尺寸、间距与文字层级。
object EmptyStateDefaults {
    val IconSize: Dp = 56.dp
    val IconSpacing: Dp = 14.dp
    val ActionSpacing: Dp = 12.dp
    val TextSize = 17.sp
    const val TextAlpha = 0.7f
}

/**
 * 统一空状态视图：可选可变符号图标、居中提示文本以及可选操作区。
 */
@Composable
fun EmptyState(
    text: String,
    modifier: Modifier = Modifier,
    icon: VariableSymbol? = null,
    iconSize: Dp = EmptyStateDefaults.IconSize,
    action: (@Composable () -> Unit)? = null,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (icon != null) {
                Icon(
                    painter = rememberSymbolPainter(icon, defaultSize = iconSize),
                    contentDescription = null,
                    modifier = Modifier.size(iconSize),
                    tint = MiuixTheme.colorScheme.disabledOnSecondaryVariant,
                )
                Spacer(Modifier.height(EmptyStateDefaults.IconSpacing))
            }
            Text(
                text = text,
                color = MiuixTheme.colorScheme.onSurfaceSecondary.copy(alpha = EmptyStateDefaults.TextAlpha),
                fontSize = EmptyStateDefaults.TextSize,
                fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Center,
            )
            if (action != null) {
                Spacer(Modifier.height(EmptyStateDefaults.ActionSpacing))
                action()
            }
        }
    }
}
