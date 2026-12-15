package com.metrovalencia.widget

import android.content.Context

/** What the user chose for one widget in its configuration screen. */
data class WidgetConfig(
    val stationIds: List<String>,
    val showTrainType: Boolean,
    /** Per station id, the destinations to show; a station missing here shows every train. */
    val destinations: Map<String, Set<String>> = emptyMap()
) {
    fun destinationsFor(stationId: String): Set<String> = destinations[stationId].orEmpty()
}

/** Per-widget storage, keyed by appWidgetId. */
object WidgetPrefs {

    private fun prefs(context: Context) =
        context.getSharedPreferences("widgets", Context.MODE_PRIVATE)

    fun load(context: Context, widgetId: Int): WidgetConfig? {
        val prefs = prefs(context)
        val ids = prefs.getString("stations_$widgetId", null) ?: return null
        return WidgetConfig(
            stationIds = ids.split(',').filter { it.isNotBlank() },
            showTrainType = prefs.getBoolean("type_$widgetId", false),
            destinations = decodeDestinations(prefs.getString("dest_$widgetId", null))
        )
    }

    fun save(context: Context, widgetId: Int, config: WidgetConfig) {
        prefs(context).edit()
            .putString("stations_$widgetId", config.stationIds.joinToString(","))
            .putBoolean("type_$widgetId", config.showTrainType)
            .putString("dest_$widgetId", encodeDestinations(config.destinations))
            .apply()
    }

    // "93<US>Dr. Lluch<RS>12<US>Machado<US>Aeroport": unit/record separators can't appear in station names.
    private const val UNIT = '\u001F'
    private const val RECORD = '\u001E'

    private fun encodeDestinations(destinations: Map<String, Set<String>>): String =
        destinations.filterValues { it.isNotEmpty() }.entries.joinToString(RECORD.toString()) { (id, names) ->
            (listOf(id) + names).joinToString(UNIT.toString())
        }

    private fun decodeDestinations(text: String?): Map<String, Set<String>> =
        text.orEmpty().split(RECORD).filter { it.isNotBlank() }.associate { record ->
            val parts = record.split(UNIT)
            parts.first() to parts.drop(1).toSet()
        }

    /** The nearest stop the widget is showing, as station id and distance in metres; null when it shows the chosen stops. */
    fun nearest(context: Context, widgetId: Int): Pair<String, Int>? {
        val prefs = prefs(context)
        val id = prefs.getString("nearest_$widgetId", null) ?: return null
        return id to prefs.getInt("nearest_dist_$widgetId", 0)
    }

    fun setNearest(context: Context, widgetId: Int, stationId: String, distanceMetres: Int) {
        prefs(context).edit()
            .putString("nearest_$widgetId", stationId)
            .putInt("nearest_dist_$widgetId", distanceMetres)
            .apply()
    }

    fun clearNearest(context: Context, widgetId: Int) {
        prefs(context).edit()
            .remove("nearest_$widgetId")
            .remove("nearest_dist_$widgetId")
            .apply()
    }

    /** Last rows drawn, so a resize or rotation can redraw them without a new request. */
    fun lastRows(context: Context, widgetId: Int): List<String>? =
        prefs(context).getString("rows_$widgetId", null)?.split('\n')

    fun setLastRows(context: Context, widgetId: Int, rows: List<String>) {
        prefs(context).edit().putString("rows_$widgetId", rows.joinToString("\n")).apply()
    }

    fun delete(context: Context, widgetId: Int) {
        val prefs = prefs(context)
        val editor = prefs.edit()
        prefs.all.keys.filter { it.endsWith("_$widgetId") }.forEach { editor.remove(it) }
        editor.apply()
    }
}
