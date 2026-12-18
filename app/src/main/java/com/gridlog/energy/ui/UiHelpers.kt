package com.gridlog.energy.ui

import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.gridlog.energy.R
import com.gridlog.energy.data.model.AppThemeMode
import com.gridlog.energy.data.model.MeterType
import com.gridlog.energy.data.prefs.GridLogSettings
import com.gridlog.energy.domain.HeatingFuelType
import com.gridlog.energy.domain.HeatingTariffInputs
import com.gridlog.energy.domain.SolarArrayConfig
import com.gridlog.energy.domain.TariffConfig
import com.gridlog.energy.util.AppLanguage
import java.io.File
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.math.abs

@StringRes
fun AppThemeMode.labelRes(): Int = when (this) {
    AppThemeMode.OLED_BLACK -> R.string.theme_oled
    AppThemeMode.DARK -> R.string.theme_dark
    AppThemeMode.LIGHT -> R.string.theme_light
    AppThemeMode.SYSTEM -> R.string.theme_system
}

@StringRes
fun AppLanguage.labelRes(): Int = when (this) {
    AppLanguage.SYSTEM -> R.string.lang_system
    AppLanguage.ENGLISH -> R.string.lang_en
    AppLanguage.LATVIAN -> R.string.lang_lv
}

@StringRes
fun MeterType.labelRes(): Int = when (this) {
    MeterType.ELECTRICITY_IMPORT -> R.string.meter_type_elec_import
    MeterType.ELECTRICITY_DUAL_DAY -> R.string.meter_type_elec_day
    MeterType.ELECTRICITY_DUAL_NIGHT -> R.string.meter_type_elec_night
    MeterType.SOLAR_PV_EXPORT -> R.string.meter_type_solar_export
    MeterType.SOLAR_PV_GENERATION -> R.string.meter_type_solar_generation
    MeterType.COLD_WATER -> R.string.meter_type_cold_water
    MeterType.HOT_WATER -> R.string.meter_type_hot_water
    MeterType.NATURAL_GAS -> R.string.meter_type_gas
    MeterType.HEAT_PUMP_THERMAL -> R.string.meter_type_hp_thermal
}

@StringRes
fun HeatingFuelType.labelRes(): Int = when (this) {
    HeatingFuelType.HEAT_PUMP -> R.string.fuel_heat_pump
    HeatingFuelType.DISTRICT_HEATING -> R.string.fuel_district
    HeatingFuelType.NATURAL_GAS -> R.string.fuel_gas
    HeatingFuelType.DIRECT_ELECTRIC -> R.string.fuel_direct_elec
}

fun GridLogSettings.toTariffConfig(): TariffConfig = TariffConfig(
    biddingZone = biddingZone,
    vatRatePct = vatRatePct,
    distributionEurPerKwh = distributionEurPerKwh,
    supplierMarginEurPerKwh = supplierMarginEurPerKwh,
    fixedMonthlyFeeEur = fixedMonthlyFeeEur,
    applyVatToNegativeSpot = applyVatToNegativeSpot
)

fun GridLogSettings.toSolarConfig(): SolarArrayConfig = SolarArrayConfig(
    latitudeDeg = solarLatDeg,
    longitudeDeg = solarLonDeg,
    tiltDeg = solarTiltDeg,
    azimuthDeg = solarAzimuthDeg,
    peakKwp = solarPeakKwp,
    systemLossPct = solarSystemLossPct
)

fun GridLogSettings.toHeatingInputs(): HeatingTariffInputs = HeatingTariffInputs(
    hddBaseTempC = hddBaseTempC,
    electricityEurPerKwh = electricityTariffEurPerKwh,
    gasPriceEurPerM3 = gasPriceEurPerM3,
    gasCalorificKwhPerM3 = gasCalorificKwhPerM3,
    gasBoilerEfficiencyPct = gasBoilerEfficiencyPct,
    districtHeatEurPerMwh = districtHeatEurPerMwh,
    annualThermalDemandKwh = annualThermalDemandKwh
)

fun formatEur(amount: Double, decimals: Int = 2): String {
    val sign = if (amount < -0.0001) "-" else ""
    return "$sign€${String.format(Locale.US, "%.${decimals}f", abs(amount))}"
}

fun writeExportTextFile(context: Context, fileName: String, content: String): File {
    val dir = File(context.cacheDir, "exports").apply { mkdirs() }
    val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
    val file = File(dir, safeName)
    file.writeText(content, StandardCharsets.UTF_8)
    return file
}

fun shareFile(context: Context, file: File, mimeType: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(intent, file.name))
}

@Composable
fun SectionCard(
    title: String,
    modifier: Modifier = Modifier,
    accentColor: Color = MaterialTheme.colorScheme.primary,
    trailingAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = accentColor,
                    modifier = Modifier.weight(1f)
                )
                trailingAction?.invoke()
            }
            Spacer(modifier = Modifier.height(8.dp))
            content()
        }
    }
}

@Composable
fun KpiTile(
    label: String,
    value: String,
    subtitle: String = "",
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = label,
                fontSize = 10.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1
            )
            Spacer(modifier = Modifier.height(3.dp))
            Text(
                text = value,
                fontSize = 18.sp,
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.Bold,
                color = valueColor,
                maxLines = 1
            )
            if (subtitle.isNotBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = subtitle,
                    fontSize = 10.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
        }
    }
}
