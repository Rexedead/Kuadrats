package com.example.squadratskaroo

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object SquadratsUrl {
    private const val API = "https://mainframe-api.squadrats.com"

    /** Endpoint that responds with a download link for the user's GeoJSON. */
    fun geojsonApi(userId: String): String {
        val clean = userId.trim()
        require(clean.isNotEmpty()) { "Log in to Squadrats first" }
        val encoded = URLEncoder.encode(clean, StandardCharsets.UTF_8.name()).replace("+", "%20")
        return "$API/squadrants/$encoded/geojson/earth"
    }
}
