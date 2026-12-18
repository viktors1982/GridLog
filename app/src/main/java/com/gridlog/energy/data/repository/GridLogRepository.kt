package com.gridlog.energy.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.gridlog.energy.data.local.GridLogDatabase
import com.gridlog.energy.data.local.HeatingLogEntity
import com.gridlog.energy.data.local.MeterEntity
import com.gridlog.energy.data.local.MeterReadingEntity
import com.gridlog.energy.data.local.SpotPriceSlotEntity
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.ReadingSource
import com.gridlog.energy.data.model.SpotSource
import com.gridlog.energy.data.prefs.SettingsRepository
import com.gridlog.energy.domain.DemoHomeGenerator
import com.gridlog.energy.domain.EleringSpotClient
import com.gridlog.energy.domain.LanTelemetryBridge
import com.gridlog.energy.domain.LanTelemetrySnapshot
import com.gridlog.energy.domain.SpotParseResult
import com.gridlog.energy.domain.SpotTariffEngine
import com.gridlog.energy.domain.TariffConfig
import com.gridlog.energy.domain.UtilityMeterEngine
import com.gridlog.energy.service.AutomationBroadcastEmitter
import com.gridlog.energy.widget.GridLogGlanceWidget
import kotlinx.coroutines.flow.Flow
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class GridLogRepository(
    private val appContext: Context,
    val db: GridLogDatabase,
    private val settingsRepository: SettingsRepository
) {
    val metersFlow: Flow<List<MeterEntity>> = db.meterDao().observeAll()
    val readingsFlow: Flow<List<MeterReadingEntity>> = db.meterReadingDao().observeAllAsc()
    val heatingLogsFlow: Flow<List<HeatingLogEntity>> = db.heatingLogDao().observeAllDesc()

    fun observeSpotForZone(zone: BiddingZone): Flow<List<SpotPriceSlotEntity>> =
        db.spotPriceDao().observeForZone(zone)

    suspend fun ensureInitialOfflineSpotSeeded() {
        val settings = settingsRepository.getSnapshot()
        val existing = db.spotPriceDao().getForZone(settings.biddingZone)
        if (existing.isEmpty()) {
            val sim = SpotTariffEngine.generateBalticSimulatedCurve(
                zone = settings.biddingZone,
                startDate = LocalDate.now(),
                days = 2
            )
            db.spotPriceDao().upsertAll(sim)
            refreshWidget()
        }
    }

    suspend fun addMeter(meter: MeterEntity): Long {
        val id = db.meterDao().insert(meter)
        refreshWidget()
        return id
    }

    suspend fun deleteMeter(meter: MeterEntity) {
        db.meterDao().delete(meter)
        refreshWidget()
    }

    suspend fun addReading(reading: MeterReadingEntity): Long {
        val id = db.meterReadingDao().insert(reading)
        // If this was a physical meter replacement with a new serial, update the meter record too
        val meter = db.meterDao().getById(reading.meterId)
        if (meter != null) {
            val updatedMeter = if (reading.isMeterSwap && reading.newMeterSerial.isNotBlank()) {
                meter.copy(serialNumber = reading.newMeterSerial.trim()).also { db.meterDao().update(it) }
            } else {
                meter
            }
            val settings = settingsRepository.getSnapshot()
            if (settings.automationBroadcastsOptIn) {
                val allForMeter = db.meterReadingDao().getForMeterAsc(updatedMeter.id)
                UtilityMeterEngine.detectSilentLeakOrStandbyDrift(updatedMeter, allForMeter)?.let { alert ->
                    AutomationBroadcastEmitter.emitLeakAlert(appContext, enabled = true, alert = alert)
                }
            }
        }
        refreshWidget()
        return id
    }

    suspend fun deleteReading(reading: MeterReadingEntity) {
        db.meterReadingDao().delete(reading)
        refreshWidget()
    }

    suspend fun addHeatingLog(log: HeatingLogEntity): Long {
        return db.heatingLogDao().insert(log)
    }

    suspend fun deleteHeatingLog(log: HeatingLogEntity) {
        db.heatingLogDao().delete(log)
    }

    suspend fun loadSimulatedSpotCurve(zone: BiddingZone): Int {
        val slots = SpotTariffEngine.generateBalticSimulatedCurve(
            zone = zone,
            startDate = LocalDate.now(),
            days = 2
        )
        db.withTransaction {
            db.spotPriceDao().deleteForZone(zone)
            db.spotPriceDao().upsertAll(slots)
        }
        refreshWidget()
        return slots.size
    }

    suspend fun importSpotCsv(
        rawCsv: String,
        zone: BiddingZone,
        defaultZoneId: ZoneId = ZoneId.systemDefault()
    ): SpotParseResult {
        val parsed = SpotTariffEngine.parseSpotCsv(rawCsv, zone, defaultZoneId)
        if (parsed.slots.isNotEmpty()) {
            val minTs = parsed.slots.minOf { it.startEpochSec }
            val maxTs = parsed.slots.maxOf { it.startEpochSec + it.durationMinutes * 60L - 1L }
            db.withTransaction {
                db.spotPriceDao().deleteForZoneBySource(zone, SpotSource.SIMULATED)
                db.spotPriceDao().deleteRangeForZone(zone, minTs, maxTs)
                db.spotPriceDao().upsertAll(parsed.slots)
            }
            refreshWidget()
        }
        return parsed
    }

    suspend fun fetchLiveEleringPrices(zone: BiddingZone): Result<SpotParseResult> {
        val settings = settingsRepository.getSnapshot()
        val result = EleringSpotClient.fetchDayAheadPrices(
            zone = zone,
            isOptInEnabled = settings.eleringApiOptIn
        )
        result.onSuccess { parsed ->
            if (parsed.slots.isNotEmpty()) {
                val minTs = parsed.slots.minOf { it.startEpochSec }
                val maxTs = parsed.slots.maxOf { it.startEpochSec + it.durationMinutes * 60L - 1L }
                db.withTransaction {
                    db.spotPriceDao().deleteForZoneBySource(zone, SpotSource.SIMULATED)
                    db.spotPriceDao().deleteRangeForZone(zone, minTs, maxTs)
                    db.spotPriceDao().upsertAll(parsed.slots)
                }
            }
            if (settings.automationBroadcastsOptIn) {
                val tariff = TariffConfig(
                    biddingZone = zone,
                    vatRatePct = settings.vatRatePct,
                    distributionEurPerKwh = settings.distributionEurPerKwh,
                    supplierMarginEurPerKwh = settings.supplierMarginEurPerKwh,
                    fixedMonthlyFeeEur = settings.fixedMonthlyFeeEur,
                    applyVatToNegativeSpot = settings.applyVatToNegativeSpot
                )
                val nowSec = Instant.now().epochSecond
                val cur = SpotTariffEngine.findCurrentSlot(parsed.slots, nowSec)
                    ?.let { SpotTariffEngine.computeSlotCost(it, tariff) }
                val best = SpotTariffEngine.findCheapestWindow(
                    slots = parsed.slots,
                    tariff = tariff,
                    durationMinutes = settings.windowDurationMinutes,
                    loadKw = settings.windowLoadKw,
                    nowEpochSec = nowSec
                )
                AutomationBroadcastEmitter.emitTariffAlert(
                    context = appContext,
                    enabled = true,
                    zone = zone,
                    currentSlot = cur,
                    cheapestWindow = best
                )
            }
            refreshWidget()
        }
        return result
    }

    suspend fun pollLanTelemetry(): Result<LanTelemetrySnapshot> {
        val settings = settingsRepository.getSnapshot()
        return LanTelemetryBridge.pollLanDevice(
            urlString = settings.lanDeviceUrl,
            kind = settings.lanDeviceKind,
            isLanOptInEnabled = settings.lanBridgeOptIn,
            haBearerToken = settings.lanHaToken
        )
    }

    suspend fun recordLanEnergyReading(
        meterId: Long,
        snapshot: LanTelemetrySnapshot,
        overrideEnergyKwh: Double? = null
    ): Boolean {
        val energy = overrideEnergyKwh ?: snapshot.totalEnergyKwh ?: return false
        val src = when (snapshot.deviceKind) {
            com.gridlog.energy.data.model.LanDeviceKind.SHELLY_GEN2 -> ReadingSource.LAN_SHELLY
            com.gridlog.energy.data.model.LanDeviceKind.HOME_ASSISTANT -> ReadingSource.LAN_HA
        }
        addReading(
            MeterReadingEntity(
                meterId = meterId,
                timestampMs = System.currentTimeMillis(),
                dateIso = LocalDate.now().toString(),
                readingValue = energy,
                notes = "LAN Bridge: ${snapshot.label}" +
                    (snapshot.powerW?.let { " (${String.format(java.util.Locale.US, "%.0f", it)} W)" } ?: ""),
                source = src
            )
        )
        return true
    }

    suspend fun loadBalticDemoHome() {
        val settings = settingsRepository.getSnapshot()
        val demo = DemoHomeGenerator.generate(
            today = LocalDate.now(),
            zone = settings.biddingZone
        )
        db.withTransaction {
            db.meterReadingDao().deleteAll()
            db.meterDao().deleteAll()
            db.spotPriceDao().deleteForZone(settings.biddingZone)
            db.heatingLogDao().deleteAll()

            demo.meters.forEachIndexed { idx, meter ->
                val meterId = db.meterDao().insert(meter)
                val readings = demo.readingsByMeterIndex[idx].orEmpty().map { r ->
                    r.copy(meterId = meterId)
                }
                db.meterReadingDao().insertAll(readings)
            }
            db.spotPriceDao().upsertAll(demo.spotSlots)
            db.heatingLogDao().insertAll(demo.heatingLogs)
        }
        refreshWidget()
    }

    suspend fun clearAllData() {
        db.withTransaction {
            db.meterReadingDao().deleteAll()
            db.meterDao().deleteAll()
            db.spotPriceDao().deleteAll()
            db.heatingLogDao().deleteAll()
        }
        refreshWidget()
    }

    suspend fun refreshWidget() {
        runCatching { GridLogGlanceWidget.refreshAll(appContext) }
    }
}
