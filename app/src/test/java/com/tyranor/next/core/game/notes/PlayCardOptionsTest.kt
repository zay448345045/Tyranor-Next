package com.tyranor.next.core.game.notes

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 游玩数据分享图的选项：存取往返、缺键用默认、认不出的模板回落、点缀色「模板默认」。 */
class PlayCardOptionsTest {

    @Test
    fun optionsRoundTrip() {
        val options = PlayCardOptions(
            template = PlayCardTemplate.Orbit,
            accent = NotesCardAccent.Indigo,
            cover = false,
            original = false,
            heatmap = false,
            hours = false,
            details = false,
        )
        assertEquals(options, PlayCardOptionsCodec.decode(JSONObject(PlayCardOptionsCodec.encode(options).toString())))
    }

    @Test
    fun missingOrUnknownKeysFallBackToDefaults() {
        val decoded = PlayCardOptionsCodec.decode(JSONObject("""{"template":"Poster","accent":"Neon","months":false}"""))
        assertEquals(PlayCardOptions(months = false), decoded)
        assertNull(decoded.accent)
        assertEquals(PlayCardTemplate.Dossier.defaultAccent, decoded.resolvedAccent)
        assertEquals(NotesCardAccent.Cover, PlayCardOptions(template = PlayCardTemplate.SaveSlot).resolvedAccent)
    }
}
