# Artemis 自研内核宿主核对

## 编译库与发布

TyranorNext 的 Artemis 插件 v34 使用 artemis-compat `f5b0c73ab23d8403294e73a4a35e0d4d8e3db026`。Android 产物 `libartemis.so` 的 ELF SONAME 保留，插件文件名为 `libartemis-clean.so`。插件启动时按清单版本重新解压，`bridgeAbi` 为 1。三个既有内核库逐字节与更新前一致。

在 artemis-compat 源码目录执行以下命令，`ANDROID_NDK` 指向 NDK `28.0.13004108`，`NDK_HOST_TAG` 在本次 macOS 构建为 `darwin-x86_64`。大小、SHA-256、Build ID 和对应源码见 [随包构建来源](../engine/src/main/assets/licenses/artemis/upstream-source.txt)。

```sh
cmake -S . -B build-android -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-21 \
  -DANDROID_STL=c++_static -DCMAKE_BUILD_TYPE=Release \
  -DARTC_BUILD_JNI=ON -DARTC_BUILD_CLI=OFF -DARTC_ENABLE_FFMPEG=OFF
cmake --build build-android
llvm_bin="$ANDROID_NDK/toolchains/llvm/prebuilt/$NDK_HOST_TAG/bin"
"$llvm_bin/llvm-strip" --strip-unneeded -o build-android/libartemis-clean.so build-android/libartemis.so
python3 tools/check_android_exports.py build-android/libartemis-clean.so --nm "$llvm_bin/llvm-nm"
"$llvm_bin/llvm-readelf" -h -l -d -n build-android/libartemis-clean.so
```

## 宿主接口与符号

| 接口 | 核对结果 |
| --- | --- |
| NativeActivity 与 ART | `artemis_loader` 按绝对路径加载并转发 `ANativeActivity_onCreate`。`ArtemisActivityClean` 对同一路径调用 `System.load`，由 `JNI_OnLoad` 完成 JNI 初始化。 |
| Activity JNI 与官方 Dialog JNI | `ExecuteTag`、`EmulateKeyEvent`、`OnFinishVideo`、`OnFinishPurchase`、`OnReadyPlayAssetDelivery`、`Dialog.OnClose` 的 C++ 参数与宿主描述符匹配。TyranorNext 的 PAD 描述符为 `(III)V`，由 `JNI_OnLoad` 单独注册。 |
| 音频桥 | 两个 `artemis::CSoundDevice` C++ 修饰名能由宿主音频桥解析，两个既有无修饰名也保留。 |
| 内核调用 Java | `getExternalFilesDir(null)` 提供游戏根路径。`NativeInput` 的 `install`、`show`、`isDone`、`resultOk` 和 `resultText` 五项静态方法名称及描述符匹配，现有 R8 规则保留桥接类与方法。 |
| ELF | 上游要求的 14 个动态导出齐备。ELF64 AArch64，三个 `PT_LOAD` 均为 16 KiB 对齐。动态依赖为 Android 系统库，无额外共享运行库。相较旧库减少的两个动态符号属于 `artc::LuaEngine` 的内部实现，TyranorNext 无引用。 |

## 功能覆盖

| 功能 | 自研内核在 TyranorNext 的行为 |
| --- | --- |
| 游戏启动与呈现 | 优先打开 `root.pfs`，直接渲染至窗口。宿主共用加载界面以可见 Surface 为准。原生启动早期失败只记日志，宿主依靠首帧超时显示失败。 |
| 输入 | 触摸和原生队列覆盖的基础按键生效。`EmulateKeyEvent` 只记日志，宿主映射的空格、Ctrl 与部分手柄按键没有等效入口。 |
| 前后台、窗口与音频 | 音频暂停、恢复桥可用。普通 Surface 替换保留 EGL 上下文及脚本状态。真实 `EGL_CONTEXT_LOST` 会暂停渲染，会话也无法跨进程恢复。 |
| 游戏弹窗 | `NativeInput` 接入共用弹窗，支持消息、确认与输入回传。最大长度目前仅裁剪预填值，未限制键入内容。`Dialog.OnClose` 是保留的官方壳入口。 |
| 存档 | 读 ARCV v1、v2 及受支持的 BOWS/BOWG，写 ARCV v2。单纯读取官方槽位不会转换原文件。两类内核共用游戏目录，自研内核覆盖同名槽位后，官方内核无法读取该槽位。 |
| 视频 | 当前及上一随包自研库的内核解码器均未启用 FFmpeg。自研内核未调用宿主 `PlayVideo`，`OnFinishVideo` 目前只记日志。 |
| 标签、分发与购买 | `ExecuteTag` 只作用于独立 DebugBridge 会话。TyranorNext 的实际游戏会话没有接入该方法。PAD 和购买回调是兼容占位。 |
| 画质增强 | Android 自研内核缺少阶段帧宿主 ABI，当前直接呈现游戏帧。共用滤镜链及其性能分析限于受支持的官方内核。 |

## 验证记录

- Android arm64-v8a Release 构建、14 项动态导出核对、Android 嵌入消费者链接通过。Gradle `:app:assembleDebug` 和 64 项 Artemis JVM 测试通过。APK 的 `artemis.zip.xz` 中四个库与源文件逐一字节一致，APK 内包含对应的构建来源与许可声明。
- macOS 宿主编译完成。开启 CGL 的上游回归中 35 项通过，`compositor_regressions` 在文字描边像素断言失败。同机的上游 `31099b5` 对照通过该用例。离屏像素对比显示新库仍绘制描边，调整后的字距使原断言坐标从描边移到了字形内部。该套件仍有失败。
- 2026-12-07 在 Lenovo TB375FC（Android 16 / API 36、Mali-G615 MC5）用 TyranorNext 1.76 隔离 Debug 包 `com.tyranor.next.artemisreview` 启动本机《甜蜜女友3》样本副本。设备私有插件的 SHA-256 与 v34 构建记录一致。TyranorNext 的 `(III)V` 注册成功，游戏显示标题，触控能打开新游戏流程，内核收到姓名输入回传。测试在姓名确认页切到桌面并返回，保留相同进程和场景，音频桥执行暂停、恢复。空格到达 `EmulateKeyEvent` 日志入口。
- 同一设备第二轮从标题进入新游戏并点按推进到教室对白。快存写入的 `save0226.dat` 文件头为 ARCV v2，继续推进后快读，内核日志确认恢复了该快存的 287 个场景条目。样本副本的旧槽位文件为 ARCV v1，但游戏读档菜单显示为空，未完成旧档的设备读取验证。
- 本轮未对原始 Android 模板壳运行设备测试，未诱发真实 EGL 上下文丢失，也未验证其他设备、完整剧情或影片。
