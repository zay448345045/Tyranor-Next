package com.tyranor.next.core.game.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GameNotesCodecTest {
    private val uri = "content://tree/primary%3AGames/FLOWERS"

    @Test
    fun roundTripsTextTimeAndReachedEndings() {
        val notes = GameNotes(
            text = "第一周目：苏芳线。\n千鸟的选项要选「不」。",
            updatedAt = 1_795_000_000_000L,
            reachedEndings = mapOf("4" to setOf("e3", "e1")),
        )
        val decoded = GameNotesCodec.decode(GameNotesCodec.encode(notes, uri), uri)
        assertEquals(notes, decoded)
    }

    @Test
    fun fileOfAnotherGameIsIgnored() {
        val json = GameNotesCodec.encode(GameNotes(text = "x"), uri)
        assertNull(GameNotesCodec.decode(json, "content://tree/other"))
    }

    @Test
    fun toggleAddsRemovesAndDropsEmptyWalkthroughs() {
        val once = toggledEndings(emptyMap(), "4", "e1")
        assertEquals(mapOf("4" to setOf("e1")), once)
        val twice = toggledEndings(once, "4", "e2")
        assertEquals(setOf("e1", "e2"), twice["4"])
        val back = toggledEndings(toggledEndings(twice, "4", "e1"), "4", "e2")
        assertTrue(back.isEmpty())
    }

    @Test
    fun coldEditsAreAppliedInOrderBeforePublishingLoadedNotes() {
        val state = GameNotesState()
        assertTrue(state.update { it.copy(text = "first") })
        assertFalse(state.update { it.copy(reachedEndings = toggledEndings(it.reachedEndings, "4", "new")) })
        assertFalse(state.update { it.copy(text = "latest") })
        assertNull(state.notes.value)

        state.initialize(GameNotes(text = "disk", reachedEndings = mapOf("4" to setOf("existing"))))
        assertEquals(GameNotes(text = "latest", reachedEndings = mapOf("4" to setOf("existing", "new"))), state.notes.value)

        assertTrue(state.update { it.copy(text = "warm edit") })
        assertEquals("warm edit", state.notes.value?.text)
    }
}
