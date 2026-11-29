package com.tyranor.next.ui.game

import com.tyranor.next.core.game.playtime.PlaytimeDay
import com.tyranor.next.core.game.playtime.PlaytimeHistory
import com.tyranor.next.core.game.playtime.PlaytimeSession
import com.tyranor.next.core.game.playtime.PlaytimeSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 「存档」游玩数据分享图（SaveSlot）的纯文字存档行构建与版式比例测试。 */
class SaveSlotPlayCardTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 11, 28)
    private val dayFmt = DateTimeFormatter.ofPattern("yyyy.MM.dd", Locale.ROOT)
    private val dateTimeFmt = DateTimeFormatter.ofPattern("yyyy/MM/dd  HH:mm", Locale.ROOT)

    private fun buildRows(summary: PlaytimeSummary, includeDetails: Boolean = true): List<SaveSlotRow> =
        buildSaveSlotRows(
            summary = summary,
            includeDetails = includeDetails,
            slotLongest = "最长的一次",
            slotBest = "玩得最久的一天",
            slotFirst = "初次游玩",
            onlySessionNote = "仅此一次",
            onlyDayNote = "仅此一天",
            zone = zone,
            formatDateTime = { Instant.ofEpochMilli(it).atZone(zone).format(dateTimeFmt) },
            formatDay = { LocalDate.ofEpochDay(it).format(dayFmt) },
        )

    @Test
    fun heroPreviewAspectRatioMatchesSixteenByNine() {
        val ratio = SaveSlotPlayCard.HERO_W / SaveSlotPlayCard.HERO_H
        assertEquals(16f / 9f, ratio, 0.01f)
    }

    @Test
    fun multiSessionSummaryBuildsThreePlainRowsWithoutSingleSessionNotes() {
        val summary = samplePlaytimeSummary(today = today, zone = zone)
        val rows = buildRows(summary)

        assertEquals(listOf("No.02", "No.03", "No.04"), rows.map { it.number })
        assertEquals(listOf("最长的一次", "玩得最久的一天", "初次游玩"), rows.map { it.label })
        assertTrue(rows[0].value is SaveSlotValue.Duration)
        assertTrue(rows[1].value is SaveSlotValue.Duration)
        assertEquals(SaveSlotValue.DaysAgo(78L), rows[2].value)
        assertTrue(rows.none { it.subtitle.contains("仅此一次") || it.subtitle.contains("仅此一天") })
    }

    @Test
    fun singleSessionPlayedTodayShowsTodayAndExplainsDuplicateSlots() {
        val start = today.atTime(LocalTime.of(20, 15)).atZone(zone).toInstant().toEpochMilli()
        val durationMillis = 80 * 60_000L
        val history = PlaytimeHistory(
            totalMillis = durationMillis,
            days = listOf(PlaytimeDay(today.toEpochDay(), durationMillis)),
            sessions = listOf(PlaytimeSession("s1", start, durationMillis)),
            firstPlayedAt = start,
            lastPlayedAt = start + durationMillis,
        )
        val summary = PlaytimeSummary.of(history, today, zone)
        val rows = buildRows(summary)

        assertEquals(3, rows.size)
        assertEquals(SaveSlotValue.Duration(1L, 20), rows[0].value)
        assertEquals("2026/11/28  20:15  ·  仅此一次", rows[0].subtitle)
        assertEquals(SaveSlotValue.Duration(1L, 20), rows[1].value)
        assertEquals("2026.11.28  ·  仅此一天", rows[1].subtitle)
        assertEquals(SaveSlotValue.Today, rows[2].value)
        assertEquals("2026/11/28  20:15  ·  仅此一次", rows[2].subtitle)
    }

    @Test
    fun multipleSessionsOnTodayStillShowsTodayWithoutOnlySessionNote() {
        val s1 = today.atTime(LocalTime.of(10, 0)).atZone(zone).toInstant().toEpochMilli()
        val s2 = today.atTime(LocalTime.of(15, 0)).atZone(zone).toInstant().toEpochMilli()
        val history = PlaytimeHistory(
            totalMillis = 90 * 60_000L,
            days = listOf(PlaytimeDay(today.toEpochDay(), 90 * 60_000L)),
            sessions = listOf(
                PlaytimeSession("s1", s1, 30 * 60_000L),
                PlaytimeSession("s2", s2, 60 * 60_000L),
            ),
            firstPlayedAt = s1,
            lastPlayedAt = s2 + 60 * 60_000L,
        )
        val summary = PlaytimeSummary.of(history, today, zone)
        val rows = buildRows(summary)

        assertEquals(SaveSlotValue.Duration(1L, 0), rows[0].value)
        assertFalse(rows[0].subtitle.contains("仅此一次"))
        assertEquals(SaveSlotValue.Duration(1L, 30), rows[1].value)
        assertTrue(rows[1].subtitle.contains("仅此一天"))
        assertEquals(SaveSlotValue.Today, rows[2].value)
        assertFalse(rows[2].subtitle.contains("仅此一次"))
    }

    @Test
    fun singleSessionCrossingMidnightAnnotatesSessionButNotSingleDay() {
        val yesterday = today.minusDays(1)
        val start = yesterday.atTime(LocalTime.of(23, 30)).atZone(zone).toInstant().toEpochMilli()
        val durationMillis = 90 * 60_000L
        val history = PlaytimeHistory(
            totalMillis = durationMillis,
            days = listOf(
                PlaytimeDay(yesterday.toEpochDay(), 30 * 60_000L),
                PlaytimeDay(today.toEpochDay(), 60 * 60_000L),
            ),
            sessions = listOf(PlaytimeSession("s1", start, durationMillis)),
            firstPlayedAt = start,
            lastPlayedAt = start + durationMillis,
        )
        val summary = PlaytimeSummary.of(history, today, zone)
        val rows = buildRows(summary)

        assertTrue(rows[0].subtitle.contains("仅此一次"))
        assertFalse(rows[1].subtitle.contains("仅此一天"))
        assertEquals(SaveSlotValue.DaysAgo(1L), rows[2].value)
        assertTrue(rows[2].subtitle.contains("仅此一次"))
    }

    @Test
    fun detailsDisabledOmitsPlainTextRows() {
        val summary = samplePlaytimeSummary(today = today, zone = zone)
        assertTrue(buildRows(summary, includeDetails = false).isEmpty())
    }
}
