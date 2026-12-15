package com.metrovalencia.widget

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings

/**
 * Invisible screen behind the widget's 📍 button.
 *
 * A widget can't show a permission dialog by itself and, from the background, could only read
 * the location with "Allow all the time". Going through a (transparent) activity solves both:
 * it asks for the permission when needed, and the service it starts runs with ordinary
 * "while using the app" access.
 */
class LocateActivity : Activity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            close()
            return
        }

        if (savedInstanceState != null) return // permission dialog still open after a config change

        MetrovalenciaWidget.vibrate(this)

        if (hasLocationPermission()) {
            startLocating()
        } else {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQUEST_LOCATION
            )
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_LOCATION) return

        when {
            hasLocationPermission() -> startLocating()

            // "Don't ask again": Android won't show the dialog any more, so open the app's settings.
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION) -> {
                WidgetViews.showError(this, widgetId, "Activa el permiso de ubicación en Ajustes y vuelve a tocar 📍")
                startActivity(
                    Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
                close()
            }

            else -> {
                WidgetViews.showError(this, widgetId, "Sin permiso de ubicación. Toca 📍 para volver a pedirlo")
                close()
            }
        }
    }

    private fun startLocating() {
        startForegroundService(
            Intent(this, NearestStopService::class.java)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        )
        close()
    }

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun close() {
        finish()
        overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
    }

    companion object {
        private const val REQUEST_LOCATION = 1
    }
}
