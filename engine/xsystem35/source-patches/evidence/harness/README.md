# 本地验证工具（编码层 / `.ain` 加载器）

这里的程序不是引擎的一部分，是**验证补丁**用的：把补丁后的真实 C 源码交叉编译成
aarch64 可执行文件，推到设备上跑，用 ASan + UBSan 抓越界与未定义行为。目的是让
`evidence/` 里的数字可以自己复现，而不是只有结论。

## 为什么不在宿主机上跑

这些源文件的编码路径直接操作字节，用 Python 复刻判定逻辑容易把「我的理解」当成
「代码的行为」。改成交叉编译到真实的 ABI 上执行，跑的就是引擎里那份代码。

## 构建

需要 NDK（本仓约定 `28.0.13004108`，见 `engine/xsystem35/BUILD.md`）。表头 `s2utbl.h` 来自基线
`021536f`，`gbk_table.h` 是 0004 **新建**的文件——所以先把八个补丁按序应用到 `<src>`，再从
打完补丁的树里取 `utfsjis.c` / `s39ain.c` 和这些头，构建的就是「最终入库代码」：

```bash
CLANG=<ndk-root>/toolchains/llvm/prebuilt/windows-x86_64/bin/clang
CC=("$CLANG" --target=aarch64-linux-android26)
# NDK 路径可能含空格：编译器与 target 分成数组元素，调用时用 "${CC[@]}"，不要拼成一个字符串再裸展开。
# 设备缺少系统 ASan 运行库时，从 clang 同目录的 lib/clang/*/lib/linux 取，不要把 $CLANG 当目录拼
ASAN_LIB=$(dirname "$CLANG")/../lib/clang/*/lib/linux
WORK=<临时目录>            # 拷入 src/ 下被打补丁的 .c 与依赖头

# 两个生成物在源码树里都没有：config.h（由 CMake 生成）与 modules/modules.h。
BUILD=<用 build-xsys35.sh 配置过一次的构建树>
cp "$BUILD/xsystem35/config.h" "$WORK/config.h"   # portab.h 会 include 它

# 1) 编码层：往返 + 全码位 UTF-8 合法性 + fuzz
"${CC[@]}" -O1 -g -w -fsanitize=address,undefined -fno-sanitize-recover=undefined -I"$WORK" \
    -o test_encoding test_encoding.c "$WORK/utfsjis.c" -lm

# 2) 三态判定（YES / NO / 未决）的语义检查
"${CC[@]}" -O1 -w -fsanitize=address,undefined -fno-sanitize-recover=undefined -I"$WORK" \
    -o test_verdict test_verdict.c "$WORK/utfsjis.c" -lm

# 3) .ain 加载器：以真实 .ain 为种子的截断/位翻转/长度字段破坏
"${CC[@]}" -O1 -g -w -fsanitize=address,undefined -fno-sanitize-recover=undefined -I"$WORK" \
    -o fuzz_ain fuzz_ain.c stubs.c "$WORK/s39ain.c" "$WORK/utfsjis.c" -lm

adb push test_encoding test_verdict fuzz_ain /data/local/tmp/
adb shell chmod 755 /data/local/tmp/{test_encoding,test_verdict,fuzz_ain}
adb shell "ASAN_OPTIONS=detect_leaks=0 /data/local/tmp/test_encoding 200000"
adb shell "ASAN_OPTIONS=detect_leaks=0 /data/local/tmp/test_verdict"
adb shell "ASAN_OPTIONS=detect_leaks=0 /data/local/tmp/fuzz_ain 400 /sdcard/<game>/System39.ain"
```

**ASan 运行时**：这三个程序都是 `-fsanitize=address` 构建，依赖
`libclang_rt.asan-aarch64-android.so`。有的 ROM 在 `/system/lib64/` 自带（本机就是），
不一定的设备要在推送时一起带上：

```bash
adb push "$(dirname "$NDK")/clang/lib/linux/libclang_rt.asan-aarch64-android.so" /data/local/tmp/
adb shell "cd /data/local/tmp && LD_LIBRARY_PATH=/data/local/tmp ./test_encoding 200000"
```

没有这个库时加载器会在测试开始前就失败，表现是 `library ... not found`，不是被测代码的问题。

`fuzz_ain` 的第二个参数就是要跑多少轮位翻转（`harness-results` 里记的是 400），第三个是种子 `.ain`。
`fuzz_ain` 在 Android 上对每个输入用子进程隔离，因为成功的 `s39ain_init()` 镜像由整局生命周期持有，
`s39ain_reset()` 只重置 DLL，不释放镜像；子进程退出由内核回收其堆，父进程分别记录接受、拒绝和异常终止。
临时 `.ain` 文件每个父进程唯一命名，避免并行实例互相覆盖。

`fuzz_ain` 需要 `s39ain.c` 的四个外部符号（`resolve_module`、`v_set_names`、
`sys_setDefaultCharacterEncoding`、`sys_isCharacterEncodingLocked`）与 `sys_error` /
`sys_message` —— `stubs.c` 提供后两者，其余在 `fuzz_ain.c` 里打桩。**这些桩是手抄的原型，
不是引擎的对外契约**；引擎改签名时编译器不会报错，只会变成运行期 UB。`sys_message` 的签名
必须是 `(int lv, char *format, ...)`、`sys_error` 是 `(char *format, ...)`；写成
`(const char *fmt, ...)` 会在格式化时崩，看起来像是加载器的问题。

## 为什么关掉 leak 检测

`S39AIN` 的表项（`msg[]`、`var[]`、名称串）指向 `s39ain_init()` 里 malloc 的那块镜像，
引擎的用法是一次加载、整局持有，所以成功路径不释放它（上游 `021536f` 同样只有三处
错误分支 `free(buf)`）。在同一个进程里反复 init 必然"泄漏"，那是工具用法与引擎用法不同，
不是缺陷。ASan 的越界检测在访问时触发，与 leak 检测无关，关掉它不影响结论。

## 已知的固有限制（不是缺陷，但要知道）

- **半角假名与 GBK 汉字的字节区间完全重叠**（`0xA1–0xDF`）。`ﾊﾛﾊﾛﾊﾛ｡｣`（`CA DB CA DB CA DB A1 A3`）
  在两种编码下都合法，判定会倾向 GBK。用字节规则无法两全：收紧就会把 GBK 的「盗」（`B5 C1`）
  一起否掉。缓解手段是「判不清就不消耗探测机会」，不是让门区分。
- **Shift_JIS 的未定义 lead（`0x80`、`0xA0`、`0xFD`、`0xFE`）** 会被解码成 U+FF60 一类
  在 Shift_JIS 里没有对应码位的字符，回编成 `?`。非法输入进、非法输出出，不影响正常文本。
- **重复码位**：同一个 Unicode 在 Shift_JIS 里有多于一个编码（NEC/IBM 扩展），回编取其中一个，
  往返不逐字节相等但字符相同。
## 未决游程的判定（0007）

`test_message_run.c` 覆盖 `cjk_run_reads_as_gbk()`：两个以上「GBK 首字节 + ASCII 尾字节」的歧义对、
且每对后面还接正文时，这条消息按 GBK 解码；半角假名紧跟 ASCII 数字必须保持 Shift_JIS。
构建方式同上（同样需要 `config.h`），只有 `test_encoding` 接受迭代次数参数。

## 生产消息分派边界（0008）

`test_message_dispatch.c` 在同一翻译单元直接包含构建树中的真实 `cmd_check.c`，调用其 `message()`；
它不复制判定或字节消费算法。它检查会话切换后采样窗外的 GBK 单字节 `0x80` 不吞掉后续 `0x5D`，
已是 GBK 的 `0x80` 与普通 GBK 双字节对也都把 `]` 留给后续命令读取，并覆盖探测认领失败时不切换会话。
该夹具 stub 掉会话/UI/消息输出边界，验证生产消息函数提交的原始字节与 scenario 游标；不执行完整 `exec_command()`、
选择渲染或游戏流程。

构建树必须已在基线 `021536f` 上顺序应用当前全部源码补丁（含 0008）。`BUILD` 指向已有构建目录，
`WORK` 指向其补丁后源码树。SDL2 include 目录来自已解压的依赖：

先校验源码身份，不能只看目录名。当前实测树的 HEAD 是固定基线，且补丁后 `cmd_check.c` 的
SHA-256 必须匹配下方证据记录；marker 检查确认 0008 的收窄条件在被测源码里。任一条件不匹配就先重建/重放补丁，
不要继续编译：

```bash
BASE=021536ffe8a0ec09cfd2ff6a75d276fe1744c290
EXPECTED_CMD_CHECK_SHA256=e0c4f520198e63cbd9a26d592bc7ec76d465f6717366789a4d72c3a7782b2bed
CLANG=<ndk-root>/toolchains/llvm/prebuilt/windows-x86_64/bin/clang
CC=("$CLANG" --target=aarch64-linux-android26)
WORK=<build-dir>/xsystem35-work
BUILD=<build-dir>
SDL2_INCLUDE=<build-dir>/third_party/SDL2/include

# 先在子 shell 里核身份，再用同一个子 shell 编译：检查失败时不会留下一个看起来
# 「已经过身份校验」的测试程序。WORK 必须在上面的赋值之后才能用。
(
    set -e
    test "$(git -C "$WORK" rev-parse HEAD)" = "$BASE"
    test "$(sha256sum "$WORK/src/cmd_check.c" | cut -d' ' -f1)" = "$EXPECTED_CMD_CHECK_SHA256"
    grep -Fq 'if (CHECKGBK1BYTE(c0))' "$WORK/src/cmd_check.c"
    ! grep -Fq 'if (CHECKGBK1BYTE(c0) || gbk_run)' "$WORK/src/cmd_check.c"
    "${CC[@]}" -O1 -g -fsanitize=address,undefined -fno-sanitize-recover=undefined \
        -ffunction-sections -fdata-sections \
        -I"$WORK/src" -I"$WORK" -I"$BUILD/xsystem35" -I"$SDL2_INCLUDE" \
        -o test_message_dispatch test_message_dispatch.c \
        "$WORK/src/utfsjis.c" -Wl,--gc-sections -lm
)
adb push test_message_dispatch /data/local/tmp/
adb shell chmod 755 /data/local/tmp/test_message_dispatch
adb shell "ASAN_OPTIONS=detect_leaks=0 /data/local/tmp/test_message_dispatch"
```
