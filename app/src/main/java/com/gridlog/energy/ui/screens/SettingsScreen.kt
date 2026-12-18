package com.gridlog.energy.ui.screens

import android.content.Intent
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BroadcastOnHome
import androidx.compose.material.icons.filled.Router
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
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
import com.gridlog.energy.data.model.AppThemeMode
import com.gridlog.energy.data.model.LanDeviceKind
import com.gridlog.energy.data.model.MeterType
import com.gridlog.energy.data.prefs.GridLogSettings
import com.gridlog.energy.domain.LanTelemetryBridge
import com.gridlog.energy.domain.LanTelemetrySnapshot
import com.gridlog.energy.domain.SpotTariffEngine
import com.gridlog.energy.service.AutomationBroadcastEmitter
import com.gridlog.energy.ui.SectionCard
import com.gridlog.energy.ui.labelRes
import com.gridlog.energy.ui.shareFile
import com.gridlog.energy.ui.theme.GridColors
import com.gridlog.energy.ui.toTariffConfig
import com.gridlog.energy.ui.writeExportTextFile
import com.gridlog.energy.util.AppLanguage
import com.gridlog.energy.util.AppLocaleManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    container: GridLogContainer,
    settings: GridLogSettings
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    val meters by container.repository.metersFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val readings by container.repository.readingsFlow.collectAsStateWithLifecycle(initialValue = emptyList())
    val slots by container.repository.observeSpotForZone(settings.biddingZone)
        .collectAsStateWithLifecycle(initialValue = emptyList())

    var lanKind by remember(settings.lanDeviceKind) { mutableStateOf(settings.lanDeviceKind) }
    var lanUrl by remember(settings.lanDeviceUrl) { mutableStateOf(settings.lanDeviceUrl) }
    var lanHaToken by remember(settings.lanHaToken) { mutableStateOf(settings.lanHaToken) }
    var showHaToken by remember { mutableStateOf(false) }
    var lastLanSnap by remember { mutableStateOf<LanTelemetrySnapshot?>(null) }

    var vatStr by remember(settings.vatRatePct) { mutableStateOf(String.format(Locale.US, "%.1f", settings.vatRatePct)) }
    var distStr by remember(settings.distributionEurPerKwh) { mutableStateOf(String.format(Locale.US, "%.4f", settings.distributionEurPerKwh)) }
    var marginStr by remember(settings.supplierMarginEurPerKwh) { mutableStateOf(String.format(Locale.US, "%.4f", settings.supplierMarginEurPerKwh)) }
    var fixedStr by remember(settings.fixedMonthlyFeeEur) { mutableStateOf(String.format(Locale.US, "%.2f", settings.fixedMonthlyFeeEur)) }
    var vatNeg by remember(settings.applyVatToNegativeSpot) { mutableStateOf(settings.applyVatToNegativeSpot) }

    var currentLanguage by remember { mutableStateOf(AppLocaleManager.getCurrentLanguage(context)) }
    var showClearConfirm by remember { mutableStateOf(false) }

    val urlValidation = remember(lanUrl) { LanTelemetryBridge.validateLanUrl(lanUrl) }
    val ledgerLogInstalled = remember(context) {
        val pm = context.packageManager
        listOf("com.ledgerlog.finance", "com.ledgerlog.finance.debug").any { pkg ->
            runCatching { pm.getPackageInfo(pkg, 0) }.isSuccess
        }
    }
    val savedMsg = stringResource(R.string.settings_saved_msg)
    val demoLoadedMsg = stringResource(R.string.settings_demo_loaded)
    val loghubMissingMsg = stringResource(R.string.settings_loghub_missing)
    val broadcastSentMsg = stringResource(R.string.settings_broadcast_sent)
    val lanFailMsg = stringResource(R.string.settings_lan_fail)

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
                    Text(stringResource(R.string.settings_title), fontWeight = FontWeight.Bold, fontSize = 19.sp)
                    Text(
                        stringResource(R.string.settings_subtitle),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Section 1: Opt-In Network Privacy Controls (OFF by default)
            item {
                SectionCard(
                    title = stringResource(R.string.settings_privacy_section),
                    accentColor = GridColors.Emerald
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_elering_toggle), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(
                                stringResource(R.string.settings_elering_desc),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.eleringApiOptIn,
                            onCheckedChange = { enabled ->
                                scope.launch { container.settingsRepository.setEleringApiOptIn(enabled) }
                            }
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 8.dp),
                        color = MaterialTheme.colorScheme.outline
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_lan_toggle), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(
                                stringResource(R.string.settings_lan_desc),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.lanBridgeOptIn,
                            onCheckedChange = { enabled ->
                                scope.launch { container.settingsRepository.setLanBridgeOptIn(enabled) }
                            }
                        )
                    }
                }
            }

            // Section 2: Shelly Gen2/3 & Home Assistant LAN Bridge
            item {
                SectionCard(title = stringResource(R.string.settings_lan_section)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = lanKind == LanDeviceKind.SHELLY_GEN2,
                            onClick = {
                                lanKind = LanDeviceKind.SHELLY_GEN2
                                if (lanUrl.contains("/api/states/")) {
                                    lanUrl = "http://192.168.1.50/rpc/Shelly.GetStatus"
                                }
                            },
                            label = { Text("Shelly Gen2/3", fontSize = 11.sp) }
                        )
                        FilterChip(
                            selected = lanKind == LanDeviceKind.HOME_ASSISTANT,
                            onClick = {
                                lanKind = LanDeviceKind.HOME_ASSISTANT
                                if (lanUrl.contains("Shelly.GetStatus")) {
                                    lanUrl = "http://homeassistant.local:8123/api/states/sensor.grid_power"
                                }
                            },
                            label = { Text("Home Assistant", fontSize = 11.sp) }
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedTextField(
                        value = lanUrl,
                        onValueChange = { lanUrl = it },
                        label = { Text(stringResource(R.string.settings_lan_url_label), fontSize = 11.sp) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Filled.Security,
                            contentDescription = null,
                            tint = if (urlValidation.isAllowed) GridColors.Emerald else GridColors.RedAlert,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = urlValidation.reason,
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                            color = if (urlValidation.isAllowed) GridColors.Emerald else GridColors.RedAlert
                        )
                    }
                    if (lanKind == LanDeviceKind.HOME_ASSISTANT) {
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = lanHaToken,
                            onValueChange = { lanHaToken = it },
                            label = { Text(stringResource(R.string.settings_lan_ha_token), fontSize = 11.sp) },
                            visualTransformation = if (showHaToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showHaToken = !showHaToken }) {
                                    Icon(
                                        imageVector = if (showHaToken) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    container.settingsRepository.updateLanConfig(lanKind, lanUrl, lanHaToken)
                                    snackbarHostState.showSnackbar(savedMsg)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.settings_lan_save), fontSize = 11.sp)
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    container.settingsRepository.updateLanConfig(lanKind, lanUrl, lanHaToken)
                                    val res = container.repository.pollLanTelemetry()
                                    res.onSuccess { snap ->
                                        lastLanSnap = snap
                                        snackbarHostState.showSnackbar(
                                            context.getString(R.string.settings_lan_ok_fmt, snap.label)
                                        )
                                    }.onFailure { err ->
                                        snackbarHostState.showSnackbar(err.message ?: lanFailMsg)
                                    }
                                }
                            },
                            enabled = urlValidation.isAllowed,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Filled.Router, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(stringResource(R.string.settings_lan_poll), fontSize = 11.sp)
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            val sample = if (lanKind == LanDeviceKind.SHELLY_GEN2) {
                                """{"em:0":{"total_act_power":1842.5,"a_voltage":231.4,"total_current":8.1},"emdata:0":{"total_act":1482510.0,"total_act_ret":612400.0}}"""
                            } else {
                                """{"entity_id":"sensor.grid_power","state":"1.84","attributes":{"unit_of_measurement":"kW","friendly_name":"Home Grid Power"}}"""
                            }
                            val parsed = if (lanKind == LanDeviceKind.SHELLY_GEN2) {
                                LanTelemetryBridge.parseShellyGen2Status(sample)
                            } else {
                                LanTelemetryBridge.parseHomeAssistantState(sample)
                            }
                            parsed.onSuccess { lastLanSnap = it }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.settings_lan_test_offline), fontSize = 11.sp)
                    }

                    lastLanSnap?.let { snap ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, GridColors.SolarOrange.copy(alpha = 0.6f))
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(snap.label, fontWeight = FontWeight.Bold, fontSize = 12.sp, color = GridColors.SolarOrange)
                                Text(
                                    text = buildString {
                                        snap.powerW?.let { append(String.format(Locale.US, "Power: %.1f W  ", it)) }
                                        snap.totalEnergyKwh?.let { append(String.format(Locale.US, "Import: %.2f kWh  ", it)) }
                                        snap.exportEnergyKwh?.let { append(String.format(Locale.US, "Export: %.2f kWh", it)) }
                                    },
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 11.sp
                                )
                                val elecMeter = meters.firstOrNull { it.type == MeterType.ELECTRICITY_IMPORT }
                                    ?: meters.firstOrNull { it.type == MeterType.ELECTRICITY_DUAL_DAY }
                                val exportMeter = meters.firstOrNull { it.type == MeterType.SOLAR_PV_EXPORT }
                                if (snap.totalEnergyKwh != null && elecMeter != null) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                container.repository.recordLanEnergyReading(elecMeter.id, snap)
                                                snackbarHostState.showSnackbar(
                                                    context.getString(
                                                        R.string.settings_lan_logged_fmt,
                                                        snap.totalEnergyKwh,
                                                        elecMeter.name
                                                    )
                                                )
                                            }
                                        }
                                    ) {
                                        Text(stringResource(R.string.settings_lan_log_meter), fontSize = 11.sp)
                                    }
                                }
                                if (snap.exportEnergyKwh != null && exportMeter != null) {
                                    TextButton(
                                        onClick = {
                                            scope.launch {
                                                container.repository.recordLanEnergyReading(
                                                    exportMeter.id,
                                                    snap,
                                                    overrideEnergyKwh = snap.exportEnergyKwh
                                                )
                                                snackbarHostState.showSnackbar(
                                                    context.getString(
                                                        R.string.settings_lan_logged_fmt,
                                                        snap.exportEnergyKwh,
                                                        exportMeter.name
                                                    )
                                                )
                                            }
                                        }
                                    ) {
                                        Text(stringResource(R.string.settings_lan_log_export), fontSize = 11.sp)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Section 3: Tariff VAT & Distribution Config
            item {
                SectionCard(title = stringResource(R.string.settings_tariff_section)) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = vatStr,
                                onValueChange = { vatStr = it },
                                label = { Text(stringResource(R.string.settings_tariff_vat), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = distStr,
                                onValueChange = { distStr = it },
                                label = { Text(stringResource(R.string.settings_tariff_grid), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = marginStr,
                                onValueChange = { marginStr = it },
                                label = { Text(stringResource(R.string.settings_tariff_margin), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = fixedStr,
                                onValueChange = { fixedStr = it },
                                label = { Text(stringResource(R.string.settings_tariff_fixed), fontSize = 10.sp) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                stringResource(R.string.settings_vat_neg_toggle),
                                fontSize = 11.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(checked = vatNeg, onCheckedChange = { vatNeg = it })
                        }
                        Button(
                            onClick = {
                                scope.launch {
                                    container.settingsRepository.updateTariffConfig(
                                        vatRatePct = vatStr.replace(',', '.').toDoubleOrNull() ?: settings.vatRatePct,
                                        distributionEurPerKwh = distStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.distributionEurPerKwh,
                                        supplierMarginEurPerKwh = marginStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.supplierMarginEurPerKwh,
                                        fixedMonthlyFeeEur = fixedStr.replace(',', '.').toDoubleOrNull()
                                            ?: settings.fixedMonthlyFeeEur,
                                        applyVatToNegativeSpot = vatNeg
                                    )
                                    container.repository.refreshWidget()
                                    snackbarHostState.showSnackbar(savedMsg)
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(stringResource(R.string.settings_save_tariff), fontSize = 12.sp)
                        }
                    }
                }
            }

            // Section 4: LedgerLog Synergy Export & Local Tasker Broadcasts
            item {
                SectionCard(title = stringResource(R.string.settings_synergy_section)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val file = withContext(Dispatchers.IO) {
                                    val csv = LanTelemetryBridge.exportLedgerLogCsv(meters, readings)
                                    writeExportTextFile(context, "GridLog_LedgerLog_${LocalDate.now()}.csv", csv)
                                }
                                shareFile(context, file, "text/csv")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.meters_export_ledgerlog), fontSize = 11.sp)
                    }
                    if (ledgerLogInstalled) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.settings_ledgerlog_detected),
                            fontSize = 10.sp,
                            color = GridColors.Emerald
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_broadcast_toggle), fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                            Text(
                                stringResource(R.string.settings_broadcast_desc),
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.automationBroadcastsOptIn,
                            onCheckedChange = { enabled ->
                                scope.launch { container.settingsRepository.setAutomationBroadcastsOptIn(enabled) }
                            }
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = {
                            val tariff = settings.toTariffConfig()
                            val now = Instant.now().epochSecond
                            val cur = SpotTariffEngine.findCurrentSlot(slots, now)
                                ?.let { SpotTariffEngine.computeSlotCost(it, tariff) }
                            val win = SpotTariffEngine.findCheapestWindow(
                                slots,
                                tariff,
                                settings.windowDurationMinutes,
                                settings.windowLoadKw,
                                now
                            )
                            AutomationBroadcastEmitter.emitTestBroadcast(context, settings.biddingZone, cur, win)
                            scope.launch { snackbarHostState.showSnackbar(broadcastSentMsg) }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.BroadcastOnHome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.settings_broadcast_test), fontSize = 11.sp)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = AutomationBroadcastEmitter.formatIntentReference(),
                        fontFamily = FontFamily.Monospace,
                        fontSize = 9.sp,
                        lineHeight = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Section 5: 6-Month Baltic Home Demo Dataset
            item {
                SectionCard(title = stringResource(R.string.settings_demo_section)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                scope.launch {
                                    container.repository.loadBalticDemoHome()
                                    snackbarHostState.showSnackbar(demoLoadedMsg)
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(stringResource(R.string.settings_demo_load), fontSize = 11.sp)
                        }
                        OutlinedButton(
                            onClick = { showClearConfirm = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = GridColors.RedAlert)
                        ) {
                            Text(stringResource(R.string.settings_demo_clear), fontSize = 11.sp)
                        }
                    }
                }
            }

            // Section 6: Appearance, Language & LogHub Integration
            item {
                SectionCard(title = stringResource(R.string.settings_appearance_section)) {
                    Text(
                        stringResource(R.string.settings_theme_label),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { scope.launch { container.settingsRepository.setThemeMode(mode) } },
                                label = { Text(stringResource(mode.labelRes()), fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        stringResource(R.string.settings_lang_label),
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = currentLanguage == lang,
                                onClick = {
                                    currentLanguage = lang
                                    AppLocaleManager.setLanguage(context, lang)
                                    scope.launch { container.repository.refreshWidget() }
                                },
                                label = { Text(stringResource(lang.labelRes()), fontSize = 11.sp) }
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = {
                            val hubIntent = Intent("com.loghub.suite.ACTION_CHECK_UPDATES").apply {
                                putExtra("extra_package_id", context.packageName)
                                putExtra("extra_auto_check", true)
                            }
                            val launched = runCatching {
                                if (hubIntent.resolveActivity(context.packageManager) != null) {
                                    context.startActivity(hubIntent)
                                    true
                                } else false
                            }.getOrDefault(false)
                            if (!launched) {
                                scope.launch { snackbarHostState.showSnackbar(loghubMissingMsg) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Filled.SystemUpdate, contentDescription = null, modifier = Modifier.size(17.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.settings_loghub_check), fontSize = 12.sp)
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "GridLog v1.0.0 · Log Suite App #11 · Package ${context.packageName}",
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.settings_clear_confirm_title)) },
            text = { Text(stringResource(R.string.settings_clear_confirm_body)) },
            confirmButton = {
                Button(
                    onClick = {
                        showClearConfirm = false
                        scope.launch { container.repository.clearAllData() }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = GridColors.RedAlert)
                ) {
                    Text(stringResource(R.string.settings_demo_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.meters_cancel))
                }
            }
        )
    }
}
