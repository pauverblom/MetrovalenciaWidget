package com.metrovalencia.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

/** Draws the widget. Every call sends a full RemoteViews, so the buttons always keep their intents. */
object WidgetViews {

    const val MAX_ROWS = 4

    private val ROW_IDS = intArrayOf(R.id.textView, R.id.textView2, R.id.textView3, R.id.textView4)

    fun showRows(context: Context, widgetId: Int, rows: List<String>, loading: Boolean = false) {
        val views = baseViews(context, widgetId)

        ROW_IDS.forEachIndexed { i, viewId ->
            val text = rows.getOrNull(i)
            views.setViewVisibility(viewId, if (text != null) View.VISIBLE else View.GONE)
            views.setTextViewText(viewId, text ?: "")
        }
        views.setViewVisibility(R.id.rows, View.VISIBLE)
        views.setViewVisibility(R.id.errorTextView, View.GONE)
        setLoading(views, loading)

        update(context, widgetId, views)
        if (!loading) WidgetPrefs.setLastRows(context, widgetId, rows)
    }

    fun showError(context: Context, widgetId: Int, message: String) {
        val views = baseViews(context, widgetId)

        views.setViewVisibility(R.id.rows, View.GONE)
        views.setViewVisibility(R.id.errorTextView, View.VISIBLE)
        views.setTextViewText(R.id.errorTextView, message)
        setLoading(views, false)

        update(context, widgetId, views)
    }

    /** While loading, the spinner takes the refresh button's place, so a second tap can't start another request. */
    private fun setLoading(views: RemoteViews, loading: Boolean) {
        views.setViewVisibility(R.id.progressBar2, if (loading) View.VISIBLE else View.INVISIBLE)
        views.setViewVisibility(R.id.button, if (loading) View.INVISIBLE else View.VISIBLE)
    }

    private fun update(context: Context, widgetId: Int, views: RemoteViews) {
        AppWidgetManager.getInstance(context).updateAppWidget(widgetId, views)
    }

    private fun baseViews(context: Context, widgetId: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.metrovalencia_widget)

        // ⟳ shows the stops chosen in the configuration screen again and refreshes them.
        val refreshIntent = Intent(context, MetrovalenciaWidget::class.java).apply {
            action = MetrovalenciaWidget.ACTION_REFRESH
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        }
        views.setOnClickPendingIntent(
            R.id.button,
            PendingIntent.getBroadcast(context, widgetId, refreshIntent, PendingIntent.FLAG_IMMUTABLE)
        )

        // 📍 goes through an invisible activity: it can ask for the location permission and,
        // being in the foreground, lets the location service use "while in use" access.
        val locateIntent = Intent(context, LocateActivity::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        views.setOnClickPendingIntent(
            R.id.locateButton,
            PendingIntent.getActivity(
                context,
                widgetId,
                locateIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )

        return views
    }
}

/** How trains are written in the widget. */
object TrainFormat {

    /**
     * Name for each capacity the API reports. The API has no field for single/double units or the
     * train's colour: capacity is the only hint, and so far it only ever reports 397 and 506.
     * Capacities missing here are shown as "N pl.".
     */
    private val TYPE_BY_CAPACITY: Map<Int, String> = emptyMap()

    fun type(train: Train): String? =
        train.capacity?.let { TYPE_BY_CAPACITY[it] ?: "$it pl." }

    fun minutes(train: Train): String {
        val minutes = (train.seconds ?: 0) / 60
        return if (minutes < 1) "<1 min" else "$minutes min"
    }

    /** Trains going to one of [destinations]; every train when it is empty. */
    fun filter(trains: List<Train>, destinations: Set<String>): List<Train> =
        if (destinations.isEmpty()) trains else trains.filter { it.destino in destinations }

    /** "Sagunt → Dr. Lluch" when the stop is filtered by direction, otherwise just "Sagunt". */
    fun stopLabel(station: Station, destinations: Set<String>): String = when {
        destinations.isEmpty() -> station.name
        destinations.size <= 2 -> "${station.name} → ${destinations.joinToString("/")}"
        else -> "${station.name} → ${destinations.size} destinos"
    }

    /** One row per chosen stop: "Colón: 2 min (5) / 4 min (3)". */
    fun stopRow(station: Station, destinations: Set<String>, trains: List<Train>, showType: Boolean): String {
        val label = stopLabel(station, destinations)
        val matching = filter(trains, destinations)
        if (matching.isEmpty()) return "$label: sin trenes"

        val text = matching.take(2).joinToString(" / ") { train ->
            val type = if (showType) type(train)?.let { ", $it" } ?: "" else ""
            "${minutes(train)} (${train.line ?: "?"}$type)"
        }
        return "$label: $text"
    }

    /** Header plus the next trains of the nearest stop: "📍 Colón · 230 m", "L5 → Aeroport: 2 min". */
    fun nearestRows(
        station: Station,
        distanceMetres: Int,
        destinations: Set<String>,
        allTrains: List<Train>,
        showType: Boolean
    ): List<String> {
        val trains = filter(allTrains, destinations)
        val distance = if (distanceMetres < 1000) {
            "$distanceMetres m"
        } else {
            String.format("%.1f km", distanceMetres / 1000.0)
        }
        val header = "📍 ${stopLabel(station, destinations)} · $distance"

        if (trains.isEmpty()) return listOf(header, "Sin trenes próximos")

        return listOf(header) + trains.take(WidgetViews.MAX_ROWS - 1).map { train ->
            val type = if (showType) type(train)?.let { " · $it" } ?: "" else ""
            "L${train.line ?: "?"} → ${train.destino ?: "?"}: ${minutes(train)}$type"
        }
    }
}
