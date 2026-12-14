package com.tyranor.next.core.game.save

import com.core.rpgmaker.RpgSaveKeyMapping
import com.tyranor.next.core.engine.EngineType
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.Inflater

/**
 * RPG Maker MV/MZ 存档文件名在「Tyranor 格式」与「JoiPlay/PC 标准格式」之间的映射、检测与路径解析。
 *
 * **MV**：两种格式内容字节级一致（都是 `LZString.compressToBase64` 文本），转化是纯改名、不重编码。
 * **MZ**：文件名映射之外还需**载荷转码**——Tyranor hook 跳过了 `jsonToZip`，落盘是明文 JSON；
 * PC 版/JoiPlay 落盘是 deflate 流。见 [needsPayloadTranscode] / [encodeMzPayload] / [decodeMzPayload]。
 *
 * 引擎实际读写的存档目录由「独立存档」开关决定（GameSaveManager.resolveSaveLocation /
 * effectiveTyranoFamilySaveDirectory）：关闭时为 `<游戏根>/savedata`，开启时为应用外部目录
 * `<external>/save/tyrano/<safeName>`。检测/转化必须消费**生效目录**（与引擎一致），
 * [saveDirectory] 仅是非独立存档时的默认路径，不是唯一来源。
 *
 * MV（键形如 `RPG FileN`，含空格 → 引擎按确定性哈希命名）：
 * | 转化后落盘名（key_<sha256>） | 标准格式（JoiPlay/PC） |
 * | -------------------------- | --------------------- |
 * | key_<sha256("RPG Global")>.bin    | global.rpgsave     |
 * | key_<sha256("RPG Config")>.bin    | config.rpgsave     |
 * | key_<sha256("RPG FileN")>.bin     | fileN.rpgsave      |
 * | key_<sha256("RPG Globalbak")>.bin | global.rpgsave.bak |
 * | key_<sha256("RPG FileNbak")>.bin  | fileN.rpgsave.bak  |
 * 其中 `RPG *.bin`（不带 key_ 前缀）是原 Tyranor 的 legacy 名，引擎读取时优先 legacy、
 * 否则回退哈希名；两种名字引擎都能读，本模块的转化与互通统一写入哈希名（见 [tyranorAppliedName]）。
 *
 * **副本名（`_N` 后缀）**：`file1_1.rpgsave` / `global_2.rpgsave` / `config_1.rpgsave.bak`
 * 是应用留底时采用的同槽位副本编号形式（`original/`、`deleted/` 内的留底，以及用户从留底
 * 恢复或外部存档包带出的文件都可能出现这种名字）。它们一旦出现在活动存档目录，就是**同一
 * 存档位**的副本，不是新的存档位：检测/转化/同步都必须识别，并按「规范名优先、只有副本时
 * 取修改时间较新者」选定代表文件。转化时其余副本移入 `original/` 留底；未删除槽位的常规双向
 * 同步保留原位（手动选择版本的对齐、删除槽位的整槽归置除外）。
 * 不识别它们会出现「标准存档只转化了一部分、剩下的永远留在标准目录」。
 *
 * MZ（键为 `global`/`config`/`fileN`，纯 ASCII 命中 directFileKey，核心不带备份）：
 * | global.bin / config.bin / fileN.bin | global.rmmzsave / config.rmmzsave / fileN.rmmzsave |
 * MZ 不能改哈希名——引擎固定读写原名，改了就永远读不到。
 *
 * 哈希名反解回标准名依赖键空间有限（见 [hashedToStandardName]），可枚举还原；插件自定义键
 * 无法还原，导出时保留原名并计入 unmapped。
 */
object RpgSaveFormat {

    /** 标准存档扫描结果。 */
    data class Detection(
        /** 可转化的标准存档文件（含 `.bak` 与同槽位 `_N` 副本），绝对路径。 */
        val standardFiles: List<File>,
        /** 检测到但不可转化的哈希存档数量（key_<sha256>.bin）。 */
        val hashedCount: Int,
        /**
         * 去重后的可转化**槽位数**（`global`/`config`/`fileN`，MV 另含 `.bak`）。
         * 同槽位的 `_N` 副本只算一个：弹窗按「有几个存档位要转化」展示，副本由转化一并归置。
         */
        val convertibleCount: Int,
    )

    /**
     * 转化结果计数。**槽位与文件两种单位并存，字段注释即口径**：
     * MV/MZ 每个槽位可能有多份 `_N` 副本，一次转化只写一个引擎可读的目标文件，其余副本只是留底。
     */
    data class ConvertResult(
        /** 成功转化的**存档位数**（每个槽位写一个引擎可读的代表文件）。 */
        val converted: Int,
        /** 目标已存在、未覆盖的**存档位数**（该槽位的源文件仍被留底归置）。 */
        val skipped: Int,
        /** 处理失败的**源文件数**（源文件原样保留，不计入 converted/skipped）。 */
        val failed: Int,
        /** 检测到但未转化的哈希存档数量（仅报告）。 */
        val hashedCount: Int,
        /** 作为同槽位非代表副本留底归置的**源文件数**（含目标已存在时归置的副本，不计入 [converted]/[skipped]）。 */
        val duplicates: Int = 0,
    )

    /** 转化时源文件留底的子目录名（位于源存档目录内，不参与列表/导出/删除）。 */
    const val ORIGINAL_DIR = "original"

    /** 解压 MZ 存档载荷的输出上限（防压缩炸弹；正常 MZ 存档远小于此）。 */
    private const val MAX_DECODED_PAYLOAD_BYTES = 64 * 1024 * 1024

    /** MV 的 Tyranor 文件名：`RPG Global.bin` / `RPG File1bak.bin` 等。 */
    private val MV_TYRANOR_NAME = Regex("^rpg (global|config|file(\\d+))(bak)?\\.bin$", RegexOption.IGNORE_CASE)

    /** MZ 的 Tyranor 文件名：`global.bin` / `file1.bin` 等。 */
    private val MZ_TYRANOR_NAME = Regex("^(global|config|file(\\d+))(bak)?\\.bin$", RegexOption.IGNORE_CASE)

    /** 槽位文法（`global` / `config` / `fileN`）：名称解析与槽位键校验共用同一份定义。 */
    private const val SLOT_BASE_PATTERN = "global|config|file\\d+"

    /**
     * 标准存档名的槽位部分（去掉扩展名与 `.bak` 之后）：
     * - `global` / `config` / `fileN` 为规范名（副本序号 0）；
     * - 追加 `_N`（N ≥ 1）为同槽位副本名，如 `file1_1`、`global_2`。
     *
     * 槽位号与副本序号以下划线分隔，因此 `file12` 整体是槽位号 12，`file1_2` 才是
     * 槽位 1 的副本 2；不需要依赖正则回溯。副本序号必须落在 Int 范围内——超出范围的名字
     * （如 `file1_20240101120000`）按非标准名忽略，不做自动转化，避免把外部备份误当成应用
     * 自己的留底副本搬走；**Int 范围内的数字仍会被当作副本序号**（如 10 位 Unix 秒
     * `file1_1720000000`），这是已知边界。
     */
    private val STANDARD_STEM_PATTERN = Regex("^($SLOT_BASE_PATTERN)(?:_([1-9]\\d*))?$")

    /** 规范槽位名（不含副本序号）；与 [STANDARD_STEM_PATTERN] 共用同一份槽位文法。 */
    private val SLOT_STEM_PATTERN = Regex("^($SLOT_BASE_PATTERN)$")

    private const val MV_EXT = ".rpgsave"
    private const val MZ_EXT = ".rmmzsave"

    /** 枚举哈希反解时的最大存档位（覆盖常见 MV/MZ 存档位，超出则保留原名）。 */
    private const val MAX_SAVE_SLOT = 999

    fun isRpgWebEngine(engine: EngineType): Boolean =
        engine == EngineType.RPG_MV || engine == EngineType.RPG_MZ

    private fun standardExtension(engine: EngineType): String? = when (engine) {
        EngineType.RPG_MV -> MV_EXT
        EngineType.RPG_MZ -> MZ_EXT
        else -> null
    }

    private fun tyranorPattern(engine: EngineType): Regex? = when (engine) {
        EngineType.RPG_MV -> MV_TYRANOR_NAME
        EngineType.RPG_MZ -> MZ_TYRANOR_NAME
        else -> null
    }

    /** MV 才有存档备份（MZ 核心不含 backup）。 */
    private fun supportsBackup(engine: EngineType): Boolean = engine == EngineType.RPG_MV

    // ===== 载荷编解码（仅 MZ 需要；MV 两版都是 LZString 文本，纯改名即可）=====

    /**
     * MZ 存档载荷是否需要转码。MV 不需要（Tyranor 与 PC 版都是 `LZString.compressToBase64` 文本，
     * 内容字节级一致）；MZ 需要——见 [encodeMzPayload] 的说明。
     */
    fun needsPayloadTranscode(engine: EngineType): Boolean = engine == EngineType.RPG_MZ

    /**
     * 把 Tyranor 侧 MZ 载荷（**未压缩 JSON 文本**）转成 PC 版/JoiPlay 的 `.rmmzsave` 载荷
     * （**zlib 容器内 deflate 流**）。
     *
     * 背景：Tyranor 的 `__hook_rmmz_managers.js` 走 web 模式自建桥，`saveObject` 在
     * `objectToJson` 之后**跳过了 `jsonToZip`**，落盘的是明文 JSON；而 PC 版经
     * `jsonToZip`（`pako.deflate(json, {to:"string", level:1})`）落盘的是二进制流。
     * 互通因此不能只改名，必须在转换层补这一次压缩。
     *
     * 幂等：入参为空、已是 deflate 流或不是首尾配对的明文 JSON 时原样返回——避免把已经
     * 转码过的文件再压一层（那会让 PC 版读出「压缩过的 JSON」而解析失败）。
     *
     * @return 转码后的字节；空输入原样返回空数组。
     */
    fun encodeMzPayload(plainJson: ByteArray): ByteArray {
        if (plainJson.isEmpty() || !looksLikePlainJson(plainJson)) return plainJson
        val deflater = Deflater(Deflater.BEST_SPEED) // 对应 pako 的 level:1
        return try {
            val out = ByteArrayOutputStream(plainJson.size / 2 + 64)
            DeflaterOutputStream(out, deflater).use { it.write(plainJson) }
            out.toByteArray()
        } catch (error: Throwable) {
            // 压缩失败不是数据损坏：宁可原样落盘（PC 版读不出但 Tyranor 自己能读），也不产出坏文件
            plainJson
        } finally {
            deflater.end()
        }
    }

    /**
     * 把 PC 版/JoiPlay 的 `.rmmzsave` 载荷（deflate 流）转成 Tyranor 侧可读的未压缩 JSON 文本。
     *
     * 幂等：入参若已是**完整**明文 JSON（对象/数组根节点且首尾配对），原样返回（用户从旧版
     * Tyranor 导出的存档、或 B-2 落地前人工改名的文件都可能是这种）。
     *
     * @return 解压后的 JSON 文本字节；空载荷、截断明文或解压失败返回 null
     *   （调用方应保留源文件并计失败）。
     */
    fun decodeMzPayload(packed: ByteArray): ByteArray? {
        // 0 字节不是合法 MZ 存档：旧实现原样返回空数组，会让转化把空目标当成功写出，
        // 同槽位完好的副本反而被留底降级，引擎读到空档。
        if (packed.isEmpty()) return null
        if (looksLikePlainJson(packed)) return packed
        val inflater = Inflater()
        return try {
            inflater.setInput(packed)
            val out = ByteArrayOutputStream(packed.size * 4 + 64)
            val buffer = ByteArray(16 * 1024)
            while (!inflater.finished()) {
                val count = inflater.inflate(buffer)
                if (count == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) return null
                    continue
                }
                out.write(buffer, 0, count)
                if (out.size() > MAX_DECODED_PAYLOAD_BYTES) return null
            }
            out.toByteArray()
        } catch (error: Throwable) {
            null
        } finally {
            inflater.end()
        }
    }

    /**
     * 是否为明文 JSON 载荷：根节点可能是对象或数组（`global` 存档就是数组，MZ 的
     * `DataManager._globalInfo` 初始化为 `[]`）。除首尾字符外还会做括号/字符串配对扫描，
     * 拒绝 `{"system":{}` 这类首尾看似配对、实际截断的明文。MZ 的 deflate 使用 zlib 容器
     * （首字节 `0x78`），与 `{`（0x7B）/`[`（0x5B）不会混淆，因此无需先尝试解压。
     *
     * 这是结构配对检查，不是完整 JSON 语法校验（不验证键、冒号、逗号）。
     */
    internal fun isPlainJsonPayload(payload: ByteArray): Boolean {
        var index = 0
        while (index < payload.size && payload[index].isJsonWhitespace()) index++
        if (index >= payload.size) return false
        val root = payload[index].toInt().toChar()
        if (root != '{' && root != '[') return false
        val stack = mutableListOf<Char>()
        var inString = false
        var escaped = false
        while (index < payload.size) {
            val char = payload[index].toInt().toChar()
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
            } else {
                when (char) {
                    '"' -> inString = true
                    '{', '[' -> stack += char
                    '}', ']' -> {
                        val expected = if (char == '}') '{' else '['
                        if (stack.isEmpty() || stack.removeAt(stack.lastIndex) != expected) return false
                        if (stack.isEmpty()) {
                            var tail = index + 1
                            while (tail < payload.size) {
                                if (!payload[tail].isJsonWhitespace()) return false
                                tail++
                            }
                            return true
                        }
                    }
                }
            }
            index++
        }
        return false
    }

    private fun looksLikePlainJson(payload: ByteArray): Boolean = isPlainJsonPayload(payload)

    private fun Byte.isJsonWhitespace(): Boolean =
        this == ' '.code.toByte() || this == '\n'.code.toByte() ||
            this == '\r'.code.toByte() || this == '\t'.code.toByte()

    // ===== 路径解析 =====

    /**
     * Tyranor 侧默认存档目录（engine 宿主 resolveSaveDirectory 的默认值）：`<游戏根>/savedata`。
     * 独立存档开启时检测/转化必须使用生效目录，本函数只是默认路径。
     */
    fun saveDirectory(gameRoot: File): File = File(gameRoot, "savedata")

    /**
     * 标准侧（JoiPlay/PC）存档目录：`<内容根>/save`。内容根 = 含 `index.html` / `app.asar`
     * 的目录，与 engine 入口探测同序——MV 常见 `.../Game/www` ⇒ `.../Game/www/save`；
     * 根目录布局（含 MZ 无 www）⇒ `<游戏根>/save`。定位失败回退 `<游戏根>/save`。
     */
    fun standardSaveDirectory(gameRoot: File): File {
        val contentRoot = locateContentRoot(gameRoot) ?: return File(gameRoot, "save")
        return File(contentRoot, "save")
    }

    /**
     * 标准侧存档目录候选（兼容大小写 `save` / `Save`，按大小写不敏感去重）：
     * 第一个为默认写入目录（优先已存在的小写 `save`，否则已存在的大写 `Save`，都没有则小写）。
     * 供同步枚举与导入归位使用，避免只认一种拼写而漏掉另一侧。
     */
    fun standardSaveDirectories(gameRoot: File): List<File> {
        val lower = standardSaveDirectory(gameRoot)
        val upper = File(lower.parentFile, "Save")
        val lowerExists = lower.isDirectory
        val upperExists = upper.isDirectory
        val ordered = when {
            lowerExists -> listOf(lower, upper)
            upperExists -> listOf(upper, lower)
            else -> listOf(lower, upper)
        }
        val seen = mutableSetOf<String>()
        return ordered.filter { dir -> seen.add(pathKey(dir)) }
    }

    /**
     * 存档目录去重键（[standardSaveDirectories] 与检测/转化目录组共用同一份实现，
     * 避免两处规则各自漂移）。
     *
     * 规则：
     * - **存在的目录**用精确规范路径，不做大小写归一。区分大小写的文件系统（Linux/Android
     *   真机）上 `savedata` 与 `Savedata` 是两个不同目录，小写归一会把它们合并，
     *   导致只存在于其中一个的历史存档漏检/漏转化；大小写不敏感的文件系统上
     *   `canonicalPath` 本就返回磁盘上的真实大小写，两种拼写自然折叠为一条，无需小写。
     * - **不存在的目录**没有真实大小写身份，按小写折叠：此时目录为空、不会被扫描到，
     *   折叠只是避免同一目录的两种拼写重复入列，不会丢失任何存档。
     */
    internal fun saveDirDedupKey(file: File): String {
        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        return if (file.exists()) canonical else canonical.lowercase(Locale.ROOT)
    }

    private fun pathKey(file: File): String = saveDirDedupKey(file)

    /** 递归定位游戏内容根（含 index.html / app.asar 的目录），与 engine 入口探测同序。 */
    private fun locateContentRoot(dir: File, depth: Int = 0): File? {
        if (!dir.isDirectory) return null
        dir.resolve("app.asar").takeIf { it.isFile }?.let { return dir }
        dir.resolve("resources/app.asar").takeIf { it.isFile }?.let { return dir }
        dir.resolve("app.asar").takeIf { it.isDirectory && it.resolve("index.html").isFile }?.let { return it }
        dir.resolve("resources/app.asar").takeIf { it.isDirectory && it.resolve("index.html").isFile }?.let { return it }
        dir.resolve("index.html").takeIf { it.isFile }?.let { return dir }
        if (depth >= MAX_ENTRY_SEARCH_DEPTH) return null
        for (name in WEB_ENTRY_SUBDIRS) {
            val sub = dir.resolve(name)
            if (!sub.isDirectory) continue
            locateContentRoot(sub, depth + 1)?.let { return it }
        }
        return null
    }

    // ===== 检测 =====

    /**
     * 探测游戏根下的标准格式存档与哈希存档（非独立存档布局，容忍历史大小写 `Savedata`）。
     * 仅扫各目录直接子文件（不递归），因此 `original/` 留底不会重复触发；按规范化路径去重。
     *
     * 注意：独立存档开启时引擎实际读写外部目录，检测/转化应改用 [detectInDirs] 传入生效目录。
     */
    fun detect(gameRoot: File, engine: EngineType): Detection =
        detectInDirs(listOf(saveDirectory(gameRoot), File(gameRoot, "Savedata")), engine)

    /**
     * 跨多个候选存档目录检测标准格式存档与哈希存档，按规范化路径去重、路径排序。
     * 第一个目录应为引擎生效的存档目录（独立存档开关决定），其余为兼容扫描目录。
     */
    fun detectInDirs(dirs: List<File>, engine: EngineType): Detection {
        if (standardExtension(engine) == null) return Detection(emptyList(), 0, 0)
        val seen = mutableSetOf<String>()
        val files = mutableListOf<File>()
        var hashed = 0
        dirs.forEach { root ->
            if (!seen.add(pathKey(root))) return@forEach
            val detection = detectIn(root, engine)
            files += detection.standardFiles
            hashed += detection.hashedCount
        }
        files.sortBy { it.absolutePath.lowercase(Locale.ROOT) }
        // `_N` 副本与规范名是同一槽位：按槽位去重，弹窗才不会被副本数放大
        return Detection(files, hashed, countSlots(files, engine))
    }

    /** 在单个目录直接子文件中检测标准格式存档与哈希存档。 */
    fun detectIn(saveDir: File, engine: EngineType): Detection {
        if (standardExtension(engine) == null || !saveDir.isDirectory) return Detection(emptyList(), 0, 0)
        val standard = mutableListOf<File>()
        var hashed = 0
        saveDir.listFiles().orEmpty().forEach { child ->
            if (!child.isFile) return@forEach
            when {
                isHashedTyranorName(child.name) -> hashed++
                isStandardName(child.name, engine) -> standard += child
            }
        }
        standard.sortBy { it.name.lowercase(Locale.ROOT) }
        return Detection(standard, hashed, countSlots(standard, engine))
    }

    /** 检测结果中的可转化槽位数（同一槽位的 `_N` 副本只计一次）。 */
    private fun countSlots(files: List<File>, engine: EngineType): Int =
        standardSlots(files, engine).size

    /**
     * 按槽位分组（保持输入顺序；非标准名忽略）。检测计数与转化分组共用同一实现，
     * 避免两处各自解析文件名后再漂移。
     */
    internal fun standardSlots(files: List<File>, engine: EngineType): Map<String, List<File>> {
        val grouped = LinkedHashMap<String, MutableList<File>>()
        files.forEach { file ->
            val slot = standardSlot(file.name, engine) ?: return@forEach
            grouped.getOrPut(slot) { mutableListOf() } += file
        }
        return grouped
    }

    // ===== 名称映射 =====

    /** 标准存档名解析结果：真正槽位 + 副本序号（0 = 规范名）+ 是否备份。 */
    private data class StandardName(
        val base: String,
        val copyIndex: Int,
        val isBackup: Boolean,
    )

    /** 解析标准存档名（含扩展名与可选的 `.bak`）；不是标准名返回 null。 */
    private fun parseStandardName(name: String, engine: EngineType): StandardName? {
        val ext = standardExtension(engine) ?: return null
        val lower = name.lowercase(Locale.ROOT)
        val backupSuffix = "$ext.bak"
        val isBackup = lower.endsWith(backupSuffix)
        if (isBackup && !supportsBackup(engine)) return null
        val stem = when {
            isBackup -> lower.removeSuffix(backupSuffix)
            lower.endsWith(ext) -> lower.removeSuffix(ext)
            else -> return null
        }
        val match = STANDARD_STEM_PATTERN.matchEntire(stem) ?: return null
        val copy = match.groupValues[2]
        return StandardName(
            base = match.groupValues[1],
            // 名字解析必须是全函数：超长数字（如时间戳备份名）超出 Int 时按非标准名拒绝，
            // 绝不能从检测/同步/导出路径抛出 NumberFormatException。
            copyIndex = if (copy.isEmpty()) 0 else (copy.toIntOrNull() ?: return null),
            isBackup = isBackup,
        )
    }

    /** 标准文件名判定（`global|config|fileN` + 引擎扩展名 + MV 可带 `.bak`，可带 `_N` 副本序号）。 */
    fun isStandardName(name: String, engine: EngineType): Boolean =
        standardSlot(name, engine) != null

    /**
     * `_N` 副本序号：规范名返回 0，同槽位副本返回 N（≥1）；不是标准名返回 null。
     * 规范名恒优先于副本；副本之间才比较修改时间，再按副本序号（见 [standardCandidateComparator]）。
     */
    internal fun standardCopyIndex(name: String, engine: EngineType): Int? =
        parseStandardName(name, engine)?.copyIndex

    /**
     * 标准名（含 `_N` 副本）→ 规范标准名（去掉副本序号）；不是标准名返回 null。
     * 转化与同步的留底用它把副本收敛回 `fileN.rpgsave` / `fileN.rpgsave.bak` 的编号序列。
     */
    internal fun canonicalStandardName(name: String, engine: EngineType): String? =
        standardSlot(name, engine)?.let { standardNameForSlot(it, engine) }

    /**
     * 规范标准名 + 副本序号 → `base_N.ext`（MV 备份为 `base_N.rpgsave.bak`）。
     * 入参已是副本名时按同槽位重算，不叠加后缀；序号 ≤ 0 或非标准名返回 null。
     */
    internal fun standardNameWithCopyIndex(name: String, index: Int, engine: EngineType): String? {
        if (index <= 0) return null
        val parsed = parseStandardName(name, engine) ?: return null
        val ext = standardExtension(engine) ?: return null
        return parsed.base + "_" + index + ext + (if (parsed.isBackup) ".bak" else "")
    }

    /** 留底编号搜索上限：极端目录（上万同名冲突）下放弃而不是无限扫描。 */
    private const val MAX_BACKUP_INDEX = 10_000

    /**
     * 在 [dir] 里为留底文件 [name] 选一个不冲突的名字（转化与同步共用，避免两套编号规则漂移）：
     * - `canonicalize = true` 且 [name] 是标准存档名：先收敛回规范名，再顺延 `_1`/`_2`，
     *   从 `deleted/`/`original/` 恢复后仍能被识别为同槽位副本；
     * - 否则（Tyranor 侧 `key_*.bin` 或非标准名）：沿用「最后一个点前追加 `_N`」，绝不覆盖。
     */
    internal fun uniqueBackupTarget(
        dir: File,
        name: String,
        engine: EngineType,
        canonicalize: Boolean,
    ): File? {
        val canonical = if (canonicalize) canonicalStandardName(name, engine) else null
        if (canonical != null) {
            var target = File(dir, canonical)
            var index = 1
            while (target.exists()) {
                if (index > MAX_BACKUP_INDEX) return null
                val next = standardNameWithCopyIndex(canonical, index, engine) ?: return null
                target = File(dir, next)
                index++
            }
            return target
        }
        var target = File(dir, name)
        var index = 1
        while (target.exists()) {
            if (index > MAX_BACKUP_INDEX) return null
            val dot = name.lastIndexOf('.')
            target = File(
                dir,
                if (dot > 0) name.substring(0, dot) + "_" + index + name.substring(dot) else name + "_" + index,
            )
            index++
        }
        return target
    }

    /**
     * 同槽位代表文件的优先顺序：**无 `_N` 后缀的规范名优先**（那是引擎/PC 实际读写的名字，
     * 只有它能被 JoiPlay/PC 读到；`.bak` 备份槽位同理）。没有规范名时副本之间按修改时间较新者优先；
     * mtime 只是启发式（从 `original/` 恢复的副本可能被复制操作刷新），故它永远不能压过规范名。
     * 时间相同再按副本序号、文件名，保证跨文件系统枚举顺序稳定。
     *
     * 只比较同一槽位的候选；调用方先用 [standardSlots] 分组（对整目录排序也不影响同槽位内
     * 的相对顺序，但跨槽位顺序无意义）。
     */
    internal fun standardCandidateComparator(engine: EngineType): Comparator<File> =
        compareBy<File> { if (standardCopyIndex(it.name, engine) == 0) 0 else 1 }
            .thenByDescending { it.lastModified() }
            .thenBy { standardCopyIndex(it.name, engine) ?: Int.MAX_VALUE }
            .thenBy { it.name.lowercase(Locale.ROOT) }

    /**
     * 标准文件名（含 `_N` 副本，按其槽位的规范名）→ **legacy** Tyranor 文件名（MV 为
     * `RPG FileN.bin`）；不匹配返回 null。MV 实际写入的确定性哈希名见 [tyranorFileNameForStandard]。
     */
    fun standardToTyranor(name: String, engine: EngineType): String? {
        val parsed = parseStandardName(name, engine) ?: return null
        val base = tyranorBase(parsed.base, engine) ?: return null
        return base + (if (parsed.isBackup) "bak" else "") + ".bin"
    }

    /** Tyranor 文件名 → 标准文件名；不匹配返回 null。 */
    fun tyranorToStandard(name: String, engine: EngineType): String? {
        val ext = standardExtension(engine) ?: return null
        val match = tyranorPattern(engine)?.matchEntire(name) ?: return null
        val key = match.groupValues[1].lowercase(Locale.ROOT)
        val id = match.groupValues.getOrNull(2).orEmpty()
        val isBackup = match.groupValues.getOrNull(3).orEmpty().isNotEmpty()
        if (isBackup && !supportsBackup(engine)) return null
        val stem = when {
            key == "global" -> "global"
            key == "config" -> "config"
            else -> "file$id"
        }
        return stem + ext + (if (isBackup) ".bak" else "")
    }

    private fun tyranorBase(standardStem: String, engine: EngineType): String? {
        // 槽位文法只有一份（SLOT_BASE_PATTERN）：`filex` 这类非法键不得进入映射
        val stem = normalizeSlotStem(standardStem) ?: return null
        val mv = engine == EngineType.RPG_MV
        return when {
            stem == "global" -> if (mv) "RPG Global" else "global"
            stem == "config" -> if (mv) "RPG Config" else "config"
            else -> {
                val id = stem.removePrefix("file")
                if (mv) "RPG File$id" else "file$id"
            }
        }
    }

    /**
     * 引擎 `RpgMakerStorage.resolveFile` 实际固定的落盘名（转化/互通导入时写入的名字）。
     *
     * - **MV**：键形如 `RPG File3`（含空格），不匹配 `directFileKey`，且 legacy 名通常不存在，
     *   因此引擎统一按确定性哈希映射为 `key_<sha256(键)>.bin`。转化按此写入，引擎读到的正是该文件。
     * - **MZ**：键形如 `file3`（纯 ASCII），匹配 `directFileKey`，引擎固定读写 `file3.bin`；
     *   若改成哈希名引擎将永远读不到，故 MZ 保持原名。
     */
    private fun tyranorAppliedName(legacyName: String, engine: EngineType): String {
        if (engine != EngineType.RPG_MV) return legacyName
        // 与引擎**同一实现**（RpgSaveKeyMapping）：MV 键形如 `RPG File3`（含空格）→
        // 不匹配 directFileKey → 确定性哈希名。此前这里是独立实现，仅靠「MV 键必含空格」
        // 与引擎保持等价；改为共用后不存在漂移空间。
        val key = legacyName.removeSuffix(".bin")
        val clean = RpgSaveKeyMapping.sanitizeKey(key) ?: return legacyName
        return RpgSaveKeyMapping.canonicalFileName(clean, ".bin")
    }

    /** 标准文件名（含 `_N` 副本，按其槽位规范名）→ 转化后实际落盘的 Tyranor 文件名；不匹配返回 null。 */
    fun tyranorFileNameForStandard(standardName: String, engine: EngineType): String? {
        val legacy = standardToTyranor(standardName, engine) ?: return null
        return tyranorAppliedName(legacy, engine)
    }

    // ===== 槽位键（同步用）=====
    // 槽位键 = 归一化存档位标识：`global` / `config` / `fileN`，MV 备份追加 `.bak`。
    // 两侧文件名都可映射到同一槽位键，便于判断「同一个存档位」是否两边都存在。

    private fun normalizeSlotStem(stem: String): String? =
        stem.takeIf { SLOT_STEM_PATTERN.matches(it) }

    /** 标准文件名（含 `_N` 副本）→ 槽位键；不匹配返回 null。 */
    fun standardSlot(name: String, engine: EngineType): String? {
        val parsed = parseStandardName(name, engine) ?: return null
        return parsed.base + (if (parsed.isBackup) ".bak" else "")
    }

    /** Tyranor 文件名（含哈希名反解）→ 槽位键；无法还原返回 null。 */
    fun tyranorSlot(name: String, engine: EngineType): String? {
        val standard = tyranorToStandard(name, engine) ?: hashedToStandardName(name, engine) ?: return null
        return standardSlot(standard, engine)
    }

    /** 槽位键 → 标准文件名。 */
    fun standardNameForSlot(slot: String, engine: EngineType): String? {
        val ext = standardExtension(engine) ?: return null
        val isBackup = slot.endsWith(".bak")
        if (isBackup && !supportsBackup(engine)) return null
        val stem = if (isBackup) slot.removeSuffix(".bak") else slot
        if (normalizeSlotStem(stem) == null) return null
        return stem + ext + (if (isBackup) ".bak" else "")
    }

    /** 槽位键 → 转化后实际落盘的 Tyranor 文件名（MV 为哈希名，MZ 为原名）。 */
    fun tyranorNameForSlot(slot: String, engine: EngineType): String? {
        val isBackup = slot.endsWith(".bak")
        if (isBackup && !supportsBackup(engine)) return null
        val stem = if (isBackup) slot.removeSuffix(".bak") else slot
        val base = tyranorBase(stem, engine) ?: return null
        val legacy = base + (if (isBackup) "bak" else "") + ".bin"
        return tyranorAppliedName(legacy, engine)
    }

    /** 哈希存档名（key_<sha256>.bin）判定。 */
    fun isHashedTyranorName(name: String): Boolean = RpgSaveKeyMapping.hashFromFileName(name) != null

    /**
     * 哈希存档名反解为标准文件名：查预建的「sha256(键) → 标准名」索引（键空间有限，
     * 见 [buildHashedIndex]）。命中即返回标准名；无法还原（插件自定义键）返回 null。
     */
    fun hashedToStandardName(name: String, engine: EngineType): String? {
        val hash = RpgSaveKeyMapping.hashFromFileName(name) ?: return null
        return when (engine) {
            EngineType.RPG_MV -> mvHashedIndex[hash]
            EngineType.RPG_MZ -> mzHashedIndex[hash]
            else -> null
        }
    }

    /** MV 哈希键索引，首次使用时构建（`by lazy` 线程安全）。 */
    private val mvHashedIndex: Map<String, String> by lazy { buildHashedIndex(EngineType.RPG_MV) }

    /** MZ 哈希键索引，首次使用时构建。 */
    private val mzHashedIndex: Map<String, String> by lazy { buildHashedIndex(EngineType.RPG_MZ) }

    /**
     * 枚举引擎可能用到的存档键（`global`/`config`/`fileN`，MV 另含 `bak`）并预计算其
     * `sha256(键) → 标准文件名` 映射。索引只建一次，避免每次导出为「标准模式」都逐文件
     * 重算约 2000 次哈希（n 个哈希存档 ⇒ O(n×2000)）。
     */
    private fun buildHashedIndex(engine: EngineType): Map<String, String> {
        val ext = standardExtension(engine) ?: return emptyMap()
        val mv = engine == EngineType.RPG_MV
        val index = HashMap<String, String>((MAX_SAVE_SLOT + 2) * 2)
        fun put(key: String, stem: String, backup: Boolean) {
            index[sha256(key)] = stem + ext + (if (backup) ".bak" else "")
        }
        put(if (mv) "RPG Global" else "global", "global", backup = false)
        put(if (mv) "RPG Config" else "config", "config", backup = false)
        if (mv) {
            put("RPG Globalbak", "global", backup = true)
            put("RPG Configbak", "config", backup = true)
        }
        for (slot in 1..MAX_SAVE_SLOT) {
            put(if (mv) "RPG File$slot" else "file$slot", "file$slot", backup = false)
            if (mv) put("RPG File${slot}bak", "file$slot", backup = true)
        }
        return index
    }

    private fun sha256(value: String): String = RpgSaveKeyMapping.sha256Hex(value)

    private const val MAX_ENTRY_SEARCH_DEPTH = 2
    private val WEB_ENTRY_SUBDIRS = arrayOf(
        "www", "resources", "app.asar", "app", "tyrano", "data", "scenario", "system", "game",
    )
}
