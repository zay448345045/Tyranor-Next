package com.tyranor.next.core.game.playtime

import android.content.Context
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
    val startedAtMillis: Long,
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

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    abstract suspend fun insertIfAbsent(record: PlaytimeRecordEntity)

    @Query(
        "UPDATE playtime_records SET durationMillis = MAX(durationMillis, :durationMillis), " +
            "startedAtMillis = MIN(startedAtMillis, :startedAtMillis) WHERE recordId = :recordId",
    )
    abstract suspend fun advance(recordId: String, durationMillis: Long, startedAtMillis: Long)

    open suspend fun merge(record: PlaytimeRecordEntity) {
        insertIfAbsent(record)
        advance(record.recordId, record.durationMillis.coerceAtLeast(0), record.startedAtMillis)
    }
}

@Dao
internal abstract class PlaytimeDayDao {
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

@Database(entities = [PlaytimeRecordEntity::class, PlaytimeDayEntity::class], version = 2, exportSchema = true)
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

        fun get(context: Context): GamePlaytimeDatabase {
            check(AppProcess.isMain(context)) { "Playtime database is main-process only" }
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    GamePlaytimeDatabase::class.java,
                    AppStorageNames.GAME_PLAYTIME_DATABASE,
                )
                    .addMigrations(MIGRATION_1_2)
                    .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                    .build()
                    .also { instance = it }
            }
        }
    }
}

internal fun PlaytimeRecordEntity.toSnapshot(closed: Boolean = false, processId: Int = 0) =
    PlaytimeRecordSnapshot(recordId, sessionId, gameUri, durationMillis, startedAtMillis, closed, processId)

