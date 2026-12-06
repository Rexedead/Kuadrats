
package com.example.squadratskaroo

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object GeoJsonParser {

    fun parseCollectedTiles(json: String): CollectedTiles {
        val root = JSONObject(json)
        val features = root.getJSONArray("features")
        val squadrats = HashSet<Long>()
        val squadratinhos = HashSet<Long>()

        for (i in 0 until features.length()) {
            val feature = features.getJSONObject(i)
            val props = feature.optJSONObject("properties") ?: continue
            val targetZoom: Int
            val targetSet: MutableSet<Long>
            when (props.optString("name")) {
                "squadrats" -> {
                    targetZoom = GeoUtils.SQUADRATS_ZOOM
                    targetSet = squadrats
                }
                "squadratinhos" -> {
                    targetZoom = GeoUtils.SQUADRATINHOS_ZOOM
                    targetSet = squadratinhos
                }
                else -> continue
            }
            if (feature.isNull("geometry")) continue

            val geometry = feature.getJSONObject("geometry")
            when (geometry.getString("type")) {
                "Polygon" -> {
                    addPolygonTiles(geometry.getJSONArray("coordinates"), targetZoom, targetSet)
                }

                "MultiPolygon" -> {
                    val polygons = geometry.getJSONArray("coordinates")
                    for (j in 0 until polygons.length()) {
                        addPolygonTiles(polygons.getJSONArray(j), targetZoom, targetSet)
                    }
                }
            }
        }

        return CollectedTiles(squadrats = squadrats, squadratinhos = squadratinhos)
    }

    private class Edge(
        val x1: Int,
        val y1: Int,
        val x2: Int,
        val y2: Int,
        val yHi: Int
    )

    private fun addPolygonTiles(
        rings: JSONArray,
        zoom: Int,
        collected: MutableSet<Long>
    ) {
        if (rings.length() == 0) return

        val gridSize = GeoUtils.gridSize(zoom)
        var minY = Int.MAX_VALUE
        var maxY = Int.MIN_VALUE
        val edges = ArrayList<Edge>()

        for (r in 0 until rings.length()) {
            val ring = rings.getJSONArray(r)
            if (ring.length() < 3) continue

            val xs = IntArray(ring.length())
            val ys = IntArray(ring.length())
            var count = 0

            for (i in 0 until ring.length()) {
                val coordinate = ring.getJSONArray(i)
                if (coordinate.length() < 2) continue

                // GeoJSON: [longitude, latitude]
                val lon = coordinate.getDouble(0)
                val lat = coordinate.getDouble(1)
                if (!lat.isFinite() || !lon.isFinite()) continue
                if (lat !in -90.0..90.0 || lon !in -180.0..180.0) continue

                val gx = GeoUtils.lonToGridX(lon, zoom).roundToInt().coerceIn(0, gridSize)
                val gy = GeoUtils.latToGridY(lat, zoom).roundToInt().coerceIn(0, gridSize)

                if (gy < minY) minY = gy
                if (gy > maxY) maxY = gy

                xs[count] = gx
                ys[count] = gy
                count++
            }

            if (count < 3) continue

            var j = count - 1
            for (i in 0 until count) {
                val y1 = ys[i]
                val y2 = ys[j]
                if (y1 != y2) {
                    edges += Edge(xs[i], y1, xs[j], y2, max(y1, y2))
                }
                j = i
            }
        }

        if (edges.isEmpty() || minY >= maxY) return

        val height = maxY - minY
        val startBuckets = arrayOfNulls<ArrayList<Edge>>(height)
        for (edge in edges) {
            val idx = min(edge.y1, edge.y2) - minY
            val bucket = startBuckets[idx] ?: ArrayList<Edge>(4).also { startBuckets[idx] = it }
            bucket += edge
        }

        val active = ArrayList<Edge>()
        val intersections = ArrayList<Double>()

        for (y in minY until maxY) {
            startBuckets[y - minY]?.let { active.addAll(it) }
            for (a in active.lastIndex downTo 0) {
                if (active[a].yHi <= y) active.removeAt(a)
            }

            val yc = y + 0.5
            intersections.clear()
            for (edge in active) {
                if (edge.x1 == edge.x2) {
                    intersections += edge.x1.toDouble()
                } else {
                    intersections += edge.x1 + (yc - edge.y1) * (edge.x2 - edge.x1) / (edge.y2 - edge.y1)
                }
            }

            intersections.sort()
            var k = 0
            while (k + 1 < intersections.size) {
                val xStart = intersections[k].roundToInt().coerceIn(0, gridSize)
                val xEnd = intersections[k + 1].roundToInt().coerceIn(0, gridSize)
                for (x in xStart until xEnd) {
                    collected.add(GeoUtils.tileKey(x, y))
                }
                k += 2
            }
        }
    }
}
