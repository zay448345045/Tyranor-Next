package com.tyranor.next.core.game.notes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NotesCardOptionsTest {

    @Test
    fun optionsRoundTrip() {
        val options = NotesCardOptions(
            template = NotesCardTemplate.Custom,
            custom = NotesCardStyle(
                paper = NotesCardPaper.CoverBackdrop,
                layout = NotesCardLayout.Hero,
                lines = NotesCardLines.Grid,
                frame = NotesCardFrame.Gilt,
            ),
            accent = NotesCardAccent.Rose,
            textSize = NotesCardTextSize.Large,
            cover = false,
            lastOpened = true,
            count = true,
            creator = true,
            app = false,
            signature = "  阿七  ",
            sealText = "七 月 之 书 多",
        )
        val decoded = NotesCardOptionsCodec.decode(JSONObject(NotesCardOptionsCodec.encode(options).toString()))
        assertEquals(options.copy(signature = "阿七", sealText = "七月之书"), decoded)
        // 「模板默认」的点缀色存成空，读回来还是 null
        val plain = NotesCardOptions(template = NotesCardTemplate.Ticket)
        assertNull(NotesCardOptionsCodec.decode(JSONObject(NotesCardOptionsCodec.encode(plain).toString())).accent)
    }

    @Test
    fun missingOrUnknownValuesFallBackToDefaults() {
        val decoded = NotesCardOptionsCodec.decode(JSONObject("""{"template":"Poster","custom":{"paper":"Glass"},"accent":"Neon","seal":false}"""))
        assertEquals(NotesCardOptions(seal = false), decoded)
    }

    @Test
    fun showcaseTemplatesAreNotComposedAndUseTheirOwnAccent() {
        for (t in listOf(NotesCardTemplate.Dialogue, NotesCardTemplate.Frost, NotesCardTemplate.Ticket, NotesCardTemplate.Column, NotesCardTemplate.Vertical)) {
            assertFalse(t.composable)
            assertNull(NotesCardOptions(template = t).style)
        }
        assertEquals(NotesCardAccent.Cover, NotesCardOptions(template = NotesCardTemplate.Dialogue).resolvedAccent)
        assertEquals(NotesCardAccent.Gold, NotesCardOptions(template = NotesCardTemplate.Night).resolvedAccent)
        assertEquals(NotesCardAccent.Indigo, NotesCardOptions(template = NotesCardTemplate.Night, accent = NotesCardAccent.Indigo).resolvedAccent)
    }

    @Test
    fun composedPresetsAreFixedAndCustomUsesTheSavedStyle() {
        val custom = NotesCardStyle(paper = NotesCardPaper.Sakura, lines = NotesCardLines.Grid)
        assertEquals(custom, NotesCardOptions(template = NotesCardTemplate.Custom, custom = custom).style)
        assertEquals(NotesCardLines.Grid, NotesCardOptions(template = NotesCardTemplate.Manuscript).style?.lines)
        assertTrue(NotesCardTemplate.Ivory.composable)
    }

    @Test
    fun changingOnePartTurnsTheCurrentPresetIntoCustom() {
        val night = NotesCardOptions(template = NotesCardTemplate.Night)
        val changed = night.customize { it.copy(frame = NotesCardFrame.Hairline) }
        assertEquals(NotesCardTemplate.Custom, changed.template)
        assertEquals(NotesCardAccent.Gold, changed.resolvedAccent)
        assertEquals(NotesCardTemplate.Night.composedStyle(NotesCardStyle())!!.copy(frame = NotesCardFrame.Hairline), changed.style)
        // 成品版式上改部件不动
        val ticket = NotesCardOptions(template = NotesCardTemplate.Ticket)
        assertSame(ticket, ticket.customize { it.copy(frame = NotesCardFrame.Gilt) })
    }

    @Test
    fun signatureAndSealAreTrimmedAndCapped() {
        val o = NotesCardOptions(signature = " " + "x".repeat(40) + " ", sealText = " a b c d e ")
        assertEquals(NotesCardOptions.MAX_SIGNATURE, o.signatureText.length)
        assertEquals("abcd", o.sealCharacters)
    }

    @Test
    fun signatureAndSealKeepSupplementaryCharactersAtTheLimit() {
        val name = "甲".repeat(23) + "𠮷"
        val seal = "甲乙丙𠮷"
        val options = NotesCardOptions(signature = name + "丁", sealText = " $seal 丁")
        val decoded = NotesCardOptionsCodec.decode(NotesCardOptionsCodec.encode(options))
        assertEquals(name, decoded.signatureText)
        assertEquals(seal, decoded.sealCharacters)
        val legacy = NotesCardOptionsCodec.decode(JSONObject().put("signature", name + "丁").put("seal_text", seal + "丁"))
        assertEquals(name, legacy.signatureText)
        assertEquals(seal, legacy.sealCharacters)
    }

    @Test
    fun fileNamesAreSafe() {
        assertEquals("书笺_A_B_C", safeFileName("书笺_A/B:C"))
        assertEquals("notes", safeFileName("  ..  "))
        assertEquals(40, safeFileName("x".repeat(80)).length)
    }
}
