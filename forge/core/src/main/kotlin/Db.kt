package com.fileforge.core

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

enum class JobState { PENDING, RUNNING, COMPLETED, WARNINGS, FAILED, CANCELLED, INTERRUPTED;
    val done get() = this != PENDING && this != RUNNING }

@Entity(tableName = "jobs", indices = [Index("state"), Index("created")])
data class JobRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val tool: String,
    val inputs: List<String>,
    val inputNames: List<String>,
    val args: Map<String, String>,
    val outName: String,
    val state: JobState = JobState.PENDING,
    val progress: Float = 0f,
    val message: String = "",
    val error: String = "",
    val detail: String = "",
    val outputs: List<String> = emptyList(),
    val outputNames: List<String> = emptyList(),
    val inSize: Long = 0,
    val outSize: Long = 0,
    val engineVersion: String = "",
    val created: Long = System.currentTimeMillis(),
    val started: Long = 0,
    val finished: Long = 0,
)

@Entity(tableName = "favourites")
data class Favourite(@PrimaryKey val tool: String)

@Dao
interface JobDao {
    @Insert suspend fun add(job: JobRow): Long
    @Update suspend fun update(job: JobRow)
    @Query("SELECT * FROM jobs ORDER BY id DESC LIMIT 300") fun all(): Flow<List<JobRow>>
    @Query("SELECT * FROM jobs WHERE id = :id") suspend fun get(id: Long): JobRow?
    @Query("SELECT * FROM jobs WHERE id = :id") fun watch(id: Long): Flow<JobRow?>
    @Query("SELECT * FROM jobs WHERE state = 'PENDING' ORDER BY id LIMIT 1") suspend fun next(): JobRow?
    @Query("UPDATE jobs SET progress = :p, message = :m WHERE id = :id AND state = 'RUNNING'")
    suspend fun progress(id: Long, p: Float, m: String)
    @Query("UPDATE jobs SET state = 'RUNNING', started = :now WHERE id = :id AND state = 'PENDING'")
    suspend fun claim(id: Long, now: Long): Int
    @Query("UPDATE jobs SET state = 'CANCELLED', finished = :now WHERE id = :id AND state = 'PENDING'")
    suspend fun cancelPending(id: Long, now: Long): Int
    @Query("UPDATE jobs SET state = 'INTERRUPTED', error = :why, finished = :now WHERE state IN ('RUNNING','PENDING')")
    suspend fun interruptAll(why: String, now: Long)
    @Query("DELETE FROM jobs WHERE state NOT IN ('RUNNING','PENDING')") suspend fun clear()
    @Query("SELECT * FROM favourites") fun favourites(): Flow<List<Favourite>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun favourite(f: Favourite)
    @Delete suspend fun unfavourite(f: Favourite)
}

class Converters {
    @TypeConverter fun list(v: List<String>): String = org.json.JSONArray(v).toString()
    @TypeConverter fun unlist(v: String): List<String> = org.json.JSONArray(v).let { a -> List(a.length()) { a.getString(it) } }
    @TypeConverter fun map(v: Map<String, String>): String = org.json.JSONObject(v).toString()
    @TypeConverter fun unmap(v: String): Map<String, String> =
        org.json.JSONObject(v).let { o -> o.keys().asSequence().associateWith { o.getString(it) } }
}

@Database(entities = [JobRow::class, Favourite::class], version = 1, exportSchema = false)
@TypeConverters(Converters::class)
abstract class ForgeDb : RoomDatabase() {
    abstract fun jobs(): JobDao
    companion object {
        fun open(c: Context) = Room.databaseBuilder(c, ForgeDb::class.java, "forge.db").build()
    }
}
