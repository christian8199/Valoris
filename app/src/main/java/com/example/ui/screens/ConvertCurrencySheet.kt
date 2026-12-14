package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.repository.PortfolioRepository
import com.example.domain.model.HistoricalPoint
import com.example.domain.model.SupportedCurrency
import com.example.ui.theme.LocalWealthColors
import com.example.ui.theme.NumericTextStyles
import com.example.util.CurrencyFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ConvertCurrencySheet(
    ratesPerUsd: Map<String, Double>,
    historicalFxRatesPerUsd: Map<String, List<HistoricalPoint>>,
    cashBalancesByCurrency: Map<String, Double> = emptyMap(),
    initialFromCurrency: SupportedCurrency = SupportedCurrency.IDR,
    initialToCurrency: SupportedCurrency = if (initialFromCurrency == SupportedCurrency.USD) {
        SupportedCurrency.IDR
    } else {
        SupportedCurrency.USD
    },
    prefillDefaultAmount: Boolean = true,
    onConfirmConvert: (fromCurrency: String, toCurrency: String, fromAmount: Double, fxRate: Double, conversionDateMillis: Long) -> Unit,
    onDismiss: () -> Unit
) {
    var fromCurrency by remember(initialFromCurrency) { mutableStateOf(initialFromCurrency) }
    var toCurrency by remember(initialToCurrency) { mutableStateOf(initialToCurrency) }
    var showFromMenu by remember { mutableStateOf(false) }
    var showToMenu by remember { mutableStateOf(false) }
    var fromAmountText by remember(initialFromCurrency, prefillDefaultAmount) {
        mutableStateOf(if (prefillDefaultAmount) "15800000" else "")
    }
    var conversionDateMillis by remember { mutableStateOf(System.currentTimeMillis()) }
    var showDatePicker by remember { mutableStateOf(false) }

    val availableFromBalance = cashBalancesByCurrency[fromCurrency.code.uppercase(Locale.US)]
    val existingToBalance = cashBalancesByCurrency[toCurrency.code.uppercase(Locale.US)]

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

    val hasTrackedBalances = cashBalancesByCurrency.isNotEmpty()
    val effectiveAvailableFrom = availableFromBalance ?: 0.0
    val exceedsBalance = hasTrackedBalances && fromAmount > effectiveAvailableFrom + 1e-8
    val noSourceBalance = hasTrackedBalances && effectiveAvailableFrom <= 1e-8
    val isSameCurrency = fromCurrency == toCurrency
    val canConfirm = fromAmount > 0.0 &&
        directionalFxRate > 0.0 &&
        !isSameCurrency &&
        !exceedsBalance &&
        !noSourceBalance

    BackHandler(onBack = onDismiss)

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .navigationBarsPadding()
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Convert Cash Currency",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Transfer ${fromCurrency.code} reserve into ${toCurrency.code} cash",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "Close")
                }
            }

            if (hasTrackedBalances) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "AVAILABLE ${fromCurrency.code} CASH",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = CurrencyFormatter.formatAmount(effectiveAvailableFrom, fromCurrency.code),
                                style = NumericTextStyles.cardAmount,
                                fontWeight = FontWeight.Bold,
                                color = if (noSourceBalance) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "TARGET ${toCurrency.code} CASH",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = CurrencyFormatter.formatAmount(existingToBalance ?: 0.0, toCurrency.code),
                                style = NumericTextStyles.cardAmount,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("FROM CURRENCY", style = MaterialTheme.typography.labelSmall)
                    OutlinedButton(
                        onClick = { showFromMenu = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("convert_from_currency_button")
                    ) {
                        Text(fromCurrency.code)
                    }
                    DropdownMenu(expanded = showFromMenu, onDismissRequest = { showFromMenu = false }) {
                        SupportedCurrency.entries.forEach { cur ->
                            val bal = cashBalancesByCurrency[cur.code.uppercase(Locale.US)]
                            val suffix = if (bal != null && bal > 1e-8) {
                                " (${CurrencyFormatter.formatAmount(bal, cur.code)})"
                            } else ""
                            DropdownMenuItem(
                                text = { Text("${cur.code} - ${cur.displayName}$suffix") },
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
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("convert_swap_button")
                ) {
                    Icon(Icons.Filled.SwapHoriz, contentDescription = "Swap currencies")
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text("TO CURRENCY", style = MaterialTheme.typography.labelSmall)
                    OutlinedButton(
                        onClick = { showToMenu = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("convert_to_currency_button")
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

            if (effectiveAvailableFrom > 1e-8) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(0.25 to "25%", 0.5 to "50%", 0.75 to "75%", 1.0 to "Max").forEach { (frac, label) ->
                        AssistChip(
                            onClick = {
                                val amount = effectiveAvailableFrom * frac
                                fromAmountText = CurrencyFormatter.formatPlainInputNumber(amount)
                            },
                            label = { Text(label) },
                            modifier = Modifier.testTag("convert_fraction_$label")
                        )
                    }
                }
            }

            OutlinedTextField(
                value = fromAmountText,
                onValueChange = { input ->
                    if (input.isEmpty() || input.matches(CurrencyFormatter.DECIMAL_INPUT_REGEX)) {
                        fromAmountText = input
                    }
                },
                label = { Text("Amount in ${fromCurrency.code}") },
                placeholder = if (effectiveAvailableFrom > 1e-8) {
                    { Text("Max ${CurrencyFormatter.formatAmount(effectiveAvailableFrom, fromCurrency.code)}") }
                } else null,
                isError = exceedsBalance || noSourceBalance,
                supportingText = when {
                    noSourceBalance -> {
                        { Text("No ${fromCurrency.code} cash balance available to convert.") }
                    }
                    exceedsBalance -> {
                        { Text("Exceeds available ${CurrencyFormatter.formatAmount(effectiveAvailableFrom, fromCurrency.code)}.") }
                    }
                    else -> null
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("convert_amount_input")
            )

            OutlinedTextField(
                value = strongerRateText,
                onValueChange = { input ->
                    if (input.isEmpty() || input.matches(CurrencyFormatter.DECIMAL_INPUT_REGEX)) {
                        strongerRateText = input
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
                supportingText = if (!isSameCurrency) {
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
                            imageVector = Icons.Filled.CalendarToday,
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
                    Text(
                        text = "Change",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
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
                    Text(
                        text = if (isSameCurrency) "Select two different currencies" else "Converted Result (${toCurrency.code})",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isSameCurrency) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    )
                    if (!isSameCurrency) {
                        Text(
                            text = CurrencyFormatter.formatAmount(toAmount, toCurrency.code),
                            style = NumericTextStyles.cardAmount,
                            fontWeight = FontWeight.Bold,
                            color = wealthColors.gain
                        )
                    }
                }
            }

            Button(
                onClick = {
                    if (canConfirm) {
                        onConfirmConvert(
                            fromCurrency.code,
                            toCurrency.code,
                            fromAmount,
                            directionalFxRate,
                            conversionDateMillis
                        )
                    }
                },
                enabled = canConfirm,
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
