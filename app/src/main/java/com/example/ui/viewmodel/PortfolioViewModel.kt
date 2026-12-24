package com.example.ui.viewmodel

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.Immutable
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.backup.BackupPreview
import com.example.data.local.AppLockConfig
import com.example.data.repository.PortfolioRepository
import com.example.domain.model.AssetClass
import com.example.domain.model.AssetPreset
import com.example.domain.model.ChartExtendedHoursOverlay
import com.example.domain.model.ChartTimeframe
import com.example.domain.model.ChartTimezoneMode
import com.example.domain.model.HistoricalPoint
import com.example.domain.model.HistoryFilterType
import com.example.domain.model.Holding
import com.example.domain.model.MovementGraphMode
import com.example.domain.model.PortfolioDashboardData
import com.example.domain.model.PortfolioHistorySummary
import com.example.domain.model.PortfolioMovementData
import com.example.domain.model.RefreshInterval
import com.example.domain.model.ReturnCalculationMode
import com.example.domain.model.SearchSuggestion
import com.example.domain.model.SortOption
import com.example.domain.model.SupportedCurrency
import com.example.domain.model.ThemeMode
import com.example.domain.model.ValuedHolding

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

@Immutable
sealed interface PortfolioContentState {
    data object Loading : PortfolioContentState
    @Immutable
    data class Ready(
        val dashboard: PortfolioDashboardData,
        val filteredHoldings: List<ValuedHolding>,
        val selectedFilter: AssetClass?,
        val sortOption: SortOption,
        val holdingsSearchQuery: String
    ) : PortfolioContentState
}

@Immutable
data class HoldingDetailState(
    val holdingId: Long,
    val timeframe: ChartTimeframe = ChartTimeframe.MONTH,
    val chartPoints: List<HistoricalPoint> = emptyList(),
    val extendedHoursOverlay: ChartExtendedHoursOverlay? = null,
    val exchangeTimezoneName: String? = null,
    val isLoadingChart: Boolean = false
)

class PortfolioViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = PortfolioRepository.getInstance(application)

    private val _selectedFilter = MutableStateFlow<AssetClass?>(null)
    private val _sortOption = MutableStateFlow(SortOption.VALUE_DESC)
    private val _holdingsSearchQuery = MutableStateFlow("")
    private val _isRefreshing = MutableStateFlow(false)
    val isRefreshing: StateFlow<Boolean> = _isRefreshing.asStateFlow()

    private val _searchSuggestions = MutableStateFlow(
        com.example.util.CuratedAssets.presets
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
    )
    val searchSuggestions: StateFlow<List<SearchSuggestion>> = _searchSuggestions.asStateFlow()

    private val _isSearchingSymbol = MutableStateFlow(false)
    val isSearchingSymbol: StateFlow<Boolean> = _isSearchingSymbol.asStateFlow()

    private val _detailState = MutableStateFlow<HoldingDetailState?>(null)
    val detailState: StateFlow<HoldingDetailState?> = _detailState.asStateFlow()

    private val _movementState = MutableStateFlow(PortfolioMovementData(isLoading = true))
    val movementState: StateFlow<PortfolioMovementData> = _movementState.asStateFlow()

    private val _historyFilter = MutableStateFlow(HistoryFilterType.ALL)
    val historyFilter: StateFlow<HistoryFilterType> = _historyFilter.asStateFlow()

    private val _historySearchQuery = MutableStateFlow("")
    val historySearchQuery: StateFlow<String> = _historySearchQuery.asStateFlow()

    val historySummary: StateFlow<PortfolioHistorySummary> = repository.historySummaryFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PortfolioHistorySummary()
    )

    val historicalFxRatesPerUsd: StateFlow<Map<String, List<HistoricalPoint>>> =
        repository.historicalFxRatesFlow.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = emptyMap()
        )

    val singleBuyCustomFxRates: StateFlow<Map<Long, Double>> = combine(
        repository.transactionsFlow,
        repository.dashboardFlow
    ) { txs, dash ->
        val displayCode = dash.displayCurrency.code
        txs.filter { it.holdingId != null }
            .groupBy { it.holdingId!! }
            .mapNotNull { (holdingId, list) ->
                val single = list.singleOrNull() ?: return@mapNotNull null
                if (single.type == com.example.domain.model.TransactionType.BUY &&
                    single.counterCurrency.equals(displayCode, ignoreCase = true) &&
                    single.counterAmount != null && single.counterAmount > 0.0 &&
                    single.totalAmountNative > 0.0
                ) {
                    holdingId to (single.counterAmount / single.totalAmountNative)
                } else {
                    null
                }
            }
            .toMap()
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = emptyMap()
    )

    val appLockConfig: StateFlow<AppLockConfig> = repository.appLockConfigFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = AppLockConfig()
    )

    private val _isAppUnlocked = MutableStateFlow(false)
    val isAppUnlocked: StateFlow<Boolean> = _isAppUnlocked.asStateFlow()

    private val _isForegroundActive = MutableStateFlow(true)

    private val _pinError = MutableStateFlow<String?>(null)
    val pinError: StateFlow<String?> = _pinError.asStateFlow()

    private val _failedPinAttempts = MutableStateFlow(0)
    val failedPinAttempts: StateFlow<Int> = _failedPinAttempts.asStateFlow()

    private val _pinLockoutRemainingSeconds = MutableStateFlow(0)
    val pinLockoutRemainingSeconds: StateFlow<Int> = _pinLockoutRemainingSeconds.asStateFlow()

    private val _snackbarEvents = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val snackbarEvents: SharedFlow<String> = _snackbarEvents.asSharedFlow()

    private val _isBackupBusy = MutableStateFlow(false)
    val isBackupBusy: StateFlow<Boolean> = _isBackupBusy.asStateFlow()

    private val _pendingRestorePreview = MutableStateFlow<BackupPreview?>(null)
    val pendingRestorePreview: StateFlow<BackupPreview?> = _pendingRestorePreview.asStateFlow()

    private var symbolSearchJob: Job? = null
    private var movementJob: Job? = null
    private var detailChartJob: Job? = null
    private var pinLockoutJob: Job? = null
    private var hasUserOverriddenMovementTimeframe = false

    val uiState: StateFlow<PortfolioContentState> = combine(
        repository.dashboardFlow,
        _selectedFilter,
        _sortOption,
        _holdingsSearchQuery
    ) { dashboard, filter, sort, query ->
        val filtered = dashboard.valuedHoldings
            .filter { item ->
                val matchesClass = filter == null || item.holding.assetClass == filter
                val q = query.trim()
                val matchesQuery = q.isEmpty() ||
                    item.holding.symbol.contains(q, ignoreCase = true) ||
                    item.holding.name.contains(q, ignoreCase = true) ||
                    item.holding.accountLabel.contains(q, ignoreCase = true)
                matchesClass && matchesQuery
            }
            .let { list ->
                when (sort) {
                    SortOption.VALUE_DESC -> list.sortedByDescending { it.totalValueDisplay }
                    SortOption.CHANGE_DESC -> list.sortedByDescending { it.dayChangePercent }
                    SortOption.NAME_ASC -> list.sortedBy { it.holding.symbol }
                }
            }

        PortfolioContentState.Ready(
            dashboard = dashboard,
            filteredHoldings = filtered,
            selectedFilter = filter,
            sortOption = sort,
            holdingsSearchQuery = query
        )
    }.flowOn(Dispatchers.Default).stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = PortfolioContentState.Loading
    )

    init {
        viewModelScope.launch { repository.ensureInitialTransactionsSeeded() }
        // Stagger silent background sync so the cached portfolio renders instantly on frame 1 without I/O contention
        viewModelScope.launch {
            delay(500L)
            refreshMarketData(silent = true)
        }
        startAutoRefreshLoop()
        observePortfolioChangesForMovement()
    }

    private data class HoldingReloadSig(
        val id: Long,
        val quantity: Double,
        val averageCostPerUnit: Double?,
        val buyDateMillis: Long?
    )

    private data class TxReloadSig(
        val id: Long,
        val type: com.example.domain.model.TransactionType,
        val quantity: Double,
        val unitPriceNative: Double,
        val timestampMillis: Long,
        val counterCurrency: String?,
        val counterAmount: Double?
    )

    private data class MovementReloadKey(
        val currency: SupportedCurrency,
        val holdingSignature: List<HoldingReloadSig>,
        val txSignature: List<TxReloadSig>,
        val hasData: Boolean,
        val includeExtendedHours: Boolean,
        val returnCalculationMode: ReturnCalculationMode,
        val ignoreFxChangesInGraph: Boolean,
        val includeRealizedPnl: Boolean,
        val defaultTimeframe: ChartTimeframe,
        val usdToDisplayRate: Double,
        val historicalFxSignature: Map<String, Pair<Int, Long>>
    )

    @OptIn(FlowPreview::class)
    private fun observePortfolioChangesForMovement() {
        viewModelScope.launch {
            combine(
                repository.dashboardFlow,
                repository.transactionsFlow,
                repository.historicalFxRatesFlow
            ) { dash, txs, histFx ->
                MovementReloadKey(
                    currency = dash.displayCurrency,
                    holdingSignature = dash.valuedHoldings.map {
                        HoldingReloadSig(
                            id = it.holding.id,
                            quantity = it.holding.quantity,
                            averageCostPerUnit = it.holding.averageCostPerUnit,
                            buyDateMillis = it.holding.buyDateMillis
                        )
                    },
                    txSignature = txs.map {
                        TxReloadSig(
                            id = it.id,
                            type = it.type,
                            quantity = it.quantity,
                            unitPriceNative = it.unitPriceNative,
                            timestampMillis = it.timestampMillis,
                            counterCurrency = it.counterCurrency,
                            counterAmount = it.counterAmount
                        )
                    },
                    hasData = dash.valuedHoldings.isNotEmpty() || txs.isNotEmpty(),
                    includeExtendedHours = dash.showExtendedHoursPrice,
                    returnCalculationMode = dash.effectiveReturnCalculationMode,
                    ignoreFxChangesInGraph = dash.ignoreFxChangesInGraph,
                    includeRealizedPnl = dash.includeRealizedPnlInOverview,
                    defaultTimeframe = dash.defaultChartTimeframe,
                    usdToDisplayRate = dash.usdToDisplayRate,
                    historicalFxSignature = histFx.mapValues { (_, pts) ->
                        pts.size to (pts.lastOrNull()?.timestampSec ?: 0L)
                    }
                )
            }
                .distinctUntilChanged()
                .debounce(180L)
                .flowOn(Dispatchers.Default)
                .collectLatest { key ->
                    val current = _movementState.value
                    val targetTimeframe = if (hasUserOverriddenMovementTimeframe) {
                        current.timeframe
                    } else {
                        key.defaultTimeframe
                    }
                    if (key.hasData) {
                        loadMovement(
                            timeframe = targetTimeframe,
                            graphMode = current.graphMode,
                            respectBuyDates = current.respectBuyDates,
                            displayCurrency = key.currency,
                            includeExtendedHours = key.includeExtendedHours,
                            returnCalculationMode = key.returnCalculationMode,
                            ignoreFxChangesInGraph = key.ignoreFxChangesInGraph,
                            includeRealizedPnl = key.includeRealizedPnl
                        )
                    } else {
                        _movementState.value = PortfolioMovementData(
                            timeframe = targetTimeframe,
                            graphMode = current.graphMode,
                            respectBuyDates = current.respectBuyDates,
                            returnCalculationMode = key.returnCalculationMode,
                            useMoneyWeightedReturn = key.returnCalculationMode == ReturnCalculationMode.MWR,
                            ignoreFxChangesInGraph = key.ignoreFxChangesInGraph,
                            includeRealizedPnl = key.includeRealizedPnl,
                            hasAnyBuyDates = false,
                            isLoading = false
                        )
                    }
                }
        }
    }

    fun selectMovementTimeframe(timeframe: ChartTimeframe) {
        hasUserOverriddenMovementTimeframe = true
        val current = _movementState.value
        val dash = (uiState.value as? PortfolioContentState.Ready)?.dashboard
        loadMovement(
            timeframe = timeframe,
            graphMode = current.graphMode,
            respectBuyDates = current.respectBuyDates,
            displayCurrency = dash?.displayCurrency ?: SupportedCurrency.IDR,
            includeExtendedHours = dash?.showExtendedHoursPrice ?: false,
            returnCalculationMode = dash?.effectiveReturnCalculationMode ?: ReturnCalculationMode.MWR,
            ignoreFxChangesInGraph = dash?.ignoreFxChangesInGraph ?: false,
            includeRealizedPnl = dash?.includeRealizedPnlInOverview ?: false
        )
    }

    fun selectMovementGraphMode(mode: MovementGraphMode) {
        _movementState.value = _movementState.value.copy(graphMode = mode)
    }

    fun toggleRespectBuyDates() {
        val current = _movementState.value
        val dash = (uiState.value as? PortfolioContentState.Ready)?.dashboard
        loadMovement(
            timeframe = current.timeframe,
            graphMode = current.graphMode,
            respectBuyDates = !current.respectBuyDates,
            displayCurrency = dash?.displayCurrency ?: SupportedCurrency.IDR,
            includeExtendedHours = dash?.showExtendedHoursPrice ?: false,
            returnCalculationMode = dash?.effectiveReturnCalculationMode ?: ReturnCalculationMode.MWR,
            ignoreFxChangesInGraph = dash?.ignoreFxChangesInGraph ?: false,
            includeRealizedPnl = dash?.includeRealizedPnlInOverview ?: false
        )
    }

    fun refreshMovement() {
        val current = _movementState.value
        val dash = (uiState.value as? PortfolioContentState.Ready)?.dashboard
        loadMovement(
            timeframe = current.timeframe,
            graphMode = current.graphMode,
            respectBuyDates = current.respectBuyDates,
            displayCurrency = dash?.displayCurrency ?: SupportedCurrency.IDR,
            includeExtendedHours = dash?.showExtendedHoursPrice ?: false,
            returnCalculationMode = dash?.effectiveReturnCalculationMode ?: ReturnCalculationMode.MWR,
            ignoreFxChangesInGraph = dash?.ignoreFxChangesInGraph ?: false,
            includeRealizedPnl = dash?.includeRealizedPnlInOverview ?: false,
            forceRefresh = true
        )
    }

    private fun loadMovement(
        timeframe: ChartTimeframe,
        graphMode: MovementGraphMode,
        respectBuyDates: Boolean,
        displayCurrency: SupportedCurrency,
        includeExtendedHours: Boolean,
        returnCalculationMode: ReturnCalculationMode,
        ignoreFxChangesInGraph: Boolean,
        includeRealizedPnl: Boolean,
        forceRefresh: Boolean = false
    ) {
        movementJob?.cancel()
        movementJob = viewModelScope.launch {
            _movementState.value = _movementState.value.copy(
                timeframe = timeframe,
                graphMode = graphMode,
                respectBuyDates = respectBuyDates,
                returnCalculationMode = returnCalculationMode,
                useMoneyWeightedReturn = returnCalculationMode == ReturnCalculationMode.MWR,
                ignoreFxChangesInGraph = ignoreFxChangesInGraph,
                includeRealizedPnl = includeRealizedPnl,
                isLoading = true,
                errorMessage = null
            )
            val data = repository.fetchPortfolioMovement(
                timeframe = timeframe,
                graphMode = graphMode,
                respectBuyDates = respectBuyDates,
                displayCurrency = displayCurrency,
                includeExtendedHours = includeExtendedHours,
                useMoneyWeightedReturn = returnCalculationMode == ReturnCalculationMode.MWR,
                returnCalculationMode = returnCalculationMode,
                ignoreFxChangesInGraph = ignoreFxChangesInGraph,
                includeRealizedPnl = includeRealizedPnl,
                forceRefresh = forceRefresh
            )
            _movementState.value = data
        }
    }

    private fun startAutoRefreshLoop() {
        viewModelScope.launch {
            combine(
                repository.dashboardFlow.map { it.refreshInterval }.distinctUntilChanged(),
                _isForegroundActive,
                appLockConfig,
                _isAppUnlocked
            ) { interval, isForeground, lockConfig, isUnlocked ->
                val isAllowed = isForeground && lockConfig.isLoaded && (!lockConfig.isEnabled || isUnlocked)
                if (isAllowed && interval != RefreshInterval.MANUAL && interval.millis > 0L) {
                    interval.millis
                } else {
                    0L
                }
            }
                .distinctUntilChanged()
                .collectLatest { intervalMillis ->
                    if (intervalMillis > 0L) {
                        while (true) {
                            delay(intervalMillis)
                            refreshMarketData(silent = true)
                        }
                    }
                }
        }
    }

    fun refreshMarketData(silent: Boolean = false) {
        if (!silent && _isRefreshing.value) return
        viewModelScope.launch {
            if (!silent) {
                _isRefreshing.value = true
            }
            try {
                val result = repository.refreshAllMarketData()
                if (!silent) {
                    val msg = result.errorMessage ?: "Live rates & quotes updated"
                    _snackbarEvents.emit(msg)
                } else if (result.errorMessage != null && result.quotesUpdatedCount == 0 && !result.fxUpdated) {
                    // Only surface silent error if network completely unreachable and user has holdings
                    val current = uiState.value
                    if (current is PortfolioContentState.Ready && current.dashboard.valuedHoldings.isNotEmpty()) {
                        _snackbarEvents.emit(result.errorMessage)
                    }
                }
            } finally {
                if (!silent) {
                    _isRefreshing.value = false
                }
            }
        }
    }

    fun setFilter(assetClass: AssetClass?) {
        _selectedFilter.value = assetClass
    }

    fun setSortOption(option: SortOption) {
        _sortOption.value = option
    }

    fun setHoldingsSearchQuery(query: String) {
        _holdingsSearchQuery.value = query
    }

    fun setDisplayCurrency(currency: SupportedCurrency) {
        viewModelScope.launch {
            repository.setDisplayCurrency(currency)
        }
    }

    fun toggleBalanceHidden() {
        viewModelScope.launch {
            repository.toggleBalanceHidden()
        }
    }

    fun setBalanceHidden(hidden: Boolean) {
        viewModelScope.launch {
            repository.setBalanceHidden(hidden)
        }
    }

    fun setRefreshInterval(interval: RefreshInterval) {
        viewModelScope.launch {
            repository.setRefreshInterval(interval)
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch {
            repository.setThemeMode(mode)
        }
    }

    fun setUseCompactNumbers(compact: Boolean) {
        viewModelScope.launch {
            repository.setUseCompactNumbers(compact)
        }
    }

    fun setShowPnlOnCards(show: Boolean) {
        viewModelScope.launch {
            repository.setShowPnlOnCards(show)
        }
    }

    fun setIncludeRealizedPnlInOverview(include: Boolean) {
        viewModelScope.launch {
            repository.setIncludeRealizedPnlInOverview(include)
        }
    }

    fun setReturnCalculationMode(mode: ReturnCalculationMode) {
        viewModelScope.launch {
            repository.setReturnCalculationMode(mode)
        }
    }

    fun setUseMoneyWeightedReturn(useMwr: Boolean) {
        viewModelScope.launch {
            repository.setUseMoneyWeightedReturn(useMwr)
        }
    }

    fun setShowExtendedHoursPrice(show: Boolean) {
        viewModelScope.launch {
            repository.setShowExtendedHoursPrice(show)
        }
    }

    fun setOverviewGraphMode(mode: MovementGraphMode) {
        viewModelScope.launch {
            repository.setOverviewGraphMode(mode)
        }
    }

    fun setDefaultChartTimeframe(timeframe: ChartTimeframe) {
        hasUserOverriddenMovementTimeframe = false
        viewModelScope.launch {
            repository.setDefaultChartTimeframe(timeframe)
        }
    }

    fun setChartTimezoneMode(mode: ChartTimezoneMode) {
        viewModelScope.launch {
            repository.setChartTimezoneMode(mode)
        }
    }

    fun setIgnoreFxChangesInGraph(ignore: Boolean) {
        viewModelScope.launch {
            repository.setIgnoreFxChangesInGraph(ignore)
        }
    }

    fun toggleIgnoreFxChangesInGraph() {
        val current = (uiState.value as? PortfolioContentState.Ready)?.dashboard?.ignoreFxChangesInGraph
            ?: _movementState.value.ignoreFxChangesInGraph
        setIgnoreFxChangesInGraph(!current)
    }

    fun setAllocationChartMode(mode: com.example.domain.model.AllocationChartMode) {
        viewModelScope.launch {
            repository.setAllocationChartMode(mode)
        }
    }

    fun createCustomAllocationGroup(
        name: String,
        colorIndex: Int,
        initialHoldingIds: List<Long> = emptyList()
    ) {
        viewModelScope.launch {
            repository.createCustomAllocationGroup(
                name = name,
                colorIndex = colorIndex,
                initialHoldingIds = initialHoldingIds
            )
        }
    }

    fun updateCustomAllocationGroup(groupId: String, name: String, colorIndex: Int) {
        viewModelScope.launch {
            repository.updateCustomAllocationGroup(
                groupId = groupId,
                name = name,
                colorIndex = colorIndex
            )
        }
    }

    fun deleteCustomAllocationGroup(groupId: String) {
        viewModelScope.launch {
            repository.deleteCustomAllocationGroup(groupId)
        }
    }

    fun toggleHoldingInCustomGroup(groupId: String, holdingId: Long) {
        viewModelScope.launch {
            repository.toggleHoldingInCustomGroup(groupId = groupId, holdingId = holdingId)
        }
    }

    fun unlockWithBiometric() {
        pinLockoutJob?.cancel()
        _pinLockoutRemainingSeconds.value = 0
        _pinError.value = null
        _failedPinAttempts.value = 0
        _isAppUnlocked.value = true
    }

    fun submitUnlockPin(pin: String) {
        if (pin.length != 4 || _pinLockoutRemainingSeconds.value > 0) return
        viewModelScope.launch {
            val valid = repository.verifyAppLockPin(pin)
            if (valid) {
                pinLockoutJob?.cancel()
                _pinLockoutRemainingSeconds.value = 0
                _pinError.value = null
                _failedPinAttempts.value = 0
                _isAppUnlocked.value = true
            } else {
                val attempts = _failedPinAttempts.value + 1
                _failedPinAttempts.value = attempts
                if (attempts >= 5) {
                    val cooldownSeconds = when {
                        attempts >= 8 -> 60
                        attempts >= 6 -> 30
                        else -> 15
                    }
                    startPinLockoutCountdown(attempts, cooldownSeconds)
                } else {
                    _pinError.value = "Incorrect PIN. Please try again."
                }
            }
        }
    }

    private fun startPinLockoutCountdown(attempts: Int, durationSeconds: Int) {
        pinLockoutJob?.cancel()
        pinLockoutJob = viewModelScope.launch {
            for (remaining in durationSeconds downTo 1) {
                _pinLockoutRemainingSeconds.value = remaining
                _pinError.value = "Too many incorrect PINs ($attempts). Wait ${remaining}s or use fingerprint."
                delay(1000L)
            }
            _pinLockoutRemainingSeconds.value = 0
            _pinError.value = "Incorrect PIN ($attempts attempts). Try again or use fingerprint."
        }
    }

    fun clearPinError() {
        if (_pinLockoutRemainingSeconds.value == 0) {
            _pinError.value = null
        }
    }

    fun setForegroundActive(active: Boolean) {
        _isForegroundActive.value = active
    }

    fun lockAppIfEnabled() {
        if (appLockConfig.value.isEnabled) {
            _isAppUnlocked.value = false
            if (_pinLockoutRemainingSeconds.value == 0) {
                _pinError.value = null
            }
        }
    }

    fun enableAppLock(pin: String, biometricEnabled: Boolean) {
        viewModelScope.launch {
            repository.enableAppLock(pin, biometricEnabled)
            pinLockoutJob?.cancel()
            _pinLockoutRemainingSeconds.value = 0
            _isAppUnlocked.value = true
            _pinError.value = null
            _failedPinAttempts.value = 0
            _snackbarEvents.emit("App Lock enabled")
        }
    }

    fun changeAppLockPin(currentPin: String, newPin: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            if (!repository.verifyAppLockPin(currentPin)) {
                onResult(false)
                return@launch
            }
            repository.updateAppLockPin(newPin)
            onResult(true)
            _snackbarEvents.emit("PIN updated")
        }
    }

    fun disableAppLock(currentPin: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            if (!repository.verifyAppLockPin(currentPin)) {
                onResult(false)
                return@launch
            }
            repository.disableAppLock()
            _isAppUnlocked.value = true
            onResult(true)
            _snackbarEvents.emit("App Lock disabled")
        }
    }

    fun setBiometricUnlockEnabled(enabled: Boolean) {
        viewModelScope.launch {
            repository.setBiometricUnlockEnabled(enabled)
        }
    }

    fun exportBackupToUri(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            try {
                val exported = repository.exportBackupJson()
                val app = getApplication<Application>()
                withContext(Dispatchers.IO) {
                    val out = app.contentResolver.openOutputStream(uri)
                        ?: throw IllegalStateException("Unable to open destination file for writing.")
                    out.bufferedWriter(Charsets.UTF_8).use { writer ->
                        writer.write(exported.json)
                    }
                }
                _snackbarEvents.emit(
                    "Backup saved (${exported.holdingsCount} assets, ${exported.transactionsCount} history entries)"
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Failed to export backup file.")
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    fun prepareRestoreFromUri(uri: Uri) {
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            try {
                val app = getApplication<Application>()
                val rawJson = withContext(Dispatchers.IO) {
                    val input = app.contentResolver.openInputStream(uri)
                        ?: throw IllegalStateException("Unable to open selected backup file.")
                    input.use { stream ->
                        val maxBytes = 10 * 1024 * 1024
                        val buffer = ByteArray(8192)
                        val out = ByteArrayOutputStream()
                        var totalRead = 0
                        while (true) {
                            val read = stream.read(buffer)
                            if (read < 0) break
                            totalRead += read
                            require(totalRead <= maxBytes) {
                                "Selected file is too large to be a Valoris backup."
                            }
                            out.write(buffer, 0, read)
                        }
                        out.toByteArray().toString(Charsets.UTF_8)
                    }
                }
                val parsed = repository.parseBackupPreview(rawJson)
                parsed.onSuccess { preview ->
                    _pendingRestorePreview.value = preview
                }.onFailure { err ->
                    _snackbarEvents.emit(err.message ?: "Selected file is not a valid Valoris backup.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Could not read selected backup file.")
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    fun dismissRestorePreview() {
        _pendingRestorePreview.value = null
    }

    fun confirmRestoreBackup() {
        val preview = _pendingRestorePreview.value ?: return
        if (_isBackupBusy.value) return
        viewModelScope.launch {
            _isBackupBusy.value = true
            try {
                val result = repository.restoreFromBackup(preview.payload)
                _pendingRestorePreview.value = null
                _detailState.value = null
                hasUserOverriddenMovementTimeframe = false
                _snackbarEvents.emit(
                    "Restored ${result.holdingsCount} assets & ${result.transactionsCount} history entries"
                )
                refreshMarketData(silent = true)
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Failed to restore backup.")
            } finally {
                _isBackupBusy.value = false
            }
        }
    }

    fun searchSymbol(query: String) {
        symbolSearchJob?.cancel()
        symbolSearchJob = viewModelScope.launch {
            if (query.isNotBlank()) delay(280)
            _isSearchingSymbol.value = true
            try {
                _searchSuggestions.value = repository.searchSymbols(query)
            } finally {
                _isSearchingSymbol.value = false
            }
        }
    }

    fun saveHolding(
        holding: Holding,
        deductFromCash: Boolean = false,
        customFxRateToDisplay: Double? = null,
        clearCustomFx: Boolean = false
    ) {
        viewModelScope.launch {
            try {
                repository.saveHolding(
                    holding = holding,
                    deductFromCash = deductFromCash,
                    customFxRateToDisplay = customFxRateToDisplay,
                    clearCustomFx = clearCustomFx
                )
                _snackbarEvents.emit("Saved ${holding.symbol.uppercase()}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Unable to save holding.")
            }
        }
    }

    fun addBuyToHolding(
        holdingId: Long,
        symbol: String,
        addedQuantity: Double,
        buyPricePerUnit: Double?,
        buyDateMillis: Long?,
        deductFromCash: Boolean = false,
        customFxRateToDisplay: Double? = null
    ) {
        viewModelScope.launch {
            try {
                repository.addBuyToHolding(
                    holdingId = holdingId,
                    addedQuantity = addedQuantity,
                    buyPricePerUnit = buyPricePerUnit,
                    buyDateMillis = buyDateMillis,
                    deductFromCash = deductFromCash,
                    customFxRateToDisplay = customFxRateToDisplay
                )
                _snackbarEvents.emit("Added new buy to $symbol")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Unable to record buy lot.")
            }
        }
    }

    fun convertCurrency(
        fromCurrency: String,
        toCurrency: String,
        fromAmount: Double,
        fxRate: Double,
        conversionDateMillis: Long = System.currentTimeMillis(),
        note: String = ""
    ) {
        viewModelScope.launch {
            try {
                repository.convertCurrency(
                    fromCurrency = fromCurrency,
                    toCurrency = toCurrency,
                    fromAmount = fromAmount,
                    fxRate = fxRate,
                    conversionDateMillis = conversionDateMillis,
                    note = note
                )
                _snackbarEvents.emit("Converted $fromAmount $fromCurrency to ${toCurrency.uppercase()}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Currency conversion failed.")
            }
        }
    }

    fun sellFromHolding(
        holdingId: Long,
        sellQuantity: Double,
        sellPricePerUnit: Double,
        depositProceedsToCash: Boolean,
        sellDateMillis: Long = System.currentTimeMillis()
    ) {
        viewModelScope.launch {
            try {
                val result = repository.sellFromHolding(
                    holdingId = holdingId,
                    sellQuantity = sellQuantity,
                    sellPricePerUnit = sellPricePerUnit,
                    depositProceedsToCash = depositProceedsToCash,
                    sellDateMillis = sellDateMillis
                ) ?: return@launch


                if (result.soldAll && _detailState.value?.holdingId == holdingId) {
                    detailChartJob?.cancel()
                    _detailState.value = null
                }

                val qtyText = com.example.util.CurrencyFormatter.formatQuantity(result.soldQuantity, result.unitType)
                val realizedSuffix = result.realizedGainNative?.let { gain ->
                    " · Realized ${
                        com.example.util.CurrencyFormatter.formatAmount(
                            gain,
                            result.nativeCurrency,
                            showSign = true
                        )
                    }"
                } ?: ""
                val cashSuffix = if (result.depositedToCash) " -> Cash" else ""
                _snackbarEvents.emit("Sold $qtyText of ${result.symbol}$realizedSuffix$cashSuffix")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Unable to record sale.")
            }
        }
    }

    fun setHistoryFilter(filter: HistoryFilterType) {
        _historyFilter.value = filter
    }

    fun setHistorySearchQuery(query: String) {
        _historySearchQuery.value = query
    }

    fun deleteTransaction(transactionId: Long, symbol: String) {
        viewModelScope.launch {
            try {
                repository.deleteTransaction(transactionId)
                _snackbarEvents.emit("Deleted $symbol transaction and updated holding")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Unable to delete transaction.")
            }
        }
    }

    fun quickAddPreset(preset: AssetPreset, quantity: Double) {
        viewModelScope.launch {
            try {
                repository.saveHolding(
                    Holding(
                        symbol = preset.symbol,
                        name = preset.name,
                        assetClass = preset.assetClass,
                        quantity = quantity,
                        unitType = preset.unitType,
                        nativeCurrency = preset.nativeCurrency,
                        accountLabel = if (preset.assetClass == AssetClass.CASH) "Primary Account" else "Portfolio"
                    )
                )
                _snackbarEvents.emit("Added ${preset.name}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Unable to add preset asset.")
            }
        }
    }

    fun deleteHolding(holdingId: Long, label: String) {
        viewModelScope.launch {
            try {
                repository.deleteHolding(holdingId)
                if (_detailState.value?.holdingId == holdingId) {
                    detailChartJob?.cancel()
                    _detailState.value = null
                }
                _snackbarEvents.emit("Removed $label")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _snackbarEvents.emit(e.message ?: "Unable to remove holding.")
            }
        }
    }

    fun openHoldingDetail(item: ValuedHolding) {
        val isMarketAsset = item.holding.assetClass != AssetClass.CASH && item.holding.manualPriceOverride == null
        val defaultTimeframe = (uiState.value as? PortfolioContentState.Ready)
            ?.dashboard?.defaultChartTimeframe ?: ChartTimeframe.MONTH
        detailChartJob?.cancel()
        _detailState.value = HoldingDetailState(
            holdingId = item.holding.id,
            timeframe = defaultTimeframe,
            chartPoints = item.sparklinePoints.map { HistoricalPoint(0L, it) },
            extendedHoursOverlay = null,
            isLoadingChart = isMarketAsset
        )
        if (isMarketAsset) {
            loadDetailChart(
                holdingId = item.holding.id,
                symbol = item.holding.symbol,
                assetClass = item.holding.assetClass,
                unitType = item.holding.unitType,
                nativeCurrency = item.holding.nativeCurrency,
                timeframe = defaultTimeframe,
                averageCostPerUnit = item.holding.averageCostPerUnit
            )
        }
    }

    fun selectDetailTimeframe(item: ValuedHolding, timeframe: ChartTimeframe) {
        val current = _detailState.value ?: return
        _detailState.value = current.copy(
            timeframe = timeframe,
            extendedHoursOverlay = null,
            isLoadingChart = true
        )
        loadDetailChart(
            holdingId = current.holdingId,
            symbol = item.holding.symbol,
            assetClass = item.holding.assetClass,
            unitType = item.holding.unitType,
            nativeCurrency = item.holding.nativeCurrency,
            timeframe = timeframe,
            averageCostPerUnit = item.holding.averageCostPerUnit
        )
    }

    fun closeHoldingDetail() {
        detailChartJob?.cancel()
        _detailState.value = null
    }

    private fun loadDetailChart(
        holdingId: Long,
        symbol: String,
        assetClass: AssetClass,
        unitType: com.example.domain.model.UnitType,
        nativeCurrency: String,
        timeframe: ChartTimeframe,
        averageCostPerUnit: Double? = null
    ) {
        detailChartJob?.cancel()
        detailChartJob = viewModelScope.launch {
            val dash = (uiState.value as? PortfolioContentState.Ready)?.dashboard
            val includeExtended = dash?.showExtendedHoursPrice ?: false
            val ignoreFx = dash?.ignoreFxChangesInGraph ?: false
            val historyWithMeta = repository.fetchSymbolHistoryWithMeta(
                symbol = symbol,
                timeframe = timeframe,
                includeExtendedHours = includeExtended,
                ignoreFxChangesInGraph = ignoreFx
            )
            val isTroyOzToGramsChart = com.example.util.CurrencyFormatter.requiresTroyOzToGramsConversion(
                assetClass = assetClass,
                unitType = unitType,
                symbol = symbol,
                quoteCurrency = nativeCurrency
            )
            val scaleFactor = if (isTroyOzToGramsChart) {
                1.0 / com.example.util.CurrencyFormatter.GRAMS_PER_TROY_OZ
            } else {
                1.0
            }
            val scaledPoints = if (isTroyOzToGramsChart) {
                historyWithMeta.points.map { pt ->
                    pt.copy(
                        value = com.example.util.CurrencyFormatter.unitQuotePerEnteredUnit(
                            assetClass = assetClass,
                            unitType = unitType,
                            marketQuoteNative = pt.value,
                            symbol = symbol,
                            quoteCurrency = nativeCurrency
                        )
                    )
                }
            } else {
                historyWithMeta.points
            }
            val costBaseline = averageCostPerUnit?.takeIf { it > 0.0 }
            val showExtendedShading = includeExtended &&
                (timeframe == ChartTimeframe.ONE_DAY || timeframe == ChartTimeframe.FIVE_DAYS)
            val baseOverlay = if (showExtendedShading) {
                PortfolioRepository.computeChartExtendedHoursOverlay(
                    history = historyWithMeta,
                    points = scaledPoints,
                    scaleFactor = scaleFactor
                )
            } else null
            val overlay = ChartExtendedHoursOverlay(
                isOutsideRegularHours = baseOverlay?.isOutsideRegularHours ?: emptyList(),
                regularCloseBaselineValue = costBaseline ?: baseOverlay?.regularCloseBaselineValue
            ).takeIf { it.regularCloseBaselineValue != null || it.isOutsideRegularHours.isNotEmpty() }
            _detailState.value = _detailState.value?.let { state ->
                if (state.holdingId == holdingId && state.timeframe == timeframe) {
                    state.copy(
                        chartPoints = scaledPoints,
                        extendedHoursOverlay = overlay,
                        exchangeTimezoneName = historyWithMeta.exchangeTimezoneName,
                        isLoadingChart = false
                    )
                } else state
            }
        }
    }
}
