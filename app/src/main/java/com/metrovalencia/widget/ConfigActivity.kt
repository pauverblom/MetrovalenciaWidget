package com.metrovalencia.widget

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.Normalizer

/**
 * The widget's configuration screen: Android opens it when the widget is placed and from
 * "Personalizar" when it is long-pressed. There is no launcher icon; this is the only screen.
 */
class ConfigActivity : Activity() {

    private var widgetId = AppWidgetManager.INVALID_APPWIDGET_ID

    private lateinit var stations: List<Station>
    private var shown: List<Station> = emptyList()

    /** Chosen station ids, in the order they will appear in the widget. */
    private val selected = mutableListOf<String>()

    /** Direction filter per chosen station: the destinations to show (empty = all). */
    private val destinations = mutableMapOf<String, Set<String>>()

    /** Destinations live data shows at each chosen station, on top of the bundled ones. */
    private val liveDestinations = mutableMapOf<String, Set<String>>()

    private lateinit var myStops: LinearLayout

    private lateinit var selectedText: TextView
    private lateinit var adapter: StationAdapter
    private lateinit var locationButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // If the user backs out, the widget is not added.
        setResult(RESULT_CANCELED)

        widgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContentView(R.layout.activity_config)
        applySystemBarInsets(findViewById(R.id.configRoot))

        stations = Stations.all(this)
        shown = stations

        val existing = WidgetPrefs.load(this, widgetId)
        existing?.stationIds?.let { selected.addAll(it) }
        existing?.destinations?.let { destinations.putAll(it) }
        selected.forEach { loadLiveDestinations(it) }

        selectedText = findViewById(R.id.selectedText)
        myStops = findViewById(R.id.myStops)
        adapter = StationAdapter()

        val list = findViewById<ListView>(R.id.stationList)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> toggle(shown[position].id) }

        findViewById<EditText>(R.id.searchField).addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val query = normalize(s?.toString().orEmpty())
                shown = if (query.isEmpty()) stations else stations.filter { normalize(it.name).contains(query) }
                adapter.notifyDataSetChanged()
            }
        })

        val showTypeSwitch = findViewById<Switch>(R.id.showTypeSwitch)
        showTypeSwitch.isChecked = existing?.showTrainType ?: false

        locationButton = findViewById(R.id.locationButton)
        locationButton.setOnClickListener {
            requestPermissions(
                arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
                REQUEST_LOCATION
            )
        }
        updateLocationButton()

        findViewById<Button>(R.id.saveButton).setOnClickListener {
            if (selected.isEmpty()) {
                Toast.makeText(this, "Elige al menos una parada", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            save(showTypeSwitch.isChecked)
        }

        updateSelectedText()
    }

    private fun save(showTrainType: Boolean) {
        WidgetPrefs.save(
            this, widgetId,
            WidgetConfig(selected.toList(), showTrainType, destinations.filterKeys { it in selected })
        )

        // First fetch for the new settings, handled by the widget's own receiver.
        sendBroadcast(Intent(this, MetrovalenciaWidget::class.java).apply {
            action = MetrovalenciaWidget.ACTION_REFRESH
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(MetrovalenciaWidget.EXTRA_SILENT, true)
        })

        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId))
        finish()
    }

    private fun toggle(stationId: String) {
        if (selected.remove(stationId)) {
            destinations.remove(stationId)
        } else {
            if (selected.size >= WidgetViews.MAX_ROWS) {
                Toast.makeText(this, "Máximo ${WidgetViews.MAX_ROWS} paradas", Toast.LENGTH_SHORT).show()
                return
            }
            selected.add(stationId)
            loadLiveDestinations(stationId)
        }
        adapter.notifyDataSetChanged()
        updateSelectedText()
    }

    private fun updateSelectedText() {
        selectedText.text = if (selected.isEmpty()) {
            "Elige hasta ${WidgetViews.MAX_ROWS}, en el orden en que quieres verlas"
        } else {
            "${selected.size}/${WidgetViews.MAX_ROWS} · Toca una parada para elegir su dirección"
        }
        renderMyStops()
    }

    /** One row per chosen stop: "1. Sagunt", "Dirección: Dr. Lluch", and a remove button. */
    private fun renderMyStops() {
        myStops.removeAllViews()
        selected.forEachIndexed { index, id ->
            val station = stations.firstOrNull { it.id == id } ?: return@forEachIndexed

            val row = layoutInflater.inflate(R.layout.item_my_stop, myStops, false)
            val chosen = destinations[id].orEmpty()
            row.findViewById<TextView>(R.id.stopName).text = "${index + 1}. ${station.name}"
            row.findViewById<TextView>(R.id.stopDirection).text =
                if (chosen.isEmpty()) "Dirección: todas" else "Dirección: ${chosen.sorted().joinToString(", ")}"
            row.findViewById<View>(R.id.stopInfo).setOnClickListener { pickDirection(station) }
            row.findViewById<ImageButton>(R.id.stopRemove).setOnClickListener { toggle(id) }
            myStops.addView(row)
        }
    }

    /** Lets the user keep only the trains going to some destinations, e.g. only "Dr. Lluch" at Sagunt. */
    private fun pickDirection(station: Station) {
        val options = (Stations.knownDestinations(this, station) + liveDestinations[station.id].orEmpty())
            .filter { it != station.name }
            .distinct()
            .sorted()
        if (options.isEmpty()) {
            Toast.makeText(this, "No se conocen destinos para esta parada todavía", Toast.LENGTH_SHORT).show()
            return
        }

        val current = destinations[station.id].orEmpty()
        val checked = BooleanArray(options.size) { options[it] in current }

        AlertDialog.Builder(this)
            .setTitle("${station.name}: ¿hacia dónde vas?")
            .setMultiChoiceItems(options.toTypedArray(), checked) { _, which, isChecked -> checked[which] = isChecked }
            .setPositiveButton("Aceptar") { _, _ ->
                val picked = options.filterIndexed { i, _ -> checked[i] }.toSet()
                // Ticking every destination is the same as no filter.
                if (picked.isEmpty() || picked.size == options.size) destinations.remove(station.id)
                else destinations[station.id] = picked
                renderMyStops()
            }
            .setNeutralButton("Todas") { _, _ ->
                destinations.remove(station.id)
                renderMyStops()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Adds the destinations the API shows right now for this stop; silently does nothing if it fails. */
    private fun loadLiveDestinations(stationId: String) {
        MetroApi.fetch(listOf(stationId)) { results ->
            val names = results.single().getOrNull().orEmpty().mapNotNull { it.destino }.toSet()
            if (names.isNotEmpty()) runOnUiThread { liveDestinations[stationId] = names }
        }
    }

    private fun updateLocationButton() {
        val granted = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        locationButton.visibility = if (granted) View.GONE else View.VISIBLE
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_LOCATION) updateLocationButton()
    }

    /** The app targets Android 15+, which draws edge to edge: keep the content clear of the bars and keyboard. */
    private fun applySystemBarInsets(root: View) {
        val base = root.paddingLeft
        root.setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            view.setPadding(base + bars.left, base + bars.top, base + bars.right, base + bars.bottom)
            insets
        }
    }

    private fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{M}"), "").lowercase().trim()

    private inner class StationAdapter : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val view = (convertView ?: layoutInflater.inflate(
                android.R.layout.simple_list_item_multiple_choice, parent, false
            )) as CheckedTextView
            val station = shown[position]
            val order = selected.indexOf(station.id)
            val prefix = if (order >= 0) "${order + 1}. " else ""
            view.text = "$prefix${station.name}   ·   L${station.lines.joinToString(" L")}"
            view.isChecked = order >= 0
            return view
        }
    }

    companion object {
        private const val REQUEST_LOCATION = 1
    }
}
