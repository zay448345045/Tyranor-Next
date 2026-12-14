# xsystem35 场景页越界防护（#266 的 A+B 修法）

- 日期：2026-12-08
- 基线：`<archive-repo>/HANDOFF-session-20261207-night.md` §2/§7（根因=GBK 重编码不受支持）
- 分支：`fix/scenario-page-bounds`，两个提交（基于 `18af9be`，即 app 钉住的 `021536f` 的祖先；被改文件在两者间无差异）：
  - `199e2d2` Guard scenario reads and jumps against the page bounds（4 文件 +171/−24）
  - `20466e5` Log fatal errors before trying to show a message box（1 文件 +9）
- 补丁：`<archive-repo>/evidence-xs35-bounds-20261208/0001-scenario-page-bounds.patch`（13 532 B）、`0002-fatal-error-logging.patch`（1 513 B）
- 应用性：两个补丁在 `origin/master`（`4cabebf`）上 `git apply --check --3way` 全部 clean


## 越界处理的两种结果（读这份记录前需要区分）

补丁后并不是所有越界都会报错退出，按调用点分两类：

- **致命**：`sl_getc()` 越界（页读到末尾仍没有终止符）、`sl_jmpNear` 目标越界。
  走 `sys_error` → `exit(1)`，日志里是 `scenario read/jump out of range (...)`。
- **非致命**：`sl_getcAt`（peek）越界返回 0；`sl_getwAt`/`sl_getdAt` 越界 WARNING + 返回 0；
  `sl_jmpFar2` 目标越界 WARNING 后夹回页入口。

所以「日志里出现 `out of range`」只覆盖第一类；第二类在日志里是 `WARNING`，而且
`sl_jmpFar2` 的夹回会让流程继续跑到页入口。判读崩溃报告时按这个分。


## 1. 一句话

场景解释器原先完全信任页缓冲区：`sl_getc()` 越界索引、`sl_jmpNear()` 接受任意地址、`*At` 读取无边界。
GBK 页把命令流冲散后，一个数据 dword 被当成跳转目标，读+执行到任意地址而崩。现在页长被跟踪、每次读写与跳转都验界，越界时抛出带 page/offset/size 的可读错误，并把该错误写进日志（Android 上消息框之外的唯一出口）。

## 2. 修法（A + B）

| 位置 | 改动 |
| --- | --- |
| `src/scenario.h` | 新增 `extern int sl_sco_size`；`sl_getc()` 由裸索引改为 `(unsigned)sl_index < (unsigned)sl_sco_size` 快路径，失败转 `sl_getc_overrun()`；三个报错函数声明为 `void`（不返回） |
| `src/scenario.c` | 新增 `sl_sco_size`；`sl_jmpFar`/`sl_jmpFar2` **先作废旧页再取新页**、记录 `dfile->size`、失败置 `sl_page=-1` 并清空指针；`sl_jmpNear` 验界并致命（允许恰好等于页尾，让下一次读报真实偏移）；`sl_jmpFar2` 越界**不致命**，`WARNING` 后夹回页入口（多见于跨版本旧存档）；`sl_getwAt`/`sl_getdAt` 用**防溢出**区间判断 `in_page(adr,n)`，越界 `WARNING` 后返回 0（旧码读到的就是页后零填充）；`sl_getcAt` 越界返回 0、页未加载时报错；`sl_getString`/`sl_getConstString` 的 `strbuf` 改为按需增长；`sl_ungetc` 加下界；`sl_init` 处理 page 0 加载失败 |
| `src/cmd_check.c` | `message()` 的 `buf[512]` 改为按需增长（栈缓冲溢出正是同一威胁路径上的另一处炸点）；`undeferr()` 保留原 `Undefined Command:@ %03d,%05x` 文本并追加编码提示（便于沿用日志 grep） |
| `src/system.c` | `sys_error()` 在弹框前直写日志（Android `__android_log_print` / 其它 `stderr`），**不走 `sys_message`**：致命路径不能被 debug level 或调试器 console 影响 |
| `src/cmds.c` | `memcmp(sl_sco,"S350",4)` 加 `sl_sco_size >= 4` 前置 |

设计取舍：

- **不在 `message()` 里截断文本**。文本流没有自描述长度，靠「遇到非文本字节就收」结束；真正越界的判据只能是页边界。把边界检查放在唯一的字节出口 `sl_getc()` 上，覆盖所有命令（不止文本），也避免每个调用点各写一份。
- **不返回填充字节**。越界后返回 0 会让 `while (c0 != term)` 类循环永不结束（`sl_getString` 还会溢出 `strbuf[512]`）。直接 `sys_error` → 明确失败，所有循环必然终止。
- **`sl_getcAt` 例外返回 0**。它只在 `cali.c:114` 用于「下一个字节是不是间接算子」的探视，页尾无下一字节时语义上等价于「不是」，报错反而会误伤合法页尾。
- **错误文本带上编码提示**。这是 B 的目的：用户看到的是「数据可能被重编码为不支持的编码（只支持 Shift_JIS / UTF-8）」，不是 `SIGSEGV`。

## 3. 设备验证

> **覆盖边界（2026-12-11 补记）**：本节的设备验证是 `0001` 当时的库（`c6d93555…`，PDVM00）上做的崩溃复现与错误文本确认。
> 它**没有**为页边界单独构造回归夹具，也没有逐项验证「长文本、缺终止符、跨页调用返回、存档恢复」这四种情形；
> 当前入库库 `c9e48c88…` 也没有重跑这几项。页边界的证据来源是真实样本运行 + 本节记录，不是独立 harness。
> 需要把这些情形当作已验收时，必须在当前库上另建夹具并记录运行库身份。

设备：PDVM00（`4f47df13`，Android 11 / `PDVM00_11_C.29`，ColorOS V11.1），app 1.76 debug（`1076000`）。
运行库：把补丁源码用既有构建树重编 `libxsystem35.so`（8 004 368 B，md5 `8f84a52290f9407e0c9f0156c9ba61a1`），经 `/data/local/tmp` → `run-as cat` 替换 `files/engine_runtime/xsystem/libxsystem35.so`。

构建命令（Git Bash）：

```
export PATH="<work>/xsys-baseline-20261207/shims:$PATH:<msys-bin>"
export SHELL='<git-sh>'; export CONFIG_SHELL="$SHELL"; export TMP='<work>/'
cd <work>/xsys-baseline-20261207/xsys35-build/build && ninja xsystem35
```

本轮最终测试库：8 004 072 B，md5 `c6d9355501056e2317ab09cc971a9f19`（中间出现过 `8f84a522…`、`82540349…`、`32202e59…` 三版，均为复审迭代产物，最终版以本行为准）。

启动（蹦床，ID = `game_`+sha256(SAF uri)）：

```
adb -s 4f47df13 shell am start -n com.tyranor.next/.ui.game.GameShortcutActivity \
  --es extra_shortcut_id game_926999f1a29b90edbda8a9186140cf551f1b5f10321637fd549ec6f8364019f5   # GBK 鬼畜王
adb -s 4f47df13 shell am start -n com.tyranor.next/.ui.game.GameShortcutActivity \
  --es extra_shortcut_id game_6f4c986d581456c55680ee33a27bc3915c70eb392d4602e53594e7cc2d484bac   # SJIS 妻みぐい
adb -s 4f47df13 shell am start -n com.tyranor.next/.ui.game.GameShortcutActivity \
  --es extra_shortcut_id game_e1a84a177beb2612631c82553f77490593fde21a1b2ab3d83c9a5d7e3243f6ca   # 上游 testSA.ALD 夹具
```

结果：

| 样本 | 表现 | 证据 |
| --- | --- | --- |
| GBK 鬼畜王 | **2/2 确定性**给出同一条错误，无 SIGSEGV：`F xsystem35: [ERROR] sl_jump_out_of_range: scenario jump out of range (page 7, offset 697, target -1801914931, size 1212)` | `gbk-error-dialog.png`（未入库，仅作当时记录）`（app 的 SDL 消息框把同一条文本显示给用户） |
| SJIS 妻みぐい | 正常进标题 → 回忆菜单，日文 SJIS 文本渲染正确；无任何边界错误；游戏自带消息框（`クイックセーブされたデータがありません。`）正常 | `sjis-memories-menu.png`、`sjis-messagebox.png` |
| 上游 `test/` 夹具 | 跑完自行 `ZZ0,0` 退出，全程无 `[ERROR]`（该套件覆盖 cali/栈/变量/跳转/页调用） | logcat 无 `xsystem35: [ERROR]`；夹具目录 `/sdcard/Test/xsys35-fix/`（`System39.ain` 463 B + `testSA.ALD` 10 768 B，取自仓库 `test/`） |

`page 7 / offset 697 / target -1801914931 / size 1212` 与上一轮插桩日志里的 `JMPNEAR BAD addr=-1801914931 op=5c page=7 idx=697 size=1212` 逐字段一致——同一条失效路径，现在在跳转验界处被拦下，而不是走完越界读后崩。

## 4. 明确未解决

1. **GBK 仍然不可玩**（C 方案）。A+B 只把崩溃换成可读错误。绕行仍是「把文本转 UTF-8 + 脚本命令 `ZU 1`」，尚未验证。
2. **退出阶段 SIGSEGV 是与本补丁无关的既有缺陷，而且是非确定性的**。决定性对照（同一台设备、同一个上游 `testSA.ALD` 夹具、同一启动方式）：

   | 运行库 | 结果 |
   | --- | --- |
   | **未改动的发布库**（`20395cb5…`，1 665 960 B） | 3 次里 1 次 `exited cleanly (0)`、2 次 `signal 11` |
   | 本补丁库（`c6d93555…`） | 3 次全 `signal 11`，全程无 `[ERROR]` |

   即：**不加补丁的原库也会在夹具退出时崩**，只是概率不同（与堆布局有关）。此前记录的「GBK 点掉错误框后崩」「SJIS 正常退出也崩」「UTF-8 夹具 clean exit」都是这个非确定性缺陷的不同采样，不能用来判断补丁好坏。该缺陷应单开 issue 单独定位；本补丁不改变它，也不修复它。

   同一条结论也说明：**不能用「进程退出码」判断 xsys35 样本是否正常跑完**，只能用「运行期间有没有 `[ERROR]`/`Fatal signal`」+ 屏幕内容。
3. 原记录说 `message()` 的 `char buf[512]` 与 `strbuf[512]` 仍无边界——**这条已经过时**：0001 把两处都改成按需增长（见上文「已修复」，`message()` 上限由页长决定）。保留此注记是因为它在 2026-12-08 当时属实。
4. `datatbl_addr` 之后的数据表解引用仍是无界裸指针（`getDataTableAdr` 只校验了取址那一步）。

## 5. 对外表述

- 对 #266：A+B 已实现并真机验证；根因仍是「GBK 重编码不受支持」，所以修好的是「不再崩、能说清原因」，不是「能玩汉化版」。
- 对上游：这是一个通用健壮性修复（与 Aether/Tyranor 无关），可以独立提 PR；基线 `4cabebf` 可 clean apply。
- 不要再说「System 3.x 全坏」：原始 SJIS 版正常，GBK 重编码版给明确报错。

## 6. §7.2 结论：UTF-8 + `ZU 1` 路径可行（C 方案可降级）

`commandZU`（`cmdz.c:531`）通过 `sys_setCharacterEncoding(sw)` 切编码，`sw <= CHARACTER_ENCODING_MAX` 才生效，而 `CharacterEncoding` 只有 `SHIFT_JIS(0)` / `UTF8(1)`——所以 `ZU 1` 是唯一可选的非 SJIS 编码，且只能由脚本发出（无命令行/配置入口）。

真机验证方法（不依赖任何游戏数据改写）：

1. 用同目录的 `xsys35c` 1.14.0（`<work>/xsys35c-114\xsys35c.exe`）以 **Unicode 模式**编译一个最小场景：

   ```
   xsys35c.exe -u -d <work>/utf8-test <work>/utf8-test\test.adv
   ```

   源文件（UTF-8 无 BOM，`ms` 段见 `utf8-fixture-test.adv`（未入库，仅作当时记录）`）：

   ```
	MZ0,50,100,0:
	'Unicode mode check: UTF-8 rendering' R
	'日本語と中文の混在テスト' R
	'二行目: テスト 中文テスト' A
	ZZ0,0:
   ```

   产物 `outSA.ALD`（784 B）+ `System39.ain`（166 B）；字节里可见 `5a 55`（`ZU`）+ 其后 cali 值，即编译器自动注入了 `ZU 1`。

2. 部署到设备上已有库条目的目录（`/sdcard/Test/xsys35-fix`，避开 SAF 重新扫描），用蹦床启动。

结果（`utf8-zu1-render.png`（未入库，仅作当时记录）`）：

- 三行全部**正确渲染**：英文、`日本語と中文の混在テスト`、`二行目: テスト 中文テスト`，并显示等待输入的 `▼`。
- 如果是 SJIS 模式，UTF-8 字节（`E6 97 A5` …）会渲染成乱码/半角假名；实际显示正确 → 引擎确实进入了 UTF-8 模式。
- 进程随后 `exited cleanly (0)`。

**结论**：#266 的 C 方案（引擎内建 GBK）可以降级。GBK 汉化版的可行路线是「数据转 UTF-8 + 确保入口执行 `ZU 1`」，而 xsys35c 的 `unicode = true` 已经内建了这一步。剩下的是**工具问题**而不是引擎问题：需要一个能把「GBK 重编码的既有 SA 页」转成 UTF-8 的转码器（关键难点是必须按命令语法走，才能分清文本游程与操作数，不能盲扫字节），或直接走 xsys35c 的「反编译 → 改 → 用 unicode 模式重编」流程。

顺带记录：引擎自带字体覆盖日文汉字，本次 `中文`（中日共用汉字）能正常显示；纯简体专用字仍需 `.xsys35rc` 指定带 CJK 的 TTF（见 xsys35c `docs/unicode.html`「Fonts」节）。

## 7. 独立复审的吸收情况

按项目规范（`<repo>/AGENTS.md`「必须强制性多个相互独立的 Agent 从不同角度重新检查代码」）开了三路只读复审：逻辑/健壮性、回归风险、架构/规范。逻辑那路回了 2 条阻断 + 4 条应修，全部已修并重新真机验证：

| 复审意见 | 处理 |
| --- | --- |
| 阻断 1：`sl_getwAt`/`sl_getdAt` 用 `adr + n > size` 有符号加法，`adr = 0x7FFFFFFE` 时溢出绕过（可从 `getDataTableAdr` 的页内 dword 构造） | 改为 `in_page(adr, n)`：`adr >= 0 && size >= n && adr <= size - n`，不做加法 |
| 阻断 2：`message()` 的 `buf[512]`、`strbuf[512]` 是无界写，坏页撞上长文本照样砸栈 | `message()` 与 `strbuf` 都改成按需增长（上限由页长决定），语义不变 |
| 应修 1：`sl_jmpNear` 用 `>=` 把「恰好跳到页尾」判成越界，会误报 no-op 跳转（`cmd2F.c:503`、`selection.c:529`、debugger 恢复） | 改为 `>`，让随后的读报出真实偏移 |
| 应修 2：报错函数声明为返回值型但 `SYSERROR` 必 `exit(1)`，guard 之后全是死代码；一旦 `sys_error` 改成非致命会原地死循环 | 声明改 `void`，并在报错前把 `sl_index` 推到页尾，保证读指针单调前进 |
| 应修 3：`sl_sco_size < 8` 时 `SYSERROR` 发生在 gfx/audio 初始化之前；`sl_init` 又忽略 `sl_jmpFar` 返回值 | 改为 `WARNING` + `return false`，由 `sl_init` 判返回值并 `WARNING` |
| 应修 4：失败分支不清 `sl_page`/`sl_index`，且 `ald_freedata` 到重新赋值之间存在悬空窗口 | 两个 `sl_jmpFar*` 都改成「先作废旧页（`sl_sco=NULL`/`size=0`/`index=0`）再 `ald_getdata`」，失败置 `sl_page=-1` |
| 应修 5：`sl_jmpFar2` 完全不复核地址（`~` 远跳、`sl_returnGoto`、读档三条数据驱动路径） | 补 `(unsigned)address > (unsigned)sl_sco_size` 校验 |
| 建议：`sys_error` 走 `sys_message` 会在 DAP console 路径上有 SIGPIPE / 重复换行风险 | 致命路径改为直写 `__android_log_print` / `stderr` |
| 建议：`sl_ungetc` 无下界 | 加 `if (sl_index > 0)` |
| 建议：四处提示文案重复 | `scenario.c` 内合并为 `out_of_range_hint` 常量 |
| 建议：`cmds.c` 的 `"S350"` memcmp 缺长度前置 | 已加 |

回归那一路的复审给了两条更保守的口径，也已采纳：**数据读越界不致命**（旧码在 mmap 布局下读到的就是页后零填充，游戏可能依赖「读到 0 即表结束」，改成 `WARNING` + 返回 0，内存安全仍然成立）、**远跳越界不致命**（`sl_jmpFar2` 越界多来自跨版本旧存档，`WARNING` 后夹回页入口，别让读档把人送走）。同时补上复审指出的「短页 `return false` 时必须一并清 `sl_sco`」——否则调用方忽略返回值时会从偏移 0 开始执行页头 magic。

架构那一路的意见也已采纳并拆分：三个报错函数合并为一个内部 `out_of_range()`，只导出 `sl_getc_overrun()`（inline `sl_getc` 需要）；`sl_jmpNear` 的 `>=` 改 `>`；`undeferr()` 的编码提示**从补丁里摘掉**（会把「命令未实现」误诊成「数据被重编码」，另开讨论）；`sys_error` 改直写日志、Android 用 `ERROR` 而非 `FATAL`；改动拆成「边界校验」与「致命错误写日志」两个提交。

最终重编（`ninja xsystem35`，`libxsystem35.so` 8 004 072 B，md5 `c6d9355501056e2317ab09cc971a9f19`）后重跑：GBK 2/2 报同一条 `page 7 / offset 697 / address -1801914931 / size 1212` 且无 `Fatal signal`；UTF-8 夹具仍正确渲染；上游 `testSA.ALD` 夹具全程无 `[ERROR]`（退出码不再作为判据，见 §4.2）。两个提交 `199e2d2` / `20466e5`，在 `origin/master`（`4cabebf`）上 `git apply --check --3way` 全部 clean。
