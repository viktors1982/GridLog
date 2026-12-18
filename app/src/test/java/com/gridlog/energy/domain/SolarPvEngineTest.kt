package com.gridlog.energy.domain

import com.gridlog.energy.data.local.MeterEntity
import com.gridlog.energy.data.local.MeterReadingEntity
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.MeterType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class SolarPvEngineTest {

    private val rigaSouth = SolarArrayConfig(
        latitudeDeg = 56.9496,
        longitudeDeg = 24.1052,
        tiltDeg = 35.0,
        azimuthDeg = 180.0,
        peakKwp = 8.0,
        systemLossPct = 14.0
    )

    @Test
    fun `Riga 56_95N summer solstice yield dramatically exceeds winter solstice yield`() {
        val june21 = SolarPvEngine.computeDailyClearSkyKwh(rigaSouth, LocalDate.of(2026, 6, 21))
        val dec21 = SolarPvEngine.computeDailyClearSkyKwh(rigaSouth, LocalDate.of(2026, 12, 21))

        assertTrue("June clear-sky yield for 8 kWp in Riga should exceed 40 kWh (was $june21)", june21 > 40.0)
        assertTrue("December clear-sky yield for 8 kWp in Riga should be low < 12 kWh (was $dec21)", dec21 < 12.0)
        assertTrue("June yield must be > 4x December yield", june21 > dec21 * 4.0)
    }

    @Test
    fun `South-facing 35 deg tilt outperforms North-facing and vertical arrays annually in Riga`() {
        val southAnnual = SolarPvEngine.computeMonthlyEnvelope(rigaSouth, 2026).sumOf { it.clearSkyKwh }
        val northAnnual = SolarPvEngine.computeMonthlyEnvelope(rigaSouth.copy(azimuthDeg = 0.0), 2026).sumOf { it.clearSkyKwh }
        val verticalAnnual = SolarPvEngine.computeMonthlyEnvelope(rigaSouth.copy(tiltDeg = 90.0), 2026).sumOf { it.clearSkyKwh }

        assertTrue("South ($southAnnual) must beat North ($northAnnual)", southAnnual > northAnnual * 1.8)
        assertTrue("35 deg tilt ($southAnnual) must beat 90 deg vertical ($verticalAnnual)", southAnnual > verticalAnnual * 1.15)
    }

    @Test
    fun `system derate loss scales clear-sky energy linearly`() {
        val zeroLoss = SolarPvEngine.computeDailyClearSkyKwh(rigaSouth.copy(systemLossPct = 0.0), LocalDate.of(2026, 5, 1))
        val loss20 = SolarPvEngine.computeDailyClearSkyKwh(rigaSouth.copy(systemLossPct = 20.0), LocalDate.of(2026, 5, 1))
        assertEquals(zeroLoss * 0.80, loss20, 0.25)
    }

    @Test
    fun `anomaly diagnosis spots winter snow cover shading and computes net-billing value`() {
        val (_, snowStatus) = SolarPvEngine.diagnoseAnomaly(actualKwh = 12.0, expectedClearSkyKwh = 100.0, month = 1)
        assertEquals(SolarAnomalyStatus.SNOW_OR_INVERTER_OUTAGE, snowStatus)

        val (_, shadingStatus) = SolarPvEngine.diagnoseAnomaly(actualKwh = 44.0, expectedClearSkyKwh = 100.0, month = 6)
        assertEquals(SolarAnomalyStatus.SHADING_OR_CLIPPING, shadingStatus)

        val report = SolarPvEngine.evaluatePerformance(
            config = rigaSouth,
            date = LocalDate.of(2026, 6, 15),
            totalPvProducedKwh = 1000.0,
            exportedToGridKwh = 600.0,
            importTariffEurPerKwh = 0.18,
            exportFeedInEurPerKwh = 0.07
        )
        assertEquals(400.0, report.selfConsumedKwh, 1e-6)
        assertEquals(40.0, report.selfConsumptionPct, 1e-6)
        assertEquals(72.0, report.directAvoidedCostEur, 1e-6)
        assertEquals(42.0, report.netBillingCreditEur, 1e-6)
        assertEquals(114.0, report.totalSolarValueEur, 1e-6)
    }

    @Test
    fun `winter overcast 28 pct is not misclassified as snow outage while 12 pct is`() {
        val (_, decOvercast) = SolarPvEngine.diagnoseAnomaly(actualKwh = 28.0, expectedClearSkyKwh = 100.0, month = 12)
        assertEquals(SolarAnomalyStatus.SHADING_OR_CLIPPING, decOvercast)

        val (_, summerOutage) = SolarPvEngine.diagnoseAnomaly(actualKwh = 28.0, expectedClearSkyKwh = 100.0, month = 7)
        assertEquals(SolarAnomalyStatus.SNOW_OR_INVERTER_OUTAGE, summerOutage)

        val (_, winterSnow) = SolarPvEngine.diagnoseAnomaly(actualKwh = 12.0, expectedClearSkyKwh = 100.0, month = 12)
        assertEquals(SolarAnomalyStatus.SNOW_OR_INVERTER_OUTAGE, winterSnow)
    }

    @Test
    fun `buildReportFromMeters computes exact measured self-consumption and avoids multi-year double count`() {
        val dayMs = 86_400_000L
        val grossMeter = MeterEntity(id = 1L, name = "Inverter Gross", type = MeterType.SOLAR_PV_GENERATION, unitPriceEur = 0.0)
        val exportMeter = MeterEntity(id = 2L, name = "Grid Export", type = MeterType.SOLAR_PV_EXPORT, unitPriceEur = 0.068)
        // Gross generated 1000 kWh in June, exported 300 kWh -> exact 70% self-consumption!
        val readings = listOf(
            MeterReadingEntity(id = 1, meterId = 1, timestampMs = 0L, dateIso = "2026-06-01", readingValue = 5000.0),
            MeterReadingEntity(id = 2, meterId = 1, timestampMs = 30 * dayMs, dateIso = "2026-06-30", readingValue = 6000.0),
            MeterReadingEntity(id = 3, meterId = 2, timestampMs = 0L, dateIso = "2026-06-01", readingValue = 2000.0),
            MeterReadingEntity(id = 4, meterId = 2, timestampMs = 30 * dayMs, dateIso = "2026-06-30", readingValue = 2300.0)
        )
        val rep = SolarPvEngine.buildReportFromMeters(
            config = rigaSouth,
            meters = listOf(grossMeter, exportMeter),
            readings = readings,
            importTariffEurPerKwh = 0.20,
            exportFeedInEurPerKwh = 0.07,
            date = LocalDate.of(2026, 6, 30),
            zoneId = ZoneOffset.UTC
        )
        assertTrue(rep.isMeasuredFromGrossMeter)
        assertEquals(70.0, rep.selfConsumptionPct, 1e-6)
        assertEquals(700.0, rep.selfConsumedKwh, 1e-6)
        assertEquals(300.0, rep.exportedKwh, 1e-6)

        // DemoHomeGenerator in December must NEVER exceed 100% of clear-sky physics envelope!
        val winterDemo = DemoHomeGenerator.generate(today = LocalDate.of(2026, 12, 18), zone = BiddingZone.LV, zoneId = ZoneOffset.UTC)
        val demoMeters = winterDemo.meters.mapIndexed { idx, m -> m.copy(id = (idx + 1).toLong()) }
        val demoReadings = winterDemo.readingsByMeterIndex.flatMap { (idx, list) -> list.map { it.copy(meterId = (idx + 1).toLong()) } }
        val winterReport = SolarPvEngine.buildReportFromMeters(
            config = rigaSouth,
            meters = demoMeters,
            readings = demoReadings,
            importTariffEurPerKwh = 0.175,
            exportFeedInEurPerKwh = 0.068,
            date = LocalDate.of(2026, 12, 18),
            zoneId = ZoneOffset.UTC
        )
        assertFalse(winterReport.isMeasuredFromGrossMeter)
        assertTrue(
            "Winter demo performance ratio must be physically <= 95% of clear-sky (was ${winterReport.performanceRatioPct}%)",
            winterReport.performanceRatioPct in 45.0..95.0
        )
    }
}
