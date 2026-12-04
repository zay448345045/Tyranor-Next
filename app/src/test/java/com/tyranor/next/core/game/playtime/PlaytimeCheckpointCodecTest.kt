package com.tyranor.next.core.game.playtime

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaytimeCheckpointCodecTest {
    private val legacy = PlaytimeRecordSnapshot("record", "session", "game://one", 180_000, 100, true, 123)

    @Test
    fun readsVersionOneWithoutDailyData() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output ->
            output.writeInt(0x54595054)
            output.writeUTF("record")
            output.writeUTF("session")
            output.writeUTF("game://one")
            output.writeLong(180_000)
            output.writeLong(100)
            output.writeBoolean(true)
            output.writeInt(123)
        }

        assertEquals(legacy, decode(bytes.toByteArray()))
    }

    @Test
    fun roundTripsVersionTwoWithDailyData() {
        val snapshot = legacy.copy(days = listOf(PlaytimeDay(20_000, 60_000), PlaytimeDay(20_001, 120_000)))
        val bytes = encode(snapshot)

        DataInputStream(ByteArrayInputStream(bytes)).use { input ->
            assertEquals(0x54595055, input.readInt())
        }
        assertEquals(snapshot, decode(bytes))
    }

    @Test
    fun roundTripsVersionTwoWithNoActiveTime() {
        val snapshot = legacy.copy(durationMillis = 0)
        assertEquals(snapshot, decode(encode(snapshot)))
    }

    @Test
    fun roundTripsVersionTwoWithoutDailyData() {
        assertEquals(legacy, decode(encode(legacy)))
    }

    @Test
    fun wallTimeExtensionPreservesTheVersionTwoPrefix() {
        val snapshot = legacy.copy(days = listOf(PlaytimeDay(20_000, 180_000)))
        val timed = snapshot.copy(wallStartedAtMillis = -100, endedAtMillis = 80_000)
        val legacyBytes = encode(snapshot)
        val timedBytes = encode(timed)

        assertEquals(legacyBytes.toList(), timedBytes.take(legacyBytes.size))
        assertEquals(timed, decode(timedBytes))
        val legacyIntent = timed.copy(wallStartedAtMillis = null)
        assertEquals(legacyIntent, decode(encode(legacyIntent)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDailyDurationsThatDoNotAddUpToTheTotal() {
        decode(encode(legacy.copy(days = listOf(PlaytimeDay(20_000, 179_999)))))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsDuplicateDates() {
        decode(encode(legacy.copy(days = listOf(PlaytimeDay(20_000, 60_000), PlaytimeDay(20_000, 120_000)))))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangeDates() {
        decode(encode(legacy.copy(days = listOf(PlaytimeDay(Long.MAX_VALUE, 180_000)))))
    }

    private fun encode(snapshot: PlaytimeRecordSnapshot): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { output -> PlaytimeCheckpointCodec.write(output, snapshot) }
        return bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray): PlaytimeRecordSnapshot =
        DataInputStream(ByteArrayInputStream(bytes)).use { PlaytimeCheckpointCodec.read(it) }
}
