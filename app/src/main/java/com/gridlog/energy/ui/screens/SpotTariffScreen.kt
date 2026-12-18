package com.gridlog.energy.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gridlog.energy.GridLogContainer
import com.gridlog.energy.R
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.prefs.GridLogSettings
import com.gridlog.energy.domain.HeatPumpCopEngine
import com.gridlog.energy.domain.SolarPvEngine
import com.gridlog.energy.domain.SpotTariffEngine
import com.gridlog.energy.domain.UtilityMeterEngine
import com.gridlog.energy.ui.SectionCard
import com.gridlog.energy.ui.components.SpotTariffBarChart
import com.gridlog.energy.ui.formatEur
import com.gridlog.energy.ui.shareFile
import com.gridlog.energy.ui.theme.GridColors
import com.gridlog.energy.ui.toHeatingInputs
import com.gridlog.energy.ui.toSolarConfig
import com.gridlog.energy.ui.toTariffConfig
import com.gridlog.energy.util.EnergyStoryCardRenderer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpotTariffScreen(
    container: GridLogContainer,
    settings: GridLogSettings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val slots by container.repository.observeSpotForZone(settings.biddingZone)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val meters by container.repository.metersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val readings by container.repository.readingsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val heatingLogs by container.repository.heatingLogsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    var durationMin by remember(settings.windowDurationMinutes) { mutableIntStateOf(settings.windowDurationMinutes) }
    var loadKw by remember(settings.windowLoadKw) { mutableDoubleStateOf(settings.windowLoadKw) }
    var isFetching by remember { mutableStateOf(false) }

    val tariff = remember(settings) { settings.toTariffConfig() }
    var nowSec by remember { mutableLongStateOf(Instant.now().epochSecond) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            nowSec = Instant.now().epochSecond
        }
    }
    val breakdowns = remember(slots, tariff) {
        slots.map { SpotTariffEngine.computeSlotCost(it, tariff) }
    }
    val currentSlot = remember(slots, tariff, nowSec) {
        SpotTariffEngine.findCurrentSlot(slots, nowSec)?.let { SpotTariffEngine.computeSlotCost(it, tariff) }
    }
    val cheapestWindow = remember(slots, tariff, durationMin, loadKw, nowSec) {
        SpotTariffEngine.findCheapestWindow(slots, tariff, durationMin, loadKw, nowSec)
    }

    val optInMsg = stringResource(R.string.spot_elering_optin_needed)
    val csvReadErrMsg = stringResource(R.string.spot_csv_read_error)
    val csvNoRowsMsg = stringResource(R.string.spot_csv_no_rows)
    val eleringFailMsg = stringResource(R.string.spot_elering_fail)
    val csvPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (raw.isNullOrBlank()) {
                    snackbarHostState.showSnackbar(csvReadErrMsg)
                } else {
                    val res = container.repository.importSpotCsv(raw, settings.biddingZone)
                    if (res.slots.isNotEmpty()) {
                        snackbarHostState.showSnackbar(
                            context.resources.getQuantityString(
                                R.plurals.spot_csv_ok,
                                res.slots.size,
                                res.slots.size,
                                res.detectedMtuMinutes
                            )
                        )
                    } else {
                        snackbarHostState.showSnackbar(res.warnings.firstOrNull() ?: csvNoRowsMsg)
                    }
                }
            }
        }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbarHostState) }) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Header + Bidding Zone Switcher
            item {
                Column {
                    Text(
                        text = stringResource(R.string.spot_title),
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = stringResource(R.string.spot_subtitle),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BiddingZone.entries.forEach { zone ->
                            FilterChip(
                                selected = settings.biddingZone == zone,
                                onClick = {
                                    scope.launch {
                                        container.settingsRepository.setBiddingZone(zone, syncDefaultVat = true)
                                        container.repository.ensureInitialOfflineSpotSeeded()
                                        container.repository.refreshWidget()
                                    }
                                },
                                label = { Text("${zone.name} (${zone.formattedVatPct()})", fontSize = 11.sp) }
                            )
                        }
                    }
                }
            }

            // Hero Current 15-Min Tariff Card
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(
                        1.5.dp,
                        if (currentSlot?.isNegativeSpot == true) GridColors.Emerald else GridColors.SolarOrange
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.spot_current_label),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.primary
                            )
                            val mtuTxt = currentSlot?.let { "${settings.biddingZone.name} · ${it.durationMinutes}m MTU" }
                                ?: settings.biddingZone.name
                            Text(
                                text = mtuTxt,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (currentSlot == null) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = stringResource(R.string.spot_no_data),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 13.sp
                            )
                        } else {
                            if (currentSlot.isNegativeSpot) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Surface(
                                    color = GridColors.Emerald.copy(alpha = 0.2f),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(
                                        text = stringResource(R.string.spot_negative_badge),
                                        color = GridColors.Emerald,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = String.format(Locale.US, "%.2f ct/kWh", currentSlot.totalCentsPerKwh),
                                fontFamily = FontFamily.Monospace,
                                fontWeight = FontWeight.Bold,
                                fontSize = 34.sp,
                                color = if (currentSlot.isNegativeSpot) GridColors.Emerald else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = stringResource(
                                    R.string.spot_breakdown_fmt,
                                    currentSlot.spotEurPerMwh,
                                    currentSlot.spotEurPerKwh * 100.0,
                                    currentSlot.marginEurPerKwh * 100.0,
                                    currentSlot.distributionEurPerKwh * 100.0,
                                    settings.vatRatePct,
                                    currentSlot.vatEurPerKwh * 100.0
                                ),
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // Cheapest Contiguous Load Window Optimizer
            item {
                SectionCard(title = stringResource(R.string.spot_window_section)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val presets = listOf(
                            Triple(R.string.spot_preset_ev, 240, 7.4),
                            Triple(R.string.spot_preset_dish, 120, 1.8),
                            Triple(R.string.spot_preset_boiler, 90, 2.0),
                            Triple(R.string.spot_preset_hp, 180, 2.5)
                        )
                        presets.forEach { (lbl, mins, kw) ->
                            FilterChip(
                                selected = durationMin == mins && kotlin.math.abs(loadKw - kw) < 0.05,
                                onClick = {
                                    durationMin = mins
                                    loadKw = kw
                                    scope.launch {
                                        container.settingsRepository.updateWindowConfig(mins, kw)
                                        container.repository.refreshWidget()
                                    }
                                },
                                label = { Text(stringResource(lbl), fontSize = 10.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    val durLabel = if (durationMin >= 60) {
                        String.format(Locale.US, "%.2fh (%dm)", durationMin / 60.0, durationMin)
                    } else {
                        "${durationMin}m"
                    }
                    Text(
                        text = stringResource(R.string.spot_duration_fmt, durLabel),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Slider(
                        value = durationMin.toFloat(),
                        onValueChange = { durationMin = ((it / 15f).roundToInt() * 15).coerceIn(15, 720) },
                        onValueChangeFinished = {
                            scope.launch {
                                container.settingsRepository.updateWindowConfig(durationMin, loadKw)
                                container.repository.refreshWidget()
                            }
                        },
                        valueRange = 15f..720f,
                        steps = 46
                    )
                    Text(
                        text = stringResource(R.string.spot_load_fmt, loadKw),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace
                    )
                    Slider(
                        value = loadKw.toFloat(),
                        onValueChange = { loadKw = ((it * 10f).roundToInt() / 10.0).coerceIn(0.5, 11.0) },
                        onValueChangeFinished = {
                            scope.launch {
                                container.settingsRepository.updateWindowConfig(durationMin, loadKw)
                                container.repository.refreshWidget()
                            }
                        },
                        valueRange = 0.5f..11.0f
                    )

                    if (cheapestWindow != null) {
                        val tf = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
                        val startStr = tf.format(Instant.ofEpochSecond(cheapestWindow.startEpochSec))
                        val endStr = tf.format(Instant.ofEpochSecond(cheapestWindow.endEpochSec))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, GridColors.Emerald.copy(alpha = 0.6f))
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${stringResource(R.string.spot_best_window_title)}: $startStr – $endStr",
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 14.sp,
                                        color = GridColors.Emerald
                                    )
                                    Text(
                                        text = String.format(Locale.US, "%.1f ct/kWh", cheapestWindow.avgTotalCentsPerKwh),
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                        fontSize = 13.sp,
                                        color = GridColors.SolarOrange
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = stringResource(
                                        R.string.spot_window_cost_fmt,
                                        cheapestWindow.totalEnergyKwh,
                                        formatEur(cheapestWindow.windowCostEur),
                                        formatEur(cheapestWindow.runNowCostEur)
                                    ),
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = stringResource(
                                        R.string.spot_window_savings_fmt,
                                        stringResource(R.string.spot_run_now_vs),
                                        formatEur(cheapestWindow.savingsVsNowEur),
                                        cheapestWindow.savingsVsNowPct,
                                        formatEur(cheapestWindow.savingsVsPeakEur)
                                    ),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = GridColors.Emerald
                                )
                            }
                        }
                    }
                }
            }

            // 96-Slot Spot Chart
            item {
                SectionCard(title = stringResource(R.string.spot_chart_section)) {
                    SpotTariffBarChart(
                        slots = breakdowns,
                        cheapestWindow = cheapestWindow,
                        nowEpochSec = nowSec
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.spot_chart_legend),
                        fontSize = 10.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Actions: Live Elering (opt-in), Offline CSV, Simulated Curve, 1080x1350 Card PNG
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (!settings.eleringApiOptIn) {
                                    scope.launch { snackbarHostState.showSnackbar(optInMsg) }
                                    return@Button
                                }
                                isFetching = true
                                scope.launch {
                                    val res = container.repository.fetchLiveEleringPrices(settings.biddingZone)
                                    isFetching = false
                                    res.onSuccess { parsed ->
                                        snackbarHostState.showSnackbar(
                                            context.resources.getQuantityString(
                                                R.plurals.spot_elering_ok,
                                                parsed.slots.size,
                                                parsed.slots.size,
                                                parsed.detectedMtuMinutes,
                                                settings.biddingZone.name
                                            )
                                        )
                                    }.onFailure { err ->
                                        snackbarHostState.showSnackbar(err.message ?: eleringFailMsg)
                                    }
                                }
                            },
                            enabled = !isFetching,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (isFetching) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            } else {
                                Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.spot_fetch_elering), fontSize = 11.sp)
                        }

                        OutlinedButton(
                            onClick = { csvPicker.launch(arrayOf("text/*", "text/csv", "application/octet-stream")) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.spot_import_csv), fontSize = 11.sp)
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val count = container.repository.loadSimulatedSpotCurve(settings.biddingZone)
                                    snackbarHostState.showSnackbar(
                                        context.resources.getQuantityString(R.plurals.spot_sim_ok, count, count)
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.spot_load_sim), fontSize = 11.sp)
                        }
                    }

                    Button(
                        onClick = {
                            scope.launch {
                                val pngFile = withContext(Dispatchers.Default) {
                                    val curYm = YearMonth.now().toString()
                                    val summaries = meters.map { UtilityMeterEngine.buildMeterSummary(it, readings, curYm) }
                                    val leakAlerts = meters.mapNotNull { UtilityMeterEngine.detectSilentLeakOrStandbyDrift(it, readings) }
                                    val monthlyCost = summaries.sumOf { it.currentMonthCostEur }

                                    val solarReport = SolarPvEngine.buildReportFromMeters(
                                        config = settings.toSolarConfig(),
                                        meters = meters,
                                        readings = readings,
                                        importTariffEurPerKwh = settings.electricityTariffEurPerKwh,
                                        exportFeedInEurPerKwh = settings.solarExportFeedInEurPerKwh,
                                        estimatedSelfConsumptionPct = settings.solarEstimatedSelfConsPct,
                                        date = LocalDate.now()
                                    )
                                    val heatReport = HeatPumpCopEngine.analyzeSeason(
                                        logs = heatingLogs,
                                        inputs = settings.toHeatingInputs()
                                    )
                                    EnergyStoryCardRenderer.renderToFile(
                                        context = context,
                                        zone = settings.biddingZone,
                                        slotBreakdowns = breakdowns,
                                        currentSlot = currentSlot,
                                        cheapestWindow = cheapestWindow,
                                        monthlyUtilityCostEur = monthlyCost,
                                        activeMetersCount = meters.size,
                                        activeLeakAlertsCount = leakAlerts.size,
                                        solarReport = solarReport,
                                        heatReport = heatReport,
                                        nowEpochSec = nowSec
                                    )
                                }
                                shareFile(context, pngFile, "image/png")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.spot_share_card), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
