package com.tyranor.next.core.game.playtime

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.tyranor.next.core.process.AppProcess
import com.tyranor.next.core.settings.AppStorageNames
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "playtime_records", indices = [Index(value = ["gameUri"])])
internal data class PlaytimeRecordEntity(
    @PrimaryKey val recordId: String,
    val sessionId: String,
    val gameUri: String,
    val durationMillis: Long,
    @ColumnInfo(name = "startedAtMillis") val sessionOrderMillis: Long,
    val wallStartedAtMillis: Long? = null,
    val endedAtMillis: Long? = null,
)

@Entity(
    tableName = "playtime_days",
    primaryKeys = ["recordId", "epochDay"],
    indices = [Index(value = ["gameUri"])],
)
internal data class PlaytimeDayEntity(
    val recordId: String,
    val gameUri: String,
    val epochDay: Long,
    val durationMillis: Long,
)

internal data class PlaytimeRecordWithDays(
    @Embedded val record: PlaytimeRecordEntity,
    @Relation(parentColumn = "recordId", entityColumn = "recordId")
    val days: List<PlaytimeDayEntity>,
)

@Dao
internal abstract class PlaytimeRecordDao {
    @Query("SELECT * FROM playtime_records WHERE gameUri = :gameUri")
    abstract fun observeGame(gameUri: String): Flow<List<PlaytimeRecordEntity>>

    @Transaction
    @Query("SELECT * FROM playtime_records WHERE gameUri = :gameUri")
    abstract fun observeGameWithDays(gameUri: String): Flow<List<PlaytimeRecordWithDays>>

    @Query("SELECT * FROM playtime_records")
    abstract suspend fun all(): List<PlaytimeRecordEntity>

    @Query("SELECT * FROM playtime_records WHERE gameUri = :gameUri")
    abstract suspend fun readGame(gameUri: String): List<PlaytimeRecordEntity>

    @Upsert
    abstract suspend fun upsert(records: List<PlaytimeRecordEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertIfAbsent(record: PlaytimeRecordEntity)

    @Query(
        """
        UPDATE playtime_records SET
            durationMillis = MAX(durationMillis, :durationMillis),
            startedAtMillis = MIN(startedAtMillis, :sessionOrderMillis),
            wallStartedAtMillis = COALESCE(
                MIN(wallStartedAtMillis, :wallStartedAtMillis), wallStartedAtMillis, :wallStartedAtMillis
            ),
            endedAtMillis = CASE
                WHEN :endedAtMillis IS NOT NULL AND (endedAtMillis IS NULL OR :durationMillis >= durationMillis)
                THEN :endedAtMillis
                ELSE endedAtMillis
            END
        WHERE recordId = :recordId
        """,
    )
    abstract suspend fun advance(
        recordId: String,
        durationMillis: Long,
        sessionOrderMillis: Long,
        wallStartedAtMillis: Long?,
        endedAtMillis: Long?,
    )

    open suspend fun merge(record: PlaytimeRecordEntity) {
        insertIfAbsent(record)
        advance(
            record.recordId,
            record.durationMillis.coerceAtLeast(0),
            record.sessionOrderMillis,
            record.wallStartedAtMillis,
            record.endedAtMillis,
        )
    }
}

@Dao
internal abstract class PlaytimeDayDao {
    @Query("SELECT * FROM playtime_days WHERE recordId IN (:recordIds)")
    abstract suspend fun readForRecords(recordIds: List<String>): List<PlaytimeDayEntity>

    @Upsert
    abstract suspend fun upsert(days: List<PlaytimeDayEntity>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertIfAbsent(day: PlaytimeDayEntity)

    @Query(
        "UPDATE playtime_days SET durationMillis = MAX(durationMillis, :durationMillis) " +
            "WHERE recordId = :recordId AND epochDay = :epochDay",
    )
    abstract suspend fun advance(recordId: String, epochDay: Long, durationMillis: Long)

    open suspend fun merge(day: PlaytimeDayEntity) {
        insertIfAbsent(day)
        advance(day.recordId, day.epochDay, day.durationMillis)
    }
}

@Database(entities = [PlaytimeRecordEntity::class, PlaytimeDayEntity::class], version = 3, exportSchema = true)
internal abstract class GamePlaytimeDatabase : RoomDatabase() {
    abstract fun records(): PlaytimeRecordDao
    abstract fun days(): PlaytimeDayDao

    companion object {
        @Volatile private var instance: GamePlaytimeDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS playtime_days (
                        recordId TEXT NOT NULL,
                        gameUri TEXT NOT NULL,
                        epochDay INTEGER NOT NULL,
                        durationMillis INTEGER NOT NULL,
                        PRIMARY KEY (recordId, epochDay)
                    )
                    """.trimIndent(),
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_playtime_days_gameUri ON playtime_days (gameUri)")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE playtime_records ADD COLUMN wallStartedAtMillis INTEGER")
                db.execSQL("ALTER TABLE playtime_records ADD COLUMN endedAtMillis INTEGER")
            }
        }

        fun get(context: Context): GamePlaytimeDatabase {
            check(AppProcess.isMain(context)) { "Playtime database is main-process only" }
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    GamePlaytimeDatabase::class.java,
                    AppStorageNames.GAME_PLAYTIME_DATABASE,
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                    .build()
                    .also { instance = it }
            }
        }
    }
}

internal fun PlaytimeRecordSnapshot.toRecordEntity() = PlaytimeRecordEntity(
    recordId = recordId,
    sessionId = sessionId,
    gameUri = gameUri,
    durationMillis = durationMillis,
    sessionOrderMillis = sessionOrderMillis,
    wallStartedAtMillis = wallStartedAtMillis,
    endedAtMillis = endedAtMillis,
)

internal fun PlaytimeRecordSnapshot.toDayEntity(day: PlaytimeDay) = PlaytimeDayEntity(
    recordId = recordId,
    gameUri = gameUri,
    epochDay = day.epochDay,
    durationMillis = day.millis,
)

internal fun PlaytimeRecordEntity.toSnapshot(closed: Boolean = false, processId: Int = 0) =
    PlaytimeRecordSnapshot(
        recordId,
        sessionId,
        gameUri,
        durationMillis,
        sessionOrderMillis,
        closed,
        processId,
        wallStartedAtMillis = wallStartedAtMillis,
        endedAtMillis = endedAtMillis,
    )

