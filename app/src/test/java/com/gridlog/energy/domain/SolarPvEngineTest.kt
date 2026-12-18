package com.gridlog.energy.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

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
}
