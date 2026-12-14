# `.ain` 加载器边界检查（`d19b3bb`）

- 日期：2026-12-08
- 分支：`fix/scenario-page-bounds`，提交 `d19b3bb`（接在 `199e2d2` / `20466e5` 之后）
- 补丁：`<archive-repo>/evidence-xs35-bounds-20261208/0003-ain-loader-bounds.patch`（10 501 B，1 文件 +147/−37）
- 应用性：与另两个补丁一起在 `origin/master`（`4cabebf`）`git apply --check --3way` 全 clean

## 1. 为什么做

`src/s39ain.c` 的 `s39ain_init()` 把整个 `.ain` 读进 `malloc(len + 4)`，然后按**文件自己记录的**数量推进指针：

```c
ain->dllnum = LittleEndian_getDW(p, 0);
for (i = 0; i < ain->dllnum; i++) {
    ain->dll[i].name = p;  p += strlen(p) + 1;   // 无边界
    fn = LittleEndian_getDW(p, 0);  p += 4;      // 无边界
    ...
}
// FUNC / VARI / MSGI 同样模式
```

`.ain` 里的 `dllnum` / `fncnum` / `varnum` / `msgnum` / `argc` 全部来自文件。任何一个对不上，指针就推过缓冲区，`strlen` 与 4 字节读返回堆垃圾，再被存进结构体、之后当指针用。

**重要前提**：我核过三个真实镜像，它们都能在缓冲区内干净解析完，**没有触发这个缺陷**。所以这是「防御性加固」，不是「iQOO 崩溃的根因」——iQOO 那条的实际原因是宿主启动竞态（见 `defect-attribution-20261208.md`（未入库，仅作当时记录）` §4）。做这个改动的价值是把「坏 `.ain` → 读穿堆 → 后续任意 free 崩在别处」变成「加载时就报出偏移量」。

## 2. 改法

引入一个只在本文件内使用的读游标，所有前进都过边界检查：

```c
struct ain_reader { const char *buf; long len; long pos; };

static bool ain_room(struct ain_reader *r, long n, const char *path, const char *what);
static const char *ain_string(struct ain_reader *r, const char *path);   // memchr 找 NUL
static bool ain_dword/ain_word(struct ain_reader *r, int *out, ...);
static bool ain_discard(char *buf, S39AIN *ain);                        // free + memset
```

具体措施：

| 项 | 处理 |
| --- | --- |
| 文件太小 | `len < 16` 直接拒绝（最小合法镜像 = `AIN?` + 4 字节解码头 + `HEL0`） |
| 4 字节尾部 | 原来 `malloc(len+4)` 但从不初始化，末尾 4 字节是未定义值；现在 `memset(buf + len, 0, 4)` |
| `strlen` | 换成 `memchr` 限长查找，无 NUL 即报 `unterminated string` |
| 每个 `*num` | 读完立刻验「后续条目所需最小空间」：DLL 每条 ≥5 B、函数每条 ≥5 B、参数每个 4 B、FUNC 每条 ≥7 B、VARI/MSGI 每条 ≥1 B |
| `malloc` 结果 | 全部加 NULL 检查（`NOMEMERR()`），原来没有 |
| 失败路径 | 统一 `ain_discard()`：`free(buf)` + `memset(ain, 0, sizeof *ain)`，保证 `s39ain_reset()` 安全（它按 `dllnum` 遍历） |
| 段识别 | `r.len - r.pos >= 4 && strncmp(...)`，避免在缓冲区尾巴上做 4 字节比较 |

**合法文件行为不变**：解析顺序、每个字段的赋值、`v_set_names()` 调用点、`resolve_module()` 循环位置全部保持原样。

## 3. 验证

### 3.1 静态：三个真实镜像解析到同一位置

用独立解码器（`<work>/ain-probe.py`，按 `s39ain.c` 真实字段布局复算）对比新旧游标的结束偏移：

| 文件 | 结构 | 旧/新结束偏移 | 是否越界 |
| --- | --- | --- | --- |
| `test/System39.ain` 463 B | `dllnum=1`（ShString/10 fn）→ FUNC 6 | 463（上限 467） | 否 |
| 妻みぐい 501 306 B | `dllnum=9`（含 Gpx 52 fn）→ FUNC 640 → VARI 448 → MSGI 37 571 | 501 306（上限 501 310） | 否 |
| 鬼畜王 6 504 B | `dllnum=0` → FUNC 0 → VARI 806 → MSGI 0 | 6 504（上限 6 508） | 否 |

三者结束偏移与旧实现一致 → 合法文件不改变行为。

### 3.2 真机：PDVM00（A11）

新库 `libxsystem35.so` 8 015 704 B / md5 `569e3ea29f126b31da1e6e07ea8d6cdc`：

| 样本 | 结果 |
| --- | --- |
| 妻みぐい（SJIS，501 KB ain） | `probe → buffer available → reveal → revealed` 全通，无 `s39ain` 警告 |
| GBK 鬼畜王（6.5 KB ain） | 仍报同一条页越界错误 `page 7 / offset 697 / address -1801914931 / size 1212`，无 `s39ain` 警告 |
| UTF-8 夹具（166 B ain） | 内容渲染正确（日文 + 中文混排） |
| testSA 夹具（463 B ain） | 进入 `SDL_main`，无 `s39ain` 警告 |

### 3.3 真机：iQOO（A17）—— 页边界补丁验收（补齐）

新库同 md5，完整样本各跑 4 次：

| 样本 | revealed | `.ain` 警告 | Scudo 崩溃 |
| --- | --- | --- | --- |
| 妻みぐい（SJIS） | 2/4 | 0 | 0 |
| UTF-8 夹具 | 3/4 | 0 | 0 |
| GBK 鬼畜王 | —（2/3 给出可读页越界错误，第 3 次未走到引擎） | 0 | 0 |

未 reveal 的那几次不是崩溃，是宿主启动竞态（`probe start` 压根没打印、进程存活），见 `defect-attribution-20261208.md`（未入库，仅作当时记录）` §4 #8。

**结论：页边界补丁 + `.ain` 边界补丁在 A17 上验收通过**，覆盖 SJIS 正常、UTF-8 正常、GBK 可读报错三种情形，零 `Scudo ERROR`。

## 4. 未做的事

- 没有为损坏 `.ain` 造专门的负样本做端到端验证（只在静态层面推演过截断/计数篡改会命中哪条报错）。若要提上游，补一个 `truncated .ain` 的用例会更完整。
- `resolve_module()` / `s39ain_reset()` 未改（前者只做 bsearch，后者按 `dllnum` 遍历，`ain_discard` 已把结构清零以保证安全）。
