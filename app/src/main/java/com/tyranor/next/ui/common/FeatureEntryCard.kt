package com.tyranor.next.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tyranor.next.theme.AppComponentCornerRadius
import com.tyranor.next.theme.glassBorder
import com.tyranor.next.ui.common.motion.MotionTokens
import com.tyranor.next.ui.common.motion.pressSquishGroup
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 单条功能入口卡：主题色色块图标 + 标题，右侧放同一图标的低透明度放大装饰，
 * 出血部分由卡片圆角裁切（不参与布局测量）。整卡挂 [pressSquishGroup] 按压反馈。
 *
 * 工具页的功能入口统一使用本组件；设置与关于应用页的独立入口卡仍用 [SettingsEntryCard]。
 * 调用方需处于 [com.tyranor.next.theme.MiuixSettingsTheme]（或其上级主题）内。
 */
@Composable
internal fun FeatureEntryCard(
    title: String,
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    // 可用态变化（如开始 / 结束启动）时整行与装饰图标柔和过渡，不瞬变
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.4f,
        animationSpec = if (enabled) MotionTokens.fadeIn() else MotionTokens.fadeOut(),
        label = "featureEntryContent",
    )
    val ghostAlpha by animateFloatAsState(
        targetValue = if (enabled) 0.07f else 0.04f,
        animationSpec = if (enabled) MotionTokens.fadeIn() else MotionTokens.fadeOut(),
        label = "featureEntryGhost",
    )
    MiuixCard(
        modifier = modifier.pressSquishGroup(enabled = enabled).fillMaxWidth().glassBorder(),
        cornerRadius = AppComponentCornerRadius,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 68.dp)
                .clickable(
                    interactionSource = null,
                    indication = null,
                    enabled = enabled,
                    role = Role.Button,
                    // 禁用时连无障碍激活也拒绝，公共组件自身兜底
                    onClick = { if (enabled) onClick() },
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            // 装饰图标：放大后向右出血，由卡片圆角裁切。
            // 用 matchParentSize 包裹，使其既不参与卡片高度测量，也不受卡片高度约束压缩
            Box(Modifier.matchParentSize()) {
                Image(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(scheme.primary),
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        .offset(x = 20.dp)
                        .requiredSize(92.dp)
                        .alpha(ghostAlpha),
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp)
                    .alpha(contentAlpha),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        // 图标块为卡内子元素：圆角跟「应用圆角调整」，但封顶约块边长的三分之一，
                        // 避免圆角调到最大（50dp）时把 40dp 方块裁成圆形（同关于应用页图标先例）
                        .clip(RoundedCornerShape(minOf(AppComponentCornerRadius, 13.dp)))
                        .background(scheme.primary.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(iconRes),
                        contentDescription = null,
                        colorFilter = ColorFilter.tint(scheme.primary),
                        modifier = Modifier.size(22.dp),
                    )
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    text = title,
                    fontSize = MiuixTheme.textStyles.headline1.fontSize,
                    fontWeight = FontWeight.Medium,
                    // 禁用态由整行 alpha 统一压暗，标题不再叠加 Miuix 的禁用色
                    color = scheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
