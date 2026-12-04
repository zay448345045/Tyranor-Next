package com.tyranor.next.core.game.playtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RuntimeModulePlaytimeImportTest {
    @Test
    fun namespaceIsStableAndSeparatesGamesAndModulePackages() {
        val record = record()
        val first = snapshots(record).single()
        val anotherGame = runtimeModulePlaytimeSnapshots("file:///other", PACKAGE, listOf(record)).single()
        val anotherModule = runtimeModulePlaytimeSnapshots(GAME, "com.tyranor.runtime.other", listOf(record)).single()

        assertEquals(first, snapshots(record).single())
        assertEquals(GAME, first.gameUri)
        assertNotEquals(first.recordId, anotherGame.recordId)
        assertNotEquals(first.sessionId, anotherGame.sessionId)
        assertNotEquals(first.recordId, anotherModule.recordId)
        assertNotEquals(first.sessionId, anotherModule.sessionId)
    }

    @Test
    fun duplicateAndOldCheckpointsSkipButCumulativeGrowthAdvances() {
        val published = record(days = listOf(PlaytimeDay(0, 40), PlaytimeDay(1, 60)))
        val remaining = record(days = listOf(PlaytimeDay(0, 20)))
        val grown = record(days = listOf(PlaytimeDay(0, 40), PlaytimeDay(1, 100)), endedAt = 100L)
        val original = snapshots(published).single()
        val existing = mapOf(original.recordId to original.toRecordEntity())
        val days = mapOf(original.recordId to mapOf(0L to 40L, 1L to 60L))

        val oldAndDuplicate = listOf(remaining, published.copy(endedAtMillis = 600L))
        for (record in oldAndDuplicate) {
            assertEquals(emptyList<PlaytimeRecordSnapshot>(), planRuntimeModulePlaytimeImport(existing, days, snapshots(record)))
        }
        assertEquals(snapshots(grown), planRuntimeModulePlaytimeImport(existing, days, snapshots(grown)))
    }

    @Test
    fun rejectsConflictingIdentityAndNonMonotonicDailyData() {
        val original = snapshots(record(days = listOf(PlaytimeDay(0, 40), PlaytimeDay(1, 60)))).single()
        val existing = mapOf(original.recordId to original.toRecordEntity())
        val days = mapOf(original.recordId to mapOf(0L to 40L, 1L to 60L))
        val conflicts = listOf(
            record(session = "other-session"),
            record(id = "new-segment").copy(wallStartedAtMillis = 110L),
            record(days = listOf(PlaytimeDay(0, 40), PlaytimeDay(1, 60))).copy(sessionOrderMillis = 600L),
            record(days = listOf(PlaytimeDay(0, 50), PlaytimeDay(1, 50))),
            record(days = listOf(PlaytimeDay(1, 110))),
        )

        for (conflict in conflicts) {
            val incoming = snapshots(record(id = "valid"), conflict)
            assertNull(planRuntimeModulePlaytimeImport(existing, days, incoming))
        }
    }

    @Test
    fun aggregateChecksGrowthAgainstAlreadyStoredRecordsFromOtherSources() {
        val original = snapshots(record(days = listOf(PlaytimeDay(0, Long.MAX_VALUE - 2)))).single()
        val existing = mapOf(original.recordId to original.toRecordEntity())
        val fits = runtimeModulePlaytimeSnapshots(GAME, "com.tyranor.runtime.other", listOf(record(days = listOf(PlaytimeDay(1, 2)))))
        val overflows = runtimeModulePlaytimeSnapshots(GAME, "com.tyranor.runtime.other", listOf(record(days = listOf(PlaytimeDay(1, 3)))))

        assertEquals(fits, planRuntimeModulePlaytimeImport(existing, emptyMap(), fits))
        assertNull(planRuntimeModulePlaytimeImport(existing, emptyMap(), overflows))
    }

    private fun snapshots(vararg records: RuntimeModulePlaytimeRecord): List<PlaytimeRecordSnapshot> =
        runtimeModulePlaytimeSnapshots(GAME, PACKAGE, records.toList())

    private fun record(
        id: String = "record",
        session: String = "session",
        days: List<PlaytimeDay> = listOf(PlaytimeDay(0, 100)),
        endedAt: Long = 200L,
    ) = RuntimeModulePlaytimeRecord(
        id, session, days.sumOf { it.millis }, 100L, 100L, endedAt, days,
    )

    private companion object {
        const val GAME = "file:///game"
        const val PACKAGE = "com.tyranor.runtime.example"
    }
}
