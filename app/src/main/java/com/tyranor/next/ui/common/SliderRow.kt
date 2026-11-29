package com.tyranor.next.ui.common

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.tyranor.next.theme.BookSerif
import com.tyranor.next.theme.CurrentBookPaperPalette
import com.tyranor.next.theme.LocalShelfBookLeaf
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.BlurText
import top.yukonga.miuix.kmp.basic.SliderDefaults
import kotlin.math.roundToInt

/**
 * 档次/数字滑杆行：ArrowPreference 底部内嵌 Slider，档位映射为整数索引；
 * [discrete] 控制是否开启 keyPoints 磁吸 + Step 震动反馈（枚举档位 true，连续档位 false）。
 * 右侧实时显示当前档位文本；拖拽只更新本地状态，松手（onValueChangeFinished）才回调写盘。
 * 全局引擎设置、单游戏覆盖（OverrideChoice 的 slider 档）与运行时模块整数项共用。
 */
@Composable
fun SliderRow(
    label: String,
    options: List<Pair<String, String>>,
    current: String,
    discrete: Boolean = true,
    enabled: Boolean = true,
    onSelect: (String) -> Unit,
) {
    if (options.size < 2) {
        AppNavItem(
            title = label,
            summary = options.firstOrNull()?.second ?: current,
            drawSurface = false,
            showLeadingIcon = false,
            showArrow = false,
        )
        return
    }
    val initIndex = options.indexOfFirst { it.first == current }.takeIf { it >= 0 } ?: 0
    var sliderIndex by remember(current, options) { mutableIntStateOf(initIndex) }
    val inBook = LocalShelfBookLeaf.current
    val reading = options[sliderIndex].second
    ArrowPreference(
        title = label,
        enabled = enabled,
        endActions = {
            if (inBook) {
                val style = MaterialTheme.typography.bodyMedium.copy(fontFamily = BookSerif)
                val palette = CurrentBookPaperPalette
                val color = if (enabled) palette.inkSecondary else palette.inkMuted
                val readout: @Composable (String) -> Unit = { text ->
                    Text(
                        text = text,
                        style = style,
                        color = color,
                        textAlign = TextAlign.End,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (discrete) {
                    BlurCrossfade(reading, contentAlignment = Alignment.CenterEnd, initialScale = 1f) { text ->
                        readout(text)
                    }
                } else {
                    readout(reading)
                }
            } else if (discrete) {
                // 档位滑条：值每跨一档才变（不是逐帧读数），旧档文字模糊退出、新档从模糊里清晰
                BlurText(
                    reading,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    partial = false,
                )
            } else {
                // 连续滑条读数逐帧变化：保持直接显示，避免过渡追不上手指
                Text(
                    reading,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        onClick = if (inBook) null else ({ }),
        bottomAction = {
            if (discrete) {
                Slider(
                    value = sliderIndex.toFloat(),
                    onValueChange = { sliderIndex = it.roundToInt().coerceIn(0, options.size - 1) },
                    onValueChangeFinished = { onSelect(options[sliderIndex].first) },
                    onValueChangeCancelled = { sliderIndex = initIndex },
                    enabled = enabled,
                    valueRange = 0f..(options.size - 1).toFloat(),
                    showKeyPoints = true,
                    keyPoints = (0 until options.size).map { it.toFloat() },
                    magnetThreshold = 0.25f,
                    hapticEffect = SliderDefaults.SliderHapticEffect.Step,
                )
            } else {
                Slider(
                    value = sliderIndex.toFloat(),
                    onValueChange = { sliderIndex = it.roundToInt().coerceIn(0, options.size - 1) },
                    onValueChangeFinished = { onSelect(options[sliderIndex].first) },
                    onValueChangeCancelled = { sliderIndex = initIndex },
                    enabled = enabled,
                    valueRange = 0f..(options.size - 1).toFloat(),
                )
            }
        },
    )
}
