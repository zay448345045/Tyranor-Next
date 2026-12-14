package com.tyranor.next

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.tyranor.next.core.settings.AppSettingsStore
import com.tyranor.next.core.settings.OnboardingWriteResult
import com.tyranor.next.ui.onboarding.CoachOverlayVisibility
import com.tyranor.next.ui.onboarding.OnboardingCoachOverlay
import com.tyranor.next.ui.onboarding.StartupPermissions
import com.tyranor.next.ui.common.CoachAnchor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.geometry.Rect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.tyranor.next.core.engine.plugin.EnginePluginBootstrap
import com.tyranor.next.ui.common.ProvideAppLocale
import com.tyranor.next.ui.common.page.HostBackGuard
import com.tyranor.next.ui.common.page.LocalPageNavigator
import com.tyranor.next.ui.common.page.PageNavigator
import com.tyranor.next.ui.common.page.PageStackHost
import com.tyranor.next.ui.common.page.PageStackHostState
import com.tyranor.next.ui.common.page.blockCoveredPageFocus
import com.tyranor.next.ui.common.page.rememberPageStackHost
import com.tyranor.next.ui.main.leaveMainScreen
import com.tyranor.next.theme.AppThemeColors
import com.tyranor.next.ui.common.PageTransitionBackground
import com.tyranor.next.core.privacy.AppLockController
import com.tyranor.next.ui.common.motion.skipDrawWhenHidden
import com.tyranor.next.ui.common.collectSettingAsState
import com.tyranor.next.ui.common.effectiveNavStyle
import com.tyranor.next.ui.common.glass.GlassShaderSupport
import com.tyranor.next.ui.common.isSideRailLayout
import com.tyranor.next.ui.common.motion.LocalPageDepth
import com.tyranor.next.ui.common.motion.ProvideMotionEnvironment
import com.tyranor.next.ui.common.motion.ProvideSceneVisibility
import com.tyranor.next.ui.common.motion.ScreenRotationSync
import com.tyranor.next.ui.common.motion.SystemThemeSync
import com.tyranor.next.ui.common.motion.rememberPageDepth
import com.tyranor.next.theme.TyranorNextTheme
import com.tyranor.next.ui.common.observeSaveSyncFeedback
import com.tyranor.next.ui.common.privacy.FlagSecureEffect
import com.tyranor.next.ui.common.privacy.PrivacyLockGate
import com.tyranor.next.ui.common.privacy.blockAppInteractionKeys

private fun coachPageOf(index: Int): Int = when (index) {
  in CoachAnchor.GAME_FOLDER..CoachAnchor.GAME_SCAN -> 1
  CoachAnchor.ENGINE -> 2
  CoachAnchor.TOOLS -> 3
  else -> 4
}

// FragmentActivity（ComponentActivity 的子类）：应用锁 BiometricPrompt 要求宿主提供 FragmentManager
class MainActivity : FragmentActivity() {
  private lateinit var systemThemeSync: SystemThemeSync
  private lateinit var screenRotationSync: ScreenRotationSync

  /**
   * 同窗口二级页的「从多任务 / 桌面切回后立刻返回」守卫：栈非空时，从外部恢复前台后要把返回暂缓到
   * 拉起动画结束（`onEnterAnimationComplete`）再提交，否则 420ms 的侧推会在窗口还没真正可见时播完（见 [HostBackGuard]）。
   */
  private val pageBackGuard = HostBackGuard()

  override fun onConfigurationChanged(newConfig: Configuration) {
    // 先截下旧主题 / 旧画面（平板横竖屏转动过渡），再让 Compose 接收新配置。
    systemThemeSync.onConfigurationChanged(newConfig)
    screenRotationSync.onConfigurationChanged(newConfig)
    super.onConfigurationChanged(newConfig)
  }

  override fun onResume() {
    super.onResume()
    pageBackGuard.onResume()
  }

  override fun onPause() {
    pageBackGuard.onPause()
    super.onPause()
  }

  override fun onEnterAnimationComplete() {
    super.onEnterAnimationComplete()
    // 拉起动画结束：把期间记下的那次返回放行（同 AppScreenActivity 的守卫）
    pageBackGuard.onEnterAnimationComplete()
  }

  /** 本窗口自己拉起了别的页面（未迁移页面的 Activity 路径）：之后的 onResume 是正常返回，不是桌面拉起。 */
  @Suppress("OVERRIDE_DEPRECATION")
  override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
    pageBackGuard.onChildLaunchRequested()
    try {
      super.startActivityForResult(intent, requestCode, options)
    } catch (failure: RuntimeException) {
      pageBackGuard.onChildLaunchFailed()
      throw failure
    }
  }

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    observeSaveSyncFeedback()
    systemThemeSync = SystemThemeSync(this)
    screenRotationSync = ScreenRotationSync(this)

    // 首页样式同样在首帧前加载：应用锁的「跳过绘制」判定要知道当前是否 Web 首页
    // （WebView 靠原生绘制回调输出，不能被 skipDrawWhenHidden 罩住）
    AppSettingsStore.initHomeStyle(this)
    // 导航位置和样式共同决定首帧布局，组合前读取用户保存的值。
    AppSettingsStore.initSideRail(this)
    AppSettingsStore.initNavStyle(this)

    enableEdgeToEdge(
      statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
      navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
    )

    // 状态栏/导航栏透明沉浸由 enableEdgeToEdge(transparent) 处理，无需再设置已弃用的 window.statusBarColor

    setContent {
      val windowConfiguration = LocalConfiguration.current
      // 防止截图 / 应用锁生效期间强制 FLAG_SECURE（窗口级，挂在主题包裹之外）
      FlagSecureEffect(this)
      ProvideAppLocale {
        TyranorNextTheme {
          // 系统栏图标跟随实际背景：深色模式/深色底图用浅色图标（SystemBarStyle.dark）
          val activity = this@MainActivity
          val dark = AppThemeColors.isDark || AppThemeColors.hasDarkBackdrop
          // AndroidX 会在窗口配置变化时重新应用首次设置的样式，再按当前主题更新系统栏。
          DisposableEffect(dark, windowConfiguration) {
            if (dark) {
              activity.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
              )
            } else {
              activity.enableEdgeToEdge(
                statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
                navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
              )
            }
            onDispose { }
          }
          ProvideMotionEnvironment {
            // 应用锁生效时**整块页面（含根背景 / 粒子）**都不参与绘制：锁门自带完整背景，
            // 下层继续画只会让粒子 / 背景图多一份 30fps 重绘。
            // Web 首页例外：WebView 靠原生绘制回调输出，不能被 skipDrawWhenHidden 罩住
            // （见 PageVisibility.kt），启用 Web 首页时保留整块绘制（被二级页盖住时也一样）。
            val locked by AppLockController.lockedState.collectSettingAsState()
            val homeStyle by AppSettingsStore.homeStyleState.collectSettingAsState()
            val homePageEnabled by AppSettingsStore.homePageEnabledState.collectSettingAsState()
            val webHome = homeStyle == AppSettingsStore.HOME_STYLE_WEB && homePageEnabled
            val pageDrawable = !locked || webHome
            // 同窗口二级页栈：基座（主界面）在下，迁移过的二级页按栈序叠在上面
            val pages = rememberPageStackHost()
            // 二级页跳转入口：白名单内的页面在当前窗口内推入，其余页面回退到今天的 Activity 路径
            val navigator = remember(pages) { PageNavigator(this@MainActivity, pages::push) }
            CompositionLocalProvider(LocalPageNavigator provides navigator) {
              // 主题揭开：窗口根部（ProvideMotionEnvironment）只负责触摸圆心与系统换肤的整窗揭开；
              // 手动换肤的旧画面 / 缩放 / 光环由 PageStackHost 按层绘制（基座与每个二级页各一份），
              // 切完设置立刻返回时随离开的页面一起变换，基座只收回自己的景深。
              PageStackHost(
                state = pages,
                backGuard = pageBackGuard,
                locked = locked,
                onLeaveBase = activity::leaveMainScreen,
                modifier = Modifier.fillMaxSize(),
              ) {
                BasePage(pages, locked, pageDrawable, webHome)
              }
              // 应用锁解锁门：进程内覆盖层（性质同弹窗，不设顶栏），盖在整栈之上
              PrivacyLockGate()
            }
          }
        }
      }
    }
  }


  /**
   * 基座层：主界面（今天的 [AppEntry]）连同背景、压暗与底栏一起随侧推移动，并被一份独立的生命周期宿主包住——
   * 推入二级页时它先降到 STARTED（等价 ON_PAUSE），侧推结束后降到 CREATED（等价 ON_STOP），返回时恢复 RESUMED。
   * `collectSettingAsState()`、`PageDepth` 的观察者、`MainScreen` 的前台刷新与首页 WebView 都跟随这份生命周期，
   * 行为与「它被另一个窗口盖住」时一致。
   */
  @Composable
  private fun BasePage(
    pages: PageStackHostState,
    locked: Boolean,
    pageDrawable: Boolean,
    webHome: Boolean,
  ) {
    // 「这块页面真的画在屏幕上」的判据：被同窗口二级页盖住时不再绘制。
    // Web 首页保留绘制回调。应用锁可以即时解除，基座未被二级页覆盖时保留控件的动效时钟。
    val pageDrawableNow by rememberUpdatedState(pageDrawable)
    val webHomeNow by rememberUpdatedState(webHome)
    val baseDrawing by remember(pages) { derivedStateOf { pages.baseDrawing } }
    val baseCovered by remember(pages) { derivedStateOf { pages.baseCovered } }
    val drawVisible = remember(pages) { { pageDrawableNow && (baseDrawing || webHomeNow) } }
    val sceneVisible = remember(pages) { { baseDrawing } }
    val navStyle = effectiveNavStyle()
    val samplesRetroBackground = AppThemeColors.isGlass && when (navStyle) {
      AppSettingsStore.NAV_STYLE_LIQUID_GLASS_ENHANCED ->
        !isSideRailLayout() && GlassShaderSupport.isRuntimeShaderUsable
      AppSettingsStore.NAV_STYLE_FLOATING_BUTTON -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
      else -> false
    }
    val retroGlassBackdrop = if (samplesRetroBackground) rememberLayerBackdrop() else null
    CompositionLocalProvider(LocalLifecycleOwner provides pages.baseHost) {
      val depth = rememberPageDepth()
      CompositionLocalProvider(LocalPageDepth provides depth) {
        ProvideSceneVisibility(sceneVisible) {
          PageTransitionBackground(
            depth = depth,
            modifier = Modifier.fillMaxSize().skipDrawWhenHidden(drawVisible),
            retroGlassBackgroundModifier = if (retroGlassBackdrop != null) {
              Modifier.layerBackdrop(retroGlassBackdrop)
            } else {
              Modifier
            },
          ) {
            Box(
              Modifier
                .fillMaxSize()
                // 锁定时 / 被二级页盖住时页面内容退出无障碍树（门自身语义保留）
                .then(if (locked || baseCovered || pages.sliding) Modifier.clearAndSetSemantics { } else Modifier)
                // 外接键盘 / 手柄：无障碍屏蔽只挡语义，已聚焦的控件仍能被 Enter 激活；
                // 锁定时拦下会操作页面的按键（Back 放行给锁门，音量 / 媒体等系统键放行）
                .blockCoveredPageFocus(locked || baseCovered || pages.sliding)
                .blockAppInteractionKeys(locked || baseCovered)
            ) {
              AppEntry(locked, retroGlassBackdrop)
            }
          }
        }
      }
    }
  }

  @Composable
  private fun AppEntry(locked: Boolean, retroGlassBackdrop: LayerBackdrop?) {
    LaunchedEffect(Unit) {
      // 启动初始化后准备插件；失败时由独立快照保护首次安装判定不被基础设施数据改变。
      Thread {
        EnginePluginBootstrap.provisionIfNeeded(applicationContext)
      }.apply { isDaemon = true }.start()
    }
    var completed by remember { mutableStateOf(AppSettingsStore.isOnboardingCompleted(this)) }
    var coachStep by rememberSaveable { mutableIntStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by rememberSaveable { mutableStateOf(false) }
    var saveRequest by rememberSaveable { mutableIntStateOf(0) }
    var coachAnchors by remember { mutableStateOf<Map<Int, Rect>>(emptyMap()) }
    val safeCoachStep = coachStep.coerceIn(CoachAnchor.GAME_FOLDER, CoachAnchor.APP_SETTINGS)
    val coachPage = coachPageOf(safeCoachStep)
    LaunchedEffect(saveRequest) {
      if (saveRequest == 0) return@LaunchedEffect
      saving = true
      saveFailed = false
      val saved = withContext(Dispatchers.IO) {
        AppSettingsStore.setOnboardingCompleted(applicationContext)
      }
      saving = false
      saveRequest = 0
      if (saved == OnboardingWriteResult.SAVED) {
        completed = true
      } else {
        saveFailed = true
      }
    }
    LaunchedEffect(coachPage) {
      // 主界面常驻组合会保留隐藏页；切页时丢弃旧页坐标，避免把屏外矩形用于新页面。
      coachAnchors = coachAnchors.filterKeys { coachPageOf(it) == coachPage }
    }
    val reportCoachAnchor: (Int, Rect) -> Unit = { index, rect ->
      if (coachPageOf(index) == coachPage) {
        coachAnchors = if (rect.isEmpty) {
          coachAnchors - index
        } else if (coachAnchors[index] != rect) {
          coachAnchors + (index to rect)
        } else {
          coachAnchors
        }
      }
    }

    val onboardingVisible = AppSettingsStore.ONBOARDING_FEATURE_ENABLED && !completed
    Box(Modifier.fillMaxSize()) {
      MainNavigation(
        coachPage = if (onboardingVisible) coachPage else null,
        onCoachAnchorChanged = if (onboardingVisible) reportCoachAnchor else { _, _ -> },
        retroGlassBackdrop = retroGlassBackdrop,
      )
      CoachOverlayVisibility(visible = onboardingVisible) {
        OnboardingCoachOverlay(
          step = safeCoachStep,
          saving = saving,
          saveFailed = saveFailed,
          targetBounds = coachAnchors[safeCoachStep],
          onNext = {
            if (safeCoachStep == CoachAnchor.APP_SETTINGS) {
              if (!saving) saveRequest += 1
            } else {
              coachStep = (safeCoachStep + 1).coerceAtMost(CoachAnchor.APP_SETTINGS)
            }
          },
          onBack = {
            if (!saving) coachStep = (safeCoachStep - 1).coerceAtLeast(CoachAnchor.GAME_FOLDER)
          },
          onSkip = {
            if (!saving) saveRequest += 1
          },
        )
      }
    }
    StartupPermissions(locked = locked, deferPrompts = onboardingVisible)
  }
}
