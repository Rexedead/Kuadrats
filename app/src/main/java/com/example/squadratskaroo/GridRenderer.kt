package com.example.squadratskaroo

import kotlin.math.cos

/** One map polyline. Equal segments produce equal ids, so redraws can be diffed. */
data class GridSegment(val points: List<GeoPoint>, val color: Int, val width: Int)

/**
 * Builds map polylines for one tile grid around a position.
 *
 * Every grid edge is classified by the two tiles it separates:
 *  - touches a tile collected during this ride (highlight on) -> collected color;
 *  - otherwise touches an uncollected tile                    -> line color;
 *  - otherwise not drawn (previously collected tiles stay hidden).
 * Adjacent edges of the same class are merged into one straight polyline.
 */
class GridRenderer(
    private val zoom: Int,
    private val idPrefix: String,
) {
    private data class Bounds(val xMin: Int, val xMax: Int, val yMin: Int, val yMax: Int)

    fun render(
        out: MutableMap<String, GridSegment>,
        position: GeoPoint,
        style: LayerStyle,
        collected: Set<Long>,
        collectedThisRide: Set<Long>,
    ) {
        val radius = style.radiusMeters.toDouble()
        val b = boundsAround(position, radius + marginMeters()) ?: return

        val uncollectedNear = HashSet<Long>()
        val highlightedNear = HashSet<Long>()
        val highlight = style.collectedEnabled && collectedThisRide.isNotEmpty()
        for (x in b.xMin..b.xMax) {
            val centerLon = GeoUtils.gridXToLon(x + 0.5, zoom)
            for (y in b.yMin..b.yMax) {
                val center = GeoPoint(GeoUtils.gridYToLat(y + 0.5, zoom), centerLon)
                if (GeoUtils.distanceMeters(position, center) > radius) continue
                val key = GeoUtils.tileKey(x, y)
                if (key !in collected) uncollectedNear.add(key)
                else if (highlight && key in collectedThisRide) highlightedNear.add(key)
            }
        }
        if (uncollectedNear.isEmpty() && highlightedNear.isEmpty()) return
        val colors = intArrayOf(0, style.lineColor, style.collectedColor)

        /** 0 = not drawn, 1 = uncollected edge, 2 = collected edge. */
        fun edgeClass(keyA: Long, keyB: Long): Int = when {
            keyA in highlightedNear || keyB in highlightedNear -> COLLECTED
            keyA in uncollectedNear || keyB in uncollectedNear -> UNCOLLECTED
            else -> NONE
        }

        // Horizontal edge on row line y between tiles (x, y-1) and (x, y).
        for (y in b.yMin..b.yMax + 1) {
            emitRuns(b.xMin, b.xMax, { x -> edgeClass(GeoUtils.tileKey(x, y - 1), GeoUtils.tileKey(x, y)) }) { cls, start, end ->
                out["$idPrefix/h$cls/$y/$start/$end"] = GridSegment(
                    listOf(point(start, y), point(end, y)), colors[cls], style.lineWidth
                )
            }
        }
        // Vertical edge on column line x between tiles (x-1, y) and (x, y).
        for (x in b.xMin..b.xMax + 1) {
            emitRuns(b.yMin, b.yMax, { y -> edgeClass(GeoUtils.tileKey(x - 1, y), GeoUtils.tileKey(x, y)) }) { cls, start, end ->
                out["$idPrefix/v$cls/$x/$start/$end"] = GridSegment(
                    listOf(point(x, start), point(x, end)), colors[cls], style.lineWidth
                )
            }
        }
    }

    /** Calls [emit] with (class, start, endExclusive) for each maximal run of equal non-zero class. */
    private inline fun emitRuns(from: Int, to: Int, classOf: (Int) -> Int, emit: (Int, Int, Int) -> Unit) {
        var runClass = NONE
        var runStart = from
        for (i in from..to + 1) {
            val cls = if (i <= to) classOf(i) else NONE
            if (cls == runClass) continue
            if (runClass != NONE) emit(runClass, runStart, i)
            runClass = cls
            runStart = i
        }
    }

    /** Tile size at the equator, so tiles whose centre is just inside the radius are still scanned. */
    private fun marginMeters() = 40_075_000.0 / GeoUtils.gridSize(zoom)

    private fun boundsAround(position: GeoPoint, meters: Double): Bounds? {
        val dLat = Math.toDegrees(meters / EARTH_RADIUS_M)
        val cosLat = cos(Math.toRadians(position.lat)).coerceAtLeast(0.05)
        val dLon = Math.toDegrees(meters / (EARTH_RADIUS_M * cosLat))
        val b = Bounds(
            xMin = GeoUtils.lonToTileX(position.lon - dLon, zoom),
            xMax = GeoUtils.lonToTileX(position.lon + dLon, zoom),
            yMin = GeoUtils.latToTileY(position.lat + dLat, zoom),
            yMax = GeoUtils.latToTileY(position.lat - dLat, zoom),
        )
        return b.takeIf { it.xMin <= it.xMax && it.yMin <= it.yMax }
    }

    private fun point(gx: Int, gy: Int) =
        GeoPoint(GeoUtils.gridYToLat(gy.toDouble(), zoom), GeoUtils.gridXToLon(gx.toDouble(), zoom))

    private companion object {
        const val EARTH_RADIUS_M = 6_371_000.0
        const val NONE = 0
        const val UNCOLLECTED = 1
        const val COLLECTED = 2
    }
}
