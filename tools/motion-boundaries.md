# 动效边界离线检查

在仓库根运行以下命令。只需 Python 3.9+ 标准库，无需 Android SDK、Gradle、设备或网络。Android CI 的 `regression-checks` 在 checkout 后执行相同检查。

```sh
python3 -B tools/test_motion_boundaries.py
python3 -B tools/check-motion-boundaries.py
```

脚本检查当前工作树，不依赖 Git 基线；失败会报告仓库相对路径、行号和原因，退出码为 1。可用 `--root <checkout>` 检查另一份工作树。

| 边界 | 拦截 | 允许 |
| --- | --- | --- |
| 列表条目 | 直接调用 `animateItem` / `animateItemPlacement`；在同一组参数里手配 `fadeInSpec`、`placementSpec`、`fadeOutSpec`；直接拿 `ListItemPlacement.Layout.spec` / `Reflow.spec` | `listItemMotion()`、`listItemMotion(ListItemPlacement.Reflow)`、传 `enabled`、在两种公开变体中选择、叠加具名入场效果 |
| 业务页面 | 直接构造 `Animatable`、`animate*AsState`、`rememberInfiniteTransition`、`tween`、`spring`、进退场原语，直接调用 `MotionTokens` / `MotionSprings` 的规格函数，或使用隐含默认动画的 `AnimatedContent` / `AnimatedVisibility` / `Crossfade` | 调用具名效果、传状态/动作；现有归档 `AnimatedContent` 仅在显式使用已登记的 `archivePaneTransition` 时允许。普通布局、绘制、滚动 API 和单纯的类型/import 不会因名称里有 animate 而报错 |
| 无限循环动效 | `ui/common/motion/FeedbackMotion.kt` 以外（含已登记的动效 owner、`theme/`、`core/` 等非 `ui/` 源码）出现 `rememberInfiniteTransition` / `infiniteRepeatable`；`FeedbackMotion.kt` 不读 `LocalSceneVisible`，或 `breathing` / `shimmerSweep` 不经 `rememberPausableCycle` | `breathing` / `shimmerSweep` 两个具名入口：隐藏常驻页里不请求帧（见 `docs/standards/ui-motion.md`「常驻分页里的无限动效随显隐挂起」）。业务页面文件里的违规仍只由上一行报一次 |
| 隐藏时不画的常驻宿主 | 调用了 `skipDrawWhenHidden`，但同一文件里没有调用 `ProvideSceneVisibility`。检查解析导入别名和全限定名，语义配对仍由评审核对 | 宿主把**同一个**判据实例同时传给两者：`MainTabPageHost`、`EnginePageHost`、`AppScreenScaffold`、`PageStackHost`、`MainActivity`、`ShelfBookTabSwitchStack`。Web 首页保留原生绘制回调。应用锁解除时页面可立即出现，锁门独立门控绘制，避免改变控件动效恢复的首帧 |

列表规则覆盖 `app/src/main/{java,kotlin}/**/*.kt`，包括已登记的效果实现；由 `ui/common/motion/ListItemMotion.kt` 独占原始条目动画和变体配置。业务页面规则覆盖这两个源码根中 `com/tyranor/next/ui/` 下的 Kotlin 文件及 `MainActivity.kt`。动效实现文件在脚本的 `OWNERS` 中按完整相对路径登记；放进 `common/motion`、文件起名叫 `*Motion.kt` 都不会自动放行。

维护时先找已有 owner。例如归档沿用的 220ms 淡入淡出归 `archivePaneTransition`，引擎的存储环归 `rememberStorageSweep`。若确实需要独立实现，登记实现文件，不登记调用它的业务页面。仍留在宿主的调用由 `EXISTING` 按**文件、函数、底层符号、最多次数**放行：目前只有 `MainScreen` 内一次 `updateTransition`，用于驱动并共享切页时钟。迁走时应删除该条目；引导退场已由 `CoachOverlayVisibility` 接管，因此 `MainActivity` 没有豁免。

保护的导航实现按文件完整路径排除。`MainScreen.kt` 中仅 `DefaultBottomNavigationBar` 的函数体排除，同文件后面的新增函数仍受检。这个门禁并不验证保护区内容是否被修改。

**局限：**这是源码规则，不是 Kotlin 编译器或类型检查器。它跳过注释和字面量，识别常见标识符、跨行调用、显式 import、别名、包前缀与常用星号 import。列表三参数按实参名组合识别，不推断接收者类型。它不跟踪变量、函数引用、反射、字符串模板中的代码、任意自制的逐帧循环，或其他框架的动画。隐藏不画与 `ProvideSceneVisibility` 只按「同一文件里两个调用都在」成对检查，判据是否**同一个实例**、`remember` 的 key 是否覆盖了捕获的会换身份的对象，仍需评审核对。Java、XML、引擎模块、其他 source set、运行时行为和实际帧率均不在覆盖范围内。已有调用的次数限制也不能证明其参数和实际表现不变，这些仍需审查或运行验证。
