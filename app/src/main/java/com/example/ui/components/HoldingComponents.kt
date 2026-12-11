package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ShowChart
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Diamond
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.PieChart
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.AssetClass
import com.example.domain.model.ExtendedSessionBadgeType
import com.example.domain.model.MarketStatus
import com.example.domain.model.QuoteStatus
import com.example.domain.model.ReturnCalculationMode
import com.example.domain.model.SupportedCurrency
import com.example.domain.model.ValuedHolding
import com.example.ui.theme.LocalWealthColors
import com.example.ui.theme.NumericTextStyles
import com.example.util.CurrencyFormatter

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HoldingLedgerCard(
    item: ValuedHolding,
    displayCurrency: SupportedCurrency,
    isBalanceHidden: Boolean,
    useCompactNumbers: Boolean = false,
    showPnlOnCards: Boolean = true,
    returnCalculationMode: ReturnCalculationMode = ReturnCalculationMode.MWR,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val wealthColors = LocalWealthColors.current
    val accent = colorForAssetClass(item.holding.assetClass, wealthColors)
    val isGain = item.dayChangePercent >= 0.0
    val changeColor = if (isGain) wealthColors.gain else wealthColors.loss
    val changeBg = if (isGain) wealthColors.gainContainer else wealthColors.lossContainer
    val holding = item.holding
    val isCash = holding.assetClass == AssetClass.CASH

    val qtyLine = remember(
        isCash,
        holding.nativeCurrency,
        holding.accountLabel,
        holding.quantity,
        holding.unitType,
        item.unitQuoteNative
    ) {
        if (isCash) {
            val accountSuffix = if (holding.accountLabel.isNotBlank()) " · ${holding.accountLabel}" else ""
            "${holding.nativeCurrency} Reserve$accountSuffix"
        } else {
            val unitPriceText = CurrencyFormatter.formatAmount(
                amount = item.unitQuoteNative,
                currencyCode = holding.nativeCurrency,
                isHidden = false
            )
            "${CurrencyFormatter.formatQuantity(holding.quantity, holding.unitType)} · $unitPriceText/${holding.unitType.shortLabel}"
        }
    }

    val totalDisplayText = remember(
        item.totalValueDisplay,
        displayCurrency.code,
        isBalanceHidden,
        useCompactNumbers
    ) {
        CurrencyFormatter.formatPreferenceAmount(
            amount = item.totalValueDisplay,
            currencyCode = displayCurrency.code,
            isHidden = isBalanceHidden,
            useCompact = useCompactNumbers
        )
    }

    val dayChangeText = remember(isCash, item.dayChangePercent) {
        if (isCash) "" else CurrencyFormatter.formatPercent(item.dayChangePercent)
    }

    val pnlDisplayText = remember(
        showPnlOnCards,
        isCash,
        holding.nativeCurrency,
        item.unrealizedGainDisplay,
        item.unrealizedGainPercent,
        displayCurrency.code,
        isBalanceHidden,
        returnCalculationMode
    ) {
        val gain = item.unrealizedGainDisplay
        val showForThisCard = !isCash || !holding.nativeCurrency.equals(displayCurrency.code, ignoreCase = true)
        if (showForThisCard && showPnlOnCards && gain != null) {
            val pnlAmountText = CurrencyFormatter.formatCompact(
                amount = gain,
                currencyCode = displayCurrency.code,
                isHidden = isBalanceHidden,
                showSign = true
            )
            val pnlPctText = CurrencyFormatter.formatPercent(item.unrealizedGainPercent ?: 0.0)
            val prefix = if (isCash) "FX P&L · ${returnCalculationMode.label}" else "P&L · ${returnCalculationMode.label}"
            "$prefix $pnlAmountText ($pnlPctText)"
        } else {
            null
        }
    }
    val pnlAttributionText = remember(
        showPnlOnCards,
        isCash,
        holding.nativeCurrency,
        item.unrealizedAssetGainDisplay,
        item.unrealizedFxGainDisplay,
        displayCurrency.code,
        isBalanceHidden
    ) {
        val assetGain = item.unrealizedAssetGainDisplay
        val fxGain = item.unrealizedFxGainDisplay
        val isForeign = !holding.nativeCurrency.equals(displayCurrency.code, ignoreCase = true)
        if (!isCash && isForeign && showPnlOnCards && assetGain != null && fxGain != null) {
            val assetTxt = CurrencyFormatter.formatCompact(
                amount = assetGain,
                currencyCode = displayCurrency.code,
                isHidden = isBalanceHidden,
                showSign = true
            )
            val fxTxt = CurrencyFormatter.formatCompact(
                amount = fxGain,
                currencyCode = displayCurrency.code,
                isHidden = isBalanceHidden,
                showSign = true
            )
            "Asset $assetTxt · FX $fxTxt"
        } else {
            null
        }
    }

    val cashWeightText = remember(isCash, item.portfolioWeightPercent) {
        if (isCash) "${CurrencyFormatter.formatOneDecimal(item.portfolioWeightPercent)}% weight" else ""
    }

    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .testTag("holding_card_${holding.symbol}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .background(accent.copy(alpha = 0.14f), RoundedCornerShape(10.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = iconForAssetClass(holding.assetClass),
                        contentDescription = holding.assetClass.singularName,
                        tint = accent,
                        modifier = Modifier.size(18.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    FlowRow(
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = holding.symbol,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.align(Alignment.CenterVertically)
                        )
                        Box(modifier = Modifier.align(Alignment.CenterVertically)) {
                            AssetClassPill(
                                label = holding.assetClass.singularName,
                                color = accent
                            )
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
                        if (item.quoteStatus == QuoteStatus.CACHED) {
                            Text(
                                text = "CACHED",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(2.dp))

                    Text(
                        text = holding.name,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    val showDualSessionPrices = !isCash &&
                        item.extendedPriceNative != null &&
                        (item.marketStatus == MarketStatus.PRE_MARKET ||
                            item.marketStatus == MarketStatus.POST_MARKET ||
                            item.marketStatus == MarketStatus.OVERNIGHT ||
                            item.marketStatus == MarketStatus.CLOSED)
                    if (showDualSessionPrices) {
                        val regularCloseText = CurrencyFormatter.formatAmount(
                            amount = item.regularCloseNative,
                            currencyCode = holding.nativeCurrency,
                            isHidden = false
                        )
                        val extPrice = item.extendedPriceNative!!
                        val extPriceText = CurrencyFormatter.formatAmount(
                            amount = extPrice,
                            currencyCode = holding.nativeCurrency,
                            isHidden = false
                        )
                        val extDeltaPct = if (item.regularCloseNative > 0.0) {
                            ((extPrice - item.regularCloseNative) / item.regularCloseNative) * 100.0
                        } else 0.0
                        val extColor = if (extDeltaPct >= 0.0) wealthColors.gain else wealthColors.loss

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = "$regularCloseText/${holding.unitType.shortLabel}",
                                style = NumericTextStyles.cardAmount.copy(
                                    fontSize = 16.sp,
                                    lineHeight = 22.sp,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "· ${CurrencyFormatter.formatQuantity(holding.quantity, holding.unitType)}",
                                style = NumericTextStyles.subAmount,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(3.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = iconForExtendedSession(item.marketStatus!!),
                                contentDescription = item.marketStatus.label,
                                tint = extColor,
                                modifier = Modifier.size(13.dp)
                            )
                            val extLabel = if (item.marketStatus == MarketStatus.OVERNIGHT) {
                                "Last Post: $extPriceText (${CurrencyFormatter.formatPercent(extDeltaPct)})"
                            } else {
                                "$extPriceText (${CurrencyFormatter.formatPercent(extDeltaPct)})"
                            }
                            Text(
                                text = extLabel,
                                style = NumericTextStyles.subAmount,
                                color = extColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    } else {
                        Text(
                            text = qtyLine,
                            style = NumericTextStyles.subAmount,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Spacer(modifier = Modifier.width(12.dp))

                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = totalDisplayText,
                        style = NumericTextStyles.cardAmount,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    if (!isCash) {
                        Row(
                            modifier = Modifier
                                .background(changeBg, BadgeShape8)
                                .padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp)
                        ) {
                            Icon(
                                imageVector = if (isGain) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown,
                                contentDescription = null,
                                tint = changeColor,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = dayChangeText,
                                style = NumericTextStyles.badge,
                                color = changeColor,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    } else {
                        Text(
                            text = cashWeightText,
                            style = NumericTextStyles.subAmount,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }

            if (pnlDisplayText != null) {
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                Spacer(modifier = Modifier.height(6.dp))
                val isPnlGain = (item.unrealizedGainDisplay ?: 0.0) >= 0.0
                val pnlColor = if (isPnlGain) wealthColors.gain else wealthColors.loss
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (pnlAttributionText != null) Arrangement.SpaceBetween else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (pnlAttributionText != null) {
                        Text(
                            text = pnlAttributionText,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 8.dp)
                        )
                    }
                    Text(
                        text = pnlDisplayText,
                        style = NumericTextStyles.subAmount,
                        fontWeight = FontWeight.Medium,
                        color = pnlColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }
    }
}

private val BadgeShape6 = RoundedCornerShape(6.dp)
private val BadgeShape8 = RoundedCornerShape(8.dp)

@Composable
fun AssetClassPill(label: String, color: Color) {
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        softWrap = false,
        modifier = Modifier
            .background(color.copy(alpha = 0.12f), BadgeShape6)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

@Composable
fun MarketStateBadge(
    marketStatus: MarketStatus,
    modifier: Modifier = Modifier
) {
    val wealthColors = LocalWealthColors.current
    val (dotColor, containerColor, textColor) = when (marketStatus) {
        MarketStatus.OPEN -> Triple(
            wealthColors.gain,
            wealthColors.gainContainer,
            wealthColors.gain
        )
        MarketStatus.PRE_MARKET -> Triple(
            wealthColors.goldAccent,
            wealthColors.goldAccent.copy(alpha = 0.16f),
            wealthColors.goldAccent
        )
        MarketStatus.POST_MARKET -> Triple(
            MaterialTheme.colorScheme.secondary,
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.78f),
            MaterialTheme.colorScheme.onSecondaryContainer
        )
        MarketStatus.OVERNIGHT -> Triple(
            MaterialTheme.colorScheme.tertiary,
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.72f),
            MaterialTheme.colorScheme.onTertiaryContainer
        )
        MarketStatus.CLOSED -> Triple(
            MaterialTheme.colorScheme.onSurfaceVariant,
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
            MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    val labelText = when (marketStatus) {
        MarketStatus.PRE_MARKET -> "Pre-Market"
        MarketStatus.POST_MARKET -> "Post-Market"
        MarketStatus.OVERNIGHT -> "Overnight"
        MarketStatus.OPEN -> "Market Open"
        MarketStatus.CLOSED -> "Market Closed"
    }

    Row(
        modifier = modifier
            .background(containerColor, BadgeShape6)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (marketStatus == MarketStatus.OPEN) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .background(dotColor, CircleShape)
            )
        } else {
            Icon(
                imageVector = iconForExtendedSession(marketStatus),
                contentDescription = null,
                tint = dotColor,
                modifier = Modifier.size(11.dp)
            )
        }
        Text(
            text = labelText,
            style = MaterialTheme.typography.labelSmall,
            color = textColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
fun ExtendedHoursBadge(
    modifier: Modifier = Modifier,
    badgeType: ExtendedSessionBadgeType = ExtendedSessionBadgeType.EXTENDED_PRE_POST,
    textOverride: String? = null
) {
    val wealthColors = LocalWealthColors.current
    val (textColor, bgColor) = when (badgeType) {
        ExtendedSessionBadgeType.EXTENDED_PRE_POST ->
            wealthColors.goldAccent to wealthColors.goldAccent.copy(alpha = 0.16f)
        ExtendedSessionBadgeType.MARKET_24H ->
            MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
    }
    Text(
        text = textOverride ?: badgeType.shortLabel,
        style = MaterialTheme.typography.labelSmall,
        color = textColor,
        maxLines = 1,
        softWrap = false,
        modifier = modifier
            .background(bgColor, BadgeShape6)
            .padding(horizontal = 6.dp, vertical = 2.dp)
    )
}

fun iconForExtendedSession(marketStatus: MarketStatus): ImageVector = when (marketStatus) {
    MarketStatus.PRE_MARKET -> Icons.Filled.WbSunny
    MarketStatus.POST_MARKET -> Icons.Filled.NightsStay
    MarketStatus.OVERNIGHT -> Icons.Filled.Bedtime
    MarketStatus.CLOSED -> Icons.Filled.Schedule
    MarketStatus.OPEN -> Icons.AutoMirrored.Filled.ShowChart
}

@Composable
fun SyncStatusBadge(
    isRefreshing: Boolean,
    hasStaleQuotes: Boolean,
    lastSyncEpoch: Long?
) {
    val wealthColors = LocalWealthColors.current
    val (dotColor, text) = when {
        isRefreshing -> wealthColors.goldAccent to "Syncing..."
        lastSyncEpoch == null -> MaterialTheme.colorScheme.onSurfaceVariant to "Offline ready"
        hasStaleQuotes -> wealthColors.goldAccent to "Cached · ${CurrencyFormatter.formatRelativeTime(lastSyncEpoch)}"
        else -> wealthColors.gain to "Live · ${CurrencyFormatter.formatRelativeTime(lastSyncEpoch)}"
    }

    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(dotColor)
            )
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

fun iconForAssetClass(assetClass: AssetClass): ImageVector = when (assetClass) {
    AssetClass.STOCK -> Icons.AutoMirrored.Filled.ShowChart
    AssetClass.ETF -> Icons.Filled.PieChart
    AssetClass.CASH -> Icons.Filled.AccountBalanceWallet
    AssetClass.COMMODITY -> Icons.Filled.Diamond
}
