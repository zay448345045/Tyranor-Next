package com.tyranor.next.core.privacy

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 设备凭据可用性：弱生物识别或锁屏凭据任一可用（API 30- 按两路分别判定）。
 *
 * 只读判定：不弹任何界面、不申请权限，结果只取决于设备当前设置。设置页在组合期同步调用它
 * 决定「快捷解锁」行是否出现，因此这里的耗时直接落在该页首帧上。
 */
fun isDeviceCredentialUsable(context: Context): Boolean {
    val manager = BiometricManager.from(context)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        manager.canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL,
        ) == BiometricManager.BIOMETRIC_SUCCESS
    } else {
        @Suppress("DEPRECATION") // API 28/29 只有无参版本；组合档判定在更低版本按两路拆分
        manager.canAuthenticate() == BiometricManager.BIOMETRIC_SUCCESS ||
            (context.getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager)
                ?.isDeviceSecure == true
    }
}

private val credentialAvailabilityPrewarmed = AtomicBoolean(false)

/**
 * 后台预热一次凭据可用性判定，让之后页面首帧那次同步调用走已经热起来的系统服务路径
 * （系统服务句柄解析 + 跨进程查询都在这里完成），页面里的调用方式与显示时机完全不变。
 *
 * 必须在主线程之外调用：内部与页面调用点是同一条同步查询，放到主线程只是把成本挪个位置。
 * 每进程只做一次；判定结果丢弃，不落盘、不缓存、不参与任何页面判定。
 */
fun prewarmDeviceCredentialAvailability(context: Context) {
    if (!credentialAvailabilityPrewarmed.compareAndSet(false, true)) return
    try {
        isDeviceCredentialUsable(context)
    } catch (_: RuntimeException) {
        // 预热失败不影响页面里的正式判定：页面首帧照常同步查询一次。
    }
}
