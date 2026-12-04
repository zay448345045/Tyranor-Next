package com.tyranor.next.core.game.playtime

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuntimeModulePlaytimeReaderTest {
    @Test
    fun boundedReadAcceptsTheLimitAndRejectsTheNextByte() {
        val limit = RUNTIME_MODULE_PLAYTIME_MAX_BYTES
        ByteArrayInputStream(ByteArray(limit)).use { input ->
            assertEquals(limit, RuntimeModulePlaytimeReader.readCapped(input) {}?.size)
        }
        ByteArrayInputStream(ByteArray(limit + 2)).use { input ->
            assertNull(RuntimeModulePlaytimeReader.readCapped(input) {})
            assertEquals(1, input.available())
        }
    }
}
