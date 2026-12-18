package com.gridlog.energy.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gridlog.energy.GridLogContainer
import com.gridlog.energy.R
import com.gridlog.energy.data.local.HeatingLogEntity
import com.gridlog.energy.data.prefs.GridLogSettings
import com.gridlog.energy.domain.HeatPumpCopEngine
import com.gridlog.energy.ui.KpiTile
import com.gridlog.energy.ui.SectionCard
import com.gridlog.energy.ui.components.CopTemperatureChart
import com.gridlog.energy.ui.components.HeatingFuelComparisonBars
import com.gridlog.energy.ui.formatEur
import com.gridlog.energy.ui.theme.GridColors
import com.gridlog.energy.ui.toHeatingInputs
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale

@Composable
fun HeatCopScreen(
    container: GridLogContainer,
    settings: GridLogSettings
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val savedMsg = stringResource(R.string.settings_saved_msg)

    val logs by container.repository.heatingLogsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val inputs = remember(settings) { settings.toHeatingInputs() }
    val report = remember(logs, inputs) { HeatPumpCopEngine.analyzeSeason(logs, inputs) }

    var showAddDialog by remember { mutableStateOf(false) }

    var baseTempStr by remember(settings.hddBaseTempC) { mutableStateOf(String.format(Locale.US, "%.1f", settings.hddBaseTempC)) }
    var elecStr by remember(settings.electricityTariffEurPerKwh) { mutableStateOf(String.format(Locale.US, "%.3f", settings.electricityTariffEurPerKwh)) }
    var gasStr by remember(settings.gasPriceEurPerM3) { mutableStateOf(String.format(Locale.US, "%.2f", settings.gasPriceEurPerM3)) }
    var gasEffStr by remember(settings.gasBoilerEfficiencyPct) { mutableStateOf(String.format(Locale.US, "%.0f", settings.gasBoilerEfficiencyPct)) }
    var gasCalStr by remember(settings.gasCalorificKwhPerM3) { mutableStateOf(String.format(Locale.US, "%.2f", settings.gasCalorificKwhPerM3)) }
    var districtStr by remember(settings.districtHeatEurPerMwh) { mutableStateOf(String.format(Locale.US, "%.1f", settings.districtHeatEurPerMwh)) }
    var demandStr by remember(settings.annualThermalDemandKwh) { mutableStateOf(String.format(Locale.US, "%.0f", settings.annualThermalDemandKwh)) }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.heat_title), fontWeight = FontWeight.Bold, fontSize = 19.sp)
                        Text(
                            stringResource(R.string.heat_subtitle),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(onClick = { showAddDialog = true }) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.heat_log_add), fontSize = 10.sp)
                    }
                }
            }

            // 2x2 KPIs
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiTile(
                            label = stringResource(R.string.heat_kpi_scop),
                            value = String.format(Locale.US, "%.2f ×", report.seasonalScop),
                            subtitle = String.format(Locale.US, "%.0f / %.0f kWh", report.totalThermalKwh, report.totalElectricalKwh),
                            valueColor = GridColors.SolarOrange,
                            modifier = Modifier.weight(1f)
                        )
                        KpiTile(
                            label = stringResource(R.string.heat_kpi_hdd),
                            value = String.format(Locale.US, "%.0f", report.totalHdd),
                            subtitle = stringResource(R.string.heat_base_sub, settings.hddBaseTempC),
                            valueColor = GridColors.Sky,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiTile(
                            label = stringResource(R.string.heat_kpi_intensity),
                            value = String.format(Locale.US, "%.2f", report.thermalKwhPerHdd),
                            subtitle = "kWh_th / HDD",
                            valueColor = GridColors.Amber,
                            modifier = Modifier.weight(1f)
                        )
                        KpiTile(
                            label = stringResource(R.string.heat_kpi_savings),
                            value = "${formatEur(report.heatPumpSavingsVsGasEur, 0)}/yr",
                            subtitle = stringResource(R.string.heat_vs_direct_sub, formatEur(report.heatPumpSavingsVsDirectElecEur, 0)),
                            valueColor = if (report.heatPumpSavingsVsGasEur >= 0.0) GridColors.Emerald else GridColors.RedAlert,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Fuel Cost Comparison Bars
            item {
                SectionCard(title = stringResource(R.string.heat_fuel_chart)) {
                    HeatingFuelComparisonBars(comparisons = report.fuelComparisons)
                }
            }

            // COP vs Outdoor Temperature Chart
            if (report.periods.isNotEmpty()) {
                item {
                    SectionCard(title = stringResource(R.string.heat_cop_chart)) {
                        CopTemperatureChart(periods = report.periods)
                    }
                }
            }

            // Logged Periods
            item {
                SectionCard(title = stringResource(R.string.heat_logs_section)) {
                    if (report.periods.isEmpty()) {
                        Text(
                            stringResource(R.string.heat_logs_empty),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            report.periods.reversed().forEachIndexed { idx, p ->
                                if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "${p.log.dateIso} (${p.log.periodDays}d · ${String.format(Locale.US, "%.1f°C", p.log.outdoorMeanTempC)})",
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = 12.sp
                                        )
                                        Text(
                                            text = String.format(
                                                Locale.US,
                                                "COP %.2f (ref %.2f) · HDD %.0f · %.0f/%.0f kWh · %.1f ct/kWh_th",
                                                p.cop,
                                                p.referenceCarnotCop,
                                                p.hdd,
                                                p.log.thermalKwh,
                                                p.log.electricalKwh,
                                                p.effectiveCostEurPerKwhTh * 100.0
                                            ),
                                            fontFamily = FontFamily.Monospace,
                                            fontSize = 10.sp,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    IconButton(onClick = { scope.launch { container.repository.deleteHeatingLog(p.log) } }) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = null,
                                            tint = GridColors.Slate,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Fuel Tariffs & HDD Config
            item {
                SectionCard(title = stringResource(R.string.heat_tariffs_section)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = baseTempStr,
                                onValueChange = { baseTempStr = it },
                                label = { Text(stringResource(R.string.heat_field_base_temp), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = elecStr,
                                onValueChange = { elecStr = it },
                                label = { Text(stringResource(R.string.heat_field_elec_tariff), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = gasStr,
                                onValueChange = { gasStr = it },
                                label = { Text(stringResource(R.string.heat_field_gas_price), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = districtStr,
                                onValueChange = { districtStr = it },
                                label = { Text(stringResource(R.string.heat_field_district), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = gasEffStr,
                                onValueChange = { gasEffStr = it },
                                label = { Text(stringResource(R.string.heat_field_gas_eff), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = gasCalStr,
                                onValueChange = { gasCalStr = it },
                                label = { Text(stringResource(R.string.heat_field_gas_cal), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = demandStr,
                            onValueChange = { demandStr = it },
                            label = { Text(stringResource(R.string.heat_field_demand), fontSize = 10.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    container.settingsRepository.updateHeatingTariffs(
                                        hddBaseTempC = baseTempStr.replace(',', '.').toDoubleOrNull() ?: settings.hddBaseTempC,
                                        gasPriceEurPerM3 = gasStr.replace(',', '.').toDoubleOrNull() ?: settings.gasPriceEurPerM3,
                                        gasCalorificKwhPerM3 = gasCalStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.gasCalorificKwhPerM3,
                                        gasBoilerEfficiencyPct = gasEffStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.gasBoilerEfficiencyPct,
                                        districtHeatEurPerMwh = districtStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.districtHeatEurPerMwh,
                                        electricityTariffEurPerKwh = elecStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.electricityTariffEurPerKwh,
                                        annualThermalDemandKwh = demandStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.annualThermalDemandKwh
                                    )
                                    snackbarHostState.showSnackbar(savedMsg)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.heat_save_tariffs), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }

    if (showAddDialog) {
        AddHeatingPeriodDialog(
            onDismiss = { showAddDialog = false },
            onSave = { log ->
                scope.launch {
                    container.repository.addHeatingLog(log)
                    showAddDialog = false
                }
            }
        )
    }
}

@Composable
private fun AddHeatingPeriodDialog(
    onDismiss: () -> Unit,
    onSave: (HeatingLogEntity) -> Unit
) {
    var daysStr by remember { mutableStateOf("30") }
    var tempStr by remember { mutableStateOf("-2.0") }
    var elecStr by remember { mutableStateOf("500") }
    var thermalStr by remember { mutableStateOf("1700") }
    var notes by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.heat_log_add)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = daysStr,
                    onValueChange = { daysStr = it },
                    label = { Text(stringResource(R.string.heat_field_days)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
                OutlinedTextField(
                    value = tempStr,
                    onValueChange = { tempStr = it },
                    label = { Text(stringResource(R.string.heat_field_temp)) },
                    // Use Text keyboard so '-' sign is always accessible for negative Baltic winter temperatures
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                    singleLine = true
                )
                OutlinedTextField(
                    value = elecStr,
                    onValueChange = { elecStr = it },
                    label = { Text(stringResource(R.string.heat_field_elec)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = thermalStr,
                    onValueChange = { thermalStr = it },
                    label = { Text(stringResource(R.string.heat_field_thermal)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text(stringResource(R.string.meters_field_notes)) },
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val el = elecStr.replace(',', '.').toDoubleOrNull() ?: return@Button
                    val th = thermalStr.replace(',', '.').toDoubleOrNull() ?: return@Button
                    onSave(
                        HeatingLogEntity(
                            dateIso = LocalDate.now().toString(),
                            periodDays = (daysStr.toIntOrNull() ?: 30).coerceIn(1, 366),
                            outdoorMeanTempC = tempStr.replace(',', '.').toDoubleOrNull() ?: 0.0,
                            electricalKwh = el.coerceAtLeast(0.0),
                            thermalKwh = th.coerceAtLeast(0.0),
                            notes = notes.trim()
                        )
                    )
                }
            ) {
                Text(stringResource(R.string.meters_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.meters_cancel)) }
        }
    )
}
