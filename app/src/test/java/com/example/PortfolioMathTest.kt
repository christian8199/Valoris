package com.example

import com.example.data.repository.PortfolioRepository
import com.example.domain.model.UnitType
import com.example.util.CurrencyFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortfolioMathTest {

    private val sampleRates = mapOf(
        "USD" to 1.0,
        "IDR" to 16000.0,
        "SGD" to 1.35,
        "EUR" to 0.90
    )

    @Test
    fun convert_usd_to_idr_and_cross_currency() {
        val usdToIdr = CurrencyFormatter.convert(100.0, "USD", "IDR", sampleRates)
        assertEquals(1_600_000.0, usdToIdr, 0.01)

        val sgdToIdr = CurrencyFormatter.convert(135.0, "SGD", "IDR", sampleRates)
        assertEquals(1_600_000.0, sgdToIdr, 0.01)

        val idrToUsd = CurrencyFormatter.convert(1_600_000.0, "IDR", "USD", sampleRates)
        assertEquals(100.0, idrToUsd, 0.001)
    }

    @Test
    fun format_idr_and_usd_amounts() {
        assertEquals("Rp1.600.000", CurrencyFormatter.formatAmount(1_600_000.0, "IDR"))
        assertEquals("$1,250.50", CurrencyFormatter.formatAmount(1250.5, "USD"))
        assertEquals("Rp••••••••", CurrencyFormatter.formatAmount(1_600_000.0, "IDR", isHidden = true))
    }

    @Test
    fun format_quantity_units() {
        assertEquals("10 g", CurrencyFormatter.formatQuantity(10.0, UnitType.GRAMS))
        assertEquals("2.5 sh", CurrencyFormatter.formatQuantity(2.5, UnitType.SHARES))
        assertEquals("1.25 oz", CurrencyFormatter.formatQuantity(1.25, UnitType.TROY_OZ))
    }

    @Test
    fun format_held_duration() {
        val dayMs = 86_400_000L
        val now = 1_700_000_000_000L
        assertEquals("Today", CurrencyFormatter.formatHeldDuration(now, now))
        assertEquals("15 days", CurrencyFormatter.formatHeldDuration(now - 15 * dayMs, now))
        assertEquals("2 mo", CurrencyFormatter.formatHeldDuration(now - 65 * dayMs, now))
        assertEquals("1y 2m", CurrencyFormatter.formatHeldDuration(now - 430 * dayMs, now))
    }

    @Test
    fun weighted_average_cost_and_compact_pnl_formatting() {
        val avg1 = CurrencyFormatter.calculateWeightedAverageCost(
            existingQuantity = 10.0,
            existingAvgCost = 100.0,
            addedQuantity = 10.0,
            newBuyPrice = 150.0
        )
        assertEquals(125.0, avg1!!, 0.001)

        val avgFromNull = CurrencyFormatter.calculateWeightedAverageCost(
            existingQuantity = 5.0,
            existingAvgCost = null,
            addedQuantity = 5.0,
            newBuyPrice = 200.0
        )
        assertEquals(200.0, avgFromNull!!, 0.001)

        assertEquals(
            "+Rp12,5 jt",
            CurrencyFormatter.formatPreferenceAmount(
                amount = 12_500_000.0,
                currencyCode = "IDR",
                isHidden = false,
                useCompact = true,
                showSign = true
            )
        )
    }

    @Test
    fun sell_calculation_partial_and_full() {
        val partial = CurrencyFormatter.calculateSellOutcome(
            existingQuantity = 10.0,
            existingAvgCost = 100.0,
            sellQuantity = 4.0,
            sellPricePerUnit = 150.0
        )
        assertEquals(6.0, partial.remainingQuantity, 0.0001)
        assertEquals(false, partial.soldAll)
        assertEquals(600.0, partial.proceedsNative, 0.001)
        assertEquals(200.0, partial.realizedGainNative!!, 0.001)
        assertEquals(50.0, partial.realizedGainPercent!!, 0.001)

        val full = CurrencyFormatter.calculateSellOutcome(
            existingQuantity = 10.0,
            existingAvgCost = 100.0,
            sellQuantity = 10.0,
            sellPricePerUnit = 90.0
        )
        assertEquals(0.0, full.remainingQuantity, 0.0001)
        assertEquals(true, full.soldAll)
        assertEquals(900.0, full.proceedsNative, 0.001)
        assertEquals(-100.0, full.realizedGainNative!!, 0.001)
    }

    @Test
    fun resolve_previous_close_prefers_positive_previous_close() {
        val prev = com.example.data.repository.PortfolioRepository.resolvePreviousClose(
            currentPrice = 105.0,
            previousClose = 100.0,
            oneDayChartPreviousClose = 95.0
        )
        assertEquals(100.0, prev, 0.0001)

        val fallbackTo1dChartPrev = com.example.data.repository.PortfolioRepository.resolvePreviousClose(
            currentPrice = 105.0,
            previousClose = null,
            oneDayChartPreviousClose = 102.0
        )
        assertEquals(102.0, fallbackTo1dChartPrev, 0.0001)

        val fallbackToCurrent = com.example.data.repository.PortfolioRepository.resolvePreviousClose(
            currentPrice = 105.0,
            previousClose = 0.0,
            oneDayChartPreviousClose = null
        )
        assertEquals(105.0, fallbackToCurrent, 0.0001)
    }

    @Test
    fun resolve_market_status_uses_yahoo_state_for_non_commodities() {
        val MarketOpen = com.example.domain.model.MarketStatus.OPEN
        val MarketPre = com.example.domain.model.MarketStatus.PRE_MARKET
        val MarketPost = com.example.domain.model.MarketStatus.POST_MARKET
        val MarketClosed = com.example.domain.model.MarketStatus.CLOSED

        // Non-commodities trust Yahoo's authoritative state token regardless of client clock
        assertEquals(
            MarketOpen,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "REGULAR|1000|2000",
                nowSec = 1500L,
                symbol = "AAPL"
            )
        )
        assertEquals(
            MarketOpen,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "REGULAR|1000|2000",
                nowSec = 2500L,
                symbol = "AAPL"
            )
        )
        assertEquals(
            MarketPre,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "PRE|1000|2000",
                nowSec = 900L,
                symbol = "AAPL"
            )
        )
        assertEquals(
            MarketPre,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "PREPRE",
                nowSec = 900L,
                symbol = "NVDA"
            )
        )
        assertEquals(
            MarketPost,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "POST|1000|2000",
                nowSec = 2500L,
                symbol = "AAPL"
            )
        )
        assertEquals(
            MarketPost,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "POSTPOST",
                nowSec = 2500L,
                symbol = "NVDA"
            )
        )
        assertEquals(
            MarketClosed,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|1000|2000",
                nowSec = 1500L,
                symbol = "AAPL"
            )
        )
        assertEquals(
            MarketOpen,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "REGULAR",
                nowSec = 1500L
            )
        )
        assertEquals(
            MarketClosed,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED",
                nowSec = 1500L
            )
        )
        // Unknown token falls back to session window
        assertEquals(
            MarketOpen,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "UNKNOWN|1000|2000",
                nowSec = 1500L
            )
        )
        assertEquals(
            MarketClosed,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "UNKNOWN|1000|2000",
                nowSec = 2500L
            )
        )
    }

    @Test
    fun extract_extended_hours_price_handles_pre_post_and_candles() {
        val fromPostCandle = com.example.data.repository.PortfolioRepository.extractExtendedHoursPrice(
            marketState = "POST",
            regularMarketPrice = 100.0,
            regularMarketTimeSec = 1600L,
            regularStartSec = 1000L,
            regularEndSec = 1600L,
            preMarketPrice = null,
            postMarketPrice = null,
            timestamps = listOf(1500L, 1600L, 1650L, 1700L),
            closes = listOf(99.5, 100.0, 101.2, 102.5)
        )
        assertEquals(102.5, fromPostCandle!!, 0.0001)

        val fromPreMeta = com.example.data.repository.PortfolioRepository.extractExtendedHoursPrice(
            marketState = "PRE",
            regularMarketPrice = 100.0,
            regularMarketTimeSec = 900L,
            regularStartSec = 1000L,
            regularEndSec = 1600L,
            preMarketPrice = 103.75,
            postMarketPrice = null,
            timestamps = emptyList(),
            closes = emptyList()
        )
        assertEquals(103.75, fromPreMeta!!, 0.0001)

        val noExtendedWhenRegular = com.example.data.repository.PortfolioRepository.extractExtendedHoursPrice(
            marketState = "REGULAR",
            regularMarketPrice = 100.0,
            regularMarketTimeSec = 1300L,
            regularStartSec = 1000L,
            regularEndSec = 1600L,
            preMarketPrice = null,
            postMarketPrice = null,
            timestamps = listOf(1200L, 1250L, 1300L),
            closes = listOf(99.0, 99.5, 100.0)
        )
        assertEquals(null, noExtendedWhenRegular)
    }

    @Test
    fun chart_timeframes_and_axis_date_formatting() {
        val frames = com.example.domain.model.ChartTimeframe.entries
        assertEquals(
            listOf("1D", "5D", "1M", "3M", "YTD", "1Y", "5Y", "ALL"),
            frames.map { it.label }
        )
        assertEquals("ytd", com.example.domain.model.ChartTimeframe.YTD.range)
        assertEquals("1y", com.example.domain.model.ChartTimeframe.YEAR.range)
        assertEquals("5y", com.example.domain.model.ChartTimeframe.FIVE_YEARS.range)
        assertEquals("max", com.example.domain.model.ChartTimeframe.ALL.range)

        // Nov 19, 2026 UTC noon-ish -> month-year for 5Y/ALL and full date for scrub
        val sampleTsSec = 1_795_090_000L
        assertEquals(
            CurrencyFormatter.formatMonthYear(sampleTsSec),
            CurrencyFormatter.formatChartAxisDate(sampleTsSec, com.example.domain.model.ChartTimeframe.FIVE_YEARS)
        )
        assertEquals(
            CurrencyFormatter.formatMonthYear(sampleTsSec),
            CurrencyFormatter.formatChartAxisDate(sampleTsSec, com.example.domain.model.ChartTimeframe.ALL)
        )
        assertEquals(
            CurrencyFormatter.formatDate(sampleTsSec * 1000L),
            CurrencyFormatter.formatChartScrubDate(sampleTsSec, com.example.domain.model.ChartTimeframe.YTD)
        )
        assertEquals(
            com.example.domain.model.ChartTimeframe.YEAR,
            com.example.domain.model.ChartTimeframe.fromName("YEAR")
        )
        assertEquals(
            com.example.domain.model.ChartTimeframe.MONTH,
            com.example.domain.model.ChartTimeframe.fromName(null)
        )
        assertEquals(
            com.example.domain.model.ChartTimeframe.MONTH,
            com.example.domain.model.ChartTimeframe.fromName("UNKNOWN")
        )
    }

    @Test
    fun app_lock_pin_hashing_and_verification() {
        val salt = com.example.util.AppLockSecurity.generateSaltHex()
        assertEquals(32, salt.length)
        val hash = com.example.util.AppLockSecurity.hashPin("2580", salt)
        assertEquals(true, com.example.util.AppLockSecurity.verifyPin("2580", hash, salt))
        assertEquals(false, com.example.util.AppLockSecurity.verifyPin("2581", hash, salt))
        assertEquals(false, com.example.util.AppLockSecurity.verifyPin("258", hash, salt))
        assertEquals(false, com.example.util.AppLockSecurity.verifyPin("2580", hash, ""))
    }

    @Test
    fun dual_movement_timeline_replay_asset_value_and_total_pnl_with_buys_and_sells() {
        val daySec = 86_400L
        val b0 = 10_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val b3 = b0 + 3 * daySec
        val b4 = b0 + 4 * daySec
        val buckets = listOf(b0, b1, b2, b3, b4)

        val txs = listOf(
            com.example.domain.model.AssetTransaction(
                id = 1L,
                symbol = "AAPL",
                assetName = "Apple Inc.",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 100.0,
                totalAmountNative = 1000.0,
                nativeCurrency = "USD",
                timestampMillis = b1 * 1000L + 3_600_000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 2L,
                symbol = "AAPL",
                assetName = "Apple Inc.",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 120.0,
                totalAmountNative = 1200.0,
                nativeCurrency = "USD",
                timestampMillis = b2 * 1000L + 3_600_000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 3L,
                symbol = "AAPL",
                assetName = "Apple Inc.",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                type = com.example.domain.model.TransactionType.SELL,
                quantity = 10.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 150.0,
                totalAmountNative = 1500.0,
                nativeCurrency = "USD",
                realizedPnlNative = 400.0,
                depositedToCash = true,
                timestampMillis = b3 * 1000L + 3_600_000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 4L,
                symbol = "AAPL",
                assetName = "Apple Inc.",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                type = com.example.domain.model.TransactionType.SELL,
                quantity = 10.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 160.0,
                totalAmountNative = 1600.0,
                nativeCurrency = "USD",
                realizedPnlNative = 500.0,
                depositedToCash = false,
                timestampMillis = b4 * 1000L + 3_600_000L
            )
        )

        val history = mapOf(
            "AAPL" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 95.0),
                com.example.domain.model.HistoricalPoint(b1, 110.0),
                com.example.domain.model.HistoricalPoint(b2, 130.0),
                com.example.domain.model.HistoricalPoint(b3, 140.0),
                com.example.domain.model.HistoricalPoint(b4, 160.0)
            )
        )

        val resCost = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets,
            bucketSeconds = daySec,
            nowMillis = (b4 + daySec) * 1000L,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("AAPL" to 160.0),
            effectiveCurrencyBySymbol = mapOf("AAPL" to "USD"),
            fxRates = sampleRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true,
            useMoneyWeightedReturn = false,
            includeRealizedPnl = true
        )

        // Asset Values: b0=0, b1=10*110=1100, b2=20*130=2600, b3=10*140+1500cash=2900, b4=1500cash
        assertEquals(0.0, resCost.totalTimeline[0].value, 0.01)
        assertEquals(1100.0, resCost.totalTimeline[1].value, 0.01)
        assertEquals(2600.0, resCost.totalTimeline[2].value, 0.01)
        assertEquals(2900.0, resCost.totalTimeline[3].value, 0.01)
        assertEquals(1500.0, resCost.totalTimeline[4].value, 0.01)

        // Total Profit & Loss (cumulative unrealized + realized so sells keep curve continuous):
        // b0: 0
        // b1: unreal=100, real=0 -> total=100
        // b2: unreal=400, real=0 -> total=400
        // b3: unreal=(1400-1100)=300, real=400 -> total=700
        // b4: unreal=0, real=900 -> total=900 (all sold)
        assertEquals(0.0, resCost.pnlTimeline[0].totalReturnDisplay, 0.01)
        assertEquals(100.0, resCost.pnlTimeline[1].totalReturnDisplay, 0.01)
        assertEquals(400.0, resCost.pnlTimeline[2].totalReturnDisplay, 0.01)
        assertEquals(300.0, resCost.pnlTimeline[3].unrealizedDisplay, 0.01)
        assertEquals(400.0, resCost.pnlTimeline[3].realizedDisplay, 0.01)
        assertEquals(700.0, resCost.pnlTimeline[3].totalReturnDisplay, 0.01)
        assertEquals((700.0 / 2200.0) * 100.0, resCost.pnlTimeline[3].returnPercentAtPoint!!, 0.01)
        assertEquals(0.0, resCost.pnlTimeline[4].unrealizedDisplay, 0.01)
        assertEquals(900.0, resCost.pnlTimeline[4].realizedDisplay, 0.01)
        assertEquals(900.0, resCost.pnlTimeline[4].totalReturnDisplay, 0.01)
        assertEquals((900.0 / 2200.0) * 100.0, resCost.latestReturnPercent, 0.01)

        // Default MWR/TWR modes also report cumulative P&L (900 after full exit)
        val resTwr = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets,
            bucketSeconds = daySec,
            nowMillis = (b4 + daySec) * 1000L,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("AAPL" to 160.0),
            effectiveCurrencyBySymbol = mapOf("AAPL" to "USD"),
            fxRates = sampleRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true,
            useMoneyWeightedReturn = true
        )
        assertEquals(900.0, resTwr.latestTotalReturnDisplay, 0.01)
        assertEquals((900.0 / 2200.0) * 100.0, resTwr.latestReturnPercent, 0.01)

        val subTwr = (resTwr.pnlTimeline[3].periodTwrIndexAtPoint / resTwr.pnlTimeline[1].periodTwrIndexAtPoint - 1.0) * 100.0
        val expectedSubTwr = ((resTwr.pnlTimeline[3].periodTwrIndexAtPoint / resTwr.pnlTimeline[1].periodTwrIndexAtPoint - 1.0) * 100.0)
        assertEquals(expectedSubTwr, subTwr, 0.0001)
    }

    @Test
    fun trend_chart_downsampling_caps_points_and_preserves_endpoints() {
        val short = listOf(10.0, 20.0, 30.0)
        assertEquals(short, com.example.ui.components.downsampleDoubles(short, maxPoints = 56))

        val dense = (0 until 260).map { it.toDouble() }
        val sampled = com.example.ui.components.downsampleDoubles(dense, maxPoints = 56)
        assertEquals(56, sampled.size)
        assertEquals(0.0, sampled.first(), 0.0001)
        assertEquals(259.0, sampled.last(), 0.0001)
    }

    @Test
    fun normalized_range_percent_calculates_compounded_return_between_indices() {
        // Asset rose +20% from t0 to t1 (1.2x), then to +50% at t2 (1.5x): 1.2 -> 1.5 is +25%
        assertEquals(
            25.0,
            com.example.ui.components.computeNormalizedRangePercent(20.0, 50.0),
            0.0001
        )
        // Asset rose +25% (1.25x) then dropped back to 0% (1.0x): 1.25 -> 1.0 is -20%
        assertEquals(
            -20.0,
            com.example.ui.components.computeNormalizedRangePercent(25.0, 0.0),
            0.0001
        )
        // Equal endpoints -> 0%
        assertEquals(
            0.0,
            com.example.ui.components.computeNormalizedRangePercent(12.5, 12.5),
            0.0001
        )
    }

    @Test
    fun replay_holding_from_transactions_reverts_quantity_avg_cost_and_buy_date() {
        val buy1 = com.example.data.local.TransactionEntity(
            id = 1L,
            holdingId = 10L,
            symbol = "AAPL",
            assetName = "Apple Inc.",
            assetClass = "STOCK",
            type = "BUY",
            quantity = 10.0,
            unitType = "SHARES",
            unitPriceNative = 100.0,
            totalAmountNative = 1000.0,
            nativeCurrency = "USD",
            timestampMillis = 2_000L
        )
        val buy2 = com.example.data.local.TransactionEntity(
            id = 2L,
            holdingId = 10L,
            symbol = "AAPL",
            assetName = "Apple Inc.",
            assetClass = "STOCK",
            type = "BUY",
            quantity = 10.0,
            unitType = "SHARES",
            unitPriceNative = 150.0,
            totalAmountNative = 1500.0,
            nativeCurrency = "USD",
            timestampMillis = 1_000L
        )
        val sell1 = com.example.data.local.TransactionEntity(
            id = 3L,
            holdingId = 10L,
            symbol = "AAPL",
            assetName = "Apple Inc.",
            assetClass = "STOCK",
            type = "SELL",
            quantity = 5.0,
            unitType = "SHARES",
            unitPriceNative = 160.0,
            totalAmountNative = 800.0,
            nativeCurrency = "USD",
            timestampMillis = 3_000L
        )

        val combined = com.example.data.repository.PortfolioRepository.replayHoldingFromTransactions(
            transactions = listOf(buy1, buy2, sell1),
            isCash = false
        )
        assertEquals(15.0, combined.quantity, 0.0001)
        assertEquals(125.0, combined.averageCostPerUnit!!, 0.0001)
        assertEquals(1_000L, combined.buyDateMillis)

        // Deleting buy2 reverts quantity back to 10 - 5 = 5, avgCost back to 100.0, buyDate back to 2_000L
        val afterDeletingBuy2 = com.example.data.repository.PortfolioRepository.replayHoldingFromTransactions(
            transactions = listOf(buy1, sell1),
            isCash = false
        )
        assertEquals(5.0, afterDeletingBuy2.quantity, 0.0001)
        assertEquals(100.0, afterDeletingBuy2.averageCostPerUnit!!, 0.0001)
        assertEquals(2_000L, afterDeletingBuy2.buyDateMillis)

        // Deleting buy2 when there was no sell reverts to original buy1 state (10 @ 100.0)
        val afterDeletingOnlyNewBuy = com.example.data.repository.PortfolioRepository.replayHoldingFromTransactions(
            transactions = listOf(buy1),
            isCash = false
        )
        assertEquals(10.0, afterDeletingOnlyNewBuy.quantity, 0.0001)
        assertEquals(100.0, afterDeletingOnlyNewBuy.averageCostPerUnit!!, 0.0001)
        assertEquals(2_000L, afterDeletingOnlyNewBuy.buyDateMillis)
    }

    @Test
    fun pick_best_display_name_avoids_truncated_short_name() {
        val resolved = com.example.data.repository.PortfolioRepository.pickBestDisplayName(
            longName = "Vanguard Total World Stock Index Fund ETF Shares",
            shortName = "Vanguard Total World Stock Inde",
            fallback = "VT"
        )
        assertEquals("Vanguard Total World Stock Index Fund ETF Shares", resolved)

        val fallbackToShort = com.example.data.repository.PortfolioRepository.pickBestDisplayName(
            longName = null,
            shortName = "Bank Central Asia",
            fallback = "BBCA.JK"
        )
        assertEquals("Bank Central Asia", fallbackToShort)

        val fallbackToSymbol = com.example.data.repository.PortfolioRepository.pickBestDisplayName(
            longName = "   ",
            shortName = null,
            fallback = "CUSTOM"
        )
        assertEquals("CUSTOM", fallbackToSymbol)
    }

    @Test
    fun comex_and_nymex_commodities_close_during_maintenance_and_weekend() {
        val nyTz = java.util.TimeZone.getTimeZone("America/New_York")
        fun nyEpochSec(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int): Long {
            val cal = java.util.Calendar.getInstance(nyTz)
            cal.clear()
            cal.set(year, monthZeroBased, day, hour, minute, 0)
            return cal.timeInMillis / 1000L
        }

        val MarketOpen = com.example.domain.model.MarketStatus.OPEN
        val MarketClosed = com.example.domain.model.MarketStatus.CLOSED
        val symbols = listOf("GC=F", "SI=F", "CL=F", "BZ=F", "NG=F")

        // Nov 18, 2026 is Wednesday
        val wedOpenMorning = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 10, 30)
        val wedMaintenanceStart = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 17, 0)
        val wedMaintenanceMid = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 17, 45)
        val wedReopen = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 18, 0)

        // Nov 20, 2026 is Friday; Nov 21 Saturday; Nov 22 Sunday
        val friBeforeClose = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 16, 59)
        val friAfterClose = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 17, 0)
        val satMidday = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 21, 12, 0)
        val sunAfternoonClosed = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 22, 15, 0)
        val sunBeforeOpen = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 22, 17, 59)
        val sunOpenEvening = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 22, 18, 0)

        for (sym in symbols) {
            // Even if Yahoo reports REGULAR 24h window, maintenance & Sunday/weekend close must be CLOSED
            val misleadingYahooState = "REGULAR|0|9999999999"

            assertEquals("$sym should be OPEN Wed 10:30 ET", MarketOpen,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, wedOpenMorning, sym))
            assertEquals("$sym should be CLOSED Wed 17:00 ET (maintenance)", MarketClosed,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, wedMaintenanceStart, sym))
            assertEquals("$sym should be CLOSED Wed 17:45 ET (maintenance)", MarketClosed,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, wedMaintenanceMid, sym))
            assertEquals("$sym should be OPEN Wed 18:00 ET (reopen)", MarketOpen,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, wedReopen, sym))

            assertEquals("$sym should be OPEN Fri 16:59 ET", MarketOpen,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, friBeforeClose, sym))
            assertEquals("$sym should be CLOSED Fri 17:00 ET", MarketClosed,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, friAfterClose, sym))
            assertEquals("$sym should be CLOSED Saturday", MarketClosed,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, satMidday, sym))
            assertEquals("$sym should be CLOSED Sunday 15:00 ET", MarketClosed,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, sunAfternoonClosed, sym))
            assertEquals("$sym should be CLOSED Sunday 17:59 ET", MarketClosed,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, sunBeforeOpen, sym))
            assertEquals("$sym should be OPEN Sunday 18:00 ET", MarketOpen,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus(misleadingYahooState, sunOpenEvening, sym))

            // Stale Sunday CLOSED cache should NOT keep Monday/Wednesday open hours stuck CLOSED
            assertEquals("$sym stale Sunday CLOSED flips OPEN Wed", MarketOpen,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus("CLOSED", wedOpenMorning, sym, fetchedAtSec = sunAfternoonClosed))

            // Fresh holiday CLOSED fetched during normally open hours MUST stay CLOSED
            assertEquals("$sym fresh holiday CLOSED stays CLOSED", MarketClosed,
                com.example.data.repository.PortfolioRepository.resolveMarketStatus("CLOSED", wedOpenMorning, sym, fetchedAtSec = wedOpenMorning - 60L))
        }
    }

    @Test
    fun backup_codec_round_trip_and_validation() {
        val payload = com.example.data.backup.ValorisBackupPayload(
            exportedAtMillis = 1_795_000_000_000L,
            holdings = listOf(
                com.example.data.backup.BackupHolding(
                    id = 42L,
                    symbol = "GC=F",
                    name = "Gold Futures",
                    assetClass = "COMMODITY",
                    quantity = 15.5,
                    unitType = "GRAMS",
                    averageCostPerUnit = 85.0,
                    nativeCurrency = "USD",
                    accountLabel = "Vault",
                    buyDateMillis = 1_790_000_000_000L,
                    updatedAt = 1_795_000_000_000L
                )
            ),
            transactions = listOf(
                com.example.data.backup.BackupTransaction(
                    id = 7L,
                    holdingId = 42L,
                    symbol = "GC=F",
                    assetName = "Gold Futures",
                    assetClass = "COMMODITY",
                    type = "BUY",
                    quantity = 15.5,
                    unitType = "GRAMS",
                    unitPriceNative = 85.0,
                    totalAmountNative = 1317.5,
                    nativeCurrency = "USD",
                    timestampMillis = 1_790_000_000_000L,
                    note = "Buy lot"
                )
            ),
            snapshots = listOf(
                com.example.data.backup.BackupSnapshot(
                    timestamp = 1_794_999_000_000L,
                    totalValueUsd = 1400.0
                )
            ),
            preferences = com.example.data.backup.BackupPreferences(
                displayCurrency = "IDR",
                isBalanceHidden = true,
                refreshIntervalMinutes = 15,
                themeMode = "DARK",
                useCompactNumbers = true,
                showPnlOnCards = true,
                showExtendedHoursPrice = true,
                overviewGraphMode = "PROFIT_LOSS",
                defaultChartTimeframe = "YEAR",
                ignoreFxChangesInGraph = true
            )
        )

        val json = com.example.data.backup.PortfolioBackupCodec.encode(payload)
        val decoded = com.example.data.backup.PortfolioBackupCodec.decodeAndValidate(json).getOrThrow()

        assertEquals(1, decoded.holdings.size)
        assertEquals(42L, decoded.holdings.first().id)
        assertEquals("GC=F", decoded.holdings.first().symbol)
        assertEquals(15.5, decoded.holdings.first().quantity, 0.0001)
        assertEquals(1, decoded.transactions.size)
        assertEquals(42L, decoded.transactions.first().holdingId)
        assertEquals(1, decoded.snapshots.size)
        assertEquals("DARK", decoded.preferences?.themeMode)
        assertEquals("PROFIT_LOSS", decoded.preferences?.overviewGraphMode)
        assertEquals("YEAR", decoded.preferences?.defaultChartTimeframe)
        assertEquals(true, decoded.preferences?.ignoreFxChangesInGraph)

        // Reject invalid payloads cleanly
        assertTrue(com.example.data.backup.PortfolioBackupCodec.decodeAndValidate("").isFailure)
        assertTrue(com.example.data.backup.PortfolioBackupCodec.decodeAndValidate("{}").isFailure)
        assertTrue(
            com.example.data.backup.PortfolioBackupCodec.decodeAndValidate(
                """{"format":"other_app","schemaVersion":1,"exportedAtMillis":123}"""
            ).isFailure
        )
    }

    @Test
    fun commodity_grams_manual_offline_and_live_valuation_is_unit_consistent() {
        val rates = mapOf("USD" to 1.0, "IDR" to 16000.0)
        val now = 1_795_000_000_000L

        // 1. Manual override per gram: 10g @ Rp 1,500,000/g => Rp 15,000,000 (not divided by 31.1035)
        val manualGold = com.example.domain.model.Holding(
            id = 1L,
            symbol = "GC=F",
            name = "Antam Gold",
            assetClass = com.example.domain.model.AssetClass.COMMODITY,
            quantity = 10.0,
            unitType = UnitType.GRAMS,
            averageCostPerUnit = 1_200_000.0,
            nativeCurrency = "IDR",
            manualPriceOverride = 1_500_000.0,
            updatedAt = now
        )
        val valuedManual = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = manualGold,
            cachedQuote = com.example.data.local.CachedQuoteEntity(
                symbol = "GC=F",
                priceNative = 2650.0,
                previousCloseNative = 2600.0,
                currency = "USD",
                dayChangePercent = 1.92,
                marketState = "REGULAR",
                displayName = "Gold Futures",
                sparklineCsv = "",
                fetchedAt = now
            ),
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            showExtendedHoursPrice = false,
            ratesPerUsd = rates,
            nowMillis = now
        )
        assertEquals(1_500_000.0, valuedManual.unitQuoteNative, 0.01)
        assertEquals(15_000_000.0, valuedManual.totalValueDisplay, 0.01)
        assertEquals(3_000_000.0, valuedManual.unrealizedGainDisplay!!, 0.01)
        assertEquals(25.0, valuedManual.unrealizedGainPercent!!, 0.01)

        // 2. Offline fallback with no cached quote uses avgCost per gram directly
        val offlineGold = manualGold.copy(manualPriceOverride = null)
        val valuedOffline = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = offlineGold,
            cachedQuote = null,
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            showExtendedHoursPrice = false,
            ratesPerUsd = rates,
            nowMillis = now
        )
        assertEquals(1_200_000.0, valuedOffline.unitQuoteNative, 0.01)
        assertEquals(12_000_000.0, valuedOffline.totalValueDisplay, 0.01)
        assertEquals(0.0, valuedOffline.unrealizedGainDisplay!!, 0.01)

        // 3. Live Yahoo Futures quote ($3,110.34768 / troy oz == $100/g) -> 10g = $1,000 USD
        val liveGold = com.example.domain.model.Holding(
            id = 2L,
            symbol = "GC=F",
            name = "Gold Futures",
            assetClass = com.example.domain.model.AssetClass.COMMODITY,
            quantity = 10.0,
            unitType = UnitType.GRAMS,
            averageCostPerUnit = 90.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            updatedAt = now
        )
        val valuedLive = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = liveGold,
            cachedQuote = com.example.data.local.CachedQuoteEntity(
                symbol = "GC=F",
                priceNative = 100.0 * CurrencyFormatter.GRAMS_PER_TROY_OZ,
                previousCloseNative = 95.0 * CurrencyFormatter.GRAMS_PER_TROY_OZ,
                currency = "USD",
                dayChangePercent = 5.26,
                marketState = "REGULAR",
                displayName = "Gold Futures",
                sparklineCsv = "",
                fetchedAt = now
            ),
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            showExtendedHoursPrice = false,
            ratesPerUsd = rates,
            nowMillis = now
        )
        assertEquals(100.0, valuedLive.unitQuoteNative, 0.001)
        assertEquals(1000.0, valuedLive.totalValueDisplay, 0.01)
        assertEquals(100.0, valuedLive.unrealizedGainDisplay!!, 0.01)
    }

    @Test
    fun pre_market_does_not_return_stale_post_market_price() {
        val result = com.example.data.repository.PortfolioRepository.extractExtendedHoursPrice(
            marketState = "PRE",
            regularMarketPrice = 100.0,
            regularMarketTimeSec = 1000L,
            regularStartSec = 2000L,
            regularEndSec = 3000L,
            preMarketPrice = null,
            postMarketPrice = 105.0,
            timestamps = emptyList(),
            closes = emptyList()
        )
        assertEquals(null, result)
    }

    @Test
    fun date_picker_utc_conversion_preserves_calendar_day_across_timezones() {
        val utcTz = java.util.TimeZone.getTimeZone("UTC")
        val pstTz = java.util.TimeZone.getTimeZone("America/Los_Angeles")
        val wibTz = java.util.TimeZone.getTimeZone("Asia/Jakarta")

        // User taps Nov 23, 2026 in Material 3 DatePicker -> selectedDateMillis is 2026-11-23T00:00:00Z
        val utcCal = java.util.Calendar.getInstance(utcTz).apply {
            clear()
            set(2026, java.util.Calendar.NOVEMBER, 23, 0, 0, 0)
        }
        val selectedUtcMidnight = utcCal.timeInMillis

        val localNoonPst = CurrencyFormatter.utcDatePickerMillisToLocalNoon(selectedUtcMidnight, pstTz)
        val pstCal = java.util.Calendar.getInstance(pstTz).apply { timeInMillis = localNoonPst }
        assertEquals(2026, pstCal.get(java.util.Calendar.YEAR))
        assertEquals(java.util.Calendar.NOVEMBER, pstCal.get(java.util.Calendar.MONTH))
        assertEquals(23, pstCal.get(java.util.Calendar.DAY_OF_MONTH))

        val roundTripUtc = CurrencyFormatter.localMillisToUtcDatePickerMillis(localNoonPst, pstTz)
        assertEquals(selectedUtcMidnight, roundTripUtc)

        val localNoonWib = CurrencyFormatter.utcDatePickerMillisToLocalNoon(selectedUtcMidnight, wibTz)
        val wibCal = java.util.Calendar.getInstance(wibTz).apply { timeInMillis = localNoonWib }
        assertEquals(23, wibCal.get(java.util.Calendar.DAY_OF_MONTH))

        // Tiny prices preserve precision instead of formatting to "0"
        assertEquals("0.00002", CurrencyFormatter.formatPlainInputNumber(0.00002))
        assertEquals("85.25", CurrencyFormatter.formatPlainInputNumber(85.2500))
    }

    @Test
    fun calculate_holding_mwr_percent() {
        val now = 1_795_000_000_000L
        val holding = com.example.domain.model.Holding(
            id = 1L,
            symbol = "AAPL",
            name = "Apple Inc.",
            assetClass = com.example.domain.model.AssetClass.STOCK,
            quantity = 1010.0,
            unitType = UnitType.SHARES,
            averageCostPerUnit = 119.80,
            nativeCurrency = "USD",
            updatedAt = now
        )
        val buy1 = com.example.data.local.TransactionEntity(
            id = 1L,
            holdingId = 1L,
            symbol = "AAPL",
            assetName = "Apple Inc.",
            assetClass = "STOCK",
            type = "BUY",
            quantity = 10.0,
            unitType = "SHARES",
            unitPriceNative = 100.0,
            totalAmountNative = 1000.0,
            nativeCurrency = "USD",
            timestampMillis = 1_000L
        )
        val buy2 = com.example.data.local.TransactionEntity(
            id = 2L,
            holdingId = 1L,
            symbol = "AAPL",
            assetName = "Apple Inc.",
            assetClass = "STOCK",
            type = "BUY",
            quantity = 1000.0,
            unitType = "SHARES",
            unitPriceNative = 120.0,
            totalAmountNative = 120_000.0,
            nativeCurrency = "USD",
            timestampMillis = 2_000L
        )
        val mwr = com.example.data.repository.PortfolioRepository.calculateHoldingMwrPercent(
            holding = holding,
            holdingTransactions = listOf(buy1, buy2),
            currentUnitQuoteNative = 132.0,
            fallbackSimplePercent = 10.18
        )
        val expectedMwr = ((1010.0 * 132.0 - (1000.0 + 120000.0)) / (1000.0 + 120000.0)) * 100.0
        assertEquals(expectedMwr, mwr!!, 0.01)
    }

    @Test
    fun evaluate_valued_holding_distinguishes_extended_vs_24h_and_overnight_post_price() {
        val nyTz = java.util.TimeZone.getTimeZone("America/New_York")
        fun nyEpochMillis(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int): Long {
            val cal = java.util.Calendar.getInstance(nyTz)
            cal.clear()
            cal.set(year, monthZeroBased, day, hour, minute, 0)
            return cal.timeInMillis
        }

        val now = nyEpochMillis(2026, java.util.Calendar.DECEMBER, 4, 0, 30) // Fri 00:30 ET (Overnight)
        val thuRegStartSec = nyEpochMillis(2026, java.util.Calendar.DECEMBER, 3, 9, 30) / 1000L
        val thuRegEndSec = nyEpochMillis(2026, java.util.Calendar.DECEMBER, 3, 16, 0) / 1000L

        val stock = com.example.domain.model.Holding(
            id = 1L,
            symbol = "NVDA",
            name = "NVIDIA Corp.",
            assetClass = com.example.domain.model.AssetClass.STOCK,
            quantity = 10.0,
            unitType = UnitType.SHARES,
            averageCostPerUnit = 100.0,
            nativeCurrency = "USD",
            updatedAt = now
        )

        val preQuote = com.example.data.local.CachedQuoteEntity(
            symbol = "NVDA",
            priceNative = 140.0,
            previousCloseNative = 138.0,
            extendedPriceNative = 145.6,
            currency = "USD",
            dayChangePercent = 1.45,
            marketState = "PRE",
            displayName = "NVIDIA Corp.",
            sparklineCsv = "",
            fetchedAt = now
        )
        val valuedPre = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = stock,
            cachedQuote = preQuote,
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            showExtendedHoursPrice = true,
            ratesPerUsd = sampleRates,
            nowMillis = now
        )
        assertEquals(com.example.domain.model.MarketStatus.PRE_MARKET, valuedPre.marketStatus)
        assertEquals(140.0, valuedPre.regularCloseNative, 0.001)
        assertEquals(145.6, valuedPre.extendedPriceNative!!, 0.001)
        assertEquals(145.6, valuedPre.unitQuoteNative, 0.001)
        assertTrue(valuedPre.isUsingExtendedHoursPrice)
        assertEquals(
            com.example.domain.model.ExtendedSessionBadgeType.EXTENDED_PRE_POST,
            valuedPre.sessionBadgeType
        )

        val valuedRegular = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = stock,
            cachedQuote = preQuote.copy(marketState = "REGULAR"),
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            showExtendedHoursPrice = true,
            ratesPerUsd = sampleRates,
            nowMillis = now
        )
        assertEquals(com.example.domain.model.MarketStatus.OPEN, valuedRegular.marketStatus)
        assertEquals(140.0, valuedRegular.unitQuoteNative, 0.001)
        assertEquals(false, valuedRegular.isUsingExtendedHoursPrice)
        assertEquals(
            com.example.domain.model.ExtendedSessionBadgeType.EXTENDED_PRE_POST,
            valuedRegular.sessionBadgeType
        )

        // Fresh Yahoo "CLOSED" quote during US Overnight (00:30 ET) -> OVERNIGHT + last Post-Market price
        val valuedOvernight = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = stock,
            cachedQuote = preQuote.copy(marketState = "CLOSED|$thuRegStartSec|$thuRegEndSec"),
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            showExtendedHoursPrice = true,
            ratesPerUsd = sampleRates,
            nowMillis = now
        )
        assertEquals(com.example.domain.model.MarketStatus.OVERNIGHT, valuedOvernight.marketStatus)
        assertEquals(145.6, valuedOvernight.unitQuoteNative, 0.001)
        assertTrue(valuedOvernight.isUsingExtendedHoursPrice)
        assertEquals(
            com.example.domain.model.ExtendedSessionBadgeType.EXTENDED_PRE_POST,
            valuedOvernight.sessionBadgeType
        )

        // Extended toggle OFF hides Ext badge and falls back to Regular Close
        val valuedExtOff = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = stock,
            cachedQuote = preQuote.copy(marketState = "CLOSED|$thuRegStartSec|$thuRegEndSec"),
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            showExtendedHoursPrice = false,
            ratesPerUsd = sampleRates,
            nowMillis = now
        )
        assertEquals(140.0, valuedExtOff.unitQuoteNative, 0.001)
        assertEquals(null, valuedExtOff.sessionBadgeType)

        // Futures/FX receive 24h badge; IDX stocks & local Pegadaian gold receive no badge
        val goldFuture = stock.copy(id = 2L, symbol = "GC=F", assetClass = com.example.domain.model.AssetClass.COMMODITY)
        val valuedFuture = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = goldFuture,
            cachedQuote = preQuote.copy(symbol = "GC=F", marketState = "REGULAR", extendedPriceNative = null),
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            showExtendedHoursPrice = false,
            ratesPerUsd = sampleRates,
            nowMillis = now
        )
        assertEquals(
            com.example.domain.model.ExtendedSessionBadgeType.MARKET_24H,
            valuedFuture.sessionBadgeType
        )

        val idxStock = stock.copy(id = 3L, symbol = "BBCA.JK", nativeCurrency = "IDR")
        val valuedIdx = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = idxStock,
            cachedQuote = preQuote.copy(symbol = "BBCA.JK", currency = "IDR", marketState = "CLOSED", extendedPriceNative = null),
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            showExtendedHoursPrice = true,
            ratesPerUsd = sampleRates,
            nowMillis = now
        )
        assertEquals(null, valuedIdx.sessionBadgeType)

        val pegadaian = stock.copy(
            id = 4L,
            symbol = "PEGADAIAN-GOLD",
            assetClass = com.example.domain.model.AssetClass.COMMODITY,
            unitType = UnitType.GRAMS,
            nativeCurrency = "IDR"
        )
        val valuedPegadaian = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = pegadaian,
            cachedQuote = preQuote.copy(symbol = "PEGADAIAN-GOLD", currency = "IDR", marketState = "REGULAR", extendedPriceNative = null),
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            showExtendedHoursPrice = true,
            ratesPerUsd = sampleRates,
            nowMillis = now
        )
        assertEquals(null, valuedPegadaian.sessionBadgeType)
    }

    @Test
    fun compute_chart_extended_hours_overlay_marks_outside_hours_and_baseline() {
        val nyTz = java.util.TimeZone.getTimeZone("America/New_York")
        fun nyEpochSec(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int): Long {
            val cal = java.util.Calendar.getInstance(nyTz)
            cal.clear()
            cal.set(year, monthZeroBased, day, hour, minute, 0)
            return cal.timeInMillis / 1000L
        }

        // Wednesday Nov 18, 2026: Regular 09:30 - 16:00 ET
        val regStart = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 9, 30)
        val regEnd = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 16, 0)

        val prePt = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 8, 0)
        val openPt = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 11, 30)
        val postPt = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 18, 15)

        val pts = listOf(
            com.example.domain.model.HistoricalPoint(prePt, 141.0),
            com.example.domain.model.HistoricalPoint(openPt, 143.0),
            com.example.domain.model.HistoricalPoint(postPt, 146.0)
        )
        val history = com.example.data.repository.SymbolHistoryWithMeta(
            points = pts,
            regularStartSec = regStart,
            regularEndSec = regEnd,
            exchangeTimezoneName = "America/New_York",
            regularCloseBaselineNative = 144.0
        )

        val overlay = com.example.data.repository.PortfolioRepository.computeChartExtendedHoursOverlay(
            history = history,
            points = pts,
            scaleFactor = 1.0
        )
        assertEquals(listOf(true, false, true), overlay?.isOutsideRegularHours)
        assertEquals(144.0, overlay?.regularCloseBaselineValue!!, 0.001)
    }

    @Test
    fun closed_market_extracts_latest_post_market_candle_at_or_after_regular_end() {
        val extWhenClosed = com.example.data.repository.PortfolioRepository.extractExtendedHoursPrice(
            marketState = "CLOSED",
            regularMarketPrice = 180.0,
            regularMarketTimeSec = 1601L,
            regularStartSec = 1000L,
            regularEndSec = 1600L,
            preMarketPrice = null,
            postMarketPrice = null,
            timestamps = listOf(1500L, 1600L),
            closes = listOf(179.5, 181.25)
        )
        assertEquals(181.25, extWhenClosed!!, 0.0001)
    }

    @Test
    fun per_day_trading_periods_handles_early_close_nov_27_and_post_boundary() {
        val nyTz = java.util.TimeZone.getTimeZone("America/New_York")
        fun nyEpochSec(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int): Long {
            val cal = java.util.Calendar.getInstance(nyTz)
            cal.clear()
            cal.set(year, monthZeroBased, day, hour, minute, 0)
            return cal.timeInMillis / 1000L
        }

        val wedWindow = com.example.data.repository.TradingSessionWindow(
            startSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 25, 9, 30),
            endSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 25, 16, 0)
        )
        val friEarlyCloseWindow = com.example.data.repository.TradingSessionWindow(
            startSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 9, 30),
            endSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 13, 0)
        )

        val wedAfternoon = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 25, 15, 0)
        val thuHoliday = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 26, 11, 0)
        val friPre = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 9, 15)
        val friOpen = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 9, 30)
        val friLastRegular = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 12, 45)
        val friOnePmCloseBar = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 13, 0)
        val friTwoPmPost = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 14, 0)

        val pts = listOf(
            com.example.domain.model.HistoricalPoint(wedAfternoon, 540.0),
            com.example.domain.model.HistoricalPoint(thuHoliday, 540.5),
            com.example.domain.model.HistoricalPoint(friPre, 541.0),
            com.example.domain.model.HistoricalPoint(friOpen, 542.0),
            com.example.domain.model.HistoricalPoint(friLastRegular, 543.0),
            com.example.domain.model.HistoricalPoint(friOnePmCloseBar, 543.5),
            com.example.domain.model.HistoricalPoint(friTwoPmPost, 544.0)
        )
        val history = com.example.data.repository.SymbolHistoryWithMeta(
            points = pts,
            regularStartSec = friEarlyCloseWindow.startSec,
            regularEndSec = friEarlyCloseWindow.endSec,
            regularWindows = listOf(wedWindow, friEarlyCloseWindow),
            exchangeTimezoneName = "America/New_York",
            regularCloseBaselineNative = 543.0
        )

        val overlay = com.example.data.repository.PortfolioRepository.computeChartExtendedHoursOverlay(
            history = history,
            points = pts
        )
        assertEquals(
            listOf(false, true, true, false, false, true, true),
            overlay?.isOutsideRegularHours
        )
    }

    @Test
    fun chart_timezone_mode_formats_market_timezone() {
        val nyTz = java.util.TimeZone.getTimeZone("America/New_York")
        val cal = java.util.Calendar.getInstance(nyTz).apply {
            clear()
            set(2026, java.util.Calendar.NOVEMBER, 27, 13, 0, 0)
        }
        val tsSec = cal.timeInMillis / 1000L

        assertEquals(
            "America/New_York",
            CurrencyFormatter.resolveChartTimeZone(
                "America/New_York",
                com.example.domain.model.ChartTimezoneMode.MARKET_TIMEZONE
            ).id
        )
        assertEquals(
            "13:00 EST",
            CurrencyFormatter.formatChartAxisDate(
                timestampSec = tsSec,
                timeframe = com.example.domain.model.ChartTimeframe.ONE_DAY,
                timezoneId = "America/New_York",
                timezoneMode = com.example.domain.model.ChartTimezoneMode.MARKET_TIMEZONE
            )
        )
        assertEquals(
            "Nov 27, 13:00 EST",
            CurrencyFormatter.formatChartScrubDate(
                timestampSec = tsSec,
                timeframe = com.example.domain.model.ChartTimeframe.FIVE_DAYS,
                timezoneId = "America/New_York",
                timezoneMode = com.example.domain.model.ChartTimezoneMode.MARKET_TIMEZONE
            )
        )
    }

    @Test
    fun foreign_stock_valuation_and_mwr_account_for_historical_fx_and_separate_asset_vs_fx_pnl() {
        val dayMs = 86_400_000L
        val buyMs = 1_790_000_000_000L
        val nowMs = buyMs + 30 * dayMs
        val buySec = buyMs / 1000L

        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_000.0)
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(buySec, 15_000.0),
                com.example.domain.model.HistoricalPoint(buySec + 86_400L, 15_500.0),
                com.example.domain.model.HistoricalPoint(nowMs / 1000L, 16_000.0)
            )
        )

        val holding = com.example.domain.model.Holding(
            id = 10L,
            symbol = "VOO",
            name = "Vanguard S&P 500 ETF",
            assetClass = com.example.domain.model.AssetClass.ETF,
            quantity = 10.0,
            unitType = UnitType.SHARES,
            averageCostPerUnit = 100.0,
            nativeCurrency = "USD",
            buyDateMillis = buyMs,
            updatedAt = nowMs
        )
        val buyTx = com.example.data.local.TransactionEntity(
            id = 1L,
            holdingId = 10L,
            symbol = "VOO",
            assetName = "Vanguard S&P 500 ETF",
            assetClass = "ETF",
            type = "BUY",
            quantity = 10.0,
            unitType = "SHARES",
            unitPriceNative = 100.0,
            totalAmountNative = 1_000.0,
            nativeCurrency = "USD",
            timestampMillis = buyMs
        )
        val quote = com.example.data.local.CachedQuoteEntity(
            symbol = "VOO",
            priceNative = 110.0,
            previousCloseNative = 109.0,
            currency = "USD",
            dayChangePercent = 0.92,
            marketState = "REGULAR",
            displayName = "Vanguard S&P 500 ETF",
            sparklineCsv = "",
            fetchedAt = nowMs
        )

        val valued = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = holding,
            cachedQuote = quote,
            latestFxAt = nowMs,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            showExtendedHoursPrice = false,
            ratesPerUsd = liveRates,
            nowMillis = nowMs,
            holdingTransactions = listOf(buyTx),
            historicalFxRatesPerUsd = historicalFx
        )

        // Cost = $1,000 * Rp15,000 = Rp15,000,000; Live = $1,100 * Rp16,000 = Rp17,600,000
        assertEquals(17_600_000.0, valued.totalValueDisplay, 0.01)
        assertEquals(2_600_000.0, valued.unrealizedGainDisplay!!, 0.01)
        assertEquals(1_600_000.0, valued.unrealizedAssetGainDisplay!!, 0.01)
        assertEquals(1_000_000.0, valued.unrealizedFxGainDisplay!!, 0.01)
        assertEquals(
            valued.unrealizedGainDisplay,
            valued.unrealizedAssetGainDisplay + valued.unrealizedFxGainDisplay,
            0.01
        )
        assertEquals(10.0, valued.unrealizedAssetGainPercent!!, 0.001)
        assertEquals(((16_000.0 - 15_000.0) / 15_000.0) * 100.0, valued.unrealizedFxGainPercent!!, 0.001)
        assertEquals(15_000.0, valued.avgBuyFxRateToDisplay!!, 0.01)

        val mwrPct = com.example.data.repository.PortfolioRepository.calculateHoldingMwrPercent(
            holding = valued.holding,
            holdingTransactions = listOf(buyTx),
            currentUnitQuoteNative = valued.unitQuoteNative,
            fallbackSimplePercent = valued.unrealizedGainPercent,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            ratesPerUsd = liveRates,
            historicalFxRatesPerUsd = historicalFx
        )
        assertEquals((2_600_000.0 / 15_000_000.0) * 100.0, mwrPct!!, 0.001)
    }

    @Test
    fun foreign_cash_holding_tracks_fx_gain_only() {
        val buyMs = 1_790_000_000_000L
        val nowMs = buyMs + 10 * 86_400_000L
        val buySec = buyMs / 1000L

        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_000.0)
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(buySec, 15_000.0),
                com.example.domain.model.HistoricalPoint(nowMs / 1000L, 16_000.0)
            )
        )

        val usdCash = com.example.domain.model.Holding(
            id = 20L,
            symbol = "CASH-USD",
            name = "US Dollar",
            assetClass = com.example.domain.model.AssetClass.CASH,
            quantity = 1_000.0,
            unitType = UnitType.CURRENCY_UNIT,
            averageCostPerUnit = null,
            nativeCurrency = "USD",
            buyDateMillis = buyMs,
            updatedAt = nowMs
        )

        val valued = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = usdCash,
            cachedQuote = null,
            latestFxAt = nowMs,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            showExtendedHoursPrice = false,
            ratesPerUsd = liveRates,
            nowMillis = nowMs,
            holdingTransactions = emptyList(),
            historicalFxRatesPerUsd = historicalFx
        )

        assertEquals(16_000_000.0, valued.totalValueDisplay, 0.01)
        assertEquals(1_000_000.0, valued.unrealizedGainDisplay!!, 0.01)
        assertEquals(1_000_000.0, valued.unrealizedFxGainDisplay!!, 0.01)
        assertEquals(0.0, valued.unrealizedAssetGainDisplay!!, 0.01)
        assertEquals(((16_000.0 - 15_000.0) / 15_000.0) * 100.0, valued.unrealizedFxGainPercent!!, 0.001)
        assertEquals(15_000.0, valued.avgBuyFxRateToDisplay!!, 0.01)
    }

    @Test
    fun dual_movement_timeline_accounts_for_fx_and_separates_asset_and_fx_pnl() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val buckets = listOf(b0, b1, b2)

        val txs = listOf(
            com.example.domain.model.AssetTransaction(
                id = 1L,
                symbol = "VOO",
                assetName = "Vanguard S&P 500 ETF",
                assetClass = com.example.domain.model.AssetClass.ETF,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 2L,
                symbol = "VOO",
                assetName = "Vanguard S&P 500 ETF",
                assetClass = com.example.domain.model.AssetClass.ETF,
                type = com.example.domain.model.TransactionType.SELL,
                quantity = 5.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 120.0,
                totalAmountNative = 600.0,
                nativeCurrency = "USD",
                realizedPnlNative = 100.0,
                depositedToCash = false,
                timestampMillis = b2 * 1000L
            )
        )

        val history = mapOf(
            "VOO" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 100.0),
                com.example.domain.model.HistoricalPoint(b1, 110.0),
                com.example.domain.model.HistoricalPoint(b2, 120.0)
            )
        )
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 15_500.0),
                com.example.domain.model.HistoricalPoint(b2, 16_000.0)
            )
        )
        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_000.0)

        val result = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets,
            bucketSeconds = daySec,
            nowMillis = (b2 + daySec) * 1000L,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("VOO" to 120.0),
            effectiveCurrencyBySymbol = mapOf("VOO" to "USD"),
            fxRates = liveRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            useMoneyWeightedReturn = true,
            historicalFxRatesPerUsd = historicalFx
        )

        // b0: bought 10 @ $100 @ Rp15,000 -> price $100, fx 15,000 => 0 P&L
        assertEquals(0.0, result.pnlTimeline[0].totalReturnDisplay, 0.01)

        // b1: 10 sh @ $110 @ Rp15,500 = Rp17,050,000 vs cost Rp15,000,000 => total +Rp2,050,000
        // Asset P&L uses live FX (16,000) so period Asset P&L delta matches Pure Asset (No FX) identically:
        // Asset P&L = $100 * Rp16,000 = Rp1,600,000; FX P&L = Rp2,050,000 - Rp1,600,000 = Rp450,000
        assertEquals(2_050_000.0, result.pnlTimeline[1].totalReturnDisplay, 0.01)
        assertEquals(1_600_000.0, result.pnlTimeline[1].assetPnlDisplay, 0.01)
        assertEquals(450_000.0, result.pnlTimeline[1].fxPnlDisplay, 0.01)

        // b2: sold 5 @ $120 @ Rp16,000 => realized +Rp2,100,000 (Asset Rp1,600,000 + FX Rp500,000)
        //     remaining 5 @ $120 @ Rp16,000 = Rp9,600,000 vs cost Rp7,500,000 => unrealized +Rp2,100,000 (Asset Rp1,600,000 + FX Rp500,000)
        //     Cumulative Total P&L combines unrealized + realized smoothly = Rp4,200,000 (Asset Rp3,200,000 + FX Rp1,000,000)
        assertEquals(2_100_000.0, result.latestRealizedPnlDisplay, 0.01)
        assertEquals(2_100_000.0, result.latestUnrealizedPnlDisplay, 0.01)
        assertEquals(4_200_000.0, result.latestTotalReturnDisplay, 0.01)
        assertEquals(3_200_000.0, result.latestAssetPnlDisplay, 0.01)
        assertEquals(1_000_000.0, result.latestFxPnlDisplay, 0.01)

        result.pnlTimeline.forEach { pt ->
            assertEquals(pt.totalReturnDisplay, pt.assetPnlDisplay + pt.fxPnlDisplay, 0.01)
        }
    }

    @Test
    fun lookup_historical_rate_smooths_linearly_between_daily_open_points_and_live_rate() {
        val daySec = 86_400L
        val d0 = 20_000L * daySec
        val d1 = d0 + daySec
        val nowSec = d1 + daySec

        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(d0, 15_000.0),
                com.example.domain.model.HistoricalPoint(d1, 15_600.0)
            )
        )
        val liveFallback = mapOf("USD" to 1.0, "IDR" to 16_000.0)

        // Exact daily open points
        assertEquals(
            15_000.0,
            com.example.data.repository.PortfolioRepository.lookupHistoricalRatePerUsd("IDR", d0, historicalFx, liveFallback, nowSec),
            0.01
        )
        // Midday (12h) between d0 (15,000) and d1 (15,600) => smoothed to 15,300
        assertEquals(
            15_300.0,
            com.example.data.repository.PortfolioRepository.lookupHistoricalRatePerUsd("IDR", d0 + 43_200L, historicalFx, liveFallback, nowSec),
            0.01
        )
        // Quarter-day (6h) between d0 and d1 => 15,150
        assertEquals(
            15_150.0,
            com.example.data.repository.PortfolioRepository.lookupHistoricalRatePerUsd("IDR", d0 + 21_600L, historicalFx, liveFallback, nowSec),
            0.01
        )
        // Halfway between last daily open d1 (15,600) and live rate at nowSec (16,000) => 15,800
        assertEquals(
            15_800.0,
            com.example.data.repository.PortfolioRepository.lookupHistoricalRatePerUsd("IDR", d1 + 43_200L, historicalFx, liveFallback, nowSec),
            0.01
        )
        // At nowSec => exact live rate (16,000)
        assertEquals(
            16_000.0,
            com.example.data.repository.PortfolioRepository.lookupHistoricalRatePerUsd("IDR", nowSec, historicalFx, liveFallback, nowSec),
            0.01
        )
    }

    @Test
    fun historical_fx_inversion_detector_flags_inverted_pairs_only() {
        assertTrue(com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("EUR", 1.08))
        assertEquals(false, com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("EUR", 0.92))
        assertTrue(com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("GBP", 1.27))
        assertEquals(false, com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("GBP", 0.79))
        assertTrue(com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("AUD", 0.65))
        assertEquals(false, com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("AUD", 1.53))
        assertEquals(false, com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("IDR", 16_000.0))
        assertEquals(false, com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("SGD", 1.35))
        assertEquals(false, com.example.data.repository.PortfolioRepository.isHistoricalFxLikelyInverted("USD", 1.0))
    }

    @Test
    fun stronger_fx_quote_always_presents_larger_unit_first_and_converts_both_directions() {
        val ratesPerUsd = mapOf("USD" to 1.0, "IDR" to 16_250.0, "EUR" to 0.92, "SGD" to 1.34)

        // IDR -> USD should still quote 1 USD = 16250 IDR (no 0.000062 decimals)
        val usdIdr = CurrencyFormatter.resolveStrongerFxQuote("IDR", "USD", ratesPerUsd)
        assertEquals("USD", usdIdr.baseCurrency)
        assertEquals("IDR", usdIdr.quoteCurrency)
        assertEquals(16_250.0, usdIdr.defaultRate, 0.001)
        assertEquals("16250", CurrencyFormatter.formatStrongerRateInput(usdIdr.defaultRate))
        // Converting 16,250,000 IDR -> USD divides by 16,250
        val idrToUsdFactor = usdIdr.toDirectionalRate("IDR", "USD", 16_250.0)
        assertEquals(1_000.0, 16_250_000.0 * idrToUsdFactor, 0.001)
        // Converting 1,000 USD -> IDR multiplies by 16,250
        val usdToIdrFactor = usdIdr.toDirectionalRate("USD", "IDR", 16_250.0)
        assertEquals(16_250_000.0, 1_000.0 * usdToIdrFactor, 0.001)

        // EUR vs USD: EUR is stronger (0.92 < 1.0) => 1 EUR = ~1.087 USD
        val eurUsd = CurrencyFormatter.resolveStrongerFxQuote("USD", "EUR", ratesPerUsd)
        assertEquals("EUR", eurUsd.baseCurrency)
        assertEquals("USD", eurUsd.quoteCurrency)
        assertEquals(1.0 / 0.92, eurUsd.defaultRate, 0.0001)

        // SGD vs IDR: SGD is stronger (1.34 < 16250) => 1 SGD = ~12126.87 IDR
        val sgdIdr = CurrencyFormatter.resolveStrongerFxQuote("IDR", "SGD", ratesPerUsd)
        assertEquals("SGD", sgdIdr.baseCurrency)
        assertEquals("IDR", sgdIdr.quoteCurrency)
        assertEquals(16_250.0 / 1.34, sgdIdr.defaultRate, 0.01)
    }

    @Test
    fun custom_buy_fx_stored_in_counter_amount_overrides_historical_fx_cost_basis() {
        val buyMs = 1_790_000_000_000L
        val nowMs = buyMs + 10 * 86_400_000L

        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_500.0)
        // Historical FX says 15,000, but user executed at custom FX 1 USD = 16,000 IDR
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(buyMs / 1000L, 15_000.0)
            )
        )

        val holding = com.example.domain.model.Holding(
            id = 55L,
            symbol = "VOO",
            name = "Vanguard S&P 500 ETF",
            assetClass = com.example.domain.model.AssetClass.ETF,
            quantity = 10.0,
            unitType = UnitType.SHARES,
            averageCostPerUnit = 100.0,
            nativeCurrency = "USD",
            buyDateMillis = buyMs,
            updatedAt = nowMs
        )
        val cachedQuote = com.example.data.local.CachedQuoteEntity(
            symbol = "VOO",
            priceNative = 110.0,
            previousCloseNative = 109.0,
            currency = "USD",
            dayChangePercent = 0.9,
            marketState = "REGULAR",
            displayName = "Vanguard S&P 500 ETF",
            sparklineCsv = "",
            fetchedAt = nowMs
        )
        val buyTx = com.example.data.local.TransactionEntity(
            id = 99L,
            holdingId = 55L,
            symbol = "VOO",
            assetName = "Vanguard S&P 500 ETF",
            assetClass = "ETF",
            type = "BUY",
            quantity = 10.0,
            unitType = "SHARES",
            unitPriceNative = 100.0,
            totalAmountNative = 1_000.0,
            nativeCurrency = "USD",
            counterCurrency = "IDR",
            counterAmount = 1_000.0 * 16_000.0,
            timestampMillis = buyMs
        )

        val valued = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = holding,
            cachedQuote = cachedQuote,
            latestFxAt = nowMs,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            showExtendedHoursPrice = false,
            ratesPerUsd = liveRates,
            nowMillis = nowMs,
            holdingTransactions = listOf(buyTx),
            historicalFxRatesPerUsd = historicalFx
        )

        assertEquals(16_000.0, valued.avgBuyFxRateToDisplay!!, 0.01)
        // Value = 10 * 110 * 16,500 = 18,150,000; Cost = 10 * 100 * 16,000 = 16,000,000 => Gain = 2,150,000
        assertEquals(2_150_000.0, valued.unrealizedGainDisplay!!, 0.01)
        // FX gain = 1,000 * (16,500 - 16,000) = 500,000
        assertEquals(500_000.0, valued.unrealizedFxGainDisplay!!, 0.01)
    }

    @Test
    fun compute_dual_movement_timelines_ignores_fx_changes_when_enabled() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val buckets = listOf(b0, b1, b2)

        val txs = listOf(
            com.example.domain.model.AssetTransaction(
                id = 1L,
                symbol = "VOO",
                assetName = "Vanguard S&P 500 ETF",
                assetClass = com.example.domain.model.AssetClass.ETF,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 100.0,
                totalAmountNative = 1000.0,
                nativeCurrency = "USD",
                counterCurrency = "IDR",
                counterAmount = 15_000_000.0,
                timestampMillis = b0 * 1000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 2L,
                symbol = "CASH-USD",
                assetName = "US Dollar",
                assetClass = com.example.domain.model.AssetClass.CASH,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 500.0,
                unitType = UnitType.CURRENCY_UNIT,
                unitPriceNative = 1.0,
                totalAmountNative = 500.0,
                nativeCurrency = "USD",
                counterCurrency = "IDR",
                counterAmount = 7_500_000.0,
                timestampMillis = b0 * 1000L
            )
        )
        val history = mapOf(
            "VOO" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 100.0),
                com.example.domain.model.HistoricalPoint(b1, 110.0),
                com.example.domain.model.HistoricalPoint(b2, 120.0)
            )
        )
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 15_500.0),
                com.example.domain.model.HistoricalPoint(b2, 16_000.0)
            )
        )
        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_000.0)

        val result = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets,
            bucketSeconds = daySec,
            nowMillis = (b2 + daySec) * 1000L,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("VOO" to 120.0),
            effectiveCurrencyBySymbol = mapOf("VOO" to "USD", "CASH-USD" to "USD"),
            fxRates = liveRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            useMoneyWeightedReturn = true,
            historicalFxRatesPerUsd = historicalFx,
            ignoreFxChangesInGraph = true
        )

        // With FX changes ignored, every bucket uses constant live 16,000 IDR/USD:
        // b0: ($1,000 + $500) * 16,000 = 24,000,000; P&L = 0
        // b1: ($1,100 + $500) * 16,000 = 25,600,000; Asset P&L = 1,600,000, FX P&L = 0
        // b2: ($1,200 + $500) * 16,000 = 27,200,000; Asset P&L = 3,200,000, FX P&L = 0
        assertEquals(24_000_000.0, result.totalTimeline[0].value, 0.01)
        assertEquals(25_600_000.0, result.totalTimeline[1].value, 0.01)
        assertEquals(27_200_000.0, result.totalTimeline[2].value, 0.01)
        assertEquals(0.0, result.latestFxPnlDisplay, 0.01)
        assertEquals(3_200_000.0, result.latestAssetPnlDisplay, 0.01)
        assertEquals(3_200_000.0, result.latestTotalReturnDisplay, 0.01)
        result.pnlTimeline.forEach { pt ->
            assertEquals(0.0, pt.fxPnlDisplay, 0.01)
            assertEquals(pt.assetPnlDisplay, pt.totalReturnDisplay, 0.01)
        }
    }

    @Test
    fun frankfurter_parser_extracts_latest_and_daily_time_series_across_currencies() {
        val allowed = setOf("USD", "IDR", "EUR", "SGD")
        val latest = com.example.data.remote.FrankfurterLatestResponse(
            amount = 1.0,
            base = "USD",
            date = "2026-12-02",
            rates = mapOf("IDR" to 16_250.0, "EUR" to 0.94, "SGD" to 1.34)
        )
        val latestMap = com.example.data.remote.FrankfurterParser.extractLatestRatesPerUsd(latest, allowed)
        assertEquals(1.0, latestMap["USD"]!!, 0.0001)
        assertEquals(16_250.0, latestMap["IDR"]!!, 0.01)
        assertEquals(0.94, latestMap["EUR"]!!, 0.0001)
        assertEquals(1.34, latestMap["SGD"]!!, 0.0001)

        val timeSeries = com.example.data.remote.FrankfurterTimeSeriesResponse(
            amount = 1.0,
            base = "USD",
            start_date = "2026-11-27",
            end_date = "2026-12-01",
            rates = mapOf(
                "2026-11-27" to mapOf("IDR" to 16_100.0, "EUR" to 0.92),
                "2026-11-30" to mapOf("IDR" to 16_180.0, "EUR" to 0.93),
                "2026-12-01" to mapOf("IDR" to 16_210.0, "EUR" to 0.935)
            )
        )
        val extracted = com.example.data.remote.FrankfurterParser.extractHistoricalSeriesByCurrency(
            response = timeSeries,
            allowedCurrencies = allowed
        ).toMutableMap()
        com.example.data.remote.FrankfurterParser.mergeLatestIntoSeries(extracted, latest, allowed)

        val idrSeries = extracted["IDR"]!!
        assertEquals(4, idrSeries.size)
        assertEquals(listOf(16_100.0, 16_180.0, 16_210.0, 16_250.0), idrSeries.values.toList())
        assertEquals(4, extracted["EUR"]!!.size) // 3 series days + 1 merged latest = 4
    }

    @Test
    fun frankfurter_five_day_timeline_interpolates_daily_fx_while_1d_stays_steady() {
        val day = 86_400L
        val nov27 = com.example.data.remote.FrankfurterParser.parseDateToEpochSec("2026-11-27")!!
        val nov30 = com.example.data.remote.FrankfurterParser.parseDateToEpochSec("2026-11-30")!!
        val dec01 = com.example.data.remote.FrankfurterParser.parseDateToEpochSec("2026-12-01")!!
        val dec02 = com.example.data.remote.FrankfurterParser.parseDateToEpochSec("2026-12-02")!!
        val frankfurterIdr = listOf(
            com.example.domain.model.HistoricalPoint(nov27, 16_100.0),
            com.example.domain.model.HistoricalPoint(nov30, 16_180.0),
            com.example.domain.model.HistoricalPoint(dec01, 16_210.0),
            com.example.domain.model.HistoricalPoint(dec02, 16_250.0)
        )
        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_250.0)

        val buyTx = com.example.domain.model.AssetTransaction(
            id = 101L,
            symbol = "CASH-USD",
            assetName = "US Dollar Cash",
            assetClass = com.example.domain.model.AssetClass.CASH,
            type = com.example.domain.model.TransactionType.BUY,
            quantity = 1_000.0,
            unitType = UnitType.CURRENCY_UNIT,
            unitPriceNative = 1.0,
            totalAmountNative = 1_000.0,
            nativeCurrency = "USD",
            counterCurrency = "IDR",
            counterAmount = 15_900_000.0,
            timestampMillis = (nov27 - 10L * day) * 1000L
        )

        // 5D buckets spanning Nov 27..Dec 2 every 4 hours -> smooth daily interpolation
        val buckets5d = (0..30).map { nov27 + it * (4L * 3600L) }
        val timeline5d = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets5d,
            bucketSeconds = 4L * 3600L,
            nowMillis = dec02 * 1000L,
            transactions = listOf(buyTx),
            currentHoldings = emptyList(),
            historicalPricesBySymbol = emptyMap(),
            cachedQuotePriceBySymbol = emptyMap(),
            effectiveCurrencyBySymbol = mapOf("CASH-USD" to "USD"),
            fxRates = liveRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            historicalFxRatesPerUsd = mapOf("IDR" to frankfurterIdr),
            ignoreFxChangesInGraph = false,
            freezeIntradayFx = false
        )
        assertTrue(
            "Expected 5D value to rise with daily Frankfurter interpolation",
            timeline5d.totalTimeline.last().value > timeline5d.totalTimeline.first().value + 100_000.0
        )
        assertTrue(
            "Expected weekend midpoint to be smoothly interpolated between Nov 27 and Nov 30",
            timeline5d.totalTimeline[9].value in 16_100_000.0..16_180_000.0
        )

        // 1D buckets stay steady at live rate
        val buckets1d = (0..24).map { dec02 - (24 - it) * 3600L }
        val timeline1d = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets1d,
            bucketSeconds = 3600L,
            nowMillis = dec02 * 1000L,
            transactions = listOf(buyTx),
            currentHoldings = emptyList(),
            historicalPricesBySymbol = emptyMap(),
            cachedQuotePriceBySymbol = emptyMap(),
            effectiveCurrencyBySymbol = mapOf("CASH-USD" to "USD"),
            fxRates = liveRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            historicalFxRatesPerUsd = mapOf("IDR" to frankfurterIdr),
            ignoreFxChangesInGraph = false,
            freezeIntradayFx = true
        )
        assertEquals(timeline1d.totalTimeline.first().value, timeline1d.totalTimeline.last().value, 0.01)
    }

    @Test
    fun fx_cross_rate_chart_timeline_interpolates_multiday_and_keeps_1d_steady() {
        val nov27 = com.example.data.remote.FrankfurterParser.parseDateToEpochSec("2026-11-27")!!
        val dec02 = com.example.data.remote.FrankfurterParser.parseDateToEpochSec("2026-12-02")!!
        val histFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(nov27, 16_000.0),
                com.example.domain.model.HistoricalPoint(dec02, 16_250.0)
            ),
            "SGD" to listOf(
                com.example.domain.model.HistoricalPoint(nov27, 1.35),
                com.example.domain.model.HistoricalPoint(dec02, 1.34)
            )
        )
        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_250.0, "SGD" to 1.34)

        val oneDay = com.example.data.repository.PortfolioRepository.buildFxCrossRateTimeline(
            fromCurrency = "SGD",
            toCurrency = "IDR",
            timeframe = com.example.domain.model.ChartTimeframe.ONE_DAY,
            historicalFxRatesPerUsd = histFx,
            liveRatesPerUsd = liveRates,
            nowMillis = dec02 * 1000L
        )
        assertEquals(oneDay.first().value, oneDay.last().value, 0.0001)
        assertEquals(16_250.0 / 1.34, oneDay.last().value, 0.01)

        val fiveDay = com.example.data.repository.PortfolioRepository.buildFxCrossRateTimeline(
            fromCurrency = "SGD",
            toCurrency = "IDR",
            timeframe = com.example.domain.model.ChartTimeframe.FIVE_DAYS,
            historicalFxRatesPerUsd = histFx,
            liveRatesPerUsd = liveRates,
            nowMillis = dec02 * 1000L
        )
        assertTrue(fiveDay.last().value > fiveDay.first().value)
        val mid = fiveDay[fiveDay.size / 2].value
        assertTrue("Expected smooth interpolated midpoint ($mid)", mid > fiveDay.first().value && mid < fiveDay.last().value)
    }

    @Test
    fun indonesian_gold_selection_uses_buyback_price_across_brands_and_falls_back_cleanly() {
        val pegadaianItems = listOf(
            com.example.data.remote.LogamMuliaItem(
                source = "pegadaian",
                displayName = "Tabungan Emas Pegadaian",
                materialType = "Pegadaian",
                weight = 1.0,
                currency = "IDR",
                sellPrice = 1_620_000.0,
                buybackPrice = 1_490_000.0
            ),
            com.example.data.remote.LogamMuliaItem(
                source = "galeri24",
                displayName = "Emas Galeri 24 1g",
                materialType = "Galeri 24",
                weight = 1.0,
                currency = "IDR",
                sellPrice = 1_610_000.0,
                buybackPrice = 1_475_000.0
            )
        )
        val pegadaianSelected = com.example.data.repository.PortfolioRepository.selectBestIndonesianGoldQuote(
            symbol = "PEGADAIAN-GOLD",
            items = pegadaianItems
        )!!
        assertTrue(pegadaianSelected.hasExplicitBuyback)
        assertEquals(1_490_000.0, pegadaianSelected.buybackPricePerGram, 0.01)
        assertEquals(1_620_000.0, pegadaianSelected.sellPricePerGram, 0.01)

        // When a primary-tier row lacks buybackPrice, prefer an entry of the same brand with explicit buybackPrice
        val antamMixed = listOf(
            com.example.data.remote.LogamMuliaItem(
                source = "anekalogam",
                displayName = "Antam 1g",
                materialType = "Antam",
                weight = 1.0,
                currency = "IDR",
                sellPrice = 1_680_000.0,
                buybackPrice = null
            ),
            com.example.data.remote.LogamMuliaItem(
                source = "hargaemas",
                displayName = "Emas Antam Logam Mulia 1g",
                materialType = "Emas Antam",
                weight = 1.0,
                currency = "IDR",
                sellPrice = 1_675_000.0,
                buybackPrice = 1_530_000.0
            )
        )
        val antamSelected = com.example.data.repository.PortfolioRepository.selectBestIndonesianGoldQuote(
            symbol = "ANTAM-GOLD",
            items = antamMixed
        )!!
        assertTrue(antamSelected.hasExplicitBuyback)
        assertEquals(1_530_000.0, antamSelected.buybackPricePerGram, 0.01)

        // Supports items where only buybackPrice is populated (sellPrice null/0) and normalizes by weight
        val galeriBuybackOnly = listOf(
            com.example.data.remote.LogamMuliaItem(
                source = "galeri24",
                displayName = "Galeri 24 2g",
                materialType = "Galeri 24",
                weight = 2.0,
                currency = "IDR",
                sellPrice = null,
                buybackPrice = 2_980_000.0
            )
        )
        val galeriSelected = com.example.data.repository.PortfolioRepository.selectBestIndonesianGoldQuote(
            symbol = "GALERI24-GOLD",
            items = galeriBuybackOnly
        )!!
        assertTrue(galeriSelected.hasExplicitBuyback)
        assertEquals(1_490_000.0, galeriSelected.buybackPricePerGram, 0.01)

        // Falls back to retail sellPrice only when no candidate provides buybackPrice
        val ubsSellOnly = listOf(
            com.example.data.remote.LogamMuliaItem(
                source = "galeri24",
                displayName = "UBS Gold 1g",
                materialType = "UBS",
                weight = 1.0,
                currency = "IDR",
                sellPrice = 1_640_000.0,
                buybackPrice = null
            )
        )
        val ubsSelected = com.example.data.repository.PortfolioRepository.selectBestIndonesianGoldQuote(
            symbol = "UBS-GOLD",
            items = ubsSellOnly
        )!!
        assertTrue(!ubsSelected.hasExplicitBuyback)
        assertEquals(1_640_000.0, ubsSelected.buybackPricePerGram, 0.01)
    }

    @Test
    fun pegadaian_gold_holding_valuates_current_value_and_pnl_from_buyback_quote() {
        val now = 1_795_000_000_000L
        val rates = mapOf("USD" to 1.0, "IDR" to 16_250.0)
        val holding = com.example.domain.model.Holding(
            id = 55L,
            symbol = "PEGADAIAN-GOLD",
            name = "Emas Pegadaian",
            assetClass = com.example.domain.model.AssetClass.COMMODITY,
            quantity = 10.0,
            unitType = UnitType.GRAMS,
            averageCostPerUnit = 1_400_000.0,
            nativeCurrency = "IDR",
            manualPriceOverride = null,
            updatedAt = now
        )
        val cachedBuybackQuote = com.example.data.local.CachedQuoteEntity(
            symbol = "PEGADAIAN-GOLD",
            priceNative = 1_490_000.0,
            previousCloseNative = 1_490_000.0,
            currency = "IDR",
            dayChangePercent = 0.0,
            marketState = "REGULAR",
            displayName = "Emas Pegadaian",
            sparklineCsv = "1490000.0,1490000.0",
            fetchedAt = now
        )
        val valued = com.example.data.repository.PortfolioRepository.evaluateValuedHolding(
            holding = holding,
            cachedQuote = cachedBuybackQuote,
            latestFxAt = now,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            showExtendedHoursPrice = false,
            ratesPerUsd = rates,
            nowMillis = now
        )
        assertEquals(1_490_000.0, valued.unitQuoteNative, 0.01)
        assertEquals(14_900_000.0, valued.totalValueDisplay, 0.01)
        assertEquals(900_000.0, valued.unrealizedGainDisplay!!, 0.01)
        assertEquals((900_000.0 / 14_000_000.0) * 100.0, valued.unrealizedGainPercent!!, 0.01)
    }

    @Test
    fun chart_bounds_ignore_off_range_avg_buy_price_baseline() {
        val points = listOf(
            com.example.domain.model.HistoricalPoint(1_000L, 1_520_000.0),
            com.example.domain.model.HistoricalPoint(2_000L, 1_535_000.0),
            com.example.domain.model.HistoricalPoint(3_000L, 1_540_000.0)
        )
        val (minVal, maxVal, rangeVal) = com.example.ui.components.computeChartValueBounds(points)
        assertEquals(1_520_000.0, minVal, 0.01)
        assertEquals(1_540_000.0, maxVal, 0.01)
        assertEquals(20_000.0, rangeVal, 0.01)

        // Avg buy price far below current curve must not stretch chart bounds or report visible
        assertTrue(!com.example.ui.components.isBaselineVisibleInChart(points, 1_100_000.0))
        // Avg buy price far above current curve must not stretch chart bounds or report visible
        assertTrue(!com.example.ui.components.isBaselineVisibleInChart(points, 1_750_000.0))
        // Avg buy price inside the curve range renders cleanly at its natural Y level
        assertTrue(com.example.ui.components.isBaselineVisibleInChart(points, 1_530_000.0))
    }

    @Test
    fun deducting_usd_cash_to_buy_usd_asset_does_not_trigger_realized_pnl_and_preserves_fx_basis() {
        val daySec = 86_400L
        val b0 = 1_750_000_000L
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val buckets = listOf(b0, b1, b2)

        val txs = listOf(
            // b0: Deposit $1,000 USD when 1 USD = Rp15,800 (cost = Rp15,800,000)
            com.example.domain.model.AssetTransaction(
                id = 1L,
                holdingId = 10L,
                symbol = "CASH-USD",
                assetName = "US Dollar Cash",
                assetClass = com.example.domain.model.AssetClass.CASH,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 1_000.0,
                unitType = UnitType.CURRENCY_UNIT,
                unitPriceNative = 1.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                counterCurrency = "IDR",
                counterAmount = 15_800_000.0,
                timestampMillis = b0 * 1000L,
                note = "Initial cash deposit"
            ),
            // b1: Deduct $500 from CASH-USD when 1 USD = Rp16,200 to buy $500 of NVDA
            com.example.domain.model.AssetTransaction(
                id = 2L,
                holdingId = 10L,
                symbol = "CASH-USD",
                assetName = "US Dollar Cash",
                assetClass = com.example.domain.model.AssetClass.CASH,
                type = com.example.domain.model.TransactionType.SELL,
                quantity = 500.0,
                unitType = UnitType.CURRENCY_UNIT,
                unitPriceNative = 1.0,
                totalAmountNative = 500.0,
                nativeCurrency = "USD",
                timestampMillis = b1 * 1000L,
                note = "Deducted for buying NVDA"
            ),
            com.example.domain.model.AssetTransaction(
                id = 3L,
                holdingId = 20L,
                symbol = "NVDA",
                assetName = "NVIDIA Corp",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 5.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 100.0,
                totalAmountNative = 500.0,
                nativeCurrency = "USD",
                counterCurrency = "IDR",
                counterAmount = 7_900_000.0, // Carried over from $500 CASH-USD @ Rp15,800
                timestampMillis = b1 * 1000L,
                note = "Initial position (from CASH-USD)"
            )
        )

        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_800.0),
                com.example.domain.model.HistoricalPoint(b1, 16_200.0),
                com.example.domain.model.HistoricalPoint(b2, 16_200.0)
            )
        )
        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_200.0)
        val history = mapOf(
            "NVDA" to listOf(
                com.example.domain.model.HistoricalPoint(b1, 100.0),
                com.example.domain.model.HistoricalPoint(b2, 100.0)
            )
        )

        val timeline = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets,
            bucketSeconds = daySec,
            nowMillis = (b2 + daySec) * 1000L,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("NVDA" to 100.0),
            effectiveCurrencyBySymbol = mapOf("CASH-USD" to "USD", "NVDA" to "USD"),
            fxRates = liveRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            useMoneyWeightedReturn = true,
            historicalFxRatesPerUsd = historicalFx,
            ignoreFxChangesInGraph = false
        )

        // Spending USD cash on a USD stock is an internal transfer -> Realized P&L must remain 0
        assertEquals(0.0, timeline.latestRealizedPnlDisplay, 0.01)
        // Total Unrealized FX P&L stays conserved: $1,000 * (16,200 - 15,800) = +Rp400,000
        assertEquals(400_000.0, timeline.latestUnrealizedPnlDisplay, 0.01)
        assertEquals(400_000.0, timeline.latestFxPnlDisplay, 0.01)
        assertEquals(0.0, timeline.latestAssetPnlDisplay, 0.01)
        assertEquals(400_000.0, timeline.latestTotalReturnDisplay, 0.01)

        // History summary must also show 0 realized P&L and no P&L badge on the cash deduction
        val txEntities = txs.map { com.example.data.local.TransactionEntity.fromDomain(it) }
        val summary = com.example.data.repository.PortfolioRepository.computeHistorySummary(
            entities = txEntities,
            fxRates = liveRates,
            historicalFxRatesPerUsd = historicalFx,
            displayCode = "IDR"
        )
        assertEquals(0.0, summary.totalRealizedPnlDisplay, 0.01)
        assertEquals(1, summary.movedCount)
        assertEquals(0, summary.sellCount)
        assertEquals(2, summary.buyCount)
        val deductionItem = summary.items.first { it.transaction.id == 2L }
        assertEquals(null, deductionItem.realizedPnlDisplay)
        assertEquals("NVDA", com.example.data.repository.PortfolioRepository.extractMovedTargetSymbol(deductionItem.transaction))
        assertEquals(
            "VOO",
            com.example.data.repository.PortfolioRepository.extractMovedTargetSymbol(
                deductionItem.transaction.copy(note = "Moved to buy VOO")
            )
        )

        // Converting remaining $500 CASH-USD back to IDR DOES realize the +Rp200,000 FX gain
        val withConversion = txEntities + com.example.data.local.TransactionEntity.fromDomain(
            com.example.domain.model.AssetTransaction(
                id = 4L,
                holdingId = 10L,
                symbol = "CASH-USD",
                assetName = "Cash (USD)",
                assetClass = com.example.domain.model.AssetClass.CASH,
                type = com.example.domain.model.TransactionType.SELL,
                quantity = 500.0,
                unitType = UnitType.CURRENCY_UNIT,
                unitPriceNative = 1.0,
                totalAmountNative = 500.0,
                nativeCurrency = "USD",
                counterCurrency = "IDR",
                counterAmount = 8_100_000.0,
                timestampMillis = b2 * 1000L,
                note = "Converted 500.0 USD -> 8100000.00 IDR"
            )
        )
        val summaryAfterConvert = com.example.data.repository.PortfolioRepository.computeHistorySummary(
            entities = withConversion,
            fxRates = liveRates,
            historicalFxRatesPerUsd = historicalFx,
            displayCode = "IDR"
        )
        assertEquals(200_000.0, summaryAfterConvert.totalRealizedPnlDisplay, 0.01)
    }

    @Test
    fun logam_mulia_history_parser_extracts_daily_buyback_prices_and_previous_close() {
        val rawPegadaianJson = """
            {
              "data": [
                {
                  "date": "2026-12-01",
                  "prices": [
                    { "materialType": "Pegadaian", "weight": 1, "currency": "IDR", "sellPrice": 2350000, "buybackPrice": 2180000 },
                    { "materialType": "Pegadaian", "weight": 2, "currency": "IDR", "sellPrice": 4690000, "buybackPrice": 4360000 }
                  ]
                },
                {
                  "date": "2026-12-02T09:00:00+07:00",
                  "source": "pegadaian",
                  "materialType": "Pegadaian",
                  "weight": 1,
                  "currency": "IDR",
                  "sellPrice": 2365000,
                  "buybackPrice": 2195000
                },
                {
                  "date": "2026-12-03T08:30:00+07:00",
                  "source": "pegadaian",
                  "materialType": "Pegadaian",
                  "weight": 1,
                  "currency": "IDR",
                  "sellPrice": 2380000,
                  "buybackPrice": 2211000
                }
              ]
            }
        """.trimIndent()

        val points = com.example.data.remote.LogamMuliaHistoryParser.parseHistoryPoints(
            rawJson = rawPegadaianJson,
            symbol = "PEGADAIAN-GOLD"
        )
        assertEquals(3, points.size)
        assertEquals(2_180_000.0, points[0].value, 0.01)
        assertEquals(2_195_000.0, points[1].value, 0.01)
        assertEquals(2_211_000.0, points[2].value, 0.01)

        // Simulate 2026-12-03 16:27 WIB
        val jakartaCal = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Asia/Jakarta")).apply {
            clear()
            set(2026, java.util.Calendar.DECEMBER, 3, 16, 27, 0)
        }
        val prevClose = com.example.data.remote.LogamMuliaHistoryParser.extractPreviousDayClose(
            historyPoints = points,
            liveBuybackPerGram = 2_211_000.0,
            nowMillis = jakartaCal.timeInMillis
        )
        assertEquals(2_195_000.0, prevClose!!, 0.01)
    }

    @Test
    fun build_indonesian_gold_series_aligns_1d_uses_real_month_and_stitches_older_backfill() {
        val daySec = 86_400L
        val nowSec = 1_796_290_000L

        // 1D: uses prevClose and liveAnchor so 1D % equals 24h change %
        val oneDay = com.example.data.repository.PortfolioRepository.buildIndonesianGoldSeries(
            realHistory = listOf(
                com.example.domain.model.HistoricalPoint(nowSec - daySec, 2_195_000.0),
                com.example.domain.model.HistoricalPoint(nowSec - 3600L, 2_211_000.0)
            ),
            rawSynthetic = listOf(
                com.example.domain.model.HistoricalPoint(nowSec - daySec, 2_208_000.0),
                com.example.domain.model.HistoricalPoint(nowSec, 2_211_000.0)
            ),
            liveAnchor = 2_211_000.0,
            prevClose = 2_195_000.0,
            timeframe = com.example.domain.model.ChartTimeframe.ONE_DAY,
            nowSec = nowSec
        )
        assertEquals(2_195_000.0, oneDay.first().value, 0.01)
        assertEquals(2_211_000.0, oneDay.last().value, 0.01)

        // 1M: when real history spans >= 30 days, use real Pegadaian points without synthetic replacement
        val realMonth = (30 downTo 1).map { daysAgo ->
            com.example.domain.model.HistoricalPoint(
                timestampSec = nowSec - daysAgo * daySec,
                value = 2_100_000.0 + (30 - daysAgo) * 3_500.0
            )
        }
        val monthSeries = com.example.data.repository.PortfolioRepository.buildIndonesianGoldSeries(
            realHistory = realMonth,
            rawSynthetic = listOf(com.example.domain.model.HistoricalPoint(nowSec - 30 * daySec, 1_900_000.0)),
            liveAnchor = 2_211_000.0,
            prevClose = 2_198_000.0,
            timeframe = com.example.domain.model.ChartTimeframe.MONTH,
            nowSec = nowSec
        )
        assertEquals(2_100_000.0, monthSeries.first().value, 0.01)
        assertEquals(2_211_000.0, monthSeries.last().value, 0.01)

        // 1Y: real history covers last 15 days; earlier year is smoothly scaled synthetic backfill
        val real15d = (15 downTo 1).map { daysAgo ->
            com.example.domain.model.HistoricalPoint(
                timestampSec = nowSec - daysAgo * daySec,
                value = 2_150_000.0 + (15 - daysAgo) * 4_000.0
            )
        }
        val synthYear = listOf(
            com.example.domain.model.HistoricalPoint(nowSec - 300 * daySec, 1_500_000.0),
            com.example.domain.model.HistoricalPoint(nowSec - 30 * daySec, 1_800_000.0),
            com.example.domain.model.HistoricalPoint(nowSec - 15 * daySec, 2_000_000.0)
        )
        val yearSeries = com.example.data.repository.PortfolioRepository.buildIndonesianGoldSeries(
            realHistory = real15d,
            rawSynthetic = synthYear,
            liveAnchor = 2_211_000.0,
            prevClose = 2_206_000.0,
            timeframe = com.example.domain.model.ChartTimeframe.YEAR,
            nowSec = nowSec
        )
        // Factor at boundary = 2_150_000 / 2_000_000 = 1.075 -> first synthetic point becomes 1_500_000 * 1.075 = 1_612_500
        assertEquals(1_612_500.0, yearSeries.first().value, 0.01)
        assertEquals(2_211_000.0, yearSeries.last().value, 0.01)
        assertTrue(yearSeries.size >= 18)
    }

    @Test
    fun asset_pnl_with_fx_on_matches_pure_asset_no_fx_across_periods_and_indonesian_gold() {
        val daySec = 86_400L
        val b0 = 1_750_000_000L
        val b1 = b0 + 10 * daySec
        val b2 = b0 + 40 * daySec
        val buckets = listOf(b1, b2)

        val txs = listOf(
            // Bought pre-period: 10 VOO @ $100 when FX = 15,500; 10g PEGADAIAN-GOLD @ Rp2,100,000; $500 CASH-USD @ 15,500
            com.example.domain.model.AssetTransaction(
                id = 1L,
                holdingId = 1L,
                symbol = "VOO",
                assetName = "Vanguard S&P 500",
                assetClass = com.example.domain.model.AssetClass.ETF,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 2L,
                holdingId = 2L,
                symbol = "PEGADAIAN-GOLD",
                assetName = "Emas Pegadaian",
                assetClass = com.example.domain.model.AssetClass.COMMODITY,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0,
                unitType = UnitType.GRAMS,
                unitPriceNative = 2_100_000.0,
                totalAmountNative = 21_000_000.0,
                nativeCurrency = "IDR",
                timestampMillis = b0 * 1000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 3L,
                holdingId = 3L,
                symbol = "CASH-USD",
                assetName = "US Dollar Cash",
                assetClass = com.example.domain.model.AssetClass.CASH,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 500.0,
                unitType = UnitType.CURRENCY_UNIT,
                unitPriceNative = 1.0,
                totalAmountNative = 500.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            )
        )

        val history = mapOf(
            "VOO" to listOf(
                com.example.domain.model.HistoricalPoint(b1, 130.0),
                com.example.domain.model.HistoricalPoint(b2, 118.0)
            ),
            "PEGADAIAN-GOLD" to listOf(
                com.example.domain.model.HistoricalPoint(b1, 2_250_000.0),
                com.example.domain.model.HistoricalPoint(b2, 2_211_000.0)
            )
        )
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_500.0),
                com.example.domain.model.HistoricalPoint(b1, 15_900.0),
                com.example.domain.model.HistoricalPoint(b2, 16_500.0)
            )
        )
        val liveRates = mapOf("USD" to 1.0, "IDR" to 16_500.0)

        val fxOn = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets,
            bucketSeconds = daySec,
            nowMillis = (b2 + daySec) * 1000L,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("VOO" to 118.0, "PEGADAIAN-GOLD" to 2_211_000.0),
            effectiveCurrencyBySymbol = mapOf("VOO" to "USD", "PEGADAIAN-GOLD" to "IDR", "CASH-USD" to "USD"),
            fxRates = liveRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            useMoneyWeightedReturn = true,
            historicalFxRatesPerUsd = historicalFx,
            ignoreFxChangesInGraph = false
        )

        val pureAsset = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets,
            bucketSeconds = daySec,
            nowMillis = (b2 + daySec) * 1000L,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("VOO" to 118.0, "PEGADAIAN-GOLD" to 2_211_000.0),
            effectiveCurrencyBySymbol = mapOf("VOO" to "USD", "PEGADAIAN-GOLD" to "IDR", "CASH-USD" to "USD"),
            fxRates = liveRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            useMoneyWeightedReturn = true,
            historicalFxRatesPerUsd = historicalFx,
            ignoreFxChangesInGraph = true
        )

        // Exact match at every bucket and across period change (b2 - b1)
        assertEquals(
            pureAsset.pnlTimeline[0].totalReturnDisplay,
            fxOn.pnlTimeline[0].assetPnlDisplay,
            0.01
        )
        assertEquals(
            pureAsset.pnlTimeline[1].totalReturnDisplay,
            fxOn.pnlTimeline[1].assetPnlDisplay,
            0.01
        )
        val periodPureAsset = pureAsset.pnlTimeline[1].totalReturnDisplay - pureAsset.pnlTimeline[0].totalReturnDisplay
        val periodAssetWithFxOn = fxOn.pnlTimeline[1].assetPnlDisplay - fxOn.pnlTimeline[0].assetPnlDisplay
        assertEquals(periodPureAsset, periodAssetWithFxOn, 0.01)

        // Identity Asset P&L + FX P&L = Total P&L still holds everywhere
        fxOn.pnlTimeline.forEach { pt ->
            assertEquals(pt.totalReturnDisplay, pt.assetPnlDisplay + pt.fxPnlDisplay, 0.01)
        }
    }

    @Test
    fun resolve_market_status_advances_stale_us_equity_sessions_and_preserves_holidays_and_foreign_exchanges() {
        val nyTz = java.util.TimeZone.getTimeZone("America/New_York")
        fun nyEpochSec(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int): Long {
            val cal = java.util.Calendar.getInstance(nyTz)
            cal.clear()
            cal.set(year, monthZeroBased, day, hour, minute, 0)
            return cal.timeInMillis / 1000L
        }

        val MarketOpen = com.example.domain.model.MarketStatus.OPEN
        val MarketPre = com.example.domain.model.MarketStatus.PRE_MARKET
        val MarketPost = com.example.domain.model.MarketStatus.POST_MARKET
        val MarketOvernight = com.example.domain.model.MarketStatus.OVERNIGHT
        val MarketClosed = com.example.domain.model.MarketStatus.CLOSED

        // Wednesday Nov 18, 2026 regular 09:30-16:00 ET session
        val wedRegStart = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 9, 30)
        val wedRegEnd = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 16, 0)
        val encodedWedPost = "POST|$wedRegStart|$wedRegEnd"
        val fetchedWed1800 = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 18, 0)

        // Fresh quote within 180s keeps Yahoo's POST token
        assertEquals(
            MarketPost,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = encodedWedPost,
                nowSec = fetchedWed1800 + 60L,
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = fetchedWed1800
            )
        )
        // Same night at 21:00 ET -> OVERNIGHT (even on stale cached POST or fresh Yahoo CLOSED)
        val wed2100 = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 21, 0)
        assertEquals(
            MarketOvernight,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = encodedWedPost,
                nowSec = wed2100,
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = fetchedWed1800
            )
        )
        assertEquals(
            MarketOvernight,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$wedRegStart|$wedRegEnd",
                nowSec = wed2100,
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = wed2100 - 30L
            )
        )
        // Early Friday 01:00 ET -> OVERNIGHT; Friday 21:00 ET (weekend) -> CLOSED; Sunday 21:00 ET -> OVERNIGHT
        assertEquals(
            MarketOvernight,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$wedRegStart|$wedRegEnd",
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 1, 0),
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 0, 59)
            )
        )
        assertEquals(
            MarketClosed,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$wedRegStart|$wedRegEnd",
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 21, 0),
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 20, 59)
            )
        )
        assertEquals(
            MarketOvernight,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$wedRegStart|$wedRegEnd",
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 22, 21, 0),
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 22, 20, 59)
            )
        )
        // Next morning Thursday 07:00 ET -> PRE_MARKET (Sun)
        assertEquals(
            MarketPre,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = encodedWedPost,
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 19, 7, 0),
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = fetchedWed1800
            )
        )
        // Next day Thursday 11:00 ET -> OPEN
        assertEquals(
            MarketOpen,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = encodedWedPost,
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 19, 11, 0),
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = fetchedWed1800
            )
        )
        // Weekend Saturday 12:00 ET -> CLOSED
        assertEquals(
            MarketClosed,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = encodedWedPost,
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 21, 12, 0),
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = fetchedWed1800
            )
        )

        // Early close Friday Nov 27, 2026 (09:30-13:00 ET): stale REGULAR quote at 13:30 ET becomes POST_MARKET
        val friRegStart = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 9, 30)
        val friRegEnd = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 13, 0)
        assertEquals(
            MarketPost,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "REGULAR|$friRegStart|$friRegEnd",
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 13, 30),
                symbol = "VOO",
                assetClass = com.example.domain.model.AssetClass.ETF,
                fetchedAtSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 11, 0)
            )
        )

        // Market holiday (Thanksgiving Thu Nov 26): CLOSED fetched at 10:00 ET stays CLOSED at 14:00 ET
        val thuHolidayFetch = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 26, 10, 0)
        assertEquals(
            MarketClosed,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$wedRegStart|$wedRegEnd",
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 26, 14, 0),
                symbol = "AAPL",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = thuHolidayFetch
            )
        )

        // Foreign exchange suffix (e.g. BBCA.JK) is never overridden by US Eastern session schedule
        assertEquals(
            MarketPost,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "POST|$wedRegStart|$wedRegEnd",
                nowSec = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 19, 11, 0),
                symbol = "BBCA.JK",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                fetchedAtSec = fetchedWed1800
            )
        )
    }

    @Test
    fun multi_day_and_daily_timeframe_overlay_prevents_full_chart_shading() {
        val nyTz = java.util.TimeZone.getTimeZone("America/New_York")
        fun nyEpochSec(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int): Long {
            val cal = java.util.Calendar.getInstance(nyTz)
            cal.clear()
            cal.set(year, monthZeroBased, day, hour, minute, 0)
            return cal.timeInMillis / 1000L
        }

        // 5D chart when per-day regularWindows is absent: time-of-day fallback uses today's regStart/regEnd
        val todayStart = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 9, 30)
        val todayEnd = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 16, 0)
        val fiveDayPts = listOf(
            com.example.domain.model.HistoricalPoint(nyEpochSec(2026, java.util.Calendar.NOVEMBER, 18, 11, 0), 100.0),
            com.example.domain.model.HistoricalPoint(nyEpochSec(2026, java.util.Calendar.NOVEMBER, 19, 8, 0), 101.0),
            com.example.domain.model.HistoricalPoint(nyEpochSec(2026, java.util.Calendar.NOVEMBER, 19, 12, 0), 102.0),
            com.example.domain.model.HistoricalPoint(nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 18, 0), 103.0)
        )
        val fiveDayHistory = com.example.data.repository.SymbolHistoryWithMeta(
            points = fiveDayPts,
            regularStartSec = todayStart,
            regularEndSec = todayEnd,
            regularWindows = emptyList(),
            exchangeTimezoneName = "America/New_York"
        )
        val fiveDayOverlay = com.example.data.repository.PortfolioRepository.computeChartExtendedHoursOverlay(
            history = fiveDayHistory,
            points = fiveDayPts
        )
        assertEquals(listOf(false, true, false, true), fiveDayOverlay?.isOutsideRegularHours)

        // 1M/3M/1Y daily charts clear session bounds so no outside-hours shading is emitted
        val monthPts = listOf(
            com.example.domain.model.HistoricalPoint(nyEpochSec(2026, java.util.Calendar.OCTOBER, 20, 9, 30), 95.0),
            com.example.domain.model.HistoricalPoint(nyEpochSec(2026, java.util.Calendar.NOVEMBER, 10, 9, 30), 100.0),
            com.example.domain.model.HistoricalPoint(nyEpochSec(2026, java.util.Calendar.NOVEMBER, 20, 9, 30), 105.0)
        )
        val monthHistory = com.example.data.repository.SymbolHistoryWithMeta(
            points = monthPts,
            regularStartSec = null,
            regularEndSec = null,
            regularWindows = emptyList(),
            exchangeTimezoneName = "America/New_York"
        )
        assertEquals(
            null,
            com.example.data.repository.PortfolioRepository.computeChartExtendedHoursOverlay(
                history = monthHistory,
                points = monthPts
            )
        )
    }

    @Test
    fun custom_allocation_grouping_hides_unassigned_normalizes_slices_and_roundtrips_backup() {
        fun valued(id: Long, symbol: String, assetClass: com.example.domain.model.AssetClass, valueIdr: Double): com.example.domain.model.ValuedHolding {
            val h = com.example.domain.model.Holding(
                id = id,
                symbol = symbol,
                name = symbol,
                assetClass = assetClass,
                quantity = 1.0,
                unitType = UnitType.SHARES,
                nativeCurrency = "IDR"
            )
            return com.example.domain.model.ValuedHolding(
                holding = h,
                unitQuoteNative = valueIdr,
                previousCloseNative = valueIdr,
                totalValueNative = valueIdr,
                fxRateToDisplay = 1.0,
                totalValueDisplay = valueIdr,
                totalValueUsd = valueIdr,
                dayChangeDisplay = 0.0,
                dayChangePercent = 0.0,
                unrealizedGainDisplay = null,
                unrealizedGainPercent = null,
                portfolioWeightPercent = 0.0,
                quoteStatus = com.example.domain.model.QuoteStatus.LIVE,
                quoteUpdatedAt = null,
                sparklinePoints = emptyList()
            )
        }

        val holdings = listOf(
            valued(1L, "VOO", com.example.domain.model.AssetClass.ETF, 6_000_000.0),
            valued(2L, "AAPL", com.example.domain.model.AssetClass.STOCK, 2_000_000.0),
            valued(3L, "PEGADAIAN-GOLD", com.example.domain.model.AssetClass.COMMODITY, 2_000_000.0),
            valued(4L, "CASH-IDR", com.example.domain.model.AssetClass.CASH, 5_000_000.0) // unassigned -> hidden
        )

        val groups = listOf(
            com.example.domain.model.CustomAllocationGroup(
                id = "g1",
                name = "Equities",
                colorIndex = 0,
                holdingIds = listOf(1L, 2L)
            ),
            com.example.domain.model.CustomAllocationGroup(
                id = "g2",
                name = "Defensive",
                colorIndex = 2,
                // holdingId 2L overlaps defensively -> should only count once in g1
                holdingIds = listOf(2L, 3L)
            ),
            com.example.domain.model.CustomAllocationGroup(
                id = "g3",
                name = "Empty Bucket",
                colorIndex = 4,
                holdingIds = emptyList()
            )
        )

        val summary = com.example.data.repository.PortfolioRepository.computeCustomAllocationSummary(
            valuedHoldings = holdings,
            groups = groups
        )

        // Equities = 6M + 2M = 8M; Defensive = 2M (AAPL deduplicated); Empty omitted; CASH-IDR (4L) hidden
        assertEquals(2, summary.slices.size)
        assertEquals(10_000_000.0, summary.assignedTotalDisplay, 0.01)
        assertEquals(1, summary.unassignedHoldingsCount)

        assertEquals("Equities", summary.slices[0].name)
        assertEquals(8_000_000.0, summary.slices[0].valueDisplay, 0.01)
        assertEquals(80.0, summary.slices[0].percentage, 0.001)
        assertEquals(2, summary.slices[0].holdingCount)

        assertEquals("Defensive", summary.slices[1].name)
        assertEquals(2_000_000.0, summary.slices[1].valueDisplay, 0.01)
        assertEquals(20.0, summary.slices[1].percentage, 0.001)
        assertEquals(1, summary.slices[1].holdingCount)

        // Preferences JSON round-trip sanitizes duplicates and preserves mode/colors
        val encoded = com.example.data.local.UserPreferencesRepository.encodeCustomGroups(groups)
        val decoded = com.example.data.local.UserPreferencesRepository.decodeCustomGroups(encoded)
        assertEquals(3, decoded.size)
        assertEquals(listOf(1L, 2L), decoded[0].holdingIds)
        assertEquals(listOf(3L), decoded[1].holdingIds)

        // Backup codec round-trip preserves allocationChartMode and customAllocationGroups
        val backupPayload = com.example.data.backup.ValorisBackupPayload(
            exportedAtMillis = 1_765_000_000_000L,
            preferences = com.example.data.backup.BackupPreferences(
                allocationChartMode = com.example.domain.model.AllocationChartMode.CUSTOM_GROUPS.name,
                customAllocationGroups = listOf(
                    com.example.data.backup.BackupCustomAllocationGroup.fromDomain(decoded[0]),
                    com.example.data.backup.BackupCustomAllocationGroup.fromDomain(decoded[1])
                )
            )
        )
        val json = com.example.data.backup.PortfolioBackupCodec.encode(backupPayload)
        val parsed = com.example.data.backup.PortfolioBackupCodec.decodeAndValidate(json).getOrThrow()
        assertEquals(
            com.example.domain.model.AllocationChartMode.CUSTOM_GROUPS.name,
            parsed.preferences?.allocationChartMode
        )
        assertEquals(2, parsed.preferences?.customAllocationGroups?.size)
        assertEquals("Equities", parsed.preferences?.customAllocationGroups?.first()?.name)
    }

    @Test
    fun movement_range_clamps_to_inception_when_respect_buy_dates_enabled_and_adapts_granularity() {
        val nowSec = 1_796_000_000L
        val daySec = 86_400L
        val inception14DaysAgoMs = (nowSec - 14L * daySec) * 1000L
        val laterTxMs = (nowSec - 3L * daySec) * 1000L

        val h1 = com.example.domain.model.Holding(
            id = 1L,
            symbol = "VOO",
            name = "Vanguard S&P 500",
            assetClass = com.example.domain.model.AssetClass.ETF,
            quantity = 2.0,
            unitType = UnitType.SHARES,
            nativeCurrency = "USD",
            buyDateMillis = inception14DaysAgoMs,
            updatedAt = laterTxMs
        )
        val txLater = com.example.domain.model.AssetTransaction(
            id = 10L,
            holdingId = 1L,
            symbol = "VOO",
            assetName = "Vanguard S&P 500",
            assetClass = com.example.domain.model.AssetClass.ETF,
            type = com.example.domain.model.TransactionType.BUY,
            quantity = 1.0,
            unitType = UnitType.SHARES,
            unitPriceNative = 500.0,
            totalAmountNative = 500.0,
            nativeCurrency = "USD",
            timestampMillis = laterTxMs
        )

        val resolvedInception = com.example.data.repository.PortfolioRepository.resolvePortfolioInceptionMillis(
            holdings = listOf(h1),
            transactions = listOf(txLater)
        )
        assertEquals(inception14DaysAgoMs, resolvedInception)

        // With Track Trade Dates ON and ALL selected for a 14-day portfolio -> clamped + daily interval
        val allClamped = com.example.data.repository.PortfolioRepository.resolveEffectiveMovementWindow(
            requestedTimeframe = com.example.domain.model.ChartTimeframe.ALL,
            respectBuyDates = true,
            inceptionMillis = inception14DaysAgoMs,
            nowSec = nowSec
        )
        assertTrue(allClamped.isClampedToInception)
        assertTrue(allClamped.coversSinceInception)
        assertEquals(nowSec - 14L * daySec, allClamped.clampStartSec)
        assertEquals(com.example.domain.model.ChartTimeframe.MONTH, allClamped.fetchTimeframe)
        assertEquals(com.example.domain.model.ChartTimeframe.MONTH, allClamped.axisTimeframe)
        assertEquals(86_400L, allClamped.bucketSeconds)
        assertEquals(false, allClamped.useMonthlyBucketStart)

        // 3-day portfolio with 5Y selected -> clamped + hourly 5D granularity
        val threeDayClamped = com.example.data.repository.PortfolioRepository.resolveEffectiveMovementWindow(
            requestedTimeframe = com.example.domain.model.ChartTimeframe.FIVE_YEARS,
            respectBuyDates = true,
            inceptionMillis = (nowSec - 3L * daySec) * 1000L,
            nowSec = nowSec
        )
        assertTrue(threeDayClamped.isClampedToInception)
        assertTrue(threeDayClamped.coversSinceInception)
        assertEquals(com.example.domain.model.ChartTimeframe.FIVE_DAYS, threeDayClamped.axisTimeframe)
        assertEquals(3600L, threeDayClamped.bucketSeconds)

        // Shorter window (5D) inside a 14-day portfolio is not clamped and does not cover inception
        val fiveDayUnclamped = com.example.data.repository.PortfolioRepository.resolveEffectiveMovementWindow(
            requestedTimeframe = com.example.domain.model.ChartTimeframe.FIVE_DAYS,
            respectBuyDates = true,
            inceptionMillis = inception14DaysAgoMs,
            nowSec = nowSec
        )
        assertEquals(false, fiveDayUnclamped.isClampedToInception)
        assertEquals(false, fiveDayUnclamped.coversSinceInception)
        assertEquals(null, fiveDayUnclamped.clampStartSec)

        // Exact boundary (requested 5D == inception 5 days ago) covers since inception without clamping
        val exactBoundary = com.example.data.repository.PortfolioRepository.resolveEffectiveMovementWindow(
            requestedTimeframe = com.example.domain.model.ChartTimeframe.FIVE_DAYS,
            respectBuyDates = true,
            inceptionMillis = (nowSec - 5L * daySec) * 1000L,
            nowSec = nowSec
        )
        assertEquals(false, exactBoundary.isClampedToInception)
        assertTrue(exactBoundary.coversSinceInception)

        // With Track Trade Dates OFF, ALL is never clamped (full historical backtest preserved)
        val backtestAll = com.example.data.repository.PortfolioRepository.resolveEffectiveMovementWindow(
            requestedTimeframe = com.example.domain.model.ChartTimeframe.ALL,
            respectBuyDates = false,
            inceptionMillis = inception14DaysAgoMs,
            nowSec = nowSec
        )
        assertEquals(false, backtestAll.isClampedToInception)
        assertTrue(backtestAll.coversSinceInception)
        assertEquals(com.example.domain.model.ChartTimeframe.ALL, backtestAll.fetchTimeframe)
        assertEquals(true, backtestAll.useMonthlyBucketStart)

        // Bucket clamping strips pre-inception points and starts cleanly at inceptionSec
        val inceptionSec = nowSec - 14L * daySec
        val rawBuckets = listOf(
            inceptionSec - 30L * daySec,
            inceptionSec - 1L * daySec,
            inceptionSec + 2L * daySec,
            inceptionSec + 10L * daySec
        )
        val clamped = com.example.data.repository.PortfolioRepository.clampBucketsToInception(
            rawBuckets = rawBuckets,
            inceptionSec = inceptionSec,
            nowSec = nowSec
        )
        assertEquals(
            listOf(inceptionSec, inceptionSec + 2L * daySec, inceptionSec + 10L * daySec, nowSec),
            clamped
        )

        // Same-minute inception still yields at least 2 valid timeline points
        val sameMinute = com.example.data.repository.PortfolioRepository.clampBucketsToInception(
            rawBuckets = emptyList(),
            inceptionSec = nowSec,
            nowSec = nowSec
        )
        assertTrue(sameMinute.size >= 2)
        assertEquals(nowSec, sameMinute.first())
    }

    @Test
    fun pnl_display_snapshot_distinguishes_rest_one_finger_point_and_two_finger_range() {
        val pnlTimeline = listOf(
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 1_700_000_000L,
                totalReturnDisplay = 100.0,
                unrealizedDisplay = 80.0,
                realizedDisplay = 20.0,
                assetPnlDisplay = 90.0,
                fxPnlDisplay = 10.0,
                returnPercentAtPoint = 10.0
            ),
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 1_700_086_400L,
                totalReturnDisplay = 250.0,
                unrealizedDisplay = 200.0,
                realizedDisplay = 50.0,
                assetPnlDisplay = 220.0,
                fxPnlDisplay = 30.0,
                returnPercentAtPoint = 25.0
            ),
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 1_700_172_800L,
                totalReturnDisplay = 400.0,
                unrealizedDisplay = 330.0,
                realizedDisplay = 70.0,
                assetPnlDisplay = 360.0,
                fxPnlDisplay = 40.0,
                returnPercentAtPoint = 40.0
            )
        )
        val totalTimeline = listOf(
            com.example.domain.model.HistoricalPoint(1_700_000_000L, 1_100.0),
            com.example.domain.model.HistoricalPoint(1_700_086_400L, 1_250.0),
            com.example.domain.model.HistoricalPoint(1_700_172_800L, 1_400.0)
        )

        // 1a. At rest (shorter than inception): period delta + matching period return % + Δ mode
        val atRestPeriod = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlTimeline,
            totalTimeline = totalTimeline,
            totalScrubIndex = null,
            totalRange = null,
            latestTotalReturnDisplay = 400.0,
            latestUnrealizedPnlDisplay = 330.0,
            latestRealizedPnlDisplay = 70.0,
            latestAssetPnlDisplay = 360.0,
            latestFxPnlDisplay = 40.0,
            latestReturnPercent = 40.0,
            coversSinceInception = false
        )
        assertEquals(false, atRestPeriod.isRanging)
        assertEquals(false, atRestPeriod.isScrubbing)
        assertEquals(false, atRestPeriod.isSinceInception)
        assertEquals(true, atRestPeriod.isPeriodChange)
        assertEquals(300.0, atRestPeriod.pnlDisplay, 0.001)
        assertEquals(250.0, atRestPeriod.unrealizedDisplay, 0.001)
        assertEquals(50.0, atRestPeriod.realizedDisplay, 0.001)
        assertEquals(270.0, atRestPeriod.assetPnlDisplay, 0.001)
        assertEquals(30.0, atRestPeriod.fxPnlDisplay, 0.001)
        assertEquals((300.0 / 1_100.0) * 100.0, atRestPeriod.returnPercent, 0.001)

        // 1b. At rest (at or past inception): current cumulative P&L + cumulative return %
        val atRestSinceInception = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlTimeline,
            totalTimeline = totalTimeline,
            totalScrubIndex = null,
            totalRange = null,
            latestTotalReturnDisplay = 400.0,
            latestUnrealizedPnlDisplay = 330.0,
            latestRealizedPnlDisplay = 70.0,
            latestAssetPnlDisplay = 360.0,
            latestFxPnlDisplay = 40.0,
            latestReturnPercent = 40.0,
            coversSinceInception = true
        )
        assertEquals(false, atRestSinceInception.isRanging)
        assertEquals(false, atRestSinceInception.isScrubbing)
        assertEquals(true, atRestSinceInception.isSinceInception)
        assertEquals(false, atRestSinceInception.isPeriodChange)
        assertEquals(400.0, atRestSinceInception.pnlDisplay, 0.001)
        assertEquals(330.0, atRestSinceInception.unrealizedDisplay, 0.001)
        assertEquals(70.0, atRestSinceInception.realizedDisplay, 0.001)
        assertEquals(360.0, atRestSinceInception.assetPnlDisplay, 0.001)
        assertEquals(40.0, atRestSinceInception.fxPnlDisplay, 0.001)
        assertEquals(40.0, atRestSinceInception.returnPercent, 0.001)

        // 2. One-finger sweep: exact cumulative point P&L, chips, and point return %
        val oneFingerMid = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlTimeline,
            totalTimeline = totalTimeline,
            totalScrubIndex = 1,
            totalRange = null,
            latestTotalReturnDisplay = 400.0,
            latestUnrealizedPnlDisplay = 330.0,
            latestRealizedPnlDisplay = 70.0,
            latestAssetPnlDisplay = 360.0,
            latestFxPnlDisplay = 40.0,
            latestReturnPercent = 40.0
        )
        assertEquals(false, oneFingerMid.isRanging)
        assertEquals(true, oneFingerMid.isScrubbing)
        assertEquals(250.0, oneFingerMid.pnlDisplay, 0.001)
        assertEquals(200.0, oneFingerMid.unrealizedDisplay, 0.001)
        assertEquals(50.0, oneFingerMid.realizedDisplay, 0.001)
        assertEquals(220.0, oneFingerMid.assetPnlDisplay, 0.001)
        assertEquals(30.0, oneFingerMid.fxPnlDisplay, 0.001)
        assertEquals(25.0, oneFingerMid.returnPercent, 0.001)

        // Sweeping the first point shows its cumulative P&L (100.0), not zeroed out
        val oneFingerStart = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlTimeline,
            totalTimeline = totalTimeline,
            totalScrubIndex = 0,
            totalRange = null,
            latestTotalReturnDisplay = 400.0,
            latestUnrealizedPnlDisplay = 330.0,
            latestRealizedPnlDisplay = 70.0,
            latestAssetPnlDisplay = 360.0,
            latestFxPnlDisplay = 40.0,
            latestReturnPercent = 40.0
        )
        assertEquals(true, oneFingerStart.isScrubbing)
        assertEquals(100.0, oneFingerStart.pnlDisplay, 0.001)
        assertEquals(10.0, oneFingerStart.returnPercent, 0.001)

        // 3. Two-finger range: delta between end and start of selected range
        val twoFinger = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlTimeline,
            totalTimeline = totalTimeline,
            totalScrubIndex = 1,
            totalRange = 0..2,
            latestTotalReturnDisplay = 400.0,
            latestUnrealizedPnlDisplay = 330.0,
            latestRealizedPnlDisplay = 70.0,
            latestAssetPnlDisplay = 360.0,
            latestFxPnlDisplay = 40.0,
            latestReturnPercent = 40.0
        )
        assertEquals(true, twoFinger.isRanging)
        assertEquals(false, twoFinger.isScrubbing)
        assertEquals(300.0, twoFinger.pnlDisplay, 0.001)
        assertEquals(250.0, twoFinger.unrealizedDisplay, 0.001)
        assertEquals(50.0, twoFinger.realizedDisplay, 0.001)
        assertEquals((300.0 / 1_100.0) * 100.0, twoFinger.returnPercent, 0.001)
    }

    @Test
    fun compute_dual_movement_timelines_populates_return_percent_at_point() {
        val daySec = 86_400L
        val b0 = 1_750_000_000L
        val b1 = b0 + daySec
        val b2 = b1 + daySec
        val buckets = listOf(b0, b1, b2)

        val txs = listOf(
            com.example.domain.model.AssetTransaction(
                id = 1L,
                holdingId = 1L,
                symbol = "VOO",
                assetName = "Vanguard S&P 500",
                assetClass = com.example.domain.model.AssetClass.ETF,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            )
        )
        val history = mapOf(
            "VOO" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 100.0),
                com.example.domain.model.HistoricalPoint(b1, 110.0),
                com.example.domain.model.HistoricalPoint(b2, 125.0)
            )
        )
        val result = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = buckets,
            bucketSeconds = daySec,
            nowMillis = (b2 + daySec) * 1000L,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("VOO" to 125.0),
            effectiveCurrencyBySymbol = mapOf("VOO" to "USD"),
            fxRates = mapOf("USD" to 1.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true,
            useMoneyWeightedReturn = true
        )

        assertEquals(3, result.pnlTimeline.size)
        assertEquals(0.0, result.pnlTimeline[0].returnPercentAtPoint!!, 0.01)
        assertEquals(10.0, result.pnlTimeline[1].returnPercentAtPoint!!, 0.01)
        assertEquals(25.0, result.pnlTimeline[2].returnPercentAtPoint!!, 0.01)
        assertEquals(result.latestReturnPercent, result.pnlTimeline.last().returnPercentAtPoint!!, 0.001)
    }

    @Test
    fun pre_market_lagging_yahoo_closed_resolves_to_pre_market() {
        val nyTz = java.util.TimeZone.getTimeZone("America/New_York")
        fun nyEpochSec(year: Int, monthZeroBased: Int, day: Int, hour: Int, minute: Int): Long {
            val cal = java.util.Calendar.getInstance(nyTz)
            cal.clear()
            cal.set(year, monthZeroBased, day, hour, minute, 0)
            return cal.timeInMillis / 1000L
        }

        val MarketPre = com.example.domain.model.MarketStatus.PRE_MARKET
        val MarketPost = com.example.domain.model.MarketStatus.POST_MARKET
        val MarketClosed = com.example.domain.model.MarketStatus.CLOSED

        // Friday Dec 4, 2026 regular session 09:30-16:00 ET
        val friRegStart = nyEpochSec(2026, java.util.Calendar.DECEMBER, 4, 9, 30)
        val friRegEnd = nyEpochSec(2026, java.util.Calendar.DECEMBER, 4, 16, 0)
        val fri0405 = nyEpochSec(2026, java.util.Calendar.DECEMBER, 4, 4, 5)
        val fri0408 = nyEpochSec(2026, java.util.Calendar.DECEMBER, 4, 4, 8)
        val fri0415 = nyEpochSec(2026, java.util.Calendar.DECEMBER, 4, 4, 15)

        // Yahoo returned CLOSED at 04:05 ET (fresh 3 min later at 04:08 ET) -> PRE_MARKET
        assertEquals(
            MarketPre,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$friRegStart|$friRegEnd",
                nowSec = fri0408,
                symbol = "VT",
                assetClass = com.example.domain.model.AssetClass.ETF,
                fetchedAtSec = fri0405
            )
        )

        // Same 04:05 ET CLOSED quote checked 10 minutes later (stale) is NOT flagged as holiday -> PRE_MARKET
        assertEquals(
            MarketPre,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$friRegStart|$friRegEnd",
                nowSec = fri0415,
                symbol = "VT",
                assetClass = com.example.domain.model.AssetClass.ETF,
                fetchedAtSec = fri0405
            )
        )

        // Even without regStart/regEnd bounds, US ETF/STOCK at 04:08 ET resolves to PRE_MARKET
        assertEquals(
            MarketPre,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED",
                nowSec = fri0408,
                symbol = "VT",
                assetClass = com.example.domain.model.AssetClass.ETF,
                fetchedAtSec = fri0405
            )
        )

        // Post-Market lag (16:30 ET with fresh CLOSED) resolves to POST_MARKET
        val fri1629 = nyEpochSec(2026, java.util.Calendar.DECEMBER, 4, 16, 29)
        val fri1630 = nyEpochSec(2026, java.util.Calendar.DECEMBER, 4, 16, 30)
        assertEquals(
            MarketPost,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$friRegStart|$friRegEnd",
                nowSec = fri1630,
                symbol = "VT",
                assetClass = com.example.domain.model.AssetClass.ETF,
                fetchedAtSec = fri1629
            )
        )

        // When Yahoo already rolled regular session to the NEXT trading day (skipping today as a holiday), stays CLOSED
        val thuHoliday0700 = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 26, 7, 0)
        val friNextRegStart = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 9, 30)
        val friNextRegEnd = nyEpochSec(2026, java.util.Calendar.NOVEMBER, 27, 16, 0)
        assertEquals(
            MarketClosed,
            com.example.data.repository.PortfolioRepository.resolveMarketStatus(
                encodedMarketState = "CLOSED|$friNextRegStart|$friNextRegEnd",
                nowSec = thuHoliday0700,
                symbol = "VT",
                assetClass = com.example.domain.model.AssetClass.ETF,
                fetchedAtSec = thuHoliday0700 - 30L
            )
        )
    }

    @Test
    fun overview_hero_tracks_current_unrealized_only_matching_open_holdings() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        val vooHolding = com.example.data.local.HoldingEntity(
            id = 10L,
            symbol = "VOO",
            name = "Vanguard S&P 500 ETF",
            assetClass = com.example.domain.model.AssetClass.ETF.name,
            quantity = 5.0,
            unitType = UnitType.SHARES.name,
            averageCostPerUnit = 100.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Broker",
            buyDateMillis = b0 * 1000L,
            updatedAt = nowMs
        )
        val vooQuote = com.example.data.local.CachedQuoteEntity(
            symbol = "VOO",
            priceNative = 120.0,
            previousCloseNative = 115.0,
            currency = "USD",
            dayChangePercent = 4.35,
            marketState = "REGULAR",
            displayName = "Vanguard S&P 500 ETF",
            sparklineCsv = "",
            fetchedAt = nowMs
        )
        val fxEntities = listOf(
            com.example.data.local.FxRateEntity("IDR", 16_000.0, "Frankfurter", nowMs),
            com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs)
        )
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b2, 16_000.0)
            )
        )
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L,
                holdingId = 10L,
                symbol = "VOO",
                assetName = "Vanguard S&P 500 ETF",
                assetClass = com.example.domain.model.AssetClass.ETF.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L,
                holdingId = 10L,
                symbol = "VOO",
                assetName = "Vanguard S&P 500 ETF",
                assetClass = com.example.domain.model.AssetClass.ETF.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 5.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 120.0,
                totalAmountNative = 600.0,
                nativeCurrency = "USD",
                realizedPnlNative = 100.0,
                depositedToCash = false,
                timestampMillis = b2 * 1000L
            )
        )

        val dashMwr = com.example.data.repository.PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(vooHolding),
            quoteEntities = listOf(vooQuote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
                useMoneyWeightedReturn = true
            ),
            nowMillis = nowMs,
            historicalFxRatesPerUsdOverride = historicalFx
        )
        val dashCost = com.example.data.repository.PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(vooHolding),
            quoteEntities = listOf(vooQuote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
                useMoneyWeightedReturn = false
            ),
            nowMillis = nowMs,
            historicalFxRatesPerUsdOverride = historicalFx
        )

        // Hero card reflects current open holdings only = Rp2.1M (excluding Rp2.1M realized sell)
        for (dash in listOf(dashMwr, dashCost)) {
            assertEquals(2_100_000.0, dash.totalUnrealizedGainDisplay!!, 0.01)
            assertEquals(1_600_000.0, dash.totalUnrealizedAssetGainDisplay!!, 0.01)
            assertEquals(500_000.0, dash.totalUnrealizedFxGainDisplay!!, 0.01)
            assertEquals(28.0, dash.totalUnrealizedGainPercent!!, 0.01)
            assertEquals(21.333, dash.totalUnrealizedAssetGainPercent!!, 0.01)
            assertEquals(6.667, dash.totalUnrealizedFxGainPercent!!, 0.01)

            // Individual holding card matches for the remaining 5 shares
            val card = dash.valuedHoldings.single()
            assertEquals(2_100_000.0, card.unrealizedGainDisplay!!, 0.01)
            assertEquals(1_600_000.0, card.unrealizedAssetGainDisplay!!, 0.01)
            assertEquals(500_000.0, card.unrealizedFxGainDisplay!!, 0.01)
        }
    }

    @Test
    fun overview_hero_excludes_realized_pnl_after_full_exit_and_tracks_only_open_cash_fx() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        // Case 1: Full exit in USD (no open holdings left) omits headline P&L
        val usdExitTxs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L,
                holdingId = 1L,
                symbol = "AAPL",
                assetName = "Apple Inc.",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L,
                holdingId = 1L,
                symbol = "AAPL",
                assetName = "Apple Inc.",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 10.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 140.0,
                totalAmountNative = 1_400.0,
                nativeCurrency = "USD",
                realizedPnlNative = 400.0,
                depositedToCash = false,
                timestampMillis = b1 * 1000L
            )
        )
        for (useMwr in listOf(true, false)) {
            val usdDash = com.example.data.repository.PortfolioRepository.buildDashboardData(
                holdingEntities = emptyList(),
                quoteEntities = emptyList(),
                fxEntities = listOf(com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs)),
                transactionEntities = usdExitTxs,
                prefs = com.example.data.local.UserPreferences(
                    displayCurrency = com.example.domain.model.SupportedCurrency.USD,
                    useMoneyWeightedReturn = useMwr
                ),
                nowMillis = nowMs
            )
            assertEquals(null, usdDash.totalUnrealizedGainDisplay)
            assertEquals(null, usdDash.totalUnrealizedGainPercent)
            assertEquals(null, usdDash.totalUnrealizedAssetGainDisplay)
            assertEquals(null, usdDash.totalUnrealizedFxGainDisplay)
        }

        // Case 2: Foreign stock sold in full into CASH-USD (depositedToCash = true) with subsequent FX move
        val cashUsdHolding = com.example.data.local.HoldingEntity(
            id = 2L,
            symbol = "CASH-USD",
            name = "US Dollar Cash",
            assetClass = com.example.domain.model.AssetClass.CASH.name,
            quantity = 1_500.0,
            unitType = UnitType.CURRENCY_UNIT.name,
            averageCostPerUnit = 1.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Broker",
            buyDateMillis = b1 * 1000L,
            updatedAt = nowMs
        )
        val foreignExitTxs = listOf(
            com.example.data.local.TransactionEntity(
                id = 10L,
                holdingId = 1L,
                symbol = "AAPL",
                assetName = "Apple Inc.",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 11L,
                holdingId = 1L,
                symbol = "AAPL",
                assetName = "Apple Inc.",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 10.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 150.0,
                totalAmountNative = 1_500.0,
                nativeCurrency = "USD",
                realizedPnlNative = 500.0,
                depositedToCash = true,
                timestampMillis = b1 * 1000L
            )
        )
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 16_000.0),
                com.example.domain.model.HistoricalPoint(b2, 16_500.0)
            )
        )
        val fxEntities = listOf(
            com.example.data.local.FxRateEntity("IDR", 16_500.0, "Frankfurter", nowMs),
            com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs)
        )

        // AAPL sold into CASH-USD carries $1,000 principal's 15,000 FX basis + $500 asset gain at 16,000 = Rp23,000,000 basis.
        // At 16,500: CASH-USD unrealized FX = Rp24,750,000 - Rp23,000,000 = +Rp1,750,000 (+7.6087%),
        // while Movement Total P&L adds realized asset gain (+Rp8,000,000) + CASH-USD unrealized FX (+Rp1,750,000) = +Rp9,750,000.
        for (useMwr in listOf(true, false)) {
            val dash = com.example.data.repository.PortfolioRepository.buildDashboardData(
                holdingEntities = listOf(cashUsdHolding),
                quoteEntities = emptyList(),
                fxEntities = fxEntities,
                transactionEntities = foreignExitTxs,
                prefs = com.example.data.local.UserPreferences(
                    displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
                    useMoneyWeightedReturn = useMwr
                ),
                nowMillis = nowMs,
                historicalFxRatesPerUsdOverride = historicalFx
            )
            assertEquals(1_750_000.0, dash.totalUnrealizedGainDisplay!!, 0.01)
            assertEquals(0.0, dash.totalUnrealizedAssetGainDisplay!!, 0.01)
            assertEquals(1_750_000.0, dash.totalUnrealizedFxGainDisplay!!, 0.01)
            assertEquals((1_750_000.0 / 23_000_000.0) * 100.0, dash.totalUnrealizedGainPercent!!, 0.01)
            assertEquals(0.0, dash.totalUnrealizedAssetGainPercent!!, 0.01)
            assertEquals((1_750_000.0 / 23_000_000.0) * 100.0, dash.totalUnrealizedFxGainPercent!!, 0.01)

            // Movement carries 0 realized FX and reconciles open unrealized FX + realized asset gain cleanly
            val movement = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
                buckets = listOf(b0, b1, b2),
                bucketSeconds = daySec,
                nowMillis = nowMs,
                transactions = foreignExitTxs.map { it.toDomain() },
                currentHoldings = listOf(cashUsdHolding.toDomain()),
                historicalPricesBySymbol = emptyMap(),
                cachedQuotePriceBySymbol = emptyMap(),
                effectiveCurrencyBySymbol = mapOf("AAPL" to "USD", "CASH-USD" to "USD"),
                fxRates = mapOf("USD" to 1.0, "IDR" to 16_500.0),
                displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
                respectBuyDates = true,
                useMoneyWeightedReturn = useMwr,
                historicalFxRatesPerUsd = historicalFx,
                includeRealizedPnl = !useMwr
            )
            assertEquals(dash.totalUnrealizedGainDisplay, movement.latestUnrealizedPnlDisplay, 0.01)
            assertEquals(8_000_000.0, movement.latestRealizedPnlDisplay, 0.01)
            assertEquals(9_750_000.0, movement.latestTotalReturnDisplay, 0.01)
            assertEquals(8_000_000.0, movement.latestAssetPnlDisplay, 0.01)
            assertEquals(dash.totalUnrealizedFxGainDisplay, movement.latestFxPnlDisplay, 0.01)
            val expectedMovementPct = if (useMwr) {
                dash.totalUnrealizedGainPercent
            } else {
                (9_750_000.0 / 15_000_000.0) * 100.0
            }
            assertEquals(expectedMovementPct, movement.latestReturnPercent, 0.01)
        }
    }

    @Test
    fun holding_twr_removes_cash_flow_timing_bias_and_resets_after_full_exit() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val b3 = b0 + 3 * daySec
        val ratesPerUsd = mapOf("USD" to 1.0, "IDR" to 16_000.0)
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 15_000.0),
                com.example.domain.model.HistoricalPoint(b2, 15_000.0),
                com.example.domain.model.HistoricalPoint(b3, 16_000.0)
            )
        )

        // Prior closed cycle: buy 10 @ $100 -> sell 10 @ $200 (+100%)
        // Re-entry active cycle:
        //   b2: buy 1 @ $100 @ 15,000
        //   b3: buy 99 @ $150 @ 15,000 (right before final FX move), current price = $150 @ 16,000
        // Active cycle sub-periods:
        //   leg 1 (b2 -> b3): 150*15,000 / (100*15,000) = 1.50 (+50%)
        //   leg 2 (b3 -> now): 150*16,000 / (150*15,000) = 16/15 (+6.67%)
        // Combined active TWR = 1.5 * (16/15) - 1 = +60.0%
        val holding = com.example.domain.model.Holding(
            id = 5L,
            symbol = "NVDA",
            name = "NVIDIA",
            assetClass = com.example.domain.model.AssetClass.STOCK,
            quantity = 100.0,
            unitType = UnitType.SHARES,
            averageCostPerUnit = 149.5,
            nativeCurrency = "USD",
            buyDateMillis = b2 * 1000L
        )
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L, holdingId = 5L, symbol = "NVDA", assetName = "NVIDIA",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0, totalAmountNative = 1_000.0, nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L, holdingId = 5L, symbol = "NVDA", assetName = "NVIDIA",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 200.0, totalAmountNative = 2_000.0, nativeCurrency = "USD",
                realizedPnlNative = 1_000.0, timestampMillis = b1 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 3L, holdingId = 5L, symbol = "NVDA", assetName = "NVIDIA",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 1.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0, totalAmountNative = 100.0, nativeCurrency = "USD",
                timestampMillis = b2 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 4L, holdingId = 5L, symbol = "NVDA", assetName = "NVIDIA",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 99.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 150.0, totalAmountNative = 14_850.0, nativeCurrency = "USD",
                timestampMillis = b3 * 1000L
            )
        )

        val holdingTwr = com.example.data.repository.PortfolioRepository.calculateHoldingTwrPercent(
            holding = holding,
            holdingTransactions = txs,
            currentUnitQuoteNative = 150.0,
            fallbackSimplePercent = 0.0,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            ratesPerUsd = ratesPerUsd,
            historicalFxRatesPerUsd = historicalFx
        )
        assertEquals(60.0, holdingTwr!!, 0.05)

        // Foreign CASH multi-deposit TWR honors FX rate progression cleanly
        val cashHolding = com.example.domain.model.Holding(
            id = 6L,
            symbol = "CASH-USD",
            name = "USD Cash",
            assetClass = com.example.domain.model.AssetClass.CASH,
            quantity = 200.0,
            unitType = UnitType.CURRENCY_UNIT,
            averageCostPerUnit = 1.0,
            nativeCurrency = "USD",
            buyDateMillis = b0 * 1000L
        )
        val cashTxs = listOf(
            com.example.data.local.TransactionEntity(
                id = 10L, holdingId = 6L, symbol = "CASH-USD", assetName = "USD Cash",
                assetClass = com.example.domain.model.AssetClass.CASH.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 100.0, unitType = UnitType.CURRENCY_UNIT.name,
                unitPriceNative = 1.0, totalAmountNative = 100.0, nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 11L, holdingId = 6L, symbol = "CASH-USD", assetName = "USD Cash",
                assetClass = com.example.domain.model.AssetClass.CASH.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 100.0, unitType = UnitType.CURRENCY_UNIT.name,
                unitPriceNative = 1.0, totalAmountNative = 100.0, nativeCurrency = "USD",
                timestampMillis = b3 * 1000L
            )
        )
        val cashTwr = com.example.data.repository.PortfolioRepository.calculateHoldingTwrPercent(
            holding = cashHolding,
            holdingTransactions = cashTxs,
            currentUnitQuoteNative = 1.0,
            fallbackSimplePercent = 0.0,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            ratesPerUsd = ratesPerUsd,
            historicalFxRatesPerUsd = historicalFx
        )
        // Overall FX 15,000 -> 16,000 => +6.667% regardless of 2nd deposit timing
        assertEquals(6.667, cashTwr!!, 0.05)
    }

    @Test
    fun portfolio_twr_reconciles_with_movement_timeline_and_proportional_hero_attribution() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        val rates = mapOf("USD" to 1.0, "IDR" to 16_000.0)
        val fxEntities = listOf(
            com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs),
            com.example.data.local.FxRateEntity("IDR", 16_000.0, "Frankfurter", nowMs)
        )
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 15_000.0),
                com.example.domain.model.HistoricalPoint(b2, 16_000.0)
            )
        )

        // Idle display-currency CASH-IDR should NOT dilute AAPL TWR
        val aaplHolding = com.example.data.local.HoldingEntity(
            id = 1L, symbol = "AAPL", name = "Apple",
            assetClass = com.example.domain.model.AssetClass.STOCK.name,
            quantity = 10.0, unitType = UnitType.SHARES.name,
            averageCostPerUnit = 100.0, nativeCurrency = "USD",
            manualPriceOverride = null, accountLabel = "Broker",
            buyDateMillis = b0 * 1000L, updatedAt = nowMs
        )
        val idrCashHolding = com.example.data.local.HoldingEntity(
            id = 2L, symbol = "CASH-IDR", name = "Indonesian Rupiah",
            assetClass = com.example.domain.model.AssetClass.CASH.name,
            quantity = 100_000_000.0, unitType = UnitType.CURRENCY_UNIT.name,
            averageCostPerUnit = 1.0, nativeCurrency = "IDR",
            manualPriceOverride = null, accountLabel = "Bank",
            buyDateMillis = b0 * 1000L, updatedAt = nowMs
        )
        val aaplQuote = com.example.data.local.CachedQuoteEntity(
            symbol = "AAPL", priceNative = 120.0, previousCloseNative = 120.0,
            currency = "USD", dayChangePercent = 0.0, marketState = "REGULAR",
            displayName = "Apple", sparklineCsv = "", fetchedAt = nowMs
        )
        // AAPL bought at $100 @ 15,000, moves to $120 @ 16,000
        // Leg 0->1: $100*15000 -> $110*15000 (price on b1) = 1.10
        // Leg 1->2: $110*15000 -> $120*16000 = 1.20 * (16/15) / 1.10
        // Total TWR across b0..b2 = (120*16000) / (100*15000) - 1 = 19.2M / 15.0M - 1 = +28.0%
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L, holdingId = 1L, symbol = "AAPL", assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0, totalAmountNative = 1_000.0, nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L, holdingId = 2L, symbol = "CASH-IDR", assetName = "Indonesian Rupiah",
                assetClass = com.example.domain.model.AssetClass.CASH.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 100_000_000.0, unitType = UnitType.CURRENCY_UNIT.name,
                unitPriceNative = 1.0, totalAmountNative = 100_000_000.0, nativeCurrency = "IDR",
                timestampMillis = b0 * 1000L
            )
        )

        val dashTwr = com.example.data.repository.PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(aaplHolding, idrCashHolding),
            quoteEntities = listOf(aaplQuote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
                returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
            ),
            nowMillis = nowMs,
            historicalFxRatesPerUsdOverride = historicalFx
        )

        // Headline P&L = Rp4.2M (Asset = +Rp3.2M, FX = +Rp1.0M), Headline TWR = +28.0%
        assertEquals(4_200_000.0, dashTwr.totalUnrealizedGainDisplay!!, 0.01)
        assertEquals(28.0, dashTwr.totalUnrealizedGainPercent!!, 0.01)
        // Proportional TWR attribution sums strictly to headline 28.0%
        assertEquals(21.333, dashTwr.totalUnrealizedAssetGainPercent!!, 0.01)
        assertEquals(6.667, dashTwr.totalUnrealizedFxGainPercent!!, 0.01)
        assertEquals(
            dashTwr.totalUnrealizedGainPercent,
            dashTwr.totalUnrealizedAssetGainPercent + dashTwr.totalUnrealizedFxGainPercent,
            0.001
        )
        assertEquals(
            com.example.domain.model.ReturnCalculationMode.TWR,
            dashTwr.effectiveReturnCalculationMode
        )

        // Movement timeline in TWR mode matches dashboard TWR and yields compounded range/period factors
        val movementTwr = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs.map { it.toDomain() },
            currentHoldings = listOf(aaplHolding.toDomain(), idrCashHolding.toDomain()),
            historicalPricesBySymbol = mapOf(
                "AAPL" to listOf(
                    com.example.domain.model.HistoricalPoint(b0, 100.0),
                    com.example.domain.model.HistoricalPoint(b1, 110.0),
                    com.example.domain.model.HistoricalPoint(b2, 120.0)
                )
            ),
            cachedQuotePriceBySymbol = mapOf("AAPL" to 120.0),
            effectiveCurrencyBySymbol = mapOf("AAPL" to "USD", "CASH-IDR" to "IDR"),
            fxRates = rates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR,
            historicalFxRatesPerUsd = historicalFx
        )
        assertEquals(28.0, movementTwr.latestReturnPercent, 0.05)
        assertEquals(1.0, movementTwr.pnlTimeline[0].twrFactorAtPoint, 0.001)
        assertEquals(1.10, movementTwr.pnlTimeline[1].twrFactorAtPoint, 0.001)
        assertEquals(1.28, movementTwr.pnlTimeline[2].twrFactorAtPoint, 0.001)
    }

    @Test
    fun portfolio_twr_zero_pnl_cancellation_guards_attribution_percentages() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val nowMs = b1 * 1000L

        // Asset gained +25% ($100 -> $125), FX dropped -20% (15,000 -> 12,000) => net 1.25 * 0.80 = 1.00 (Total P&L = 0)
        // Asset P&L = +3,000,000, FX P&L = -3,000,000, Total P&L = 0, Headline TWR = 0%
        val holding = com.example.data.local.HoldingEntity(
            id = 1L, symbol = "MSFT", name = "Microsoft",
            assetClass = com.example.domain.model.AssetClass.STOCK.name,
            quantity = 10.0, unitType = UnitType.SHARES.name,
            averageCostPerUnit = 100.0, nativeCurrency = "USD",
            manualPriceOverride = null, accountLabel = "Broker",
            buyDateMillis = b0 * 1000L, updatedAt = nowMs
        )
        val quote = com.example.data.local.CachedQuoteEntity(
            symbol = "MSFT", priceNative = 125.0, previousCloseNative = 125.0,
            currency = "USD", dayChangePercent = 0.0, marketState = "REGULAR",
            displayName = "Microsoft", sparklineCsv = "", fetchedAt = nowMs
        )
        val fxEntities = listOf(
            com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs),
            com.example.data.local.FxRateEntity("IDR", 12_000.0, "Frankfurter", nowMs)
        )
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 12_000.0)
            )
        )
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L, holdingId = 1L, symbol = "MSFT", assetName = "Microsoft",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0, totalAmountNative = 1_000.0, nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            )
        )

        val dashTwr = com.example.data.repository.PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(holding),
            quoteEntities = listOf(quote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
                returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
            ),
            nowMillis = nowMs,
            historicalFxRatesPerUsdOverride = historicalFx
        )

        assertEquals(0.0, dashTwr.totalUnrealizedGainDisplay!!, 0.01)
        assertEquals(0.0, dashTwr.totalUnrealizedGainPercent!!, 0.01)
        assertTrue(dashTwr.totalUnrealizedAssetGainPercent?.isFinite() != false)
        assertTrue(dashTwr.totalUnrealizedFxGainPercent?.isFinite() != false)
        assertEquals(0.0, dashTwr.totalUnrealizedAssetGainPercent!!, 0.01)
        assertEquals(0.0, dashTwr.totalUnrealizedFxGainPercent!!, 0.01)
    }

    @Test
    fun portfolio_twr_multi_cycle_full_exit_and_reentry_matches_movement() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val b3 = b0 + 3 * daySec
        val nowMs = b3 * 1000L

        // Cycle 1: b0 buy AAPL 10 @ $100, b1 sell AAPL 10 @ $120 (full exit resets TWR to 1.0)
        // Gap b1..b2: flat / no open holdings
        // Cycle 2: b2 buy MSFT 10 @ $200, b3 current price = $250 (+25% current TWR, +$500 current P&L)
        val msftHolding = com.example.data.local.HoldingEntity(
            id = 2L, symbol = "MSFT", name = "Microsoft",
            assetClass = com.example.domain.model.AssetClass.STOCK.name,
            quantity = 10.0, unitType = UnitType.SHARES.name,
            averageCostPerUnit = 200.0, nativeCurrency = "USD",
            manualPriceOverride = null, accountLabel = "Broker",
            buyDateMillis = b2 * 1000L, updatedAt = nowMs
        )
        val msftQuote = com.example.data.local.CachedQuoteEntity(
            symbol = "MSFT", priceNative = 250.0, previousCloseNative = 250.0,
            currency = "USD", dayChangePercent = 0.0, marketState = "REGULAR",
            displayName = "Microsoft", sparklineCsv = "", fetchedAt = nowMs
        )
        val fxEntities = listOf(com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs))
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L, holdingId = 1L, symbol = "AAPL", assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0, totalAmountNative = 1_000.0, nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L, holdingId = 1L, symbol = "AAPL", assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 120.0, totalAmountNative = 1_200.0, nativeCurrency = "USD",
                realizedPnlNative = 200.0, depositedToCash = false, timestampMillis = b1 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 3L, holdingId = 2L, symbol = "MSFT", assetName = "Microsoft",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 200.0, totalAmountNative = 2_000.0, nativeCurrency = "USD",
                timestampMillis = b2 * 1000L
            )
        )

        val dashTwr = com.example.data.repository.PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(msftHolding),
            quoteEntities = listOf(msftQuote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.USD,
                returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
            ),
            nowMillis = nowMs
        )
        assertEquals(500.0, dashTwr.totalUnrealizedGainDisplay!!, 0.01)
        assertEquals(25.0, dashTwr.totalUnrealizedGainPercent!!, 0.05)

        val movementTwr = com.example.data.repository.PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2, b3),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs.map { it.toDomain() },
            currentHoldings = listOf(msftHolding.toDomain()),
            historicalPricesBySymbol = mapOf(
                "AAPL" to listOf(
                    com.example.domain.model.HistoricalPoint(b0, 100.0),
                    com.example.domain.model.HistoricalPoint(b1, 120.0)
                ),
                "MSFT" to listOf(
                    com.example.domain.model.HistoricalPoint(b2, 200.0),
                    com.example.domain.model.HistoricalPoint(b3, 250.0)
                )
            ),
            cachedQuotePriceBySymbol = mapOf("AAPL" to 120.0, "MSFT" to 250.0),
            effectiveCurrencyBySymbol = mapOf("AAPL" to "USD", "MSFT" to "USD"),
            fxRates = mapOf("USD" to 1.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
        )
        assertEquals(500.0, movementTwr.latestUnrealizedPnlDisplay, 0.01)
        assertEquals(200.0, movementTwr.latestRealizedPnlDisplay, 0.01)
        assertEquals(700.0, movementTwr.latestTotalReturnDisplay, 0.01)
        assertEquals(25.0, movementTwr.latestReturnPercent, 0.05)
    }

    @Test
    fun movement_pnl_display_snapshot_and_backup_resolve_twr_correctly() {
        val pnlPoints = listOf(
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 100L, totalReturnDisplay = 0.0, unrealizedDisplay = 0.0,
                realizedDisplay = 0.0, returnPercentAtPoint = 0.0, twrFactorAtPoint = 1.0
            ),
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 200L, totalReturnDisplay = 100.0, unrealizedDisplay = 100.0,
                realizedDisplay = 0.0, returnPercentAtPoint = 10.0, twrFactorAtPoint = 1.10
            ),
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 300L, totalReturnDisplay = 320.0, unrealizedDisplay = 320.0,
                realizedDisplay = 0.0, returnPercentAtPoint = 32.0, twrFactorAtPoint = 1.32
            )
        )
        val valPoints = listOf(
            com.example.domain.model.HistoricalPoint(100L, 1_000.0),
            com.example.domain.model.HistoricalPoint(200L, 2_100.0),
            com.example.domain.model.HistoricalPoint(300L, 2_320.0)
        )

        // Range 1..2 compounds from 1.10 -> 1.32 = (1.32 / 1.10 - 1) = +20.0%
        val rangeSnap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlPoints,
            totalTimeline = valPoints,
            totalScrubIndex = null,
            totalRange = 1..2,
            latestTotalReturnDisplay = 320.0,
            latestUnrealizedPnlDisplay = 320.0,
            latestRealizedPnlDisplay = 0.0,
            latestAssetPnlDisplay = 320.0,
            latestFxPnlDisplay = 0.0,
            latestReturnPercent = 32.0,
            coversSinceInception = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
        )
        assertEquals(20.0, rangeSnap.returnPercent, 0.01)

        // Point scrub index 1 returns +10.0%
        val scrubSnap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlPoints,
            totalTimeline = valPoints,
            totalScrubIndex = 1,
            totalRange = null,
            latestTotalReturnDisplay = 320.0,
            latestUnrealizedPnlDisplay = 320.0,
            latestRealizedPnlDisplay = 0.0,
            latestAssetPnlDisplay = 320.0,
            latestFxPnlDisplay = 0.0,
            latestReturnPercent = 32.0,
            coversSinceInception = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
        )
        assertEquals(10.0, scrubSnap.returnPercent, 0.01)

        // Non-inception period return compounds from 1.00 -> 1.32 = +32.0%
        val periodSnap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlPoints,
            totalTimeline = valPoints,
            totalScrubIndex = null,
            totalRange = null,
            latestTotalReturnDisplay = 320.0,
            latestUnrealizedPnlDisplay = 320.0,
            latestRealizedPnlDisplay = 0.0,
            latestAssetPnlDisplay = 320.0,
            latestFxPnlDisplay = 0.0,
            latestReturnPercent = 32.0,
            coversSinceInception = false,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
        )
        assertEquals(32.0, periodSnap.returnPercent, 0.01)

        // BackupPreferences backward compatibility
        val legacyCost = com.example.data.backup.BackupPreferences(
            useMoneyWeightedReturn = false,
            returnCalculationMode = null
        )
        assertEquals(
            com.example.domain.model.ReturnCalculationMode.COST,
            legacyCost.resolvedReturnCalculationMode()
        )
        val twrBackup = com.example.data.backup.BackupPreferences(
            useMoneyWeightedReturn = false,
            returnCalculationMode = "TWR"
        )
        assertEquals(
            com.example.domain.model.ReturnCalculationMode.TWR,
            twrBackup.resolvedReturnCalculationMode()
        )
    }

    @Test
    fun donut_slice_angles_clamp_tiny_slices_without_negative_sweeps() {
        val twoSlices = com.example.ui.components.computeDonutSliceAngles(
            percentages = listOf(99.8, 0.2),
            gapDegrees = 3.5f
        )
        assertEquals(2, twoSlices.size)
        twoSlices.forEach { (_, baseSweep) ->
            assertTrue("Expected positive sweep, got $baseSweep", baseSweep > 0f)
        }
        assertTrue(
            "Expected non-overlapping slices: ${twoSlices[0]} vs ${twoSlices[1]}",
            twoSlices[0].first + twoSlices[0].second <= twoSlices[1].first + 0.001f
        )
        assertTrue(
            "Expected final arc within 360 deg from -90: ${twoSlices[1]}",
            twoSlices[1].first + twoSlices[1].second <= 270f + 0.001f
        )

        val threeSlices = com.example.ui.components.computeDonutSliceAngles(
            percentages = listOf(50.0, 49.9, 0.1),
            gapDegrees = 3.5f
        )
        assertEquals(3, threeSlices.size)
        threeSlices.forEach { (_, baseSweep) ->
            assertTrue("Expected positive sweep, got $baseSweep", baseSweep > 0f)
        }
        for (i in 0 until threeSlices.lastIndex) {
            assertTrue(
                "Expected slice $i not to overlap slice ${i + 1}",
                threeSlices[i].first + threeSlices[i].second <= threeSlices[i + 1].first + 0.001f
            )
        }
        assertTrue(threeSlices.last().first + threeSlices.last().second <= 270f + 0.001f)

        val singleSlice = com.example.ui.components.computeDonutSliceAngles(
            percentages = listOf(100.0),
            gapDegrees = 3.5f
        )
        assertEquals(1, singleSlice.size)
        assertEquals(-90f, singleSlice.first().first, 0.01f)
        assertEquals(360f, singleSlice.first().second, 0.01f)
    }

    @Test
    fun proportional_twr_breakdown_sums_to_headline_twr() {
        val (assetPct, fxPct) = PortfolioRepository.computeProportionalTwrBreakdown(
            headlineTwrPct = 24.0,
            totalPnl = 1_200.0,
            assetPnl = 900.0,
            fxPnl = 300.0
        )
        assertNotNull(assetPct)
        assertNotNull(fxPct)
        assertEquals(18.0, assetPct!!, 0.001)
        assertEquals(6.0, fxPct!!, 0.001)
        assertEquals(24.0, assetPct + fxPct, 0.001)

        val (zeroAssetPct, zeroFxPct) = PortfolioRepository.computeProportionalTwrBreakdown(
            headlineTwrPct = 10.0,
            totalPnl = 0.0,
            assetPnl = 100.0,
            fxPnl = -100.0
        )
        assertNull(zeroAssetPct)
        assertNull(zeroFxPct)
    }

    @Test
    fun portfolio_mwr_matches_holding_open_cycle_and_differs_from_cost_on_partial_sell() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        // Buy 10 @ $100 ($1,000), sell 5 @ $150 ($750 proceeds, $500 cost sold), current price drops to $100:
        // Open holding: 5 @ $100 cost, current value $500 -> unrealized = $0 (COST % = 0%)
        // Open-cycle MWR %: (500 + 750 - 1000) / 1000 = +25.0%
        val holding = com.example.data.local.HoldingEntity(
            id = 1L,
            symbol = "AAPL",
            name = "Apple",
            assetClass = com.example.domain.model.AssetClass.STOCK.name,
            quantity = 5.0,
            unitType = UnitType.SHARES.name,
            averageCostPerUnit = 100.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Broker",
            buyDateMillis = b0 * 1000L,
            updatedAt = nowMs
        )
        val quote = com.example.data.local.CachedQuoteEntity(
            symbol = "AAPL",
            priceNative = 100.0,
            previousCloseNative = 100.0,
            currency = "USD",
            dayChangePercent = 0.0,
            marketState = "REGULAR",
            displayName = "Apple",
            sparklineCsv = "",
            fetchedAt = nowMs
        )
        val fxEntities = listOf(com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs))
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L, holdingId = 1L, symbol = "AAPL", assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0, totalAmountNative = 1_000.0, nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L, holdingId = 1L, symbol = "AAPL", assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 5.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 150.0, totalAmountNative = 750.0, nativeCurrency = "USD",
                realizedPnlNative = 250.0, timestampMillis = b1 * 1000L
            )
        )

        val dashCost = PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(holding),
            quoteEntities = listOf(quote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.USD,
                returnCalculationMode = com.example.domain.model.ReturnCalculationMode.COST
            ),
            nowMillis = nowMs
        )
        assertEquals(0.0, dashCost.totalUnrealizedGainPercent!!, 0.01)

        val dashMwr = PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(holding),
            quoteEntities = listOf(quote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.USD,
                returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR
            ),
            nowMillis = nowMs
        )
        assertEquals(25.0, dashMwr.totalUnrealizedGainPercent!!, 0.01)
        assertEquals(25.0, dashMwr.valuedHoldings.first().unrealizedGainPercent!!, 0.01)

        val movementMwr = PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs.map { it.toDomain() },
            currentHoldings = listOf(holding.toDomain()),
            historicalPricesBySymbol = mapOf(
                "AAPL" to listOf(
                    com.example.domain.model.HistoricalPoint(b0, 100.0),
                    com.example.domain.model.HistoricalPoint(b1, 150.0),
                    com.example.domain.model.HistoricalPoint(b2, 100.0)
                )
            ),
            cachedQuotePriceBySymbol = mapOf("AAPL" to 100.0),
            effectiveCurrencyBySymbol = mapOf("AAPL" to "USD"),
            fxRates = mapOf("USD" to 1.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR
        )
        assertEquals(25.0, movementMwr.latestReturnPercent, 0.05)
    }

    @Test
    fun period_twr_index_compounds_accurately_across_full_exit_resets() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val b3 = b0 + 3 * daySec
        val nowMs = b3 * 1000L

        // Cycle 1: b0 buy AAPL 10 @ $100, b1 full exit @ $200 (+100%, twrFactor resets to 1.0)
        // Cycle 2: b2 buy MSFT 10 @ $200, b3 price $250 (+25% in cycle 2)
        // True compounded return across b0..b3 = 2.0 * 1.25 - 1 = +150.0%
        val msft = com.example.data.local.HoldingEntity(
            id = 2L, symbol = "MSFT", name = "Microsoft",
            assetClass = com.example.domain.model.AssetClass.STOCK.name,
            quantity = 10.0, unitType = UnitType.SHARES.name,
            averageCostPerUnit = 200.0, nativeCurrency = "USD",
            manualPriceOverride = null, accountLabel = "Broker",
            buyDateMillis = b2 * 1000L, updatedAt = nowMs
        )
        val txs = listOf(
            com.example.domain.model.AssetTransaction(
                id = 1L, holdingId = 1L, symbol = "AAPL", assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0, unitType = UnitType.SHARES, unitPriceNative = 100.0,
                totalAmountNative = 1_000.0, nativeCurrency = "USD", timestampMillis = b0 * 1000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 2L, holdingId = 1L, symbol = "AAPL", assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                type = com.example.domain.model.TransactionType.SELL,
                quantity = 10.0, unitType = UnitType.SHARES, unitPriceNative = 200.0,
                totalAmountNative = 2_000.0, nativeCurrency = "USD", realizedPnlNative = 1_000.0,
                timestampMillis = b1 * 1000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 3L, holdingId = 2L, symbol = "MSFT", assetName = "Microsoft",
                assetClass = com.example.domain.model.AssetClass.STOCK,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 10.0, unitType = UnitType.SHARES, unitPriceNative = 200.0,
                totalAmountNative = 2_000.0, nativeCurrency = "USD", timestampMillis = b2 * 1000L
            )
        )

        val movementTwr = PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2, b3),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs,
            currentHoldings = listOf(msft.toDomain()),
            historicalPricesBySymbol = mapOf(
                "AAPL" to listOf(
                    com.example.domain.model.HistoricalPoint(b0, 100.0),
                    com.example.domain.model.HistoricalPoint(b1, 200.0)
                ),
                "MSFT" to listOf(
                    com.example.domain.model.HistoricalPoint(b2, 200.0),
                    com.example.domain.model.HistoricalPoint(b3, 250.0)
                )
            ),
            cachedQuotePriceBySymbol = mapOf("AAPL" to 200.0, "MSFT" to 250.0),
            effectiveCurrencyBySymbol = mapOf("AAPL" to "USD", "MSFT" to "USD"),
            fxRates = mapOf("USD" to 1.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
        )

        val fullSpanSnap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = movementTwr.pnlTimeline,
            totalTimeline = movementTwr.totalTimeline,
            totalScrubIndex = null,
            totalRange = 0..3,
            latestTotalReturnDisplay = movementTwr.latestTotalReturnDisplay,
            latestUnrealizedPnlDisplay = movementTwr.latestUnrealizedPnlDisplay,
            latestRealizedPnlDisplay = movementTwr.latestRealizedPnlDisplay,
            latestAssetPnlDisplay = movementTwr.latestAssetPnlDisplay,
            latestFxPnlDisplay = movementTwr.latestFxPnlDisplay,
            latestReturnPercent = movementTwr.latestReturnPercent,
            coversSinceInception = false,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
        )
        assertEquals(150.0, fullSpanSnap.returnPercent, 0.2)

        val cycle2Snap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = movementTwr.pnlTimeline,
            totalTimeline = movementTwr.totalTimeline,
            totalScrubIndex = null,
            totalRange = 2..3,
            latestTotalReturnDisplay = movementTwr.latestTotalReturnDisplay,
            latestUnrealizedPnlDisplay = movementTwr.latestUnrealizedPnlDisplay,
            latestRealizedPnlDisplay = movementTwr.latestRealizedPnlDisplay,
            latestAssetPnlDisplay = movementTwr.latestAssetPnlDisplay,
            latestFxPnlDisplay = movementTwr.latestFxPnlDisplay,
            latestReturnPercent = movementTwr.latestReturnPercent,
            coversSinceInception = false,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
        )
        assertEquals(25.0, cycle2Snap.returnPercent, 0.2)
    }

    @Test
    fun range_pnl_change_includes_realized_gains_and_handles_zero_start_range() {
        val pnlPoints = listOf(
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 100L, totalReturnDisplay = 0.0, unrealizedDisplay = 0.0,
                realizedDisplay = 0.0, assetPnlDisplay = 0.0, realizedAssetPnlDisplay = 0.0,
                fxPnlDisplay = 0.0, realizedFxPnlDisplay = 0.0
            ),
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 200L, totalReturnDisplay = 500.0, unrealizedDisplay = 500.0,
                realizedDisplay = 0.0, assetPnlDisplay = 400.0, realizedAssetPnlDisplay = 0.0,
                fxPnlDisplay = 100.0, realizedFxPnlDisplay = 0.0
            ),
            // Partial sell books +250 realized (200 asset + 50 fx) -> cumulative stays +500 (400 asset + 100 fx)
            com.example.domain.model.PnlTimelinePoint(
                timestampSec = 300L, totalReturnDisplay = 500.0, unrealizedDisplay = 250.0,
                realizedDisplay = 250.0, assetPnlDisplay = 400.0, realizedAssetPnlDisplay = 200.0,
                fxPnlDisplay = 100.0, realizedFxPnlDisplay = 50.0
            )
        )
        val valPoints = listOf(
            com.example.domain.model.HistoricalPoint(100L, 0.0),
            com.example.domain.model.HistoricalPoint(200L, 1_500.0),
            com.example.domain.model.HistoricalPoint(300L, 750.0)
        )

        // Range 1..2 across partial sell should show 0 net change (not -250 drop)
        val sellRangeSnap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlPoints,
            totalTimeline = valPoints,
            totalScrubIndex = null,
            totalRange = 1..2,
            latestTotalReturnDisplay = 250.0,
            latestUnrealizedPnlDisplay = 250.0,
            latestRealizedPnlDisplay = 250.0,
            latestAssetPnlDisplay = 200.0,
            latestFxPnlDisplay = 50.0,
            latestReturnPercent = 25.0,
            coversSinceInception = false,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.COST
        )
        assertEquals(0.0, sellRangeSnap.pnlDisplay, 0.01)
        assertEquals(0.0, sellRangeSnap.assetPnlDisplay, 0.01)
        assertEquals(0.0, sellRangeSnap.fxPnlDisplay, 0.01)

        // Range 0..2 starts on $0 pre-buy bucket: should find 1_500.0 capital base and report +500 / 1500 = +33.33%
        val zeroStartSnap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = pnlPoints,
            totalTimeline = valPoints,
            totalScrubIndex = null,
            totalRange = 0..2,
            latestTotalReturnDisplay = 250.0,
            latestUnrealizedPnlDisplay = 250.0,
            latestRealizedPnlDisplay = 250.0,
            latestAssetPnlDisplay = 200.0,
            latestFxPnlDisplay = 50.0,
            latestReturnPercent = 25.0,
            coversSinceInception = false,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR
        )
        assertEquals(500.0, zeroStartSnap.pnlDisplay, 0.01)
        assertEquals(400.0, zeroStartSnap.assetPnlDisplay, 0.01)
        assertEquals(100.0, zeroStartSnap.fxPnlDisplay, 0.01)
        assertEquals(33.333, zeroStartSnap.returnPercent, 0.05)
    }

    @Test
    fun overview_hero_twr_matches_active_timeframe_window() {
        val dash = PortfolioRepository.buildDashboardData(
            holdingEntities = emptyList(),
            quoteEntities = emptyList(),
            fxEntities = emptyList(),
            transactionEntities = emptyList(),
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.USD,
                returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
            )
        ).copy(totalUnrealizedGainPercent = 40.0)

        val windowMovement = com.example.domain.model.PortfolioMovementData(
            timeframe = com.example.domain.model.ChartTimeframe.MONTH,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR,
            coversSinceInception = false,
            latestReturnPercent = 40.0,
            pnlTimeline = listOf(
                com.example.domain.model.PnlTimelinePoint(
                    timestampSec = 100L, totalReturnDisplay = 100.0, unrealizedDisplay = 100.0,
                    realizedDisplay = 0.0, twrFactorAtPoint = 1.10, periodTwrIndexAtPoint = 1.10
                ),
                com.example.domain.model.PnlTimelinePoint(
                    timestampSec = 200L, totalReturnDisplay = 210.0, unrealizedDisplay = 210.0,
                    realizedDisplay = 0.0, twrFactorAtPoint = 1.21, periodTwrIndexAtPoint = 1.21
                )
            )
        )
        val (windowPct, isScoped) = com.example.ui.screens.resolveOverviewHeroTwrPercent(dash, windowMovement)
        assertEquals(10.0, windowPct!!, 0.01)
        assertTrue(isScoped)

        val inceptionMovement = windowMovement.copy(
            timeframe = com.example.domain.model.ChartTimeframe.ALL,
            coversSinceInception = true,
            latestReturnPercent = 21.0
        )
        val (allPct, isAllScoped) = com.example.ui.screens.resolveOverviewHeroTwrPercent(dash, inceptionMovement)
        assertEquals(21.0, allPct!!, 0.01)
        assertEquals(false, isAllScoped)
    }

    @Test
    fun editing_holding_preserves_fx_cost_basis_and_reconciles_multilot_history() {
        val existingSingle = com.example.data.local.TransactionEntity(
            id = 1L,
            holdingId = 10L,
            symbol = "AAPL",
            assetName = "Apple",
            assetClass = "STOCK",
            type = "BUY",
            quantity = 10.0,
            unitType = "SHARES",
            unitPriceNative = 100.0,
            totalAmountNative = 1_000.0,
            nativeCurrency = "USD",
            counterCurrency = "IDR",
            counterAmount = 16_000_000.0,
            timestampMillis = 1_000_000L
        )

        // Preserves original IDR FX cost basis even when edited while viewing in SGD (no custom FX entered)
        val (keptCur, keptAmt) = PortfolioRepository.resolveEditedSingleBuyCounter(
            single = existingSingle,
            updatedTotalAmt = 1_500.0,
            updatedNativeCurrency = "USD",
            displayCode = "SGD",
            validCustomFx = null,
            clearCustomFx = false
        )
        assertEquals("IDR", keptCur)
        assertEquals(24_000_000.0, keptAmt!!, 0.01)

        // Clears when user explicitly selected Auto
        val (clearedCur, clearedAmt) = PortfolioRepository.resolveEditedSingleBuyCounter(
            single = existingSingle,
            updatedTotalAmt = 1_000.0,
            updatedNativeCurrency = "USD",
            displayCode = "IDR",
            validCustomFx = null,
            clearCustomFx = true
        )
        assertNull(clearedCur)
        assertNull(clearedAmt)

        // Multi-lot cost & buy date edit reconciles underlying BUY transactions proportionally
        val lot1 = existingSingle.copy(id = 1L, quantity = 10.0, unitPriceNative = 100.0, totalAmountNative = 1_000.0, counterAmount = 15_000_000.0, timestampMillis = 1_000_000L)
        val lot2 = existingSingle.copy(id = 2L, quantity = 10.0, unitPriceNative = 200.0, totalAmountNative = 2_000.0, counterAmount = 32_000_000.0, timestampMillis = 2_000_000L)
        val updatedHolding = com.example.domain.model.Holding(
            id = 10L,
            symbol = "AAPL",
            name = "Apple Inc.",
            assetClass = com.example.domain.model.AssetClass.STOCK,
            quantity = 20.0,
            unitType = UnitType.SHARES,
            averageCostPerUnit = 180.0, // +20% over original 150.0 avg
            nativeCurrency = "USD",
            buyDateMillis = 500_000L,
            updatedAt = 3_000_000L
        )
        val reconciled = PortfolioRepository.reconcileMultiLotTransactionsForEdit(
            existingTxs = listOf(lot1, lot2),
            updatedHolding = updatedHolding,
            previousBuyDateMillis = 1_000_000L,
            isCash = false
        )
        assertEquals(2, reconciled.size)
        val replayed = PortfolioRepository.replayHoldingFromTransactions(reconciled, isCash = false)
        assertEquals(180.0, replayed.averageCostPerUnit!!, 0.01)
        assertEquals(500_000L, replayed.buyDateMillis)
        assertEquals(18_000_000.0, reconciled[0].counterAmount!!, 0.01)
        assertEquals(38_400_000.0, reconciled[1].counterAmount!!, 0.01)
    }

    @Test
    fun selling_foreign_asset_into_foreign_cash_carries_fx_basis_and_keeps_pnl_curve_continuous() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        val vtHolding = com.example.data.local.HoldingEntity(
            id = 1L,
            symbol = "VT",
            name = "Vanguard Total World Stock ETF",
            assetClass = com.example.domain.model.AssetClass.ETF.name,
            quantity = 5.0,
            unitType = UnitType.SHARES.name,
            averageCostPerUnit = 100.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Broker",
            buyDateMillis = b0 * 1000L,
            updatedAt = nowMs
        )
        val cashUsdHolding = com.example.data.local.HoldingEntity(
            id = 2L,
            symbol = "CASH-USD",
            name = "US Dollar Cash",
            assetClass = com.example.domain.model.AssetClass.CASH.name,
            quantity = 750.0,
            unitType = UnitType.CURRENCY_UNIT.name,
            averageCostPerUnit = 1.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Sale Proceeds",
            buyDateMillis = b1 * 1000L,
            updatedAt = nowMs
        )
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 101L,
                holdingId = 1L,
                symbol = "VT",
                assetName = "Vanguard Total World Stock ETF",
                assetClass = com.example.domain.model.AssetClass.ETF.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 102L,
                holdingId = 1L,
                symbol = "VT",
                assetName = "Vanguard Total World Stock ETF",
                assetClass = com.example.domain.model.AssetClass.ETF.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 5.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 150.0,
                totalAmountNative = 750.0,
                nativeCurrency = "USD",
                realizedPnlNative = 250.0,
                depositedToCash = true,
                timestampMillis = b1 * 1000L
            )
        )
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 16_000.0),
                com.example.domain.model.HistoricalPoint(b2, 16_500.0)
            )
        )
        val fxRates = mapOf("USD" to 1.0, "IDR" to 16_500.0)

        // 1. History summary: selling VT into USD Cash triggers ZERO realized FX gain, carries Rp11.5M basis
        val history = PortfolioRepository.computeHistorySummary(
            entities = txs,
            fxRates = fxRates,
            historicalFxRatesPerUsd = historicalFx,
            displayCode = "IDR"
        )
        assertEquals(0.0, history.totalRealizedFxPnlDisplay, 0.01)
        assertEquals(4_000_000.0, history.totalRealizedAssetPnlDisplay, 0.01)
        assertEquals(4_000_000.0, history.totalRealizedPnlDisplay, 0.01)
        assertEquals(11_500_000.0, history.settledCashCostByTxId[102L]!!, 0.01)

        // 2. Movement timeline: P&L curve stays level at +Rp9,000,000 across the partial sell on b1 (no drop)
        //    and reflects Rp0 realized FX at both b1 and b2
        val movement = PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs.map { it.toDomain() },
            currentHoldings = listOf(vtHolding.toDomain(), cashUsdHolding.toDomain()),
            historicalPricesBySymbol = mapOf(
                "VT" to listOf(
                    com.example.domain.model.HistoricalPoint(b0, 100.0),
                    com.example.domain.model.HistoricalPoint(b1, 150.0),
                    com.example.domain.model.HistoricalPoint(b2, 150.0)
                )
            ),
            cachedQuotePriceBySymbol = mapOf("VT" to 150.0),
            effectiveCurrencyBySymbol = mapOf("VT" to "USD", "CASH-USD" to "USD"),
            fxRates = fxRates,
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.COST,
            historicalFxRatesPerUsd = historicalFx,
            includeRealizedPnl = true
        )
        // b0: 0
        assertEquals(0.0, movement.pnlTimeline[0].totalReturnDisplay, 0.01)
        // b1: 5 VT unrealized (Rp5M) + 5 VT realized asset (Rp4M) -> total stays Rp9M with 0 realized FX
        assertEquals(9_000_000.0, movement.pnlTimeline[1].totalReturnDisplay, 0.01)
        assertEquals(4_000_000.0, movement.pnlTimeline[1].realizedDisplay, 0.01)
        assertEquals(0.0, movement.pnlTimeline[1].realizedFxPnlDisplay, 0.01)
        assertEquals(8_125_000.0, movement.pnlTimeline[1].assetPnlDisplay, 0.01)
        assertEquals(875_000.0, movement.pnlTimeline[1].fxPnlDisplay, 0.01)
        // b2: total value $1,500 * 16,500 = Rp24,750,000 vs Rp15,000,000 initial = +Rp9,750,000 (+65.0% Cost)
        assertEquals(9_750_000.0, movement.latestTotalReturnDisplay, 0.01)
        assertEquals(8_125_000.0, movement.latestAssetPnlDisplay, 0.01)
        assertEquals(1_625_000.0, movement.latestFxPnlDisplay, 0.01)
        assertEquals(65.0, movement.latestReturnPercent, 0.05)

        // 3. Withdrawing CASH-USD back to IDR later DOES realize the carried FX gain (+Rp875,000)
        val withCashWithdrawal = txs + com.example.data.local.TransactionEntity(
            id = 103L,
            holdingId = 2L,
            symbol = "CASH-USD",
            assetName = "US Dollar Cash",
            assetClass = com.example.domain.model.AssetClass.CASH.name,
            type = com.example.domain.model.TransactionType.SELL.name,
            quantity = 750.0,
            unitType = UnitType.CURRENCY_UNIT.name,
            unitPriceNative = 1.0,
            totalAmountNative = 750.0,
            nativeCurrency = "USD",
            depositedToCash = false,
            timestampMillis = b2 * 1000L
        )
        val afterIdrExit = PortfolioRepository.computeHistorySummary(
            entities = withCashWithdrawal,
            fxRates = fxRates,
            historicalFxRatesPerUsd = historicalFx,
            displayCode = "IDR"
        )
        assertEquals(875_000.0, afterIdrExit.totalRealizedFxPnlDisplay, 0.01)
        assertEquals(4_000_000.0, afterIdrExit.totalRealizedAssetPnlDisplay, 0.01)
    }

    @Test
    fun cash_to_cash_conversion_between_currencies_tracks_basis_and_realized_fx() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        // User held $1,000 USD Cash bought at Rp 15,000/USD = Rp 15,000,000 basis.
        // At b1 (1 USD = Rp 16,000, 1 EUR = Rp 17,600 => 1 USD = 16000/17600 EUR),
        // user converts $500 USD -> €454.5454545 EUR (with linkGroupId linking SELL CASH-USD and BUY CASH-EUR).
        val toEurAmount = 500.0 * (16_000.0 / 17_600.0)
        val remainingUsd = com.example.data.local.HoldingEntity(
            id = 1L,
            symbol = "CASH-USD",
            name = "US Dollar Cash",
            assetClass = com.example.domain.model.AssetClass.CASH.name,
            quantity = 500.0,
            unitType = UnitType.CURRENCY_UNIT.name,
            averageCostPerUnit = null,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Primary Account",
            buyDateMillis = b0 * 1000L,
            updatedAt = nowMs
        )
        val eurCash = com.example.data.local.HoldingEntity(
            id = 2L,
            symbol = "CASH-EUR",
            name = "Euro Cash",
            assetClass = com.example.domain.model.AssetClass.CASH.name,
            quantity = toEurAmount,
            unitType = UnitType.CURRENCY_UNIT.name,
            averageCostPerUnit = null,
            nativeCurrency = "EUR",
            manualPriceOverride = null,
            accountLabel = "Primary Account",
            buyDateMillis = b1 * 1000L,
            updatedAt = nowMs
        )
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L,
                holdingId = 1L,
                symbol = "CASH-USD",
                assetName = "Cash (USD)",
                assetClass = com.example.domain.model.AssetClass.CASH.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 1_000.0,
                unitType = UnitType.CURRENCY_UNIT.name,
                unitPriceNative = 1.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L,
                holdingId = 1L,
                symbol = "CASH-USD",
                assetName = "Cash (USD)",
                assetClass = com.example.domain.model.AssetClass.CASH.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 500.0,
                unitType = UnitType.CURRENCY_UNIT.name,
                unitPriceNative = 1.0,
                totalAmountNative = 500.0,
                nativeCurrency = "USD",
                counterCurrency = "EUR",
                counterAmount = toEurAmount,
                timestampMillis = b1 * 1000L,
                note = "Converted 500.0 USD -> ${String.format(java.util.Locale.US, "%.2f", toEurAmount)} EUR",
                linkGroupId = "conv-1"
            ),
            com.example.data.local.TransactionEntity(
                id = 3L,
                holdingId = 2L,
                symbol = "CASH-EUR",
                assetName = "Cash (EUR)",
                assetClass = com.example.domain.model.AssetClass.CASH.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = toEurAmount,
                unitType = UnitType.CURRENCY_UNIT.name,
                unitPriceNative = 1.0,
                totalAmountNative = toEurAmount,
                nativeCurrency = "EUR",
                counterCurrency = "USD",
                counterAmount = 500.0,
                timestampMillis = b1 * 1000L,
                note = "Converted from 500.0 USD @ 1 USD = 0.9091 EUR",
                linkGroupId = "conv-1"
            )
        )
        // Live rates at b2: 1 USD = 16,500 IDR, 1 EUR = 18,150 IDR (so EUR/USD stays 1.10 -> 1 USD = 16,500/18,150 EUR)
        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 16_000.0),
                com.example.domain.model.HistoricalPoint(b2, 16_500.0)
            ),
            "EUR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0 / 16_500.0),
                com.example.domain.model.HistoricalPoint(b1, 16_000.0 / 17_600.0),
                com.example.domain.model.HistoricalPoint(b2, 16_500.0 / 18_150.0)
            )
        )
        val fxEntities = listOf(
            com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs),
            com.example.data.local.FxRateEntity("IDR", 16_500.0, "Frankfurter", nowMs),
            com.example.data.local.FxRateEntity("EUR", 16_500.0 / 18_150.0, "Frankfurter", nowMs)
        )

        // Linked transaction deletion resolves both legs
        val linked = PortfolioRepository.resolveLinkedTransactionsToDelete(txs[1], txs)
        assertEquals(listOf(2L, 3L), linked.map { it.id }.sorted())

        // History summary realizes $500 * (16,000 - 15,000) = +Rp 500,000 FX P&L on the converted USD leg
        val fxRates = mapOf("USD" to 1.0, "IDR" to 16_500.0, "EUR" to 16_500.0 / 18_150.0)
        val history = PortfolioRepository.computeHistorySummary(
            entities = txs,
            fxRates = fxRates,
            historicalFxRatesPerUsd = historicalFx,
            displayCode = "IDR"
        )
        assertEquals(500_000.0, history.totalRealizedFxPnlDisplay, 0.01)
        assertEquals(500_000.0, history.totalRealizedPnlDisplay, 0.01)

        // Dashboard shows:
        // CASH-USD: $500 * 16,500 = Rp 8,250,000 vs Rp 7,500,000 basis => +Rp 750,000 FX P&L
        // CASH-EUR: €454.545 * 18,150 = Rp 8,250,000 vs Rp 8,000,000 basis ($500 @ 16,000) => +Rp 250,000 FX P&L
        val dash = PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(remainingUsd, eurCash),
            quoteEntities = emptyList(),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(displayCurrency = com.example.domain.model.SupportedCurrency.IDR),
            nowMillis = nowMs,
            historicalFxRatesPerUsdOverride = historicalFx
        )
        val usdCard = dash.valuedHoldings.first { it.holding.symbol == "CASH-USD" }
        val eurCard = dash.valuedHoldings.first { it.holding.symbol == "CASH-EUR" }
        assertEquals(750_000.0, usdCard.unrealizedFxGainDisplay!!, 0.01)
        assertEquals(250_000.0, eurCard.unrealizedFxGainDisplay!!, 0.01)
        assertEquals(1_000_000.0, dash.totalUnrealizedGainDisplay!!, 0.01)
    }

    @Test
    fun overview_hero_pnl_toggle_includes_realized_without_double_counting_settled_cash() {
        val movementEmpty = com.example.domain.model.PortfolioMovementData(isLoading = false)
        val baseDashboard = com.example.domain.model.PortfolioDashboardData(
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            isBalanceHidden = false,
            refreshInterval = com.example.domain.model.RefreshInterval.FIFTEEN_MINUTES,
            themeMode = com.example.domain.model.ThemeMode.SYSTEM,
            useCompactNumbers = false,
            showPnlOnCards = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.COST,
            includeRealizedPnlInOverview = false,
            totalValueDisplay = 16_500_000.0,
            dayChangeDisplay = 0.0,
            dayChangePercent = 0.0,
            totalUnrealizedGainDisplay = 1_500_000.0,
            totalUnrealizedGainPercent = 10.0,
            totalUnrealizedAssetGainDisplay = 1_200_000.0,
            totalUnrealizedFxGainDisplay = 300_000.0,
            totalUnrealizedAssetGainPercent = 8.0,
            totalUnrealizedFxGainPercent = 2.0,
            totalOpenCostBasisDisplay = 15_000_000.0,
            totalRealizedGainDisplay = 500_000.0,
            totalRealizedAssetGainDisplay = 400_000.0,
            totalRealizedFxGainDisplay = 100_000.0,
            totalRealizedCostBasisDisplay = 10_000_000.0,
            settledForeignCashCostDisplay = 5_000_000.0,
            hasForeignRealized = true,
            valuedHoldings = emptyList(),
            allocationSlices = emptyList(),
            fxRatesList = emptyList(),
            usdToDisplayRate = 16_000.0,
            trendValuesDisplay = emptyList(),
            lastSyncEpoch = null,
            fxSourceLabel = "Frankfurter",
            hasStaleQuotes = false
        )

        // Default (false): strictly unrealized
        val unrealOnly = com.example.ui.screens.resolveOverviewHeroPnl(baseDashboard, movementEmpty)!!
        assertEquals(false, unrealOnly.includesRealized)
        assertEquals(1_500_000.0, unrealOnly.totalGainDisplay, 0.01)
        assertEquals(1_500_000.0, unrealOnly.unrealizedGainDisplay, 0.01)
        assertNull(unrealOnly.realizedGainDisplay)
        assertEquals(false, unrealOnly.hasStatusBreakdown)
        assertEquals(true, unrealOnly.hasSourceBreakdown)
        assertEquals(true, unrealOnly.hasAnyBreakdown)
        assertEquals(10.0, unrealOnly.headlineGainPercent!!, 0.01)
        assertEquals(1_200_000.0, unrealOnly.assetGainDisplay!!, 0.01)
        assertEquals(300_000.0, unrealOnly.fxGainDisplay!!, 0.01)

        // Enabled (true): combines unrealized + realized, denom = 15M + 10M - 5M = 20M
        val combined = com.example.ui.screens.resolveOverviewHeroPnl(
            baseDashboard.copy(includeRealizedPnlInOverview = true),
            movementEmpty
        )!!
        assertEquals(true, combined.includesRealized)
        assertEquals(2_000_000.0, combined.totalGainDisplay, 0.01)
        assertEquals(1_500_000.0, combined.unrealizedGainDisplay, 0.01)
        assertEquals(500_000.0, combined.realizedGainDisplay!!, 0.01)
        assertEquals(true, combined.hasStatusBreakdown)
        assertEquals(true, combined.hasSourceBreakdown)
        assertEquals(true, combined.hasAnyBreakdown)
        assertEquals(10.0, combined.headlineGainPercent!!, 0.01)
        assertEquals(1_600_000.0, combined.assetGainDisplay!!, 0.01)
        assertEquals(400_000.0, combined.fxGainDisplay!!, 0.01)
        assertEquals(8.0, combined.assetGainPercent!!, 0.01)
        assertEquals(2.0, combined.fxGainPercent!!, 0.01)

        // Display-currency-only & unrealized-only: no breakdown rows, non-expandable pill
        val domesticUnrealOnly = com.example.ui.screens.resolveOverviewHeroPnl(
            baseDashboard.copy(
                includeRealizedPnlInOverview = false,
                totalUnrealizedAssetGainDisplay = null,
                totalUnrealizedFxGainDisplay = null,
                totalUnrealizedAssetGainPercent = null,
                totalUnrealizedFxGainPercent = null,
                totalRealizedGainDisplay = 0.0,
                hasForeignRealized = false
            ),
            movementEmpty
        )!!
        assertEquals(false, domesticUnrealOnly.hasStatusBreakdown)
        assertEquals(false, domesticUnrealOnly.hasSourceBreakdown)
        assertEquals(false, domesticUnrealOnly.hasAnyBreakdown)

        // Full exit (no open unrealized position, only realized P&L)
        val fullExitDashboard = baseDashboard.copy(
            includeRealizedPnlInOverview = false,
            totalValueDisplay = 0.0,
            totalUnrealizedGainDisplay = null,
            totalUnrealizedGainPercent = null,
            totalUnrealizedAssetGainDisplay = null,
            totalUnrealizedFxGainDisplay = null,
            totalUnrealizedAssetGainPercent = null,
            totalUnrealizedFxGainPercent = null,
            totalOpenCostBasisDisplay = 0.0,
            totalRealizedGainDisplay = 2_000_000.0,
            totalRealizedAssetGainDisplay = 1_500_000.0,
            totalRealizedFxGainDisplay = 500_000.0,
            totalRealizedCostBasisDisplay = 10_000_000.0,
            settledForeignCashCostDisplay = 0.0,
            hasForeignRealized = true
        )
        assertNull(com.example.ui.screens.resolveOverviewHeroPnl(fullExitDashboard, movementEmpty))
        val fullExitCombined = com.example.ui.screens.resolveOverviewHeroPnl(
            fullExitDashboard.copy(includeRealizedPnlInOverview = true),
            movementEmpty
        )!!
        assertEquals(true, fullExitCombined.includesRealized)
        assertEquals(2_000_000.0, fullExitCombined.totalGainDisplay, 0.01)
        assertEquals(0.0, fullExitCombined.unrealizedGainDisplay, 0.01)
        assertEquals(2_000_000.0, fullExitCombined.realizedGainDisplay!!, 0.01)
        assertEquals(true, fullExitCombined.hasStatusBreakdown)
        assertEquals(true, fullExitCombined.hasSourceBreakdown)
        assertEquals(true, fullExitCombined.hasAnyBreakdown)
        assertEquals(20.0, fullExitCombined.headlineGainPercent!!, 0.01)
        assertEquals(15.0, fullExitCombined.assetGainPercent!!, 0.01)
        assertEquals(5.0, fullExitCombined.fxGainPercent!!, 0.01)
    }

    @Test
    fun backup_preferences_preserves_include_realized_pnl_in_overview() {
        val defaultBackup = com.example.data.backup.BackupPreferences()
        assertEquals(false, defaultBackup.includeRealizedPnlInOverview)

        val prefs = com.example.data.local.UserPreferences(includeRealizedPnlInOverview = true)
        val mapped = com.example.data.backup.BackupPreferences.fromUserPreferences(prefs)
        assertEquals(true, mapped.includeRealizedPnlInOverview)
    }

    @Test
    fun twr_cash_funded_foreign_buy_matches_movement_without_phantom_fx_flow() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 16_000.0),
                com.example.domain.model.HistoricalPoint(b2, 16_500.0)
            )
        )
        val fxEntities = listOf(
            com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs),
            com.example.data.local.FxRateEntity("IDR", 16_500.0, "Frankfurter", nowMs)
        )
        val vtHolding = com.example.data.local.HoldingEntity(
            id = 10L,
            symbol = "VT",
            name = "Vanguard Total World ETF",
            assetClass = com.example.domain.model.AssetClass.ETF.name,
            quantity = 10.0,
            unitType = UnitType.SHARES.name,
            averageCostPerUnit = 100.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Broker",
            buyDateMillis = b1 * 1000L,
            updatedAt = nowMs
        )
        val vtQuote = com.example.data.local.CachedQuoteEntity(
            symbol = "VT",
            displayName = "Vanguard Total World ETF",
            priceNative = 110.0,
            previousCloseNative = 110.0,
            dayChangePercent = 0.0,
            currency = "USD",
            marketState = "REGULAR",
            sparklineCsv = "",
            fetchedAt = nowMs
        )
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L,
                holdingId = 1L,
                symbol = "CASH-USD",
                assetName = "US Dollar Cash",
                assetClass = com.example.domain.model.AssetClass.CASH.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 1_000.0,
                unitType = UnitType.CURRENCY_UNIT.name,
                unitPriceNative = 1.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L,
                note = "Cash deposit"
            ),
            com.example.data.local.TransactionEntity(
                id = 2L,
                holdingId = 1L,
                symbol = "CASH-USD",
                assetName = "US Dollar Cash",
                assetClass = com.example.domain.model.AssetClass.CASH.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 1_000.0,
                unitType = UnitType.CURRENCY_UNIT.name,
                unitPriceNative = 1.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b1 * 1000L,
                note = "Moved to buy VT",
                linkGroupId = "buy-vt-1"
            ),
            com.example.data.local.TransactionEntity(
                id = 3L,
                holdingId = 10L,
                symbol = "VT",
                assetName = "Vanguard Total World ETF",
                assetClass = com.example.domain.model.AssetClass.ETF.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                counterCurrency = "IDR",
                counterAmount = 15_000_000.0,
                timestampMillis = b1 * 1000L,
                note = "Buy lot (from CASH-USD)",
                linkGroupId = "buy-vt-1"
            )
        )

        val dashTwr = PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(vtHolding),
            quoteEntities = listOf(vtQuote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
                returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR
            ),
            nowMillis = nowMs,
            historicalFxRatesPerUsdOverride = historicalFx
        )
        val movementTwr = PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs.map { it.toDomain() },
            currentHoldings = listOf(vtHolding.toDomain()),
            historicalPricesBySymbol = mapOf(
                "VT" to listOf(
                    com.example.domain.model.HistoricalPoint(b1, 100.0),
                    com.example.domain.model.HistoricalPoint(b2, 110.0)
                )
            ),
            cachedQuotePriceBySymbol = mapOf("VT" to 110.0),
            effectiveCurrencyBySymbol = mapOf("VT" to "USD", "CASH-USD" to "USD"),
            fxRates = mapOf("USD" to 1.0, "IDR" to 16_500.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.TWR,
            historicalFxRatesPerUsd = historicalFx
        )
        // True TWR = (1,100 * 16,500) / (1,000 * 15,000) - 1 = 21.0%
        assertEquals(21.0, dashTwr.totalUnrealizedGainPercent!!, 0.05)
        assertEquals(21.0, movementTwr.latestReturnPercent, 0.05)
    }

    @Test
    fun mwr_partial_sell_into_foreign_cash_does_not_double_count_proceeds() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        val historicalFx = mapOf(
            "IDR" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 15_000.0),
                com.example.domain.model.HistoricalPoint(b1, 16_000.0),
                com.example.domain.model.HistoricalPoint(b2, 16_500.0)
            )
        )
        val fxEntities = listOf(
            com.example.data.local.FxRateEntity("USD", 1.0, "Frankfurter", nowMs),
            com.example.data.local.FxRateEntity("IDR", 16_500.0, "Frankfurter", nowMs)
        )
        val vtHolding = com.example.data.local.HoldingEntity(
            id = 1L,
            symbol = "VT",
            name = "Vanguard Total World ETF",
            assetClass = com.example.domain.model.AssetClass.ETF.name,
            quantity = 1.0,
            unitType = UnitType.SHARES.name,
            averageCostPerUnit = 500.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Broker",
            buyDateMillis = b0 * 1000L,
            updatedAt = nowMs
        )
        val cashUsdHolding = com.example.data.local.HoldingEntity(
            id = 2L,
            symbol = "CASH-USD",
            name = "US Dollar Cash",
            assetClass = com.example.domain.model.AssetClass.CASH.name,
            quantity = 1_000.0,
            unitType = UnitType.CURRENCY_UNIT.name,
            averageCostPerUnit = null,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Sale Proceeds",
            buyDateMillis = b1 * 1000L,
            updatedAt = nowMs
        )
        val vtQuote = com.example.data.local.CachedQuoteEntity(
            symbol = "VT",
            displayName = "Vanguard Total World ETF",
            priceNative = 1_000.0,
            previousCloseNative = 1_000.0,
            dayChangePercent = 0.0,
            currency = "USD",
            marketState = "REGULAR",
            sparklineCsv = "",
            fetchedAt = nowMs
        )
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L,
                holdingId = 1L,
                symbol = "VT",
                assetName = "Vanguard Total World ETF",
                assetClass = com.example.domain.model.AssetClass.ETF.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 2.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 500.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L,
                holdingId = 1L,
                symbol = "VT",
                assetName = "Vanguard Total World ETF",
                assetClass = com.example.domain.model.AssetClass.ETF.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 1.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 1_000.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                realizedPnlNative = 500.0,
                depositedToCash = true,
                timestampMillis = b1 * 1000L
            )
        )

        val dashMwr = PortfolioRepository.buildDashboardData(
            holdingEntities = listOf(vtHolding, cashUsdHolding),
            quoteEntities = listOf(vtQuote),
            fxEntities = fxEntities,
            transactionEntities = txs,
            prefs = com.example.data.local.UserPreferences(
                displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
                returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR
            ),
            nowMillis = nowMs,
            historicalFxRatesPerUsdOverride = historicalFx
        )
        val movementMwr = PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs.map { it.toDomain() },
            currentHoldings = listOf(vtHolding.toDomain(), cashUsdHolding.toDomain()),
            historicalPricesBySymbol = mapOf(
                "VT" to listOf(
                    com.example.domain.model.HistoricalPoint(b0, 500.0),
                    com.example.domain.model.HistoricalPoint(b1, 1_000.0),
                    com.example.domain.model.HistoricalPoint(b2, 1_000.0)
                )
            ),
            cachedQuotePriceBySymbol = mapOf("VT" to 1_000.0),
            effectiveCurrencyBySymbol = mapOf("VT" to "USD", "CASH-USD" to "USD"),
            fxRates = mapOf("USD" to 1.0, "IDR" to 16_500.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.IDR,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR,
            historicalFxRatesPerUsd = historicalFx
        )
        // Put in 15M IDR; end with 16.5M VT + 16.5M CASH-USD = 33M IDR => +120.0%
        assertEquals(120.0, dashMwr.totalUnrealizedGainPercent!!, 0.05)
        assertEquals(120.0, movementMwr.latestReturnPercent, 0.05)
    }

    @Test
    fun compute_history_summary_matches_legacy_null_holding_id_buy_with_newer_sell() {
        val dayMs = 86_400_000L
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L,
                holdingId = null,
                symbol = "AAPL",
                assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0,
                totalAmountNative = 1_000.0,
                nativeCurrency = "USD",
                timestampMillis = 1_000L * dayMs
            ),
            com.example.data.local.TransactionEntity(
                id = 2L,
                holdingId = 7L,
                symbol = "AAPL",
                assetName = "Apple",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 4.0,
                unitType = UnitType.SHARES.name,
                unitPriceNative = 150.0,
                totalAmountNative = 600.0,
                nativeCurrency = "USD",
                timestampMillis = 1_005L * dayMs
            )
        )
        val summary = PortfolioRepository.computeHistorySummary(
            entities = txs,
            fxRates = mapOf("USD" to 1.0),
            historicalFxRatesPerUsd = emptyMap(),
            displayCode = "USD",
            holdingIdBySymbol = mapOf("AAPL" to 7L)
        )
        assertEquals(200.0, summary.totalRealizedPnlDisplay, 0.01)
        assertEquals(400.0, summary.totalRealizedCostBasisDisplay, 0.01)
    }

    @Test
    fun dual_timeline_credits_deposited_cash_using_price_fallback_when_total_amount_zero() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val nowMs = b1 * 1000L
        val txs = listOf(
            com.example.domain.model.AssetTransaction(
                id = 1L,
                holdingId = 1L,
                symbol = "VT",
                assetName = "VT",
                assetClass = com.example.domain.model.AssetClass.ETF,
                type = com.example.domain.model.TransactionType.BUY,
                quantity = 1.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 100.0,
                totalAmountNative = 0.0,
                nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.domain.model.AssetTransaction(
                id = 2L,
                holdingId = 1L,
                symbol = "VT",
                assetName = "VT",
                assetClass = com.example.domain.model.AssetClass.ETF,
                type = com.example.domain.model.TransactionType.SELL,
                quantity = 1.0,
                unitType = UnitType.SHARES,
                unitPriceNative = 120.0,
                totalAmountNative = 0.0,
                nativeCurrency = "USD",
                depositedToCash = true,
                timestampMillis = b1 * 1000L
            )
        )
        val result = PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs,
            currentHoldings = emptyList(),
            historicalPricesBySymbol = emptyMap(),
            cachedQuotePriceBySymbol = mapOf("VT" to 120.0),
            effectiveCurrencyBySymbol = mapOf("VT" to "USD"),
            fxRates = mapOf("USD" to 1.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true
        )
        assertEquals(120.0, result.totalTimeline.last().value, 0.01)
        assertEquals(20.0, result.latestRealizedPnlDisplay, 0.01)
    }

    @Test
    fun validate_cash_deduction_rejects_exceeding_available_balance() {
        assertNull(
            PortfolioRepository.validateCashDeduction(
                availableCash = 500.0,
                requiredAmount = 500.0,
                currencyCode = "USD"
            )
        )
        assertNull(
            PortfolioRepository.validateCashDeduction(
                availableCash = 500.0,
                requiredAmount = 250.0,
                currencyCode = "USD"
            )
        )
        val noBalanceErr = PortfolioRepository.validateCashDeduction(
            availableCash = 0.0,
            requiredAmount = 100.0,
            currencyCode = "USD"
        )
        assertTrue(noBalanceErr != null && noBalanceErr.contains("No USD cash balance"))

        val insufficientErr = PortfolioRepository.validateCashDeduction(
            availableCash = 500.0,
            requiredAmount = 500.01,
            currencyCode = "USD"
        )
        assertTrue(insufficientErr != null && insufficientErr.contains("Insufficient USD cash balance"))
    }

    @Test
    fun movement_mwr_respects_include_realized_pnl_setting() {
        val daySec = 86_400L
        val b0 = 20_000L * daySec
        val b1 = b0 + daySec
        val b2 = b0 + 2 * daySec
        val nowMs = b2 * 1000L

        // Holding 1 (open): buy 10 @ $100 ($1,000), now $113 -> unrealized +$130 (+13.0%)
        // Holding 2 (closed): buy 10 @ $100 ($1,000), sell 10 @ $78 -> realized -$220
        // Combined since inception: -$90 on $2,000 total cost = -4.5%
        val openHolding = com.example.data.local.HoldingEntity(
            id = 1L,
            symbol = "OPEN",
            name = "Open Co",
            assetClass = com.example.domain.model.AssetClass.STOCK.name,
            quantity = 10.0,
            unitType = UnitType.SHARES.name,
            averageCostPerUnit = 100.0,
            nativeCurrency = "USD",
            manualPriceOverride = null,
            accountLabel = "Broker",
            buyDateMillis = b0 * 1000L,
            updatedAt = nowMs
        )
        val txs = listOf(
            com.example.data.local.TransactionEntity(
                id = 1L, holdingId = 1L, symbol = "OPEN", assetName = "Open Co",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0, totalAmountNative = 1_000.0, nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 2L, holdingId = 2L, symbol = "CLOSED", assetName = "Closed Co",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.BUY.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 100.0, totalAmountNative = 1_000.0, nativeCurrency = "USD",
                timestampMillis = b0 * 1000L
            ),
            com.example.data.local.TransactionEntity(
                id = 3L, holdingId = 2L, symbol = "CLOSED", assetName = "Closed Co",
                assetClass = com.example.domain.model.AssetClass.STOCK.name,
                type = com.example.domain.model.TransactionType.SELL.name,
                quantity = 10.0, unitType = UnitType.SHARES.name,
                unitPriceNative = 78.0, totalAmountNative = 780.0, nativeCurrency = "USD",
                realizedPnlNative = -220.0, timestampMillis = b1 * 1000L
            )
        ).map { it.toDomain() }

        val history = mapOf(
            "OPEN" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 100.0),
                com.example.domain.model.HistoricalPoint(b1, 105.0),
                com.example.domain.model.HistoricalPoint(b2, 113.0)
            ),
            "CLOSED" to listOf(
                com.example.domain.model.HistoricalPoint(b0, 100.0),
                com.example.domain.model.HistoricalPoint(b1, 78.0),
                com.example.domain.model.HistoricalPoint(b2, 78.0)
            )
        )

        val openOnly = PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs,
            currentHoldings = listOf(openHolding.toDomain()),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("OPEN" to 113.0, "CLOSED" to 78.0),
            effectiveCurrencyBySymbol = mapOf("OPEN" to "USD", "CLOSED" to "USD"),
            fxRates = mapOf("USD" to 1.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR,
            includeRealizedPnl = false
        )
        assertEquals(13.0, openOnly.latestReturnPercent, 0.01)

        val openSnap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = openOnly.pnlTimeline,
            totalTimeline = openOnly.totalTimeline,
            totalScrubIndex = null,
            totalRange = null,
            latestTotalReturnDisplay = openOnly.latestTotalReturnDisplay,
            latestUnrealizedPnlDisplay = openOnly.latestUnrealizedPnlDisplay,
            latestRealizedPnlDisplay = openOnly.latestRealizedPnlDisplay,
            latestAssetPnlDisplay = openOnly.latestAssetPnlDisplay,
            latestFxPnlDisplay = openOnly.latestFxPnlDisplay,
            latestReturnPercent = openOnly.latestReturnPercent,
            coversSinceInception = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR,
            includeRealizedPnl = false
        )
        assertEquals(130.0, openSnap.pnlDisplay, 0.01)
        assertEquals(0.0, openSnap.realizedDisplay, 0.01)
        assertEquals(13.0, openSnap.returnPercent, 0.01)

        val withRealized = PortfolioRepository.computeDualMovementTimelines(
            buckets = listOf(b0, b1, b2),
            bucketSeconds = daySec,
            nowMillis = nowMs,
            transactions = txs,
            currentHoldings = listOf(openHolding.toDomain()),
            historicalPricesBySymbol = history,
            cachedQuotePriceBySymbol = mapOf("OPEN" to 113.0, "CLOSED" to 78.0),
            effectiveCurrencyBySymbol = mapOf("OPEN" to "USD", "CLOSED" to "USD"),
            fxRates = mapOf("USD" to 1.0),
            displayCurrency = com.example.domain.model.SupportedCurrency.USD,
            respectBuyDates = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR,
            includeRealizedPnl = true
        )
        assertEquals(-90.0, withRealized.latestTotalReturnDisplay, 0.01)
        assertEquals(-4.5, withRealized.latestReturnPercent, 0.01)

        val realizedSnap = com.example.ui.screens.computePnlDisplaySnapshot(
            pnlTimeline = withRealized.pnlTimeline,
            totalTimeline = withRealized.totalTimeline,
            totalScrubIndex = null,
            totalRange = null,
            latestTotalReturnDisplay = withRealized.latestTotalReturnDisplay,
            latestUnrealizedPnlDisplay = withRealized.latestUnrealizedPnlDisplay,
            latestRealizedPnlDisplay = withRealized.latestRealizedPnlDisplay,
            latestAssetPnlDisplay = withRealized.latestAssetPnlDisplay,
            latestFxPnlDisplay = withRealized.latestFxPnlDisplay,
            latestReturnPercent = withRealized.latestReturnPercent,
            coversSinceInception = true,
            returnCalculationMode = com.example.domain.model.ReturnCalculationMode.MWR,
            includeRealizedPnl = true
        )
        assertEquals(-90.0, realizedSnap.pnlDisplay, 0.01)
        assertEquals(-220.0, realizedSnap.realizedDisplay, 0.01)
        assertEquals(-4.5, realizedSnap.returnPercent, 0.01)
    }
}


