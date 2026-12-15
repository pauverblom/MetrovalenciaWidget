package com.metrovalencia.widget

import android.content.Context
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types

/**
 * Works out where trains are going when FGV sends them without a destination, which it does
 * for many L6 trains and some L4 ones.
 *
 * Every train keeps the same vehicle number at every stop, so asking the next stop on its line
 * says which way it is moving: if it gets there later than here it is heading that way, if it
 * got there earlier it is coming from there. The train is then labelled with that end of the
 * line ("Marítim" or "Tossal del Rei" for L6), which is what direction filters compare against.
 *
 * The order of stops per line, in assets/line_stops.json, comes from the official app's own
 * database (table lineas, column stops).
 */
object Directions {

    @Volatile
    private var lineStopsCache: Map<Int, List<String>>? = null

    /**
     * Calls [onDone] with [results] where every train without a destination whose direction
     * could be found now has one. Asks FGV once for each neighbouring stop needed; when there
     * is nothing to resolve, it calls [onDone] straight away.
     */
    fun resolve(
        context: Context,
        stationIds: List<String>,
        results: List<Result<List<Train>>>,
        onDone: (List<Result<List<Train>>>) -> Unit
    ) {
        val lineStops = lineStops(context)

        // For each station, the neighbour to ask about each line that has trains with no destination.
        val neighbours: List<Map<Int, Neighbour>> = stationIds.zip(results).map { (stationId, result) ->
            result.getOrNull().orEmpty()
                .filter { it.destino == null && it.vehicle != null && it.line != null }
                .mapNotNull { it.line }
                .distinct()
                .mapNotNull { line -> neighbour(context, lineStops[line], stationId)?.let { line to it } }
                .toMap()
        }

        val toAsk = neighbours.flatMap { it.values }.map { it.stationId }.distinct()
        if (toAsk.isEmpty()) {
            onDone(results)
            return
        }

        MetroApi.fetch(toAsk, quick = true) { neighbourResults ->
            val trainsAt = toAsk.zip(neighbourResults).associate { (id, result) -> id to result.getOrNull().orEmpty() }

            onDone(results.mapIndexed { i, result ->
                result.map { trains ->
                    trains.map { train -> train.copy(destino = train.destino ?: guess(train, neighbours[i], trainsAt)) }
                }
            })
        }
    }

    /** The next stop on [stops] after [stationId] (or the one before, at the end of the line), and where each way leads. */
    private class Neighbour(val stationId: String, val towards: String, val awayFrom: String)

    private fun neighbour(context: Context, stops: List<String>?, stationId: String): Neighbour? {
        if (stops == null || stops.size < 2) return null
        val i = stops.indexOf(stationId)
        if (i < 0) return null

        val first = Stations.byId(context, stops.first())?.name ?: return null
        val last = Stations.byId(context, stops.last())?.name ?: return null
        return if (i < stops.size - 1) Neighbour(stops[i + 1], towards = last, awayFrom = first)
        else Neighbour(stops[i - 1], towards = first, awayFrom = last)
    }

    private fun guess(train: Train, neighbours: Map<Int, Neighbour>, trainsAt: Map<String, List<Train>>): String? {
        val neighbour = neighbours[train.line] ?: return null
        val there = trainsAt[neighbour.stationId].orEmpty()
            .firstOrNull { it.vehicle == train.vehicle && it.line == train.line } ?: return null
        val hereSeconds = train.seconds ?: return null
        val thereSeconds = there.seconds ?: return null
        return when {
            thereSeconds > hereSeconds -> neighbour.towards
            thereSeconds < hereSeconds -> neighbour.awayFrom
            else -> null
        }
    }

    private fun lineStops(context: Context): Map<Int, List<String>> =
        lineStopsCache ?: synchronized(this) {
            lineStopsCache ?: loadLineStops(context).also { lineStopsCache = it }
        }

    private fun loadLineStops(context: Context): Map<Int, List<String>> {
        val json = context.assets.open("line_stops.json").bufferedReader().use { it.readText() }
        val type = Types.newParameterizedType(
            Map::class.java, String::class.java,
            Types.newParameterizedType(List::class.java, Int::class.javaObjectType)
        )
        val raw = Moshi.Builder().build().adapter<Map<String, List<Int>>>(type).fromJson(json).orEmpty()
        return raw.entries.associate { (line, stops) -> line.toInt() to stops.map { it.toString() } }
    }
}
