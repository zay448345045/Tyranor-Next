package com.tyranor.next.core.game.scan

import com.tyranor.next.core.engine.EngineType
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal data class GodotPack(val engine: EngineType, val name: String) {
    companion object {
        // Magic, pack format, engine major, minor and patch are five little-endian u32 fields.
        const val HEADER_SIZE = 20
        private const val MAGIC = 0x43504447 // GDPC
        private const val ENGINE_MAJOR_OFFSET = 8

        fun <T> detect(
            entries: Iterable<T>,
            nameOf: (T) -> String,
            isPackFile: (T) -> Boolean,
            headOf: (T) -> ByteArray?,
        ): GodotPack? {
            // JoiPlay tests the lowercase suffix on all direct children, including directories.
            val entry = entries.singleOrNull { nameOf(it).endsWith(".pck") } ?: return null
            if (!isPackFile(entry)) return null
            val bytes = headOf(entry) ?: return null
            if (bytes.size < HEADER_SIZE) return null
            val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (header.getInt(0) != MAGIC) return null
            val engine = when (header.getInt(ENGINE_MAJOR_OFFSET)) {
                3 -> EngineType.GODOT3
                4 -> EngineType.GODOT4
                else -> return null
            }
            return GodotPack(engine, nameOf(entry))
        }
    }
}
