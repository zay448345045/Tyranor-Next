package com.tyranor.next.core.patch

import com.tyranor.next.core.patch.GamePatchErrorCode.AMBIGUOUS_TARGET
import com.tyranor.next.core.patch.GamePatchErrorCode.ARCHIVE_INVALID
import com.tyranor.next.core.patch.GamePatchErrorCode.BACKUP_EXISTS
import com.tyranor.next.core.patch.GamePatchErrorCode.BACKUP_MISSING
import com.tyranor.next.core.patch.GamePatchErrorCode.GAME_DIR_UNAVAILABLE
import com.tyranor.next.core.patch.GamePatchErrorCode.IO
import com.tyranor.next.core.patch.GamePatchErrorCode.NOT_ENOUGH_SPACE
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_CONFLICT
import com.tyranor.next.core.patch.GamePatchErrorCode.PROTECTED_TARGET
import com.tyranor.next.core.patch.GamePatchErrorCode.PATCH_NOT_FOUND
import com.tyranor.next.core.patch.GamePatchErrorCode.PATH_BLOCKED
import com.tyranor.next.core.patch.GamePatchErrorCode.RECOVERY_FAILED
import com.tyranor.next.core.patch.GamePatchErrorCode.TARGET_IS_DIRECTORY
import com.tyranor.next.core.patch.GamePatchErrorCode.TARGET_CHANGED
import com.tyranor.next.core.patch.GamePatchErrorCode.UNSAFE_PATH
import com.tyranor.next.core.patch.GamePatchPaths.BACKUP_SUFFIX
import com.tyranor.next.core.patch.GamePatchPaths.JOURNAL_FILE
import com.tyranor.next.core.patch.GamePatchPaths.LEDGER_FILE
import com.tyranor.next.core.patch.GamePatchPaths.TEMP_PREFIX
import com.tyranor.next.core.patch.GamePatchPaths.TEMP_SUFFIX
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.FileSystemException
import java.nio.file.Files
import java.nio.file.FileAlreadyExistsException
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.TRUNCATE_EXISTING
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Locale

/**
 * 游戏目录的文件覆盖层：把补丁包里的文件写进游戏目录，被覆盖的原文件就地改名备份并写入安装记录；
 * 卸载按安装记录还原到逐字节一致。落盘协议与 AliceHub 相同（见 [GamePatchLedgerCodec]），
 * 一个游戏同一时刻只有一份覆盖。不依赖 Android，全流程可在 JVM 单测里用临时目录验证。
 *
 * [profile] 是这台游戏所用引擎的补丁档案，随实例固定：它不只决定「能不能装」，还决定
 * 「哪些路径受保护」——预演要按它复查磁盘解析后的真实落点，卸载要按它拒绝账本里被标成
 * 「新增」的存档，所以必须跟着实例走，不能只在入口查一次。
 *
 * 中断恢复：安装先把完整文件清单写进安装记录并标记 [GamePatchState.INSTALLING]，中途断开则整体回滚；
 * 卸载标记 [GamePatchState.REMOVING]，并把已处理的文件逐条记入进度日志，恢复时从日志续做。
 *
 * 进度日志（journal）是回滚的唯一依据：只有日志里出现过的路径才会被删除或还原，记录里列着、
 * 但这次根本没走到文件就中断的条目一律不碰，避免把用户后来放进游戏目录的同名文件当成补丁内容删掉。
 * 每个路径记的是它「最远走到哪一步」——`B` 原文件已改名备份、`W` 补丁内容已开始写入、`R` 卸载时已开始还原。
 * 另有四类辅助行不参与「最远步骤」判定：`D` 本次新建的目录、`P` 新增文件的独占占位、
 * `F` 已搬回原名的原件身份、`T` 即将删除的目标身份（后两者带制表符分隔的字节数与 mtime）。
 */
internal class GamePatchOverlay(gameRoot: File, internal val profile: GamePatchProfile) {
    internal val root: File
    // 一次安装/卸载会反复解析同一批父目录：缓存列举结果，避免每个文件都重新 list()
    private val listingCache = HashMap<String, List<String>?>()
    private val ledgerFile: File
    private val journalFile: File

    /**
     * 本次收尾过程中「已把备份改名回原名」的路径 → (字节数, mtime)。
     * 只在同一次 [open] 的收尾里有效，用作 [matchesOriginalFingerprint] 的证据。
     */
    private val restoreStamps = HashMap<String, Pair<Long, Long>>()
    /**
     * 本次运行中「提交被拒」的路径：落点在复制期间被别的程序占住，我们没有取得它。
     * 回滚必须跳过这些路径，否则会把那个文件当成补丁内容删掉。
     */
    private val abandonedCommits = HashSet<String>()

    init {
        root = try {
            gameRoot.canonicalFile
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: IOException) {
            throw GamePatchException(GAME_DIR_UNAVAILABLE, cause = failure)
        }
        if (!root.isDirectory) throw GamePatchException(GAME_DIR_UNAVAILABLE)
        ledgerFile = File(root, LEDGER_FILE)
        journalFile = File(root, JOURNAL_FILE)
    }

    /**
     * 进入管理页时的状态。[recovered] 为 true 表示这次收尾了上次中断的安装或卸载；
     * [recoveryError] 非空表示收不了尾，收尾失败不影响查看，但之后的安装 / 卸载会被拒绝。
     */
    class Overview(val record: GamePatchRecord?, val recovered: Boolean, val recoveryError: GamePatchException?)

    /** 预演里的一项：将写入的文件及其在补丁包里的来源。 */
    class PlannedFile(
        val file: GamePatchFile,
        internal val entry: GamePatchFileEntry,
        /** 预演时落点的字节数；新增文件为 0。与 [originalModifiedAt] 一起用来识别「确认期间被改过」。 */
        internal val originalLength: Long = 0L,
        internal val originalModifiedAt: Long = 0L,
    )

    /** 安装前的预演结果：只读不写，供确认界面展示并交给 [install]。 */
    class Plan(
        val name: String,
        val files: List<PlannedFile>,
        val skipped: Int,
        val totalBytes: Long,
        internal val createdDirs: List<String>,
    ) {
        val replacedCount: Int get() = files.count { it.file.original }
        val addedCount: Int get() = files.size - replacedCount
    }

    /**
     * 读取状态。[recover] 为 false 时只读：游戏正在运行（或调用方不希望动游戏目录）时用它，
     * 此时未完成的安装 / 卸载原样留着，等游戏退出后再收尾。
     */
    fun open(recover: Boolean = true): Overview {
        val record = read()
        if (record == null || record.state == GamePatchState.INSTALLED) {
            // 上一次安装 / 卸载成功后删日志可能失败（共享存储、只读瞬时状态）：残留的日志文件会让用户
            // 以为补丁没装完，而且下一轮 readJournal 会捡到无关条目。仅可在允许收尾时顺手清掉。
            if (recover) runCatching { deleteJournal() }
            return Overview(record, recovered = false, recoveryError = null)
        }
        if (!recover) return Overview(record, recovered = false, recoveryError = null)
        return try {
            if (record.state == GamePatchState.INSTALLING) {
                rollbackInstall(record)
            } else {
                removeFiles(record, readJournal(), { false }, { _, _ -> })
            }
            Overview(read(), recovered = true, recoveryError = null)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: GamePatchException) {
            // 标上「这是收尾阶段的问题」：同样是 TARGET_CHANGED，安装预演过期时该让用户重选补丁包，
            // 而收尾冲突时补丁包根本不在手上（页面也没有选包入口），提示必须换成「先挪走那个文件」。
            Overview(record, recovered = false, recoveryError = failure.markedAsRecovery())
        } catch (failure: Exception) {
            Overview(record, recovered = false, recoveryError = GamePatchException(IO, cause = failure))
        }
    }

    /**
     * 安装前的预演：不改游戏目录，只算出每个文件是「覆盖」还是「新增」及落点。
     * 已有补丁、路径不安全、落点歧义、残留备份等情况在这里以类型化异常报出，不会写进任何文件。
     */
    fun plan(source: GamePatchSource): Plan {
        // 预演要保证「不改游戏目录」：中途状态留给进入页面时的收尾，这里只拒绝，不自己动手
        read()?.let { current ->
            if (current.state != GamePatchState.INSTALLED) {
                throw GamePatchException(RECOVERY_FAILED, related = current.state.name)
            }
            throw GamePatchException(PATCH_CONFLICT, current.name)
        }
        val resolver = Resolver()
        val planned = ArrayList<PlannedFile>()
        val seen = HashSet<String>()
        val createdDirs = LinkedHashMap<String, Unit>()
        var totalBytes = 0L
        for (entry in source.entries) {
            val parts = GamePatchPaths.segments(entry.path) ?: throw GamePatchException(UNSAFE_PATH, entry.path)
            val path = resolver.resolve(parts)
            // 来源名上的排除清单不够：它按包内相对路径判定，而落点会先按磁盘真实大小写对齐，
            // 两者不是同一套 Unicode 等价规则。这里用**同一份排除清单**对实际落点再判一次，
            // 否则补丁可以借别名把落点指向本该保护的存档（点文件、`.sav`、安装器等）。
            val resolvedParts = path.split('/')
            if (GamePatchPaths.isSkipped(resolvedParts, profile)) {
                throw GamePatchException(UNSAFE_PATH, path)
            }
            // 判重必须与磁盘解析同规则：`matchExisting` 用 `equals(ignoreCase = true)`，而
            // `lowercase()` 不把 `ı`(U+0131) 折成 `i`，两份只差这类字符的条目会一起通过预演，
            // 安装时第二项却被解析成同一个文件，报 TARGET_CHANGED 再回滚。
            if (!seen.add(canonicalKey(path))) throw GamePatchException(ARCHIVE_INVALID, path)
            val original = inspect(path)
            // 备份是否残留与落点现状无关：安装中断后原文件可能已被改名成 `.vanilla.bak` 而落点变空，
            // 此时按「新增」处理会绕过备份检查，装完再卸载只会删掉补丁文件，原文件再也回不到原名。
            val target = safeFileAt(path)
            val backupExists = if (original) {
                safeBackupOf(target, path).exists()
            } else {
                backupExistsForNewTarget(target, path)
            }
            if (backupExists) {
                throw GamePatchException(BACKUP_EXISTS, path)
            }
            if (!original) resolver.collectMissingDirs(path, createdDirs)
            // 记下落点预演时的字节数与修改时间：确认弹窗之后若被别的程序改过，
            // 只看「还存在」会把改后的内容当成原件备份走，用户以为装的是原来那份。
            val existing = if (original) attributesOrNull(safeFileAt(path)) else null
            planned += PlannedFile(
                GamePatchFile(path, original, entry.size),
                entry,
                originalLength = existing?.size() ?: 0L,
                originalModifiedAt = existing?.lastModifiedTime()?.toMillis() ?: 0L,
            )
            totalBytes += entry.size.coerceAtLeast(0L)
        }
        // 预演时用 usableSpace 粗判一次：它可能不计可回收空间而偏保守，这里宁可提前拒绝也不写满存储。
        // 真正的空间不足仍在写入时由 IOException 报出，不会写坏已有的游戏文件。
        // 同一个包里出现「A」与「A/x.ald」这类文件/目录同名，写到一半才会失败；预演阶段就报出来
        // 用「文件集合 + 逐级回退查集合」判断，不物化每个祖先前缀串：深路径下后者能放大成千万级字符串。
        // 报错报在「那个既是文件又被当作目录」的路径上，与旧行为一致。
        val filePaths = planned.mapTo(HashSet(planned.size)) { canonicalKey(it.file.path) }
        // 只在原路径上按 '/' 切分取祖先，再逐个转小写查表：`lowercase(Locale.ROOT)` 会把 `İ`
        // 变成两个 UTF-16 码元，用它算出的下标截取原路径会越界或截错。
        val clash = planned.firstNotNullOfOrNull { plannedFile ->
            val path = plannedFile.file.path
            var cut = path.lastIndexOf('/')
            var hit: String? = null
            while (cut > 0) {
                val ancestor = path.substring(0, cut)
                if (canonicalKey(ancestor) in filePaths) { hit = ancestor; break }
                cut = path.lastIndexOf('/', cut - 1)
            }
            hit
        }
        clash?.let { throw GamePatchException(TARGET_IS_DIRECTORY, it) }
        // 两种「未知」要分开：取不到文件系统信息时不做判断（≠ 空间不足），但能取到且为 0
        // 必须按不足拒绝——否则用户确认后才在写盘阶段失败，违背「写盘前拒绝」。
        val usable = try {
            Files.getFileStore(root.toPath()).usableSpace
        } catch (_: IOException) {
            null
        }
        if (usable != null && usable < totalBytes + FREE_SPACE_HEADROOM) {
            // detail 是「还差多少」，不是补丁总大小：文案写的是「至少还需要 %1$s」
            throw GamePatchException(NOT_ENOUGH_SPACE, (totalBytes + FREE_SPACE_HEADROOM - usable).toString())
        }
        // 深的在前：回滚与卸载时先删子目录再删父目录
        val dirs = createdDirs.keys.sortedByDescending { it.count { ch -> ch == '/' } }
        // 账本必须装得下「这份计划最终要记的东西」，包括将要创建的目录：
        // 等到写盘才发现超限，日志与账本已经落盘、目录也开始创建，只能整轮回滚。
        GamePatchLedgerCodec.ensureWithinAliceHubLimit(
            GamePatchRecord(
                name = source.name,
                version = source.name,
                id = 0,
                base = 0,
                installedAt = 0L,
                state = GamePatchState.INSTALLING,
                files = planned.map { it.file },
                createdDirs = dirs,
                totalBytes = totalBytes,
            ),
        )
        return Plan(source.name, planned, source.skipped, totalBytes, dirs)
    }

    fun install(
        plan: Plan,
        isCancelled: () -> Boolean = { false },
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): GamePatchRecord {
        abandonedCommits.clear()
        // 中途状态一律拒绝：收尾只发生在进入页面（open），不在写盘路径里顺手做
        read()?.let { current ->
            if (current.state != GamePatchState.INSTALLED) {
                throw GamePatchException(RECOVERY_FAILED, related = current.state.name)
            }
            throw GamePatchException(PATCH_CONFLICT, current.name)
        }
        // 预演与安装之间隔着确认弹窗，期间可能有别的程序写进游戏目录。落点现状一旦与预演不一致，
        // 「新增」的文件会被无备份地覆盖掉，所以这里逐项复核，任何一项不符都要求重新预演
        plan.files.forEach { planned ->
            // 先解析一次落点，后续存在性/类型/备份全部按同一个真实路径判定。
            // 只按记录里的拼写查存在性、再用解析后的路径查备份，会在大小写敏感卷上
            // 漏掉「预演时不存在、确认前被创建为另一种拼写」的文件。
            val target = safeFileAt(planned.file.path)
            val original = inspectResolved(planned.file.path, target)
            if (original != planned.file.original) throw GamePatchException(TARGET_CHANGED, planned.file.path)
            if (original) {
                val current = attributesOrNull(target)
                    ?: throw GamePatchException(TARGET_CHANGED, planned.file.path)
                if (current.size() != planned.originalLength ||
                    current.lastModifiedTime().toMillis() != planned.originalModifiedAt
                ) {
                    throw GamePatchException(TARGET_CHANGED, planned.file.path)
                }
            }
            // 与 plan 一致：残留备份对「新增」和「覆盖」两类落点都要拒绝。
            val backupExists = if (original) {
                safeBackupOf(target, planned.file.path).exists()
            } else {
                backupExistsForNewTarget(target, planned.file.path)
            }
            if (backupExists) {
                throw GamePatchException(BACKUP_EXISTS, planned.file.path)
            }
        }
        // createdDirs 必须在真正建目录的那一刻采集：预演到确认之间，别的程序可能已经建好了
        // 同名目录；沿用预演结果会在卸载时把别人建的目录当成补丁的、一并删掉。
        var record = GamePatchRecord(
            name = plan.name,
            version = plan.name,
            id = 0,
            base = 0,
            installedAt = System.currentTimeMillis(),
            state = GamePatchState.INSTALLING,
            files = plan.files.map { it.file },
            createdDirs = emptyList(),
            totalBytes = plan.totalBytes,
        )
        // 清单先落盘再动文件：此后任何时刻中断，恢复流程都知道该回滚哪些文件
        // 进度日志同步清空：上一次卸载留下的条目会把回滚带到与这次安装无关的路径上
        journalReset()
        write(record)
        lateinit var installed: GamePatchRecord
        try {
            plan.files.forEachIndexed { index, planned ->
                if (isCancelled()) throw CancellationException("Game patch install cancelled")
                apply(planned) { createdDir ->
                    if (createdDir !in record.createdDirs.orEmpty()) {
                        // 先追加到进度日志：恢复只删除日志里明确记下的目录。追加是 O(1)，
                        // 不必为每个新建目录重写并同步整份账本；最终目录列表在提交 INSTALLED 时一次写入。
                        record = record.copy(createdDirs = record.createdDirs.orEmpty() + createdDir)
                        journalAppend(DIRECTORY_STEP, createdDir)
                    }
                }
                onProgress(index + 1, plan.files.size)
            }
            // 最后一个文件写完到提交之间也可能被取消：此时不落 INSTALLED，按取消回滚，
            // 否则调用方以为撤回了、记录却说装好了
            if (isCancelled()) throw CancellationException("Game patch install cancelled")
            // 收尾的记录写不进去同样回滚：记不下来的补丁等于没装。
            installed = record.copy(state = GamePatchState.INSTALLED)
            write(installed)
            runCatching { deleteJournal() }
        } catch (failure: Throwable) {
            // 回滚自身失败时记录仍留在 INSTALLING，下次进入管理页会继续收尾
            runCatching { rollbackInstall(record) }
            throw failure.asPatchFailure()
        }
        return installed
    }

    /**
     * 卸载当前补丁并还原，返回被卸载的记录。游戏文件只在预检通过后才开始变动；
     * 中途失败时记录留在 [GamePatchState.REMOVING]，下次进入管理页按进度日志续做。
     */
    fun uninstall(
        /**
         * 用户确认弹窗显示的那条记录。锁内与当前账本比对：分屏里另一个页面可能已经把 A 卸掉、
         * 又装了 B，而这个页面的确认框还停在 A 上——不比对就会把用户没看到的 B 卸掉。
         */
        expect: GamePatchRecord? = null,
        isCancelled: () -> Boolean = { false },
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): GamePatchRecord {
        abandonedCommits.clear()
        val record = read() ?: throw GamePatchException(PATCH_NOT_FOUND)
        // 身份取「名字 + 安装时刻 + 清单」：AliceHub 写的记录 installedAt 恒为 0，只比较前两项时
        // 两份同版本号的外部账本会被当成同一份，确认了 A 却卸掉 B。
        if (expect != null && (expect.name != record.name ||
                expect.installedAt != record.installedAt ||
                expect.files != record.files)
        ) {
            throw GamePatchException(PATCH_CONFLICT, record.name)
        }
        // 中途状态一律拒绝：续做只在进入页面时发生，卸载自己不顺手收别人的尾
        if (record.state != GamePatchState.INSTALLED) {
            throw GamePatchException(RECOVERY_FAILED, related = record.state.name)
        }
        // 受保护路径复查：外部账本可能把存档、点文件或安装器标成「补丁新增」，
        // 用户确认卸载后就会把它们删掉 —— 这类条目没有备份可退，删掉即永久丢失。
        //
        // 只查 `original = false`：`original = true` 的动作是「删补丁内容、把备份改回原名」，
        // 拒绝它并不会保护任何东西，反而会把用户原件永久留在 `.vanilla.bak` 下。
        // 判定必须跑在**磁盘解析后的真实路径**上：账本里的写法与磁盘名可能只差 Unicode
        // 等价类（`ſavedata` 与 `savedata`），按账本原文比较会被绕过。
        record.files.firstOrNull { !it.original && isProtectedOnDisk(it.path) }?.let {
            throw GamePatchException(PROTECTED_TARGET, it.path)
        }
        // 预检：任何一个原文件的备份缺失、或落点被同名目录占住，都不动游戏目录，补丁保持原样可继续使用
        record.files.firstOrNull { it.original && !safeBackupOf(safeFileAt(it.path), it.path).isFile }?.let {
            throw GamePatchException(BACKUP_MISSING, it.path)
        }
        record.files.map { safeFileAt(it.path) }.firstOrNull { it.isDirectory }?.let {
            throw GamePatchException(TARGET_IS_DIRECTORY, relative(it))
        }
        // 状态先落盘再动文件：此后任何时刻中断，恢复流程都知道该续做卸载
        val removing = record.copy(state = GamePatchState.REMOVING)
        // 日志必须是这次卸载自己的：上一次安装留下的条目会把续做带到与卸载无关的路径上
        journalReset()
        write(removing)
        return try {
            removeFiles(removing, emptyMap(), isCancelled, onProgress)
            record
        } catch (failure: Throwable) {
            throw failure.asPatchFailure()
        }
    }

    /**
     * 移除安装记录但不碰游戏文件：原文件的备份已丢失、无法还原时的最后出路。
     *
     * 不删 `.vanilla.bak`：`forget` 只在备份不可用、落点被占或路径不安全时开放，
     * 那些分支里备份往往正是原文件的唯一副本，删掉等于永久销毁用户数据。
         * 备份保留在原位；残留备份会触发 [BACKUP_EXISTS]，由用户手动检查处理，绝不自动覆盖或删除。
     */
    fun forget(expect: GamePatchRecord? = null, expectCorrupt: Boolean = false) {
        // 确认框可能停留很久：另一个页面可能已经把 A 移除、又装了补丁 B。这里在锁内复核
        // 用户确认的那份记录是否仍是当前记录，避免把用户没看到的 B 一并移除。
        val current = runCatching { read() }.getOrNull()
        if (expect != null) {
            if (current != null &&
                (current.name != expect.name ||
                    current.installedAt != expect.installedAt ||
                    current.files != expect.files)
            ) {
                throw GamePatchException(PATCH_CONFLICT, current.name)
            }
        } else if (expectCorrupt && current != null) {
            // 用户确认时账本「损坏、读不出来」，此刻它已变成一份有效记录（别的页面清掉损坏账本后
            // 又装了 B）：这条旧确认不能删掉 B 的账本。
            throw GamePatchException(PATCH_CONFLICT, current.name)
        }
        // 账本读不出来（损坏、被别的工具写坏）时正是最需要这条出路的时候：读失败按「没有可清理的记录」处理，
        // 继续往下写空记录；真正的 IO 失败仍由下面的 write 抛出
        write(null)
        runCatching { deleteJournal() }
    }

    private fun apply(planned: PlannedFile, onDirectoryCreated: (String) -> Unit) {
        // 每个文件写入前先作废它父目录的缓存：前面的写入可能刚改了同一目录
        safeFileAt(planned.file.path).parentFile?.let { invalidateListing(it) }
        val file = planned.file
        val target = safeFileAt(file.path)
        val parent = target.parentFile ?: throw GamePatchException(UNSAFE_PATH, file.path)
        createDirectoriesRecording(parent, onDirectoryCreated)
        if (file.original) {
            // 预演到逐项写入之间隔了确认弹窗与前面若干文件，备份位置可能已经被占住；
            // rename 在 Linux 上是静默覆盖，这里必须逐项复检，不能只依赖预演与循环前那一次
            val backup = safeBackupOf(target, file.path)
            if (backup.exists()) throw GamePatchException(BACKUP_EXISTS, file.path)
            // 落点可能在前面几个文件写入期间被换成目录：那样 rename 会把整个目录搬去当备份，
            // 之后卸载又因「备份不是普通文件」失败，原件与补丁内容都回不去。这里按 NOFOLLOW 复检。
            val attributes = attributesOrNull(target)
            if (attributes == null || !attributes.isRegularFile) {
                throw GamePatchException(TARGET_CHANGED, file.path)
            }
            // 全量复核发生在循环之前，前面几项写入可能耗时较久：这里再比一次预演记下的
            // 长度与 mtime，识别「复核之后、备份之前」被换成另一个普通文件的情形。
            if (attributes.size() != planned.originalLength ||
                attributes.lastModifiedTime().toMillis() != planned.originalModifiedAt
            ) {
                throw GamePatchException(TARGET_CHANGED, file.path)
            }
            journalAppend(BACKUP_STEP, file.path)
            move(target, backup)
        } else if (attributesOrNull(target) != null) {
            // 新增文件没有备份可退：确认期间被别的程序放进来的同名文件一旦被 rename 覆盖就找不回来了。
            // 备份那一侧有 rename 冲突兜底，这一侧只能靠这里
            throw GamePatchException(TARGET_CHANGED, file.path)
        }
        val staged = Files.createTempFile(parent.toPath(), TEMP_PREFIX, TEMP_SUFFIX)
        try {
            var written = 0L
            // 长度相同的损坏条目只能靠 CRC 发现：ZIP 的 STORED 条目按原样返回字节，
            // 不比对就会把改过的内容当成补丁写进游戏目录并报安装成功。
            val crc = java.util.zip.CRC32()
            planned.entry.open().use { input ->
                Files.newOutputStream(staged).use { output ->
                    val buffer = ByteArray(IO_BUFFER_SIZE)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        written += count
                        crc.update(buffer, 0, count)
                        // 条目声明的长度是上限：压缩包可以谎报一个小体积再解出天文数字，写到一半就停
                        if (file.size >= 0 && written > file.size) throw GamePatchException(ARCHIVE_INVALID, file.path)
                    }
                }
            }
            if (file.size >= 0 && written != file.size) throw GamePatchException(ARCHIVE_INVALID, file.path)
            if (planned.entry.crc32 >= 0 && crc.value != planned.entry.crc32) {
                // 值不符即整轮回滚（现有路径），绝不用损坏的字节替换目标文件
                throw GamePatchException(ARCHIVE_INVALID, file.path)
            }
            if (file.original) {
                // 记在落点提交之前：日志里出现 W 就意味着这个路径上可能已经有补丁内容，
                // 回滚据此才敢删；反过来记在提交之后，改名与记日志之间断掉就会漏掉一个已写入的文件
                journalAppend(WRITE_STEP, file.path)
                commitWithoutReplacing(staged, target, file.path)
            } else {
                // 新增文件没有备份可退，也不能先记 W 再占位：占位失败时日志已写着 W，
                // 回滚会把别人刚放下的同名文件删掉。先独占占位（只建一个空文件），
                // 占到之后这条路径才是我们的，此后再记 W 与提交。
                reserveNewTarget(target)
                // 占位成功后立刻在日志里登记归属：进程若在「占位完成、W 尚未写入」之间退出，
                // 恢复仍能从日志认出这个空文件是本次占位留下的并清掉它，而不是把它当成原文件。
                journalAppend(RESERVED_STEP, file.path)
                journalAppend(WRITE_STEP, file.path)
                commitReserved(staged, target, file.path)
            }
        } finally {
            runCatching { Files.deleteIfExists(staged) }
        }
    }

    /**
     * 撤销一次未完成的安装：按进度日志从后往前还原，清掉临时文件与新建的空目录，最后删掉记录。
     * 日志里没出现过的路径一律不动——记录是在动文件之前就写好的，它列着全部文件，
     * 但中断可能发生在第一个文件之前，那些路径上现在是用户自己的文件。
     */
    private fun rollbackInstall(record: GamePatchRecord) {
        // 每次恢复都从干净的内存指纹表开始：同一实例若先后处理两个事务，上一次留下的
        // (size, mtime) 会让「备份丢失 + 落点恰好等长同 mtime」被误判成已还原。
        restoreStamps.clear()
        val touched = readJournal()
        // 每次恢复只读一次日志里的原件身份表：逐条重读会让工作量随「条目数 × 日志长度」增长。
        // 只在本轮恢复内有效，不跨 open() 复用——两次调用之间日志可能已变化。
        val facts = readRecoveryFacts()
        // 临时文件清理只针对本次事务：记录里的 installedAt 是安装开始时刻，早于它的
        // 同格式文件是用户自己的，不能因为名字像临时文件就删掉。
        val transactionStartedAt = record.installedAt
        // 日志为空说明清单落盘之后、第一个文件之前就断了：游戏目录里的文件一个都没动过
        val files = record.files.associateBy { it.path }
        touched.entries.toList().asReversed().forEach { (path, step) ->
            val file = files[path] ?: return@forEach
            undoInstall(file, step, facts)
        }
        // 日志里的目录记录也是本次安装的归属：崩溃只发生在 mkdir 之后、账本提交之前时，
        // 账本里没有这些目录，但日志有——回滚要用它们补上，不能留下空目录。
        val journalDirs = readJournalDirs()
        if (journalDirs.isNotEmpty()) {
            removeCreatedDirs((record.createdDirs.orEmpty() + journalDirs).distinct())
        }
        // 临时文件按记录里的父目录清：中断可能发生在建好目录、还没写进日志的时候
        (record.files.map { it.path.substringBeforeLast('/', "") } + touched.keys.map { it.substringBeforeLast('/', "") })
            .distinct()
            .forEach { parent ->
                val directory = if (parent.isEmpty()) {
                    root
                } else {
                    try {
                        safeFileAt(parent)
                    } catch (_: GamePatchException) {
                        return@forEach
                    }
                }
                if (directory.isDirectory) cleanOwnedTempLeftovers(directory, transactionStartedAt)
            }
        removeCreatedDirs(record.createdDirs)
        write(null)
        runCatching { deleteJournal() }
    }

    /**
     * 撤销单个文件：[step] 是它在进度日志里走到的最远一步。
     * 新增文件只在开始写入之后才删；覆盖原文件的只有备份真的存在才改回去。
     *
     * 备份不在有两种情况必须分开：只走到 [BACKUP_STEP] 说明改名可能还没发生，原文件仍在原处，
     * 静默跳过是对的；走到 [WRITE_STEP] 或 [RESTORE_STEP] 之后备份才不见，只能是被外部删掉，
     * 此时落点上留着补丁内容，跳过就等于「记录删了、补丁还在、再也卸不掉」——必须报错留住记录。
     *
     * [RESTORE_STEP] 是例外：撤销同样「先记日志再改名」（见 [restore]），所以日志记到 R 而备份不在，
     * 只能说明这一步已经做完了——上一次撤销就断在这儿。把它当外部删除报错，会让「撤销中途再被中断」
     * 永久卡在 BACKUP_MISSING，而这正是 SPEC §8 要求能收尾的情形。
     */
    private fun undoInstall(file: GamePatchFile, step: Char, facts: RecoveryFacts) {
        val target = safeFileAt(file.path)
        // 提交被拒（日志有 `X`）说明这条落点从未被本次安装取得：无论是不是覆盖项，
        // 落点上的文件都可能是「复制耗时期间」别人放下的，回滚一律不碰它。
        if (file.path in facts.abandoned) {
            // 用户按提示把后来文件移走后，落点可能已经空了：这时不该再永久卡住。
            // 落点仍被占用才继续拒绝。
            if (attributesOrNull(target) != null) throw GamePatchException(TARGET_CHANGED, file.path)
            if (!file.original) return
            // 覆盖项：落点已空，把备份安全还原回去（abandoned 只用于拒绝删除，不阻止还原）
            val abandonedBackup = safeBackupOf(target, file.path)
            val abandonedAttributes = attributesOrNull(abandonedBackup)
            if (abandonedAttributes?.isRegularFile != true) throw GamePatchException(BACKUP_MISSING, file.path)
            restoreFromBackup(
                file, target, abandonedBackup, abandonedAttributes,
                facts.targets, facts.targetFingerprints, facts.unreadableTargets, emptySet(), facts.restored,
            )
            return
        }
        if (!file.original) {
            // 占位登记与开始写入都说明这条路径上的文件是本次安装建的（占位本身也是我们建的
            // 空文件），两种情况都要清掉，否则中断会留下一个 0 字节文件被下次预演当成原文件。
            // `P`（占位成功）与 `W`（已开始写入）都说明这条路径由本次安装取得：新增文件一定
            // 先占位再记 `W`（提交被拒的情形已在函数开头拦掉）。
            if (step == WRITE_STEP || step == RESERVED_STEP) {
                val attributes = attributesOrNull(target)
                if (step == RESERVED_STEP && attributes != null && attributes.size() != 0L) {
                    // 占位之后又发生过写入：只有仍是 0 字节才确定是我们留下的占位，
                    // 否则可能已被别人改写，保留并报错交给用户处置
                    throw GamePatchException(TARGET_CHANGED, file.path)
                }
                deleteFile(target)
            }
            return
        }
        val backup = safeBackupOf(target, file.path)
        // 备份必须仍是普通文件：中断期间它被换成目录时，先把目录搬到落点上再删账本，
        // 会把原文件路径变成目录并谎报还原成功。先复检，再记 R 与删除目标。
        val backupAttributes = attributesOrNull(backup)
        val backupIsFile = backupAttributes != null && backupAttributes.isRegularFile
        if (!backup.exists()) {
            // 备份不在有两种情况必须分开：只走到 B 说明改名可能还没发生、原文件仍在原处；
            // 走到 W 或 R 之后备份才不见，落点上留着的是补丁内容或被删掉的目标，
            // 都不能当作撤销成功——否则会「记录删了、补丁还在」。
            //
            // B 阶段不能用「目标与补丁长度比较」来判断：原文件与补丁等长时会被误判成
            // 「备份丢了」，把完好的原文件报成 BACKUP_MISSING 并永久卡在 INSTALLING。
            // B 只表示「备份步骤已登记、改名可能还没发生」，落点存在即是尚未备份的正常状态。
            if (step == BACKUP_STEP) {
                if (attributesOrNull(target) == null) throw GamePatchException(BACKUP_MISSING, file.path)
                return
            }
            if (step == WRITE_STEP || attributesOrNull(target) == null || !matchesOriginalFingerprint(file, target, facts)) {
                throw GamePatchException(BACKUP_MISSING, file.path)
            }
            return
        }
        if (!backupIsFile) {
            throw GamePatchException(BACKUP_MISSING, file.path)
        }
        // 备份存在就说明原件已被改名移走（`move` 是 rename，不是复制）：此时落点上若有文件，
        // 那必然是中断期间别人放进去的，不是原件。回滚不能删掉它再覆盖。
        // 落点为空是正常情形（改名已完成、补丁内容还没写），照常把备份改回去。
        if (step == BACKUP_STEP && attributesOrNull(target) != null) {
            throw GamePatchException(TARGET_CHANGED, file.path)
        }
        restoreFromBackup(file, target, backup, backupAttributes, facts.targets, facts.targetFingerprints, facts.unreadableTargets, facts.abandoned)
    }

    /**
     * 按记录删除补丁文件。[started] 是上次已记入进度日志的文件，从中断处续做时传入。
     * 全部完成后删掉进度日志与安装记录。
     */
    private fun removeFiles(
        record: GamePatchRecord,
        started: Map<String, Char>,
        isCancelled: () -> Boolean,
        onProgress: (done: Int, total: Int) -> Unit,
    ) {
        // 进度日志先于任何文件操作建好。续做时不能清空：已记下的路径一旦丢掉，
        // 下次中断后这些文件会被重新当成「待还原」，而它们的备份早已改回原名 → BACKUP_MISSING 永久卡死
        // 先读表再重置：顺序反过来时，`started` 为空的分支读到的一定是刚被截断的空日志。
        // 本轮恢复只解析一次原件身份表（逐条重读会让工作量随条目数 × 日志长度增长）。
        val facts = readRecoveryFacts()
        // 只有「确实没有任何日志内容」才是首次卸载，才需要初始化日志。
        // 步骤表为空但日志里有 `T` 时不能重置：那些行是上一轮还原的身份保护证据，
        // 清掉就等于放弃了「不删后来者」的判据。
        if (started.isEmpty() && !journalHasAnyLine()) journalReset()
        // 每次恢复都从干净的内存指纹表开始，避免上一次事务留下的 (size, mtime) 被当成证据
        restoreStamps.clear()
        val total = record.files.size
        record.files.forEachIndexed { index, file ->
            if (isCancelled()) throw CancellationException("Game patch removal cancelled")
            // 只对「覆盖了原文件」的路径走续做：日志是上一轮留下的，路径可能在当前记录里是新增文件，
            // 那种情况必须照常删除，否则会漏删
            if (file.original && started.containsKey(file.path)) finishStarted(file, facts) else restore(file, facts)
            onProgress(index + 1, total)
        }
        if (record.createdDirs == null) {
            // 记录里没有目录归属信息（外部工具写的标准形状账本即如此）：**不删任何目录**。
            // 标准账本只证明「这个文件是新增项」，证明不了它的父目录也是补丁建的；
            // 补丁若把一个文件放进用户原有的空目录，按「新增文件的空父目录」去剪就会删掉用户的目录。
            // 代价是可能留下空目录——可见且可逆，远好过删掉不属于我们的目录。
        } else {
            removeCreatedDirs(record.createdDirs)
        }
        // 先删记录再删日志：顺序反了会留下「记录还在、日志已丢」的状态，恢复时无从续做。
        // 日志是最后一步的残留物，删不掉也只是一份没有记录作依据的无害文件
        write(null)
        runCatching { deleteJournal() }
    }

    private fun restore(file: GamePatchFile, facts: RecoveryFacts) {
        val target = safeFileAt(file.path)
        if (!file.original) {
            // 删除前按**实际落点**复核受保护路径：卸载预检跑在写入 REMOVING 之前，若那次
            // 别名还解析不到存档（文件当时不存在），续做时才出现，这里必须再拦一次——
            // 这条路径没有备份可退，删掉即永久丢失。
            if (isProtectedOnDisk(file.path)) throw GamePatchException(PROTECTED_TARGET, file.path)
            deleteFile(target)
            return
        }
        val backup = safeBackupOf(target, file.path)
        // 按 NOFOLLOW 认普通文件：中间状态里备份可能是符号链接或目录
        val backupAttributes = attributesOrNull(backup)
        if (backupAttributes?.isRegularFile != true) throw GamePatchException(BACKUP_MISSING, file.path)
        restoreFromBackup(file, target, backup, backupAttributes, facts.targets, facts.targetFingerprints, facts.unreadableTargets, facts.abandoned)
    }

    /**
     * 把备份改名回原名，并留下跨进程可核验的原件身份。
     *
     * 三处还原（`restore`、`undoInstall`、`finishStarted`）必须共用这一入口：
     * 若某一条漏写 [RESTORED_STEP]，那么「搬回原件后进程又退出」的下一次打开就只能报
     * `BACKUP_MISSING`——原件其实已经在原位，用户却只能手动「移除安装记录」。
     *
     * 顺序是「记 F（原件身份）→ 记 R（已开始还原）→ 删目标 → 改名」：任何一步之后中断，
     * 下次都能凭日志里的 F 确认「这个路径确实还原过」。
     */
    private fun restoreFromBackup(
        file: GamePatchFile,
        target: File,
        backup: File,
        backupAttributes: java.nio.file.attribute.BasicFileAttributes,
        targetIdentities: Map<String, Pair<Long, Long>>,
        targetFingerprints: Map<String, String>,
        unreadableTargets: Set<String>,
        abandonedTargets: Set<String>,
        restoredIdentities: Map<String, Pair<Long, Long>> = emptyMap(),
    ) {
        // 还原是「先删目标、再把备份改名回来」。若在这两步之间中断，用户可能已经在空位放进
        // 自己的文件，而下次恢复只看「备份还在」就会把那个文件删掉——它没有自己的备份。
        //
        // 所以先把「目标当时是什么」写进日志：有目标就记它的身份，没有目标就显式记「不存在」。
        // 少了「不存在」这一种，恢复时无法区分「首次还原」与「中断后目标已被我们删掉」，
        // 也就无法拒绝在此期间冒出来的占位文件。
        // 「已登记但不可读」不能当成未登记：重新登记会把当前文件当成旧目标删掉。
        if (file.path in abandonedTargets || (targetIdentities[file.path] == null && file.path in unreadableTargets)) {
            throw GamePatchException(RECOVERY_FAILED, file.path)
        }
        val recorded = targetIdentities[file.path]
        val recordedFingerprint = targetFingerprints[file.path]
        val current = attributesOrNull(target)
        when {
            recorded == null -> {
                val payload = if (current == null) {
                    "${file.path}\t$TARGET_ABSENT\t$TARGET_ABSENT"
                } else {
                    val fingerprint = sampleFingerprint(target) ?: TARGET_ABSENT
                    "${file.path}\t${current.size()}\t${current.lastModifiedTime().toMillis()}\t$fingerprint"
                }
                journalAppend(TARGET_STEP, payload)
            }
            // 记录说「当时没有目标」，现在却有文件：那是中断期间别人放进去的，不能删。
            recorded == TARGET_ABSENT_MARKER -> if (current != null) {
                throw GamePatchException(TARGET_CHANGED, file.path)
            }
            // 记录过身份：目标还在就必须身份一致；已被我们删掉则继续走改名。
            current != null -> {
                if (current.size() != recorded.first ||
                    current.lastModifiedTime().toMillis() != recorded.second
                ) {
                    throw GamePatchException(TARGET_CHANGED, file.path)
                }
                // 元数据一致还不够：同一秒内等长改写会得到相同的大小与 mtime。
                // 有指纹时必须内容也一致；读不出内容按冲突处理（fail-closed）。
                recordedFingerprint?.let { expected ->
                    // 命名管道在无写端时 open 会阻塞，管理页会整页挂住；非普通文件一律按冲突处理
                    if (!current.isRegularFile) throw GamePatchException(TARGET_CHANGED, file.path)
                    if (sampleFingerprint(target) != expected) throw GamePatchException(TARGET_CHANGED, file.path)
                }
            }
        }
        val size = backupAttributes.size()
        val modifiedAt = backupAttributes.lastModifiedTime().toMillis()
        journalAppend(RESTORED_STEP, "${file.path}\t$size\t$modifiedAt")
        journalAppend(RESTORE_STEP, file.path)
        deleteFile(target)
        try {
            move(backup, target)
        } catch (failure: IOException) {
            // 备份在「查过是普通文件」与「改名」之间消失：这是备份丢失，不是通用 IO 失败。
            // 用准确的错误码收场，用户看到「缺少原文件备份」而不是一句「读写失败」。
            if (!backup.exists()) throw GamePatchException(BACKUP_MISSING, file.path)
            throw GamePatchException(IO, cause = failure)
        }
        restoreStamps[file.path] = size to modifiedAt
    }

    /** 上次记入日志后中断的原文件：备份还在就补上最后的改名，备份已不在就是已经还原。 */
    private fun finishStarted(file: GamePatchFile, facts: RecoveryFacts) {
        val target = safeFileAt(file.path)
        val backup = safeBackupOf(target, file.path)
        if (backup.exists()) {
            // 与 restore 一致：备份必须是普通文件。中断期间它被换成目录时，先把目录搬到落点上
            // 再删账本，会把原文件路径变成目录、并谎报还原成功。
            val backupAttributes = attributesOrNull(backup)
            if (backupAttributes?.isRegularFile != true) {
                throw GamePatchException(BACKUP_MISSING, file.path)
            }
            restoreFromBackup(file, target, backup, backupAttributes, facts.targets, facts.targetFingerprints, facts.unreadableTargets, facts.abandoned)
            return
        }
        // 备份不在时不能仅凭「落点存在」判定已还原：尚未删除的补丁目标同样是普通文件。
        // 只有落点与记录里的原始指纹一致，才认这一步确实做完了；否则保留记录报错。
        if (attributesOrNull(target) == null || !matchesOriginalFingerprint(file, target, facts)) {
            throw GamePatchException(BACKUP_MISSING, file.path)
        }
    }

    /**
     * 提交新写入的文件，但不覆盖确认期间出现在落点上的任何东西。
     * `move` 用的 `REPLACE_EXISTING` 对「新增」是错的：那会把别人刚放下的同名文件静默换掉。
     */
    /**
     * 用 `CREATE_NEW` 独占占位。同目录 `ATOMIC_MOVE` 等价 rename()，会静默覆盖别人刚放下的同名文件，
     * 且不会抛 `FileAlreadyExistsException`，所以必须先用独占创建把名字抢下来。
     */
    private fun reserveNewTarget(to: File) {
        try {
            Files.newOutputStream(to.toPath(), java.nio.file.StandardOpenOption.CREATE_NEW).close()
        } catch (_: java.nio.file.FileAlreadyExistsException) {
            throw GamePatchException(TARGET_CHANGED, relative(to))
        } catch (failure: IOException) {
            throw GamePatchException(IO, cause = failure)
        }
    }

    /**
     * 持久化「提交被拒，本路径未取得归属」。
     *
     * 只能落盘：提交被拒后账本仍是 `INSTALLING`，真正删文件的是**下一次** `open()` 的回滚，
     * 那时进程内标记早没了。写失败不改变结论——调用方仍要按 `TARGET_CHANGED` 失败，
     * 只是这种情况下续做会退化为保守拒绝（`W` + 目标存在 → 保留文件）。
     */
    private fun abandon(path: String) {
        runCatching { journalAppend(ABANDONED_STEP, path) }
    }

    /** 占位成功后才提交内容：此时落点是我们自己的空文件，替换它不会碰到别人的数据。 */
    private fun commitReserved(from: java.nio.file.Path, to: File, path: String) {
        // 占位是我们建的空文件：若这期间被别的程序换成了非空文件，就不再是我们的落点
        val placeholder = attributesOrNull(to)
        if (placeholder != null && !placeholder.isRegularFile) {
            // 落点被换成同名目录：那不是我们建的（我们建的是 0 字节普通文件），
            // 删掉就是删别人的目录。只登记拒绝并报错，落点保持原样。
            abandon(path)
            throw GamePatchException(TARGET_CHANGED, path)
        }
        if (placeholder != null && placeholder.size() != 0L) {
            abandon(path)
            throw GamePatchException(TARGET_CHANGED, path)
        }
        try {
            Files.move(from, to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from, to.toPath(), REPLACE_EXISTING)
        } catch (failure: IOException) {
            // 占位是本函数刚建的 0 字节文件：搬不过来就撤掉，不留下假的目标
            runCatching { Files.deleteIfExists(to.toPath()) }
            throw GamePatchException(IO, cause = failure)
        }
    }

    /**
     * 把已写好的临时文件提交到落点，**不覆盖**在复制期间出现的文件。
     *
     * `ATOMIC_MOVE` 在 POSIX 上就是 `rename()`，目标已存在时会静默替换——这正是「复制耗时期间
     * 别的程序放下一个文件」被覆盖的原因。这里先用 `Files.createFile` 原子地取得落点
     * （目标已存在即 `FileAlreadyExistsException`，含 Android FUSE 在内的文件系统都支持），
     * 再把内容搬到自己刚建的空占位上：不依赖硬链接，也没有「检查后改名」的窗口。
     *
     * 残余窗口：从取得落点到搬入之间，别人若**先删掉**我们刚建的空文件再放入自己的文件，
     * 搬入会替换掉它。这段窗口是微秒级，与新增文件的占位路径同等强度。
     */
    private fun commitWithoutReplacing(from: java.nio.file.Path, to: File, path: String) {
        val sourceStamp = attributesOrNull(from.toFile())?.lastModifiedTime()?.toMillis()
        try {
            Files.createFile(to.toPath())
        } catch (_: FileAlreadyExistsException) {
            abandon(path)
            throw GamePatchException(TARGET_CHANGED, path)
        } catch (failure: IOException) {
            abandon(path)
            throw GamePatchException(IO, cause = failure)
        }
        try {
            Files.move(from, to.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from, to.toPath(), REPLACE_EXISTING)
        } catch (failure: IOException) {
            // 搬不进来就撤掉自己建的空位，不留假的目标
            runCatching { Files.deleteIfExists(to.toPath()) }
            abandon(path)
            throw GamePatchException(IO, cause = failure)
        }
        if (sourceStamp != null) {
            runCatching {
                Files.setLastModifiedTime(to.toPath(), java.nio.file.attribute.FileTime.fromMillis(sourceStamp))
            }
        }
    }

    private fun deleteFile(file: File) {
        val attributes = try {
            Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
        } catch (_: NoSuchFileException) {
            return
        }
        if (attributes.isDirectory) throw GamePatchException(TARGET_IS_DIRECTORY, relative(file))
        Files.deleteIfExists(file.toPath())
    }

    /** 落点必须仍在游戏根内、整条路径都不是符号链接，上级不能被同名文件占住；返回「已有原文件」。 */
    private fun inspect(path: String): Boolean {
        return inspectResolved(path, File(root, path))
    }

    /**
     * 按已解析的落点判断它是否是已存在的普通文件。
     *
     * 解析只发生一次，存在性、类型与备份检查才能落在同一个路径上；否则「预演时不存在、
     * 确认前被创建成另一种大小写拼写」的文件会被当成新增项，进而在安装时被无备份覆盖。
     */
    private fun inspectResolved(path: String, target: File): Boolean {
        val parts = path.split('/')
        var directory = root
        for (index in 0 until parts.size - 1) {
            directory = File(directory, parts[index])
            // 逐段按 NOFOLLOW 看：中间某级是符号链接时，canonicalFile 之后才知道跑到了哪，
            // 而删除与改名已经在那个位置发生了
            val attributes = attributesOrNull(directory) ?: return false
            if (attributes.isSymbolicLink) throw GamePatchException(UNSAFE_PATH, path)
            if (!attributes.isDirectory) throw GamePatchException(PATH_BLOCKED, path)
        }
        val attributes = attributesOrNull(target) ?: return false
        if (attributes.isSymbolicLink) throw GamePatchException(UNSAFE_PATH, path)
        if (!attributes.isRegularFile) throw GamePatchException(TARGET_IS_DIRECTORY, path)
        return true
    }

    /**
     * 只清理能确认属于本次安装的临时文件：除名字前缀后缀外，还要求它是普通文件、创建时间不早于
     * 本次事务开始。用户原本就放在未处理目录里的同名格式文件不会被误删。
     */
    private fun cleanOwnedTempLeftovers(dir: File, since: Long) {
        val names = dir.list() ?: return
        names.filter { it.startsWith(TEMP_PREFIX) && it.endsWith(TEMP_SUFFIX) }
            .forEach { name ->
                val candidate = File(dir, name)
                val attributes = attributesOrNull(candidate) ?: return@forEach
                if (!attributes.isRegularFile) return@forEach
                if (attributes.creationTime().toMillis() < since) return@forEach
                candidate.delete()
            }
    }

    /** 删除补丁新建的空目录；被用户放了东西、或已经不是目录的保留。 */
    private fun removeCreatedDirs(dirs: List<String>?) {
        // 账本按创建顺序（父在前）记录；删除必须反过来，否则父目录因非空被跳过，留下空壳。
        dirs?.sortedByDescending { it.count { ch -> ch == '/' } }?.forEach { path ->
            val directory = try {
                safeFileAt(path)
            } catch (_: GamePatchException) {
                return@forEach
            }
            val attributes = attributesOrNull(directory) ?: return@forEach
            if (attributes.isSymbolicLink || !attributes.isDirectory) return@forEach
            if (directory.list()?.isNotEmpty() == true) return@forEach
            directory.delete()
        }
    }

    private fun pruneEmptyParents(file: File) {
        var directory = file.parentFile ?: return
        while (directory != root && withinRoot(directory)) {
            // 目录在剪枝过程中可能已被换成符号链接：此时 list() 会跟过去看别人的目录，删除也就越界了
            val attributes = try {
                attributesOrNull(directory)
            } catch (_: GamePatchException) {
                return
            } ?: return
            if (attributes.isSymbolicLink || !attributes.isDirectory) return
            if (directory.list()?.isNotEmpty() != false) return
            val parent = directory.parentFile ?: return
            directory.delete()
            directory = parent
        }
    }

    private fun read(): GamePatchRecord? {
        rejectSymlink(ledgerFile)
        return GamePatchLedgerCodec.read(ledgerFile)
    }

    private fun write(record: GamePatchRecord?) {
        rejectSymlink(ledgerFile)
        GamePatchLedgerCodec.write(ledgerFile, record)
    }

    private fun rejectSymlink(file: File) {
        if (attributesOrNull(file)?.isSymbolicLink == true) {
            throw GamePatchException(UNSAFE_PATH, file.name)
        }
    }

    /**
     * 进度日志：每个路径只留它走到的最远一步（[BACKUP_STEP] < [WRITE_STEP] < [RESTORE_STEP]），
     * 顺序按第一次出现的位置保留，回滚时倒着走。
     */
    private fun deleteJournal() {
        rejectSymlink(journalFile)
        Files.deleteIfExists(journalFile.toPath())
    }

    /**
     * 落点是否是「刚被搬回来的原件」，而不是尚未删除的补丁目标。
     *
     * 只检查「落点是普通文件」不够——补丁目标同样是普通文件。这里要求落点带本次事务写下的
     * 还原指纹（[restoreStamps]）：它由 [move] 在把备份改名回原名时记录，含原文件字节数与 mtime。
     * 没有指纹（旧记录、外部账本、或本次进程在建立指纹前就退出）时返回 false，
     * 走「保留记录并报无法恢复」，而不是把还在落点上的补丁当成已还原。
     */
    private fun matchesOriginalFingerprint(
        file: GamePatchFile,
        target: File,
        facts: RecoveryFacts,
    ): Boolean {
        val attributes = attributesOrNull(target) ?: return false
        if (!attributes.isRegularFile) return false
        // 同一次收尾里搬回来的：有精确指纹，按指纹核验
        restoreStamps[file.path]?.let { (size, mtime) ->
            return attributes.size() == size && attributes.lastModifiedTime().toMillis() == mtime
        }
        // 跨进程：用日志里落盘的原件身份核验（[RESTORED_STEP] 记录），避免只能拿补丁长度瞎猜。
        facts.restored[file.path]?.let { (size, mtime) ->
            return attributes.size() == size && attributes.lastModifiedTime().toMillis() == mtime
        }
        return false
    }

    /**
     * 账本里的落点在被删除前是否属于受保护路径（存档、点文件、安装器等）。
     *
     * 必须按磁盘解析后的真实名判定：账本写法与磁盘名可能只差 Unicode 等价类
     * （`ſavedata` 与 `savedata` 在 `equals(ignoreCase = true)` 下相同），按原文比较会被绕过。
     * 路径解析失败时按「受保护」处理（fail-closed），不让不可解析的账本条目进入删除流程。
     */
    private fun isProtectedOnDisk(path: String): Boolean {
        val resolved = try {
            relative(safeFileAt(path))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: GamePatchException) {
            // 祖先被换成符号链接/落点被占这类问题有自己的错误码（UNSAFE_PATH / PATH_BLOCKED），
            // 比「受保护路径」更精确，原样上抛，不要吞成 PROTECTED_TARGET。
            throw failure
        } catch (_: Throwable) {
            return true
        }
        // `relative()` 用平台分隔符，清单按 `/` 分段：不归一会在 Windows 上把整段当成一个名字
        return GamePatchPaths.isSkipped(resolved.replace(File.separatorChar, '/').split('/'), profile)
    }


    /**
     * 落点比较用的规范键：按 `String.equals(ignoreCase = true)` 的等价关系折叠大小写，
     * 与 `GamePatchPaths.matchExisting` 判定「同一个文件」的口径一致。
     *
     * 不能用 `lowercase(Locale.ROOT)`：它只做 Unicode 小写映射，`ı`(U+0131)、`ſ`(U+017F) 等
     * 不会被折成 `i`/`s`，而 `equals(ignoreCase = true)` 会——两边不一致时，预演放过互撞的条目，
     * 安装阶段才发现两个条目落到同一个文件。
     */
    private fun canonicalKey(path: String): String {
        val builder = StringBuilder(path.length)
        for (ch in path) {
            // 与 `String.equals(ignoreCase = true)` 的等价类保持一致：它按 `toLowerCase(toUpperCase(c))`
            // 折叠。只做一次小写映射会漏掉 `I`/`ı`、`i`/`İ`、`s`/`ſ`、`k`/`K`(U+212A)、`µ`/`Μ`
            // 这类只有往返折叠后才相等的字符对，于是预演放行、安装阶段才落到同一个文件。
            builder.append(ch.uppercaseChar().lowercaseChar())
        }
        return builder.toString()
    }

    private fun readJournal(): Map<String, Char> {
        rejectSymlink(journalFile)
        // 中间状态一定伴随一份日志：安装与卸载都是「先 journalReset() 建好空日志，再动文件」。
        // 日志整个不见了，说明恢复依据被外部删掉，文件可能已经被改过；此时按空日志回滚会跳过所有
        // 路径、删掉账本并报「恢复成功」，而原文件还留在 `.vanilla.bak` 下。
        if (!journalFile.exists()) {
            throw GamePatchException(RECOVERY_FAILED, related = "JOURNAL_MISSING")
        }
        if (!journalFile.isFile) {
            throw GamePatchException(RECOVERY_FAILED, related = "JOURNAL_NOT_FILE")
        }
        // 日志写在共享存储上：被写坏的日志会在进入管理页时把内存吃掉，超过上限就按收不了尾处理
        if (journalFile.length() > MAX_JOURNAL_BYTES) {
            throw GamePatchException(RECOVERY_FAILED, related = "JOURNAL_TOO_LARGE")
        }
        // 每行都以 \n 结尾（journalAppend 一次写完整行）。末行没有换行说明写入被截断：
        // 那半行可能是一个真实路径的前缀，按半截路径去回滚会跳过真正要还原的文件，
        // 最后记录被删、原文件只剩 .vanilla.bak。宁可报收不了尾，保留记录让用户处置
        val raw = journalFile.readText()
        if (raw.isNotEmpty() && !raw.endsWith('\n')) {
            throw GamePatchException(RECOVERY_FAILED, related = "JOURNAL_TRUNCATED")
        }
        val steps = LinkedHashMap<String, Char>()
        raw.lineSequence().forEach { line ->
            if (line.isEmpty()) return@forEach
            val (step, path) = if (line.length >= 3 && line[1] == ' ' &&
                line[0].let {
                    it == BACKUP_STEP || it == WRITE_STEP || it == RESTORE_STEP || it == DIRECTORY_STEP ||
                    it == RESERVED_STEP || it == RESTORED_STEP || it == TARGET_STEP || it == ABANDONED_STEP
                }
            ) {
                line[0] to line.substring(2)
            } else {
                // 不带步骤前缀的旧行按「卸载已开始还原」处理：那是它当年唯一的语义，
                // 当成无关行丢掉会让续做变成全量还原
                RESTORE_STEP to line
            }
            // 目录、原件身份与待删目标身份都不是文件步骤，不进入按路径的最远步骤表。
            // 必须显式排除 `T`：它的载荷含制表符，今天靠「路径段校验失败」侥幸被丢掉，
            // 一旦载荷格式变化就会以 rank 3 覆盖同路径的 `W`/`R`，让回滚走错分支。
            if (step == DIRECTORY_STEP || step == RESTORED_STEP || step == TARGET_STEP || step == ABANDONED_STEP) return@forEach
            if (GamePatchPaths.segments(path) == null) return@forEach
            val previous = steps[path]
            if (previous == null || stepRank(step) > stepRank(previous)) steps[path] = step
        }
        return steps
    }

    /**
     * 本轮恢复需要的两类落盘身份，一次读表拿到：
     * - [restored]：已经搬回原名的原件身份（`F` 行），跨进程确认「这个路径确实还原过」；
     * - [targets]：即将被删除的目标身份（`T` 行），区分「旧目标」与「后来占用同一落点的文件」。
     */
    private class RecoveryFacts(
        val restored: Map<String, Pair<Long, Long>>,
        val targets: Map<String, Pair<Long, Long>>,
        /** 待删目标的内容指纹（有界采样）；缺失表示这条 `T` 行来自只记元数据的旧版日志。 */
        val targetFingerprints: Map<String, String> = emptyMap(),
        /**
         * 出现过 `T` 行但解析失败的路径：这是「已登记、但不可读」，与「从未登记」必须区分。
         * 当成未登记会重新登记当前文件并删除它——而那可能正是中断期间用户放进去的文件。
         */
        val unreadableTargets: Set<String> = emptySet(),
        /** 提交被拒（`X` 行）的路径：本次安装没有取得这些落点，回滚不得删它们。 */
        val abandoned: Set<String> = emptySet(),
    ) {
        companion object {
            val EMPTY = RecoveryFacts(emptyMap(), emptyMap())
        }
    }

    private fun readRecoveryFacts(): RecoveryFacts {
        if (!journalFile.isFile) return RecoveryFacts.EMPTY
        if (journalFile.length() > MAX_JOURNAL_BYTES) return RecoveryFacts.EMPTY
        return runCatching {
            val restored = HashMap<String, Pair<Long, Long>>()
            val targets = HashMap<String, Pair<Long, Long>>()
            val targetFingerprints = HashMap<String, String>()
            val unreadableTargets = HashSet<String>()
            val abandoned = HashSet<String>()
            journalFile.readText().lineSequence().forEach { line ->
                if (line.length < 3 || line[1] != ' ') return@forEach
                val step = line[0]
                // `X` 行：提交被拒、本路径未取得归属。它不是文件步骤，只用作回滚的拒绝依据。
                if (step == ABANDONED_STEP) {
                    val abandonedPath = line.substring(2)
                    if (GamePatchPaths.segments(abandonedPath) != null) abandoned += abandonedPath
                    return@forEach
                }
                if (step != RESTORED_STEP && step != TARGET_STEP) return@forEach
                val parts = line.substring(2).split('\t')
                // 旧版日志只有三列（路径 / 字节数 / mtime），新版多一列内容指纹；两种都要能读。
                // 列数不对但路径本身合法的 `T` 行属于「已登记、不可读」，必须记下来：
                // 当成未登记会重新登记当前文件并删除它，而那可能正是用户后来放进去的文件。
                val pathParts = GamePatchPaths.segments(parts[0])
                if (pathParts == null) return@forEach
                if (parts.size != 3 && parts.size != 4) {
                    if (step == TARGET_STEP) unreadableTargets += parts[0]
                    return@forEach
                }
                if (parts.size == 4 && parts[3] != TARGET_ABSENT) {
                    targetFingerprints[parts[0]] = parts[3]
                } else if (parts.size == 4) {
                    targetFingerprints.remove(parts[0])
                }
                val bucket = if (step == RESTORED_STEP) restored else targets
                // 「当时没有落点」是一条有效记录，不能因为不是数字就丢掉
                if (step == TARGET_STEP && parts[1] == TARGET_ABSENT && parts[2] == TARGET_ABSENT) {
                    bucket[parts[0]] = TARGET_ABSENT_MARKER
                    return@forEach
                }
                val size = parts[1].toLongOrNull()
                val mtime = parts[2].toLongOrNull()
                if (size == null || mtime == null) {
                    if (step == TARGET_STEP) unreadableTargets += parts[0]
                    return@forEach
                }
                // 同一路径多次出现时取最后一条：它描述的是最近一次落盘时的现场
                bucket[parts[0]] = size to mtime
            }
            RecoveryFacts(restored, targets, targetFingerprints, unreadableTargets, abandoned)
        }.getOrElse { failure ->
            // 日志存在却读不出来时不能退化成「没有登记」：那会让恢复把当前文件重新登记成
            // 待删目标并删掉。给类型化错误，保留文件、备份与账本，交给用户处理。
            throw GamePatchException(RECOVERY_FAILED, cause = failure)
        }
    }

    /** 日志里是否有任何非空行（含 `T`/`F` 这类不带步骤语义的辅助行）。读不到按「没有内容」处理。 */
    private fun journalHasAnyLine(): Boolean {
        if (!journalFile.isFile) return false
        if (journalFile.length() > MAX_JOURNAL_BYTES) return true
        return runCatching { journalFile.readText().any { it != '\n' } }.getOrDefault(true)
    }

    /** 进度日志里记下的、本次安装新建的目录（按出现顺序去重）。 */
    private fun readJournalDirs(): List<String> {
        if (!journalFile.isFile) return emptyList()
        if (journalFile.length() > MAX_JOURNAL_BYTES) return emptyList()
        return runCatching {
            journalFile.readText().lineSequence()
                .filter { it.length > 2 && it[0] == DIRECTORY_STEP && it[1] == ' ' }
                .map { it.substring(2) }
                .filter { GamePatchPaths.segments(it) != null }
                .distinct()
                .toList()
        }.getOrDefault(emptyList())
    }

    private fun journalAppend(step: Char, path: String) {
        rejectSymlink(journalFile)
        try {
            // 自己 sync 而不是靠 close：日志丢了就等于回滚失去依据，而这个窗口正是崩溃高发处
            Files.newByteChannel(journalFile.toPath(), CREATE, APPEND, WRITE, NOFOLLOW_LINKS).use { channel ->
                val bytes = java.nio.ByteBuffer.wrap("$step $path\n".toByteArray(Charsets.UTF_8))
                while (bytes.hasRemaining()) channel.write(bytes)
                (channel as? FileChannel)?.force(true) ?: throw IOException("Journal channel cannot be synced")
            }
        } catch (failure: IOException) {
            // 记不下进度就不能继续动游戏目录：回滚将失去依据
            throw GamePatchException(IO, cause = failure)
        }
    }

    private fun journalReset() {
        rejectSymlink(journalFile)
        try {
            Files.newByteChannel(journalFile.toPath(), CREATE, TRUNCATE_EXISTING, WRITE, NOFOLLOW_LINKS).use { channel ->
                (channel as? FileChannel)?.force(true) ?: throw IOException("Journal channel cannot be synced")
            }
        } catch (failure: IOException) {
            throw GamePatchException(IO, cause = failure)
        }
    }

    /**
     * 同一条路径在日志里出现多次时取「最远的一步」。顺序必须与真实写入顺序一致：
     * 新增文件是 `P`（占位）→ `W`（开始写入）→ 还原是 `R`。若把 `P` 排到 `W` 之后，
     * 已经提交完非空文件的那一项会一直被当成「仅占位」，回滚报 `TARGET_CHANGED` 卡死。
     */
    private fun stepRank(step: Char): Int = when (step) {
        BACKUP_STEP -> 0
        RESERVED_STEP -> 1
        WRITE_STEP -> 2
        else -> 3
    }

    /**
     * 建目录并只记下「本次真的由我们建出来」的那几级（相对路径）。
     *
     * 不能用预演阶段算出的 createdDirs：预演到确认之间别的程序可能已经建了同名目录，
     * 那样卸载时会把别人的空目录当补丁的删掉。逐级判断存在性，只记录自己建的。
     */
    private fun createDirectoriesRecording(target: File, onDirectoryCreated: (String) -> Unit) {
        // 自游戏根往下逐级判断：哪一级原本不存在、由这次创建，才记哪一级
        val relative = target.relativeToOrNull(root)
        if (relative == null) {
            Files.createDirectories(target.toPath())
            return
        }
        var cursor = root
        for (segment in relative.path.split(File.separatorChar).filter { it.isNotEmpty() }) {
            val next = File(cursor, segment)
            if (!next.exists()) {
                try {
                    Files.createDirectory(next.toPath())
                } catch (exists: FileAlreadyExistsException) {
                    // 预检查后由别的进程建了目录：它不是本补丁创建的，绝不记入 createdDirs。
                    if (!next.isDirectory) throw exists
                    cursor = next
                    continue
                }
                // 父目录多了一个孩子，缓存里的旧列举结果会让后续 realNameIn 判错
                invalidateListing(cursor)
                onDirectoryCreated(next.relativeTo(root).path.replace(File.separatorChar, '/'))
            }
            cursor = next
        }
    }

    /**
     * 按 [path] 逐段落盘，每一级都必须真实存在且不是符号链接，中间某级不存在时余下各段也就不存在。
     * 卸载、回滚与目录清理都走这里：只对最终一段做 NOFOLLOW 挡不住中间目录是符号链接、
     * 把删除与改名带到游戏根之外。
     *
     * 已存在的每一段按磁盘上的真实大小写对齐（与安装时的 [Resolver] 同一套规则）：账本里记的是安装时
     * 的写法，而记录可能来自另一台设备或另一个工具，直接按记录拼路径会在大小写不敏感的文件系统上
     * 指向一个「看起来存在、其实打不开」的名字。
     */
    private fun safeFileAt(path: String): File {
        val parts = path.split('/')
        var directory = root
        for (index in 0 until parts.size - 1) {
            val name = realNameIn(directory, parts[index], path)
            directory = File(directory, name)
            // 这一段在磁盘上还不存在：从已解析到的大小写前缀继续拼剩余段，不要退回原始写法。
            // 退回原始 path 会丢掉前几段解析出的真实名字，在同一棵树上造出大小写不同的两个父目录，
            // 卸载时 realNameIn 就会因此报 AMBIGUOUS_TARGET。
            val attributes = attributesOrNull(directory)
                ?: return File(directory, parts.subList(index + 1, parts.size).joinToString("/"))
            if (attributes.isSymbolicLink) throw GamePatchException(UNSAFE_PATH, path)
            if (!attributes.isDirectory) throw GamePatchException(PATH_BLOCKED, path)
        }
        val target = File(directory, realNameIn(directory, parts.last(), path))
        attributesOrNull(target)?.let { attributes ->
            if (attributes.isSymbolicLink) throw GamePatchException(UNSAFE_PATH, path)
        }
        return target
    }

    /**
     * [directory] 里与 [segment] 同名（大小写不敏感）的条目在磁盘上的真实名字；不存在时原样返回 [segment]。
     * 命中多个说明落点有歧义，此时不能猜一个继续——卸载会删错文件。
     */
    /**
     * 一次操作内复用目录列举结果。新建目录会改变父目录的内容，所以建目录前先 [invalidateListing]。
     * null 也要缓存：读不出来的目录不该被反复尝试列举。
     */
    private fun cachedListing(directory: File): List<String>? {
        val key = directory.path
        if (listingCache.containsKey(key)) return listingCache[key]
        val listing = try {
            directory.list()?.toList()
        } catch (_: Exception) {
            null
        }
        listingCache[key] = listing
        return listing
    }

    /** 目录内容变化后作废对应条目（只影响一次操作内的缓存）。 */
    private fun invalidateListing(directory: File) {
        listingCache.remove(directory.path)
    }

    private fun realNameIn(directory: File, segment: String, path: String): String =
        when (val match = GamePatchPaths.matchExisting(cachedListing(directory), segment)) {
            is GamePatchPaths.Existing.Found -> match.name
            GamePatchPaths.Existing.Missing -> segment
            GamePatchPaths.Existing.Ambiguous -> throw GamePatchException(AMBIGUOUS_TARGET, path)
        }

    private fun attributesOrNull(file: File): BasicFileAttributes? = try {
        Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, NOFOLLOW_LINKS)
    } catch (_: NoSuchFileException) {
        null
    } catch (failure: IOException) {
        throw GamePatchException(IO, cause = failure)
    }

    private fun backupOf(target: File) = File(target.path + BACKUP_SUFFIX)

    /**
     * 落点内容的有界指纹：前 [TARGET_FINGERPRINT_BYTES] 字节的 SHA-256。
     *
     * 只比较字节数与 mtime 不足以证明「这就是旧目标」：同一秒内等长改写会得到相同元数据，
     * 于是回滚会把用户的文件当成旧补丁删掉。采样长度固定，代价与文件大小无关。
     */
    private fun sampleFingerprint(file: File): String? = try {
        file.inputStream().use { input ->
            val buffer = ByteArray(TARGET_FINGERPRINT_BYTES)
            var filled = 0
            while (filled < buffer.size) {
                val read = input.read(buffer, filled, buffer.size - filled)
                if (read <= 0) break
                filled += read
            }
            val sha = MessageDigest.getInstance("SHA-256")
            sha.update(buffer, 0, filled)
            val digest = sha.digest()
            val hex = StringBuilder(digest.size * 2)
            for (byte in digest) {
                val value = byte.toInt() and 0xFF
                hex.append(HEX_DIGITS[value ushr 4]).append(HEX_DIGITS[value and 0x0F])
            }
            hex.toString()
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    /**
     * 备份的**磁盘真实名**：与落点解析同一套规则（`equals(ignoreCase = true)`）。
     *
     * 只用 `target.path + 后缀` 会在大小写敏感卷上错过 `Data/X.afa.vanilla.bak` 这类
     * 大小写不同的残留备份：安装把它当「新增」登记，卸载就只删新增文件、原件永远留在备份名下。
     */
    private fun realBackupOf(target: File, path: String): File {
        val expected = backupOf(target)
        val parent = expected.parentFile ?: return expected
        return when (val match = GamePatchPaths.matchExisting(cachedListing(parent), expected.name)) {
            is GamePatchPaths.Existing.Found -> File(parent, match.name)
            GamePatchPaths.Existing.Missing -> expected
            GamePatchPaths.Existing.Ambiguous -> throw GamePatchException(AMBIGUOUS_TARGET, "$path$BACKUP_SUFFIX")
        }
    }

    /** 新增文件无备份；只有 provider 明确报告名称过长时，才把不可表示的备份名视为不存在。 */
    private fun backupExistsForNewTarget(target: File, path: String): Boolean {
        val backup = backupOf(target)
        return try {
            safeBackupOf(target, path).exists()
        } catch (failure: GamePatchException) {
            val fileFailure = failure.cause as? FileSystemException
            val reason = fileFailure?.reason.orEmpty()
            val isBackupPathFailure = fileFailure?.file == backup.path && fileFailure.otherFile == null
            if (isBackupPathFailure && (
                reason.contains("ENAMETOOLONG", ignoreCase = true) ||
                    Regex("\\berrno\\s*36\\b", RegexOption.IGNORE_CASE).containsMatchIn(reason) ||
                    reason.contains("File name too long", ignoreCase = true) ||
                    reason.contains("\u6587\u4ef6\u540d\u3001\u76ee\u5f55\u540d\u6216\u5377\u6807\u8bed\u6cd5\u4e0d\u6b63\u786e", ignoreCase = false)
                )
            ) {
                false
            } else {
                throw failure
            }
        }
    }

    private fun safeBackupOf(target: File, path: String): File = realBackupOf(target, path).also { backup ->
        if (attributesOrNull(backup)?.isSymbolicLink == true) {
            throw GamePatchException(UNSAFE_PATH, "$path$BACKUP_SUFFIX")
        }
    }

    private fun withinRoot(file: File): Boolean =
        file.path == root.path || file.path.startsWith(root.path + File.separator)

    private fun relative(file: File): String =
        if (withinRoot(file)) file.path.removePrefix(root.path).removePrefix(File.separator) else file.path

    /**
     * 同目录改名，并让「这份文件是从别处搬来的」留下可核验的痕迹：改名后把落点的 mtime
     * 显式设回源文件的 mtime。还原判定据此区分「被搬回来的原件」与「尚未删除的补丁」——
     * 只凭「落点是普通文件」无法区分，因为补丁目标同样是普通文件。
     */
    private fun move(from: File, to: File) {
        val sourceStamp = attributesOrNull(from)?.lastModifiedTime()?.toMillis()
        try {
            Files.move(from.toPath(), to.toPath(), ATOMIC_MOVE)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(from.toPath(), to.toPath(), REPLACE_EXISTING)
        }
        if (sourceStamp != null) {
            runCatching {
                Files.setLastModifiedTime(to.toPath(), java.nio.file.attribute.FileTime.fromMillis(sourceStamp))
            }
        }
    }

    private fun Throwable.asPatchFailure(): Throwable = when (this) {
        is CancellationException, is GamePatchException -> this
        else -> GamePatchException(IO, cause = this)
    }

    /** 逐段按大小写不敏感对齐磁盘上的真实名字，走到不存在的目录后余下各段原样保留。 */
    private inner class Resolver {
        private val listings = HashMap<String, List<String>?>()

        fun resolve(parts: List<String>): String {
            val resolved = ArrayList<String>(parts.size)
            var directory = root
            for ((index, part) in parts.withIndex()) {
                when (val match = GamePatchPaths.matchExisting(list(directory), part)) {
                    is GamePatchPaths.Existing.Found -> {
                        resolved += match.name
                        if (index < parts.lastIndex) directory = File(directory, match.name)
                    }
                    GamePatchPaths.Existing.Missing -> {
                        resolved += part
                        resolved.addAll(parts.subList(index + 1, parts.size))
                        return resolved.joinToString("/")
                    }
                    GamePatchPaths.Existing.Ambiguous ->
                        throw GamePatchException(AMBIGUOUS_TARGET, parts.joinToString("/"))
                }
            }
            return resolved.joinToString("/")
        }

        /** 记下 [path] 里尚不存在的目录（相对路径），安装后写进记录，卸载后为空则删除。 */
        fun collectMissingDirs(path: String, into: MutableMap<String, Unit>) {
            val parts = path.split('/')
            var directory = root
            for (index in 0 until parts.size - 1) {
                directory = File(directory, parts[index])
                if (!directory.exists()) into[parts.subList(0, index + 1).joinToString("/")] = Unit
            }
        }

        private fun list(directory: File): List<String>? =
            listings.getOrPut(directory.path) { directory.list()?.toList() }
    }

    private companion object {
        const val IO_BUFFER_SIZE = 256 * 1024
        /** 落点身份指纹的采样长度：固定 64 KiB，代价与文件大小无关。 */
        const val TARGET_FINGERPRINT_BYTES = 64 * 1024
        const val HEX_DIGITS = "0123456789abcdef"

        /** 写入过程中保留的空闲空间水位，避免把游戏所在存储写满。 */
        const val FREE_SPACE_HEADROOM = 256L * 1024 * 1024

        /** 进度日志里的步骤标记，见 [readJournal]。 */
    const val BACKUP_STEP = 'B'
    const val WRITE_STEP = 'W'
    const val RESTORE_STEP = 'R'
    /**
     * 本次安装新建的一个目录（[step] 后跟相对路径）。记进进度日志后再写进账本，
     * 避免「为了记一个目录就重写并同步整份清单」；中断恢复时用日志补齐归属。
     */
    const val DIRECTORY_STEP = 'D'
    /** 新增文件已完成独占占位（此时落点上是我们刚建的 0 字节文件）。 */
    const val RESERVED_STEP = 'P'
    /** 已把备份改名回原名，并记下原件身份：<路径>\t<字节数>\t<mtime>。 */
    const val RESTORED_STEP = 'F'
    /**
     * 即将被删除的目标身份：`<路径>\t<字节数>\t<mtime>`。
     *
     * 还原是「先删目标、再把备份改名回来」，两步之间中断时用户可能已在空位放入自己的文件。
     * 有了这条记录，恢复才能区分「仍是同一个旧目标」与「后来占用同一落点的文件」，
     * 不会因为备份仍在就把后者删掉。
     */
    const val TARGET_STEP = 'T'
    /**
     * 提交被拒：这条路径**没有**被本次安装取得。
     *
     * 必须落盘而不是只记在内存里：提交被拒后记录仍是 `INSTALLING`，真正删文件的是下一次
     * `open()` 的回滚——那时内存标记早已不存在，只有日志能阻止它把后来出现的文件当补丁内容删掉。
     */
    const val ABANDONED_STEP = 'X'
    /**
     * `T` 行里表示「还原开始时这个落点上没有文件」。
     *
     * 与真实身份区分开：只有记下「不存在」，恢复才能发现中断期间冒出来的占位文件并拒绝删除它。
     */
    const val TARGET_ABSENT = "-"
    /** `TARGET_ABSENT` 在内存表里的表示；`restoreFromBackup` 用它区分「没有记录」与「记录为不存在」。 */
    private val TARGET_ABSENT_MARKER = Long.MIN_VALUE to Long.MIN_VALUE

        /** 进度日志的体积上限：正常补丁包远小于它，超过说明文件被写坏。 */
        const val MAX_JOURNAL_BYTES = 8L * 1024 * 1024
    }
}
