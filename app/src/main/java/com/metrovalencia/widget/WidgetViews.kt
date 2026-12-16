package com.metrovalencia.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.squareup.moshi.JsonClass

/** One train in a row: its line (for the badge) and whole minutes until it arrives. */
@JsonClass(generateAdapter = true)
data class RowTime(val line: Int?, val minutes: Int)

/**
 * One row of the widget's table. [name] is shortened to fit the widget; [direction] is shown
 * after it as "→ Dr. Lluch" and [note] as "· 240 m", both in grey; [times] fill the two columns
 * on the right, and when there are none [status] ("sin trenes") takes their place.
 * [arrow] puts "→" in front of the name, for the nearest stop's destinations. Tapping a row
 * with a [stationId] expands that stop (or, in the expanded view, goes back).
 */
@JsonClass(generateAdapter = true)
data class WidgetRow(
    val name: String,
    val direction: String? = null,
    val note: String? = null,
    val times: List<RowTime> = emptyList(),
    val arrow: Boolean = false,
    val status: String? = null,
    val stationId: String? = null
)

/** Draws the widget. Every call sends a full RemoteViews, so the buttons always keep their intents. */
object WidgetViews {

    const val MAX_ROWS = 4

    private const val GREY = 0xFFAEB4C0.toInt()

    private val ROW_IDS = intArrayOf(R.id.row1, R.id.row2, R.id.row3, R.id.row4)
    private val NAME_IDS = intArrayOf(R.id.name1, R.id.name2, R.id.name3, R.id.name4)
    /** Time columns of each row, left to right; the normal view uses the first two. */
    private val CELL_IDS = arrayOf(
        intArrayOf(R.id.cellA1, R.id.cellB1, R.id.cellC1, R.id.cellD1),
        intArrayOf(R.id.cellA2, R.id.cellB2, R.id.cellC2, R.id.cellD2),
        intArrayOf(R.id.cellA3, R.id.cellB3, R.id.cellC3, R.id.cellD3),
        intArrayOf(R.id.cellA4, R.id.cellB4, R.id.cellC4, R.id.cellD4),
    )
    private val BADGE_IDS = arrayOf(
        intArrayOf(R.id.badgeA1, R.id.badgeB1, R.id.badgeC1, R.id.badgeD1),
        intArrayOf(R.id.badgeA2, R.id.badgeB2, R.id.badgeC2, R.id.badgeD2),
        intArrayOf(R.id.badgeA3, R.id.badgeB3, R.id.badgeC3, R.id.badgeD3),
        intArrayOf(R.id.badgeA4, R.id.badgeB4, R.id.badgeC4, R.id.badgeD4),
    )
    private val TIME_IDS = arrayOf(
        intArrayOf(R.id.timeA1, R.id.timeB1, R.id.timeC1, R.id.timeD1),
        intArrayOf(R.id.timeA2, R.id.timeB2, R.id.timeC2, R.id.timeD2),
        intArrayOf(R.id.timeA3, R.id.timeB3, R.id.timeC3, R.id.timeD3),
        intArrayOf(R.id.timeA4, R.id.timeB4, R.id.timeC4, R.id.timeD4),
    )
    private const val MAX_COLUMNS = 4
    private const val COLUMN_GAP_DP = 8f

    /** [count] time columns, each [widthDp] wide, writing "④ 45 [unit]"; [nameChars] is what's left for the name. */
    private class Columns(val count: Int, val widthDp: Float, val unit: String, val nameChars: Int)

    fun showRows(context: Context, widgetId: Int, rows: List<WidgetRow>, loading: Boolean = false) {
        val views = baseViews(context, widgetId)
        val expanded = WidgetPrefs.expanded(context, widgetId) != null
        val columns = columns(context, widgetId, wanted = rows.maxOfOrNull { it.times.size }?.coerceAtLeast(2) ?: 2)

        for (i in 0 until MAX_ROWS) {
            val row = rows.getOrNull(i)
            views.setViewVisibility(ROW_IDS[i], if (row != null) View.VISIBLE else View.GONE)
            if (row == null) continue

            views.setTextViewText(NAME_IDS[i], nameText(row, columns.nameChars))
            views.setOnClickPendingIntent(ROW_IDS[i], row.stationId?.let { expandIntent(context, widgetId, i, it) })

            val cells = CELL_IDS[i]
            for (c in 0 until MAX_COLUMNS) {
                views.setViewVisibility(cells[c], if (c < columns.count) View.VISIBLE else View.GONE)
                views.setViewLayoutWidth(cells[c], columns.widthDp, TypedValue.COMPLEX_UNIT_DIP)
            }

            if (row.times.isEmpty() && row.status != null) {
                // The message takes the place of every column: the last one widens over the rest.
                val last = columns.count - 1
                for (c in 0 until last) views.setViewVisibility(cells[c], View.GONE)
                views.setViewLayoutWidth(
                    cells[last],
                    columns.widthDp * columns.count + COLUMN_GAP_DP * last,
                    TypedValue.COMPLEX_UNIT_DIP
                )
                views.setViewVisibility(BADGE_IDS[i][last], View.GONE)
                views.setTextViewText(TIME_IDS[i][last], grey(row.status))
                continue
            }

            // Trains fill the right-hand columns, so with fewer trains the minutes still line up.
            val shown = row.times.take(columns.count)
            val firstColumn = columns.count - shown.size
            for (c in 0 until columns.count) {
                setTime(views, BADGE_IDS[i][c], TIME_IDS[i][c], shown.getOrNull(c - firstColumn), columns.unit)
            }
        }
        views.setViewVisibility(R.id.rows, View.VISIBLE)
        views.setViewVisibility(R.id.errorTextView, View.GONE)

        // While a stop is expanded, ⟳ reads as "back": it returns to the chosen stops.
        views.setImageViewResource(R.id.button, if (expanded) R.drawable.ic_back else android.R.drawable.stat_notify_sync)
        views.setContentDescription(R.id.button, if (expanded) "Volver a mis paradas" else context.getString(R.string.contentDescription))
        setLoading(views, loading)

        update(context, widgetId, views)
        if (!loading) WidgetPrefs.setLastRows(context, widgetId, rows)
    }

    private fun expandIntent(context: Context, widgetId: Int, row: Int, stationId: String): PendingIntent {
        val intent = Intent(context, MetrovalenciaWidget::class.java).apply {
            action = MetrovalenciaWidget.ACTION_EXPAND
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(MetrovalenciaWidget.EXTRA_STATION, stationId)
        }
        // One request code per widget and row, so each row keeps its own station.
        return PendingIntent.getBroadcast(
            context,
            widgetId * MAX_ROWS + row + 1_000_000,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun showError(context: Context, widgetId: Int, message: String) {
        val views = baseViews(context, widgetId)

        views.setViewVisibility(R.id.rows, View.GONE)
        views.setViewVisibility(R.id.errorTextView, View.VISIBLE)
        views.setTextViewText(R.id.errorTextView, message)
        setLoading(views, false)

        update(context, widgetId, views)
    }

    private fun nameText(row: WidgetRow, maxChars: Int): CharSequence {
        val text = SpannableStringBuilder()
        if (row.arrow) text.append("→ ")
        val name = StopNames.shorten(row.name, maxChars - text.length)
        text.append(name)

        // The direction gets whatever room the name left; it's dropped when that is too little to read.
        val room = maxChars - text.length - 3
        if (row.direction != null && room >= 5) {
            appendGrey(text, " → " + StopNames.shorten(row.direction, room))
        }
        if (row.note != null) appendGrey(text, " · " + row.note)
        return text
    }

    private fun setTime(views: RemoteViews, badgeId: Int, timeId: Int, time: RowTime?, unit: String) {
        if (time == null) {
            views.setViewVisibility(badgeId, View.GONE)
            views.setTextViewText(timeId, "")
            return
        }

        val line = time.line
        if (line != null) {
            val colour = LineColors.of(line)
            views.setViewVisibility(badgeId, View.VISIBLE)
            views.setTextViewText(badgeId, line.toString())
            views.setColorStateList(badgeId, "setBackgroundTintList", ColorStateList.valueOf(colour))
            views.setTextColor(badgeId, LineColors.textOn(colour))
        } else {
            views.setViewVisibility(badgeId, View.GONE)
        }

        val text = SpannableStringBuilder(if (time.minutes < 1) "<1" else time.minutes.toString())
        appendGrey(text, " $unit")
        views.setTextViewText(timeId, text)
    }

    private fun grey(part: String) = SpannableStringBuilder().also { appendGrey(it, part) }

    private fun appendGrey(text: SpannableStringBuilder, part: String) {
        val start = text.length
        text.append(part)
        text.setSpan(ForegroundColorSpan(GREY), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        text.setSpan(RelativeSizeSpan(0.85f), start, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /**
     * Picks the time columns for this widget's width. Margins and buttons take 77 dp, each column
     * its width plus an 8 dp gap, and a 15 sp character averages about 8 dp (more with a larger
     * system font).
     *
     * The normal view has two columns reading "④ 45 min", 76 dp wide, when that leaves room for a
     * 16-character name, and "④ 45 m" in 58 dp otherwise. When rows have more trains (a stop's
     * expanded view), it fits as many "m" columns as leave a 12-character name, up to [wanted].
     */
    private fun columns(context: Context, widgetId: Int, wanted: Int): Columns {
        val widthDp = AppWidgetManager.getInstance(context)
            .getAppWidgetOptions(widgetId)
            .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            .takeIf { it > 0 } ?: 360
        val charDp = 8f * context.resources.configuration.fontScale
        fun chars(count: Int, columnDp: Float) =
            ((widthDp - 77 - (columnDp + COLUMN_GAP_DP) * count) / charDp).toInt().coerceAtLeast(6)

        if (wanted <= 2) {
            return if (chars(2, 76f) >= 16) Columns(2, 76f, "min", chars(2, 76f))
            else Columns(2, 58f, "m", chars(2, 58f))
        }
        val count = (MAX_COLUMNS downTo 2).first { it == 2 || (it <= wanted && chars(it, 58f) >= 12) }
        return Columns(count, 58f, "m", chars(count, 58f))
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

/** Official Metrovalencia line colours, as the official app stores them in its own database. */
object LineColors {

    private val COLOURS = mapOf(
        1 to "#FEC601", 2 to "#E60096", 3 to "#DD052C", 4 to "#014A99", 5 to "#008F71",
        6 to "#8884BF", 7 to "#F28D01", 8 to "#82CEE6", 9 to "#B8804F", 10 to "#B7DD79",
    ).mapValues { Color.parseColor(it.value) }

    private const val UNKNOWN = 0xFF757575.toInt()

    fun of(line: Int): Int = COLOURS[line] ?: UNKNOWN

    /** Dark digits on light badges (L1, L8, L10), white on the rest. */
    fun textOn(colour: Int): Int = if (Color.luminance(colour) > 0.4f) 0xFF1A1A1A.toInt() else Color.WHITE
}

/** Shortens stop names that don't fit, keeping the part people tell stops apart by. */
object StopNames {

    // " - " / " – " between two names, or a hyphen joining two capitalised names ("Granell-Montolivet").
    private val SEPARATOR = Regex("""\s+[–-]\s+|(?<=\p{Ll})-(?=\p{Lu})""")

    /**
     * Returns [name] when it has at most [maxChars] characters. Otherwise, a name made of two
     * (e.g. "Tarongers – Ernest Lluch") keeps the second whole and only the initials of the first
     * ("T. Ernest Lluch"); after that, words are cut to their initial from the left, never the last
     * one ("Vicent Andrés Estellés" → "V. Andrés Estellés"). If even that is too long, the widget
     * ends it with "…".
     */
    fun shorten(name: String, maxChars: Int): String {
        if (name.length <= maxChars) return name

        var short = name
        val parts = SEPARATOR.split(name, limit = 2)
        if (parts.size == 2) short = "${initials(parts[0])} ${parts[1]}"

        val words = short.split(' ').toMutableList()
        for (i in 0 until words.size - 1) {
            if (words.joinToString(" ").length <= maxChars) break
            if (abbreviable(words[i])) words[i] = words[i].first() + "."
        }
        return words.joinToString(" ")
    }

    /** "Tarongers" → "T.", "Ciutat Arts i Ciències" → "C.A.C."; words already cut ("Ll.") stay. */
    private fun initials(part: String): String =
        part.split(' ').filter { it.isNotEmpty() && it.first().isUpperCase() }.joinToString("") {
            if (it.endsWith('.')) it else "${it.first()}."
        }

    private fun abbreviable(word: String) =
        word.length > 2 && word.first().isUpperCase() && !word.endsWith('.')
}

/** Turns API trains into table rows. */
object TrainFormat {

    /** Trains going to one of [destinations]; every train when it is empty. */
    fun filter(trains: List<Train>, destinations: Set<String>): List<Train> =
        if (destinations.isEmpty()) trains else trains.filter { it.destino in destinations }

    /** The direction shown after a stop's name: only when it's filtered to one or two destinations. */
    private fun direction(destinations: Set<String>): String? =
        if (destinations.size in 1..2) destinations.joinToString("/") else null

    private fun time(train: Train) = RowTime(train.line, (train.seconds ?: 0) / 60)

    /** A chosen stop before its times arrive. */
    fun placeholderRow(station: Station, destinations: Set<String>) =
        WidgetRow(station.name, direction(destinations), stationId = station.id)

    /** A chosen stop with its next two trains. */
    fun stopRow(station: Station, destinations: Set<String>, trains: List<Train>): WidgetRow {
        val matching = filter(trains, destinations)
        return WidgetRow(
            name = station.name,
            direction = direction(destinations),
            stationId = station.id,
            times = matching.take(2).map(::time),
            // "otra dirección": trains are coming, just none to the chosen destinations.
            status = when {
                trains.isEmpty() -> "sin trenes"
                matching.isEmpty() -> "otra dirección"
                else -> null
            }
        )
    }

    fun failedRow(station: Station, destinations: Set<String>) =
        WidgetRow(station.name, direction(destinations), status = "sin datos", stationId = station.id)

    /** "📍 Colón · 240 m", then one row per destination with its next two trains, soonest first. */
    fun nearestRows(
        station: Station,
        distanceMetres: Int,
        destinations: Set<String>,
        allTrains: List<Train>?
    ): List<WidgetRow> {
        val distance = if (distanceMetres < 1000) {
            "$distanceMetres m"
        } else {
            String.format("%.1f km", distanceMetres / 1000.0)
        }
        val header = WidgetRow("📍 ${station.name}", direction(destinations), note = distance, stationId = station.id)
        if (allTrains == null) return listOf(header)

        val trains = filter(allTrains, destinations)
        if (trains.isEmpty()) {
            return listOf(header.copy(status = if (allTrains.isEmpty()) "sin trenes" else "otra dirección"))
        }

        // Trains are sorted soonest first, so groupBy keeps destinations in order of their next train.
        // FGV sometimes sends a train with no destination.
        return listOf(header) + trains.groupBy { it.destino ?: "L${it.line ?: "?"} (sin destino)" }.entries
            .take(WidgetViews.MAX_ROWS - 1)
            .map { (destination, toThere) ->
                WidgetRow(destination, times = toThere.take(2).map(::time), arrow = true, stationId = station.id)
            }
    }

    /**
     * A stop on its own: a header, then one row per destination with every train FGV sends for
     * it (the widget shows as many as fit). The destinations chosen for the stop come first.
     */
    fun expandedRows(station: Station, destinations: Set<String>, allTrains: List<Train>?): List<WidgetRow> {
        val header = WidgetRow(station.name, stationId = station.id)
        if (allTrains == null) return listOf(header)
        if (allTrains.isEmpty()) return listOf(header.copy(status = "sin trenes"))

        val byDestination = allTrains.groupBy { it.destino ?: "L${it.line ?: "?"} (sin destino)" }.entries
            .sortedBy { (destination, _) -> if (destination in destinations) 0 else 1 }
        return listOf(header) + byDestination.take(WidgetViews.MAX_ROWS - 1).map { (destination, toThere) ->
            WidgetRow(destination, times = toThere.map(::time), arrow = true, stationId = station.id)
        }
    }
}
