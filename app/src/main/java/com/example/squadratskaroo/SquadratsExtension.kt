package com.example.squadratskaroo

import android.content.Context
import android.content.SharedPreferences
import android.os.SystemClock
import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.extension.KarooExtension
import io.hammerhead.karooext.internal.Emitter
import io.hammerhead.karooext.models.HidePolyline
import io.hammerhead.karooext.models.MapEffect
import io.hammerhead.karooext.models.OnLocationChanged
import io.hammerhead.karooext.models.ShowPolyline
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class SquadratsExtension : KarooExtension("squadrats-karoo", "0.1.0") {
    override fun startMap(emitter: Emitter<MapEffect>) {
        val cancelled = AtomicBoolean(false)
        // All controller work runs on this single thread: no locking needed.
        val worker: ExecutorService = Executors.newSingleThreadExecutor()
        val karoo = KarooSystemService(this)
        val controller = MapController(applicationContext, emitter)
        var consumerId: String? = null

        fun post(task: () -> Unit) {
            if (cancelled.get()) return
            worker.execute {
                if (cancelled.get()) return@execute
                try {
                    task()
                } catch (e: Exception) {
                    // Keep the map layer fail-safe: a malformed cache must not crash the ride.
                    Log.w(TAG, "Map layer error", e)
                }
            }
        }

        // Apply settings / cache changes from MainActivity without restarting the ride.
        // Held in a local so the (weakly referenced) listener lives as long as the layer.
        // One save writes many keys: coalesce them into a single reload.
        val settingsPending = AtomicBoolean(false)
        val tilesPending = AtomicBoolean(false)
        val settingsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == "collected_ids") return@OnSharedPreferenceChangeListener // written by us
            if (settingsPending.compareAndSet(false, true)) post {
                settingsPending.set(false)
                controller.reloadSettings()
            }
        }
        val cacheListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            if (tilesPending.compareAndSet(false, true)) post {
                tilesPending.set(false)
                controller.reloadTiles()
            }
        }
        SettingsStore.prefs(this).registerOnSharedPreferenceChangeListener(settingsListener)
        SettingsStore.dataPrefs(this).registerOnSharedPreferenceChangeListener(cacheListener)

        emitter.setCancellable {
            cancelled.set(true)
            SettingsStore.prefs(this).unregisterOnSharedPreferenceChangeListener(settingsListener)
            SettingsStore.dataPrefs(this).unregisterOnSharedPreferenceChangeListener(cacheListener)
            consumerId?.let { karoo.removeConsumer(it) }
            karoo.disconnect()
            // Queued tasks see `cancelled` and skip; this last one removes our lines from the map.
            worker.execute {
                try {
                    controller.hideAll()
                } catch (e: Exception) {
                    Log.w(TAG, "Map layer cleanup error", e)
                }
            }
            worker.shutdown()
        }

        // Karoo keeps polylines of a previous layer instance: remove them before drawing.
        post { controller.hideStale() }
        post { controller.reloadTiles() }
        karoo.connect { connected ->
            if (connected && !cancelled.get() && consumerId == null) {
                consumerId = karoo.addConsumer<OnLocationChanged>(
                    onEvent = { event -> post { controller.onLocation(GeoPoint(event.lat, event.lng)) } }
                )
            }
        }
    }

    private companion object {
        const val TAG = "SquadratsMap"
    }
}

/** Not thread-safe: must be used from a single worker thread. */
private class MapController(
    private val context: Context,
    private val emitter: Emitter<MapEffect>,
) {
    private val bigRenderer = GridRenderer(GeoUtils.SQUADRATS_ZOOM, "s14")
    private val smallRenderer = GridRenderer(GeoUtils.SQUADRATINHOS_ZOOM, "s17")

    private var hasCache = false
    private val collectedSquadrats = HashSet<Long>()
    private val collectedSquadratinhos = HashSet<Long>()
    // Collected during this map session (ride): the only collected tiles that are drawn.
    // Kept across settings/cache reloads.
    private val rideSquadrats = HashSet<Long>()
    private val rideSquadratinhos = HashSet<Long>()

    private var bigStyle = SettingsStore.layerStyle(context, Layer.SQUADRATS)
    private var smallStyle = SettingsStore.layerStyle(context, Layer.SQUADRATINHOS)
    private var redrawDistanceMeters = SettingsStore.redrawDistanceMeters(context).toDouble()
    private var dwellMode = SettingsStore.mode(context) == SettingsStore.MODE_DWELL
    private var dwellMs = SettingsStore.dwellSeconds(context) * 1000L

    private val visible = HashMap<String, GridSegment>()
    private var lastPosition: GeoPoint? = null
    private var lastRenderPosition: GeoPoint? = null
    private var candidateSmallKey: Long? = null
    private var candidateSmallEnteredAt = 0L

    fun reloadSettings() {
        bigStyle = SettingsStore.layerStyle(context, Layer.SQUADRATS)
        smallStyle = SettingsStore.layerStyle(context, Layer.SQUADRATINHOS)
        redrawDistanceMeters = SettingsStore.redrawDistanceMeters(context).toDouble()
        dwellMode = SettingsStore.mode(context) == SettingsStore.MODE_DWELL
        dwellMs = SettingsStore.dwellSeconds(context) * 1000L
        renderNow()
    }

    /** (Re)reads the downloaded GeoJSON plus locally collected tiles. */
    fun reloadTiles() {
        collectedSquadrats.clear()
        collectedSquadratinhos.clear()
        val cache = File(context.filesDir, SettingsStore.CACHE_FILE)
        hasCache = cache.exists()
        if (hasCache) {
            val tiles = GeoJsonParser.parseCollectedTiles(cache.readText(Charsets.UTF_8))
            collectedSquadrats.addAll(tiles.squadrats)
            collectedSquadratinhos.addAll(tiles.squadratinhos)
            SettingsStore.collectedIds(context).forEach { id ->
                GeoUtils.parseTileId(id, GeoUtils.SQUADRATS_ZOOM)?.let(collectedSquadrats::add)
                GeoUtils.parseTileId(id, GeoUtils.SQUADRATINHOS_ZOOM)?.let(collectedSquadratinhos::add)
            }
        }
        renderNow()
    }

    fun onLocation(position: GeoPoint) {
        lastPosition = position
        val newlyCollected = hasCache && updateCollection(position, SystemClock.elapsedRealtime())
        val previous = lastRenderPosition
        if (newlyCollected || previous == null ||
            GeoUtils.distanceMeters(previous, position) >= redrawDistanceMeters
        ) {
            render(position)
        }
    }

    private fun renderNow() {
        lastPosition?.let(::render)
    }

    /** Returns true if a tile was collected (map must be redrawn). */
    private fun updateCollection(position: GeoPoint, now: Long): Boolean {
        val sx = GeoUtils.lonToTileX(position.lon, GeoUtils.SQUADRATINHOS_ZOOM)
        val sy = GeoUtils.latToTileY(position.lat, GeoUtils.SQUADRATINHOS_ZOOM)
        val smallKey = GeoUtils.tileKey(sx, sy)
        // A zoom-14 squadrat contains 8x8 zoom-17 squadratinhos.
        val bx = sx ushr 3
        val by = sy ushr 3
        val bigKey = GeoUtils.tileKey(bx, by)

        if (smallKey in collectedSquadratinhos && bigKey in collectedSquadrats) {
            candidateSmallKey = null
            return false
        }
        if (dwellMode) {
            if (candidateSmallKey != smallKey) {
                candidateSmallKey = smallKey
                candidateSmallEnteredAt = now
                return false
            }
            if (now - candidateSmallEnteredAt < dwellMs) return false
        }

        candidateSmallKey = null
        val newIds = ArrayList<String>(2)
        if (collectedSquadratinhos.add(smallKey)) {
            rideSquadratinhos.add(smallKey)
            newIds += GeoUtils.tileId(GeoUtils.SQUADRATINHOS_ZOOM, sx, sy)
        }
        if (collectedSquadrats.add(bigKey)) {
            rideSquadrats.add(bigKey)
            newIds += GeoUtils.tileId(GeoUtils.SQUADRATS_ZOOM, bx, by)
        }
        SettingsStore.addCollected(context, newIds)
        return newIds.isNotEmpty()
    }

    private fun render(position: GeoPoint) {
        lastRenderPosition = position
        val next = LinkedHashMap<String, GridSegment>()
        if (hasCache) {
            // Small grid first so the bigger squadrats borders are drawn on top.
            smallRenderer.render(next, position, smallStyle, collectedSquadratinhos, rideSquadratinhos)
            bigRenderer.render(next, position, bigStyle, collectedSquadrats, rideSquadrats)
        }

        val stale = visible.keys.filter { next[it] != visible[it] }
        val removed = stale.isNotEmpty()
        stale.forEach { id ->
            emitter.onNext(HidePolyline(id))
            visible.remove(id)
        }
        var shown = false
        next.forEach { (id, segment) ->
            if (id !in visible) {
                if (!shown) {
                    // Record ids before showing them, so a killed layer can't leave unknown lines behind.
                    saveShownIds(visible.keys + next.keys)
                    shown = true
                }
                emitter.onNext(
                    ShowPolyline(
                        id = id,
                        encodedPolyline = GeoUtils.encodePolyline(segment.points),
                        color = segment.color,
                        width = segment.width
                    )
                )
                visible[id] = segment
            }
        }
        if (!shown && removed) saveShownIds(visible.keys)
    }

    /** Hides every line this layer currently shows (the id file is kept as a fallback). */
    fun hideAll() {
        visible.keys.forEach { emitter.onNext(HidePolyline(it)) }
        visible.clear()
    }

    /** Hides lines recorded by a previous instance of the layer, which Karoo may still display. */
    fun hideStale() {
        if (!shownFile.exists()) return
        shownFile.readLines(Charsets.UTF_8).forEach { id ->
            if (id.isNotBlank()) emitter.onNext(HidePolyline(id))
        }
        shownFile.delete()
    }

    private val shownFile = File(context.filesDir, SHOWN_IDS_FILE)

    private fun saveShownIds(ids: Collection<String>) {
        val tmp = File(context.filesDir, "$SHOWN_IDS_FILE.tmp")
        tmp.writeText(ids.joinToString("\n"), Charsets.UTF_8)
        if (!tmp.renameTo(shownFile)) {
            shownFile.delete()
            tmp.renameTo(shownFile)
        }
    }

    private companion object {
        const val SHOWN_IDS_FILE = "shown_polylines.txt"
    }
}
