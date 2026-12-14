# GBK 支持搬运审计与实现

- 日期：2026-12-08
- 分支：`feat/gbk-support`（接在 `d19b3bb` 之后）
- 提交：`5cb2c66` 编解码基础、`710c63c` 各调用点接入
- 补丁：`0004-gbk-encoding.patch`、`0005-gbk-integration.patch`
- 规模：12 文件 +848/−23（含 169 KB 码表）
- 上游：五个补丁链在 `4cabebf` 上 `git apply --check --3way` **全部 clean**

## 1. 搬运决策

AliceHub（TomorrowX6/AliceHub）的 xsystem35 已完整实现 GBK，兼容表里 `妻みぐい` 明确标 `CN GBK fan translation supported`。同许可证（GPL-2.0-or-later），复用优于重写。

审计发现它的改动分三类，处理方式不同：

| 类别 | 例子 | 处理 |
| --- | --- | --- |
| 纯编码逻辑，自包含 | `utfsjis.c/.h`、`gbk_table.h` | **整文件搬** |
| 混着不相关改动 | `nact.c`（还带 Android 退出机制、`mus_update`、`cmdf_reset`）、`cmdm.c`（还带两个 bug 修复）、`message.c`（还带 backlog 行为改动） | **只挑编码部分手工改** |
| 依赖 SDL3 适配层 | `font.c` 用 `sdl_compat.h`（`SDL_IOStream`/`SDL_ReadIO` vs `SDL_RWops`/`SDL_RWread`） | **不搬文件，按上游 SDL2 API 重写等价逻辑** |

## 2. 落地的改动

### 2.1 编解码基础（`5cb2c66`）

- `gbk_table.h`：GBK→Unicode 码表，`static const uint16_t[126][191]`，纯数据。
- `utfsjis.h`：`CharacterEncoding` 加 `GBK`；加 `CHECKGBK1BYTE` / `CHECKCJK1BYTE`；`MAX_BYTES_PAR_CHAR` 从 `== SHIFT_JIS` 改为 `== UTF8 ? 4 : 2`（GBK 也是双字节）。
- `utfsjis.c`：`gbk2utf()` / `utf2gbk()`、`codeconv()` 扩展成任意编码对经 UTF-8 中转、`cjk_score_sample()` / `cjk_looks_like_gbk()` 探测、`cjk_has_hankaku/zenkaku`、`cjk_display_width`。
- 反向表（Unicode→GBK，65536 项）**运行时首次使用时构建**，用 `__atomic` 做一次性初始化，不在二进制里多存一份 128 KB。

### 2.2 接入各调用点（`710c63c`）

| 位置 | 改动 |
| --- | --- |
| `nact.c` | `default_encoding` + `encoding_locked`；`sys_setDefaultCharacterEncoding` / `sys_isCharacterEncodingLocked` / `sys_resetCharacterEncoding`；`sys_addMsg` 里对消息做 GBK 探测 |
| `cmd_check.c` | `probe_message_encoding()`（用 `sl_sco_size` 替代 Hub 的 `sl_getPageSize()`）；`message()` 加 GBK 续字节分支 |
| `s39ain.c` | MSGI 表加载后统计 UTF-8/GBK 特征并切换编码；与我们的 `d19b3bb` 边界检查共存 |
| `cmdm.c` | `fullwidth_blank[GBK] = "\xa1\xa1"`；`commandMT` 标题探测 |
| `message.c` | `prompt[GBK] = "\xa8\x8b"` |
| `font.c` | `font_set_encoding()` + 切编码清字形缓存；GBK/UTF-8 时优先用系统 CJK 字体 |
| `scenario.c` | 越界提示改为 `(supported: Shift_JIS, UTF-8, GBK)` |

### 2.3 字体 fallback 的简化

Hub 的完整机制是每字型两个 fallback slot + TTC face 选择 + `last_size` 缓存，且假定字体是 TTC。我们只需要「GBK/UTF-8 时用有简体字形的面」，所以写成：

- 候选顺序 `NotoSansSC-Regular.otf` → `NotoSansSC-VF.ttf` → `NotoSansCJK-Regular.ttc` → `DroidSansFallback.ttf`
- 判定字形用 **`这`（U+8FD9）**：简体独有、日文字体没有
- `.ttc` 遍历 `num_faces` 找含该字形的 face
- 结果缓存，进程内只探测一次

有意没搬的：`XSYSTEM35_FONT_FALLBACK` 环境变量、`__SWITCH__` 分支、gzip 字体、Longinus `CHS.TBL` 重映射（`chs_tbl_*`）——都不属于「让 GBK 能显示」的最小集合。

## 3. 验证

设备 PDVM00（Android 11），库 md5 `3c1dcab70e91d2701ae3b72afbcb8d69`，8 116 608 B。

| 样本 | 之前 | 现在 |
| --- | --- | --- |
| 鬼畜王（GBK 汉化） | `out_of_range: scenario jump out of range (page 7, offset 697, …)`，完全不可玩 | **跑到标题、进游戏、正文显示「盗贼据点」** |
| 妻みぐい（GBK 汉化） | 按 SJIS 解析，菜单显示日文假名 | **菜单显示中文（開始游戲 / 快速讀取 / 變更姓名…）** |
| UTF-8 夹具 | 正常 | 正常（未回归破坏） |
| testSA 夹具 | 进 `SDL_main` | 进 `SDL_main`（未回归破坏） |

标题画面对比最能说明问题：鬼畜王副标题从

```
【・凰之翼・化・】鬼・・化     ← 编码未识别 + 字体缺字
【凤凰之翼汉化组】鬼兰汉化      ← 修复后
```

## 4. 一个必须记录的更正

**`妻みぐい` 和 `鬼畜王` 两个样本一直是 GBK 汉化版，不是日文原版。** 此前把它们记作「SJIS 正常对照」是错的。

证据（解析 `.ain` 的 MSGI 消息表，这才是真正的文本来源）：

| 编码 | 妻みぐい MSGI | 结果 |
| --- | --- | --- |
| GBK | 400/400 解码成功 | `请正确安装游戏。` / `避孕套：知名避孕具。` / `家庭计划很重要。` |
| Shift_JIS | 262 成功 / 138 失败 | 全是乱码 |

中途我曾用 `.ALD` 里的日文片段（`主人公の苗字を入れて下さい`）怀疑探测误判，那是 ALD 里未汉化的残留数据，不是消息表——**`.ALD` 的字符统计不可作为编码判据**（假名字节在 GBK 下会产生大量伪汉字，汉字计数会误导）。

## 5. 测试缺口（未覆盖）

1. **没有真正的日文 Shift_JIS 原版样本**。工作区两个 System3.x 样本都是 GBK 汉化版，所以「日文原版不会被 `cjk_looks_like_gbk` 误判」**没有实测证据**，只有代码逻辑推断；判定并不要求 `sjis_err > gbk_err`（两者相等时也可能返回真），不能用这个不等式当作保证。这是搬运最大的未验证点。
2. 只在 PDVM00（A11）上测，未测 iQOO（A17）。
3. 未覆盖游戏内长时间运行、存档、CG 切换。
4. `chs_tbl_*`（Longinus `CHS.TBL` 重映射）未搬，`アトラク＝ナクア` 那类「CHS.TBL + *_CHS.ALD」汉化方式不在支持范围。

## 6. 下一步建议

1. **优先补日文原版样本**测误判，这是安全性的关键缺口。
2. 把 GBK 补丁与页边界补丁一起提上游；AliceHub 的实现也在 GPL 下，可考虑推动两边合流。
3. 若要多支持「CHS.TBL 重映射」类汉化，再评估搬 `escalayer_modifier.c` + `chs_tbl_*`。
