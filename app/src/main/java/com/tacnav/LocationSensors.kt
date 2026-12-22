package com.tacnav

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Surface
import androidx.core.content.ContextCompat
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.*

data class PositionFix(
    val point: GeoPoint,
    val accuracy: Float,
    val elapsedNanos: Long,
    val time: Long,
    val altitude: Double?,
    val course: Float?,
    val cached: Boolean = false,
) {
    fun ageSeconds() = ((SystemClock.elapsedRealtimeNanos() - elapsedNanos) / 1_000_000_000L).coerceAtLeast(0)
    fun isLive() = !cached && ageSeconds() <= 10
}

data class GnssSnapshot(
    val satellitesInView: Int = 0,
    val satellitesUsed: Int = 0,
    val avgCn0DbHz: Float? = null,
    val constellations: Set<Int> = emptySet(),
) {
    val constellationLabel: String
        get() = constellations.mapNotNull {
            when (it) {
                GnssStatus.CONSTELLATION_GPS -> "GPS"
                GnssStatus.CONSTELLATION_GLONASS -> "GLO"
                GnssStatus.CONSTELLATION_GALILEO -> "GAL"
                GnssStatus.CONSTELLATION_BEIDOU -> "BDS"
                GnssStatus.CONSTELLATION_QZSS -> "QZSS"
                else -> null
            }
        }.sorted().joinToString("·").ifEmpty { "—" }
}

data class GpsAnomaly(val reason: String, val severe: Boolean)

// Pure anomaly detector for jamming/spoofing signs (no network, deterministic).
object GpsAnomalyDetector {
    private const val MAX_REALISTIC_SPEED_MS = 250.0 // ~900 km/h ceiling for ground/air handheld sanity check

    fun check(previous: PositionFix?, current: PositionFix, gnss: GnssSnapshot? = null): GpsAnomaly? {
        if (current.cached) return null
        if (previous != null && !previous.cached) {
            if (current.elapsedNanos < previous.elapsedNanos) {
                return GpsAnomaly("GPS 시각 역행 감지 — 위치 신뢰도 확인 필요", severe = true)
            }
            val dtSec = (current.elapsedNanos - previous.elapsedNanos) / 1_000_000_000.0
            if (dtSec >= 0.5) {
                val dist = Coordinates.range(previous.point, current.point).meters
                val speed = dist / dtSec
                if (dist > 500.0 && speed > MAX_REALISTIC_SPEED_MS) {
                    return GpsAnomaly("비정상 좌표 점프 감지 (${String.format("%.0f", speed)} m/s) — 스푸핑 주의", severe = true)
                }
                if (previous.accuracy in 0.1f..20f && current.accuracy > 150f) {
                    return GpsAnomaly("GPS 정확도 급락 (±${current.accuracy.roundToInt()} m) — 전파 방해 주의", severe = false)
                }
            }
        }
        if (gnss != null && gnss.satellitesInView >= 6 && gnss.satellitesUsed == 0) {
            return GpsAnomaly("위성 수신 불안정 (${gnss.satellitesInView}개 관측 / 사용 0)", severe = false)
        }
        val avgCn0 = gnss?.avgCn0DbHz
        if (gnss != null && gnss.satellitesInView >= 4 && avgCn0 != null && avgCn0 < 16f) {
            return GpsAnomaly("위성 신호 약함 (${String.format("%.1f", avgCn0)} dB-Hz) — 재밍/차폐 가능", severe = false)
        }
        return null
    }
}

fun Location.toFix(): PositionFix? = runCatching {
    require(hasAccuracy() && accuracy.isFinite() && accuracy >= 0 && elapsedRealtimeNanos > 0 && elapsedRealtimeNanos <= SystemClock.elapsedRealtimeNanos() && time > 0)
    PositionFix(
        GeoPoint(latitude, longitude),
        accuracy,
        elapsedRealtimeNanos,
        time,
        altitude.takeIf { hasAltitude() && it.isFinite() },
        bearing.takeIf { hasBearing() && speed >= 1f },
    )
}.getOrNull()

fun Context.hasPreciseLocation() =
    ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

class LocationSensors(private val context: Context) {
    fun lastPosition(): PositionFix? {
        if (!context.hasPreciseLocation()) return null
        val manager = context.getSystemService(LocationManager::class.java)
        // Reading cached fixes never activates a network or location provider.
        return listOf(LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER).mapNotNull { provider ->
            try {
                manager.getLastKnownLocation(provider)?.toFix()?.copy(cached = true)
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }.maxByOrNull { it.elapsedNanos }
    }

    fun positions() = callbackFlow {
        val manager = context.getSystemService(LocationManager::class.java)
        if (!context.hasPreciseLocation()) { close(); return@callbackFlow }
        val listener = object : LocationListener {
            override fun onLocationChanged(location: Location) { location.toFix()?.let { trySend(it) } }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
        }
        try {
            manager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
        } catch (e: SecurityException) {
            close(e)
        } catch (e: IllegalArgumentException) {
            close(e)
        }
        awaitClose { manager.removeUpdates(listener) }
    }

    fun gnssStatuses() = callbackFlow {
        val manager = context.getSystemService(LocationManager::class.java)
        if (!context.hasPreciseLocation()) { close(); return@callbackFlow }
        val callback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val count = status.satelliteCount
                var used = 0
                var cn0Sum = 0f
                var cn0Count = 0
                val types = mutableSetOf<Int>()
                for (i in 0 until count) {
                    if (status.usedInFix(i)) used++
                    val cn0 = status.getCn0DbHz(i)
                    if (cn0 > 0f && cn0.isFinite()) {
                        cn0Sum += cn0
                        cn0Count++
                    }
                    types.add(status.getConstellationType(i))
                }
                trySend(
                    GnssSnapshot(
                        satellitesInView = count,
                        satellitesUsed = used,
                        avgCn0DbHz = if (cn0Count > 0) cn0Sum / cn0Count else null,
                        constellations = types,
                    ),
                )
            }
        }
        val registered = try {
            manager.registerGnssStatusCallback(callback, Handler(Looper.getMainLooper()))
        } catch (_: SecurityException) {
            false
        }
        if (!registered) close()
        awaitClose { runCatching { manager.unregisterGnssStatusCallback(callback) } }
    }

    // Circular low-pass filter avoids 359° <-> 0° jitter on compass/map rotation.
    fun headings(rotation: () -> Int) = callbackFlow<Pair<Double, Int>> {
        val manager = context.getSystemService(SensorManager::class.java)
        val sensor = manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            ?: manager.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        if (sensor == null) { close(); return@callbackFlow }
        var accuracy = SensorManager.SENSOR_STATUS_ACCURACY_MEDIUM
        var smoothSin: Double? = null
        var smoothCos: Double? = null
        val alpha = 0.28
        val listener = object : SensorEventListener {
            override fun onAccuracyChanged(sensor: Sensor?, value: Int) { accuracy = value }
            override fun onSensorChanged(event: SensorEvent) {
                if (event.accuracy >= SensorManager.SENSOR_STATUS_UNRELIABLE) {
                    accuracy = event.accuracy
                }
                val matrix = FloatArray(9)
                val adjusted = FloatArray(9)
                val orientation = FloatArray(3)
                SensorManager.getRotationMatrixFromVector(matrix, event.values)
                val axes = when (rotation()) {
                    Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
                    Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
                    Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
                    else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
                }
                SensorManager.remapCoordinateSystem(matrix, axes.first, axes.second, adjusted)
                SensorManager.getOrientation(adjusted, orientation)
                val rad = orientation[0].toDouble()
                val s = sin(rad)
                val c = cos(rad)
                val ns = smoothSin?.let { it + alpha * (s - it) } ?: s
                val nc = smoothCos?.let { it + alpha * (c - it) } ?: c
                smoothSin = ns
                smoothCos = nc
                trySend(Coordinates.normalize(Math.toDegrees(atan2(ns, nc))) to accuracy)
            }
        }
        manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI)
        awaitClose { manager.unregisterListener(listener) }
    }
}

fun currentDisplayRotation(context: Context): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        context.display?.rotation ?: Surface.ROTATION_0
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(android.view.WindowManager::class.java).defaultDisplay.rotation
    }
