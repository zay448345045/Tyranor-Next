# 本地 harness 实测结果（2026-12-09）

把补丁后的**真实 C 源码**交叉编译成 aarch64，推到设备（iQOO Neo9 / Android 17 / API 37 / arm64）
执行，ASan + UBSan 全程开启。工具与复现步骤见 `harness/README.md`。

与 `gbk-*` / `ain-bounds-*` 那几份的区别：那几份是设计期的样本比对，这一份是对**最终入库代码**
的运行时验证，覆盖全码位与畸形输入，并带未打补丁的对照组。

## 一、编码层（`utfsjis.c`，0004 + 0006）

```
utf8 validity: cases=47880 invalid=0
GBK  roundtrip: tried=21791 lossy=0
SJIS roundtrip: tried=7724 lossy=0
codeconv paths ok
special paths: U+20AC <-> 0x80, U+30FB -> 0x8145 ok
fuzz: iterations=200000 invalid_utf8=0
RESULT: ALL OK
```

- **47880 次解码**（GBK 与 Shift_JIS 的全部二字节组合 × 两个解码器）：凡返回非 NULL 的，
  输出都通过**完整** UTF-8 校验（拒绝 overlong、代理对、>U+10FFFF、截断）—— 0 个非法。
- **GBK 往返 21791 个已定义字符**（排除解码成 U+FFFD 的未映射对）：`gbk2utf` → `utf2gbk`
  逐字节回到原码，0 失败。
- **Shift_JIS 往返 7724 个**：0 失败。这 7724 个里包含 398 个「同一 Unicode 多个 Shift_JIS 码」
  （NEC/IBM 扩展）的码位，回编取其中之一、字符不变，按设计接受。
- **单独覆盖**两条不在二字节循环里的路径：U+20AC ↔ 单字节 `0x80`（0006 的改动）、
  U+30FB → `0x8145`（它既是真实字符又是解码器的「未定义」哨兵，往返循环里被排除了，所以单测）。
- **`codeconv` 六个方向**：`GBK→UTF8→GBK` 回到源串；`UTF8→GBK` 输出仍是 GBK 形状。
- **200000 次随机字节串**喂给 `cjk_has_text_evidence` / `cjk_gbk_verdict` /
  `cjk_score_sample` / `gbk2utf` / `sjis2utf` / `codeconv` 三个方向：0 次非法 UTF-8，
  0 次 sanitizer 报告。

### 证据门的边界（同一份真实代码在设备上的输出）

```
GBK hanzi(盗贼据点)          gate=1 gbk=1
GBK ext(FD93FD94 龘龜)       gate=1 gbk=1
GBK fullwidth 123            gate=0 gbk=0
SJIS kanji(漢字)             gate=1 gbk=0
SJIS fullwidth 123           gate=0 gbk=0
SJIS hiragana(あいう)        gate=1 gbk=0
SJIS katakana(アイウ)        gate=1 gbk=0
SJIS halfwidth kana(ﾊﾛﾊﾛﾊﾛ｡｣) gate=1 gbk=1   ← 见下
ASCII / empty                gate=0 gbk=0
```

**最后一行是必须知道的限制**：半角假名与 GBK 汉字的字节区间完全重叠（`0xA1–0xDF`），
`ﾊﾛﾊﾛﾊﾛ｡｣`（`CA DB CA DB CA DB A1 A3`）在两种编码下都合法，判定会**确定地**给出 YES。
三态（YES / NO / 未决）能保证「未决才重试、YES/NO 只消费一次」，所以这类误判在一局里
至多发生一次，但它仍然是误判——缓解不是消除。

三态语义的实测来自 `harness/test_verdict.c`（真机跑 `test_verdict`，13 个用例，0 mismatch）：

```
GBK 盗贼据点。            YES
GBK 旅人走进了酒馆(无标点) 未决     ← 靠后续长句仍可判出
GBK 是（1字）             未决
SJIS 漢字 / あいう / 長文   未决     ← 日语没有否定证据，机会留给后面的消息
GBK 谢谢（= 合法 UTF-8「лл」）  未决     ← 不能判成 NO，否则这种第一句就永不再试
SJIS ﾊﾛﾊﾛﾊﾛ｡｣             YES（误判，已知限制）
```

复现：`harness/README.md` 的第 2 步构建 `test_verdict` 并直接运行，期望输出 `RESULT: 0 mismatch(es)`。
字节层面无法两全：收紧到「两个字节都在 `0xA1–0xDF` 就不算」会把 GBK 的「盗」（`B5 C1`）
一起否掉。0005 时代就存在，不是本轮引入；对付它需要语料级或显式声明（`ZU`），不是字节规则。

## 二、`.ain` 加载器（`s39ain.c`，0003）

三个真实种子，三类畸形输入：

| 种子 | 大小 | MSGI 条数 | 加载器判定的编码 |
| --- | --- | --- | --- |
| `escalayer/System39.ain` | 1 760 683 B | 62 556 | 未改判（Shift_JIS） |
| `daiakuji/System39.ain` | 1 925 284 B | 107 369 | GBK |
| `rance04/System39.ain` | 813 183 B | 19 600 | UTF-8 |

（早先这一份把 `rance04` 标成「GBK 汉化」是**错的**——它会被判成 UTF-8。真 GBK 种子是 `daiakuji`。）

| 类别 | 每个种子 | 三个种子合计 | sanitizer |
| --- | --- | --- | --- |
| 截断（0–20 逐字节 + 等分点 + 恰好全长） | 423 例 | 1 269 | 无报告 |
| 位翻转（整文件随机 1–24 位） | 400 轮 | 1 200 | 无报告 |
| 长度字段极端值（前 4096 B 内每个 4 字节位置 × 9 个值） | 9 180 例 | 27 540 | 无报告 |

合计 **30 009 个畸形用例**，ASan 与 UBSan 零报告。

两点口径要说清：

- **「accepted」包含「恰好全长」那一次**（种子本身当然能加载，三个种子的 MSGI 都非空）。
  除它之外，截断里被接受的只有 1–6 例，都是「头部合法但表为空」的空镜像
  （`dllnum=fncnum=varnum=msgnum=0`），不是「截断后仍有内容却解析成功」。
- 长度字段极端值必须**先解码再写入再编码**：加载器会把 offset 4 之后每个字节左旋 2 位，
  直接写 `0x7fffffff` 到文件里，解析器看到的是 `0xfdffffff`（负数），根本试不到正的
  上界。修正后同一批位置的接受数从 4424 变成 4337（escalayer）、4289→4218（daiakuji），
  说明这些值现在真的到达了计数检查。

### 对照组：同一 harness 打未补丁的加载器

把 `87d5ed4:src/s39ain.c`（0003 之前）配同一份 `fuzz_ain.c` + stubs 编译，跑同一个种子：

```
==ERROR: AddressSanitizer: heap-buffer-overflow ... READ of size 1
0x...98 is located 1 bytes after 7-byte region
```

3 字节的文件：`malloc(len + 4)` 给 7 字节，`strncmp(buf + 8, "HEL0", 4)` 直接读到分配区外
1 字节——正是补丁新增的 `len < 16` 守卫挡掉的那条路径。补丁版本同样输入下正常拒绝。

这条对照的意义：证明「30 009 例 0 报告」不是 harness 太弱，而是补丁确实生效。

## 三、过程中被证伪的三个怀疑

记下来免得重复踩：

- `codeconv(GBK, UTF8, x)` 的输出被第一版校验器判成「非法 UTF-8」——这个方向是
  **从 UTF-8 转成 GBK**，输出本来就不是 UTF-8。校验器写错，不是代码错。
- ASan 报「1.88 GB 泄漏 / 161750 次分配」——`S39AIN` 的表项指向 `s39ain_init` 里 malloc 的
  镜像，引擎整局持有、成功路径不释放（上游 `021536f` 同样只有三处错误分支 `free(buf)`）。
  同一个进程里反复 init 必然"泄漏"，是工具用法与引擎用法不同。
- 第一版 `utf8_ok` 只查了前缀位与续字节，漏掉 3/4 字节 overlong、代理对、>U+10FFFF。
  现在按完整的 UTF-8 规则校验；当前表无代理、只有 BMP，所以结论没变，但校验器先前的
  「0 个非法」不足以支持「解码器正确」——修完校验器重跑仍是 0。

## 四、未覆盖

- `0001`（剧本页边界）需要 ALD 管理层才能构造输入，没做成独立 harness；证据仍是设备上跑
  真实作品与 `xsys35-page-bounds-20261208.md` 的样本比对。
- `probe_message_encoding` 的预读会多看一个字节（`sl_getcAt`），这个字节可能不在文本 run 内，
  因此预读与分发两次判定的输入不保证逐字节相同。影响是判据计数略有差异，不构成越界；
  分发路径可以覆盖预读的结论。
- 半角假名误判（见第一节末）没有缓解手段，只有语料统计与 `ZU` 声明。
