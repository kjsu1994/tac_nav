package com.tacnav

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.max

// Binary .tacdem format (little-endian):
//   0..3   : ASCII "TACD"
//   4..7   : int32 version (1)
//   8..15  : float64 west
//   16..23 : float64 south
//   24..31 : float64 east
//   32..39 : float64 north
//   40..43 : int32 cols (>=2)
//   44..47 : int32 rows (>=2)
//   48..   : rows * cols int16 elevations in meters (-32768 = nodata), row 0 = north
data class DemHeader(val west: Double, val south: Double, val east: Double, val north: Double, val cols: Int, val rows: Int) {
    fun contains(p: GeoPoint) = p.longitude in west..east && p.latitude in south..north
}

data class ElevationSample(val distanceMeters: Double, val point: GeoPoint, val elevationMeters: Double?)
data class LosAnalysis(
    val samples: List<ElevationSample>,
    val clear: Boolean,
    val minClearanceMeters: Double?,
    val obstructionPoint: GeoPoint?,
)

class DemStore(context: Context) {
    private val file = File(context.filesDir, "dem/active.tacdem")
    private var cachedHeader: DemHeader? = null

    fun isInstalled(): Boolean = file.isFile && readHeader() != null

    fun header(): DemHeader? = cachedHeader ?: readHeader()?.also { cachedHeader = it }

    private fun readHeader(): DemHeader? {
        if (!file.isFile || file.length() < 48L) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                val buf = ByteArray(48)
                raf.readFully(buf)
                parseHeader(buf, file.length())
            }
        }.getOrNull()
    }

    fun import(input: InputStream): DemHeader {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, ".import.tacdem")
        try {
            var total = 0L
            val maxBytes = 512L * 1024 * 1024
            temp.outputStream().use { out ->
                val buffer = ByteArray(65536)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    total += n
                    require(total <= maxBytes) { "DEM 파일은 512MB 이하여야 합니다." }
                    out.write(buffer, 0, n)
                }
            }
            val parsed = RandomAccessFile(temp, "r").use { raf ->
                require(raf.length() >= 48L) { "유효한 .tacdem 파일이 아닙니다." }
                val head = ByteArray(48)
                raf.readFully(head)
                parseHeader(head, raf.length())
            }
            if (file.exists()) file.delete()
            check(temp.renameTo(file)) { "DEM 파일을 활성화하지 못했습니다." }
            cachedHeader = parsed
            return parsed
        } finally {
            if (temp.exists()) temp.delete()
        }
    }

    fun clear() {
        cachedHeader = null
        if (file.exists()) file.delete()
    }

    fun elevationMeters(point: GeoPoint): Double? {
        val h = header() ?: return null
        if (!h.contains(point)) return null
        return runCatching {
            RandomAccessFile(file, "r").use { raf ->
                sampleBilinear(raf, h, point)
            }
        }.getOrNull()
    }

    fun profile(from: GeoPoint, to: GeoPoint, steps: Int = 48): LosAnalysis {
        val total = Coordinates.range(from, to).meters
        val h = header()
        val samples = if (h == null) {
            emptyList()
        } else {
            runCatching {
                RandomAccessFile(file, "r").use { raf ->
                    (0..steps).map { i ->
                        val t = i.toDouble() / steps
                        val p = GeoPoint(
                            from.latitude + (to.latitude - from.latitude) * t,
                            from.longitude + (to.longitude - from.longitude) * t,
                        )
                        ElevationSample(total * t, p, if (h.contains(p)) sampleBilinear(raf, h, p) else null)
                    }
                }
            }.getOrDefault(emptyList())
        }
        return analyzeLos(samples, observerHeightMeters = 2.0, targetHeightMeters = 2.0)
    }

    private fun readCell(raf: RandomAccessFile, h: DemHeader, row: Int, col: Int): Double? {
        val r = row.coerceIn(0, h.rows - 1)
        val c = col.coerceIn(0, h.cols - 1)
        raf.seek(48L + (r.toLong() * h.cols + c) * 2L)
        val low = raf.read()
        val high = raf.read()
        if (low < 0 || high < 0) return null
        val value = (high shl 8 or low).toShort()
        return if (value == Short.MIN_VALUE) null else value.toDouble()
    }

    private fun sampleBilinear(raf: RandomAccessFile, h: DemHeader, p: GeoPoint): Double? {
        val fx = ((p.longitude - h.west) / (h.east - h.west)) * (h.cols - 1)
        val fy = ((h.north - p.latitude) / (h.north - h.south)) * (h.rows - 1)
        val c0 = floor(fx).toInt().coerceIn(0, h.cols - 2)
        val r0 = floor(fy).toInt().coerceIn(0, h.rows - 2)
        val tx = (fx - c0).coerceIn(0.0, 1.0)
        val ty = (fy - r0).coerceIn(0.0, 1.0)
        val v00 = readCell(raf, h, r0, c0) ?: return null
        val v10 = readCell(raf, h, r0, c0 + 1) ?: v00
        val v01 = readCell(raf, h, r0 + 1, c0) ?: v00
        val v11 = readCell(raf, h, r0 + 1, c0 + 1) ?: v00
        val top = v00 * (1 - tx) + v10 * tx
        val bottom = v01 * (1 - tx) + v11 * tx
        return top * (1 - ty) + bottom * ty
    }

    companion object {
        fun parseHeader(bytes: ByteArray, fileLength: Long): DemHeader {
            require(bytes.size >= 48) { "DEM 헤더가 짧습니다." }
            require(bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "TACD") { "TACD 형식이 아닙니다." }
            val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            require(bb.getInt(4) == 1) { "지원하지 않는 DEM 버전입니다." }
            val west = bb.getDouble(8)
            val south = bb.getDouble(16)
            val east = bb.getDouble(24)
            val north = bb.getDouble(32)
            val cols = bb.getInt(40)
            val rows = bb.getInt(44)
            require(listOf(west, south, east, north).all { it.isFinite() }) { "DEM 범위 오류" }
            require(west in -180.0..180.0 && east in -180.0..180.0 && west < east) { "DEM 경도 오류" }
            require(south in -85.0..85.0 && north in -85.0..85.0 && south < north) { "DEM 위도 오류" }
            require(cols in 2..20000 && rows in 2..20000) { "DEM 격자 크기 오류" }
            val expected = 48L + cols.toLong() * rows.toLong() * 2L
            require(fileLength == expected) { "DEM 데이터 크기 불일치" }
            return DemHeader(west, south, east, north, cols, rows)
        }

        // Earth curvature + atmospheric refraction (k=0.133) line-of-sight clearance check.
        fun analyzeLos(samples: List<ElevationSample>, observerHeightMeters: Double = 2.0, targetHeightMeters: Double = 2.0): LosAnalysis {
            val valid = samples.filter { it.elevationMeters != null }
            if (valid.size < 2) return LosAnalysis(samples, clear = false, minClearanceMeters = null, obstructionPoint = null)
            val start = valid.first()
            val end = valid.last()
            val dTotal = max(1.0, end.distanceMeters - start.distanceMeters)
            val hStart = start.elevationMeters!! + observerHeightMeters
            val hEnd = end.elevationMeters!! + targetHeightMeters
            val effectiveR = 6_371_000.0 / (1.0 - 0.133)
            var minClearance = Double.POSITIVE_INFINITY
            var blocker: GeoPoint? = null
            for (s in valid.drop(1).dropLast(1)) {
                val d1 = s.distanceMeters - start.distanceMeters
                val d2 = end.distanceMeters - s.distanceMeters
                val t = d1 / dTotal
                val losHeight = hStart * (1 - t) + hEnd * t
                val curvatureDrop = (d1 * d2) / (2.0 * effectiveR)
                val clearance = losHeight - (s.elevationMeters!! + curvatureDrop)
                if (clearance < minClearance) {
                    minClearance = clearance
                    if (clearance < 0) blocker = s.point
                }
            }
            return LosAnalysis(
                samples = samples,
                clear = blocker == null,
                minClearanceMeters = if (minClearance.isFinite()) minClearance else null,
                obstructionPoint = blocker,
            )
        }
    }
}
