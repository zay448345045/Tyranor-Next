package com.tyranor.next.core.game.scan

import com.tyranor.next.core.engine.EngineType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class EngineScannerGodotTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun detectsBothGodotVersionsFromStandalonePacks() {
        val root = temporaryFolder.newFolder()
        val pack = root.resolve("My Story.pck")
        pack.writeBytes(godotPackHeader(3))
        assertEquals(EngineType.GODOT3, EngineScanner.detectEngine(root).engine)
        assertEquals(pack.name, EngineScanner.detectEngine(root).launchTarget)

        pack.writeBytes(godotPackHeader(4))
        assertEquals(EngineType.GODOT4, EngineScanner.detectEngine(root).engine)
        assertEquals(pack.name, EngineScanner.detectEngine(root).launchTarget)
    }

    @Test
    fun ignoresOtherPckFormatsAndIncompleteOrUnknownHeaders() {
        val root = temporaryFolder.newFolder()
        val pack = root.resolve("Scene.pck")
        val invalidHeaders = listOf(
            godotPackHeader(4).apply { this[0] = 0 },
            godotPackHeader(4).copyOf(9),
            godotPackHeader(4 or 0x100),
            godotPackHeader(5),
        )
        for (header in invalidHeaders) {
            pack.writeBytes(header)
            assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(root).engine)
        }
    }

    @Test
    fun countsEveryLowercasePckEntryTheHostWouldSee() {
        val root = temporaryFolder.newFolder()
        root.resolve("Different.PCK").writeBytes(godotPackHeader(3))
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(root).engine)

        root.resolve("Game.pck").writeBytes(godotPackHeader(4))
        assertEquals(EngineType.GODOT4, EngineScanner.detectEngine(root).engine)

        val invalidSecondPack = root.resolve("not-godot.pck")
        invalidSecondPack.writeText("not a Godot pack")
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(root).engine)
        check(invalidSecondPack.delete())

        check(root.resolve("folder.pck").mkdir())
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(root).engine)
    }

    @Test
    fun preservesExistingEngineAndRomPriority() {
        val root = temporaryFolder.newFolder()
        root.resolve("Scene.pck").writeBytes(godotPackHeader(3))
        val swf = root.resolve("movie.swf")
        swf.writeBytes(byteArrayOf())
        assertEquals(EngineType.GODOT3, EngineScanner.detectEngine(root).engine)

        swf.writeBytes(byteArrayOf(1))
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(root).engine)
        assertEquals(EngineType.RUFFLE, EngineScanner.romGamesForFile(root.listFiles()!!, null).single().engine)

        root.resolve("Gameexe.dat").writeText("Siglus")
        assertEquals(EngineType.SIGLUS, EngineScanner.detectEngine(root).engine)
    }
}

internal fun godotPackHeader(major: Int): ByteArray =
    ByteBuffer.allocate(20).order(ByteOrder.LITTLE_ENDIAN)
        .put("GDPC".toByteArray(Charsets.US_ASCII))
        .putInt(if (major == 3) 1 else 3)
        .putInt(major)
        .putInt(6)
        .putInt(0)
        .array()
