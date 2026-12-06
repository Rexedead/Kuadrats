package com.example.squadratskaroo

import android.content.Context
import android.util.Log
import io.hammerhead.karooext.KarooSystemService
import io.hammerhead.karooext.models.HttpResponseState
import io.hammerhead.karooext.models.OnHttpResponse
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Bearer token is missing, expired or rejected: the user must log in again. */
class AuthRequiredException(message: String) : Exception(message)

object SquadratsDownloader {
    private const val TAG = "SquadratsDownload"
    private const val MAX_BYTES = 50 * 1024 * 1024
    private const val KAROO_TIMEOUT_SEC = 180L

    private class HttpResult(val code: Int, val body: ByteArray)

    /** Must be called off the main thread. */
    fun download(context: Context): Int {
        val auth = SettingsStore.auth(context)
            ?: throw AuthRequiredException("Log in to Squadrats first")
        if (auth.expiresAtMs > 0 && auth.expiresAtMs < System.currentTimeMillis() + 60_000) {
            throw AuthRequiredException("Squadrats token expired")
        }

        // Step 1: API returns a link to the GeoJSON file.
        val apiUrl = SquadratsUrl.geojsonApi(auth.userId)
        val api = fetch(
            context, apiUrl,
            mapOf("Authorization" to "Bearer ${auth.bearer}", "Accept" to "application/json")
        )
        if (api.code == 401 || api.code == 403) {
            SettingsStore.clearAuth(context)
            throw AuthRequiredException("Squadrats rejected the token (HTTP ${api.code})")
        }
        check(api.code in 200..299) { "Squadrats API returned HTTP ${api.code}" }

        val apiText = api.body.toString(Charsets.UTF_8)
        Log.d(TAG, "API response: ${apiText.take(500)}")

        // Step 2: download the file (unless the API already returned GeoJSON itself).
        val bytes = if (looksLikeGeoJson(apiText)) {
            api.body
        } else {
            val link = extractLink(apiText)
                ?: throw IllegalStateException("No download link in API response: ${apiText.take(200)}")
            Log.d(TAG, "Download link: $link")
            val file = fetch(context, link, mapOf("Accept" to "application/geo+json, application/json, */*"))
            check(file.code in 200..299) { "GeoJSON download returned HTTP ${file.code}" }
            file.body
        }

        // Validate before replacing the last known-good cache.
        val collected = GeoJsonParser.parseCollectedTiles(bytes.toString(Charsets.UTF_8))
        context.openFileOutput(SettingsStore.CACHE_FILE, Context.MODE_PRIVATE).use {
            it.write(bytes)
        }
        // Also notifies a running map layer to reload the tiles.
        SettingsStore.saveCacheStats(context, collected.squadrats.size)
        return collected.squadrats.size
    }

    private fun looksLikeGeoJson(text: String): Boolean {
        val head = text.trimStart().take(2000)
        return head.startsWith("{") && head.contains("\"FeatureCollection\"")
    }

    /**
     * Expected response: {"url": "https://.../<timestamp>.geojson", "timestamp": ...}.
     * Falls back to any http(s) URL in the JSON if the format changes.
     */
    private fun extractLink(text: String): String? {
        val trimmed = text.trim()
        if (trimmed.startsWith("http")) return trimmed.trim('"')

        runCatching { JSONObject(trimmed).optString("url") }.getOrNull()
            ?.takeIf { it.startsWith("http") }
            ?.let { return it }

        val urls = mutableListOf<String>()
        fun walk(node: Any?) {
            when (node) {
                is JSONObject -> node.keys().forEach { walk(node.opt(it)) }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i))
                is String -> if (node.startsWith("http://") || node.startsWith("https://")) urls += node
            }
        }
        try {
            walk(if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed))
        } catch (_: org.json.JSONException) {
            // Not JSON: fall through to the string-literal check below.
        }
        if (urls.isEmpty() && trimmed.startsWith("\"")) {
            // JSON string literal containing the URL.
            runCatching { JSONArray("[$trimmed]").getString(0) }.getOrNull()
                ?.takeIf { it.startsWith("http") }?.let { urls += it }
        }
        return urls.firstOrNull { it.contains("geojson", ignoreCase = true) } ?: urls.firstOrNull()
    }

    /** Direct HTTP first; on network failure, retry via Karoo (Wi-Fi or phone over BT). */
    private fun fetch(context: Context, url: String, headers: Map<String, String>): HttpResult =
        try {
            fetchDirect(url, headers)
        } catch (e: IOException) {
            Log.d(TAG, "Direct request failed ($e), retrying via Karoo")
            fetchViaKaroo(context.applicationContext, url, headers)
        }

    private fun fetchDirect(url: String, headers: Map<String, String>): HttpResult {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 20_000
            connection.readTimeout = 60_000
            connection.requestMethod = "GET"
            connection.instanceFollowRedirects = true
            headers.forEach { (k, v) -> connection.setRequestProperty(k, v) }
            val code = connection.responseCode
            Log.d(TAG, "HTTP $code, Content-Type: ${connection.contentType}")
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.use { input ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    require(total <= MAX_BYTES) { "Downloaded file is larger than 50 MB" }
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: ByteArray(0)
            return HttpResult(code, body)
        } finally {
            connection.disconnect()
        }
    }

    private fun fetchViaKaroo(context: Context, url: String, headers: Map<String, String>): HttpResult {
        val karoo = KarooSystemService(context)
        // Holds either HttpResult (success) or Throwable (failure); first writer wins.
        val result = AtomicReference<Any?>(null)
        val done = CountDownLatch(1)
        var consumerId: String? = null

        fun finish(payload: Any) {
            if (result.compareAndSet(null, payload)) done.countDown()
        }

        karoo.connect { connected ->
            if (!connected) {
                finish(IOException("No connection to Karoo service"))
                return@connect
            }
            if (consumerId != null) return@connect
            consumerId = karoo.addConsumer<OnHttpResponse>(
                OnHttpResponse.MakeHttpRequest(
                    method = "GET",
                    url = url,
                    headers = headers,
                    waitForConnection = false
                ),
                onError = { err -> finish(IOException("Karoo HTTP: $err")) },
                onEvent = { event ->
                    val state = event.state
                    Log.d(TAG, "Karoo HTTP state: ${state::class.simpleName}")
                    if (state is HttpResponseState.Complete) {
                        finish(
                            if (state.error != null) IOException("Karoo HTTP: ${state.error}")
                            else HttpResult(state.statusCode, state.body ?: ByteArray(0))
                        )
                    }
                }
            )
        }

        try {
            if (!done.await(KAROO_TIMEOUT_SEC, TimeUnit.SECONDS)) {
                throw IOException("No internet: connect Wi-Fi or pair the phone via the Hammerhead app")
            }
            return when (val payload = result.get()) {
                is HttpResult -> payload
                is Throwable -> throw payload
                else -> throw IOException("Empty response")
            }
        } finally {
            consumerId?.let { karoo.removeConsumer(it) }
            karoo.disconnect()
        }
    }
}
