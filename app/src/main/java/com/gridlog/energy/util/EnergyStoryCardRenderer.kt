package com.gridlog.energy.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import androidx.core.graphics.toColorInt
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.domain.CheapestWindowResult
import com.gridlog.energy.domain.HeatPumpSeasonReport
import com.gridlog.energy.domain.SlotPriceBreakdown
import com.gridlog.energy.domain.SolarPerformanceReport
import com.gridlog.energy.domain.SpotTariffEngine
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Renders a crisp 1080×1350 OLED Pure Black + Solar Orange (#F97316) Home Energy & Spot-Tariff Story Card PNG.
 */
object EnergyStoryCardRenderer {

    fun renderToFile(
        context: Context,
        zone: BiddingZone,
        slotBreakdowns: List<SlotPriceBreakdown>,
        currentSlot: SlotPriceBreakdown?,
        cheapestWindow: CheapestWindowResult?,
        monthlyUtilityCostEur: Double,
        activeMetersCount: Int,
        activeLeakAlertsCount: Int,
        solarReport: SolarPerformanceReport,
        heatReport: HeatPumpSeasonReport,
        nowEpochSec: Long = Instant.now().epochSecond,
        dateIso: String = LocalDate.now().toString()
    ): File {
        val width = 1080
        val height = 1350
        val bmp = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        canvas.drawColor(Color.BLACK)
        val bgPaint = Paint().apply {
            shader = LinearGradient(
                0f, 0f, 0f, height.toFloat(),
                intArrayOf("#1C0C03".toColorInt(), Color.BLACK, "#0E0602".toColorInt()),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        val solarOrange = "#F97316".toColorInt()
        val orangeBright = "#FDBA74".toColorInt()
        val emerald = "#10B981".toColorInt()
        val sky = "#38BDF8".toColorInt()
        val amber = "#F59E0B".toColorInt()
        val redAlert = "#EF4444".toColorInt()
        val muted = "#94A3B8".toColorInt()

        val cardFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = "#0F0804".toColorInt() }
        val cardStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#3B1E0A".toColorInt()
            style = Paint.Style.STROKE
            strokeWidth = 2.5f
        }

        // Header
        val brandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = solarOrange
            textSize = 34f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.14f
        }
        canvas.drawText("GRIDLOG // HOME ENERGY & SPOT BRIEF", 64f, 88f, brandPaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 23f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val mtuLabel = currentSlot?.durationMinutes?.let { "${it}m MTU" } ?: "15m MTU"
        canvas.drawText("$dateIso  ·  ZONE ${zone.name}  ·  $mtuLabel  ·  OFFLINE-FIRST", 64f, 126f, subPaint)

        // Hero Current Spot + Best Window Card
        val heroRect = RectF(64f, 158f, width - 64f, 434f)
        canvas.drawRoundRect(heroRect, 28f, 28f, cardFill)
        canvas.drawRoundRect(heroRect, 28f, 28f, cardStroke)

        val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = orangeBright
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.10f
        }
        val heroTitle = if (currentSlot?.isNegativeSpot == true) {
            "CURRENT TOTAL TARIFF (NEGATIVE SPOT!)"
        } else {
            "CURRENT TOTAL TARIFF (SPOT + GRID + VAT)"
        }
        canvas.drawText(heroTitle, 100f, 212f, labelPaint)

        val heroValuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (currentSlot?.isNegativeSpot == true) emerald else Color.WHITE
            textSize = 66f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val nowPriceStr = currentSlot?.let {
            String.format(Locale.US, "%.2f ct/kWh", it.totalCentsPerKwh)
        } ?: "— ct/kWh"
        canvas.drawText(nowPriceStr, 100f, 294f, heroValuePaint)

        val detailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#CBD5E1".toColorInt()
            textSize = 22f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val breakdownLine = if (currentSlot != null) {
            String.format(
                Locale.US,
                "SPOT %.1f €/MWh  ·  GRID %.2f ct  ·  VAT %.2f ct",
                currentSlot.spotEurPerMwh,
                currentSlot.distributionEurPerKwh * 100.0,
                currentSlot.vatEurPerKwh * 100.0
            )
        } else {
            "Load simulated or Elering spot curve"
        }
        canvas.drawText(breakdownLine, 100f, 344f, detailPaint)

        val winPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = emerald
            textSize = 23f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val bestLine = if (cheapestWindow != null) {
            val tf = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
            val s = tf.format(Instant.ofEpochSecond(cheapestWindow.startEpochSec))
            val e = tf.format(Instant.ofEpochSecond(cheapestWindow.endEpochSec))
            String.format(
                Locale.US,
                "BEST WINDOW %s–%s · %.1f ct/kWh · SAVE €%.2f (%.0f%%)",
                s,
                e,
                cheapestWindow.avgTotalCentsPerKwh,
                cheapestWindow.savingsVsNowEur,
                cheapestWindow.savingsVsNowPct
            )
        } else {
            "NO UPCOMING LOAD WINDOW"
        }
        canvas.drawText(bestLine.take(58), 100f, 396f, winPaint)

        // 2x2 KPI Grid
        val gridW = (width - 128f - 24f) / 2f
        val gridH = 165f
        val hpRateCt = heatReport.fuelComparisons
            .firstOrNull { it.fuelType == com.gridlog.energy.domain.HeatingFuelType.HEAT_PUMP }
            ?.centsPerKwhThermal ?: 0.0

        fun fmtEur(v: Double, decimals: Int = 2): String {
            val sign = if (v < -0.0001) "-" else ""
            return "$sign€${String.format(Locale.US, "%.${decimals}f", abs(v))}"
        }

        val kpis = listOf(
            Triple(
                "MONTHLY UTILITIES",
                fmtEur(monthlyUtilityCostEur, 2),
                "$activeMetersCount meters · ${if (activeLeakAlertsCount > 0) "$activeLeakAlertsCount leak alert!" else "No leaks"}" to
                    if (activeLeakAlertsCount > 0) redAlert else solarOrange
            ),
            Triple(
                "CLEAR-SKY SOLAR PV",
                String.format(Locale.US, "%.1f kWh/d", solarReport.clearSkyDailyKwh),
                String.format(Locale.US, "Annual %.0f kWh · Self %.0f%%", solarReport.clearSkyAnnualKwh, solarReport.selfConsumptionPct) to amber
            ),
            Triple(
                "HEAT-PUMP SCOP",
                String.format(Locale.US, "%.2f ×", heatReport.seasonalScop),
                String.format(Locale.US, "%.1f ct/kWh_th · HDD %.0f", hpRateCt, heatReport.totalHdd) to sky
            ),
            Triple(
                "HEATING SAVINGS",
                "${fmtEur(heatReport.heatPumpSavingsVsGasEur, 0)}/yr",
                "vs Gas · ${fmtEur(heatReport.heatPumpSavingsVsDirectElecEur, 0)} vs Direct Elec" to emerald
            )
        )

        val kLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
        }
        val kValPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 40f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        val kFootPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = muted
            textSize = 20f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        for (idx in kpis.indices) {
            val col = idx % 2
            val row = idx / 2
            val left = 64f + col * (gridW + 24f)
            val top = 462f + row * (gridH + 22f)
            val rect = RectF(left, top, left + gridW, top + gridH)
            canvas.drawRoundRect(rect, 22f, 22f, cardFill)
            canvas.drawRoundRect(rect, 22f, 22f, cardStroke)

            val (title, value, pair) = kpis[idx]
            kLabelPaint.color = pair.second
            canvas.drawText(title, left + 26f, top + 44f, kLabelPaint)
            canvas.drawText(value, left + 26f, top + 102f, kValPaint)
            canvas.drawText(pair.first.take(36), left + 26f, top + 140f, kFootPaint)
        }

        // 96-Slot 15-Minute Spot Curve Chart Panel
        val chartPanel = RectF(64f, 856f, width - 64f, 1236f)
        canvas.drawRoundRect(chartPanel, 26f, 26f, cardFill)
        canvas.drawRoundRect(chartPanel, 26f, 26f, cardStroke)

        kLabelPaint.color = orangeBright
        val displaySlots = SpotTariffEngine.selectDisplayWindow(slotBreakdowns, nowEpochSec, maxSlots = 96)
        val minCt = displaySlots.minOfOrNull { it.totalCentsPerKwh } ?: 0.0
        val maxCt = displaySlots.maxOfOrNull { it.totalCentsPerKwh } ?: 25.0
        val chartMtu = displaySlots.firstOrNull()?.durationMinutes ?: 15
        canvas.drawText(
            "${chartMtu}-MIN SPOT TARIFF CURVE (${displaySlots.size} SLOTS · ${zone.name})",
            92f,
            902f,
            kLabelPaint
        )
        canvas.drawText(
            String.format(Locale.US, "Min %.1f ct/kWh  ·  Max %.1f ct/kWh  ·  Orange = Optimal Window", minCt, maxCt),
            92f,
            936f,
            kFootPaint
        )

        drawSpotBars(
            canvas = canvas,
            rect = RectF(96f, 968f, width - 96f, 1188f),
            slots = displaySlots,
            cheapestWindow = cheapestWindow,
            orangeColor = solarOrange,
            emeraldColor = emerald
        )

        // Footer
        val footPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#64748B".toColorInt()
            textSize = 21f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        canvas.drawText("Log Suite · GridLog v1.0.0 · Offline-First Baltic Home Energy Lab", 64f, 1300f, footPaint)

        val outDir = File(context.cacheDir, "cards").apply { mkdirs() }
        val file = File(outDir, "GridLog_Energy_${dateIso}.png")
        FileOutputStream(file).use { out ->
            bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
        }
        bmp.recycle()
        return file
    }

    private fun drawSpotBars(
        canvas: Canvas,
        rect: RectF,
        slots: List<SlotPriceBreakdown>,
        cheapestWindow: CheapestWindowResult?,
        orangeColor: Int,
        emeraldColor: Int
    ) {
        if (slots.isEmpty()) return
        val maxVal = max(slots.maxOf { it.totalCentsPerKwh }.toFloat(), 5f)
        val minVal = slots.minOf { it.totalCentsPerKwh }.toFloat().coerceAtMost(0f)
        val span = (maxVal - minVal).coerceAtLeast(1f)
        val zeroY = rect.bottom - ((0f - minVal) / span) * rect.height()

        val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#3B2214".toColorInt()
            strokeWidth = 2f
        }
        canvas.drawLine(rect.left, zeroY, rect.right, zeroY, axisPaint)

        val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        val stepW = rect.width() / slots.size.toFloat()
        val barW = (stepW * 0.78f).coerceAtLeast(2f)

        slots.forEachIndexed { i, s ->
            val x = rect.left + i * stepW
            val v = s.totalCentsPerKwh.toFloat()
            val y = rect.bottom - ((v - minVal) / span) * rect.height()
            val inWindow = cheapestWindow != null &&
                s.startEpochSec >= cheapestWindow.startEpochSec &&
                s.startEpochSec < cheapestWindow.endEpochSec

            barPaint.color = when {
                inWindow -> orangeColor
                s.isNegativeSpot -> emeraldColor
                v >= maxVal * 0.72f -> "#EF4444".toColorInt()
                else -> "#64748B".toColorInt()
            }
            val top = minOf(y, zeroY)
            val bottom = maxOf(y, zeroY)
            canvas.drawRect(x, top, x + barW, bottom, barPaint)
        }

        val lblPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = "#94A3B8".toColorInt()
            textSize = 18f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.NORMAL)
        }
        val tf = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
        val labelIndices = listOf(0, slots.size / 4, slots.size / 2, (slots.size * 3) / 4, slots.lastIndex)
            .map { it.coerceIn(0, slots.lastIndex) }
        labelIndices.forEachIndexed { idx, slotIdx ->
            val txt = tf.format(Instant.ofEpochSecond(slots[slotIdx].startEpochSec))
            val x = (rect.left + (idx / 4f) * (rect.width() - 56f))
            canvas.drawText(txt, x, rect.bottom + 26f, lblPaint)
        }
    }
}
