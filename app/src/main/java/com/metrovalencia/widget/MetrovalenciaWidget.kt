package com.metrovalencia.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkInfo
import android.os.Bundle
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import java.util.concurrent.atomic.AtomicInteger

class MetrovalenciaWidget : AppWidgetProvider() {

    companion object {
        const val ACTION_REFRESH = "com.metrovalencia.widget.REFRESH"

        /** A tap on a row: shows that stop on its own, or goes back if it already is. */
        const val ACTION_EXPAND = "com.metrovalencia.widget.EXPAND"
        const val EXTRA_STATION = "station"

        /** Set on refreshes the user didn't tap for (e.g. right after saving the configuration). */
        const val EXTRA_SILENT = "silent"

        /** Shows the stops chosen in the configuration screen and fetches their times. */
        fun refreshStops(context: Context, widgetId: Int, onDone: () -> Unit) {
            val request = WidgetPrefs.startRequest(widgetId)
            WidgetPrefs.clearNearest(context, widgetId)
            WidgetPrefs.setExpanded(context, widgetId, null)

            val config = WidgetPrefs.load(context, widgetId)
            val stations = config?.stationIds.orEmpty().mapNotNull { Stations.byId(context, it) }
            if (config == null || stations.isEmpty()) {
                WidgetViews.showError(context, widgetId, "Mantén pulsado el widget y abre sus ajustes para elegir paradas")
                onDone()
                return
            }

            WidgetViews.showRows(
                context, widgetId,
                stations.map { TrainFormat.placeholderRow(it, config.destinationsFor(it.id)) },
                loading = true
            )

            if (batteryRestricted(context)) {
                WidgetViews.showError(context, widgetId, "Permite el uso de batería sin restricciones")
                onDone()
                return
            }

            val ids = stations.map { it.id }
            fetchWithDirections(context, ids) { results ->
                if (!WidgetPrefs.isLatest(widgetId, request)) {
                    // Something else took over the widget while this was loading.
                } else if (results.all { it.isFailure }) {
                    WidgetViews.showError(context, widgetId, errorText(context, results.first().exceptionOrNull()))
                } else {
                    val rows = stations.zip(results).map { (station, result) ->
                        result.fold(
                            onSuccess = { TrainFormat.stopRow(station, config.destinationsFor(station.id), it) },
                            onFailure = { TrainFormat.failedRow(station, config.destinationsFor(station.id)) }
                        )
                    }
                    WidgetViews.showRows(context, widgetId, rows)
                }
                onDone()
            }
        }

        /** Shows the next trains of [station], the stop closest to the user. */
        fun refreshNearest(context: Context, widgetId: Int, station: Station, distanceMetres: Int, onDone: () -> Unit) {
            val request = WidgetPrefs.startRequest(widgetId)
            WidgetPrefs.setNearest(context, widgetId, station.id, distanceMetres)
            WidgetPrefs.setExpanded(context, widgetId, null)
            val config = WidgetPrefs.load(context, widgetId)
            // If the nearest stop is one of the chosen ones, keep its direction filter.
            val destinations = config?.destinationsFor(station.id).orEmpty()

            WidgetViews.showRows(
                context, widgetId,
                TrainFormat.nearestRows(station, distanceMetres, destinations, null),
                loading = true
            )

            fetchWithDirections(context, listOf(station.id)) { results ->
                if (WidgetPrefs.isLatest(widgetId, request)) {
                    results.single().fold(
                        onSuccess = { trains ->
                            WidgetViews.showRows(
                                context, widgetId,
                                TrainFormat.nearestRows(station, distanceMetres, destinations, trains)
                            )
                        },
                        onFailure = { WidgetViews.showError(context, widgetId, errorText(context, it)) }
                    )
                }
                onDone()
            }
        }

        /** Shows [station] on its own, with every train FGV sends for it. */
        fun refreshExpanded(context: Context, widgetId: Int, station: Station, onDone: () -> Unit) {
            val request = WidgetPrefs.startRequest(widgetId)
            WidgetPrefs.setExpanded(context, widgetId, station.id)
            val destinations = WidgetPrefs.load(context, widgetId)?.destinationsFor(station.id).orEmpty()

            WidgetViews.showRows(context, widgetId, TrainFormat.expandedRows(station, destinations, null), loading = true)

            fetchWithDirections(context, listOf(station.id)) { results ->
                if (WidgetPrefs.isLatest(widgetId, request)) {
                    results.single().fold(
                        onSuccess = { trains ->
                            WidgetViews.showRows(context, widgetId, TrainFormat.expandedRows(station, destinations, trains))
                        },
                        onFailure = { WidgetViews.showError(context, widgetId, errorText(context, it)) }
                    )
                }
                onDone()
            }
        }

        /** Refreshes whatever the widget is showing now, without asking for the location again. */
        fun refreshCurrent(context: Context, widgetId: Int, onDone: () -> Unit) {
            val expanded = WidgetPrefs.expanded(context, widgetId)?.let { Stations.byId(context, it) }
            if (expanded != null) {
                refreshExpanded(context, widgetId, expanded, onDone)
                return
            }
            val nearest = WidgetPrefs.nearest(context, widgetId)
            val station = nearest?.let { Stations.byId(context, it.first) }
            if (nearest != null && station != null) {
                refreshNearest(context, widgetId, station, nearest.second, onDone)
            } else {
                refreshStops(context, widgetId, onDone)
            }
        }

        /** Fetches [ids] and fills in where trains go when FGV leaves it out (see [Directions]). */
        private fun fetchWithDirections(
            context: Context,
            ids: List<String>,
            onDone: (List<Result<List<Train>>>) -> Unit
        ) {
            MetroApi.fetch(ids) { results -> Directions.resolve(context, ids, results, onDone) }
        }

        fun vibrate(context: Context) {
            val vibrator = context.getSystemService(Vibrator::class.java)
            val vibrationAttributes = VibrationAttributes.Builder()
                .setUsage(VibrationAttributes.USAGE_PHYSICAL_EMULATION)
                .setFlags(
                    VibrationAttributes.FLAG_BYPASS_INTERRUPTION_POLICY,
                    VibrationAttributes.USAGE_CLASS_MASK
                )
                .build()
            vibrator.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK), vibrationAttributes)
        }

        private fun batteryRestricted(context: Context): Boolean {
            val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
            return powerManager.isPowerSaveMode && !powerManager.isIgnoringBatteryOptimizations(context.packageName)
        }

        private fun errorText(context: Context, e: Throwable?): String = when (e) {
            is java.io.InterruptedIOException -> "El servidor tarda en responder. Vuelve a intentarlo"
            is java.net.UnknownHostException, is java.net.ConnectException ->
                if (backgroundDataBlocked(context)) {
                    "Android bloquea los datos del widget en segundo plano. Actívalos en Ajustes › Apps › " +
                        "Metrovalencia Widget › Datos móviles"
                } else {
                    "Sin conexión a internet"
                }
            else -> e?.message ?: "No se pudieron cargar los horarios"
        }

        /**
         * True when Android is cutting this app off from the network while it isn't on screen, as
         * a widget never is: Data Saver without "unrestricted data" for the app, or the app's own
         * "background data" switch turned off. Requests then fail exactly as if there were no
         * connection.
         */
        private fun backgroundDataBlocked(context: Context): Boolean {
            val connectivity = context.getSystemService(ConnectivityManager::class.java)
            if (connectivity.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED) {
                return true
            }
            // getActiveNetworkInfo is the one call that reports the network as blocked for this app.
            @Suppress("DEPRECATION")
            return connectivity.activeNetworkInfo?.detailedState == NetworkInfo.DetailedState.BLOCKED
        }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        // Only widgets that already went through the configuration screen; a new one gets
        // its first update when the configuration is saved.
        val configured = appWidgetIds.filter { WidgetPrefs.load(context, it) != null }
        if (configured.isEmpty()) return

        val pendingResult = goAsync()
        val pending = AtomicInteger(configured.size)
        for (widgetId in configured) {
            refreshCurrent(context, widgetId) {
                if (pending.decrementAndGet() == 0) pendingResult.finish()
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)

        if (intent.action == ACTION_REFRESH) {
            val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return

            if (!intent.getBooleanExtra(EXTRA_SILENT, false)) vibrate(context)

            // Keep the receiver alive until the network calls come back.
            val pendingResult = goAsync()
            refreshStops(context, widgetId) { pendingResult.finish() }
        }

        if (intent.action == ACTION_EXPAND) {
            val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            val station = intent.getStringExtra(EXTRA_STATION)?.let { Stations.byId(context, it) }
            if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID || station == null) return

            vibrate(context)
            val pendingResult = goAsync()
            // A tap in the expanded view goes back to the chosen stops.
            if (WidgetPrefs.expanded(context, widgetId) != null) {
                refreshStops(context, widgetId) { pendingResult.finish() }
            } else {
                refreshExpanded(context, widgetId, station) { pendingResult.finish() }
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle?
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        // Resize or rotation: redraw what was there (this also re-attaches the buttons).
        val rows = WidgetPrefs.lastRows(context, appWidgetId) ?: return
        WidgetViews.showRows(context, appWidgetId, rows)
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        appWidgetIds.forEach { WidgetPrefs.delete(context, it) }
    }
}
