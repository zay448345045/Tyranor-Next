package com.tyranor.next.ui.game

import com.tyranor.next.core.game.notes.CoverFrame
import com.tyranor.next.core.game.notes.NotesCardAccent
import com.tyranor.next.core.game.notes.NotesCardOptions
import com.tyranor.next.core.game.notes.NotesCardTemplate
import com.tyranor.next.core.game.notes.PlayCardOptions
import com.tyranor.next.core.game.notes.PlayCardTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/** 分享页样张数据生成测试：非空、日期全在过去、各模板依赖字段齐全。 */
class ShareSamplesTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val today = LocalDate.of(2026, 11, 28)

    @Test
    fun samplePlaytimeSummaryIsNonEmptyAndStrictlyInThePast() {
        val summary = samplePlaytimeSummary(today = today, zone = zone)
        val todayStartMillis = today.atStartOfDay(zone).toInstant().toEpochMilli()

        assertFalse(summary.isEmpty)
        assertEquals(today, summary.today)
        assertTrue(summary.totalMillis > 0L)
        assertTrue(summary.daysPlayed >= 15)
        assertTrue(summary.sessionCount >= 15)
        assertTrue(summary.daily.keys.all { it < today.toEpochDay() })
        assertTrue(summary.firstPlayedAt in 1L until summary.lastPlayedAt)
        assertTrue(summary.lastPlayedAt <= todayStartMillis)
        assertEquals(summary.totalMillis, summary.daily.values.sum())
    }

    @Test
    fun samplePlaytimeSummaryPopulatesAllFourPlayCardTemplates() {
        val summary = samplePlaytimeSummary(today = today, zone = zone)

        // 档案：热力格、连续天数、月柱图、近 30 天、六格详细数据
        assertTrue(summary.recent30Millis > 0L)
        assertTrue(summary.longestStreak >= 5)
        assertTrue(summary.currentStreak >= 5)
        assertTrue(summary.playedMonths.size >= 3)
        assertTrue(summary.months.count { it.second > 0L } >= 3)

        // 月历：默认最新有记录月份内包含多天数据
        val latestMonth = summary.playedMonths.first()
        val monthDays = summary.monthDays(latestMonth)
        assertTrue(monthDays.count { it > 0L } >= 5)

        // 存档：四个存档位（最近一次 / 最长一次 / 单日最长 / 初次游玩）均齐全
        assertNotNull(summary.longestSession)
        assertNotNull(summary.bestDay)
        assertTrue(summary.firstPlayedAt > 0L)
        assertTrue(summary.lastPlayedAt > summary.firstPlayedAt)

        // 星轨：覆盖多个时段（含深夜档 22–3 点与白天/傍晚）以及一周七天
        val activeHours = summary.hours.count { it > 0L }
        assertTrue(activeHours >= 8)
        val nightMillis = listOf(22, 23, 0, 1, 2, 3).sumOf { summary.hours[it] }
        assertTrue(nightMillis > 0L)
        assertTrue(summary.hours.sum() > nightMillis)
        assertTrue(summary.weekdays.all { it > 0L })
    }

    @Test
    fun samplePlaytimeSummaryStaysPopulatedOnFirstDayOfMonth() {
        val firstOfMonth = LocalDate.of(2026, 12, 1)
        val summary = samplePlaytimeSummary(today = firstOfMonth, zone = zone)

        assertTrue(summary.daily.keys.all { it < firstOfMonth.toEpochDay() })
        val latestMonth = summary.playedMonths.first()
        assertTrue(summary.monthDays(latestMonth).count { it > 0L } >= 5)
    }

    @Test
    fun sampleNotesContentKeepsRealMetadataAndReplacesOnlyBodyText() {
        val original = NotesCardContent(
            title = "星之终途",
            original = "Stella of The End",
            engine = "Kirikiri",
            text = "",
            writtenAt = 0L,
            reached = 2,
            playtimeMillis = 3_600_000L,
            lastOpenedAt = 1_700_000_000_000L,
            coverUri = "content://cover/1",
            coverFrame = null,
        )
        val sampled = sampleNotesContent(original, "示例心得正文")

        assertEquals(original.title, sampled.title)
        assertEquals(original.original, sampled.original)
        assertEquals(original.engine, sampled.engine)
        assertEquals("示例心得正文", sampled.text)
        assertEquals(original.reached, sampled.reached)
        assertEquals(original.playtimeMillis, sampled.playtimeMillis)
        assertEquals(original.lastOpenedAt, sampled.lastOpenedAt)
        assertEquals(original.coverUri, sampled.coverUri)
    }

    @Test
    fun exportRequiresTheCurrentRealPreviewRequest() {
        val content = NotesCardContent(
            title = "Title", original = null, engine = "Kirikiri", text = "Original note",
            writtenAt = 1L, reached = 0, playtimeMillis = 0L, lastOpenedAt = 0L, coverUri = null,
        )
        val rendered = PreviewRequest.Notes(
            assets = NotesCardAssets.Empty,
            content = content,
            strings = NotesCardStrings(
                brand = "Notes", continued = "", written = "", statPlaytime = "", playtimeMinutes = "%d min", statLastOpened = "",
                statReached = "", statCount = "", creator = "", sharedFrom = "", appName = "",
                truncated = "", defaultSeal = "", gridSpec = "", menu = emptyList(), admit = "", memo = "", byline = "",
            ),
            shared = NotesCardOptions(),
            locale = Locale.ENGLISH,
            page = 0,
            widthPx = 360f,
            sample = false,
        )
        val sample = rendered.copy(content = sampleNotesContent(content, "Sample"), sample = true)

        assertTrue(canExportShareImage(rendered, rendered.copy()))
        assertFalse(canExportShareImage(null, rendered))
        assertFalse(canExportShareImage(rendered, null))
        assertFalse(canExportShareImage(sample, sample.copy()))
        assertFalse(canExportShareImage(sample, rendered))
        assertFalse(canExportShareImage(rendered, sample))
        assertFalse(canExportShareImage(rendered, rendered.copy(content = content.copy(text = "Updated note"))))
        assertFalse(canExportShareImage(rendered, rendered.copy(content = content.copy(coverFrame = CoverFrame(2f, 0.5f, 0.5f)))))
        assertFalse(canExportShareImage(rendered, rendered.copy(shared = rendered.shared.copy(template = NotesCardTemplate.Ticket))))
        assertFalse(canExportShareImage(rendered, rendered.copy(page = 1)))
        assertFalse(canExportShareImage(rendered, rendered.copy(locale = Locale.JAPANESE)))
        assertFalse(canExportShareImage(rendered, rendered.copy(widthPx = 640f)))
    }

    @Test
    fun initialShareOptionsAlwaysResetToFirstTemplatesWhileKeepingOtherPrefs() {
        val notes = initialNotesShareOptions(
            NotesCardOptions(
                template = NotesCardTemplate.Column,
                accent = NotesCardAccent.Indigo,
                signature = "Aqi",
                sealText = "书印",
            ),
        )
        assertEquals(NotesCardTemplate.entries.first(), notes.template)
        assertEquals(NotesCardAccent.Indigo, notes.accent)
        assertEquals("Aqi", notes.signature)
        assertEquals("书印", notes.sealText)

        val play = initialPlayShareOptions(
            PlayCardOptions(
                template = PlayCardTemplate.Orbit,
                accent = NotesCardAccent.Gold,
                heatmap = false,
                details = false,
            ),
        )
        assertEquals(PlayCardTemplate.entries.first(), play.template)
        assertEquals(NotesCardAccent.Gold, play.accent)
        assertFalse(play.heatmap)
        assertFalse(play.details)
    }

    @Test
    fun shareTwoPaneActivatesOnTabletWidthsAndWideLandscape() {
        assertFalse(isShareTwoPane(390f, 844f))
        assertFalse(isShareTwoPane(600f, 960f))
        assertTrue(isShareTwoPane(720f, 1024f))
        assertTrue(isShareTwoPane(800f, 1280f))
        assertTrue(isShareTwoPane(1280f, 800f))
        assertTrue(isShareTwoPane(680f, 360f))
        assertFalse(isShareTwoPane(620f, 360f))
    }
}
