package com.tyranor.next.core.game.playtime

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RuntimeModulePlaytimePersistenceDeviceTest {
    @Test
    fun strictDecoderAcceptsExactIntegerFieldsAndCrossDayRecord() {
        val record = checkNotNull(decode(document(recordJson()))).single()
        assertEquals(100L, record.durationMillis)
        assertEquals(90L, record.endedAtMillis) // Wall clock can roll back during a session.
        assertEquals(listOf(PlaytimeDay(0, 40), PlaytimeDay(1, 60)), record.days)
        assertEquals(emptyList<RuntimeModulePlaytimeRecord>(), decode(document()))
        assertNotNull(decode(document(recordJson(order = 1L, start = -100L, end = -200L))))
        val cap = 366L * 24 * 60 * 60 * 1_000
        assertNotNull(decode(document(recordJson(duration = cap, days = "[{\"epochDay\":0,\"millis\":$cap}]"))))
    }

    @Test
    fun strictDecoderRejectsMalformedConflictingAndOutOfBoundsInput() {
        val complete = document(recordJson())
        val malformed = listOf(
            complete.replace("\"version\":1", "\"version\":2"),
            complete.replace("\"version\":1", "\"version\":1.0"),
            complete.replace("\"version\":1", "\"version\":\"1\""),
            complete.replace("\"version\":1", "\"version\":1,\"version\":1"),
            complete.replace("\"version\":1", "version:1"),
            complete.replace("\"version\":1", "\"version\":1,\"gameUri\":\"file:///unrelated\""),
            complete.dropLast(1),
            complete + "{}",
            document(recordJson(id = "../bad")),
            document(recordJson(), recordJson()),
            document(recordJson(), recordJson(id = "second", start = 99)),
            document(recordJson(order = 99)),
            document(recordJson(order = 253_402_300_800_000L)),
            document(recordJson(start = -62_135_596_800_001L)),
            document(recordJson(end = 253_402_300_800_000L)),
            document(recordJson(duration = 0)),
            document(recordJson(duration = 31_622_400_001L, days = "[{\"epochDay\":0,\"millis\":31622400001}]")),
            document(recordJson(days = "[{\"epochDay\":0,\"millis\":41},{\"epochDay\":1,\"millis\":60}]")),
            document(recordJson(days = "[{\"epochDay\":0,\"millis\":40},{\"epochDay\":0,\"millis\":60}]")),
            document(recordJson(days = "[{\"epochDay\":-719163,\"millis\":100}]")),
            document(
                recordJson(duration = Long.MAX_VALUE, days = "[{\"epochDay\":0,\"millis\":9223372036854775807}]"),
                recordJson(id = "overflow"),
            ),
        )
        malformed.forEach { assertNull(it.take(300), decode(it)) }
        assertNull(decodeRuntimeModulePlaytime(complete.toByteArray() + byteArrayOf(0xFF.toByte())))
        assertNull(decodeRuntimeModulePlaytime(ByteArray(RUNTIME_MODULE_PLAYTIME_MAX_BYTES + 1)))
    }

    @Test
    fun strictDecoderAppliesRecordAndDayBudgets() {
        val tooManyRecords = (0..16_384).joinToString(prefix = "{\"version\":1,\"records\":[", postfix = "]}") {
            recordJson(id = "record-$it")
        }
        val tooManyDays = (0..32_768).joinToString(prefix = "[", postfix = "]") {
            "{\"epochDay\":$it,\"millis\":1}"
        }
        assertTrue(tooManyRecords.toByteArray().size < RUNTIME_MODULE_PLAYTIME_MAX_BYTES)
        assertNull(decode(tooManyRecords))
        assertNull(decode(document(recordJson(duration = 32_769L, days = tooManyDays))))
        assertNotNull(decode(document(recordJson())))
    }

    @Test
    fun roomAtomicallyMergesSegmentsAndRollsBackIfBindingChanges() = runBlocking {
        val database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext<Context>(), GamePlaytimeDatabase::class.java,
        ).build()
        try {
            val first = snapshots(document(recordJson()))
            assertTrue(database.importRuntimeModuleSnapshots(GAME, first) { true })
            val grown = snapshots(
                document(
                    recordJson(duration = 140L, days = "[{\"epochDay\":0,\"millis\":40},{\"epochDay\":1,\"millis\":100}]"),
                    recordJson(id = "second"),
                ),
            )
            var bindingChecks = 0
            assertFalse(database.importRuntimeModuleSnapshots(GAME, grown) { bindingChecks++ == 0 })
            assertEquals(1, database.records().readGame(GAME).size)
            assertEquals(100L, database.records().readGame(GAME).single().durationMillis)
            assertEquals(100L, database.records().observeGameWithDays(GAME).first().single().days.sumOf { it.durationMillis })

            assertTrue(database.importRuntimeModuleSnapshots(GAME, grown) { true })
            assertTrue(database.importRuntimeModuleSnapshots(GAME, first) { true })
            assertTrue(database.importRuntimeModuleSnapshots(GAME, grown) { true })
            val conflicting = snapshots(document(recordJson(id = "new"), recordJson(id = "record", session = "other")))
            assertFalse(database.importRuntimeModuleSnapshots(GAME, conflicting) { true })

            val rows = database.records().observeGameWithDays(GAME).first()
            assertEquals(2, rows.size)
            assertEquals(240L, rows.sumOf { it.record.durationMillis })
            assertEquals(240L, rows.sumOf { row -> row.days.sumOf { it.durationMillis } })
        } finally {
            database.close()
        }
    }

    private fun snapshots(json: String): List<PlaytimeRecordSnapshot> =
        runtimeModulePlaytimeSnapshots(GAME, PACKAGE, checkNotNull(decode(json)))

    private fun decode(json: String): List<RuntimeModulePlaytimeRecord>? =
        decodeRuntimeModulePlaytime(json.toByteArray(Charsets.UTF_8))

    private fun document(vararg records: String): String =
        records.joinToString(prefix = "{\"version\":1,\"records\":[", postfix = "]}")

    private fun recordJson(
        id: String = "record",
        session: String = "session",
        duration: Long = 100L,
        order: Long = 100L,
        start: Long = 100L,
        end: Long = 90L,
        days: String = "[{\"epochDay\":0,\"millis\":40},{\"epochDay\":1,\"millis\":60}]",
    ): String =
        """{"recordId":"$id","sessionId":"$session","durationMillis":$duration,"sessionOrderMillis":$order,"wallStartedAtMillis":$start,"endedAtMillis":$end,"days":$days}"""

    private companion object {
        const val GAME = "file:///game"
        const val PACKAGE = "com.tyranor.runtime.example"
    }
}
