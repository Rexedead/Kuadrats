package com.example.squadratskaroo

data class GeoPoint(val lat: Double, val lon: Double)

data class CollectedTiles(
    val squadrats: MutableSet<Long>,
    val squadratinhos: MutableSet<Long>
)
