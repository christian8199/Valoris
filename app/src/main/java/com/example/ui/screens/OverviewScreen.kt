package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CurrencyExchange
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.repository.PortfolioRepository
import com.example.domain.model.AllocationChartMode
import com.example.domain.model.AssetPreset
import com.example.domain.model.CustomAllocationSlice
import com.example.domain.model.MovementGraphMode
import com.example.domain.model.PortfolioDashboardData
import com.example.domain.model.PortfolioMovementData
import com.example.domain.model.ReturnCalculationMode
import com.example.domain.model.SupportedCurrency
import com.example.domain.model.ValuedHolding
import com.example.ui.components.AllocationDonutChart
import com.example.ui.components.CustomAllocationDonutChart
import com.example.ui.components.ExtendedHoursBadge
import com.example.ui.components.HoldingLedgerCard
import com.example.ui.components.SyncStatusBadge
import com.example.ui.components.TrendAreaChart
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.example.ui.components.colorForAssetClass
import com.example.ui.components.downsampleDoubles
import com.example.ui.theme.LocalWealthColors
import com.example.ui.theme.NumericTextStyles
import com.example.util.CuratedAssets
import com.example.util.CurrencyFormatter

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun OverviewScreen(
    dashboard: PortfolioDashboardData,
    movement: PortfolioMovementData,
    isRefreshing: Boolean,
    onRefreshClick: () -> Unit,
    onTogglePrivacy: () -> Unit,
    onSelectCurrency: (SupportedCurrency) -> Unit,
    onAddHoldingClick: () -> Unit,
    onQuickAddPreset: (AssetPreset, Double) -> Unit,
    onHoldingClick: (ValuedHolding) -> Unit,
    onViewAllHoldings: () -> Unit,
    onViewMovement: () -> Unit,
    onOpenSettings: () -> Unit,
    onSelectAllocationChartMode: (AllocationChartMode) -> Unit = {},
    onCreateCustomGroup: (String, Int) -> Unit = { _, _ -> },
    onUpdateCustomGroup: (String, String, Int) -> Unit = { _, _, _ -> },
    onDeleteCustomGroup: (String) -> Unit = {},
    onToggleHoldingInCustomGroup: (String, Long) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val wealthColors = LocalWealthColors.current
    var showCurrencyMenu by remember { mutableStateOf(false) }
    var showManageGroupsSheet by remember { mutableStateOf(false) }
    val topHoldings = remember(dashboard.valuedHoldings) {
        dashboard.valuedHoldings
            .sortedByDescending { it.totalValueDisplay }
            .take(5)
    }
    val isOverviewReturnMode = dashboard.overviewGraphMode == MovementGraphMode.PROFIT_LOSS
    val previewTimelineValues = remember(
        isOverviewReturnMode,
        movement.totalTimeline,
        movement.pnlTimeline,
        dashboard.trendValuesDisplay
    ) {
        val raw = if (isOverviewReturnMode) {
            movement.pnlTimeline.map { it.totalReturnDisplay }
        } else {
            if (movement.totalTimeline.size >= 2) {
                movement.totalTimeline.map { it.value }
            } else {
                dashboard.trendValuesDisplay
            }
        }
        downsampleDoubles(raw, maxPoints = 56)
    }

    val scrollState = rememberScrollState()
    val heroBrush = remember(wealthColors.heroCardStart, wealthColors.heroCardEnd) {
        Brush.linearGradient(
            colors = listOf(wealthColors.heroCardStart, wealthColors.heroCardEnd)
        )
    }

    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = onRefreshClick,
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
        // Editorial Top Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    SyncStatusBadge(
                        isRefreshing = isRefreshing,
                        hasStaleQuotes = dashboard.hasStaleQuotes,
                        lastSyncEpoch = dashboard.lastSyncEpoch
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Box {
                        Surface(
                            onClick = { showCurrencyMenu = true },
                            modifier = Modifier
                                .testTag("currency_selector_pill")
                                .minimumInteractiveComponentSize(),
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CurrencyExchange,
                                    contentDescription = "Preferred currency",
                                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    text = dashboard.displayCurrency.code,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }

                        DropdownMenu(
                            expanded = showCurrencyMenu,
                            onDismissRequest = { showCurrencyMenu = false }
                        ) {
                            SupportedCurrency.entries.forEach { currency ->
                                DropdownMenuItem(
                                    text = {
                                        Text("${currency.code} · ${currency.displayName}")
                                    },
                                    onClick = {
                                        onSelectCurrency(currency)
                                        showCurrencyMenu = false
                                    }
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = onTogglePrivacy,
                        modifier = Modifier
                            .testTag("toggle_privacy_button")
                            .minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            imageVector = if (dashboard.isBalanceHidden) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                            contentDescription = stringResource(R.string.cd_toggle_privacy),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    RefreshIconButton(
                        isRefreshing = isRefreshing,
                        onClick = onRefreshClick
                    )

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

        // Hero Net Worth Ledger Card
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 760.dp)
                .testTag("hero_net_worth_card"),
            shape = MaterialTheme.shapes.large,
            color = wealthColors.heroCardStart
        ) {
            Box(
                modifier = Modifier
                    .background(heroBrush)
                    .padding(22.dp)
            ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "TOTAL NET WORTH (${dashboard.displayCurrency.code})",
                                style = MaterialTheme.typography.labelMedium,
                                color = wealthColors.onHeroCardMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            if (dashboard.displayCurrency != SupportedCurrency.USD) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = "1 USD = ${
                                        CurrencyFormatter.formatAmount(
                                            dashboard.usdToDisplayRate,
                                            dashboard.displayCurrency.code
                                        )
                                    }",
                                    style = NumericTextStyles.subAmount,
                                    color = wealthColors.goldAccent,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        Text(
                            text = CurrencyFormatter.formatPreferenceAmount(
                                amount = dashboard.totalValueDisplay,
                                currencyCode = dashboard.displayCurrency.code,
                                isHidden = dashboard.isBalanceHidden,
                                useCompact = dashboard.useCompactNumbers
                            ),
                            style = NumericTextStyles.heroAmount,
                            color = wealthColors.onHeroCard
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        val activeReturnMode = dashboard.effectiveReturnCalculationMode
                        val heroPnl = remember(
                            dashboard.includeRealizedPnlInOverview,
                            activeReturnMode,
                            movement.isLoading,
                            movement.coversSinceInception,
                            movement.latestReturnPercent,
                            movement.pnlTimeline,
                            dashboard.totalUnrealizedGainDisplay,
                            dashboard.totalUnrealizedGainPercent,
                            dashboard.totalUnrealizedAssetGainDisplay,
                            dashboard.totalUnrealizedFxGainDisplay,
                            dashboard.totalUnrealizedAssetGainPercent,
                            dashboard.totalUnrealizedFxGainPercent,
                            dashboard.totalOpenCostBasisDisplay,
                            dashboard.totalRealizedGainDisplay,
                            dashboard.totalRealizedAssetGainDisplay,
                            dashboard.totalRealizedFxGainDisplay,
                            dashboard.totalRealizedCostBasisDisplay,
                            dashboard.settledForeignCashCostDisplay,
                            dashboard.hasForeignRealized
                        ) {
                            resolveOverviewHeroPnl(dashboard, movement)
                        }
                        var isHeroPnlExpanded by rememberSaveable { mutableStateOf(false) }
                        var selectedHeroPnlTab by rememberSaveable { mutableStateOf(HeroPnlBreakdownTab.SOURCE) }

                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val isDayGain = dashboard.dayChangeDisplay >= 0.0
                            val dayBadgeColor = if (isDayGain) {
                                wealthColors.heroBadgeGain
                            } else {
                                wealthColors.heroBadgeLoss
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = wealthColors.heroBadgeSurface
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = "24h",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = wealthColors.onHeroCardMuted
                                    )
                                    Text(
                                        text = "${
                                            CurrencyFormatter.formatCompact(
                                                dashboard.dayChangeDisplay,
                                                dashboard.displayCurrency.code,
                                                dashboard.isBalanceHidden,
                                                showSign = true
                                            )
                                        } (${CurrencyFormatter.formatPercent(dashboard.dayChangePercent)})",
                                        style = NumericTextStyles.badge,
                                        color = dayBadgeColor,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }

                            if (dashboard.showExtendedHoursPrice) {
                                ExtendedHoursBadge(
                                    textOverride = "Extended Hours",
                                    modifier = Modifier.align(Alignment.CenterVertically)
                                )
                            }

                            heroPnl?.let { pnl ->
                                val isPnlGain = pnl.totalGainDisplay >= 0.0
                                val pnlColor = if (isPnlGain) {
                                    wealthColors.heroBadgeGain
                                } else {
                                    wealthColors.heroBadgeLoss
                                }
                                val labelText = when {
                                    pnl.includesRealized && pnl.isWindowScopedTwr ->
                                        "Total P&L · ${activeReturnMode.label} · ${movement.timeframe.label}"
                                    pnl.includesRealized ->
                                        "Total P&L · ${activeReturnMode.label}"
                                    pnl.isWindowScopedTwr ->
                                        "P&L · ${activeReturnMode.label} · ${movement.timeframe.label}"
                                    else ->
                                        "P&L · ${activeReturnMode.label}"
                                }
                                val chevronRotation by animateFloatAsState(
                                    targetValue = if (isHeroPnlExpanded && pnl.hasAnyBreakdown) 180f else 0f,
                                    animationSpec = tween(durationMillis = 200),
                                    label = "hero_pnl_chevron"
                                )
                                val pillValueText = "${
                                    CurrencyFormatter.formatAmount(
                                        amount = pnl.totalGainDisplay,
                                        currencyCode = dashboard.displayCurrency.code,
                                        isHidden = dashboard.isBalanceHidden,
                                        showSign = true
                                    )
                                } (${
                                    CurrencyFormatter.formatPercent(
                                        pnl.headlineGainPercent ?: 0.0
                                    )
                                })"

                                if (pnl.hasAnyBreakdown) {
                                    Surface(
                                        onClick = { isHeroPnlExpanded = !isHeroPnlExpanded },
                                        shape = RoundedCornerShape(10.dp),
                                        color = wealthColors.heroBadgeSurface,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("hero_total_pnl_badge")
                                            .semantics {
                                                role = Role.Button
                                                stateDescription = if (isHeroPnlExpanded) "Expanded" else "Collapsed"
                                            }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = labelText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = wealthColors.onHeroCardMuted,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            Text(
                                                text = pillValueText,
                                                style = NumericTextStyles.badge,
                                                color = pnlColor,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            Icon(
                                                imageVector = Icons.Filled.KeyboardArrowDown,
                                                contentDescription = if (isHeroPnlExpanded) {
                                                    "Collapse P&L breakdown"
                                                } else {
                                                    "Expand P&L breakdown"
                                                },
                                                tint = wealthColors.onHeroCardMuted,
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .graphicsLayer { rotationZ = chevronRotation }
                                            )
                                        }
                                    }
                                } else {
                                    Surface(
                                        shape = RoundedCornerShape(10.dp),
                                        color = wealthColors.heroBadgeSurface,
                                        modifier = Modifier.testTag("hero_total_pnl_badge")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            Text(
                                                text = labelText,
                                                style = MaterialTheme.typography.labelSmall,
                                                color = wealthColors.onHeroCardMuted,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                            Text(
                                                text = pillValueText,
                                                style = NumericTextStyles.badge,
                                                color = pnlColor,
                                                maxLines = 1,
                                                softWrap = false
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        AnimatedVisibility(
                            visible = isHeroPnlExpanded && (heroPnl?.hasAnyBreakdown == true),
                            enter = expandVertically(tween(200)) + fadeIn(tween(180)),
                            exit = shrinkVertically(tween(180)) + fadeOut(tween(140))
                        ) {
                            heroPnl?.let { pnl ->
                                val showBreakdownToggle = pnl.hasSourceBreakdown && pnl.hasStatusBreakdown
                                val effectiveTab = when {
                                    showBreakdownToggle -> selectedHeroPnlTab
                                    pnl.hasSourceBreakdown -> HeroPnlBreakdownTab.SOURCE
                                    else -> HeroPnlBreakdownTab.STATUS
                                }
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = wealthColors.heroBadgeSurface,
                                    border = BorderStroke(1.dp, wealthColors.onHeroCard.copy(alpha = 0.08f)),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 10.dp)
                                        .testTag("hero_pnl_breakdown_panel")
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (showBreakdownToggle) {
                                            Surface(
                                                shape = RoundedCornerShape(10.dp),
                                                color = wealthColors.onHeroCard.copy(alpha = 0.07f),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .testTag("hero_pnl_breakdown_toggle")
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(3.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    HeroPnlBreakdownTab.entries.forEach { tab ->
                                                        val isSelected = effectiveTab == tab
                                                        Surface(
                                                            onClick = { selectedHeroPnlTab = tab },
                                                            shape = RoundedCornerShape(8.dp),
                                                            color = if (isSelected) {
                                                                wealthColors.onHeroCard.copy(alpha = 0.16f)
                                                            } else {
                                                                Color.Transparent
                                                            },
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .minimumInteractiveComponentSize()
                                                                .testTag(
                                                                    if (tab == HeroPnlBreakdownTab.SOURCE) {
                                                                        "hero_pnl_tab_source"
                                                                    } else {
                                                                        "hero_pnl_tab_status"
                                                                    }
                                                                )
                                                                .semantics {
                                                                    role = Role.Tab
                                                                    stateDescription = if (isSelected) "Selected" else "Not selected"
                                                                }
                                                        ) {
                                                            Box(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .padding(vertical = 8.dp, horizontal = 10.dp),
                                                                contentAlignment = Alignment.Center
                                                            ) {
                                                                Text(
                                                                    text = tab.label,
                                                                    style = MaterialTheme.typography.labelSmall.copy(
                                                                        letterSpacing = 0.4.sp
                                                                    ),
                                                                    color = if (isSelected) {
                                                                        wealthColors.onHeroCard
                                                                    } else {
                                                                        wealthColors.onHeroCardMuted
                                                                    },
                                                                    maxLines = 1,
                                                                    softWrap = false
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        if (effectiveTab == HeroPnlBreakdownTab.SOURCE &&
                                            pnl.hasSourceBreakdown &&
                                            pnl.assetGainDisplay != null &&
                                            pnl.fxGainDisplay != null
                                        ) {
                                            if (!showBreakdownToggle) {
                                                Text(
                                                    text = "BY SOURCE",
                                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                                                    color = wealthColors.onHeroCardMuted
                                                )
                                            }
                                            HeroPnlBreakdownRow(
                                                label = "Asset Price",
                                                amount = pnl.assetGainDisplay,
                                                percent = pnl.assetGainPercent,
                                                currencyCode = dashboard.displayCurrency.code,
                                                isHidden = dashboard.isBalanceHidden,
                                                testTag = "hero_asset_pnl_badge"
                                            )
                                            HeroPnlBreakdownRow(
                                                label = "FX",
                                                amount = pnl.fxGainDisplay,
                                                percent = pnl.fxGainPercent,
                                                currencyCode = dashboard.displayCurrency.code,
                                                isHidden = dashboard.isBalanceHidden,
                                                testTag = "hero_fx_pnl_badge"
                                            )
                                        } else if (pnl.hasStatusBreakdown && pnl.realizedGainDisplay != null) {
                                            if (!showBreakdownToggle) {
                                                Text(
                                                    text = "BY STATUS",
                                                    style = MaterialTheme.typography.labelSmall.copy(letterSpacing = 0.8.sp),
                                                    color = wealthColors.onHeroCardMuted
                                                )
                                            }
                                            HeroPnlBreakdownRow(
                                                label = "Unrealized",
                                                amount = pnl.unrealizedGainDisplay,
                                                percent = null,
                                                currencyCode = dashboard.displayCurrency.code,
                                                isHidden = dashboard.isBalanceHidden,
                                                testTag = "hero_unrealized_pnl_badge"
                                            )
                                            HeroPnlBreakdownRow(
                                                label = "Realized",
                                                amount = pnl.realizedGainDisplay,
                                                percent = null,
                                                currencyCode = dashboard.displayCurrency.code,
                                                isHidden = dashboard.isBalanceHidden,
                                                testTag = "hero_realized_pnl_badge"
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
        }

        // Empty State Onboarding Card
        if (dashboard.valuedHoldings.isEmpty()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .testTag("empty_portfolio_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        painter = painterResource(id = R.drawable.img_vault_empty_1795080059361),
                        contentDescription = stringResource(R.string.cd_empty_vault),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(168.dp),
                        contentScale = ContentScale.Crop
                    )

                    Column(modifier = Modifier.padding(20.dp)) {
                        Text(
                            text = "Build your live multi-asset ledger",
                            style = MaterialTheme.typography.headlineMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Track global stocks, ETFs, cash accounts, and commodities in one private vault—automatically converted to ${dashboard.displayCurrency.code}.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Button(
                            onClick = onAddHoldingClick,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .testTag("empty_add_first_button"),
                            shape = MaterialTheme.shapes.medium,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.primary
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Add Your First Holding")
                        }

                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "OR QUICK-ADD A SAMPLE POSITION",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            val quickPicks = remember {
                                listOf(
                                    CuratedAssets.presets.first { it.symbol == "VOO" } to 5.0,
                                    CuratedAssets.presets.first { it.symbol == "BBCA.JK" } to 1000.0,
                                    CuratedAssets.presets.first { it.symbol == "GC=F" } to 10.0,
                                    CuratedAssets.presets.first { it.symbol == "CASH-IDR" } to 25_000_000.0
                                )
                            }
                            quickPicks.forEach { (preset, qty) ->
                                AssistChip(
                                    onClick = { onQuickAddPreset(preset, qty) },
                                    label = {
                                        Text(
                                            text = "+ ${preset.symbol.removePrefix("CASH-")}",
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
            }
        } else {
            // Asset Allocation Card
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp)
                    .testTag("allocation_card"),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Asset Allocation",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        TextButton(
                            onClick = { showManageGroupsSheet = true },
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("manage_allocation_groups_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Tune,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text("Manage Groups")
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val isByClass = dashboard.allocationChartMode == AllocationChartMode.BY_CLASS
                        val isCustom = dashboard.allocationChartMode == AllocationChartMode.CUSTOM_GROUPS
                        FilterChip(
                            selected = isByClass,
                            onClick = { onSelectAllocationChartMode(AllocationChartMode.BY_CLASS) },
                            label = { Text("By Class") },
                            leadingIcon = if (isByClass) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            modifier = Modifier.testTag("allocation_mode_by_class")
                        )
                        FilterChip(
                            selected = isCustom,
                            onClick = { onSelectAllocationChartMode(AllocationChartMode.CUSTOM_GROUPS) },
                            label = {
                                val count = dashboard.customAllocationSlices.size
                                Text(if (count > 0) "Custom Groups ($count)" else "Custom Groups")
                            },
                            leadingIcon = if (isCustom) {
                                {
                                    Icon(
                                        imageVector = Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null,
                            modifier = Modifier.testTag("allocation_mode_custom_groups")
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    if (dashboard.allocationChartMode == AllocationChartMode.BY_CLASS) {
                        AdaptiveAllocationRow(
                            donut = {
                                AllocationDonutChart(
                                    slices = dashboard.allocationSlices,
                                    totalLabel = if (dashboard.allocationSlices.size == 1) "Class" else "Classes",
                                    chartSize = 116.dp,
                                    strokeWidth = 14.dp
                                )
                            },
                            legend = {
                                AllocationLegendColumn(
                                    slices = dashboard.allocationSlices,
                                    displayCurrencyCode = dashboard.displayCurrency.code,
                                    isBalanceHidden = dashboard.isBalanceHidden,
                                    wealthColors = wealthColors,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        )
                    } else if (dashboard.customAllocationSlices.isEmpty()) {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Text(
                                    text = if (dashboard.customAllocationGroups.isEmpty()) {
                                        "No custom allocation groups yet"
                                    } else {
                                        "No holdings assigned to custom groups"
                                    },
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (dashboard.customAllocationGroups.isEmpty()) {
                                        "Create groups and assign holdings to view a custom grouped pie chart. Unassigned assets stay hidden."
                                    } else {
                                        "Assign at least one holding in Manage Groups to draw your custom pie chart. Unassigned assets stay hidden."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = { showManageGroupsSheet = true },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("empty_custom_groups_cta")
                                ) {
                                    Text(
                                        if (dashboard.customAllocationGroups.isEmpty()) "Create Groups" else "Assign Holdings"
                                    )
                                }
                            }
                        }
                    } else {
                        AdaptiveAllocationRow(
                            donut = {
                                CustomAllocationDonutChart(
                                    slices = dashboard.customAllocationSlices,
                                    totalLabel = if (dashboard.customAllocationSlices.size == 1) "Group" else "Groups",
                                    chartSize = 116.dp,
                                    strokeWidth = 14.dp
                                )
                            },
                            legend = {
                                CustomAllocationLegendColumn(
                                    slices = dashboard.customAllocationSlices,
                                    displayCurrencyCode = dashboard.displayCurrency.code,
                                    isBalanceHidden = dashboard.isBalanceHidden,
                                    wealthColors = wealthColors,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        )
                        if (dashboard.unassignedHoldingsCount > 0) {
                            Spacer(modifier = Modifier.height(10.dp))
                            val hiddenWord = if (dashboard.unassignedHoldingsCount == 1) "holding" else "holdings"
                            val groupedTotalText = CurrencyFormatter.formatCompact(
                                amount = dashboard.assignedCustomHoldingsTotalDisplay,
                                currencyCode = dashboard.displayCurrency.code,
                                isHidden = dashboard.isBalanceHidden
                            )
                            Text(
                                text = "${dashboard.unassignedHoldingsCount} unassigned $hiddenWord hidden · Grouped total: $groupedTotalText",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Total Asset Movement or Return Preview Card
            if (previewTimelineValues.isNotEmpty() || movement.isLoading) {
                Surface(
                    onClick = onViewMovement,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 760.dp)
                        .testTag("net_worth_trend_card"),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when {
                                        !isOverviewReturnMode -> "Total Asset Movement"
                                        movement.coversSinceInception -> "Total Profit & Loss"
                                        else -> "Range Profit & Loss Change (${movement.timeframe.label})"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val effectiveReturnMode = dashboard.effectiveReturnCalculationMode
                                val periodLabel = remember(
                                    isOverviewReturnMode,
                                    effectiveReturnMode,
                                    movement.totalTimeline,
                                    movement.pnlTimeline,
                                    movement.timeframe,
                                    movement.respectBuyDates,
                                    movement.coversSinceInception,
                                    movement.periodChangePercent,
                                    movement.latestTotalReturnDisplay,
                                    movement.latestRealizedPnlDisplay,
                                    movement.latestReturnPercent,
                                    dashboard.displayCurrency.code,
                                    dashboard.isBalanceHidden,
                                    dashboard.totalUnrealizedGainDisplay,
                                    dashboard.totalUnrealizedGainPercent,
                                    previewTimelineValues.size
                                ) {
                                    if (isOverviewReturnMode) {
                                        if (movement.coversSinceInception &&
                                            (movement.pnlTimeline.isNotEmpty() || movement.latestTotalReturnDisplay != 0.0)
                                        ) {
                                            val amountTxt = CurrencyFormatter.formatCompact(
                                                amount = movement.latestTotalReturnDisplay,
                                                currencyCode = dashboard.displayCurrency.code,
                                                isHidden = dashboard.isBalanceHidden,
                                                showSign = true
                                            )
                                            if (kotlin.math.abs(movement.latestRealizedPnlDisplay) > 0.005) {
                                                val realTxt = CurrencyFormatter.formatCompact(
                                                    amount = movement.latestRealizedPnlDisplay,
                                                    currencyCode = dashboard.displayCurrency.code,
                                                    isHidden = dashboard.isBalanceHidden,
                                                    showSign = true
                                                )
                                                "$amountTxt (${CurrencyFormatter.formatPercent(movement.latestReturnPercent)}) · Incl. $realTxt realized"
                                            } else {
                                                "$amountTxt (${CurrencyFormatter.formatPercent(movement.latestReturnPercent)})"
                                            }
                                        } else if (!movement.coversSinceInception && movement.pnlTimeline.size >= 2) {
                                            val firstPoint = movement.pnlTimeline.first()
                                            val lastPoint = movement.pnlTimeline.last()
                                            val pnlWindow = lastPoint.totalReturnDisplay - firstPoint.totalReturnDisplay
                                            val windowReturnPct = if (effectiveReturnMode == com.example.domain.model.ReturnCalculationMode.TWR) {
                                                val startFactor = firstPoint.periodTwrIndexAtPoint
                                                val endFactor = lastPoint.periodTwrIndexAtPoint
                                                if (startFactor > 1e-8) {
                                                    ((endFactor / startFactor) - 1.0) * 100.0
                                                } else 0.0
                                            } else {
                                                val firstVal = movement.totalTimeline.firstOrNull { it.value > 0.0 }?.value
                                                    ?: movement.totalTimeline.firstOrNull()?.value
                                                    ?: 0.0
                                                if (firstVal > 0.0) (pnlWindow / firstVal) * 100.0 else 0.0
                                            }
                                            val amountTxt = CurrencyFormatter.formatCompact(
                                                amount = pnlWindow,
                                                currencyCode = dashboard.displayCurrency.code,
                                                isHidden = dashboard.isBalanceHidden,
                                                showSign = true
                                            )
                                            "$amountTxt (${CurrencyFormatter.formatPercent(windowReturnPct)}) · Range change"
                                        } else {
                                            val gain = dashboard.totalUnrealizedGainDisplay
                                            if (gain != null) {
                                                val amountTxt = CurrencyFormatter.formatCompact(
                                                    amount = gain,
                                                    currencyCode = dashboard.displayCurrency.code,
                                                    isHidden = dashboard.isBalanceHidden,
                                                    showSign = true
                                                )
                                                "$amountTxt (${CurrencyFormatter.formatPercent(dashboard.totalUnrealizedGainPercent ?: 0.0)})"
                                            } else {
                                                "Current Total P&L"
                                            }
                                        }
                                    } else if (movement.totalTimeline.size >= 2) {
                                        if (movement.respectBuyDates) {
                                            "${movement.timeframe.label} · Trade history"
                                        } else {
                                            "${movement.timeframe.label} · ${CurrencyFormatter.formatPercent(movement.periodChangePercent)}"
                                        }
                                    } else {
                                        "${previewTimelineValues.size} snapshots"
                                    }
                                }
                                val fxModeSuffix = if (movement.ignoreFxChangesInGraph || dashboard.ignoreFxChangesInGraph) {
                                    " · Fixed FX"
                                } else ""
                                val showInceptionDate = movement.isClampedToInception &&
                                    !isOverviewReturnMode &&
                                    movement.inceptionMillis != null
                                val inceptionSuffix = if (showInceptionDate && movement.inceptionMillis != null) {
                                    " · Since ${CurrencyFormatter.formatDate(movement.inceptionMillis)}"
                                } else ""
                                Text(
                                    text = "$periodLabel$inceptionSuffix$fxModeSuffix",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = onViewMovement,
                                modifier = Modifier.testTag("overview_compare_assets_button")
                            ) {
                                Text("Compare Assets")
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(10.dp))
                        val first = previewTimelineValues.firstOrNull() ?: 0.0
                        val last = previewTimelineValues.lastOrNull() ?: 0.0
                        val trendColor = when {
                            isOverviewReturnMode -> {
                                val metric = if (movement.coversSinceInception || movement.pnlTimeline.size < 2) {
                                    movement.latestTotalReturnDisplay
                                } else {
                                    (movement.pnlTimeline.lastOrNull()?.totalReturnDisplay ?: 0.0) -
                                        (movement.pnlTimeline.firstOrNull()?.totalReturnDisplay ?: 0.0)
                                }
                                if (metric >= 0.0) wealthColors.gain else wealthColors.loss
                            }
                            movement.respectBuyDates -> MaterialTheme.colorScheme.primary
                            last >= first -> wealthColors.gain
                            else -> wealthColors.loss
                        }
                        TrendAreaChart(
                            points = previewTimelineValues,
                            lineColor = trendColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(110.dp)
                        )
                    }
                }
            }

            // Top Holdings Section
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 760.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Top Holdings",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onBackground
                )
                TextButton(
                    onClick = onViewAllHoldings,
                    modifier = Modifier.testTag("view_all_holdings_button")
                ) {
                    Text("See all (${dashboard.valuedHoldings.size})")
                    Spacer(modifier = Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            for (item in topHoldings) {
                key(item.holding.id) {
                    val handleClick = remember(item, onHoldingClick) { { onHoldingClick(item) } }
                    HoldingLedgerCard(
                        item = item,
                        displayCurrency = dashboard.displayCurrency,
                        isBalanceHidden = dashboard.isBalanceHidden,
                        useCompactNumbers = dashboard.useCompactNumbers,
                        showPnlOnCards = dashboard.showPnlOnCards,
                        returnCalculationMode = dashboard.effectiveReturnCalculationMode,
                        onClick = handleClick,
                        modifier = Modifier.widthIn(max = 760.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(72.dp))
        }
        }
    }

    if (showManageGroupsSheet) {
        ManageAllocationGroupsSheet(
            groups = dashboard.customAllocationGroups,
            valuedHoldings = dashboard.valuedHoldings,
            displayCurrency = dashboard.displayCurrency,
            isBalanceHidden = dashboard.isBalanceHidden,
            onCreateGroup = onCreateCustomGroup,
            onUpdateGroup = onUpdateCustomGroup,
            onDeleteGroup = onDeleteCustomGroup,
            onToggleHoldingInGroup = onToggleHoldingInCustomGroup,
            onDismiss = { showManageGroupsSheet = false }
        )
    }
}

@Composable
private fun AdaptiveAllocationRow(
    donut: @Composable () -> Unit,
    legend: @Composable () -> Unit,
    modifier: Modifier = Modifier
) {
    Layout(
        modifier = modifier.fillMaxWidth(),
        content = {
            Box { donut() }
            Box { legend() }
        }
    ) { measurables, constraints ->
        val compactBreakpointPx = 310.dp.roundToPx()
        val gapPx = 14.dp.roundToPx()
        val isCompact = constraints.maxWidth < compactBreakpointPx

        if (isCompact) {
            val donutPlaceable = measurables[0].measure(constraints.copy(minWidth = 0))
            val legendPlaceable = measurables[1].measure(
                Constraints(
                    minWidth = constraints.maxWidth,
                    maxWidth = constraints.maxWidth,
                    minHeight = 0,
                    maxHeight = constraints.maxHeight
                )
            )
            val totalHeight = donutPlaceable.height + gapPx + legendPlaceable.height
            layout(constraints.maxWidth, totalHeight) {
                val donutX = ((constraints.maxWidth - donutPlaceable.width) / 2).coerceAtLeast(0)
                donutPlaceable.placeRelative(donutX, 0)
                legendPlaceable.placeRelative(0, donutPlaceable.height + gapPx)
            }
        } else {
            val donutPlaceable = measurables[0].measure(constraints.copy(minWidth = 0))
            val remainingWidth = (constraints.maxWidth - donutPlaceable.width - gapPx).coerceAtLeast(0)
            val legendPlaceable = measurables[1].measure(
                Constraints(
                    minWidth = remainingWidth,
                    maxWidth = remainingWidth,
                    minHeight = 0,
                    maxHeight = constraints.maxHeight
                )
            )
            val totalHeight = maxOf(donutPlaceable.height, legendPlaceable.height)
            layout(constraints.maxWidth, totalHeight) {
                val donutY = (totalHeight - donutPlaceable.height) / 2
                val legendY = (totalHeight - legendPlaceable.height) / 2
                donutPlaceable.placeRelative(0, donutY)
                legendPlaceable.placeRelative(donutPlaceable.width + gapPx, legendY)
            }
        }
    }
}

@Composable
private fun RefreshIconButton(
    isRefreshing: Boolean,
    onClick: () -> Unit
) {
    val rotationState = if (isRefreshing) {
        val spinTransition = rememberInfiniteTransition(label = "refresh_spin")
        spinTransition.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "spin_deg"
        )
    } else {
        null
    }

    IconButton(
        onClick = onClick,
        modifier = Modifier
            .testTag("refresh_prices_button")
            .minimumInteractiveComponentSize()
    ) {
        Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = stringResource(R.string.cd_refresh_prices),
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.graphicsLayer {
                rotationZ = rotationState?.value ?: 0f
            }
        )
    }
}

@Composable
private fun AllocationLegendColumn(
    slices: List<com.example.domain.model.AllocationSlice>,
    displayCurrencyCode: String,
    isBalanceHidden: Boolean,
    wealthColors: com.example.ui.theme.WealthExtendedColors,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        slices.forEach { slice ->
            val dotColor = colorForAssetClass(slice.assetClass, wealthColors)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = slice.assetClass.displayName,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${CurrencyFormatter.formatOneDecimal(slice.percentage)}%",
                        style = NumericTextStyles.badge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Text(
                    text = CurrencyFormatter.formatCompact(
                        amount = slice.valueDisplay,
                        currencyCode = displayCurrencyCode,
                        isHidden = isBalanceHidden
                    ),
                    style = NumericTextStyles.subAmount,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 16.dp)
                )
            }
        }
    }
}

@Composable
private fun CustomAllocationLegendColumn(
    slices: List<CustomAllocationSlice>,
    displayCurrencyCode: String,
    isBalanceHidden: Boolean,
    wealthColors: com.example.ui.theme.WealthExtendedColors,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        slices.forEach { slice ->
            val dotColor = wealthColors.customGroupColor(slice.colorIndex)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(9.dp)
                                .clip(CircleShape)
                                .background(dotColor)
                        )
                        Text(
                            text = slice.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        Text(
                            text = "(${slice.holdingCount})",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${CurrencyFormatter.formatOneDecimal(slice.percentage)}%",
                        style = NumericTextStyles.badge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        softWrap = false
                    )
                }
                Text(
                    text = CurrencyFormatter.formatCompact(
                        amount = slice.valueDisplay,
                        currencyCode = displayCurrencyCode,
                        isHidden = isBalanceHidden
                    ),
                    style = NumericTextStyles.subAmount,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(start = 16.dp)
                )
            }
        }
    }
}

private enum class HeroPnlBreakdownTab(val label: String) {
    SOURCE("By Source"),
    STATUS("By Status")
}

@Composable
private fun HeroPnlBreakdownRow(
    label: String,
    amount: Double,
    percent: Double?,
    currencyCode: String,
    isHidden: Boolean,
    testTag: String
) {
    val wealthColors = LocalWealthColors.current
    val valueColor = if (amount >= 0.0) wealthColors.heroBadgeGain else wealthColors.heroBadgeLoss
    val pctSuffix = percent?.let { " (${CurrencyFormatter.formatPercent(it)})" } ?: ""
    val valueText = "${
        CurrencyFormatter.formatAmount(
            amount = amount,
            currencyCode = currencyCode,
            isHidden = isHidden,
            showSign = true
        )
    }$pctSuffix"

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = wealthColors.onHeroCardMuted,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = valueText,
            style = NumericTextStyles.badge,
            color = valueColor,
            maxLines = 1,
            softWrap = false
        )
    }
}

internal data class OverviewHeroPnlSnapshot(
    val totalGainDisplay: Double,
    val headlineGainPercent: Double?,
    val unrealizedGainDisplay: Double,
    val realizedGainDisplay: Double?,
    val assetGainDisplay: Double?,
    val fxGainDisplay: Double?,
    val assetGainPercent: Double?,
    val fxGainPercent: Double?,
    val isWindowScopedTwr: Boolean,
    val includesRealized: Boolean
) {
    val hasStatusBreakdown: Boolean
        get() = includesRealized && realizedGainDisplay != null
    val hasSourceBreakdown: Boolean
        get() = assetGainDisplay != null && fxGainDisplay != null
    val hasAnyBreakdown: Boolean
        get() = hasStatusBreakdown || hasSourceBreakdown
}

internal fun resolveOverviewHeroPnl(
    dashboard: PortfolioDashboardData,
    movement: PortfolioMovementData
): OverviewHeroPnlSnapshot? {
    val activeReturnMode = dashboard.effectiveReturnCalculationMode
    val (heroTwrPct, isWindowScopedTwr) = resolveOverviewHeroTwrPercent(dashboard, movement)
    val useLiveTwrHeadline = activeReturnMode == ReturnCalculationMode.TWR &&
        !movement.isLoading &&
        movement.pnlTimeline.isNotEmpty()

    val hasRealized = kotlin.math.abs(dashboard.totalRealizedGainDisplay) > 0.005 ||
        dashboard.totalRealizedCostBasisDisplay > 0.0
    if (!dashboard.includeRealizedPnlInOverview || !hasRealized) {
        val totalGain = dashboard.totalUnrealizedGainDisplay ?: return null
        val headlineGainPct = if (activeReturnMode == ReturnCalculationMode.TWR) {
            heroTwrPct
        } else {
            dashboard.totalUnrealizedGainPercent
        }
        val showAttribution = dashboard.totalUnrealizedFxGainDisplay != null &&
            dashboard.totalUnrealizedAssetGainDisplay != null
        val assetGain = if (showAttribution) dashboard.totalUnrealizedAssetGainDisplay else null
        val fxGain = if (showAttribution) dashboard.totalUnrealizedFxGainDisplay else null
        val (assetPct, fxPct) = if (showAttribution && assetGain != null && fxGain != null) {
            if (useLiveTwrHeadline) {
                PortfolioRepository.computeProportionalTwrBreakdown(
                    headlineTwrPct = headlineGainPct,
                    totalPnl = totalGain,
                    assetPnl = assetGain,
                    fxPnl = fxGain
                )
            } else {
                dashboard.totalUnrealizedAssetGainPercent to dashboard.totalUnrealizedFxGainPercent
            }
        } else {
            null to null
        }
        return OverviewHeroPnlSnapshot(
            totalGainDisplay = totalGain,
            headlineGainPercent = headlineGainPct,
            unrealizedGainDisplay = totalGain,
            realizedGainDisplay = null,
            assetGainDisplay = assetGain,
            fxGainDisplay = fxGain,
            assetGainPercent = assetPct,
            fxGainPercent = fxPct,
            isWindowScopedTwr = isWindowScopedTwr,
            includesRealized = false
        )
    }

    val unrealTotal = dashboard.totalUnrealizedGainDisplay ?: 0.0
    val combinedTotal = unrealTotal + dashboard.totalRealizedGainDisplay
    val combinedCostDenom = (
        dashboard.totalOpenCostBasisDisplay +
            dashboard.totalRealizedCostBasisDisplay -
            dashboard.settledForeignCashCostDisplay
        ).coerceAtLeast(0.0)
    val headlineGainPct = if (activeReturnMode == ReturnCalculationMode.TWR) {
        if (useLiveTwrHeadline) heroTwrPct
        else if (combinedCostDenom > 0.0) (combinedTotal / combinedCostDenom) * 100.0
        else dashboard.totalUnrealizedGainPercent
    } else {
        if (combinedCostDenom > 0.0) (combinedTotal / combinedCostDenom) * 100.0 else null
    }

    val showAttribution = dashboard.totalUnrealizedFxGainDisplay != null ||
        dashboard.hasForeignRealized ||
        kotlin.math.abs(dashboard.totalRealizedFxGainDisplay) > 0.005
    val assetGain = if (showAttribution) {
        (dashboard.totalUnrealizedAssetGainDisplay ?: unrealTotal) + dashboard.totalRealizedAssetGainDisplay
    } else null
    val fxGain = if (showAttribution) {
        (dashboard.totalUnrealizedFxGainDisplay ?: 0.0) + dashboard.totalRealizedFxGainDisplay
    } else null
    val (assetPct, fxPct) = if (showAttribution && assetGain != null && fxGain != null) {
        if (activeReturnMode == ReturnCalculationMode.TWR && useLiveTwrHeadline) {
            PortfolioRepository.computeProportionalTwrBreakdown(
                headlineTwrPct = headlineGainPct,
                totalPnl = combinedTotal,
                assetPnl = assetGain,
                fxPnl = fxGain
            )
        } else if (combinedCostDenom > 0.0) {
            ((assetGain / combinedCostDenom) * 100.0) to ((fxGain / combinedCostDenom) * 100.0)
        } else {
            null to null
        }
    } else {
        null to null
    }

    val includesRealized = kotlin.math.abs(dashboard.totalRealizedGainDisplay) > 0.005
    return OverviewHeroPnlSnapshot(
        totalGainDisplay = combinedTotal,
        headlineGainPercent = headlineGainPct,
        unrealizedGainDisplay = unrealTotal,
        realizedGainDisplay = if (includesRealized) dashboard.totalRealizedGainDisplay else null,
        assetGainDisplay = assetGain,
        fxGainDisplay = fxGain,
        assetGainPercent = assetPct,
        fxGainPercent = fxPct,
        isWindowScopedTwr = isWindowScopedTwr,
        includesRealized = includesRealized
    )
}

internal fun resolveOverviewHeroTwrPercent(
    dashboard: PortfolioDashboardData,
    movement: PortfolioMovementData
): Pair<Double?, Boolean> {
    if (dashboard.effectiveReturnCalculationMode != ReturnCalculationMode.TWR ||
        movement.isLoading ||
        movement.pnlTimeline.isEmpty()
    ) {
        return dashboard.totalUnrealizedGainPercent to false
    }
    if (movement.coversSinceInception) {
        return movement.latestReturnPercent to false
    }
    if (movement.pnlTimeline.size >= 2) {
        val first = movement.pnlTimeline.first()
        val last = movement.pnlTimeline.last()
        val windowPct = if (first.periodTwrIndexAtPoint > 1e-8) {
            ((last.periodTwrIndexAtPoint / first.periodTwrIndexAtPoint) - 1.0) * 100.0
        } else {
            0.0
        }
        return windowPct to true
    }
    return movement.latestReturnPercent to false
}
