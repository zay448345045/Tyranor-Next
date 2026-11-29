package com.tyranor.next.core.game.playtime

import java.io.DataInputStream
import java.io.DataOutputStream
import java.time.LocalDate

/** 检查点的二进制格式，可独立于 Android 文件接口读写。 */
internal object PlaytimeCheckpointCodec {
    private const val MAGIC_V1 = 0x54595054
    private const val MAGIC_V2 = 0x54595055
    private const val WALL_TIMES_EXTENSION = 1
    private val validEpochDays = LocalDate.MIN.toEpochDay()..LocalDate.MAX.toEpochDay()

    fun write(output: DataOutputStream, snapshot: PlaytimeRecordSnapshot) {
        output.writeInt(MAGIC_V2)
        output.writeUTF(snapshot.recordId)
        output.writeUTF(snapshot.sessionId)
        output.writeUTF(snapshot.gameUri)
        output.writeLong(snapshot.durationMillis.coerceAtLeast(0))
        output.writeLong(snapshot.sessionOrderMillis)
        output.writeBoolean(snapshot.closed)
        output.writeInt(snapshot.processId)
        output.writeInt(snapshot.days.size)
        for (day in snapshot.days) {
            output.writeLong(day.epochDay)
            output.writeLong(day.millis)
        }
        // Older readers stop at the daily entries and can still import the order key and active time.
        if (snapshot.wallStartedAtMillis != null || snapshot.endedAtMillis != null) {
            output.writeByte(WALL_TIMES_EXTENSION)
            output.writeBoolean(snapshot.wallStartedAtMillis != null)
            snapshot.wallStartedAtMillis?.let(output::writeLong)
            output.writeBoolean(snapshot.endedAtMillis != null)
            snapshot.endedAtMillis?.let(output::writeLong)
        }
    }

    fun read(input: DataInputStream): PlaytimeRecordSnapshot {
        val magic = input.readInt()
        require(magic == MAGIC_V1 || magic == MAGIC_V2)
        val record = PlaytimeRecordSnapshot(
            recordId = input.readUTF(),
            sessionId = input.readUTF(),
            gameUri = input.readUTF(),
            durationMillis = input.readLong().coerceAtLeast(0),
            sessionOrderMillis = input.readLong(),
            closed = input.readBoolean(),
            processId = input.readInt(),
        )
        if (magic == MAGIC_V1) return record
        val days = readDays(input, record.durationMillis)
        val extension = input.read()
        if (extension == -1) return record.copy(days = days)
        require(extension == WALL_TIMES_EXTENSION)
        return record.copy(
            days = days,
            wallStartedAtMillis = if (input.readBoolean()) input.readLong() else null,
            endedAtMillis = if (input.readBoolean()) input.readLong() else null,
        )
    }

    private fun readDays(input: DataInputStream, totalMillis: Long): List<PlaytimeDay> = buildList {
        val count = input.readInt()
        require(count >= 0)
        val seen = mutableSetOf<Long>()
        var remaining = totalMillis
        repeat(count) {
            val epochDay = input.readLong()
            val millis = input.readLong()
            require(epochDay in validEpochDays && seen.add(epochDay))
            require(millis in 1L..remaining)
            add(PlaytimeDay(epochDay, millis))
            remaining -= millis
        }
        // 无日明细的快照由历史聚合按记录开始日处理。
        require(count == 0 || remaining == 0L)
    }
}
