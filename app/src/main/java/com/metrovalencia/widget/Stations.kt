package com.metrovalencia.widget

import android.content.Context
import android.location.Location
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types

/**
 * A Metrovalencia station. [id] is the id the prediction endpoint
 * (https://metroapi.alexbadi.es/prevision/{id}/parse) expects.
 *
 * The list is bundled in assets/stations.json, built from the API's
 * /beta/paradas (ids, lines) and /metrodata/paradas (coordinates), with
 * Amistat, Ayora and Fira València taken from OpenStreetMap.
 */
@JsonClass(generateAdapter = true)
data class Station(
    val id: String,
    val name: String,
    val lines: List<Int>,
    val lat: Double,
    val lon: Double
)

object Stations {

    @Volatile
    private var cache: List<Station>? = null

    fun all(context: Context): List<Station> =
        cache ?: synchronized(this) {
            cache ?: load(context).also { cache = it }
        }

    fun byId(context: Context, id: String): Station? = all(context).firstOrNull { it.id == id }

    /** Closest station to the given point and its straight-line distance in metres. */
    fun nearest(context: Context, lat: Double, lon: Double): Pair<Station, Float> {
        val distance = FloatArray(1)
        return all(context)
            .map { station ->
                Location.distanceBetween(lat, lon, station.lat, station.lon, distance)
                station to distance[0]
            }
            .minBy { it.second }
    }

    @Volatile
    private var destinationsCache: Map<Int, List<String>>? = null

    /**
     * Destinations trains on the station's lines have been seen going to, from
     * assets/destinations.json. Used to pick a direction even when the API is down;
     * the configuration screen adds the ones live data shows.
     */
    fun knownDestinations(context: Context, station: Station): List<String> {
        val byLine = destinationsCache ?: synchronized(this) {
            destinationsCache ?: loadDestinations(context).also { destinationsCache = it }
        }
        return station.lines.flatMap { byLine[it].orEmpty() }.distinct()
    }

    private fun loadDestinations(context: Context): Map<Int, List<String>> {
        val json = context.assets.open("destinations.json").bufferedReader().use { it.readText() }
        val type = Types.newParameterizedType(
            Map::class.java, String::class.java,
            Types.newParameterizedType(List::class.java, String::class.java)
        )
        val raw = Moshi.Builder().build().adapter<Map<String, List<String>>>(type).fromJson(json).orEmpty()
        return raw.mapKeys { it.key.toInt() }
    }

    private fun load(context: Context): List<Station> {
        val json = context.assets.open("stations.json").bufferedReader().use { it.readText() }
        val type = Types.newParameterizedType(List::class.java, Station::class.java)
        return Moshi.Builder().build().adapter<List<Station>>(type).fromJson(json).orEmpty()
    }
}
