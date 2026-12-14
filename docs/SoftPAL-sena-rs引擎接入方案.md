# SoftPAL（sena-rs）引擎接入方案

> 状态：SoftPAL 已进入实验接入。主混音静音补丁解除 Q6 阻塞。历史设备结果、暂存区审查修复与剩余验收范围见 §10–11。
> 被接入方：`/Volumes/HUAWEI-M2LITE/app/sena-rs`（SoftPAL 引擎的 Rust 重实现，目标游戏 Koikake，MPL-2.0）。上游基线：`5ea58b0`（2026-12-01，clean）。文中「上游」均指该仓库；TyranorNext 引用给相对路径，行号以 2026-12-04 main 为准。
> 真实样本（用户提供，不入库）：`/Volumes/HUAWEI-M2LITE/game/想要传达给你的爱恋`（Koikake 汉化版）。

## 0. v3 修订摘要（相对 v2，2026-11-05）

1. **上游复核**：HEAD 前进到 `5ea58b0`，Android ABI 零漂移；行号全面更新；修正 `.sav` 写入语义，补记 `host-audio`、checkpoint、元数据 API、nfs/smb 存档重定向风险与内嵌字体身份（§2）。
2. **M0 实测完成**：API 26、16KB 对齐、13 个 `sena_android_*` 全导出、strip 后 20,401,096 B、xz 6.14 MiB（§7）。
3. **主仓锚点重锚**：`EngineSettingsMenuActivity` 已拆为 `EngineSettingsKind`；`EngineSessionRegistry` 仅登记 3 个宿主；Scanner 已改为模块优先匹配；新增 CMVS/EasyRPG/ShiinaRio/YU-RIS/RenPy/Godot 等引擎，锚点行号整体漂移（§3、§6）。
4. **设计修订**：§3.9「滤镜链无法复用」的前提已被 `FramebufferGraphicsProxy` 推翻；按 Q4-A，M1 自建 `SenaFrameView`，M3 再评估复用代理与滤镜链。
5. **决策记录**：Q2=C、Q3=A、Q4=A、Q5=A、Q6=C、Q7 真实样本已验证、Q8 仅 README/NOTICES 致谢（§9）。

## 1. 结论先行

1. **宿主形态 = JNI + RGBA 帧泵 + 单线程驱动**。上游 Android 路径没有 GPU 直连：`sena_android_create` 丢弃 `ANativeWindow*` 与 `native_scale_factor`，`set_surface` 退化为 `resize`，`android_main` 是空桩，**不能用 NativeActivity**（`crates/pal-vm/src/ffi.rs:617-634`、`:694-710`、`:744-752`）。
2. **新增引擎族 `SOFTPAL`，进程 `:sena`，普通 `AppCompatActivity` + 自建 `SenaFrameView`**（Q4-A）。不复用 `FramebufferView`：它只有 aspect-fit + 固定最近邻（`engine/src/main/java/com/core/games/FramebufferView.java:31,54-75`）；M3 再评估复用 `FramebufferGraphicsProxy` 的 GLES 滤镜链。
3. **`libsena.so` 走 `NativeRuntimePack` 新分片 `sena`**。M0 实测（`5ea58b0`，arm64 release + strip）：20,401,096 B，xz 后 **6.14 MiB**（§7）。当前 APK 基线按 CMVS 方案记录约 92.3 MiB，加入后约 **98.4 MiB**；90 MiB 已确认不作硬门禁（§8）。
4. **存档只做「游戏目录内」**：上游固定写 `<gameRoot>/save/`（`saveNNN.dat`、`continue.dat`、`sena_rs/*`），无 save-root 参数。旧档只读兼容 `data/`、`存档/`、`补丁/存档/`、`patch/save/` 与 `*.sav`；`SaveLocation(File(root,"save"))` + `supportsFileSaves`，不接管独立存档（Q5-A）。
5. **消息框只有 kind 0，且是 pending 状态机**：`step` 等待确认时返回 0 并挂起，确认后**下一次** `step` 才返回 2；`submit` 只接受 value=0，无超时/取消 API。宿主用引擎公共组件 `KrDialogStyle` 展示消息。
6. **Q6 阻塞已解除**：随库的本地补丁在宿主切后台时静音主混音，回前台恢复。音频时钟与播放进度由引擎继续管理。
7. **字体按 Q2-C 保留**：内嵌 `default.ttf` 实为 MS PGothic（微软许可 / RICO 版权，`fsType=0x0008`），仅在 NOTICES/README 标注「来源自上游」，接受再分发风险；不做剔除或替换 patch（§3.10）。

## 2. 上游事实（HEAD `5ea58b0`）

| 维度 | 事实 | 证据（上游） |
| --- | --- | --- |
| 产物 | cargo-ndk 产 `libpal_vm.so`，脚本复制为 `libsena.so`；参考 JNI 壳 `libsena_jni.so` | `platform/scripts/package_android_apk.sh:78-93` |
| 构建默认 | 脚本默认 API 28、arm64-v8a + x86_64，可用 env 覆盖；gradle 壳 minSdk 28/target 35/NDK 25.2 | `package_android_apk.sh:13-15`、`platform/android/app/build.gradle.kts:15-20` |
| ABI | Android 头 13 个 `sena_android_*`（create/step/resize/set_surface/touch/destroy/frame_{rgba,width,height,generation}/init_context/messagebox callback/submit） | Android 头 `platform/android/app/src/main/cpp/include/sena.h:71-99` |
| 额外导出 | `sena_host_key`（Android 头内）、`sena_host_mouse_button`（仅 common 头，需自声明/dlsym）、`sena_host_save/load_checkpoint`、`sena_game_name_from_dir`、`sena_game_cover_path_from_dir`/`mime`、`sena_host_scene_*`；`host-audio`（`sena_host_audio_sink`/`sena_audio_render_i16`）仅在特性开启时导出，默认构建不含 | `ffi.rs:255-298`、`:342-360`、`:1140-1170`、`:1172-1187`；`platform/common/sena.h:46` |
| 线程 | 句柄以裸 `*mut` 无锁传递；除 `submit_messagebox_result`（跨线程邮箱）外应在同一线程调用；回调在 `step` 线程同步触发 | `ffi.rs:33-36`、`:146`、`:1072` |
| 帧 | RGBA8888、紧密无 stride、自上而下、alpha=255；首帧为 `window_size_from_config` 给的窗口尺寸（最小 640×480），step 后变为逻辑分辨率（`SYSTEM.INI` 或 1280×720）；`generation` 每次成功 step 递增，指针仅在下一次 step 前有效 | `scene.rs:344-357,688-692`、`engine.rs:365-383`、`ffi.rs:407-421,476-477,519` |
| step | 0=继续（错误帧首调也返回 0 并挂起等待确认），1=正常结束，2=错误（确认后下一次调用返回 2 并保持终止） | `ffi.rs:112-150`、`:445-454`、`:520-527` |
| 音频 | 默认 `device-audio`（CPAL→AAudio），宿主只需 `init_context` 注册 `ndk_context`；**无 pause/mute ABI** | `pal-vm/Cargo.toml:41-46`、`ffi.rs:660-666` |
| 输入 | 触摸单指（0=down/1=move/2=up/3=cancel，只发左键）；`sena_host_key` 用 winit 字符串键名；`sena_host_mouse_button` 需 dlsym；无滚轮、无文本输入、无双指 | Android 头 `sena.h:35`、`common/sena.h:46`、`ffi.rs:540-562,1172-1187` |
| 存档 | 写 `<root>/save/`：`saveNNN.dat`、`continue.dat`、`sena_rs/{system.ini,system_mem.bin,read_lines.bin}`；读旧档还看 `root`、`data/`、`存档/`、`補丁/存档/`、`patch/save/`；portable `.sav` 仅只读兼容，不写入；无 save-root 参数；nfs/smb 特性会把 `save_directory` 改指 `user_root`，宿主构建必须保持默认特性 | `runtime.rs:7625-7629,16380-16432`、`save_format.rs:113-123`、`pal-asset/src/vfs.rs:134-138` |
| 识别资产 | `data/archive.dat`（首选）或根 `archive.dat`；`data.pac`/`csv.pac` 内可含 `Script.src` 等；精确 profile 用 `PAL.dll`/`koikake.exe` 的 size+SHA-256，`PAL.dll` 另参与 dispatch 导出探测；`Game.exe`/`totsulover_try.exe` 为候选；`File/Text/Mem/Point.dat` 组合 | `resource.rs:85-110,171-190`、`assets/native_profile.rs:21-91,140-156`、`assets.rs:51,64-69` |
| 编码 / 语言 | NLS：`sjis`（默认）/ `gbk` / `utf8`；语言：`jp`（默认）/ `cn` / `tc`；Koikake 原版 SJIS+JP，汉化版需 `gbk`/`cn` 组合验证 | `nls.rs:9-13,58-62`、`config.rs:206-211`、`ffi.rs:179-193` |
| 许可 | MPL-2.0；分发 `.so` 必须提供 Source Code Form 获取方式 | `LICENSE-MPL-2.0:170-185` |
| 字体 | 内嵌 `crates/pal-vm/src/default.ttf` = **MS PGothic / ＭＳ Ｐゴシック**，8,989,040 B，sha256 `113d9744ca3a6137154342faded7ed634a503067031f8e585926203024bdb7ce`；版权 `© 2017 data:RICOH Co.,Ltd. typeface:RYOBI IMAGIX CO.`；nameID 13 为微软标准字体许可；`fsType=0x0008`；Android 上系统字体候选列表不含 Android 路径，必回退内嵌 | `font.rs:10,495-510,605-614` |
| 体积 | M0（`5ea58b0`）：strip 20,401,096 B、xz -9e 6,433,548 B；v2 的 20.20 MB / 6.09 MiB 为 `7f633db` 历史数据 | §7 |

## 3. 接入设计

> 本节记录接入范围；引用的旧行号以 2026-12-04 main 为基准。

### 3.1 引擎身份与扫描

- `EngineType.SOFTPAL("SoftPAL", "SPAL")`，插在 `UNKNOWN` 之前（`app/src/main/java/com/tyranor/next/core/engine/EngineType.kt:10`，`UNKNOWN` 现 `:42`）；`abbr` 唯一性测试无需改（`EngineTypeAbbrTest.kt:14-16`）。
- `supportedEngines` 追加（`app/src/main/java/com/tyranor/next/core/game/launch/EngineLauncher.kt:144-179`，引擎页 `ui/engine/EngineScreen.kt` 是唯一来源）。
- `launchMode = "internal.softpal"`；本期不做子版本。
- `EngineScanner` 仍是「模块优先匹配 + 单条 if 链 + 首次命中返回固定 confidence」：模块优先在 `:1097-1106`，UNKNOWN 兜底 `:1685`，常量 `:1698/:1714`，目录白名单 `:1719-1731`，Artemis 的 `system.ini + first.iet` 判定 `:1550-1556`（已排在 XSYS35/CS2 之后）。
- 在模块和所有已有引擎均未命中时检查 SoftPAL，避免通用文件名抢占识别。判据按以下顺序匹配：
  - `data/archive.dat` 存在 → `SOFTPAL`，confidence 96（上游首选路径；当前真实样本不含，未验证）；
  - 根 `archive.dat` 或 `Script.src` → 92（当前真实样本不含，未验证）；
  - 根 `data.pac`/`csv.pac` +（根 `koikake.exe`、根 `PAL.dll` 或根下 `dll/Pal.dll`）→ **90（Koikake 样本覆盖根 exe 分支，kanoimo 样本覆盖根下 dll 分支）**；不解析 PAC 内部；`dll/` 不进通用白名单，只为 SoftPAL 探测 `Pal.dll` 一个文件名（对应上游 `assets/native_profile.rs` 的 `PAL_PATHS`，含大小写变体；2026-12 kanoimo 样本核对）；
  - `File.dat`+`Text.dat`+`Mem.dat`+`Point.dat` 中 ≥3 → 86（未验证）；
  - **`SYSTEM.INI` 不作为 SoftPAL 判据**：真实样本的 `SYSTEM.INI`（CP932，卷标 `KOIKAKE`）不含 `SoftPAL`/`PAL`/`NLS` 标记，v2 的「SYSTEM.INI + PAL 标记」护栏在该样本上不可能命中。若未来出现仅 `SYSTEM.INI` 的变体，再单独设计低置信度补充规则，本期不纳入。
- `launchTarget = DIR`（同型分支）。
- 真实样本核对：根目录 `koikake.exe`、`data.pac`、`SYSTEM.INI`、`dll/Pal.dll`、`movie/*.wmv`，无 `data/archive.dat`、无 `Script.src`；根 `koikake.exe` 已满足 90 分支；样本带汉化补丁（`koikake_chs.dll`、`Koikake_chs.exe`、`汉化补丁/`），`gbk`/`cn` 的设备记录见 §11。kanoimo 样本（根 `kanoimo.exe`、根 `data.pac`/`csv.pac`、根下 `dll/Pal.dll`、无根 `SYSTEM.INI`）由根下 `dll/` 的 `Pal.dll` 专用探测满足 90 分支。
- 合成夹具覆盖四档和 Tyrano、KIRIKIRI、ONS 优先级；96/92/86 分支的真实样本待验。

### 3.2 进程与宿主

Manifest（放在 `engine/src/main/AndroidManifest.xml`，字段对齐 FVP `FvpActivity :167-179`，并补 `android:property` 的 R18 属性）：

```xml
<activity android:name="com.core.sena.SenaActivity"
    android:exported="false" android:process=":sena"
    android:launchMode="singleInstance"
    android:taskAffinity="com.core.Softpal"
    android:screenOrientation="sensorLandscape"
    android:theme="@style/Theme.Softpal"
    android:windowSoftInputMode="adjustNothing"
    android:configChanges="keyboard|keyboardHidden|navigation|orientation|layoutDirection|screenLayout|screenSize|smallestScreenSize|uiMode|density|fontScale|locale">
    <property android:name="android.window.PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY"
        android:value="true" />
</activity>
```

宿主 `com/core/sena/SenaActivity.java`：

- `onCreate` 挂载 `EngineStartupOverlay`，沿用启动契约提供的主题色、游戏名、封面和应用图标。完成首次绘制后在宿主主线程初始化 JNI 和游戏会话。同步原生初始化期间，已显示的加载界面保留当前画面。
- 首张有效 RGBA 位图进入 `onDraw` 后，宿主将就绪信号交给公共加载界面。前台有焦点且无原生消息框时累计 120 秒仍未绘制首帧，或初始化失败时，加载界面转入错误提示。失败时结束游玩时长计时，玩家可按两次返回退出。
- 呈现：`SenaFrameView`（适配缩放或整数倍缩放，固定双线性采样），`Bitmap.Config.ARGB_8888` + `copyPixelsFromBuffer`；**首帧前不画**（`generation==0`），首帧后以 `frame_width/height` 建 Bitmap 与 letterbox。仅在帧 generation 变化时拷贝；窗口变化由 View 重新计算缩放；逻辑帧尺寸变化时用 resize 同步引擎的触摸坐标系。
- 循环：`Choreographer` → `step(dt)`；`dt` 夹 0–250 ms，默认按 60 fps 节流（累积 dt），避免 120 Hz 双倍 CPU。
- 消息框状态机：
  - 回调内复制 title/message（指针只在下一次 step 前有效），按 `request_id` 去重；
  - 用 `KrDialogStyle` 展示单按钮消息。按确认或返回，以及遇到未知 kind、Activity 停止或销毁时，提交一次 `submit(id, 0)`；
  - 确认后 `submit(id, 0)` → 继续 `step` → 收到 2 → 停止帧循环。加载界面仍可见时转入失败态，退场完成后的错误沿用原退出流程。
  - `onDestroy` 顺序：停 Choreographer → 收尾消息框 → 注销回调 → `destroy(handle)` → 清除宿主登记。主动关闭的宿主随后结束专用进程。
- 触摸：用 `SenaFrameView` 的 `toFrame()` 反变换；从留黑区域开始的触摸被忽略。追踪中的触点移出后抬起时，在最后有效坐标发送取消。仅追踪一个触点，右键和键盘取决于对应可选导出。
- 生命周期：`onPause` 停泵、释放输入并静音；`onResume` 恢复帧泵和主混音。前台时长沿用 App 的生命周期检查点，暂停时同步落盘。
- 导航与方向：单实例再次打开同一游戏时保留原会话，收到另一款游戏的启动请求时显示提示。普通场景在 2 秒内按两次返回退出。宿主通过 `EnginePlayerOrientation` 锁定入场横屏方向。

### 3.3 JNI 桥（自研）

- `engine/src/main/cpp/sena_bridge.cpp`，模板取 `rfvp_bridge.cpp:127`：绝对路径 `dlopen` + `std::call_once` 符号解析；必需初始化、创建、步进、调整触摸坐标范围、触摸、销毁、帧读取、消息框回调与结果提交、主混音静音。可选输入符号为 `sena_host_key` 和 `sena_host_mouse_button`。
- `NativeSena.java`：`nativeSetEngineLibraryPath(String)`、`initAndroidContext(Context)`、`create(...)`、`step/resize/touch/destroy`、`frameGeneration/Width/Height`、`copyFrame(long, ByteBuffer)`（direct buffer + `memcpy`）、`setMessageboxCallback`；`libraryPath(context, PACK_SENA, "libsena.so")` 取路径。
- 不复用上游 `libsena_jni.so`：其符号与 `JNI_OnLoad` 硬编码 `io.github.xmoezzz.sena` 包名与 `SenaGameActivity.onNativeMessagebox`（`platform/android/app/src/main/cpp/sena_jni.cpp:243-262`）。
- CMake 必须三行齐备（只写 `add_library` 会链接失败）：

```cmake
add_library(sena_bridge SHARED sena_bridge.cpp)
target_link_libraries(sena_bridge ${log-lib} ${dl-lib} ${android-lib})
target_compile_features(sena_bridge PRIVATE cxx_std_17)
```

- `engine/consumer-rules.pro` 追加 `-keep class com.core.sena.** { *; }`（app 侧 `-keep class com.core.**` 已兜底，仍建议补）。
- 可观测性：宿主统一 tag `SenaHost`，记录 create 结果、会话结束的 step 返回码和暂停/恢复结果。前台连续 5 秒没有新帧时警告首帧延迟或 generation 停滞，消息框等待期间暂停计时。`SENA_DEBUG` 打开逐帧耗时、状态和输入日志；不依赖上游 `--trace-*`（桌面 CLI 参数，FFI 不可用）。
- 可选增强（非 M1 必需）：`sena_game_name_from_dir` 兜底入库标题、`sena_game_cover_path_from_dir`/`mime` 兜底封面；`sena_host_save/load_checkpoint` 是 portable 存档诊断接口，`load` 要求 `frame_generation==0`，**不能**用于运行中挂起/恢复。

### 3.4 运行库分发

| 改动 | 内容 |
| --- | --- |
| `engine/.../nativeplugin/NativeRuntimePack.kt` | 新增 `PACK_SENA = "sena"`（`libraryPath` 已有 stamp/只读校验，无需改结构） |
| `app/build.gradle.kts` | `bundledEngineRuntimePacks += "sena" to listOf("libsena.so")`（source/container 校验、压缩、`jniLibs.excludes` 全部自动推导） |
| `EngineLauncher.engineRuntimePacksFor` | `EngineType.SOFTPAL -> add(NativeRuntimePack.PACK_SENA)`（漏加会被 `else -> Unit` 静默跳过，`EngineLauncher.kt:1282-1312`） |
| 源头 | `engine/src/main/jniLibs/arm64-v8a/libsena.so`，**只提交 strip 后的 `libsena.so`**；`libpal_vm.so`/`libwmv_decoder.so` 是中间产物，不得入库（不在 excludes 清单，会被当 `lib/` 打包） |

- M0 实测增量：xz 6.14 MiB；当前基线按 CMVS 方案记录约 92.3 MiB，加入后约 **98.4 MiB**（§8）。
- 门禁：Gradle 的 `:app:verifySenaRuntimePackContainer` 用 NDK 的 `llvm-nm` 核对 JNI 桥所需的 13 个导出。beta-release 的 `tools/sena/verify_provenance.py` 核对固定产物的 Android 导出清单、哈希、API 26、16 KB 对齐、系统库依赖和 APK 内的分片。
- 备份规则：`app/src/main/res/xml/backup_rules.xml:27`、`data_extraction_rules.xml:26,51` 已排除 `engine_runtime/`，无需改。

### 3.5 启动契约

`engine/src/main/java/com/core/engine/LaunchContract.kt`（**engine 模块**）新增：

| extra | 语义 |
| --- | --- |
| `SENA_NLS` | `sjis`(默认) / `gbk` / `utf8` |
| `SENA_LANG` | `jp`(默认) / `cn` / `tc`（不要沿用上游 Android 的 `CN` 默认值） |
| `SENA_INTEGER_SCALE` | bool，仅宿主呈现 |
| `SENA_DEBUG` | bool，日志/诊断 |
| `LAUNCH_MODE_SOFTPAL` | `internal.softpal` |

- `EngineLauncher.buildIntent`（`EngineLauncher.kt:1320-1458`）新增 `EngineType.SOFTPAL -> buildSenaIntent(...)`；`buildSenaIntent` 与 `buildFvpIntent` 同构，复用运行库 ensure 与 `needsAllFilesAccess`。
- App 在启动前拒绝与已有 SoftPAL 会话冲突的其他游戏（`SenaAlreadyRunning`）和不可用的存档目录（`SenaSaveLocationUnavailable`），并显示对应三语文案。宿主处理竞态下送达的重复 Intent，并在共用加载界面显示初始化失败。
- 实现沿用项目 minSdk 26，API 26 真机冒烟待验（见 §10）。

### 3.6 设置

- prefs 键（小写，与 FVP/XSYS 对齐）：`sena_nls` / `sena_lang` / `sena_integer_scale` / `sena_debug`；默认 `sjis` / `jp` / false / false。真实汉化样本需验证 `gbk` + `cn`。
- `EngineSettingsStore` + `EngineSettingsResolver.ResolvedEngineSettings`（现 `:407-533`）+ `EngineSettingsResolver.resolve`（`:56`）四处同步。
- 单游戏覆盖：`PerGameSettingsStore` 字段 + `GameOverridePartitions.TYRANO_KEYS`（现 `:216` 起）注册 `sena_*` 键（否则不识别），并加锚定测试。
- UI：**`EngineSettingsMenuActivity` 已不存在**，改为 `ui/settings/EngineSettingsKind.kt:9-33` 新增 `SOFTPAL`，并同步 `engineSettingsKindOf(:39-68)`；详情分块加在 `SettingsScreen.kt`；单游戏在 `PerGameSettingsScreen.kt` 加同名三态项；`EngineSettingsKindGraphicsTest` 与 `EngineType.graphicsFamily()` 的穷尽点一并补。
- 不做：音量/分辨率（无 ABI）。

### 3.7 存档

- `GameSaveManager.resolveSaveLocation` 增加 `EngineType.SOFTPAL` 解析至游戏根的 `save/`。游戏根需为可写目录，已有的 `save` 也须为可写目录。
- `supportsFileSaves`（现 `:1329-1336`）加入 `SOFTPAL`，从而获得导出/导入能力；**不新增独立存档开关**，在引擎设置与单游戏设置页写一句「不接管独立存档：存档由游戏目录 `save/` 承担」（Q5-A）。
- 启动前检查游戏根与存档目录的可用性，失败返回 `SenaSaveLocationUnavailable`。
- 存档同步：`supportsFileSaves` 使 SoftPAL 进入 WebDAV 同步候选。`EngineSessionRegistry` 记录 `:sena` 的游戏目录。WebDAV 复用从 Manifest 发现的宿主进程与按游戏 URI 登记的忙碌探测，见 §11。
- 旧档兼容：上游读取还会看 `root/data/`、`存档/`、`补丁/存档/`、`patch/save/`，portable 快照是 `*.sav`、不全是 `.dat`；只读不迁移，写入仍落 `save/`。导出/导入范围勿只按 `.dat` 过滤。

### 3.8 输入

- 装配点是 `InputRemapController.install(activity, container, gameId, theme, sink, engineDefaultsEnabled)`（`engine/src/main/java/com/core/input/InputRemapController.kt:337-348`），Router 由其内部创建；非 Web 的现成先例是 **Ethornell**（`EthornellActivity.java:226-227`），**FVP 未接 InputSink**。
- `SenaInputSink implements InputSink`（`send/releaseAll/performAction`）：canonical 键 → 上游键名；`sena_host_key` 在 Android 头已声明，`sena_host_mouse_button` 需自声明 `dlsym`（两者均导出）。缺失的符号只禁用其对应输入通道。
- 虚拟按键和手柄复用 `InputRemapController`，优先使用 `ROOT_URI` 作游戏标识；缺省时以游戏目录兜底。暂停时释放按住的触点和按键。
- 兼容边界：无文本输入 ABI、无滚轮、无双指手势（触摸只发左键）。

### 3.9 图形

- 按 Q4-A：M1 只做自建 `SenaFrameView` 的 `fit | integer` × `nearest | bilinear`；**v2 的「滤镜链无法复用」结论已失效**——现有 `FramebufferGraphicsProxy`（`engine/src/main/java/com/core/games/FramebufferGraphicsProxy.java:45-56`）已把 CPU RGBA8 上传 GLES 并复用 `GraphicsFilterPipeline`。M3 评估把 `SenaFrameView` 接入该代理/滤镜链，避免维护第二条呈现路径。
- 性能：1280×720×4≈3.7 MB/帧；按 60 fps 节流，复用 Bitmap 与 direct buffer；1080p 逻辑分辨率需另测内存峰值。
- 不在一期接入 Anime4K/VN-SR/CAS；若 M3 复用代理，再按 `GraphicsFilterChain` 的既有能力评估。

### 3.10 字体与许可（Q2-C）

- 事实：`crates/pal-vm/src/default.ttf` 是 MS PGothic（8,989,040 B，sha256 `113d9744…`），版权 RICOH/RYOBI IMAGIX，nameID 13 为微软标准字体许可，`fsType=0x0008`（仅文档可编辑嵌入）；Android 上 `SYSTEM_CJK_FONT_CANDIDATES` 不含 Android 路径（`font.rs:605-614`），运行时必回退内嵌字体。
- 决策（Q2-C）：**保留内嵌字体**，在 `engine/src/main/assets/sena/THIRD_PARTY_NOTICES.txt` 与 `README.md` 引擎条目标注「内嵌字体来源自上游 sena-rs，版权归 RICOH/RYOBI IMAGIX（MS PGothic）」；不在构建期剔除或替换，接受再分发合规风险。
- 若后续发布策略变化（例如上架渠道要求字体授权），必须重新评估本决策；M1 前把上述事实与风险写入 PR 说明与 release notes。
- MPL-2.0：固定 commit + `libsena.provenance.json`；`THIRD_PARTY_NOTICES` 附 MPL 全文与 kira（MIT/Apache）声明；README 引擎表与许可条目注明源码获取方式（Q8：不向上游提 issue，仅致谢/引用）。

## 4. 里程碑与验收

| 阶段 | 状态 | 内容与验收 |
| --- | --- | --- |
| M0 产物与门禁 | **已完成（2026-12-04）** | `cargo ndk -P 26 --locked` 重建并 strip；API 26、4×16KB、13 符号、NEEDED 纯系统库、xz 体积均已实测（§7）。本仓库已加入 `libsena.provenance.json`、`tools/sena/verify_provenance.py`、beta-release CI 步骤、NOTICES/LICENSE 文件 |
| M1 最小可跑 | **已实施** | Q6 由随库补丁解除。Koikake 标题→ADV、触摸和退出冒烟见 §11，多设备性能待验 |
| M2 设置/存档 | **已实施** | 4 项全局与单游戏设置、游戏目录存档和忙碌探测，真实存档槽位往返与 WebDAV 端到端待验 |
| M3 打磨/门禁 | **部分完成** | 输入接入、三语文案和构建门禁已实施，多设备矩阵、手柄实机与滤镜链待评估 |

JVM 回归（新增）：`EngineScannerSoftpalTest`（data/ 根/data.pac + UNKNOWN 边界）、`EngineSettingsResolver` 三级合并、`GameOverridePartitions` 键锚定、`EngineTypeAbbrTest` 既有断言。

## 5. 风险

| 风险 | 影响 | 缓解 |
| --- | --- | --- |
| 字体再分发（MS PGothic） | 合规 | Q2-C 已接受；NOTICES/README 标注来源；若发布策略变化立即重评（§3.10） |
| 无 pause/mute ABI | 后台音频无法暂停 | 随库补丁提供主混音静音 ABI，后台时钟仍由上游管理 |
| MPL-2.0 分发 | 合规 | 固定 commit + provenance；MPL 全文与源码获取方式；kira 等依赖声明 |
| API level | API 26 设备 | Q3-A：保持 26 + 真机 smoke；无证据时临时 29 类型化门禁 |
| 16KB | Android 15+ | M0 已确认 4×`0x4000`；以 `llvm-readelf -l` 为准，不以 zipalign 证明 |
| 扫描误判/漏判 | 入库失败 | 真实样本已验证 90 分支；96/92/86 分支待样本；`SYSTEM.INI` 不作为判据 |
| 帧泵性能 | 掉帧/发热 | 60 fps 节流、Bitmap 复用、direct buffer；1080p 另测 |
| 游戏根不可写 | 存档失败 | `SenaSaveLocationUnavailable` 类型化失败；只支持可写目录 |
| 存档同步 | 数据一致性 | Q5：复用 WebDAV 的宿主忙碌门禁，真实游戏端到端待验 |
| 上游 ABI 漂移 | 重编回归 | 固定 commit、必需符号子集校验、provenance 门禁 |
| 体积 | 约 98.4 MiB | 90 MiB 非硬门禁（CMVS 决策），记录累计体积（§8） |

## 6. 文件清单

**engine（新增）**
- `engine/src/main/cpp/sena_bridge.cpp`
- `engine/src/main/java/com/core/sena/{SenaActivity.java, SenaFrameView.java, NativeSena.java, SenaInputSink.java, SenaMessageBox.java}`
- `engine/src/main/jniLibs/arm64-v8a/libsena.so`（M0 产物）+ `libsena.provenance.json`
- `engine/src/main/assets/sena/{LICENSE-MPL-2.0.txt, THIRD_PARTY_NOTICES.txt}`（含字体来源标注）

**engine（修改）**
- `engine/src/main/cpp/CMakeLists.txt`（add_library + link + cxx_std_17）
- `engine/src/main/java/com/core/engine/LaunchContract.kt`（extras + launchMode）
- `engine/src/main/java/com/core/engine/EngineSessionRegistry.kt`（`HOST_SENA`）
- `engine/src/main/java/com/core/nativeplugin/NativeRuntimePack.kt`（`PACK_SENA`）
- `engine/src/main/AndroidManifest.xml`、`res/values/styles.xml`（`Theme.Softpal`）
- `engine/src/main/res/values{,-ja,-en}/strings.xml`
- `engine/consumer-rules.pro`

**app（修改）**
- `core/engine/EngineType.kt`
- `core/game/scan/EngineScanner.kt` + `app/src/test/.../scan/EngineScannerSoftpalTest.kt`
- `core/game/launch/{EngineLauncher.kt, LaunchResult.kt}`
- `core/engine/plugin/EnginePluginBootstrap.kt`（穷尽 when，必须加 `SOFTPAL -> return null`）
- `core/settings/{EngineSettingsStore.kt, EngineSettingsResolver.kt, PerGameSettingsStore.kt}`
- `core/game/storage/GameOverridePartitions.kt`（`sena_*` 键）
- `core/game/save/GameSaveManager.kt`
- `ui/settings/{EngineSettingsKind.kt, SettingsScreen.kt, PerGameSettingsScreen.kt}`
- `ui/engine/EngineScreen.kt`（`engineIconRes` / `engineTabOf` / `supportedEngines` 消费点）+ `app/src/main/res/drawable-nodpi/ic_engine_card_softpal.png`
- `ui/game/GameScreen.kt`（`coverColor()` 穷尽 when）
- `ui/common/LaunchErrorMessages.kt` + `app/src/main/res/values{,-ja,-en}/strings.xml`
- `app/build.gradle.kts`（`bundledEngineRuntimePacks`）

**docs / CI**
- 本文、`SPEC.md`（引擎表、存档边界）、`docs/应用持久化数据清单.md`（运行库分片、`<游戏根>/save`）、`CONTEXT.md`（内置引擎表）、`CHANGELOG.md`、`README.md`（引擎表 + 许可/字体来源）
- `tools/sena/verify_provenance.py`、`.github/workflows/android-beta-release.yml`（sena 产物校验步骤）

## 7. M0 实测记录（2026-12-04）

```bash
cd /Volumes/HUAWEI-M2LITE/app/sena-rs
ANDROID_NDK_HOME=$HOME/Library/Android/sdk/ndk/28.0.13004108 \
  cargo ndk -t arm64-v8a -P 26 -o /tmp/sena-m0 build --locked -p pal-vm --lib --release
# /tmp/sena-m0/arm64-v8a/libpal_vm.so → 复制为 libsena.so → llvm-strip --strip-unneeded
```

| 项 | 实测 |
| --- | --- |
| 上游 HEAD | `5ea58b0`（2026-12-01，构建前 `git status` 干净） |
| 工具链 | cargo 1.96.0 / cargo-ndk 4.1.2 / NDK 28.0.13004108（`-P 26`） |
| 未 strip / strip 后 | 24,930,744 B / **20,401,096 B** |
| `libsena.so` sha256（strip） | `bf65b8217538f7f71b443696bc865a16af161bb3b27d85b122f3b8f9e15a166e` |
| `.note.android.ident` | 首 DWORD `0x1a` = **API 26**；构建串 `r28`、NDK `13004108` |
| LOAD 对齐 | 4 个 LOAD 全部 `0x4000`（16 KB） |
| NEEDED | `liblog.so` / `libdl.so` / `libandroid.so` / `libaaudio.so` / `libm.so` / `libc.so` |
| 导出（必需） | 13 个 `sena_android_*` 全部存在；`sena_host_key` / `sena_host_mouse_button` 存在 |
| 导出（额外） | `sena_host_save/load_checkpoint`、`sena_game_name_from_dir`、`sena_game_cover_path_from_dir`/`mime`、`sena_host_scene_*`、`sena_ios_*`、`sena_pump_*`、`sena_run_entry*`；`host-audio` 符号缺省（未启用特性） |
| 体积 | `xz -9e` 6,433,548 B；`xz -9` 6,431,244 B |
| 内嵌字体 | `crates/pal-vm/src/default.ttf` 8,989,040 B；sha256 `113d9744…`；MS PGothic（fsType=8） |

说明：本次产物仅在 `/tmp/sena-m0`，未写入仓库；v2 的 2026-11-05 试构建（`7f633db`，20.20 MB / 6.09 MiB）已被本记录取代。

## 8. 体积预算（已关闭）

- 90 MiB 已由 2026-11-08 CMVS 决策确认**不作硬门禁**，并明确按「CMVS ≈92.3 MiB + SoftPAL ≈98.4 MiB」记录累计体积。
- 本方案 M0 实测 xz 6.14 MiB，与上述结论一致；不再保留「仅 SoftPAL 首用下载」「削减其它运行时」两个选项。

## 9. 决策记录（2026-12-04，用户确认）

| 编号 | 决策 |
| --- | --- |
| Q1 | **A**：先 M0 产物验证，再定稿 v3（已完成） |
| Q2 | **C**：保留内嵌 MS PGothic，不 patch；仅在 NOTICES/README 标注来源自上游，接受再分发风险 |
| Q3 | **A**：保持 minSdk 26，M1 前做 API 26 真机 smoke；无设备证据时临时 29 类型化门禁 |
| Q4 | **A**：M1 自建 `SenaFrameView`（fit/integer × nearest/bilinear）；M3 再评估复用 `FramebufferGraphicsProxy`/滤镜链 |
| Q5 | **A**：存档只做 `<游戏根>/save`、旧档只读、手动导入导出；自动同步等 `:sena` 忙碌探测后再评估 |
| Q6 | **C 已由本地 patch 解除**：本地补丁新增 `sena_host_set_audio_paused`（kira 主轨静音），宿主 `onPause`/`onResume` 静音/恢复，不再阻塞 M1 |
| Q7 | 真实样本：`/Volumes/HUAWEI-M2LITE/game/想要传达给你的爱恋`（已核对 90 分支与 `SYSTEM.INI` 无标记） |
| Q8 | 不向上游提 issue；README/THIRD_PARTY_NOTICES 标注来源与致谢/引用即可 |

## 10. 待验收

1. API 26 真机冒烟。当前实现仍允许 API 26，现有设备记录来自 API 36。
2. 扫描 96/92/86 分支的真实样本。合成夹具覆盖判据与优先级。
3. 真实存档槽位导出、导入、继续游玩与 WebDAV 同步往返。
4. 后台音频听感、虚拟按键和手柄实机、多设备矩阵。

## 11. 实施与验收记录（2026-12-04）

- 上游：本地 patch `tools/sena/patches/0001-audio-master-mute.patch`（`sena_host_set_audio_paused`，kira 主轨静音、不停止播放）；产物 strip 20,402,632 B，sha256 `681b385b…60fd`，xz 6.14 MiB；`tools/sena/verify_provenance.py --local-static` passed。
- 构建：`./gradlew :app:assembleDebug --no-daemon` **成功**（APK 143,365,249 B，含 `assets/engine-runtime/sena.zip.xz`）。
- 门禁：三语言 strings 键齐平；`check-hardcoded-ui-strings` / `check-motion-boundaries` / `check-shelf-book-boundaries` 全部通过。
- JVM：SoftPAL 相关 5 个用例通过；`:app:testDebugUnitTest` 全量通过；`graphicsResourcesRegression` 26 项 PASS；`:engine:testDebugUnitTest` 1007 项中仅未改动的 `RpgMakerStorageCommitTest` 目录锁用例偶发失败（两次运行失败点不同，判定为既有 flaky）。
- 设备（TB375FC，API 36，真实 Koikake `/sdcard/Download/Koikake`，`gbk`/`cn`）：手动安装 app/test APK → `appops set MANAGE_EXTERNAL_STORAGE allow` → `am instrument`。
  - `SenaHostDeviceTest` **OK**：create 登记、首帧非黑、触摸、退出与登记清理通过。该轮连续注入两次返回，只验证了退出，未在第一次返回后检查宿主是否仍在，日志持续 `step ms≈28 status=0`。
  - `SenaLifecycleDeviceTest` **OK**：HOME 后 `pause audio=true`、恢复后 `resume audio=true`，宿主存活；物理 Enter `routed=false`（remap 默认无绑定，虚拟按键可配）；退出清理通过。
  - `SenaTitleAdvanceDeviceTest` **OK**：CAUTION 多页 → 标题（GAME START/DATA LOAD/EXTRA/SYSTEM/END）→ 移动指针并双击 GAME START → 黑场过渡 → 卧室场景 + 对话框（「昔から、…」），标题→ADV 链路验证通过。
  - 注意：`connectedDebugAndroidTest` 每次重装会改 UID/丢 All-files 权限，复跑必须手动安装+授权+`am instrument`。
- 存档：真实样本下引擎已生成 `<游戏根>/save/sena_rs/{system.ini,system_mem.bin,read_lines.bin}`，与 `softpalSaveLocation`/`supportsFileSaves` 一致；存档槽位导出/导入/继续的真实游戏往返未验证（需游戏内菜单自动化）。
- 门禁补充：`verify_provenance --local-static --apk app-debug.apk` **passed**（APK 内 `assets/engine-runtime/sena.zip.xz` 字节一致）；`:app:lintDebug` 通过；`:engine:lintDebug` 仍报 54 个既有错误（无 sena 条目；SenaActivity 仅 1 条与其他宿主相同的 ClickableViewAccessibility 警告）。
- 设置入口修复（2026-12-05）：SoftPAL 未加入 `builtinDialogEntries`，引擎卡片 `enabled=false`，全局设置弹窗不可达；已补 `sena-rs / SoftPAL` 内置条目。单游戏页在 debug 包因巨型 Composable lambda 捕获超过 JVM 参数上限触发 `VerifyError`；已用 `SenaOverrideDraft` holder + `SenaPerGameSettingsSection` 子 Composable 收敛捕获。全局页与单游戏页截图均确认四项设置渲染。
- 全屏修复（2026-12-05）：宿主增加 `WindowInsetsControllerCompat` + legacy `FLAG_FULLSCREEN`/`IMMERSIVE_STICKY` 与短边挖孔配置；真机 `screencap` 实时画面确认状态栏/导航栏隐藏（`UiAutomation.takeScreenshot` 仍带系统栏，属采集差异）。
- 同步门禁复核（Q5）：`SaveSyncRuntime` 从 Manifest 识别 `:sena`，以 `ROOT_URI` 登记活动会话；宿主身份或记录缺失时按忙碌处理。SoftPAL 沿用通用 WebDAV 同步路径和忙碌门禁，尚无 SoftPAL 存档同步的设备端到端记录。
- 审查修复复验（2026-12-05，TB375FC / API 36）：在隔离包中使用 Koikake 副本运行五项 Sena 设备用例，全部通过。宿主用例确认黑边抬手发送 `CANCEL`、重复 Intent 保留原会话、首次返回后保持运行、二次返回后清理登记并写入新的闭合时长检查点。后台静音及恢复日志通过，已人工核对标题进入 ADV 和两处设置页的四项选项。未传 opt-in 时，设置用例按前置条件跳过。
- 统一加载界面复验（2026-12-05，TB375FC / API 36）：使用隔离包及 Koikake 副本运行六项 Sena 设备用例，全部通过。实机截图确认启动频谱、游戏名和本地化失败页。设备用例验证游戏首帧到揭层的顺序、失败时结算游玩时长及双返回退出。关闭系统动画后复跑正常启动，首帧仍能解除遮罩。
- kanoimo 样本扫描与启动冒烟（2026-12-11，TB375FC / API 36）：`カノジョの妹のあざと誘惑～純愛なんてゴミですよ先輩～`（根 `data.pac`/`csv.pac` + 根下 `dll/Pal.dll`）经应用扫描以 SOFTPAL/90 入库，书页显示 SoftPAL 与累计时长；内置宿主 `create ok`、`first game frame drawn`，渲染 Caution → 标题并稳定约 29 fps。标题主菜单（START/LOAD 等）常态 alpha=0、悬停才显示，位于逻辑坐标 y=580–660；可见的 Clothing/Underwear/Naked 是服装按钮。点击逻辑坐标 (300,620) 的 START 后进入启动流程，但引擎约 1.5 秒后以 `script stack overflow at pc=0x000E64E0, limit=65536` 终止，macOS 桌面宿主以同一数据同帧复现，故未进入 ADV；存档往返与多机型未验收。样本 `dll/Pal.dll` SHA-256 `7e2e0280…a1f0` 不属于上游已逆向的 Koikake/reference/Totsulover 构建。
- 未覆盖项目见 §10。
