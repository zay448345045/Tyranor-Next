package com.tyranor.next.ui.common.page

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import com.tyranor.next.ui.settings.AboutAppActivity
import com.tyranor.next.ui.settings.AboutAppScreen
import com.tyranor.next.ui.settings.AppSettingsActivity
import com.tyranor.next.ui.settings.AppSettingsScreen

/**
 * 二级页面标识：既是同窗口二级页栈里的一层，也是它作为独立 Activity 启动时的那一页。
 *
 * 每个页面只有**一处**正文实现（[AppPageContent]）与**一处** Intent 生成（[createIntent]）：
 * 同窗口路径直接组合正文；`*Activity` 外壳只做「解析 Intent → 这一页」，供外部入口、调试启动与
 * 未迁移页面的回退路径继续使用。
 */
sealed interface AppPage {
    /** 「关于应用」：应用图标、版本号与项目地址 / 致谢 / 免责声明条目。 */
    data object About : AppPage

    /** 「应用设置」：语言、色调、外观主题、圆角、自定义背景图、导航栏样式等全局设置。 */
    data object AppSettings : AppPage
}

/** 页面正文的唯一实现点：同窗口宿主与 Activity 外壳都从这里取正文。 */
@Composable
fun AppPageContent(page: AppPage) {
    when (page) {
        AppPage.About -> AboutAppScreen()
        AppPage.AppSettings -> AppSettingsScreen()
    }
}

/** 该页面对应的 Activity 启动 Intent；只在外壳与回退路径（不在同窗口白名单 / 没有同窗口宿主）使用。 */
internal fun AppPage.createIntent(context: Context): Intent = when (this) {
    AppPage.About -> AboutAppActivity.createIntent(context)
    AppPage.AppSettings -> AppSettingsActivity.createIntent(context)
}

/** 栈保存到 `rememberSaveable` 用的稳定键：与页面一一对应，改名等同一次栈迁移。 */
internal fun AppPage.stableKey(): String = when (this) {
    AppPage.About -> "about"
    AppPage.AppSettings -> "app_settings"
}

/** [stableKey] 的反向映射；未知键（旧版本写过、已被删除的页面）返回 null，由宿主跳过。 */
internal fun appPageFromKey(key: String): AppPage? = when (key) {
    "about" -> AppPage.About
    "app_settings" -> AppPage.AppSettings
    else -> null
}
