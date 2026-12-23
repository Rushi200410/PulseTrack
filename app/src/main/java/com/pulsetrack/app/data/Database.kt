package com.pulsetrack.app.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

/** Detailed sessions recorded by the accessibility service. */
@Entity(tableName = "sessions", indices = [Index("startTime")])
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val packageName: String,
    val category: String,
    val subActivity: String,
    val startTime: Long,
    val endTime: Long,
    val durationMs: Long,
    val scrollOrItemCount: Int,
    val avgVolume: Int,
    val peakVolume: Int,
)

/** Baseline foreground intervals imported from UsageStatsManager. */
@Entity(tableName = "usage", primaryKeys = ["packageName", "startTime"], indices = [Index("startTime")])
data class UsageEntity(val packageName: String, val startTime: Long, val endTime: Long)

@Entity(tableName = "bluetooth")
data class BtEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val address: String,
    val name: String,
    val type: String,
    val startTime: Long,
    val endTime: Long? = null,
)

@Entity(tableName = "battery", indices = [Index("time")])
data class BatteryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long,
    val level: Int,
    val charging: Boolean,
    val brightness: Int,
)

@Entity(tableName = "tasks", indices = [Index(value = ["day", "title"], unique = true)])
data class TaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val day: Long,
    val title: String,
    val source: String,
    val done: Boolean = false,
    val targetPackage: String? = null,
    val category: String? = null,
    val targetMinutes: Int = 0,
)

@Entity(tableName = "reports")
data class ReportEntity(@PrimaryKey val day: Long, val text: String)

@Dao
interface PulseDao {
    @Insert suspend fun insertSessions(rows: List<SessionEntity>)
    @Query("SELECT * FROM sessions WHERE endTime > :from AND startTime < :to ORDER BY startTime")
    fun sessions(from: Long, to: Long): Flow<List<SessionEntity>>

    @Query("DELETE FROM usage WHERE startTime >= :from AND startTime < :to")
    suspend fun deleteUsage(from: Long, to: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertUsage(rows: List<UsageEntity>)
    @Transaction
    suspend fun replaceUsage(from: Long, to: Long, rows: List<UsageEntity>) {
        deleteUsage(from, to)
        insertUsage(rows)
    }
    @Query("SELECT * FROM usage WHERE endTime > :from AND startTime < :to ORDER BY startTime")
    fun usage(from: Long, to: Long): Flow<List<UsageEntity>>

    @Insert suspend fun insertBt(row: BtEntity)
    @Query("SELECT COUNT(*) FROM bluetooth WHERE address = :address AND endTime IS NULL")
    suspend fun openBtCount(address: String): Int
    @Query("UPDATE bluetooth SET endTime = :end WHERE address = :address AND endTime IS NULL")
    suspend fun closeBt(address: String, end: Long)
    @Query("UPDATE bluetooth SET endTime = MAX(startTime, :end) WHERE endTime IS NULL")
    suspend fun closeAllBt(end: Long)
    @Query("SELECT * FROM bluetooth WHERE (endTime IS NULL OR endTime > :from) AND startTime < :to ORDER BY startTime")
    fun bluetooth(from: Long, to: Long): Flow<List<BtEntity>>

    @Insert suspend fun insertBattery(row: BatteryEntity)
    @Query("SELECT * FROM battery WHERE time >= :from AND time < :to ORDER BY time")
    fun battery(from: Long, to: Long): Flow<List<BatteryEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertTasks(rows: List<TaskEntity>)
    @Query("SELECT * FROM tasks WHERE day = :day ORDER BY done, id")
    fun tasks(day: Long): Flow<List<TaskEntity>>
    @Query("UPDATE tasks SET done = NOT done WHERE id = :id") suspend fun toggleTask(id: Long)
    @Query("DELETE FROM tasks WHERE id = :id") suspend fun deleteTask(id: Long)

    @Query("DELETE FROM sessions WHERE endTime < :time") suspend fun pruneSessions(time: Long)
    @Query("DELETE FROM usage WHERE endTime < :time") suspend fun pruneUsage(time: Long)
    @Query("DELETE FROM bluetooth WHERE endTime < :time") suspend fun pruneBt(time: Long)
    @Query("DELETE FROM battery WHERE time < :time") suspend fun pruneBattery(time: Long)
    @Query("DELETE FROM tasks WHERE day < :day") suspend fun pruneTasks(day: Long)
    @Query("DELETE FROM reports WHERE day < :day") suspend fun pruneReports(day: Long)

    @Transaction
    suspend fun prune(time: Long, day: Long) {
        pruneSessions(time)
        pruneUsage(time)
        pruneBt(time)
        pruneBattery(time)
        pruneTasks(day)
        pruneReports(day)
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun saveReport(row: ReportEntity)
    @Query("SELECT * FROM reports WHERE day = :day") fun report(day: Long): Flow<ReportEntity?>
}

@Database(
    entities = [SessionEntity::class, UsageEntity::class, BtEntity::class, BatteryEntity::class,
        TaskEntity::class, ReportEntity::class],
    version = 1,
    exportSchema = true, // schema history in app/schemas, needed to write future migrations
)
abstract class PulseDb : RoomDatabase() {
    abstract fun dao(): PulseDao

    companion object {
        fun create(context: Context): PulseDb =
            Room.databaseBuilder(context, PulseDb::class.java, "pulse.db").build()
    }
}
