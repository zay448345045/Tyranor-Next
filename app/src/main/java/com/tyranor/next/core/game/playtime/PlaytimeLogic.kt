package com.tyranor.next.core.game.playtime

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.Collections
import java.util.IdentityHashMap

/** 将一次检查点新增的活跃时长按墙钟区间的本地日期分配。 */
internal fun splitPlaytimeByDay(
    nowMillis: Long,
    deltaMillis: Long,
    zone: ZoneId,
): List<PlaytimeDay> {
    if (deltaMillis <= 0L) return emptyList()
    val end = Instant.ofEpochMilli(nowMillis)
    var cursor = end.minusMillis(deltaMillis)
    val totals = sortedMapOf<Long, Long>()
    while (cursor < end) {
        val local = cursor.atZone(zone)
        val date = local.toLocalDate()
        val midnight = date.plusDays(1).atStartOfDay().toInstant(local.offset)
        // 偏移切换可能跳过或回到午夜，先截断区间，再按新的偏移计算日期。
        val transition = zone.rules.nextTransition(cursor)?.instant
        val until = minOf(end, midnight, transition ?: end)
        val day = date.toEpochDay()
        totals[day] = totals.getOrDefault(day, 0L) + Duration.between(cursor, until).toMillis()
        cursor = until
    }
    return totals.map { (day, millis) -> PlaytimeDay(day, millis) }
}

internal fun nextSessionOrder(currentTimeMillis: Long, previousOrderMillis: Long): Long {
    val current = currentTimeMillis.coerceAtLeast(0)
    val previous = previousOrderMillis.coerceAtLeast(0)
    val nextAfterPrevious = if (previous == Long.MAX_VALUE) Long.MAX_VALUE else previous + 1
    return maxOf(current, nextAfterPrevious)
}

/** Persisted snapshot from one process-local active segment. */
internal data class PlaytimeRecordSnapshot(
    val recordId: String,
    val sessionId: String,
    val gameUri: String,
    val durationMillis: Long,
    val sessionOrderMillis: Long,
    val closed: Boolean,
    val processId: Int,
    val days: List<PlaytimeDay> = emptyList(),
    val wallStartedAtMillis: Long? = null,
    val endedAtMillis: Long? = null,
)

/** A segment counts once while any Activity in the same session is resumed. */
internal class PlaytimeSessionClock {
    private val resumedActivities = Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
    private var accumulatedMillis = 0L
    private var activeSinceMillis: Long? = null

    fun resume(activity: Any, nowElapsedMillis: Long) {
        if (resumedActivities.add(activity) && resumedActivities.size == 1) {
            activeSinceMillis = nowElapsedMillis
        }
    }

    fun pause(activity: Any, nowElapsedMillis: Long) {
        if (!resumedActivities.remove(activity) || resumedActivities.isNotEmpty()) return
        val activeSince = activeSinceMillis ?: return
        accumulatedMillis += (nowElapsedMillis - activeSince).coerceAtLeast(0)
        activeSinceMillis = null
    }

    fun snapshot(nowElapsedMillis: Long): Long {
        val activeSince = activeSinceMillis ?: return accumulatedMillis
        return accumulatedMillis + (nowElapsedMillis - activeSince).coerceAtLeast(0)
    }

    fun isRunning(): Boolean = activeSinceMillis != null
}

internal object PlaytimeRecordLogic {
    /** Replaying an atomic checkpoint is idempotent; a record only advances to its largest snapshot. */
    fun merge(records: Iterable<PlaytimeRecordSnapshot>): List<PlaytimeRecordSnapshot> =
        records.groupBy(PlaytimeRecordSnapshot::recordId).values.map { versions ->
            val latest = versions.maxBy { it.durationMillis }
            latest.copy(
                durationMillis = versions.maxOf { it.durationMillis }.coerceAtLeast(0),
                sessionOrderMillis = versions.minOf(PlaytimeRecordSnapshot::sessionOrderMillis),
                closed = versions.any(PlaytimeRecordSnapshot::closed),
                days = versions.flatMap(PlaytimeRecordSnapshot::days)
                    .groupBy(PlaytimeDay::epochDay)
                    .map { (_, days) -> days.maxBy(PlaytimeDay::millis) }
                    .sortedBy(PlaytimeDay::epochDay),
                wallStartedAtMillis = versions.mapNotNull(PlaytimeRecordSnapshot::wallStartedAtMillis).minOrNull(),
                // A newer checkpoint may have an earlier wall time after a clock correction.
                endedAtMillis = versions.filter { it.endedAtMillis != null }
                    .maxWithOrNull(compareBy({ it.durationMillis }, { it.closed }, { it.endedAtMillis }))
                    ?.endedAtMillis,
            )
        }

    fun statsFor(gameUri: String, records: Iterable<PlaytimeRecordSnapshot>): GamePlaytimeStats {
        val games = merge(records).filter { it.gameUri == gameUri }
        val total = games.sumOf(PlaytimeRecordSnapshot::durationMillis)
        val latestSession = games.groupBy(PlaytimeRecordSnapshot::sessionId)
            .maxByOrNull { (_, sessionRecords) -> sessionRecords.minOf(PlaytimeRecordSnapshot::sessionOrderMillis) }
            ?.key
        val lastSession = if (latestSession == null) 0L else {
            games.asSequence().filter { it.sessionId == latestSession }
                .sumOf(PlaytimeRecordSnapshot::durationMillis)
        }
        return GamePlaytimeStats(totalMillis = total, lastSessionMillis = lastSession)
    }

    /**
     * 一条记录按本地日的时长，总和恒等于 `max(durationMillis, 0)`（与 [statsFor] 的累计时长一致）。
     * 兼容只在读出时做，不回填数据库：
     * - 无明细（v1 Room 行 / v1 检查点）：从开始时间起按连续游玩拆到各天（估算）。
     * - 明细不足（部分有明细）：差额视为这条记录最早的一段，从开始时间起拆分后与已有明细按天合并。
     *   差额不超过 [GAP_TOLERANCE_MILLIS] 且已有明细时，直接并入最早的一天，不凭空多出一个游玩日。
     * - 明细超出：从最晚的一天往前削减到相等。累计时长是单调计数、权威来源；明细是派生数据，
     *   削减尾部不扭曲更早的日期，也没有按比例取整的误差。
     */
    internal fun daysOf(record: PlaytimeRecordSnapshot, zone: ZoneId): List<PlaytimeDay> {
        val total = record.durationMillis.coerceAtLeast(0L)
        val known = record.days.filter { it.millis > 0L }
            .groupBy(PlaytimeDay::epochDay)
            .map { (day, entries) -> PlaytimeDay(day, entries.sumOf(PlaytimeDay::millis)) }
            .sortedBy(PlaytimeDay::epochDay)
        val knownTotal = known.sumOf(PlaytimeDay::millis)
        return when {
            knownTotal == total -> known
            knownTotal > total -> trimFromLatest(known, knownTotal - total)
            else -> {
                val gap = total - knownTotal
                val early = if (known.isNotEmpty() && gap <= GAP_TOLERANCE_MILLIS) {
                    listOf(PlaytimeDay(known.first().epochDay, gap))
                } else {
                    estimateFromStart(record.wallStartedAtMillis ?: record.sessionOrderMillis, gap, zone)
                }
                (known + early).groupBy(PlaytimeDay::epochDay)
                    .map { (day, entries) -> PlaytimeDay(day, entries.sumOf(PlaytimeDay::millis)) }
                    .sortedBy(PlaytimeDay::epochDay)
            }
        }
    }

    /** 从 [startedAtMillis] 起连续游玩 [millis] 毫秒的按日分布；过长（异常数据）时不逐日循环，整段记在开始日。 */
    private fun estimateFromStart(startedAtMillis: Long, millis: Long, zone: ZoneId): List<PlaytimeDay> {
        if (millis <= 0L) return emptyList()
        if (millis <= MAX_ESTIMATE_MILLIS) {
            val end = startedAtMillis.coerceAtMost(Long.MAX_VALUE - millis) + millis
            return splitPlaytimeByDay(end, millis, zone)
        }
        val epochDay = Instant.ofEpochMilli(startedAtMillis).atZone(zone).toLocalDate().toEpochDay()
        return listOf(PlaytimeDay(epochDay, millis))
    }

    private fun trimFromLatest(days: List<PlaytimeDay>, excess: Long): List<PlaytimeDay> {
        var left = excess
        val kept = ArrayList<PlaytimeDay>(days.size)
        for (day in days.asReversed()) {
            val cut = minOf(left, day.millis)
            left -= cut
            if (day.millis > cut) kept += PlaytimeDay(day.epochDay, day.millis - cut)
        }
        return kept.asReversed()
    }

    private const val GAP_TOLERANCE_MILLIS = 1_000L
    private const val MAX_ESTIMATE_MILLIS = 366L * 24 * 60 * 60 * 1000

    fun historyFor(
        gameUri: String,
        records: Iterable<PlaytimeRecordSnapshot>,
        zone: ZoneId,
    ): PlaytimeHistory {
        val gameRecords = merge(records).filter { it.gameUri == gameUri }
        val days = gameRecords.flatMap { daysOf(it, zone) }
            .groupBy(PlaytimeDay::epochDay)
            .map { (day, entries) -> PlaytimeDay(day, entries.sumOf(PlaytimeDay::millis)) }
            .filter { it.millis > 0L }
            .sortedBy(PlaytimeDay::epochDay)

        val sessionsById = gameRecords.groupBy(PlaytimeRecordSnapshot::sessionId)
        val sessions = sessionsById.entries
            .sortedBy { (_, segments) -> segments.minOf(PlaytimeRecordSnapshot::sessionOrderMillis) }
            .map { (sessionId, segments) ->
                PlaytimeSession(
                    sessionId,
                    segments.mapNotNull(PlaytimeRecordSnapshot::wallStartedAtMillis).minOrNull()
                        ?: segments.minOf(PlaytimeRecordSnapshot::sessionOrderMillis),
                    segments.sumOf(PlaytimeRecordSnapshot::durationMillis),
                )
            }
        val lastPlayedAt = sessionsById.values.maxOfOrNull(::sessionEndedAt) ?: 0L
        return PlaytimeHistory(
            totalMillis = gameRecords.sumOf(PlaytimeRecordSnapshot::durationMillis),
            days = days,
            sessions = sessions,
            firstPlayedAt = sessions.minOfOrNull(PlaytimeSession::startedAtMillis) ?: 0L,
            lastPlayedAt = lastPlayedAt,
        )
    }

    private fun sessionEndedAt(segments: List<PlaytimeRecordSnapshot>): Long {
        val recordedEnd = segments.mapNotNull(PlaytimeRecordSnapshot::endedAtMillis).maxOrNull()
        val legacy = segments.filter { it.endedAtMillis == null }
        if (legacy.isEmpty()) return checkNotNull(recordedEnd)
        val start = legacy.minOf { it.wallStartedAtMillis ?: it.sessionOrderMillis }
        val millis = legacy.sumOf(PlaytimeRecordSnapshot::durationMillis)
        val estimatedEnd = start.coerceAtMost(Long.MAX_VALUE - millis) + millis
        return maxOf(recordedEnd ?: estimatedEnd, estimatedEnd)
    }
}
