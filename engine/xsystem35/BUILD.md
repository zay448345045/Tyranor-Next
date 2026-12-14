# xsystem35（System 3.x）内置引擎 —— 预构建与构建剧本说明

本目录是 TyranorNext 内置 **System35（xsystem35-sdl2）** 引擎的预构建剧本与溯源材料
（M0 阶段产物）。方案见 `docs/System35-xsystem35-引擎接入方案.md`。

- 引擎运行库（`libxsystem35.so` 等）**预构建入库** `engine/src/main/jniLibs/arm64-v8a/`，
  与 `librfvp.so` / `libsiglus.so` 同模式；Gradle 不参与原生构建。
- **xsystem35 源码与依赖源码不随主仓分发**：源码来源为 fork
  `Weiss-UltimateSavior/xsystem35-sdl2`（固定 commit），依赖由 `scripts/build-xsys35.sh`
  按 SHA1 下载到**仓库外**构建目录（默认 `${TMPDIR:-/tmp}/xsys35-build`，可用 `--build-dir` 覆盖）。
- 主仓只保留：预构建 `.so`、构建剧本（`android-host/`）、`patches/`、app32 生成脚本（`scripts/`）、
  字体与编解码器许可文本（`licenses/`）、内置字体资产（`engine/src/main/assets/`）与本文档。

主仓目录布局：

```
engine/xsystem35/
├── android-host/CMakeLists.txt  ← 本项目 Android 构建剧本（等价上游 android/app/jni/CMakeLists.txt）
├── patches/                     ← 对 SDL2 依赖的最小 patch（构建时对干净源顺序重放）
├── source-patches/              ← 对 xsystem35 源码自身的补丁（本项目维护，上游不收，见 §3.5）
├── scripts/build-xsys35.sh      ← 一键可复现构建（依赖下载 + 源码 + patch + 构建 + 入库）
├── scripts/sync-app32-java.sh   ← 生成 org.libsdl.app32 Java 层
├── licenses/                    ← 随二进制分发的字体/编解码器许可文本
└── BUILD.md                     ← 本文档
```

---

## 1. 上游基线

| 项 | 值 |
| --- | --- |
| 本地构建来源（fork） | <https://github.com/Weiss-UltimateSavior/xsystem35-sdl2> |
| 固定 commit | `021536ffe8a0ec09cfd2ff6a75d276fe1744c290`（2026-10-19，"Add SDL3 support alongside SDL2"；Android 仍支持 SDL2 的最后一个提交，之后上游 `b1ca15a` 起 Android 改为 SDL3-only） |
| 上游仓库 | <https://github.com/kichikuou/xsystem35-sdl2>（fork 当前与该 commit 内容一致，不含源码改动） |
| 引擎版本 | `XSYSTEM35_VERSION = "2.20.0"`（根 `CMakeLists.txt`） |
| 许可 | GPL-2.0-or-later（`COPYING`，随 fork 提供） |

> **修改声明**：App 侧对上游的改动分三处——
> `patches/`（SDL2 依赖的 JNI 前缀 app32 化）、`source-patches/`（xsystem35 源码自身的健壮性与 GBK 支持，
> 上游不收这类改动，由本项目维护，见 §3.5）、以及构建参数（产物重命名 / 依赖裁剪 / libwebp 静态化，
> 见 §5.4）。fork 本身不承载修改（保持与上游该 commit 逐字一致）。

---

## 2. 源码与依赖来源（均不随主仓分发）

`scripts/build-xsys35.sh` 全自动完成到仓库外构建目录（默认 `${TMPDIR:-/tmp}/xsys35-build`）：

### 2.1 源码获取

- `--src <path>`：使用本地 xsystem35 checkout（审核/复现时复用已有仓库）；
- 缺省：`git clone https://github.com/Weiss-UltimateSavior/xsystem35-sdl2`
到 `<build-dir>/xsystem35-src` 并 `git checkout --detach 021536f…`；
  目录已存在时改为 `git fetch origin` + checkout 同一固定 commit。

### 2.2 依赖下载（SHA1 校验，失败即退出；已存在且校验通过则跳过）

全部来自官方发布 tar 包，tar 包缓存在 `<build-dir>/downloads/`，解压为
`<build-dir>/third_party/<目录>`：

| 目录 | 上游 tar 包 | URL | SHA1（校验通过） |
| --- | --- | --- | --- |
| `SDL2/` | `SDL2-2.32.10.tar.gz` | <https://github.com/libsdl-org/SDL/releases/download/release-2.32.10/SDL2-2.32.10.tar.gz> | `ce98fa93e31836a751feca374ab28a0770b63c16` |
| `freetype/` | `freetype-2.14.3.tar.gz` | <https://downloads.sourceforge.net/project/freetype/freetype2/2.14.3/freetype-2.14.3.tar.gz>（备选 <https://download.savannah.gnu.org/releases/freetype/freetype-2.14.3.tar.gz>） | `a911f65c6355ddcf7aaba46e250dbc00f67e1678` |
| `SDL2_mixer/` | `SDL2_mixer-2.8.0.tar.gz` | <https://github.com/libsdl-org/SDL_mixer/releases/download/release-2.8.0/SDL2_mixer-2.8.0.tar.gz> | `a58c69f9d00e44833b9e00e1adb58d85759ca499` |
| `libwebp/` | `libwebp-1.5.0.tar.gz` | <https://storage.googleapis.com/downloads.webmproject.org/releases/webp/libwebp-1.5.0.tar.gz> | `b21aa842136dc59a72a38776a5aa73f4d0b00ac5` |

> **Windows 解压坑**：`SDL2_mixer-2.8.0.tar.gz` 里的 `Xcode/macOS/*.framework` 是符号链接，MSYS `tar`
> 会报 `Cannot create symlink …` 并以非零退出，脚本随即 die。构建不需要该目录，先手工解压并排除它，
> 让脚本走「复用已解压依赖」：
>
> ```bash
> cd <build-dir>/third_party
> tar -xzf ../downloads/SDL2_mixer-2.8.0.tar.gz --exclude='SDL2_mixer-2.8.0/Xcode/*' -C .
> mv SDL2_mixer-2.8.0 SDL2_mixer
> ```
>
> 依赖 tar 包本身仍按上表 SHA1 校验，排除的只是不参与构建的 Xcode 工程。

依赖就位后整个构建过程不再联网（`android-host/CMakeLists.txt` 不使用 FetchContent 下载，
libwebp 由 `FETCHCONTENT_SOURCE_DIR_LIBWEBP` 指向本地目录，见 §5.4）。

### 2.3 patch 应用

构建脚本对 `<build-dir>/third_party/SDL2` 按文件名顺序应用 `patches/*.patch`：
补丁只对「从缓存 tar 包重新解压出的 pristine 源」重放（先 `git apply --check`，无 git 时
`patch --dry-run`），应用后做落点内容复核并写 marker（patch 内容 + SDL2 tar SHA1 的哈希）；
重复运行时 marker 与内容复核均通过才跳过。

> 不用 `patch` 的「已应用」探测：macOS 自带 Apple patch 在批处理模式下会把不适用的方向
> 自动翻转、`--dry-run` 也返回成功（实测），无法可靠判断源是否已打补丁；`git apply --check`
> 无此问题（本流程实测会正确拒绝已应用/未应用的错误方向）。

**补丁文件必须保持 LF**：两个补丁目录各有一份 `.gitattributes` 声明 `*.patch -text`。
被打补丁的源（SDL2 解压 tar、xsystem35 checkout）都是 LF，工作区若被 `core.autocrlf` 转成 CRLF，
`git apply` 会因上下文行尾不匹配而失败（Windows 上实测：`patch -p1` 会「Stripping trailing CRs」
自行容错，`git apply` 不会）。

### 2.4 工具链

| 工具 | 版本/路径（脚本默认，可用参数覆盖） |
| --- | --- |
| NDK | `~/Library/Android/sdk/ndk/28.0.13004108`（r28；`--ndk`） |
| CMake | `~/Library/Android/sdk/cmake/3.31.1/bin/cmake`（SDK 自带；`--cmake`；**不要**用 homebrew cmake 4.x，旧工程策略会失败） |
| Ninja | 同上目录（SDK 自带，脚本自动加入 PATH） |
| SDK 根 | `$ANDROID_SDK_ROOT` / `$ANDROID_HOME` / `~/Library/Android/sdk`（`--sdk`） |

---

## 3. patch 清单（`patches/`）

构建时这些 patch 由 `build-xsys35.sh` 应用到仓库外的干净 SDL2 源；本目录文件即唯一定义，
不会在源码树里「已应用后再分发」。

### 3.1 `0001-sdl2-jni-prefix-app32.patch` —— SDL2 JNI 类前缀 app32 化

改 `third_party/SDL2/src/core/android/SDL_android.c`：

1. `#define SDL_JAVA_PREFIX org_libsdl_app` → `org_libsdl_app32`（JNI 符号名统一由该宏派生）；
2. `JNI_OnLoad` 中 4 处硬编码 `"org/libsdl/app/…"` register_methods 字符串 →
   `"org/libsdl/app32/…"`（SDLActivity / SDLInputConnection / SDLAudioManager / SDLControllerManager）。

原因：APK 内 ONS 插件使用 SDL2 **2.26.3** 的 `org.libsdl.app` Java 层，其 `onCreate` 版本硬校验
与 2.32.10 native 必然冲突；本引擎的 Java 层整包改名为 `org.libsdl.app32`（见 §4），native 侧前缀
必须同步改，否则 `RegisterNatives` 找不到类。

### 3.2 `0002-sdl2-hidapi-jni-prefix-app32.patch` —— HIDAPI JNI 前缀同步

改 `third_party/SDL2/src/hidapi/android/hid.cpp` 的 `SDL_JAVA_PREFIX`（同上改 `org_libsdl_app32`）。

**为什么必须改**（方案 §3.4 的「宏 + 4 处字符串」清单之外，但属同一改名面）：
`src/hidapi/android/hid.cpp` 用**符号名**（非 RegisterNatives）导出
`Java_org_libsdl_app_HIDDeviceManager_*`；而 `SDLActivity.onCreate` 无条件调用
`HIDDeviceManager.acquire(this)`，其构造函数第一行即 `HIDDeviceRegisterCallback()`（native）。
若前缀不改，app32 Java 层启动即 `UnsatisfiedLinkError` 崩溃。SDL2 2.32.10 的完整改名面为
**2 个宏 + 4 处字符串**（`grep -rn 'org_libsdl_app' <build-dir>/third_party/SDL2/src/` 复核穷尽，
仅剩 `src/video/android/SDL_androidevents.c` 一处**注释**提及旧名，无功能影响）。

### 3.3 重新应用（手工）

对官方 pristine 源（`<build-dir>` 为构建目录，默认 `${TMPDIR:-/tmp}/xsys35-build`）：

```bash
cd <build-dir>/third_party/SDL2
patch -p1 < <repo>/engine/xsystem35/patches/0001-sdl2-jni-prefix-app32.patch
patch -p1 < <repo>/engine/xsystem35/patches/0002-sdl2-hidapi-jni-prefix-app32.patch
```

或直接重跑 `scripts/build-xsys35.sh`（自动按序重放；已应用即跳过）。

### 3.4 不落 patch 的改名（在 `android-host/CMakeLists.txt` 里做）

- `libSDL2.so` → **`libSDL2x.so`**：`set_target_properties(SDL2 PROPERTIES OUTPUT_NAME SDL2x)`。
  实测 SONAME = `libSDL2x.so`（`llvm-readelf -d`），无需额外 `-Wl,-soname` 修正。
- `libSDL2_mixer.so` → **`libSDL2_mixer_xs35.so`**：同法改 `OUTPUT_NAME`，实测 SONAME 一致。

原因：APK 内 ONS 插件自带 SONAME `libSDL2.so`（2.26.3），同名会导致动态链接解析歧义。

### 3.5 源码自身补丁（`source-patches/`，本项目维护）

`patches/` 改的是 SDL2 依赖；`source-patches/` 改的是 **xsystem35 源码本身**。
上游 `kichikuou/xsystem35-sdl2` 不接受这类改动（同生态的 Aether 与 AliceHub 也都各自维护补丁自用，
先例见 `nunuhara/xsystem4#397`、`kichikuou/xsystem35-sdl2#85` 均因体量过大被关），
所以补丁由本项目维护，构建时对固定 commit 重放，上游推进基线时由我们 rebase。

`build-xsys35.sh` 在 checkout 固定 commit 之后、cmake 配置之前顺序应用 `source-patches/*.patch`：

| patch | 作用 |
| --- | --- |
| `0001-scenario-page-bounds.patch` | 页边界成为权威：`sl_getc` 越界即致命并报 page/offset/size，`sl_jmpNear` 验界，`sl_jmpFar2` 越界夹回页入口，`*At` 防溢出、越界返回 0，`message()`/`strbuf` 按需增长，`sl_init` 处理 page 0 失败 |
| `0002-fatal-error-logging.patch` | `sys_error()` 先写日志再弹框（Android 上弹框是 no-op，致命原因会彻底消失） |
| `0003-ain-loader-bounds.patch` | `s39ain_init()` 全部读操作由带边界的游标完成；尾部 4 字节显式清零；`malloc` 判 NULL；失败时 `free` 并清零结构体 |
| `0004-gbk-encoding.patch` | `CharacterEncoding` 增加 GBK；`gbk2utf`/`utf2gbk` 镜像 SJIS 那对；`codeconv` 任意两编码经 UTF-8 互转；`gbk_table.h` 单向码表、反向表首次使用时构建 |
| `0005-gbk-integration.patch` | 三处探测点（`.ain` MSGI 表、首条执行的消息、窗口标题）接入编码判定，均在 `sys_isCharacterEncodingLocked()` 之下；`cmd_check.c` 游程解码增加 GBK 分支；字体侧优先选带简体覆盖的系统字体（以 `这` U+8FD9 判定） |
| `0006-review-hardening.patch` | 收尾复审指出的悬空指针与编码边界（见下） |
| `0007-undecided-run-and-string-buffers.patch` | 未决窗口：GBK 首字节 `0xA1–0xDF` 的尾字节是 ASCII 时 Shift_JIS 会提前结束游程，把正文当命令执行。`cjk_run_reads_as_gbk()` 判定这一条游程是否按 GBK 配对（≥2 个歧义对、每对后接正文、空格跳过、判定 YES 或「GBK 零错而 SJIS 出错」）；判定成立后还要 `sys_claimEncodingProbe(false)` 成功才切换会话编码（不锁），已判过 YES/NO 的会话不再被后来的歧义游程改写。另修 `commands2F8A`/`commands2F8B` 的连续取串悬垂指针，并删除未接线的 `CHS.TBL` 重映射 | `0001`、`0004`、`0005`、`0006` |
| `0008-post-switch-single-byte-and-pivot-guard.patch` | 会话已切到 GBK 后不再用 `gbk_run` 强制配对：`0x80`（GBK 单字节欧元）之后的下一个字节（如 `]` 命令）会被吞进正文；只按 `CHECKGBK1BYTE` 取尾字节。`codeconv` 的 GBK↔SJIS 在 UTF-8 中转分配失败时返回 NULL，不再把 NULL 交给下一个转换器 | `0004`（codeconv）、`0007`（gbk_run） |

`0006` 修的是复审在 `0001`/`0003`/`0004`/`0005` 里查出的具体缺陷，保持原补丁边界不变：

- `cmdu.c` 的 `commandUP3` / `commandUP` 连续两次 `sl_getString()` 共用同一块可增长缓冲，
  第二次的 `realloc` 会让第一个指针失效，而 `TRACE_UNIMPLEMENTED` 仍把它交给 `sys_message`；
  改为先复制第一个串再读第二个，用完 `free`。
- `v_set_names()` 从 VARI 段挪到全部表解析成功之后：`ain_discard()` 会连名称字符串所在的
  `buf` 一起释放，提前发布会在失败路径上留下悬空名称指针。
- GBK 扩展区字符（如「龘龜」= `FD 93 FD 94`）没有 GB2312 证据但 GBK 能完整解析、Shift_JIS 明确出错，
  旧规则拒绝；补上「GBK 全通 + Shift_JIS 出错 + 无半角假名」这条判据。
- 单个歧义两字节序列不再改判 UTF-8：`ﾂｰ` 的 `C2 B0` 在 UTF-8 里是 `°`，同时又是合法 Shift_JIS。
- `utf2gbk` 把 U+20AC 编成单字节 `0x80`（解码端已映射，反向表只有双字节，用户输入的「€」原会变 `?`）。
- 字体：`.xsys35rc` 指定的字体已覆盖简体时不再被系统字体顶掉；候选字库里没有探测字形时不再缓存
  「第一个能打开的 face」，让后面的候选还有机会。
- 探测按探测点每会话各做一次（消息路径与消息分发共享状态），`ZU` 走加锁入口，游戏内重启按
  `default_encoding` 恢复并同步字体。

**幂等**：脚本不靠「反向还原」判断已应用状态（补丁之间有先后依赖，判断不可靠），
而是「先回到 pristine 再正向应用」——自动克隆的源码目录由脚本独占，直接 `git checkout -- .` +
`git clean -fd` 回到固定 commit。

`--src` 交来的目录只用于校验干净与取基准 commit，**不在它上面打补丁**：打完它就脏了，同一个
`--src` 第二次运行会因为「含未提交改动」被拒，连首次只是 cmake 失败都重试不了。脚本改在
`<build-dir>/xsystem35-work` 建一个独立 git worktree 来应用补丁和构建，删掉 worktree 不碰
用户 checkout 里的任何东西。原 checkout 有未提交改动或未跟踪文件时仍然拒绝并说明原因。

**上游推进基线时**：把补丁 rebase 到新 commit，用新的 `--src` 干净 checkout 重跑
`git apply --check`，然后按 §6 复核产物。补丁无法应用时脚本会在 `cmake` 之前失败并指明是哪一个，
不会带着半套补丁继续构建。

**来源**：`0004` / `0005` 的转码与探测实现取自 [AliceHub](https://github.com/TomorrowX6/AliceHub)
的 xsystem35（GPL-2.0-or-later，与本项目一致），`0001` / `0002` / `0003` / `0006` / `0007` 由本项目编写。详见 `source-patches/README.md`。

---

## 4. app32 Java 层（`engine/src/main/java/org/libsdl/app32/`）

由脚本从上游 SDL2 源生成，**不要手工编辑**：

```bash
engine/xsystem35/scripts/sync-app32-java.sh
```

- 源解析（按优先级）：
  1. `--sdl2-src <path>` / 环境变量 `SDL2_SRC`（本地 SDL2 源，含
     `android-project/app/src/main/java/org/libsdl/app/*.java`；也接受直接指向该 java 目录）；
  2. `engine/xsystem35/third_party/SDL2`（若本地存在）；
  3. 自动下载 `SDL2-2.32.10.tar.gz` 到临时目录（SHA1 `ce98fa93e31836a751feca374ab28a0770b63c16`
     校验通过后使用，用完清理）。
- 源文件为 9 个 `*.java`；
- 转换：`package org.libsdl.app;` → `org.libsdl.app32;`，全文 `org.libsdl.app` → `org.libsdl.app32`；
- 输出：`engine/src/main/java/org/libsdl/app32/*.java`（可重复执行，脚本先清空输出目录再生成）；
- 复核：`grep -rn "org\.libsdl\.app\b" engine/src/main/java/org/libsdl/app32/` → 0 行；
- 同步校验：`bash engine/xsystem35/scripts/sync-app32-java.sh --check` → 「check passed」
  （生成到临时目录逐文件比对，不写仓库文件；有差异即 exit 1；重构后实测经由「下载 fallback」路径通过）。

---

## 5. 构建（预构建入库）

### 5.1 一键构建（推荐）

```bash
# 默认：clone fork + 下载依赖到 ${TMPDIR:-/tmp}/xsys35-build，产物复制到 jniLibs
bash engine/xsystem35/scripts/build-xsys35.sh

# 复用本地 checkout、只构建到仓库外目录（审核/复现用，不动 jniLibs）
bash engine/xsystem35/scripts/build-xsys35.sh \
    --src /path/to/xsystem35-sdl2 --out "$TMPDIR/xsys35-verify-out"

# 其它参数：--build-dir / --sdk / --cmake / --ndk / --jobs / --clean（--help 查看全部）
```

脚本流程：依赖下载（SHA1）→ 对干净 SDL2 应用 patch → 源码（clone/checkout 固定 commit）→
按编号顺序应用八个源码补丁 → cmake 配置 → 构建 → `llvm-strip --strip-unneeded` → 打印三个产物
SONAME/NEEDED 与 SHA256。

源码补丁的落点取决于源码来源：`--src` 交来的 checkout **只作基准**，补丁打在
`<build-dir>/xsystem35-work` 独立 worktree 里；缺省 clone 到 `<build-dir>/xsystem35-src` 时，
该目录由脚本独占，重跑先 `git checkout -- .` + `git clean -fd` 回到 pristine 再原地重放。

输出：默认只把 `libxsystem35.so` 复制到 `engine/src/main/jniLibs/arm64-v8a`（两份 SDL2 库保留
入库版本，避免覆盖 System4 的 `SDL2X_SO_SHA256` 门禁）；`--out` 指向 jniLibs 之外的目录时复制
三个产物供审核。源码、依赖、构建树与中间件全部位于仓库外。

### 5.2 等价手工命令

优先使用 §5.1 的一键脚本；下面的手工流程是它的等价展开，用于审计或改动依赖版本时对照。
以下命令**用 bash 执行**（用到 `pipefail`），工作目录是仓库根。手工流程不提供脚本的幂等性：
每一步都假定输入是 pristine 的——

- 源码必须是固定 commit `021536f` 的干净 git checkout（无未提交改动、无未跟踪文件）；
- `DEPS` 必须是**刚刚从 §2 的 tar 包解压出来**的目录。直接复用 §5.1 脚本的 `<build-dir>/third_party`
  会在第一条 `git apply --check` 上失败——那里已经打过补丁，脚本靠 marker 与重解压保证幂等，手工流程没有。

任何 `git apply --check` 或 `git apply` 失败都必须立即停止（`set -e` 负责），不能继续构建或复制产物。
本流程的产物与 §6 记录的入库产物**逐字节相同**的前提是带上同一组复现开关（见下方 cmake 行），
否则只能作为审核对照，不能覆盖 `jniLibs`。

```bash
set -euo pipefail

NDK=~/Library/Android/sdk/ndk/28.0.13004108
CM=~/Library/Android/sdk/cmake/3.31.1/bin/cmake
BUILD=/tmp/xsys35-build/build               # 任意仓库外目录
SRC=/path/to/xsystem35-sdl2                 # 固定 commit 的干净 fork checkout
DEPS=/path/to/third_party                   # 含 SDL2/freetype/SDL2_mixer/libwebp 的目录

# 先建目录再规范化：`test -e "$BUILD/../x"` 在 $BUILD 还不存在时恒假，
# 会漏掉「已登记的 worktree 还在、$BUILD 已被删」的残留，随后 worktree add 退出 128；
# 同时避免 `..` 进到产物里的源码路径字符串。
mkdir -p "$BUILD"
BUILD="$(cd "$BUILD" && pwd -P)"
SRC_WORK="${BUILD}-work"   # 每个构建目录独立，避免不同 --build-dir 共用同一个 worktree

# 对 pristine SDL2 应用依赖补丁（DEPS 必须是刚解压的干净依赖）。
for p in "$PWD"/engine/xsystem35/patches/*.patch; do
  (cd "$DEPS/SDL2" && git apply --check "$p")
  (cd "$DEPS/SDL2" && git apply "$p")
done

# 固定基线建独立 worktree；SRC 保持干净，便于审计与重试。
# 残留目录的归属交给 git 判断：`worktree remove` 只删本仓登记的 worktree，未登记时返回 128，
# 因此用 `|| true` 兜住后显式 prune + 检查；不要用 `worktree list` 的字符串比路径（Windows 上格式不同）。
git -C "$SRC" diff --quiet --ignore-submodules=all HEAD \
  || { echo "error: $SRC 有未提交改动，不能作为基准" >&2; exit 1; }
test -z "$(git -C "$SRC" ls-files --others --exclude-standard)" \
  || { echo "error: $SRC 有未跟踪文件，不能作为基准" >&2; exit 1; }
if [ -e "$SRC_WORK" ]; then
  git -C "$SRC" worktree remove --force "$SRC_WORK" 2>/dev/null || true
  [ -e "$SRC_WORK" ] && { git -C "$SRC" worktree prune; }
  [ -e "$SRC_WORK" ] && { echo "error: $SRC_WORK 已存在且不是本仓登记的 worktree，请手工删除或换 --build-dir" >&2; exit 1; }
fi
git -C "$SRC" worktree add --force --detach "$SRC_WORK" 021536ffe8a0ec09cfd2ff6a75d276fe1744c290
for p in "$PWD"/engine/xsystem35/source-patches/*.patch; do
  git -C "$SRC_WORK" apply --check "$p"
  git -C "$SRC_WORK" apply "$p"
done

# 复现开关：抹平源码/依赖路径，并去掉链接器 build-id，否则换机/换 --build-dir 就换字节。
# 少了这两组，产物与 §6 的 SHA-256 不一致，不能覆盖入库文件。
PATH=~/Library/Android/sdk/cmake/3.31.1/bin:$PATH $CM -S engine/xsystem35/android-host -B "$BUILD" -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_C_FLAGS="-ffile-prefix-map=$SRC_WORK/=/xsys35/src/ -fmacro-prefix-map=$SRC_WORK/=/xsys35/src/ \
-ffile-prefix-map=$DEPS/=/xsys35/third_party/ -fmacro-prefix-map=$DEPS/=/xsys35/third_party/" \
  -DCMAKE_CXX_FLAGS="-ffile-prefix-map=$SRC_WORK/=/xsys35/src/ -fmacro-prefix-map=$SRC_WORK/=/xsys35/src/ \
-ffile-prefix-map=$DEPS/=/xsys35/third_party/ -fmacro-prefix-map=$DEPS/=/xsys35/third_party/" \
  -DCMAKE_SHARED_LINKER_FLAGS="-Wl,--build-id=none" \
  -DCMAKE_EXE_LINKER_FLAGS="-Wl,--build-id=none" \
  -DXSYS35_SRC="$SRC_WORK" -DXSYS35_THIRD_PARTY_DIR="$DEPS"

PATH=~/Library/Android/sdk/cmake/3.31.1/bin:$PATH $CM --build "$BUILD" -j

# strip
$NDK/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-strip --strip-unneeded \
  "$BUILD/SDL2/libSDL2x.so" \
  "$BUILD/SDL2_mixer/libSDL2_mixer_xs35.so" \
  "$BUILD/xsystem35/src/libxsystem35.so"

# 仅更新 System35 运行库。不要复制两个重新构建的 SDL2 库到 jniLibs：
# libSDL2x.so 的字节受 System4 构建哈希门禁保护。
cp "$BUILD/xsystem35/src/libxsystem35.so" engine/src/main/jniLibs/arm64-v8a/
git -C "$SRC" worktree remove --force "$SRC_WORK"
```

### 5.3 构建剧本参数

| 变量 | 必填 | 说明 |
| --- | --- | --- |
| `XSYS35_SRC` | 是 | xsystem35 源码目录（fork checkout）。未提供时 `FATAL_ERROR`，提示用 `scripts/build-xsys35.sh` |
| `XSYS35_THIRD_PARTY_DIR` | 否 | 依赖源码根目录（含 `SDL2/freetype/SDL2_mixer/libwebp`）。默认 `${CMAKE_CURRENT_SOURCE_DIR}/../third_party`（存在才可用）；缺失报 `FATAL_ERROR` 并提示脚本 |

### 5.4 `android-host/CMakeLists.txt` 与上游剧本的差异

| # | 差异 | 说明 |
| --- | --- | --- |
| 1 | 依赖改为 `XSYS35_THIRD_PARTY_DIR`（仓库外构建目录） | `add_subdirectory(${XSYS35_THIRD_PARTY_DIR}/SDL2|freetype|SDL2_mixer ...)`，替代上游 FetchContent 下载；源码由 `XSYS35_SRC` 指向 fork checkout |
| 2 | libwebp 走本地 | `FETCHCONTENT_SOURCE_DIR_LIBWEBP=${XSYS35_THIRD_PARTY_DIR}/libwebp`，让 xsystem35 根 `CMakeLists.txt` 的 `fetch_webp()` 消费本地目录；不联网 |
| 3 | 产物重命名 | SDL2 → `libSDL2x.so`；SDL2_mixer → `libSDL2_mixer_xs35.so` |
| 4 | freetype 裁剪 | 与上游逐条一致：`FT_DISABLE_ZLIB/BZIP2/PNG/HARFBUZZ/BROTLI = ON (CACHE BOOL "" FORCE)` |
| 5 | SDL2_mixer 裁剪 | 与上游一致：`SDL2MIXER_OPUS/FLAC/MOD/MIDI/WAVPACK/SAMPLES/INSTALL = OFF`；**新增 `SDL2MIXER_DEPS_SHARED=OFF`**（让 ogg/vorbis 等静态链入 mixer，避免额外 `.so`） |
| 6 | libwebp 静态化 | 在配置 xsystem35 本体前设 `set(BUILD_SHARED_LIBS OFF)`（目录作用域**普通变量**，不写 CMakeCache、不构成全局设置）+ `WEBP_LINK_STATIC=ON`。原因：`SDL2_mixer` 的 `option(BUILD_SHARED_LIBS … ON)` 会把 cache 变量置 ON，而 libwebp 的库 target 跟随 `BUILD_SHARED_LIBS`（`WEBP_LINK_STATIC` 只影响工具链接），不处理会多出 `libwebp.so` / `libsharpyuv.so` |
| 7 | 不写全局 cache `BUILD_SHARED_LIBS` | 各依赖形态用目录作用域普通变量显式钉住：freetype 静态 / SDL2_mixer 共享 / libwebp 静态（保证首配与重配一致，CMakeCache 残留不会改变产物形态）；SDL2 自身显式定义共享 + 静态两个 target（`libSDL2x.so` + `libSDL2.a`） |
| 8 | 计划内产物门禁 | 构建后由 `build-xsys35.sh` 扫描构建树：出现 3 个计划外 `.so` 即报错 |

上游 Android 构建参数对照：上游 `android/app/build.gradle` 用 `-DANDROID_APP_PLATFORM=android-19`
与 `abiFilters armeabi-v7a,arm64-v8a`；本项目只用 `arm64-v8a`、`ANDROID_PLATFORM=android-26`
（minSdk 26），`ANDROID_STL=c++_static` 与上游一致。

---

## 6. 产物与校验

入库位置 `engine/src/main/jniLibs/arm64-v8a/`：

| 产物 | 体积（strip 后） | SHA-256 |
| --- | --- | --- |
| `libxsystem35.so` | 1 740 736 B（≈1.74 MB） | `c9e48c88e5b6a9220ecb1a0126bdda405f07099b9ad482e522ed0099360cca6a` |
| `libSDL2x.so` | 1 476 240 B（≈1.48 MB） | `cee53fbc5fd41a895658ce98401cd6aa033ad6039b426d4401f9ac1b3caba0c1` |
| `libSDL2_mixer_xs35.so` | 201 408 B（≈0.20 MB） | `45123e7945ec780a19c41aea102ff893ed700d417b2ea86cc3b736a587afc2fe` |

合计 ≈ 3.41 MB（arm64，strip 后）。

> `libxsystem35.so` 已按 §3.5 的八个源码补丁重建（2026-12-11 凌晨，基线 `021536f`；当前入库产物身份见 §6 表）。
> `--src` 交来的 checkout 只作基准，实际在独立 worktree 里打补丁并构建。
> 本次本机构建出的依赖与入库字节不同（`libSDL2x.so` 1 476 056 B / `ef2beee8…`、
> `libSDL2_mixer_xs35.so` 201 448 B / `5d1a07a6…`，入库仍为 §6 表的 `cee53fbc…` / `45123e79…`）：
> 本机没有 `pkg-config`，依赖配置与当初入库那次不完全等价。因此**入库只替换 `libxsystem35.so`**，
> 保留原依赖产物——`engine/xsystem4/scripts/build-xsys4.sh` 用 SHA-256 门禁固定了 `libSDL2x.so`
> 的字节（`SDL2X_SO_SHA256`），换掉会连带 System4。新库对 SDL 的 130 个未定义符号
> （`SDL_*` / `Mix_*` / `org_libsdl*`）逐个核对，全部由入库的这两个依赖提供（`missing=0`）。
>
> 注意：本机依赖字节与入库不一致，意味着**没有**在同等环境复现「同一 commit 同一字节」；
> 双目录同字节的结论只对当时环境成立的第九、十一轮有效。真机验收需在新库上重做并另记。
>
> 当前产物的复现与真机结论见 `source-patches/evidence/real-game-acceptance-20261209.md` 的第十二轮记录。§6.4 是 2026-10-13 的历史记录，
> 结论只对当时的 1 692 320 B 产物成立，不能作为现入库产物的证据。

### 6.1 `llvm-readelf -d`（SONAME / NEEDED）

```
libxsystem35.so          SONAME libxsystem35.so
  NEEDED libm.so liblog.so libdl.so libz.so libSDL2_mixer_xs35.so libSDL2x.so libc.so
libSDL2x.so              SONAME libSDL2x.so
  NEEDED libm.so libOpenSLES.so libdl.so liblog.so libandroid.so libGLESv1_CM.so libGLESv2.so libc.so
libSDL2_mixer_xs35.so    SONAME libSDL2_mixer_xs35.so
  NEEDED libSDL2x.so libm.so libdl.so libc.so
```

- SONAME 与文件名逐一一致；
- `libxsystem35.so` 的 NEEDED 含 `libSDL2x.so` 与 `libSDL2_mixer_xs35.so`；
- 未出现 `libSDL2.so`；未出现绝对路径；未出现未入库的第三方名（`libwebp.so` / `libogg.so` /
  `libvorbis.so` / `libfreetype.so` 等）——freetype 与 libwebp **已静态链入 `libxsystem35.so`**。

### 6.2 符号校验

```bash
$NM -D engine/src/main/jniLibs/arm64-v8a/libSDL2x.so | grep -c org_libsdl_app32   # → 52
$NM -D engine/src/main/jniLibs/arm64-v8a/libSDL2x.so | grep -c org_libsdl_app_    # → 0
$NM -D engine/src/main/jniLibs/arm64-v8a/libxsystem35.so | grep -w SDL_main        # → 在位即可（符号地址随编译布局漂移，不作为判据）
# §3.5 的源码补丁是否进了产物
$NM -D engine/src/main/jniLibs/arm64-v8a/libxsystem35.so | grep -E 'gbk2utf|utf2gbk|cjk_gbk_verdict'     # → 3 个符号
$STRINGS engine/src/main/jniLibs/arm64-v8a/libxsystem35.so | grep 'scenario jump out of range'            # → 1 行
```

### 6.3 改名面复核

```bash
grep -rn "org/libsdl/app" <build-dir>/third_party/SDL2/src/ <build-dir>/third_party/SDL2/include/  # 只有 org/libsdl/app32/…
grep -rn "org\.libsdl\.app" <build-dir>/third_party/SDL2/src/                                       # 0 行
grep -rn "org_libsdl_app"  <build-dir>/third_party/SDL2/src/ <build-dir>/third_party/SDL2/include/  # 仅 2 个宏 + 1 处注释
```

### 6.4 重构后新流程复现验证（历史：2026-10-13）

`scripts/build-xsys35.sh`（`--src <本机 xsystem35 checkout>`，产物输出到仓库外临时目录）从零构建：

- 产物集合 3 个（脚本内置「计划外 `.so`」门禁通过）；
- `llvm-readelf -d` 的 SONAME/NEEDED 与 §6.1 完全一致；
- `llvm-nm -D`：`libSDL2x.so` 的 `org_libsdl_app32` 符号 52 个、`org_libsdl_app_` 0 个；
  `libxsystem35.so` 的 `SDL_main` 在位（与 §6.2 一致）；
- 动态符号集合（defined/undefined）、`.dynsym`/`.dynstr` 语义与入库产物完全一致；
- 与入库产物的差异仅来自两处，均与代码语义无关：
  1. `.note.gnu.build-id`（链接器注记，随构建变化）；
  2. 编译进二进制的**源码绝对路径字符串**（`__FILE__`：`libSDL2x.so` 3 处 SDL2 源文件、
     `libxsystem35.so` 1 处 `src/microui/microui.c`），以及由其长度差引发的字符串表/地址布局位移。

**反证**：以 `-fmacro-prefix-map=<构建目录>=<重构前 vendored 路径>` 重新编译（把 `__FILE__`
映射回原路径）后，**3 个产物与入库产物逐字节一致**——仅 `.note.gnu.build-id` 不同（对齐该
section 后 `cmp` 通过），文件体积 1 692 320 / 1 476 240 / 201 408 B 也完全相同。即新流程与入库
产物在符号、NEEDED 与全部代码/数据上一致；因此 **jniLibs 产物不替换**，§6 表保持入库产物记录。

新流程（未做路径映射）实测 SHA-256，存档备查（连续两次 `--clean` 构建完全一致，可复现）：

| 产物 | 新流程 SHA-256 |
| --- | --- |
| `libxsystem35.so` | `98636a05b3ea7e337184d8a16d0c1905b0fd89b5215c55cef4da36439d258f13` |
| `libSDL2x.so` | `102477f478b640cd6fbcca0fddc50cbda5c7745304724e85136c943bf99a9f66` |
| `libSDL2_mixer_xs35.so` | `4d8a0210f2103230e749363dc10eb234697db6da1af375c4e4431ad3d53f1ec7` |

> `libSDL2_mixer_xs35.so` 不含任何源码路径字符串，其新流程产物与入库产物的差异**仅**
> `.note.gnu.build-id`。

---

## 7. 上游更新时的复现步骤

1. 拉取上游/fork 新 commit，记录 `git rev-parse HEAD` 与 `CMakeLists.txt` 的 `XSYSTEM35_VERSION`；
2. 更新 `scripts/build-xsys35.sh` 的 `FORK_COMMIT`（及 `BUILD.md` 基线表）；
3. 若依赖版本变化：更新脚本中的依赖清单（URL/SHA1）与本文档 §2.2；
4. 重新应用 patch —— 上游若已推进到新版 SDL2，先确认改名面
   （`grep -rn 'org_libsdl_app\|org/libsdl/app' <build-dir>/third_party/SDL2/src/`）后修正 patch；
5. 重跑 `scripts/sync-app32-java.sh`（必要时先 `--check` 看差异）；
6. 按 §5 重新构建、strip、入库，并更新 §6 的体积 / SHA-256 / readelf 记录；
7. **反向回归 System4**：`libSDL2x.so` 同时被 System4 的 `libxsystem4.so` 依赖（见 `engine/xsystem4/BUILD.md`）；升级 SDL2 或改动其导出符号（含 `org_libsdl_app32` JNI 前缀）后，必须回归 System4 的启动、触控与音频链路（`docs/System4-xsystem4-引擎接入方案.md` §7.2-13/14）；
8. 真机验收见方案 §7.2。

---

## 8. 许可

完整源码与修改声明见 fork（<https://github.com/Weiss-UltimateSavior/xsystem35-sdl2>，
固定 commit 见 §1）；主仓 `licenses/` 保留**随二进制分发**的字体/编解码器许可文本。

| 组件 | 许可 | 备注 |
| --- | --- | --- |
| xsystem35 | **GPL-2.0-or-later** | `COPYING` 与完整源码在 fork；本仓库预构建 `.so` 为其衍生分发 |
| SDL2 2.32.10 | zlib | 完整声明见 fork/依赖源（`LICENSE.txt`） |
| SDL2_mixer 2.8.0 | zlib | 同上 |
| freetype 2.14.3 | FTL / GPLv2 | 同上（`docs/FTL.TXT`、`GPLv2.TXT`） |
| libwebp 1.5.0 | BSD-3-Clause | 同上（`COPYING`，另有 `PATENTS`） |
| 内置字体 `MTLc3m.ttf` / `mincho.ttf` | 见 `licenses/MTLc3m.txt` / `licenses/mincho.txt` | 已提交于 `engine/src/main/assets/`（§9），随 APK assets 分发 |
| microui / nanojpeg（xsystem35 内置） | 见 `licenses/microui.txt` / `licenses/nanojpeg.txt` | 随二进制分发保留 |

---

## 9. 字体资产（主仓内置）

`MTLc3m.ttf`、`mincho.ttf` 是 xsystem35 的**硬依赖**（缺失会在启动时 SYSERROR 退出），
必须随 APK assets 根的两个文件存在。重构后**直接提交**在
`engine/src/main/assets/`（与既有 `DroidSansFallback.ttf` 同级；不再有 vendored `fonts/` 与
Gradle 同步任务）：

- `MTLc3m.ttf` 1 924 864 B（SHA-256 `b9e87fd7e4e5112b7bcc8c3486c19a23379e4520b36b5c049ecfd40731556a51`）
- `mincho.ttf` 4 775 296 B（SHA-256 `a57a34b464325bce7cb2bb6bbcf7ef81c2c5eea7897cbd8acbfbdc2eb8ad695c`）

> **跨引擎共用**：`MTLc3m.ttf` / `mincho.ttf` 同时是 System4（xsystem4）的默认字体映射（日文版 gothic / mincho）；`DroidSansFallback.ttf` 被 ONS 与 System4（GBK 版）共用。修改或替换任一字体，须同步回归 System35、System4 与 ONS。

`app/build.gradle.kts` 另有 `androidResources { noCompress += listOf("ttf", "otf") }`：
字体 asset 若被 AAPT 压缩，xsystem35 读取会极慢（上游明确要求）。

### 9.1 Gradle 链路实测（AGP 9.2.1）

> 下面这份 `unzip -v` 清单取自**补丁前**的产物（1 692 320 B）。当前入库产物见 §6（1 740 736 B）。

```bash
./gradlew :app:mergeDebugAssets --no-daemon     # BUILD SUCCESSFUL
#   :engine:mergeDebugAssets → :app:mergeDebugAssets（字体直接来自 engine/src/main/assets）
#   产物：app/build/intermediates/assets/debug/mergeDebugAssets/{MTLc3m.ttf,mincho.ttf}

./gradlew assembleDebug --no-daemon             # BUILD SUCCESSFUL
unzip -v app/build/outputs/apk/debug/app-debug.apk | grep -E "MTLc3m|mincho|libSDL2x|libSDL2_mixer_xs35|libxsystem35"
#   1924864  Stored  1924864  assets/MTLc3m.ttf            ← noCompress 生效（Stored 而非 Defl）
#   4775296  Stored  4775296  assets/mincho.ttf
#   1476240  Defl    …        lib/arm64-v8a/libSDL2x.so
#    201408  Defl    …        lib/arm64-v8a/libSDL2_mixer_xs35.so
#   1692320  Defl    …        lib/arm64-v8a/libxsystem35.so
```

> 注：本仓库 AGP 9.2.1 已无 `:app:processDebugAssets` 任务（等价合并任务为
> `:app:mergeDebugAssets` / `:app:compressDebugAssets`），验证用前者 + 完整 `assembleDebug` 完成
> （含 APK 内字体为 Stored、第三方 `.so` 全部入库两条实据）。
