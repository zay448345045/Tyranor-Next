package com.tyranor.next.core.game.scan

import com.tyranor.next.core.engine.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * SoftPAL（sena-rs）识别按 `docs/SoftPAL-sena-rs引擎接入方案.md` §3.1 的优先链：
 * `data/archive.dat`（96）→ 根 `archive.dat` / `Script.src`（92）→
 * `data.pac`/`csv.pac` + 根 `koikake.exe` / 根或根下 `dll/` 中的 `PAL.dll`（90）→
 * `File/Text/Mem/Point.dat` 中 ≥3（86）。
 * `SYSTEM.INI` 与子目录中的同名文件都不是判据；`dll/` 只对 `Pal.dll` 做单文件名探测。
 */
class EngineScannerSoftpalTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private fun folder(name: String, vararg entries: String): File {
        val root = temporaryFolder.newFolder(name)
        entries.forEach { entry ->
            root.resolve(entry).apply {
                parentFile?.mkdirs()
                writeBytes(byteArrayOf(0))
            }
        }
        return root
    }

    private fun assertSoftpal(root: File, confidence: Int) {
        val detection = EngineScanner.detectEngine(root)
        assertEquals(EngineType.SOFTPAL, detection.engine)
        assertEquals(confidence, detection.confidence)
        assertEquals(EngineScanner.LAUNCH_TARGET_GAME_DIR, detection.launchTarget)
    }

    @Test
    fun dataArchiveHasTheHighestConfidence() {
        assertSoftpal(folder("softpal data archive", "data/archive.dat"), 96)
    }

    @Test
    fun rootArchiveAndScriptSrcAreMediumConfidence() {
        assertSoftpal(folder("softpal root archive", "archive.dat"), 92)
        assertSoftpal(folder("softpal script src", "Script.src"), 92)
    }

    @Test
    fun dataArchiveWinsOverEveryWeakerSignal() {
        val root = folder(
            "softpal all signals",
            "data/archive.dat",
            "archive.dat",
            "Script.src",
            "data.pac",
            "koikake.exe",
            "File.dat",
            "Text.dat",
            "Mem.dat",
        )

        assertSoftpal(root, 96)
    }

    @Test
    fun rootPacWithKoikakeExecutableIsDetected() {
        assertSoftpal(folder("softpal koikake", "data.pac", "koikake.exe"), 90)
    }

    @Test
    fun rootCsvPacWithPalDllIsDetected() {
        assertSoftpal(folder("softpal pal dll", "csv.pac", "PAL.dll"), 90)
    }

    @Test
    fun rootPacWithPalDllUnderRootDllDirectoryIsDetected() {
        // Real kanoimo sample: data.pac/csv.pac at the root, Pal.dll only under dll/.
        assertSoftpal(folder("softpal dll subdir", "data.pac", "csv.pac", "dll/PAL.dll"), 90)
    }

    @Test
    fun rootCsvPacOnlyWithPalDllUnderDllDirectoryIsDetected() {
        assertSoftpal(folder("softpal csv dll subdir", "csv.pac", "dll/Pal.dll"), 90)
    }

    @Test
    fun pacWithoutAnyPalMarkerIsNotSoftpal() {
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(folder("softpal pac only", "data.pac")).engine)
    }

    @Test
    fun palDllUnderDllDirectoryAloneIsNotSoftpal() {
        assertEquals(
            EngineType.UNKNOWN,
            EngineScanner.detectEngine(folder("softpal dll only", "dll/Pal.dll")).engine,
        )
    }

    @Test
    fun otherDllsUnderDllDirectoryDoNotCount() {
        assertEquals(
            EngineType.UNKNOWN,
            EngineScanner.detectEngine(folder("softpal other dll", "data.pac", "dll/other.dll")).engine,
        )
    }

    @Test
    fun dllDirectoryProbeOnlyAppliesAtTheGameRoot() {
        assertEquals(
            EngineType.UNKNOWN,
            EngineScanner.detectEngine(folder("softpal nested dll", "data.pac", "data/dll/Pal.dll")).engine,
        )
        assertEquals(
            EngineType.UNKNOWN,
            EngineScanner.detectEngine(folder("softpal scenario dll", "data.pac", "scenario/dll/Pal.dll")).engine,
        )
    }

    @Test
    fun threeLegacyDatFilesAreEnough() {
        assertSoftpal(folder("softpal three dat", "File.dat", "Text.dat", "Mem.dat"), 86)
    }

    @Test
    fun allFourLegacyDatFilesKeepTheSameConfidence() {
        assertSoftpal(
            folder("softpal four dat", "File.dat", "Text.dat", "Mem.dat", "Point.dat"),
            86,
        )
    }

    @Test
    fun twoLegacyDatFilesAreNotEnough() {
        assertEquals(
            EngineType.UNKNOWN,
            EngineScanner.detectEngine(folder("softpal two dat", "File.dat", "Text.dat")).engine,
        )
    }

    @Test
    fun systemIniAloneIsNotASoftpalMarker() {
        // The real Koikake SYSTEM.INI contains no SoftPAL/PAL/NLS marker, so it must never
        // become a detection rule.
        val root = temporaryFolder.newFolder("softpal system ini")
        root.resolve("SYSTEM.INI").writeText("KOIKAKE\nNLS=gbk\nSoftPAL\n")

        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(root).engine)
    }

    @Test
    fun archiveAndScriptSrcOutsideTheirExactLocationsDoNotCount() {
        assertEquals(
            EngineType.UNKNOWN,
            EngineScanner.detectEngine(folder("softpal nested archive", "foo/archive.dat")).engine,
        )
        assertEquals(
            EngineType.UNKNOWN,
            EngineScanner.detectEngine(folder("softpal nested script", "data/Script.src")).engine,
        )
    }

    @Test
    fun anotherEnginesMarkerWinsOverSoftpalFiles() {
        val root = folder("softpal siglus", "Gameexe.dat", "Scene.pck", "data/archive.dat")

        assertNotEquals(EngineType.SOFTPAL, EngineScanner.detectEngine(root).engine)
    }

    @Test
    fun existingEngineLayoutsWinOverGenericSoftpalNames() {
        val layouts = mapOf(
            EngineType.TYRANO to listOf("index.html", "tyrano/tyrano.js"),
            EngineType.KIRIKIRI to listOf("data.xp3"),
            EngineType.ONS to listOf("0.txt"),
        )
        val softpalNames = listOf(
            "data/archive.dat", "archive.dat", "Script.src", "File.dat", "Text.dat", "Mem.dat",
            "data.pac", "dll/PAL.dll",
        )
        layouts.forEach { (engine, entries) ->
            val root = folder(engine.name, *(entries + softpalNames).toTypedArray())
            assertEquals(engine, EngineScanner.detectEngine(root).engine)
        }
    }

    // ---- SAF 与文件扫描共用的泛型识别 ----

    private class Node(val name: String, val children: List<Node>? = null) {
        val isDirectory: Boolean get() = children != null
    }

    private fun detect(tree: List<Node>) = EngineScanner.detectEngine(
        children = tree,
        nameOf = Node::name,
        isDirectory = Node::isDirectory,
        childrenOf = { it.children.orEmpty() },
    )

    @Test
    fun theGenericDetectorFindsThePacLayoutThroughSafStyleNodes() {
        val detection = detect(listOf(Node("data.pac"), Node("koikake.exe")))

        assertEquals(EngineType.SOFTPAL, detection.engine)
        assertEquals(90, detection.confidence)
        assertEquals(EngineScanner.LAUNCH_TARGET_GAME_DIR, detection.launchTarget)
    }

    @Test
    fun theGenericDetectorFindsPalDllUnderTheRootDllDirectory() {
        // dll/ 不进通用目录白名单，只能由 SoftPAL 专用分支看到；目录名与文件名大小写不敏感。
        val detection = detect(
            listOf(
                Node("data.pac"),
                Node("csv.pac"),
                Node("DLL", listOf(Node("pal.dll"))),
            ),
        )

        assertEquals(EngineType.SOFTPAL, detection.engine)
        assertEquals(90, detection.confidence)
    }

    @Test
    fun theGenericDetectorPrefersTheDataArchive() {
        val detection = detect(listOf(Node("data", listOf(Node("archive.dat")))))

        assertEquals(EngineType.SOFTPAL, detection.engine)
        assertEquals(96, detection.confidence)
    }

    @Test
    fun caseVariantsDoNotCountAsDistinctLegacyDatNames() {
        val detection = detect(listOf(Node("File.dat"), Node("FILE.DAT"), Node("Text.dat")))

        assertEquals(EngineType.UNKNOWN, detection.engine)
    }
}
