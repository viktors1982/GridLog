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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
import com.gridlog.energy.data.model.MeterType
import com.gridlog.energy.data.prefs.GridLogSettings
import com.gridlog.energy.domain.SolarAnomalyStatus
import com.gridlog.energy.domain.SolarPvEngine
import com.gridlog.energy.domain.UtilityMeterEngine
import com.gridlog.energy.ui.KpiTile
import com.gridlog.energy.ui.SectionCard
import com.gridlog.energy.ui.components.SolarHourlyCurveChart
import com.gridlog.energy.ui.components.SolarMonthlyEnvelopeChart
import com.gridlog.energy.ui.theme.GridColors
import com.gridlog.energy.ui.toSolarConfig
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@Composable
fun SolarPvScreen(
    container: GridLogContainer,
    settings: GridLogSettings
) {
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val savedMsg = stringResource(R.string.settings_saved_msg)

    val meters by container.repository.metersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val readings by container.repository.readingsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    var latStr by remember(settings.solarLatDeg) { mutableStateOf(String.format(Locale.US, "%.4f", settings.solarLatDeg)) }
    var lonStr by remember(settings.solarLonDeg) { mutableStateOf(String.format(Locale.US, "%.4f", settings.solarLonDeg)) }
    var tiltStr by remember(settings.solarTiltDeg) { mutableStateOf(String.format(Locale.US, "%.1f", settings.solarTiltDeg)) }
    var azStr by remember(settings.solarAzimuthDeg) { mutableStateOf(String.format(Locale.US, "%.0f", settings.solarAzimuthDeg)) }
    var kwpStr by remember(settings.solarPeakKwp) { mutableStateOf(String.format(Locale.US, "%.1f", settings.solarPeakKwp)) }
    var lossStr by remember(settings.solarSystemLossPct) { mutableStateOf(String.format(Locale.US, "%.1f", settings.solarSystemLossPct)) }
    var exportTariffStr by remember(settings.solarExportFeedInEurPerKwh) {
        mutableStateOf(String.format(Locale.US, "%.3f", settings.solarExportFeedInEurPerKwh))
    }

    val solarReport = remember(meters, readings, settings) {
        val pvMeters = meters.filter { it.type == MeterType.SOLAR_PV_EXPORT }
        val actualByMonth = mutableMapOf<Int, Double>()
        var totalExport = 0.0
        for (m in pvMeters) {
            val deltas = UtilityMeterEngine.computeConsumptionDeltas(m, readings)
            for (d in deltas) {
                totalExport += d.consumptionUnits
                val monthInt = d.currentReading.dateIso.drop(5).take(2).toIntOrNull()
                if (monthInt != null && monthInt in 1..12) {
                    // Assume ~38% direct daytime self-consumption on top of metered export for total PV estimate
                    actualByMonth[monthInt] = (actualByMonth[monthInt] ?: 0.0) + (d.consumptionUnits / 0.62)
                }
            }
        }
        val estimatedTotalProduced = if (totalExport > 0.0) totalExport / 0.62 else 0.0
        val utcOffsetHours = ZoneId.systemDefault().rules.getOffset(java.time.Instant.now()).totalSeconds / 3600.0
        SolarPvEngine.evaluatePerformance(
            config = settings.toSolarConfig(),
            date = LocalDate.now(),
            utcOffsetHours = utcOffsetHours,
            actualByMonth = actualByMonth,
            totalPvProducedKwh = estimatedTotalProduced,
            exportedToGridKwh = totalExport,
            importTariffEurPerKwh = settings.electricityTariffEurPerKwh,
            exportFeedInEurPerKwh = settings.solarExportFeedInEurPerKwh
        )
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Column {
                    Text(stringResource(R.string.solar_title), fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    Text(
                        stringResource(R.string.solar_subtitle),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // 2x2 KPI Row
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiTile(
                            label = stringResource(R.string.solar_kpi_today),
                            value = String.format(Locale.US, "%.1f kWh", solarReport.clearSkyDailyKwh),
                            subtitle = String.format(Locale.US, "Peak %.2f kW", solarReport.clearSkyPeakKw),
                            valueColor = GridColors.SolarOrange,
                            modifier = Modifier.weight(1f)
                        )
                        KpiTile(
                            label = stringResource(R.string.solar_kpi_annual),
                            value = String.format(Locale.US, "%.0f kWh", solarReport.clearSkyAnnualKwh),
                            subtitle = String.format(Locale.US, "%.1f kWp · %.0f° tilt", settings.solarPeakKwp, settings.solarTiltDeg),
                            valueColor = GridColors.Amber,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        KpiTile(
                            label = stringResource(R.string.solar_kpi_self_cons),
                            value = String.format(Locale.US, "%.0f%%", solarReport.selfConsumptionPct),
                            subtitle = String.format(Locale.US, "Exp %.0f kWh", solarReport.exportedKwh),
                            valueColor = GridColors.Emerald,
                            modifier = Modifier.weight(1f)
                        )
                        KpiTile(
                            label = stringResource(R.string.solar_kpi_value),
                            value = String.format(Locale.US, "€%.0f", solarReport.totalSolarValueEur),
                            subtitle = String.format(Locale.US, "Net-Bill €%.0f", solarReport.netBillingCreditEur),
                            valueColor = GridColors.Sky,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // Anomaly Diagnosis
            item {
                val diagColor = when (solarReport.anomalyStatus) {
                    SolarAnomalyStatus.SNOW_OR_INVERTER_OUTAGE -> GridColors.RedAlert
                    SolarAnomalyStatus.SHADING_OR_CLIPPING -> GridColors.Amber
                    SolarAnomalyStatus.HEALTHY_CLEAR, SolarAnomalyStatus.NORMAL_CLOUDY -> GridColors.Emerald
                    SolarAnomalyStatus.NO_DATA -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val diagText = when (solarReport.anomalyStatus) {
                    SolarAnomalyStatus.NO_DATA -> stringResource(R.string.solar_diag_nodata)
                    SolarAnomalyStatus.HEALTHY_CLEAR -> stringResource(R.string.solar_diag_healthy, solarReport.performanceRatioPct)
                    SolarAnomalyStatus.NORMAL_CLOUDY -> stringResource(R.string.solar_diag_cloudy, solarReport.performanceRatioPct)
                    SolarAnomalyStatus.SHADING_OR_CLIPPING -> stringResource(R.string.solar_diag_shading, solarReport.performanceRatioPct)
                    SolarAnomalyStatus.SNOW_OR_INVERTER_OUTAGE -> stringResource(R.string.solar_diag_snow, solarReport.performanceRatioPct)
                }
                SectionCard(title = stringResource(R.string.solar_diag_title), accentColor = diagColor) {
                    Text(diagText, fontSize = 12.sp, color = diagColor, fontWeight = FontWeight.Medium)
                    if (solarReport.actualPeriodKwh > 0.0) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = String.format(
                                Locale.US,
                                "Estimated Total PV: %.0f kWh vs Clear-Sky Envelope: %.0f kWh",
                                solarReport.actualPeriodKwh,
                                solarReport.expectedClearSkyPeriodKwh
                            ),
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // 12-Month Clear-Sky vs Actual Chart
            item {
                SectionCard(title = stringResource(R.string.solar_monthly_chart)) {
                    SolarMonthlyEnvelopeChart(monthly = solarReport.monthlyCurve)
                }
            }

            // Today's Hourly GTI Power Curve
            item {
                SectionCard(title = stringResource(R.string.solar_hourly_chart)) {
                    SolarHourlyCurveChart(hourly = solarReport.hourlyTodayProfile)
                }
            }

            // Array Geometry Configuration
            item {
                SectionCard(title = stringResource(R.string.solar_array_config)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = latStr,
                                onValueChange = { latStr = it },
                                label = { Text("Lat (°N)", fontSize = 11.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = lonStr,
                                onValueChange = { lonStr = it },
                                label = { Text("Lon (°E)", fontSize = 11.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = tiltStr,
                                onValueChange = { tiltStr = it },
                                label = { Text("Tilt (0–90°)", fontSize = 11.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = azStr,
                                onValueChange = { azStr = it },
                                label = { Text("Azimuth (180°=S)", fontSize = 11.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = kwpStr,
                                onValueChange = { kwpStr = it },
                                label = { Text("Peak kWp", fontSize = 11.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = lossStr,
                                onValueChange = { lossStr = it },
                                label = { Text("Derate Loss %", fontSize = 11.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        OutlinedTextField(
                            value = exportTariffStr,
                            onValueChange = { exportTariffStr = it },
                            label = { Text("Export Net-Billing Rate (€/kWh)", fontSize = 11.sp) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                scope.launch {
                                    container.settingsRepository.updateSolarConfig(
                                        latDeg = latStr.replace(',', '.').toDoubleOrNull() ?: settings.solarLatDeg,
                                        lonDeg = lonStr.replace(',', '.').toDoubleOrNull() ?: settings.solarLonDeg,
                                        tiltDeg = tiltStr.replace(',', '.').toDoubleOrNull() ?: settings.solarTiltDeg,
                                        azimuthDeg = azStr.replace(',', '.').toDoubleOrNull() ?: settings.solarAzimuthDeg,
                                        peakKwp = kwpStr.replace(',', '.').toDoubleOrNull() ?: settings.solarPeakKwp,
                                        systemLossPct = lossStr.replace(',', '.').toDoubleOrNull() ?: settings.solarSystemLossPct,
                                        exportFeedInEurPerKwh = exportTariffStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.solarExportFeedInEurPerKwh
                                    )
                                    snackbarHostState.showSnackbar(savedMsg)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.solar_save_config), fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}
