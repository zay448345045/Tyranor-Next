# source-patches/ —— 对 xsystem35 源码的自身补丁

这里的 patch 作用于 **xsystem35 源码**（不是 SDL2 依赖，后者见 `../patches/`）。
上游 `kichikuou/xsystem35-sdl2` 不接受这类改动，因此这些补丁由本项目自己维护：
`scripts/build-xsys35.sh` 在 checkout 固定 commit 之后按文件名顺序对**未改动的源码树**逐个应用，
上游推进基线时由我们负责 rebase（见 `../BUILD.md` §3.5）。

| patch | 作用 | 依赖 |
| --- | --- | --- |
| `0001-scenario-page-bounds.patch` | 页边界成为权威：`sl_getc` 越界即致命并报 page/offset/size，`sl_jmpNear` 验界，`sl_jmpFar2` 越界夹回页入口，`*At` 防溢出、越界返回 0，`message()`/`strbuf` 按需增长，`sl_init` 处理 page 0 失败 | — |
| `0002-fatal-error-logging.patch` | `sys_error()` 先写日志再弹框（Android 上弹框是 no-op，致命原因会彻底消失） | 无（独立） |
| `0003-ain-loader-bounds.patch` | `s39ain_init()` 全部读操作由带边界的游标完成；尾部 4 字节显式清零；`malloc` 判 NULL；失败时 `free` 并清零结构体 | 无（独立） |
| `0004-gbk-encoding.patch` | `CharacterEncoding` 增加 GBK；`gbk2utf`/`utf2gbk` 镜像 SJIS 那对；`codeconv` 任意两编码经 UTF-8 互转；`gbk_table.h` 单向码表、反向表首次使用时构建。该补丁曾引入 CHS.TBL 目录加载/重映射，后由 `0007` 删除，因全仓无调用点 | 最终保留只涉及 `gbk_table.h` / `utfsjis.*` 的编码实现，与 `0001` 零文件交集；文件系统重映射不是最终能力 |
| `0005-gbk-integration.patch` | 三处探测点（`.ain` MSGI 表、首条执行的消息、窗口标题）接入编码判定，全部在 `sys_isCharacterEncodingLocked()` 之下；`cmd_check.c` 游程解码增加 GBK 分支；字体侧优先选带简体覆盖的系统字体（以 `这` U+8FD9 判定） | `0001`（`probe_message_encoding` 用它的 `sl_sco_size` / `sl_getcAt`）、`0003`（同改 `s39ain.c`）、`0004`（探测用到 GBK 编码与 `cjk_*` 接口） |
| `0006-review-hardening.patch` | 收尾复审查出的缺陷：两处悬空指针、GBK 扩展区判据、单个歧义两字节不判 UTF-8、`€` → `0x80`、`.xsys35rc` 字体优先级、探测按探测点每会话一次、`ZU` 加锁、游戏内重启同步字体 | `0001`、`0003`、`0004`、`0005`（逐项改的就是它们引入的代码） |
| `0007-undecided-run-and-string-buffers.patch` | 未决窗口：`message()` 遇到 GBK 首字节 0xA1–0xDF 时，尾字节若是 ASCII 就会提前结束游程、把正文当命令执行；新增 `cjk_run_reads_as_gbk()` 判定该游程是否按 GBK 配对（至少两个歧义对、每对后接正文、空格跳过、判定 YES 或「GBK 零错而 SJIS 出错且合法字 ≥2」）。判定成立后先 `sys_claimEncodingProbe(false)` 认领本会话唯一的消息探测机会；认领失败保持 Shift_JIS。认领成功才把**会话**编码切到 GBK（不锁），后续消息继续按 GBK 解码，直到游戏发 `ZU` 或应用重启。同时修 `commands2F8A`/`commands2F8B` 连续取串的首个指针失效，并删除未接线的 `CHS.TBL` 重映射 | `0005`（探测与消息分发）、`0006`（探测机会语义）、`0008`（切换后的单字节与中转 NULL） |
| `0008-post-switch-single-byte-and-pivot-guard.patch` | 会话已切 GBK 后只按 `CHECKGBK1BYTE` 配对（否则 `0x80` 后的字节被吞）；`codeconv` 中转 NULL 直接返回 | `0004`、`0007` |

## 来源与许可

`0004` / `0005` 的转码与探测实现取自 [AliceHub](https://github.com/TomorrowX6/AliceHub) 的 xsystem35，
GPL-2.0-or-later，与本项目一致。`0001` / `0002` / `0003` / `0006` / `0007` 由本项目编写。

## 为什么必须在这里而不是上游

上游不收外部 PR（体量与维护成本考虑，先例 `nunuhara/xsystem4#397`、`kichikuou/xsystem35-sdl2#85` 均因过大被关）。
同生态的 Aether 与 AliceHub 也都是各自维护补丁自用。本项目的做法相同：补丁留在这个目录，
构建剧本每次对干净源码重放，上游 bump 时我们 rebase 并把补丁清单同步进 CHANGELOG。

## 验证

`0001`–`0008` 必须按编号顺序应用（补丁之间有依赖：0005 的上下文来自 0004，0006 收尾 0001/0003/0004/0005
里 review 指出的悬空指针与编码边界）。当前基线 `021536f` 上普通 `git apply` 顺序应用全部 clean，
产物即主仓入库的 `libxsystem35.so`。

验证记录随补丁一起放在 `evidence/`。其中三份较早的记录引用了当时的本地探针与截图（`ain_probe.py`、`defect-attribution-*.md`、`gbk-error-dialog.png` 等），那些工件**未入库**，记录里已逐处标注；需要复核数字的以 `harness-results-20261209.md` 与 `harness/` 为准：

- [evidence/xsys35-page-bounds-20261208.md](evidence/xsys35-page-bounds-20261208.md)：页边界与跳转的越界加固。
- [evidence/ain-bounds-20261208.md](evidence/ain-bounds-20261208.md)：`.ain` 加载器按文件大小设界。
- [evidence/gbk-backport-20261208.md](evidence/gbk-backport-20261208.md)：GBK 作为第三种编码的移植说明。
- [evidence/gbk-falsepositive-test-20261208.md](evidence/gbk-falsepositive-test-20261208.md)：编码判定的误判测试。
- [evidence/real-game-acceptance-20261209.md](evidence/real-game-acceptance-20261209.md)：真实汉化作品在设备上的验收。
- [evidence/message-run-20261210.md](evidence/message-run-20261210.md)：未决游程按 GBK 配对的判定门槛与 17 条设备用例；含端到端确认与已知边界。
- [evidence/message-dispatch-20261211.md](evidence/message-dispatch-20261211.md)：生产 `cmd_check.c::message()` 的 0008 字节分派边界设备回归及源码身份。

**仍未执行**：完整游戏流程与存档读写的回归（各记录里已逐条列出未做项）。静态符号一致、编译通过不等于游戏兼容性验收。

## 本地验证工具

`evidence/harness/` 下是把补丁后的真实 C 源码交叉编译到 aarch64、在设备上用 ASan + UBSan
跑的程序（编码层往返与 fuzz、`.ain` 加载器的畸形输入、生产消息分派字节边界）。实测数字见
[evidence/harness-results-20261209.md](evidence/harness-results-20261209.md)，复现步骤见
[evidence/harness/README.md](evidence/harness/README.md)。

可执行程序有五个：`test_encoding`（编码往返与全码位 fuzz）、`test_verdict`（三态判定语义）、`fuzz_ain`（`.ain` 加载器的畸形输入）、`test_message_run`（未决游程的配对判定）、`test_message_dispatch`（真实 `cmd_check.c::message()` 的消费边界）。最新一次生产分派边界实测见 [evidence/message-dispatch-20261211.md](evidence/message-dispatch-20261211.md)。
