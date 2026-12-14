package com.tyranor.next.core.game.scan

/**
 * Minori（PAZ / Musica）引擎通用档案探测工具。
 *
 * 依据 GARbro `PazOpener`（v0 / v1+）与实测 Minori 封包结构：
 * 1. 核心封包组合（根目录直接文件、忽略大小写）：必须存在 `scr.paz`，且至少存在 2 个伴生核心包
 *    （`bg.paz`、`sys.paz`、`bgm.paz`、`voice.paz`、`se.paz`、`mov.paz`、`st.paz`）。
 *    `*_cn.paz`、`PM*.paz` 等附加/汉化补丁包不单独触发识别。
 * 2. PAZ 头部校验（只读前 36 字节，不写死任何固定 XOR 密钥或游戏专用密钥）：
 *    - v1+（36 字节头）：以 `raw[35]` 为 XOR 密钥解码前 36 字节，前 32 字节内须含 NUL 终止的非空可打印
 *      ASCII 前缀（NUL 之后允许存在原版打包器未清零字节），后 4 字节小端 `index_size` 须满足
 *      `>= 8`、8 字节对齐（Blowfish 分组）、`<= 16 MiB` 且 `36 + index_size <= fileSize`；
 *      至少 2 个伴生包解码后前缀须与 `scr.paz` 一致。
 *    - v0（无 32 字节前缀的早期 4 字节头）：以 `raw[3]` 为 XOR 密钥解码前 4 字节得到小端 `index_size`，
 *      须满足 `>= 8`、8 字节对齐、`<= 16 MiB` 且 `4 + index_size < fileSize`；至少 2 个伴生包须与
 *      `scr.paz` 共享同一 `xorKey`。
 *
 * 分卷档案（`bg.paz` 后续的 `bg.pazA`…）只由首卷 `bg.paz` 参与识别，续卷名不在核心包集合内。
 *
 * 本工具只负责「识别 Minori 引擎」，不限制具体作品；能否运行由外置宿主在启动时判定。
 */
internal object MinoriPazProbe {
    const val PAZ_V1_HEADER_LEN = 36
    const val PAZ_V0_HEADER_LEN = 4
    const val MIN_INDEX_SIZE = 8L
    const val MAX_INDEX_SIZE = 16L * 1024L * 1024L
    const val MIN_COMPANION_COUNT = 2
    const val SCRIPT_ARCHIVE_NAME = "scr.paz"

    val COMPANION_ARCHIVES: Set<String> = setOf(
        "bg.paz",
        "sys.paz",
        "bgm.paz",
        "voice.paz",
        "se.paz",
        "mov.paz",
        "st.paz",
    )

    val CORE_ARCHIVES: Set<String> = COMPANION_ARCHIVES + SCRIPT_ARCHIVE_NAME

    internal data class PazV1Header(
        val prefix: String,
        val indexSize: Long,
        val xorKey: Int,
    )

    internal data class PazV0Header(
        val indexSize: Long,
        val xorKey: Int,
    )

    fun parseV1Header(
        head: ByteArray?,
        fileSize: Long? = null,
        headBufferLimit: Int = EthornellArchiveProbe.MAX_BYTES,
    ): PazV1Header? {
        val header = decodeV1Layout(head) ?: return null
        if (!isValidIndexSize(header.indexSize)) return null
        val upperBound = effectiveUpperBound(head!!, fileSize, headBufferLimit)
        if (PAZ_V1_HEADER_LEN.toLong() + header.indexSize > upperBound) return null
        return header
    }

    /** 只认 v1+ 的头部版式（前缀 + 对齐的索引长度），不判断长度上限；用于区分格式，不代表档案有效。 */
    private fun decodeV1Layout(head: ByteArray?): PazV1Header? {
        if (head == null || head.size < PAZ_V1_HEADER_LEN) return null
        val xorKey = head[35].toInt() and 0xFF
        val decoded = ByteArray(PAZ_V1_HEADER_LEN) { index ->
            ((head[index].toInt() and 0xFF) xor xorKey).toByte()
        }
        var nulPos = -1
        for (index in 0 until 32) {
            val value = decoded[index].toInt() and 0xFF
            if (value == 0) {
                nulPos = index
                break
            }
            if (value !in 0x20..0x7E) return null
        }
        if (nulPos <= 0) return null
        val prefix = String(decoded, 0, nulPos, Charsets.US_ASCII)
        val indexSize = readLittleEndianU32(decoded, 32)
        if (indexSize < MIN_INDEX_SIZE || (indexSize and 7L) != 0L) return null
        return PazV1Header(prefix = prefix, indexSize = indexSize, xorKey = xorKey)
    }

    fun parseV0Header(
        head: ByteArray?,
        fileSize: Long? = null,
        headBufferLimit: Int = EthornellArchiveProbe.MAX_BYTES,
    ): PazV0Header? {
        if (head == null || head.size < PAZ_V0_HEADER_LEN) return null
        val xorKey = head[3].toInt() and 0xFF
        val decoded = ByteArray(PAZ_V0_HEADER_LEN) { index ->
            ((head[index].toInt() and 0xFF) xor xorKey).toByte()
        }
        val indexSize = readLittleEndianU32(decoded, 0)
        if (!isValidIndexSize(indexSize)) return null
        val upperBound = effectiveUpperBound(head, fileSize, headBufferLimit)
        // v0 无前缀魔数，严格要求除索引外存在数据区，避免截断或极小伪文件误判。
        if (PAZ_V0_HEADER_LEN.toLong() + indexSize >= upperBound) return null
        return PazV0Header(indexSize = indexSize, xorKey = xorKey)
    }

    fun <T> isValidMinoriDirectory(
        coreArchiveNodes: Map<String, List<T>>,
        headOf: (T) -> ByteArray?,
        sizeOf: (T) -> Long?,
        lengthUpTo: (T, Long) -> Long? = { _, _ -> null },
        headBufferLimit: Int = EthornellArchiveProbe.MAX_BYTES,
    ): Boolean {
        val scrNodes = coreArchiveNodes[SCRIPT_ARCHIVE_NAME].orEmpty()
        if (scrNodes.isEmpty()) return false
        val companionEntries = coreArchiveNodes.entries.filter { (name, nodes) ->
            name != SCRIPT_ARCHIVE_NAME && name in COMPANION_ARCHIVES && nodes.isNotEmpty()
        }
        if (companionEntries.size < MIN_COMPANION_COUNT) return false

        // 缓存本次校验已读取的头与大小，避免 v1+ -> v0 回退时重复读盘。
        val readCache = HashMap<T, Pair<ByteArray?, Long?>>()
        fun headerAndSize(node: T): Pair<ByteArray?, Long?> =
            readCache.getOrPut(node) {
                val head = headOf(node)
                // 部分 SAF 提供方不给文件大小：头读满时才需要另行确认索引范围确实存在（读取量以索引上限为界）。
                val size = sizeOf(node) ?: head?.takeIf { it.size >= headBufferLimit }
                    ?.let { requiredLength(it) }
                    ?.let { lengthUpTo(node, it) }
                head to size
            }

        // scr.paz 与至少 [MIN_COMPANION_COUNT] 个伴生包取值一致即成立；个别伴生包被补丁换成其他格式不影响识别。
        fun <K : Any> agrees(keyOf: (head: ByteArray?, size: Long?) -> K?): Boolean {
            fun keyOfNode(node: T): K? = headerAndSize(node).let { (head, size) -> keyOf(head, size) }
            return scrNodes.mapNotNull(::keyOfNode).toSet().any { expected ->
                companionEntries.count { (_, nodes) ->
                    nodes.any { keyOfNode(it) == expected }
                } >= MIN_COMPANION_COUNT
            }
        }

        // v1+（36 字节头）比对封包前缀；v0（早期 4 字节头）比对 XOR 密钥。
        return agrees { head, size -> parseV1Header(head, size, headBufferLimit)?.prefix } ||
            // v1+ 头按 4 字节解也能凑出合法的 v0 值，长度或前缀没通过的 v1 包不能借 v0 放行。
            agrees { head, size ->
                if (decodeV1Layout(head) != null) null else parseV0Header(head, size, headBufferLimit)?.xorKey
            }
    }

    /** 头部声明的索引要成立所需的最小文件长度；两种版式都解不出时返回 null。 */
    private fun requiredLength(head: ByteArray): Long? {
        decodeV1Layout(head)?.let { header ->
            return (PAZ_V1_HEADER_LEN + header.indexSize).takeIf { isValidIndexSize(header.indexSize) }
        }
        val xorKey = head[3].toInt() and 0xFF
        val decoded = ByteArray(PAZ_V0_HEADER_LEN) { ((head[it].toInt() and 0xFF) xor xorKey).toByte() }
        val indexSize = readLittleEndianU32(decoded, 0)
        // v0 要求索引之外还有数据区，多确认 1 字节。
        return (PAZ_V0_HEADER_LEN + indexSize + 1).takeIf { isValidIndexSize(indexSize) }
    }

    /** 从流里最多数到 [limit] 字节，用于大小未知时确认长度；不使用可能越过 EOF 的 skip。 */
    fun countUpTo(input: java.io.InputStream, limit: Long): Long {
        val buffer = ByteArray(EthornellArchiveProbe.MAX_BYTES)
        var count = 0L
        while (count < limit) {
            if (Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
            val read = input.read(buffer, 0, minOf(buffer.size.toLong(), limit - count).toInt())
            if (read < 0) break
            if (read == 0) {
                if (input.read() < 0) break
                count++
            } else {
                count += read
            }
        }
        return count
    }

    private fun readLittleEndianU32(bytes: ByteArray, offset: Int): Long =
        (bytes[offset].toLong() and 0xFFL) or
            ((bytes[offset + 1].toLong() and 0xFFL) shl 8) or
            ((bytes[offset + 2].toLong() and 0xFFL) shl 16) or
            ((bytes[offset + 3].toLong() and 0xFFL) shl 24)

    private fun isValidIndexSize(indexSize: Long): Boolean =
        indexSize >= MIN_INDEX_SIZE &&
            indexSize <= MAX_INDEX_SIZE &&
            (indexSize and 7L) == 0L

    /** 已证实存在的字节数：头没读满即为实际长度；读满且大小未知时，只认读到的部分。 */
    private fun effectiveUpperBound(head: ByteArray, fileSize: Long?, headBufferLimit: Int): Long =
        if (head.size < headBufferLimit) {
            minOf(fileSize ?: head.size.toLong(), head.size.toLong())
        } else {
            fileSize ?: head.size.toLong()
        }
}
