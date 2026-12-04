package com.tyranor.next.core.game.playtime

import androidx.room.withTransaction
import java.security.MessageDigest

internal fun runtimeModulePlaytimeSnapshots(
    gameUri: String,
    packageName: String,
    records: List<RuntimeModulePlaytimeRecord>,
): List<PlaytimeRecordSnapshot> {
    val scope = MessageDigest.getInstance("SHA-256")
        .digest("$packageName\u0000$gameUri".toByteArray(Charsets.UTF_8))
        .toHexString()
    // Built-in checkpoint IDs never contain colons.
    val namespace = "runtime:$scope:"
    return records.map { record ->
        PlaytimeRecordSnapshot(
            recordId = namespace + record.recordId,
            sessionId = namespace + record.sessionId,
            gameUri = gameUri,
            durationMillis = record.durationMillis,
            sessionOrderMillis = record.sessionOrderMillis,
            closed = false,
            processId = 0,
            days = record.days,
            wallStartedAtMillis = record.wallStartedAtMillis,
            endedAtMillis = record.endedAtMillis,
        )
    }
}

internal suspend fun GamePlaytimeDatabase.importRuntimeModuleSnapshots(
    gameUri: String,
    snapshots: List<PlaytimeRecordSnapshot>,
    isCurrentBinding: () -> Boolean,
): Boolean = try {
    withTransaction {
        if (!isCurrentBinding()) return@withTransaction false
        val existing = records().readGame(gameUri).associateBy(PlaytimeRecordEntity::recordId)
        val matchingIds = snapshots.mapNotNull { snapshot ->
            existing[snapshot.recordId]?.takeIf { it.durationMillis <= snapshot.durationMillis }?.recordId
        }
        val existingDays = matchingIds.chunked(512)
            .flatMap { recordIds -> days().readForRecords(recordIds) }
            .groupBy(PlaytimeDayEntity::recordId)
            .mapValues { (_, rows) -> rows.associate { it.epochDay to it.durationMillis } }
        val updates = planRuntimeModulePlaytimeImport(existing, existingDays, snapshots)
            ?: return@withTransaction false
        if (updates.isNotEmpty()) {
            records().upsert(updates.map(PlaytimeRecordSnapshot::toRecordEntity))
            days().upsert(updates.flatMap { snapshot -> snapshot.days.map(snapshot::toDayEntity) })
        }
        // Throw inside the transaction so a binding change rolls back both tables.
        if (!isCurrentBinding()) throw BindingChanged()
        true
    }
} catch (_: BindingChanged) {
    false
}

private class BindingChanged : RuntimeException()

/** Computes the whole batch before writing any rows. A conflict rejects the entire file. */
internal fun planRuntimeModulePlaytimeImport(
    existing: Map<String, PlaytimeRecordEntity>,
    existingDays: Map<String, Map<Long, Long>>,
    snapshots: List<PlaytimeRecordSnapshot>,
): List<PlaytimeRecordSnapshot>? {
    val existingSessions = existing.values.associateBy(PlaytimeRecordEntity::sessionId)
    var availableMillis = Long.MAX_VALUE
    for (record in existing.values) {
        if (record.durationMillis !in 0L..availableMillis) return null
        availableMillis -= record.durationMillis
    }
    val updates = ArrayList<PlaytimeRecordSnapshot>()
    for (snapshot in snapshots) {
        val existingSession = existingSessions[snapshot.sessionId]
        if (existingSession != null &&
            (existingSession.sessionOrderMillis != snapshot.sessionOrderMillis ||
                existingSession.wallStartedAtMillis != snapshot.wallStartedAtMillis)
        ) return null

        val previous = existing[snapshot.recordId]
        if (previous != null) {
            if (previous.sessionId != snapshot.sessionId) return null
            if (snapshot.durationMillis < previous.durationMillis) continue
            val knownDays = existingDays[snapshot.recordId].orEmpty()
            val incomingDays = snapshot.days.associate { it.epochDay to it.millis }
            if (snapshot.durationMillis == previous.durationMillis) {
                if (incomingDays != knownDays) return null
                continue
            }
            if (knownDays.any { (day, millis) -> incomingDays.getOrDefault(day, 0L) < millis }) return null
        }
        val increase = snapshot.durationMillis - (previous?.durationMillis ?: 0L)
        if (increase !in 1L..availableMillis) return null
        availableMillis -= increase
        updates.add(snapshot)
    }
    return updates
}
