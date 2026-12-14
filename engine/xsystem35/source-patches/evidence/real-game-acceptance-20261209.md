# 真实汉化 / 日文作品在 TYN 上的设备验收

设备 iQOO Neo9 / Android 17 / API 37 / arm64。
样本来源：AliceHub 分发的汉化版，PC 归档后 `adb push` 到 `/sdcard/Test/<slug>`；
TYN 直接把 `/sdcard/AliceHub/games` 也加成了扫描根。

## 运行库身份（十二轮，务必区分）

| 轮次 | `libxsystem35.so` | 补丁 | 测了什么 |
| --- | --- | --- | --- |
| 第一轮 | `cef11b3e…`（1 739 552 B） | `0001`–`0005` | 兰斯IV 正文中文、兰斯5D 标题中文 |
| 第二轮 | `38971fd9…`（1 740 224 B） | `0001`–`0006`（第一轮硬化） | 超昂天使（日文 SJIS）、兰斯IV 菜单中文 |
| 第三轮 | `342a36a1…`（1 740 680 B） | `0001`–`0006`（第二轮硬化） | 兰斯IV 菜单中文、超昂天使日文 |
| 第四轮 | `2a1b6c4f…`（1 740 864 B） | `0001`–`0006`（`ZU` 可逆性、UTF-8 字符计数） | 兰斯IV 菜单中文、超昂天使日文 |
| 第五轮 | `9c6ac044…`（1 741 136 B） | `0001`–`0006`（全角数字不算证据） | 兰斯IV 菜单中文、超昂天使日文 |
| 第六轮 | `d5e3efe4…`（1 741 120 B） | `0001`–`0006`（证据门认 GBK 扩展区、排除 GBK 全角数字） | 兰斯IV 标题/菜单/状态栏/正文对话，超昂天使日文标题与菜单 |
| 第七轮 | `d8711c99…`（1 741 168 B） | `0001`–`0006`（认领挪到判定之后、假名计入证据） | 兰斯IV 标题/菜单/正文对话 |
| 第八轮 | `3fe3b4e5…`（1 741 184 B） | `0001`–`0006`（锁定会话早退、注释纠正） | 兰斯IV 标题/菜单/正文对话 |
| 第九轮 | `51374d56…`（1 741 520 B） | `0001`–`0006`（三态判定；构建可复现） | 兰斯IV 标题/菜单/正文对话 |
| 第十轮 | `c5f46235…`（1 741 568 B） | `0001`–`0006`（合法 UTF-8 不再判成确定 NO） | 兰斯IV 正文对话 |
| 第十一轮 | `91feca9a…`（1 741 552 B） | `0001`–`0006`（低 trail 不再判成确定 NO） | 兰斯IV 正文对话 |
| 第十二轮 | `947a95e3…`（1 740 896 B，上一版入库产物） | `0001`–`0007`（未决游程按 GBK 配对、连续取串悬垂指针、删除未接线 CHS.TBL） | 大悪司（GBK）正文中文、`xsys35-real`（SJIS）正文日文（库身份未与截图绑定，见该节校正） |
| 第十三轮 | `6022980b…`（1 740 880 B，上一版入库产物） | `0001`–`0007`（未决游程判定成立后先认领探测机会再切会话；文档同步实现） | iQOO：身份用例 `OK (1 test)`；大悪司中文、escalayer 日文标题/菜单正确，运行期 `[ERROR]` 0；`xsys35-real` 已是汉化内容 |

入库存的是第十四轮那一版（`c9e48c88…` / 1 740 736 B）；第十三轮及更早只作历史对照，且第十二轮截图未绑定库身份。

## 第十二轮（`947a95e3…`，改动前的入库产物）

> **2026-12-10 校正**：本节原先说「这一条消息按 GBK 配对解码（不锁编码，下一条重新判定）」，与实现不符——
> 判定成立后调用的是 `sys_setDefaultCharacterEncoding(GBK, false)`，改的是**会话**编码，后续消息不再重判。
> 另外，本节的两次截图记录写于提交之前，不能证明运行用的就是 `947a95e3…`：身份用例通过只证明 pack 解压出的
> 库哈希正确，不证明某张截图来自那次解压。第十三轮重做「先跑身份用例、同一会话里立即截图」的连续取证，
> 并把库哈希、设备、时间写进同一条记录。

- 这一轮解决兔子指出的两条全局问题：
  - **未决游程**：GBK 首字节落在 `0xA1–0xDF`、尾字节是 ASCII 时，Shift_JIS 会在尾字节处结束游程，
    剩下的正文被交给命令解析器——#266 的崩溃机制在"判定不出来"时仍然存在。现在这一条消息
    按 GBK 配对解码，判定规则在 `cjk_run_reads_as_gbk()` 里，由 `harness/test_message_run.c`
    在设备上 17 例覆盖（含含空格的句子与「半角假名+ASCII 数字」反例）。
  - **连续取串**：`commands2F8A` / `commands2F8B` 保留第一个 `sl_getConstString()` 结果再取第二个，
    `strbuf` 按需 `realloc` 后第一个指针可能失效；改为 `strdup` + 释放。
- 另外删掉未接线的 `CHS.TBL` 重映射（`chs_tbl_*` 无调用方，`sjis2utf` 里的分支永远不会命中）。
- 设备证据（库身份未与本轮截图绑定，见上方校正）：`xsys35-real`（当前设备上为日文 SJIS 场景）正文
  「ガイは人間達に関心を示さず、大陸の東半分を、人間達が自由に住める土地として開放した。」正确渲染；
  大悪司（GBK 汉化）正文「在遥远的东方有一个岛国，其名日本。首都京都位于日本西部。」正确渲染。
  两次运行日志 `[ERROR]` 均为 0。
  `xsys35-real` 这个 slug 在 `gbk-falsepositive-test-20261208.md` 里曾被记为 GBK 中文样本
  （MSGI 为空、靠运行时探测），本次实测渲染为日文，说明该目录内容在两次记录之间被替换过，
  旧记录不能当作同一身份的凭据。
- 运行库身份由设备用例钉住：`Xsystem35RuntimePackDeviceTest#runtimePackExtractsTheShippedEngineLibrary`
  断言 pack 内 `libxsystem35.so` 的 SHA-256 与字节数等于常量，且只在隔离包上运行。
  执行命令：`am instrument -w -e xsys35_device_acceptance true -e class com.tyranor.next.core.engine.xsystem.Xsystem35RuntimePackDeviceTest#runtimePackExtractsTheShippedEngineLibrary com.tyranor.next.patchtest.test/androidx.test.runner.AndroidJUnitRunner` → `OK (1 test)`。
  没有 `-e xsys35_device_acceptance true` 时用例 assumption-skip，runner 同样打印 `OK`，因此"跳过"不得记成通过。

| 第十四轮 | `c9e48c88…`（1 740 736 B，**当前入库产物**） | `0001`–`0008`（切换后的单字节配对、codeconv 中转 NULL） | iQOO：身份用例 `OK (1 test)`；大悪司中文、escalayer 日文标题/菜单正确，运行期 `[ERROR]` 0 |

## 第十四轮（`c9e48c88…`，当前入库产物，2026-12-11 凌晨）

- 改动：`0008` 修两处——会话切到 GBK 后不再用 `gbk_run` 强制配对（`0x80` 是单字节欧元，旧代码会把后面的 `]` 命令吞进正文）；`codeconv` 的 GBK↔SJIS 在 UTF-8 中转分配失败时返回 NULL，不再把 NULL 交给下一个转换器。
- 构建：`021536f` + `0001`–`0008`，全新克隆上 8/8 `--check`/`apply` 干净；NDK r28 / CMake 3.22.1。本机无 `pkg-config`，依赖字节与入库不同，入库只替换 `libxsystem35.so`。
- 设备：iQOO Neo9 `V2338A` / Android 17 / API 37 / arm64，隔离包 `com.tyranor.next.patchtest`。
  身份用例 `OK (1 test)`（完整命令含 `-e xsys35_device_acceptance true`）；设备解压库 SHA-256 实测
  `c9e48c88e5b6a9220ecb1a0126bdda405f07099b9ad482e522ed0099360cca6a`、`.stamp` `1796923814149:1.77`。
  同一会话内启动大悪司（GBK 汉化）与 escalayer（日文 SJIS），运行期 `[ERROR]` 均为 0。
- 未做：完整流程、存档往返、音频与退出路径；「先判 NO、后出现歧义游程」的专门触发用例；双 `--build-dir` 字节对照。截图在本机 `tyn-contrib/evidence-xsys35-claim-20261210/`（第二组）。
## 第十三轮（`6022980b…`，上一版入库产物，2026-12-10 深夜设备复验）

- 改动：`message_run_is_gbk()` 判定成立后先 `sys_claimEncodingProbe(false)`，认领失败即保持 Shift_JIS。
  修的是「预读探测或 `sys_addMsg` 已经判过 NO 之后，后来的歧义游程仍能把会话翻成 GBK」——
  绕过「每个探测点一次」，且会让后续日文按 GBK 解码。判定函数仍只回答「这条游程像不像 GBK」，
  认领与切换在调用方。
- 构建：基线 `021536f` + 七个补丁，独立克隆上 `git apply --check` / `apply` 7/7 通过；
  NDK r28 / CMake 3.22.1 构建成功。本机无 `pkg-config`，依赖字节与入库不同（见 BUILD.md §6 注），
  入库只替换 `libxsystem35.so`；新库 130 个 SDL 未定义符号全部由入库依赖提供（`missing=0`）。
- 设备：iQOO Neo9 `V2338A` / Android 17 / API 37 / arm64，隔离包 `com.tyranor.next.patchtest`，
  APK 由本分支 `assembleDebug` + `assembleDebugAndroidTest` 构建后覆盖安装。
  身份用例 `Xsystem35RuntimePackDeviceTest#runtimePackExtractsTheShippedEngineLibrary` → **`OK (1 test)`**；
  执行命令（缺 `-e xsys35_device_acceptance true` 会 assumption-skip，runner 仍打印 `OK`，所以把参数与输出一起记）：

  ```bash
  adb -s 10ADCT0KYE000RN shell am instrument -w -r \
    -e xsys35_device_acceptance true \
    -e class com.tyranor.next.core.engine.xsystem.Xsystem35RuntimePackDeviceTest \
    com.tyranor.next.patchtest.test/androidx.test.runner.AndroidJUnitRunner
  # test=runtimePackExtractsTheShippedEngineLibrary … INSTRUMENTATION_STATUS_CODE: 0
  # Time: 0.94 / OK (1 test) / INSTRUMENTATION_CODE: -1
  ```

  应用自解压后的 `files/engine_runtime/xsystem/libxsystem35.so` 实测 SHA-256
  `6022980b8affc46df6b6e0c0de4975b7e1dafd20e7ca4d874ce31d61217dfa89`、`.stamp` 为 `1796916091021:1.77`。
  随后在同一会话里直接 `am start` 三个样本，logcat 运行期 `[ERROR]` 均为 0：
  - `daiakuji`（大悪司 汉化，GBK）：标题/地图界面中文正确，「大悪司是什么样的游戏呢?」「35年1月4周，山本悪司回国」，
    按钮「保存/读取/回想」「系统/继续/情报/物品」正常。
  - `xsys35-real`：当前内容是《鬼畜王ランス》凤凰之翼汉化版，标题中文、正文「咕嘎……」中文正确；
    **不是**旧记录里的日文样本，`xsys35-real` 又一次被换过内容。
  - `escalayer`（超昂天使，日文原版，SJIS）：标题「超昂天使 エスカレイヤー -BeatAngel Escalayer-」、
    菜单「最初から/システム/おまけ」按日文正确渲染，未被切成 GBK。
- 未做：`sys_claimEncodingProbe` 的「先判 NO、后出现歧义游程」场景没有专门触发用例（需要构造剧本或找
  首条否定、后续歧义的样本）；完整流程、存档往返、音频、退出路径未验；本轮未重做双 `--build-dir` 字节对照。
  截图留在本机 `tyn-contrib/evidence-xsys35-claim-20261210/`，不入库（避免提交商业游戏画面）。

## 第十一轮（`91feca9a…`）

- 兰斯IV 正文中文正确，零 `[ERROR]`；两个不同 `--build-dir` 重建得到同一字节。
- 这一轮只改一处：低 trail 字节（0x40–0x7E）不再判成「确定的 NO」。GBK 扩展区后面接
  `B0 41` 这类对子时 `gb2312_valid=0` 且 `gbk_low_trail=1`，原先会判死、后面的干净标题
  再没机会试。改成未决。兔子给的两个字节串已加进 `harness/test_verdict.c` 并实测：
  `FD 93 FD 94 B0 41` → 未决，`FD 93 FD 94 D6 D0 CE C4` → YES。

## 第十轮（`c5f46235…`）

- 兰斯IV 正文「…太神奇了…看起来它还在工作。」中文正确，零 `[ERROR]`。
- 这一轮只改一处：GBK 的「谢谢」（`D0 BB D0 BB`）同时是合法 UTF-8（「лл」），原先会在
  「合法 UTF-8」这条短路返回**确定的 NO**，于是这种第一句就会被判成「肯定不是 GBK」、
  整局不再重试。改成「未决」。可复现用例见 `harness/test_verdict.c`。
- 两个不同 `--build-dir` 重建仍得到同一字节（`c5f46235…`）。

## 第九轮（`51374d56…`）

- 兰斯IV：标题、菜单、进第一章、正文「…太神奇了…看起来它还在工作。」中文正确，零 `[ERROR]`。
- 这一轮把 GBK 判定改成三态（YES / NO / 未决）：未决不消耗探测机会、YES/NO 才消费。
  所以「短句判不出」仍可靠后续长句纠回来，而「判错」至多发生一次。
- **构建可复现**：两个不同的 `--build-dir` 各构建一次，字节完全一致
  （`51374d56…`，1 741 520 B）。做法是 `-ffile-prefix-map` 抹平源码路径、`--build-id=none`
  去掉链接器生成的 20 字节 note。此前入库产物里嵌着 `<build-dir>/xsystem35-work/src/microui/microui.c`，
  换机器就换字节，「同一 commit 同一产物」并不成立——现在成立了。

## 第八轮（`3fe3b4e5…`）

- 兰斯IV：标题、菜单、进第一章、正文「…太神奇了…看起来它还在工作。」中文正确，零 `[ERROR]`。
- 这一轮只加了两处：会话已被游戏声明锁定时，`sys_addMsg`/`commandMT` 直接早退（不再每条消息
  白跑门与判定）；`cmd_check.c` 一条注释改成实际不变量（共享标志只防「重复认领」，不防
  「重复判定」）。行为上不应有可观测变化，实测一致。

## 第七轮（`d8711c99…`）

- 兰斯IV：标题、菜单、进入第一章、正文对话「真的吗,梅莉姆?那就快点。」按中文正确渲染，
  立绘与地图背景正常，零 `[ERROR]`、零 `Fatal signal`。
- 这一轮改的是**认领时机**（先判定、真的改判才认领）与**假名计入证据**。前者修的是
  「判不清也烧掉唯一一次机会」——实测 17 条真实 GBK 台词里 11 条原本会因此永远判不出来。
- 注意：本轮的设备验证只证明「没有变坏」（该作品本来就判对），**不能证明修复生效**。
  修复生效的直接证据是 §逻辑回归：17 条台词里含 5–7 个汉字、无标点的短句现在能靠后续消息
  重试判出。要做到设备侧的对照，需要一个「首条消息很短且无标点」的 GBK 汉化样本——本地
  归档里没有这样的样本，因此**未做**。

## 第六轮（`d5e3efe4…`）

- 兰斯IV：标题画面、菜单「片头 / 开始 / 爱丽丝之馆 / SYS(加载)」、状态栏中文正确。
- 超昂天使：标题与菜单日文正确。
- **正文对话**：点「开始」进入第一章标题画面，再连点推进到正文——两条对话
  「是,比奇大人。」「…再等一下。」均按中文正确渲染，立绘与地图背景正常。
  这一条是第六轮当时的库上的实测，不是当前入库库的证据。
  菜单坐标：`(640, 200)`（「开始」行中心）、正文推进点 `(1000, 720)`。

## 第五轮（`9c6ac044…`）

- 兰斯IV 中文菜单与状态栏、超昂天使日文标题与菜单均正确；进程存活，logcat 零 `[ERROR]`。
- 这一轮加的门是「只有全角数字不算探测证据」：引擎自己的 `H` 命令会输出全角数字，
  那些字节非 ASCII 但不是文字，原先会白烧掉一次性的探测机会。正常样本表现与上一轮一致。

## 第四轮（`2a1b6c4f…`）

- 兰斯IV 中文菜单与状态栏、超昂天使日文标题与菜单均正确；进程存活，logcat 零 `[ERROR]`。
- 这一轮改的是 `ZU` 不再覆盖 `default_encoding`、游戏内重启复位编码锁、MSGI 的 UTF-8 证据按字符计数。
  三处都只在「游戏显式声明编码」「小 MSGI 表」这类边界上生效，正常日文与中文样本的表现应与上一轮一致——
  实测确实一致。

## 第三轮（`342a36a1…`）

- **中文样本：兰斯IV 教团的遗产**（`rance04`）：主菜单「片头 / 开始 / 爱丽丝之馆 / SYS(加载)」、
  状态栏「兰斯 LV1 HP10 / 希露 HP14 / 金钱 8 / 击杀数 0只 / 1 日」、信息框
  「兰斯IV -教团的遗产- For Win95 / 平成9年 ALICE-SOFT 制作」全部正确。
  进程存活，logcat 零 `[ERROR]`、零 `Fatal signal`。
- **日文样本：超昂天使 エスカレイヤー**（`escalayer`）：标题「超昂天使エスカレイヤー /
  -BeatAngel Escalayer-」、菜单「最初から / システム / おまかせ」按日文正确渲染。
  这一条专门验第二轮的回归修复（`sys_addMsg` 的 ASCII 门、外字 `sjis_err` 豁免）没有把
  日文游戏推向 GBK。进程存活，logcat 零 `[ERROR]`。

## 第二轮（`38971fd9…`）—— 仅作对照，不是入库产物

- **日文 Shift_JIS 样本：超昂天使 エスカレイヤー**（`escalayer`）
  标题「超昂天使エスカレイヤー / -BeatAngel Escalayer-」、菜单「最初から / システム / おまかせ」
  全部按日文正确渲染，没有被改判成 GBK 或 UTF-8 而出现乱码。
  这一条正是 `0006` 调整编码判定后最需要防的回归：判定变松就可能把日文文本判成 GBK。
- **中文样本：兰斯IV 教团的遗产**（`rance04`，AliceHub 在线安装版）
  主菜单「片头 / 开始 / 爱丽丝之馆 / SYS(加载)」、状态栏「兰斯 LV1 HP10 / 希露 HP14 / 金钱 8 /
  击杀数 0只 / 1 日」、信息框「兰斯IV -教团的遗产- For Win95 / 平成9年 ALICE-SOFT 制作」全部正确。
- 两次运行进程均存活，logcat 零 `[ERROR]`、零 `Fatal signal`、零 `out_of_range`。

## 第一轮（`cef11b3e…`，五个补丁）—— 仅作对照

- 兰斯IV 正文对话框「…太神奇了…看起来它还在工作。」中文正确。
- 兰斯5D 标题「哈尼喵汉化组」「孤单的女孩子」、按钮「重新开始 / 爱丽丝之馆」中文正确。

## 另一条发现：System 1-2 时代的 `.DAT` 样本扫描器不识别

AliceHub 的 `catalogEngine()` 把 39 款标为 SYSTEM13（System 1-3）。其中老格式那批
（爱丽丝之馆2、兰斯4.1、Only You、学園KING、兰斯4.2）的文件是 `ACG.DAT` / `ADISK.dat` /
`AMUS.DAT` 这类，**目录里没有 `.ain` / `.ALD`**，TYN 的扫描器不认，手动「+ → 添加文件夹」
也进不了库。AliceHub 自己靠 xsystem35 的 `SYSTEM13_BUILT_IN_IDS` 与 `isLegacySystem3`
分支跑这些；我们的 xsystem35 没有对应支持。

结论：这 5 款不属于本补丁集的验证范围，属于「System 1-2 支持」这个独立课题。

## System 3.5 那批（`System39.ain` + `.ALD`）识别正常

toushin1 / toushin2 / rance5d / daiakuji / escalayer 五款都能入库并启动，说明扫描判据与
ALD/ain 布局吻合。「能入库并启动」不等于「完整流程可玩」——见下面的未执行项。

## 未执行

- 上述任何一款的**完整游戏流程**与**存档读写往返**。
- 音频链路、退出路径（该引擎退出阶段有既有的非确定性 SIGSEGV，不能用退出码判定）。
- 日文原版（非汉化）商业样本的长时间运行（第十二轮只验到正文前三句，未推进章节）。
