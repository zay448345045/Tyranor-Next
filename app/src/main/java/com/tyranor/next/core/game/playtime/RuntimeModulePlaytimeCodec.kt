package com.tyranor.next.core.game.playtime

import android.util.JsonReader
import android.util.JsonToken
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStreamReader
import java.nio.charset.CodingErrorAction
import java.time.Instant
import java.time.LocalDate

internal const val RUNTIME_MODULE_PLAYTIME_MAX_BYTES = 4 * 1024 * 1024
private const val MAX_RECORDS = 16_384
private const val MAX_DAYS = 32_768
private const val MAX_SEGMENT_MILLIS = 366L * 24 * 60 * 60 * 1_000
private val recordIdPattern = Regex("[A-Za-z0-9_-]{1,160}")
private val validEpochDays = LocalDate.of(1, 1, 1).toEpochDay()..LocalDate.of(9999, 12, 31).toEpochDay()
private val validWallTimes = Instant.parse("0001-01-01T00:00:00Z").toEpochMilli()..
    Instant.parse("9999-12-31T23:59:59.999Z").toEpochMilli()

internal data class RuntimeModulePlaytimeRecord(
    val recordId: String,
    val sessionId: String,
    val durationMillis: Long,
    val sessionOrderMillis: Long,
    val wallStartedAtMillis: Long,
    val endedAtMillis: Long,
    val days: List<PlaytimeDay>,
)

/** The reader enforces the protocol while streaming the already size-bounded file. */
internal fun decodeRuntimeModulePlaytime(bytes: ByteArray): List<RuntimeModulePlaytimeRecord>? {
    if (bytes.isEmpty() || bytes.size > RUNTIME_MODULE_PLAYTIME_MAX_BYTES) return null
    val utf8 = Charsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)
    return try {
        JsonReader(InputStreamReader(ByteArrayInputStream(bytes), utf8)).use { reader ->
            RuntimeModulePlaytimeDecoder(reader).read()
        }
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IllegalStateException) {
        null
    } catch (_: ArithmeticException) {
        null
    }
}

private class RuntimeModulePlaytimeDecoder(private val reader: JsonReader) {
    private var remainingDays = MAX_DAYS

    fun read(): List<RuntimeModulePlaytimeRecord> {
        var version: Long? = null
        var records: List<RuntimeModulePlaytimeRecord>? = null
        reader.readFields { field ->
            when (field) {
                "version" -> version = reader.readInteger().also { require(it == 1L) }
                "records" -> records = readRecords()
                else -> error("Unknown playtime document field")
            }
        }
        require(version == 1L && reader.peek() == JsonToken.END_DOCUMENT)
        return requireNotNull(records)
    }

    private fun readRecords(): List<RuntimeModulePlaytimeRecord> {
        val ids = HashSet<String>()
        val sessions = HashMap<String, Pair<Long, Long>>()
        var totalMillis = 0L
        return buildList {
            reader.beginArray()
            while (reader.hasNext()) {
                require(size < MAX_RECORDS)
                val record = readRecord()
                require(ids.add(record.recordId))
                val identity = record.sessionOrderMillis to record.wallStartedAtMillis
                require(sessions.getOrPut(record.sessionId) { identity } == identity)
                totalMillis = Math.addExact(totalMillis, record.durationMillis)
                add(record)
            }
            reader.endArray()
        }
    }

    private fun readRecord(): RuntimeModulePlaytimeRecord {
        var recordId: String? = null
        var sessionId: String? = null
        var durationMillis: Long? = null
        var sessionOrderMillis: Long? = null
        var wallStartedAtMillis: Long? = null
        var endedAtMillis: Long? = null
        var days: List<PlaytimeDay>? = null
        reader.readFields { field ->
            when (field) {
                "recordId" -> recordId = reader.readId()
                "sessionId" -> sessionId = reader.readId()
                "durationMillis" -> durationMillis = reader.readInteger()
                "sessionOrderMillis" -> sessionOrderMillis = reader.readInteger()
                "wallStartedAtMillis" -> wallStartedAtMillis = reader.readInteger()
                "endedAtMillis" -> endedAtMillis = reader.readInteger()
                "days" -> days = readDays()
                else -> error("Unknown playtime record field")
            }
        }
        val duration = requireNotNull(durationMillis)
        val order = requireNotNull(sessionOrderMillis)
        val startedAt = requireNotNull(wallStartedAtMillis)
        val endedAt = requireNotNull(endedAtMillis)
        val daily = requireNotNull(days)
        require(duration in 1L..MAX_SEGMENT_MILLIS)
        require(startedAt in validWallTimes && endedAt in validWallTimes)
        require(order in maxOf(1L, startedAt)..validWallTimes.last)
        require(daily.fold(0L) { sum, day -> Math.addExact(sum, day.millis) } == duration)
        return RuntimeModulePlaytimeRecord(
            requireNotNull(recordId), requireNotNull(sessionId), duration, order,
            startedAt, endedAt, daily,
        )
    }

    private fun readDays(): List<PlaytimeDay> {
        val seen = HashSet<Long>()
        return buildList {
            reader.beginArray()
            while (reader.hasNext()) {
                require(remainingDays-- > 0)
                var epochDay: Long? = null
                var millis: Long? = null
                reader.readFields { field ->
                    when (field) {
                        "epochDay" -> epochDay = reader.readInteger()
                        "millis" -> millis = reader.readInteger()
                        else -> error("Unknown playtime day field")
                    }
                }
                val date = requireNotNull(epochDay)
                val duration = requireNotNull(millis)
                require(date in validEpochDays && seen.add(date) && duration > 0L)
                add(PlaytimeDay(date, duration))
            }
            reader.endArray()
        }
    }

    private fun JsonReader.readId(): String {
        require(peek() == JsonToken.STRING)
        return nextString().also { require(recordIdPattern.matches(it)) }
    }

    private fun JsonReader.readInteger(): Long {
        require(peek() == JsonToken.NUMBER)
        return nextString().toLong()
    }

    private inline fun JsonReader.readFields(readField: (String) -> Unit) {
        val fields = HashSet<String>()
        beginObject()
        while (hasNext()) {
            val field = nextName()
            require(fields.add(field))
            readField(field)
        }
        endObject()
    }
}
