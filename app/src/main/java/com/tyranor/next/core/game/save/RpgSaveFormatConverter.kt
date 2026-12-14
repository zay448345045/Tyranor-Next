package com.tyranor.next.core.game.save

import com.core.rpgmaker.RpgSaveLimits
import com.tyranor.next.core.engine.EngineType
import kotlinx.coroutines.CancellationException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files

/**
 * RPG Maker MV/MZ 标准存档（JoiPlay/PC）→ Tyranor 格式的转化。
 *
 * MV 两侧内容字节级一致，转化是纯改名；MZ 的标准负载是 deflate 流而引擎侧读明文 JSON，
 * 复制时由 [RpgSaveFormat.decodeMzPayload] 补一次解压。候选不可用（坏负载、写盘或留底失败）时
 * 按顺序回退到同槽位的下一份副本。
 *
 * 三参数 [convert] 的目标是引擎实际读写的生效存档目录（独立存档开启时为外部目录，否则
 * `<游戏根>/savedata`）；两参数的兼容重载固定写 `<游戏根>/savedata`。源可以是该目录本身、
 * 历史 `Savedata/`，也可以是标准侧 `<内容根>/save`。转化按文件名映射生成 Tyranor 命名文件，
 * 源文件移入其所在目录的 `original/` 留底。
 *
 * 并发：两个入口都会在内部获取 `RpgSaveSyncState.withInteropLock`（可重入），调用方不必
 * 再手动加锁，也不会与同步/导入/删除交错写同一目录。
 *
 * 规则：
 * - 按**槽位**处理：`global` / `config` / `fileN`（MV 另含 `.bak`）各自一个目标；同槽位的
 *   规范名与 `_N` 副本一起处理，只写一个引擎读到的代表文件。
 * - 「复制代表内容到目标名 → 全部源文件移入 `original/` 留底」，MV 字节级一致；MZ 解压后写出。
 *   代表文件优先取无后缀规范名；只有副本时取修改时间较新者（`standardCandidateComparator`，
 *   save 域内部 API）。两个标准目录都有同槽位规范名且内容不同时，转化取修改时间较新者，
 *   而同步以首选目录为准（见 `RpgSaveSync` KDoc）。
 * - 目标文件已存在且**引擎可读**时**跳过不覆盖**：该槽位全部源文件留底成功才计 skipped，
 *   部分留底失败计 failed。目标不可读（0 字节、MZ deflate 流、超过引擎 8 MiB 读取上限、
 *   0 字节 legacy 目标）时先留底再重写，失败会尽量移回原位。
 * - 单槽位失败只影响该槽位：源文件原样保留、清理半成品目标，计入 failed；因候选/留底失败导致
 *   整槽无法完成重写时，会把已留底的不可读目标尽量移回原位。
 * - 同槽位其余副本只留底归置（计入 [RpgSaveFormat.ConvertResult.duplicates]；目标已存在时，
 *   被归置的副本同样计入该字段）。
 * - `key_<sha256>.bin` 哈希存档是 Tyranor 自身写入形态（引擎按确定性哈希名读写），作为**输入扫描**时只统计不处理。
 */
object RpgSaveFormatConverter {

    /**
     * 把 [gameRoot] 下的标准存档转化为 Tyranor 格式（非独立存档布局的兼容入口）：
     * 扫描 `<游戏根>/savedata` 与历史 `Savedata/`，输出到引擎读写的 `savedata`。
     *
     * 不扫描标准侧 `<内容根>/save`；独立存档开启时引擎实际读写外部目录，调用方应改用
     * [convert] 传入生效目录。
     *
     * @throws IOException 存档目录无法创建或无法枚举时抛出（调用方据此提示启动失败）。
     */
    @Throws(IOException::class)
    fun convert(gameRoot: File, engine: EngineType): RpgSaveFormat.ConvertResult =
        convert(
            outputDir = RpgSaveFormat.saveDirectory(gameRoot),
            sourceDirs = listOf(RpgSaveFormat.saveDirectory(gameRoot), File(gameRoot, "Savedata")),
            engine = engine,
        )

    /**
     * 把 [sourceDirs] 中检测到的标准存档转化为 Tyranor 格式，输出到 [outputDir]
     * （引擎实际读写的生效存档目录，与同步侧一致）。内部持有互通锁，可重入。
     *
     * 规则：
     * - 按槽位处理：同槽位的规范名与 `_N` 副本只转化一份代表文件，其余副本同样移入 `original/`。
     * - 代表文件「复制源内容到目标名 → 全部源文件移入其所在目录的 `original/` 留底」，
     *   MV 字节级一致；MZ 解压成明文 JSON 后写出。
     * - 目标文件已存在且引擎可读时跳过不覆盖：该槽位全部源文件留底成功才计 skipped，
     *   部分留底失败计 failed；不可读目标先留底再重写。
     * - 单槽位失败只影响该槽位：源文件原样保留、清理半成品目标，计入 failed。
     * - 其余同槽位副本计入 [RpgSaveFormat.ConvertResult.duplicates]，不影响 converted/skipped。
     * - `key_<sha256>.bin` 哈希存档是 Tyranor 自身写入形态（引擎按确定性哈希名读写），作为**输入扫描**时只统计不处理。
     *
     * @throws IOException [outputDir] 无法创建或无法枚举时抛出（调用方据此提示启动失败）。
     */
    @Throws(IOException::class)
    fun convert(outputDir: File, sourceDirs: List<File>, engine: EngineType): RpgSaveFormat.ConvertResult =
        RpgSaveSyncState.withInteropLock { convertLocked(outputDir, sourceDirs, engine) }

    private fun convertLocked(
        outputDir: File,
        sourceDirs: List<File>,
        engine: EngineType,
    ): RpgSaveFormat.ConvertResult {
        if (!RpgSaveFormat.isRpgWebEngine(engine)) {
            return RpgSaveFormat.ConvertResult(0, 0, 0, 0)
        }
        val detection = RpgSaveFormat.detectInDirs(sourceDirs, engine)
        if (detection.standardFiles.isEmpty()) {
            return RpgSaveFormat.ConvertResult(0, 0, 0, detection.hashedCount)
        }
        if (!outputDir.exists() && !outputDir.mkdirs() && !outputDir.isDirectory) {
            throw GameSaveException(SaveErrorCode.SAVE_DIR_UNAVAILABLE, detail = outputDir.absolutePath)
        }
        var converted = 0
        var skipped = 0
        var failed = 0
        var duplicates = 0
        // 目标目录只枚举一次：既用于「目标已存在」判定，也避免每个槽位都 listFiles。
        // 枚举失败不能当作「没有目标」继续写：那会与既有引擎存档冲突或被当成可覆盖目标。
        val existingFiles = outputDir.listFiles()
            ?: throw GameSaveException(SaveErrorCode.SAVE_DIR_UNAVAILABLE, detail = outputDir.absolutePath)
        // 同槽位的规范名与 `_N` 副本必须一起处理：只转化其中一个，剩下的会永远留在标准目录，
        // 外部表现就是「只转化了一部分存档」。按槽位分组后选代表文件，其余副本留底归置。
        RpgSaveFormat.standardSlots(detection.standardFiles, engine).forEach slotLoop@ { (slot, files) ->
            // 规范名优先；只有副本时取较新者（旧留底可能被恢复操作刷新过 mtime，不能直接比时间）
            val ordered = files.sortedWith(RpgSaveFormat.standardCandidateComparator(engine))
            val targetName = RpgSaveFormat.tyranorNameForSlot(slot, engine)
            if (targetName == null) {
                failed += ordered.size
                return@slotLoop
            }
            // 该槽位是否已有 Tyranor 存档：不限于规范名——MV 引擎会**优先**读 legacy 名
            // （RPG *.bin），若只检查规范名就会再写一份哈希文件，形成同槽位两份且被 legacy
            // 遮蔽。先把引擎读不出的目标留底（MZ 同步/导入写进的 deflate 流、0 字节残留、
            // 0 字节 legacy 目标——后者会遮蔽新写入的哈希目标），再判断是否还有引擎实际读取的可读目标。
            val existingTargets = existingFiles.filter {
                it.isFile && RpgSaveFormat.tyranorSlot(it.name, engine) == slot
            }
            val readableTargets = existingTargets.filter { isEngineReadableTarget(it, engine) }
            // 引擎实际读取的名字：MV 是 legacy 名或确定性哈希名，MZ 只有 fileN.bin。
            // 同槽位的其它别名（如 MZ 目录里的 key_*.bin）不算数。
            val legacyName = RpgSaveFormat.standardNameForSlot(slot, engine)
                ?.let { RpgSaveFormat.standardToTyranor(it, engine) }
            val effectiveNames = setOfNotNull(targetName, legacyName)

            val archived = mutableListOf<Pair<File, File>>()
            var selected: File? = null
            try {
                for (invalid in existingTargets.filterNot { it in readableTargets }) {
                    val backup = moveToOriginal(invalid, engine)
                    if (backup == null) {
                        // 留底失败必须中止整个槽位：否则随后的替换会销毁未留底的引擎存档。
                        // 已经移走的不可读目标也要尽量放回，避免失败后引擎侧该档位凭空消失。
                        archived.forEach { (source, target) -> restoreArchived(source, target) }
                        failed += ordered.size
                        return@slotLoop
                    }
                    archived += invalid to backup
                }
                if (readableTargets.any { file -> effectiveNames.any { isEffectiveTarget(file, outputDir, it) } }) {
                    var slotFailures = 0
                    ordered.forEachIndexed { index, source ->
                        if (preserve(source, engine)) {
                            // 代表文件（目录内的规范名/较新副本）只是跳过；其余副本是留底归置
                            if (index > 0) duplicates++
                        } else {
                            slotFailures++
                        }
                    }
                    if (slotFailures == 0) skipped++ else failed += slotFailures
                    return@slotLoop
                }
                val target = File(outputDir, targetName)
                // 代表文件优先规范名；若该候选不可用（典型是 MZ 坏 deflate，或它所在目录的
                // `original/` 无法创建），按顺序回退到下一份副本——否则一份坏档/一个不可写目录
                // 会让整个槽位永远转不进去、每次启动重复询问。copyAtomically 失败不会留下半成品目标。
                for (candidate in ordered) {
                    if (copyAndPreserve(candidate, target, engine)) {
                        selected = candidate
                        break
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Throwable) {
                // 槽位级异常边界（如超大源 readBytes 的 OOM）：已留底的目标放回、源文件保留，
                // 只让本槽位计失败，不影响后续槽位。
                archived.forEach { (source, target) -> restoreArchived(source, target) }
                failed += ordered.size
                return@slotLoop
            }
            val winner = selected
            if (winner == null) {
                // 全部候选都不可用：源文件原样留在标准目录，下次重试；已移走的不可读目标放回
                archived.forEach { (source, target) -> restoreArchived(source, target) }
                failed += ordered.size
                return@slotLoop
            }
            converted++
            // 其余同槽位副本（含载荷不可用/目录不可写而回退掉的候选）只做留底归置
            ordered.filter { it != winner }.forEach { duplicate ->
                if (preserve(duplicate, engine)) duplicates++ else failed++
            }
        }
        return RpgSaveFormat.ConvertResult(converted, skipped, failed, detection.hashedCount, duplicates)
    }

    /**
     * 该文件能否被引擎按 Tyranor 侧存档读取：MV 只要非空且不超过引擎 8 MiB 上限即可
     * （引擎自己解 LZString）；MZ 引擎读明文 JSON，完整读取（≤8 MiB）后用
     * [RpgSaveFormat.isPlainJsonPayload] 做括号/字符串配对校验——deflate 流、截断明文、
     * 首尾超长空白与 0 字节残留都按不可读处理。UTF-8 BOM 不跳过：引擎的 JSON.parse 同样不接受 BOM。
     */
    private fun isEngineReadableTarget(file: File, engine: EngineType): Boolean {
        if (!file.isFile || file.length() == 0L) return false
        // 引擎对超过共享上限的存档直接返回空串（MV/MZ 共用），这种目标实际读不出
        if (file.length() > RpgSaveLimits.MAX_SAVE_BYTES) return false
        if (engine != EngineType.RPG_MZ) return true
        val payload = runCatching { file.readBytes() }.getOrNull() ?: return false
        return RpgSaveFormat.isPlainJsonPayload(payload)
    }

    /**
     * 该可读目标是否就是引擎实际读取的名字（MV 为 legacy 名或确定性哈希名，MZ 只有 `fileN.bin`）。
     * 大小写不敏感文件系统上 `GLOBAL.BIN` 与 `global.bin` 是同一文件，用 `Files.isSameFile` 兜底；
     * 大小写敏感文件系统上不会把不同拼写误当成有效目标。
     */
    private fun isEffectiveTarget(file: File, dir: File, name: String): Boolean {
        if (file.name == name) return true
        val target = File(dir, name)
        if (!target.exists()) return false
        return runCatching { Files.isSameFile(file.toPath(), target.toPath()) }.getOrDefault(false)
    }

    /**
     * 目标由调用方保证尚不存在（已存在且可读会跳过；不可读的已先留底移走）。
     * 先写同目录临时文件再移动，避免留下截断文件；目标在移动前被并发创建时移动会失败，
     * 绝不覆盖（不用 `ATOMIC_MOVE`：它会跳过存在性检查）。
     *
     * **载荷转码**：MZ 的标准存档是 deflate 二进制流，而 Tyranor 引擎侧存的是明文 JSON
     * （hook 跳过了 `jsonToZip`）。这里对 MZ 做一次解压，写出引擎能直接读的 JSON；
     * 解压失败说明源文件不是合法 `.rmmzsave`，按失败处理而不是写出坏文件。
     * MV 不转码（两版都是 LZString 文本，逐字节复制即可）。
     */
    @Throws(IOException::class)
    private fun copyAtomically(source: File, target: File, engine: EngineType) {
        val parent = target.parentFile ?: throw IOException("no parent for ${target.absolutePath}")
        if (!parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw IOException("cannot create ${parent.absolutePath}")
        }
        val payload: ByteArray = if (RpgSaveFormat.needsPayloadTranscode(engine)) {
            val packed = source.readBytes()
            RpgSaveFormat.decodeMzPayload(packed)
                ?: throw IOException("not a valid MZ save payload: ${source.absolutePath}")
        } else {
            source.readBytes()
        }
        // 空存档不是合法载荷：不能把 0 字节目标当成功写出（引擎会读到空档，且同槽位副本被留底降级）
        if (payload.isEmpty()) throw IOException("empty save payload: ${source.absolutePath}")
        // 与引擎共享同一读取上限：超限目标引擎读不出，不能报转化成功
        if (payload.size > RpgSaveLimits.MAX_SAVE_BYTES) {
            throw IOException("save payload exceeds engine limit: ${source.absolutePath}")
        }
        val tmp = File(parent, target.name + ".fmt_tmp." + System.nanoTime())
        try {
            FileOutputStream(tmp).use { out ->
                out.write(payload)
                out.fd.sync()
            }
            // 目标在快照后可能被引擎进程新建：优先用硬链接发布（目标存在则原子失败），
            // 不支持硬链接的文件系统才退回 move（仍有极小 check-then-rename 窗口）。
            publishNoReplace(tmp, target)
            // 发布已成功：此后不得再抛异常，否则目标已落地却被当成候选失败。
            runCatching { target.setLastModified(source.lastModified()) }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }

    /**
     * 以「目标必须不存在」的方式发布 [tmp]：硬链接在目标已存在时原子失败，避免
     * `Files.move` 非原子分支「先检查再 rename」的覆盖窗口；FAT 等不支持硬链接的
     * 文件系统退回 `Files.move`（目标存在时由 provider 抛错，但不是严格原子）。
     */
    @Throws(IOException::class)
    private fun publishNoReplace(tmp: File, target: File) {
        try {
            Files.createLink(target.toPath(), tmp.toPath())
            return
        } catch (failure: java.nio.file.FileAlreadyExistsException) {
            throw IOException("save target already exists: ${target.absolutePath}", failure)
        } catch (_: UnsupportedOperationException) {
            // 文件系统不支持硬链接：退回 move
        } catch (_: IOException) {
            // 权限/跨设备等：退回 move，失败由调用方收敛
        }
        try {
            Files.move(tmp.toPath(), target.toPath())
        } catch (failure: IOException) {
            throw IOException("cannot move save payload to ${target.absolutePath}", failure)
        }
    }

    /**
     * 尝试用 [source] 作代表：复制成功后再留底；任一步失败都清掉本轮目标并返回 false，
     * 由调用方回退到下一份同槽位副本。取消原样传播。
     */
    private fun copyAndPreserve(source: File, target: File, engine: EngineType): Boolean {
        if (target.exists()) return false
        try {
            copyAtomically(source, target, engine)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return false
        }
        if (preserve(source, engine)) return true
        // 极小竞态：源在两次 exists 之间消失时，刚写入的目标就是唯一副本，保留并按成功处理
        if (!source.exists()) return true
        // 到这里只剩真正的留底失败：清掉本轮目标，让下一份候选可以重写。
        runCatching { target.delete() }
        return false
    }

    /**
     * 留底的异常收敛：`SecurityException` 等非预期异常只让本槽位计失败，不能从 `convert()`
     * 逸出（否则单槽位失败会影响其它槽位）；取消原样传播（AGENTS：取消不得被吞掉）。
     */
    private fun preserve(source: File, engine: EngineType): Boolean = try {
        // 源已不存在（扫描后被外部删除/移走）视为已归置，不阻塞其它文件
        !source.exists() || moveToOriginal(source, engine) != null
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        false
    }

    /**
     * 源文件移入其所在目录的 `original/`，返回留底文件；失败返回 null。
     *
     * 重名时在**规范名**上追加 `_1`/`_2`… 避免覆盖既有留底。副本名（`file1_1.rpgsave`）先
     * 收敛回规范名（`file1.rpgsave`）再找空位，因此同一槽位的多轮留底始终是
     * `file1.rpgsave` / `file1_1.rpgsave` / `file1_2.rpgsave` 这一条序列，不会累积成
     * `file1_1_1.rpgsave`。编号只表示处理顺序，不表示内容新旧。
     */
    private fun moveToOriginal(source: File, engine: EngineType): File? {
        if (!source.exists()) return null
        val originalDir = File(source.parentFile, RpgSaveFormat.ORIGINAL_DIR)
        if (!originalDir.isDirectory && !originalDir.mkdirs() && !originalDir.isDirectory) return null
        val target = RpgSaveFormat.uniqueBackupTarget(originalDir, source.name, engine, canonicalize = true)
            ?: return null
        if (source.renameTo(target)) return target
        // rename 跨设备/被占用时退回复制+删除；必须确认源已移走才算成功，失败清理半成品。
        val copied = runCatching {
            source.copyTo(target, overwrite = false)
            source.length() == target.length() && source.delete()
        }.getOrDefault(false)
        if (!copied) {
            runCatching { target.delete() }
            return null
        }
        return target
    }

    /** 失败回滚：把已留底的不可读目标放回原位；尽力而为，失败时数据仍留在 `original/`。 */
    private fun restoreArchived(source: File, backup: File) {
        if (source.exists()) return
        runCatching {
            if (!backup.renameTo(source)) {
                backup.copyTo(source, overwrite = false)
                if (source.length() != backup.length()) {
                    source.delete()
                    return@runCatching
                }
                backup.delete()
            }
        }
    }
}
