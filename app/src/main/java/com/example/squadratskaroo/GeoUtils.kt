package com.example.squadratskaroo

import kotlin.math.*

object GeoUtils {
    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(b.lat - a.lat)
        val dLon = Math.toRadians(b.lon - a.lon)
        val x = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(a.lat)) * cos(Math.toRadians(b.lat)) *
            sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(x))
    }

    fun encodePolyline(points: List<GeoPoint>): String {
        val out = StringBuilder()
        var lastLat = 0
        var lastLon = 0
        points.forEach { p ->
            val lat = (p.lat * 100000.0).roundToInt()
            val lon = (p.lon * 100000.0).roundToInt()
            encodeValue(lat - lastLat, out)
            encodeValue(lon - lastLon, out)
            lastLat = lat
            lastLon = lon
        }
        return out.toString()
    }

    private fun encodeValue(value: Int, out: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else value shl 1
        while (v >= 0x20) {
            out.append(((0x20 or (v and 0x1f)) + 63).toChar())
            v = v shr 5
        }
        out.append((v + 63).toChar())
    }

    const val SQUADRATS_ZOOM = 14
    const val SQUADRATINHOS_ZOOM = 17
    private const val MAX_MERCATOR_LAT = 85.05112878

    fun gridSize(zoom: Int): Int = 1 shl zoom

    fun tileKey(x: Int, y: Int): Long =
        (x.toLong() shl 20) or (y.toLong() and 0xFFFFFL)

    fun tileId(zoom: Int, x: Int, y: Int): String = "$zoom/$x/$y"

    fun parseTileId(id: String, expectedZoom: Int): Long? {
        val parts = id.split('/')
        if (parts.size != 3) return null
        val zoom = parts[0].toIntOrNull() ?: return null
        if (zoom != expectedZoom) return null
        val size = gridSize(zoom)
        val x = parts[1].toIntOrNull() ?: return null
        val y = parts[2].toIntOrNull() ?: return null
        if (x !in 0 until size || y !in 0 until size) return null
        return tileKey(x, y)
    }

    fun lonToGridX(lon: Double, zoom: Int): Double =
        ((lon + 180.0) / 360.0) * gridSize(zoom)

    fun latToGridY(lat: Double, zoom: Int): Double {
        val clamped = lat.coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
        val latRad = Math.toRadians(clamped)
        return (1.0 - ln(tan(latRad) + 1.0 / cos(latRad)) / PI) / 2.0 * gridSize(zoom)
    }

    fun lonToTileX(lon: Double, zoom: Int): Int {
        val size = gridSize(zoom)
        return floor(lonToGridX(lon, zoom)).toInt().coerceIn(0, size - 1)
    }

    fun latToTileY(lat: Double, zoom: Int): Int {
        val size = gridSize(zoom)
        return floor(latToGridY(lat, zoom)).toInt().coerceIn(0, size - 1)
    }

    fun gridXToLon(gx: Double, zoom: Int): Double =
        gx / gridSize(zoom) * 360.0 - 180.0

    fun gridYToLat(gy: Double, zoom: Int): Double {
        val n = PI - 2.0 * PI * gy / gridSize(zoom)
        return Math.toDegrees(atan(sinh(n)))
    }
}
