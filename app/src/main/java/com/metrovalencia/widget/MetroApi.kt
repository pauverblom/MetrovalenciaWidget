package com.metrovalencia.widget

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** One upcoming train at a station. */
data class Train(
    val line: Int?,
    val destino: String?,
    val seconds: Int?,
    /** What FGV calls capacity; meant as occupancy, but it currently only reports 397 or 506. */
    val capacity: Int?,
    /** FGV's number for the train's run; the same at every stop it calls at, so it can be followed along the line. */
    val vehicle: Int? = null
)

/** Response of FGV's own app API: https://www.fgv.es/fgv/app/es/api/v1/V/horarios-prevision-3/{id} */
@JsonClass(generateAdapter = true)
data class FgvPrevisiones(val previsiones: List<FgvLinea>?)

@JsonClass(generateAdapter = true)
data class FgvLinea(val line: Int?, val trains: List<FgvTrain>?)

@JsonClass(generateAdapter = true)
data class FgvTrain(val destino: String?, val seconds: Int?, val capacity: Int?, val vehicle: Int?)

/** Response of the community mirror: https://metroapi.alexbadi.es/prevision/{id}/parse */
@JsonClass(generateAdapter = true)
data class AlexbadiPrevision(val previsiones: List<AlexbadiTrain>?)

@JsonClass(generateAdapter = true)
data class AlexbadiTrain(val line: Int?, val destino: String?, val seconds: Int?, val capacity: Int?)

object MetroApi {

    /**
     * FGV's own server, the one the official Metrovalencia app uses ("es" = language,
     * "V" = Valencia; Alicante is "A"). It is not a documented public API.
     */
    private val fgv = Source(
        url = { id -> "https://www.fgv.es/fgv/app/es/api/v1/V/horarios-prevision-3/$id" },
        parse = { json ->
            fgvAdapter.fromJson(json)?.previsiones.orEmpty().flatMap { linea ->
                linea.trains.orEmpty().map { Train(linea.line, it.destino, it.seconds, it.capacity, it.vehicle) }
            }
        }
    )

    /**
     * Where predictions come from, in order. FGV usually answers in under a second but now and
     * then a request hangs, so it gets a second try on a new call before falling back to the
     * alexbadi.es mirror of the same data. Station ids are the same in both.
     */
    private val sources: List<Source> = listOf(
        fgv,
        fgv,
        Source(
            url = { id -> "https://metroapi.alexbadi.es/prevision/$id/parse" },
            parse = { json ->
                alexbadiAdapter.fromJson(json)?.previsiones.orEmpty().map {
                    Train(it.line, it.destino, it.seconds, it.capacity)
                }
            }
        ),
    )

    private class Source(val url: (String) -> String, val parse: (okio.BufferedSource) -> List<Train>)

    // Three tries of 3 s still fit in a widget receiver's ~10 s budget.
    private val client = OkHttpClient.Builder()
        .callTimeout(3, TimeUnit.SECONDS)
        .build()

    private val moshi = Moshi.Builder().build()
    private val fgvAdapter = moshi.adapter(FgvPrevisiones::class.java)
    private val alexbadiAdapter = moshi.adapter(AlexbadiPrevision::class.java)

    /**
     * Fetches the upcoming trains of every station in parallel, soonest first.
     * [onDone] runs once, on a background thread, with one result per station in the same order.
     * A [quick] fetch asks FGV once, without retries or the fallback, so it takes at most 3 s.
     */
    fun fetch(stationIds: List<String>, quick: Boolean = false, onDone: (List<Result<List<Train>>>) -> Unit) {
        if (stationIds.isEmpty()) {
            onDone(emptyList())
            return
        }

        val results = arrayOfNulls<Result<List<Train>>>(stationIds.size)
        val pending = AtomicInteger(stationIds.size)

        stationIds.forEachIndexed { index, id ->
            fetchStation(id, 0, if (quick) 1 else sources.size) { result ->
                results[index] = result
                if (pending.decrementAndGet() == 0) onDone(results.map { it!! })
            }
        }
    }

    /** Tries the first [sourceCount] [sources] from [sourceIndex] on, moving to the next one when a request fails. */
    private fun fetchStation(
        stationId: String,
        sourceIndex: Int,
        sourceCount: Int,
        onDone: (Result<List<Train>>) -> Unit
    ) {
        val source = sources[sourceIndex]
        val request = Request.Builder()
            .url(source.url(stationId))
            .header("Accept", "application/json")
            .build()

        fun fail(e: Throwable) {
            if (sourceIndex + 1 < sourceCount) fetchStation(stationId, sourceIndex + 1, sourceCount, onDone)
            else onDone(Result.failure(e))
        }

        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = fail(e)

            override fun onResponse(call: Call, response: Response) {
                val result = runCatching {
                    response.use {
                        if (!it.isSuccessful) throw IOException("Error ${it.code} del servidor")
                        source.parse(it.body.source())
                            .filter { train -> train.seconds != null }
                            .sortedBy { train -> train.seconds }
                    }
                }
                result.fold(onSuccess = { onDone(result) }, onFailure = { fail(it) })
            }
        })
    }
}
