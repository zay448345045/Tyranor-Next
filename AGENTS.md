# Repository Guidelines

本文档是 AI Agent 在本项目内开发时必须遵循的统一规范。新增或修改代码前请先阅读，与既有实现保持一致。

除仅依据现有规范进行审核外，开展 AI 辅助工作前必须按[文档工作流 Skills](#文档工作流-skillsdocsskills)加载三个仓库版 Skill。

> 领域术语：项目核心概念（引擎/游戏库/设置/封面/存档/界面规范等）的权威定义见 `CONTEXT.md`（仓库根目录）。开发与代码评审时若涉及上述领域词汇，以 `CONTEXT.md` 中的术语与 `_Avoid_` 意见为准，避免引入异名同义的新词。

## 仓库导航与工作范围

- [ARCHITECTURE.md](ARCHITECTURE.md)：模块、进程、数据流、资源构建与已知架构偏差。
- [SPEC.md](SPEC.md)：当前功能行为、兼容边界与回归验收项；设计方案不等于已实现功能。
- [CONTRIBUTING.md](CONTRIBUTING.md)：Issue 与 PR 流程；[README.md](README.md) 为用户入口。
- `app/src/main/java/com/tyranor/next/{core,ui,theme}`：业务能力、Compose 页面与主题；`app/schemas/` 保存 Room schema。
- `engine/src/main/{java,cpp,assets,jniLibs,nativeplugins}`：宿主、JNI 桥、脚本及预编译运行库；`engine/rust/` 为 XP3 Rust 源码。
- 两模块的 `src/test/` 放 JVM 回归；`engine/src/test/js/` 放 Web 桥测试；`app/src/androidTest/` 和 `app/src/releaseProbe/` 放设备测试。
- `buildSrc/` 管理图形资源生成与校验，`tools/` 放本地工具，`.github/workflows/` 定义 CI；`docs/`、`.archify/` 保存专题说明与图表。
- [docs/README.md](docs/README.md)：`docs/` 下的专题文档索引。

开始修改前检查 `git status --short`，保留已有工作；先读相关实现与调用方，再做最小必要修改。优先复用已有门面、错误类型和公共组件，遵循 KISS、YAGNI、DRY 与 SOLID，避免顺手重排无关代码。

## 编码、命名与文档

- 文件使用 UTF-8 无 BOM；Kotlin 遵循 `kotlin.code.style=official`，新增 Kotlin 代码通常使用四个空格缩进，已有文件保持局部风格，Gradle 配置也沿用所在文件格式。
- 类型与 Composable 用 `PascalCase`，函数/属性用 `camelCase`，常量用 `UPPER_SNAKE_CASE`，包名小写；测试命名 `<Subject>Test.kt` / `.java`。
- 用户可见文案同步维护两模块各自的 `values/`、`values-ja/`、`values-en/strings.xml`。运行 `python tools/check-hardcoded-ui-strings.py`；它不覆盖 Java 与注入 JS 的全部文案，后者须人工复核。
- 当前未配置 ktlint、detekt 或覆盖率百分比门槛，不要宣称这些检查已通过；Android lint 与专项回归按改动范围执行。
- 功能变更同步更新规格与 README，架构边界变化更新架构说明，术语变化更新 `CONTEXT.md`；维护 `CHANGELOG.md`，若存在 `README_EN.md` 也同步更新。
- 不要提交签名密钥、认证数据或商业游戏资产。

## Commit 与 Pull Request

历史采用 `feat:`、`fix:`、`refactor(scope):`、`docs:`、`build:` 等类型前缀，描述语言并不统一；本次起新提交统一使用中文描述，类型前缀保持小写英文，例如 `docs: 澄清引擎启动边界`。每个提交聚焦一类修改。

PR 说明问题、最终行为、影响的引擎/页面、验证命令及结果，并关联对应 Issue（如 `Fixes #123`）。UI 改动附前后截图及相关手机/平板、深浅色场景；原生引擎改动附设备、系统、运行库身份与真实样本证据。明确未执行的检查，不把编译、合成夹具或静态哈希验证当作游戏兼容性验收。

## 测试与审核

使用 Android CLI 做设备审查前，先发现并阅读其中适用的审查技能；工具或技能不可用时记录缺失条件，继续可执行的本地审查，不编造已安装或已通过的结果。需要指定 SDK 时，将实际路径传给 `--sdk`。

必须强制性多个相互独立的 Agent 或 子Agent 从不同角度重新检查代码，例如：
代码逻辑审核：检查实现逻辑、状态流转、边界条件以及潜在逻辑错误。
架构审核：检查模块职责、依赖关系、代码耦合以及是否破坏现有架构。
代码健壮性审核：检查异常处理、空值、资源释放、线程安全、生命周期以及极端输入。
回归风险审核：分析修改是否可能影响现有功能、其他引擎或既有调用链。
代码规范审核：检查代码风格、命名、重复代码、无效代码以及是否符合 AGENTS.md 和项目现有规范。

JVM 回归使用 JUnit 4，位于 app/engine 各自的 `src/test/`；覆盖扫描、设置解析、存档、输入、宿主生命周期与图形策略。测试聚焦行为和边界，不镜像实现，也不为纯文档修改新增业务测试。真机用例与 release R8 probe 的构建、安装和能力边界分别见 [androidTest](app/src/androidTest/README.md) 与 [releaseProbe](app/src/releaseProbe/README.md)；普通 Android CI 未自动运行设备验收。

设备测试 JNI probe 的构建脚本按 Windows/Linux/macOS 选择 NDK host 与编译器文件名。本机须安装[构建章节](#构建)指定的 NDK。WebDAV 专用设备验收与不加载原生库的旧版系统验证边界见 [WebDAV 设备记录](docs/WebDAV-device-acceptance.md)，不得把框架测试当作游戏运行库验收。

Room schema 变更须提交 `app/schemas/` 并添加显式 `Migration`；仅既有 v1→v2 与降级恢复保留破坏性重建策略，不扩大例外。

## 构建

- 使用仓库 Gradle Wrapper 9.9.3 和 AGP 9.5.3。CI 使用 JDK 17。App 和 Engine 共用平台 `android-37.2`、Build Tools 37.0.0、NDK `30.0.16248370` 与 CMake `4.1.2`。通过未跟踪的 `local.properties`（`sdk.dir=...`）或 `ANDROID_HOME` 指定 SDK。`minSdk=26`、`targetSdk=36`，项目自编原生库仅 arm64-v8a。固定使用 NDK r28 的原生流程见[构建配置明细](docs/standards/build-and-release.md#android-sdk-与原生工具链)。

| 命令（仓库根目录） | 用途 |
| --- | --- |
| `./gradlew assembleDebug --no-daemon` | 构建 Debug APK，输出到 `app/build/outputs/apk/debug/` |
| `./gradlew testDebugUnitTest --no-daemon` | 执行 app 与 engine 的 JVM 回归 |
| `./gradlew :app:lintDebug :engine:lintDebug --no-daemon` | 执行两模块 Android lint |
| `python tools/check-hardcoded-ui-strings.py` | 离线检查三语言字符串键与 Kotlin CJK 字面量 |
| `python tools/check-motion-boundaries.py` | 检查业务页面是否绕开具名动效入口 |
| `python tools/check-shelf-book-boundaries.py` | 检查「翻开的书」书页边界与禁止全局跳转约束 |
| `python tools/check-dialog-actions.py` | 检查应用弹窗按钮区是否使用统一按钮声明 |
| `./gradlew -p buildSrc graphicsResourcesRegression --no-daemon` | 验证图形资源归属与校验逻辑 |
| `./gradlew :engine:jsHarness --no-daemon` | 用本地 Node.js 验证 Web v2 桥；也接入 `:engine:check`（本地/人工门禁） |
| `./gradlew :engine:jsSaveIdentityHarness --no-daemon` | 用本地 Node.js 验证 MV v1/v2 存档身份判定；也接入 `:engine:check`（本地/人工门禁，与 `jsHarness` 同受 `-PskipJsHarness` 控制） |
| `./gradlew :engine:jsSteamCompatHarness --no-daemon` | 用本地 Node.js 验证可选的 Steam 客户端兼容层（greenworks 替身、require 别名、Boot 阶段门控与 load 恢复点）；也接入 `:engine:check`（同受 `-PskipJsHarness` 控制） |
| `./gradlew :engine:jsMzRuntimeHarness --no-daemon` | 用本地 Node.js 验证 MZ v2 会话的注入链与运行时补丁（Effekseer 闸门、`_stretchHeight`、存档桥、纹理降采样）；也接入 `:engine:check`（同受 `-PskipJsHarness` 控制） |
| `cargo test --manifest-path engine/rust/Cargo.toml --locked` | 修改 XP3 Rust 时运行宿主测试（本地/人工门禁） |
| `./gradlew :app:printAppVersion --no-daemon` | 输出版本名与自动推导的 versionCode |

`:engine:jsHarness`、`:engine:jsSaveIdentityHarness`、`:engine:jsSteamCompatHarness`、`:engine:jsMzRuntimeHarness` 与 `cargo test` 目前是本地/人工门禁，Android CI 不自动执行；PR 必须记录实际执行结果（未执行时说明原因），不得用 JVM 回归或构建成功替代。

Windows PowerShell 使用 `./gradlew.bat`；Linux/macOS 使用 `./gradlew`。Python、Node、Rust 按相关任务安装；普通 Gradle 构建不运行 Rust 重编。执行 `check` 时仅在明确缺 Node 的场景可用 `-PskipJsHarness` 跳过，并在验证记录中说明。

涉及 OAuth、测试安装或应用名时阅读[构建配置明细](docs/standards/build-and-release.md)。

- 发版规则（issue #79）：只修改 `app/build.gradle.kts` 的 `appVersionName`；`versionCode` 由 `versionCodeOf()` 自动推导
  （`major*1_000_000 + minor*1_000 + patch`，minor/patch 必须 < 1000），禁止手写或回退 `versionCode`。
  beta-release workflow 会前置校验 versionCode 严格递增，并在构建后核对 APK 实际 versionCode（不一致即失败）。

## 按改动范围阅读规范

修改或审核前，按实际影响范围读下表所有适用章节。范围包含间接影响，例如只改 Manifest、资源、主题、测试或工具脚本。下表链接的现行条款与本文件同为仓库开发规范。源码与规范存在偏差时，核对行为并指出差异。专题内标明的历史记录保留其适用条件。

| 改动范围 | 必读 |
| --- | --- |
| App 页面与公共组件，包括标题栏、排版、搜索、标签栏、设置项和应用弹窗 | [页面与公共组件](docs/standards/ui-components.md)。新页面使用 `AppTopBar` / `AppSecondaryTopBar`，全屏按键布局编辑器的豁免见该文档。 |
| Compose 动效、窗口与遮罩、主导航、返回、系统栏或 Manifest 中的旋转配置，包括相关设备测试 | 下方[动效与视觉反馈的实现边界](#动效与视觉反馈的实现边界强制)。 |
| 主题、外观、色彩、圆角、Drawable 或其他影响外观的资源 | [主题与材质](docs/standards/ui-theme.md)。涉及顶栏或弹窗时同时阅读公共组件规范。 |
| 游戏操作、书架、藏书阁、游戏盒、读本、分享或书内设置和存档流程 | [书架与游戏盒](docs/standards/game-shelf.md)。操作由 `GameActions` 统一定义，书内详情走书页。 |
| 内置播放器宿主的首次启动、加载遮罩和就绪判定，包括相关设备测试 | 引擎层的[内置播放器加载界面统一规范](#内置播放器加载界面统一规范)和[启动加载规格](SPEC.md#内置引擎宿主启动加载)。改动启动参数时核对 `LaunchContract` 两侧。 |
| 内置播放器宿主、SDL 消息框或 Tyrano / RPG Maker JavaScript 弹窗 | [内置播放器弹窗统一规范](#内置播放器弹窗统一规范)。改动 App 启动参数时核对两层契约。 |
| 构建、OAuth、测试安装或发版 | [构建、授权与发版配置](docs/standards/build-and-release.md)和[构建命令](#构建)。 |
| 应用或引擎诊断日志、诊断上下文与导出 | 下方[诊断日志接入规范](#诊断日志接入规范)，读取[诊断日志规格](SPEC.md#诊断日志)。 |

常用组件章节：[页面顶部栏统一规范](docs/standards/ui-components.md#页面顶部栏统一规范)、[搜索/输入框统一规范](docs/standards/ui-components.md#搜索输入框统一规范)、[标签栏统一规范](docs/standards/ui-components.md#标签栏统一规范)、[功能跳转条目统一规范](docs/standards/ui-components.md#功能跳转条目统一规范)。

## 动效与视觉反馈的实现边界（强制）

页面只提交状态和业务动作，同一效果由具名入口实现。改动 Compose 动效、窗口与手势前须阅读[动效、窗口与交互规范](docs/standards/ui-motion.md)，按场景核对参数、取消与重入、触摸和无障碍，以及系统关闭动画时的行为。

## 文档工作流 Skills（docs/skills）

开展分析、实现、文档等工作前，AI 会话（含独立子代理会话）必须加载下表的三个 Skill。以当前会话已获得三份仓库版 `SKILL.md` 的完整指令为准。当前会话可直接加载，也可使用随会话生效的全局预加载。全局预加载须使用本仓库当前版本。凡未加载或无法确认版本的，必须先在当前会话逐份完整读取下表文件。

仅依据现有规范进行审核时，主会话和独立子代理均可跳过这三个 Skill 的加载和使用，直接按[改动范围](#按改动范围阅读规范)阅读适用规则。审核任务若扩展为设计、实施修改或编写文档，须在开始相应工作前完成加载。

加载完成后，按任务实际满足的条件执行相应工作流。

| Skill | 仓库版本 | 用途 |
| --- | --- | --- |
| grilling | [SKILL.md](docs/skills/grilling/SKILL.md) | 对计划/决策/想法进行逐轮质询，以「设计树 + 轮次」方式收敛到共享理解 |
| grill-with-docs | [SKILL.md](docs/skills/grill-with-docs/SKILL.md) | grilling 之上叠加文档产出：质询过程中同步落 ADR 与术语表 |
| domain-modeling | [SKILL.md](docs/skills/domain-modeling/SKILL.md) | 构建/打磨项目领域模型：维护 `CONTEXT.md` 术语表、撰写 ADR（格式见 `docs/skills/domain-modeling/CONTEXT-FORMAT.md` 与 `ADR-FORMAT.md`） |

约束：

- **质询纪律**：grilling 类流程仅在用户明确要求「打磨/质询/审方案」时启用；round 间必须等待用户回答，不得自行代答或跳过 frontier。
- **领域模型维护**：任何术语或领域决策的变更，须同步更新仓库根 `CONTEXT.md`；`CONTEXT.md` 只收项目特有术语（通用编程概念不得入表），定义保持一至两句。
- **ADR 三门槛**：只有当某决策同时满足「难逆转、无上下文费解、真实取舍」三点时，才创建 `docs/adr/` 下的 ADR 并引用对应 `ADR-FORMAT.md`；不满足则跳过，不强行沉淀。
- **文档与实践一致**：术语表或 ADR 与代码冲突时，以代码为事实源当场指出差异，而不是静默改写文档。

## 技术栈

- Android Jetpack Compose + Material 3 + Miuix

- Kotlin、Java 17、C++ JNI，XP3 使用 Rust；版本以 `gradle/libs.versions.toml` 和构建脚本为准。

- 底部导航结构：`app/src/main/java/com/tyranor/next/ui/main/MainScreen.kt`

## 三层架构目录规范

当前项目按职责划分为三层，依赖方向固定为：

```
界面 UI 交互层 -> 功能抽象层 -> 底层引擎层
```

### 1. 底层引擎层

- 目录：`engine/`

- 职责：KRKR/Kirikiroid、krkrsdl3、ONS、Artemis、Tyrano、SDL/Cocos/IJK、Native/JNI、引擎宿主 Activity、引擎资源、Native 插件底层加载。

- 规则：不得依赖 `com.tyranor.next.ui.*`；不得关心 App 页面、Compose 状态或列表展示。

#### 内置播放器加载界面统一规范

- 内置播放器的首次启动必须复用 `com.core.engine.EngineStartupOverlay`。加载界面的频谱、封面与应用图标回退、启动语录、错误提示和翻页退场由该组件统一管理。关闭系统动画时由组件静态显示并在游戏就绪后直接退场。
- 应用经 `LaunchContract` 传入游戏名、封面 URI、所选应用图标、主题色和界面语言。加载界面从宿主可绘制时开始覆盖。普通 View 宿主构建内容时用 `attachTo` 挂入内容容器，NativeActivity 通过 `EngineSurfaceStartupController.attachToWindow()` 挂载应用内子窗口。
- 宿主负责判定当前会话是否就绪，并将结果交给共用组件的 `reveal()` 入口。Bitmap 路径以有效游戏帧进入 `onDraw` 为准，Surface 与滤镜路径使用当前输出代际的就绪信号，Web 宿主按对应版本的规格使用主框架可见、视觉状态或运行时就绪信号。黑色游戏帧也是有效帧。初始化成功、单纯延时和包含遮罩的窗口截图均不能用来判定首帧。各宿主已有的兼容兜底按规格执行。
- 启动无法继续时，经共用组件的 `fail()` 入口显示可返回的错误态。加载遮罩消费触摸，系统返回沿用宿主退出协议，授权、引擎弹窗和错误确认须可操作。宿主销毁时调用 `dispose()` 并取消自身的探针、计时与回调。过期回调不得改变当前会话的加载状态。前后台切换、视频返回和 Surface 重建应延续同一会话的加载状态。
- 本规范覆盖内置宿主可绘制后的首次启动。App 侧存档同步、补丁、SAF 准备和运行库解压属于启动前准备，外置播放器的窗口由其自身管理。接入或修改宿主时核对正常揭层、启动失败、后台恢复、返回退出和关闭系统动画的行为。各宿主的就绪判据、超时与回退详见[启动加载规格](SPEC.md#内置引擎宿主启动加载)。

### 2. 功能抽象层

- 目录：`app/src/main/java/com/tyranor/next/core/`

- 职责：游戏扫描、游戏模型、启动编排、封面抓取、存档管理、在线补丁、XP3 解包/封包、应用/引擎/单游戏配置、授权、后台更新。

- 规则：可以依赖 `engine` 模块；不得依赖 Compose（含 `androidx.compose.ui/foundation/material*` UI 组件，以及 `androidx.compose.runtime` 的状态原语与 `@Immutable` 注解）；不得把页面类作为普通业务依赖。
  全局可观察状态一律用 `kotlinx.coroutines.flow`（`StateFlow`）或纯数据载荷（`ThemeColorPayload` 模式）由 UI 层 `collectAsState` 订阅。

- 新增功能按域放入 `core/game`、`core/engine`、`core/cover`、`core/patch`、`core/unpack`、`core/settings`、`core/auth`、`core/status`、`core/updater`、`core/process` 等包；其中 `core/engine/runtime` 承载第三方 APK 运行时模块，`core/game/playtime` 采集游戏时长，`core/game/save/sync` 管理 WebDAV 存档同步；`core/net` 为各业务域共用的中性 HTTP/JSON 帮助层，不得依赖任何业务域包（auth/cover/status 等仅可单向引用）。

### 3. 界面 UI 交互层

- 目录：`app/src/main/java/com/tyranor/next/ui/`

- 职责：Compose 页面、Activity 壳、弹窗、导航、顶部栏、搜索框、用户输入、加载态与错误态。

- 规则：只能调用功能抽象层；禁止直接 import `com.core`、`com.akira`、`com.yuri`、`org.tvp`、`org.libsdl`、`org.cocos2dx`、`bridge` 等底层引擎包。

- 页面按功能域放入 `ui/home`、`ui/game`、`ui/engine`、`ui/settings`、`ui/cover`、`ui/patch`、`ui/save`、`ui/archive`、`ui/auth`、`ui/onboarding`、`ui/runtime` 等目录；主导航壳在 `ui/main`，公共组件放入 `ui/common`。

### 4. 资源归属

- `engine/src/main/assets`：底层引擎运行资源与共享引擎脚本源头。

- `app/src/main/assets`：App 自有资源（当前为 RTP）。共享脚本由 Gradle 从 `engine/src/main/assets` 同步到 `app/build/generated/assets/engine`，不要手工建立第二份脚本源。

- `engine/src/main/nativeplugins`：共享 Native 插件 so 源头。
- `app/src/main/nativeplugins`：插件 manifest 与 app-only 插件源头。

- 插件 zip 生成到 `app/build/generated/assets/nativeplugins`（未压缩 zip 容器再压成 `<engine>.zip.xz`，减小 APK 体积）。禁止在 app 与 engine 两边手工维护同一份二进制或共享脚本；插件源合并通过 `DuplicatesStrategy.FAIL` 拒绝重名，脚本单一源归属仍需评审检查。

- 大体积引擎运行库（当前 9 个 pack：siglus / fvp / ethornell / krkrsdl3 / ijk / xsystem / cmvs / systemnnn / sena，分别对应 `libsiglus.so`、`librfvp.so`、`libethornell.so`、`libkrkrsdl3.so`、IJK 三件套、System35/4 + `libSDL2x.so`、`libcmvs_android.so`、`libsystemnnn.so`、`libsena.so`）随 APK 的运行库包分发。除从上游构建的 Siglus 共用运行库外，输入来自 `engine/src/main/jniLibs`。Gradle 打成 `app/build/generated/assets/engine-runtime/<pack>.zip.xz`，首次启动对应引擎时由 `com.core.nativeplugin.NativeRuntimePack` 解压到 `files/engine_runtime/<pack>/`，JNI 桥按绝对路径 dlopen（IJK 走 `IjkRuntime` 的 `IjkLibLoader`）。新增此类运行库时须同步 `NativeRuntimePack` 的分片常量与 `app/build.gradle.kts` 的 `bundledEngineRuntimePacks`（两处 id 与库名保持一致）；`packaging.jniLibs.excludes` 由该清单自动推导，不要再手写。

- 原生运行库通常是已提交的预编译 `.so`；普通 Gradle 构建只编 JNI 桥，不重建全部运行时。Siglus 共用运行库的本地产物准备见 [构建说明](engine/patches/siglus/README.md)。更新运行库时必须同步来源、校验记录、许可证与设备验收证据，详见 [ARCHITECTURE.md](ARCHITECTURE.md)。

***

## 内置播放器弹窗统一规范

- 内置播放器的宿主消息、错误、确认和输入弹窗必须复用 `org.tvp.kirikiri2.KrDialogStyle`。复杂表单和列表通过公共弹窗的自定义内容入口接入，长正文与表单在正文区滚动，操作按钮固定在底部。宿主不得直接创建 `AlertDialog` 或另写一套弹窗样式。
- 卡片、正文、输入框与按钮跟随应用启动播放器时的主题色与深浅色。应用通过 `LaunchContract` 传入主题色快照，引擎统一由 `EngineThemeColors.fromIntent` 读取。配色、排版与圆角由公共组件管理，宿主不得另设配色或直接依赖应用的 Compose 主题。
- SDL 消息框统一接入 `SdlMessageBox`，保留原始按钮 ID、Enter / Esc 行为与取消规则，并在宿主销毁时解除原生线程等待。Tyrano 与 RPG Maker 的 JavaScript 弹窗统一接入 `EngineWebChromeClient`，确保确认、取消或 WebView 销毁时只向脚本回传一次结果。
- 本节适用于内置宿主创建的弹窗。游戏自绘界面、短时 Toast、系统文档选择器、按键布局编辑器和外置宿主窗口各自遵循对应交互规范。改动公共弹窗时核对应用浅深色与自定义主题色、长正文、返回键取消和结果回传。行为基准见 [SPEC.md](SPEC.md#内置播放器弹窗)。

***

## 错误处理协议（core → ui）

功能抽象层（core）对 UI 的错误协议固定为以下三种，禁止再引入其它风格：

1. **类型化失败结果**：可预期的业务失败返回 sealed Result / 类型化错误 DTO，由 UI 映射文案。
   现有模板：`LaunchResult`（`core/game/launch/LaunchResult.kt`）、`ExternalEngineLaunchResult`、
   `UpdateCheckResult`、`CoverScraperService` 的 sealed 结果。
2. **抛类型化异常**：确实需要异常语义时，异常必须携带错误码而非文案（如
   `GameSaveException(SaveErrorCode, detail)`），UI 层按错误码映射 string 资源。
3. **无结果即 null / 空集合**；调用方容错自行 `runCatching`（仅限边角工具函数）。

硬性约束：

- **core 不得把本地化文案当错误消息/返回值**（禁止 `throw IOException(text(R.string...))`
  或 `return text(R.string...)`）；需要提示时返回错误码，文案组装一律上移 UI
  （映射文件放 `ui/<域>/` 或 `ui/common/`，如 `ui/common/LaunchErrorMessages.kt`）。
- 新增错误分支时优先扩展已有 sealed 类型/错误码枚举，不新增并行协议。
- 取消（`CancellationException`）不属于失败，必须原样向上传播。

存量偏差：`KrkrOnlinePatchService` 与 `core/updater`（`GitHubUpdateChecker`、`UpdateApkDownloader`）仍有本地化字符串载荷。上述协议是新增/改动代码的约束，并非全仓已完成迁移；修改相关接口时连同 UI 映射和调用方一起对齐，不新增并行错误风格。

游玩状态错误词表 `play_error_*`（`core/status/PlayStatusErrors.kt`）为 status 域文案，授权域 UI（`CoverScraperSettingsActivity` 摘要与未知异常兜底、`CredentialTokenDialog` 未知异常兜底，以及 `ui/auth/BangumiAuthMessages.kt` / `HikarinagiAuthMessages.kt` / `NextMoeAuthMessages.kt` 的 `PERMISSION` 错误码映射）按语义借用为既有约定，不为授权域另设同义键（对照 PlayStatusErrors.kt KDoc 同款注记）。

### 诊断日志接入规范

- 应用 core 与内置引擎统一使用 `com.core.diagnostics.Diagnostics.record(code, context, details)`。UI 自身拥有的故障通过 core 调用。引擎、Web 和 JNI 在可控宿主边界将已有返回值或回调转换为稳定诊断码。公共入口负责队列、脱敏和持久化。JVM 崩溃槽和系统退出归并由采集设施通过专用路径处理，使用同一事件格式。
- 在掌握原始原因的业务或宿主边界记录一次。同一故障经类型化结果传递或转成弹窗时沿用已有关联。应用和引擎错误码由各功能域维护，使用稳定标识而非枚举序号或本地化文案。取消继续原样传播，正常退出、权限引导、会话占用和预期重试按现有业务语义处理。
- 调用端仅提交注册诊断码、当前操作或会话的上下文和白名单字段。严禁传入或持久化原始路径、URI、账号、凭据、脚本内容、远端响应或异常消息。异常栈仅通过结构化过滤入口采集。导出复用相同字段限制。
- 正常记录不要求业务线程等待文件 I/O。采集失败不改变原有结果、重试、回退或退出时序。改动宿主时保留 `[来源, 启动尝试, 当前会话]` 的归属，避免将已退出会话的回调记到新会话；验证错误、正常和降级分支各自的记录结果。 [实施方案](docs/应用与引擎错误日志实施方案.md)
