package com.tacnav

import android.app.Application
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow

enum class WaypointCategory(val label: String, val hex: String) {
    GENERAL("일반", "#E89B3C"),
    RALLY("집결", "#79C7C9"),
    OBSERVE("관측", "#9DB87A"),
    HAZARD("위험", "#E06C61"),
    SUPPLY("보급", "#D9B44A"),
    WATER("수자원", "#5DA9E9");

    companion object {
        fun parse(raw: String?): WaypointCategory =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) || it.label == raw } ?: GENERAL
    }
}

@Entity
data class Waypoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val createdAt: Long = System.currentTimeMillis(),
    val category: String = WaypointCategory.GENERAL.name,
    val note: String = "",
    val radiusMeters: Int = 0,
    val isHome: Boolean = false,
) {
    fun point() = GeoPoint(latitude, longitude)
    fun categoryEnum() = WaypointCategory.parse(category)
}

@Entity
data class Track(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long = System.currentTimeMillis(),
    val endedAt: Long? = null,
    val interrupted: Boolean = false,
    val name: String = "",
)

@Entity(
    foreignKeys = [ForeignKey(entity = Track::class, parentColumns = ["id"], childColumns = ["trackId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("trackId")],
)
data class TrackPoint(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val trackId: Long,
    val latitude: Double,
    val longitude: Double,
    val time: Long,
    val accuracy: Float,
    val segment: Int,
) {
    fun point() = GeoPoint(latitude, longitude)
}

data class TrackSummary(
    val trackId: Long,
    val pointCount: Int,
    val lastTime: Long?,
    val minAccuracy: Float?,
    val maxAccuracy: Float?,
    val avgAccuracy: Float?,
)

data class ImportedTrack(
    val name: String = "",
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val interrupted: Boolean = false,
    val segments: List<List<GeoPoint>>,
)

val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE Waypoint ADD COLUMN category TEXT NOT NULL DEFAULT 'GENERAL'")
        db.execSQL("ALTER TABLE Waypoint ADD COLUMN note TEXT NOT NULL DEFAULT ''")
        db.execSQL("ALTER TABLE Waypoint ADD COLUMN radiusMeters INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE Waypoint ADD COLUMN isHome INTEGER NOT NULL DEFAULT 0")
        db.execSQL("ALTER TABLE Track ADD COLUMN name TEXT NOT NULL DEFAULT ''")
    }
}

@Dao
interface NavDao {
    @Query("SELECT * FROM Waypoint ORDER BY isHome DESC, createdAt DESC")
    fun waypoints(): Flow<List<Waypoint>>

    @Query("SELECT * FROM Waypoint ORDER BY isHome DESC, createdAt DESC")
    suspend fun exportWaypoints(): List<Waypoint>

    @Query("SELECT * FROM Track ORDER BY startedAt DESC")
    suspend fun exportTracks(): List<Track>

    @Query("SELECT * FROM TrackPoint ORDER BY trackId, time, id")
    suspend fun exportPoints(): List<TrackPoint>

    @Query("SELECT * FROM TrackPoint WHERE trackId = :trackId ORDER BY time, id")
    suspend fun pointsForTrack(trackId: Long): List<TrackPoint>

    @Query("SELECT COUNT(*) FROM TrackPoint")
    suspend fun pointCount(): Long

    @Query(
        "SELECT trackId, COUNT(*) AS pointCount, MAX(time) AS lastTime, " +
            "MIN(accuracy) AS minAccuracy, MAX(accuracy) AS maxAccuracy, AVG(accuracy) AS avgAccuracy " +
            "FROM TrackPoint GROUP BY trackId",
    )
    fun trackSummaries(): Flow<List<TrackSummary>>

    @Insert suspend fun insertWaypoint(point: Waypoint): Long
    @Update suspend fun updateWaypoint(point: Waypoint)
    @Delete suspend fun deleteWaypoint(point: Waypoint)
    @Query("UPDATE Waypoint SET isHome = 0 WHERE isHome = 1")
    suspend fun clearHomeWaypoints()

    @Insert suspend fun insertTrack(track: Track): Long
    @Update suspend fun updateTrack(track: Track)
    @Insert suspend fun insertPoint(point: TrackPoint)

    @Query("SELECT * FROM Track ORDER BY startedAt DESC")
    fun tracks(): Flow<List<Track>>

    // Cap live map overlay query to latest 10,000 points; full summaries & per-track loading are exact.
    @Query("SELECT * FROM (SELECT * FROM TrackPoint ORDER BY id DESC LIMIT 10000) ORDER BY trackId, time, id")
    fun points(): Flow<List<TrackPoint>>

    @Query("UPDATE Track SET endedAt = :end WHERE id = :id")
    suspend fun finishTrack(id: Long, end: Long)

    @Query("UPDATE Track SET endedAt = :now, interrupted = 1 WHERE endedAt IS NULL")
    suspend fun interruptOpenTracks(now: Long)

    @Delete suspend fun deleteTrack(track: Track)

    @Transaction
    suspend fun setHomeWaypoint(id: Long) {
        clearHomeWaypoints()
        exportWaypoints().firstOrNull { it.id == id }?.let { updateWaypoint(it.copy(isHome = true)) }
    }

    @Transaction
    suspend fun importWaypoints(points: List<Waypoint>) {
        points.forEach { insertWaypoint(it) }
    }

    @Transaction
    suspend fun importData(points: List<Waypoint>, tracks: List<List<List<GeoPoint>>>) {
        importRichData(points, tracks.map { ImportedTrack(segments = it) })
    }

    @Transaction
    suspend fun importRichData(points: List<Waypoint>, tracks: List<ImportedTrack>) {
        points.forEach { insertWaypoint(it) }
        tracks.forEach { track ->
            val now = System.currentTimeMillis()
            val start = track.startedAt?.takeIf { it > 0 } ?: now
            val end = track.endedAt?.takeIf { it >= start } ?: start
            val id = insertTrack(
                Track(
                    startedAt = start,
                    endedAt = end,
                    interrupted = track.interrupted,
                    name = track.name.take(80),
                ),
            )
            var offset = 0L
            track.segments.forEachIndexed { segment, line ->
                line.forEach { p ->
                    insertPoint(
                        TrackPoint(
                            trackId = id,
                            latitude = p.latitude,
                            longitude = p.longitude,
                            time = start + offset++,
                            accuracy = -1f,
                            segment = segment,
                        ),
                    )
                }
            }
        }
    }
}

@Database(entities = [Waypoint::class, Track::class, TrackPoint::class], version = 2, exportSchema = true)
abstract class NavDatabase : RoomDatabase() {
    abstract fun dao(): NavDao
}

class TacApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val recovery by lazy { appScope.async { database.dao().interruptOpenTracks(System.currentTimeMillis()) } }
    val database by lazy {
        Room.databaseBuilder(this, NavDatabase::class.java, "navigation.db")
            .addMigrations(MIGRATION_1_2)
            .build()
    }
    val settings by lazy { SettingsStore(this) }
    val maps by lazy { MapPackStore(this) }
    val dem by lazy { DemStore(this) }
}
