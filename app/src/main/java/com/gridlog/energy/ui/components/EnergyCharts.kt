package com.gridlog.energy.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gridlog.energy.R
import com.gridlog.energy.domain.CheapestWindowResult
import com.gridlog.energy.domain.FuelCostComparison
import com.gridlog.energy.domain.HeatingFuelType
import com.gridlog.energy.domain.HeatingPeriodAnalysis
import com.gridlog.energy.domain.HourlySolarPoint
import com.gridlog.energy.domain.MonthlySolarYield
import com.gridlog.energy.domain.MonthlyUtilityTotals
import com.gridlog.energy.domain.SlotPriceBreakdown
import com.gridlog.energy.domain.SpotTariffEngine
import com.gridlog.energy.ui.formatEur
import com.gridlog.energy.ui.labelRes
import com.gridlog.energy.ui.theme.GridColors
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * Custom Compose Canvas 96-slot 15-minute Spot Price bar chart highlighting:
 * - Cheapest contiguous load window in Solar Orange (#F97316)
 * - Negative wholesale spot slots in Emerald (#10B981)
 * - High evening peaks in Red (#EF4444)
 * - Active current time slot marker line
 */
@Composable
fun SpotTariffBarChart(
    slots: List<SlotPriceBreakdown>,
    cheapestWindow: CheapestWindowResult?,
    nowEpochSec: Long,
    modifier: Modifier = Modifier
) {
    if (slots.isEmpty()) return
    val display = SpotTariffEngine.selectDisplayWindow(slots, nowEpochSec, maxSlots = 96)
    val axisColor = MaterialTheme.colorScheme.outline
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val cursorColor = MaterialTheme.colorScheme.onSurface

    val maxCt = max(display.maxOf { it.totalCentsPerKwh }.toFloat(), 5f)
    val minCt = min(display.minOf { it.totalCentsPerKwh }.toFloat(), 0f)
    val span = (maxCt - minCt).coerceAtLeast(1f)

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = String.format(Locale.US, "Max %.1f ct", maxCt),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = labelColor
            )
            Text(
                text = String.format(Locale.US, "Min %.1f ct", display.minOf { it.totalCentsPerKwh }),
                fontSize = 10.sp,
                fontFamily = FontFamily.Monospace,
                color = if (display.any { it.isNegativeSpot }) GridColors.Emerald else labelColor
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(155.dp)
        ) {
            val w = size.width
            val h = size.height
            val zeroY = h - ((0f - minCt) / span) * h

            // Horizontal reference lines
            drawLine(axisColor, Offset(0f, zeroY), Offset(w, zeroY), strokeWidth = 2f)
            drawLine(axisColor.copy(alpha = 0.4f), Offset(0f, h * 0.25f), Offset(w, h * 0.25f), strokeWidth = 1f)

            val stepW = w / display.size.toFloat()
            val barW = (stepW * 0.78f).coerceAtLeast(1.5f)
            var nowX: Float? = null

            display.forEachIndexed { idx, s ->
                val x = idx * stepW
                val v = s.totalCentsPerKwh.toFloat()
                val y = h - ((v - minCt) / span) * h
                val inWindow = cheapestWindow != null &&
                    s.startEpochSec >= cheapestWindow.startEpochSec &&
                    s.startEpochSec < cheapestWindow.endEpochSec

                if (nowEpochSec in s.startEpochSec until (s.startEpochSec + s.durationMinutes * 60L)) {
                    nowX = x + barW / 2f
                }

                val barColor = when {
                    inWindow -> GridColors.SolarOrange
                    s.isNegativeSpot -> GridColors.Emerald
                    v >= maxCt * 0.72f -> GridColors.RedAlert
                    else -> GridColors.Slate.copy(alpha = 0.75f)
                }

                val top = min(y, zeroY)
                val barH = kotlin.math.abs(zeroY - y).coerceAtLeast(2f)
                drawRect(
                    color = barColor,
                    topLeft = Offset(x, top),
                    size = Size(barW, barH)
                )
            }

            // Current time vertical cursor (theme-adaptive so visible in OLED, Dark & Light themes)
            nowX?.let { cx ->
                drawLine(
                    color = cursorColor,
                    start = Offset(cx, 0f),
                    end = Offset(cx, h),
                    strokeWidth = 2.5f
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        val tf = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
        val firstLbl = tf.format(Instant.ofEpochSecond(display.first().startEpochSec))
        val midLbl = tf.format(Instant.ofEpochSecond(display[display.size / 2].startEpochSec))
        val lastLbl = tf.format(Instant.ofEpochSecond(display.last().startEpochSec))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(firstLbl, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = labelColor)
            Text(midLbl, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = labelColor)
            Text(lastLbl, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = labelColor)
        }
    }
}

/**
 * Monthly Utility Cost (€) bars with Electricity Import kWh trend overlay.
 */
@Composable
fun MonthlyUtilityTrendChart(
    months: List<MonthlyUtilityTotals>,
    modifier: Modifier = Modifier
) {
    if (months.isEmpty()) return
    val maxCost = max(months.maxOf { kotlin.math.abs(it.netTotalCostEur) }.toFloat(), 10f)
    val maxKwh = max(months.maxOf { it.electricityImportKwh }.toFloat(), 10f)
    val axisColor = MaterialTheme.colorScheme.outline
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(140.dp)
        ) {
            val w = size.width
            val h = size.height
            drawLine(axisColor, Offset(0f, h - 2f), Offset(w, h - 2f), strokeWidth = 2f)

            val slotW = w / months.size.toFloat()
            val barW = (slotW * 0.46f).coerceIn(10f, 36f)
            val linePath = Path()

            months.forEachIndexed { idx, m ->
                val cx = idx * slotW + slotW / 2f
                val costFrac = (m.netTotalCostEur.toFloat().coerceAtLeast(0f) / maxCost).coerceIn(0f, 1f)
                val barH = costFrac * (h - 14f)
                drawRoundRect(
                    color = GridColors.SolarOrange.copy(alpha = 0.85f),
                    topLeft = Offset(cx - barW / 2f, h - 2f - barH),
                    size = Size(barW, barH.coerceAtLeast(3f)),
                    cornerRadius = CornerRadius(6f, 6f)
                )

                val kwhY = h - 10f - (m.electricityImportKwh.toFloat() / maxKwh).coerceIn(0f, 1f) * (h - 24f)
                if (idx == 0) linePath.moveTo(cx, kwhY) else linePath.lineTo(cx, kwhY)
                drawCircle(color = GridColors.Sky, radius = 5f, center = Offset(cx, kwhY))
            }

            if (months.size >= 2) {
                drawPath(
                    path = linePath,
                    color = GridColors.Sky,
                    style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        Spacer(modifier = Modifier.height(6.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            months.forEach { m ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = m.yearMonth.takeLast(2),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace,
                        color = labelColor
                    )
                    Text(
                        text = formatEur(m.netTotalCostEur, 0),
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

/**
 * 12-Month Clear-Sky Solar PV envelope line + Actual logged PV bars.
 */
@Composable
fun SolarMonthlyEnvelopeChart(
    monthly: List<MonthlySolarYield>,
    modifier: Modifier = Modifier
) {
    if (monthly.isEmpty()) return
    val maxVal = max(
        monthly.maxOf { max(it.clearSkyKwh, it.actualLoggedKwh ?: 0.0) }.toFloat(),
        50f
    )
    val axisColor = MaterialTheme.colorScheme.outline
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val monthLetters = listOf("J", "F", "M", "A", "M", "J", "J", "A", "S", "O", "N", "D")

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(145.dp)
        ) {
            val w = size.width
            val h = size.height
            drawLine(axisColor, Offset(0f, h - 2f), Offset(w, h - 2f), strokeWidth = 2f)

            val stepW = w / monthly.size.toFloat()
            val barW = (stepW * 0.55f).coerceAtLeast(6f)
            val envPath = Path()
            val areaPath = Path()

            monthly.forEachIndexed { idx, item ->
                val cx = idx * stepW + stepW / 2f
                val envY = h - 4f - (item.clearSkyKwh.toFloat() / maxVal).coerceIn(0f, 1f) * (h - 14f)
                if (idx == 0) {
                    envPath.moveTo(cx, envY)
                    areaPath.moveTo(cx, h - 2f)
                    areaPath.lineTo(cx, envY)
                } else {
                    envPath.lineTo(cx, envY)
                    areaPath.lineTo(cx, envY)
                }
                if (idx == monthly.lastIndex) {
                    areaPath.lineTo(cx, h - 2f)
                    areaPath.close()
                }

                val actual = item.actualLoggedKwh
                if (actual != null && actual > 0.0) {
                    val actH = (actual.toFloat() / maxVal).coerceIn(0f, 1f) * (h - 14f)
                    drawRoundRect(
                        color = GridColors.Emerald.copy(alpha = 0.85f),
                        topLeft = Offset(cx - barW / 2f, h - 2f - actH),
                        size = Size(barW, actH.coerceAtLeast(3f)),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                }
            }

            drawPath(areaPath, color = GridColors.SolarOrange.copy(alpha = 0.16f))
            drawPath(
                envPath,
                color = GridColors.SolarOrange,
                style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            monthLetters.forEach { ch ->
                Text(ch, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = labelColor)
            }
        }
    }
}

/**
 * Today's 24-hour Clear-Sky PV power curve (kW).
 */
@Composable
fun SolarHourlyCurveChart(
    hourly: List<HourlySolarPoint>,
    modifier: Modifier = Modifier
) {
    if (hourly.isEmpty()) return
    val maxKw = max(hourly.maxOf { it.acPowerKw }.toFloat(), 1f)
    val axisColor = MaterialTheme.colorScheme.outline
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(110.dp)
        ) {
            val w = size.width
            val h = size.height
            drawLine(axisColor, Offset(0f, h - 2f), Offset(w, h - 2f), strokeWidth = 2f)
            val stepX = w / (hourly.size - 1).coerceAtLeast(1).toFloat()
            val path = Path()
            val fill = Path()

            hourly.forEachIndexed { i, pt ->
                val x = i * stepX
                val y = h - 4f - (pt.acPowerKw.toFloat() / maxKw).coerceIn(0f, 1f) * (h - 12f)
                if (i == 0) {
                    path.moveTo(x, y)
                    fill.moveTo(x, h - 2f)
                    fill.lineTo(x, y)
                } else {
                    path.lineTo(x, y)
                    fill.lineTo(x, y)
                }
                if (i == hourly.lastIndex) {
                    fill.lineTo(x, h - 2f)
                    fill.close()
                }
            }
            drawPath(fill, color = GridColors.Amber.copy(alpha = 0.22f))
            drawPath(
                path,
                color = GridColors.Amber,
                style = Stroke(width = 3f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("00h", "06h", "12h", "18h", "23h").forEach {
                Text(it, fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = labelColor)
            }
        }
    }
}

/**
 * Horizontal comparison bars of thermal heating cost (ct/kWh_th) across 4 Baltic fuel sources.
 */
@Composable
fun HeatingFuelComparisonBars(
    comparisons: List<FuelCostComparison>,
    modifier: Modifier = Modifier
) {
    if (comparisons.isEmpty()) return
    val maxCt = max(comparisons.maxOf { it.centsPerKwhThermal }.toFloat(), 1f)

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        comparisons.forEach { item ->
            val barColor = when (item.fuelType) {
                HeatingFuelType.HEAT_PUMP -> GridColors.Emerald
                HeatingFuelType.DISTRICT_HEATING -> GridColors.Sky
                HeatingFuelType.NATURAL_GAS -> GridColors.Amber
                HeatingFuelType.DIRECT_ELECTRIC -> GridColors.RedAlert
            }
            val frac = (item.centsPerKwhThermal.toFloat() / maxCt).coerceIn(0.05f, 1f)
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(item.fuelType.labelRes()),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = String.format(
                            Locale.US,
                            "%.1f ct/kWh_th · €%.0f/yr",
                            item.centsPerKwhThermal,
                            item.annualCostEur
                        ),
                        fontSize = 11.sp,
                        fontFamily = FontFamily.Monospace,
                        color = barColor
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                ) {
                    drawRoundRect(
                        color = barColor.copy(alpha = 0.16f),
                        size = size,
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                    drawRoundRect(
                        color = barColor,
                        size = Size(size.width * frac, size.height),
                        cornerRadius = CornerRadius(5f, 5f)
                    )
                }
            }
        }
    }
}

/**
 * Heat-Pump COP vs Outdoor Temperature scatter/trend Canvas chart with Carnot reference curve.
 */
@Composable
fun CopTemperatureChart(
    periods: List<HeatingPeriodAnalysis>,
    modifier: Modifier = Modifier
) {
    if (periods.isEmpty()) return
    val sorted = periods.sortedBy { it.log.outdoorMeanTempC }
    val minT = min(sorted.minOf { it.log.outdoorMeanTempC }.toFloat(), -10f)
    val maxT = max(sorted.maxOf { it.log.outdoorMeanTempC }.toFloat(), 15f)
    val tSpan = (maxT - minT).coerceAtLeast(10f)
    val maxCop = max(sorted.maxOf { max(it.cop, it.referenceCarnotCop) }.toFloat(), 5f)
    val axisColor = MaterialTheme.colorScheme.outline
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(130.dp)
        ) {
            val w = size.width
            val h = size.height
            drawLine(axisColor, Offset(0f, h - 2f), Offset(w, h - 2f), strokeWidth = 2f)

            val refPath = Path()
            val actualPath = Path()
            sorted.forEachIndexed { idx, p ->
                val x = ((p.log.outdoorMeanTempC.toFloat() - minT) / tSpan).coerceIn(0f, 1f) * (w - 16f) + 8f
                val refY = h - 6f - (p.referenceCarnotCop.toFloat() / maxCop).coerceIn(0f, 1f) * (h - 14f)
                val actY = h - 6f - (p.cop.toFloat() / maxCop).coerceIn(0f, 1f) * (h - 14f)
                if (idx == 0) {
                    refPath.moveTo(x, refY)
                    actualPath.moveTo(x, actY)
                } else {
                    refPath.lineTo(x, refY)
                    actualPath.lineTo(x, actY)
                }
                drawCircle(color = GridColors.SolarOrange, radius = 6f, center = Offset(x, actY))
            }
            if (sorted.size >= 2) {
                drawPath(
                    refPath,
                    color = GridColors.Slate.copy(alpha = 0.6f),
                    style = Stroke(width = 2.5f)
                )
                drawPath(
                    actualPath,
                    color = GridColors.SolarOrange,
                    style = Stroke(width = 3.5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(String.format(Locale.US, "%.0f°C", minT), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = labelColor)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.heat_chart_actual_cop), fontSize = 10.sp, color = GridColors.SolarOrange)
                Spacer(modifier = Modifier.width(8.dp))
                Text(stringResource(R.string.heat_chart_ref_carnot), fontSize = 10.sp, color = GridColors.Slate)
            }
            Text(String.format(Locale.US, "+%.0f°C", maxT), fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = labelColor)
        }
    }
}
