package com.tyranor.next.core.game.playtime

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId

/** 游玩数据的统计：按天 / 按月 / 连续天数 / 钟点分布与热力格的格子，精确到分的拆法。 */
class PlaytimeSummaryTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 11, 28)

    private fun day(date: LocalDate, minutes: Long) = PlaytimeDay(date.toEpochDay(), minutes * 60_000L)
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()

    private fun history(days: List<PlaytimeDay>, sessions: List<PlaytimeSession> = emptyList()) = PlaytimeHistory(
        totalMillis = days.sumOf { it.millis },
        days = days,
        sessions = sessions,
        firstPlayedAt = sessions.minOfOrNull { it.startedAtMillis } ?: 0L,
        lastPlayedAt = sessions.maxOfOrNull { it.startedAtMillis + it.millis } ?: 0L,
    )

    @Test
    fun totalsStreaksAndBestDay() {
        val days = listOf(
            day(today.minusDays(10), 30),
            day(today.minusDays(9), 45),
            day(today.minusDays(8), 200),
            day(today.minusDays(1), 60),
            day(today, 20),
        )
        val summary = PlaytimeSummary.of(history(days), today, zone)
        assertEquals(355L * 60_000L, summary.totalMillis)
        assertEquals(5, summary.daysPlayed)
        assertEquals(3, summary.longestStreak)
        assertEquals(2, summary.currentStreak)
        assertEquals(today.minusDays(8).toEpochDay(), summary.bestDay?.epochDay)
        assertEquals(80L * 60_000L, summary.recent7Millis)
        assertEquals(355L * 60_000L, summary.recent30Millis)
    }

    @Test
    fun legacyRecordsWithoutDayDetailFeedSummaryConsistently() {
        // v1 记录：10 月 31 日 22:00 开始连玩 5 小时，跨到 11 月；另有 11 月 2 日一条新明细记录。
        fun legacy(id: String, started: Long, millis: Long, vararg days: PlaytimeDay) =
            PlaytimeRecordSnapshot(id, id, "game://one", millis, started, true, 1, days.toList())
        val records = listOf(
            legacy("old", at(2026, 10, 31, 22, 0), 5 * 3_600_000L),
            legacy("new", at(2026, 11, 2, 10, 0), 600_000L, day(LocalDate.of(2026, 11, 2), 10)),
        )
        val history = PlaytimeRecordLogic.historyFor("game://one", records, zone)
        val summary = PlaytimeSummary.of(history, today, zone)

        assertEquals(history.totalMillis, summary.daily.values.sum())
        assertEquals(history.totalMillis, summary.totalMillis)
        assertEquals(310L * 60_000L, summary.totalMillis)
        assertEquals(3, summary.daysPlayed)
        assertEquals(3, summary.longestStreak) // 10/31、11/1、11/2 连续
        assertEquals(LocalDate.of(2026, 11, 1).toEpochDay(), summary.bestDay?.epochDay)
        assertEquals(listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 10)), summary.playedMonths)
        assertEquals(120L * 60_000L, summary.months.first { it.first == YearMonth.of(2026, 10) }.second)
        assertEquals(190L * 60_000L, summary.months.last().second)
    }

    @Test
    fun currentStreakCountsFromYesterdayWhenTodayIsEmpty() {
        val days = listOf(day(today.minusDays(2), 10), day(today.minusDays(1), 10))
        assertEquals(2, PlaytimeSummary.of(history(days), today, zone).currentStreak)
        val gap = listOf(day(today.minusDays(3), 10))
        assertEquals(0, PlaytimeSummary.of(history(gap), today, zone).currentStreak)
    }

    @Test
    fun monthsCoverTheLastTwelveMonthsIncludingEmptyOnes() {
        val days = listOf(
            day(LocalDate.of(2026, 11, 3), 90),
            day(LocalDate.of(2026, 11, 20), 30),
            day(LocalDate.of(2026, 6, 1), 15),
            day(LocalDate.of(2025, 10, 31), 999),
        )
        val summary = PlaytimeSummary.of(history(days), today, zone)
        assertEquals(PlaytimeSummary.MONTHS, summary.months.size)
        assertEquals(YearMonth.of(2025, 12), summary.months.first().first)
        assertEquals(YearMonth.of(2026, 11), summary.months.last().first)
        assertEquals(120L * 60_000L, summary.months.last().second)
        assertEquals(15L * 60_000L, summary.months.first { it.first == YearMonth.of(2026, 6) }.second)
        // 一年以前的月份不在柱子里，但仍算「玩过的月份」
        assertEquals(listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 6), YearMonth.of(2025, 10)), summary.playedMonths)
        val november = summary.monthDays(YearMonth.of(2026, 11))
        assertEquals(30, november.size)
        assertEquals(90L * 60_000L, november[2])
        assertEquals(0L, november[3])
    }

    @Test
    fun sessionsSpreadAcrossTheHoursTheyCover() {
        // 23:40 开始玩 50 分钟：23 点 20 分钟、0 点 30 分钟
        val session = PlaytimeSession("a", at(2026, 11, 27, 23, 40), 50L * 60_000L)
        val hours = PlaytimeSummary.hourSpread(listOf(session), zone)
        assertEquals(20L * 60_000L, hours[23])
        assertEquals(30L * 60_000L, hours[0])
        assertEquals(50L * 60_000L, hours.sum())
    }

    @Test
    fun hourSpreadRecomputesLocalHourAtHalfHourOffsetChange() {
        val lordHowe = ZoneId.of("Australia/Lord_Howe")
        val start = LocalDateTime.of(2026, 4, 5, 1, 45).atZone(lordHowe).toInstant().toEpochMilli()
        val minutes = 60_000L
        val hours = PlaytimeSummary.hourSpread(listOf(PlaytimeSession("a", start, 60 * minutes)), lordHowe)

        // 01:45 → 回拨前 02:00 → 回拨后 01:30 → 02:15。
        assertEquals(45 * minutes, hours[1])
        assertEquals(15 * minutes, hours[2])
        assertEquals(60 * minutes, hours.sum())
    }

    @Test
    fun heatmapEndsWithTodaysWeekAndLeavesTheFutureEmpty() {
        // 2026-11-28 是周六：最后一列周一是 11-23，周日（11-29）还没到
        val summary = PlaytimeSummary.of(history(listOf(day(today, 5))), today, zone)
        val weeks = summary.heatmapWeeks(4)
        assertEquals(4, weeks.size)
        assertTrue(weeks.all { it.size == 7 })
        assertEquals(LocalDate.of(2026, 11, 23).toEpochDay(), weeks.last()[0])
        assertEquals(today.toEpochDay(), weeks.last()[5])
        assertNull(weeks.last()[6])
        assertEquals(LocalDate.of(2026, 11, 2).toEpochDay(), weeks.first()[0])
    }

    @Test
    fun hoursAndMinutesRoundDownToTheMinute() {
        assertEquals(0L to 0, playtimeHoursMinutes(0L))
        assertEquals(0L to 1, playtimeHoursMinutes(15_000L))
        assertEquals(2L to 5, playtimeHoursMinutes((125L * 60L + 59L) * 1000L))
        assertArrayEquals(longArrayOf(0L, 0L), longArrayOf(playtimeHoursMinutes(-5L).first, playtimeHoursMinutes(-5L).second.toLong()))
    }

    @Test
    fun emptyHistoryIsEmpty() {
        val summary = PlaytimeSummary.of(PlaytimeHistory(), today, zone)
        assertTrue(summary.isEmpty)
        assertEquals(0, summary.longestStreak)
        assertEquals(0L, summary.averageSessionMillis)
        assertNull(summary.longestSession)
    }
}
