package com.tyranor.next.ui.cover

import com.tyranor.next.ui.common.DialogActionButton
import com.tyranor.next.ui.common.DialogActionRole
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.tyranor.next.R
import com.tyranor.next.core.i18n.AppLocaleController
import com.tyranor.next.theme.AppComponentShape
import com.tyranor.next.theme.SecondaryTextColor
import com.tyranor.next.ui.common.AppAlertDialog
import com.tyranor.next.ui.common.AppSearchField
import com.tyranor.next.ui.common.NoIndication
import com.tyranor.next.ui.common.motion.BlurCrossfade
import com.tyranor.next.ui.common.motion.ExpandVisibility
import com.tyranor.next.ui.common.motion.pressSquish
import com.tyranor.next.ui.common.motion.rememberLastNonNull
import com.tyranor.next.ui.common.motion.shakeOnTrigger
import com.tyranor.next.ui.common.notice.AppNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 凭据确认结论：成功保存并关闭弹窗；失败在弹窗内展示文案（文案由调用方按既有映射组装）。 */
internal sealed interface CredentialDialogOutcome {
    data object Saved : CredentialDialogOutcome
    data class Failed(val message: String) : CredentialDialogOutcome
}

/**
 * 纯映射（JVM 可测）：粘贴凭据清洗 = 首尾 trim + 一行 filterNot 去内部全部空白
 * （BK-20：含换行/空格的粘贴 token 不再原样通过校验入库）。
 */
internal fun cleanCredentialToken(token: String): String =
    token.trim().filterNot { it.isWhitespace() }

/**
 * 凭据粘贴弹窗（VNDB token 与 Bangumi 个人令牌共享，抽自原先两份近 300 行的复制实现）：
 * 弹窗结构、凭据掩码/密码键盘/autofill 身份、输入区点击反馈禁用、校验转圈与
 * errorText 错误提示保持一致；差异由调用方参数化——文案键、
 * 凭据存取与「校验 + 保存」回调。调用方约定：
 * - [confirmToken] 在 IO 线程执行，完成校验与入库；`CancellationException` 必须原样上抛。
 *   传入 token 已由 [cleanCredentialToken] 清洗（首尾 trim + 去内部全部空白，BK-20），
 *   调用方无需重复处理。
 * - [readStoredToken] / [hasStoredCredential] 在 `Dispatchers.IO` 异步加载初值与可用态，
 *   避免组合期主线程同步解密 Keystore；[clearCredential] 为本地 prefs 清除，同样经
 *   `Dispatchers.IO` 执行（内部持有 storeLock，避免与在途 Keystore 操作争持锁阻塞主线程）。
 */
@Composable
internal fun CredentialTokenDialog(
    titleRes: Int,
    instructionsRes: Int,
    missingRes: Int,
    savedRes: Int,
    authVersion: Long,
    readStoredToken: (Context) -> String,
    hasStoredCredential: (Context) -> Boolean,
    clearCredential: (Context) -> Unit,
    confirmToken: suspend (Context, String) -> CredentialDialogOutcome,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    // 凭据不落 Activity SavedState（rememberSaveable 会把原文写进系统 Bundle，可被 dumpsys 提取）
    var token by remember { mutableStateOf("") }
    var userEdited by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val stored = withContext(Dispatchers.IO) { readStoredToken(context) }
        if (!userEdited) token = stored
    }
    // 仅在弹窗首绘与授权版本变化时于 IO 线程读取 Keystore，避免组合期主线程解密或每次键入重组重复读取
    val hasStored by produceState(initialValue = false, authVersion) {
        value = withContext(Dispatchers.IO) { hasStoredCredential(context) }
    }
    var tokenVisible by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val busy = verifying || clearing
    // 校验/权限结果报错在弹窗内保留提示
    var errorText by remember { mutableStateOf<String?>(null) }
    var rejectCount by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val title = stringResource(titleRes)

    fun confirm() {
        if (busy) return
        // 点击时点读 state 最新值并清洗（BK-20）：不消费组合期快照——快照 val 可能滞后于
        // 输入（快速点击时 recomposition 尚未执行），导致旧值被校验/入库
        val cleaned = cleanCredentialToken(token)
        if (cleaned.isEmpty()) {
            // 非组合期回调的文案解析沿用两弹窗既有的 AppLocaleController.wrap 口径
            errorText = AppLocaleController.wrap(context).getString(missingRes)
            rejectCount++
            return
        }
        verifying = true
        errorText = null
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                try {
                    confirmToken(context, cleaned)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // 防御性兜底：调用方回调自身已做类型化映射，此处只接未预期异常
                    CredentialDialogOutcome.Failed(
                        AppLocaleController.wrap(context).getString(R.string.play_error_unknown),
                    )
                }
            }
            when (outcome) {
                is CredentialDialogOutcome.Saved -> {
                    AppNotice.makeText(
                        context,
                        AppLocaleController.wrap(context).getString(savedRes),
                        Toast.LENGTH_SHORT,
                        AppNotice.Kind.Success,
                    ).show()
                    onDismiss()
                }
                is CredentialDialogOutcome.Failed -> {
                    verifying = false
                    errorText = outcome.message
                    rejectCount++
                }
            }
        }
    }

    AppAlertDialog(
        // 验证/清空期间（busy）遮罩点击/返回键与取消钮一致禁用（门禁四面之一，等待语义见
        // BK-56）
        onDismissRequest = { if (!busy) onDismiss() },
        dismissEnabled = !busy,
        textScrollEnabled = true,
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(instructionsRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = SecondaryTextColor,
                )
                // 输入区内禁用全部点击/按压反馈（AGENTS.md 弹窗点击反馈统一规范）
                CompositionLocalProvider(LocalIndication provides NoIndication) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AppSearchField(
                            query = token,
                            onQueryChange = {
                                userEdited = true
                                token = it
                            },
                            onSearch = { confirm() },
                            imeAction = ImeAction.Done,
                            leadingIcon = painterResource(R.drawable.ic_cover_source),
                            iconContentDescription = title,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            // 凭据字段：掩码 + 密码键盘 + Password autofill 身份（两弹窗同约定）
                            visualTransformation = if (tokenVisible) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            keyboardType = KeyboardType.Password,
                            autofillContentType = ContentType.Password,
                            modifier = Modifier.weight(1f).shakeOnTrigger(rejectCount, amplitude = 6.dp),
                        )
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .pressSquish()
                                .clip(AppComponentShape)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { tokenVisible = !tokenVisible },
                            contentAlignment = Alignment.Center,
                        ) {
                            BlurCrossfade(targetState = tokenVisible, label = "tokenVisibilityIcon") { visible ->
                                Icon(
                                    painter = painterResource(R.drawable.ic_visibility),
                                    contentDescription = stringResource(
                                        if (visible) R.string.auth_token_hide else R.string.auth_token_show,
                                    ),
                                    tint = if (visible) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        SecondaryTextColor
                                    },
                                )
                            }
                        }
                    }
                }
                ExpandVisibility(visible = verifying, label = "credentialVerifyProgress") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(22.dp))
                    }
                }
                val currentError = errorText?.takeIf { it.isNotBlank() }
                val shownError = rememberLastNonNull(currentError)
                ExpandVisibility(visible = currentError != null, label = "credentialStatusExpand") {
                    BlurCrossfade(targetState = shownError, label = "credentialStatusText") { message ->
                        if (message != null) {
                            Text(
                                message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        },
        actions = buildList {
            // 验证和清空期间，按钮与遮罩/返回键一起禁用。
            add(DialogActionButton(stringResource(R.string.common_confirm), DialogActionRole.Primary, enabled = !busy) { confirm() })
            if (hasStored) {
                // 清空在 IO 完成后才关闭弹窗。
                add(DialogActionButton(stringResource(R.string.auth_token_clear), DialogActionRole.Danger, enabled = !busy) {
                    if (busy) return@DialogActionButton
                    clearing = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { clearCredential(context) }
                            onDismiss()
                        } finally {
                            clearing = false
                        }
                    }
                })
            }
            add(DialogActionButton(stringResource(R.string.common_cancel), DialogActionRole.Cancel, enabled = !busy, onClick = onDismiss))
        },
    )
}
