package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddShoppingCart
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RemoveShoppingCart
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.domain.model.AssetClass
import com.example.domain.model.ChartTimeframe
import com.example.domain.model.ChartTimezoneMode
import com.example.domain.model.ExtendedSessionBadgeType
import com.example.domain.model.MarketStatus
import com.example.domain.model.ReturnCalculationMode
import com.example.domain.model.SupportedCurrency
import com.example.domain.model.ValuedHolding
import com.example.ui.components.AssetClassPill
import com.example.ui.components.ExtendedHoursBadge
import com.example.ui.components.InteractiveTotalMovementChart
import com.example.ui.components.MarketStateBadge
import com.example.ui.components.colorForAssetClass
import com.example.ui.components.iconForExtendedSession
import com.example.ui.components.isBaselineVisibleInChart
import com.example.ui.theme.LocalWealthColors
import com.example.ui.theme.NumericTextStyles
import com.example.ui.viewmodel.HoldingDetailState
import com.example.util.CurrencyFormatter

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HoldingDetailSheet(
    item: ValuedHolding,
    detailState: HoldingDetailState,
    displayCurrency: SupportedCurrency,
    isBalanceHidden: Boolean,
    useMoneyWeightedReturn: Boolean = true,
    returnCalculationMode: ReturnCalculationMode = if (useMoneyWeightedReturn) ReturnCalculationMode.MWR else ReturnCalculationMode.COST,
    chartTimezoneMode: ChartTimezoneMode = ChartTimezoneMode.DEVICE_TIME,
    onTimeframeSelect: (ChartTimeframe) -> Unit,
    onAddBuyClick: () -> Unit,
    onSellClick: () -> Unit,
    onEditClick: () -> Unit,
    onDeleteConfirm: () -> Unit,
    onDismiss: () -> Unit,
    onConvertCashClick: (() -> Unit)? = null
) {
    BackHandler(onBack = onDismiss)

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val wealthColors = LocalWealthColors.current
    val accent = colorForAssetClass(item.holding.assetClass, wealthColors)
    var showDeleteConfirm by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = item.holding.symbol,
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                            AssetClassPill(label = item.holding.assetClass.singularName, color = accent)
                        }
                        item.marketStatus?.let { market ->
                            MarketStateBadge(
                                marketStatus = market,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                        }
                        item.sessionBadgeType?.let { badgeType ->
                            ExtendedHoursBadge(
                                badgeType = badgeType,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                        }
                    }
                    Text(
                        text = item.holding.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                IconButton(onClick = onDismiss) {
                    Icon(Icons.Filled.Close, contentDescription = "Close detail")
                }
            }

            // Valuation Hero Block
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "CONVERTED VALUE (${displayCurrency.code})",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = CurrencyFormatter.formatAmount(
                            item.totalValueDisplay,
                            displayCurrency.code,
                            isBalanceHidden
                        ),
                        style = NumericTextStyles.heroAmount,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (item.holding.nativeCurrency != displayCurrency.code) {
                        Text(
                            text = "Native: ${
                                CurrencyFormatter.formatAmount(
                                    item.totalValueNative,
                                    item.holding.nativeCurrency,
                                    isBalanceHidden
                                )
                            } · FX 1 ${item.holding.nativeCurrency} = ${
                                CurrencyFormatter.formatAmount(item.fxRateToDisplay, displayCurrency.code)
                            }",
                            style = NumericTextStyles.subAmount,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val showDualSessionPrices = item.holding.assetClass != AssetClass.CASH &&
                        item.extendedPriceNative != null &&
                        (item.marketStatus == MarketStatus.PRE_MARKET ||
                            item.marketStatus == MarketStatus.POST_MARKET ||
                            item.marketStatus == MarketStatus.OVERNIGHT ||
                            item.marketStatus == MarketStatus.CLOSED)
                    if (showDualSessionPrices) {
                        val closePriceText = CurrencyFormatter.formatAmount(
                            item.regularCloseNative,
                            item.holding.nativeCurrency,
                            isHidden = false
                        )
                        val extPrice = item.extendedPriceNative!!
                        val extPriceText = CurrencyFormatter.formatAmount(
                            extPrice,
                            item.holding.nativeCurrency,
                            isHidden = false
                        )
                        val extDeltaPct = if (item.regularCloseNative > 0.0) {
                            ((extPrice - item.regularCloseNative) / item.regularCloseNative) * 100.0
                        } else 0.0
                        val extColor = if (extDeltaPct >= 0.0) wealthColors.gain else wealthColors.loss
                        val sessionLabel = when (item.marketStatus) {
                            MarketStatus.PRE_MARKET -> "Pre-Market"
                            MarketStatus.POST_MARKET -> "Post-Market"
                            MarketStatus.OVERNIGHT -> "Overnight · Last Post-Market"
                            MarketStatus.CLOSED -> "After-Hours"
                            else -> "Extended"
                        }

                        HorizontalDivider(
                            modifier = Modifier.padding(vertical = 4.dp),
                            color = MaterialTheme.colorScheme.outlineVariant
                        )
                        Text(
                            text = "CLOSED MARKET PRICE",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = closePriceText,
                            style = NumericTextStyles.heroAmount.copy(
                                fontSize = MaterialTheme.typography.headlineSmall.fontSize
                            ),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = iconForExtendedSession(item.marketStatus!!),
                                contentDescription = sessionLabel,
                                tint = extColor,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "$sessionLabel: $extPriceText (${CurrencyFormatter.formatPercent(extDeltaPct)})",
                                style = NumericTextStyles.cardAmount,
                                color = extColor
                            )
                        }
                        if (item.marketStatus == MarketStatus.OVERNIGHT) {
                            Text(
                                text = "Overnight ATS (8 PM–4 AM ET) unavailable on Yahoo · showing last Post-Market price",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Historical Price Chart for Live Market Assets
            if (item.holding.assetClass != AssetClass.CASH && item.holding.manualPriceOverride == null) {
                Surface(
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    var scrubIndex by remember(detailState.holdingId, detailState.timeframe) {
                        mutableStateOf<Int?>(null)
                    }
                    var rangeSelection by remember(
                        detailState.holdingId,
                        detailState.timeframe,
                        detailState.chartPoints.size
                    ) {
                        mutableStateOf<IntRange?>(null)
                    }
                    val pts = detailState.chartPoints
                    val first = pts.firstOrNull()?.value ?: 0.0
                    val last = pts.lastOrNull()?.value ?: 0.0
                    val rangeStartPt = rangeSelection?.let { pts.getOrNull(it.first) }
                    val rangeEndPt = rangeSelection?.let { pts.getOrNull(it.last) }
                    val isRanging = rangeStartPt != null && rangeEndPt != null

                    val activePoint = if (rangeStartPt != null && rangeEndPt != null) {
                        rangeEndPt
                    } else {
                        scrubIndex?.let { pts.getOrNull(it) }
                    }
                    val shownPrice = activePoint?.value ?: item.unitQuoteNative
                    val periodChangePct = when {
                        rangeStartPt != null && rangeEndPt != null -> {
                            val startV = rangeStartPt.value
                            if (startV > 0.0) ((rangeEndPt.value - startV) / startV) * 100.0 else 0.0
                        }
                        first > 0.0 -> (((activePoint?.value ?: last) - first) / first) * 100.0
                        else -> 0.0
                    }
                    val rangeDeltaNative = if (rangeStartPt != null && rangeEndPt != null) rangeEndPt.value - rangeStartPt.value else 0.0
                    val chartColor = if (last >= first) wealthColors.gain else wealthColors.loss
                    val rangeColor = if (isRanging) {
                        if (rangeDeltaNative >= 0.0) wealthColors.gain else wealthColors.loss
                    } else {
                        chartColor
                    }

                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                val unitSuffix = if (item.holding.assetClass == AssetClass.COMMODITY) {
                                    " / ${item.holding.unitType.shortLabel}"
                                } else ""
                                Text(
                                    text = "Price History (${item.holding.nativeCurrency}$unitSuffix)",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                val subtitleText = when {
                                    rangeStartPt != null && rangeEndPt != null && rangeStartPt.timestampSec > 0L && rangeEndPt.timestampSec > 0L -> {
                                        val fromDate = CurrencyFormatter.formatChartScrubDate(
                                            timestampSec = rangeStartPt.timestampSec,
                                            timeframe = detailState.timeframe,
                                            timezoneId = detailState.exchangeTimezoneName,
                                            timezoneMode = chartTimezoneMode
                                        )
                                        val toDate = CurrencyFormatter.formatChartScrubDate(
                                            timestampSec = rangeEndPt.timestampSec,
                                            timeframe = detailState.timeframe,
                                            timezoneId = detailState.exchangeTimezoneName,
                                            timezoneMode = chartTimezoneMode
                                        )
                                        val deltaText = CurrencyFormatter.formatAmount(
                                            amount = rangeDeltaNative,
                                            currencyCode = item.holding.nativeCurrency,
                                            showSign = true
                                        )
                                        "$fromDate → $toDate · $deltaText (${CurrencyFormatter.formatPercent(periodChangePct)})"
                                    }
                                    isRanging -> {
                                        val deltaText = CurrencyFormatter.formatAmount(
                                            amount = rangeDeltaNative,
                                            currencyCode = item.holding.nativeCurrency,
                                            showSign = true
                                        )
                                        "Selected range · $deltaText (${CurrencyFormatter.formatPercent(periodChangePct)})"
                                    }
                                    activePoint != null && activePoint.timestampSec > 0L ->
                                        "${
                                            CurrencyFormatter.formatChartScrubDate(
                                                timestampSec = activePoint.timestampSec,
                                                timeframe = detailState.timeframe,
                                                timezoneId = detailState.exchangeTimezoneName,
                                                timezoneMode = chartTimezoneMode
                                            )
                                        } · ${CurrencyFormatter.formatPercent(periodChangePct)}"
                                    activePoint != null ->
                                        "Selected point · ${CurrencyFormatter.formatPercent(periodChangePct)}"
                                    pts.size >= 2 && first > 0.0 ->
                                        "Drag to inspect · 2 fingers for range (${detailState.timeframe.label} ${CurrencyFormatter.formatPercent(periodChangePct)})"
                                    else ->
                                        "Drag across chart to inspect prices"
                                }
                                Text(
                                    text = subtitleText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (isRanging || activePoint != null) rangeColor else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = CurrencyFormatter.formatAmount(shownPrice, item.holding.nativeCurrency),
                                    style = NumericTextStyles.cardAmount,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (rangeStartPt != null && rangeEndPt != null) {
                                    Text(
                                        text = "from ${CurrencyFormatter.formatAmount(rangeStartPt.value, item.holding.nativeCurrency)}",
                                        style = NumericTextStyles.subAmount,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ChartTimeframe.entries.forEach { tf ->
                                FilterChip(
                                    selected = detailState.timeframe == tf,
                                    onClick = {
                                        scrubIndex = null
                                        rangeSelection = null
                                        onTimeframeSelect(tf)
                                    },
                                    label = { Text(tf.label) },
                                    modifier = Modifier.testTag("detail_tf_${tf.label}")
                                )
                            }
                        }

                        if (detailState.isLoadingChart) {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 8.dp)
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        InteractiveTotalMovementChart(
                            points = pts,
                            lineColor = chartColor,
                            scrubIndex = scrubIndex,
                            onScrubIndexChange = { scrubIndex = it },
                            extendedHoursOverlay = detailState.extendedHoursOverlay,
                            rangeSelection = rangeSelection,
                            onRangeSelectionChange = { rangeSelection = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(155.dp)
                                .testTag("holding_detail_chart")
                        )

                        if (pts.size >= 2 && pts.first().timestampSec > 0L && pts.last().timestampSec > 0L) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = CurrencyFormatter.formatChartAxisDate(
                                        timestampSec = pts.first().timestampSec,
                                        timeframe = detailState.timeframe,
                                        timezoneId = detailState.exchangeTimezoneName,
                                        timezoneMode = chartTimezoneMode
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = CurrencyFormatter.formatChartAxisDate(
                                        timestampSec = pts.last().timestampSec,
                                        timeframe = detailState.timeframe,
                                        timezoneId = detailState.exchangeTimezoneName,
                                        timezoneMode = chartTimezoneMode
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        if (detailState.extendedHoursOverlay != null) {
                            val hasVisibleCostBaseline = isBaselineVisibleInChart(
                                points = pts,
                                baseline = detailState.extendedHoursOverlay.regularCloseBaselineValue
                            )
                            val closeNote = buildString {
                                if (detailState.extendedHoursOverlay.isOutsideRegularHours.isNotEmpty()) {
                                    append("Shaded grey: outside regular market hours")
                                }
                                if (hasVisibleCostBaseline) {
                                    if (isNotEmpty()) append(" · ")
                                    append("Dashed line: average cost (price without profit)")
                                }
                            }
                            if (closeNote.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = closeNote,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            // Breakdown Rows
            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    DetailMetricRow(
                        label = "Quantity Held",
                        value = CurrencyFormatter.formatQuantity(item.holding.quantity, item.holding.unitType)
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    DetailMetricRow(
                        label = "Portfolio Weight",
                        value = "${CurrencyFormatter.formatTwoDecimals(item.portfolioWeightPercent)}%"
                    )
                    if (item.holding.assetClass != AssetClass.CASH) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailMetricRow(
                            label = "Unit Price (${item.holding.nativeCurrency} / ${item.holding.unitType.shortLabel})",
                            value = CurrencyFormatter.formatAmount(item.unitQuoteNative, item.holding.nativeCurrency)
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        val isGain = item.dayChangePercent >= 0.0
                        DetailMetricRow(
                            label = "24h Change",
                            value = "${
                                CurrencyFormatter.formatCompact(
                                    item.dayChangeDisplay,
                                    displayCurrency.code,
                                    isBalanceHidden,
                                    showSign = true
                                )
                            } (${CurrencyFormatter.formatPercent(item.dayChangePercent)})",
                            valueColor = if (isGain) wealthColors.gain else wealthColors.loss
                        )
                    }
                    item.unrealizedGainDisplay?.let { gain ->
                        val isPnlGain = gain >= 0.0
                        val costBasisDisplay = item.totalValueDisplay - gain
                        val isCash = item.holding.assetClass == AssetClass.CASH
                        val isForeignCurrency = !item.holding.nativeCurrency.equals(displayCurrency.code, ignoreCase = true)
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailMetricRow(
                            label = "Total Cost Basis",
                            value = CurrencyFormatter.formatAmount(
                                costBasisDisplay,
                                displayCurrency.code,
                                isBalanceHidden
                            )
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        val effectiveReturnMode = if (returnCalculationMode == ReturnCalculationMode.MWR && !useMoneyWeightedReturn) {
                            ReturnCalculationMode.COST
                        } else {
                            returnCalculationMode
                        }
                        DetailMetricRow(
                            label = if (isCash) "Total FX P&L (${effectiveReturnMode.label})" else "Unrealized P&L (${effectiveReturnMode.label})",
                            value = "${
                                CurrencyFormatter.formatAmount(
                                    gain,
                                    displayCurrency.code,
                                    isBalanceHidden,
                                    showSign = true
                                )
                            } (${CurrencyFormatter.formatPercent(item.unrealizedGainPercent ?: 0.0)})",
                            valueColor = if (isPnlGain) wealthColors.gain else wealthColors.loss
                        )
                        if (isForeignCurrency && item.unrealizedAssetGainDisplay != null && item.unrealizedFxGainDisplay != null) {
                            val assetGain = item.unrealizedAssetGainDisplay
                            val fxGain = item.unrealizedFxGainDisplay
                            val isAssetGain = assetGain >= 0.0
                            val isFxGain = fxGain >= 0.0
                            val assetColor = if (isAssetGain) wealthColors.gain else wealthColors.loss
                            val fxColor = if (isFxGain) wealthColors.gain else wealthColors.loss

                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("detail_pnl_attribution_card")
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "P&L ATTRIBUTION (${item.holding.nativeCurrency} → ${displayCurrency.code})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )

                                    if (!isCash) {
                                        val avgCostNative = item.holding.averageCostPerUnit
                                        val nativeGain = if (avgCostNative != null && avgCostNative > 0.0) {
                                            item.totalValueNative - (item.holding.quantity * avgCostNative)
                                        } else null
                                        val assetPctText = item.unrealizedAssetGainPercent?.let {
                                            " (${CurrencyFormatter.formatPercent(it)})"
                                        } ?: ""

                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(modifier = Modifier.weight(0.48f)) {
                                                Text(
                                                    text = "Asset Price P&L",
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                if (nativeGain != null) {
                                                    Text(
                                                        text = "Native: ${
                                                            CurrencyFormatter.formatAmount(
                                                                nativeGain,
                                                                item.holding.nativeCurrency,
                                                                isBalanceHidden,
                                                                showSign = true
                                                            )
                                                        }",
                                                        style = NumericTextStyles.subAmount,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                }
                                            }
                                            Text(
                                                text = "${
                                                    CurrencyFormatter.formatAmount(
                                                        assetGain,
                                                        displayCurrency.code,
                                                        isBalanceHidden,
                                                        showSign = true
                                                    )
                                                }$assetPctText",
                                                style = NumericTextStyles.cardAmount,
                                                fontWeight = FontWeight.Medium,
                                                color = assetColor,
                                                textAlign = TextAlign.End,
                                                modifier = Modifier.weight(0.52f)
                                            )
                                        }

                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                    }

                                    val fxPctText = item.unrealizedFxGainPercent?.let {
                                        " (${CurrencyFormatter.formatPercent(it)})"
                                    } ?: ""
                                    val fxRateComparison = item.avgBuyFxRateToDisplay?.let { buyFx ->
                                        "${CurrencyFormatter.formatAmount(buyFx, displayCurrency.code)} → ${
                                            CurrencyFormatter.formatAmount(item.fxRateToDisplay, displayCurrency.code)
                                        }"
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(0.48f)) {
                                            Text(
                                                text = "FX Exchange P&L",
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (fxRateComparison != null) {
                                                Text(
                                                    text = "FX: $fxRateComparison",
                                                    style = NumericTextStyles.subAmount,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        Text(
                                            text = "${
                                                CurrencyFormatter.formatAmount(
                                                    fxGain,
                                                    displayCurrency.code,
                                                    isBalanceHidden,
                                                    showSign = true
                                                )
                                            }$fxPctText",
                                            style = NumericTextStyles.cardAmount,
                                            fontWeight = FontWeight.Medium,
                                            color = fxColor,
                                            textAlign = TextAlign.End,
                                            modifier = Modifier.weight(0.52f)
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (item.holding.buyDateMillis != null) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailMetricRow(
                            label = "Buy Date",
                            value = "${CurrencyFormatter.formatDate(item.holding.buyDateMillis)} (${CurrencyFormatter.formatHeldDuration(item.holding.buyDateMillis)})"
                        )
                    }
                    if (item.holding.accountLabel.isNotBlank()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailMetricRow(
                            label = "Account / Vault",
                            value = item.holding.accountLabel
                        )
                    }
                    item.marketStatus?.let { market ->
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DetailMetricRow(
                            label = "Market State",
                            value = if (market == MarketStatus.OVERNIGHT) "Overnight (Closed)" else market.label,
                            valueColor = when (market) {
                                MarketStatus.OPEN -> wealthColors.gain
                                MarketStatus.PRE_MARKET -> wealthColors.goldAccent
                                MarketStatus.POST_MARKET -> MaterialTheme.colorScheme.secondary
                                MarketStatus.OVERNIGHT -> MaterialTheme.colorScheme.tertiary
                                MarketStatus.CLOSED -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    val extSuffix = when {
                        item.sessionBadgeType == ExtendedSessionBadgeType.EXTENDED_PRE_POST &&
                            item.marketStatus == MarketStatus.OVERNIGHT -> " · Extended (Last Post-Market)"
                        item.sessionBadgeType != null -> " · ${item.sessionBadgeType.detailLabel}"
                        else -> ""
                    }
                    DetailMetricRow(
                        label = "Quote Source",
                        value = "${item.quoteStatus.name}$extSuffix · ${CurrencyFormatter.formatRelativeTime(item.quoteUpdatedAt)}"
                    )
                }
            }

            // Action Buttons
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onAddBuyClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_add_buy_button")
                ) {
                    Icon(Icons.Filled.AddShoppingCart, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Add Buy")
                }

                Button(
                    onClick = onSellClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_sell_button"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = wealthColors.loss,
                        contentColor = wealthColors.onLoss
                    )
                ) {
                    Icon(Icons.Filled.RemoveShoppingCart, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Sell")
                }
            }

            if (item.holding.assetClass == AssetClass.CASH && onConvertCashClick != null) {
                FilledTonalButton(
                    onClick = onConvertCashClick,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("detail_convert_cash_button")
                ) {
                    Icon(Icons.Filled.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Convert to Another Currency")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick = { showDeleteConfirm = true },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_delete_button"),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Remove")
                }

                OutlinedButton(
                    onClick = onEditClick,
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("detail_edit_button")
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Edit")
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Remove ${item.holding.symbol}?") },
            text = { Text("Remove ${item.holding.symbol} from current holdings? Historical realized P&L from any past sales will still be preserved.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDeleteConfirm()
                    }
                ) {
                    Text("Remove", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun DetailMetricRow(
    label: String,
    value: String,
    valueColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(0.45f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = value,
            style = NumericTextStyles.cardAmount,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(0.55f)
        )
    }
}
