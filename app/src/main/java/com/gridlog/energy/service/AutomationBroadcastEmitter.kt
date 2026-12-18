package com.gridlog.energy.service

import android.content.Context
import android.content.Intent
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.domain.CheapestWindowResult
import com.gridlog.energy.domain.LeakDriftAlert
import com.gridlog.energy.domain.SlotPriceBreakdown
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 100% offline local Android broadcast emitter (matching VoltLog's Tasker / MacroDroid /
 * Home Assistant Companion intent pattern) — enables zero-internet smart-plug, EV charger,
 * and water-heater automation on cheap or negative 15-minute spot-tariff slots.
 *
 * Strictly gated behind explicit user opt-in (`automationBroadcastsOptIn`, OFF by default).
 */
object AutomationBroadcastEmitter {

    const val ACTION_CHEAP_WINDOW_ALERT = "com.gridlog.energy.ACTION_CHEAP_WINDOW_ALERT"
    const val ACTION_NEGATIVE_PRICE_ALERT = "com.gridlog.energy.ACTION_NEGATIVE_PRICE_ALERT"
    const val ACTION_LEAK_OR_SPIKE_ALERT = "com.gridlog.energy.ACTION_LEAK_OR_SPIKE_ALERT"
    const val ACTION_ENERGY_SNAPSHOT = "com.gridlog.energy.ACTION_ENERGY_SNAPSHOT"

    const val EXTRA_BIDDING_ZONE = "bidding_zone"
    const val EXTRA_CURRENT_TOTAL_CT_KWH = "current_total_ct_kwh"
    const val EXTRA_CURRENT_SPOT_EUR_MWH = "current_spot_eur_mwh"
    const val EXTRA_IS_NEGATIVE_SPOT = "is_negative_spot"
    const val EXTRA_CHEAPEST_START_ISO = "cheapest_start_iso"
    const val EXTRA_CHEAPEST_END_ISO = "cheapest_end_iso"
    const val EXTRA_CHEAPEST_AVG_CT_KWH = "cheapest_avg_ct_kwh"
    const val EXTRA_ESTIMATED_SAVINGS_EUR = "estimated_savings_eur"
    const val EXTRA_LOAD_KW = "load_kw"
    const val EXTRA_DURATION_MINUTES = "duration_minutes"
    const val EXTRA_ALERT_METER = "alert_meter"
    const val EXTRA_EXCESS_PCT = "excess_pct"
    const val EXTRA_IS_TEST = "is_test"

    private val isoFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    fun buildTariffIntent(
        action: String,
        zone: BiddingZone,
        currentSlot: SlotPriceBreakdown?,
        cheapestWindow: CheapestWindowResult?,
        isTest: Boolean = false
    ): Intent {
        return Intent(action).apply {
            putExtra(EXTRA_BIDDING_ZONE, zone.name)
            putExtra(EXTRA_CURRENT_TOTAL_CT_KWH, currentSlot?.totalCentsPerKwh ?: 0.0)
            putExtra(EXTRA_CURRENT_SPOT_EUR_MWH, currentSlot?.spotEurPerMwh ?: 0.0)
            putExtra(EXTRA_IS_NEGATIVE_SPOT, currentSlot?.isNegativeSpot ?: false)
            if (cheapestWindow != null) {
                val z = ZoneId.systemDefault()
                putExtra(
                    EXTRA_CHEAPEST_START_ISO,
                    Instant.ofEpochSecond(cheapestWindow.startEpochSec).atZone(z).format(isoFormatter)
                )
                putExtra(
                    EXTRA_CHEAPEST_END_ISO,
                    Instant.ofEpochSecond(cheapestWindow.endEpochSec).atZone(z).format(isoFormatter)
                )
                putExtra(EXTRA_CHEAPEST_AVG_CT_KWH, cheapestWindow.avgTotalCentsPerKwh)
                putExtra(EXTRA_ESTIMATED_SAVINGS_EUR, cheapestWindow.savingsVsNowEur)
                putExtra(EXTRA_LOAD_KW, cheapestWindow.loadKw)
                putExtra(EXTRA_DURATION_MINUTES, cheapestWindow.durationMinutes)
            }
            putExtra(EXTRA_IS_TEST, isTest)
        }
    }

    fun emitTariffAlert(
        context: Context,
        enabled: Boolean,
        zone: BiddingZone,
        currentSlot: SlotPriceBreakdown?,
        cheapestWindow: CheapestWindowResult?
    ): Boolean {
        if (!enabled) return false
        val primaryAction = if (currentSlot?.isNegativeSpot == true) {
            ACTION_NEGATIVE_PRICE_ALERT
        } else {
            ACTION_CHEAP_WINDOW_ALERT
        }
        val intent = buildTariffIntent(primaryAction, zone, currentSlot, cheapestWindow, isTest = false)
        val ok = runCatching { context.sendBroadcast(intent) }.isSuccess
        if (primaryAction == ACTION_NEGATIVE_PRICE_ALERT) {
            val generic = Intent(intent).setAction(ACTION_CHEAP_WINDOW_ALERT)
            runCatching { context.sendBroadcast(generic) }
        }
        return ok
    }

    fun emitLeakAlert(
        context: Context,
        enabled: Boolean,
        alert: LeakDriftAlert
    ): Boolean {
        if (!enabled) return false
        val intent = Intent(ACTION_LEAK_OR_SPIKE_ALERT).apply {
            putExtra(EXTRA_ALERT_METER, alert.meterName)
            putExtra(EXTRA_EXCESS_PCT, alert.excessPct)
            putExtra(EXTRA_IS_TEST, false)
        }
        return runCatching { context.sendBroadcast(intent) }.isSuccess
    }

    fun emitTestBroadcast(
        context: Context,
        zone: BiddingZone,
        currentSlot: SlotPriceBreakdown?,
        cheapestWindow: CheapestWindowResult?
    ): Boolean {
        val intent = buildTariffIntent(
            action = ACTION_ENERGY_SNAPSHOT,
            zone = zone,
            currentSlot = currentSlot,
            cheapestWindow = cheapestWindow,
            isTest = true
        )
        return runCatching { context.sendBroadcast(intent) }.isSuccess
    }

    fun formatIntentReference(): String = buildString {
        appendLine("GridLog Local Offline Broadcasts (Tasker / MacroDroid / HA Companion)")
        appendLine("Actions:")
        appendLine("  • $ACTION_CHEAP_WINDOW_ALERT (cheapest load window ready)")
        appendLine("  • $ACTION_NEGATIVE_PRICE_ALERT (spot price < 0 EUR/MWh)")
        appendLine("  • $ACTION_LEAK_OR_SPIKE_ALERT (sustained water/standby drift)")
        appendLine("  • $ACTION_ENERGY_SNAPSHOT (test / status snapshot)")
        appendLine("Extras:")
        appendLine("  $EXTRA_BIDDING_ZONE (String), $EXTRA_CURRENT_TOTAL_CT_KWH (Double),")
        appendLine("  $EXTRA_CURRENT_SPOT_EUR_MWH (Double), $EXTRA_IS_NEGATIVE_SPOT (Boolean),")
        append("  $EXTRA_CHEAPEST_START_ISO (String), $EXTRA_CHEAPEST_AVG_CT_KWH (Double), $EXTRA_ESTIMATED_SAVINGS_EUR (Double)")
    }
}
