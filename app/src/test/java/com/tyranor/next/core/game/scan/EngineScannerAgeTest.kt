package com.tyranor.next.core.game.scan

import com.tyranor.next.core.engine.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.charset.Charset

class EngineScannerAgeTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun detectsRegisteredSys4IniWithCaseInsensitiveNameAndExtractsTitleAndProfile() {
        val root = temporaryFolder.newFolder()
        root.resolve("sYs4InI.bIn").writeBytes(buildSys4IniHeader("S4IC438", "創刻のアテリアル"))
        root.resolve("SYSTEM4.BIN").writeText("boot")

        val detection = EngineScanner.detectEngine(root)

        assertEquals(EngineType.AGE, detection.engine)
        assertEquals("arterial", detection.launchTarget)
        assertEquals("創刻のアテリアル", detection.titleHint)
        assertEquals("internal.age", detection.externalModuleAlias)
    }

    @Test
    fun detectsUnregisteredS4icWithCompanionPayloadAndRejectsStrayCatalogAlone() {
        val stray = temporaryFolder.newFolder("stray")
        stray.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC499", "試作ゲーム"))
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(stray).engine)

        val root = temporaryFolder.newFolder("valid_unregistered")
        root.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC499", "試作ゲーム"))
        root.resolve("DATA1.ALF").writeText("alf")
        root.resolve("index.html").writeText("<html>manual</html>")

        val detection = EngineScanner.detectEngine(root)

        assertEquals(EngineType.AGE, detection.engine)
        assertEquals(EngineScanner.LAUNCH_TARGET_GAME_DIR, detection.launchTarget)
        assertEquals("試作ゲーム", detection.titleHint)
        assertEquals("internal.age", detection.externalModuleAlias)
    }

    @Test
    fun registeredProfileStillWinsOverHtmlManualAndRuffleWrapper() {
        val root = temporaryFolder.newFolder("with_manual")
        root.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC415", "戦女神ZERO"))
        root.resolve("index.html").writeText("<html>manual</html>")
        root.resolve("op.swf").writeText("FWS")

        val detection = EngineScanner.detectEngine(root)

        assertEquals(EngineType.AGE, detection.engine)
        assertEquals("bg0", detection.launchTarget)
        assertEquals("戦女神ZERO", detection.titleHint)

        val truncated = temporaryFolder.newFolder("truncated")
        truncated.resolve("SYS4INI.BIN").writeBytes("S4IC415\u0000".toByteArray(Charsets.US_ASCII))
        truncated.resolve("DATA1.ALF").writeText("alf")
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(truncated).engine)
    }

    @Test
    fun ignoresNonS4icAndNestedSys4IniAndKeepsXsys4Distinct() {
        val invalidRoot = temporaryFolder.newFolder("invalid")
        invalidRoot.resolve("SYS4INI.BIN").writeText("NOT_S4IC_HEADER")
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(invalidRoot).engine)

        val nestedRoot = temporaryFolder.newFolder("nested")
        val dataDir = nestedRoot.resolve("data").apply { mkdir() }
        dataDir.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC415", "戦女神ZERO"))
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(nestedRoot).engine)

        val xs4Root = temporaryFolder.newFolder("xs4")
        xs4Root.resolve("System40.ini").writeText("GameName = \"Rance\"\n")
        assertEquals(EngineType.XSYS4, EngineScanner.detectEngine(xs4Root).engine)

        val coexistingXs4AndAge = temporaryFolder.newFolder("xs4_with_sys4ini")
        coexistingXs4AndAge.resolve("System40.ini").writeText("GameName = \"Rance\"\n")
        coexistingXs4AndAge.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC415", "戦女神ZERO"))
        coexistingXs4AndAge.resolve("DATA1.ALF").writeText("alf")
        assertEquals(EngineType.XSYS4, EngineScanner.detectEngine(coexistingXs4AndAge).engine)

        val coexistingKrkrAndAge = temporaryFolder.newFolder("krkr_with_sys4ini")
        coexistingKrkrAndAge.resolve("data.xp3").writeText("xp3")
        coexistingKrkrAndAge.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC415", "戦女神ZERO"))
        coexistingKrkrAndAge.resolve("DATA1.ALF").writeText("alf")
        assertEquals(EngineType.KIRIKIRI, EngineScanner.detectEngine(coexistingKrkrAndAge).engine)

        val coexistingOnsAndAge = temporaryFolder.newFolder("ons_with_sys4ini")
        coexistingOnsAndAge.resolve("0.txt").writeText("*define\n")
        coexistingOnsAndAge.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC415", "戦女神ZERO"))
        coexistingOnsAndAge.resolve("DATA1.ALF").writeText("alf")
        assertEquals(EngineType.ONS, EngineScanner.detectEngine(coexistingOnsAndAge).engine)

        val coexistingSystemNnnAndAge = temporaryFolder.newFolder("systemnnn_with_sys4ini")
        coexistingSystemNnnAndAge.resolve("spt").apply { check(mkdir()) }.resolve("sys.spt").writeText("script")
        coexistingSystemNnnAndAge.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC415", "戦女神ZERO"))
        coexistingSystemNnnAndAge.resolve("DATA1.ALF").writeText("alf")
        assertEquals(EngineType.SYSTEMNNN, EngineScanner.detectEngine(coexistingSystemNnnAndAge).engine)

        val coexistingCmvsAndAge = temporaryFolder.newFolder("cmvs_with_sys4ini")
        val cmvsPack = coexistingCmvsAndAge.resolve("data/pack").apply { check(mkdirs()) }
        cmvsPack.resolve("script.cpz").writeBytes(byteArrayOf(1, 2, 3))
        cmvsPack.resolve("start.ps3").writeBytes(byteArrayOf(0x50, 0x53, 0x32, 0x41, 0, 0, 0))
        coexistingCmvsAndAge.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC415", "戦女神ZERO"))
        coexistingCmvsAndAge.resolve("DATA1.ALF").writeText("alf")
        assertEquals(EngineType.CMVS, EngineScanner.detectEngine(coexistingCmvsAndAge).engine)

        val unregisteredWithoutAlf = temporaryFolder.newFolder("unregistered_exe_only")
        unregisteredWithoutAlf.resolve("SYS4INI.BIN").writeBytes(buildSys4IniHeader("S4IC499", "試作ゲーム"))
        unregisteredWithoutAlf.resolve("AGE.EXE").writeText("exe")
        val nestedOns = unregisteredWithoutAlf.resolve("InstalledGame").apply { mkdir() }
        nestedOns.resolve("0.txt").writeText("*define\n")
        assertEquals(EngineType.UNKNOWN, EngineScanner.detectEngine(unregisteredWithoutAlf).engine)
        assertEquals(EngineType.ONS, EngineScanner.detectEngine(nestedOns).engine)
    }

    @Test
    fun parsesHostProfilesJsonIncludingIdentitiesAndRejectsMalformedOrAmbiguous() {
        val parsed = AgeGameCatalog.parse(
            """
            {
              "schemaVersion": 1,
              "engine": "age",
              "profiles": [
                {
                  "id": "custom_game",
                  "catalogIdentities": [
                    { "catalogRevision": "S4IC490", "title": "新テスト" }
                  ]
                },
                { "id": "dup_a", "catalogIdentities": [{ "catalogRevision": "S4IC491", "title": "同じ" }] },
                { "id": "dup_b", "catalogIdentities": [{ "catalogRevision": "S4IC491", "title": "同じ" }] }
              ],
              "catalogRevisionMap": {
                "S4IC492": [{ "profileId": "map_only", "title": "マップのみ" }]
              }
            }
            """.trimIndent(),
        )

        assertTrue(parsed.containsProfile("custom_game"))
        assertTrue(parsed.containsProfile("map_only"))
        assertEquals("custom_game", parsed.match(AgeGameCatalog.CatalogHeader("S4IC490", "新テスト")))
        assertEquals("map_only", parsed.match(AgeGameCatalog.CatalogHeader("S4IC492", "マップのみ")))
        assertNull(parsed.match(AgeGameCatalog.CatalogHeader("S4IC491", "同じ")))
        assertFalse(parsed.containsProfile("dir"))
        assertTrue(AgeGameCatalog.parse("{broken").isEmpty())
    }

    private fun buildSys4IniHeader(revision: String, title: String): ByteArray {
        val bytes = ByteArray(AgeGameCatalog.HEADER_READ_BYTES)
        val revBytes = revision.padEnd(8, ' ').toByteArray(Charsets.US_ASCII)
        System.arraycopy(revBytes, 0, bytes, 0, 8)
        val cp932 = runCatching { Charset.forName("MS932") }.getOrElse { Charset.forName("Shift_JIS") }
        val titleBytes = title.toByteArray(cp932)
        System.arraycopy(titleBytes, 0, bytes, 8, minOf(titleBytes.size, 255))
        return bytes
    }
}
