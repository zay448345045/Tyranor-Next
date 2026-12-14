package com.tyranor.next.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.tyranor.next.theme.AppComponentShape
import com.tyranor.next.theme.CurrentBookPaperPalette
import com.tyranor.next.theme.DangerFill
import com.tyranor.next.theme.DialogItemSurface
import com.tyranor.next.theme.LocalShelfBookLeaf
import com.tyranor.next.theme.OnDangerFill
import com.tyranor.next.theme.TextColor
import com.tyranor.next.theme.glassBorder
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.ExpandVisibility
import com.tyranor.next.ui.common.motion.pressSquish

internal enum class DialogActionRole { Primary, Secondary, Danger, Cancel }

/** 底部操作的声明。需要先播放窗口退场或书页翻回时，开启 [closeBeforeClick]。 */
@Immutable
internal data class DialogActionButton(
    val text: String,
    val role: DialogActionRole,
    val enabled: Boolean = true,
    val closeBeforeClick: Boolean = role == DialogActionRole.Cancel,
    val modifier: Modifier = Modifier,
    val animateLabel: Boolean = false,
    @param:DrawableRes val leadingIcon: Int? = null,
    // null 表示常驻操作，显式传入布尔值时使用展开/收起过渡。
    val visible: Boolean? = null,
    val secondaryColor: Color? = null,
    // 在退场前复查实时状态，避免异步操作开始后、重组前仍能关闭。
    val enabledNow: (() -> Boolean)? = null,
    val onClick: () -> Unit,
)

// Column 先测标题和操作区，再把剩余高度分给正文或取景区。
internal fun Modifier.limitDialogActionsHeight(): Modifier = layout { measurable, constraints ->
    val bounds = if (constraints.hasBoundedHeight) {
        constraints.copy(maxHeight = (constraints.maxHeight / 2).coerceAtLeast(constraints.minHeight))
    } else constraints
    val child = measurable.measure(bounds)
    layout(child.width, child.height) { child.placeRelative(0, 0) }
}

/** 保留非取消动作的语义顺序，取消类按钮统一放到末尾。 */
@Composable
internal fun DialogActionButtons(
    actions: List<DialogActionButton>,
    modifier: Modifier = Modifier,
    exit: DialogExitController? = null,
) {
    if (actions.isEmpty()) return
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (action in actions.sortedBy { it.role == DialogActionRole.Cancel }) {
            if (action.visible == null) {
                DialogActionButton(action = action, exit = exit)
            } else {
                ExpandVisibility(visible = action.visible) {
                    DialogActionButton(action = action, exit = exit)
                }
            }
        }
    }
}

@Composable
internal fun DialogActionButton(
    action: DialogActionButton,
    modifier: Modifier = Modifier,
    exit: DialogExitController? = null,
) {
    val paper = if (LocalShelfBookLeaf.current) CurrentBookPaperPalette else null
    val accent = MaterialTheme.colorScheme.primary
    val neutralText = paper?.ink ?: TextColor
    val neutralSurface = paper?.washSubtle ?: DialogItemSurface
    val (container, content) = when (action.role) {
        DialogActionRole.Primary -> accent to (paper?.paperSurface ?: Color.White)
        DialogActionRole.Secondary -> (action.secondaryColor ?: accent).copy(alpha = 0.14f) to
            (action.secondaryColor ?: paper?.ink ?: accent)
        DialogActionRole.Danger -> DangerFill to OnDangerFill
        DialogActionRole.Cancel -> neutralSurface to neutralText
    }
    val enabledProgress = rememberControlEnabledProgress(action.enabled).value
    val backgroundColor = lerp(neutralSurface, container, enabledProgress)
    val labelColor = lerp(paper?.inkMuted ?: neutralText.copy(alpha = 0.38f), content, enabledProgress)
    val shape = AppComponentShape
    Box(
        modifier = modifier.then(action.modifier)
            .fillMaxWidth()
            .heightIn(min = 46.dp)
            .pressSquish(enabled = action.enabled, refuse = true)
            .clip(shape)
            .background(backgroundColor)
            .then(if (paper == null) Modifier.glassBorder(shape) else Modifier)
            .clickable(
                enabled = action.enabled,
                role = Role.Button,
                interactionSource = null,
                indication = null,
                onClick = {
                    if (action.enabledNow?.invoke() == false) return@clickable
                    if (action.closeBeforeClick && exit != null) exit.closeThen(action.onClick)
                    else action.onClick()
                },
            )
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        val label: @Composable (String) -> Unit = { text ->
            Text(text, color = labelColor, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            action.leadingIcon?.let { icon ->
                Icon(painterResource(icon), contentDescription = null, tint = labelColor, modifier = Modifier.size(16.dp))
            }
            if (action.animateLabel) {
                BlurCrossfade(action.text, contentAlignment = Alignment.Center) { label(it) }
            } else {
                label(action.text)
            }
        }
    }
}
