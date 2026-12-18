package com.gridlog.energy.domain

import com.gridlog.energy.data.local.HeatingLogEntity
import kotlin.math.max

data class HeatingTariffInputs(
    val hddBaseTempC: Double = 18.0,
    val electricityEurPerKwh: Double = 0.175,
    val gasPriceEurPerM3: Double = 0.78,
    val gasCalorificKwhPerM3: Double = 10.55,
    val gasBoilerEfficiencyPct: Double = 92.0,
    val districtHeatEurPerMwh: Double = 83.0,
    val annualThermalDemandKwh: Double = 12_000.0
)

data class HeatingPeriodAnalysis(
    val log: HeatingLogEntity,
    val hdd: Double,
    val cop: Double,
    val referenceCarnotCop: Double,
    val kwhThermalPerHdd: Double,
    val kwhElecPerHdd: Double,
    val effectiveCostEurPerKwhTh: Double
)

enum class HeatingFuelType {
    HEAT_PUMP,
    DISTRICT_HEATING,
    NATURAL_GAS,
    DIRECT_ELECTRIC
}

data class FuelCostComparison(
    val fuelType: HeatingFuelType,
    val eurPerKwhThermal: Double,
    val centsPerKwhThermal: Double,
    val annualCostEur: Double,
    val savingsVsDirectElectricEur: Double
)

data class HeatPumpSeasonReport(
    val periods: List<HeatingPeriodAnalysis>,
    val totalHdd: Double,
    val totalElectricalKwh: Double,
    val totalThermalKwh: Double,
    /** Energy-weighted Seasonal COP = sum(thermalKwh) / sum(electricalKwh). */
    val seasonalScop: Double,
    val thermalKwhPerHdd: Double,
    val electricalKwhPerHdd: Double,
    val fuelComparisons: List<FuelCostComparison>,
    val heatPumpSavingsVsGasEur: Double,
    val heatPumpSavingsVsDistrictEur: Double,
    val heatPumpSavingsVsDirectElecEur: Double
)

/**
 * Pure-Kotlin Heating Degree Days (HDD) & Heat-Pump SCOP Efficiency Engine:
 * - Computes HDD against configurable indoor base temp (18°C / 20°C)
 * - Weather-normalized heating intensity (kWh_th / HDD and kWh_el / HDD)
 * - Exact energy-weighted Seasonal COP (SCOP = Sum Thermal / Sum Electrical)
 * - Carnot-scaled air-to-water reference COP curve
 * - Effective cost per thermal kWh comparison: Heat Pump vs Natural Gas vs District Heating vs Direct Electric
 */
object HeatPumpCopEngine {

    /**
     * Heating Degree Days for a single period of [periodDays] with mean outdoor temperature [outdoorMeanTempC].
     */
    fun computeHdd(
        outdoorMeanTempC: Double,
        baseTempC: Double = 18.0,
        periodDays: Int = 1
    ): Double {
        val days = periodDays.coerceAtLeast(1)
        return max(0.0, baseTempC - outdoorMeanTempC) * days
    }

    /**
     * Practical Carnot-scaled Air-to-Water Heat Pump reference COP curve (flow temp 38°C, Carnot efficiency 44%).
     */
    fun computeReferenceCarnotCop(
        outdoorTempC: Double,
        flowTempC: Double = 38.0,
        carnotEfficiency: Double = 0.44
    ): Double {
        val tHotK = flowTempC + 273.15
        val deltaT = (flowTempC - outdoorTempC).coerceAtLeast(15.0)
        val idealCop = tHotK / deltaT
        return (idealCop * carnotEfficiency).coerceIn(1.3, 6.0)
    }

    /**
     * Compares effective EUR/kWh_th and annual heating bill across 4 Baltic heating sources.
     */
    fun compareHeatingFuels(
        effectiveScop: Double,
        inputs: HeatingTariffInputs
    ): List<FuelCostComparison> {
        val safeScop = effectiveScop.coerceAtLeast(1.0)
        val demand = inputs.annualThermalDemandKwh.coerceAtLeast(0.0)

        val hpPerKwhTh = inputs.electricityEurPerKwh / safeScop
        val gasEff = (inputs.gasBoilerEfficiencyPct.coerceIn(50.0, 105.0)) / 100.0
        val gasRawPerKwh = inputs.gasPriceEurPerM3 / inputs.gasCalorificKwhPerM3.coerceAtLeast(1.0)
        val gasPerKwhTh = gasRawPerKwh / gasEff
        val districtPerKwhTh = inputs.districtHeatEurPerMwh / 1000.0
        val directElecPerKwhTh = inputs.electricityEurPerKwh / 0.99

        val directAnnual = directElecPerKwhTh * demand

        fun row(type: HeatingFuelType, rate: Double): FuelCostComparison {
            val annual = rate * demand
            return FuelCostComparison(
                fuelType = type,
                eurPerKwhThermal = rate,
                centsPerKwhThermal = rate * 100.0,
                annualCostEur = annual,
                savingsVsDirectElectricEur = directAnnual - annual
            )
        }

        return listOf(
            row(HeatingFuelType.HEAT_PUMP, hpPerKwhTh),
            row(HeatingFuelType.DISTRICT_HEATING, districtPerKwhTh),
            row(HeatingFuelType.NATURAL_GAS, gasPerKwhTh),
            row(HeatingFuelType.DIRECT_ELECTRIC, directElecPerKwhTh)
        ).sortedBy { it.eurPerKwhThermal }
    }

    fun analyzeSeason(
        logs: List<HeatingLogEntity>,
        inputs: HeatingTariffInputs,
        fallbackScop: Double = 3.4
    ): HeatPumpSeasonReport {
        val periods = logs.sortedBy { it.dateIso }.map { log ->
            val hdd = computeHdd(log.outdoorMeanTempC, inputs.hddBaseTempC, log.periodDays)
            val cop = if (log.electricalKwh > 1e-6) log.thermalKwh / log.electricalKwh else 0.0
            val refCop = computeReferenceCarnotCop(log.outdoorMeanTempC)
            val thPerHdd = if (hdd > 1e-6) log.thermalKwh / hdd else 0.0
            val elPerHdd = if (hdd > 1e-6) log.electricalKwh / hdd else 0.0
            val effCost = if (cop > 1e-6) inputs.electricityEurPerKwh / cop else inputs.electricityEurPerKwh
            HeatingPeriodAnalysis(
                log = log,
                hdd = hdd,
                cop = cop,
                referenceCarnotCop = refCop,
                kwhThermalPerHdd = thPerHdd,
                kwhElecPerHdd = elPerHdd,
                effectiveCostEurPerKwhTh = effCost
            )
        }

        val totalHdd = periods.sumOf { it.hdd }
        val totalElec = periods.sumOf { it.log.electricalKwh.coerceAtLeast(0.0) }
        val totalThermal = periods.sumOf { it.log.thermalKwh.coerceAtLeast(0.0) }
        val scop = if (totalElec > 1e-6) totalThermal / totalElec else fallbackScop
        val thPerHdd = if (totalHdd > 1e-6) totalThermal / totalHdd else 0.0
        val elPerHdd = if (totalHdd > 1e-6) totalElec / totalHdd else 0.0

        val comparisons = compareHeatingFuels(scop, inputs)
        val byFuel = comparisons.associateBy { it.fuelType }
        val hpAnnual = byFuel[HeatingFuelType.HEAT_PUMP]?.annualCostEur ?: 0.0
        val gasAnnual = byFuel[HeatingFuelType.NATURAL_GAS]?.annualCostEur ?: 0.0
        val districtAnnual = byFuel[HeatingFuelType.DISTRICT_HEATING]?.annualCostEur ?: 0.0
        val directAnnual = byFuel[HeatingFuelType.DIRECT_ELECTRIC]?.annualCostEur ?: 0.0

        return HeatPumpSeasonReport(
            periods = periods,
            totalHdd = totalHdd,
            totalElectricalKwh = totalElec,
            totalThermalKwh = totalThermal,
            seasonalScop = scop,
            thermalKwhPerHdd = thPerHdd,
            electricalKwhPerHdd = elPerHdd,
            fuelComparisons = comparisons,
            heatPumpSavingsVsGasEur = gasAnnual - hpAnnual,
            heatPumpSavingsVsDistrictEur = districtAnnual - hpAnnual,
            heatPumpSavingsVsDirectElecEur = directAnnual - hpAnnual
        )
    }
}
