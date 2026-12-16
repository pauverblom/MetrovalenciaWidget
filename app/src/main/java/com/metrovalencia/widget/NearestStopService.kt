package com.metrovalencia.widget

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Short-lived foreground service started by [LocateActivity]: gets one location fix, finds the
 * closest station, shows its next trains in the widget and stops.
 */
class NearestStopService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must happen within a few seconds of startForegroundService, whatever comes next.
        startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)

        val widgetId = intent?.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        val request = WidgetPrefs.startRequest(widgetId)
        WidgetViews.showRows(this, widgetId, listOf(WidgetRow("📍 Buscando ubicación…")), loading = true)

        locate { location, error ->
            if (!WidgetPrefs.isLatest(widgetId, request)) {
                // The user tapped something else while waiting for the location.
                stopSelf(startId)
            } else if (location == null) {
                WidgetViews.showError(this, widgetId, error ?: "No se pudo obtener la ubicación")
                stopSelf(startId)
            } else {
                val (station, distance) = Stations.nearest(this, location.latitude, location.longitude)
                MetrovalenciaWidget.refreshNearest(this, widgetId, station, distance.toInt()) {
                    stopSelf(startId)
                }
            }
        }

        return START_NOT_STICKY
    }

    /** One fresh fix, falling back to the newest known location if none arrives in time. */
    private fun locate(onResult: (Location?, String?) -> Unit) {
        val locationManager = getSystemService(LocationManager::class.java)

        if (!locationManager.isLocationEnabled) {
            onResult(null, "Activa la ubicación del móvil y vuelve a tocar 📍")
            return
        }

        val hasFine = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val candidates = buildList {
            add(LocationManager.FUSED_PROVIDER)
            if (hasFine) add(LocationManager.GPS_PROVIDER)
            add(LocationManager.NETWORK_PROVIDER)
        }
        val provider = candidates.firstOrNull { locationManager.isProviderEnabled(it) }
        if (provider == null) {
            onResult(null, "No hay ningún proveedor de ubicación activo")
            return
        }

        val finished = AtomicBoolean(false)
        val cancel = CancellationSignal()
        val handler = Handler(Looper.getMainLooper())

        val timeout = Runnable {
            if (finished.compareAndSet(false, true)) {
                cancel.cancel()
                onResult(lastKnown(locationManager, candidates), "No se pudo obtener la ubicación a tiempo")
            }
        }
        handler.postDelayed(timeout, LOCATION_TIMEOUT_MS)

        try {
            locationManager.getCurrentLocation(provider, cancel, mainExecutor) { location ->
                if (finished.compareAndSet(false, true)) {
                    handler.removeCallbacks(timeout)
                    onResult(location ?: lastKnown(locationManager, candidates), null)
                }
            }
        } catch (e: SecurityException) {
            if (finished.compareAndSet(false, true)) {
                handler.removeCallbacks(timeout)
                onResult(null, "Sin permiso de ubicación. Toca 📍 para pedirlo")
            }
        }
    }

    private fun lastKnown(locationManager: LocationManager, providers: List<String>): Location? =
        providers.mapNotNull {
            try {
                locationManager.getLastKnownLocation(it)
            } catch (e: SecurityException) {
                null
            }
        }.maxByOrNull { it.elapsedRealtimeNanos }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Parada más cercana", NotificationManager.IMPORTANCE_MIN)
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setContentTitle("Buscando la parada más cercana")
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "nearest_stop"
        private const val NOTIFICATION_ID = 1
        private const val LOCATION_TIMEOUT_MS = 15_000L
    }
}
