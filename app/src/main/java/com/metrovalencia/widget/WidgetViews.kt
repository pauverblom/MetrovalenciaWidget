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
 * [arrow] puts "→" in front of the name, for the nearest stop's destinations.
 */
@JsonClass(generateAdapter = true)
data class WidgetRow(
    val name: String,
    val direction: String? = null,
    val note: String? = null,
    val times: List<RowTime> = emptyList(),
    val arrow: Boolean = false,
    val status: String? = null
)

/** Draws the widget. Every call sends a full RemoteViews, so the buttons always keep their intents. */
object WidgetViews {

    const val MAX_ROWS = 4

    private const val GREY = 0xFFAEB4C0.toInt()

    private val ROW_IDS = intArrayOf(R.id.row1, R.id.row2, R.id.row3, R.id.row4)
    private val NAME_IDS = intArrayOf(R.id.name1, R.id.name2, R.id.name3, R.id.name4)
    private val BADGE_A_IDS = intArrayOf(R.id.badgeA1, R.id.badgeA2, R.id.badgeA3, R.id.badgeA4)
    private val TIME_A_IDS = intArrayOf(R.id.timeA1, R.id.timeA2, R.id.timeA3, R.id.timeA4)
    private val BADGE_B_IDS = intArrayOf(R.id.badgeB1, R.id.badgeB2, R.id.badgeB3, R.id.badgeB4)
    private val TIME_B_IDS = intArrayOf(R.id.timeB1, R.id.timeB2, R.id.timeB3, R.id.timeB4)
    private val CELL_A_IDS = intArrayOf(R.id.cellA1, R.id.cellA2, R.id.cellA3, R.id.cellA4)
    private val CELL_B_IDS = intArrayOf(R.id.cellB1, R.id.cellB2, R.id.cellB3, R.id.cellB4)

    /**
     * Both time columns read "④ 45 min", 76 dp wide, when that still leaves room for a
     * 16-character name; narrower widgets write "④ 45 m" in 58 dp columns instead.
     */
    private class Columns(val widthDp: Float, val unit: String, val nameChars: Int)

    fun showRows(context: Context, widgetId: Int, rows: List<WidgetRow>, loading: Boolean = false) {
        val views = baseViews(context, widgetId)
        val columns = columns(context, widgetId)
        val maxChars = columns.nameChars

        for (i in 0 until MAX_ROWS) {
            val row = rows.getOrNull(i)
            views.setViewVisibility(ROW_IDS[i], if (row != null) View.VISIBLE else View.GONE)
            if (row == null) continue

            views.setTextViewText(NAME_IDS[i], nameText(row, maxChars))

            views.setViewLayoutWidth(CELL_A_IDS[i], columns.widthDp, TypedValue.COMPLEX_UNIT_DIP)
            if (row.times.isEmpty() && row.status != null) {
                // The message takes the place of both columns.
                views.setViewVisibility(CELL_A_IDS[i], View.GONE)
                views.setViewLayoutWidth(CELL_B_IDS[i], columns.widthDp * 2 + 8, TypedValue.COMPLEX_UNIT_DIP)
                views.setViewVisibility(BADGE_B_IDS[i], View.GONE)
                views.setTextViewText(TIME_B_IDS[i], grey(row.status))
                continue
            }
            views.setViewVisibility(CELL_A_IDS[i], View.VISIBLE)
            views.setViewLayoutWidth(CELL_B_IDS[i], columns.widthDp, TypedValue.COMPLEX_UNIT_DIP)

            // With a single train it goes in the right-hand column, so minutes stay aligned.
            val first = row.times.getOrNull(0)
            val second = row.times.getOrNull(1)
            setTime(views, BADGE_A_IDS[i], TIME_A_IDS[i], if (second != null) first else null, columns.unit)
            setTime(views, BADGE_B_IDS[i], TIME_B_IDS[i], second ?: first, columns.unit)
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
     * Picks the time columns for this widget's width and works out roughly how many characters
     * fit in the name column. Margins and buttons take 77 dp, the columns 2 × width + 8 dp, and a
     * 15 sp character averages about 8 dp, more with a larger system font.
     */
    private fun columns(context: Context, widgetId: Int): Columns {
        val widthDp = AppWidgetManager.getInstance(context)
            .getAppWidgetOptions(widgetId)
            .getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH)
            .takeIf { it > 0 } ?: 360
        val charDp = 8f * context.resources.configuration.fontScale
        fun chars(columnDp: Float) = ((widthDp - 77 - columnDp * 2 - 8) / charDp).toInt().coerceAtLeast(6)

        return if (chars(76f) >= 16) Columns(76f, "min", chars(76f)) else Columns(58f, "m", chars(58f))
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
        WidgetRow(station.name, direction(destinations))

    /** A chosen stop with its next two trains. */
    fun stopRow(station: Station, destinations: Set<String>, trains: List<Train>): WidgetRow {
        val matching = filter(trains, destinations)
        return WidgetRow(
            name = station.name,
            direction = direction(destinations),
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
        WidgetRow(station.name, direction(destinations), status = "sin datos")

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
        val header = WidgetRow("📍 ${station.name}", direction(destinations), note = distance)
        if (allTrains == null) return listOf(header)

        val trains = filter(allTrains, destinations)
        if (trains.isEmpty()) {
            return listOf(header.copy(status = if (allTrains.isEmpty()) "sin trenes" else "otra dirección"))
        }

        // Trains are sorted soonest first, so groupBy keeps destinations in order of their next train.
        // FGV sometimes sends a train with no destination.
        return listOf(header) + trains.groupBy { it.destino ?: "L${it.line ?: "?"} (sin destino)" }.entries
            .take(WidgetViews.MAX_ROWS - 1)
            .map { (destination, toThere) -> WidgetRow(destination, times = toThere.take(2).map(::time), arrow = true) }
    }
}
