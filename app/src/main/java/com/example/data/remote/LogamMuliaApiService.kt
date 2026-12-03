package com.example.data.remote

import com.example.domain.model.HistoricalPoint
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import okhttp3.ResponseBody
import retrofit2.http.GET
import retrofit2.http.Query
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs

@JsonClass(generateAdapter = true)
data class LogamMuliaResponse(
    val data: List<LogamMuliaItem>? = null
)

@JsonClass(generateAdapter = true)
data class LogamMuliaItem(
    val source: String? = null,
    val displayName: String? = null,
    val materialType: String? = null,
    val weight: Double? = null,
    val currency: String? = null,
    val sellPrice: Double? = null,
    val buybackPrice: Double? = null
)

interface LogamMuliaApiService {
    @GET("api/prices/anekalogam")
    suspend fun getAnekaLogamPrices(
        @Query("refresh") refresh: Boolean = false
    ): LogamMuliaResponse

    @GET("api/prices/galeri24")
    suspend fun getGaleri24Prices(
        @Query("refresh") refresh: Boolean = false
    ): LogamMuliaResponse

    @GET("api/prices/hargaemas-com")
    suspend fun getHargaEmasComPrices(
        @Query("refresh") refresh: Boolean = false
    ): LogamMuliaResponse

    @GET("api/prices/pegadaian")
    suspend fun getPegadaianPrices(
        @Query("refresh") refresh: Boolean = false
    ): LogamMuliaResponse

    @GET("api/prices/anekalogam/history")
    suspend fun getAnekaLogamHistory(): ResponseBody

    @GET("api/prices/galeri24/history")
    suspend fun getGaleri24History(): ResponseBody

    @GET("api/prices/hargaemas-com/history")
    suspend fun getHargaEmasComHistory(): ResponseBody

    @GET("api/prices/pegadaian/history")
    suspend fun getPegadaianHistory(): ResponseBody
}

object LogamMuliaHistoryParser {
    private val anyAdapter by lazy { Moshi.Builder().build().adapter(Any::class.java) }
    private val jakartaTz: TimeZone get() = TimeZone.getTimeZone("Asia/Jakarta")

    private data class RawHistoryEntry(
        val timestampSec: Long,
        val jakartaDayKey: String,
        val item: LogamMuliaItem
    )

    private data class ScoredHistoryCandidate(
        val timestampSec: Long,
        val perGramBuyback: Double,
        val hasExplicitBuyback: Boolean,
        val brandTier: Int,
        val weight: Double
    )

    fun parseHistoryPoints(rawJson: String, symbol: String): List<HistoricalPoint> {
        val root = runCatching { anyAdapter.fromJson(rawJson) }.getOrNull() ?: return emptyList()
        val cleanSym = symbol.trim().uppercase(Locale.US)
        val entries = mutableListOf<RawHistoryEntry>()
        collectEntries(node = root, inheritedDateSec = null, inheritedDayKey = null, inheritedMeta = emptyMap(), out = entries)
        if (entries.isEmpty()) return emptyList()

        // Group by timestamp when intraday timestamps exist; otherwise each Jakarta calendar day maps to one noon-WIB timestamp.
        val bestByTimestamp = linkedMapOf<Long, ScoredHistoryCandidate>()
        for (entry in entries) {
            val item = entry.item
            val cur = item.currency?.trim()?.uppercase(Locale.US)
            if (!cur.isNullOrEmpty() && cur != "IDR") continue

            val weight = item.weight?.takeIf { it.isFinite() && it > 0.0 } ?: 1.0
            val sellPerGram = item.sellPrice?.takeIf { it.isFinite() && it > 0.0 }?.div(weight)?.takeIf { it >= 500_000.0 }
            val explicitBuybackPerGram = item.buybackPrice?.takeIf { it.isFinite() && it > 0.0 }?.div(weight)?.takeIf { it >= 500_000.0 }
            val effectiveBuyback = explicitBuybackPerGram ?: sellPerGram ?: continue

            val tier = brandTierFor(cleanSym, item)
            if (tier >= 99 && (cleanSym.startsWith("ANTAM") || cleanSym.startsWith("UBS") || cleanSym.startsWith("GALERI"))) {
                continue
            }

            val candidate = ScoredHistoryCandidate(
                timestampSec = entry.timestampSec,
                perGramBuyback = effectiveBuyback,
                hasExplicitBuyback = explicitBuybackPerGram != null,
                brandTier = tier,
                weight = weight
            )
            val existing = bestByTimestamp[entry.timestampSec]
            if (existing == null || isBetterCandidate(candidate, existing)) {
                bestByTimestamp[entry.timestampSec] = candidate
            }
        }

        return bestByTimestamp.values
            .sortedBy { it.timestampSec }
            .map { HistoricalPoint(timestampSec = it.timestampSec, value = it.perGramBuyback) }
    }

    fun extractPreviousDayClose(
        historyPoints: List<HistoricalPoint>,
        liveBuybackPerGram: Double,
        nowMillis: Long = System.currentTimeMillis()
    ): Double? {
        if (historyPoints.isEmpty()) return null
        val sorted = historyPoints
            .filter { it.timestampSec > 0L && it.value >= 500_000.0 && it.value.isFinite() }
            .sortedBy { it.timestampSec }
        if (sorted.isEmpty()) return null

        val todayDayKey = jakartaDayKey(nowMillis / 1000L)
        val strictlyPriorDayPoint = sorted.lastOrNull { jakartaDayKey(it.timestampSec) < todayDayKey }
        if (strictlyPriorDayPoint != null) {
            return strictlyPriorDayPoint.value
        }

        // If all returned points are stamped on today's date, try the last distinct day before the latest entry's day
        val latestDayKey = jakartaDayKey(sorted.last().timestampSec)
        val priorEntryDayPoint = sorted.lastOrNull { jakartaDayKey(it.timestampSec) < latestDayKey }
        if (priorEntryDayPoint != null) {
            return priorEntryDayPoint.value
        }

        return if (liveBuybackPerGram > 0.0) null else sorted.first().value
    }

    fun jakartaDayKey(timestampSec: Long): String {
        val cal = Calendar.getInstance(jakartaTz, Locale.US)
        cal.timeInMillis = timestampSec * 1000L
        val y = cal.get(Calendar.YEAR)
        val m = cal.get(Calendar.MONTH) + 1
        val d = cal.get(Calendar.DAY_OF_MONTH)
        return String.format(Locale.US, "%04d-%02d-%02d", y, m, d)
    }

    private fun isBetterCandidate(a: ScoredHistoryCandidate, b: ScoredHistoryCandidate): Boolean {
        if (a.hasExplicitBuyback != b.hasExplicitBuyback) return a.hasExplicitBuyback
        if (a.brandTier != b.brandTier) return a.brandTier < b.brandTier
        val aIs1g = abs(a.weight - 1.0) <= 1e-6
        val bIs1g = abs(b.weight - 1.0) <= 1e-6
        if (aIs1g != bIs1g) return aIs1g
        val aSubGram = a.weight < 1.0
        val bSubGram = b.weight < 1.0
        if (aSubGram != bSubGram) return !aSubGram
        return abs(a.weight - 1.0) < abs(b.weight - 1.0)
    }

    private fun brandTierFor(cleanSym: String, item: LogamMuliaItem): Int {
        val mat = item.materialType?.trim()?.uppercase(Locale.US).orEmpty()
        val src = item.source?.trim()?.uppercase(Locale.US).orEmpty()
        val disp = item.displayName?.trim()?.uppercase(Locale.US).orEmpty()
        val combined = "$mat $disp"
        return when {
            cleanSym.startsWith("ANTAM") -> when {
                mat == "ANTAM" || mat == "EMAS ANTAM" || mat.startsWith("LM ANTAM") -> 0
                combined.contains("ANTAM") && !combined.contains("RETRO") && !combined.contains("NON PEGADAIAN") -> 1
                combined.contains("ANTAM") -> 2
                else -> 99
            }
            cleanSym.startsWith("UBS") -> when {
                mat == "UBS" || mat == "UBS GOLD" || mat == "EMAS UBS" -> 0
                combined.contains("UBS") && !combined.contains("DISNEY") && !combined.contains("SANRIO") -> 1
                combined.contains("UBS") -> 2
                else -> 99
            }
            cleanSym.startsWith("GALERI") -> when {
                mat == "GALERI 24" || mat == "GALERI24" -> 0
                combined.contains("GALERI") -> 1
                else -> 99
            }
            else -> when {
                src == "PEGADAIAN" || mat == "PEGADAIAN" || mat.contains("PEGADAIAN") -> 0
                mat == "GALERI 24" || mat == "GALERI24" -> 1
                else -> 2
            }
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun collectEntries(
        node: Any?,
        inheritedDateSec: Long?,
        inheritedDayKey: String?,
        inheritedMeta: Map<String, Any?>,
        out: MutableList<RawHistoryEntry>
    ) {
        when (node) {
            is List<*> -> {
                for (child in node) {
                    collectEntries(child, inheritedDateSec, inheritedDayKey, inheritedMeta, out)
                }
            }
            is Map<*, *> -> {
                val map = node as Map<String, Any?>
                val tsSec = extractTimestampSec(map) ?: inheritedDateSec
                val dayKey = tsSec?.let { jakartaDayKey(it) } ?: inheritedDayKey
                val mergedMeta = buildMap<String, Any?> {
                    putAll(inheritedMeta)
                    listOf("source", "displayName", "materialType", "type", "brand", "weight", "gram", "currency").forEach { k ->
                        if (map[k] != null) put(k, map[k])
                    }
                }

                // Check if this map directly carries price fields
                val sellPrice = extractNumber(map["sellPrice"] ?: map["sell"] ?: map["price"] ?: map["hargaJual"])
                val buybackPrice = extractNumber(map["buybackPrice"] ?: map["buyback"] ?: map["hargaBuyback"])
                if (tsSec != null && (sellPrice != null || buybackPrice != null)) {
                    val weightVal = extractNumber(mergedMeta["weight"] ?: mergedMeta["gram"]) ?: 1.0
                    val item = LogamMuliaItem(
                        source = (mergedMeta["source"] as? String),
                        displayName = (mergedMeta["displayName"] as? String),
                        materialType = ((mergedMeta["materialType"] ?: mergedMeta["type"] ?: mergedMeta["brand"]) as? String),
                        weight = weightVal,
                        currency = (mergedMeta["currency"] as? String),
                        sellPrice = sellPrice,
                        buybackPrice = buybackPrice
                    )
                    out.add(
                        RawHistoryEntry(
                            timestampSec = tsSec,
                            jakartaDayKey = dayKey ?: jakartaDayKey(tsSec),
                            item = item
                        )
                    )
                }

                // Recurse into nested collections ("data", "history", "prices", "weights", "items", "records")
                val childKeys = listOf("data", "history", "prices", "weights", "items", "records")
                for (key in childKeys) {
                    val child = map[key]
                    if (child is List<*> || child is Map<*, *>) {
                        collectEntries(child, tsSec, dayKey, mergedMeta, out)
                    }
                }
            }
        }
    }

    private fun extractTimestampSec(map: Map<String, Any?>): Long? {
        val candidateKeys = listOf("timestamp", "recordedAt", "createdAt", "updatedAt", "fetchedAt", "date", "tanggal")
        for (key in candidateKeys) {
            val raw = map[key] ?: continue
            parseTimestampValue(raw)?.let { return it }
        }
        return null
    }

    private fun parseTimestampValue(raw: Any): Long? {
        when (raw) {
            is Number -> {
                val n = raw.toLong()
                return when {
                    n >= 100_000_000_000L -> n / 1000L
                    n >= 1_000_000_000L -> n
                    else -> null
                }
            }
            is String -> {
                val s = raw.trim()
                if (s.isEmpty()) return null
                s.toLongOrNull()?.let { num ->
                    return when {
                        num >= 100_000_000_000L -> num / 1000L
                        num >= 1_000_000_000L -> num
                        else -> null
                    }
                }
                // Date-only formats in Asia/Jakarta noon
                val dateOnlyMatch = Regex("""^(\d{4})-(\d{2})-(\d{2})$""").matchEntire(s)
                if (dateOnlyMatch != null) {
                    val (y, m, d) = dateOnlyMatch.destructured
                    return jakartaNoonEpochSec(y.toInt(), m.toInt(), d.toInt())
                }
                val slashDateMatch = Regex("""^(\d{4})/(\d{2})/(\d{2})$""").matchEntire(s)
                if (slashDateMatch != null) {
                    val (y, m, d) = slashDateMatch.destructured
                    return jakartaNoonEpochSec(y.toInt(), m.toInt(), d.toInt())
                }
                // ISO-8601 datetime strings (with Z or +HH:mm or +HHmm)
                val normalizedIso = s
                    .replace(Regex("""\.\d+"""), "")
                    .replace(" ", "T")
                    .let {
                        when {
                            it.endsWith("Z", ignoreCase = true) -> it.dropLast(1) + "+0000"
                            Regex(""".*[+-]\d{2}:\d{2}$""").matches(it) -> {
                                val idx = it.length - 3
                                it.substring(0, idx) + it.substring(idx + 1)
                            }
                            else -> it
                        }
                    }
                val patterns = listOf(
                    "yyyy-MM-dd'T'HH:mm:ssZ",
                    "yyyy-MM-dd'T'HH:mm:ss"
                )
                for (pattern in patterns) {
                    val fmt = SimpleDateFormat(pattern, Locale.US).apply {
                        timeZone = if (pattern.endsWith("Z")) TimeZone.getTimeZone("UTC") else jakartaTz
                        isLenient = false
                    }
                    val parsed = runCatching { fmt.parse(normalizedIso) }.getOrNull()
                    if (parsed != null) return parsed.time / 1000L
                }
                // Prefix yyyy-MM-dd fallback
                if (s.length >= 10) {
                    val prefix = Regex("""^(\d{4})-(\d{2})-(\d{2})""").find(s)
                    if (prefix != null) {
                        val (y, m, d) = prefix.destructured
                        return jakartaNoonEpochSec(y.toInt(), m.toInt(), d.toInt())
                    }
                }
                return null
            }
            else -> return null
        }
    }

    private fun jakartaNoonEpochSec(year: Int, month1Based: Int, day: Int): Long {
        val cal = Calendar.getInstance(jakartaTz, Locale.US).apply {
            clear()
            set(year, month1Based - 1, day, 12, 0, 0)
        }
        return cal.timeInMillis / 1000L
    }

    private fun extractNumber(raw: Any?): Double? = when (raw) {
        is Number -> raw.toDouble().takeIf { it.isFinite() }
        is String -> {
            val cleaned = raw.trim()
                .replace("Rp", "", ignoreCase = true)
                .replace("IDR", "", ignoreCase = true)
                .replace("g", "", ignoreCase = true)
                .trim()
            when {
                cleaned.isEmpty() -> null
                Regex("""^\d+(\.\d+)?$""").matches(cleaned) -> cleaned.toDoubleOrNull()
                Regex("""^\d{1,3}(\.\d{3})+$""").matches(cleaned) -> cleaned.replace(".", "").toDoubleOrNull()
                Regex("""^\d{1,3}(,\d{3})+$""").matches(cleaned) -> cleaned.replace(",", "").toDoubleOrNull()
                else -> cleaned.replace(",", ".").toDoubleOrNull()
            }?.takeIf { it.isFinite() }
        }
        else -> null
    }
}
