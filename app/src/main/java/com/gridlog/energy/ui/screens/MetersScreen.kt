package com.gridlog.energy.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.gridlog.energy.GridLogContainer
import com.gridlog.energy.R
import com.gridlog.energy.data.local.MeterEntity
import com.gridlog.energy.data.local.MeterReadingEntity
import com.gridlog.energy.data.model.MeterType
import com.gridlog.energy.data.model.ReadingSource
import com.gridlog.energy.domain.AlertSeverity
import com.gridlog.energy.domain.FatFingerCheckResult
import com.gridlog.energy.domain.LanTelemetryBridge
import com.gridlog.energy.domain.UtilityMeterEngine
import com.gridlog.energy.ui.SectionCard
import com.gridlog.energy.ui.components.MonthlyUtilityTrendChart
import com.gridlog.energy.ui.formatEur
import com.gridlog.energy.ui.labelRes
import com.gridlog.energy.ui.shareFile
import com.gridlog.energy.ui.theme.GridColors
import com.gridlog.energy.ui.writeExportTextFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MetersScreen(
    container: GridLogContainer
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val meters by container.repository.metersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val readings by container.repository.readingsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    val properties = remember(meters) { meters.map { it.propertyName }.distinct().sorted() }
    var selectedProperty by remember(properties) { mutableStateOf<String?>(null) }
    val visibleMeters = remember(meters, selectedProperty) {
        if (selectedProperty == null) meters else meters.filter { it.propertyName == selectedProperty }
    }

    val curYm = YearMonth.now().toString()
    val summaries = remember(visibleMeters, readings, curYm) {
        visibleMeters.map { UtilityMeterEngine.buildMeterSummary(it, readings, curYm) }
    }
    val leakAlerts = remember(visibleMeters, readings) {
        visibleMeters.mapNotNull { UtilityMeterEngine.detectSilentLeakOrStandbyDrift(it, readings) }
    }
    val monthlyTotals = remember(visibleMeters, readings) {
        UtilityMeterEngine.computeMonthlySummaries(visibleMeters, readings, maxMonths = 6)
    }

    var showAddMeterDialog by remember { mutableStateOf(false) }
    var readingTargetMeter by remember { mutableStateOf<MeterEntity?>(null) }
    var deleteTargetMeter by remember { mutableStateOf<MeterEntity?>(null) }
    var expandedHistoryIds by remember { mutableStateOf(setOf<Long>()) }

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
                        Text(
                            text = stringResource(R.string.meters_title),
                            fontWeight = FontWeight.Bold,
                            fontSize = 19.sp
                        )
                        Text(
                            text = stringResource(R.string.meters_subtitle),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(onClick = { showAddMeterDialog = true }) {
                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.meters_add_meter), fontSize = 11.sp)
                    }
                }
            }

            if (properties.size > 1) {
                item {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = selectedProperty == null,
                            onClick = { selectedProperty = null },
                            label = { Text(stringResource(R.string.meters_all_properties), fontSize = 11.sp) }
                        )
                        properties.forEach { prop ->
                            FilterChip(
                                selected = selectedProperty == prop,
                                onClick = { selectedProperty = prop },
                                label = { Text(prop, fontSize = 11.sp) }
                            )
                        }
                    }
                }
            }

            // Leak & Standby Drift Alerts
            if (leakAlerts.isNotEmpty()) {
                item {
                    SectionCard(
                        title = stringResource(R.string.meters_leak_section),
                        accentColor = GridColors.RedAlert
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            leakAlerts.forEach { alert ->
                                val borderColor = if (alert.severity == AlertSeverity.CRITICAL) {
                                    GridColors.RedAlert
                                } else {
                                    GridColors.Amber
                                }
                                Card(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(12.dp),
                                    colors = CardDefaults.cardColors(containerColor = borderColor.copy(alpha = 0.12f)),
                                    border = BorderStroke(1.dp, borderColor)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            Icons.Filled.Warning,
                                            contentDescription = null,
                                            tint = borderColor,
                                            modifier = Modifier.size(22.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Column {
                                            Text(
                                                text = stringResource(R.string.meters_leak_title_fmt, alert.meterName, alert.excessPct),
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 12.sp,
                                                color = borderColor
                                            )
                                            Text(
                                                text = stringResource(
                                                    R.string.meters_leak_detail_fmt,
                                                    alert.baselineMedianDaily,
                                                    alert.recentAvgDaily,
                                                    alert.unit,
                                                    alert.estimatedMonthlyWasteUnits,
                                                    formatEur(alert.estimatedMonthlyWasteEur)
                                                ),
                                                fontSize = 11.sp,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Monthly Utility Trend Chart
            if (monthlyTotals.isNotEmpty()) {
                item {
                    SectionCard(
                        title = stringResource(R.string.meters_monthly_section),
                        trailingAction = {
                            TextButton(
                                onClick = {
                                    scope.launch {
                                        val file = withContext(Dispatchers.IO) {
                                            val csv = LanTelemetryBridge.exportLedgerLogCsv(meters, readings)
                                            writeExportTextFile(context, "GridLog_LedgerLog_${LocalDate.now()}.csv", csv)
                                        }
                                        shareFile(context, file, "text/csv")
                                    }
                                }
                            ) {
                                Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(stringResource(R.string.meters_export_ledgerlog), fontSize = 10.sp)
                            }
                        }
                    ) {
                        MonthlyUtilityTrendChart(months = monthlyTotals)
                    }
                }
            }

            if (summaries.isEmpty()) {
                item {
                    SectionCard(title = stringResource(R.string.meters_list_section)) {
                        Text(
                            text = stringResource(R.string.meters_empty),
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(summaries, key = { it.meter.id }) { summary ->
                    val meter = summary.meter
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = meter.name,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 14.sp,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = "${meter.propertyName} · ${stringResource(meter.type.labelRes())}" +
                                            if (meter.serialNumber.isNotBlank()) " · #${meter.serialNumber}" else "",
                                        fontSize = 10.sp,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = summary.latestReading?.let {
                                            String.format(Locale.US, "%.1f %s", it.readingValue, meter.unit)
                                        } ?: "—",
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = GridColors.SolarOrange
                                    )
                                    IconButton(
                                        onClick = { deleteTargetMeter = meter },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = stringResource(R.string.meters_delete_confirm),
                                            tint = GridColors.Slate,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(6.dp))
                            val gasKwhSuffix = if (meter.type == MeterType.NATURAL_GAS) {
                                String.format(Locale.US, " (%.0f kWh)", UtilityMeterEngine.gasM3ToKwh(summary.lifetimeConsumption))
                            } else {
                                ""
                            }
                            Text(
                                text = stringResource(
                                    R.string.meters_summary_fmt,
                                    summary.lifetimeConsumption,
                                    meter.unit,
                                    gasKwhSuffix,
                                    summary.currentMonthConsumption,
                                    formatEur(summary.currentMonthCostEur),
                                    summary.rollingDailyAvg
                                ),
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = stringResource(
                                    R.string.meters_counts_fmt,
                                    summary.readingCount,
                                    summary.swapCount,
                                    summary.rolloverCount,
                                    summary.photoProofCount
                                ),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.primary
                            )

                            Spacer(modifier = Modifier.height(10.dp))
                            val isExpanded = meter.id in expandedHistoryIds
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Button(onClick = { readingTargetMeter = meter }) {
                                    Text(stringResource(R.string.meters_add_reading), fontSize = 11.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        expandedHistoryIds = if (isExpanded) {
                                            expandedHistoryIds - meter.id
                                        } else {
                                            expandedHistoryIds + meter.id
                                        }
                                    }
                                ) {
                                    Text(stringResource(R.string.meters_history_toggle, summary.readingCount), fontSize = 10.sp)
                                    Icon(
                                        if (isExpanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = null,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val file = withContext(Dispatchers.IO) {
                                                val rep = UtilityMeterEngine.buildDisputeReport(
                                                    meter = meter,
                                                    readings = readings,
                                                    generatedDateIso = LocalDate.now().toString()
                                                )
                                                writeExportTextFile(
                                                    context,
                                                    "GridLog_Dispute_${meter.id}_${LocalDate.now()}.md",
                                                    rep.markdownContent
                                                )
                                            }
                                            shareFile(context, file, "text/markdown")
                                        }
                                    }
                                ) {
                                    Text(stringResource(R.string.meters_dispute_md), fontSize = 10.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val file = withContext(Dispatchers.IO) {
                                                val rep = UtilityMeterEngine.buildDisputeReport(
                                                    meter = meter,
                                                    readings = readings,
                                                    generatedDateIso = LocalDate.now().toString()
                                                )
                                                writeExportTextFile(
                                                    context,
                                                    "GridLog_Dispute_${meter.id}_${LocalDate.now()}.csv",
                                                    rep.csvContent
                                                )
                                            }
                                            shareFile(context, file, "text/csv")
                                        }
                                    }
                                ) {
                                    Text(stringResource(R.string.meters_dispute_csv), fontSize = 10.sp)
                                }
                            }

                            if (isExpanded) {
                                val meterReadings = readings
                                    .filter { it.meterId == meter.id }
                                    .sortedWith(compareByDescending<MeterReadingEntity> { it.timestampMs }.thenByDescending { it.id })
                                val deltaByReadingId = summary.deltas.associateBy { it.currentReading.id }
                                if (meterReadings.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        meterReadings.forEach { r ->
                                            val stepDelta = deltaByReadingId[r.id]
                                            val badges = buildList {
                                                if (r.isMeterSwap) add("SWAP")
                                                if (stepDelta?.isRollover == true) add("ROLLOVER")
                                                if (r.photoUri.isNotBlank()) add("PHOTO")
                                            }.joinToString("·")
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(
                                                        text = "${r.dateIso}  ${String.format(Locale.US, "%.2f %s", r.readingValue, meter.unit)}" +
                                                            (stepDelta?.let { String.format(Locale.US, " (+%.1f)", it.consumptionUnits) } ?: "") +
                                                            if (badges.isNotBlank()) " [$badges]" else "",
                                                        fontFamily = FontFamily.Monospace,
                                                        fontSize = 10.sp,
                                                        color = MaterialTheme.colorScheme.onSurface
                                                    )
                                                    if (r.notes.isNotBlank()) {
                                                        Text(
                                                            text = r.notes,
                                                            fontSize = 9.sp,
                                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                            maxLines = 1
                                                        )
                                                    }
                                                }
                                                IconButton(
                                                    onClick = { scope.launch { container.repository.deleteReading(r) } },
                                                    modifier = Modifier.size(28.dp)
                                                ) {
                                                    Icon(
                                                        Icons.Filled.Delete,
                                                        contentDescription = stringResource(R.string.meters_delete_confirm),
                                                        tint = GridColors.Slate,
                                                        modifier = Modifier.size(14.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAddMeterDialog) {
        AddMeterDialog(
            onDismiss = { showAddMeterDialog = false },
            onSave = { meter ->
                scope.launch {
                    container.repository.addMeter(meter)
                    showAddMeterDialog = false
                }
            }
        )
    }

    readingTargetMeter?.let { target ->
        AddReadingDialog(
            meter = target,
            existingReadings = readings.filter { it.meterId == target.id },
            onDismiss = { readingTargetMeter = null },
            onSave = { reading ->
                scope.launch {
                    container.repository.addReading(reading)
                    readingTargetMeter = null
                }
            }
        )
    }

    deleteTargetMeter?.let { target ->
        AlertDialog(
            onDismissRequest = { deleteTargetMeter = null },
            title = { Text(stringResource(R.string.meters_delete_title)) },
            text = { Text(stringResource(R.string.meters_delete_body, target.name)) },
            confirmButton = {
                Button(
                    onClick = {
                        deleteTargetMeter = null
                        scope.launch { container.repository.deleteMeter(target) }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GridColors.RedAlert)
                ) {
                    Text(stringResource(R.string.meters_delete_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTargetMeter = null }) {
                    Text(stringResource(R.string.meters_cancel))
                }
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AddMeterDialog(
    onDismiss: () -> Unit,
    onSave: (MeterEntity) -> Unit
) {
    var property by remember { mutableStateOf("Home") }
    var name by remember { mutableStateOf("") }
    var serial by remember { mutableStateOf("") }
    var selectedType by remember { mutableStateOf(MeterType.ELECTRICITY_IMPORT) }
    var dialDigits by remember { mutableStateOf("5") }
    var unitPrice by remember { mutableStateOf("0.175") }
    var fixedFee by remember { mutableStateOf("5.50") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.meters_add_meter)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    MeterType.entries.forEach { t ->
                        FilterChip(
                            selected = selectedType == t,
                            onClick = {
                                selectedType = t
                                when {
                                    t.isWater -> { unitPrice = "2.65"; fixedFee = "1.80" }
                                    t == MeterType.NATURAL_GAS -> { unitPrice = "0.78"; fixedFee = "3.50" }
                                    t == MeterType.SOLAR_PV_EXPORT -> { unitPrice = "0.068"; fixedFee = "0.00"; dialDigits = "0" }
                                    t == MeterType.SOLAR_PV_GENERATION || t == MeterType.HEAT_PUMP_THERMAL -> {
                                        unitPrice = "0.00"; fixedFee = "0.00"; dialDigits = "0"
                                    }
                                    else -> { unitPrice = "0.175"; fixedFee = "5.50" }
                                }
                            },
                            label = { Text(stringResource(t.labelRes()), fontSize = 10.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = property,
                    onValueChange = { property = it },
                    label = { Text(stringResource(R.string.meters_field_property)) },
                    singleLine = true
                )
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.meters_field_name)) },
                    singleLine = true
                )
                OutlinedTextField(
                    value = serial,
                    onValueChange = { serial = it },
                    label = { Text(stringResource(R.string.meters_field_serial)) },
                    singleLine = true
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = dialDigits,
                        onValueChange = { dialDigits = it },
                        label = { Text(stringResource(R.string.meters_field_dial_digits), fontSize = 10.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = unitPrice,
                        onValueChange = { unitPrice = it },
                        label = { Text(stringResource(R.string.meters_field_unit_price), fontSize = 10.sp) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                OutlinedTextField(
                    value = fixedFee,
                    onValueChange = { fixedFee = it },
                    label = { Text(stringResource(R.string.meters_field_fixed_fee)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val safeName = name.trim().ifBlank { selectedType.name }
                    onSave(
                        MeterEntity(
                            propertyName = property.trim().ifBlank { "Home" },
                            name = safeName,
                            serialNumber = serial.trim(),
                            type = selectedType,
                            unit = selectedType.defaultUnit,
                            dialDigits = (dialDigits.toIntOrNull() ?: 5).coerceIn(0, 10),
                            unitPriceEur = unitPrice.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
                            fixedMonthlyEur = fixedFee.replace(',', '.').toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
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

@Composable
private fun AddReadingDialog(
    meter: MeterEntity,
    existingReadings: List<MeterReadingEntity>,
    onDismiss: () -> Unit,
    onSave: (MeterReadingEntity) -> Unit
) {
    val context = LocalContext.current
    var dateStr by remember { mutableStateOf(LocalDate.now().toString()) }
    var valueStr by remember { mutableStateOf("") }
    var isSwap by remember { mutableStateOf(false) }
    var oldFinalStr by remember { mutableStateOf("") }
    var newSerial by remember { mutableStateOf("") }
    var notes by remember { mutableStateOf("") }
    var photoUri by remember { mutableStateOf("") }
    var validationError by remember { mutableStateOf<String?>(null) }
    var pendingWarning by remember { mutableStateOf<Pair<MeterReadingEntity, FatFingerCheckResult>?>(null) }
    val errSwapOld = stringResource(R.string.meters_swap_old_required)
    val errNonNeg = stringResource(R.string.meters_value_nonneg)

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            photoUri = uri.toString()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${stringResource(R.string.meters_add_reading)} · ${meter.name}") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = dateStr,
                    onValueChange = { dateStr = it },
                    label = { Text(stringResource(R.string.meters_field_date)) },
                    singleLine = true
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.meters_swap_toggle), fontSize = 12.sp, modifier = Modifier.weight(1f))
                    Switch(checked = isSwap, onCheckedChange = { isSwap = it; validationError = null })
                }

                if (isSwap) {
                    OutlinedTextField(
                        value = oldFinalStr,
                        onValueChange = { oldFinalStr = it; validationError = null },
                        label = { Text(stringResource(R.string.meters_old_final)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true
                    )
                }

                OutlinedTextField(
                    value = valueStr,
                    onValueChange = { valueStr = it; validationError = null },
                    label = {
                        Text(
                            if (isSwap) stringResource(R.string.meters_new_initial)
                            else "${stringResource(R.string.meters_field_value)} (${meter.unit})"
                        )
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true
                )

                if (isSwap) {
                    OutlinedTextField(
                        value = newSerial,
                        onValueChange = { newSerial = it },
                        label = { Text(stringResource(R.string.meters_new_serial)) },
                        singleLine = true
                    )
                }

                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text(stringResource(R.string.meters_field_notes)) },
                    singleLine = true
                )

                validationError?.let { err ->
                    Text(text = err, color = GridColors.RedAlert, fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = { photoPicker.launch(arrayOf("image/*")) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.CameraAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (photoUri.isNotBlank()) stringResource(R.string.meters_photo_attached)
                        else stringResource(R.string.meters_attach_photo),
                        fontSize = 11.sp
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val v = valueStr.replace(',', '.').toDoubleOrNull()
                    if (v == null || v < 0.0) {
                        validationError = errNonNeg
                        return@Button
                    }
                    val oldFinal = if (isSwap) oldFinalStr.replace(',', '.').toDoubleOrNull() else null
                    if (isSwap && existingReadings.isNotEmpty() && (oldFinal == null || oldFinal < 0.0)) {
                        validationError = errSwapOld
                        return@Button
                    }
                    val parsedDate = runCatching { LocalDate.parse(dateStr.trim()) }.getOrNull() ?: LocalDate.now()
                    val tsMs = if (parsedDate == LocalDate.now()) {
                        System.currentTimeMillis()
                    } else {
                        parsedDate.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
                    }
                    val candidate = MeterReadingEntity(
                        meterId = meter.id,
                        timestampMs = tsMs,
                        dateIso = parsedDate.toString(),
                        readingValue = v,
                        isMeterSwap = isSwap,
                        oldMeterFinalReading = oldFinal,
                        newMeterSerial = newSerial.trim(),
                        photoUri = photoUri,
                        notes = notes.trim(),
                        source = ReadingSource.MANUAL
                    )
                    val check = UtilityMeterEngine.checkFatFingerJump(meter, existingReadings, candidate)
                    if (check.isWarning) {
                        pendingWarning = candidate to check
                    } else {
                        onSave(candidate)
                    }
                }
            ) {
                Text(stringResource(R.string.meters_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.meters_cancel)) }
        }
    )

    pendingWarning?.let { (candidate, check) ->
        AlertDialog(
            onDismissRequest = { pendingWarning = null },
            title = { Text(stringResource(R.string.meters_fat_finger_title), color = GridColors.Amber) },
            text = {
                Text(
                    text = if (check.isDecreaseAnomaly) {
                        stringResource(R.string.meters_decrease_body)
                    } else {
                        stringResource(
                            R.string.meters_fat_finger_body,
                            check.spikeRatio,
                            check.candidateDelta,
                            meter.unit
                        )
                    }
                )
            },
            confirmButton = {
                Button(onClick = {
                    pendingWarning = null
                    onSave(candidate)
                }) {
                    Text(stringResource(R.string.meters_confirm_save))
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingWarning = null }) {
                    Text(stringResource(R.string.meters_cancel))
                }
            }
        )
    }
}
