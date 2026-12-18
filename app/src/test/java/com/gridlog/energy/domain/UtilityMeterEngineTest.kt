package com.gridlog.energy.domain

import com.gridlog.energy.data.local.MeterEntity
import com.gridlog.energy.data.local.MeterReadingEntity
import com.gridlog.energy.data.model.MeterType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UtilityMeterEngineTest {

    private val dayMs = 86_400_000L

    @Test
    fun `5-digit dial rollover 99999 to 00042 computes exact 43 units`() {
        val meter = MeterEntity(
            id = 1L,
            name = "Old Mechanical Elec",
            serialNumber = "MECH-55",
            type = MeterType.ELECTRICITY_IMPORT,
            dialDigits = 5,
            unitPriceEur = 0.20
        )
        val r1 = MeterReadingEntity(id = 1, meterId = 1, timestampMs = 10 * dayMs, dateIso = "2026-01-01", readingValue = 99999.0)
        val r2 = MeterReadingEntity(id = 2, meterId = 1, timestampMs = 15 * dayMs, dateIso = "2026-01-06", readingValue = 42.0)

        val delta = UtilityMeterEngine.computeStepDelta(meter, r1, r2)
        assertTrue(delta.isRollover)
        assertFalse(delta.isAnomalyDecrease)
        assertEquals(43.0, delta.consumptionUnits, 1e-6)
        assertEquals(8.60, delta.variableCostEur, 1e-6)
    }

    @Test
    fun `physical meter swap preserves lifetime continuity without negative spike`() {
        val meter = MeterEntity(
            id = 2L,
            name = "Main Grid",
            serialNumber = "OLD-01",
            type = MeterType.ELECTRICITY_IMPORT,
            dialDigits = 5,
            unitPriceEur = 0.175
        )
        val readings = listOf(
            MeterReadingEntity(id = 1, meterId = 2, timestampMs = 0L, dateIso = "2026-01-01", readingValue = 48500.0),
            MeterReadingEntity(
                id = 2,
                meterId = 2,
                timestampMs = 30 * dayMs,
                dateIso = "2026-01-31",
                readingValue = 12.4,
                isMeterSwap = true,
                oldMeterFinalReading = 48720.0,
                newMeterSerial = "NEW-02"
            ),
            MeterReadingEntity(id = 3, meterId = 2, timestampMs = 60 * dayMs, dateIso = "2026-03-02", readingValue = 362.4)
        )

        val deltas = UtilityMeterEngine.computeConsumptionDeltas(meter, readings)
        assertEquals(2, deltas.size)
        assertTrue(deltas[0].isMeterSwap)
        assertEquals(220.0, deltas[0].consumptionUnits, 1e-6) // 48720 - 48500
        assertFalse(deltas[1].isMeterSwap)
        assertEquals(350.0, deltas[1].consumptionUnits, 1e-6) // 362.4 - 12.4
        assertEquals(570.0, deltas.sumOf { it.consumptionUnits }, 1e-6)
    }

    @Test
    fun `digital non-wrapping meter decrease flags anomaly and never produces negative consumption`() {
        val digital = MeterEntity(id = 3L, name = "Digital PV", type = MeterType.ELECTRICITY_IMPORT, dialDigits = 0)
        val r1 = MeterReadingEntity(id = 1, meterId = 3, timestampMs = 0L, dateIso = "2026-01-01", readingValue = 5000.0)
        val r2 = MeterReadingEntity(id = 2, meterId = 3, timestampMs = 10 * dayMs, dateIso = "2026-01-11", readingValue = 4900.0)

        val delta = UtilityMeterEngine.computeStepDelta(digital, r1, r2)
        assertTrue(delta.isAnomalyDecrease)
        assertFalse(delta.isRollover)
        assertEquals(0.0, delta.consumptionUnits, 1e-6)
    }

    @Test
    fun `fat-finger jump guard flags reading exceeding 3x rolling daily average`() {
        val meter = MeterEntity(id = 4L, name = "Grid", type = MeterType.ELECTRICITY_IMPORT, dialDigits = 6)
        val history = listOf(
            MeterReadingEntity(id = 1, meterId = 4, timestampMs = 0L, dateIso = "2026-01-01", readingValue = 1000.0),
            MeterReadingEntity(id = 2, meterId = 4, timestampMs = 10 * dayMs, dateIso = "2026-01-11", readingValue = 1100.0), // 10/d
            MeterReadingEntity(id = 3, meterId = 4, timestampMs = 20 * dayMs, dateIso = "2026-01-21", readingValue = 1200.0)  // 10/d
        )

        val normalCandidate = MeterReadingEntity(id = 4, meterId = 4, timestampMs = 30 * dayMs, dateIso = "2026-01-31", readingValue = 1320.0) // 12/d = 1.2x
        val okCheck = UtilityMeterEngine.checkFatFingerJump(meter, history, normalCandidate)
        assertFalse(okCheck.isWarning)

        val typoCandidate = MeterReadingEntity(id = 5, meterId = 4, timestampMs = 30 * dayMs, dateIso = "2026-01-31", readingValue = 12000.0) // 1080/d = 108x!
        val warnCheck = UtilityMeterEngine.checkFatFingerJump(meter, history, typoCandidate)
        assertTrue(warnCheck.isWarning)
        assertTrue(warnCheck.spikeRatio > 3.0)
    }

    @Test
    fun `silent leak detector flags sustained water baseline drift and ignores single-period spike`() {
        val water = MeterEntity(
            id = 5L,
            name = "Cold Water",
            type = MeterType.COLD_WATER,
            unit = "m³",
            dialDigits = 5,
            unitPriceEur = 2.65
        )
        // Baseline ~0.35 m³/day for 3 intervals, then sustained 0.65 m³/day for last 2 intervals
        val leaking = listOf(
            MeterReadingEntity(id = 1, meterId = 5, timestampMs = 0L, dateIso = "2026-01-01", readingValue = 100.0),
            MeterReadingEntity(id = 2, meterId = 5, timestampMs = 30 * dayMs, dateIso = "2026-01-31", readingValue = 110.5),
            MeterReadingEntity(id = 3, meterId = 5, timestampMs = 60 * dayMs, dateIso = "2026-03-02", readingValue = 121.0),
            MeterReadingEntity(id = 4, meterId = 5, timestampMs = 90 * dayMs, dateIso = "2026-04-01", readingValue = 131.5),
            MeterReadingEntity(id = 5, meterId = 5, timestampMs = 120 * dayMs, dateIso = "2026-05-01", readingValue = 151.0), // 0.65/d
            MeterReadingEntity(id = 6, meterId = 5, timestampMs = 150 * dayMs, dateIso = "2026-05-31", readingValue = 170.5)  // 0.65/d
        )
        val alert = UtilityMeterEngine.detectSilentLeakOrStandbyDrift(water, leaking)
        assertNotNull(alert)
        assertEquals(AlertSeverity.CRITICAL, alert!!.severity)
        assertTrue(alert.excessPct > 75.0)
        assertTrue(alert.estimatedMonthlyWasteEur > 20.0)

        // Single-period spike (only last interval high, previous normal) must NOT alert
        val singleSpike = leaking.toMutableList().apply {
            this[4] = this[4].copy(readingValue = 142.0) // back to 0.35/d
            this[5] = this[5].copy(readingValue = 161.5) // only 1 interval elevated
        }
        assertNull(UtilityMeterEngine.detectSilentLeakOrStandbyDrift(water, singleSpike))
    }

    @Test
    fun `SHA-256 billing dispute hash chain verifies cleanly and detects tampering`() {
        val meter = MeterEntity(
            id = 6L,
            propertyName = "Riga Flat",
            name = "Electricity",
            serialNumber = "LV-99812",
            type = MeterType.ELECTRICITY_IMPORT,
            dialDigits = 5,
            unitPriceEur = 0.18
        )
        val readings = listOf(
            MeterReadingEntity(id = 1, meterId = 6, timestampMs = 0L, dateIso = "2026-01-01", readingValue = 1000.0, photoUri = "content://photos/1", notes = "=SUM(A1:A2)"),
            MeterReadingEntity(id = 2, meterId = 6, timestampMs = 30 * dayMs, dateIso = "2026-01-31", readingValue = 1350.0, photoUri = "content://photos/2", notes = "Verified")
        )

        val report1 = UtilityMeterEngine.buildDisputeReport(meter, readings, "2026-02-01")
        val report2 = UtilityMeterEngine.buildDisputeReport(meter, readings, "2026-02-01")

        // Deterministic SHA-256 chain
        assertEquals(report1.rootSha256, report2.rootSha256)
        assertEquals(64, report1.rootSha256.length)
        assertTrue(UtilityMeterEngine.verifyDisputeChain(report1))

        // CSV formula injection neutralized
        assertTrue(report1.csvContent.contains("'=SUM(A1:A2)"))

        // Tampering with a single reading value breaks verification
        val tampered = report1.copy(
            rows = report1.rows.mapIndexed { idx, row ->
                if (idx == 1) row.copy(readingValue = 1351.0) else row
            }
        )
        assertFalse(UtilityMeterEngine.verifyDisputeChain(tampered))
    }

    @Test
    fun `rollover before physical meter swap and gas m3 to kWh conversion compute accurately`() {
        val meter = MeterEntity(id = 7L, name = "Gas Main", type = MeterType.NATURAL_GAS, unit = "m³", dialDigits = 5, unitPriceEur = 0.78)
        val r1 = MeterReadingEntity(id = 1, meterId = 7, timestampMs = 0L, dateIso = "2026-01-01", readingValue = 99950.0)
        val r2 = MeterReadingEntity(
            id = 2,
            meterId = 7,
            timestampMs = 30 * dayMs,
            dateIso = "2026-01-31",
            readingValue = 5.0,
            isMeterSwap = true,
            oldMeterFinalReading = 25.0
        )
        val delta = UtilityMeterEngine.computeStepDelta(meter, r1, r2)
        assertTrue(delta.isMeterSwap)
        assertTrue(delta.isRollover)
        assertEquals(75.0, delta.consumptionUnits, 1e-6)
        assertEquals(75.0 * 10.55, UtilityMeterEngine.gasM3ToKwh(delta.consumptionUnits), 1e-6)
    }
}
