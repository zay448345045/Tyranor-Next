package com.tyranor.next.core.game.scan

import java.io.InputStream

/** Conservative, bounded index probe. No extraction or archive payload decoding occurs during scans. */
internal object EthornellArchiveProbe {
    const val MAX_BYTES = 64 * 1024

    // ethornell-rs localized.rs: untagged first, then English, then language and tag order.
    private val BOOTSTRAP_ARCHIVE_NAMES = listOf(
        "en", "eng",
        "ja", "jp", "jpn",
        "chs", "cn", "sc", "zh-cn", "zh-hans",
        "cht", "tc", "tw", "zh-hant", "zh-tw",
        "ko", "kor", "kr",
    ).mapTo(linkedSetOf("system.arc")) { "system.$it.arc" }

    fun isBootstrapArchiveName(lowercaseName: String): Boolean =
        lowercaseName in BOOTSTRAP_ARCHIVE_NAMES

    fun <T> hasBootableArchive(
        archives: Map<String, T?>,
        headOf: (T) -> ByteArray?,
        sizeOf: (T) -> Long?,
    ): Boolean {
        if (archives.isEmpty()) return false
        for (name in BOOTSTRAP_ARCHIVE_NAMES) {
            if (name !in archives) continue
            // A case collision or invalid index cannot establish that the preferred archive has no entry.
            val archive = archives[name] ?: return false
            when (probeBootstrap(headOf(archive), sizeOf(archive))) {
                Bootstrap.VALID -> return true
                Bootstrap.INVALID -> return false
                Bootstrap.ABSENT -> continue
            }
        }
        return false
    }

    enum class Bootstrap { ABSENT, VALID, INVALID }

    /** InputStream.read may return fewer bytes than requested, including on document providers. */
    fun readHead(input: InputStream, maxBytes: Int = MAX_BYTES): ByteArray {
        require(maxBytes in 0..MAX_BYTES)
        val bytes = ByteArray(maxBytes)
        var used = 0
        while (used < bytes.size) {
            if (Thread.currentThread().isInterrupted) throw java.util.concurrent.CancellationException()
            val count = input.read(bytes, used, bytes.size - used)
            if (count < 0) break
            if (count == 0) {
                val byte = input.read()
                if (byte < 0) break
                bytes[used++] = byte.toByte()
            } else used += count
        }
        return bytes.copyOf(used)
    }

    /** Requires a complete bounded index and an exact ASCII bootstrap name, not a substring. */
    fun probeBootstrap(head: ByteArray?, archiveBytes: Long? = null): Bootstrap {
        if (head == null) return Bootstrap.INVALID
        if (head.size < 12) return Bootstrap.ABSENT
        val (entrySize, nameSize) = when {
            head.copyOfRange(0, 8).contentEquals("PackFile".toByteArray(Charsets.US_ASCII)) -> 32 to 16
            head.copyOfRange(0, 12).contentEquals("BURIKO ARC20".toByteArray(Charsets.US_ASCII)) -> 128 to 96
            else -> return Bootstrap.ABSENT
        }
        if (head.size < 16) return Bootstrap.INVALID
        // A bounded reader returning fewer than MAX_BYTES reached EOF, even if the provider
        // omitted COLUMN_SIZE. Use that known physical bound instead of accepting a cut payload.
        val knownSize = if (head.size < MAX_BYTES) {
            minOf(archiveBytes ?: head.size.toLong(), head.size.toLong())
        } else archiveBytes
        val count = u32(head, 12)
        if (count > (MAX_BYTES - 16) / entrySize) return Bootstrap.INVALID
        val end = 16L + count * entrySize
        if (end > head.size || (knownSize != null && end > knownSize)) return Bootstrap.INVALID
        var bootstrap = Bootstrap.ABSENT
        repeat(count.toInt()) { index ->
            val at = 16 + index * entrySize
            val nameEnd = (at until at + nameSize).firstOrNull { head[it] == 0.toByte() } ?: at + nameSize
            val name = String(head, at, nameEnd - at, Charsets.US_ASCII)
            val offset = end + u32(head, at + nameSize)
            val size = u32(head, at + nameSize + 4)
            if (knownSize != null && offset + size > knownSize) return Bootstrap.INVALID
            if (bootstrap == Bootstrap.ABSENT && name.equals("ipl._bp", ignoreCase = true)) {
                bootstrap = if (size > 0) Bootstrap.VALID else Bootstrap.INVALID
            }
        }
        return bootstrap
    }

    private fun u32(bytes: ByteArray, at: Int): Long =
        (0..3).fold(0L) { value, i -> value or ((bytes[at + i].toLong() and 255) shl (8 * i)) }
}
