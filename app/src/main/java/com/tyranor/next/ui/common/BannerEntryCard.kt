package com.tyranor.next.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tyranor.next.theme.AppComponentCornerRadius
import com.tyranor.next.theme.glassBorder
import com.tyranor.next.ui.common.motion.BlurText
import com.tyranor.next.ui.common.motion.MotionTokens
import com.tyranor.next.ui.common.motion.pressSquishGroup
import com.tyranor.next.ui.common.motion.withRowPressSquish
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 横幅入口卡：左上主题色色块图标与大标题、其下状态文案（如发现模块数量）与摘要，
 * 右下为同一图标的低透明度放大装饰，出血部分由卡片圆角裁切（不参与布局测量）。
 * 常态字体下整卡高度处于整卡按压上限内（按压整卡收拢）；大字号超限时由行级形变兜底。
 *
 * 工具页置顶的「模块管理」（引擎模块管理入口）使用本组件；普通工具条目使用 [FeatureEntryCard]。
 * 调用方需处于 [com.tyranor.next.theme.MiuixSettingsTheme]（或其上级主题）内。
 */
@Composable
internal fun BannerEntryCard(
    title: String,
    summary: String,
    statusText: String,
    @DrawableRes iconRes: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val scheme = MiuixTheme.colorScheme
    // 可用态变化时整块内容与装饰图标柔和过渡，不瞬变
    val contentAlpha by animateFloatAsState(
        targetValue = if (enabled) 1f else 0.4f,
        animationSpec = if (enabled) MotionTokens.fadeIn() else MotionTokens.fadeOut(),
        label = "bannerEntryContent",
    )
    val ghostAlpha by animateFloatAsState(
        targetValue = if (enabled) 0.07f else 0.04f,
        animationSpec = if (enabled) MotionTokens.fadeIn() else MotionTokens.fadeOut(),
        label = "bannerEntryGhost",
    )
    MiuixCard(
        modifier = modifier.pressSquishGroup(enabled = enabled).fillMaxWidth().glassBorder(),
        cornerRadius = AppComponentCornerRadius,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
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
            // 装饰图标：放大后从右下角出血，由卡片圆角裁切；
            // 用 matchParentSize 包裹，使其既不参与卡片测量，也不受卡片尺寸约束压缩
            Box(Modifier.matchParentSize()) {
                Image(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    colorFilter = ColorFilter.tint(scheme.primary),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .offset(x = 20.dp, y = 20.dp)
                        .requiredSize(124.dp)
                        .rotate(-12f)
                        .alpha(ghostAlpha),
                )
            }
            Column(
                modifier = Modifier
                    // 整卡高度超过整卡按压阈值（大字号）时，行级形变兜底保持按压反馈
                    .withRowPressSquish(enabled = enabled)
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .alpha(contentAlpha),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            // 图标块为卡内子元素：圆角跟「应用圆角调整」，但封顶约块边长的三分之一，
                            // 避免圆角调到最大（50dp）时把 36dp 方块裁成圆形（同关于应用页图标先例）
                            .clip(RoundedCornerShape(minOf(AppComponentCornerRadius, 12.dp)))
                            .background(scheme.primary.copy(alpha = 0.12f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Image(
                            painter = painterResource(iconRes),
                            contentDescription = null,
                            colorFilter = ColorFilter.tint(scheme.primary),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = scheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(4.dp))
                // 状态文案（数量等）：数值变化时只替换变化的数字片段
                BlurText(
                    text = statusText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(top = 2.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
