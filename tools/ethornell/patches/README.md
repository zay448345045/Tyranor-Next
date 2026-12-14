# Ethornell 本地兼容补丁

补丁必须按下列顺序应用到 provenance 中固定的 `source_revision`，当前基线为 `f789215aec8197168f885632f5134f39ca501834`。库、ABI header、来源 inventory 与补丁哈希以 `engine/src/main/jniLibs/arm64-v8a/libethornell.provenance.json` 为准。

## 补丁顺序与边界

1. `0001-user-data-double-bgi-resource.patch`：收敛一层重复 `bgi-resource` 前缀，将 `UserData/**`、顶层 `BGI.gdb` 和精确四位数字 `BGI####.cad` 路由到 `bgi-user/`；其它资源写入与路径逃逸仍拒绝。
2. `0002-game-local-savedata.patch`：允许经过文件描述符与 inode 校验的 `<resource>/savedata` 直接子目录作为 user-root；该子树不参与普通资源读取、存在性检查、枚举和资源扫描。其它重叠根及符号链接仍拒绝，分离的 user-root 继续供 JNI 回归夹具使用。
3. `0003-public-storage-ofd-writer-lock.patch`：当 `flock(LOCK_EX | LOCK_NB)` 仅返回 `ENOSYS`、`EOPNOTSUPP` 或 `ENOTSUP` 时，在 Android/Linux 尝试全文件非阻塞 `F_OFD_SETLK` 写锁。忙锁、权限错误与其他失败原样拒绝；OFD 失败也拒绝。OFD 锁随宿主持有的文件描述符关闭而释放。
4. `0006-graph-text-integer-arguments.patch`：图形文本参数允许整数形式的有效内存地址，按当前编码读取该地址或已记录的字符串。越界整数保持原值。
5. `0007-host-failure-diagnostics-and-user-data-aliases.patch`：宿主失败只向 ABI 发布有界的数值字段（`stop`/`pc`/`offset`/`group`/`id`/`cause`/`origin`/`capability`/`stage`/`errno`），原子写失败按阶段编码，不输出 trace 文本或用户路径；同时把顶层 `BGIError.txt` 与 `bgi-resource/savedata/**` 归入 `bgi-user/`，使载入时的存档与游戏错误日志都落在私有 user-root。
6. `0008-draw-time-font-id-fallback.patch`：仅在绘制期容忍未登记的非负字体 id，不再中止游戏；字形仍由宿主字体后端渲染，该 id 不匹配命名字体变换、按默认度量处理。存档或 `BGI.gdb` 可能保存 Windows 字体枚举下的 id（例如远大于宿主字体表的编号），此类 id 因此可通过；负值、测量与注册路径不适用。intern 与注册仍保持严格语义，`B0:CF` 只清空字体文件资源缓存、不重置已登记字体 id。原生子窗口文本（B0:1A）与输入框（B0:20）的字体校验仍严格，并补充绘制期容忍、缓存重置与既有错误分支的单测。
7. `0009-reserved-api-profile-cache.patch` 将 BP API 探测缓存放到用户根的 `.ethornell-api-profile-*.toml` 内部文件中，沿用文件描述符与原子写入。游戏文件访问和 App 存档备份均排除该前缀。待确认的启动配置会收集 stub 记录，Android 会话继续为数值失败诊断收集 VM 报告。

历史补丁 `0004-virtual-user-file-reads.patch` 和 `0005-amachoco-graph-startup-compat.patch` 仅用于旧基线。当前基线自带虚拟根、存档读取映射和 Graph91:00 强制呈现实现。

```bash
cd /path/to/ethornell-rs
git checkout --detach f789215aec8197168f885632f5134f39ca501834
git apply /path/to/TyranorNext/tools/ethornell/patches/0001-user-data-double-bgi-resource.patch
git apply /path/to/TyranorNext/tools/ethornell/patches/0002-game-local-savedata.patch
git apply /path/to/TyranorNext/tools/ethornell/patches/0003-public-storage-ofd-writer-lock.patch
git apply /path/to/TyranorNext/tools/ethornell/patches/0006-graph-text-integer-arguments.patch
git apply /path/to/TyranorNext/tools/ethornell/patches/0007-host-failure-diagnostics-and-user-data-aliases.patch
git apply /path/to/TyranorNext/tools/ethornell/patches/0008-draw-time-font-id-fallback.patch
git apply /path/to/TyranorNext/tools/ethornell/patches/0009-reserved-api-profile-cache.patch
cargo test -p ethornell-app --locked
cargo test -p ethornell-vm --locked
```

补丁顺序必须与 provenance 的 `local_patches` 一致，每份补丁后记录所修改文件的哈希。来源清单按构建输入策略记录重放补丁后的文件哈希。

锁回归应分别覆盖不支持操作与锁占用错误、同进程独立文件描述符及跨进程互斥、关闭和进程异常退出后的释放；公共共享存储必须单独测试，不能以应用专属外部目录替代。

## 构建与校验

使用 NDK `28.0.13004108`、API 26、cargo-ndk、锁文件及独立构建目录。精确参数见 provenance 的 `build_command`，链接必须保留 16KB 对齐、RELRO、NOW 与 `--no-undefined`。将产物 `libethornell_mobile.so` 经 NDK `llvm-strip --strip-unneeded` 后复制为本项目的 `libethornell.so`，同步更新库哈希、补丁清单、来源 inventory 和构建信息。

```bash
python3 tools/ethornell/verify_provenance.py --local-static \
  --ndk /path/to/android-sdk/ndk/28.0.13004108 --host-tag darwin-x86_64 \
  --report /tmp/ethornell-local-static.json
```

静态校验仅覆盖来源记录、ELF/ABI、依赖与包内库字节，不代表设备或游戏兼容性。带本地补丁的 `dirty=true` 产物不能通过要求精确已发布源码的严格来源审计，`release_ready` 保持 false。验证日志、截图与运行记录不提交代码库。

## 行尾

本目录的补丁由 `.gitattributes` 固定为 LF：上面的 `git apply` 作用在 LF 的 Rust 源码上，
CRLF 补丁会因上下文行尾不匹配而失败（`patch -p1` 会自行剥掉 CR 容错，`git apply` 不会）。

provenance 的 `local_patches` 字段**记录**了本地补丁路径和 SHA-256；但 `verify_provenance.py` 不会读取或比对这些条目，
因此补丁哈希虽被记录，尚未由该校验器验证。校验器比对的是随源码入库的
`Cargo.lock` 与 vendored 的 `engine/src/main/cpp/ethornell_android.h`，后者由根 `.gitattributes`
按完整路径钉住。`--local-static` 不读本地补丁、也不比对补丁哈希，且不读取源码里的 `Cargo.lock`（只比较 provenance 中的两个锁文件哈希字段）；严格来源校验有两个入口——`--source-root` 与 `--fetch-source`，两者都会调用 `verify_source` 遍历源码并比对入库文件。不要把静态校验当成补丁或锁文件的完整性校验。

该属性只影响之后的检出，不重写已有工作区。旧检出若补丁仍是 CRLF，**第一步永远是检查并备份**，
恢复命令只留给确认干净的路径。分别保存暂存差异和未暂存差异，并单独复制未跟踪补丁：

```bash
git status --short -- tools/ethornell/patches
git diff --cached -- tools/ethornell/patches > /tmp/index-before-restore.patch
git diff -- tools/ethornell/patches > /tmp/worktree.patch
```

若上一条 `status` 有输出，到此为止：只保留备份，不在原工作区执行 restore / renormalize，
改为在新的干净 worktree 做 LF 迁移（原工作区保持不动，迁移步骤见本节末）。
只有 `status` 为空时，才对已跟踪文件执行：

```bash
git restore --worktree --source=HEAD -- tools/ethornell/patches
```

`git restore` 只写该路径下的已跟踪文件：目录里被 `.git/info/exclude` 忽略的未跟踪补丁不会被删，
索引与暂存状态也不动。两个限制要记住：

- 它只改写 git 认为已修改的文件。索引 LF、工作区 CRLF 且大小未变时 `git status` 可能为空，
  `git restore` 与 `git checkout-index -f` **都不会重写补丁**（两者都受 stat 缓存的内容等价判定
  支配；git 2.56 实测：索引 blob 无 CR、工作区 2 个 CR、status 为空时，执行后仍是 2 个 CR）。
  恢复后直接查字节，且只查受 LF 属性约束的已跟踪补丁（目录里的 `README.md` 正常以 CRLF 检出，
  不该算失败）：
  `git ls-files -z -- 'tools/ethornell/patches/*.patch' | xargs -0 grep -lU $'\r'`。
  对仍有输出的文件，先确认它没有本地改动，再逐个让 git 重新物化——删掉再 checkout，
  此时不做内容等价比较，会按当前属性写出 LF：

  ```bash
  git status --short -- <文件>    # 必须为空
  rm -f -- <文件>
  git checkout -- <文件>
  ```
- 若这些补丁上有**暂存修改**，`--source=HEAD` 会让工作区与索引不一致、暂存新增的文件从工作区消失；
  而 `git add --renormalize` 会把工作区内容一起暂存。因此这些迁移命令只用于新的干净 worktree；原工作区保持不动：
  在新 worktree 中
  `git ls-files -z -- tools/ethornell/patches | xargs -0 git checkout-index -f --` 让工作区回到索引，
  `git add --renormalize -- tools/ethornell/patches` 把 CRLF blob 规范成 LF，
  再 `git ls-files -z -- tools/ethornell/patches | xargs -0 git checkout-index -f --` 写回工作区，
  不在新 worktree 自动回放旧 diff。备份仅供人工核对并按提交意图移植；未跟踪的新补丁单独拷贝。
  `--source=:0` 在 git 2.56 上不可用。

不要用 `rm -f ... && git checkout HEAD --`（会删掉未跟踪补丁，并连带重置暂存区），也不要用
`git reset --hard`。CMVS / Sena 与两个受检文件的恢复步骤见
[构建、授权与发版配置](../../../docs/standards/build-and-release.md#行尾属性与旧检出恢复)。
