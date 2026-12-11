package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.LaunchedEffect
import com.example.R
import com.example.data.repository.PortfolioRepository
import com.example.domain.model.ChartTimeframe
import com.example.domain.model.HistoricalPoint
import com.example.domain.model.PortfolioDashboardData
import com.example.domain.model.RefreshInterval
import com.example.domain.model.SupportedCurrency
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.example.ui.components.InteractiveTotalMovementChart
import com.example.ui.theme.LocalWealthColors
import com.example.ui.theme.NumericTextStyles
import com.example.util.CurrencyFormatter
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

private val DECIMAL_INPUT_REGEX = Regex("^\\d*\\.?\\d*$")

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun FxRatesScreen(
    dashboard: PortfolioDashboardData,
    isRefreshing: Boolean,
    onSelectDisplayCurrency: (SupportedCurrency) -> Unit,
    onSelectRefreshInterval: (RefreshInterval) -> Unit,
    onRefreshClick: () -> Unit,
    onConvertCurrency: (fromCurrency: String, toCurrency: String, fromAmount: Double, fxRate: Double, conversionDateMillis: Long) -> Unit = { _, _, _, _, _ -> },
    historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>> = emptyMap(),
    modifier: Modifier = Modifier,
    onOpenSettings: () -> Unit = {}
) {
    val wealthColors = LocalWealthColors.current
    var calcAmountText by remember { mutableStateOf("1000") }
    var calcFromCurrency by remember { mutableStateOf(SupportedCurrency.USD) }
    var showFromMenu by remember { mutableStateOf(false) }
    var showConvertSheet by remember { mutableStateOf(false) }

    val ratesPerUsd = remember(dashboard) {
        CurrencyFormatter.buildRatesPerUsdMap(dashboard)
    }
    var chartFromCurrency by remember(dashboard.displayCurrency) {
        mutableStateOf(
            if (dashboard.displayCurrency == SupportedCurrency.USD) SupportedCurrency.EUR else SupportedCurrency.USD
        )
    }
    var chartTimeframe by remember { mutableStateOf(ChartTimeframe.MONTH) }
    var fxChartScrubIndex by remember(dashboard.displayCurrency) { mutableStateOf<Int?>(null) }
    var fxChartRange by remember(dashboard.displayCurrency) { mutableStateOf<IntRange?>(null) }

    val fxChartPoints = remember(
        chartFromCurrency,
        dashboard.displayCurrency,
        chartTimeframe,
        historicalFxRatesPerUsd,
        ratesPerUsd
    ) {
        PortfolioRepository.buildFxCrossRateTimeline(
            fromCurrency = chartFromCurrency.code,
            toCurrency = dashboard.displayCurrency.code,
            timeframe = chartTimeframe,
            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
            liveRatesPerUsd = ratesPerUsd
        )
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefreshClick,
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        item(key = "fx_header", contentType = "header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = "FX & Preferences",
                        style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Source: ${dashboard.fxSourceLabel}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    TextButton(
                        onClick = onRefreshClick,
                        enabled = !isRefreshing,
                        modifier = Modifier.testTag("fx_refresh_button")
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isRefreshing) "Syncing" else "Refresh")
                    }
                    IconButton(
                        onClick = onOpenSettings,
                        modifier = Modifier
                            .testTag("open_settings_button")
                            .minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = stringResource(R.string.cd_settings),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Preferred Display Currency
        item(key = "fx_display_currency", contentType = "settings_card") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Preferred Display Currency",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "All stocks, ETFs, cash, and commodities auto-convert into this currency.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        SupportedCurrency.entries.forEach { currency ->
                            val selected = dashboard.displayCurrency == currency
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectDisplayCurrency(currency) },
                                label = { Text("${currency.code} (${currency.symbol.trim()})") },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                modifier = Modifier.testTag("base_currency_${currency.code}")
                            )
                        }
                    }
                }
            }
        }

        // Interactive Daily Interpolated FX Trend Chart
        item(key = "fx_rate_trend_chart_card", contentType = "chart_card") {
            val pairChoices = remember(dashboard.displayCurrency) {
                SupportedCurrency.entries.filter { it != dashboard.displayCurrency }
            }
            val rangeStartPt = fxChartRange?.let { fxChartPoints.getOrNull(it.first) }
            val rangeEndPt = fxChartRange?.let { fxChartPoints.getOrNull(it.last) }
            val isRanging = rangeStartPt != null && rangeEndPt != null
            val activePoint = if (isRanging) {
                rangeEndPt
            } else {
                fxChartScrubIndex?.let { idx -> fxChartPoints.getOrNull(idx) } ?: fxChartPoints.lastOrNull()
            }
            val baseComparePoint = rangeStartPt ?: fxChartPoints.firstOrNull()
            val activeRate = activePoint?.value ?: CurrencyFormatter.convert(
                amount = 1.0,
                fromCurrency = chartFromCurrency.code,
                toCurrency = dashboard.displayCurrency.code,
                ratesPerUsd = ratesPerUsd
            )
            val baseCompareRate = baseComparePoint?.value ?: activeRate
            val rateChangePct = if (baseCompareRate > 0.0) {
                ((activeRate - baseCompareRate) / baseCompareRate) * 100.0
            } else {
                0.0
            }
            val isSteady1D = chartTimeframe == ChartTimeframe.ONE_DAY
            val isPositive = rateChangePct >= -0.0001
            val chartColor = when {
                isSteady1D -> MaterialTheme.colorScheme.primary
                isPositive -> wealthColors.gain
                else -> wealthColors.loss
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .testTag("fx_chart_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Top
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "FX RATE TREND · ${chartFromCurrency.code} → ${dashboard.displayCurrency.code}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "1 ${chartFromCurrency.code} = ${formatFxChartRate(activeRate)} ${dashboard.displayCurrency.code}",
                                style = NumericTextStyles.cardAmount.copy(
                                    fontSize = MaterialTheme.typography.titleLarge.fontSize,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                softWrap = false
                            )
                            val subText = when {
                                isRanging && rangeStartPt != null && rangeEndPt != null -> {
                                    val fromLabel = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = rangeStartPt.timestampSec,
                                        timeframe = chartTimeframe,
                                        timezoneId = null,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    val toLabel = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = rangeEndPt.timestampSec,
                                        timeframe = chartTimeframe,
                                        timezoneId = null,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    "$fromLabel → $toLabel · from ${formatFxChartRate(rangeStartPt.value)}"
                                }
                                fxChartScrubIndex != null && activePoint != null -> {
                                    val scrubDate = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = activePoint.timestampSec,
                                        timeframe = chartTimeframe,
                                        timezoneId = null,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    "On $scrubDate · Daily ECB interpolated"
                                }
                                isSteady1D -> "Daily ECB reference · 1D steady at latest rate"
                                else -> "Daily FX change interpolated · Drag to inspect"
                            }
                            Text(
                                text = subText,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isRanging) chartColor else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = when {
                                isSteady1D -> MaterialTheme.colorScheme.primaryContainer
                                isPositive -> wealthColors.gainContainer
                                else -> wealthColors.lossContainer
                            }
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalAlignment = Alignment.End
                            ) {
                                val badgeTextColor = when {
                                    isSteady1D -> MaterialTheme.colorScheme.onPrimaryContainer
                                    isPositive -> wealthColors.gain
                                    else -> wealthColors.loss
                                }
                                Text(
                                    text = CurrencyFormatter.formatPercent(rateChangePct),
                                    style = NumericTextStyles.badge,
                                    color = badgeTextColor,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text(
                                    text = when {
                                        isRanging -> "Range"
                                        isSteady1D -> "1D Steady"
                                        else -> "${chartTimeframe.label} Delta"
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = badgeTextColor,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(pairChoices, key = { it.code }) { cur ->
                            val selected = chartFromCurrency == cur
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    chartFromCurrency = cur
                                    fxChartScrubIndex = null
                                    fxChartRange = null
                                },
                                label = { Text("${cur.code}/${dashboard.displayCurrency.code}") },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                modifier = Modifier.testTag("fx_chart_pair_${cur.code}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(ChartTimeframe.entries, key = { it.name }) { tf ->
                            val selected = chartTimeframe == tf
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    chartTimeframe = tf
                                    fxChartScrubIndex = null
                                    fxChartRange = null
                                },
                                label = { Text(tf.label) },
                                leadingIcon = if (selected) {
                                    { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) }
                                } else null,
                                modifier = Modifier.testTag("fx_chart_tf_${tf.label}")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    InteractiveTotalMovementChart(
                        points = fxChartPoints,
                        lineColor = chartColor,
                        scrubIndex = fxChartScrubIndex,
                        onScrubIndexChange = { fxChartScrubIndex = it },
                        rangeSelection = fxChartRange,
                        onRangeSelectionChange = { fxChartRange = it },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                            .testTag("fx_rate_trend_chart")
                    )

                    if (fxChartPoints.size >= 2) {
                        Spacer(modifier = Modifier.height(8.dp))
                        val firstLabel = CurrencyFormatter.formatChartAxisDate(
                            timestampSec = fxChartPoints.first().timestampSec,
                            timeframe = chartTimeframe,
                            timezoneId = null,
                            timezoneMode = dashboard.chartTimezoneMode
                        )
                        val lastLabel = CurrencyFormatter.formatChartAxisDate(
                            timestampSec = fxChartPoints.last().timestampSec,
                            timeframe = chartTimeframe,
                            timezoneId = null,
                            timezoneMode = dashboard.chartTimezoneMode
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = firstLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = if (isSteady1D) "Daily rate" else "Frankfurter (ECB)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = lastLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Inline Live Currency Converter
        item(key = "fx_calculator", contentType = "calculator_card") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Quick FX Calculator",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = calcAmountText,
                            onValueChange = { input ->
                                if (input.isEmpty() || input.matches(DECIMAL_INPUT_REGEX)) {
                                    calcAmountText = input
                                }
                            },
                            label = { Text("Amount") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("fx_calc_input")
                        )

                        Column {
                            OutlinedButton(
                                onClick = { showFromMenu = true },
                                modifier = Modifier.testTag("fx_calc_from_button")
                            ) {
                                Text(calcFromCurrency.code)
                            }
                            DropdownMenu(
                                expanded = showFromMenu,
                                onDismissRequest = { showFromMenu = false }
                            ) {
                                SupportedCurrency.entries.forEach { cur ->
                                    DropdownMenuItem(
                                        text = { Text("${cur.code} · ${cur.displayName}") },
                                        onClick = {
                                            calcFromCurrency = cur
                                            showFromMenu = false
                                        }
                                    )
                                }
                            }
                        }

                        IconButton(
                            onClick = {
                                val previousBase = dashboard.displayCurrency
                                onSelectDisplayCurrency(calcFromCurrency)
                                calcFromCurrency = previousBase
                            }
                        ) {
                            Icon(Icons.Filled.SwapHoriz, contentDescription = "Swap currencies")
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    val amountVal = calcAmountText.toDoubleOrNull() ?: 0.0
                    val converted = CurrencyFormatter.convert(
                        amount = amountVal,
                        fromCurrency = calcFromCurrency.code,
                        toCurrency = dashboard.displayCurrency.code,
                        ratesPerUsd = ratesPerUsd
                    )

                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Converted (${dashboard.displayCurrency.code})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = CurrencyFormatter.formatAmount(converted, dashboard.displayCurrency.code),
                                style = NumericTextStyles.cardAmount,
                                fontWeight = FontWeight.Bold,
                                color = wealthColors.goldAccent
                            )
                        }
                    }
                }
            }
        }

        // Convert Cash Balances Card
        item(key = "fx_convert_cash", contentType = "convert_card") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Convert Cash Balances",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Convert IDR cash into USD cash (or any currency pair) to buy US assets directly from your USD cash balance.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    Button(
                        onClick = { showConvertSheet = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("open_currency_convert_button"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Convert Currency (IDR ⇄ USD)")
                    }
                }
            }
        }

        // Auto-Refresh Interval
        item(key = "fx_refresh_interval", contentType = "settings_card") {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text(
                        text = "Live Quote Auto-Refresh",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        RefreshInterval.entries.forEach { interval ->
                            val selected = dashboard.refreshInterval == interval
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectRefreshInterval(interval) },
                                label = { Text(interval.label) },
                                modifier = Modifier.testTag("refresh_interval_${interval.minutes}")
                            )
                        }
                    }
                }
            }
        }

        // Live FX Rate Table
        item(key = "fx_rates_header", contentType = "section_header") {
            Text(
                text = "Live Rates -> ${dashboard.displayCurrency.code}",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
            )
        }

        items(
            items = dashboard.fxRatesList,
            key = { it.currencyCode },
            contentType = { "fx_rate_row" }
        ) { fx ->
            val formattedRate = remember(fx.rateInBaseCurrency, dashboard.displayCurrency.code) {
                CurrencyFormatter.formatAmount(fx.rateInBaseCurrency, dashboard.displayCurrency.code)
            }
            val relativeTime = remember(fx.fetchedAt) {
                CurrencyFormatter.formatRelativeTime(fx.fetchedAt)
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "1 ${fx.currencyCode}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${fx.currencyName} · ${fx.source}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = formattedRate,
                            style = NumericTextStyles.cardAmount,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = relativeTime,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        item(key = "fx_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(72.dp)) }
    }
    }

    if (showConvertSheet) {
        ConvertCurrencySheet(
            ratesPerUsd = ratesPerUsd,
            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
            onConfirmConvert = { from, to, amt, rate, date ->
                onConvertCurrency(from, to, amt, rate, date)
                showConvertSheet = false
            },
            onDismiss = { showConvertSheet = false }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConvertCurrencySheet(
    ratesPerUsd: Map<String, Double>,
    historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
    onConfirmConvert: (fromCurrency: String, toCurrency: String, fromAmount: Double, fxRate: Double, conversionDateMillis: Long) -> Unit,
    onDismiss: () -> Unit
) {
    var fromCurrency by remember { mutableStateOf(SupportedCurrency.IDR) }
    var toCurrency by remember { mutableStateOf(SupportedCurrency.USD) }
    var showFromMenu by remember { mutableStateOf(false) }
    var showToMenu by remember { mutableStateOf(false) }
    var fromAmountText by remember { mutableStateOf("15800000") }
    var conversionDateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }

    val dateRatesPerUsd = remember(conversionDateMillis, ratesPerUsd, historicalFxRatesPerUsd) {
        PortfolioRepository.lookupRatesPerUsdAtTimestamp(
            timestampSec = conversionDateMillis / 1000L,
            historicalFxRatesPerUsd = historicalFxRatesPerUsd,
            liveRatesPerUsd = ratesPerUsd
        )
    }

    val quotePair = remember(fromCurrency, toCurrency, dateRatesPerUsd) {
        CurrencyFormatter.resolveStrongerFxQuote(
            currencyA = fromCurrency.code,
            currencyB = toCurrency.code,
            ratesPerUsd = dateRatesPerUsd
        )
    }

    var hasUserEditedRate by remember(fromCurrency, toCurrency) { mutableStateOf(false) }
    var strongerRateText by remember(fromCurrency, toCurrency) {
        mutableStateOf(CurrencyFormatter.formatStrongerRateInput(quotePair.defaultRate))
    }
    LaunchedEffect(quotePair.defaultRate, fromCurrency, toCurrency, conversionDateMillis) {
        if (!hasUserEditedRate) {
            strongerRateText = CurrencyFormatter.formatStrongerRateInput(quotePair.defaultRate)
        }
    }

    val fromAmount = fromAmountText.toDoubleOrNull() ?: 0.0
    val enteredStrongerRate = strongerRateText.toDoubleOrNull()?.takeIf { it > 0.0 } ?: quotePair.defaultRate
    val directionalFxRate = quotePair.toDirectionalRate(
        fromCurrency = fromCurrency.code,
        toCurrency = toCurrency.code,
        enteredRate = enteredStrongerRate
    )
    val toAmount = fromAmount * directionalFxRate
    val wealthColors = LocalWealthColors.current

    BackHandler(onBack = onDismiss)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = "Convert Cash Currency",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // From Currency
                Column(modifier = Modifier.weight(1f)) {
                    Text("FROM CURRENCY", style = MaterialTheme.typography.labelSmall)
                    OutlinedButton(
                        onClick = { showFromMenu = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(fromCurrency.code)
                    }
                    DropdownMenu(expanded = showFromMenu, onDismissRequest = { showFromMenu = false }) {
                        SupportedCurrency.entries.forEach { cur ->
                            DropdownMenuItem(
                                text = { Text("${cur.code} - ${cur.displayName}") },
                                onClick = {
                                    fromCurrency = cur
                                    showFromMenu = false
                                }
                            )
                        }
                    }
                }

                IconButton(
                    onClick = {
                        val tmp = fromCurrency
                        fromCurrency = toCurrency
                        toCurrency = tmp
                    }
                ) {
                    Icon(Icons.Filled.SwapHoriz, contentDescription = "Swap")
                }

                // To Currency
                Column(modifier = Modifier.weight(1f)) {
                    Text("TO CURRENCY", style = MaterialTheme.typography.labelSmall)
                    OutlinedButton(
                        onClick = { showToMenu = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(toCurrency.code)
                    }
                    DropdownMenu(expanded = showToMenu, onDismissRequest = { showToMenu = false }) {
                        SupportedCurrency.entries.forEach { cur ->
                            DropdownMenuItem(
                                text = { Text("${cur.code} - ${cur.displayName}") },
                                onClick = {
                                    toCurrency = cur
                                    showToMenu = false
                                }
                            )
                        }
                    }
                }
            }

            OutlinedTextField(
                value = fromAmountText,
                onValueChange = { if (it.isEmpty() || it.matches(DECIMAL_INPUT_REGEX)) fromAmountText = it },
                label = { Text("Amount in ${fromCurrency.code}") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = strongerRateText,
                onValueChange = {
                    if (it.isEmpty() || it.matches(DECIMAL_INPUT_REGEX)) {
                        strongerRateText = it
                        hasUserEditedRate = true
                    }
                },
                label = { Text("Rate (1 ${quotePair.baseCurrency} = ? ${quotePair.quoteCurrency})") },
                trailingIcon = if (hasUserEditedRate) {
                    {
                        TextButton(
                            onClick = {
                                hasUserEditedRate = false
                                strongerRateText = CurrencyFormatter.formatStrongerRateInput(quotePair.defaultRate)
                            }
                        ) {
                            Text("Auto")
                        }
                    }
                } else null,
                supportingText = if (fromCurrency != toCurrency) {
                    {
                        val srcLabel = "Frankfurter (ECB)"
                        Text(
                            if (hasUserEditedRate) {
                                "Custom · $srcLabel ref: 1 ${quotePair.baseCurrency} = ${CurrencyFormatter.formatStrongerRateInput(quotePair.defaultRate)} ${quotePair.quoteCurrency}"
                            } else {
                                "Auto ($srcLabel · ${CurrencyFormatter.formatDate(conversionDateMillis)})"
                            }
                        )
                    }
                } else null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("convert_fx_rate_input")
            )

            // Conversion Date Selector
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDatePicker = true },
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Filled.CalendarToday,
                            contentDescription = "Conversion date",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                        Column {
                            Text(
                                text = "Conversion Date",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = CurrencyFormatter.formatDate(conversionDateMillis),
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.medium,
                color = wealthColors.gainContainer.copy(alpha = 0.5f),
                border = BorderStroke(1.dp, wealthColors.gain.copy(alpha = 0.4f))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Converted Result", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        text = CurrencyFormatter.formatAmount(toAmount, toCurrency.code),
                        style = NumericTextStyles.cardAmount,
                        fontWeight = FontWeight.Bold,
                        color = wealthColors.gain
                    )
                }
            }

            Button(
                onClick = {
                    if (fromAmount > 0.0 && directionalFxRate > 0.0 && fromCurrency != toCurrency) {
                        onConfirmConvert(
                            fromCurrency.code,
                            toCurrency.code,
                            fromAmount,
                            directionalFxRate,
                            conversionDateMillis
                        )
                    }
                },
                enabled = fromAmount > 0.0 && directionalFxRate > 0.0 && fromCurrency != toCurrency,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("confirm_convert_currency_button"),
                shape = MaterialTheme.shapes.medium
            ) {
                Text("Confirm Cash Conversion")
            }
        }
    }

    if (showDatePicker) {
        val todayEnd = remember { CurrencyFormatter.utcTodayEndMillis() }
        val datePickerState = rememberDatePickerState(
            initialSelectedDateMillis = CurrencyFormatter.localMillisToUtcDatePickerMillis(conversionDateMillis),
            selectableDates = object : SelectableDates {
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    return utcTimeMillis <= todayEnd
                }
            }
        )
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        conversionDateMillis = datePickerState.selectedDateMillis?.let {
                            CurrencyFormatter.utcDatePickerMillisToLocalNoon(it)
                        } ?: conversionDateMillis
                        showDatePicker = false
                    }
                ) {
                    Text("Confirm")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text("Cancel")
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }
}

private fun formatFxChartRate(rate: Double): String {
    if (!rate.isFinite() || rate <= 0.0) return "0"
    val pattern = when {
        rate >= 100.0 -> "#,##0.00"
        rate >= 1.0 -> "#,##0.0000"
        else -> "0.000000"
    }
    return DecimalFormat(pattern, DecimalFormatSymbols(Locale.US)).format(rate)
}
