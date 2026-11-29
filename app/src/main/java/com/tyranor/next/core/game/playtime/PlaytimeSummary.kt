package com.tyranor.next.core.game.playtime

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/**
 * 一部游戏的游玩数据（分享图、书里的读数用）：从 [PlaytimeHistory] 按本地日历统计出来，精确到毫秒，显示时再取到分。
 *
 * - 按日：[daily]（epochDay → 毫秒，只含有时长的天）、[recent7Millis] / [recent30Millis]（含今天往前数）。
 * - 按月：[months]，截至 [today] 所在月往前 [MONTHS] 个月（含没玩的月，按时间升序）；[monthDays] 取某个月每天的时长。
 * - 一天里的时段：[hours]，每次游玩从开始时刻起按时长顺着摊到各个整点里（中间暂停的时间无从得知，按连续游玩算）。
 * - 星期：[weekdays]，下标 0 = 周一。
 */
class PlaytimeSummary private constructor(
    val today: LocalDate,
    val zone: ZoneId,
    val totalMillis: Long,
    val sessionCount: Int,
    val daily: Map<Long, Long>,
    val firstPlayedAt: Long,
    val lastPlayedAt: Long,
    val longestSession: PlaytimeSession?,
    val bestDay: PlaytimeDay?,
    val longestStreak: Int,
    val currentStreak: Int,
    val hours: LongArray,
    val weekdays: LongArray,
) {
    val daysPlayed: Int get() = daily.size
    val averageSessionMillis: Long get() = if (sessionCount > 0) totalMillis / sessionCount else 0L
    val isEmpty: Boolean get() = totalMillis <= 0L

    val recent7Millis: Long get() = recentMillis(7)
    val recent30Millis: Long get() = recentMillis(30)

    /** 截至 [today] 往前 [MONTHS] 个月的每月时长（按时间升序）。 */
    val months: List<Pair<YearMonth, Long>> by lazy {
        val last = YearMonth.from(today)
        val totals = HashMap<YearMonth, Long>()
        for ((day, millis) in daily) {
            val month = YearMonth.from(LocalDate.ofEpochDay(day))
            totals[month] = (totals[month] ?: 0L) + millis
        }
        (MONTHS - 1 downTo 0).map { back -> last.minusMonths(back.toLong()).let { it to (totals[it] ?: 0L) } }
    }

    /** 有游玩记录的月份（新的在前）。 */
    val playedMonths: List<YearMonth> by lazy {
        daily.keys.map { YearMonth.from(LocalDate.ofEpochDay(it)) }.distinct().sortedDescending()
    }

    /** [month] 这个月每一天的时长（下标 0 = 1 号）。 */
    fun monthDays(month: YearMonth): LongArray = LongArray(month.lengthOfMonth()) { i ->
        daily[month.atDay(i + 1).toEpochDay()] ?: 0L
    }

    /** 截至今天（含）往前 [days] 天的时长。 */
    fun recentMillis(days: Int): Long {
        val end = today.toEpochDay()
        val start = end - days + 1
        return daily.entries.sumOf { (day, millis) -> if (day in start..end) millis else 0L }
    }

    /**
     * 热力图：截至今天所在的这一周往前 [weeks] 周，按周一 → 周日一列。返回每格的 epochDay（今天之后的格子为 null）。
     */
    fun heatmapWeeks(weeks: Int): List<List<Long?>> {
        val lastMonday = today.minusDays((today.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())
        val firstMonday = lastMonday.minusWeeks((weeks - 1).toLong())
        val todayDay = today.toEpochDay()
        return (0 until weeks).map { w ->
            (0 until 7).map { d ->
                firstMonday.plusDays(w * 7L + d).toEpochDay().takeIf { it <= todayDay }
            }
        }
    }

    companion object {
        const val MONTHS = 12

        val Empty: PlaytimeSummary = of(PlaytimeHistory(), LocalDate.ofEpochDay(0), ZoneId.of("UTC"))

        fun of(history: PlaytimeHistory, today: LocalDate, zone: ZoneId): PlaytimeSummary {
            val daily = LinkedHashMap<Long, Long>()
            for (day in history.days) if (day.millis > 0L) daily[day.epochDay] = (daily[day.epochDay] ?: 0L) + day.millis
            val sessions = history.sessions.filter { it.millis > 0L }
            val total = history.totalMillis.takeIf { it > 0L } ?: daily.values.sum()
            val sortedDays = daily.keys.sorted()
            var longest = 0
            var run = 0
            var previous = Long.MIN_VALUE
            for (day in sortedDays) {
                run = if (day == previous + 1) run + 1 else 1
                longest = maxOf(longest, run)
                previous = day
            }
            // 当前连续：从今天（今天没玩就从昨天）往回数
            val todayDay = today.toEpochDay()
            var cursor = if (daily.containsKey(todayDay)) todayDay else todayDay - 1
            var current = 0
            while (daily.containsKey(cursor)) {
                current++
                cursor--
            }
            val weekdays = LongArray(7)
            for ((day, millis) in daily) weekdays[LocalDate.ofEpochDay(day).dayOfWeek.value - 1] += millis
            return PlaytimeSummary(
                today = today,
                zone = zone,
                totalMillis = total,
                sessionCount = sessions.size,
                daily = daily,
                firstPlayedAt = history.firstPlayedAt,
                lastPlayedAt = history.lastPlayedAt,
                longestSession = sessions.maxByOrNull { it.millis },
                bestDay = daily.maxByOrNull { it.value }?.let { PlaytimeDay(it.key, it.value) },
                longestStreak = longest,
                currentStreak = current,
                hours = hourSpread(sessions, zone),
                weekdays = weekdays,
            )
        }

        /** 每次游玩从开始时刻起按时长顺着摊到各个整点（超过一天的部分照样绕回去）。 */
        internal fun hourSpread(sessions: List<PlaytimeSession>, zone: ZoneId): LongArray {
            val hours = LongArray(24)
            for (session in sessions) {
                var at = Instant.ofEpochMilli(session.startedAtMillis)
                val end = at.plusMillis(session.millis)
                var left = session.millis
                var guard = 0
                while (left > 0L && guard++ < 24 * 40) {
                    val local = at.atZone(zone)
                    val nextHour = local.toLocalDateTime().truncatedTo(ChronoUnit.HOURS).plusHours(1)
                        .toInstant(local.offset)
                    val transition = zone.rules.nextTransition(at)?.instant
                    val next = minOf(end, nextHour, transition ?: end)
                    val span = ChronoUnit.MILLIS.between(at, next)
                    hours[local.hour] += span
                    left -= span
                    at = next
                }
            }
            return hours
        }
    }
}

/** 时长拆成「小时 + 分钟」（向下取整到分；不足一分钟但有时长时算 1 分钟）。 */
fun playtimeHoursMinutes(millis: Long): Pair<Long, Int> {
    if (millis <= 0L) return 0L to 0
    val minutes = (millis / 60_000L).coerceAtLeast(1L)
    return minutes / 60L to (minutes % 60L).toInt()
}
