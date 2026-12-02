package com.example.data.remote

import com.example.domain.model.HistoricalPoint
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Path
import retrofit2.http.Query
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.SortedMap
import java.util.TimeZone

@JsonClass(generateAdapter = true)
data class FrankfurterLatestResponse(
    val amount: Double? = null,
    val base: String? = null,
    val date: String? = null,
    val rates: Map<String, Double>? = null
)

@JsonClass(generateAdapter = true)
data class FrankfurterTimeSeriesResponse(
    val amount: Double? = null,
    val base: String? = null,
    val start_date: String? = null,
    val end_date: String? = null,
    val rates: Map<String, Map<String, Double>>? = null
)

interface FrankfurterApiService {
    @GET("latest")
    suspend fun getLatestRates(
        @Query("base") base: String = "USD",
        @Query("symbols") symbols: String? = null
    ): FrankfurterLatestResponse

    @GET("{range}")
    suspend fun getTimeSeries(
        @Path(value = "range", encoded = true) range: String,
        @Query("base") base: String = "USD",
        @Query("symbols") symbols: String? = null
    ): FrankfurterTimeSeriesResponse
}

object FrankfurterParser {
    private val utcDateParser = ThreadLocal.withInitial {
        SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
    }

    /**
     * Anchors Frankfurter ECB daily reference rates at 15:00 UTC (16:00 CET).
     */
    fun parseDateToEpochSec(dateIso: String): Long? {
        val clean = dateIso.trim()
        if (clean.length < 10) return null
        val midnightUtcMs = runCatching {
            utcDateParser.get()!!.parse(clean.substring(0, 10))?.time
        }.getOrNull() ?: return null
        return (midnightUtcMs / 1000L) + 15L * 3600L
    }

    fun formatUtcDate(timeMillis: Long): String =
        utcDateParser.get()!!.format(java.util.Date(timeMillis))

    fun extractLatestRatesPerUsd(
        response: FrankfurterLatestResponse,
        allowedCurrencies: Set<String>
    ): Map<String, Double> {
        val base = response.base?.trim()?.uppercase(Locale.US) ?: "USD"
        val rawRates = response.rates.orEmpty()
        val baseToUsdMultiplier = if (base == "USD") {
            1.0
        } else {
            val usdPerBase = rawRates["USD"]?.takeIf { it.isFinite() && it > 0.0 } ?: return emptyMap()
            1.0 / usdPerBase
        }

        return buildMap {
            if (allowedCurrencies.contains("USD")) {
                put("USD", 1.0)
            }
            rawRates.forEach { (rawCur, rate) ->
                val cur = rawCur.trim().uppercase(Locale.US)
                if (cur in allowedCurrencies && cur != "USD" && rate.isFinite() && rate > 0.0) {
                    val perUsd = if (base == "USD") rate else (rate * baseToUsdMultiplier)
                    if (perUsd.isFinite() && perUsd > 0.0) {
                        put(cur, perUsd)
                    }
                }
            }
        }
    }

    fun extractHistoricalSeriesByCurrency(
        response: FrankfurterTimeSeriesResponse,
        allowedCurrencies: Set<String>
    ): Map<String, SortedMap<Long, Double>> {
        val base = response.base?.trim()?.uppercase(Locale.US) ?: "USD"
        val byCurrency = linkedMapOf<String, SortedMap<Long, Double>>()
        response.rates.orEmpty().forEach { (dateIso, dayRates) ->
            val tsSec = parseDateToEpochSec(dateIso) ?: return@forEach
            val baseToUsdMultiplier = if (base == "USD") {
                1.0
            } else {
                val usdPerBase = dayRates["USD"]?.takeIf { it.isFinite() && it > 0.0 } ?: return@forEach
                1.0 / usdPerBase
            }
            dayRates.forEach { (rawCur, rawRate) ->
                val cur = rawCur.trim().uppercase(Locale.US)
                if (cur in allowedCurrencies && cur != "USD" && rawRate.isFinite() && rawRate > 0.0) {
                    val ratePerUsd = if (base == "USD") rawRate else (rawRate * baseToUsdMultiplier)
                    if (ratePerUsd.isFinite() && ratePerUsd > 0.0) {
                        byCurrency.getOrPut(cur) { sortedMapOf() }[tsSec] = ratePerUsd
                    }
                }
            }
        }
        return byCurrency
    }

    fun mergeLatestIntoSeries(
        seriesByCurrency: MutableMap<String, SortedMap<Long, Double>>,
        latestResponse: FrankfurterLatestResponse?,
        allowedCurrencies: Set<String>
    ) {
        if (latestResponse == null) return
        val tsSec = latestResponse.date?.let(::parseDateToEpochSec) ?: return
        val latestMap = extractLatestRatesPerUsd(latestResponse, allowedCurrencies)
        latestMap.forEach { (cur, rate) ->
            if (cur != "USD") {
                seriesByCurrency.getOrPut(cur) { sortedMapOf() }[tsSec] = rate
            }
        }
    }

    fun toHistoricalPoints(series: SortedMap<Long, Double>): List<HistoricalPoint> =
        series.entries.map { HistoricalPoint(timestampSec = it.key, value = it.value) }
}
