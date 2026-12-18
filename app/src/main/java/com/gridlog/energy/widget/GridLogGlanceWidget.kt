package com.gridlog.energy.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.cornerRadius
import androidx.glance.appwidget.provideContent
import androidx.glance.appwidget.updateAll
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import com.gridlog.energy.GridLogApp
import com.gridlog.energy.MainActivity
import com.gridlog.energy.domain.SpotTariffEngine
import com.gridlog.energy.domain.TariffConfig
import com.gridlog.energy.domain.UtilityMeterEngine
import com.gridlog.energy.util.AppLocaleManager
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class GridLogGlanceWidget : GlanceAppWidget() {

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val app = context.applicationContext as? GridLogApp
        val isLv = AppLocaleManager.isLatvianActive(context)

        var zoneBadge = "LV · 15m"
        var priceLabel = if (isLv) "Pašreizējā 15 min cena" else "Current 15-min Total"
        var priceValue = "— ct/kWh"
        var isNegativeSpot = false
        var bestWindowText = if (isLv) "Labākais logs: nav datu" else "Cheapest window: no data"
        var monthCostText = if (isLv) "Šī mēneša komunālie: €0.00" else "This month utilities: €0.00"

        if (app != null) {
            runCatching {
                val repo = app.container.repository
                val settings = app.container.settingsRepository.getSnapshot()
                val slots = repo.db.spotPriceDao().getForZone(settings.biddingZone)
                val meters = repo.db.meterDao().getAll()
                val readings = repo.db.meterReadingDao().getAllAsc()

                val tariff = TariffConfig(
                    biddingZone = settings.biddingZone,
                    vatRatePct = settings.vatRatePct,
                    distributionEurPerKwh = settings.distributionEurPerKwh,
                    supplierMarginEurPerKwh = settings.supplierMarginEurPerKwh,
                    fixedMonthlyFeeEur = settings.fixedMonthlyFeeEur,
                    applyVatToNegativeSpot = settings.applyVatToNegativeSpot
                )
                val nowSec = Instant.now().epochSecond
                val curSlot = SpotTariffEngine.findCurrentSlot(slots, nowSec)
                val mtu = curSlot?.durationMinutes ?: 15
                zoneBadge = "${settings.biddingZone.name} · ${mtu}m"

                if (curSlot != null) {
                    val bd = SpotTariffEngine.computeSlotCost(curSlot, tariff)
                    isNegativeSpot = bd.isNegativeSpot
                    priceValue = String.format(Locale.US, "%.2f ct/kWh", bd.totalCentsPerKwh)
                    priceLabel = if (bd.isNegativeSpot) {
                        if (isLv) "NEGATĪVA SPOT CENA (ar PVN+ST)" else "NEGATIVE SPOT (incl. VAT+Grid)"
                    } else {
                        if (isLv) "Pašreizējā ${mtu}m cena (ar PVN+ST)" else "Now (${mtu}m incl. VAT+Grid)"
                    }
                }

                val best = SpotTariffEngine.findCheapestWindow(
                    slots = slots,
                    tariff = tariff,
                    durationMinutes = settings.windowDurationMinutes,
                    loadKw = settings.windowLoadKw,
                    nowEpochSec = nowSec
                )
                if (best != null) {
                    val fmt = DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
                    val s = fmt.format(Instant.ofEpochSecond(best.startEpochSec))
                    val e = fmt.format(Instant.ofEpochSecond(best.endEpochSec))
                    val durH = String.format(Locale.US, "%.1fh", best.durationMinutes / 60.0)
                    val avgCt = String.format(Locale.US, "%.1f", best.avgTotalCentsPerKwh)
                    bestWindowText = if (isLv) {
                        "Labākais $durH: $s–$e · $avgCt ct"
                    } else {
                        "Best $durH: $s–$e · $avgCt ct"
                    }
                }

                val curYm = YearMonth.now().toString()
                val summaries = meters.map { UtilityMeterEngine.buildMeterSummary(it, readings, curYm) }
                val totalMonthEur = summaries.sumOf { it.currentMonthCostEur }
                val eurFmt = String.format(Locale.US, "€%.2f", totalMonthEur)
                monthCostText = if (isLv) "Mēnesis ($curYm): $eurFmt" else "Month ($curYm): $eurFmt"
            }
        }

        provideContent {
            GridLogWidgetContent(
                zoneBadge = zoneBadge,
                priceLabel = priceLabel,
                priceValue = priceValue,
                isNegativeSpot = isNegativeSpot,
                bestWindowText = bestWindowText,
                monthCostText = monthCostText
            )
        }
    }

    companion object {
        suspend fun refreshAll(context: Context) {
            GridLogGlanceWidget().updateAll(context)
        }
    }
}

@Composable
private fun GridLogWidgetContent(
    zoneBadge: String,
    priceLabel: String,
    priceValue: String,
    isNegativeSpot: Boolean,
    bestWindowText: String,
    monthCostText: String
) {
    val solarOrange = ColorProvider(Color(0xFFF97316))
    val emerald = ColorProvider(Color(0xFF10B981))
    val amber = ColorProvider(Color(0xFFFDBA74))
    val white = ColorProvider(Color(0xFFFAF5F0))
    val muted = ColorProvider(Color(0xFF94A3B8))

    Column(
        modifier = GlanceModifier
            .fillMaxSize()
            .background(Color(0xFF0A0502))
            .cornerRadius(20.dp)
            .padding(14.dp)
            .clickable(actionStartActivity<MainActivity>()),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            modifier = GlanceModifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "GridLog",
                style = TextStyle(color = solarOrange, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            )
            Spacer(modifier = GlanceModifier.defaultWeight())
            Text(
                text = zoneBadge,
                style = TextStyle(color = amber, fontSize = 10.sp, fontWeight = FontWeight.Medium)
            )
        }
        Spacer(modifier = GlanceModifier.height(4.dp))
        Text(
            text = priceLabel,
            style = TextStyle(color = if (isNegativeSpot) emerald else muted, fontSize = 11.sp)
        )
        Text(
            text = priceValue,
            style = TextStyle(
                color = if (isNegativeSpot) emerald else white,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold
            )
        )
        Spacer(modifier = GlanceModifier.height(6.dp))
        Text(
            text = bestWindowText,
            style = TextStyle(color = emerald, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        )
        Spacer(modifier = GlanceModifier.height(2.dp))
        Text(
            text = monthCostText,
            style = TextStyle(color = muted, fontSize = 10.sp)
        )
    }
}

class GridLogWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = GridLogGlanceWidget()
}
