package com.tyranor.next.ui.game

import com.tyranor.next.core.game.playtime.PlaytimeDay
import com.tyranor.next.core.game.playtime.PlaytimeHistory
import com.tyranor.next.core.game.playtime.PlaytimeSession
import com.tyranor.next.core.game.playtime.PlaytimeSummary
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 分享页空状态下的样张数据（仅在内存中构造，绝不落盘、不导出）。
 *
 * - [sampleNotesContent]：保留这本书真实的书名、原名、引擎、封面与取景，仅替换正文为示例心得。
 * - [samplePlaytimeSummary]：以 [today] 为基准往前推生成一组固定游玩记录，覆盖近十余周多个月份、
 *   一周七天及午后 / 傍晚 / 深夜多个时段，使档案、月历、存档、星轨四套模板都能饱满渲染。
 */
internal fun sampleNotesContent(content: NotesCardContent, sampleText: String): NotesCardContent =
    NotesCardContent(
        title = content.title,
        original = content.original,
        engine = content.engine,
        text = sampleText,
        writtenAt = content.writtenAt,
        reached = content.reached,
        playtimeMillis = content.playtimeMillis,
        lastOpenedAt = content.lastOpenedAt,
        coverUri = content.coverUri,
        coverFrame = content.coverFrame,
    )

private data class SampleSessionSpec(
    val daysAgo: Long,
    val startHour: Int,
    val startMinute: Int,
    val durationMinutes: Long,
)

private val SAMPLE_SESSION_SPECS: List<SampleSessionSpec> = listOf(
    SampleSessionSpec(daysAgo = 78, startHour = 21, startMinute = 10, durationMinutes = 110),
    SampleSessionSpec(daysAgo = 64, startHour = 14, startMinute = 0, durationMinutes = 120),
    SampleSessionSpec(daysAgo = 57, startHour = 19, startMinute = 45, durationMinutes = 95),
    SampleSessionSpec(daysAgo = 46, startHour = 22, startMinute = 0, durationMinutes = 150),
    SampleSessionSpec(daysAgo = 38, startHour = 15, startMinute = 10, durationMinutes = 100),
    SampleSessionSpec(daysAgo = 34, startHour = 20, startMinute = 20, durationMinutes = 140),
    SampleSessionSpec(daysAgo = 25, startHour = 21, startMinute = 30, durationMinutes = 125),
    SampleSessionSpec(daysAgo = 22, startHour = 16, startMinute = 0, durationMinutes = 75),
    SampleSessionSpec(daysAgo = 19, startHour = 20, startMinute = 15, durationMinutes = 105),
    SampleSessionSpec(daysAgo = 15, startHour = 22, startMinute = 45, durationMinutes = 135),
    SampleSessionSpec(daysAgo = 14, startHour = 13, startMinute = 45, durationMinutes = 85),
    SampleSessionSpec(daysAgo = 11, startHour = 21, startMinute = 0, durationMinutes = 110),
    SampleSessionSpec(daysAgo = 10, startHour = 15, startMinute = 30, durationMinutes = 90),
    SampleSessionSpec(daysAgo = 8, startHour = 22, startMinute = 10, durationMinutes = 195),
    SampleSessionSpec(daysAgo = 7, startHour = 14, startMinute = 20, durationMinutes = 115),
    SampleSessionSpec(daysAgo = 5, startHour = 19, startMinute = 30, durationMinutes = 70),
    SampleSessionSpec(daysAgo = 4, startHour = 21, startMinute = 50, durationMinutes = 130),
    SampleSessionSpec(daysAgo = 3, startHour = 20, startMinute = 40, durationMinutes = 80),
    SampleSessionSpec(daysAgo = 2, startHour = 22, startMinute = 30, durationMinutes = 145),
    SampleSessionSpec(daysAgo = 1, startHour = 21, startMinute = 15, durationMinutes = 95),
)

/**
 * 生成固定的游玩数据样张；所有会话日期与结束时刻均严格早于 [today] 零点。
 */
internal fun samplePlaytimeSummary(
    today: LocalDate = LocalDate.now(),
    zone: ZoneId = ZoneId.systemDefault(),
): PlaytimeSummary {
    val sessions = ArrayList<PlaytimeSession>(SAMPLE_SESSION_SPECS.size)
    val dailyTotals = LinkedHashMap<Long, Long>()
    var totalMillis = 0L

    SAMPLE_SESSION_SPECS.forEachIndexed { index, spec ->
        val date = today.minusDays(spec.daysAgo)
        val start = date.atTime(LocalTime.of(spec.startHour, spec.startMinute)).atZone(zone)
        val durationMillis = spec.durationMinutes * 60_000L
        sessions += PlaytimeSession(
            sessionId = "sample-$index",
            startedAtMillis = start.toInstant().toEpochMilli(),
            millis = durationMillis,
        )
        totalMillis += durationMillis

        var cursor = start
        var remaining = durationMillis
        while (remaining > 0L) {
            val nextDayStart = cursor.toLocalDate().plusDays(1).atStartOfDay(zone)
            val span = minOf(remaining, ChronoUnit.MILLIS.between(cursor, nextDayStart).coerceAtLeast(1L))
            val epochDay = cursor.toLocalDate().toEpochDay()
            dailyTotals[epochDay] = (dailyTotals[epochDay] ?: 0L) + span
            remaining -= span
            cursor = nextDayStart
        }
    }

    sessions.sortBy { it.startedAtMillis }
    val days = dailyTotals.entries
        .sortedBy { it.key }
        .map { (epochDay, millis) -> PlaytimeDay(epochDay, millis) }
    val firstPlayedAt = sessions.first().startedAtMillis
    val lastPlayedAt = sessions.last().let { it.startedAtMillis + it.millis }
    val history = PlaytimeHistory(
        totalMillis = totalMillis,
        days = days,
        sessions = sessions,
        firstPlayedAt = firstPlayedAt,
        lastPlayedAt = lastPlayedAt,
    )
    return PlaytimeSummary.of(history, today, zone)
}
