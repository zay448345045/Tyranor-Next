# 生产消息字节分派边界回归（0008，2026-12-11）

## 目标

`test_message_run.c` 验证的是 `cjk_run_reads_as_gbk()` 判定函数，不覆盖真实 `cmd_check.c::message()` 消费 scenario 字节的路径。本记录新增的 `test_message_dispatch.c` 在同一翻译单元包含补丁后的真实 `cmd_check.c`，直接执行其 `static message()`；判定器和消费循环均未在测试里复制。

本回归针对 #270 0008 修复：未决消息成功认领探测机会并将会话切到 GBK 后，`0x80` 是单字节欧元符号，后续 `0x5D` 必须保留给下一次命令读取，不能被并入消息。

## 身份与构建输入

- PR #270 源码提交：`d167e5737110388f47e88cb721da5458a989484c`。
- 构建树源码基线：`021536ffe8a0ec09cfd2ff6a75d276fe1744c290`，工作树应用当前 `0001`–`0008`；`git status --short` 显示对应源码为补丁后修改状态，`src/gbk_table.h` 为 0004 新增文件。复现前检查 `git rev-parse HEAD` 与本记录一致，并核对 `cmd_check.c` SHA-256；README 中给出 fail-closed 命令。
- 编译的真实 `src/cmd_check.c` SHA-256：`e0c4f520198e63cbd9a26d592bc7ec76d465f6717366789a4d72c3a7782b2bed`。复核该文件中 `message()` 的 GBK 配对条件是仅 `CHECKGBK1BYTE(c0)`。
- `0008-post-switch-single-byte-and-pivot-guard.patch` SHA-256：`2edc868d727948bd048ecabf9294394bb18edeb108b51de3889700f454f631db`。
- NDK：`28.0.13004108`，clang target `aarch64-linux-android26`。
- 设备：iQOO Neo9 `V2338A`，Android 17 / API 37 / arm64-v8a。

## 用例与结果

| 用例 | 初始状态与期望 | 结果 |
| --- | --- | --- |
| 未决游程成功切换，采样窗外 `0x80 0x5D` | 前 510 字节为判定语料；claim 成功；消息精确包含前 511 字节（到 `0x80`），会话变 GBK，游标回到 `0x5D`，下一次命令读取得到 `0x5D` | PASS |
| 已是 GBK，`0x80 0x5D` | 消息只含 `0x80`，没有 probe claim，命令读取得到 `0x5D` | PASS |
| 已是 GBK，双字节 `0xD6 0xD0` 后接 `0x5D` | 消息消费 GBK 双字节对，命令读取得到 `0x5D` | PASS |
| 两次 probe claim 均失败 | Shift_JIS 保持不变；消息按旧编码边界止于 `0xB0`，下一字节 `0x41` 留给读取方；不调用编码 setter | PASS |

原始运行输出：

```text
ok   claimed undecided run keeps 0x5d after single-byte 0x80
ok   already-GBK 0x80 keeps 0x5d command
ok   GBK double-byte pair keeps following command
ok   failed probe claims do not switch undecided session
all production message-dispatch cases passed
```

编译命令（PowerShell，build/source 路径按本机现存构建树填写）：

```powershell
$clangExe = 'C:\Android\Sdk\ndk\28.0.13004108\toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'
$sourceFile = 'D:\Yaku-ShinshoWorkspace\Tyranor-Next-contrib\engine\xsystem35\source-patches\evidence\harness\test_message_dispatch.c'
$work = 'D:\tmp\xsys35-build-claim-a047e92b\xsystem35-work'
$build = 'D:\tmp\xsys35-build-claim-a047e92b'
$outExe = 'D:\tmp\xsys35-message-dispatch-20261211-0215'
& $clangExe '--target=aarch64-linux-android26' '-O1' '-g' '-fsanitize=address,undefined' `
  '-ffunction-sections' '-fdata-sections' "-I$work\src" "-I$work" `
  "-I$build\build\xsystem35" "-I$build\third_party\SDL2\include" `
  $sourceFile "$work\src\utfsjis.c" '-Wl,--gc-sections' '-lm' '-o' $outExe
adb push $outExe /data/local/tmp/test_message_dispatch
adb shell chmod 755 /data/local/tmp/test_message_dispatch
adb shell 'ASAN_OPTIONS=detect_leaks=0 /data/local/tmp/test_message_dispatch'
```

编译器对 `utfsjis.c` 两处既有 `strlen(const uint8_t *)` 调用给出 pointer-sign 警告；未触发 sanitizer 报告。设备测试在隔离 `/data/local/tmp` 可执行文件上运行，不安装或修改应用包。

## 判定窗边界与限制

首次尝试把 `0x80` 放在较短 GBK 判定语料之后，实际观察到 `message_run_is_gbk()` 不认领，消息仍留在 Shift_JIS。这是因为 `probe_message_encoding()` 在前，且 `0x80` 若落入其有限采样窗口会影响先行判定；那组数据没有经过 0008 所修复的会话切换路径，不能作为回归向量。最终成功用例把 GBK 判定语料扩展到 510 字节，将 `0x80` 放在采样窗外，并验证 claim 成功后真实消费循环的行为。

此 harness 证明真实 `message()` 的原始字节提交与游标边界，不执行完整 `exec_command()` / `sel_select()`、渲染、游戏流程或退出路径；`codeconv()` 中转分配失败的 NULL guard 也未在本用例触发。仍须保留第十四轮真实游戏验收的适用范围与已记录限制，不能把此夹具扩大宣称为完整兼容性验收。
