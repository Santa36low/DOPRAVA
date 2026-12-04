package cz.santa36low.doprava

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

data class ActivityRecord(
    val id: Long,
    val type: String,
    val start: Long,
    val end: Long?,
    val note: String,
    val startLat: Double? = null,
    val startLon: Double? = null,
    val endLat: Double? = null,
    val endLon: Double? = null,
    val startPlace: String? = null,
    val endPlace: String? = null,
    val company: String? = null
)
data class FuelRecord(val id: Long, val liters: Double, val time: Long, val latitude: Double?, val longitude: Double?)

class Database(context: Context) : SQLiteOpenHelper(context, "doprava.db", null, 5) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE activities(id INTEGER PRIMARY KEY AUTOINCREMENT, type TEXT NOT NULL, start_time INTEGER NOT NULL, end_time INTEGER, start_lat REAL, start_lon REAL, end_lat REAL, end_lon REAL, start_place TEXT, end_place TEXT, company TEXT, note TEXT DEFAULT '')")
        db.execSQL("CREATE TABLE fuel(id INTEGER PRIMARY KEY AUTOINCREMENT, liters REAL NOT NULL, time INTEGER NOT NULL, lat REAL, lon REAL)")
        db.execSQL("CREATE TABLE route_points(id INTEGER PRIMARY KEY AUTOINCREMENT, activity_id INTEGER NOT NULL, time INTEGER NOT NULL, lat REAL NOT NULL, lon REAL NOT NULL)")
        db.execSQL("CREATE TABLE pauses(id INTEGER PRIMARY KEY AUTOINCREMENT, activity_id INTEGER NOT NULL, start_time INTEGER NOT NULL, end_time INTEGER)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_route_activity_time ON route_points(activity_id, time)")
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) db.execSQL("CREATE TABLE IF NOT EXISTS pauses(id INTEGER PRIMARY KEY AUTOINCREMENT, activity_id INTEGER NOT NULL, start_time INTEGER NOT NULL, end_time INTEGER)")
        if (oldVersion < 3) db.execSQL("CREATE INDEX IF NOT EXISTS idx_route_activity_time ON route_points(activity_id, time)")
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE activities ADD COLUMN start_place TEXT")
            db.execSQL("ALTER TABLE activities ADD COLUMN end_place TEXT")
        }
        if (oldVersion < 5) db.execSQL("ALTER TABLE activities ADD COLUMN company TEXT")
    }

    /**
     * Bezpečně sloučí cloudovou databázi do místní. Místní záznamy se nikdy nemažou.
     * Při kolizi ID činnosti dostane cloudový záznam nové lokální ID; trasy a pauzy
     * se připojí k tomuto novému ID. Opakovaná synchronizace nevytváří duplicity.
     */
    fun mergeFromFile(source: File) {
        require(source.exists() && source.length() > 0L) { "Cloudová databáze není dostupná." }
        val target = writableDatabase
        target.execSQL("ATTACH DATABASE ? AS cloud", arrayOf(source.absolutePath))
        try {
            target.beginTransaction()
            try {
                target.execSQL("CREATE TEMP TABLE IF NOT EXISTS cloud_activity_map(cloud_id INTEGER PRIMARY KEY, local_id INTEGER NOT NULL)")
                target.execSQL("DELETE FROM temp.cloud_activity_map")
                target.rawQuery(
                    "SELECT id,type,start_time,end_time,start_lat,start_lon,end_lat,end_lon,start_place,end_place,company,note FROM cloud.activities ORDER BY id",
                    null
                ).use { c ->
                    while (c.moveToNext()) {
                        val cloudId = c.getLong(0)
                        val same = target.rawQuery(
                            """SELECT 1 FROM activities WHERE id=? AND type=? AND start_time=?
                               AND end_time IS ? AND start_lat IS ? AND start_lon IS ?
                               AND end_lat IS ? AND end_lon IS ? AND start_place IS ?
                               AND end_place IS ? AND company IS ? AND note IS ? LIMIT 1""",
                            arrayOf(
                                cloudId.toString(), c.getString(1), c.getLong(2).toString(),
                                if (c.isNull(3)) null else c.getLong(3).toString(),
                                if (c.isNull(4)) null else c.getDouble(4).toString(),
                                if (c.isNull(5)) null else c.getDouble(5).toString(),
                                if (c.isNull(6)) null else c.getDouble(6).toString(),
                                if (c.isNull(7)) null else c.getDouble(7).toString(),
                                if (c.isNull(8)) null else c.getString(8),
                                if (c.isNull(9)) null else c.getString(9),
                                if (c.isNull(10)) null else c.getString(10),
                                if (c.isNull(11)) null else c.getString(11)
                            )
                        ).use { it.moveToFirst() }
                        val localId = if (same) cloudId else {
                            val values = ContentValues().apply {
                                put("type", c.getString(1)); put("start_time", c.getLong(2))
                                if (c.isNull(3)) putNull("end_time") else put("end_time", c.getLong(3))
                                if (c.isNull(4)) putNull("start_lat") else put("start_lat", c.getDouble(4))
                                if (c.isNull(5)) putNull("start_lon") else put("start_lon", c.getDouble(5))
                                if (c.isNull(6)) putNull("end_lat") else put("end_lat", c.getDouble(6))
                                if (c.isNull(7)) putNull("end_lon") else put("end_lon", c.getDouble(7))
                                if (c.isNull(8)) putNull("start_place") else put("start_place", c.getString(8))
                                if (c.isNull(9)) putNull("end_place") else put("end_place", c.getString(9))
                                if (c.isNull(10)) putNull("company") else put("company", c.getString(10))
                                put("note", if (c.isNull(11)) "" else c.getString(11))
                            }
                            target.insertOrThrow("activities", null, values)
                        }
                        target.execSQL("INSERT OR REPLACE INTO temp.cloud_activity_map(cloud_id,local_id) VALUES(?,?)", arrayOf(cloudId, localId))
                    }
                }
                target.execSQL(
                    """INSERT INTO route_points(activity_id,time,lat,lon)
                       SELECT m.local_id,r.time,r.lat,r.lon FROM cloud.route_points r
                       JOIN temp.cloud_activity_map m ON m.cloud_id=r.activity_id
                       WHERE NOT EXISTS (SELECT 1 FROM route_points x WHERE x.activity_id=m.local_id
                         AND x.time=r.time AND x.lat=r.lat AND x.lon=r.lon)"""
                )
                target.execSQL(
                    """INSERT INTO pauses(activity_id,start_time,end_time)
                       SELECT m.local_id,p.start_time,p.end_time FROM cloud.pauses p
                       JOIN temp.cloud_activity_map m ON m.cloud_id=p.activity_id
                       WHERE NOT EXISTS (SELECT 1 FROM pauses x WHERE x.activity_id=m.local_id
                         AND x.start_time=p.start_time AND x.end_time IS p.end_time)"""
                )
                target.execSQL(
                    """INSERT INTO fuel(liters,time,lat,lon)
                       SELECT f.liters,f.time,f.lat,f.lon FROM cloud.fuel f
                       WHERE NOT EXISTS (SELECT 1 FROM fuel x WHERE x.liters=f.liters AND x.time=f.time
                         AND x.lat IS f.lat AND x.lon IS f.lon)"""
                )
                target.setTransactionSuccessful()
            } finally {
                target.endTransaction()
            }
        } finally {
            target.execSQL("DETACH DATABASE cloud")
        }
    }

    // Zajistí přesun všech potvrzených změn z WAL do hlavního souboru před exportem.
    fun checkpointForBackup() {
        writableDatabase.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
            if (cursor.moveToFirst() && cursor.getInt(0) != 0) {
                throw IllegalStateException("Databázi se nepodařilo bezpečně připravit k záloze")
            }
        }
    }

    private fun readActivity(c: android.database.Cursor) = ActivityRecord(
        id = c.getLong(0),
        type = c.getString(1),
        start = c.getLong(2),
        end = if (c.isNull(3)) null else c.getLong(3),
        note = c.getString(4) ?: "",
        startLat = if (c.isNull(5)) null else c.getDouble(5),
        startLon = if (c.isNull(6)) null else c.getDouble(6),
        endLat = if (c.isNull(7)) null else c.getDouble(7),
        endLon = if (c.isNull(8)) null else c.getDouble(8),
        startPlace = if (c.isNull(9)) null else c.getString(9),
        endPlace = if (c.isNull(10)) null else c.getString(10),
        company = if (c.isNull(11)) null else c.getString(11)
    )

    fun active(): ActivityRecord? = readableDatabase.rawQuery(
        "SELECT id,type,start_time,end_time,note,start_lat,start_lon,end_lat,end_lon,start_place,end_place,company FROM activities WHERE end_time IS NULL ORDER BY id DESC LIMIT 1", null
    ).use { if (!it.moveToFirst()) null else readActivity(it) }

    fun start(type: String, lat: Double?, lon: Double?, place: String? = null, company: String? = null, startTime: Long = System.currentTimeMillis()): Long {
        val v = ContentValues().apply {
            put("type", type); put("start_time", startTime)
            if (lat != null) put("start_lat", lat)
            if (lon != null) put("start_lon", lon)
            if (!place.isNullOrBlank()) put("start_place", place)
            if (!company.isNullOrBlank()) put("company", company)
        }
        return writableDatabase.insert("activities", null, v)
    }

    fun updateStartLocation(id: Long, lat: Double, lon: Double) {
        val v = ContentValues().apply { put("start_lat", lat); put("start_lon", lon) }
        writableDatabase.update("activities", v, "id=?", arrayOf(id.toString()))
    }

    fun updateStartPlace(id: Long, place: String) {
        val v = ContentValues().apply { put("start_place", place) }
        writableDatabase.update("activities", v, "id=?", arrayOf(id.toString()))
    }

    fun updateEndPlace(id: Long, place: String) {
        val v = ContentValues().apply { put("end_place", place) }
        writableDatabase.update("activities", v, "id=?", arrayOf(id.toString()))
    }

    fun finish(id: Long, lat: Double?, lon: Double?, place: String? = null, company: String? = null, endTime: Long = System.currentTimeMillis(), note: String = "") {
        val v = ContentValues().apply {
            put("end_time", endTime)
            put("note", note.trim())
            if (lat != null) put("end_lat", lat)
            if (lon != null) put("end_lon", lon)
            if (!place.isNullOrBlank()) put("end_place", place)
            if (!company.isNullOrBlank()) put("company", company)
        }
        writableDatabase.update("activities", v, "id=?", arrayOf(id.toString()))
    }

    fun activity(id: Long): ActivityRecord? = readableDatabase.rawQuery(
        "SELECT id,type,start_time,end_time,note,start_lat,start_lon,end_lat,end_lon,start_place,end_place,company FROM activities WHERE id=?",
        arrayOf(id.toString())
    ).use { if (!it.moveToFirst()) null else readActivity(it) }

    fun history(): List<ActivityRecord> = readableDatabase.rawQuery(
        "SELECT id,type,start_time,end_time,note,start_lat,start_lon,end_lat,end_lon,start_place,end_place,company FROM activities ORDER BY id DESC LIMIT 100", null
    ).use { c -> buildList { while (c.moveToNext()) add(readActivity(c)) } }



    fun updateActivity(id: Long, type: String, start: Long, end: Long?, startPlace: String?, endPlace: String?, company: String?, note: String) {
        val v = ContentValues().apply {
            put("type", type); put("start_time", start)
            if (end == null) putNull("end_time") else put("end_time", end)
            if (startPlace.isNullOrBlank()) putNull("start_place") else put("start_place", startPlace)
            if (endPlace.isNullOrBlank()) putNull("end_place") else put("end_place", endPlace)
            if (company.isNullOrBlank()) putNull("company") else put("company", company)
            put("note", note)
        }
        writableDatabase.update("activities", v, "id=?", arrayOf(id.toString()))
    }

    fun deleteActivity(id: Long) {
        writableDatabase.beginTransaction()
        try {
            writableDatabase.delete("route_points", "activity_id=?", arrayOf(id.toString()))
            writableDatabase.delete("pauses", "activity_id=?", arrayOf(id.toString()))
            writableDatabase.delete("activities", "id=?", arrayOf(id.toString()))
            writableDatabase.setTransactionSuccessful()
        } finally { writableDatabase.endTransaction() }
    }

    fun activePause(): Pair<Long, Long>? = readableDatabase.rawQuery(
        "SELECT id,start_time FROM pauses WHERE end_time IS NULL ORDER BY id DESC LIMIT 1", null
    ).use { if (it.moveToFirst()) it.getLong(0) to it.getLong(1) else null }

    fun startPause(activityId: Long) {
        val v = ContentValues().apply {
            put("activity_id", activityId)
            put("start_time", System.currentTimeMillis())
        }
        writableDatabase.insert("pauses", null, v)
    }

    fun pauseDurationMillis(activityId: Long): Long = readableDatabase.rawQuery(
        "SELECT COALESCE(SUM(COALESCE(end_time, ?) - start_time), 0) FROM pauses WHERE activity_id=?",
        arrayOf(System.currentTimeMillis().toString(), activityId.toString())
    ).use { if (it.moveToFirst()) it.getLong(0) else 0L }

    fun finishPause() {
        val v = ContentValues().apply { put("end_time", System.currentTimeMillis()) }
        writableDatabase.update("pauses", v, "end_time IS NULL", null)
    }

    fun latestPause(activityId: Long): Pair<Long, Long?>? =
        readableDatabase.rawQuery(
            "SELECT start_time,end_time FROM pauses WHERE activity_id=? ORDER BY id DESC LIMIT 1",
            arrayOf(activityId.toString())
        ).use { c ->
            if (c.moveToFirst()) c.getLong(0) to (if (c.isNull(1)) null else c.getLong(1)) else null
        }

    data class PauseRecord(val id: Long, val activityId: Long, val start: Long, val end: Long?)

    fun pausesForActivity(activityId: Long): List<PauseRecord> =
        readableDatabase.rawQuery(
            "SELECT id,activity_id,start_time,end_time FROM pauses WHERE activity_id=? ORDER BY start_time",
            arrayOf(activityId.toString())
        ).use { c -> buildList {
            while (c.moveToNext()) add(PauseRecord(c.getLong(0), c.getLong(1), c.getLong(2), if (c.isNull(3)) null else c.getLong(3)))
        } }

    fun pausesForDay(dayStart: Long, dayEnd: Long): List<PauseRecord> =
        readableDatabase.rawQuery(
            "SELECT id,activity_id,start_time,end_time FROM pauses WHERE start_time < ? AND COALESCE(end_time, ?) >= ? ORDER BY start_time",
            arrayOf(dayEnd.toString(), System.currentTimeMillis().toString(), dayStart.toString())
        ).use { c -> buildList {
            while (c.moveToNext()) add(PauseRecord(c.getLong(0), c.getLong(1), c.getLong(2), if (c.isNull(3)) null else c.getLong(3)))
        } }

    fun fuelLitersBetween(startTime: Long, endTime: Long): Double = readableDatabase.rawQuery(
        "SELECT COALESCE(SUM(liters), 0) FROM fuel WHERE time >= ? AND time < ?",
        arrayOf(startTime.toString(), endTime.toString())
    ).use { cursor -> if (cursor.moveToFirst()) cursor.getDouble(0) else 0.0 }

    fun addFuel(liters: Double, lat: Double?, lon: Double?) {
        val v = ContentValues().apply {
            put("liters", liters); put("time", System.currentTimeMillis())
            if (lat != null) put("lat", lat)
            if (lon != null) put("lon", lon)
        }
        writableDatabase.insert("fuel", null, v)
    }

    data class RoutePoint(val time: Long, val latitude: Double, val longitude: Double)

    fun addRoutePoint(activityId: Long, lat: Double, lon: Double, time: Long = System.currentTimeMillis()) {
        val v = ContentValues().apply {
            put("activity_id", activityId); put("time", time)
            put("lat", lat); put("lon", lon)
        }
        writableDatabase.insert("route_points", null, v)
    }

    fun routePoints(activityId: Long): List<RoutePoint> =
        readableDatabase.rawQuery(
            "SELECT time,lat,lon FROM route_points WHERE activity_id=? ORDER BY time",
            arrayOf(activityId.toString())
        ).use { c -> buildList {
            while (c.moveToNext()) add(RoutePoint(c.getLong(0), c.getDouble(1), c.getDouble(2)))
        } }

    fun allActivities(): List<ActivityRecord> = readableDatabase.rawQuery(
        "SELECT id,type,start_time,end_time,note,start_lat,start_lon,end_lat,end_lon,start_place,end_place,company FROM activities ORDER BY start_time",
        null
    ).use { c -> buildList { while (c.moveToNext()) add(readActivity(c)) } }

    /**
     * Import jedné činnosti z cloudu bez mazání místních dat.
     * Stejné záznamy sloučí podle ID a času; při kolizi ID jiné činnosti
     * vytvoří nové lokální ID. Trasy a pauzy se přidávají bez duplicit.
     */
    fun mergeCloudActivity(
        cloud: ActivityRecord,
        route: List<RoutePoint>,
        cloudPauses: List<PauseRecord>
    ) {
        val database = writableDatabase
        database.beginTransaction()
        try {
            val existing = activity(cloud.id)
            val localId = if (existing == null) {
                val values = ContentValues().apply {
                    put("id", cloud.id); put("type", cloud.type); put("start_time", cloud.start)
                    if (cloud.end == null) putNull("end_time") else put("end_time", cloud.end)
                    put("note", cloud.note)
                    cloud.startLat?.let { put("start_lat", it) }
                    cloud.startLon?.let { put("start_lon", it) }
                    cloud.endLat?.let { put("end_lat", it) }
                    cloud.endLon?.let { put("end_lon", it) }
                    cloud.startPlace?.let { put("start_place", it) }
                    cloud.endPlace?.let { put("end_place", it) }
                    cloud.company?.let { put("company", it) }
                }
                database.insertOrThrow("activities", null, values)
            } else if (existing.type == cloud.type && existing.start == cloud.start) {
                // Zachovej místní metadata; chybějící cloudová místa pouze doplň.
                val values = ContentValues().apply {
                    if (existing.end == null && cloud.end != null) put("end_time", cloud.end)
                    if (existing.note.isBlank() && cloud.note.isNotBlank()) put("note", cloud.note)
                    if (existing.startPlace.isNullOrBlank() && !cloud.startPlace.isNullOrBlank()) put("start_place", cloud.startPlace)
                    if (existing.endPlace.isNullOrBlank() && !cloud.endPlace.isNullOrBlank()) put("end_place", cloud.endPlace)
                    if (existing.company.isNullOrBlank() && !cloud.company.isNullOrBlank()) put("company", cloud.company)
                    if (existing.startLat == null && cloud.startLat != null) put("start_lat", cloud.startLat)
                    if (existing.startLon == null && cloud.startLon != null) put("start_lon", cloud.startLon)
                    if (existing.endLat == null && cloud.endLat != null) put("end_lat", cloud.endLat)
                    if (existing.endLon == null && cloud.endLon != null) put("end_lon", cloud.endLon)
                }
                if (values.size() > 0) database.update("activities", values, "id=?", arrayOf(cloud.id.toString()))
                cloud.id
            } else {
                val values = ContentValues().apply {
                    put("type", cloud.type); put("start_time", cloud.start)
                    if (cloud.end == null) putNull("end_time") else put("end_time", cloud.end)
                    put("note", cloud.note)
                    cloud.startLat?.let { put("start_lat", it) }
                    cloud.startLon?.let { put("start_lon", it) }
                    cloud.endLat?.let { put("end_lat", it) }
                    cloud.endLon?.let { put("end_lon", it) }
                    cloud.startPlace?.let { put("start_place", it) }
                    cloud.endPlace?.let { put("end_place", it) }
                    cloud.company?.let { put("company", it) }
                }
                database.insertOrThrow("activities", null, values)
            }

            route.forEach { point ->
                val exists = database.rawQuery(
                    "SELECT 1 FROM route_points WHERE activity_id=? AND time=? AND lat=? AND lon=? LIMIT 1",
                    arrayOf(localId.toString(), point.time.toString(), point.latitude.toString(), point.longitude.toString())
                ).use { it.moveToFirst() }
                if (!exists) {
                    val values = ContentValues().apply {
                        put("activity_id", localId); put("time", point.time)
                        put("lat", point.latitude); put("lon", point.longitude)
                    }
                    database.insert("route_points", null, values)
                }
            }
            cloudPauses.forEach { pause ->
                val exists = database.rawQuery(
                    "SELECT 1 FROM pauses WHERE activity_id=? AND start_time=? AND end_time IS ? LIMIT 1",
                    arrayOf(localId.toString(), pause.start.toString(), pause.end?.toString())
                ).use { it.moveToFirst() }
                if (!exists) {
                    val values = ContentValues().apply {
                        put("activity_id", localId); put("start_time", pause.start)
                        if (pause.end == null) putNull("end_time") else put("end_time", pause.end)
                    }
                    database.insert("pauses", null, values)
                }
            }
            database.setTransactionSuccessful()
        } finally {
            database.endTransaction()
        }
    }

    fun routeDistanceKm(activityId: Long): Double {
        val points = routePoints(activityId)
        if (points.size < 2) return 0.0
        var meters = 0f
        val result = FloatArray(1)
        for (i in 1 until points.size) {
            android.location.Location.distanceBetween(
                points[i - 1].latitude, points[i - 1].longitude,
                points[i].latitude, points[i].longitude, result
            )
            meters += result[0]
        }
        return meters / 1000.0
    }
}
