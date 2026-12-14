# Android SDK 工具链升级实施计划

版本核对日期为 2026-12-09。本次将 `:app` 和 `:engine` 对齐到 Android 17 QPR2 编译平台，应用安装下限为 API 26，目标版本为 API 36。Kotlin 与 KSP 沿用当前版本并随构建验证，独立的应用依赖升级和 `targetSdk 37` 迁移见[原升级计划](Android-SDK与构建依赖升级计划.md)。

| 项目 | 当前 | 目标 |
| --- | --- | --- |
| 编译平台 | App 37.0，Engine 36 | 两模块 37.2 |
| Android Gradle Plugin / Gradle Wrapper | 9.3.3 / 9.5.1 | 9.5.3 / 9.9.3 |
| SDK Build Tools | AGP 默认 36.0.0，Beta 产物检查用 37.0.0 | 两模块与 Beta 产物检查使用 37.0.0 |
| JNI 桥构建 | NDK 28.0.13004108、CMake 3.22.1 | NDK 30.0.16248370、CMake 4.1.2 |
| 主机 SDK 工具 | 由本地 SDK 或 CI 安装流程提供 | Command-line Tools 24.0、Platform-Tools 37.0.3 |

## 实施顺序

- [x] 更新 AGP、Wrapper（含 SHA-256）及两模块编译平台和 Build Tools。JDK 使用 17。
- [x] 配置 CMake 4.1.2 和 NDK r30。Siglus、Ethornell 独立构建、Ethornell 和 SoftPAL 来源校验及设备探针默认值继续使用各流程锁定的 NDK。需要 r28 的 CI 构建任务并行安装两版。
- [x] 对齐 Android CI、Beta 和 macOS WebDAV 的 SDK 包清单。安装并核对本机 SDK 主机工具，更新构建说明、架构说明和变更记录。

## 验收

- [x] 检查三个 CI 工作流、安装脚本的重试与 macOS Bash 兼容性，并复跑 Ethornell 来源策略测试。
- [x] 检查实际 Kotlin 编译器、KSP、Debug/Release 的 AAR 元数据和合并 Manifest。构建 Debug APK、运行两模块 JVM 测试、生成完整 lint 报告并检查配置缓存复用。macOS 单测使用与生产桥一致的存档目录规范路径。
- [x] 显式构建 Release APK，覆盖 R8、基线配置文件和 r30 的两种构建类型 JNI 桥。检查 APK 的最低/目标 API、版本号、16 KiB ZIP 对齐，以及 JNI 库、内置运行库包的 ELF 架构、对齐和依赖。GitHub 托管流程由提交后的 CI 验证。
- [ ] API 26 与 16 KiB 页大小真机验收。需要符合条件的 arm64 设备与真实游戏样本，覆盖启动、首次解包和缓存复用。

## 本机验证记录

- macOS arm64、JDK 17。已安装表中的全部 SDK 包。Gradle Wrapper 9.9.3 按官方 SHA-256 验证。
- 直接使用 CMake 4.1.2、NDK r30、API 26 和 `arm64-v8a`，Debug 与 RelWithDebInfo 各编译并链接 11 个 JNI 共享库。
- 工作流通过 actionlint，安装脚本通过 macOS Bash 3.2 的包参数和重试模拟。Ethornell 来源策略 3 项通过，UI 文案、动效、书页边界和纹理行方向检查通过。
- `assembleDebug`、两个模块的 Debug AAR 元数据检查和 `testDebugUnitTest` 通过。App 共 3035 项，跳过 3 项。Engine 共 1036 项，跳过 1 项。两模块均无失败。五套 Web 桥回归使用 Node 20.20.2 通过。Node 26 已移除现有夹具使用的 `fs.rmdirSync({ recursive: true })`。
- App 的 `kotlinCompilerClasspath` 解析为 Kotlin 2.3.20，Debug 与 Release 的 KSP 任务沿用 KSP 2.3.6。Debug APK 的签名、版本号 `1077000`、最低 API 26、目标 API 36 和 16 KiB ZIP 对齐检查通过。Siglus、SystemNNN、Ethornell 和 SoftPAL 的产物内容校验通过。
- `:app:checkReleaseAarMetadata :app:compileReleaseArtProfile :app:assembleRelease` 通过，执行了 R8、资源压缩和 Release lint 门禁。重跑复用了 Gradle 配置缓存。Release APK 通过与 Debug APK 相同的签名、版本、16 KiB ZIP 对齐和运行库内容校验。
- 两个 APK 各核对了 45 个 arm64 ELF，包括构建的 11 个 API 26 JNI 库和嵌入的运行库。APK 内库名与 API 26 系统库桩覆盖所见 `DT_NEEDED`。历史 Artemis 官方插件的 `libartemis.so` 保持 4 KiB 加载段对齐，其余被检查的 arm64 ELF 加载段至少按 16 KiB 对齐。
- `:app:lintReportDebug :engine:lintReportDebug` 生成两份完整报告。与前一轮 37.0 临时验证报告相比，Engine 的 54 个错误和 262 个警告按诊断 ID 和位置完全一致。App 为 0 个错误、507 个警告和 10 条提示，版本目录新增四行使既有依赖警告的位置顺延，另少了 4 条 `NewerVersionAvailable` 警告。`tools/check-lint-diff.py --base HEAD` 确认改动行无 lint 错误。
- 本机分开执行 Debug 和 Release，Gradle 使用至多两个 worker，Kotlin daemon 本次使用 3 GiB 堆。构建和产物检查不代表真机运行库验收。
- 本机连接的 TB375FC 为 Android 16、API 36、4 KiB 页。API 26 和 16 KiB 真机验收需要满足对应条件的设备和真实游戏样本。

[AGP 发布说明](https://developer.android.com/build/releases/agp-9-5-0-release-notes) · [Gradle 发布记录](https://gradle.org/releases/) · [Google SDK 包清单](https://dl.google.com/android/repository/repository2-3.xml) · [NDK 下载](https://developer.android.com/ndk/downloads)
