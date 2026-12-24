package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.ChartTimeframe
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.example.domain.model.HistoricalPoint
import com.example.domain.model.MovementGraphMode
import com.example.domain.model.PnlTimelinePoint
import com.example.domain.model.PortfolioDashboardData
import com.example.domain.model.PortfolioMovementData
import com.example.domain.model.ReturnCalculationMode
import com.example.ui.components.InteractiveTotalMovementChart
import com.example.ui.components.MultiAssetComparisonChart
import com.example.ui.components.comparisonPalette
import com.example.ui.components.computeNormalizedRangePercent
import com.example.ui.components.isBaselineVisibleInChart
import com.example.ui.theme.LocalWealthColors
import com.example.ui.theme.NumericTextStyles
import com.example.util.CurrencyFormatter

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun MovementScreen(
    dashboard: PortfolioDashboardData,
    movement: PortfolioMovementData,
    onSelectTimeframe: (ChartTimeframe) -> Unit,
    onSelectGraphMode: (MovementGraphMode) -> Unit,
    onToggleRespectBuyDates: () -> Unit,
    onToggleIgnoreFxChangesInGraph: () -> Unit = {},
    onRefreshMovement: () -> Unit,
    onAddHoldingClick: () -> Unit,
    onChartGestureActiveChange: (Boolean) -> Unit = {},
    modifier: Modifier = Modifier,
    isRefreshing: Boolean = false,
    onOpenSettings: () -> Unit = {}
) {
    val wealthColors = LocalWealthColors.current
    val palette = comparisonPalette(isSystemInDarkTheme())
    var totalScrubIndex by remember(movement.timeframe, movement.graphMode) { mutableStateOf<Int?>(null) }
    var totalRange by remember(
        movement.timeframe,
        movement.graphMode,
        movement.totalTimeline.size,
        movement.pnlTimeline.size
    ) { mutableStateOf<IntRange?>(null) }
    var multiScrubIndex by remember(movement.timeframe) { mutableStateOf<Int?>(null) }
    var multiRange by remember(movement.timeframe, movement.assetSeries.size) { mutableStateOf<IntRange?>(null) }
    var hiddenSymbols by remember { mutableStateOf<Set<String>>(emptySet()) }

    val seriesColorMap = remember(movement.assetSeries, palette) {
        movement.assetSeries.mapIndexed { index, series ->
            series.symbol to palette[index % palette.size]
        }.toMap()
    }

    val visibleSeries = remember(movement.assetSeries, hiddenSymbols) {
        movement.assetSeries.filterNot { it.symbol in hiddenSymbols }
    }

    val sortedAssetSeries = remember(movement.assetSeries) {
        movement.assetSeries.sortedByDescending { it.periodChangePercent }
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefreshMovement,
        modifier = modifier.fillMaxSize()
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        // Header
        item(key = "movement_header", contentType = "header") {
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
                        text = "Asset Movement",
                        style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Total portfolio & cross-asset performance (${dashboard.displayCurrency.code})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onRefreshMovement,
                        modifier = Modifier
                            .testTag("movement_refresh_button")
                            .minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh movement charts")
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

        if (dashboard.valuedHoldings.isEmpty() && movement.pnlTimeline.isEmpty() && movement.totalTimeline.isEmpty()) {
            item(key = "movement_empty", contentType = "empty_card") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 760.dp),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "No assets to graph yet",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Add stocks, ETFs, cash, or commodities with optional buy dates to compare price movement across your assets and total net worth.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(onClick = onAddHoldingClick) {
                            Text("Add First Holding")
                        }
                    }
                }
            }
            return@LazyColumn
        }

        // Shared Timeframe & Buy-Date Controls
        item(key = "movement_controls", contentType = "controls") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChartTimeframe.entries.forEach { tf ->
                        val isSelected = movement.timeframe == tf
                        FilterChip(
                            selected = isSelected,
                            onClick = { onSelectTimeframe(tf) },
                            label = { Text(tf.label) },
                            leadingIcon = if (isSelected) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            modifier = Modifier.testTag("movement_tf_${tf.label}")
                        )
                    }

                    if (movement.hasAnyBuyDates) {
                        FilterChip(
                            selected = movement.respectBuyDates,
                            onClick = onToggleRespectBuyDates,
                            label = { Text("Track Trade Dates") },
                            leadingIcon = {
                                Icon(
                                    imageVector = if (movement.respectBuyDates) Icons.Filled.Check else Icons.Filled.CalendarToday,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            modifier = Modifier.testTag("toggle_respect_buy_dates")
                        )
                    }

                    val isIgnoringFx = movement.ignoreFxChangesInGraph || dashboard.ignoreFxChangesInGraph
                    FilterChip(
                        selected = isIgnoringFx,
                        onClick = onToggleIgnoreFxChangesInGraph,
                        label = { Text("Pure Asset (No FX)") },
                        leadingIcon = {
                            Icon(
                                imageVector = if (isIgnoringFx) Icons.Filled.Check else Icons.Filled.CurrencyExchange,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        modifier = Modifier.testTag("toggle_ignore_fx_graph")
                    )
                }

                if (movement.isClampedToInception && movement.inceptionMillis != null) {
                    Text(
                        text = "Range starts at portfolio inception (${CurrencyFormatter.formatDate(movement.inceptionMillis)})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("movement_inception_caption")
                    )
                }

                if (movement.isLoading) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }

                movement.errorMessage?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        // Card 1: Total Asset Value / Total Profit & Loss Dual Graph
        item(key = "movement_total_card", contentType = "total_chart_card") {
            val isPnlMode = movement.graphMode == MovementGraphMode.PROFIT_LOSS
            val includeRealizedInMovement = dashboard.includeRealizedPnlInOverview
            val pnlChartPoints = remember(movement.pnlTimeline, includeRealizedInMovement) {
                movement.pnlTimeline.map {
                    HistoricalPoint(
                        timestampSec = it.timestampSec,
                        value = if (includeRealizedInMovement) it.totalReturnDisplay else it.unrealizedDisplay
                    )
                }
            }
            val activeTimeline = if (isPnlMode) pnlChartPoints else movement.totalTimeline

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .testTag("total_asset_movement_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    SingleChoiceSegmentedButtonRow(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 14.dp)
                    ) {
                        MovementGraphMode.entries.forEachIndexed { index, mode ->
                            SegmentedButton(
                                selected = movement.graphMode == mode,
                                onClick = {
                                    totalScrubIndex = null
                                    totalRange = null
                                    onSelectGraphMode(mode)
                                },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = MovementGraphMode.entries.size
                                ),
                                modifier = Modifier.testTag(
                                    if (mode == MovementGraphMode.ASSET_VALUE) "movement_mode_asset_value"
                                    else "movement_mode_profit_loss"
                                )
                            ) {
                                Text(
                                    text = mode.label,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    if (!isPnlMode) {
                        val rangeStartPt = totalRange?.let { movement.totalTimeline.getOrNull(it.first) }
                        val rangeEndPt = totalRange?.let { movement.totalTimeline.getOrNull(it.last) }
                        val isRanging = rangeStartPt != null && rangeEndPt != null

                        val activePoint = if (isRanging) {
                            rangeEndPt
                        } else {
                            totalScrubIndex?.let { idx -> movement.totalTimeline.getOrNull(idx) }
                                ?: movement.totalTimeline.lastOrNull()
                        }

                        val displayVal = activePoint?.value ?: dashboard.totalValueDisplay
                        val shownDeltaDisplay = if (rangeStartPt != null && rangeEndPt != null) {
                            rangeEndPt.value - rangeStartPt.value
                        } else {
                            movement.periodChangeDisplay
                        }
                        val shownDeltaPercent = if (rangeStartPt != null && rangeEndPt != null) {
                            val startV = rangeStartPt.value
                            if (startV > 0.0) ((rangeEndPt.value - startV) / startV) * 100.0 else 0.0
                        } else {
                            movement.periodChangePercent
                        }
                        val isPositive = shownDeltaPercent >= 0.0 && shownDeltaDisplay >= 0.0
                        val lineColor = when {
                            movement.respectBuyDates -> MaterialTheme.colorScheme.primary
                            isPositive -> wealthColors.gain
                            else -> wealthColors.loss
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (movement.respectBuyDates) {
                                        "TOTAL ASSET VALUE (BY TRADE HISTORY · ${movement.timeframe.label})"
                                    } else {
                                        "TOTAL ASSET VALUE (CURRENT HOLDINGS · ${movement.timeframe.label})"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = CurrencyFormatter.formatAmount(
                                        displayVal,
                                        dashboard.displayCurrency.code,
                                        dashboard.isBalanceHidden
                                    ),
                                    style = NumericTextStyles.heroAmount.copy(
                                        fontSize = MaterialTheme.typography.headlineMedium.fontSize
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                if (rangeStartPt != null && rangeEndPt != null) {
                                    val fromLabel = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = rangeStartPt.timestampSec,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    val toLabel = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = rangeEndPt.timestampSec,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    val fromAmount = CurrencyFormatter.formatCompact(
                                        rangeStartPt.value,
                                        dashboard.displayCurrency.code,
                                        dashboard.isBalanceHidden
                                    )
                                    Text(
                                        text = "$fromLabel → $toLabel · from $fromAmount",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = lineColor
                                    )
                                } else {
                                    activePoint?.let { pt ->
                                        val scrubLabel = CurrencyFormatter.formatChartScrubDate(
                                            timestampSec = pt.timestampSec,
                                            timeframe = movement.axisTimeframe,
                                            timezoneId = movement.marketTimezoneId,
                                            timezoneMode = dashboard.chartTimezoneMode
                                        )
                                        val fxSuffix = if (movement.ignoreFxChangesInGraph || dashboard.ignoreFxChangesInGraph) {
                                            " · Fixed FX"
                                        } else ""
                                        Text(
                                            text = if (totalScrubIndex != null) {
                                                "On $scrubLabel$fxSuffix"
                                            } else {
                                                "Drag to inspect · 2 fingers to select range$fxSuffix"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }

                            if (!movement.respectBuyDates || isRanging) {
                                Spacer(modifier = Modifier.width(10.dp))

                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = if (isPositive) wealthColors.gainContainer else wealthColors.lossContainer
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                        horizontalAlignment = Alignment.End
                                    ) {
                                        Text(
                                            text = CurrencyFormatter.formatPercent(shownDeltaPercent),
                                            style = NumericTextStyles.badge,
                                            color = lineColor,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                        Text(
                                            text = CurrencyFormatter.formatCompact(
                                                shownDeltaDisplay,
                                                dashboard.displayCurrency.code,
                                                dashboard.isBalanceHidden,
                                                showSign = true
                                            ),
                                            style = NumericTextStyles.subAmount,
                                            color = lineColor,
                                            maxLines = 1,
                                            softWrap = false
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        InteractiveTotalMovementChart(
                            points = movement.totalTimeline,
                            lineColor = lineColor,
                            scrubIndex = totalScrubIndex,
                            onScrubIndexChange = { totalScrubIndex = it },
                            showZeroBaseline = false,
                            extendedHoursOverlay = movement.extendedHoursOverlay?.copy(isOutsideRegularHours = emptyList()),
                            rangeSelection = totalRange,
                            onRangeSelectionChange = { totalRange = it },
                            onGestureActiveChange = onChartGestureActiveChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(165.dp)
                        )
                    } else {
                        val pnlSnapshot = computePnlDisplaySnapshot(
                            pnlTimeline = movement.pnlTimeline,
                            totalTimeline = movement.totalTimeline,
                            totalScrubIndex = totalScrubIndex,
                            totalRange = totalRange,
                            latestTotalReturnDisplay = movement.latestTotalReturnDisplay,
                            latestUnrealizedPnlDisplay = movement.latestUnrealizedPnlDisplay,
                            latestRealizedPnlDisplay = movement.latestRealizedPnlDisplay,
                            latestAssetPnlDisplay = movement.latestAssetPnlDisplay,
                            latestFxPnlDisplay = movement.latestFxPnlDisplay,
                            latestReturnPercent = movement.latestReturnPercent,
                            coversSinceInception = movement.coversSinceInception,
                            returnCalculationMode = movement.effectiveReturnCalculationMode,
                            includeRealizedPnl = includeRealizedInMovement
                        )
                        val isRanging = pnlSnapshot.isRanging
                        val isScrubbing = pnlSnapshot.isScrubbing
                        val rangeStartPnl = if (isRanging) totalRange?.let { movement.pnlTimeline.getOrNull(it.first) } else null
                        val rangeEndPnl = if (isRanging) totalRange?.let { movement.pnlTimeline.getOrNull(it.last) } else null
                        val activePnl = when {
                            isRanging -> rangeEndPnl
                            isScrubbing -> totalScrubIndex?.let { idx -> movement.pnlTimeline.getOrNull(idx) }
                            else -> movement.pnlTimeline.lastOrNull()
                        }

                        val pnlVal = pnlSnapshot.pnlDisplay
                        val assetPnlVal = pnlSnapshot.assetPnlDisplay
                        val fxPnlVal = pnlSnapshot.fxPnlDisplay
                        val isPureAsset = movement.ignoreFxChangesInGraph || dashboard.ignoreFxChangesInGraph
                        val hasForeignHoldings = dashboard.valuedHoldings.any {
                            !it.holding.nativeCurrency.equals(dashboard.displayCurrency.code, ignoreCase = true)
                        } || dashboard.totalUnrealizedFxGainDisplay != null
                        val hasFxAttribution = (!isPureAsset && hasForeignHoldings) ||
                            kotlin.math.abs(fxPnlVal) > 0.005 ||
                            (includeRealizedInMovement && kotlin.math.abs(movement.latestFxPnlDisplay) > 0.005) ||
                            movement.pnlTimeline.any {
                                if (includeRealizedInMovement) {
                                    kotlin.math.abs(it.fxPnlDisplay) > 0.005 ||
                                        kotlin.math.abs(it.realizedFxPnlDisplay) > 0.005
                                } else {
                                    kotlin.math.abs(it.fxPnlDisplay - it.realizedFxPnlDisplay) > 0.005
                                }
                            }
                        val isPositive = pnlVal >= 0.0
                        val lineColor = if (isPositive) wealthColors.gain else wealthColors.loss

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        isRanging -> "RANGE PROFIT & LOSS CHANGE (${movement.timeframe.label})"
                                        isScrubbing -> "PROFIT & LOSS AT POINT"
                                        pnlSnapshot.isSinceInception -> if (includeRealizedInMovement) {
                                            "TOTAL PROFIT & LOSS (SINCE INCEPTION)"
                                        } else {
                                            "UNREALIZED PROFIT & LOSS (SINCE INCEPTION)"
                                        }
                                        else -> "RANGE PROFIT & LOSS CHANGE (${movement.timeframe.label})"
                                    },
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("movement_pnl_header")
                                )
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = CurrencyFormatter.formatAmount(
                                        amount = pnlVal,
                                        currencyCode = dashboard.displayCurrency.code,
                                        isHidden = dashboard.isBalanceHidden,
                                        showSign = true
                                    ),
                                    style = NumericTextStyles.heroAmount.copy(
                                        fontSize = MaterialTheme.typography.headlineMedium.fontSize
                                    ),
                                    color = lineColor,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                val dateNote = if (rangeStartPnl != null && rangeEndPnl != null) {
                                    val fromLabel = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = rangeStartPnl.timestampSec,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    val toLabel = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = rangeEndPnl.timestampSec,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    "$fromLabel → $toLabel"
                                } else {
                                    activePnl?.let { pt ->
                                        val scrubLabel = CurrencyFormatter.formatChartScrubDate(
                                            timestampSec = pt.timestampSec,
                                            timeframe = movement.axisTimeframe,
                                            timezoneId = movement.marketTimezoneId,
                                            timezoneMode = dashboard.chartTimezoneMode
                                        )
                                        when {
                                            isScrubbing -> "On $scrubLabel · Point P&L"
                                            pnlSnapshot.isSinceInception -> {
                                                if (kotlin.math.abs(pnlSnapshot.realizedDisplay) > 0.005) {
                                                    val unrealTxt = CurrencyFormatter.formatCompact(
                                                        amount = pnlSnapshot.unrealizedDisplay,
                                                        currencyCode = dashboard.displayCurrency.code,
                                                        isHidden = dashboard.isBalanceHidden,
                                                        showSign = true
                                                    )
                                                    val realTxt = CurrencyFormatter.formatCompact(
                                                        amount = pnlSnapshot.realizedDisplay,
                                                        currencyCode = dashboard.displayCurrency.code,
                                                        isHidden = dashboard.isBalanceHidden,
                                                        showSign = true
                                                    )
                                                    "Unrealized $unrealTxt · Realized $realTxt"
                                                } else {
                                                    "Since inception · 2 fingers for range"
                                                }
                                            }
                                            else -> "${movement.timeframe.label} range · 2 fingers for range"
                                        }
                                    } ?: if (pnlSnapshot.isSinceInception) {
                                        "Total P&L (Since Inception)"
                                    } else {
                                        "${movement.timeframe.label} Range Profit & Loss Change"
                                    }
                                }
                                val fxSuffix = if (movement.ignoreFxChangesInGraph || dashboard.ignoreFxChangesInGraph) {
                                    " · Fixed FX"
                                } else ""
                                Text(
                                    text = "$dateNote$fxSuffix",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isRanging) lineColor else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            Spacer(modifier = Modifier.width(10.dp))

                            val isBadgePositive = pnlSnapshot.returnPercent >= 0.0
                            val badgeColor = if (isBadgePositive) wealthColors.gain else wealthColors.loss
                            val badgeContainer = if (isBadgePositive) wealthColors.gainContainer else wealthColors.lossContainer
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = badgeContainer
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    horizontalAlignment = Alignment.End
                                ) {
                                    Text(
                                        text = CurrencyFormatter.formatPercent(pnlSnapshot.returnPercent),
                                        style = NumericTextStyles.badge,
                                        color = badgeColor,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                    Text(
                                        text = when {
                                            isRanging -> "Range Return"
                                            isScrubbing -> "Point Return"
                                            pnlSnapshot.isPeriodChange -> "Range Return"
                                            else -> "${movement.effectiveReturnCalculationMode.label} Return"
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = badgeColor,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }

                        if (hasFxAttribution) {
                            Spacer(modifier = Modifier.height(10.dp))

                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.testTag("movement_asset_pnl_chip")
                                ) {
                                    Text(
                                        text = "${if (pnlSnapshot.isPeriodChange) "Asset Δ" else "Asset P&L"}: ${
                                            CurrencyFormatter.formatCompact(
                                                amount = assetPnlVal,
                                                currencyCode = dashboard.displayCurrency.code,
                                                isHidden = dashboard.isBalanceHidden,
                                                showSign = true
                                            )
                                        }",
                                        style = NumericTextStyles.subAmount,
                                        color = if (assetPnlVal >= 0.0) wealthColors.gain else wealthColors.loss,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.testTag("movement_fx_pnl_chip")
                                ) {
                                    Text(
                                        text = "${if (pnlSnapshot.isPeriodChange) "FX Δ" else "FX P&L"}: ${
                                            CurrencyFormatter.formatCompact(
                                                amount = fxPnlVal,
                                                currencyCode = dashboard.displayCurrency.code,
                                                isHidden = dashboard.isBalanceHidden,
                                                showSign = true
                                            )
                                        }",
                                        style = NumericTextStyles.subAmount,
                                        color = if (fxPnlVal >= 0.0) wealthColors.gain else wealthColors.loss,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        InteractiveTotalMovementChart(
                            points = pnlChartPoints,
                            lineColor = lineColor,
                            scrubIndex = totalScrubIndex,
                            onScrubIndexChange = { totalScrubIndex = it },
                            showZeroBaseline = true,
                            extendedHoursOverlay = movement.extendedHoursOverlay?.copy(
                                isOutsideRegularHours = emptyList(),
                                regularCloseBaselineValue = null
                            ),
                            rangeSelection = totalRange,
                            onRangeSelectionChange = { totalRange = it },
                            onGestureActiveChange = onChartGestureActiveChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(165.dp)
                        )
                    }

                    if (activeTimeline.size >= 2) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = CurrencyFormatter.formatChartAxisDate(
                                    timestampSec = activeTimeline.first().timestampSec,
                                    timeframe = movement.axisTimeframe,
                                    timezoneId = movement.marketTimezoneId,
                                    timezoneMode = dashboard.chartTimezoneMode
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (isPnlMode) {
                                Text(
                                    text = "0 breakeven",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Text(
                                text = CurrencyFormatter.formatChartAxisDate(
                                    timestampSec = activeTimeline.last().timestampSec,
                                    timeframe = movement.axisTimeframe,
                                    timezoneId = movement.marketTimezoneId,
                                    timezoneMode = dashboard.chartTimezoneMode
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    movement.extendedHoursOverlay?.let { overlay ->
                        val hasVisibleBaseline = isBaselineVisibleInChart(
                            points = movement.totalTimeline,
                            baseline = overlay.regularCloseBaselineValue
                        )
                        if (!isPnlMode && hasVisibleBaseline) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Dashed line: average cost (value without return)",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Card 2: Price Movement Across Assets (% Comparison)
        if (movement.assetSeries.isNotEmpty()) {
            item(key = "movement_cross_asset_card", contentType = "cross_asset_card") {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 760.dp)
                        .testTag("cross_asset_movement_card"),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Text(
                            text = "Price Movement Across Assets",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val rangeStartTs = multiRange?.let { r ->
                            visibleSeries.firstOrNull()?.normalizedPercentPoints?.getOrNull(r.first)?.timestampSec
                        }
                        val rangeEndTs = multiRange?.let { r ->
                            visibleSeries.firstOrNull()?.normalizedPercentPoints?.getOrNull(r.last)?.timestampSec
                        }
                        val scrubTimestamp = multiScrubIndex?.let { idx ->
                            visibleSeries.firstOrNull()?.normalizedPercentPoints?.getOrNull(idx)?.timestampSec
                        }
                        Text(
                            text = when {
                                rangeStartTs != null && rangeEndTs != null -> {
                                    val fromLabel = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = rangeStartTs,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    val toLabel = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = rangeEndTs,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    "$fromLabel → $toLabel · range % change"
                                }
                                scrubTimestamp != null -> {
                                    val tsText = CurrencyFormatter.formatChartScrubDate(
                                        timestampSec = scrubTimestamp,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    )
                                    "Relative % change on $tsText"
                                }
                                movement.isClampedToInception && movement.inceptionMillis != null ->
                                    "Relative % change since ${CurrencyFormatter.formatDate(movement.inceptionMillis)} · 2 fingers for range"
                                else -> "Relative % change over ${movement.timeframe.label} · 2 fingers for range"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (rangeStartTs != null && rangeEndTs != null) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        // Toggleable Legend Chips with live / scrubbed / range % readout
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            movement.assetSeries.forEach { series ->
                                val color = seriesColorMap[series.symbol] ?: wealthColors.goldAccent
                                val isVisible = series.symbol !in hiddenSymbols
                                val shownPct = when {
                                    multiRange != null -> {
                                        val r = multiRange!!
                                        val pts = series.normalizedPercentPoints
                                        val pStart = pts.getOrNull(r.first.coerceIn(0, (pts.size - 1).coerceAtLeast(0)))?.value
                                        val pEnd = pts.getOrNull(r.last.coerceIn(0, (pts.size - 1).coerceAtLeast(0)))?.value
                                        if (pStart != null && pEnd != null) {
                                            computeNormalizedRangePercent(pStart, pEnd)
                                        } else {
                                            series.periodChangePercent
                                        }
                                    }
                                    multiScrubIndex != null -> {
                                        series.normalizedPercentPoints.getOrNull(multiScrubIndex!!)?.value
                                            ?: series.periodChangePercent
                                    }
                                    else -> series.periodChangePercent
                                }

                                FilterChip(
                                    selected = isVisible,
                                    onClick = {
                                        hiddenSymbols = if (isVisible) {
                                            if (visibleSeries.size > 1) hiddenSymbols + series.symbol else hiddenSymbols
                                        } else {
                                            hiddenSymbols - series.symbol
                                        }
                                    },
                                    leadingIcon = {
                                        Box(
                                            modifier = Modifier
                                                .size(9.dp)
                                                .clip(CircleShape)
                                                .background(if (isVisible) color else color.copy(alpha = 0.35f))
                                        )
                                    },
                                    label = {
                                        Text(
                                            text = "${series.symbol} ${CurrencyFormatter.formatPercent(shownPct)}",
                                            style = NumericTextStyles.badge
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = color.copy(alpha = 0.12f),
                                        selectedLabelColor = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        MultiAssetComparisonChart(
                            seriesList = visibleSeries,
                            seriesColors = seriesColorMap,
                            scrubIndex = multiScrubIndex,
                            onScrubIndexChange = { multiScrubIndex = it },
                            rangeSelection = multiRange,
                            onRangeSelectionChange = { multiRange = it },
                            onGestureActiveChange = onChartGestureActiveChange,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                        )

                        val firstAxisTs = visibleSeries.firstOrNull()?.normalizedPercentPoints?.firstOrNull()?.timestampSec
                        val lastAxisTs = visibleSeries.firstOrNull()?.normalizedPercentPoints?.lastOrNull()?.timestampSec
                        if (firstAxisTs != null && lastAxisTs != null) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = CurrencyFormatter.formatChartAxisDate(
                                        timestampSec = firstAxisTs,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "0% baseline",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = CurrencyFormatter.formatChartAxisDate(
                                        timestampSec = lastAxisTs,
                                        timeframe = movement.axisTimeframe,
                                        timezoneId = movement.marketTimezoneId,
                                        timezoneMode = dashboard.chartTimezoneMode
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Ranked Performance Breakdown
            item(key = "movement_breakdown_header", contentType = "section_header") {
                Text(
                    text = "Performance Breakdown (${movement.timeframe.label})",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 760.dp)
                )
            }

            items(
                items = sortedAssetSeries,
                key = { it.symbol },
                contentType = { "performance_row" }
            ) { series ->
                val color = seriesColorMap[series.symbol] ?: wealthColors.goldAccent
                val isGain = series.periodChangePercent >= 0.0
                val changeColor = if (isGain) wealthColors.gain else wealthColors.loss
                val changeBg = if (isGain) wealthColors.gainContainer else wealthColors.lossContainer
                val priceSubtitle = remember(series.name, series.latestPriceNative, series.nativeCurrency) {
                    "${series.name} · ${
                        CurrencyFormatter.formatAmount(series.latestPriceNative, series.nativeCurrency)
                    }"
                }
                val changeText = remember(series.periodChangePercent) {
                    CurrencyFormatter.formatPercent(series.periodChangePercent)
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
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(12.dp)
                                    .background(color, CircleShape)
                            )
                            Column {
                                Text(
                                    text = series.symbol,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = priceSubtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))

                        Text(
                            text = changeText,
                            style = NumericTextStyles.badge,
                            fontWeight = FontWeight.SemiBold,
                            color = changeColor,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier
                                .background(changeBg, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        item(key = "movement_bottom_spacer", contentType = "spacer") { Spacer(modifier = Modifier.height(72.dp)) }
    }
    }
}

internal data class PnlDisplaySnapshot(
    val pnlDisplay: Double,
    val unrealizedDisplay: Double,
    val realizedDisplay: Double,
    val assetPnlDisplay: Double,
    val fxPnlDisplay: Double,
    val returnPercent: Double,
    val isRanging: Boolean,
    val isScrubbing: Boolean,
    val isSinceInception: Boolean,
    val isPeriodChange: Boolean
)

internal fun computePnlDisplaySnapshot(
    pnlTimeline: List<PnlTimelinePoint>,
    totalTimeline: List<HistoricalPoint>,
    totalScrubIndex: Int?,
    totalRange: IntRange?,
    latestTotalReturnDisplay: Double,
    latestUnrealizedPnlDisplay: Double,
    latestRealizedPnlDisplay: Double,
    latestAssetPnlDisplay: Double,
    latestFxPnlDisplay: Double,
    latestReturnPercent: Double,
    coversSinceInception: Boolean = false,
    returnCalculationMode: ReturnCalculationMode = ReturnCalculationMode.MWR,
    includeRealizedPnl: Boolean = true
): PnlDisplaySnapshot {
    val rangeStartIdx = totalRange?.let { minOf(it.first, it.last) }
    val rangeEndIdx = totalRange?.let { maxOf(it.first, it.last) }
    val rangeStartPnl = rangeStartIdx?.let { pnlTimeline.getOrNull(it) }
    val rangeEndPnl = rangeEndIdx?.let { pnlTimeline.getOrNull(it) }
    if (rangeStartPnl != null && rangeEndPnl != null && rangeStartIdx != null && rangeEndIdx != null) {
        val unrealizedDelta = rangeEndPnl.unrealizedDisplay - rangeStartPnl.unrealizedDisplay
        val realizedDelta = if (includeRealizedPnl) rangeEndPnl.realizedDisplay - rangeStartPnl.realizedDisplay else 0.0
        val pnl = if (includeRealizedPnl) {
            rangeEndPnl.totalReturnDisplay - rangeStartPnl.totalReturnDisplay
        } else {
            unrealizedDelta
        }
        val assetDelta = if (includeRealizedPnl) {
            rangeEndPnl.assetPnlDisplay - rangeStartPnl.assetPnlDisplay
        } else {
            (rangeEndPnl.assetPnlDisplay - rangeEndPnl.realizedAssetPnlDisplay) -
                (rangeStartPnl.assetPnlDisplay - rangeStartPnl.realizedAssetPnlDisplay)
        }
        val fxDelta = if (includeRealizedPnl) {
            rangeEndPnl.fxPnlDisplay - rangeStartPnl.fxPnlDisplay
        } else {
            (rangeEndPnl.fxPnlDisplay - rangeEndPnl.realizedFxPnlDisplay) -
                (rangeStartPnl.fxPnlDisplay - rangeStartPnl.realizedFxPnlDisplay)
        }
        val pct = if (returnCalculationMode == ReturnCalculationMode.TWR) {
            if (rangeStartPnl.periodTwrIndexAtPoint > 1e-8) {
                ((rangeEndPnl.periodTwrIndexAtPoint / rangeStartPnl.periodTwrIndexAtPoint) - 1.0) * 100.0
            } else 0.0
        } else {
            val baseVal = (rangeStartIdx..rangeEndIdx)
                .firstNotNullOfOrNull { idx -> totalTimeline.getOrNull(idx)?.value?.takeIf { it > 0.0 } }
                ?: (totalTimeline.getOrNull(rangeStartIdx)?.value ?: 0.0)
            if (baseVal > 0.0) (pnl / baseVal) * 100.0 else 0.0
        }
        return PnlDisplaySnapshot(
            pnlDisplay = pnl,
            unrealizedDisplay = unrealizedDelta,
            realizedDisplay = realizedDelta,
            assetPnlDisplay = assetDelta,
            fxPnlDisplay = fxDelta,
            returnPercent = pct,
            isRanging = true,
            isScrubbing = false,
            isSinceInception = false,
            isPeriodChange = true
        )
    }

    val scrubPnl = totalScrubIndex?.let { pnlTimeline.getOrNull(it) }
    if (scrubPnl != null && totalScrubIndex != null) {
        val scrubDisplayedPnl = if (includeRealizedPnl) scrubPnl.totalReturnDisplay else scrubPnl.unrealizedDisplay
        val pct = if (returnCalculationMode == ReturnCalculationMode.TWR) {
            scrubPnl.returnPercentAtPoint ?: ((scrubPnl.twrFactorAtPoint - 1.0) * 100.0)
        } else {
            scrubPnl.returnPercentAtPoint ?: run {
                val baseVal = totalTimeline.getOrNull(totalScrubIndex)?.value ?: 0.0
                if (baseVal > 0.0) (scrubDisplayedPnl / baseVal) * 100.0 else latestReturnPercent
            }
        }
        return PnlDisplaySnapshot(
            pnlDisplay = scrubDisplayedPnl,
            unrealizedDisplay = scrubPnl.unrealizedDisplay,
            realizedDisplay = if (includeRealizedPnl) scrubPnl.realizedDisplay else 0.0,
            assetPnlDisplay = if (includeRealizedPnl) scrubPnl.assetPnlDisplay else (scrubPnl.assetPnlDisplay - scrubPnl.realizedAssetPnlDisplay),
            fxPnlDisplay = if (includeRealizedPnl) scrubPnl.fxPnlDisplay else (scrubPnl.fxPnlDisplay - scrubPnl.realizedFxPnlDisplay),
            returnPercent = pct,
            isRanging = false,
            isScrubbing = true,
            isSinceInception = false,
            isPeriodChange = false
        )
    }

    if (coversSinceInception) {
        val lastPnl = pnlTimeline.lastOrNull()
        val assetDisplay = if (includeRealizedPnl) {
            latestAssetPnlDisplay
        } else {
            lastPnl?.let { it.assetPnlDisplay - it.realizedAssetPnlDisplay } ?: latestAssetPnlDisplay
        }
        val fxDisplay = if (includeRealizedPnl) {
            latestFxPnlDisplay
        } else {
            lastPnl?.let { it.fxPnlDisplay - it.realizedFxPnlDisplay } ?: latestFxPnlDisplay
        }
        return PnlDisplaySnapshot(
            pnlDisplay = if (includeRealizedPnl) latestTotalReturnDisplay else latestUnrealizedPnlDisplay,
            unrealizedDisplay = latestUnrealizedPnlDisplay,
            realizedDisplay = if (includeRealizedPnl) latestRealizedPnlDisplay else 0.0,
            assetPnlDisplay = assetDisplay,
            fxPnlDisplay = fxDisplay,
            returnPercent = latestReturnPercent,
            isRanging = false,
            isScrubbing = false,
            isSinceInception = true,
            isPeriodChange = false
        )
    }

    val firstPnl = pnlTimeline.firstOrNull()
    val lastPnl = pnlTimeline.lastOrNull()
    return if (firstPnl != null && lastPnl != null) {
        val unrealizedDelta = lastPnl.unrealizedDisplay - firstPnl.unrealizedDisplay
        val realizedDelta = if (includeRealizedPnl) lastPnl.realizedDisplay - firstPnl.realizedDisplay else 0.0
        val pnl = if (includeRealizedPnl) {
            lastPnl.totalReturnDisplay - firstPnl.totalReturnDisplay
        } else {
            unrealizedDelta
        }
        val assetDelta = if (includeRealizedPnl) {
            lastPnl.assetPnlDisplay - firstPnl.assetPnlDisplay
        } else {
            (lastPnl.assetPnlDisplay - lastPnl.realizedAssetPnlDisplay) -
                (firstPnl.assetPnlDisplay - firstPnl.realizedAssetPnlDisplay)
        }
        val fxDelta = if (includeRealizedPnl) {
            lastPnl.fxPnlDisplay - firstPnl.fxPnlDisplay
        } else {
            (lastPnl.fxPnlDisplay - lastPnl.realizedFxPnlDisplay) -
                (firstPnl.fxPnlDisplay - firstPnl.realizedFxPnlDisplay)
        }
        val periodPct = if (returnCalculationMode == ReturnCalculationMode.TWR) {
            if (firstPnl.periodTwrIndexAtPoint > 1e-8) {
                ((lastPnl.periodTwrIndexAtPoint / firstPnl.periodTwrIndexAtPoint) - 1.0) * 100.0
            } else 0.0
        } else {
            val startBaseVal = totalTimeline.firstOrNull { it.value > 0.0 }?.value
                ?: totalTimeline.firstOrNull()?.value
                ?: 0.0
            if (startBaseVal > 0.0) (pnl / startBaseVal) * 100.0 else 0.0
        }
        PnlDisplaySnapshot(
            pnlDisplay = pnl,
            unrealizedDisplay = unrealizedDelta,
            realizedDisplay = realizedDelta,
            assetPnlDisplay = assetDelta,
            fxPnlDisplay = fxDelta,
            returnPercent = periodPct,
            isRanging = false,
            isScrubbing = false,
            isSinceInception = false,
            isPeriodChange = true
        )
    } else {
        PnlDisplaySnapshot(
            pnlDisplay = if (includeRealizedPnl) latestTotalReturnDisplay else latestUnrealizedPnlDisplay,
            unrealizedDisplay = latestUnrealizedPnlDisplay,
            realizedDisplay = if (includeRealizedPnl) latestRealizedPnlDisplay else 0.0,
            assetPnlDisplay = latestAssetPnlDisplay,
            fxPnlDisplay = latestFxPnlDisplay,
            returnPercent = latestReturnPercent,
            isRanging = false,
            isScrubbing = false,
            isSinceInception = false,
            isPeriodChange = false
        )
    }
}

