package com.gridlog.energy.domain

import com.gridlog.energy.data.local.HeatingLogEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeatPumpCopEngineTest {

    @Test
    fun `HDD computes accurately for freezing mild and warm outdoor temperatures`() {
        assertEquals(795.0, HeatPumpCopEngine.computeHdd(-8.5, baseTempC = 18.0, periodDays = 30), 1e-6)
        assertEquals(855.0, HeatPumpCopEngine.computeHdd(-8.5, baseTempC = 20.0, periodDays = 30), 1e-6)
        assertEquals(0.0, HeatPumpCopEngine.computeHdd(22.0, baseTempC = 18.0, periodDays = 30), 1e-6)
    }

    @Test
    fun `seasonal SCOP is energy-weighted sum thermal over sum electrical`() {
        val logs = listOf(
            // Cold month: heavy load, COP = 2500 / 1000 = 2.5
            HeatingLogEntity(dateIso = "2026-01-31", periodDays = 30, outdoorMeanTempC = -8.0, electricalKwh = 1000.0, thermalKwh = 2500.0),
            // Mild month: tiny load, COP = 500 / 100 = 5.0
            HeatingLogEntity(dateIso = "2026-05-31", periodDays = 30, outdoorMeanTempC = 12.0, electricalKwh = 100.0, thermalKwh = 500.0)
        )
        val report = HeatPumpCopEngine.analyzeSeason(logs, HeatingTariffInputs(hddBaseTempC = 18.0))
        // Energy-weighted SCOP = 3000 / 1100 = 2.72727... (NOT naive average (2.5 + 5.0)/2 = 3.75!)
        assertEquals(3000.0 / 1100.0, report.seasonalScop, 1e-6)
        // Total HDD = (26 * 30) + (6 * 30) = 780 + 180 = 960
        assertEquals(960.0, report.totalHdd, 1e-6)
        assertEquals(3000.0 / 960.0, report.thermalKwhPerHdd, 1e-6)
    }

    @Test
    fun `fuel cost comparison ranks heat pump cheapest and calculates exact thermal rates`() {
        val inputs = HeatingTariffInputs(
            electricityEurPerKwh = 0.175,
            gasPriceEurPerM3 = 0.78,
            gasCalorificKwhPerM3 = 10.55,
            gasBoilerEfficiencyPct = 92.0,
            districtHeatEurPerMwh = 83.0,
            annualThermalDemandKwh = 12_000.0
        )
        val comparisons = HeatPumpCopEngine.compareHeatingFuels(effectiveScop = 3.5, inputs = inputs)
        assertEquals(4, comparisons.size)
        // Cheapest should be Heat Pump: 0.175 / 3.5 = 0.050 EUR/kWh_th
        assertEquals(HeatingFuelType.HEAT_PUMP, comparisons.first().fuelType)
        assertEquals(0.050, comparisons.first().eurPerKwhThermal, 1e-6)
        assertEquals(600.0, comparisons.first().annualCostEur, 1e-4)

        // Most expensive should be Direct Electric: 0.175 / 0.99 = 0.176767...
        assertEquals(HeatingFuelType.DIRECT_ELECTRIC, comparisons.last().fuelType)
        assertTrue(comparisons.first().savingsVsDirectElectricEur > 1500.0)
    }
}
