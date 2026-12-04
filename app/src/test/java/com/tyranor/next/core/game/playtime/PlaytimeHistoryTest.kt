package com.tyranor.next.core.game.playtime

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaytimeHistoryTest {
    private val shanghai = ZoneId.of("Asia/Shanghai")
    private val firstDay = LocalDate.parse("2025-01-01").toEpochDay()

    @Test
    fun intervalSplitsAtLocalMidnight() {
        assertEquals(
            listOf(PlaytimeDay(firstDay, 120_000), PlaytimeDay(firstDay + 1, 60_000)),
            splitPlaytimeByDay(instant("2025-01-01T16:01:00Z"), 180_000, shanghai),
        )
        assertEquals(
            listOf(PlaytimeDay(firstDay, 60_000)),
            splitPlaytimeByDay(instant("2025-01-01T16:00:00Z"), 60_000, shanghai),
        )
    }

    @Test
    fun intervalCanSpanSeveralDays() {
        assertEquals(
            listOf(
                PlaytimeDay(firstDay, 60_000),
                PlaytimeDay(firstDay + 1, 86_400_000),
                PlaytimeDay(firstDay + 2, 86_400_000),
                PlaytimeDay(firstDay + 3, 120_000),
            ),
            splitPlaytimeByDay(instant("2025-01-03T16:02:00Z"), 172_980_000, shanghai),
        )
    }

    @Test
    fun localDayUsesActualLengthAcrossDaylightSavingChange() {
        val zone = ZoneId.of("America/New_York")
        val day = LocalDate.parse("2025-03-09").toEpochDay()
        assertEquals(
            listOf(PlaytimeDay(day, 82_800_000)),
            splitPlaytimeByDay(instant("2025-03-10T04:00:00Z"), 82_800_000, zone),
        )
    }

    @Test
    fun wallClockRollbackCanAssignTimeToAnEarlierDate() {
        val later = splitPlaytimeByDay(instant("2025-01-01T16:02:00Z"), 60_000, shanghai)
        val earlier = splitPlaytimeByDay(instant("2025-01-01T15:59:00Z"), 60_000, shanghai)

        assertEquals(listOf(PlaytimeDay(firstDay + 1, 60_000)), later)
        assertEquals(listOf(PlaytimeDay(firstDay, 60_000)), earlier)
    }

    @Test
    fun nonPositiveDurationDoesNotAssignAnyTime() {
        assertEquals(emptyList<PlaytimeDay>(), splitPlaytimeByDay(0, 0, shanghai))
        assertEquals(emptyList<PlaytimeDay>(), splitPlaytimeByDay(0, -1, shanghai))
    }

    @Test
    fun replayKeepsMaximumForEachRecordAndDay() {
        val older = record("one", "session", 120, 100, PlaytimeDay(firstDay, 120))
        val newer = record(
            "one", "session", 300, 100, PlaytimeDay(firstDay, 180), PlaytimeDay(firstDay + 1, 120),
        )

        assertEquals(listOf(newer), PlaytimeRecordLogic.merge(listOf(newer, older, newer)))
        assertEquals(listOf(newer), PlaytimeRecordLogic.merge(listOf(older, newer, older)))
    }

    @Test
    fun historyCombinesSegmentsAndAssignsLegacyRecordsToTheirLocalStartDay() {
        val firstStart = instant("2025-01-01T15:58:00Z")
        val lastStart = instant("2025-01-02T16:00:00Z")
        val records = listOf(
            record("last", "second", 180_000, lastStart, PlaytimeDay(firstDay + 2, 180_000)),
            record("legacy", "first", 120_000, firstStart),
            record("segment", "first", 60_000, firstStart + 1, PlaytimeDay(firstDay + 1, 60_000)),
            record("same-day", "first", 60_000, firstStart, PlaytimeDay(firstDay, 60_000)),
            record("zero", "zero", 0, firstStart),
            record("other", "other", 120_000, firstStart).copy(gameUri = "game://other"),
        )

        val history = PlaytimeRecordLogic.historyFor("game://one", records, shanghai)

        assertEquals(
            listOf(
                PlaytimeDay(firstDay, 180_000),
                PlaytimeDay(firstDay + 1, 60_000),
                PlaytimeDay(firstDay + 2, 180_000),
            ),
            history.days,
        )
        assertEquals(
            listOf(
                PlaytimeSession("first", firstStart, 240_000),
                PlaytimeSession("zero", firstStart, 0),
                PlaytimeSession("second", lastStart, 180_000),
            ),
            history.sessions,
        )
        assertEquals(420_000L, history.totalMillis)
        assertEquals(history.days.sumOf(PlaytimeDay::millis), history.totalMillis)
        assertEquals(PlaytimeRecordLogic.statsFor("game://one", records).totalMillis, history.totalMillis)
        assertEquals(firstStart, history.firstPlayedAt)
        assertEquals(lastStart + 180_000, history.lastPlayedAt)
    }

    @Test
    fun wallClockRollbackChangesCalendarTimeWithoutChangingSessionOrder() {
        val firstLaunch = instant("2025-01-02T12:00:00Z")
        val secondLaunch = instant("2025-01-01T10:00:00Z")
        val records = listOf(
            record("first", "first", 60_000, firstLaunch).copy(
                wallStartedAtMillis = firstLaunch,
                endedAtMillis = firstLaunch + 60_000,
            ),
            record("second", "second", 120_000, firstLaunch + 1).copy(
                wallStartedAtMillis = secondLaunch,
                endedAtMillis = secondLaunch + 120_000,
            ),
        )

        val history = PlaytimeRecordLogic.historyFor("game://one", records, shanghai)

        assertEquals(
            listOf(PlaytimeSession("first", firstLaunch, 60_000), PlaytimeSession("second", secondLaunch, 120_000)),
            history.sessions,
        )
        assertEquals(secondLaunch, history.firstPlayedAt)
        assertEquals(firstLaunch + 60_000, history.lastPlayedAt)
        assertEquals(listOf(PlaytimeDay(firstDay, 120_000), PlaytimeDay(firstDay + 1, 60_000)), history.days)
        assertEquals(120_000L, PlaytimeRecordLogic.statsFor("game://one", records).lastSessionMillis)
        val hours = PlaytimeSummary.hourSpread(history.sessions, shanghai)
        assertEquals(120_000L, hours[18])
        assertEquals(60_000L, hours[20])
    }

    @Test
    fun lastPlayedAtUsesResumedSegmentEndAndKeepsOnlyActiveTime() {
        val start = instant("2025-01-01T12:00:00Z")
        val resumedEnd = instant("2025-01-02T12:10:00Z")
        val records = listOf(
            record("first", "session", 600_000, start, PlaytimeDay(firstDay, 600_000)).copy(
                wallStartedAtMillis = start,
                endedAtMillis = start + 600_000,
            ),
            record("resumed", "session", 600_000, start, PlaytimeDay(firstDay + 1, 600_000)).copy(
                wallStartedAtMillis = start,
                endedAtMillis = resumedEnd,
            ),
        )

        val history = PlaytimeRecordLogic.historyFor("game://one", records, shanghai)

        assertEquals(listOf(PlaytimeSession("session", start, 1_200_000)), history.sessions)
        assertEquals(resumedEnd, history.lastPlayedAt)
        assertEquals(1_200_000L, history.totalMillis)
        assertDaysMatchTotal(history)
    }

    @Test
    fun legacySegmentsRetainTheirEstimatedSessionEnd() {
        val start = instant("2025-01-01T12:00:00Z")
        val records = listOf(
            record("first", "session", 600_000, start),
            record("resumed", "session", 600_000, start),
        )

        val history = PlaytimeRecordLogic.historyFor("game://one", records, shanghai)

        assertEquals(start + 1_200_000, history.lastPlayedAt)
    }

    @Test
    fun closingCheckpointCanEndEarlierThanAnOlderSampleAfterClockRollback() {
        val checkpoint = record("one", "session", 60_000, 100_000).copy(
            wallStartedAtMillis = 100_000,
            endedAtMillis = 160_000,
        )
        val closed = checkpoint.copy(closed = true, endedAtMillis = 110_000)

        assertEquals(listOf(closed), PlaytimeRecordLogic.merge(listOf(closed, checkpoint)))
        assertEquals(listOf(closed), PlaytimeRecordLogic.merge(listOf(checkpoint, closed)))
    }

    @Test
    fun legacyRecordCrossingMidnightIsSplitFromItsStart() {
        // 上海 23:30 开始，连续 90 分钟：当天 30 分钟、次日 60 分钟
        val start = instant("2025-01-01T15:30:00Z")
        val history = PlaytimeRecordLogic.historyFor(
            "game://one", listOf(record("legacy", "s", 5_400_000, start)), shanghai,
        )

        assertEquals(listOf(PlaytimeDay(firstDay, 1_800_000), PlaytimeDay(firstDay + 1, 3_600_000)), history.days)
        assertDaysMatchTotal(history)
    }

    @Test
    fun legacyRecordCrossingMonthEndIsSplitAcrossMonths() {
        val jan31 = LocalDate.parse("2025-01-31").toEpochDay()
        val start = instant("2025-01-31T15:00:00Z") // 上海 1 月 31 日 23:00
        val history = PlaytimeRecordLogic.historyFor(
            "game://one", listOf(record("legacy", "s", 3 * 3_600_000L, start)), shanghai,
        )

        assertEquals(listOf(PlaytimeDay(jan31, 3_600_000), PlaytimeDay(jan31 + 1, 7_200_000)), history.days)
        assertDaysMatchTotal(history)
    }

    @Test
    fun changingZoneRebucketsLegacyDaysAndKeepsRecordedDays() {
        val feb1 = LocalDate.parse("2025-02-01")
        val feb1Day = feb1.toEpochDay()
        val start = instant("2025-01-31T17:00:00Z")
        val records = listOf(
            record("legacy", "old", 60_000, start),
            record("recorded", "new", 120_000, start, PlaytimeDay(feb1Day, 120_000)),
        )
        val utc = ZoneId.of("UTC")
        val inShanghai = PlaytimeSummary.of(PlaytimeRecordLogic.historyFor("game://one", records, shanghai), feb1, shanghai)
        val inUtc = PlaytimeSummary.of(PlaytimeRecordLogic.historyFor("game://one", records, utc), feb1, utc)

        assertEquals(mapOf(feb1Day to 180_000L), inShanghai.daily)
        assertEquals(mapOf(feb1Day - 1 to 60_000L, feb1Day to 120_000L), inUtc.daily)
        assertEquals(inShanghai.totalMillis, inUtc.totalMillis)
        assertEquals(utc, inUtc.zone)
    }

    @Test
    fun legacyRecordLastingSeveralDaysFillsEveryDayItCovers() {
        val start = instant("2025-01-01T12:00:00Z") // 上海 20:00
        val hours50 = 50 * 3_600_000L
        val history = PlaytimeRecordLogic.historyFor("game://one", listOf(record("legacy", "s", hours50, start)), shanghai)

        assertEquals(
            listOf(
                PlaytimeDay(firstDay, 4 * 3_600_000L),
                PlaytimeDay(firstDay + 1, 24 * 3_600_000L),
                PlaytimeDay(firstDay + 2, 22 * 3_600_000L),
            ),
            history.days,
        )
        assertDaysMatchTotal(history)
    }

    @Test
    fun partialDetailGapIsTreatedAsTheEarliestPartOfTheRecord() {
        // 共 180 秒，只有次日的 60 秒有明细；缺的 120 秒从 23:59 开始：当天 60 秒、次日 60 秒
        val start = instant("2025-01-01T15:59:00Z")
        val history = PlaytimeRecordLogic.historyFor(
            "game://one",
            listOf(record("upgraded", "s", 180_000, start, PlaytimeDay(firstDay + 1, 60_000))),
            shanghai,
        )

        assertEquals(listOf(PlaytimeDay(firstDay, 60_000), PlaytimeDay(firstDay + 1, 120_000)), history.days)
        assertDaysMatchTotal(history)
    }

    @Test
    fun tinyGapIsAbsorbedByTheEarliestKnownDayInsteadOfCreatingAPlayedDay() {
        val start = instant("2025-01-01T15:59:59Z") // 缺的 0.5 秒若硬拆会落在前一天
        val history = PlaytimeRecordLogic.historyFor(
            "game://one",
            listOf(record("rounding", "s", 60_500, start, PlaytimeDay(firstDay + 1, 60_000))),
            shanghai,
        )

        assertEquals(listOf(PlaytimeDay(firstDay + 1, 60_500)), history.days)
        assertDaysMatchTotal(history)
    }

    @Test
    fun detailExceedingTotalIsTrimmedFromTheLatestDay() {
        val over = PlaytimeRecordLogic.historyFor(
            "game://one",
            listOf(record("over", "s", 100_000, 0, PlaytimeDay(firstDay, 60_000), PlaytimeDay(firstDay + 1, 60_000))),
            shanghai,
        )
        assertEquals(listOf(PlaytimeDay(firstDay, 60_000), PlaytimeDay(firstDay + 1, 40_000)), over.days)
        assertDaysMatchTotal(over)

        // 超出的比最后一天还多：最后一天清掉，继续削前一天
        val far = PlaytimeRecordLogic.historyFor(
            "game://one",
            listOf(
                record(
                    "far", "s", 30_000, 0,
                    PlaytimeDay(firstDay, 20_000), PlaytimeDay(firstDay + 1, 20_000), PlaytimeDay(firstDay + 2, 20_000),
                ),
            ),
            shanghai,
        )
        assertEquals(listOf(PlaytimeDay(firstDay, 20_000), PlaytimeDay(firstDay + 1, 10_000)), far.days)
        assertDaysMatchTotal(far)
    }

    @Test
    fun mixedRecordsKeepDaySumEqualToTotalInEveryZone() {
        val zones = listOf("Asia/Shanghai", "UTC", "America/New_York", "Europe/London", "Australia/Lord_Howe")
            .map { ZoneId.of(it) }
        val start = instant("2025-03-09T03:00:00Z")
        val records = listOf(
            record("legacy-long", "a", 40 * 3_600_000L, start),
            record("legacy-cross", "a", 5_400_000, start + 3_600_000),
            record("new", "b", 180_000, start + 7_200_000, PlaytimeDay(firstDay + 70, 180_000)),
            record("partial", "b", 300_000, start + 7_200_000, PlaytimeDay(firstDay + 70, 100_000)),
            record("over", "c", 50_000, start, PlaytimeDay(firstDay, 40_000), PlaytimeDay(firstDay + 1, 40_000)),
            record("zero", "d", 0, start),
            record("zero-with-days", "d", 0, start, PlaytimeDay(firstDay, 5)),
            record("tiny", "e", 7, start),
        )
        val expectedTotal = records.sumOf(PlaytimeRecordSnapshot::durationMillis)

        for (zone in zones) {
            val history = PlaytimeRecordLogic.historyFor("game://one", records, zone)
            assertEquals(zone.id, expectedTotal, history.totalMillis)
            assertEquals(zone.id, expectedTotal, history.days.sumOf(PlaytimeDay::millis))
            assertEquals(zone.id, PlaytimeRecordLogic.statsFor("game://one", records).totalMillis, history.totalMillis)
            assertEquals(zone.id, history.days.sortedBy(PlaytimeDay::epochDay), history.days)
            assertEquals(zone.id, true, history.days.all { it.millis > 0L })
        }
    }

    @Test
    fun legacySplitFollowsDaylightSavingDayLengthsInNewYork() {
        val zone = ZoneId.of("America/New_York")
        val mar9 = LocalDate.parse("2025-03-09").toEpochDay()
        val nov2 = LocalDate.parse("2025-11-02").toEpochDay()
        val hour = 3_600_000L

        // 春季前拨：3 月 9 日只有 23 小时，从 00:00 EST 连玩 24 小时 → 当天 23 小时、次日 1 小时
        val spring = PlaytimeRecordLogic.historyFor(
            "game://one", listOf(record("spring", "s", 24 * hour, instant("2025-03-09T05:00:00Z"))), zone,
        )
        assertEquals(listOf(PlaytimeDay(mar9, 23 * hour), PlaytimeDay(mar9 + 1, hour)), spring.days)
        assertDaysMatchTotal(spring)

        // 秋季回拨：11 月 2 日有 25 小时，从 00:00 EDT 连玩 25 小时仍全在当天
        val fall = PlaytimeRecordLogic.historyFor(
            "game://one", listOf(record("fall", "s", 25 * hour, instant("2025-11-02T04:00:00Z"))), zone,
        )
        assertEquals(listOf(PlaytimeDay(nov2, 25 * hour)), fall.days)
        assertDaysMatchTotal(fall)

        // 23:00 EDT 开始跨午夜（偏移 -4）
        val cross = PlaytimeRecordLogic.historyFor(
            "game://one", listOf(record("cross", "s", 2 * hour, instant("2025-06-01T03:00:00Z"))), zone,
        )
        val may31 = LocalDate.parse("2025-05-31").toEpochDay()
        assertEquals(listOf(PlaytimeDay(may31, hour), PlaytimeDay(may31 + 1, hour)), cross.days)
        assertDaysMatchTotal(cross)
    }

    @Test
    fun absurdLegacyDurationFallsBackToTheStartDayWithoutLooping() {
        val history = PlaytimeRecordLogic.historyFor(
            "game://one", listOf(record("corrupt", "s", Long.MAX_VALUE / 4, instant("2025-01-01T16:30:00Z"))), shanghai,
        )

        assertEquals(listOf(PlaytimeDay(firstDay + 1, Long.MAX_VALUE / 4)), history.days)
    }

    @Test
    fun emptyHistoryUsesZeroTimestamps() {
        assertEquals(PlaytimeHistory(), PlaytimeRecordLogic.historyFor("game://one", emptyList(), shanghai))
    }

    private fun instant(value: String): Long = Instant.parse(value).toEpochMilli()

    private fun assertDaysMatchTotal(history: PlaytimeHistory) {
        assertEquals(history.totalMillis, history.days.sumOf(PlaytimeDay::millis))
    }

    private fun record(
        recordId: String,
        sessionId: String,
        durationMillis: Long,
        sessionOrderMillis: Long,
        vararg days: PlaytimeDay,
    ) = PlaytimeRecordSnapshot(
        recordId, sessionId, "game://one", durationMillis, sessionOrderMillis, false, 1, days.toList(),
    )
}
