package com.tyranor.next.core.engine.runtime

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeModuleCapabilitiesTest {

    @Test
    fun settingsAndSavesParseAlongsideScan() {
        val manifest = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"scan":{"markers":["game.dat"]},"settings":{"version":1,"items":[
                {"key":"vsync","type":"boolean","title":"VSync","default":true},
                {"key":"quality","type":"enum","title":"Quality","default":"auto","options":[
                  {"value":"auto","title":"Auto"},{"value":"high","title":"High"}]},
                {"key":"name","type":"text","title":"Name","default":"","maxLength":32},
                {"key":"fps","type":"integer","title":"FPS","default":60,"min":30,"max":120}
            ]},"saves":{"version":1,"directory":"data/save"}}""",
        ))
        assertEquals(1, manifest.settings?.version)
        assertEquals(4, manifest.settings?.items?.size)
        assertEquals("data/save", manifest.saves?.directory)
        assertEquals(listOf("game.dat"), manifest.scan?.markers)
    }

    @Test
    fun cardsAndIntegerPathSettingTypesEncodeAsFlatV1Values() {
        val spec = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[
                {"key":"display","type":"card","title":"Display","description":"Rendering","items":[
                  {"key":"scale","type":"integer","title":"Scale","default":100,"min":0,"max":200},
                  {"key":"config","type":"file","title":"Config","default":""},
                  {"key":"assets","type":"folder","title":"Assets","default":""}
                ]},
                {"key":"fps","type":"integer","title":"FPS","default":60,"min":30,"max":120}
            ]}}""",
        )?.settings)

        assertEquals(4, spec.items.size)
        assertEquals(2, spec.entries.size)
        assertTrue(spec.entries.first() is RuntimeModuleSettingsEntry.Card)
        assertEquals(
            listOf(
                RuntimeModuleSettingItemSpec.Type.INTEGER,
                RuntimeModuleSettingItemSpec.Type.FILE,
                RuntimeModuleSettingItemSpec.Type.FOLDER,
                RuntimeModuleSettingItemSpec.Type.INTEGER,
            ),
            spec.items.map { it.type },
        )

        val effective = spec.resolve(
            JSONObject()
                .put("scale", 150)
                .put("config", "/storage/emulated/0/game/config.ini")
                .put("assets", "/storage/emulated/0/game/assets")
                .put("fps", 90),
        )
        val payload = JSONObject(requireNotNull(spec.encode(effective)))
        val values = payload.getJSONObject("values")

        assertEquals(1, payload.getInt("version"))
        assertEquals(4, values.length())
        assertEquals(150, values.getInt("scale"))
        assertEquals("/storage/emulated/0/game/config.ini", values.getString("config"))
        assertEquals("/storage/emulated/0/game/assets", values.getString("assets"))
        assertEquals(90, values.getInt("fps"))
        assertFalse(values.has("display"))
    }

    @Test
    fun integerAndPathValuesEnforceDeclaredConstraints() {
        val spec = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[
                {"key":"scale","type":"integer","title":"Scale","default":1,"min":0,"max":2},
                {"key":"config","type":"file","title":"Config","default":""},
                {"key":"assets","type":"folder","title":"Assets","default":""}
            ]}}""",
        )?.settings)
        val scale = spec.items.first { it.key == "scale" }
        val file = spec.items.first { it.key == "config" }
        val folder = spec.items.first { it.key == "assets" }

        assertTrue(RuntimeModuleSettingsParser.isValidValue(scale, 2))
        assertFalse(RuntimeModuleSettingsParser.isValidValue(scale, 3))
        assertFalse(RuntimeModuleSettingsParser.isValidValue(scale, 1.5))
        assertTrue(RuntimeModuleSettingsParser.isValidValue(file, "/storage/emulated/0/game.ini"))
        assertFalse(RuntimeModuleSettingsParser.isValidValue(file, "content://provider/document/1"))
        assertFalse(RuntimeModuleSettingsParser.isValidValue(file, "/storage/emulated/0/../private.ini"))
        assertTrue(RuntimeModuleSettingsParser.isValidValue(folder, "/storage/emulated/0/assets"))
        assertFalse(RuntimeModuleSettingsParser.isValidValue(folder, "relative/assets"))
    }

    @Test
    fun fractionalIntegerAndInvalidPathDeclarationsAreRejected() {
        assertNull(RuntimeModuleSettingsParser.parseItem(JSONObject(
            """{"key":"scale","type":"integer","title":"Scale","default":1.5,"min":0,"max":2}""",
        )))
        assertNull(RuntimeModuleSettingsParser.parseItem(JSONObject(
            """{"key":"config","type":"file","title":"Config","default":"content://provider/document/1"}""",
        )))
        assertNull(RuntimeModuleSettingsParser.parseItem(JSONObject(
            """{"key":"assets","type":"folder","title":"Assets","default":"/storage/emulated/0/../private"}""",
        )))
    }

    @Test
    fun emptyAndNestedCardsAreDroppedAndDescriptorCapsAreEnforced() {
        val cards = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[
                {"key":"empty","type":"card","title":"Empty","items":[]},
                {"key":"nested","type":"card","title":"Nested","items":[
                  {"key":"inner","type":"card","title":"Inner","items":[
                    {"key":"hidden","type":"boolean","title":"Hidden","default":true}]}
                ]},
                {"key":"valid","type":"boolean","title":"Valid","default":true}
            ]}}""",
        )?.settings)
        assertEquals(listOf("valid"), cards.items.map { it.key })
        assertEquals(1, cards.entries.size)

        val manyCards = (0 until 17).joinToString(",") { index ->
            """{"key":"card$index","type":"card","title":"Card $index","items":[{"key":"item$index","type":"boolean","title":"Item","default":false}]}"""
        }
        val cappedCards = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[$manyCards]}}""",
        )?.settings)
        assertEquals(16, cappedCards.entries.size)
        assertEquals(16, cappedCards.items.size)

        val manyItems = (0 until 40).joinToString(",") { index ->
            """{"key":"item$index","type":"boolean","title":"Item","default":false}"""
        }
        val cappedItems = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[$manyItems]}}""",
        )?.settings)
        assertEquals(32, cappedItems.items.size)
    }

    @Test
    fun aCardThatDoesNotFitTheItemBudgetIsDroppedAsAWhole() {
        val flat = (0 until 31).joinToString(",") { index ->
            """{"key":"item$index","type":"boolean","title":"Item","default":false}"""
        }
        fun card(childCount: Int) = (0 until childCount).joinToString(",") { index ->
            """{"key":"group$index","type":"boolean","title":"Group item","default":false}"""
        }

        val overflow = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[$flat,{"key":"group","type":"card","title":"Group","items":[${card(2)}]}]}}""",
        )?.settings)
        assertEquals(31, overflow.items.size)
        assertTrue(overflow.entries.none { it is RuntimeModuleSettingsEntry.Card })

        val exactFit = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[$flat,{"key":"group","type":"card","title":"Group","items":[${card(1)}]}]}}""",
        )?.settings)
        assertEquals(32, exactFit.items.size)
        assertTrue(exactFit.entries.last() is RuntimeModuleSettingsEntry.Card)
    }

    @Test
    fun pathLengthBoundariesAreValidated() {
        val shortPath = requireNotNull(RuntimeModuleSettingsParser.parseItem(JSONObject(
            """{"key":"config","type":"file","title":"Config","default":"","maxLength":4}""",
        )))
        assertTrue(RuntimeModuleSettingsParser.isValidValue(shortPath, "/abc"))
        assertFalse(RuntimeModuleSettingsParser.isValidValue(shortPath, "/abcd"))
    }

    @Test
    fun pathLengthBoundariesRejectZeroAndAboveMaximum() {
        assertNull(RuntimeModuleSettingsParser.parseItem(JSONObject(
            """{"key":"path","type":"file","title":"Path","default":"","maxLength":0}""",
        )))
        val maximum = requireNotNull(RuntimeModuleSettingsParser.parseItem(JSONObject(
            """{"key":"path","type":"file","title":"Path","default":"","maxLength":4096}""",
        )))
        assertTrue(RuntimeModuleSettingsParser.isValidValue(maximum, "/" + "a".repeat(4095)))
        assertFalse(RuntimeModuleSettingsParser.isValidValue(maximum, "/" + "a".repeat(4096)))
        assertNull(RuntimeModuleSettingsParser.parseItem(JSONObject(
            """{"key":"path","type":"file","title":"Path","default":"","maxLength":4097}""",
        )))
    }

    @Test
    fun cardDropsConflictingAndInvalidChildrenButKeepsValidChildren() {
        val spec = requireNotNull(RuntimeModuleSettingsParser.parseDetailed(JSONObject(
            """{"version":1,"items":[
                {"key":"shared","type":"boolean","title":"Flat","default":false},
                {"key":"group","type":"card","title":"Group","items":[
                    {"key":"shared","type":"boolean","title":"Conflicts with flat","default":true},
                    {"key":"child","type":"boolean","title":"First child","default":false},
                    {"key":"child","type":"boolean","title":"Duplicate child","default":true},
                    {"key":"bad","type":"integer","title":"Invalid child","default":1}
                ]}
            ]}""",
        )).first)

        assertEquals(listOf("shared", "child"), spec.items.map { it.key })
        val card = spec.entries.single { it is RuntimeModuleSettingsEntry.Card } as RuntimeModuleSettingsEntry.Card
        assertEquals(listOf("First child"), card.spec.items.map { it.title })
    }

    @Test
    fun invalidCapabilitiesFailIndependently() {
        val manifest = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"scan":{"markers":["game.dat"]},"settings":{"version":7,"items":[]},
                "saves":{"version":1,"directory":"../outside"}}""",
        ))
        assertNull(manifest.settings)
        assertNull(manifest.saves)
        assertEquals(listOf("game.dat"), manifest.scan?.markers)
        assertTrue(manifest.settingsDiagnostic!!.contains("version"))
        assertTrue(manifest.savesDiagnostic!!.contains("directory"))
    }

    @Test
    fun badItemsAreDroppedAndFirstDuplicateKeyWins() {
        val manifest = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[
                {"key":"bad-key","type":"boolean","title":"Bad","default":true},
                {"key":"flag","type":"boolean","title":"First","default":false},
                {"key":"flag","type":"boolean","title":"Second","default":true},
                {"key":"fraction","type":"integer","title":"Fraction","default":1.2,"min":0,"max":2}
            ]}}""",
        ))
        assertEquals(1, manifest.settings?.items?.size)
        assertEquals("First", manifest.settings?.items?.single()?.title)
    }

    @Test
    fun resolutionPreservesFalseZeroAndEmptyStringAndFallsBackOnInvalid() {
        val spec = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[
                {"key":"flag","type":"boolean","title":"Flag","default":true},
                {"key":"count","type":"integer","title":"Count","default":4,"min":0,"max":10},
                {"key":"text","type":"text","title":"Text","default":"default","maxLength":10}
            ]}}""",
        )?.settings)
        val effective = spec.resolve(JSONObject().put("flag", false).put("count", 0).put("text", ""))
        assertEquals(false, effective.values["flag"])
        assertEquals(0, effective.values["count"])
        assertEquals("", effective.values["text"])
        assertTrue(effective.invalidOverrideKeys.isEmpty())
        assertTrue(spec.encode(effective)!!.toByteArray(Charsets.UTF_8).size <= RuntimeModuleSettingsParser.MAX_PAYLOAD_BYTES)

        val invalid = spec.resolve(JSONObject().put("count", 99).put("unknown", true))
        assertEquals(4, invalid.values["count"])
        assertEquals(setOf("count"), invalid.invalidOverrideKeys)
        assertFalse(invalid.values.containsKey("unknown"))
    }

    @Test
    fun saveDirectoryRejectsTraversalAndAcceptsNestedRelativeDirectory() {
        listOf("", ".", "..", "a/../b", "/save", "C:/save", "content://provider", "a\\\\b", "a//b", "a/")
            .forEach { path -> assertNull(RuntimeModuleManifestParser.parse("""{"saves":{"version":1,"directory":"$path"}}""")?.saves) }
        assertEquals("save/slot1", RuntimeModuleManifestParser.parse("""{"saves":{"version":1,"directory":"save/slot1"}}""")?.saves?.directory)
    }

    @Test
    fun settingsFingerprintTracksNormalizedDeclaration() {
        fun spec(default: Boolean) = RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[{"key":"flag","type":"boolean","title":"Flag","default":$default}]}}""",
        )!!.settings!!
        // Recompute this golden value if org.json changes its canonical JSONObject serialization.
        // It also anchors compatibility with the original flat v1 parser.
        assertEquals("aa606c11cacc0ea7522e29fdd4b43a4a19ea37306e2359d3db4e2e2195d58c10", spec(false).fingerprint)
        assertTrue(spec(false).fingerprint != spec(true).fingerprint)
    }

    @Test
    fun settingsFingerprintIgnoresJsonObjectKeyOrder() {
        val original = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[{"key":"flag","type":"boolean","title":"Flag","default":false}]}}""",
        )?.settings)
        val reordered = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"items":[{"default":false,"title":"Flag","type":"boolean","key":"flag"}],"version":1}}""",
        )?.settings)

        assertEquals(original.fingerprint, reordered.fingerprint)
    }

    @Test
    fun pathsAndCardLayoutContributeToTheSettingsFingerprint() {
        fun fingerprint(item: String): String = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[$item]}}""",
        )?.settings).fingerprint

        val path = """{"key":"data","type":"file","title":"Data","default":"","maxLength":128}"""
        val card = """{"key":"group","type":"card","title":"Group","items":[$path]}"""
        assertNotEquals(fingerprint(path), fingerprint(path.replace("file", "folder")))
        assertNotEquals(fingerprint(path), fingerprint(path.replace("128", "256")))
        assertNotEquals(fingerprint(path), fingerprint(card))
        assertNotEquals(fingerprint(card), fingerprint(card.replace("Group", "Resources")))
    }

    @Test
    fun aggregateBudgetClosesOnlySettingsCapability() {
        val items = (0 until 32).joinToString(",") { index ->
            """{"key":"text$index","type":"text","title":"Text","default":"","maxLength":1024}"""
        }
        val manifest = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"scan":{"markers":["game.dat"]},"settings":{"version":1,"items":[$items]},
                "saves":{"version":1,"directory":"save"}}""",
        ))
        assertNull(manifest.settings)
        assertTrue(manifest.settingsDiagnostic!!.contains("48 KiB"))
        assertEquals(listOf("game.dat"), manifest.scan?.markers)
        assertEquals("save", manifest.saves?.directory)
    }

    @Test
    fun flatTextKeepsTheV1PayloadBudget() {
        fun spec(count: Int): RuntimeModuleSettingsSpec? {
            val items = (0 until count).joinToString(",") { index ->
                """{"key":"text$index","type":"text","title":"Text","default":"","maxLength":1024}"""
            }
            return RuntimeModuleManifestParser.parse("""{"settings":{"version":1,"items":[$items]}}""")?.settings
        }

        assertEquals(7, spec(7)?.items?.size)
        assertNull(spec(8))
    }

    @Test
    fun pathBudgetAcceptsFifteenDefaultLengthItemsAndRejectsSixteen() {
        fun manifest(itemCount: Int): RuntimeModuleManifest = requireNotNull(RuntimeModuleManifestParser.parse(
            """{"settings":{"version":1,"items":[${(0 until itemCount).joinToString(",") { index ->
                """{"key":"f${index.toString().padStart(4, '0')}","type":"file","title":"Path","default":"","maxLength":1024}"""
            }}]}}""",
        ))

        val fifteen = manifest(15)
        assertEquals(15, fifteen.settings?.items?.size)
        val fifteenSpec = requireNotNull(fifteen.settings)
        val path = "/" + "界".repeat(1023)
        val values = JSONObject().also { json ->
            fifteenSpec.items.forEach { json.put(it.key, path) }
        }
        val payload = requireNotNull(fifteenSpec.encode(fifteenSpec.resolve(values)))
        assertTrue(payload.toByteArray(Charsets.UTF_8).size <= RuntimeModuleSettingsParser.MAX_PAYLOAD_BYTES)

        val sixteen = manifest(16)
        assertNull(sixteen.settings)
        assertTrue(sixteen.settingsDiagnostic!!.contains("48 KiB"))
    }
}
