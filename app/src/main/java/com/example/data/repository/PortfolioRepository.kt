package com.example.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.example.data.backup.BackupHolding
import com.example.data.backup.BackupPreferences
import com.example.data.backup.BackupPreview
import com.example.data.backup.BackupSnapshot
import com.example.data.backup.BackupTransaction
import com.example.data.backup.PortfolioBackupCodec
import com.example.data.backup.RestoreResult
import com.example.data.backup.ValorisBackupPayload
import com.example.data.local.CachedQuoteEntity
import com.example.data.local.FxRateDao
import com.example.data.local.FxRateEntity
import com.example.data.local.HistoricalFxDao
import com.example.data.local.HistoricalFxEntity
import com.example.data.local.HoldingDao
import com.example.data.local.HoldingEntity
import com.example.data.local.NetWorthSnapshotEntity
import com.example.data.local.QuoteDao
import com.example.data.local.SnapshotDao
import com.example.data.local.TransactionDao
import com.example.data.local.TransactionEntity
import com.example.data.local.UserPreferences
import com.example.data.local.UserPreferencesRepository
import com.example.data.local.ValorisDatabase
import com.example.data.remote.FrankfurterApiService
import com.example.data.remote.FrankfurterParser
import com.example.data.remote.LogamMuliaHistoryParser
import com.example.data.remote.LogamMuliaItem
import com.example.data.remote.MarketApiService
import com.example.data.remote.NetworkModule
import com.example.data.remote.YahooChartResponse
import com.example.domain.model.AllocationChartMode
import com.example.domain.model.AllocationSlice
import com.example.domain.model.AssetClass
import com.example.domain.model.AssetMovementSeries
import com.example.domain.model.AssetTransaction
import com.example.domain.model.ChartExtendedHoursOverlay
import com.example.domain.model.ChartTimeframe
import com.example.domain.model.ChartTimezoneMode
import com.example.domain.model.CustomAllocationGroup
import com.example.domain.model.CustomAllocationSlice
import com.example.domain.model.ExtendedSessionBadgeType
import com.example.domain.model.FxRateDisplay
import com.example.domain.model.HistoricalPoint
import com.example.domain.model.Holding
import com.example.domain.model.MarketStatus
import com.example.domain.model.MovementGraphMode
import com.example.domain.model.PnlTimelinePoint
import com.example.domain.model.PortfolioDashboardData
import com.example.domain.model.PortfolioHistorySummary
import com.example.domain.model.PortfolioMovementData
import com.example.domain.model.QuoteStatus
import com.example.domain.model.RefreshInterval
import com.example.domain.model.ReturnCalculationMode
import com.example.domain.model.SearchSuggestion
import com.example.domain.model.SupportedCurrency
import com.example.domain.model.ThemeMode
import com.example.domain.model.TransactionDisplayItem
import com.example.domain.model.TransactionType
import com.example.domain.model.UnitType
import com.example.domain.model.ValuedHolding
import com.example.util.CuratedAssets
import com.example.util.CurrencyFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

data class TradingSessionWindow(
    val startSec: Long,
    val endSec: Long
)

data class SymbolHistoryWithMeta(
    val points: List<HistoricalPoint>,
    val regularStartSec: Long? = null,
    val regularEndSec: Long? = null,
    val regularWindows: List<TradingSessionWindow> = emptyList(),
    val exchangeTimezoneName: String? = null,
    val regularCloseBaselineNative: Double? = null
)

data class RefreshResult(
    val fxUpdated: Boolean,
    val quotesUpdatedCount: Int,
    val failedSymbols: List<String>,
    val errorMessage: String?
)

data class ExportBackupResult(
    val json: String,
    val holdingsCount: Int,
    val transactionsCount: Int,
    val snapshotsCount: Int
)

data class SellResult(
    val symbol: String,
    val soldQuantity: Double,
    val unitType: UnitType,
    val soldAll: Boolean,
    val proceedsNative: Double,
    val nativeCurrency: String,
    val realizedGainNative: Double?,
    val depositedToCash: Boolean
)

class PortfolioRepository(
    private val holdingDao: HoldingDao,
    private val quoteDao: QuoteDao,
    private val fxRateDao: FxRateDao,
    private val snapshotDao: SnapshotDao,
    private val transactionDao: TransactionDao,
    private val prefsRepo: UserPreferencesRepository,
    private val marketApi: MarketApiService,
    private val database: ValorisDatabase? = null,
    private val historicalFxDao: HistoricalFxDao? = null,
    private val frankfurterApi: FrankfurterApiService? = null
) {

    private data class HistoryCacheKey(
        val symbol: String,
        val timeframe: ChartTimeframe,
        val usePrePost: Boolean,
        val ignoreFxChanges: Boolean = false
    )

    private data class CachedHistoryEntry(
        val fetchedAtMs: Long,
        val history: SymbolHistoryWithMeta
    )

    private data class CachedIndonesianGoldHistory(
        val fetchedAtMs: Long,
        val points: List<HistoricalPoint>
    )

    private val historyCache = ConcurrentHashMap<HistoryCacheKey, CachedHistoryEntry>()
    private val sparklineCache = ConcurrentHashMap<String, List<Double>>()
    private val historicalFxCache = ConcurrentHashMap<String, List<HistoricalPoint>>()
    private val indonesianGoldHistoryCache = ConcurrentHashMap<String, CachedIndonesianGoldHistory>()
    private val seedMutex = Mutex()
    @Volatile
    private var lastFxFetchMs: Long = 0L
    @Volatile
    private var isHistorySeededCached: Boolean = false

    private fun parseHistoricalFxMap(entities: List<HistoricalFxEntity>): Map<String, List<HistoricalPoint>> =
        Companion.parseHistoricalFxMap(entities, historicalFxCache)

    private suspend fun <T> runInTransaction(block: suspend () -> T): T {
        return if (database != null) {
            database.withTransaction { block() }
        } else {
            block()
        }
    }

    val appLockConfigFlow = prefsRepo.appLockConfigFlow

    val historicalFxRatesFlow: Flow<Map<String, List<HistoricalPoint>>> =
        historicalFxDao?.observeAllRates()
            ?.map { entities -> parseHistoricalFxMap(entities) }
            ?.flowOn(Dispatchers.Default)
            ?: flowOf(emptyMap())

    val transactionsFlow: Flow<List<AssetTransaction>> = transactionDao.observeAllTransactions()
        .map { entities -> entities.map { it.toDomain() } }
        .flowOn(Dispatchers.Default)

    val historySummaryFlow: Flow<PortfolioHistorySummary> = combine(
        transactionDao.observeAllTransactions(),
        fxRateDao.observeAllRates(),
        historicalFxDao?.observeAllRates() ?: flowOf(emptyList()),
        prefsRepo.preferencesFlow
    ) { entities, fxEntities, historicalFxEntities, prefs ->
        val displayCode = prefs.displayCurrency.code
        val fxRates = buildMap {
            SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
            fxEntities.forEach { if (it.ratePerUsd > 0.0) put(it.currencyCode.uppercase(Locale.US), it.ratePerUsd) }
            put("USD", 1.0)
        }
        val historicalFxRatesPerUsd = parseHistoricalFxMap(historicalFxEntities)

        computeHistorySummary(
            entities = entities,
            fxRates = fxRates,
            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
            displayCode = displayCode
        )
    }.flowOn(Dispatchers.Default)

    suspend fun ensureInitialTransactionsSeeded() = withContext(Dispatchers.IO) {
        if (isHistorySeededCached) return@withContext
        seedMutex.withLock {
            if (isHistorySeededCached) return@withContext
            if (prefsRepo.isInitialHistorySeeded()) {
                isHistorySeededCached = true
                return@withContext
            }
            val existingCount = transactionDao.getTransactionCount()
            if (existingCount == 0) {
                val holdings = holdingDao.getAllHoldingsOnce()
                if (holdings.isNotEmpty()) {
                    val seeded = holdings.map { h ->
                        val isCash = h.assetClass == AssetClass.CASH.name
                        val unitPrice = when {
                            isCash -> 1.0
                            h.averageCostPerUnit != null && h.averageCostPerUnit > 0.0 -> h.averageCostPerUnit
                            h.manualPriceOverride != null && h.manualPriceOverride > 0.0 -> h.manualPriceOverride
                            else -> 0.0
                        }
                        TransactionEntity(
                            holdingId = h.id,
                            symbol = h.symbol,
                            assetName = h.name,
                            assetClass = h.assetClass,
                            type = TransactionType.BUY.name,
                            quantity = h.quantity,
                            unitType = h.unitType,
                            unitPriceNative = unitPrice,
                            totalAmountNative = if (isCash) h.quantity else h.quantity * unitPrice,
                            nativeCurrency = h.nativeCurrency,
                            realizedPnlNative = null,
                            depositedToCash = false,
                            timestampMillis = h.buyDateMillis ?: h.updatedAt,
                            note = "Seeded from existing holding"
                        )
                    }
                    transactionDao.insertTransactions(seeded)
                }
            }
            prefsRepo.markInitialHistorySeeded()
            isHistorySeededCached = true
        }
    }

    private val sessionClockFlow: Flow<Long> = flow {
        while (true) {
            val nowMs = System.currentTimeMillis()
            emit(nowMs)
            val nextBoundaryMs = 60_000L - (nowMs % 60_000L) + 150L
            delay(nextBoundaryMs)
        }
    }

    @OptIn(FlowPreview::class)
    val dashboardFlow: Flow<PortfolioDashboardData> = combine(
        combine(
            holdingDao.observeAllHoldings(),
            quoteDao.observeAllQuotes(),
            fxRateDao.observeAllRates(),
            historicalFxDao?.observeAllRates() ?: flowOf(emptyList())
        ) { holdings, quotes, fx, histFx ->
            DashboardLeftInputs(holdings, quotes, fx, histFx)
        },
        combine(
            snapshotDao.observeSnapshots(),
            transactionDao.observeAllTransactions(),
            prefsRepo.preferencesFlow
        ) { snapshots, txs, prefs -> Triple(snapshots, txs, prefs) },
        sessionClockFlow
    ) { left, right, clockMs ->
        buildDashboardData(
            holdingEntities = left.holdings,
            quoteEntities = left.quotes,
            fxEntities = left.fx,
            historicalFxEntities = left.histFx,
            snapshots = right.first,
            transactionEntities = right.second,
            prefs = right.third,
            nowMillis = clockMs
        )
    }.debounce(35L).flowOn(Dispatchers.Default)

    private data class DashboardLeftInputs(
        val holdings: List<HoldingEntity>,
        val quotes: List<CachedQuoteEntity>,
        val fx: List<FxRateEntity>,
        val histFx: List<HistoricalFxEntity>
    )

    private fun buildDashboardData(
        holdingEntities: List<HoldingEntity>,
        quoteEntities: List<CachedQuoteEntity>,
        fxEntities: List<FxRateEntity>,
        historicalFxEntities: List<HistoricalFxEntity> = emptyList(),
        snapshots: List<NetWorthSnapshotEntity>,
        transactionEntities: List<TransactionEntity>,
        prefs: UserPreferences,
        nowMillis: Long = System.currentTimeMillis()
    ): PortfolioDashboardData = Companion.buildDashboardData(
        holdingEntities = holdingEntities,
        quoteEntities = quoteEntities,
        fxEntities = fxEntities,
        historicalFxEntities = historicalFxEntities,
        snapshots = snapshots,
        transactionEntities = transactionEntities,
        prefs = prefs,
        nowMillis = nowMillis,
        parseSparklineFn = ::parseSparkline
    )

    suspend fun refreshAllMarketData(): RefreshResult = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val holdings = holdingDao.getAllHoldingsOnce()
        val symbolsToFetch = holdings
            .filter { it.assetClass != AssetClass.CASH.name && it.manualPriceOverride == null }
            .map { it.symbol.trim().uppercase(Locale.US) }
            .distinct()

        val currenciesForHistFx = buildSet {
            SupportedCurrency.entries.forEach { add(it.code) }
            holdings.forEach { add(it.nativeCurrency.trim().uppercase(Locale.US)) }
            transactionDao.getAllTransactionsAscending().forEach {
                add(it.nativeCurrency.trim().uppercase(Locale.US))
                it.counterCurrency?.trim()?.uppercase(Locale.US)?.takeIf { c -> c.isNotEmpty() }?.let { c -> add(c) }
            }
        }.filter { it.isNotBlank() && !it.equals("USD", ignoreCase = true) }

        val failed = mutableListOf<String>()
        val (fxUpdated, fetchedQuotes) = coroutineScope {
            val fxDeferred = async { fetchAndPersistFxRates(now) }
            val histFxDeferred = async { fetchAndPersistHistoricalFxRates(currenciesForHistFx, now, force = false) }
            val quotesDeferred = symbolsToFetch.map { symbol ->
                async {
                    fetchSingleQuote(symbol, now) ?: run {
                        synchronized(failed) { failed.add(symbol) }
                        null
                    }
                }
            }
            val fxOk = fxDeferred.await()
            histFxDeferred.await()
            val quotes = quotesDeferred.awaitAll().filterNotNull()
            fxOk to quotes
        }

        if (fxUpdated) {
            lastFxFetchMs = now
        }
        if (fetchedQuotes.isNotEmpty()) {
            quoteDao.upsertQuotes(fetchedQuotes)
            if (fetchedQuotes.any { CurrencyFormatter.isPerGramCommoditySymbol(it.symbol) }) {
                historyCache.keys.removeAll { CurrencyFormatter.isPerGramCommoditySymbol(it.symbol) }
            }
            // Auto-heal holdings that were saved with a truncated short name or only symbol
            val quotesBySymbol = fetchedQuotes.associateBy { it.symbol.uppercase(Locale.US) }
            val existingHoldings = holdingDao.getAllHoldingsOnce()
            existingHoldings.forEach { h ->
                val quote = quotesBySymbol[h.symbol.uppercase(Locale.US)]
                if (quote != null && quote.displayName.isNotBlank() && quote.displayName != h.symbol) {
                    val currentName = h.name.trim()
                    val newName = quote.displayName.trim()
                    val isTruncatedPrefix = newName.length > currentName.length &&
                        newName.startsWith(currentName, ignoreCase = true)
                    val isJustSymbol = currentName.equals(h.symbol, ignoreCase = true)
                    if (isTruncatedPrefix || isJustSymbol) {
                        holdingDao.upsertHolding(h.copy(name = newName, updatedAt = now))
                        val txs = transactionDao.getTransactionsForHolding(h.id)
                        txs.forEach { tx ->
                            val txName = tx.assetName.trim()
                            if (txName.equals(h.symbol, ignoreCase = true) ||
                                (newName.length > txName.length && newName.startsWith(txName, ignoreCase = true))) {
                                transactionDao.insertTransaction(tx.copy(assetName = newName))
                            }
                        }
                    }
                }
            }
        }

        recordSnapshotIfNeeded(now)

        val errMsg = when {
            !fxUpdated && fetchedQuotes.isEmpty() && symbolsToFetch.isNotEmpty() ->
                "Unable to reach live feeds. Showing locally cached prices."
            failed.isNotEmpty() ->
                "Could not refresh: ${failed.joinToString(", ")}"
            else -> null
        }

        RefreshResult(
            fxUpdated = fxUpdated,
            quotesUpdatedCount = fetchedQuotes.size,
            failedSymbols = failed,
            errorMessage = errMsg
        )
    }

    private suspend fun fetchAndPersistFxRates(now: Long): Boolean {
        val api = frankfurterApi ?: return false
        val targetCurrencies = SupportedCurrency.entries
            .map { it.code.uppercase(Locale.US) }
            .filter { it != "USD" }
        val allowedSet = (targetCurrencies + "USD").toSet()

        val response = runCatching {
            api.getLatestRates(
                base = "USD",
                symbols = targetCurrencies.joinToString(",")
            )
        }.getOrNull() ?: runCatching {
            api.getLatestRates(base = "USD", symbols = null)
        }.getOrNull() ?: return false

        val ratesPerUsd = FrankfurterParser.extractLatestRatesPerUsd(response, allowedSet)
        if (ratesPerUsd.isEmpty()) return false

        val entities = buildList {
            add(
                FxRateEntity(
                    currencyCode = "USD",
                    ratePerUsd = 1.0,
                    source = "Frankfurter (ECB)",
                    fetchedAt = now
                )
            )
            ratesPerUsd.forEach { (cur, rate) ->
                if (cur != "USD" && rate.isFinite() && rate > 0.0) {
                    add(
                        FxRateEntity(
                            currencyCode = cur,
                            ratePerUsd = rate,
                            source = "Frankfurter (ECB)",
                            fetchedAt = now
                        )
                    )
                }
            }
        }
        if (entities.size <= 1) return false
        fxRateDao.upsertRates(entities)
        return true
    }

    private suspend fun fetchAndPersistHistoricalFxRates(
        currencies: Collection<String>,
        now: Long,
        force: Boolean = false
    ) {
        val dao = historicalFxDao ?: return
        val api = frankfurterApi ?: return
        val existingByCur = dao.getAllRatesOnce().associateBy { it.currencyCode.uppercase(Locale.US) }
        val toFetch = currencies
            .map { it.trim().uppercase(Locale.US) }
            .distinct()
            .filter { cur ->
                val existing = existingByCur[cur]
                val lastExistingRate = existing?.pointsCsv
                    ?.substringAfterLast(':')
                    ?.toDoubleOrNull()
                val pointCount = existing?.pointsCsv?.count { it == ':' } ?: 0
                val latestPointTs = existing?.pointsCsv
                    ?.substringAfterLast(',')
                    ?.substringAfter('|')
                    ?.substringBefore(':')
                    ?.toLongOrNull()
                val needsFormatUpgrade = existing != null && !existing.pointsCsv.startsWith(HIST_FX_FRANKFURTER_PREFIX)
                val needsHeal = lastExistingRate != null && isHistoricalFxLikelyInverted(cur, lastExistingRate)
                val isTooSparseOrStale = existing != null && (
                    pointCount < 5 ||
                        (latestPointTs != null && ((now / 1000L) - latestPointTs) > 5L * 86_400L && (now - existing.fetchedAt) > 60_000L)
                    )
                cur.isNotBlank() && cur != "USD" && (
                    force ||
                        existing == null ||
                        needsFormatUpgrade ||
                        needsHeal ||
                        isTooSparseOrStale ||
                        (now - existing.fetchedAt) > 6L * 3600L * 1000L
                    )
            }
        if (toFetch.isEmpty()) return

        val allowedSet = toFetch.toSet()
        val endDateIso = FrankfurterParser.formatUtcDate(now)
        val fiveYearStartIso = FrankfurterParser.formatUtcDate(now - 5L * 365L * 86_400_000L)
        val oneYearStartIso = FrankfurterParser.formatUtcDate(now - 365L * 86_400_000L)

        val (seriesResp, latestResp) = coroutineScope {
            val seriesDeferred = async {
                runCatching {
                    api.getTimeSeries(
                        range = "$fiveYearStartIso..$endDateIso",
                        base = "USD",
                        symbols = null
                    )
                }.getOrNull() ?: runCatching {
                    api.getTimeSeries(
                        range = "$oneYearStartIso..$endDateIso",
                        base = "USD",
                        symbols = null
                    )
                }.getOrNull()
            }
            val latestDeferred = async {
                runCatching {
                    api.getLatestRates(base = "USD", symbols = null)
                }.getOrNull()
            }
            seriesDeferred.await() to latestDeferred.await()
        }

        val parsedByCurrency = seriesResp
            ?.let { FrankfurterParser.extractHistoricalSeriesByCurrency(it, allowedSet).toMutableMap() }
            ?: linkedMapOf()
        FrankfurterParser.mergeLatestIntoSeries(parsedByCurrency, latestResp, allowedSet)

        val entities = parsedByCurrency.mapNotNull { (cur, series) ->
            if (series.isEmpty()) return@mapNotNull null
            val csv = HIST_FX_FRANKFURTER_PREFIX + series.entries.joinToString(",") { "${it.key}:${it.value}" }
            HistoricalFxEntity(
                currencyCode = cur,
                pointsCsv = csv,
                fetchedAt = now
            )
        }
        if (entities.isNotEmpty()) {
            dao.upsertRates(entities)
        }
    }

    private suspend fun fetchSingleQuote(symbol: String, now: Long): CachedQuoteEntity? {
        val cleanSym = symbol.trim().uppercase(Locale.US)
        if (CurrencyFormatter.isPerGramCommoditySymbol(cleanSym)) {
            return fetchPegadaianGoldQuote(symbol, now)
        }

        return runCatching {
            val response = marketApi.getChartQuote(
                symbol = symbol,
                range = "1d",
                interval = "5m",
                includePrePost = true
            )
            val result = response.chart?.result?.firstOrNull() ?: return@runCatching null
            val meta = result.meta ?: return@runCatching null
            val rawPrice = meta.regularMarketPrice ?: return@runCatching null
            val rawPrevClose = resolvePreviousClose(
                currentPrice = rawPrice,
                previousClose = meta.previousClose,
                oneDayChartPreviousClose = meta.chartPreviousClose
            )

            val rawCurrency = meta.currency ?: "USD"
            // Normalize London pence (GBp) or Israeli agorot (ILA) to major currency units
            val (normalizedCurrency, scaleFactor) = when (rawCurrency) {
                "GBp" -> "GBP" to 0.01
                "ILA" -> "ILS" to 0.01
                else -> rawCurrency.uppercase(Locale.US) to 1.0
            }

            val price = rawPrice * scaleFactor
            val prevClose = rawPrevClose * scaleFactor
            val changePct = if (prevClose > 0.0) ((price - prevClose) / prevClose) * 100.0 else 0.0

            val rawTimestamps = result.timestamp.orEmpty()
            val rawCloses = result.indicators?.quote?.firstOrNull()?.close.orEmpty()
            val closes = rawCloses.filterNotNull().map { it * scaleFactor }

            val rawMarketState = meta.marketState?.trim()?.uppercase(Locale.US).orEmpty()
            val regStart = meta.currentTradingPeriod?.regular?.start
            val regEnd = meta.currentTradingPeriod?.regular?.end
            val preStart = meta.currentTradingPeriod?.pre?.start
            val preEnd = meta.currentTradingPeriod?.pre?.end
            val postStart = meta.currentTradingPeriod?.post?.start
            val postEnd = meta.currentTradingPeriod?.post?.end
            val nowSec = now / 1000L
            val isUsSessionMeta = !cleanSym.contains('.') &&
                !cleanSym.endsWith("=F") &&
                !cleanSym.endsWith("=X") &&
                isUsRegularSessionWindow(regStart, regEnd)
            val nyCal = Calendar.getInstance(NEW_YORK_TZ).apply { timeInMillis = nowSec * 1000L }
            val nyWeekday = nyCal.get(Calendar.DAY_OF_WEEK) in Calendar.MONDAY..Calendar.FRIDAY
            val nyTod = nySecondsOfDay(nowSec)
            val regDayAfterNow = regStart != null && nyDayKey(regStart) > nyDayKey(nowSec)
            val effectiveRawState = when {
                (rawMarketState.isBlank() || rawMarketState == "CLOSED" || rawMarketState == "UNKNOWN") &&
                    preStart != null && preEnd != null && preEnd > preStart && nowSec in preStart until preEnd ->
                    "PRE"
                (rawMarketState.isBlank() || rawMarketState == "CLOSED" || rawMarketState == "UNKNOWN") &&
                    postStart != null && postEnd != null && postEnd > postStart && nowSec in postStart until postEnd ->
                    "POST"
                (rawMarketState.isBlank() || rawMarketState == "CLOSED" || rawMarketState == "UNKNOWN") &&
                    isUsSessionMeta && !regDayAfterNow && nyWeekday && nyTod in 14_400 until 34_200 ->
                    "PRE"
                (rawMarketState.isBlank() || rawMarketState == "CLOSED" || rawMarketState == "UNKNOWN") &&
                    isUsSessionMeta && !regDayAfterNow && nyWeekday && nyTod in 57_600 until 72_000 ->
                    "POST"
                else -> rawMarketState
            }
            val encodedMarketState = if (regStart != null && regEnd != null && regEnd > regStart) {
                "$effectiveRawState|$regStart|$regEnd"
            } else {
                effectiveRawState.ifBlank { "UNKNOWN" }
            }

            val rawExtendedPrice = extractExtendedHoursPrice(
                marketState = effectiveRawState,
                regularMarketPrice = rawPrice,
                regularMarketTimeSec = meta.regularMarketTime,
                regularStartSec = regStart,
                regularEndSec = regEnd,
                preMarketPrice = meta.preMarketPrice,
                postMarketPrice = meta.postMarketPrice,
                timestamps = rawTimestamps,
                closes = rawCloses
            )
            val extendedPrice = rawExtendedPrice?.let { it * scaleFactor }

            val sparklinePoints = if (closes.size > 24) {
                val step = (closes.size - 1) / 23.0
                (0 until 24).map { i -> closes[(i * step).toInt().coerceAtMost(closes.lastIndex)] }
            } else {
                closes
            }

            CachedQuoteEntity(
                symbol = symbol.uppercase(Locale.US),
                priceNative = price,
                previousCloseNative = prevClose,
                extendedPriceNative = extendedPrice,
                currency = normalizedCurrency,
                dayChangePercent = changePct,
                marketState = encodedMarketState,
                displayName = pickBestDisplayName(
                    longName = meta.longName,
                    shortName = meta.shortName,
                    fallback = symbol
                ),
                sparklineCsv = sparklinePoints.joinToString(",") { it.toString() },
                fetchedAt = now
            )
        }.getOrNull()
    }

    private suspend fun fetchIndonesianGoldDailyHistory(
        cleanSym: String,
        now: Long,
        forceRefresh: Boolean = false
    ): List<HistoricalPoint> {
        val clean = cleanSym.trim().uppercase(Locale.US)
        if (!forceRefresh) {
            indonesianGoldHistoryCache[clean]?.let { cached ->
                if ((now - cached.fetchedAtMs) < INDONESIAN_GOLD_HISTORY_TTL_MS && cached.points.isNotEmpty()) {
                    return cached.points
                }
            }
        }

        val api = NetworkModule.logamMuliaApiService
        val sources: List<suspend () -> okhttp3.ResponseBody> = when {
            clean.startsWith("ANTAM") -> listOf(
                { api.getAnekaLogamHistory() },
                { api.getGaleri24History() },
                { api.getHargaEmasComHistory() },
                { api.getPegadaianHistory() }
            )
            clean.startsWith("UBS") || clean.startsWith("GALERI") -> listOf(
                { api.getGaleri24History() },
                { api.getHargaEmasComHistory() },
                { api.getPegadaianHistory() }
            )
            else -> listOf(
                { api.getPegadaianHistory() },
                { api.getGaleri24History() },
                { api.getHargaEmasComHistory() }
            )
        }

        var bestFallback: List<HistoricalPoint> = emptyList()
        for (fetchCall in sources) {
            val rawJson = runCatching { fetchCall().use { it.string() } }.getOrNull().orEmpty()
            if (rawJson.isBlank()) continue
            val parsed = LogamMuliaHistoryParser.parseHistoryPoints(rawJson, clean)
            if (parsed.size >= 2) {
                if (indonesianGoldHistoryCache.size > 24) indonesianGoldHistoryCache.clear()
                indonesianGoldHistoryCache[clean] = CachedIndonesianGoldHistory(now, parsed)
                return parsed
            }
            if (parsed.size > bestFallback.size) {
                bestFallback = parsed
            }
        }

        if (bestFallback.isNotEmpty()) {
            if (indonesianGoldHistoryCache.size > 24) indonesianGoldHistoryCache.clear()
            indonesianGoldHistoryCache[clean] = CachedIndonesianGoldHistory(now, bestFallback)
            return bestFallback
        }
        return indonesianGoldHistoryCache[clean]?.points.orEmpty()
    }

    private suspend fun fetchPegadaianGoldQuote(
        symbol: String,
        now: Long,
        forceRefreshHistory: Boolean = false
    ): CachedQuoteEntity? {
        return runCatching {
            val cleanSym = symbol.trim().uppercase(Locale.US)
            val api = NetworkModule.logamMuliaApiService
            val collectedItems = mutableListOf<LogamMuliaItem>()

            fun needsExplicitBuybackQuote(): Boolean =
                selectBestIndonesianGoldQuote(cleanSym, collectedItems)?.hasExplicitBuyback != true

            val histPoints = coroutineScope {
                val histDeferred = async {
                    fetchIndonesianGoldDailyHistory(cleanSym, now, forceRefresh = forceRefreshHistory)
                }

                when {
                    cleanSym.startsWith("ANTAM") -> {
                        runCatching { api.getAnekaLogamPrices(refresh = false).data }.getOrNull()?.let {
                            collectedItems.addAll(it)
                        }
                        if (needsExplicitBuybackQuote()) {
                            runCatching { api.getGaleri24Prices(refresh = false).data }.getOrNull()?.let {
                                collectedItems.addAll(it)
                            }
                        }
                        if (needsExplicitBuybackQuote()) {
                            runCatching { api.getHargaEmasComPrices(refresh = false).data }.getOrNull()?.let {
                                collectedItems.addAll(it)
                            }
                        }
                        if (needsExplicitBuybackQuote()) {
                            runCatching { api.getPegadaianPrices(refresh = false).data }.getOrNull()?.let {
                                collectedItems.addAll(it)
                            }
                        }
                    }
                    cleanSym.startsWith("UBS") || cleanSym.startsWith("GALERI") -> {
                        runCatching { api.getGaleri24Prices(refresh = false).data }.getOrNull()?.let {
                            collectedItems.addAll(it)
                        }
                        if (needsExplicitBuybackQuote()) {
                            runCatching { api.getHargaEmasComPrices(refresh = false).data }.getOrNull()?.let {
                                collectedItems.addAll(it)
                            }
                        }
                        if (needsExplicitBuybackQuote()) {
                            runCatching { api.getPegadaianPrices(refresh = false).data }.getOrNull()?.let {
                                collectedItems.addAll(it)
                            }
                        }
                    }
                    else -> {
                        runCatching { api.getPegadaianPrices(refresh = false).data }.getOrNull()?.let {
                            collectedItems.addAll(it)
                        }
                        if (needsExplicitBuybackQuote()) {
                            runCatching { api.getGaleri24Prices(refresh = false).data }.getOrNull()?.let {
                                collectedItems.addAll(it)
                            }
                        }
                        if (needsExplicitBuybackQuote()) {
                            runCatching { api.getHargaEmasComPrices(refresh = false).data }.getOrNull()?.let {
                                collectedItems.addAll(it)
                            }
                        }
                    }
                }

                histDeferred.await()
            }

            val selected = selectBestIndonesianGoldQuote(cleanSym, collectedItems)
            var buybackPricePerGram = selected?.buybackPricePerGram ?: 0.0

            if (buybackPricePerGram < 500_000.0) {
                val goldQuote = fetchSingleQuote("GC=F", now)
                val usdPerTroyOz = goldQuote?.priceNative ?: return@runCatching null
                val fxMap = buildMap {
                    SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
                    fxRateDao.getAllRatesOnce().forEach { put(it.currencyCode.uppercase(Locale.US), it.ratePerUsd) }
                    put("USD", 1.0)
                }
                val usdToIdr = fxMap["IDR"] ?: CurrencyFormatter.defaultFallbackRatePerUsd("IDR")
                buybackPricePerGram = (usdPerTroyOz / CurrencyFormatter.GRAMS_PER_TROY_OZ) * usdToIdr
            }

            val prevClose = LogamMuliaHistoryParser.extractPreviousDayClose(
                historyPoints = histPoints,
                liveBuybackPerGram = buybackPricePerGram,
                nowMillis = now
            )?.takeIf { it > 0.0 } ?: buybackPricePerGram

            val dayChangePct = if (prevClose > 0.0) {
                ((buybackPricePerGram - prevClose) / prevClose) * 100.0
            } else {
                0.0
            }

            val sparklineValues = histPoints.takeLast(14).map { it.value }.toMutableList()
            if (buybackPricePerGram > 0.0 && (sparklineValues.isEmpty() || abs(sparklineValues.last() - buybackPricePerGram) > 0.01)) {
                sparklineValues.add(buybackPricePerGram)
            }
            if (sparklineValues.size < 2) {
                sparklineValues.clear()
                sparklineValues.add(prevClose)
                sparklineValues.add(buybackPricePerGram)
            }

            val friendlyName = when {
                cleanSym.startsWith("ANTAM") -> "Emas Antam (Logam Mulia)"
                cleanSym.startsWith("PEGADAIAN") -> "Emas Pegadaian"
                cleanSym.startsWith("UBS") -> "Emas UBS"
                cleanSym.startsWith("GALERI") -> "Emas Galeri 24"
                else -> "Emas ($cleanSym)"
            }

            CachedQuoteEntity(
                symbol = cleanSym,
                priceNative = buybackPricePerGram,
                previousCloseNative = prevClose,
                extendedPriceNative = null,
                dayChangePercent = dayChangePct,
                currency = "IDR",
                marketState = "REGULAR",
                displayName = friendlyName,
                sparklineCsv = sparklineValues.joinToString(",") { it.toString() },
                fetchedAt = now
            )
        }.getOrNull()
    }

    suspend fun fetchSymbolHistory(
        symbol: String,
        timeframe: ChartTimeframe,
        includeExtendedHours: Boolean = false,
        forceRefresh: Boolean = false
    ): List<Double> = fetchSymbolHistoryWithMeta(
        symbol = symbol,
        timeframe = timeframe,
        includeExtendedHours = includeExtendedHours,
        forceRefresh = forceRefresh
    ).points.map { it.value }

    suspend fun fetchSymbolHistoryWithTimestamps(
        symbol: String,
        timeframe: ChartTimeframe,
        includeExtendedHours: Boolean = false,
        forceRefresh: Boolean = false
    ): List<HistoricalPoint> = fetchSymbolHistoryWithMeta(
        symbol = symbol,
        timeframe = timeframe,
        includeExtendedHours = includeExtendedHours,
        forceRefresh = forceRefresh
    ).points

    suspend fun fetchSymbolHistoryWithMeta(
        symbol: String,
        timeframe: ChartTimeframe,
        includeExtendedHours: Boolean = false,
        forceRefresh: Boolean = false,
        ignoreFxChangesInGraph: Boolean = false
    ): SymbolHistoryWithMeta = withContext(Dispatchers.IO) {
        val normalizedSym = symbol.trim().uppercase(Locale.US)
        val usePrePost = includeExtendedHours &&
            (timeframe == ChartTimeframe.ONE_DAY || timeframe == ChartTimeframe.FIVE_DAYS)
        val isPerGramCommodity = CurrencyFormatter.isPerGramCommoditySymbol(normalizedSym)
        val cacheKey = HistoryCacheKey(
            symbol = normalizedSym,
            timeframe = timeframe,
            usePrePost = usePrePost,
            ignoreFxChanges = if (isPerGramCommodity) ignoreFxChangesInGraph else false
        )
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            historyCache[cacheKey]?.let { entry ->
                if ((now - entry.fetchedAtMs) < HISTORY_CACHE_TTL_MS && entry.history.points.isNotEmpty()) {
                    return@withContext entry.history
                }
            }
        }

        if (isPerGramCommodity) {
            val freezeGoldFx = timeframe == ChartTimeframe.ONE_DAY
            val nowSec = now / 1000L
            val synthesized = coroutineScope {
                val realHistoryDeferred = async {
                    fetchIndonesianGoldDailyHistory(normalizedSym, now, forceRefresh = forceRefresh)
                }
                val cachedQuote = quoteDao.getAllQuotesOnce()
                    .firstOrNull { it.symbol.equals(normalizedSym, ignoreCase = true) }
                val refreshedGoldQuote = if (forceRefresh || cachedQuote == null) {
                    fetchPegadaianGoldQuote(normalizedSym, now, forceRefreshHistory = forceRefresh)?.also {
                        quoteDao.upsertQuotes(listOf(it))
                    }
                } else null
                val effectiveQuote = refreshedGoldQuote ?: cachedQuote
                val liveAnchor = effectiveQuote?.priceNative?.takeIf { it > 0.0 }
                val realHistory = realHistoryDeferred.await()

                val extractedPrevClose = LogamMuliaHistoryParser.extractPreviousDayClose(
                    historyPoints = realHistory,
                    liveBuybackPerGram = liveAnchor ?: 0.0,
                    nowMillis = now
                )?.takeIf { it > 0.0 }

                if (refreshedGoldQuote == null &&
                    cachedQuote != null &&
                    extractedPrevClose != null &&
                    abs(cachedQuote.previousCloseNative - cachedQuote.priceNative) < 0.01 &&
                    abs(extractedPrevClose - cachedQuote.priceNative) > 0.01
                ) {
                    val healedPct = ((cachedQuote.priceNative - extractedPrevClose) / extractedPrevClose) * 100.0
                    val healedSpark = realHistory.takeLast(14).map { it.value }.toMutableList()
                    if (healedSpark.isEmpty() || abs(healedSpark.last() - cachedQuote.priceNative) > 0.01) {
                        healedSpark.add(cachedQuote.priceNative)
                    }
                    if (healedSpark.size < 2) {
                        healedSpark.clear()
                        healedSpark.add(extractedPrevClose)
                        healedSpark.add(cachedQuote.priceNative)
                    }
                    quoteDao.upsertQuotes(
                        listOf(
                            cachedQuote.copy(
                                previousCloseNative = extractedPrevClose,
                                dayChangePercent = healedPct,
                                sparklineCsv = healedSpark.joinToString(",") { it.toString() }
                            )
                        )
                    )
                }

                val prevClose = extractedPrevClose ?: effectiveQuote?.previousCloseNative?.takeIf {
                    it > 0.0 && liveAnchor != null && abs(it - liveAnchor) > 0.01
                }

                val windowStartSec = chartWindowStartSec(timeframe, nowSec)
                val needsSyntheticFallbackOrBackfill = when {
                    realHistory.isEmpty() -> true
                    timeframe == ChartTimeframe.ONE_DAY -> {
                        val recentIntradayCount = realHistory.count { it.timestampSec in (nowSec - 36L * 3600L)..nowSec }
                        recentIntradayCount < 2 && (prevClose == null || liveAnchor == null)
                    }
                    timeframe == ChartTimeframe.ALL -> true
                    else -> realHistory.first().timestampSec > (windowStartSec + 3L * 86_400L)
                }

                val rawSynthetic = if (needsSyntheticFallbackOrBackfill) {
                    val goldDeferred = async { fetchSymbolHistoryWithMeta("GC=F", timeframe, false, forceRefresh, false) }
                    if (!freezeGoldFx) {
                        fetchAndPersistHistoricalFxRates(listOf("IDR"), now, force = forceRefresh)
                    }
                    val goldPts = goldDeferred.await().points
                    val fallbackIdr = fxRateDao.getAllRatesOnce()
                        .firstOrNull { it.currencyCode.equals("IDR", ignoreCase = true) }
                        ?.ratePerUsd
                        ?: CurrencyFormatter.defaultFallbackRatePerUsd("IDR")
                    val histIdrMap = if (freezeGoldFx) {
                        emptyMap()
                    } else {
                        parseHistoricalFxMap(historicalFxDao?.getAllRatesOnce().orEmpty())
                    }
                    val fallbackMap = mapOf("USD" to 1.0, "IDR" to fallbackIdr)
                    goldPts.map { pt ->
                        val usdToIdr = if (freezeGoldFx || histIdrMap.isEmpty()) {
                            fallbackIdr
                        } else {
                            lookupHistoricalRatePerUsd(
                                currencyCode = "IDR",
                                timestampSec = pt.timestampSec,
                                historicalFxRatesPerUsd = histIdrMap,
                                fallbackRatesPerUsd = fallbackMap,
                                nowSec = nowSec
                            )
                        }
                        val idrPerGram = (pt.value / CurrencyFormatter.GRAMS_PER_TROY_OZ) * usdToIdr
                        HistoricalPoint(timestampSec = pt.timestampSec, value = idrPerGram)
                    }
                } else {
                    emptyList()
                }

                val combinedPoints = buildIndonesianGoldSeries(
                    realHistory = realHistory,
                    rawSynthetic = rawSynthetic,
                    liveAnchor = liveAnchor,
                    prevClose = prevClose,
                    timeframe = timeframe,
                    nowSec = nowSec
                )

                SymbolHistoryWithMeta(
                    points = combinedPoints,
                    exchangeTimezoneName = "Asia/Jakarta"
                )
            }
            if (synthesized.points.isNotEmpty()) {
                if (historyCache.size > 60) historyCache.clear()
                historyCache[cacheKey] = CachedHistoryEntry(now, synthesized)
            }
            return@withContext synthesized
        }

        val fetched = runCatching {
            suspend fun fetchWithInterval(interval: String): SymbolHistoryWithMeta {
                val response = marketApi.getChartQuote(
                    symbol = normalizedSym,
                    range = timeframe.range,
                    interval = interval,
                    includePrePost = usePrePost
                )
                val result = response.chart?.result?.firstOrNull() ?: return SymbolHistoryWithMeta(emptyList())
                val meta = result.meta
                val scale = when (meta?.currency) {
                    "GBp", "ILA" -> 0.01
                    else -> 1.0
                }
                val timestamps = result.timestamp.orEmpty()
                val closes = result.indicators?.quote?.firstOrNull()?.close.orEmpty()
                val pts = timestamps.zip(closes).mapNotNull { (ts, close) ->
                    close?.let { HistoricalPoint(timestampSec = ts, value = it * scale) }
                }
                val isIntradayExtendedTimeframe = usePrePost &&
                    (timeframe == ChartTimeframe.ONE_DAY || timeframe == ChartTimeframe.FIVE_DAYS)
                val regStart = meta?.currentTradingPeriod?.regular?.start
                val regEnd = meta?.currentTradingPeriod?.regular?.end
                val parsedWindows = if (isIntradayExtendedTimeframe) {
                    meta?.tradingPeriods?.regularWindows
                        .orEmpty()
                        .mapNotNull { w ->
                            val s = w.start
                            val e = w.end
                            if (s != null && e != null && e > s) TradingSessionWindow(s, e) else null
                        }
                        .sortedBy { it.startSec }
                } else {
                    emptyList()
                }
                val ptsSpanSec = if (pts.size >= 2) (pts.last().timestampSec - pts.first().timestampSec) else 0L
                val effectiveWindows = if (
                    parsedWindows.isNotEmpty() &&
                    (parsedWindows.size > 1 || ptsSpanSec <= 86_400L)
                ) {
                    parsedWindows
                } else {
                    emptyList()
                }
                val rawState = meta?.marketState?.trim()?.uppercase(Locale.US).orEmpty()
                val lastTs = pts.lastOrNull()?.timestampSec ?: 0L
                val matchingSession = effectiveWindows.lastOrNull { it.startSec <= lastTs }
                    ?: effectiveWindows.lastOrNull()
                val regEndForLast = matchingSession?.endSec ?: regEnd
                val isAfterRegularClose = rawState in setOf("POST", "POSTPOST") ||
                    (regEndForLast != null && regEndForLast > 0L && lastTs >= regEndForLast) ||
                    (rawState == "CLOSED" && meta?.regularMarketPrice != null && meta.regularMarketPrice > 0.0)
                val baseline = if (isIntradayExtendedTimeframe && pts.isNotEmpty()) {
                    when {
                        isAfterRegularClose -> {
                            meta?.regularMarketPrice?.takeIf { it > 0.0 }?.let { it * scale }
                                ?: regEndForLast?.let { endSec ->
                                    pts.lastOrNull { it.timestampSec < endSec }?.value
                                }
                                ?: meta?.previousClose?.takeIf { it > 0.0 }?.let { it * scale }
                        }
                        else -> {
                            meta?.previousClose?.takeIf { it > 0.0 }?.let { it * scale }
                                ?: meta?.chartPreviousClose?.takeIf { it > 0.0 }?.let { it * scale }
                                ?: meta?.regularMarketPrice?.takeIf { it > 0.0 }?.let { it * scale }
                        }
                    }
                } else null

                return SymbolHistoryWithMeta(
                    points = pts,
                    regularStartSec = if (isIntradayExtendedTimeframe) (matchingSession?.startSec ?: regStart) else null,
                    regularEndSec = if (isIntradayExtendedTimeframe) (matchingSession?.endSec ?: regEnd) else null,
                    regularWindows = effectiveWindows,
                    exchangeTimezoneName = meta?.exchangeTimezoneName,
                    regularCloseBaselineNative = baseline
                )
            }

            val primary = fetchWithInterval(timeframe.interval)
            if (primary.points.size < 2 && timeframe == ChartTimeframe.ALL) {
                val weekly = fetchWithInterval("1wk")
                if (weekly.points.isNotEmpty()) weekly else primary
            } else {
                primary
            }
        }.getOrDefault(SymbolHistoryWithMeta(emptyList()))

        if (fetched.points.isNotEmpty()) {
            if (historyCache.size > 60) {
                historyCache.clear()
            }
            historyCache[cacheKey] = CachedHistoryEntry(now, fetched)
        }
        fetched
    }

    suspend fun fetchPortfolioMovement(
        timeframe: ChartTimeframe,
        graphMode: MovementGraphMode,
        respectBuyDates: Boolean,
        displayCurrency: SupportedCurrency,
        includeExtendedHours: Boolean = false,
        useMoneyWeightedReturn: Boolean = true,
        returnCalculationMode: ReturnCalculationMode = if (useMoneyWeightedReturn) ReturnCalculationMode.MWR else ReturnCalculationMode.COST,
        ignoreFxChangesInGraph: Boolean = false,
        includeRealizedPnl: Boolean = false,
        forceRefresh: Boolean = false
    ): PortfolioMovementData = withContext(Dispatchers.IO) {
        val effectiveReturnMode = if (returnCalculationMode == ReturnCalculationMode.MWR && !useMoneyWeightedReturn) {
            ReturnCalculationMode.COST
        } else {
            returnCalculationMode
        }
        ensureInitialTransactionsSeeded()
        val holdings = holdingDao.getAllHoldingsOnce().map { it.toDomain() }
        val transactions = transactionDao.getAllTransactionsAscending().map { it.toDomain() }
        if (holdings.isEmpty() && transactions.isEmpty()) {
            return@withContext PortfolioMovementData(
                timeframe = timeframe,
                graphMode = graphMode,
                respectBuyDates = respectBuyDates,
                returnCalculationMode = effectiveReturnMode,
                useMoneyWeightedReturn = effectiveReturnMode == ReturnCalculationMode.MWR,
                ignoreFxChangesInGraph = ignoreFxChangesInGraph,
                includeRealizedPnl = includeRealizedPnl,
                hasAnyBuyDates = false,
                isLoading = false
            )
        }

        val hasAnyBuyDates = holdings.any { it.buyDateMillis != null } || transactions.isNotEmpty()
        val quotesMap = quoteDao.getAllQuotesOnce().associateBy { it.symbol.uppercase(Locale.US) }
        val fxRates = buildMap {
            SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
            fxRateDao.getAllRatesOnce().forEach { put(it.currencyCode.uppercase(Locale.US), it.ratePerUsd) }
            put("USD", 1.0)
        }

        val historicalFxRatesPerUsd = if (ignoreFxChangesInGraph) {
            emptyMap()
        } else {
            val currenciesForHistFx = buildSet {
                add(displayCurrency.code)
                holdings.forEach { add(it.nativeCurrency.trim().uppercase(Locale.US)) }
                transactions.forEach {
                    add(it.nativeCurrency.trim().uppercase(Locale.US))
                    it.counterCurrency?.trim()?.uppercase(Locale.US)?.takeIf { c -> c.isNotEmpty() }?.let { c -> add(c) }
                }
            }.filter { it.isNotBlank() && !it.equals("USD", ignoreCase = true) }

            fetchAndPersistHistoricalFxRates(currenciesForHistFx, System.currentTimeMillis(), force = forceRefresh)
            parseHistoricalFxMap(historicalFxDao?.getAllRatesOnce().orEmpty())
        }

        val nowMillis = System.currentTimeMillis()
        val nowSec = nowMillis / 1000L
        val inceptionMillis = resolvePortfolioInceptionMillis(holdings, transactions)
        val windowSpec = resolveEffectiveMovementWindow(
            requestedTimeframe = timeframe,
            respectBuyDates = respectBuyDates,
            inceptionMillis = inceptionMillis,
            nowSec = nowSec
        )

        val holdingMarketSymbols = holdings
            .filter { it.assetClass != AssetClass.CASH && it.manualPriceOverride == null }
            .map { it.symbol.trim().uppercase(Locale.US) }
        val txMarketSymbols = transactions
            .filter { it.assetClass != AssetClass.CASH }
            .map { it.symbol.trim().uppercase(Locale.US) }
        val manualSymbols = holdings
            .filter { it.manualPriceOverride != null }
            .map { it.symbol.trim().uppercase(Locale.US) }
            .toSet()
        val marketSymbols = (holdingMarketSymbols + txMarketSymbols)
            .filterNot { it in manualSymbols }
            .distinct()

        val symbolHistoriesMeta: Map<String, SymbolHistoryWithMeta> = coroutineScope {
            marketSymbols.map { sym ->
                async {
                    sym to fetchSymbolHistoryWithMeta(
                        symbol = sym,
                        timeframe = windowSpec.fetchTimeframe,
                        includeExtendedHours = includeExtendedHours,
                        forceRefresh = forceRefresh,
                        ignoreFxChangesInGraph = false
                    )
                }
            }.awaitAll().toMap()
        }
        val symbolHistories: Map<String, List<HistoricalPoint>> = symbolHistoriesMeta.mapValues { it.value.points }

        val bucketSeconds = windowSpec.bucketSeconds

        fun bucketNormalize(ptsBySym: Map<String, List<HistoricalPoint>>): Map<String, List<HistoricalPoint>> =
            ptsBySym.mapValues { (sym, pts) ->
                val grouped = pts.groupBy { pt ->
                    if (windowSpec.useMonthlyBucketStart) {
                        monthStartEpochSec(pt.timestampSec)
                    } else {
                        (pt.timestampSec / bucketSeconds) * bucketSeconds
                    }
                }
                    .toSortedMap()
                    .map { (bucketTs, group) -> HistoricalPoint(bucketTs, group.last().value) }
                    .toMutableList()
                val holdingClass = holdings.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }?.assetClass
                val liveQuote = resolveEffectiveQuotePrice(quotesMap[sym], includeExtendedHours, holdingClass)
                val lastCandleTs = grouped.lastOrNull()?.timestampSec
                if (liveQuote != null && liveQuote > 0.0 && lastCandleTs != null && (lastCandleTs + bucketSeconds) < nowSec) {
                    grouped.add(HistoricalPoint(nowSec, liveQuote))
                }
                grouped
            }

        val normalizedBySymbol: Map<String, List<HistoricalPoint>> = bucketNormalize(symbolHistories)

        val portfolioReplayHistoriesBySymbol: Map<String, List<HistoricalPoint>> = normalizedBySymbol

        val rawBuckets = normalizedBySymbol.values
            .flatten()
            .map { it.timestampSec }
            .distinct()
            .sorted()
            .toMutableList()

        if (rawBuckets.isEmpty()) {
            val nowBucket = (nowSec / bucketSeconds) * bucketSeconds
            val (count, step) = when (windowSpec.axisTimeframe) {
                ChartTimeframe.ONE_DAY -> 24 to 3600L
                ChartTimeframe.FIVE_DAYS -> 30 to (4 * 3600L)
                ChartTimeframe.MONTH -> 30 to 86400L
                ChartTimeframe.QUARTER -> 90 to 86400L
                ChartTimeframe.YTD -> {
                    val dayOfYear = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                        .get(Calendar.DAY_OF_YEAR)
                        .coerceAtLeast(2)
                    dayOfYear to 86400L
                }
                ChartTimeframe.YEAR -> 52 to (7 * 86400L)
                ChartTimeframe.FIVE_YEARS -> 260 to (7 * 86400L)
                ChartTimeframe.ALL -> 60 to (30 * 86400L)
            }
            for (i in count downTo 0) {
                rawBuckets.add(nowBucket - i * step)
            }
        }
        val latestTxMillis = transactions.maxOfOrNull { it.timestampMillis } ?: 0L
        val lastBucketEndMillis = (rawBuckets.last() + bucketSeconds) * 1000L - 1L
        if (latestTxMillis > lastBucketEndMillis || (rawBuckets.last() + bucketSeconds) < nowSec) {
            if (nowSec > rawBuckets.last()) {
                rawBuckets.add(nowSec)
            }
        }
        val allBuckets = clampBucketsToInception(
            rawBuckets = rawBuckets.distinct().sorted(),
            inceptionSec = windowSpec.clampStartSec,
            nowSec = nowSec
        )

        val assetSeries = holdings
            .filter { it.assetClass != AssetClass.CASH }
            .distinctBy { it.symbol.uppercase(Locale.US) }
            .mapNotNull { holding ->
                val symKey = holding.symbol.uppercase(Locale.US)
                val cachedQuote = quotesMap[symKey]
                val effectiveCurrency = when {
                    holding.manualPriceOverride != null -> holding.nativeCurrency
                    cachedQuote != null -> cachedQuote.currency.ifBlank { holding.nativeCurrency }
                    else -> holding.nativeCurrency
                }

                val rawPoints = if (holding.manualPriceOverride != null) {
                    listOf(
                        HistoricalPoint(allBuckets.first(), holding.manualPriceOverride),
                        HistoricalPoint(allBuckets.last(), holding.manualPriceOverride)
                    )
                } else {
                    val marketPts = normalizedBySymbol[symKey].orEmpty()
                    if (holding.assetClass == AssetClass.COMMODITY && holding.unitType == UnitType.GRAMS) {
                        marketPts.map { pt ->
                            pt.copy(
                                value = CurrencyFormatter.unitQuotePerEnteredUnit(
                                    assetClass = holding.assetClass,
                                    unitType = holding.unitType,
                                    marketQuoteNative = pt.value,
                                    symbol = symKey,
                                    quoteCurrency = effectiveCurrency
                                )
                            )
                        }
                    } else {
                        marketPts
                    }
                }

                if (rawPoints.size < 2) return@mapNotNull null

                val alignedRaw = alignSeriesToBuckets(rawPoints, allBuckets)
                val basePrice = alignedRaw.firstOrNull { it.value > 0.0 }?.value ?: return@mapNotNull null
                val pctPoints = alignedRaw.map { pt ->
                    HistoricalPoint(
                        timestampSec = pt.timestampSec,
                        value = ((pt.value - basePrice) / basePrice) * 100.0
                    )
                }
                AssetMovementSeries(
                    symbol = symKey,
                    name = holding.name,
                    assetClass = holding.assetClass,
                    nativeCurrency = effectiveCurrency,
                    normalizedPercentPoints = pctPoints,
                    rawPricePoints = alignedRaw,
                    periodChangePercent = pctPoints.lastOrNull()?.value ?: 0.0,
                    latestPriceNative = alignedRaw.lastOrNull()?.value ?: basePrice
                )
            }

        val remotePriceMap = buildMap {
            quotesMap.forEach { (sym, q) ->
                val holdingClass = holdings.firstOrNull { it.symbol.equals(sym, ignoreCase = true) }?.assetClass
                resolveEffectiveQuotePrice(q, includeExtendedHours, holdingClass)?.let { price ->
                    if (price > 0.0) put(sym, price)
                }
            }
        }
        val manualPriceMap = buildMap {
            holdings.forEach { h ->
                val manual = h.manualPriceOverride
                if (manual != null && manual > 0.0) {
                    put(h.symbol.uppercase(Locale.US), manual)
                }
            }
        }
        val manualOverrideByHoldingId = buildMap {
            holdings.forEach { h ->
                val manual = h.manualPriceOverride
                if (h.id > 0L && manual != null && manual > 0.0) {
                    put(h.id, manual)
                }
            }
        }
        val effectiveCurrencyMap = buildMap {
            transactions.forEach { tx -> put(tx.symbol.uppercase(Locale.US), tx.nativeCurrency) }
            holdings.forEach { h ->
                val sym = h.symbol.uppercase(Locale.US)
                val q = quotesMap[sym]
                val cur = when {
                    h.assetClass == AssetClass.CASH -> h.nativeCurrency
                    h.manualPriceOverride != null -> h.nativeCurrency
                    q != null && q.currency.isNotBlank() -> q.currency
                    else -> h.nativeCurrency
                }
                put(sym, cur)
            }
        }
        val effectiveCurrencyByHoldingId = buildMap {
            holdings.forEach { h ->
                if (h.id > 0L) {
                    val sym = h.symbol.uppercase(Locale.US)
                    val q = quotesMap[sym]
                    val cur = when {
                        h.assetClass == AssetClass.CASH -> h.nativeCurrency
                        h.manualPriceOverride != null -> h.nativeCurrency
                        else -> h.nativeCurrency.ifBlank { q?.currency.orEmpty() }.ifBlank { "USD" }
                    }
                    put(h.id, cur)
                }
            }
        }

        val replay = computeDualMovementTimelines(
            buckets = allBuckets,
            bucketSeconds = bucketSeconds,
            nowMillis = nowMillis,
            transactions = transactions,
            currentHoldings = holdings,
            historicalPricesBySymbol = portfolioReplayHistoriesBySymbol,
            cachedQuotePriceBySymbol = remotePriceMap,
            effectiveCurrencyBySymbol = effectiveCurrencyMap,
            fxRates = fxRates,
            displayCurrency = displayCurrency,
            respectBuyDates = respectBuyDates,
            manualOverrideBySymbol = manualPriceMap,
            useMoneyWeightedReturn = effectiveReturnMode == ReturnCalculationMode.MWR,
            returnCalculationMode = effectiveReturnMode,
            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
            ignoreFxChangesInGraph = ignoreFxChangesInGraph,
            freezeIntradayFx = (windowSpec.axisTimeframe == ChartTimeframe.ONE_DAY),
            manualOverrideByHoldingId = manualOverrideByHoldingId,
            effectiveCurrencyByHoldingId = effectiveCurrencyByHoldingId,
            includeRealizedPnl = includeRealizedPnl
        )

        val portfolioExtendedOverlay = buildPortfolioExtendedHoursOverlay(
            symbolHistoriesMeta = symbolHistoriesMeta,
            totalTimeline = replay.totalTimeline,
            latestUnrealizedPnlDisplay = replay.latestUnrealizedPnlDisplay
        )

        val dominantMarketTimezoneId = holdings
            .filter { it.assetClass != AssetClass.CASH && it.manualPriceOverride == null }
            .sortedByDescending { h ->
                val sym = h.symbol.uppercase(Locale.US)
                val q = quotesMap[sym]
                val cur = q?.currency?.ifBlank { h.nativeCurrency } ?: h.nativeCurrency
                val px = q?.priceNative ?: h.averageCostPerUnit ?: 0.0
                CurrencyFormatter.convert(h.quantity * px, cur, displayCurrency.code, fxRates)
            }
            .firstNotNullOfOrNull { h ->
                symbolHistoriesMeta[h.symbol.uppercase(Locale.US)]
                    ?.exchangeTimezoneName
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }
            ?: symbolHistoriesMeta.values.firstNotNullOfOrNull { meta ->
                meta.exchangeTimezoneName?.trim()?.takeIf { it.isNotEmpty() }
            }

        PortfolioMovementData(
            timeframe = timeframe,
            axisTimeframe = windowSpec.axisTimeframe,
            graphMode = graphMode,
            respectBuyDates = respectBuyDates,
            returnCalculationMode = effectiveReturnMode,
            useMoneyWeightedReturn = effectiveReturnMode == ReturnCalculationMode.MWR,
            ignoreFxChangesInGraph = ignoreFxChangesInGraph,
            includeRealizedPnl = includeRealizedPnl,
            hasAnyBuyDates = hasAnyBuyDates,
            inceptionMillis = inceptionMillis,
            isClampedToInception = windowSpec.isClampedToInception,
            coversSinceInception = windowSpec.coversSinceInception,
            totalTimeline = replay.totalTimeline,
            pnlTimeline = replay.pnlTimeline,
            assetSeries = assetSeries,
            extendedHoursOverlay = portfolioExtendedOverlay,
            marketTimezoneId = dominantMarketTimezoneId,
            periodChangeDisplay = replay.periodChangeDisplay,
            periodChangePercent = replay.periodChangePercent,
            latestTotalReturnDisplay = replay.latestTotalReturnDisplay,
            latestUnrealizedPnlDisplay = replay.latestUnrealizedPnlDisplay,
            latestRealizedPnlDisplay = replay.latestRealizedPnlDisplay,
            latestAssetPnlDisplay = replay.latestAssetPnlDisplay,
            latestFxPnlDisplay = replay.latestFxPnlDisplay,
            latestReturnPercent = replay.latestReturnPercent,
            isLoading = false,
            errorMessage = if (marketSymbols.isNotEmpty() && assetSeries.isEmpty() && transactions.all { it.assetClass == AssetClass.CASH }) {
                null
            } else if (marketSymbols.isNotEmpty() && assetSeries.isEmpty() && holdings.any { it.assetClass != AssetClass.CASH && it.manualPriceOverride == null }) {
                "Could not load market history right now. Check connection and try again."
            } else null
        )
    }

    private fun alignSeriesToBuckets(
        points: List<HistoricalPoint>,
        buckets: List<Long>
    ): List<HistoricalPoint> {
        if (points.isEmpty()) return emptyList()
        return buckets.mapNotNull { b ->
            lookupNearestPrice(points, b)?.let { HistoricalPoint(b, it) }
        }
    }

    private fun lookupNearestPrice(points: List<HistoricalPoint>, bucketSec: Long): Double? {
        return findLatestPriceAtOrBefore(points, bucketSec)
    }

    private fun monthStartEpochSec(timestampSec: Long): Long {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.timeInMillis = timestampSec * 1000L
        cal.set(Calendar.DAY_OF_MONTH, 1)
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        return cal.timeInMillis / 1000L
    }

    suspend fun searchSymbols(query: String): List<SearchSuggestion> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            return@withContext CuratedAssets.presets
                .filter { it.assetClass != AssetClass.CASH }
                .map {
                    SearchSuggestion(
                        symbol = it.symbol,
                        name = it.name,
                        assetClass = it.assetClass,
                        exchange = it.subtitle,
                        currency = it.nativeCurrency
                    )
                }
        }

        val remote = runCatching {
            val response = marketApi.searchSymbols(trimmed)
            response.quotes.orEmpty().mapNotNull { q ->
                val sym = q.symbol ?: return@mapNotNull null
                val assetClass = when (q.quoteType?.uppercase(Locale.US)) {
                    "ETF" -> AssetClass.ETF
                    "FUTURE" -> AssetClass.COMMODITY
                    "EQUITY" -> AssetClass.STOCK
                    else -> return@mapNotNull null
                }
                val inferredCurrency = if (sym.endsWith(".JK", true)) "IDR" else "USD"
                SearchSuggestion(
                    symbol = sym,
                    name = pickBestDisplayName(
                        longName = q.longname,
                        shortName = q.shortname,
                        fallback = sym
                    ),
                    assetClass = assetClass,
                    exchange = q.exchDisp ?: q.exchange ?: "",
                    currency = inferredCurrency
                )
            }
        }.getOrDefault(emptyList())

        if (remote.isNotEmpty()) return@withContext remote

        // Fallback matching against curated presets if offline
        CuratedAssets.presets
            .filter {
                it.assetClass != AssetClass.CASH &&
                    (it.symbol.contains(trimmed, true) || it.name.contains(trimmed, true))
            }
            .map {
                SearchSuggestion(
                    symbol = it.symbol,
                    name = it.name,
                    assetClass = it.assetClass,
                    exchange = it.subtitle,
                    currency = it.nativeCurrency
                )
            }
    }

    suspend fun saveHolding(
        holding: Holding,
        deductFromCash: Boolean = false,
        customFxRateToDisplay: Double? = null,
        clearCustomFx: Boolean = false
    ): Unit = withContext(Dispatchers.IO) {
        ensureInitialTransactionsSeeded()
        val now = System.currentTimeMillis()
        val displayCode = prefsRepo.getCurrentPreferences().displayCurrency.code
        val normalized = holding.copy(
            symbol = holding.symbol.trim().uppercase(Locale.US),
            name = holding.name.trim().ifBlank { holding.symbol.trim().uppercase(Locale.US) },
            nativeCurrency = holding.nativeCurrency.trim().uppercase(Locale.US),
            updatedAt = now
        )
        val validCustomFx = customFxRateToDisplay?.takeIf {
            it.isFinite() && it > 0.0 && !normalized.nativeCurrency.equals(displayCode, ignoreCase = true)
        }
        val isNewHolding = normalized.id == 0L
        var wasCashFunded = false
        val (effectiveHoldingId, createdTxId) = runInTransaction {
            val previous = if (!isNewHolding) holdingDao.getHoldingById(normalized.id) else null
            val savedId = holdingDao.upsertHolding(HoldingEntity.fromDomain(normalized))
            val resolvedId = if (isNewHolding) savedId else normalized.id

            val isCash = normalized.assetClass == AssetClass.CASH
            var newTxId: Long? = null
            if (isNewHolding) {
                val unitPrice = if (isCash) 1.0 else (normalized.averageCostPerUnit ?: 0.0)
                val totalAmt = if (isCash) normalized.quantity else normalized.quantity * unitPrice
                val tradeTimestamp = normalized.buyDateMillis ?: now
                var deductedCashSymbol: String? = null
                var carriedCashCostDisplay: Double? = null
                var cashPurchaseLinkId: String? = null

                if (!isCash && deductFromCash && totalAmt > 0.0) {
                    val cashHolding = holdingDao.findCashHoldingByCurrency(normalized.nativeCurrency)
                    val availableCash = cashHolding?.quantity ?: 0.0
                    validateCashDeduction(
                        availableCash = availableCash,
                        requiredAmount = totalAmt,
                        currencyCode = normalized.nativeCurrency
                    )?.let { throw IllegalArgumentException(it) }
                    val validCashHolding = cashHolding!!
                    cashPurchaseLinkId = java.util.UUID.randomUUID().toString()
                    wasCashFunded = true
                    val deductedQty = totalAmt.coerceAtMost(validCashHolding.quantity)
                    if (!normalized.nativeCurrency.equals(displayCode, ignoreCase = true)) {
                        carriedCashCostDisplay = computeCashFundedCounterCost(
                            cashHolding = validCashHolding,
                            totalPurchaseNative = totalAmt,
                            deductedNative = deductedQty,
                            displayCode = displayCode,
                            tradeTimestampMillis = tradeTimestamp
                        )
                    }
                    val remainingCash = (validCashHolding.quantity - deductedQty).coerceAtLeast(0.0)
                    holdingDao.upsertHolding(validCashHolding.copy(quantity = remainingCash, updatedAt = now))
                    transactionDao.insertTransaction(
                        TransactionEntity(
                            holdingId = validCashHolding.id,
                            symbol = validCashHolding.symbol,
                            assetName = validCashHolding.name,
                            assetClass = AssetClass.CASH.name,
                            type = TransactionType.SELL.name,
                            quantity = deductedQty,
                            unitType = UnitType.CURRENCY_UNIT.name,
                            unitPriceNative = 1.0,
                            totalAmountNative = deductedQty,
                            nativeCurrency = validCashHolding.nativeCurrency,
                            realizedPnlNative = null,
                            depositedToCash = false,
                            timestampMillis = tradeTimestamp,
                            note = "Moved to buy ${normalized.symbol}",
                            linkGroupId = cashPurchaseLinkId
                        )
                    )
                    deductedCashSymbol = validCashHolding.symbol
                }

                val effectiveCounterAmount = when {
                    carriedCashCostDisplay != null && carriedCashCostDisplay > 0.0 -> carriedCashCostDisplay
                    deductedCashSymbol == null && validCustomFx != null && totalAmt > 0.0 -> totalAmt * validCustomFx
                    else -> null
                }
                val effectiveCounterCurrency = if (effectiveCounterAmount != null) displayCode else null

                newTxId = transactionDao.insertTransaction(
                    TransactionEntity(
                        holdingId = resolvedId,
                        symbol = normalized.symbol,
                        assetName = normalized.name,
                        assetClass = normalized.assetClass.name,
                        type = TransactionType.BUY.name,
                        quantity = normalized.quantity,
                        unitType = normalized.unitType.name,
                        unitPriceNative = unitPrice,
                        totalAmountNative = totalAmt,
                        nativeCurrency = normalized.nativeCurrency,
                        realizedPnlNative = null,
                        depositedToCash = false,
                        counterCurrency = effectiveCounterCurrency,
                        counterAmount = effectiveCounterAmount,
                        timestampMillis = tradeTimestamp,
                        note = when {
                            isCash -> "Initial cash deposit"
                            deductedCashSymbol != null -> "Initial position (from $deductedCashSymbol)"
                            else -> "Initial position"
                        },
                        linkGroupId = cashPurchaseLinkId
                    )
                )
            } else if (previous != null) {
                val existingTxs = transactionDao.getTransactionsForHolding(resolvedId)
                val unitPrice = if (isCash) 1.0 else (normalized.averageCostPerUnit ?: 0.0)
                if (existingTxs.size == 1 && existingTxs.first().type == TransactionType.BUY.name) {
                    val single = existingTxs.first()
                    val totalAmt = if (isCash) normalized.quantity else normalized.quantity * unitPrice
                    val (resolvedCounterCurrency, resolvedCounterAmount) = resolveEditedSingleBuyCounter(
                        single = single,
                        updatedTotalAmt = totalAmt,
                        updatedNativeCurrency = normalized.nativeCurrency,
                        displayCode = displayCode,
                        validCustomFx = validCustomFx,
                        clearCustomFx = clearCustomFx
                    )
                    var updatedLinkGroupId = single.linkGroupId
                    val linkGroup = single.linkGroupId?.trim()?.takeIf { it.isNotEmpty() }
                    if (linkGroup != null && !isCash) {
                        val linkedCashSell = transactionDao.getTransactionsByLinkGroupId(linkGroup)
                            .firstOrNull {
                                it.id != single.id &&
                                    it.assetClass == AssetClass.CASH.name &&
                                    it.type == TransactionType.SELL.name
                            }
                        if (linkedCashSell != null) {
                            val cashHolding = linkedCashSell.holdingId?.let { holdingDao.getHoldingById(it) }
                            if (single.nativeCurrency.equals(normalized.nativeCurrency, ignoreCase = true)) {
                                val oldDeducted = linkedCashSell.quantity.coerceAtLeast(0.0)
                                val newDeducted = if (cashHolding != null) {
                                    val restoredCash = cashHolding.quantity + oldDeducted
                                    validateCashDeduction(
                                        availableCash = restoredCash,
                                        requiredAmount = totalAmt,
                                        currencyCode = normalized.nativeCurrency
                                    )?.let { throw IllegalArgumentException(it) }
                                    val cappedDeduct = totalAmt.coerceAtMost(restoredCash).coerceAtLeast(0.0)
                                    val newCashQty = (restoredCash - cappedDeduct).coerceAtLeast(0.0)
                                    holdingDao.upsertHolding(cashHolding.copy(quantity = newCashQty, updatedAt = now))
                                    cappedDeduct
                                } else {
                                    totalAmt.coerceAtLeast(0.0)
                                }
                                transactionDao.insertTransaction(
                                    linkedCashSell.copy(
                                        quantity = newDeducted,
                                        totalAmountNative = newDeducted,
                                        timestampMillis = normalized.buyDateMillis ?: linkedCashSell.timestampMillis,
                                        note = "Moved to buy ${normalized.symbol}"
                                    )
                                )
                            } else {
                                if (cashHolding != null && linkedCashSell.quantity > 0.0) {
                                    holdingDao.upsertHolding(
                                        cashHolding.copy(
                                            quantity = cashHolding.quantity + linkedCashSell.quantity,
                                            updatedAt = now
                                        )
                                    )
                                }
                                transactionDao.deleteTransactionById(linkedCashSell.id)
                                updatedLinkGroupId = null
                            }
                        }
                    }
                    transactionDao.insertTransaction(
                        single.copy(
                            symbol = normalized.symbol,
                            assetName = normalized.name,
                            assetClass = normalized.assetClass.name,
                            quantity = normalized.quantity,
                            unitType = normalized.unitType.name,
                            unitPriceNative = unitPrice,
                            totalAmountNative = totalAmt,
                            nativeCurrency = normalized.nativeCurrency,
                            counterCurrency = resolvedCounterCurrency,
                            counterAmount = resolvedCounterAmount,
                            timestampMillis = normalized.buyDateMillis ?: single.timestampMillis,
                            linkGroupId = updatedLinkGroupId
                        )
                    )
                } else {
                    val workingTxs = existingTxs.toMutableList()
                    val qtyDelta = normalized.quantity - previous.quantity
                    if (abs(qtyDelta) > 1e-8) {
                        val txType = if (qtyDelta > 0.0) TransactionType.BUY else TransactionType.SELL
                        val absDelta = abs(qtyDelta)
                        val deltaAmt = if (isCash) absDelta else absDelta * unitPrice
                        val customCounterCurrency = if (txType == TransactionType.BUY && validCustomFx != null && deltaAmt > 0.0) displayCode else null
                        val customCounterAmount = if (txType == TransactionType.BUY && validCustomFx != null && deltaAmt > 0.0) deltaAmt * validCustomFx else null
                        val adjEntity = TransactionEntity(
                            holdingId = resolvedId,
                            symbol = normalized.symbol,
                            assetName = normalized.name,
                            assetClass = normalized.assetClass.name,
                            type = txType.name,
                            quantity = absDelta,
                            unitType = normalized.unitType.name,
                            unitPriceNative = unitPrice,
                            totalAmountNative = deltaAmt,
                            nativeCurrency = normalized.nativeCurrency,
                            realizedPnlNative = null,
                            depositedToCash = false,
                            counterCurrency = customCounterCurrency,
                            counterAmount = customCounterAmount,
                            timestampMillis = now,
                            note = "Position adjustment"
                        )
                        val adjId = transactionDao.insertTransaction(adjEntity)
                        workingTxs.add(adjEntity.copy(id = adjId))
                    }
                    val updatedExisting = reconcileMultiLotTransactionsForEdit(
                        existingTxs = workingTxs,
                        updatedHolding = normalized,
                        previousBuyDateMillis = previous.buyDateMillis,
                        isCash = isCash
                    )
                    if (updatedExisting.isNotEmpty()) {
                        transactionDao.insertTransactions(updatedExisting)
                    }
                }
            }
            resolvedId to newTxId
        }

        val needsFxRefresh = (now - lastFxFetchMs) > 5 * 60 * 1000L
        var fetchedQuoteToApply: CachedQuoteEntity? = null
        val histFxCurrencies = listOf(normalized.nativeCurrency, displayCode)
            .filter { it.isNotBlank() && !it.equals("USD", ignoreCase = true) }
        if (normalized.assetClass != AssetClass.CASH && normalized.manualPriceOverride == null) {
            coroutineScope {
                val fxJob = if (needsFxRefresh) async {
                    if (fetchAndPersistFxRates(now)) lastFxFetchMs = now
                } else null
                val histFxJob = if (histFxCurrencies.isNotEmpty()) async {
                    fetchAndPersistHistoricalFxRates(histFxCurrencies, now, force = false)
                } else null
                val quoteJob = async { fetchSingleQuote(normalized.symbol, now) }
                fxJob?.await()
                histFxJob?.await()
                fetchedQuoteToApply = quoteJob.await()
            }
        } else {
            coroutineScope {
                val fxJob = if (needsFxRefresh) async {
                    if (fetchAndPersistFxRates(now)) lastFxFetchMs = now
                } else null
                val histFxJob = if (histFxCurrencies.isNotEmpty()) async {
                    fetchAndPersistHistoricalFxRates(histFxCurrencies, now, force = false)
                } else null
                fxJob?.await()
                histFxJob?.await()
            }
        }

        runInTransaction {
            fetchedQuoteToApply?.let { quote ->
                quoteDao.upsertQuote(quote)
                val fxRates = buildMap {
                    SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
                    fxRateDao.getAllRatesOnce().forEach {
                        if (it.ratePerUsd > 0.0) put(it.currencyCode.uppercase(Locale.US), it.ratePerUsd)
                    }
                    put("USD", 1.0)
                }
                var alignedCurrencyOnTarget: Pair<String, String>? = null
                val updatedHoldings = holdingDao.getAllHoldingsOnce()
                updatedHoldings
                    .filter { it.symbol.equals(normalized.symbol, true) }
                    .forEach { entity ->
                        val currentName = entity.name.trim()
                        val newName = quote.displayName.trim()
                        val isTruncatedPrefix = newName.length > currentName.length &&
                            newName.startsWith(currentName, ignoreCase = true)
                        val isJustSymbol = currentName.equals(entity.symbol, ignoreCase = true)
                        val targetName = if (isTruncatedPrefix || isJustSymbol) newName else entity.name
                        val canAlignCurrency = entity.id == effectiveHoldingId &&
                            !wasCashFunded &&
                            entity.manualPriceOverride == null &&
                            entity.assetClass != AssetClass.CASH.name &&
                            quote.currency.isNotBlank() &&
                            !entity.nativeCurrency.equals(quote.currency, ignoreCase = true)
                        val targetCurrency = if (canAlignCurrency) quote.currency.uppercase(Locale.US) else entity.nativeCurrency
                        val convertedAvgCost = if (canAlignCurrency && entity.averageCostPerUnit != null && entity.averageCostPerUnit > 0.0) {
                            alignedCurrencyOnTarget = entity.nativeCurrency to targetCurrency
                            CurrencyFormatter.convert(
                                amount = entity.averageCostPerUnit,
                                fromCurrency = entity.nativeCurrency,
                                toCurrency = targetCurrency,
                                ratesPerUsd = fxRates
                            )
                        } else {
                            if (canAlignCurrency) {
                                alignedCurrencyOnTarget = entity.nativeCurrency to targetCurrency
                            }
                            entity.averageCostPerUnit
                        }

                        if (targetName != entity.name ||
                            targetCurrency != entity.nativeCurrency ||
                            convertedAvgCost != entity.averageCostPerUnit
                        ) {
                            holdingDao.upsertHolding(
                                entity.copy(
                                    name = targetName,
                                    nativeCurrency = targetCurrency,
                                    averageCostPerUnit = convertedAvgCost
                                )
                            )
                        }
                    }
                if (createdTxId != null) {
                    val created = transactionDao.getTransactionsForHolding(effectiveHoldingId)
                        .firstOrNull { it.id == createdTxId }
                    if (created != null) {
                        val currentName = created.assetName.trim()
                        val newName = quote.displayName.trim()
                        val isTruncatedPrefix = newName.length > currentName.length &&
                            newName.startsWith(currentName, ignoreCase = true)
                        val isJustSymbol = currentName.equals(created.symbol, ignoreCase = true)
                        val targetName = if (isTruncatedPrefix || isJustSymbol) newName else created.assetName
                        val alignedPair = alignedCurrencyOnTarget
                        val shouldConvertTx = alignedPair != null &&
                            created.nativeCurrency.equals(alignedPair.first, ignoreCase = true)
                        val targetCurrency = if (shouldConvertTx) alignedPair!!.second else created.nativeCurrency
                        val newUnitPrice = if (shouldConvertTx && created.unitPriceNative > 0.0) {
                            CurrencyFormatter.convert(
                                amount = created.unitPriceNative,
                                fromCurrency = created.nativeCurrency,
                                toCurrency = targetCurrency,
                                ratesPerUsd = fxRates
                            )
                        } else created.unitPriceNative
                        val newTotalAmount = if (shouldConvertTx && created.totalAmountNative > 0.0) {
                            CurrencyFormatter.convert(
                                amount = created.totalAmountNative,
                                fromCurrency = created.nativeCurrency,
                                toCurrency = targetCurrency,
                                ratesPerUsd = fxRates
                            )
                        } else created.totalAmountNative

                        if (targetName != created.assetName ||
                            targetCurrency != created.nativeCurrency ||
                            newUnitPrice != created.unitPriceNative ||
                            newTotalAmount != created.totalAmountNative
                        ) {
                            transactionDao.insertTransaction(
                                created.copy(
                                    assetName = targetName,
                                    nativeCurrency = targetCurrency,
                                    unitPriceNative = newUnitPrice,
                                    totalAmountNative = newTotalAmount
                                )
                            )
                        }
                    }
                }
            }
            recordSnapshotIfNeeded(System.currentTimeMillis(), force = true)
        }
    }

    suspend fun addBuyToHolding(
        holdingId: Long,
        addedQuantity: Double,
        buyPricePerUnit: Double?,
        buyDateMillis: Long?,
        deductFromCash: Boolean = false,
        customFxRateToDisplay: Double? = null
    ): Unit = withContext(Dispatchers.IO) {
        ensureInitialTransactionsSeeded()
        val displayCode = prefsRepo.getCurrentPreferences().displayCurrency.code
        runInTransaction {
            val existing = holdingDao.getHoldingById(holdingId) ?: return@runInTransaction
            val newQuantity = existing.quantity + addedQuantity
            if (newQuantity <= 0.0 || addedQuantity <= 0.0) return@runInTransaction

            val isCash = existing.assetClass == AssetClass.CASH.name
            val newAvgCost = if (isCash) {
                null
            } else {
                CurrencyFormatter.calculateWeightedAverageCost(
                    existingQuantity = existing.quantity,
                    existingAvgCost = existing.averageCostPerUnit,
                    addedQuantity = addedQuantity,
                    newBuyPrice = buyPricePerUnit
                )
            }

            val tradeTimestamp = buyDateMillis ?: System.currentTimeMillis()
            val resolvedBuyDate = listOfNotNull(existing.buyDateMillis, buyDateMillis).minOrNull()
            val updated = existing.copy(
                quantity = newQuantity,
                averageCostPerUnit = newAvgCost,
                buyDateMillis = resolvedBuyDate,
                updatedAt = System.currentTimeMillis()
            )
            holdingDao.upsertHolding(updated)

            val unitPrice = if (isCash) 1.0 else (buyPricePerUnit ?: existing.averageCostPerUnit ?: 0.0)
            val totalAmt = if (isCash) addedQuantity else addedQuantity * unitPrice
            val validCustomFx = customFxRateToDisplay?.takeIf {
                it.isFinite() && it > 0.0 && !existing.nativeCurrency.equals(displayCode, ignoreCase = true)
            }
            var deductedCashSymbol: String? = null
            var carriedCashCostDisplay: Double? = null
            var cashPurchaseLinkId: String? = null

            if (!isCash && deductFromCash && totalAmt > 0.0) {
                val cashHolding = holdingDao.findCashHoldingByCurrency(existing.nativeCurrency)
                val availableCash = cashHolding?.quantity ?: 0.0
                validateCashDeduction(
                    availableCash = availableCash,
                    requiredAmount = totalAmt,
                    currencyCode = existing.nativeCurrency
                )?.let { throw IllegalArgumentException(it) }
                val validCashHolding = cashHolding!!
                cashPurchaseLinkId = java.util.UUID.randomUUID().toString()
                val deductedQty = totalAmt.coerceAtMost(validCashHolding.quantity)
                if (!existing.nativeCurrency.equals(displayCode, ignoreCase = true)) {
                    carriedCashCostDisplay = computeCashFundedCounterCost(
                        cashHolding = validCashHolding,
                        totalPurchaseNative = totalAmt,
                        deductedNative = deductedQty,
                        displayCode = displayCode,
                        tradeTimestampMillis = tradeTimestamp
                    )
                }
                val remainingCash = (validCashHolding.quantity - deductedQty).coerceAtLeast(0.0)
                holdingDao.upsertHolding(validCashHolding.copy(quantity = remainingCash, updatedAt = System.currentTimeMillis()))
                transactionDao.insertTransaction(
                    TransactionEntity(
                        holdingId = validCashHolding.id,
                        symbol = validCashHolding.symbol,
                        assetName = validCashHolding.name,
                        assetClass = AssetClass.CASH.name,
                        type = TransactionType.SELL.name,
                        quantity = deductedQty,
                        unitType = UnitType.CURRENCY_UNIT.name,
                        unitPriceNative = 1.0,
                        totalAmountNative = deductedQty,
                        nativeCurrency = validCashHolding.nativeCurrency,
                        realizedPnlNative = null,
                        depositedToCash = false,
                        timestampMillis = tradeTimestamp,
                        note = "Moved to buy ${existing.symbol}",
                        linkGroupId = cashPurchaseLinkId
                    )
                )
                deductedCashSymbol = validCashHolding.symbol
            }

            val effectiveCounterAmount = when {
                carriedCashCostDisplay != null && carriedCashCostDisplay > 0.0 -> carriedCashCostDisplay
                deductedCashSymbol == null && validCustomFx != null && totalAmt > 0.0 -> totalAmt * validCustomFx
                else -> null
            }
            val effectiveCounterCurrency = if (effectiveCounterAmount != null) displayCode else null

            transactionDao.insertTransaction(
                TransactionEntity(
                    holdingId = existing.id,
                    symbol = existing.symbol,
                    assetName = existing.name,
                    assetClass = existing.assetClass,
                    type = TransactionType.BUY.name,
                    quantity = addedQuantity,
                    unitType = existing.unitType,
                    unitPriceNative = unitPrice,
                    totalAmountNative = totalAmt,
                    nativeCurrency = existing.nativeCurrency,
                    realizedPnlNative = null,
                    depositedToCash = false,
                    counterCurrency = effectiveCounterCurrency,
                    counterAmount = effectiveCounterAmount,
                    timestampMillis = tradeTimestamp,
                    note = when {
                        isCash -> "Cash deposit"
                        deductedCashSymbol != null -> "Buy lot (from $deductedCashSymbol)"
                        else -> "Buy lot"
                    },
                    linkGroupId = cashPurchaseLinkId
                )
            )
            recordSnapshotIfNeeded(System.currentTimeMillis(), force = true)
        }
    }

    private suspend fun computeCashFundedCounterCost(
        cashHolding: HoldingEntity,
        totalPurchaseNative: Double,
        deductedNative: Double,
        displayCode: String,
        tradeTimestampMillis: Long
    ): Double? {
        if (deductedNative <= 1e-8 || cashHolding.quantity <= 1e-8) return null
        val fxEntities = fxRateDao.getAllRatesOnce()
        val ratesPerUsd = buildMap {
            SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
            fxEntities.forEach { if (it.ratePerUsd > 0.0) put(it.currencyCode.uppercase(Locale.US), it.ratePerUsd) }
            put("USD", 1.0)
        }
        val historicalFxRatesPerUsd = historicalFxDao?.getAllRatesOnce()?.let { parseHistoricalFxMap(it) }.orEmpty()
        val allTxs = transactionDao.getAllTransactionsAscending()
        val ownCashTxs = allTxs.filter {
            it.holdingId == cashHolding.id ||
                (it.holdingId == null && it.symbol.equals(cashHolding.symbol, ignoreCase = true))
        }
        val historySummary = computeHistorySummary(
            entities = allTxs,
            fxRates = ratesPerUsd,
            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
            displayCode = displayCode
        )
        val isForeignCash = !cashHolding.nativeCurrency.equals(displayCode, ignoreCase = true)
        val settledProceeds = allTxs
            .filter {
                it.type == TransactionType.SELL.name &&
                    it.assetClass != AssetClass.CASH.name &&
                    it.depositedToCash &&
                    it.totalAmountNative > 0.0 &&
                    it.nativeCurrency.equals(cashHolding.nativeCurrency, ignoreCase = true)
            }
            .map { sellTx ->
                val carriedCost = if (isForeignCash) historySummary.settledCashCostByTxId[sellTx.id] else null
                TransactionEntity(
                    id = sellTx.id,
                    holdingId = cashHolding.id,
                    symbol = cashHolding.symbol,
                    assetName = cashHolding.name,
                    assetClass = AssetClass.CASH.name,
                    type = TransactionType.BUY.name,
                    quantity = sellTx.totalAmountNative,
                    unitType = UnitType.CURRENCY_UNIT.name,
                    unitPriceNative = 1.0,
                    totalAmountNative = sellTx.totalAmountNative,
                    nativeCurrency = cashHolding.nativeCurrency,
                    realizedPnlNative = null,
                    depositedToCash = false,
                    counterCurrency = if (carriedCost != null && carriedCost > 0.0) displayCode else null,
                    counterAmount = carriedCost?.takeIf { it > 0.0 },
                    timestampMillis = sellTx.timestampMillis,
                    note = "Sale proceeds"
                )
            }
        val cashCostDisplay = computeCashCostBasisDisplay(
            holding = cashHolding.toDomain(),
            effectiveCurrency = cashHolding.nativeCurrency,
            displayCurrencyCode = displayCode,
            holdingTransactions = ownCashTxs + settledProceeds,
            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
            ratesPerUsd = ratesPerUsd
        ) ?: return null
        if (cashCostDisplay <= 0.0) return null
        val avgCashFxRate = cashCostDisplay / cashHolding.quantity
        val fundedCost = deductedNative * avgCashFxRate
        val unfundedNative = (totalPurchaseNative - deductedNative).coerceAtLeast(0.0)
        val unfundedCost = if (unfundedNative > 1e-8) {
            convertAtTimestamp(
                amount = unfundedNative,
                fromCurrency = cashHolding.nativeCurrency,
                toCurrency = displayCode,
                timestampSec = tradeTimestampMillis / 1000L,
                historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                fallbackRatesPerUsd = ratesPerUsd
            )
        } else 0.0
        return (fundedCost + unfundedCost).takeIf { it.isFinite() && it > 0.0 }
    }

    suspend fun convertCurrency(
        fromCurrency: String,
        toCurrency: String,
        fromAmount: Double,
        fxRate: Double,
        conversionDateMillis: Long = System.currentTimeMillis(),
        note: String = ""
    ): Unit = withContext(Dispatchers.IO) {
        ensureInitialTransactionsSeeded()
        val fromCurKey = fromCurrency.trim().uppercase(Locale.US)
        val toCurKey = toCurrency.trim().uppercase(Locale.US)
        require(fromAmount.isFinite() && fromAmount > 0.0) { "Conversion amount must be greater than zero." }
        require(fxRate.isFinite() && fxRate > 0.0) { "Exchange rate must be greater than zero." }
        require(fromCurKey != toCurKey) { "Select two different currencies to convert." }

        val toAmount = fromAmount * fxRate
        val txTimestamp = conversionDateMillis
        val now = System.currentTimeMillis()
        val linkGroupId = java.util.UUID.randomUUID().toString()

        runInTransaction {
            val fromCash = holdingDao.findCashHoldingByCurrency(fromCurKey)
                ?: throw IllegalArgumentException("No $fromCurKey cash holding found to convert from.")
            if (fromCash.quantity <= 1e-8) {
                throw IllegalArgumentException("Your $fromCurKey cash balance is empty.")
            }
            if (fromAmount > fromCash.quantity + 1e-8) {
                throw IllegalArgumentException(
                    "Insufficient $fromCurKey cash balance (${CurrencyFormatter.formatAmount(fromCash.quantity, fromCurKey)} available)."
                )
            }

            val updatedFromQty = (fromCash.quantity - fromAmount).coerceAtLeast(0.0)
            val fromHoldingId = fromCash.id
            if (updatedFromQty <= 1e-8) {
                holdingDao.deleteHoldingById(fromHoldingId)
            } else {
                holdingDao.upsertHolding(fromCash.copy(quantity = updatedFromQty, updatedAt = now))
            }

            val toCash = holdingDao.findCashHoldingByCurrency(toCurKey)
            val updatedToQty = (toCash?.quantity ?: 0.0) + toAmount
            val toHoldingId = if (toCash != null) {
                holdingDao.upsertHolding(
                    toCash.copy(
                        quantity = updatedToQty,
                        buyDateMillis = listOfNotNull(toCash.buyDateMillis, txTimestamp).minOrNull(),
                        updatedAt = now
                    )
                )
                toCash.id
            } else {
                val cur = SupportedCurrency.fromCode(toCurKey)
                holdingDao.upsertHolding(
                    HoldingEntity(
                        symbol = "CASH-$toCurKey",
                        name = "${cur.displayName} Cash",
                        assetClass = AssetClass.CASH.name,
                        nativeCurrency = toCurKey,
                        quantity = toAmount,
                        averageCostPerUnit = null,
                        manualPriceOverride = null,
                        buyDateMillis = txTimestamp,
                        unitType = UnitType.CURRENCY_UNIT.name,
                        accountLabel = "Primary Account",
                        updatedAt = now
                    )
                )
            }

            transactionDao.insertTransaction(
                TransactionEntity(
                    holdingId = fromHoldingId,
                    symbol = "CASH-$fromCurKey",
                    assetName = "Cash ($fromCurKey)",
                    assetClass = AssetClass.CASH.name,
                    type = TransactionType.SELL.name,
                    quantity = fromAmount,
                    unitType = UnitType.CURRENCY_UNIT.name,
                    unitPriceNative = 1.0,
                    totalAmountNative = fromAmount,
                    nativeCurrency = fromCurKey,
                    realizedPnlNative = null,
                    depositedToCash = false,
                    counterCurrency = toCurKey,
                    counterAmount = toAmount,
                    timestampMillis = txTimestamp,
                    note = "Converted $fromAmount $fromCurKey -> ${CurrencyFormatter.formatTwoDecimals(toAmount)} $toCurKey${if (note.isNotBlank()) " · $note" else ""}".trim(),
                    linkGroupId = linkGroupId
                )
            )
            val rateSummary = if (fxRate < 1.0 && fxRate > 0.0) {
                "1 $toCurKey = ${CurrencyFormatter.formatStrongerRateInput(1.0 / fxRate)} $fromCurKey"
            } else {
                "1 $fromCurKey = ${CurrencyFormatter.formatStrongerRateInput(fxRate)} $toCurKey"
            }
            transactionDao.insertTransaction(
                TransactionEntity(
                    holdingId = toHoldingId,
                    symbol = "CASH-$toCurKey",
                    assetName = "Cash ($toCurKey)",
                    assetClass = AssetClass.CASH.name,
                    type = TransactionType.BUY.name,
                    quantity = toAmount,
                    unitType = UnitType.CURRENCY_UNIT.name,
                    unitPriceNative = 1.0,
                    totalAmountNative = toAmount,
                    nativeCurrency = toCurKey,
                    realizedPnlNative = null,
                    depositedToCash = false,
                    counterCurrency = fromCurKey,
                    counterAmount = fromAmount,
                    timestampMillis = txTimestamp,
                    note = "Converted from $fromAmount $fromCurKey @ $rateSummary${if (note.isNotBlank()) " · $note" else ""}".trim(),
                    linkGroupId = linkGroupId
                )
            )
            recordSnapshotIfNeeded(now, force = true)
        }
    }

    suspend fun sellFromHolding(
        holdingId: Long,
        sellQuantity: Double,
        sellPricePerUnit: Double,
        depositProceedsToCash: Boolean,
        sellDateMillis: Long = System.currentTimeMillis()
    ): SellResult? = withContext(Dispatchers.IO) {
        ensureInitialTransactionsSeeded()
        runInTransaction {
            val existing = holdingDao.getHoldingById(holdingId) ?: return@runInTransaction null
            if (sellQuantity <= 0.0) return@runInTransaction null

            val isCash = existing.assetClass == AssetClass.CASH.name
            val effectiveSellPrice = if (isCash) 1.0 else sellPricePerUnit.coerceAtLeast(0.0)
            val calc = CurrencyFormatter.calculateSellOutcome(
                existingQuantity = existing.quantity,
                existingAvgCost = if (isCash) null else existing.averageCostPerUnit,
                sellQuantity = sellQuantity,
                sellPricePerUnit = effectiveSellPrice
            )
            val actualSoldQty = sellQuantity.coerceAtMost(existing.quantity)

            if (calc.soldAll) {
                holdingDao.deleteHoldingById(existing.id)
            } else {
                holdingDao.upsertHolding(
                    existing.copy(
                        quantity = calc.remainingQuantity,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }

            var deposited = false
            if (!isCash && depositProceedsToCash && calc.proceedsNative > 0.0) {
                val existingCash = holdingDao.findCashHoldingByCurrency(existing.nativeCurrency)
                val now = System.currentTimeMillis()
                if (existingCash != null) {
                    holdingDao.upsertHolding(
                        existingCash.copy(
                            quantity = existingCash.quantity + calc.proceedsNative,
                            updatedAt = now
                        )
                    )
                } else {
                    val cur = SupportedCurrency.fromCode(existing.nativeCurrency)
                    holdingDao.upsertHolding(
                        HoldingEntity(
                            symbol = "CASH-${existing.nativeCurrency.uppercase(Locale.US)}",
                            name = "${cur.displayName} Cash",
                            assetClass = AssetClass.CASH.name,
                            quantity = calc.proceedsNative,
                            unitType = UnitType.CURRENCY_UNIT.name,
                            averageCostPerUnit = null,
                            nativeCurrency = existing.nativeCurrency.uppercase(Locale.US),
                            manualPriceOverride = null,
                            accountLabel = "Sale Proceeds",
                            buyDateMillis = sellDateMillis,
                            updatedAt = now
                        )
                    )
                }
                deposited = true
            }

            transactionDao.insertTransaction(
                TransactionEntity(
                    holdingId = existing.id,
                    symbol = existing.symbol,
                    assetName = existing.name,
                    assetClass = existing.assetClass,
                    type = TransactionType.SELL.name,
                    quantity = actualSoldQty,
                    unitType = existing.unitType,
                    unitPriceNative = effectiveSellPrice,
                    totalAmountNative = calc.proceedsNative,
                    nativeCurrency = existing.nativeCurrency,
                    realizedPnlNative = if (isCash) null else calc.realizedGainNative,
                    depositedToCash = deposited,
                    timestampMillis = sellDateMillis,
                    note = when {
                        isCash -> "Cash withdrawal"
                        calc.soldAll -> "Closed position"
                        else -> "Partial sell"
                    }
                )
            )

            recordSnapshotIfNeeded(System.currentTimeMillis(), force = true)

            SellResult(
                symbol = existing.symbol,
                soldQuantity = actualSoldQty,
                unitType = runCatching { UnitType.valueOf(existing.unitType) }.getOrDefault(UnitType.SHARES),
                soldAll = calc.soldAll,
                proceedsNative = calc.proceedsNative,
                nativeCurrency = existing.nativeCurrency,
                realizedGainNative = calc.realizedGainNative,
                depositedToCash = deposited
            )
        }
    }

    suspend fun deleteTransaction(transactionId: Long) = withContext(Dispatchers.IO) {
        ensureInitialTransactionsSeeded()
        runInTransaction {
            val tx = transactionDao.getTransactionById(transactionId) ?: return@runInTransaction
            val allTxsBefore = transactionDao.getAllTransactionsAscending()
            val txsToDelete = resolveLinkedTransactionsToDelete(tx, allTxsBefore)
            transactionDao.deleteTransactionsByIds(txsToDelete.map { it.id })

            val now = System.currentTimeMillis()
            val allRemainingTxs = transactionDao.getAllTransactionsAscending()
            val reconciledHoldingIds = HashSet<Long>()
            val reconciledCashCurrencies = HashSet<String>()

            fun cashTxsIncludingSettled(cashHolding: HoldingEntity): List<TransactionEntity> {
                val ownCashTxs = allRemainingTxs.filter {
                    it.holdingId == cashHolding.id ||
                        (it.holdingId == null && it.symbol.equals(cashHolding.symbol, ignoreCase = true))
                }
                val settledProceedsAsCashCredits = allRemainingTxs
                    .filter {
                        it.type == TransactionType.SELL.name &&
                            it.assetClass != AssetClass.CASH.name &&
                            it.depositedToCash &&
                            it.totalAmountNative > 0.0 &&
                            it.nativeCurrency.equals(cashHolding.nativeCurrency, ignoreCase = true)
                    }
                    .map { sellTx ->
                        TransactionEntity(
                            id = sellTx.id,
                            holdingId = cashHolding.id,
                            symbol = cashHolding.symbol,
                            assetName = cashHolding.name,
                            assetClass = AssetClass.CASH.name,
                            type = TransactionType.BUY.name,
                            quantity = sellTx.totalAmountNative,
                            unitType = UnitType.CURRENCY_UNIT.name,
                            unitPriceNative = 1.0,
                            totalAmountNative = sellTx.totalAmountNative,
                            nativeCurrency = cashHolding.nativeCurrency,
                            realizedPnlNative = null,
                            depositedToCash = false,
                            timestampMillis = sellTx.timestampMillis,
                            note = "Sale proceeds"
                        )
                    }
                return ownCashTxs + settledProceedsAsCashCredits
            }

            for (delTx in txsToDelete) {
                val isCashDel = delTx.assetClass == AssetClass.CASH.name
                val targetHolding = delTx.holdingId?.let { holdingDao.getHoldingById(it) }
                    ?: if (isCashDel) {
                        holdingDao.findCashHoldingByCurrency(delTx.nativeCurrency)
                    } else if (delTx.holdingId == null) {
                        holdingDao.getAllHoldingsOnce().firstOrNull {
                            it.symbol.equals(delTx.symbol, ignoreCase = true)
                        }
                    } else {
                        null
                    }

                if (targetHolding != null) {
                    if (!reconciledHoldingIds.add(targetHolding.id)) continue
                    val isCash = targetHolding.assetClass == AssetClass.CASH.name
                    if (isCash) {
                        reconciledCashCurrencies.add(targetHolding.nativeCurrency.uppercase(Locale.US))
                    }
                    val remainingForHolding = if (isCash) {
                        cashTxsIncludingSettled(targetHolding)
                    } else if (delTx.holdingId != null) {
                        allRemainingTxs.filter {
                            it.holdingId == targetHolding.id ||
                                (it.holdingId == null && it.symbol.equals(targetHolding.symbol, ignoreCase = true))
                        }
                    } else {
                        allRemainingTxs.filter {
                            it.holdingId == targetHolding.id ||
                                (it.holdingId == null && it.symbol.equals(targetHolding.symbol, ignoreCase = true))
                        }
                    }

                    if (remainingForHolding.isNotEmpty()) {
                        val replayed = replayHoldingFromTransactions(remainingForHolding, isCash = isCash)
                        if (replayed.quantity <= 1e-8) {
                            holdingDao.deleteHoldingById(targetHolding.id)
                        } else {
                            holdingDao.upsertHolding(
                                targetHolding.copy(
                                    quantity = replayed.quantity,
                                    averageCostPerUnit = if (isCash) null else replayed.averageCostPerUnit,
                                    buyDateMillis = replayed.buyDateMillis,
                                    updatedAt = now
                                )
                            )
                        }
                    } else {
                        val deletedNetDelta = txsToDelete
                            .filter {
                                it.holdingId == targetHolding.id ||
                                    (it.holdingId == null && it.symbol.equals(targetHolding.symbol, ignoreCase = true))
                            }
                            .sumOf { if (it.type == TransactionType.BUY.name) it.quantity else -it.quantity }
                        val adjustedQty = (targetHolding.quantity - deletedNetDelta).coerceAtLeast(0.0)
                        if (adjustedQty <= 1e-8) {
                            holdingDao.deleteHoldingById(targetHolding.id)
                        } else {
                            holdingDao.upsertHolding(
                                targetHolding.copy(
                                    quantity = adjustedQty,
                                    updatedAt = now
                                )
                            )
                        }
                    }
                } else if (delTx.type == TransactionType.SELL.name && delTx.holdingId != null) {
                    if (!reconciledHoldingIds.add(delTx.holdingId)) continue
                    if (isCashDel) {
                        reconciledCashCurrencies.add(delTx.nativeCurrency.uppercase(Locale.US))
                    }
                    val curUpper = delTx.nativeCurrency.uppercase(Locale.US)
                    val remainingForHolding = if (isCashDel) {
                        val stub = HoldingEntity(
                            id = delTx.holdingId,
                            symbol = delTx.symbol,
                            name = "${SupportedCurrency.fromCode(curUpper).displayName} Cash",
                            assetClass = AssetClass.CASH.name,
                            quantity = 0.0,
                            unitType = UnitType.CURRENCY_UNIT.name,
                            averageCostPerUnit = null,
                            nativeCurrency = curUpper,
                            manualPriceOverride = null,
                            accountLabel = "Primary Account",
                            buyDateMillis = null,
                            updatedAt = now
                        )
                        cashTxsIncludingSettled(stub)
                    } else {
                        allRemainingTxs.filter { it.holdingId == delTx.holdingId }
                    }
                    val replayed = if (remainingForHolding.isNotEmpty()) {
                        replayHoldingFromTransactions(remainingForHolding, isCash = isCashDel)
                    } else {
                        ReplayedHoldingState(
                            quantity = delTx.quantity,
                            averageCostPerUnit = delTx.unitPriceNative.takeIf { !isCashDel && it > 0.0 },
                            buyDateMillis = null
                        )
                    }
                    if (replayed.quantity > 1e-8) {
                        val restoredName = if (isCashDel) {
                            "${SupportedCurrency.fromCode(curUpper).displayName} Cash"
                        } else {
                            delTx.assetName
                        }
                        holdingDao.upsertHolding(
                            HoldingEntity(
                                id = delTx.holdingId,
                                symbol = delTx.symbol,
                                name = restoredName,
                                assetClass = delTx.assetClass,
                                quantity = replayed.quantity,
                                unitType = delTx.unitType,
                                averageCostPerUnit = if (isCashDel) null else replayed.averageCostPerUnit,
                                nativeCurrency = curUpper,
                                manualPriceOverride = null,
                                accountLabel = if (isCashDel) "Primary Account" else "Portfolio",
                                buyDateMillis = replayed.buyDateMillis,
                                updatedAt = now
                            )
                        )
                    }
                }
            }

            txsToDelete
                .filter {
                    it.type == TransactionType.SELL.name &&
                        it.assetClass != AssetClass.CASH.name &&
                        it.depositedToCash &&
                        it.totalAmountNative > 0.0
                }
                .forEach { delSellTx ->
                    val curUpper = delSellTx.nativeCurrency.uppercase(Locale.US)
                    if (curUpper !in reconciledCashCurrencies) {
                        val cashHolding = holdingDao.findCashHoldingByCurrency(curUpper)
                        if (cashHolding != null) {
                            val remainingCash = (cashHolding.quantity - delSellTx.totalAmountNative).coerceAtLeast(0.0)
                            if (remainingCash <= 1e-8 && cashHolding.accountLabel == "Sale Proceeds") {
                                holdingDao.deleteHoldingById(cashHolding.id)
                            } else {
                                holdingDao.upsertHolding(
                                    cashHolding.copy(
                                        quantity = remainingCash,
                                        updatedAt = now
                                    )
                                )
                            }
                        }
                    }
                }

            recordSnapshotIfNeeded(now, force = true)
        }
    }

    suspend fun deleteHolding(holdingId: Long) = withContext(Dispatchers.IO) {
        ensureInitialTransactionsSeeded()
        runInTransaction {
            val holdingTxs = transactionDao.getTransactionsForHolding(holdingId)
            val plan = planTransactionsForDeletedHolding(holdingTxs)
            holdingDao.deleteHoldingById(holdingId)
            if (plan.idsToDelete.isNotEmpty()) {
                transactionDao.deleteTransactionsByIds(plan.idsToDelete)
            }
            if (plan.rowsToUpdate.isNotEmpty()) {
                transactionDao.insertTransactions(plan.rowsToUpdate)
            }
            recordSnapshotIfNeeded(System.currentTimeMillis(), force = true)
        }
    }

    suspend fun setDisplayCurrency(currency: SupportedCurrency) {
        prefsRepo.setDisplayCurrency(currency)
    }

    suspend fun toggleBalanceHidden() {
        prefsRepo.toggleBalanceHidden()
    }

    suspend fun setBalanceHidden(hidden: Boolean) {
        prefsRepo.setBalanceHidden(hidden)
    }

    suspend fun setRefreshInterval(interval: RefreshInterval) {
        prefsRepo.setRefreshInterval(interval)
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        prefsRepo.setThemeMode(mode)
    }

    suspend fun setUseCompactNumbers(compact: Boolean) {
        prefsRepo.setUseCompactNumbers(compact)
    }

    suspend fun setShowPnlOnCards(show: Boolean) {
        prefsRepo.setShowPnlOnCards(show)
    }

    suspend fun setIncludeRealizedPnlInOverview(include: Boolean) {
        prefsRepo.setIncludeRealizedPnlInOverview(include)
    }

    suspend fun setReturnCalculationMode(mode: ReturnCalculationMode) {
        prefsRepo.setReturnCalculationMode(mode)
    }

    suspend fun setUseMoneyWeightedReturn(useMwr: Boolean) {
        prefsRepo.setUseMoneyWeightedReturn(useMwr)
    }

    suspend fun setShowExtendedHoursPrice(show: Boolean) {
        prefsRepo.setShowExtendedHoursPrice(show)
    }

    suspend fun setOverviewGraphMode(mode: MovementGraphMode) {
        prefsRepo.setOverviewGraphMode(mode)
    }

    suspend fun setDefaultChartTimeframe(timeframe: ChartTimeframe) {
        prefsRepo.setDefaultChartTimeframe(timeframe)
    }

    suspend fun setChartTimezoneMode(mode: ChartTimezoneMode) {
        prefsRepo.setChartTimezoneMode(mode)
    }

    suspend fun setIgnoreFxChangesInGraph(ignore: Boolean) {
        prefsRepo.setIgnoreFxChangesInGraph(ignore)
    }

    suspend fun setAllocationChartMode(mode: AllocationChartMode) {
        prefsRepo.setAllocationChartMode(mode)
    }

    suspend fun createCustomAllocationGroup(name: String, colorIndex: Int, initialHoldingIds: List<Long> = emptyList()) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val current = prefsRepo.getCurrentPreferences().customAllocationGroups
        val newGroupId = java.util.UUID.randomUUID().toString()
        val cleanInitial = initialHoldingIds.distinct().toSet()
        val updatedExisting = if (cleanInitial.isEmpty()) {
            current
        } else {
            current.map { group ->
                group.copy(holdingIds = group.holdingIds.filterNot { it in cleanInitial })
            }
        }
        val newGroup = CustomAllocationGroup(
            id = newGroupId,
            name = cleanName,
            colorIndex = colorIndex,
            holdingIds = initialHoldingIds.distinct()
        )
        prefsRepo.saveCustomAllocationGroups(updatedExisting + newGroup)
    }

    suspend fun updateCustomAllocationGroup(groupId: String, name: String, colorIndex: Int) {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return
        val current = prefsRepo.getCurrentPreferences().customAllocationGroups
        val updated = current.map { group ->
            if (group.id == groupId) {
                group.copy(name = cleanName, colorIndex = colorIndex)
            } else {
                group
            }
        }
        prefsRepo.saveCustomAllocationGroups(updated)
    }

    suspend fun deleteCustomAllocationGroup(groupId: String) {
        val current = prefsRepo.getCurrentPreferences().customAllocationGroups
        val updated = current.filterNot { it.id == groupId }
        prefsRepo.saveCustomAllocationGroups(updated)
    }

    suspend fun toggleHoldingInCustomGroup(groupId: String, holdingId: Long) {
        if (holdingId <= 0L) return
        val current = prefsRepo.getCurrentPreferences().customAllocationGroups
        val targetGroup = current.firstOrNull { it.id == groupId } ?: return
        val alreadyAssigned = holdingId in targetGroup.holdingIds
        val updated = current.map { group ->
            val withoutTarget = group.holdingIds.filterNot { it == holdingId }
            if (group.id == groupId && !alreadyAssigned) {
                group.copy(holdingIds = withoutTarget + holdingId)
            } else {
                group.copy(holdingIds = withoutTarget)
            }
        }
        prefsRepo.saveCustomAllocationGroups(updated)
    }

    suspend fun enableAppLock(pin: String, biometricEnabled: Boolean) {
        prefsRepo.enableAppLock(pin, biometricEnabled)
    }

    suspend fun updateAppLockPin(newPin: String) {
        prefsRepo.updatePin(newPin)
    }

    suspend fun disableAppLock() {
        prefsRepo.disableAppLock()
    }

    suspend fun setBiometricUnlockEnabled(enabled: Boolean) {
        prefsRepo.setBiometricUnlockEnabled(enabled)
    }

    suspend fun verifyAppLockPin(pin: String): Boolean {
        return prefsRepo.verifyPin(pin)
    }

    suspend fun exportBackupJson(): ExportBackupResult = withContext(Dispatchers.IO) {
        ensureInitialTransactionsSeeded()
        val holdings = holdingDao.getAllHoldingsOnce()
        val transactions = transactionDao.getAllTransactionsAscending()
        val snapshots = snapshotDao.getAllSnapshotsOnce()
        val prefs = prefsRepo.getCurrentPreferences()

        val payload = ValorisBackupPayload(
            exportedAtMillis = System.currentTimeMillis(),
            holdings = holdings.map { BackupHolding.fromEntity(it) },
            transactions = transactions.map { BackupTransaction.fromEntity(it) },
            snapshots = snapshots.map { BackupSnapshot.fromEntity(it) },
            preferences = BackupPreferences.fromUserPreferences(prefs)
        )
        ExportBackupResult(
            json = PortfolioBackupCodec.encode(payload),
            holdingsCount = holdings.size,
            transactionsCount = transactions.size,
            snapshotsCount = snapshots.size
        )
    }

    suspend fun parseBackupPreview(rawJson: String): Result<BackupPreview> = withContext(Dispatchers.Default) {
        PortfolioBackupCodec.decodeAndValidate(rawJson).map { payload ->
            BackupPreview(
                exportedAtMillis = payload.exportedAtMillis,
                holdingsCount = payload.holdings.size,
                transactionsCount = payload.transactions.size,
                snapshotsCount = payload.snapshots.size,
                payload = payload
            )
        }
    }

    suspend fun restoreFromBackup(payload: ValorisBackupPayload): RestoreResult = withContext(Dispatchers.IO) {
        var restoredHoldings = 0
        var restoredTransactions = 0
        var restoredSnapshots = 0
        var restoredHoldingIdMap: Map<Long, Long> = emptyMap()

        runInTransaction {
            transactionDao.deleteAllTransactions()
            holdingDao.deleteAllHoldings()
            snapshotDao.deleteAllSnapshots()

            val holdingIdMap = HashMap<Long, Long>(payload.holdings.size)
            val usedHoldingIds = HashSet<Long>(payload.holdings.size)
            val orderedHoldings = payload.holdings.sortedByDescending { it.id > 0L }

            for (backupHolding in orderedHoldings) {
                val preserveId = if (backupHolding.id > 0L && usedHoldingIds.add(backupHolding.id)) {
                    backupHolding.id
                } else {
                    0L
                }
                val savedId = holdingDao.upsertHolding(backupHolding.toEntity(resolvedId = preserveId))
                val finalId = if (preserveId > 0L) preserveId else savedId
                if (backupHolding.id > 0L && !holdingIdMap.containsKey(backupHolding.id)) {
                    holdingIdMap[backupHolding.id] = finalId
                }
                restoredHoldings++
            }
            restoredHoldingIdMap = holdingIdMap

            if (payload.transactions.isNotEmpty()) {
                val txEntities = payload.transactions.map { backupTx ->
                    val mappedHoldingId = backupTx.holdingId?.let { oldId ->
                        holdingIdMap[oldId] ?: oldId
                    }
                    backupTx.toEntity(resolvedHoldingId = mappedHoldingId, resolvedId = 0L)
                }
                transactionDao.insertTransactions(txEntities)
                restoredTransactions = txEntities.size
            }

            if (payload.snapshots.isNotEmpty()) {
                val snapEntities = payload.snapshots
                    .filter { it.timestamp > 0L && it.totalValueUsd.isFinite() && it.totalValueUsd >= 0.0 }
                    .map { it.toEntity() }
                if (snapEntities.isNotEmpty()) {
                    snapshotDao.insertSnapshots(snapEntities)
                    restoredSnapshots = snapEntities.size
                }
            }
        }

        val prefs = payload.preferences
        if (prefs != null) {
            val restoredReturnMode = prefs.resolvedReturnCalculationMode()
            prefsRepo.restoreNonSecurityPreferences(
                displayCurrency = SupportedCurrency.fromCode(prefs.displayCurrency),
                isBalanceHidden = prefs.isBalanceHidden,
                refreshInterval = RefreshInterval.fromMinutes(prefs.refreshIntervalMinutes),
                themeMode = ThemeMode.fromName(prefs.themeMode),
                useCompactNumbers = prefs.useCompactNumbers,
                showPnlOnCards = prefs.showPnlOnCards,
                includeRealizedPnlInOverview = prefs.includeRealizedPnlInOverview,
                useMoneyWeightedReturn = restoredReturnMode == ReturnCalculationMode.MWR,
                returnCalculationMode = restoredReturnMode,
                showExtendedHoursPrice = prefs.showExtendedHoursPrice,
                overviewGraphMode = MovementGraphMode.fromName(prefs.overviewGraphMode),
                defaultChartTimeframe = ChartTimeframe.fromName(prefs.defaultChartTimeframe),
                chartTimezoneMode = ChartTimezoneMode.fromName(prefs.chartTimezoneMode),
                ignoreFxChangesInGraph = prefs.ignoreFxChangesInGraph,
                allocationChartMode = AllocationChartMode.fromName(prefs.allocationChartMode),
                customAllocationGroups = prefs.customAllocationGroups.map { it.toDomain(restoredHoldingIdMap) }
            )
        } else {
            prefsRepo.markInitialHistorySeeded()
        }

        isHistorySeededCached = true
        historyCache.clear()

        RestoreResult(
            holdingsCount = restoredHoldings,
            transactionsCount = restoredTransactions,
            snapshotsCount = restoredSnapshots
        )
    }

    private suspend fun recordSnapshotIfNeeded(now: Long, force: Boolean = false) {
        val holdings = holdingDao.getAllHoldingsOnce().map { it.toDomain() }
        if (holdings.isEmpty()) return

        val latest = snapshotDao.getLatestSnapshot()
        if (!force && latest != null && (now - latest.timestamp) < 15 * 60 * 1000L) {
            return
        }

        val quotes = quoteDao.getAllQuotesOnce().associateBy { it.symbol.uppercase(Locale.US) }
        val fxRates = buildMap {
            SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
            fxRateDao.getAllRatesOnce().forEach { put(it.currencyCode.uppercase(Locale.US), it.ratePerUsd) }
            put("USD", 1.0)
        }

        val totalUsd = holdings.sumOf { h ->
            val q = quotes[h.symbol.uppercase(Locale.US)]
            val cur = when {
                h.assetClass == AssetClass.CASH -> h.nativeCurrency
                h.manualPriceOverride != null -> h.nativeCurrency
                q != null -> q.currency
                else -> h.nativeCurrency
            }
            val unitPrice = when {
                h.assetClass == AssetClass.CASH -> 1.0
                h.manualPriceOverride != null -> h.manualPriceOverride
                q != null -> CurrencyFormatter.unitQuotePerEnteredUnit(
                    assetClass = h.assetClass,
                    unitType = h.unitType,
                    marketQuoteNative = q.priceNative,
                    symbol = h.symbol,
                    quoteCurrency = cur
                )
                else -> h.averageCostPerUnit ?: 0.0
            }
            val nativeVal = h.quantity * unitPrice
            CurrencyFormatter.convert(nativeVal, cur, "USD", fxRates)
        }

        if (totalUsd > 0.0) {
            snapshotDao.insertSnapshot(NetWorthSnapshotEntity(timestamp = now, totalValueUsd = totalUsd))
            snapshotDao.pruneOldSnapshots()
        }
    }

    suspend fun getDashboardSnapshot(): PortfolioDashboardData = withContext(Dispatchers.IO) {
        val holdingEntities = holdingDao.getAllHoldingsOnce()
        val quoteEntities = quoteDao.getAllQuotesOnce()
        val fxEntities = fxRateDao.getAllRatesOnce()
        val historicalFxEntities = historicalFxDao?.getAllRatesOnce().orEmpty()
        val snapshots = snapshotDao.getAllSnapshotsOnce()
        val transactionEntities = transactionDao.getAllTransactionsAscending()
        val prefs = prefsRepo.getCurrentPreferences()
        withContext(Dispatchers.Default) {
            buildDashboardData(
                holdingEntities = holdingEntities,
                quoteEntities = quoteEntities,
                fxEntities = fxEntities,
                historicalFxEntities = historicalFxEntities,
                snapshots = snapshots,
                transactionEntities = transactionEntities,
                prefs = prefs
            )
        }
    }

    private fun parseSparkline(csv: String): List<Double> {
        if (csv.isBlank()) return emptyList()
        return sparklineCache.getOrPut(csv) {
            if (sparklineCache.size > 120) sparklineCache.clear()
            csv.split(",").mapNotNull { it.toDoubleOrNull() }
        }
    }

    companion object {
        private const val HISTORY_CACHE_TTL_MS = 120_000L
        private const val INDONESIAN_GOLD_HISTORY_TTL_MS = 300_000L
        private const val HIST_FX_FRANKFURTER_PREFIX = "v7_frankfurter|"

        internal fun validateCashDeduction(
            availableCash: Double,
            requiredAmount: Double,
            currencyCode: String
        ): String? {
            val cur = currencyCode.trim().uppercase(Locale.US)
            if (availableCash <= 1e-8) {
                return "No $cur cash balance available to deduct from."
            }
            if (requiredAmount > availableCash + 1e-8) {
                return "Insufficient $cur cash balance (${CurrencyFormatter.formatAmount(availableCash, cur)} available)."
            }
            return null
        }

        internal fun isCashPurchaseDeduction(tx: AssetTransaction): Boolean =
            tx.assetClass == AssetClass.CASH &&
                tx.type == TransactionType.SELL &&
                (tx.note.startsWith("Deducted for buying ", ignoreCase = true) ||
                    tx.note.startsWith("Moved to buy ", ignoreCase = true))

        internal fun extractMovedTargetSymbol(tx: AssetTransaction): String? {
            if (!isCashPurchaseDeduction(tx)) return null
            val raw = when {
                tx.note.startsWith("Moved to buy ", ignoreCase = true) ->
                    tx.note.substring("Moved to buy ".length)
                tx.note.startsWith("Deducted for buying ", ignoreCase = true) ->
                    tx.note.substring("Deducted for buying ".length)
                else -> ""
            }.trim()
            return raw.takeIf { it.isNotEmpty() }
        }

        internal fun isCashFundedAssetBuy(tx: AssetTransaction): Boolean =
            tx.assetClass != AssetClass.CASH &&
                tx.type == TransactionType.BUY &&
                tx.note.contains("(from CASH-", ignoreCase = true)

        internal fun resolveLinkedTransactionsToDelete(
            target: TransactionEntity,
            allTransactions: List<TransactionEntity>
        ): List<TransactionEntity> {
            val linkGroup = target.linkGroupId?.trim()?.takeIf { it.isNotEmpty() }
            if (linkGroup != null) {
                val linked = allTransactions.filter { it.linkGroupId?.trim() == linkGroup }
                if (linked.isNotEmpty()) return linked
            }
            val ts = target.timestampMillis
            val targetCur = target.nativeCurrency.trim().uppercase(Locale.US)
            val targetCounter = target.counterCurrency?.trim()?.uppercase(Locale.US)
            val targetDomain = target.toDomain()
            val legacyMatches = allTransactions.filter { other ->
                if (other.id == target.id || other.timestampMillis != ts) return@filter false
                val otherDomain = other.toDomain()
                when {
                    target.assetClass == AssetClass.CASH.name &&
                        other.assetClass == AssetClass.CASH.name &&
                        !targetCounter.isNullOrBlank() &&
                        other.type != target.type &&
                        other.nativeCurrency.trim().uppercase(Locale.US) == targetCounter &&
                        other.counterCurrency?.trim()?.uppercase(Locale.US) == targetCur &&
                        (target.note.startsWith("Converted", ignoreCase = true) ||
                            other.note.startsWith("Converted", ignoreCase = true)) -> true
                    isCashPurchaseDeduction(targetDomain) &&
                        other.assetClass != AssetClass.CASH.name &&
                        other.type == TransactionType.BUY.name &&
                        other.symbol.equals(extractMovedTargetSymbol(targetDomain), ignoreCase = true) &&
                        isCashFundedAssetBuy(otherDomain) -> true
                    isCashFundedAssetBuy(targetDomain) &&
                        isCashPurchaseDeduction(otherDomain) &&
                        extractMovedTargetSymbol(otherDomain).equals(target.symbol, ignoreCase = true) -> true
                    else -> false
                }
            }
            return (listOf(target) + legacyMatches).distinctBy { it.id }
        }

        internal data class DeletedHoldingTxPlan(
            val idsToDelete: List<Long>,
            val rowsToUpdate: List<TransactionEntity>
        )

        internal fun planTransactionsForDeletedHolding(
            holdingTxs: List<TransactionEntity>
        ): DeletedHoldingTxPlan {
            if (holdingTxs.isEmpty()) return DeletedHoldingTxPlan(emptyList(), emptyList())
            val sellTxs = holdingTxs.filter { it.type == TransactionType.SELL.name }
            if (sellTxs.isEmpty()) {
                return DeletedHoldingTxPlan(
                    idsToDelete = holdingTxs.map { it.id },
                    rowsToUpdate = emptyList()
                )
            }
            val buyTxsDesc = holdingTxs
                .filter { it.type == TransactionType.BUY.name }
                .sortedWith(compareByDescending<TransactionEntity> { it.timestampMillis }.thenByDescending { it.id })
            val totalSellQty = sellTxs.sumOf { it.quantity.coerceAtLeast(0.0) }
            val totalBuyQty = buyTxsDesc.sumOf { it.quantity.coerceAtLeast(0.0) }
            var excessToTrim = (totalBuyQty - totalSellQty).coerceAtLeast(0.0)
            if (excessToTrim <= 1e-8) {
                return DeletedHoldingTxPlan(emptyList(), emptyList())
            }
            val idsToDelete = mutableListOf<Long>()
            val rowsToUpdate = mutableListOf<TransactionEntity>()
            for (buy in buyTxsDesc) {
                if (excessToTrim <= 1e-8) break
                val qty = buy.quantity.coerceAtLeast(0.0)
                if (qty <= excessToTrim + 1e-8) {
                    idsToDelete.add(buy.id)
                    excessToTrim = (excessToTrim - qty).coerceAtLeast(0.0)
                } else {
                    val keepQty = (qty - excessToTrim).coerceAtLeast(0.0)
                    val keepRatio = if (qty > 0.0) (keepQty / qty).coerceIn(0.0, 1.0) else 0.0
                    val keepTotalNative = if (buy.totalAmountNative > 0.0) {
                        buy.totalAmountNative * keepRatio
                    } else {
                        keepQty * buy.unitPriceNative
                    }
                    val keepCounterAmt = buy.counterAmount?.let { it * keepRatio }
                    rowsToUpdate.add(
                        buy.copy(
                            quantity = keepQty,
                            totalAmountNative = keepTotalNative,
                            counterAmount = keepCounterAmt
                        )
                    )
                    excessToTrim = 0.0
                }
            }
            return DeletedHoldingTxPlan(idsToDelete = idsToDelete, rowsToUpdate = rowsToUpdate)
        }

        internal fun computeProportionalTwrBreakdown(
            headlineTwrPct: Double?,
            totalPnl: Double?,
            assetPnl: Double?,
            fxPnl: Double?
        ): Pair<Double?, Double?> {
            if (headlineTwrPct == null || totalPnl == null || assetPnl == null || fxPnl == null ||
                !headlineTwrPct.isFinite() || !totalPnl.isFinite()
            ) {
                return null to null
            }
            if (abs(totalPnl) <= 1e-6) {
                return if (abs(headlineTwrPct) <= 1e-6) (0.0 to 0.0) else (null to null)
            }
            val candidateAssetPct = headlineTwrPct * (assetPnl / totalPnl)
            val candidateFxPct = headlineTwrPct * (fxPnl / totalPnl)
            val maxSanePct = maxOf(1000.0, abs(headlineTwrPct) * 25.0)
            return if (candidateAssetPct.isFinite() &&
                candidateFxPct.isFinite() &&
                abs(candidateAssetPct) <= maxSanePct &&
                abs(candidateFxPct) <= maxSanePct
            ) {
                candidateAssetPct to candidateFxPct
            } else {
                null to null
            }
        }

        internal fun computeHistorySummary(
            entities: List<TransactionEntity>,
            fxRates: Map<String, Double>,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            displayCode: String,
            holdingIdBySymbol: Map<String, Long> = emptyMap()
        ): PortfolioHistorySummary {
            val ascEntities = entities.sortedWith(compareBy<TransactionEntity> { it.timestampMillis }.thenBy { it.id })
            val openQtyByKey = HashMap<String, Double>()
            val openCostDisplayByKey = HashMap<String, Double>()
            val openCostNativeByKey = HashMap<String, Double>()
            val settledCashProceedsCostByCur = HashMap<String, Double>()
            val settledCashCostByTxId = HashMap<Long, Double>()
            val sameCurExternalCashQtyByCur = HashMap<String, Double>()
            val recycledCashQtyByCur = HashMap<String, Double>()
            val foreignCashFundedQtyByCur = HashMap<String, Double>()
            val buyTrackedKeys = HashSet<String>()
            val displayItemById = HashMap<Long, TransactionDisplayItem>(entities.size)

            var totalInvested = 0.0
            var totalProceeds = 0.0
            var totalRealized = 0.0
            var totalRealizedAsset = 0.0
            var totalRealizedFx = 0.0
            var totalRealizedCostBasis = 0.0
            var externalInvestedCapital = 0.0
            var hasForeignRealized = false
            var buyCount = 0
            var sellCount = 0
            var movedCount = 0

            for (entity in ascEntities) {
                val rawTx = entity.toDomain()
                val tx = if (rawTx.assetClass != AssetClass.CASH && rawTx.totalAmountNative <= 0.0 && rawTx.quantity > 0.0 && rawTx.unitPriceNative > 0.0) {
                    rawTx.copy(totalAmountNative = rawTx.quantity * rawTx.unitPriceNative)
                } else {
                    rawTx
                }
                val curUpper = tx.nativeCurrency.uppercase(Locale.US)
                val isSameCur = curUpper.equals(displayCode, ignoreCase = true)
                val key = if (tx.assetClass == AssetClass.CASH) {
                    "CASH:$curUpper"
                } else {
                    val resolvedId = tx.holdingId ?: holdingIdBySymbol[tx.symbol.trim().uppercase(Locale.US)]
                    resolvedId?.takeIf { it > 0L }?.let { "H:$it" } ?: "A:${tx.symbol.uppercase(Locale.US)}"
                }

                val totalDisplay = convertTransactionAmountToDisplay(
                    tx = tx,
                    displayCurrencyCode = displayCode,
                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                    fallbackRatesPerUsd = fxRates
                )

                var realizedDisplay: Double? = null
                when (tx.type) {
                    TransactionType.BUY -> {
                        buyCount++
                        buyTrackedKeys.add(key)
                        val curQty = openQtyByKey[key] ?: 0.0
                        val curCost = openCostDisplayByKey[key] ?: 0.0
                        val curCostNative = openCostNativeByKey[key] ?: 0.0
                        openQtyByKey[key] = curQty + tx.quantity
                        if (tx.assetClass != AssetClass.CASH) {
                            val lotCostNative = if (tx.totalAmountNative > 0.0) tx.totalAmountNative else (tx.quantity * tx.unitPriceNative)
                            if (tx.unitPriceNative > 0.0 || tx.totalAmountNative > 0.0) {
                                openCostDisplayByKey[key] = curCost + totalDisplay
                                openCostNativeByKey[key] = curCostNative + lotCostNative
                            }
                            totalInvested += totalDisplay
                            if (!isCashFundedAssetBuy(tx)) {
                                externalInvestedCapital += totalDisplay
                            } else if (lotCostNative > 0.0) {
                                if (isSameCur) {
                                    val extAvail = sameCurExternalCashQtyByCur[curUpper] ?: 0.0
                                    val usedExt = lotCostNative.coerceAtMost(extAvail)
                                    sameCurExternalCashQtyByCur[curUpper] = (extAvail - usedExt).coerceAtLeast(0.0)
                                    val remAfterExt = (lotCostNative - usedExt).coerceAtLeast(0.0)
                                    val recAvail = recycledCashQtyByCur[curUpper] ?: 0.0
                                    val usedRec = remAfterExt.coerceAtMost(recAvail)
                                    recycledCashQtyByCur[curUpper] = (recAvail - usedRec).coerceAtLeast(0.0)
                                    val uncovered = (remAfterExt - usedRec).coerceAtLeast(0.0)
                                    val externalShare = ((usedExt + uncovered) / lotCostNative).coerceIn(0.0, 1.0)
                                    externalInvestedCapital += totalDisplay * externalShare
                                } else {
                                    val foreignAvail = foreignCashFundedQtyByCur[curUpper] ?: 0.0
                                    val usedForeign = lotCostNative.coerceAtMost(foreignAvail)
                                    foreignCashFundedQtyByCur[curUpper] = (foreignAvail - usedForeign).coerceAtLeast(0.0)
                                    val remAfterForeign = (lotCostNative - usedForeign).coerceAtLeast(0.0)
                                    val recAvail = recycledCashQtyByCur[curUpper] ?: 0.0
                                    val usedRec = remAfterForeign.coerceAtMost(recAvail)
                                    recycledCashQtyByCur[curUpper] = (recAvail - usedRec).coerceAtLeast(0.0)
                                    val uncovered = (remAfterForeign - usedRec).coerceAtLeast(0.0)
                                    if (uncovered > 1e-8) {
                                        val uncoveredShare = (uncovered / lotCostNative).coerceIn(0.0, 1.0)
                                        externalInvestedCapital += totalDisplay * uncoveredShare
                                    }
                                }
                            }
                        } else if (!isSameCur) {
                            openCostDisplayByKey[key] = curCost + totalDisplay
                            externalInvestedCapital += totalDisplay
                            foreignCashFundedQtyByCur[curUpper] = (foreignCashFundedQtyByCur[curUpper] ?: 0.0) + tx.quantity
                        } else {
                            sameCurExternalCashQtyByCur[curUpper] = (sameCurExternalCashQtyByCur[curUpper] ?: 0.0) + tx.quantity
                        }
                    }
                    TransactionType.SELL -> {
                        val isCashMove = isCashPurchaseDeduction(tx)
                        if (isCashMove) {
                            movedCount++
                        } else {
                            sellCount++
                        }
                        val curQty = openQtyByKey[key] ?: 0.0
                        val curCost = openCostDisplayByKey[key] ?: 0.0
                        val curCostNative = openCostNativeByKey[key] ?: 0.0
                        if (tx.assetClass != AssetClass.CASH) {
                            val soldQty = if (curQty > 1e-8) tx.quantity.coerceAtMost(curQty) else tx.quantity
                            val fraction = if (curQty > 1e-8) (soldQty / curQty).coerceIn(0.0, 1.0) else 0.0
                            val costSoldDisplay = if (curQty > 1e-8 && curCost > 0.0) curCost * fraction else null
                            val proceedsNative = if (tx.totalAmountNative > 0.0) tx.totalAmountNative else (soldQty * tx.unitPriceNative)
                            val sellFx = if (isSameCur) {
                                1.0
                            } else if (proceedsNative > 1e-8 && totalDisplay > 0.0) {
                                totalDisplay / proceedsNative
                            } else {
                                convertAtTimestamp(
                                    amount = 1.0,
                                    fromCurrency = tx.nativeCurrency,
                                    toCurrency = displayCode,
                                    timestampSec = tx.timestampMillis / 1000L,
                                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                    fallbackRatesPerUsd = fxRates
                                )
                            }

                            val realizedNative = tx.realizedPnlNative ?: if (curQty > 1e-8 && curCostNative > 0.0) {
                                proceedsNative - (curCostNative * fraction)
                            } else null

                            val isCarriedToForeignCash = !isSameCur && tx.depositedToCash
                            realizedDisplay = if (isSameCur && tx.realizedPnlNative != null) {
                                tx.realizedPnlNative
                            } else if (isCarriedToForeignCash && realizedNative != null && costSoldDisplay != null) {
                                // Selling a foreign asset into same-currency cash keeps FX unrealized until converted back to display currency
                                realizedNative * sellFx
                            } else if (isCarriedToForeignCash && tx.realizedPnlNative != null) {
                                tx.realizedPnlNative * sellFx
                            } else if (costSoldDisplay != null) {
                                totalDisplay - costSoldDisplay
                            } else {
                                tx.realizedPnlNative?.let { pnl ->
                                    convertAtTimestamp(
                                        amount = pnl,
                                        fromCurrency = tx.nativeCurrency,
                                        toCurrency = displayCode,
                                        timestampSec = tx.timestampMillis / 1000L,
                                        historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                        fallbackRatesPerUsd = fxRates
                                    )
                                }
                            }

                            var carriedCashCostDisplay = totalDisplay
                            if (realizedDisplay != null) {
                                val effectiveCostSold = costSoldDisplay ?: (totalDisplay - realizedDisplay).coerceAtLeast(0.0)
                                totalRealizedCostBasis += effectiveCostSold
                                if (isSameCur) {
                                    totalRealizedAsset += realizedDisplay
                                } else if (isCarriedToForeignCash) {
                                    val assetReal = (realizedNative ?: 0.0) * sellFx
                                    totalRealizedAsset += assetReal
                                    if (costSoldDisplay != null && realizedNative != null) {
                                        carriedCashCostDisplay = (costSoldDisplay + assetReal).coerceAtLeast(0.0)
                                    }
                                } else {
                                    hasForeignRealized = true
                                    val assetReal = (realizedNative ?: 0.0) * sellFx
                                    totalRealizedAsset += assetReal
                                    totalRealizedFx += (realizedDisplay - assetReal)
                                }
                            }

                            if (curQty > 1e-8) {
                                val remQty = (curQty - soldQty).coerceAtLeast(0.0)
                                openCostDisplayByKey[key] = if (remQty <= 1e-8) 0.0 else (curCost * (1.0 - fraction)).coerceAtLeast(0.0)
                                openCostNativeByKey[key] = if (remQty <= 1e-8) 0.0 else (curCostNative * (1.0 - fraction)).coerceAtLeast(0.0)
                                openQtyByKey[key] = if (remQty <= 1e-8) 0.0 else remQty
                            }

                            if (tx.depositedToCash && tx.totalAmountNative > 0.0) {
                                recycledCashQtyByCur[curUpper] = (recycledCashQtyByCur[curUpper] ?: 0.0) + tx.totalAmountNative
                                if (!isSameCur) {
                                    settledCashCostByTxId[tx.id] = carriedCashCostDisplay
                                    val cashKey = "CASH:$curUpper"
                                    openQtyByKey[cashKey] = (openQtyByKey[cashKey] ?: 0.0) + tx.totalAmountNative
                                    openCostDisplayByKey[cashKey] = (openCostDisplayByKey[cashKey] ?: 0.0) + carriedCashCostDisplay
                                    settledCashProceedsCostByCur[curUpper] = (settledCashProceedsCostByCur[curUpper] ?: 0.0) + carriedCashCostDisplay
                                }
                            }

                            totalProceeds += totalDisplay
                            totalRealized += (realizedDisplay ?: 0.0)
                        } else if (!isSameCur) {
                            if (curQty > 1e-8 && curCost > 0.0) {
                                val soldQty = tx.quantity.coerceAtMost(curQty)
                                val fraction = (soldQty / curQty).coerceIn(0.0, 1.0)
                                val costSoldDisplay = curCost * fraction
                                val curSettledCost = settledCashProceedsCostByCur[curUpper] ?: 0.0
                                val settledSoldCost = curSettledCost * fraction
                                val externalSoldCost = (costSoldDisplay - settledSoldCost).coerceAtLeast(0.0)
                                // Deducting foreign cash to buy a same-currency asset is an internal transfer, not a realized FX event
                                if (!isCashMove) {
                                    val proceedsDisplay = if (tx.counterCurrency.equals(displayCode, ignoreCase = true) && tx.counterAmount != null && tx.counterAmount > 0.0) {
                                        tx.counterAmount * (soldQty / tx.quantity.coerceAtLeast(1e-8))
                                    } else {
                                        convertAtTimestamp(
                                            amount = soldQty,
                                            fromCurrency = tx.nativeCurrency,
                                            toCurrency = displayCode,
                                            timestampSec = tx.timestampMillis / 1000L,
                                            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                            fallbackRatesPerUsd = fxRates
                                        )
                                    }
                                    realizedDisplay = proceedsDisplay - costSoldDisplay
                                    totalRealized += realizedDisplay
                                    totalRealizedFx += realizedDisplay
                                    totalRealizedCostBasis += externalSoldCost
                                    hasForeignRealized = true
                                    foreignCashFundedQtyByCur[curUpper] = ((foreignCashFundedQtyByCur[curUpper] ?: 0.0) * (1.0 - fraction)).coerceAtLeast(0.0)
                                    recycledCashQtyByCur[curUpper] = ((recycledCashQtyByCur[curUpper] ?: 0.0) * (1.0 - fraction)).coerceAtLeast(0.0)
                                }
                                val remQty = (curQty - soldQty).coerceAtLeast(0.0)
                                settledCashProceedsCostByCur[curUpper] = if (remQty <= 1e-8) 0.0 else (curSettledCost - settledSoldCost).coerceAtLeast(0.0)
                                openCostDisplayByKey[key] = if (remQty <= 1e-8) 0.0 else (curCost * (1.0 - fraction)).coerceAtLeast(0.0)
                                openQtyByKey[key] = if (remQty <= 1e-8) 0.0 else remQty
                            }
                        } else if (!isCashMove && curQty > 1e-8) {
                            val soldQty = tx.quantity.coerceAtMost(curQty)
                            val fraction = (soldQty / curQty).coerceIn(0.0, 1.0)
                            sameCurExternalCashQtyByCur[curUpper] = ((sameCurExternalCashQtyByCur[curUpper] ?: 0.0) * (1.0 - fraction)).coerceAtLeast(0.0)
                            recycledCashQtyByCur[curUpper] = ((recycledCashQtyByCur[curUpper] ?: 0.0) * (1.0 - fraction)).coerceAtLeast(0.0)
                            val remQty = (curQty - soldQty).coerceAtLeast(0.0)
                            openQtyByKey[key] = if (remQty <= 1e-8) 0.0 else remQty
                        }
                    }
                }

                displayItemById[tx.id] = TransactionDisplayItem(
                    transaction = tx,
                    totalAmountDisplay = totalDisplay,
                    realizedPnlDisplay = realizedDisplay
                )
            }

            val items = entities.mapNotNull { entity -> displayItemById[entity.id] }
            val activeSettledByCur = settledCashProceedsCostByCur.filterValues { it > 1e-8 }
            return PortfolioHistorySummary(
                items = items,
                totalInvestedDisplay = totalInvested,
                totalProceedsDisplay = totalProceeds,
                totalRealizedPnlDisplay = totalRealized,
                buyCount = buyCount,
                sellCount = sellCount,
                movedCount = movedCount,
                totalRealizedAssetPnlDisplay = totalRealizedAsset,
                totalRealizedFxPnlDisplay = totalRealizedFx,
                totalRealizedCostBasisDisplay = totalRealizedCostBasis,
                externalInvestedCapitalDisplay = externalInvestedCapital,
                settledCashOpenCostDisplay = activeSettledByCur.values.sum(),
                settledCashOpenCostByCurrency = activeSettledByCur,
                settledCashCostByTxId = settledCashCostByTxId,
                buyTrackedKeys = buyTrackedKeys,
                hasForeignRealized = hasForeignRealized
            )
        }

        private fun computeUntrackedOpenCostBasis(
            costTrackedItems: List<ValuedHolding>,
            historySummary: PortfolioHistorySummary
        ): Double {
            var untracked = 0.0
            for (item in costTrackedItems) {
                val openCost = (item.totalValueDisplay - (item.unrealizedGainDisplay ?: 0.0)).coerceAtLeast(0.0)
                if (openCost <= 0.0) continue
                if (item.holding.assetClass == AssetClass.CASH) {
                    val cur = item.holding.nativeCurrency.uppercase(Locale.US)
                    val cashKey = "CASH:$cur"
                    if (cashKey !in historySummary.buyTrackedKeys) {
                        val settled = historySummary.settledCashOpenCostByCurrency[cur] ?: 0.0
                        untracked += (openCost - settled).coerceAtLeast(0.0)
                    }
                } else {
                    val hKey = "H:${item.holding.id}"
                    val symKey = "A:${item.holding.symbol.uppercase(Locale.US)}"
                    if (hKey !in historySummary.buyTrackedKeys && symKey !in historySummary.buyTrackedKeys) {
                        untracked += openCost
                    }
                }
            }
            return untracked
        }

        internal fun parseHistoricalFxMap(
            entities: List<HistoricalFxEntity>,
            cache: MutableMap<String, List<HistoricalPoint>>? = null
        ): Map<String, List<HistoricalPoint>> {
            if (entities.isEmpty()) return emptyMap()
            return buildMap {
                entities.forEach { entity ->
                    val cur = entity.currencyCode.uppercase(Locale.US)
                    val validPrefix = if (entity.pointsCsv.startsWith(HIST_FX_FRANKFURTER_PREFIX)) {
                        HIST_FX_FRANKFURTER_PREFIX
                    } else {
                        null
                    } ?: return@forEach
                    val parsed = if (cache != null) {
                        cache.getOrPut(entity.pointsCsv) {
                            if (cache.size > 64) cache.clear()
                            val rawCsv = entity.pointsCsv.removePrefix(validPrefix)
                            rawCsv.split(",").mapNotNull { token ->
                                val sep = token.indexOf(':')
                                if (sep <= 0) return@mapNotNull null
                                val ts = token.substring(0, sep).toLongOrNull() ?: return@mapNotNull null
                                val rate = token.substring(sep + 1).toDoubleOrNull()?.takeIf { it > 0.0 } ?: return@mapNotNull null
                                HistoricalPoint(timestampSec = ts, value = rate)
                            }.sortedBy { it.timestampSec }
                        }
                    } else {
                        val rawCsv = entity.pointsCsv.removePrefix(validPrefix)
                        rawCsv.split(",").mapNotNull { token ->
                            val sep = token.indexOf(':')
                            if (sep <= 0) return@mapNotNull null
                            val ts = token.substring(0, sep).toLongOrNull() ?: return@mapNotNull null
                            val rate = token.substring(sep + 1).toDoubleOrNull()?.takeIf { it > 0.0 } ?: return@mapNotNull null
                            HistoricalPoint(timestampSec = ts, value = rate)
                        }.sortedBy { it.timestampSec }
                    }
                    if (parsed.isNotEmpty()) {
                        val normalized = if (isHistoricalFxLikelyInverted(cur, parsed.last().value)) {
                            parsed.map { pt -> pt.copy(value = 1.0 / pt.value) }
                        } else {
                            parsed
                        }
                        put(cur, normalized)
                    }
                }
            }
        }

        internal fun buildDashboardData(
            holdingEntities: List<HoldingEntity>,
            quoteEntities: List<CachedQuoteEntity>,
            fxEntities: List<FxRateEntity>,
            historicalFxEntities: List<HistoricalFxEntity> = emptyList(),
            snapshots: List<NetWorthSnapshotEntity> = emptyList(),
            transactionEntities: List<TransactionEntity>,
            prefs: UserPreferences = UserPreferences(),
            nowMillis: Long = System.currentTimeMillis(),
            parseSparklineFn: (String) -> List<Double> = { csv ->
                if (csv.isBlank()) emptyList() else csv.split(",").mapNotNull { it.toDoubleOrNull() }
            },
            historicalFxRatesPerUsdOverride: Map<String, List<HistoricalPoint>>? = null
        ): PortfolioDashboardData {
            val now = nowMillis
            val displayCurrency = prefs.displayCurrency
            val quotesMap = quoteEntities.associateBy { it.symbol.uppercase(Locale.US) }
            val txsByHoldingId = transactionEntities.filter { it.holdingId != null }.groupBy { it.holdingId!! }
            val historicalFxRatesPerUsd = historicalFxRatesPerUsdOverride ?: parseHistoricalFxMap(historicalFxEntities)

            val settledCashProceedsByCurrency = transactionEntities
                .filter {
                    it.type == TransactionType.SELL.name &&
                        it.assetClass != AssetClass.CASH.name &&
                        it.depositedToCash &&
                        it.totalAmountNative > 0.0
                }
                .groupBy { it.nativeCurrency.uppercase(Locale.US) }

            val ratesPerUsd = buildMap {
                SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
                fxEntities.forEach { entity ->
                    if (entity.ratePerUsd > 0.0) {
                        put(entity.currencyCode.uppercase(Locale.US), entity.ratePerUsd)
                    }
                }
                put("USD", 1.0)
            }

            val uniqueHoldingIdBySymbol = holdingEntities
                .filter { it.assetClass != AssetClass.CASH.name && it.id > 0L }
                .groupBy { it.symbol.trim().uppercase(Locale.US) }
                .mapNotNull { (sym, list) -> if (list.size == 1) sym to list.first().id else null }
                .toMap()
            val historySummary = computeHistorySummary(
                entities = transactionEntities,
                fxRates = ratesPerUsd,
                historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                displayCode = displayCurrency.code,
                holdingIdBySymbol = uniqueHoldingIdBySymbol
            )

            val holdings = holdingEntities.map { it.toDomain() }
            val latestFxAt = fxEntities.maxOfOrNull { it.fetchedAt }
            val rawValued = holdings.map { holding ->
                val cachedQuote = quotesMap[holding.symbol.uppercase(Locale.US)]
                val holdingTxs = if (holding.assetClass == AssetClass.CASH) {
                    val own = txsByHoldingId[holding.id].orEmpty() +
                        transactionEntities.filter { it.holdingId == null && it.symbol.equals(holding.symbol, ignoreCase = true) }
                    val isForeignCash = !holding.nativeCurrency.equals(displayCurrency.code, ignoreCase = true)
                    val settled = settledCashProceedsByCurrency[holding.nativeCurrency.uppercase(Locale.US)].orEmpty()
                        .map { sellTx ->
                            val carriedCost = if (isForeignCash) historySummary.settledCashCostByTxId[sellTx.id] else null
                            TransactionEntity(
                                id = sellTx.id,
                                holdingId = holding.id,
                                symbol = holding.symbol,
                                assetName = holding.name,
                                assetClass = AssetClass.CASH.name,
                                type = TransactionType.BUY.name,
                                quantity = sellTx.totalAmountNative,
                                unitType = UnitType.CURRENCY_UNIT.name,
                                unitPriceNative = 1.0,
                                totalAmountNative = sellTx.totalAmountNative,
                                nativeCurrency = holding.nativeCurrency,
                                realizedPnlNative = null,
                                depositedToCash = false,
                                counterCurrency = if (carriedCost != null && carriedCost > 0.0) displayCurrency.code else null,
                                counterAmount = carriedCost?.takeIf { it > 0.0 },
                                timestampMillis = sellTx.timestampMillis,
                                note = "Sale proceeds"
                            )
                        }
                    own + settled
                } else {
                    txsByHoldingId[holding.id].orEmpty() +
                        transactionEntities.filter { it.holdingId == null && it.symbol.equals(holding.symbol, ignoreCase = true) }
                }

                val evaluated = evaluateValuedHolding(
                    holding = holding,
                    cachedQuote = cachedQuote,
                    latestFxAt = latestFxAt,
                    displayCurrency = displayCurrency,
                    showExtendedHoursPrice = prefs.showExtendedHoursPrice,
                    ratesPerUsd = ratesPerUsd,
                    nowMillis = now,
                    sparkline = cachedQuote?.let { parseSparklineFn(it.sparklineCsv) }.orEmpty(),
                    holdingTransactions = holdingTxs,
                    historicalFxRatesPerUsd = historicalFxRatesPerUsd
                )

                val returnMode = prefs.effectiveReturnCalculationMode
                val displayReturnPct = when (returnMode) {
                    ReturnCalculationMode.MWR -> if (evaluated.holding.assetClass != AssetClass.CASH) {
                        calculateHoldingMwrPercent(
                            holding = evaluated.holding,
                            holdingTransactions = holdingTxs,
                            currentUnitQuoteNative = evaluated.unitQuoteNative,
                            fallbackSimplePercent = evaluated.unrealizedGainPercent,
                            displayCurrency = displayCurrency,
                            ratesPerUsd = ratesPerUsd,
                            historicalFxRatesPerUsd = historicalFxRatesPerUsd
                        )
                    } else {
                        evaluated.unrealizedGainPercent
                    }
                    ReturnCalculationMode.TWR -> calculateHoldingTwrPercent(
                        holding = evaluated.holding,
                        holdingTransactions = holdingTxs,
                        currentUnitQuoteNative = evaluated.unitQuoteNative,
                        fallbackSimplePercent = evaluated.unrealizedGainPercent,
                        displayCurrency = displayCurrency,
                        ratesPerUsd = ratesPerUsd,
                        historicalFxRatesPerUsd = historicalFxRatesPerUsd
                    )
                    ReturnCalculationMode.COST -> evaluated.unrealizedGainPercent
                }
                evaluated.copy(unrealizedGainPercent = displayReturnPct)
            }

            val totalDisplay = rawValued.sumOf { it.totalValueDisplay }
            val valuedWithWeights = rawValued.map { item ->
                val weight = if (totalDisplay > 0.0) (item.totalValueDisplay / totalDisplay) * 100.0 else 0.0
                item.copy(portfolioWeightPercent = weight)
            }

            val totalDayChangeDisplay = valuedWithWeights.sumOf { it.dayChangeDisplay }
            val prevTotalDisplay = totalDisplay - totalDayChangeDisplay
            val totalDayChangePct = if (prevTotalDisplay > 0.0) {
                (totalDayChangeDisplay / prevTotalDisplay) * 100.0
            } else 0.0

            val costTrackedItems = valuedWithWeights.filter { it.unrealizedGainDisplay != null }
            val totalOpenUnrealizedGain = if (costTrackedItems.isNotEmpty()) {
                costTrackedItems.sumOf { it.unrealizedGainDisplay ?: 0.0 }
            } else null

            val totalOpenCostBasisOfTracked = costTrackedItems.sumOf {
                (it.totalValueDisplay - (it.unrealizedGainDisplay ?: 0.0)).coerceAtLeast(0.0)
            }

            val simpleTotalPct = if (totalOpenUnrealizedGain != null && totalOpenCostBasisOfTracked > 0.0) {
                (totalOpenUnrealizedGain / totalOpenCostBasisOfTracked) * 100.0
            } else null

            val returnMode = prefs.effectiveReturnCalculationMode
            val domainTransactions = transactionEntities.map { it.toDomain() }
            val totalCurrentPct = when (returnMode) {
                ReturnCalculationMode.MWR -> calculatePortfolioMwrPercent(
                    valuedHoldings = valuedWithWeights,
                    transactions = domainTransactions,
                    ratesPerUsd = ratesPerUsd,
                    displayCurrency = displayCurrency,
                    fallbackSimplePercent = simpleTotalPct,
                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                    historySummary = historySummary
                )
                ReturnCalculationMode.TWR -> if (costTrackedItems.isEmpty()) {
                    null
                } else {
                    calculatePortfolioTwrPercent(
                        valuedHoldings = valuedWithWeights,
                        transactions = domainTransactions,
                        ratesPerUsd = ratesPerUsd,
                        displayCurrency = displayCurrency,
                        fallbackSimplePercent = simpleTotalPct,
                        nowMillis = now,
                        historicalFxRatesPerUsd = historicalFxRatesPerUsd
                    )
                }
                ReturnCalculationMode.COST -> simpleTotalPct
            }

            val slices = AssetClass.entries.mapNotNull { assetClass ->
                val sum = valuedWithWeights
                    .filter { it.holding.assetClass == assetClass }
                    .sumOf { it.totalValueDisplay }
                if (sum > 0.0) {
                    AllocationSlice(
                        assetClass = assetClass,
                        valueDisplay = sum,
                        percentage = if (totalDisplay > 0.0) (sum / totalDisplay) * 100.0 else 0.0
                    )
                } else null
            }

            val customSummary = computeCustomAllocationSummary(
                valuedHoldings = valuedWithWeights,
                groups = prefs.customAllocationGroups
            )

            val fxEntityMap = fxEntities.associateBy { it.currencyCode.uppercase(Locale.US) }
            val fxList = SupportedCurrency.entries
                .filter { it != displayCurrency }
                .map { currency ->
                    val rateInBase = CurrencyFormatter.convert(
                        amount = 1.0,
                        fromCurrency = currency.code,
                        toCurrency = displayCurrency.code,
                        ratesPerUsd = ratesPerUsd
                    )
                    val entity = fxEntityMap[currency.code]
                    FxRateDisplay(
                        currencyCode = currency.code,
                        currencyName = currency.displayName,
                        rateInBaseCurrency = rateInBase,
                        fetchedAt = entity?.fetchedAt ?: 0L,
                        source = entity?.source ?: "Reference fallback"
                    )
                }

            val usdToDisplay = CurrencyFormatter.convert(
                amount = 1.0,
                fromCurrency = "USD",
                toCurrency = displayCurrency.code,
                ratesPerUsd = ratesPerUsd
            )

            val trendDisplay = snapshots.takeLast(24).map { snap ->
                CurrencyFormatter.convert(
                    amount = snap.totalValueUsd,
                    fromCurrency = "USD",
                    toCurrency = displayCurrency.code,
                    ratesPerUsd = ratesPerUsd
                )
            }.let { points ->
                if (totalDisplay > 0.0 && (points.isEmpty() || kotlin.math.abs((points.lastOrNull() ?: 0.0) - totalDisplay) > 0.01)) {
                    (points + totalDisplay).takeLast(24)
                } else {
                    points
                }
            }

            val latestSync = listOfNotNull(
                fxEntities.maxOfOrNull { it.fetchedAt },
                quoteEntities.maxOfOrNull { it.fetchedAt }
            ).maxOrNull()

            val latestFxSource = fxEntities.firstOrNull { it.source.isNotBlank() }?.source
            val fxSource = latestFxSource ?: "Cached reference"
            val hasStale = valuedWithWeights.any {
                it.holding.assetClass != AssetClass.CASH &&
                    it.quoteStatus == QuoteStatus.CACHED &&
                    it.holding.manualPriceOverride == null
            }

            val hasForeignCostTracked = costTrackedItems.any {
                !it.holding.nativeCurrency.equals(displayCurrency.code, ignoreCase = true)
            }
            val showFxAttribution = hasForeignCostTracked
            val totalFxGain = if (showFxAttribution) {
                costTrackedItems.sumOf { it.unrealizedFxGainDisplay ?: 0.0 }
            } else null
            val totalAssetGain = if (showFxAttribution) {
                costTrackedItems.sumOf { it.unrealizedAssetGainDisplay ?: 0.0 }
            } else null
            val totalFxGainPct: Double?
            val totalAssetGainPct: Double?
            if (showFxAttribution && totalFxGain != null && totalAssetGain != null) {
                if (returnMode == ReturnCalculationMode.TWR) {
                    val (assetPct, fxPct) = computeProportionalTwrBreakdown(
                        headlineTwrPct = totalCurrentPct,
                        totalPnl = totalOpenUnrealizedGain,
                        assetPnl = totalAssetGain,
                        fxPnl = totalFxGain
                    )
                    totalAssetGainPct = assetPct
                    totalFxGainPct = fxPct
                } else {
                    totalFxGainPct = if (totalOpenCostBasisOfTracked > 0.0) (totalFxGain / totalOpenCostBasisOfTracked) * 100.0 else null
                    totalAssetGainPct = if (totalOpenCostBasisOfTracked > 0.0) (totalAssetGain / totalOpenCostBasisOfTracked) * 100.0 else null
                }
            } else {
                totalFxGainPct = null
                totalAssetGainPct = null
            }

            return PortfolioDashboardData(
                displayCurrency = displayCurrency,
                isBalanceHidden = prefs.isBalanceHidden,
                refreshInterval = prefs.refreshInterval,
                themeMode = prefs.themeMode,
                useCompactNumbers = prefs.useCompactNumbers,
                showPnlOnCards = prefs.showPnlOnCards,
                includeRealizedPnlInOverview = prefs.includeRealizedPnlInOverview,
                returnCalculationMode = returnMode,
                useMoneyWeightedReturn = returnMode == ReturnCalculationMode.MWR,
                showExtendedHoursPrice = prefs.showExtendedHoursPrice,
                overviewGraphMode = prefs.overviewGraphMode,
                defaultChartTimeframe = prefs.defaultChartTimeframe,
                chartTimezoneMode = prefs.chartTimezoneMode,
                ignoreFxChangesInGraph = prefs.ignoreFxChangesInGraph,
                appLockEnabled = prefs.appLockEnabled,
                biometricUnlockEnabled = prefs.biometricUnlockEnabled,
                totalValueDisplay = totalDisplay,
                dayChangeDisplay = totalDayChangeDisplay,
                dayChangePercent = totalDayChangePct,
                totalUnrealizedGainDisplay = totalOpenUnrealizedGain,
                totalUnrealizedGainPercent = totalCurrentPct,
                totalUnrealizedFxGainDisplay = totalFxGain,
                totalUnrealizedAssetGainDisplay = totalAssetGain,
                totalUnrealizedFxGainPercent = totalFxGainPct,
                totalUnrealizedAssetGainPercent = totalAssetGainPct,
                totalOpenCostBasisDisplay = totalOpenCostBasisOfTracked,
                totalRealizedGainDisplay = historySummary.totalRealizedPnlDisplay,
                totalRealizedAssetGainDisplay = historySummary.totalRealizedAssetPnlDisplay,
                totalRealizedFxGainDisplay = historySummary.totalRealizedFxPnlDisplay,
                totalRealizedCostBasisDisplay = historySummary.totalRealizedCostBasisDisplay,
                settledForeignCashCostDisplay = historySummary.settledCashOpenCostDisplay,
                hasForeignRealized = historySummary.hasForeignRealized,
                valuedHoldings = valuedWithWeights,
                allocationSlices = slices,
                allocationChartMode = prefs.allocationChartMode,
                customAllocationGroups = prefs.customAllocationGroups,
                customAllocationSlices = customSummary.slices,
                assignedCustomHoldingsTotalDisplay = customSummary.assignedTotalDisplay,
                unassignedHoldingsCount = customSummary.unassignedHoldingsCount,
                fxRatesList = fxList,
                usdToDisplayRate = usdToDisplay,
                trendValuesDisplay = trendDisplay,
                lastSyncEpoch = latestSync,
                fxSourceLabel = fxSource,
                hasStaleQuotes = hasStale
            )
        }

        @Volatile
        private var INSTANCE: PortfolioRepository? = null

        fun getInstance(context: Context): PortfolioRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: run {
                    val appCtx = context.applicationContext
                    val db = ValorisDatabase.getInstance(appCtx)
                    val prefs = UserPreferencesRepository(appCtx)
                    PortfolioRepository(
                        holdingDao = db.holdingDao(),
                        quoteDao = db.quoteDao(),
                        fxRateDao = db.fxRateDao(),
                        snapshotDao = db.snapshotDao(),
                        transactionDao = db.transactionDao(),
                        prefsRepo = prefs,
                        marketApi = NetworkModule.marketApiService,
                        database = db,
                        historicalFxDao = db.historicalFxDao(),
                        frankfurterApi = NetworkModule.frankfurterApiService
                    ).also { INSTANCE = it }
                }
            }
        }

        fun pickBestDisplayName(
            longName: String?,
            shortName: String?,
            fallback: String
        ): String {
            val cleanLong = longName?.trim()?.takeIf { it.isNotEmpty() }
            val cleanShort = shortName?.trim()?.takeIf { it.isNotEmpty() }
            return when {
                cleanLong != null && cleanShort != null -> {
                    if (cleanLong.length >= cleanShort.length || cleanLong.startsWith(cleanShort, ignoreCase = true)) {
                        cleanLong
                    } else {
                        cleanShort
                    }
                }
                cleanLong != null -> cleanLong
                cleanShort != null -> cleanShort
                else -> fallback
            }
        }

        internal data class DualTimelineResult(
            val totalTimeline: List<HistoricalPoint>,
            val pnlTimeline: List<PnlTimelinePoint>,
            val periodChangeDisplay: Double,
            val periodChangePercent: Double,
            val latestTotalReturnDisplay: Double,
            val latestUnrealizedPnlDisplay: Double,
            val latestRealizedPnlDisplay: Double,
            val latestAssetPnlDisplay: Double = 0.0,
            val latestFxPnlDisplay: Double = 0.0,
            val latestReturnPercent: Double
        )

        private data class ReplayPosition(
            val key: String,
            val symbol: String,
            val holdingId: Long? = null,
            var assetClass: AssetClass,
            var unitType: UnitType,
            var nativeCurrency: String,
            var openQty: Double = 0.0,
            var openCostBasisNative: Double = 0.0,
            var openCostBasisDisplay: Double = 0.0,
            var realizedPnlNative: Double = 0.0,
            var realizedPnlDisplay: Double = 0.0,
            var realizedAssetPnlDisplay: Double = 0.0,
            var realizedFxPnlDisplay: Double = 0.0,
            var totalBuysCostNative: Double = 0.0,
            var cycleBuysDisplay: Double = 0.0,
            var cycleProceedsDisplay: Double = 0.0,
            var hasTrackedCost: Boolean = false,
            var hasTrackedDisplayCost: Boolean = false,
            val openCycleSettledForeignCostByCur: MutableMap<String, Double> = HashMap(),
            val openCycleSettledForeignProceedsByCur: MutableMap<String, Double> = HashMap()
        )

        internal fun calculateHoldingTwrPercent(
            holding: Holding,
            holdingTransactions: List<TransactionEntity>,
            currentUnitQuoteNative: Double,
            fallbackSimplePercent: Double?,
            displayCurrency: SupportedCurrency = SupportedCurrency.fromCode(holding.nativeCurrency),
            ratesPerUsd: Map<String, Double> = emptyMap(),
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>> = emptyMap()
        ): Double? {
            if (currentUnitQuoteNative <= 0.0) {
                return fallbackSimplePercent
            }
            val isCash = holding.assetClass == AssetClass.CASH
            if (isCash && holding.nativeCurrency.equals(displayCurrency.code, ignoreCase = true)) {
                return fallbackSimplePercent
            }

            val effectiveRates = if (ratesPerUsd.isEmpty()) {
                mapOf(
                    "USD" to 1.0,
                    holding.nativeCurrency.uppercase(Locale.US) to CurrencyFormatter.defaultFallbackRatePerUsd(holding.nativeCurrency),
                    displayCurrency.code to CurrencyFormatter.defaultFallbackRatePerUsd(displayCurrency.code)
                )
            } else ratesPerUsd

            val ordered = holdingTransactions
                .filter { tx ->
                    tx.quantity > 0.0 && (isCash || tx.assetClass != AssetClass.CASH.name)
                }
                .sortedWith(compareBy<TransactionEntity> { it.timestampMillis }.thenBy { it.id })
            if (ordered.isEmpty()) {
                return fallbackSimplePercent
            }

            var qty = 0.0
            var prevEventUnitDisplay = 0.0
            var twrFactor = 1.0
            for (txEntity in ordered) {
                val tx = txEntity.toDomain()
                if (!isCash && tx.unitPriceNative <= 0.0) {
                    return fallbackSimplePercent
                }
                val amtNative = if (isCash) {
                    tx.quantity
                } else if (tx.totalAmountNative > 0.0) {
                    tx.totalAmountNative
                } else {
                    tx.quantity * tx.unitPriceNative
                }
                val txTotalDisplay = convertTransactionAmountToDisplay(
                    tx = tx.copy(nativeCurrency = holding.nativeCurrency, totalAmountNative = amtNative),
                    displayCurrencyCode = displayCurrency.code,
                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                    fallbackRatesPerUsd = effectiveRates
                )
                val eventUnitDisplay = txTotalDisplay / tx.quantity
                if (!eventUnitDisplay.isFinite() || eventUnitDisplay <= 0.0) {
                    return fallbackSimplePercent
                }

                if (qty > 1e-8 && prevEventUnitDisplay > 0.0) {
                    val vBefore = qty * prevEventUnitDisplay
                    val vAfterPreFlow = qty * eventUnitDisplay
                    if (vBefore > 1e-8 && vAfterPreFlow > 0.0) {
                        twrFactor *= (vAfterPreFlow / vBefore).coerceAtLeast(0.0001)
                    }
                }

                when (tx.type) {
                    TransactionType.BUY -> {
                        qty += tx.quantity
                        prevEventUnitDisplay = eventUnitDisplay
                    }
                    TransactionType.SELL -> {
                        qty = (qty - tx.quantity).coerceAtLeast(0.0)
                        if (qty <= 1e-8) {
                            qty = 0.0
                            prevEventUnitDisplay = 0.0
                            twrFactor = 1.0
                        } else {
                            prevEventUnitDisplay = eventUnitDisplay
                        }
                    }
                }
            }

            if (qty <= 1e-8 || prevEventUnitDisplay <= 0.0) {
                return fallbackSimplePercent
            }
            val currentUnitDisplay = CurrencyFormatter.convert(
                amount = if (isCash) 1.0 else currentUnitQuoteNative,
                fromCurrency = holding.nativeCurrency,
                toCurrency = displayCurrency.code,
                ratesPerUsd = effectiveRates
            )
            if (!currentUnitDisplay.isFinite() || currentUnitDisplay <= 0.0) {
                return fallbackSimplePercent
            }
            twrFactor *= (currentUnitDisplay / prevEventUnitDisplay).coerceAtLeast(0.0001)
            if (!twrFactor.isFinite() || twrFactor <= 0.0) {
                return fallbackSimplePercent
            }
            return (twrFactor - 1.0) * 100.0
        }

        internal fun calculatePortfolioTwrPercent(
            valuedHoldings: List<ValuedHolding>,
            transactions: List<AssetTransaction>,
            ratesPerUsd: Map<String, Double>,
            displayCurrency: SupportedCurrency,
            fallbackSimplePercent: Double?,
            nowMillis: Long = System.currentTimeMillis(),
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>> = emptyMap()
        ): Double? {
            val effectiveRates = if (ratesPerUsd.isEmpty()) {
                buildMap {
                    SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
                    put("USD", 1.0)
                }
            } else ratesPerUsd

            fun isTrackedInTwr(assetClass: AssetClass, currencyCode: String): Boolean {
                return assetClass != AssetClass.CASH || !currencyCode.equals(displayCurrency.code, ignoreCase = true)
            }

            val valuedByHoldingId = valuedHoldings.associateBy { it.holding.id }
            val valuedBySymbol = valuedHoldings.associateBy { it.holding.symbol.uppercase(Locale.US) }

            val trackedTxs = transactions
                .filter { tx ->
                    tx.quantity > 0.0 &&
                        (tx.assetClass == AssetClass.CASH || tx.unitPriceNative > 0.0) &&
                        isTrackedInTwr(tx.assetClass, tx.nativeCurrency)
                }
                .sortedWith(compareBy<AssetTransaction> { it.timestampMillis }.thenBy { it.id })

            if (trackedTxs.isEmpty()) {
                return fallbackSimplePercent
            }

            fun txKey(tx: AssetTransaction): String {
                val curUpper = tx.nativeCurrency.trim().uppercase(Locale.US)
                if (tx.assetClass == AssetClass.CASH) return "CASH:$curUpper"
                val hId = tx.holdingId
                if (hId != null) return "H:$hId"
                val bySym = valuedBySymbol[tx.symbol.uppercase(Locale.US)]
                return if (bySym != null && bySym.holding.id > 0L) {
                    "H:${bySym.holding.id}"
                } else {
                    "A:${tx.symbol.uppercase(Locale.US)}"
                }
            }

            val keyCurrency = HashMap<String, String>()
            val keyIsCash = HashMap<String, Boolean>()
            val nativePriceObsByKey = HashMap<String, MutableList<Pair<Long, Double>>>()

            for (tx in trackedTxs) {
                val key = txKey(tx)
                val symUpper = tx.symbol.trim().uppercase(Locale.US)
                val matchedHolding = tx.holdingId?.let { valuedByHoldingId[it] } ?: valuedBySymbol[symUpper]
                val resolvedCur = matchedHolding?.holding?.nativeCurrency ?: tx.nativeCurrency
                if (!isTrackedInTwr(tx.assetClass, resolvedCur)) continue
                keyCurrency[key] = resolvedCur
                keyIsCash[key] = (tx.assetClass == AssetClass.CASH)
                if (tx.assetClass != AssetClass.CASH && tx.unitPriceNative > 0.0) {
                    nativePriceObsByKey.getOrPut(key) { mutableListOf() }
                        .add(tx.timestampMillis to tx.unitPriceNative)
                }
            }

            for (item in valuedHoldings) {
                val isCash = item.holding.assetClass == AssetClass.CASH
                if (!isTrackedInTwr(item.holding.assetClass, item.holding.nativeCurrency)) continue
                val key = when {
                    isCash -> "CASH:${item.holding.nativeCurrency.trim().uppercase(Locale.US)}"
                    item.holding.id > 0L -> "H:${item.holding.id}"
                    else -> "A:${item.holding.symbol.trim().uppercase(Locale.US)}"
                }
                val resolvedKey = if (key in keyCurrency || isCash) {
                    key
                } else {
                    val altKey = "A:${item.holding.symbol.trim().uppercase(Locale.US)}"
                    if (altKey in keyCurrency) altKey else key
                }
                keyCurrency[resolvedKey] = item.holding.nativeCurrency
                keyIsCash[resolvedKey] = isCash
                if (!isCash && item.unitQuoteNative > 0.0) {
                    nativePriceObsByKey.getOrPut(resolvedKey) { mutableListOf() }
                        .add(nowMillis to item.unitQuoteNative)
                }
            }
            nativePriceObsByKey.values.forEach { obs -> obs.sortBy { it.first } }

            fun interpolatedNativePrice(key: String, tsMillis: Long): Double {
                if (keyIsCash[key] == true) return 1.0
                val obs = nativePriceObsByKey[key].orEmpty()
                if (obs.isEmpty()) return 0.0
                if (tsMillis <= obs.first().first) return obs.first().second
                if (tsMillis >= obs.last().first) return obs.last().second
                for (i in 0 until obs.lastIndex) {
                    val (t0, p0) = obs[i]
                    val (t1, p1) = obs[i + 1]
                    if (tsMillis in t0..t1) {
                        if (t1 <= t0) return p1
                        val ratio = (tsMillis - t0).toDouble() / (t1 - t0).toDouble()
                        return p0 + (p1 - p0) * ratio
                    }
                }
                return obs.last().second
            }

            val qtyByKey = HashMap<String, Double>()
            var twrFactor = 1.0
            var hasActiveCapital = false
            var hasStartedAnyTwr = false
            var prevValueAfterFlow = 0.0

            var idx = 0
            while (idx < trackedTxs.size) {
                val eventTs = trackedTxs[idx].timestampMillis
                val eventSec = eventTs / 1000L

                val batchTxs = mutableListOf<AssetTransaction>()
                while (idx < trackedTxs.size && trackedTxs[idx].timestampMillis == eventTs) {
                    batchTxs.add(trackedTxs[idx++])
                }

                // Prefer exact transaction display unit value for keys traded in this timestamp batch
                val batchUnitDisplayOverride = HashMap<String, Double>()
                for (tx in batchTxs) {
                    val key = txKey(tx)
                    val cur = keyCurrency[key] ?: tx.nativeCurrency
                    if (!isTrackedInTwr(tx.assetClass, cur)) continue
                    val amtNative = if (tx.assetClass == AssetClass.CASH) {
                        tx.quantity
                    } else if (tx.totalAmountNative > 0.0) {
                        tx.totalAmountNative
                    } else {
                        tx.quantity * tx.unitPriceNative
                    }
                    val amtDisp = if (tx.type == TransactionType.BUY && isCashFundedAssetBuy(tx)) {
                        convertAtTimestamp(
                            amount = amtNative,
                            fromCurrency = cur,
                            toCurrency = displayCurrency.code,
                            timestampSec = eventSec,
                            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                            fallbackRatesPerUsd = effectiveRates
                        )
                    } else {
                        convertTransactionAmountToDisplay(
                            tx = tx.copy(nativeCurrency = cur, totalAmountNative = amtNative),
                            displayCurrencyCode = displayCurrency.code,
                            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                            fallbackRatesPerUsd = effectiveRates
                        )
                    }
                    if (tx.quantity > 0.0 && amtDisp > 0.0) {
                        batchUnitDisplayOverride[key] = amtDisp / tx.quantity
                    }
                }

                val preFlowVal = if (hasActiveCapital) {
                    qtyByKey.entries.sumOf { (key, qty) ->
                        if (qty <= 1e-8) {
                            0.0
                        } else {
                            val overrideUnitDisp = batchUnitDisplayOverride[key]
                            if (overrideUnitDisp != null) {
                                qty * overrideUnitDisp
                            } else {
                                val cur = keyCurrency[key] ?: displayCurrency.code
                                val unitNative = interpolatedNativePrice(key, eventTs)
                                val valNative = qty * unitNative
                                convertAtTimestamp(
                                    amount = valNative,
                                    fromCurrency = cur,
                                    toCurrency = displayCurrency.code,
                                    timestampSec = eventSec,
                                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                    fallbackRatesPerUsd = effectiveRates
                                )
                            }
                        }
                    }
                } else 0.0

                if (hasActiveCapital && prevValueAfterFlow > 1e-8) {
                    twrFactor *= (preFlowVal / prevValueAfterFlow).coerceAtLeast(0.0001)
                }

                var netFlowDisplay = 0.0
                for (tx in batchTxs) {
                    val key = txKey(tx)
                    val cur = keyCurrency[key] ?: tx.nativeCurrency
                    if (!isTrackedInTwr(tx.assetClass, cur)) continue
                    val curQty = qtyByKey[key] ?: 0.0
                    val amtNative = if (tx.assetClass == AssetClass.CASH) {
                        tx.quantity
                    } else if (tx.totalAmountNative > 0.0) {
                        tx.totalAmountNative
                    } else {
                        tx.quantity * tx.unitPriceNative
                    }

                    when (tx.type) {
                        TransactionType.BUY -> {
                            val buyDisplay = if (isCashFundedAssetBuy(tx)) {
                                convertAtTimestamp(
                                    amount = amtNative,
                                    fromCurrency = cur,
                                    toCurrency = displayCurrency.code,
                                    timestampSec = eventSec,
                                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                    fallbackRatesPerUsd = effectiveRates
                                )
                            } else {
                                convertTransactionAmountToDisplay(
                                    tx = tx.copy(nativeCurrency = cur, totalAmountNative = amtNative),
                                    displayCurrencyCode = displayCurrency.code,
                                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                    fallbackRatesPerUsd = effectiveRates
                                )
                            }
                            qtyByKey[key] = curQty + tx.quantity
                            netFlowDisplay += buyDisplay
                        }
                        TransactionType.SELL -> {
                            val soldQty = if (curQty > 0.0) tx.quantity.coerceAtMost(curQty) else tx.quantity
                            val scale = if (tx.quantity > 1e-8) (soldQty / tx.quantity).coerceIn(0.0, 1.0) else 0.0
                            val soldDisplay = convertTransactionAmountToDisplay(
                                tx = tx.copy(nativeCurrency = cur, totalAmountNative = amtNative * scale),
                                displayCurrencyCode = displayCurrency.code,
                                historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                fallbackRatesPerUsd = effectiveRates
                            )
                            val rem = (curQty - soldQty).coerceAtLeast(0.0)
                            if (rem <= 1e-8) qtyByKey.remove(key) else qtyByKey[key] = rem

                            if (tx.assetClass != AssetClass.CASH &&
                                tx.depositedToCash &&
                                !cur.equals(displayCurrency.code, ignoreCase = true) &&
                                amtNative * scale > 0.0
                            ) {
                                // Internal transfer from foreign asset into foreign CASH Reserve
                                val cashKey = "CASH:${cur.trim().uppercase(Locale.US)}"
                                keyCurrency[cashKey] = cur
                                keyIsCash[cashKey] = true
                                qtyByKey[cashKey] = (qtyByKey[cashKey] ?: 0.0) + (amtNative * scale)
                            } else {
                                netFlowDisplay -= soldDisplay
                            }
                        }
                    }
                }

                val hasOpenTrackedQty = qtyByKey.values.any { it > 1e-8 }
                val postFlowVal = if (hasOpenTrackedQty) (preFlowVal + netFlowDisplay).coerceAtLeast(0.0) else 0.0
                if (postFlowVal > 1e-8) {
                    prevValueAfterFlow = postFlowVal
                    hasActiveCapital = true
                    hasStartedAnyTwr = true
                } else {
                    prevValueAfterFlow = 0.0
                    hasActiveCapital = false
                    twrFactor = 1.0
                    hasStartedAnyTwr = false
                }
            }

            if (!hasStartedAnyTwr) {
                return fallbackSimplePercent
            }

            if (hasActiveCapital && prevValueAfterFlow > 1e-8) {
                val endValue = valuedHoldings
                    .filter { isTrackedInTwr(it.holding.assetClass, it.holding.nativeCurrency) }
                    .sumOf { it.totalValueDisplay }
                twrFactor *= (endValue / prevValueAfterFlow).coerceAtLeast(0.0001)
            }

            if (!twrFactor.isFinite() || twrFactor <= 0.0) {
                return fallbackSimplePercent
            }
            return (twrFactor - 1.0) * 100.0
        }

        internal fun evaluateValuedHolding(
            holding: Holding,
            cachedQuote: CachedQuoteEntity?,
            latestFxAt: Long?,
            displayCurrency: SupportedCurrency,
            showExtendedHoursPrice: Boolean,
            ratesPerUsd: Map<String, Double>,
            nowMillis: Long,
            sparkline: List<Double> = emptyList(),
            holdingTransactions: List<TransactionEntity> = emptyList(),
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>> = emptyMap()
        ): ValuedHolding {
            val effectiveQuoteNative: Double
            val effectivePrevCloseNative: Double
            val regularCloseNative: Double
            val extendedPriceNative: Double?
            val dayChangePct: Double
            val effectiveCurrency: String
            val status: QuoteStatus
            val marketStatus: MarketStatus?
            val isUsingExtended: Boolean
            val sessionBadgeType: ExtendedSessionBadgeType?
            val quoteTimestamp: Long?
            val convertedSparkline: List<Double>

            when {
                holding.assetClass == AssetClass.CASH -> {
                    effectiveQuoteNative = 1.0
                    effectivePrevCloseNative = 1.0
                    regularCloseNative = 1.0
                    extendedPriceNative = null
                    dayChangePct = 0.0
                    effectiveCurrency = holding.nativeCurrency
                    status = QuoteStatus.CASH_PAR
                    marketStatus = null
                    isUsingExtended = false
                    sessionBadgeType = null
                    quoteTimestamp = latestFxAt
                    convertedSparkline = emptyList()
                }
                holding.manualPriceOverride != null && holding.manualPriceOverride > 0.0 -> {
                    effectiveQuoteNative = holding.manualPriceOverride
                    effectivePrevCloseNative = holding.manualPriceOverride
                    regularCloseNative = holding.manualPriceOverride
                    extendedPriceNative = null
                    dayChangePct = 0.0
                    effectiveCurrency = holding.nativeCurrency
                    status = QuoteStatus.MANUAL
                    marketStatus = null
                    isUsingExtended = false
                    sessionBadgeType = null
                    quoteTimestamp = holding.updatedAt
                    convertedSparkline = emptyList()
                }
                cachedQuote != null -> {
                    val rawQuoteCurrency = cachedQuote.currency.ifBlank { holding.nativeCurrency }
                    effectiveCurrency = holding.nativeCurrency.ifBlank { rawQuoteCurrency }
                    val needsFxAlignment = !rawQuoteCurrency.equals(effectiveCurrency, ignoreCase = true)
                    fun convertIfNeeded(amount: Double): Double = if (needsFxAlignment) {
                        CurrencyFormatter.convert(
                            amount = amount,
                            fromCurrency = rawQuoteCurrency,
                            toCurrency = effectiveCurrency,
                            ratesPerUsd = ratesPerUsd
                        )
                    } else amount

                    val resolvedMarketStatus = resolveMarketStatus(
                        encodedMarketState = cachedQuote.marketState,
                        nowSec = nowMillis / 1000L,
                        symbol = holding.symbol,
                        assetClass = holding.assetClass,
                        fetchedAtSec = cachedQuote.fetchedAt / 1000L
                    )
                    val extPriceRaw = cachedQuote.extendedPriceNative?.takeIf { it > 0.0 }
                    val isOutsideSession = resolvedMarketStatus == MarketStatus.PRE_MARKET ||
                        resolvedMarketStatus == MarketStatus.POST_MARKET ||
                        resolvedMarketStatus == MarketStatus.OVERNIGHT ||
                        resolvedMarketStatus == MarketStatus.CLOSED
                    val useExtended = showExtendedHoursPrice &&
                        isOutsideSession &&
                        extPriceRaw != null
                    val rawMarketPrice = if (useExtended) extPriceRaw!! else cachedQuote.priceNative
                    effectiveQuoteNative = convertIfNeeded(
                        CurrencyFormatter.unitQuotePerEnteredUnit(
                            assetClass = holding.assetClass,
                            unitType = holding.unitType,
                            marketQuoteNative = rawMarketPrice,
                            symbol = holding.symbol,
                            quoteCurrency = rawQuoteCurrency
                        )
                    )
                    regularCloseNative = convertIfNeeded(
                        CurrencyFormatter.unitQuotePerEnteredUnit(
                            assetClass = holding.assetClass,
                            unitType = holding.unitType,
                            marketQuoteNative = cachedQuote.priceNative,
                            symbol = holding.symbol,
                            quoteCurrency = rawQuoteCurrency
                        )
                    )
                    extendedPriceNative = extPriceRaw?.let {
                        convertIfNeeded(
                            CurrencyFormatter.unitQuotePerEnteredUnit(
                                assetClass = holding.assetClass,
                                unitType = holding.unitType,
                                marketQuoteNative = it,
                                symbol = holding.symbol,
                                quoteCurrency = rawQuoteCurrency
                            )
                        )
                    }
                    effectivePrevCloseNative = convertIfNeeded(
                        CurrencyFormatter.unitQuotePerEnteredUnit(
                            assetClass = holding.assetClass,
                            unitType = holding.unitType,
                            marketQuoteNative = cachedQuote.previousCloseNative,
                            symbol = holding.symbol,
                            quoteCurrency = rawQuoteCurrency
                        )
                    )
                    dayChangePct = if (effectivePrevCloseNative > 0.0) {
                        ((effectiveQuoteNative - effectivePrevCloseNative) / effectivePrevCloseNative) * 100.0
                    } else cachedQuote.dayChangePercent
                    val isFresh = (nowMillis - cachedQuote.fetchedAt) < 20 * 60 * 1000L
                    status = if (isFresh) QuoteStatus.LIVE else QuoteStatus.CACHED
                    marketStatus = resolvedMarketStatus
                    isUsingExtended = useExtended
                    sessionBadgeType = resolveSessionBadgeType(
                        symbol = holding.symbol,
                        assetClass = holding.assetClass,
                        encodedMarketState = cachedQuote.marketState,
                        showExtendedHoursPrice = showExtendedHoursPrice,
                        hasExtendedPrice = extPriceRaw != null
                    )
                    quoteTimestamp = cachedQuote.fetchedAt
                    convertedSparkline = if (holding.assetClass == AssetClass.COMMODITY && holding.unitType == UnitType.GRAMS) {
                        sparkline.map {
                            convertIfNeeded(
                                CurrencyFormatter.unitQuotePerEnteredUnit(
                                    assetClass = holding.assetClass,
                                    unitType = holding.unitType,
                                    marketQuoteNative = it,
                                    symbol = holding.symbol,
                                    quoteCurrency = rawQuoteCurrency
                                )
                            )
                        }
                    } else if (needsFxAlignment) {
                        sparkline.map { convertIfNeeded(it) }
                    } else {
                        sparkline
                    }
                }
                else -> {
                    val fallbackUnit = holding.averageCostPerUnit ?: 0.0
                    effectiveQuoteNative = fallbackUnit
                    effectivePrevCloseNative = fallbackUnit
                    regularCloseNative = fallbackUnit
                    extendedPriceNative = null
                    dayChangePct = 0.0
                    effectiveCurrency = holding.nativeCurrency
                    status = QuoteStatus.CACHED
                    marketStatus = null
                    isUsingExtended = false
                    sessionBadgeType = null
                    quoteTimestamp = null
                    convertedSparkline = emptyList()
                }
            }

            val totalValueNative = if (holding.assetClass == AssetClass.CASH) {
                holding.quantity
            } else {
                holding.quantity * effectiveQuoteNative
            }

            val prevTotalValueNative = if (holding.assetClass == AssetClass.CASH) {
                holding.quantity
            } else {
                holding.quantity * effectivePrevCloseNative
            }

            val fxToDisplay = CurrencyFormatter.convert(
                amount = 1.0,
                fromCurrency = effectiveCurrency,
                toCurrency = displayCurrency.code,
                ratesPerUsd = ratesPerUsd
            )

            val totalValueDisplay = CurrencyFormatter.convert(
                amount = totalValueNative,
                fromCurrency = effectiveCurrency,
                toCurrency = displayCurrency.code,
                ratesPerUsd = ratesPerUsd
            )

            val totalValueUsd = CurrencyFormatter.convert(
                amount = totalValueNative,
                fromCurrency = effectiveCurrency,
                toCurrency = "USD",
                ratesPerUsd = ratesPerUsd
            )

            val prevValueDisplay = CurrencyFormatter.convert(
                amount = prevTotalValueNative,
                fromCurrency = effectiveCurrency,
                toCurrency = displayCurrency.code,
                ratesPerUsd = ratesPerUsd
            )
            val dayChangeDisplay = totalValueDisplay - prevValueDisplay

            val avgCost = holding.averageCostPerUnit
            val unrealizedGainDisplay: Double?
            val unrealizedGainPercent: Double?
            val unrealizedFxGainDisplay: Double?
            val unrealizedAssetGainDisplay: Double?
            val unrealizedFxGainPercent: Double?
            val unrealizedAssetGainPercent: Double?
            val avgBuyFxRateToDisplay: Double?

            if (holding.assetClass == AssetClass.CASH) {
                if (effectiveCurrency.equals(displayCurrency.code, ignoreCase = true)) {
                    unrealizedGainDisplay = null
                    unrealizedGainPercent = null
                    unrealizedFxGainDisplay = null
                    unrealizedAssetGainDisplay = null
                    unrealizedFxGainPercent = null
                    unrealizedAssetGainPercent = null
                    avgBuyFxRateToDisplay = null
                } else {
                    val totalCostDisplay = computeCashCostBasisDisplay(
                        holding = holding,
                        effectiveCurrency = effectiveCurrency,
                        displayCurrencyCode = displayCurrency.code,
                        holdingTransactions = holdingTransactions,
                        historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                        ratesPerUsd = ratesPerUsd
                    )
                    if (totalCostDisplay != null && totalCostDisplay > 0.0) {
                        val fxGain = totalValueDisplay - totalCostDisplay
                        val pct = (fxGain / totalCostDisplay) * 100.0
                        unrealizedGainDisplay = fxGain
                        unrealizedGainPercent = pct
                        unrealizedFxGainDisplay = fxGain
                        unrealizedAssetGainDisplay = 0.0
                        unrealizedFxGainPercent = pct
                        unrealizedAssetGainPercent = 0.0
                        avgBuyFxRateToDisplay = if (holding.quantity > 0.0) totalCostDisplay / holding.quantity else fxToDisplay
                    } else {
                        unrealizedGainDisplay = null
                        unrealizedGainPercent = null
                        unrealizedFxGainDisplay = null
                        unrealizedAssetGainDisplay = null
                        unrealizedFxGainPercent = null
                        unrealizedAssetGainPercent = null
                        avgBuyFxRateToDisplay = null
                    }
                }
            } else if (avgCost != null && avgCost > 0.0) {
                val totalCostNative = holding.quantity * avgCost
                if (effectiveCurrency.equals(displayCurrency.code, ignoreCase = true)) {
                    val totalCostDisplay = totalCostNative
                    val gain = totalValueDisplay - totalCostDisplay
                    val pct = if (totalCostDisplay > 0.0) (gain / totalCostDisplay) * 100.0 else null
                    unrealizedGainDisplay = gain
                    unrealizedGainPercent = pct
                    unrealizedAssetGainDisplay = gain
                    unrealizedAssetGainPercent = pct
                    unrealizedFxGainDisplay = 0.0
                    unrealizedFxGainPercent = 0.0
                    avgBuyFxRateToDisplay = 1.0
                } else {
                    val avgBuyFxRate = computeAvgBuyFxRateToDisplay(
                        holding = holding,
                        effectiveCurrency = effectiveCurrency,
                        displayCurrencyCode = displayCurrency.code,
                        holdingTransactions = holdingTransactions,
                        historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                        ratesPerUsd = ratesPerUsd,
                        fallbackCurrentFxRate = fxToDisplay
                    )
                    val totalCostDisplay = totalCostNative * avgBuyFxRate
                    val gain = totalValueDisplay - totalCostDisplay
                    val assetGain = (totalValueNative - totalCostNative) * fxToDisplay
                    val fxGain = totalCostNative * (fxToDisplay - avgBuyFxRate)
                    unrealizedGainDisplay = gain
                    unrealizedGainPercent = if (totalCostDisplay > 0.0) (gain / totalCostDisplay) * 100.0 else null
                    unrealizedAssetGainDisplay = assetGain
                    unrealizedAssetGainPercent = if (totalCostNative > 0.0) ((totalValueNative - totalCostNative) / totalCostNative) * 100.0 else null
                    unrealizedFxGainDisplay = fxGain
                    unrealizedFxGainPercent = if (avgBuyFxRate > 0.0) ((fxToDisplay - avgBuyFxRate) / avgBuyFxRate) * 100.0 else null
                    avgBuyFxRateToDisplay = avgBuyFxRate
                }
            } else {
                unrealizedGainDisplay = null
                unrealizedGainPercent = null
                unrealizedFxGainDisplay = null
                unrealizedAssetGainDisplay = null
                unrealizedFxGainPercent = null
                unrealizedAssetGainPercent = null
                avgBuyFxRateToDisplay = null
            }

            return ValuedHolding(
                holding = holding.copy(nativeCurrency = effectiveCurrency),
                unitQuoteNative = effectiveQuoteNative,
                previousCloseNative = effectivePrevCloseNative,
                regularCloseNative = regularCloseNative,
                extendedPriceNative = extendedPriceNative,
                dayChangePercent = dayChangePct,
                totalValueNative = totalValueNative,
                totalValueDisplay = totalValueDisplay,
                totalValueUsd = totalValueUsd,
                dayChangeDisplay = dayChangeDisplay,
                unrealizedGainDisplay = unrealizedGainDisplay,
                unrealizedGainPercent = unrealizedGainPercent,
                unrealizedFxGainDisplay = unrealizedFxGainDisplay,
                unrealizedAssetGainDisplay = unrealizedAssetGainDisplay,
                unrealizedFxGainPercent = unrealizedFxGainPercent,
                unrealizedAssetGainPercent = unrealizedAssetGainPercent,
                avgBuyFxRateToDisplay = avgBuyFxRateToDisplay,
                portfolioWeightPercent = 0.0,
                fxRateToDisplay = fxToDisplay,
                quoteStatus = status,
                marketStatus = marketStatus,
                isUsingExtendedHoursPrice = isUsingExtended,
                sessionBadgeType = sessionBadgeType,
                quoteUpdatedAt = quoteTimestamp,
                sparklinePoints = convertedSparkline
            )
        }

        internal fun computeDualMovementTimelines(
            buckets: List<Long>,
            bucketSeconds: Long,
            nowMillis: Long,
            transactions: List<AssetTransaction>,
            currentHoldings: List<Holding>,
            historicalPricesBySymbol: Map<String, List<HistoricalPoint>>,
            cachedQuotePriceBySymbol: Map<String, Double>,
            effectiveCurrencyBySymbol: Map<String, String>,
            fxRates: Map<String, Double>,
            displayCurrency: SupportedCurrency,
            respectBuyDates: Boolean,
            manualOverrideBySymbol: Map<String, Double> = emptyMap(),
            useMoneyWeightedReturn: Boolean = true,
            returnCalculationMode: ReturnCalculationMode = if (useMoneyWeightedReturn) ReturnCalculationMode.MWR else ReturnCalculationMode.COST,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>> = emptyMap(),
            ignoreFxChangesInGraph: Boolean = false,
            freezeIntradayFx: Boolean = false,
            manualOverrideByHoldingId: Map<Long, Double> = emptyMap(),
            effectiveCurrencyByHoldingId: Map<Long, String> = emptyMap(),
            includeRealizedPnl: Boolean = false
        ): DualTimelineResult {
            val effectiveReturnMode = if (returnCalculationMode == ReturnCalculationMode.MWR && !useMoneyWeightedReturn) {
                ReturnCalculationMode.COST
            } else {
                returnCalculationMode
            }
            val effectiveHistoricalFx = if (ignoreFxChangesInGraph) emptyMap() else historicalFxRatesPerUsd
            if (buckets.isEmpty()) {
                return DualTimelineResult(
                    totalTimeline = emptyList(),
                    pnlTimeline = emptyList(),
                    periodChangeDisplay = 0.0,
                    periodChangePercent = 0.0,
                    latestTotalReturnDisplay = 0.0,
                    latestUnrealizedPnlDisplay = 0.0,
                    latestRealizedPnlDisplay = 0.0,
                    latestReturnPercent = 0.0
                )
            }

            fun resolveUnitPricePerEnteredUnit(
                sym: String,
                holdingId: Long?,
                assetClass: AssetClass,
                unitType: UnitType,
                bucketSec: Long,
                fallbackCostPerEnteredUnit: Double?,
                targetCurrency: String
            ): Double {
                val manual = (holdingId?.let { manualOverrideByHoldingId[it] } ?: manualOverrideBySymbol[sym])
                    ?.takeIf { it > 0.0 }
                if (manual != null) return manual
                val quoteCur = effectiveCurrencyBySymbol[sym] ?: targetCurrency
                val symPts = historicalPricesBySymbol[sym]
                val rawInQuoteCur = if (!symPts.isNullOrEmpty()) {
                    val marketPt = findLatestPriceAtOrBefore(symPts, bucketSec) ?: symPts.first().value
                    CurrencyFormatter.unitQuotePerEnteredUnit(assetClass, unitType, marketPt, sym, quoteCur)
                } else {
                    val remotePrice = cachedQuotePriceBySymbol[sym]?.takeIf { it > 0.0 }
                    if (remotePrice != null) {
                        CurrencyFormatter.unitQuotePerEnteredUnit(assetClass, unitType, remotePrice, sym, quoteCur)
                    } else {
                        return fallbackCostPerEnteredUnit ?: 0.0
                    }
                }
                return if (!quoteCur.equals(targetCurrency, ignoreCase = true)) {
                    CurrencyFormatter.convert(rawInQuoteCur, quoteCur, targetCurrency, fxRates)
                } else {
                    rawInQuoteCur
                }
            }

            fun convertTxDisplay(tx: AssetTransaction, amtNative: Double, resolvedCur: String): Double {
                return if (ignoreFxChangesInGraph) {
                    CurrencyFormatter.convert(
                        amount = amtNative,
                        fromCurrency = resolvedCur,
                        toCurrency = displayCurrency.code,
                        ratesPerUsd = fxRates
                    )
                } else {
                    convertTransactionAmountToDisplay(
                        tx = tx.copy(totalAmountNative = amtNative, nativeCurrency = resolvedCur),
                        displayCurrencyCode = displayCurrency.code,
                        historicalFxRatesPerUsd = effectiveHistoricalFx,
                        fallbackRatesPerUsd = fxRates
                    )
                }
            }

            val uniqueHoldingIdBySymbol = currentHoldings
                .filter { it.assetClass != AssetClass.CASH && it.id > 0L }
                .groupBy { it.symbol.trim().uppercase(Locale.US) }
                .mapNotNull { (sym, list) -> if (list.size == 1) sym to list.first().id else null }
                .toMap()

            fun txPosKey(tx: AssetTransaction): String {
                val curUpper = tx.nativeCurrency.trim().uppercase(Locale.US)
                if (tx.assetClass == AssetClass.CASH) return "CASH:$curUpper"
                val resolvedId = tx.holdingId ?: uniqueHoldingIdBySymbol[tx.symbol.trim().uppercase(Locale.US)]
                return if (resolvedId != null && resolvedId > 0L) {
                    "H:$resolvedId"
                } else {
                    "A:${tx.symbol.trim().uppercase(Locale.US)}"
                }
            }

            fun resolveTxCurrency(tx: AssetTransaction): String {
                if (tx.assetClass == AssetClass.CASH) return tx.nativeCurrency.trim().uppercase(Locale.US)
                val symKey = tx.symbol.trim().uppercase(Locale.US)
                val hId = tx.holdingId ?: uniqueHoldingIdBySymbol[symKey]
                return (if (hId != null) effectiveCurrencyByHoldingId[hId] else null)
                    ?: effectiveCurrencyBySymbol[symKey]
                    ?: tx.nativeCurrency
            }

            val holdingAvgCostByKey = buildMap {
                currentHoldings.forEach { h ->
                    val cost = h.averageCostPerUnit
                    if (cost != null) {
                        if (h.assetClass == AssetClass.CASH) {
                            put("CASH:${h.nativeCurrency.uppercase(Locale.US)}", cost)
                        } else if (h.id > 0L) {
                            put("H:${h.id}", cost)
                            putIfAbsent("A:${h.symbol.uppercase(Locale.US)}", cost)
                        } else {
                            put("A:${h.symbol.uppercase(Locale.US)}", cost)
                        }
                    }
                }
            }

            val sortedTxs = transactions.sortedWith(compareBy<AssetTransaction> { it.timestampMillis }.thenBy { it.id })
            val positions = linkedMapOf<String, ReplayPosition>()
            var txIndex = 0
            var totalBuysCapitalDisplay = 0.0
            var foreignCashBuysDisplay = 0.0
            var totalRealizedCostBasisDisplay = 0.0
            val settledCashCostByCur = HashMap<String, Double>()
            val sameCurExternalCashQtyByCur = HashMap<String, Double>()
            val recycledCashQtyByCur = HashMap<String, Double>()
            val foreignCashFundedQtyByCur = HashMap<String, Double>()

            val lastBucketSec = buckets.last()
            val pnlTimeline = ArrayList<PnlTimelinePoint>(buckets.size)
            val ledgerTotalTimeline = ArrayList<HistoricalPoint>(buckets.size)

            // Returns the external TWR capital flow (excluding same-currency cash reserves)
            fun applyTxAndComputeTwrFlow(tx: AssetTransaction): Double {
                val posKey = txPosKey(tx)
                val symKey = tx.symbol.trim().uppercase(Locale.US)
                val resolvedCur = resolveTxCurrency(tx)
                val curUpper = resolvedCur.uppercase(Locale.US)
                val resolvedHoldingId = tx.holdingId ?: uniqueHoldingIdBySymbol[symKey]
                val pos = positions.getOrPut(posKey) {
                    ReplayPosition(
                        key = posKey,
                        symbol = if (tx.assetClass == AssetClass.CASH) "CASH-$curUpper" else symKey,
                        holdingId = resolvedHoldingId,
                        assetClass = tx.assetClass,
                        unitType = tx.unitType,
                        nativeCurrency = resolvedCur
                    )
                }
                pos.assetClass = tx.assetClass
                pos.unitType = tx.unitType
                pos.nativeCurrency = resolvedCur
                val isSameCur = curUpper.equals(displayCurrency.code, ignoreCase = true)
                val txSec = tx.timestampMillis / 1000L

                var twrFlowDisplay = 0.0
                if (tx.assetClass == AssetClass.CASH) {
                    val isForeignCash = !isSameCur
                    val txWithResolvedCur = if (tx.nativeCurrency.equals(resolvedCur, ignoreCase = true)) {
                        tx
                    } else {
                        tx.copy(nativeCurrency = resolvedCur)
                    }
                    when (tx.type) {
                        TransactionType.BUY -> {
                            val amtDisplay = convertTxDisplay(txWithResolvedCur, tx.quantity, resolvedCur)
                            pos.openQty += tx.quantity
                            if (isForeignCash && amtDisplay > 0.0) {
                                pos.openCostBasisDisplay += amtDisplay
                                pos.hasTrackedDisplayCost = true
                                foreignCashBuysDisplay += amtDisplay
                                foreignCashFundedQtyByCur[curUpper] = (foreignCashFundedQtyByCur[curUpper] ?: 0.0) + tx.quantity
                                twrFlowDisplay = amtDisplay
                            } else if (!isForeignCash) {
                                sameCurExternalCashQtyByCur[curUpper] = (sameCurExternalCashQtyByCur[curUpper] ?: 0.0) + tx.quantity
                            }
                        }
                        TransactionType.SELL -> {
                            val removed = tx.quantity.coerceAtMost(pos.openQty)
                            val isCashMove = isCashPurchaseDeduction(tx)
                            val proceedsDisplay = if (removed > 0.0) {
                                if (!ignoreFxChangesInGraph &&
                                    tx.counterCurrency.equals(displayCurrency.code, ignoreCase = true) &&
                                    tx.counterAmount != null && tx.counterAmount > 0.0
                                ) {
                                    tx.counterAmount * (removed / tx.quantity.coerceAtLeast(1e-8))
                                } else {
                                    convertAtTimestamp(
                                        amount = removed,
                                        fromCurrency = resolvedCur,
                                        toCurrency = displayCurrency.code,
                                        timestampSec = txSec,
                                        historicalFxRatesPerUsd = effectiveHistoricalFx,
                                        fallbackRatesPerUsd = fxRates
                                    )
                                }
                            } else 0.0

                            if (isForeignCash && pos.openQty > 1e-8 && removed > 0.0) {
                                val fraction = (removed / pos.openQty).coerceIn(0.0, 1.0)
                                val curSettledCost = settledCashCostByCur[curUpper] ?: 0.0
                                val settledSoldCost = curSettledCost * fraction
                                if (pos.hasTrackedDisplayCost && pos.openCostBasisDisplay > 0.0) {
                                    val costSoldDisplay = pos.openCostBasisDisplay * fraction
                                    val externalSoldCost = (costSoldDisplay - settledSoldCost).coerceAtLeast(0.0)
                                    // Spending foreign cash to buy a same-currency asset transfers exposure rather than realizing FX P&L
                                    if (!isCashMove) {
                                        val realized = proceedsDisplay - costSoldDisplay
                                        pos.realizedPnlDisplay += realized
                                        pos.realizedFxPnlDisplay += realized
                                        totalRealizedCostBasisDisplay += externalSoldCost
                                        foreignCashFundedQtyByCur[curUpper] = ((foreignCashFundedQtyByCur[curUpper] ?: 0.0) * (1.0 - fraction)).coerceAtLeast(0.0)
                                        recycledCashQtyByCur[curUpper] = ((recycledCashQtyByCur[curUpper] ?: 0.0) * (1.0 - fraction)).coerceAtLeast(0.0)
                                    }
                                    pos.openCostBasisDisplay = (pos.openCostBasisDisplay - costSoldDisplay).coerceAtLeast(0.0)
                                }
                                settledCashCostByCur[curUpper] = (curSettledCost - settledSoldCost).coerceAtLeast(0.0)
                                val scaleRemain = (1.0 - fraction).coerceIn(0.0, 1.0)
                                positions.values.forEach { other ->
                                    other.openCycleSettledForeignCostByCur[curUpper]?.let { c ->
                                        if (scaleRemain <= 1e-8) other.openCycleSettledForeignCostByCur.remove(curUpper)
                                        else other.openCycleSettledForeignCostByCur[curUpper] = c * scaleRemain
                                    }
                                    other.openCycleSettledForeignProceedsByCur[curUpper]?.let { p ->
                                        if (scaleRemain <= 1e-8) other.openCycleSettledForeignProceedsByCur.remove(curUpper)
                                        else other.openCycleSettledForeignProceedsByCur[curUpper] = p * scaleRemain
                                    }
                                }
                                twrFlowDisplay = -proceedsDisplay
                            } else if (!isForeignCash && !isCashMove && pos.openQty > 1e-8 && removed > 0.0) {
                                val fraction = (removed / pos.openQty).coerceIn(0.0, 1.0)
                                sameCurExternalCashQtyByCur[curUpper] = ((sameCurExternalCashQtyByCur[curUpper] ?: 0.0) * (1.0 - fraction)).coerceAtLeast(0.0)
                                recycledCashQtyByCur[curUpper] = ((recycledCashQtyByCur[curUpper] ?: 0.0) * (1.0 - fraction)).coerceAtLeast(0.0)
                            }
                            pos.openQty = (pos.openQty - tx.quantity).coerceAtLeast(0.0)
                            if (pos.openQty <= 1e-8) {
                                pos.openQty = 0.0
                                pos.openCostBasisDisplay = 0.0
                                settledCashCostByCur[curUpper] = 0.0
                                if (isForeignCash) {
                                    positions.values.forEach { other ->
                                        other.openCycleSettledForeignCostByCur.remove(curUpper)
                                        other.openCycleSettledForeignProceedsByCur.remove(curUpper)
                                    }
                                }
                            }
                        }
                    }
                } else {
                    when (tx.type) {
                        TransactionType.BUY -> {
                            pos.openQty += tx.quantity
                            if (tx.unitPriceNative > 0.0) {
                                val lotCostNative = if (tx.totalAmountNative > 0.0) tx.totalAmountNative else (tx.quantity * tx.unitPriceNative)
                                pos.openCostBasisNative += lotCostNative
                                pos.totalBuysCostNative += lotCostNative
                                pos.hasTrackedCost = true
                                val lotCostDisplay = convertTxDisplay(tx, lotCostNative, resolvedCur)
                                pos.openCostBasisDisplay += lotCostDisplay
                                pos.hasTrackedDisplayCost = true
                                if (lotCostDisplay > 0.0) {
                                    pos.cycleBuysDisplay += lotCostDisplay
                                }
                                val fundedFromCash = isCashFundedAssetBuy(tx)
                                if (!fundedFromCash) {
                                    totalBuysCapitalDisplay += lotCostDisplay
                                } else if (lotCostNative > 0.0) {
                                    if (isSameCur) {
                                        val extAvail = sameCurExternalCashQtyByCur[curUpper] ?: 0.0
                                        val usedExt = lotCostNative.coerceAtMost(extAvail)
                                        sameCurExternalCashQtyByCur[curUpper] = (extAvail - usedExt).coerceAtLeast(0.0)
                                        val remAfterExt = (lotCostNative - usedExt).coerceAtLeast(0.0)
                                        val recAvail = recycledCashQtyByCur[curUpper] ?: 0.0
                                        val usedRec = remAfterExt.coerceAtMost(recAvail)
                                        recycledCashQtyByCur[curUpper] = (recAvail - usedRec).coerceAtLeast(0.0)
                                        val uncovered = (remAfterExt - usedRec).coerceAtLeast(0.0)
                                        val externalShare = ((usedExt + uncovered) / lotCostNative).coerceIn(0.0, 1.0)
                                        totalBuysCapitalDisplay += lotCostDisplay * externalShare
                                    } else {
                                        val foreignAvail = foreignCashFundedQtyByCur[curUpper] ?: 0.0
                                        val usedForeign = lotCostNative.coerceAtMost(foreignAvail)
                                        foreignCashFundedQtyByCur[curUpper] = (foreignAvail - usedForeign).coerceAtLeast(0.0)
                                        val remAfterForeign = (lotCostNative - usedForeign).coerceAtLeast(0.0)
                                        val recAvail = recycledCashQtyByCur[curUpper] ?: 0.0
                                        val usedRec = remAfterForeign.coerceAtMost(recAvail)
                                        recycledCashQtyByCur[curUpper] = (recAvail - usedRec).coerceAtLeast(0.0)
                                        val uncovered = (remAfterForeign - usedRec).coerceAtLeast(0.0)
                                        if (uncovered > 1e-8) {
                                            val uncoveredShare = (uncovered / lotCostNative).coerceIn(0.0, 1.0)
                                            totalBuysCapitalDisplay += lotCostDisplay * uncoveredShare
                                        }
                                    }
                                }
                                twrFlowDisplay = if (fundedFromCash && !ignoreFxChangesInGraph) {
                                    convertAtTimestamp(
                                        amount = lotCostNative,
                                        fromCurrency = resolvedCur,
                                        toCurrency = displayCurrency.code,
                                        timestampSec = txSec,
                                        historicalFxRatesPerUsd = effectiveHistoricalFx,
                                        fallbackRatesPerUsd = fxRates
                                    )
                                } else {
                                    lotCostDisplay
                                }
                            }
                        }
                        TransactionType.SELL -> {
                            val soldQty = if (pos.openQty > 0.0) tx.quantity.coerceAtMost(pos.openQty) else tx.quantity
                            val proceedsNative = if (tx.totalAmountNative > 0.0) tx.totalAmountNative else (soldQty * tx.unitPriceNative)
                            val proceedsDisplay = convertTxDisplay(tx, proceedsNative, resolvedCur)
                            val isSameCurrency = isSameCur
                            val sellFx = if (isSameCurrency) {
                                1.0
                            } else if (proceedsNative > 1e-8 && proceedsDisplay > 0.0) {
                                proceedsDisplay / proceedsNative
                            } else {
                                convertAtTimestamp(1.0, resolvedCur, displayCurrency.code, txSec, effectiveHistoricalFx, fxRates)
                            }
                            val isCarriedToForeignCash = !isSameCurrency && tx.depositedToCash
                            var carriedCashCostDisplay = proceedsDisplay

                            if (pos.openQty > 1e-8 && soldQty > 0.0) {
                                val avgCost = if (pos.hasTrackedCost && pos.openCostBasisNative > 0.0) {
                                    pos.openCostBasisNative / pos.openQty
                                } else null
                                val pnlNative = tx.realizedPnlNative ?: avgCost?.let {
                                    (soldQty * tx.unitPriceNative) - (soldQty * it)
                                }
                                if (pnlNative != null) {
                                    pos.realizedPnlNative += pnlNative
                                }

                                val fraction = (soldQty / pos.openQty).coerceIn(0.0, 1.0)
                                val costSoldDisplay = if (pos.hasTrackedDisplayCost && pos.openCostBasisDisplay > 0.0) {
                                    pos.openCostBasisDisplay * fraction
                                } else null
                                val pnlDisplay = if (isSameCurrency && tx.realizedPnlNative != null) {
                                    tx.realizedPnlNative
                                } else if (isCarriedToForeignCash && pnlNative != null && costSoldDisplay != null) {
                                    // Proceeds stay in the same foreign currency: realize only asset gain, carry FX basis into cash
                                    pnlNative * sellFx
                                } else if (isCarriedToForeignCash && tx.realizedPnlNative != null) {
                                    tx.realizedPnlNative * sellFx
                                } else if (costSoldDisplay != null) {
                                    proceedsDisplay - costSoldDisplay
                                } else {
                                    tx.realizedPnlNative?.let {
                                        convertAtTimestamp(it, resolvedCur, displayCurrency.code, txSec, effectiveHistoricalFx, fxRates)
                                    }
                                }
                                if (pnlDisplay != null) {
                                    pos.realizedPnlDisplay += pnlDisplay
                                    totalRealizedCostBasisDisplay += costSoldDisplay ?: (proceedsDisplay - pnlDisplay).coerceAtLeast(0.0)
                                    if (isSameCurrency) {
                                        pos.realizedAssetPnlDisplay += pnlDisplay
                                    } else if (isCarriedToForeignCash) {
                                        val assetReal = (pnlNative ?: 0.0) * sellFx
                                        pos.realizedAssetPnlDisplay += assetReal
                                        if (costSoldDisplay != null && pnlNative != null) {
                                            carriedCashCostDisplay = (costSoldDisplay + assetReal).coerceAtLeast(0.0)
                                        }
                                    } else {
                                        val assetReal = (pnlNative ?: 0.0) * sellFx
                                        pos.realizedAssetPnlDisplay += assetReal
                                        pos.realizedFxPnlDisplay += (pnlDisplay - assetReal)
                                    }
                                }

                                if (avgCost != null) {
                                    pos.openCostBasisNative = (pos.openCostBasisNative - soldQty * avgCost).coerceAtLeast(0.0)
                                }
                                if (pos.hasTrackedDisplayCost) {
                                    pos.openCostBasisDisplay = (pos.openCostBasisDisplay * (1.0 - fraction)).coerceAtLeast(0.0)
                                }
                                pos.openQty = (pos.openQty - soldQty).coerceAtLeast(0.0)
                                if (pos.openQty <= 1e-8) {
                                    pos.openQty = 0.0
                                    pos.openCostBasisNative = 0.0
                                    pos.openCostBasisDisplay = 0.0
                                    pos.cycleBuysDisplay = 0.0
                                    pos.cycleProceedsDisplay = 0.0
                                    pos.openCycleSettledForeignCostByCur.clear()
                                    pos.openCycleSettledForeignProceedsByCur.clear()
                                } else if (proceedsDisplay > 0.0) {
                                    pos.cycleProceedsDisplay += proceedsDisplay
                                }
                            } else if (tx.realizedPnlNative != null) {
                                pos.realizedPnlNative += tx.realizedPnlNative
                                val realizedDisp = if (isCarriedToForeignCash) {
                                    tx.realizedPnlNative * sellFx
                                } else {
                                    convertAtTimestamp(
                                        amount = tx.realizedPnlNative,
                                        fromCurrency = resolvedCur,
                                        toCurrency = displayCurrency.code,
                                        timestampSec = txSec,
                                        historicalFxRatesPerUsd = effectiveHistoricalFx,
                                        fallbackRatesPerUsd = fxRates
                                    )
                                }
                                pos.realizedPnlDisplay += realizedDisp
                                totalRealizedCostBasisDisplay += (proceedsDisplay - realizedDisp).coerceAtLeast(0.0)
                                if (isSameCurrency) {
                                    pos.realizedAssetPnlDisplay += realizedDisp
                                } else if (isCarriedToForeignCash) {
                                    pos.realizedAssetPnlDisplay += tx.realizedPnlNative * sellFx
                                } else {
                                    val assetReal = tx.realizedPnlNative * sellFx
                                    pos.realizedAssetPnlDisplay += assetReal
                                    pos.realizedFxPnlDisplay += (realizedDisp - assetReal)
                                }
                            }

                            if (tx.depositedToCash && proceedsNative > 0.0) {
                                recycledCashQtyByCur[curUpper] = (recycledCashQtyByCur[curUpper] ?: 0.0) + proceedsNative
                                val cashCur = resolvedCur.uppercase(Locale.US)
                                val cashKey = "CASH:$cashCur"
                                val cashSym = "CASH-$cashCur"
                                val cashPos = positions.getOrPut(cashKey) {
                                    ReplayPosition(
                                        key = cashKey,
                                        symbol = cashSym,
                                        holdingId = null,
                                        assetClass = AssetClass.CASH,
                                        unitType = UnitType.CURRENCY_UNIT,
                                        nativeCurrency = cashCur
                                    )
                                }
                                cashPos.openQty += proceedsNative
                                if (!cashCur.equals(displayCurrency.code, ignoreCase = true)) {
                                    cashPos.openCostBasisDisplay += carriedCashCostDisplay
                                    cashPos.hasTrackedDisplayCost = true
                                    settledCashCostByCur[cashCur] = (settledCashCostByCur[cashCur] ?: 0.0) + carriedCashCostDisplay
                                    if (pos.openQty > 1e-8) {
                                        pos.openCycleSettledForeignCostByCur[cashCur] =
                                            (pos.openCycleSettledForeignCostByCur[cashCur] ?: 0.0) + carriedCashCostDisplay
                                        pos.openCycleSettledForeignProceedsByCur[cashCur] =
                                            (pos.openCycleSettledForeignProceedsByCur[cashCur] ?: 0.0) + proceedsDisplay
                                    }
                                    // Internal transfer into tracked foreign cash -> zero external TWR flow
                                    twrFlowDisplay = 0.0
                                } else {
                                    // Moving proceeds into idle display-currency cash exits TWR-tracked assets
                                    twrFlowDisplay = -proceedsDisplay
                                }
                            } else {
                                twrFlowDisplay = -proceedsDisplay
                            }
                        }
                    }
                }
                return twrFlowDisplay
            }

            fun currentCapitalDenom(): Double {
                return positions.values
                    .filter { it.openQty > 1e-8 && it.hasTrackedDisplayCost && it.openCostBasisDisplay > 0.0 }
                    .sumOf { it.openCostBasisDisplay }
            }

            data class EvalSnapshot(
                val valueDisplay: Double,
                val twrValueDisplay: Double,
                val unrealizedDisplay: Double,
                val realizedDisplay: Double,
                val assetPnlDisplay: Double,
                val fxPnlDisplay: Double,
                val realizedAssetPnlDisplay: Double,
                val realizedFxPnlDisplay: Double,
                val openCycleBuysDisplay: Double,
                val openCycleProceedsDisplay: Double,
                val openTrackedMarketValDisplay: Double
            )

            val evalNowSec = nowMillis / 1000L

            fun valueAtTimestamp(
                evalBucketSec: Long,
                unitDisplayOverrideByKey: Map<String, Double> = emptyMap()
            ): EvalSnapshot {
                val ratesAtEval = if (ignoreFxChangesInGraph || freezeIntradayFx || evalBucketSec >= lastBucketSec || effectiveHistoricalFx.isEmpty()) {
                    fxRates
                } else {
                    ratesAtTimestamp(evalBucketSec, effectiveHistoricalFx, fxRates, evalNowSec)
                }

                var valueDisplay = 0.0
                var twrValueDisplay = 0.0
                var unrealizedDisplay = 0.0
                var realizedDisplay = 0.0
                var totalAssetPnl = 0.0
                var totalFxPnl = 0.0
                var totalRealizedAssetPnl = 0.0
                var totalRealizedFxPnl = 0.0
                var openCycleBuysDisplay = 0.0
                var openCycleProceedsDisplay = 0.0
                var openTrackedMarketValDisplay = 0.0
                var settledCostDeductTotal = 0.0
                var settledProceedsDeductTotal = 0.0
                for (pos in positions.values) {
                    val cur = pos.nativeCurrency
                    val isSameCurrency = cur.equals(displayCurrency.code, ignoreCase = true)
                    if (pos.assetClass == AssetClass.CASH) {
                        if (pos.openQty > 1e-8) {
                            val overrideDispUnit = unitDisplayOverrideByKey[pos.key]
                            val cashValDisp = if (overrideDispUnit != null) {
                                pos.openQty * overrideDispUnit
                            } else {
                                CurrencyFormatter.convert(
                                    amount = pos.openQty,
                                    fromCurrency = cur,
                                    toCurrency = displayCurrency.code,
                                    ratesPerUsd = ratesAtEval
                                )
                            }
                            valueDisplay += cashValDisp
                            if (!isSameCurrency) {
                                twrValueDisplay += cashValDisp
                                if (pos.hasTrackedDisplayCost && pos.openCostBasisDisplay > 0.0) {
                                    val fxUnrealized = cashValDisp - pos.openCostBasisDisplay
                                    unrealizedDisplay += fxUnrealized
                                    totalFxPnl += fxUnrealized
                                    openCycleBuysDisplay += pos.openCostBasisDisplay
                                    openTrackedMarketValDisplay += cashValDisp
                                }
                            }
                        }
                        if (!isSameCurrency && abs(pos.realizedPnlDisplay) > 1e-8) {
                            realizedDisplay += pos.realizedPnlDisplay
                            totalRealizedAssetPnl += pos.realizedAssetPnlDisplay
                            totalRealizedFxPnl += pos.realizedFxPnlDisplay
                        }
                    } else {
                        if (pos.openQty > 1e-8) {
                            val overrideDispUnit = unitDisplayOverrideByKey[pos.key]
                            val avgCost = if (pos.openCostBasisNative > 0.0) {
                                pos.openCostBasisNative / pos.openQty
                            } else {
                                holdingAvgCostByKey[pos.key]
                            }
                            val unitPricePerEntered = resolveUnitPricePerEnteredUnit(
                                sym = pos.symbol,
                                holdingId = pos.holdingId,
                                assetClass = pos.assetClass,
                                unitType = pos.unitType,
                                bucketSec = evalBucketSec,
                                fallbackCostPerEnteredUnit = avgCost,
                                targetCurrency = cur
                            )
                            val marketValNative = pos.openQty * unitPricePerEntered
                            val marketValDisplay = if (overrideDispUnit != null) {
                                pos.openQty * overrideDispUnit
                            } else {
                                CurrencyFormatter.convert(
                                    amount = marketValNative,
                                    fromCurrency = cur,
                                    toCurrency = displayCurrency.code,
                                    ratesPerUsd = ratesAtEval
                                )
                            }
                            valueDisplay += marketValDisplay
                            twrValueDisplay += marketValDisplay
                            if (pos.hasTrackedDisplayCost && pos.openCostBasisDisplay > 0.0 && unitPricePerEntered > 0.0) {
                                val unreal = marketValDisplay - pos.openCostBasisDisplay
                                unrealizedDisplay += unreal
                                if (pos.cycleBuysDisplay > 0.0) {
                                    openCycleBuysDisplay += pos.cycleBuysDisplay
                                    openCycleProceedsDisplay += pos.cycleProceedsDisplay
                                    openTrackedMarketValDisplay += marketValDisplay
                                    settledCostDeductTotal += pos.openCycleSettledForeignCostByCur.values.sum()
                                    settledProceedsDeductTotal += pos.openCycleSettledForeignProceedsByCur.values.sum()
                                } else {
                                    openCycleBuysDisplay += pos.openCostBasisDisplay
                                    openTrackedMarketValDisplay += marketValDisplay
                                }
                                if (isSameCurrency) {
                                    totalAssetPnl += unreal
                                } else {
                                    val liveFx = CurrencyFormatter.convert(
                                        amount = 1.0,
                                        fromCurrency = cur,
                                        toCurrency = displayCurrency.code,
                                        ratesPerUsd = fxRates
                                    )
                                    val assetUnreal = (marketValNative - pos.openCostBasisNative) * liveFx
                                    val fxUnreal = unreal - assetUnreal
                                    totalAssetPnl += assetUnreal
                                    totalFxPnl += fxUnreal
                                }
                            }
                        }
                        if (abs(pos.realizedPnlDisplay) > 1e-8) {
                            realizedDisplay += pos.realizedPnlDisplay
                            totalRealizedAssetPnl += pos.realizedAssetPnlDisplay
                            totalRealizedFxPnl += pos.realizedFxPnlDisplay
                        }
                    }
                }
                if (settledCostDeductTotal > 0.0 || settledProceedsDeductTotal > 0.0) {
                    openCycleBuysDisplay = (openCycleBuysDisplay - settledCostDeductTotal).coerceAtLeast(0.0)
                    openCycleProceedsDisplay = (openCycleProceedsDisplay - settledProceedsDeductTotal).coerceAtLeast(0.0)
                }
                return EvalSnapshot(
                    valueDisplay = valueDisplay,
                    twrValueDisplay = twrValueDisplay,
                    unrealizedDisplay = unrealizedDisplay,
                    realizedDisplay = realizedDisplay,
                    assetPnlDisplay = totalAssetPnl,
                    fxPnlDisplay = totalFxPnl,
                    realizedAssetPnlDisplay = totalRealizedAssetPnl,
                    realizedFxPnlDisplay = totalRealizedFxPnl,
                    openCycleBuysDisplay = openCycleBuysDisplay,
                    openCycleProceedsDisplay = openCycleProceedsDisplay,
                    openTrackedMarketValDisplay = openTrackedMarketValDisplay
                )
            }

            var twrFactor = 1.0
            var periodTwrIndex = 1.0
            var hasActiveTwrCapital = false
            var prevTwrValueDisplay = 0.0

            fun hasAnyOpenTwrPosition(): Boolean = positions.values.any { pos ->
                pos.openQty > 1e-8 &&
                    (pos.assetClass != AssetClass.CASH || !pos.nativeCurrency.equals(displayCurrency.code, ignoreCase = true))
            }

            fun processTxBatch(batchTxs: List<AssetTransaction>) {
                if (batchTxs.isEmpty()) return
                val batchTs = batchTxs.first().timestampMillis
                val batchTsSec = batchTs / 1000L

                val unitDisplayOverrides = HashMap<String, Double>()
                for (tx in batchTxs) {
                    val posKey = txPosKey(tx)
                    val resolvedCur = resolveTxCurrency(tx)
                    if (tx.assetClass == AssetClass.CASH) {
                        if (!resolvedCur.equals(displayCurrency.code, ignoreCase = true) && tx.quantity > 0.0) {
                            val amtDisp = convertTxDisplay(tx.copy(nativeCurrency = resolvedCur), tx.quantity, resolvedCur)
                            if (amtDisp > 0.0) {
                                unitDisplayOverrides[posKey] = amtDisp / tx.quantity
                            }
                        }
                    } else if (tx.quantity > 0.0 && tx.unitPriceNative > 0.0) {
                        val lotAmtNative = if (tx.totalAmountNative > 0.0) tx.totalAmountNative else (tx.quantity * tx.unitPriceNative)
                        val fundedFromCash = isCashFundedAssetBuy(tx)
                        val amtDisp = if (tx.type == TransactionType.BUY && fundedFromCash && !ignoreFxChangesInGraph) {
                            convertAtTimestamp(
                                amount = lotAmtNative,
                                fromCurrency = resolvedCur,
                                toCurrency = displayCurrency.code,
                                timestampSec = batchTsSec,
                                historicalFxRatesPerUsd = effectiveHistoricalFx,
                                fallbackRatesPerUsd = fxRates
                            )
                        } else {
                            convertTxDisplay(tx, lotAmtNative, resolvedCur)
                        }
                        if (amtDisp > 0.0) {
                            unitDisplayOverrides[posKey] = amtDisp / tx.quantity
                        }
                    }
                }

                val preFlowTwrVal = if (hasActiveTwrCapital && prevTwrValueDisplay > 1e-8) {
                    valueAtTimestamp(batchTsSec, unitDisplayOverrides).twrValueDisplay
                } else 0.0

                if (hasActiveTwrCapital && prevTwrValueDisplay > 1e-8) {
                    val legFactor = (preFlowTwrVal / prevTwrValueDisplay).coerceAtLeast(0.0001)
                    twrFactor *= legFactor
                    periodTwrIndex *= legFactor
                }

                var batchTwrFlow = 0.0
                for (tx in batchTxs) {
                    batchTwrFlow += applyTxAndComputeTwrFlow(tx)
                }

                val hasOpen = hasAnyOpenTwrPosition()
                val postFlowTwrVal = if (hasOpen) (preFlowTwrVal + batchTwrFlow).coerceAtLeast(0.0) else 0.0
                if (postFlowTwrVal > 1e-8) {
                    prevTwrValueDisplay = postFlowTwrVal
                    hasActiveTwrCapital = true
                } else {
                    prevTwrValueDisplay = 0.0
                    hasActiveTwrCapital = false
                    twrFactor = 1.0
                }
            }

            // Pre-chart transactions (strictly before first bucket timestamp): chain batch-by-batch
            val firstBucketStartMs = buckets.first() * 1000L
            while (txIndex < sortedTxs.size && sortedTxs[txIndex].timestampMillis < firstBucketStartMs) {
                val batchTs = sortedTxs[txIndex].timestampMillis
                val batch = mutableListOf<AssetTransaction>()
                while (txIndex < sortedTxs.size && sortedTxs[txIndex].timestampMillis == batchTs) {
                    batch.add(sortedTxs[txIndex++])
                }
                processTxBatch(batch)
            }

            var lastEvalSnapshot: EvalSnapshot? = null
            for (bucketSec in buckets) {
                val rawBucketEnd = (bucketSec + bucketSeconds) * 1000L - 1L
                val bucketEndMs = if (bucketSec == lastBucketSec) maxOf(rawBucketEnd, nowMillis) else rawBucketEnd
                val periodTwrIndexBeforeBucket = periodTwrIndex

                while (txIndex < sortedTxs.size && sortedTxs[txIndex].timestampMillis <= bucketEndMs) {
                    val batchTs = sortedTxs[txIndex].timestampMillis
                    val batch = mutableListOf<AssetTransaction>()
                    while (txIndex < sortedTxs.size &&
                        sortedTxs[txIndex].timestampMillis == batchTs &&
                        sortedTxs[txIndex].timestampMillis <= bucketEndMs
                    ) {
                        batch.add(sortedTxs[txIndex++])
                    }
                    processTxBatch(batch)
                }

                val snap = valueAtTimestamp(bucketSec)
                lastEvalSnapshot = snap
                val valueDisplayAtBucket = snap.valueDisplay
                val endTwrVal = snap.twrValueDisplay
                val unrealizedDisplayAtBucket = snap.unrealizedDisplay
                val realizedDisplayAtBucket = snap.realizedDisplay

                if (hasActiveTwrCapital && prevTwrValueDisplay > 1e-8) {
                    val legFactor = (endTwrVal / prevTwrValueDisplay).coerceAtLeast(0.0001)
                    twrFactor *= legFactor
                    periodTwrIndex *= legFactor
                }
                prevTwrValueDisplay = if (hasActiveTwrCapital && endTwrVal > 1e-8) {
                    endTwrVal
                } else if (!hasAnyOpenTwrPosition()) {
                    hasActiveTwrCapital = false
                    twrFactor = 1.0
                    0.0
                } else {
                    endTwrVal
                }
                val bucketFactor = if (periodTwrIndexBeforeBucket > 1e-8) {
                    (periodTwrIndex / periodTwrIndexBeforeBucket).coerceAtLeast(0.0001)
                } else 1.0

                val bucketTotalReturn = unrealizedDisplayAtBucket + realizedDisplayAtBucket
                val bucketTotalAssetPnl = snap.assetPnlDisplay + snap.realizedAssetPnlDisplay
                val bucketTotalFxPnl = snap.fxPnlDisplay + snap.realizedFxPnlDisplay
                val bucketOpenCostDenom = currentCapitalDenom()
                val settledForeignCashCost = settledCashCostByCur.values.sum()
                val bucketCostDenom = (bucketOpenCostDenom + totalRealizedCostBasisDisplay - settledForeignCashCost).coerceAtLeast(0.0)
                val bucketReturnPct = when (effectiveReturnMode) {
                    ReturnCalculationMode.TWR -> (twrFactor - 1.0) * 100.0
                    ReturnCalculationMode.MWR -> {
                        if (includeRealizedPnl) {
                            if (bucketCostDenom > 0.0) {
                                (bucketTotalReturn / bucketCostDenom) * 100.0
                            } else 0.0
                        } else if (snap.openCycleBuysDisplay > 0.0) {
                            ((snap.openTrackedMarketValDisplay + snap.openCycleProceedsDisplay - snap.openCycleBuysDisplay) / snap.openCycleBuysDisplay) * 100.0
                        } else if (bucketCostDenom > 0.0) {
                            (bucketTotalReturn / bucketCostDenom) * 100.0
                        } else 0.0
                    }
                    ReturnCalculationMode.COST -> {
                        if (includeRealizedPnl) {
                            if (bucketCostDenom > 0.0) {
                                (bucketTotalReturn / bucketCostDenom) * 100.0
                            } else 0.0
                        } else if (bucketOpenCostDenom > 0.0) {
                            (unrealizedDisplayAtBucket / bucketOpenCostDenom) * 100.0
                        } else 0.0
                    }
                }

                ledgerTotalTimeline.add(HistoricalPoint(timestampSec = bucketSec, value = valueDisplayAtBucket))
                pnlTimeline.add(
                    PnlTimelinePoint(
                        timestampSec = bucketSec,
                        totalReturnDisplay = bucketTotalReturn,
                        unrealizedDisplay = unrealizedDisplayAtBucket,
                        realizedDisplay = realizedDisplayAtBucket,
                        assetPnlDisplay = bucketTotalAssetPnl,
                        fxPnlDisplay = bucketTotalFxPnl,
                        realizedAssetPnlDisplay = snap.realizedAssetPnlDisplay,
                        realizedFxPnlDisplay = snap.realizedFxPnlDisplay,
                        twrFactorAtPoint = twrFactor,
                        periodTwrIndexAtPoint = periodTwrIndex,
                        bucketFactor = bucketFactor,
                        returnPercentAtPoint = bucketReturnPct
                    )
                )
            }

            // If user toggles off trade-date replay, backtest current holdings across the whole period for Asset Value
            val totalTimeline = if (respectBuyDates && sortedTxs.isNotEmpty()) {
                ledgerTotalTimeline
            } else {
                buckets.map { bucketSec ->
                    val ratesAtEval = if (ignoreFxChangesInGraph || freezeIntradayFx || bucketSec >= lastBucketSec || effectiveHistoricalFx.isEmpty()) {
                        fxRates
                    } else {
                        ratesAtTimestamp(bucketSec, effectiveHistoricalFx, fxRates, evalNowSec)
                    }
                    val totalAtBucket = currentHoldings.sumOf { holding ->
                        val symKey = holding.symbol.uppercase(Locale.US)
                        val hId = holding.id.takeIf { it > 0L }
                        val cur = (hId?.let { effectiveCurrencyByHoldingId[it] }
                            ?: effectiveCurrencyBySymbol[symKey]
                            ?: holding.nativeCurrency)
                        val valueNative = if (holding.assetClass == AssetClass.CASH) {
                            holding.quantity
                        } else {
                            val unitPricePerEntered = (hId?.let { manualOverrideByHoldingId[it] } ?: holding.manualPriceOverride)
                                ?: resolveUnitPricePerEnteredUnit(
                                    sym = symKey,
                                    holdingId = hId,
                                    assetClass = holding.assetClass,
                                    unitType = holding.unitType,
                                    bucketSec = bucketSec,
                                    fallbackCostPerEnteredUnit = holding.averageCostPerUnit,
                                    targetCurrency = cur
                                )
                            holding.quantity * unitPricePerEntered
                        }
                        CurrencyFormatter.convert(valueNative, cur, displayCurrency.code, ratesAtEval)
                    }
                    HistoricalPoint(timestampSec = bucketSec, value = totalAtBucket)
                }
            }

            val firstNonZero = totalTimeline.firstOrNull { it.value > 0.0 }?.value ?: 0.0
            val lastVal = totalTimeline.lastOrNull()?.value ?: 0.0
            val periodChange = lastVal - firstNonZero
            val periodPct = if (firstNonZero > 0.0) (periodChange / firstNonZero) * 100.0 else 0.0

            val lastPnl = pnlTimeline.lastOrNull()
            val latestTotalReturn = lastPnl?.totalReturnDisplay ?: 0.0
            val latestUnrealized = lastPnl?.unrealizedDisplay ?: 0.0
            val latestRealized = lastPnl?.realizedDisplay ?: 0.0
            val latestAssetPnl = lastPnl?.assetPnlDisplay ?: 0.0
            val latestFxPnl = lastPnl?.fxPnlDisplay ?: 0.0
            val openCostDenom = currentCapitalDenom()
            val settledForeignCashCost = settledCashCostByCur.values.sum()
            val totalCostDenom = (openCostDenom + totalRealizedCostBasisDisplay - settledForeignCashCost).coerceAtLeast(0.0)
            val returnPct = when (effectiveReturnMode) {
                ReturnCalculationMode.TWR -> (twrFactor - 1.0) * 100.0
                ReturnCalculationMode.MWR -> {
                    if (includeRealizedPnl) {
                        if (totalCostDenom > 0.0) {
                            (latestTotalReturn / totalCostDenom) * 100.0
                        } else 0.0
                    } else {
                        val buys = lastEvalSnapshot?.openCycleBuysDisplay ?: 0.0
                        val proceeds = lastEvalSnapshot?.openCycleProceedsDisplay ?: 0.0
                        val marketVal = lastEvalSnapshot?.openTrackedMarketValDisplay ?: 0.0
                        if (buys > 0.0) {
                            ((marketVal + proceeds - buys) / buys) * 100.0
                        } else if (totalCostDenom > 0.0) {
                            (latestTotalReturn / totalCostDenom) * 100.0
                        } else 0.0
                    }
                }
                ReturnCalculationMode.COST -> {
                    if (includeRealizedPnl) {
                        if (totalCostDenom > 0.0) {
                            (latestTotalReturn / totalCostDenom) * 100.0
                        } else 0.0
                    } else if (openCostDenom > 0.0) {
                        (latestUnrealized / openCostDenom) * 100.0
                    } else 0.0
                }
            }

            return DualTimelineResult(
                totalTimeline = totalTimeline,
                pnlTimeline = pnlTimeline,
                periodChangeDisplay = periodChange,
                periodChangePercent = periodPct,
                latestTotalReturnDisplay = latestTotalReturn,
                latestUnrealizedPnlDisplay = latestUnrealized,
                latestRealizedPnlDisplay = latestRealized,
                latestAssetPnlDisplay = latestAssetPnl,
                latestFxPnlDisplay = latestFxPnl,
                latestReturnPercent = returnPct
            )
        }

        internal fun resolvePreviousClose(
            currentPrice: Double,
            previousClose: Double?,
            oneDayChartPreviousClose: Double?
        ): Double {
            return previousClose?.takeIf { it > 0.0 }
                ?: oneDayChartPreviousClose?.takeIf { it > 0.0 }
                ?: currentPrice
        }

        private val NEW_YORK_TZ: TimeZone = TimeZone.getTimeZone("America/New_York")

        private val CME_GLOBEX_COMMODITY_SYMBOLS = setOf(
            "GC=F", "MGC=F", "SI=F", "SIL=F", "HG=F", "PL=F", "PA=F", "ALI=F",
            "CL=F", "MCL=F", "QM=F", "BZ=F", "NG=F", "QG=F", "HO=F", "RB=F",
            "ZC=F", "ZW=F", "ZS=F", "ZL=F", "ZM=F", "LE=F", "GF=F", "HE=F"
        )

        private fun isGlobexOpenHourNewYork(epochSec: Long): Boolean {
            val cal = Calendar.getInstance(NEW_YORK_TZ).apply {
                timeInMillis = epochSec * 1000L
            }
            val day = cal.get(Calendar.DAY_OF_WEEK)
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            return when (day) {
                Calendar.SATURDAY -> false
                Calendar.SUNDAY -> hour >= 18
                Calendar.FRIDAY -> hour < 17
                // Mon-Thu: daily 60-minute COMEX/NYMEX maintenance & settlement break from 17:00 to 18:00 ET
                else -> hour != 17
            }
        }

        private fun isSpotMetalsFxOpenHourNewYork(epochSec: Long): Boolean {
            val cal = Calendar.getInstance(NEW_YORK_TZ).apply {
                timeInMillis = epochSec * 1000L
            }
            val day = cal.get(Calendar.DAY_OF_WEEK)
            val hour = cal.get(Calendar.HOUR_OF_DAY)
            return when (day) {
                Calendar.SATURDAY -> false
                Calendar.SUNDAY -> hour >= 17
                Calendar.FRIDAY -> hour < 17
                else -> true
            }
        }

        private fun isUsRegularSessionWindow(regStartSec: Long?, regEndSec: Long?): Boolean {
            if (regStartSec == null || regEndSec == null) return false
            val duration = regEndSec - regStartSec
            if (duration !in 7_200L..25_200L) return false
            val cal = Calendar.getInstance(NEW_YORK_TZ).apply {
                timeInMillis = regStartSec * 1000L
            }
            val startTod = cal.get(Calendar.HOUR_OF_DAY) * 3600 +
                cal.get(Calendar.MINUTE) * 60 +
                cal.get(Calendar.SECOND)
            // Standard NYSE/NASDAQ regular open is 09:30 America/New_York (34,200s)
            return kotlin.math.abs(startTod - 34_200) <= 300
        }

        private fun nyDayKey(epochSec: Long): Int {
            val cal = Calendar.getInstance(NEW_YORK_TZ).apply {
                timeInMillis = epochSec * 1000L
            }
            return cal.get(Calendar.YEAR) * 1000 + cal.get(Calendar.DAY_OF_YEAR)
        }

        private fun nySecondsOfDay(epochSec: Long): Int {
            val cal = Calendar.getInstance(NEW_YORK_TZ).apply {
                timeInMillis = epochSec * 1000L
            }
            return cal.get(Calendar.HOUR_OF_DAY) * 3600 +
                cal.get(Calendar.MINUTE) * 60 +
                cal.get(Calendar.SECOND)
        }

        private fun isUsOvernightHourNewYork(epochSec: Long): Boolean {
            val cal = Calendar.getInstance(NEW_YORK_TZ).apply {
                timeInMillis = epochSec * 1000L
            }
            val day = cal.get(Calendar.DAY_OF_WEEK)
            val tod = nySecondsOfDay(epochSec)
            return when (day) {
                Calendar.SATURDAY -> false
                Calendar.SUNDAY -> tod >= 72_000
                Calendar.FRIDAY -> tod < 14_400
                else -> tod < 14_400 || tod >= 72_000
            }
        }

        internal fun resolveSessionBadgeType(
            symbol: String?,
            assetClass: AssetClass?,
            encodedMarketState: String?,
            showExtendedHoursPrice: Boolean,
            hasExtendedPrice: Boolean = false
        ): ExtendedSessionBadgeType? {
            if (assetClass == AssetClass.CASH) return null
            val cleanSymbol = symbol?.trim()?.uppercase(Locale.US).orEmpty()
            if (CurrencyFormatter.isPerGramCommoditySymbol(cleanSymbol)) return null

            val is24hFuturesOrFx = cleanSymbol in CME_GLOBEX_COMMODITY_SYMBOLS ||
                cleanSymbol.endsWith("=F") ||
                cleanSymbol.endsWith("=X")
            if (is24hFuturesOrFx) {
                return ExtendedSessionBadgeType.MARKET_24H
            }

            if (!showExtendedHoursPrice) return null

            val parts = encodedMarketState?.split("|").orEmpty()
            val stateToken = parts.getOrNull(0)?.trim()?.uppercase(Locale.US).orEmpty()
            val regStart = parts.getOrNull(1)?.toLongOrNull()
            val regEnd = parts.getOrNull(2)?.toLongOrNull()
            val isExtendedEquity = (!cleanSymbol.contains('.') && assetClass != AssetClass.COMMODITY) ||
                isUsRegularSessionWindow(regStart, regEnd) ||
                stateToken in setOf("PRE", "PREPRE", "POST", "POSTPOST") ||
                hasExtendedPrice
            return if (isExtendedEquity) ExtendedSessionBadgeType.EXTENDED_PRE_POST else null
        }

        internal fun resolveMarketStatus(
            encodedMarketState: String?,
            nowSec: Long = System.currentTimeMillis() / 1000L,
            symbol: String? = null,
            assetClass: AssetClass? = null,
            fetchedAtSec: Long? = null
        ): MarketStatus? {
            val cleanSymbol = symbol?.trim()?.uppercase(Locale.US).orEmpty()
            val parts = encodedMarketState?.split("|").orEmpty()
            val stateToken = parts.getOrNull(0)?.trim()?.uppercase(Locale.US).orEmpty()

            val isGlobexCommodity = cleanSymbol in CME_GLOBEX_COMMODITY_SYMBOLS ||
                cleanSymbol.endsWith("=F") ||
                (assetClass == AssetClass.COMMODITY && cleanSymbol.isNotEmpty() && !cleanSymbol.endsWith("=X"))

            if (isGlobexCommodity) {
                if (!isGlobexOpenHourNewYork(nowSec)) {
                    return MarketStatus.CLOSED
                }
                val honorExchangeClosed = stateToken == "CLOSED" && (
                    fetchedAtSec == null ||
                        ((nowSec - fetchedAtSec) in 0L..7200L && isGlobexOpenHourNewYork(fetchedAtSec))
                    )
                return if (honorExchangeClosed) MarketStatus.CLOSED else MarketStatus.OPEN
            }

            if (cleanSymbol.endsWith("=X")) {
                if (!isSpotMetalsFxOpenHourNewYork(nowSec)) {
                    return MarketStatus.CLOSED
                }
                val honorExchangeClosed = stateToken == "CLOSED" && (
                    fetchedAtSec == null ||
                        ((nowSec - fetchedAtSec) in 0L..7200L && isSpotMetalsFxOpenHourNewYork(fetchedAtSec))
                    )
                return if (honorExchangeClosed) MarketStatus.CLOSED else MarketStatus.OPEN
            }

            if (encodedMarketState.isNullOrBlank()) return null

            val regStart = parts.getOrNull(1)?.toLongOrNull()
            val regEnd = parts.getOrNull(2)?.toLongOrNull()
            val isUsEquity = assetClass != AssetClass.CASH &&
                !cleanSymbol.contains('.') &&
                (isUsRegularSessionWindow(regStart, regEnd) ||
                    (regStart == null && regEnd == null && (assetClass == AssetClass.STOCK || assetClass == AssetClass.ETF)))
            val isStaleCachedUsEquity = isUsEquity &&
                fetchedAtSec != null &&
                (nowSec - fetchedAtSec) > 180L
            // Only a CLOSED quote observed during regular NYSE/NASDAQ hours (09:30-16:00 ET) proves a market holiday.
            val sameDayHolidayClosure = isUsEquity &&
                stateToken == "CLOSED" &&
                fetchedAtSec != null &&
                nyDayKey(fetchedAtSec) == nyDayKey(nowSec) &&
                nySecondsOfDay(fetchedAtSec) in 34_200 until 57_600
            val regDayAfterNow = isUsEquity &&
                regStart != null &&
                nyDayKey(regStart) > nyDayKey(nowSec)

            if (isStaleCachedUsEquity) {
                val nowCal = Calendar.getInstance(NEW_YORK_TZ).apply {
                    timeInMillis = nowSec * 1000L
                }
                val nowDay = nowCal.get(Calendar.DAY_OF_WEEK)
                val nowTod = nySecondsOfDay(nowSec)
                if (nowDay == Calendar.SATURDAY) {
                    return MarketStatus.CLOSED
                }
                if (nowDay == Calendar.SUNDAY) {
                    return if (nowTod >= 72_000) MarketStatus.OVERNIGHT else MarketStatus.CLOSED
                }
                if (sameDayHolidayClosure || regDayAfterNow) {
                    return MarketStatus.CLOSED
                }
                if (regStart != null && regEnd != null && nyDayKey(nowSec) == nyDayKey(regStart)) {
                    return when {
                        nowSec < regStart -> if (nowTod >= 14_400) MarketStatus.PRE_MARKET else MarketStatus.OVERNIGHT
                        nowSec <= regEnd -> MarketStatus.OPEN
                        nowTod < 72_000 -> MarketStatus.POST_MARKET
                        else -> if (isUsOvernightHourNewYork(nowSec)) MarketStatus.OVERNIGHT else MarketStatus.CLOSED
                    }
                }
                return when {
                    nowTod < 14_400 -> if (isUsOvernightHourNewYork(nowSec)) MarketStatus.OVERNIGHT else MarketStatus.CLOSED
                    nowTod < 34_200 -> MarketStatus.PRE_MARKET
                    nowTod < 57_600 -> MarketStatus.OPEN
                    nowTod < 72_000 -> MarketStatus.POST_MARKET
                    else -> if (isUsOvernightHourNewYork(nowSec)) MarketStatus.OVERNIGHT else MarketStatus.CLOSED
                }
            }

            return when (stateToken) {
                "REGULAR", "OPEN" -> MarketStatus.OPEN
                "PRE", "PREPRE" -> MarketStatus.PRE_MARKET
                "POST", "POSTPOST" -> MarketStatus.POST_MARKET
                "CLOSED" -> {
                    if (isUsEquity && !sameDayHolidayClosure) {
                        val nowCal = Calendar.getInstance(NEW_YORK_TZ).apply {
                            timeInMillis = nowSec * 1000L
                        }
                        val nowDay = nowCal.get(Calendar.DAY_OF_WEEK)
                        val nowTod = nySecondsOfDay(nowSec)
                        val isWeekday = nowDay in Calendar.MONDAY..Calendar.FRIDAY
                        when {
                            isUsOvernightHourNewYork(nowSec) -> MarketStatus.OVERNIGHT
                            !regDayAfterNow && isWeekday && nowTod in 14_400 until 34_200 -> MarketStatus.PRE_MARKET
                            !regDayAfterNow && isWeekday && nowTod in 57_600 until 72_000 -> MarketStatus.POST_MARKET
                            else -> MarketStatus.CLOSED
                        }
                    } else {
                        MarketStatus.CLOSED
                    }
                }
                else -> {
                    if (regStart != null && regEnd != null && regEnd > regStart) {
                        if (nowSec in regStart..regEnd) MarketStatus.OPEN else MarketStatus.CLOSED
                    } else null
                }
            }
        }

        internal fun extractExtendedHoursPrice(
            marketState: String?,
            regularMarketPrice: Double,
            regularMarketTimeSec: Long?,
            regularStartSec: Long?,
            regularEndSec: Long?,
            preMarketPrice: Double?,
            postMarketPrice: Double?,
            timestamps: List<Long>,
            closes: List<Double?>
        ): Double? {
            val state = marketState?.trim()?.uppercase(Locale.US).orEmpty()
            when (state) {
                "PRE", "PREPRE" -> preMarketPrice?.takeIf { it > 0.0 }?.let { return it }
                "POST", "POSTPOST" -> postMarketPrice?.takeIf { it > 0.0 }?.let { return it }
            }

            val latestExtendedCandle = timestamps.zip(closes)
                .lastOrNull { (ts, close) ->
                    if (close == null || close <= 0.0) return@lastOrNull false
                    when {
                        state in setOf("POST", "POSTPOST", "CLOSED") && regularEndSec != null && regularEndSec > 0L ->
                            ts >= regularEndSec || (regularMarketTimeSec != null && regularMarketTimeSec > 0L && ts > regularMarketTimeSec)
                        regularMarketTimeSec != null && regularMarketTimeSec > 0L ->
                            ts > regularMarketTimeSec
                        regularStartSec != null && regularEndSec != null && regularEndSec > regularStartSec ->
                            ts < regularStartSec || ts > regularEndSec
                        else -> false
                    }
                }
                ?.second

            if (latestExtendedCandle != null) return latestExtendedCandle

            if (state != "REGULAR" && state != "OPEN" && state != "PRE" && state != "PREPRE") {
                return postMarketPrice?.takeIf { it > 0.0 } ?: preMarketPrice?.takeIf { it > 0.0 }
            }
            return null
        }

        internal fun isTimestampOutsideRegularHours(
            timestampSec: Long,
            regularStartSec: Long?,
            regularEndSec: Long?,
            exchangeTimezoneName: String?,
            regularWindows: List<TradingSessionWindow> = emptyList()
        ): Boolean {
            if (regularWindows.isNotEmpty()) {
                val hasContinuousSession = regularWindows.all { (it.endSec - it.startSec) >= 79_200L }
                if (hasContinuousSession) return false
                return regularWindows.none { w ->
                    (w.endSec - w.startSec) > 0L && timestampSec >= w.startSec && timestampSec < w.endSec
                }
            }
            if (regularStartSec == null || regularEndSec == null) return false
            val sessionLen = regularEndSec - regularStartSec
            // Continuous (~22h+) markets such as Globex commodities do not use pre/post grey shading
            if (sessionLen <= 0L || sessionLen >= 79_200L) return false

            val tz = exchangeTimezoneName?.trim()?.takeIf { it.isNotEmpty() }?.let {
                TimeZone.getTimeZone(it)
            } ?: TimeZone.getTimeZone("America/New_York")

            fun secondsOfDay(epochSec: Long): Int {
                val cal = Calendar.getInstance(tz).apply { timeInMillis = epochSec * 1000L }
                return cal.get(Calendar.HOUR_OF_DAY) * 3600 +
                    cal.get(Calendar.MINUTE) * 60 +
                    cal.get(Calendar.SECOND)
            }

            val tsCal = Calendar.getInstance(tz).apply { timeInMillis = timestampSec * 1000L }
            val day = tsCal.get(Calendar.DAY_OF_WEEK)
            if (day == Calendar.SATURDAY || day == Calendar.SUNDAY) return true

            val startTod = secondsOfDay(regularStartSec)
            val endTod = secondsOfDay(regularEndSec)
            val tsTod = secondsOfDay(timestampSec)
            return if (startTod <= endTod) {
                tsTod < startTod || tsTod >= endTod
            } else {
                tsTod >= endTod && tsTod < startTod
            }
        }

        internal fun computeChartExtendedHoursOverlay(
            history: SymbolHistoryWithMeta,
            points: List<HistoricalPoint>,
            scaleFactor: Double = 1.0
        ): ChartExtendedHoursOverlay? {
            if (points.size < 2) return null
            val outsideFlags = points.map { pt ->
                isTimestampOutsideRegularHours(
                    timestampSec = pt.timestampSec,
                    regularStartSec = history.regularStartSec,
                    regularEndSec = history.regularEndSec,
                    exchangeTimezoneName = history.exchangeTimezoneName,
                    regularWindows = history.regularWindows
                )
            }
            val baseline = history.regularCloseBaselineNative?.takeIf { it > 0.0 }?.let { it * scaleFactor }
            if (outsideFlags.none { it }) return null
            return ChartExtendedHoursOverlay(
                isOutsideRegularHours = outsideFlags,
                regularCloseBaselineValue = baseline
            )
        }

        private fun buildPortfolioExtendedHoursOverlay(
            symbolHistoriesMeta: Map<String, SymbolHistoryWithMeta>,
            totalTimeline: List<HistoricalPoint>,
            latestUnrealizedPnlDisplay: Double
        ): ChartExtendedHoursOverlay? {
            if (totalTimeline.size < 2) return null
            val sessionMetas = symbolHistoriesMeta.values.filter { meta ->
                if (meta.regularWindows.isNotEmpty()) {
                    meta.regularWindows.any { (it.endSec - it.startSec) in 1L..79_199L }
                } else {
                    val s = meta.regularStartSec
                    val e = meta.regularEndSec
                    s != null && e != null && (e - s) in 1L..79_199L
                }
            }

            val outsideFlags = if (sessionMetas.isNotEmpty()) {
                totalTimeline.map { pt ->
                    sessionMetas.all { meta ->
                        isTimestampOutsideRegularHours(
                            timestampSec = pt.timestampSec,
                            regularStartSec = meta.regularStartSec,
                            regularEndSec = meta.regularEndSec,
                            exchangeTimezoneName = meta.exchangeTimezoneName,
                            regularWindows = meta.regularWindows
                        )
                    }
                }
            } else emptyList()

            val latestAssetVal = totalTimeline.lastOrNull()?.value ?: 0.0
            val totalCostBasis = latestAssetVal - latestUnrealizedPnlDisplay
            val baseline = totalCostBasis.takeIf { it > 0.0 }
            if (baseline == null && outsideFlags.none { it }) return null

            return ChartExtendedHoursOverlay(
                isOutsideRegularHours = outsideFlags,
                regularCloseBaselineValue = baseline
            )
        }

        private fun resolveEffectiveQuotePrice(
            quote: CachedQuoteEntity?,
            includeExtendedHours: Boolean,
            assetClass: AssetClass? = null,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): Double? {
            if (quote == null) return null
            val extPrice = quote.extendedPriceNative?.takeIf { it > 0.0 }
            val resolvedStatus = resolveMarketStatus(
                encodedMarketState = quote.marketState,
                nowSec = nowSec,
                symbol = quote.symbol,
                assetClass = assetClass,
                fetchedAtSec = quote.fetchedAt / 1000L
            )
            val isOutsideSession = resolvedStatus == MarketStatus.PRE_MARKET ||
                resolvedStatus == MarketStatus.POST_MARKET ||
                resolvedStatus == MarketStatus.OVERNIGHT ||
                resolvedStatus == MarketStatus.CLOSED
            val useExtended = includeExtendedHours &&
                extPrice != null &&
                isOutsideSession
            return if (useExtended) extPrice else quote.priceNative
        }

        private fun findLatestPriceAtOrBefore(
            sortedPoints: List<HistoricalPoint>,
            bucketSec: Long
        ): Double? {
            if (sortedPoints.isEmpty()) return null
            var lo = 0
            var hi = sortedPoints.lastIndex
            var ansIdx = -1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (sortedPoints[mid].timestampSec <= bucketSec) {
                    ansIdx = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            return if (ansIdx >= 0) sortedPoints[ansIdx].value else sortedPoints[0].value
        }

        internal data class IndonesianGoldSelection(
            val sellPricePerGram: Double,
            val buybackPricePerGram: Double,
            val hasExplicitBuyback: Boolean,
            val matchedMaterialType: String,
            val matchedWeightGrams: Double
        )

        private data class GoldCandidate(
            val item: LogamMuliaItem,
            val weight: Double,
            val sellPerGram: Double,
            val buybackPerGram: Double,
            val hasExplicitBuyback: Boolean
        )

        internal fun selectBestIndonesianGoldQuote(
            symbol: String,
            items: List<LogamMuliaItem>
        ): IndonesianGoldSelection? {
            if (items.isEmpty()) return null
            val cleanSym = symbol.trim().uppercase(Locale.US)
            val validItems = items.mapNotNull { item ->
                val cur = item.currency?.trim()?.uppercase(Locale.US)
                if (!cur.isNullOrEmpty() && cur != "IDR") return@mapNotNull null
                val weight = item.weight?.takeIf { it.isFinite() && it > 0.0 } ?: return@mapNotNull null
                val sellPerGram = item.sellPrice
                    ?.takeIf { it.isFinite() && it > 0.0 }
                    ?.div(weight)
                    ?.takeIf { it >= 500_000.0 }
                val explicitBuybackPerGram = item.buybackPrice
                    ?.takeIf { it.isFinite() && it > 0.0 }
                    ?.div(weight)
                    ?.takeIf { it >= 500_000.0 }
                val effectiveBuybackPerGram = explicitBuybackPerGram ?: sellPerGram ?: return@mapNotNull null
                val effectiveSellPerGram = sellPerGram ?: effectiveBuybackPerGram
                GoldCandidate(
                    item = item,
                    weight = weight,
                    sellPerGram = effectiveSellPerGram,
                    buybackPerGram = effectiveBuybackPerGram,
                    hasExplicitBuyback = explicitBuybackPerGram != null
                )
            }
            if (validItems.isEmpty()) return null

            fun brandTier(item: LogamMuliaItem): Int {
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

            val candidates = validItems
                .map { it to brandTier(it.item) }
                .filter { it.second < 99 }
                .ifEmpty {
                    if (cleanSym.startsWith("ANTAM") || cleanSym.startsWith("UBS") || cleanSym.startsWith("GALERI")) {
                        return null
                    }
                    validItems.map { it to 50 }
                }

            val best = candidates.minWithOrNull(
                compareBy<Pair<GoldCandidate, Int>>(
                    { !it.first.hasExplicitBuyback },
                    { it.second },
                    { kotlin.math.abs(it.first.weight - 1.0) > 1e-6 },
                    { it.first.weight < 1.0 },
                    { kotlin.math.abs(it.first.weight - 1.0) }
                )
            )?.first ?: return null

            return IndonesianGoldSelection(
                sellPricePerGram = best.sellPerGram,
                buybackPricePerGram = best.buybackPerGram,
                hasExplicitBuyback = best.hasExplicitBuyback,
                matchedMaterialType = best.item.materialType.orEmpty(),
                matchedWeightGrams = best.weight
            )
        }

        internal data class EffectiveMovementWindow(
            val fetchTimeframe: ChartTimeframe,
            val axisTimeframe: ChartTimeframe,
            val bucketSeconds: Long,
            val useMonthlyBucketStart: Boolean,
            val clampStartSec: Long?,
            val isClampedToInception: Boolean,
            val coversSinceInception: Boolean = false
        )

        internal fun resolvePortfolioInceptionMillis(
            holdings: List<Holding>,
            transactions: List<AssetTransaction>
        ): Long? {
            val trackedTimes = buildList {
                transactions.forEach { add(it.timestampMillis) }
                holdings.forEach { h -> h.buyDateMillis?.let { add(it) } }
            }
            return trackedTimes.minOrNull()
                ?: holdings.minOfOrNull { it.updatedAt }
        }

        private fun defaultBucketSecondsFor(timeframe: ChartTimeframe): Long = when (timeframe) {
            ChartTimeframe.ONE_DAY -> 900L
            ChartTimeframe.FIVE_DAYS -> 3600L
            ChartTimeframe.MONTH, ChartTimeframe.QUARTER, ChartTimeframe.YTD -> 86400L
            ChartTimeframe.YEAR, ChartTimeframe.FIVE_YEARS -> 7L * 86400L
            ChartTimeframe.ALL -> 30L * 86400L
        }

        internal fun resolveEffectiveMovementWindow(
            requestedTimeframe: ChartTimeframe,
            respectBuyDates: Boolean,
            inceptionMillis: Long?,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): EffectiveMovementWindow {
            if (!respectBuyDates || inceptionMillis == null) {
                val requestedStartSec = chartWindowStartSec(requestedTimeframe, nowSec)
                val coversInception = requestedTimeframe == ChartTimeframe.ALL ||
                    (inceptionMillis != null && requestedStartSec <= (inceptionMillis / 1000L).coerceAtMost(nowSec))
                return EffectiveMovementWindow(
                    fetchTimeframe = requestedTimeframe,
                    axisTimeframe = requestedTimeframe,
                    bucketSeconds = defaultBucketSecondsFor(requestedTimeframe),
                    useMonthlyBucketStart = requestedTimeframe == ChartTimeframe.ALL,
                    clampStartSec = null,
                    isClampedToInception = false,
                    coversSinceInception = coversInception
                )
            }

            val inceptionSec = (inceptionMillis / 1000L).coerceAtMost(nowSec)
            val requestedStartSec = chartWindowStartSec(requestedTimeframe, nowSec)
            val coversInception = requestedStartSec <= inceptionSec || requestedTimeframe == ChartTimeframe.ALL
            val isClamped = requestedStartSec < inceptionSec
            if (!isClamped) {
                return EffectiveMovementWindow(
                    fetchTimeframe = requestedTimeframe,
                    axisTimeframe = requestedTimeframe,
                    bucketSeconds = defaultBucketSecondsFor(requestedTimeframe),
                    useMonthlyBucketStart = requestedTimeframe == ChartTimeframe.ALL,
                    clampStartSec = null,
                    isClampedToInception = false,
                    coversSinceInception = coversInception
                )
            }

            val spanSec = (nowSec - inceptionSec).coerceAtLeast(60L)
            val daySec = 86_400L
            val fetchTimeframe = when {
                spanSec <= 18L * 3600L -> ChartTimeframe.ONE_DAY
                spanSec <= 4L * daySec -> ChartTimeframe.FIVE_DAYS
                spanSec <= 25L * daySec -> ChartTimeframe.MONTH
                spanSec <= 85L * daySec -> ChartTimeframe.QUARTER
                spanSec <= 350L * daySec -> ChartTimeframe.YEAR
                spanSec <= 4L * 365L * daySec + 300L * daySec -> ChartTimeframe.FIVE_YEARS
                else -> ChartTimeframe.ALL
            }
            val axisTimeframe = when {
                spanSec <= daySec -> ChartTimeframe.ONE_DAY
                spanSec <= 5L * daySec -> ChartTimeframe.FIVE_DAYS
                spanSec <= 32L * daySec -> ChartTimeframe.MONTH
                spanSec <= 95L * daySec -> ChartTimeframe.QUARTER
                spanSec <= 370L * daySec -> ChartTimeframe.YEAR
                spanSec <= 5L * 365L * daySec -> ChartTimeframe.FIVE_YEARS
                else -> ChartTimeframe.ALL
            }

            return EffectiveMovementWindow(
                fetchTimeframe = fetchTimeframe,
                axisTimeframe = axisTimeframe,
                bucketSeconds = defaultBucketSecondsFor(axisTimeframe),
                useMonthlyBucketStart = axisTimeframe == ChartTimeframe.ALL,
                clampStartSec = inceptionSec,
                isClampedToInception = true,
                coversSinceInception = true
            )
        }

        internal fun clampBucketsToInception(
            rawBuckets: List<Long>,
            inceptionSec: Long?,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): List<Long> {
            if (inceptionSec == null) return rawBuckets
            val startSec = inceptionSec.coerceAtMost(nowSec)
            val result = rawBuckets.filter { it >= startSec }.toMutableList()
            if (result.isEmpty() || result.first() > startSec) {
                result.add(0, startSec)
            }
            if (result.last() < nowSec) {
                result.add(nowSec)
            }
            if (result.size < 2) {
                result.add(startSec + 60L)
            }
            return result.distinct().sorted()
        }

        internal fun chartWindowStartSec(timeframe: ChartTimeframe, nowSec: Long): Long {
            val daySec = 86_400L
            return when (timeframe) {
                ChartTimeframe.ONE_DAY -> nowSec - daySec
                ChartTimeframe.FIVE_DAYS -> nowSec - 5L * daySec
                ChartTimeframe.MONTH -> nowSec - 30L * daySec
                ChartTimeframe.QUARTER -> nowSec - 90L * daySec
                ChartTimeframe.YTD -> {
                    val cal = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta"), Locale.US)
                    cal.timeInMillis = nowSec * 1000L
                    cal.set(Calendar.MONTH, Calendar.JANUARY)
                    cal.set(Calendar.DAY_OF_MONTH, 1)
                    cal.set(Calendar.HOUR_OF_DAY, 0)
                    cal.set(Calendar.MINUTE, 0)
                    cal.set(Calendar.SECOND, 0)
                    cal.set(Calendar.MILLISECOND, 0)
                    cal.timeInMillis / 1000L
                }
                ChartTimeframe.YEAR -> nowSec - 365L * daySec
                ChartTimeframe.FIVE_YEARS -> nowSec - 5L * 365L * daySec
                ChartTimeframe.ALL -> 0L
            }
        }

        internal fun buildIndonesianGoldSeries(
            realHistory: List<HistoricalPoint>,
            rawSynthetic: List<HistoricalPoint>,
            liveAnchor: Double?,
            prevClose: Double?,
            timeframe: ChartTimeframe,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): List<HistoricalPoint> {
            val cleanReal = realHistory
                .filter { it.timestampSec > 0L && it.value.isFinite() && it.value >= 500_000.0 }
                .sortedBy { it.timestampSec }
                .distinctBy { it.timestampSec }
            val validLiveAnchor = liveAnchor?.takeIf { it.isFinite() && it >= 500_000.0 }
            val validPrevClose = prevClose?.takeIf { it.isFinite() && it >= 500_000.0 }
            val cleanSynth = rawSynthetic
                .filter { it.timestampSec > 0L && it.value.isFinite() && it.value > 0.0 }
                .sortedBy { it.timestampSec }

            fun anchoredSyntheticFallback(): List<HistoricalPoint> {
                if (cleanSynth.isEmpty()) {
                    return if (validPrevClose != null && validLiveAnchor != null) {
                        listOf(
                            HistoricalPoint(nowSec - 86_400L, validPrevClose),
                            HistoricalPoint(nowSec, validLiveAnchor)
                        )
                    } else {
                        emptyList()
                    }
                }
                return if (validLiveAnchor != null) {
                    val lastSynth = cleanSynth.last().value
                    val factor = if (lastSynth > 0.0) (validLiveAnchor / lastSynth).coerceIn(0.5, 2.0) else 1.0
                    cleanSynth.map { it.copy(value = it.value * factor) }
                } else {
                    cleanSynth
                }
            }

            if (timeframe == ChartTimeframe.ONE_DAY) {
                if (validPrevClose != null && validLiveAnchor != null) {
                    val todayKey = LogamMuliaHistoryParser.jakartaDayKey(nowSec)
                    val windowStart = nowSec - 86_400L
                    val result = mutableListOf(HistoricalPoint(windowStart, validPrevClose))
                    cleanReal.filter { pt ->
                        pt.timestampSec > windowStart &&
                            pt.timestampSec < nowSec - 60L &&
                            LogamMuliaHistoryParser.jakartaDayKey(pt.timestampSec) == todayKey
                    }.forEach { result.add(it) }
                    result.add(HistoricalPoint(nowSec, validLiveAnchor))
                    return result.distinctBy { it.timestampSec }.sortedBy { it.timestampSec }
                }
                val cutoff1d = nowSec - 36L * 3600L
                val recentIntraday = cleanReal.filter { it.timestampSec in cutoff1d..nowSec }
                if (recentIntraday.size >= 2) {
                    val out = recentIntraday.toMutableList()
                    if (validLiveAnchor != null && out.last().timestampSec < nowSec - 60L) {
                        out.add(HistoricalPoint(nowSec, validLiveAnchor))
                    }
                    return out
                }
                return anchoredSyntheticFallback()
            }

            if (cleanReal.isEmpty()) {
                return anchoredSyntheticFallback()
            }

            val realWithLive = cleanReal.toMutableList()
            if (validLiveAnchor != null) {
                val last = realWithLive.last()
                if (last.timestampSec < nowSec - 60L) {
                    realWithLive.add(HistoricalPoint(nowSec, validLiveAnchor))
                } else {
                    realWithLive[realWithLive.lastIndex] = HistoricalPoint(last.timestampSec, validLiveAnchor)
                }
            }

            val windowStartSec = chartWindowStartSec(timeframe, nowSec)
            val earliestReal = realWithLive.first()

            if (windowStartSec > 0L && earliestReal.timestampSec <= windowStartSec + 3L * 86_400L) {
                val inWindow = realWithLive.filter { it.timestampSec >= windowStartSec }.toMutableList()
                val prior = realWithLive.lastOrNull { it.timestampSec < windowStartSec }
                if (prior != null && (inWindow.isEmpty() || inWindow.first().timestampSec > windowStartSec)) {
                    inWindow.add(0, prior.copy(timestampSec = windowStartSec))
                }
                if (inWindow.size >= 2) {
                    return inWindow.distinctBy { it.timestampSec }.sortedBy { it.timestampSec }
                }
            }

            val earlierSynth = cleanSynth.filter { pt ->
                pt.timestampSec < earliestReal.timestampSec &&
                    (windowStartSec == 0L || pt.timestampSec >= windowStartSec)
            }
            if (earlierSynth.isNotEmpty()) {
                val refSynth = cleanSynth.lastOrNull { it.timestampSec <= earliestReal.timestampSec }?.value
                    ?: earlierSynth.last().value
                val factor = if (refSynth > 0.0) (earliestReal.value / refSynth).coerceIn(0.3, 3.0) else 1.0
                val scaledBackfill = earlierSynth.map { it.copy(value = it.value * factor) }
                return (scaledBackfill + realWithLive).distinctBy { it.timestampSec }.sortedBy { it.timestampSec }
            }

            val filtered = if (windowStartSec > 0L) {
                realWithLive.filter { it.timestampSec >= windowStartSec }.ifEmpty { realWithLive }
            } else {
                realWithLive
            }
            return filtered.distinctBy { it.timestampSec }.sortedBy { it.timestampSec }
        }

        internal fun isHistoricalFxLikelyInverted(currencyCode: String, latestRatePerUsd: Double): Boolean {
            val cur = currencyCode.trim().uppercase(Locale.US)
            if (cur == "USD" || !latestRatePerUsd.isFinite() || latestRatePerUsd <= 0.0) return false
            val ref = CurrencyFormatter.defaultFallbackRatePerUsd(cur)
            if (ref <= 0.0) return false
            val inv = 1.0 / latestRatePerUsd
            val rawRel = abs(latestRatePerUsd - ref) / ref
            val invRel = abs(inv - ref) / ref
            return invRel < 0.25 && rawRel > 0.12 && rawRel > invRel * 2.5
        }

        internal fun lookupHistoricalRatePerUsd(
            currencyCode: String,
            timestampSec: Long,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            fallbackRatesPerUsd: Map<String, Double>,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): Double {
            val cur = currencyCode.trim().uppercase(Locale.US)
            if (cur == "USD") return 1.0
            val fallback = fallbackRatesPerUsd[cur] ?: CurrencyFormatter.defaultFallbackRatePerUsd(cur)
            val pts = historicalFxRatesPerUsd[cur]
            if (pts.isNullOrEmpty()) return fallback

            if (timestampSec <= pts.first().timestampSec) {
                return pts.first().value.takeIf { it > 0.0 } ?: fallback
            }
            val lastPt = pts.last()
            if (timestampSec >= lastPt.timestampSec) {
                if (nowSec > lastPt.timestampSec &&
                    timestampSec <= nowSec &&
                    (nowSec - lastPt.timestampSec) <= 14L * 86_400L &&
                    fallback > 0.0
                ) {
                    val span = (nowSec - lastPt.timestampSec).toDouble()
                    val fraction = ((timestampSec - lastPt.timestampSec).toDouble() / span).coerceIn(0.0, 1.0)
                    val interpolated = lastPt.value + (fallback - lastPt.value) * fraction
                    if (interpolated.isFinite() && interpolated > 0.0) return interpolated
                }
                return if (timestampSec > lastPt.timestampSec + 86_400L) {
                    fallback
                } else {
                    lastPt.value.takeIf { it > 0.0 } ?: fallback
                }
            }

            // Binary search for largest index with timestampSec <= target
            var lo = 0
            var hi = pts.lastIndex
            var idx = 0
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                if (pts[mid].timestampSec <= timestampSec) {
                    idx = mid
                    lo = mid + 1
                } else {
                    hi = mid - 1
                }
            }
            val p0 = pts[idx]
            val p1 = pts.getOrNull(idx + 1) ?: return p0.value.takeIf { it > 0.0 } ?: fallback
            if (p0.timestampSec == timestampSec || p1.timestampSec <= p0.timestampSec) {
                return p0.value.takeIf { it > 0.0 } ?: fallback
            }
            val fraction = ((timestampSec - p0.timestampSec).toDouble() / (p1.timestampSec - p0.timestampSec).toDouble())
                .coerceIn(0.0, 1.0)
            val smoothed = p0.value + (p1.value - p0.value) * fraction
            return smoothed.takeIf { it.isFinite() && it > 0.0 } ?: fallback
        }

        fun lookupRatesPerUsdAtTimestamp(
            timestampSec: Long,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            liveRatesPerUsd: Map<String, Double>,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): Map<String, Double> = ratesAtTimestamp(
            timestampSec = timestampSec,
            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
            fallbackRatesPerUsd = liveRatesPerUsd,
            nowSec = nowSec
        )

        /**
         * Builds daily-interpolated FX cross-rate points (`1 fromCurrency -> ? toCurrency`)
         * using daily Frankfurter ECB rates for multi-day timeframes, while keeping 1D steady
         * at the latest live rate.
         */
        fun buildFxCrossRateTimeline(
            fromCurrency: String,
            toCurrency: String,
            timeframe: ChartTimeframe,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            liveRatesPerUsd: Map<String, Double>,
            nowMillis: Long = System.currentTimeMillis()
        ): List<HistoricalPoint> {
            val fromCur = fromCurrency.trim().uppercase(Locale.US)
            val toCur = toCurrency.trim().uppercase(Locale.US)
            val nowSec = nowMillis / 1000L
            val liveCrossRate = CurrencyFormatter.convert(
                amount = 1.0,
                fromCurrency = fromCur,
                toCurrency = toCur,
                ratesPerUsd = liveRatesPerUsd
            )

            if (timeframe == ChartTimeframe.ONE_DAY) {
                val endHour = (nowSec / 3600L) * 3600L
                return (24 downTo 0).map { offset ->
                    val ts = if (offset == 0 && nowSec > endHour) nowSec else endHour - offset * 3600L
                    HistoricalPoint(timestampSec = ts, value = liveCrossRate)
                }
            }

            val daySec = 86_400L
            val (count, stepSec) = when (timeframe) {
                ChartTimeframe.ONE_DAY -> 24 to 3600L
                ChartTimeframe.FIVE_DAYS -> 30 to (4L * 3600L)
                ChartTimeframe.MONTH -> 30 to daySec
                ChartTimeframe.QUARTER -> 90 to daySec
                ChartTimeframe.YTD -> {
                    val dayOfYear = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                        .get(Calendar.DAY_OF_YEAR)
                        .coerceAtLeast(2)
                    dayOfYear to daySec
                }
                ChartTimeframe.YEAR -> 91 to (4L * daySec)
                ChartTimeframe.FIVE_YEARS -> 130 to (14L * daySec)
                ChartTimeframe.ALL -> {
                    val earliestTs = listOfNotNull(
                        historicalFxRatesPerUsd[fromCur]?.firstOrNull()?.timestampSec,
                        historicalFxRatesPerUsd[toCur]?.firstOrNull()?.timestampSec
                    ).minOrNull()
                    if (earliestTs != null && earliestTs < nowSec - daySec) {
                        val spanDays = ((nowSec - earliestTs) / daySec).toInt().coerceIn(7, 5 * 365)
                        val stepDays = (spanDays / 90).coerceAtLeast(1)
                        val step = stepDays.toLong() * daySec
                        val numSteps = ((nowSec - earliestTs) / step).toInt().coerceAtLeast(2)
                        numSteps to step
                    } else {
                        60 to (30L * daySec)
                    }
                }
            }

            val anchorEnd = (nowSec / stepSec) * stepSec
            val buckets = (count downTo 0).map { i -> anchorEnd - i * stepSec }.toMutableList()
            if (nowSec > buckets.last()) {
                buckets.add(nowSec)
            }
            val lastBucket = buckets.last()
            return buckets.distinct().sorted().map { bucketSec ->
                val value = if (bucketSec >= lastBucket || historicalFxRatesPerUsd.isEmpty()) {
                    liveCrossRate
                } else {
                    val ratesAt = ratesAtTimestamp(bucketSec, historicalFxRatesPerUsd, liveRatesPerUsd, nowSec)
                    CurrencyFormatter.convert(
                        amount = 1.0,
                        fromCurrency = fromCur,
                        toCurrency = toCur,
                        ratesPerUsd = ratesAt
                    )
                }
                HistoricalPoint(timestampSec = bucketSec, value = value)
            }
        }

        internal fun ratesAtTimestamp(
            timestampSec: Long,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            fallbackRatesPerUsd: Map<String, Double>,
            nowSec: Long = System.currentTimeMillis() / 1000L
        ): Map<String, Double> {
            if (historicalFxRatesPerUsd.isEmpty()) return fallbackRatesPerUsd
            return buildMap {
                fallbackRatesPerUsd.forEach { (k, v) -> put(k, v) }
                historicalFxRatesPerUsd.keys.forEach { cur ->
                    put(cur, lookupHistoricalRatePerUsd(cur, timestampSec, historicalFxRatesPerUsd, fallbackRatesPerUsd, nowSec))
                }
                put("USD", 1.0)
            }
        }

        internal fun convertAtTimestamp(
            amount: Double,
            fromCurrency: String,
            toCurrency: String,
            timestampSec: Long,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            fallbackRatesPerUsd: Map<String, Double>
        ): Double {
            if (fromCurrency.equals(toCurrency, ignoreCase = true)) return amount
            val fromRate = lookupHistoricalRatePerUsd(fromCurrency, timestampSec, historicalFxRatesPerUsd, fallbackRatesPerUsd)
            val toRate = lookupHistoricalRatePerUsd(toCurrency, timestampSec, historicalFxRatesPerUsd, fallbackRatesPerUsd)
            if (fromRate <= 0.0) return amount
            return (amount / fromRate) * toRate
        }

        internal fun convertTransactionAmountToDisplay(
            tx: AssetTransaction,
            displayCurrencyCode: String,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            fallbackRatesPerUsd: Map<String, Double>
        ): Double {
            val tsSec = tx.timestampMillis / 1000L
            return when {
                tx.nativeCurrency.equals(displayCurrencyCode, ignoreCase = true) -> tx.totalAmountNative
                tx.counterCurrency.equals(displayCurrencyCode, ignoreCase = true) &&
                    tx.counterAmount != null && tx.counterAmount > 0.0 -> tx.counterAmount
                !tx.counterCurrency.isNullOrBlank() && tx.counterAmount != null && tx.counterAmount > 0.0 ->
                    convertAtTimestamp(
                        amount = tx.counterAmount,
                        fromCurrency = tx.counterCurrency,
                        toCurrency = displayCurrencyCode,
                        timestampSec = tsSec,
                        historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                        fallbackRatesPerUsd = fallbackRatesPerUsd
                    )
                else -> convertAtTimestamp(
                    amount = tx.totalAmountNative,
                    fromCurrency = tx.nativeCurrency,
                    toCurrency = displayCurrencyCode,
                    timestampSec = tsSec,
                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                    fallbackRatesPerUsd = fallbackRatesPerUsd
                )
            }
        }

        private fun computeCashCostBasisDisplay(
            holding: Holding,
            effectiveCurrency: String,
            displayCurrencyCode: String,
            holdingTransactions: List<TransactionEntity>,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            ratesPerUsd: Map<String, Double>
        ): Double? {
            val ordered = holdingTransactions
                .filter { it.quantity > 0.0 }
                .sortedWith(compareBy<TransactionEntity> { it.timestampMillis }.thenBy { it.id })
            if (ordered.isNotEmpty()) {
                var openQty = 0.0
                var openCostDisplay = 0.0
                for (txEntity in ordered) {
                    val tx = txEntity.toDomain()
                    when (tx.type) {
                        TransactionType.BUY -> {
                            val inDisplay = convertTransactionAmountToDisplay(
                                tx = tx.copy(nativeCurrency = effectiveCurrency, totalAmountNative = tx.quantity),
                                displayCurrencyCode = displayCurrencyCode,
                                historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                fallbackRatesPerUsd = ratesPerUsd
                            )
                            openQty += tx.quantity
                            openCostDisplay += inDisplay
                        }
                        TransactionType.SELL -> {
                            if (openQty > 1e-8) {
                                val fraction = (tx.quantity / openQty).coerceIn(0.0, 1.0)
                                openCostDisplay = (openCostDisplay * (1.0 - fraction)).coerceAtLeast(0.0)
                                openQty = (openQty - tx.quantity).coerceAtLeast(0.0)
                                if (openQty <= 1e-8) {
                                    openQty = 0.0
                                    openCostDisplay = 0.0
                                }
                            }
                        }
                    }
                }
                if (openQty > 1e-8 && openCostDisplay > 0.0) {
                    return holding.quantity * (openCostDisplay / openQty)
                }
            }
            val buyDate = holding.buyDateMillis ?: return null
            val rateAtBuy = convertAtTimestamp(
                amount = 1.0,
                fromCurrency = effectiveCurrency,
                toCurrency = displayCurrencyCode,
                timestampSec = buyDate / 1000L,
                historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                fallbackRatesPerUsd = ratesPerUsd
            )
            return holding.quantity * rateAtBuy
        }

        private fun computeAvgBuyFxRateToDisplay(
            holding: Holding,
            effectiveCurrency: String,
            displayCurrencyCode: String,
            holdingTransactions: List<TransactionEntity>,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
            ratesPerUsd: Map<String, Double>,
            fallbackCurrentFxRate: Double
        ): Double {
            val ordered = holdingTransactions
                .filter { it.quantity > 0.0 && it.assetClass != AssetClass.CASH.name }
                .sortedWith(compareBy<TransactionEntity> { it.timestampMillis }.thenBy { it.id })
            if (ordered.isNotEmpty()) {
                var openQty = 0.0
                var openCostNative = 0.0
                var openCostDisplay = 0.0
                for (txEntity in ordered) {
                    val tx = txEntity.toDomain()
                    when (tx.type) {
                        TransactionType.BUY -> {
                            val lotNative = if (tx.totalAmountNative > 0.0) tx.totalAmountNative else tx.quantity * tx.unitPriceNative
                            if (lotNative > 0.0) {
                                val lotDisplay = convertTransactionAmountToDisplay(
                                    tx = tx.copy(nativeCurrency = effectiveCurrency, totalAmountNative = lotNative),
                                    displayCurrencyCode = displayCurrencyCode,
                                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                                    fallbackRatesPerUsd = ratesPerUsd
                                )
                                openQty += tx.quantity
                                openCostNative += lotNative
                                openCostDisplay += lotDisplay
                            }
                        }
                        TransactionType.SELL -> {
                            if (openQty > 1e-8) {
                                val fraction = (tx.quantity / openQty).coerceIn(0.0, 1.0)
                                openCostNative = (openCostNative * (1.0 - fraction)).coerceAtLeast(0.0)
                                openCostDisplay = (openCostDisplay * (1.0 - fraction)).coerceAtLeast(0.0)
                                openQty = (openQty - tx.quantity).coerceAtLeast(0.0)
                                if (openQty <= 1e-8) {
                                    openQty = 0.0
                                    openCostNative = 0.0
                                    openCostDisplay = 0.0
                                }
                            }
                        }
                    }
                }
                if (openCostNative > 0.0 && openCostDisplay > 0.0) {
                    return openCostDisplay / openCostNative
                }
            }
            val buyDate = holding.buyDateMillis
            if (buyDate != null && buyDate > 0L) {
                return convertAtTimestamp(
                    amount = 1.0,
                    fromCurrency = effectiveCurrency,
                    toCurrency = displayCurrencyCode,
                    timestampSec = buyDate / 1000L,
                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                    fallbackRatesPerUsd = ratesPerUsd
                )
            }
            return fallbackCurrentFxRate
        }

        internal fun calculateHoldingMwrPercent(
            holding: Holding,
            holdingTransactions: List<TransactionEntity>,
            currentUnitQuoteNative: Double,
            fallbackSimplePercent: Double?,
            displayCurrency: SupportedCurrency = SupportedCurrency.fromCode(holding.nativeCurrency),
            ratesPerUsd: Map<String, Double> = emptyMap(),
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>> = emptyMap()
        ): Double? {
            if (holding.assetClass == AssetClass.CASH || currentUnitQuoteNative <= 0.0) {
                return fallbackSimplePercent
            }
            val effectiveRates = if (ratesPerUsd.isEmpty()) {
                mapOf(
                    "USD" to 1.0,
                    holding.nativeCurrency.uppercase(Locale.US) to CurrencyFormatter.defaultFallbackRatePerUsd(holding.nativeCurrency),
                    displayCurrency.code to CurrencyFormatter.defaultFallbackRatePerUsd(displayCurrency.code)
                )
            } else ratesPerUsd

            val ordered = holdingTransactions
                .filter { it.quantity > 0.0 && it.assetClass != AssetClass.CASH.name }
                .sortedWith(compareBy<TransactionEntity> { it.timestampMillis }.thenBy { it.id })
            if (ordered.isEmpty()) return fallbackSimplePercent

            var openQty = 0.0
            var cycleBuysDisplay = 0.0
            var cycleProceedsDisplay = 0.0
            for (txEntity in ordered) {
                val tx = txEntity.toDomain()
                val amtNative = if (tx.totalAmountNative > 0.0) tx.totalAmountNative else tx.quantity * tx.unitPriceNative
                val amtDisplay = convertTransactionAmountToDisplay(
                    tx = tx.copy(nativeCurrency = holding.nativeCurrency, totalAmountNative = amtNative),
                    displayCurrencyCode = displayCurrency.code,
                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                    fallbackRatesPerUsd = effectiveRates
                )
                when (tx.type) {
                    TransactionType.BUY -> {
                        openQty += tx.quantity
                        if (amtDisplay > 0.0) cycleBuysDisplay += amtDisplay
                    }
                    TransactionType.SELL -> {
                        openQty = (openQty - tx.quantity).coerceAtLeast(0.0)
                        if (openQty <= 1e-8) {
                            openQty = 0.0
                            cycleBuysDisplay = 0.0
                            cycleProceedsDisplay = 0.0
                        } else if (amtDisplay > 0.0) {
                            cycleProceedsDisplay += amtDisplay
                        }
                    }
                }
            }
            if (cycleBuysDisplay <= 0.0) return fallbackSimplePercent
            val currentValDisplay = CurrencyFormatter.convert(
                amount = holding.quantity * currentUnitQuoteNative,
                fromCurrency = holding.nativeCurrency,
                toCurrency = displayCurrency.code,
                ratesPerUsd = effectiveRates
            )
            return (((currentValDisplay + cycleProceedsDisplay) - cycleBuysDisplay) / cycleBuysDisplay) * 100.0
        }

        internal fun calculatePortfolioMwrPercent(
            valuedHoldings: List<ValuedHolding>,
            transactions: List<AssetTransaction>,
            ratesPerUsd: Map<String, Double>,
            displayCurrency: SupportedCurrency,
            fallbackSimplePercent: Double?,
            historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>> = emptyMap(),
            historySummary: PortfolioHistorySummary? = null
        ): Double? {
            val trackedHoldings = valuedHoldings.filter { it.unrealizedGainDisplay != null }
            if (trackedHoldings.isEmpty()) return null

            val effectiveRates = if (ratesPerUsd.isEmpty()) {
                buildMap {
                    SupportedCurrency.entries.forEach { put(it.code, CurrencyFormatter.defaultFallbackRatePerUsd(it.code)) }
                    put("USD", 1.0)
                }
            } else ratesPerUsd

            val txsByHoldingId = transactions
                .filter { it.holdingId != null }
                .groupBy { it.holdingId!! }
            val legacyTxsBySymbol = transactions
                .filter { it.holdingId == null }
                .groupBy { it.symbol.trim().uppercase(Locale.US) }

            var totalCycleBuysDisplay = 0.0
            var totalCurrentPlusProceedsDisplay = 0.0

            // Track foreign cash proceeds carried from still-open asset cycles so they aren't double-counted
            val openQtyByKey = HashMap<String, Double>()
            val openCostDispByKey = HashMap<String, Double>()
            val openCostNativeByKey = HashMap<String, Double>()
            val openSettledCostByKeyAndCur = HashMap<String, MutableMap<String, Double>>()
            val openSettledProceedsByKeyAndCur = HashMap<String, MutableMap<String, Double>>()
            val sortedAllTxs = transactions.sortedWith(compareBy<AssetTransaction> { it.timestampMillis }.thenBy { it.id })
            val uniqueHoldingIdBySym = valuedHoldings
                .filter { it.holding.assetClass != AssetClass.CASH && it.holding.id > 0L }
                .groupBy { it.holding.symbol.trim().uppercase(Locale.US) }
                .mapNotNull { (sym, list) -> if (list.size == 1) sym to list.first().holding.id else null }
                .toMap()
            val heldCurByKey = HashMap<String, String>()
            valuedHoldings.forEach { item ->
                if (item.holding.assetClass == AssetClass.CASH) {
                    heldCurByKey["CASH:${item.holding.nativeCurrency.uppercase(Locale.US)}"] = item.holding.nativeCurrency
                } else if (item.holding.id > 0L) {
                    heldCurByKey["H:${item.holding.id}"] = item.holding.nativeCurrency
                }
            }
            for (tx in sortedAllTxs) {
                if (tx.quantity <= 0.0) continue
                val curUpper = tx.nativeCurrency.trim().uppercase(Locale.US)
                val isSameCur = curUpper.equals(displayCurrency.code, ignoreCase = true)
                val key = if (tx.assetClass == AssetClass.CASH) {
                    "CASH:$curUpper"
                } else {
                    val rid = tx.holdingId ?: uniqueHoldingIdBySym[tx.symbol.trim().uppercase(Locale.US)]
                    if (rid != null && rid > 0L) "H:$rid" else "A:${tx.symbol.trim().uppercase(Locale.US)}"
                }
                val resolvedCur = heldCurByKey[key] ?: tx.nativeCurrency
                val resolvedCurUpper = resolvedCur.trim().uppercase(Locale.US)
                val resolvedSameCur = resolvedCurUpper.equals(displayCurrency.code, ignoreCase = true)
                val amtNative = if (tx.assetClass == AssetClass.CASH) {
                    tx.quantity
                } else if (tx.totalAmountNative > 0.0) {
                    tx.totalAmountNative
                } else {
                    tx.quantity * tx.unitPriceNative
                }
                val amtDisp = convertTransactionAmountToDisplay(
                    tx = tx.copy(nativeCurrency = resolvedCur, totalAmountNative = amtNative),
                    displayCurrencyCode = displayCurrency.code,
                    historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                    fallbackRatesPerUsd = effectiveRates
                )
                if (tx.assetClass == AssetClass.CASH) {
                    val curQty = openQtyByKey[key] ?: 0.0
                    when (tx.type) {
                        TransactionType.BUY -> {
                            openQtyByKey[key] = curQty + tx.quantity
                        }
                        TransactionType.SELL -> {
                            if (!isSameCur && curQty > 1e-8) {
                                val removed = tx.quantity.coerceAtMost(curQty)
                                val frac = (removed / curQty).coerceIn(0.0, 1.0)
                                val scaleRemain = (1.0 - frac).coerceIn(0.0, 1.0)
                                openSettledCostByKeyAndCur.values.forEach { m ->
                                    m[curUpper]?.let { c -> if (scaleRemain <= 1e-8) m.remove(curUpper) else m[curUpper] = c * scaleRemain }
                                }
                                openSettledProceedsByKeyAndCur.values.forEach { m ->
                                    m[curUpper]?.let { p -> if (scaleRemain <= 1e-8) m.remove(curUpper) else m[curUpper] = p * scaleRemain }
                                }
                            }
                            val rem = (curQty - tx.quantity).coerceAtLeast(0.0)
                            openQtyByKey[key] = if (rem <= 1e-8) 0.0 else rem
                            if (rem <= 1e-8 && !isSameCur) {
                                openSettledCostByKeyAndCur.values.forEach { it.remove(curUpper) }
                                openSettledProceedsByKeyAndCur.values.forEach { it.remove(curUpper) }
                            }
                        }
                    }
                } else {
                    val curQty = openQtyByKey[key] ?: 0.0
                    val curCost = openCostDispByKey[key] ?: 0.0
                    val curCostNative = openCostNativeByKey[key] ?: 0.0
                    when (tx.type) {
                        TransactionType.BUY -> {
                            openQtyByKey[key] = curQty + tx.quantity
                            if (amtDisp > 0.0) openCostDispByKey[key] = curCost + amtDisp
                            if (amtNative > 0.0) openCostNativeByKey[key] = curCostNative + amtNative
                        }
                        TransactionType.SELL -> {
                            val soldQty = if (curQty > 1e-8) tx.quantity.coerceAtMost(curQty) else tx.quantity
                            val frac = if (curQty > 1e-8) (soldQty / curQty).coerceIn(0.0, 1.0) else 0.0
                            val costSold = if (curQty > 1e-8 && curCost > 0.0) curCost * frac else null
                            val rem = (curQty - soldQty).coerceAtLeast(0.0)
                            if (rem <= 1e-8) {
                                openQtyByKey[key] = 0.0
                                openCostDispByKey[key] = 0.0
                                openCostNativeByKey[key] = 0.0
                                openSettledCostByKeyAndCur.remove(key)
                                openSettledProceedsByKeyAndCur.remove(key)
                            } else {
                                openQtyByKey[key] = rem
                                openCostDispByKey[key] = (curCost * (1.0 - frac)).coerceAtLeast(0.0)
                                openCostNativeByKey[key] = (curCostNative * (1.0 - frac)).coerceAtLeast(0.0)
                                if (tx.depositedToCash && !resolvedSameCur && amtNative > 0.0) {
                                    val sellFx = if (amtNative > 1e-8 && amtDisp > 0.0) amtDisp / amtNative else {
                                        convertAtTimestamp(1.0, resolvedCur, displayCurrency.code, tx.timestampMillis / 1000L, historicalFxRatesPerUsd, effectiveRates)
                                    }
                                    val realizedNative = tx.realizedPnlNative ?: if (curQty > 1e-8 && curCostNative > 0.0) {
                                        amtNative - (curCostNative * frac)
                                    } else null
                                    val assetReal = realizedNative?.let { it * sellFx }
                                    val carriedCost = if (costSold != null && assetReal != null) {
                                        (costSold + assetReal).coerceAtLeast(0.0)
                                    } else {
                                        amtDisp
                                    }
                                    val cashKey = "CASH:$resolvedCurUpper"
                                    openQtyByKey[cashKey] = (openQtyByKey[cashKey] ?: 0.0) + amtNative
                                    val costMap = openSettledCostByKeyAndCur.getOrPut(key) { HashMap() }
                                    costMap[resolvedCurUpper] = (costMap[resolvedCurUpper] ?: 0.0) + carriedCost
                                    val procMap = openSettledProceedsByKeyAndCur.getOrPut(key) { HashMap() }
                                    procMap[resolvedCurUpper] = (procMap[resolvedCurUpper] ?: 0.0) + amtDisp
                                }
                            }
                        }
                    }
                }
            }

            val openTrackedCashCurrencies = trackedHoldings
                .filter { it.holding.assetClass == AssetClass.CASH }
                .map { it.holding.nativeCurrency.uppercase(Locale.US) }
                .toSet()

            for (item in trackedHoldings) {
                val openCostFallback = (item.totalValueDisplay - (item.unrealizedGainDisplay ?: 0.0)).coerceAtLeast(0.0)
                if (item.holding.assetClass == AssetClass.CASH) {
                    if (openCostFallback > 0.0) {
                        totalCycleBuysDisplay += openCostFallback
                        totalCurrentPlusProceedsDisplay += item.totalValueDisplay
                    }
                    continue
                }

                val holdingTxs = (txsByHoldingId[item.holding.id].orEmpty() +
                    legacyTxsBySymbol[item.holding.symbol.trim().uppercase(Locale.US)].orEmpty())
                    .filter { it.quantity > 0.0 && it.assetClass != AssetClass.CASH }
                    .sortedWith(compareBy<AssetTransaction> { it.timestampMillis }.thenBy { it.id })

                if (holdingTxs.isEmpty()) {
                    if (openCostFallback > 0.0) {
                        totalCycleBuysDisplay += openCostFallback
                        totalCurrentPlusProceedsDisplay += item.totalValueDisplay
                    }
                    continue
                }

                var openQty = 0.0
                var cycleBuysDisplay = 0.0
                var cycleProceedsDisplay = 0.0
                for (tx in holdingTxs) {
                    val amtNative = if (tx.totalAmountNative > 0.0) tx.totalAmountNative else tx.quantity * tx.unitPriceNative
                    val amtDisplay = convertTransactionAmountToDisplay(
                        tx = tx.copy(nativeCurrency = item.holding.nativeCurrency, totalAmountNative = amtNative),
                        displayCurrencyCode = displayCurrency.code,
                        historicalFxRatesPerUsd = historicalFxRatesPerUsd,
                        fallbackRatesPerUsd = effectiveRates
                    )
                    when (tx.type) {
                        TransactionType.BUY -> {
                            openQty += tx.quantity
                            if (amtDisplay > 0.0) cycleBuysDisplay += amtDisplay
                        }
                        TransactionType.SELL -> {
                            openQty = (openQty - tx.quantity).coerceAtLeast(0.0)
                            if (openQty <= 1e-8) {
                                openQty = 0.0
                                cycleBuysDisplay = 0.0
                                cycleProceedsDisplay = 0.0
                            } else if (amtDisplay > 0.0) {
                                cycleProceedsDisplay += amtDisplay
                            }
                        }
                    }
                }

                val itemKey = if (item.holding.id > 0L) "H:${item.holding.id}" else "A:${item.holding.symbol.trim().uppercase(Locale.US)}"
                val settledCostDeduct = openSettledCostByKeyAndCur[itemKey]
                    ?.filterKeys { it in openTrackedCashCurrencies }
                    ?.values?.sum() ?: 0.0
                val settledProceedsDeduct = openSettledProceedsByKeyAndCur[itemKey]
                    ?.filterKeys { it in openTrackedCashCurrencies }
                    ?.values?.sum() ?: 0.0

                if (cycleBuysDisplay > 0.0) {
                    totalCycleBuysDisplay += cycleBuysDisplay - settledCostDeduct
                    totalCurrentPlusProceedsDisplay += item.totalValueDisplay + (cycleProceedsDisplay - settledProceedsDeduct)
                } else if (openCostFallback > 0.0) {
                    totalCycleBuysDisplay += openCostFallback
                    totalCurrentPlusProceedsDisplay += item.totalValueDisplay
                }
            }

            return if (totalCycleBuysDisplay > 0.0) {
                ((totalCurrentPlusProceedsDisplay - totalCycleBuysDisplay) / totalCycleBuysDisplay) * 100.0
            } else {
                fallbackSimplePercent
            }
        }

        data class ReplayedHoldingState(
            val quantity: Double,
            val averageCostPerUnit: Double?,
            val buyDateMillis: Long?
        )

        fun replayHoldingFromTransactions(
            transactions: List<TransactionEntity>,
            isCash: Boolean
        ): ReplayedHoldingState {
            var qty = 0.0
            var avgCost: Double? = null
            var buyDateMillis: Long? = null
            val ordered = transactions.sortedWith(
                compareBy<TransactionEntity> { it.timestampMillis }.thenBy { it.id }
            )
            for (tx in ordered) {
                if (tx.type == TransactionType.BUY.name) {
                    if (tx.quantity > 0.0) {
                        avgCost = if (isCash) {
                            null
                        } else {
                            CurrencyFormatter.calculateWeightedAverageCost(
                                existingQuantity = qty,
                                existingAvgCost = avgCost,
                                addedQuantity = tx.quantity,
                                newBuyPrice = tx.unitPriceNative.takeIf { it > 0.0 }
                            )
                        }
                        qty += tx.quantity
                        buyDateMillis = if (buyDateMillis == null) {
                            tx.timestampMillis
                        } else {
                            minOf(buyDateMillis, tx.timestampMillis)
                        }
                    }
                } else {
                    qty = (qty - tx.quantity).coerceAtLeast(0.0)
                    if (qty <= 1e-8) {
                        qty = 0.0
                        avgCost = null
                        buyDateMillis = null
                    }
                }
            }
            return ReplayedHoldingState(
                quantity = qty,
                averageCostPerUnit = avgCost,
                buyDateMillis = buyDateMillis
            )
        }

        internal fun resolveEditedSingleBuyCounter(
            single: TransactionEntity,
            updatedTotalAmt: Double,
            updatedNativeCurrency: String,
            displayCode: String,
            validCustomFx: Double?,
            clearCustomFx: Boolean
        ): Pair<String?, Double?> {
            if (validCustomFx != null && updatedTotalAmt > 0.0) {
                return displayCode to (updatedTotalAmt * validCustomFx)
            }
            if (!clearCustomFx &&
                !single.counterCurrency.isNullOrBlank() &&
                single.counterAmount != null &&
                single.counterAmount > 0.0 &&
                single.nativeCurrency.equals(updatedNativeCurrency, ignoreCase = true)
            ) {
                val prevAmt = single.totalAmountNative.takeIf { it > 0.0 } ?: (single.quantity * single.unitPriceNative)
                val scaled = if (prevAmt > 0.0 && updatedTotalAmt > 0.0) {
                    single.counterAmount * (updatedTotalAmt / prevAmt)
                } else {
                    single.counterAmount
                }
                return single.counterCurrency to scaled
            }
            return null to null
        }

        internal fun reconcileMultiLotTransactionsForEdit(
            existingTxs: List<TransactionEntity>,
            updatedHolding: Holding,
            previousBuyDateMillis: Long?,
            isCash: Boolean
        ): List<TransactionEntity> {
            if (existingTxs.isEmpty()) return emptyList()
            val normalizedList = existingTxs.map { tx ->
                tx.copy(
                    symbol = updatedHolding.symbol,
                    assetName = updatedHolding.name,
                    assetClass = updatedHolding.assetClass.name,
                    unitType = updatedHolding.unitType.name,
                    nativeCurrency = updatedHolding.nativeCurrency
                )
            }.toMutableList()

            val targetAvg = updatedHolding.averageCostPerUnit?.takeIf { it > 0.0 }
            if (!isCash && targetAvg != null) {
                val replayed = replayHoldingFromTransactions(normalizedList, isCash = false)
                val replayedAvg = replayed.averageCostPerUnit
                if (replayedAvg != null && replayedAvg > 0.0) {
                    val relDiff = abs(replayedAvg - targetAvg) / targetAvg
                    if (relDiff > 1e-5) {
                        val scale = targetAvg / replayedAvg
                        for (i in normalizedList.indices) {
                            val tx = normalizedList[i]
                            if (tx.type == TransactionType.BUY.name && tx.quantity > 0.0 && tx.unitPriceNative > 0.0) {
                                val newUnit = tx.unitPriceNative * scale
                                val newTotal = tx.quantity * newUnit
                                val newCounter = tx.counterAmount?.takeIf { it > 0.0 }?.let { it * scale }
                                normalizedList[i] = tx.copy(
                                    unitPriceNative = newUnit,
                                    totalAmountNative = newTotal,
                                    counterAmount = newCounter
                                )
                            }
                        }
                    }
                }
            }

            val targetBuyDate = updatedHolding.buyDateMillis
            if (targetBuyDate != null && targetBuyDate != previousBuyDateMillis) {
                val earliestBuyIdx = normalizedList
                    .withIndex()
                    .filter { it.value.type == TransactionType.BUY.name }
                    .minWithOrNull(compareBy<IndexedValue<TransactionEntity>> { it.value.timestampMillis }.thenBy { it.value.id })
                    ?.index
                if (earliestBuyIdx != null) {
                    normalizedList[earliestBuyIdx] = normalizedList[earliestBuyIdx].copy(timestampMillis = targetBuyDate)
                }
            }

            return normalizedList.filterIndexed { index, updated -> updated != existingTxs[index] }
        }

        internal data class CustomAllocationSummary(
            val slices: List<CustomAllocationSlice>,
            val assignedTotalDisplay: Double,
            val unassignedHoldingsCount: Int
        )

        internal fun computeCustomAllocationSummary(
            valuedHoldings: List<ValuedHolding>,
            groups: List<CustomAllocationGroup>
        ): CustomAllocationSummary {
            val valuedById = valuedHoldings.associateBy { it.holding.id }
            val assignedIds = HashSet<Long>()
            val pendingTotals = mutableListOf<Triple<CustomAllocationGroup, Double, Int>>()

            for (group in groups) {
                val memberIds = group.holdingIds
                    .distinct()
                    .filter { id -> id in valuedById && assignedIds.add(id) }
                val activeMembers = memberIds.filter { id ->
                    (valuedById[id]?.totalValueDisplay ?: 0.0) > 0.0
                }
                val sum = activeMembers.sumOf { id ->
                    valuedById[id]?.totalValueDisplay ?: 0.0
                }
                if (sum > 0.0) {
                    pendingTotals.add(Triple(group, sum, activeMembers.size))
                }
            }

            val assignedTotal = pendingTotals.sumOf { it.second }
            val slices = pendingTotals.map { (group, sum, count) ->
                CustomAllocationSlice(
                    groupId = group.id,
                    name = group.name,
                    colorIndex = group.colorIndex,
                    valueDisplay = sum,
                    percentage = if (assignedTotal > 0.0) (sum / assignedTotal) * 100.0 else 0.0,
                    holdingCount = count
                )
            }
            val unassignedCount = valuedHoldings.count { item ->
                item.holding.id !in assignedIds && item.totalValueDisplay > 0.0
            }

            return CustomAllocationSummary(
                slices = slices,
                assignedTotalDisplay = assignedTotal,
                unassignedHoldingsCount = unassignedCount
            )
        }
    }
}
