package com.example.squadratskaroo

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color

/** The two Squadrats grids. Key names for SQUADRATS keep the legacy ones so saved values survive. */
enum class Layer(
    val zoom: Int,
    internal val lineRgbKey: String,
    internal val lineOpacityKey: String,
    internal val lineWidthKey: String,
    internal val collectedRgbKey: String,
    internal val collectedOpacityKey: String,
    internal val radiusKey: String,
    val defaults: LayerStyle,
    val maxRadiusMeters: Int,
) {
    SQUADRATS(
        zoom = GeoUtils.SQUADRATS_ZOOM,
        lineRgbKey = "normal_rgb",
        lineOpacityKey = "opacity",
        lineWidthKey = "squadrats_width",
        collectedRgbKey = "squadrats_fill_rgb",
        collectedOpacityKey = "squadrats_fill_opacity",
        radiusKey = "squadrats_radius_m",
        defaults = LayerStyle(
            lineRgb = 0xFFB000, lineOpacity = 60, lineWidth = 3,
            collectedRgb = 0x33CC99, collectedOpacity = 60, radiusMeters = 35_000
        ),
        maxRadiusMeters = 100_000,
    ),
    SQUADRATINHOS(
        zoom = GeoUtils.SQUADRATINHOS_ZOOM,
        lineRgbKey = "squadratinhos_rgb",
        lineOpacityKey = "squadratinhos_opacity",
        lineWidthKey = "squadratinhos_width",
        collectedRgbKey = "squadratinhos_fill_rgb",
        collectedOpacityKey = "squadratinhos_fill_opacity",
        radiusKey = "squadratinhos_radius_m",
        defaults = LayerStyle(
            lineRgb = 0xFFB000, lineOpacity = 42, lineWidth = 1,
            collectedRgb = 0x33CC99, collectedOpacity = 42, radiusMeters = 10_000
        ),
        maxRadiusMeters = 30_000,
    ),
}

/**
 * Visual settings of one grid. RGB values have no alpha; opacities are percents.
 * Borders of collected tiles use [collectedRgb]; [collectedOpacity] == 0 turns that off
 * (collected tiles are then simply not outlined).
 */
data class LayerStyle(
    val lineRgb: Int,
    val lineOpacity: Int,
    val lineWidth: Int,
    val collectedRgb: Int,
    val collectedOpacity: Int,
    val radiusMeters: Int,
) {
    val lineColor get() = argb(lineRgb, lineOpacity)
    val collectedColor get() = argb(collectedRgb, collectedOpacity)
    val collectedEnabled get() = collectedOpacity > 0

    private fun argb(rgb: Int, opacityPercent: Int) =
        Color.argb(opacityPercent * 255 / 100, Color.red(rgb), Color.green(rgb), Color.blue(rgb))
}

object SettingsStore {
    const val PREFS = "squadrats_settings"
    const val DATA_PREFS = "squadrats_data"
    const val CACHE_FILE = "squadrats.kml"

    const val MODE_IMMEDIATE = "immediate"
    const val MODE_DWELL = "dwell"

    const val MIN_LINE_OPACITY = 5
    const val MAX_LINE_WIDTH = 12
    const val DEFAULT_REDRAW_DISTANCE_M = 10_000

    /** Preset colors offered above each color input. */
    val PRESET_COLORS = listOf(
        "#272727", "#ff4400", "#ffaa44", "#ffcc99",
        "#33cc99", "#ffcc66", "#ffcc66", "#360000"
    )

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun dataPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(DATA_PREFS, Context.MODE_PRIVATE)

    // --- Auth ---

    data class Auth(val bearer: String, val userId: String, val expiresAtMs: Long)

    fun auth(context: Context): Auth? {
        val p = prefs(context)
        val bearer = p.getString("bearer", null) ?: return null
        val userId = p.getString("user_id", null) ?: return null
        return Auth(bearer, userId, p.getLong("bearer_expires_at", 0L))
    }

    fun saveAuth(context: Context, bearer: String, userId: String, expiresAtMs: Long) =
        prefs(context).edit()
            .putString("bearer", bearer)
            .putString("user_id", userId)
            .putLong("bearer_expires_at", expiresAtMs)
            .apply()

    fun clearAuth(context: Context) =
        prefs(context).edit().remove("bearer").remove("bearer_expires_at").apply()

    // --- Collect mode ---

    fun mode(context: Context) =
        prefs(context).getString("mode", MODE_DWELL) ?: MODE_DWELL

    fun saveMode(context: Context, value: String) =
        prefs(context).edit().putString("mode", value).apply()

    fun dwellSeconds(context: Context) =
        prefs(context).getInt("dwell_seconds", 5)

    fun saveDwellSeconds(context: Context, value: Int) =
        prefs(context).edit().putInt("dwell_seconds", value.coerceIn(1, 60)).apply()

    // --- Map appearance ---

    fun layerStyle(context: Context, layer: Layer): LayerStyle {
        val p = prefs(context)
        val d = layer.defaults
        return LayerStyle(
            lineRgb = p.getInt(layer.lineRgbKey, d.lineRgb),
            lineOpacity = p.getInt(layer.lineOpacityKey, d.lineOpacity),
            lineWidth = p.getInt(layer.lineWidthKey, d.lineWidth),
            collectedRgb = p.getInt(layer.collectedRgbKey, d.collectedRgb),
            collectedOpacity = p.getInt(layer.collectedOpacityKey, d.collectedOpacity),
            radiusMeters = p.getInt(layer.radiusKey, d.radiusMeters),
        )
    }

    /** Saves [style] clamped to valid ranges and returns what was stored. */
    fun saveLayerStyle(context: Context, layer: Layer, style: LayerStyle): LayerStyle {
        val clamped = style.copy(
            lineRgb = style.lineRgb and 0xFFFFFF,
            lineOpacity = style.lineOpacity.coerceIn(MIN_LINE_OPACITY, 100),
            lineWidth = style.lineWidth.coerceIn(1, MAX_LINE_WIDTH),
            collectedRgb = style.collectedRgb and 0xFFFFFF,
            collectedOpacity = style.collectedOpacity.coerceIn(0, 100),
            radiusMeters = style.radiusMeters.coerceIn(500, layer.maxRadiusMeters),
        )
        prefs(context).edit()
            .putInt(layer.lineRgbKey, clamped.lineRgb)
            .putInt(layer.lineOpacityKey, clamped.lineOpacity)
            .putInt(layer.lineWidthKey, clamped.lineWidth)
            .putInt(layer.collectedRgbKey, clamped.collectedRgb)
            .putInt(layer.collectedOpacityKey, clamped.collectedOpacity)
            .putInt(layer.radiusKey, clamped.radiusMeters)
            .apply()
        return clamped
    }

    fun redrawDistanceMeters(context: Context) =
        prefs(context).getInt("redraw_distance_m", DEFAULT_REDRAW_DISTANCE_M)

    fun saveRedrawDistance(context: Context, meters: Int): Int {
        val clamped = meters.coerceIn(500, 50_000)
        prefs(context).edit().putInt("redraw_distance_m", clamped).apply()
        return clamped
    }

    // --- Locally collected tiles (not yet confirmed by Squadrats) ---

    fun collectedIds(context: Context): MutableSet<String> =
        prefs(context).getStringSet("collected_ids", emptySet())
            ?.toMutableSet() ?: mutableSetOf()

    fun addCollected(context: Context, ids: Collection<String>) {
        if (ids.isEmpty()) return
        val all = collectedIds(context)
        if (all.addAll(ids)) prefs(context).edit().putStringSet("collected_ids", all).apply()
    }

    fun resetCollected(context: Context) {
        prefs(context).edit().remove("collected_ids").apply()
    }

    // --- Downloaded cache ---

    fun cachedSquareCount(context: Context) = dataPrefs(context).getInt("square_count", 0)

    fun saveCacheStats(context: Context, squareCount: Int) =
        dataPrefs(context).edit()
            .putInt("square_count", squareCount)
            .putLong("downloaded_at", System.currentTimeMillis())
            .apply()

    /** Removes the downloaded GeoJSON, its stats and locally collected marks. */
    fun clearCache(context: Context) {
        context.deleteFile(CACHE_FILE)
        dataPrefs(context).edit().clear().apply()
        resetCollected(context)
    }
}
