package com.gridlog.energy.domain

import com.gridlog.energy.data.local.MeterEntity
import com.gridlog.energy.data.local.MeterReadingEntity
import com.gridlog.energy.data.model.MeterType
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

data class SolarArrayConfig(
    val latitudeDeg: Double = 56.9496,   // Riga default
    val longitudeDeg: Double = 24.1052,
    val tiltDeg: Double = 35.0,          // 0° flat .. 90° vertical
    val azimuthDeg: Double = 180.0,      // 180° = South, 90° = East, 270° = West
    val peakKwp: Double = 8.0,
    val systemLossPct: Double = 14.0,
    val albedo: Double = 0.20
)

data class SolarPosition(
    val zenithDeg: Double,
    val elevationDeg: Double,
    val azimuthDeg: Double
)

data class HourlySolarPoint(
    val localHour: Int,
    val elevationDeg: Double,
    val ghiWm2: Double,
    val gtiWm2: Double,
    val acPowerKw: Double
)

data class MonthlySolarYield(
    val month: Int,
    val clearSkyKwh: Double,
    val actualLoggedKwh: Double? = null
)

enum class SolarAnomalyStatus {
    NO_DATA,
    HEALTHY_CLEAR,
    NORMAL_CLOUDY,
    SHADING_OR_CLIPPING,
    SNOW_OR_INVERTER_OUTAGE
}

data class SolarPerformanceReport(
    val clearSkyDailyKwh: Double,
    val clearSkyPeakKw: Double,
    val clearSkyAnnualKwh: Double,
    val monthlyCurve: List<MonthlySolarYield>,
    val hourlyTodayProfile: List<HourlySolarPoint>,
    val actualPeriodKwh: Double,
    val expectedClearSkyPeriodKwh: Double,
    val performanceRatioPct: Double,
    val anomalyStatus: SolarAnomalyStatus,
    val selfConsumedKwh: Double,
    val exportedKwh: Double,
    val selfConsumptionPct: Double,
    val directAvoidedCostEur: Double,
    val netBillingCreditEur: Double,
    val totalSolarValueEur: Double,
    val isMeasuredFromGrossMeter: Boolean = false
)

/**
 * Pure-Kotlin Clear-Sky Solar PV Physics & Self-Consumption Engine:
 * - NOAA / Spencer solar declination, equation of time, zenith & azimuth
 * - Kasten-Young (1989) air mass + Meinel clear-sky DNI/DHI + isotropic GTI transposition
 * - Computes hourly, daily & 12-month clear-sky kWh envelopes for any lat/lon/tilt/azimuth
 * - Compares actual logged PV output vs clear-sky envelope (spotting snow cover, shading, clipping)
 * - Computes Self-Consumption % and Net-Billing Savings (EUR)
 */
object SolarPvEngine {

    private const val SOLAR_CONSTANT_WM2 = 1361.0

    fun computeSolarPosition(
        latitudeDeg: Double,
        longitudeDeg: Double,
        dayOfYear: Int,
        utcHour: Double
    ): SolarPosition {
        val gamma = (2.0 * Math.PI / 365.0) * (dayOfYear - 1 + (utcHour - 12.0) / 24.0)
        val eqTimeMin = 229.18 * (
            0.000075 +
                0.001868 * cos(gamma) -
                0.032077 * sin(gamma) -
                0.014615 * cos(2.0 * gamma) -
                0.040849 * sin(2.0 * gamma)
            )
        val declRad = 0.006918 -
            0.399912 * cos(gamma) +
            0.070257 * sin(gamma) -
            0.006758 * cos(2.0 * gamma) +
            0.000907 * sin(2.0 * gamma) -
            0.002697 * cos(3.0 * gamma) +
            0.001480 * sin(3.0 * gamma)

        val trueSolarTimeMin = ((utcHour * 60.0 + eqTimeMin + 4.0 * longitudeDeg) % 1440.0 + 1440.0) % 1440.0
        val hourAngleDeg = trueSolarTimeMin / 4.0 - 180.0
        val haRad = Math.toRadians(hourAngleDeg)
        val latRad = Math.toRadians(latitudeDeg.coerceIn(-89.9, 89.9))

        val cosZenith = (sin(latRad) * sin(declRad) + cos(latRad) * cos(declRad) * cos(haRad))
            .coerceIn(-1.0, 1.0)
        val zenithRad = acos(cosZenith)
        val zenithDeg = Math.toDegrees(zenithRad)
        val elevationDeg = 90.0 - zenithDeg

        val sinZenith = sin(zenithRad)
        val azimuthDeg = if (sinZenith < 1e-6 || kotlin.math.abs(cos(latRad)) < 1e-6) {
            180.0
        } else {
            val cosAz = ((sin(declRad) - sin(latRad) * cosZenith) / (cos(latRad) * sinZenith))
                .coerceIn(-1.0, 1.0)
            val baseDeg = Math.toDegrees(acos(cosAz))
            if (hourAngleDeg > 0.0) (360.0 - baseDeg) % 360.0 else baseDeg
        }

        return SolarPosition(
            zenithDeg = zenithDeg,
            elevationDeg = elevationDeg,
            azimuthDeg = azimuthDeg
        )
    }

    /**
     * Computes instantaneous clear-sky GHI (W/m²), GTI (W/m²) on tilted surface, and AC power (kW).
     */
    fun computeClearSkyInstant(
        config: SolarArrayConfig,
        dayOfYear: Int,
        utcHour: Double
    ): Triple<Double, Double, Double> {
        val pos = computeSolarPosition(config.latitudeDeg, config.longitudeDeg, dayOfYear, utcHour)
        if (pos.elevationDeg <= 0.5) {
            return Triple(0.0, 0.0, 0.0)
        }

        val zenithRad = Math.toRadians(pos.zenithDeg)
        val cosZenith = cos(zenithRad).coerceAtLeast(0.0)
        val g0 = SOLAR_CONSTANT_WM2 * (1.0 + 0.033 * cos(2.0 * Math.PI * dayOfYear / 365.0))

        // Kasten-Young (1989) air mass
        val airMass = (1.0 / (cosZenith + 0.50572 * (96.07995 - pos.zenithDeg).coerceAtLeast(0.5).pow(-1.6364)))
            .coerceIn(1.0, 38.0)

        // Meinel clear-sky DNI + Rayleigh/aerosol DHI
        val dni = g0 * 0.7.pow(airMass.pow(0.678))
        val dhi = 0.11 * g0 * cosZenith
        val ghi = dni * cosZenith + dhi

        // Isotropic sky + ground-reflected GTI transposition
        val tiltRad = Math.toRadians(config.tiltDeg.coerceIn(0.0, 90.0))
        val azDiffRad = Math.toRadians(pos.azimuthDeg - config.azimuthDeg)
        val cosIncidence = (cosZenith * cos(tiltRad) + sin(zenithRad) * sin(tiltRad) * cos(azDiffRad))
            .coerceAtLeast(0.0)

        val beamTilted = dni * cosIncidence
        val diffuseTilted = dhi * (1.0 + cos(tiltRad)) / 2.0
        val groundReflected = ghi * config.albedo.coerceIn(0.0, 0.9) * (1.0 - cos(tiltRad)) / 2.0
        val gti = max(0.0, beamTilted + diffuseTilted + groundReflected)

        val derate = (1.0 - config.systemLossPct.coerceIn(0.0, 80.0) / 100.0)
        val acPowerKw = (config.peakKwp.coerceAtLeast(0.0) * (gti / 1000.0) * derate)
            .coerceAtMost(config.peakKwp.coerceAtLeast(0.0))

        return Triple(ghi, gti, acPowerKw)
    }

    /**
     * Integrates clear-sky daily AC energy yield (kWh) over 24 UTC hours in 15-minute steps
     * (timezone-independent!).
     */
    fun computeDailyClearSkyKwh(
        config: SolarArrayConfig,
        date: LocalDate
    ): Double {
        val doy = date.dayOfYear
        var energyKwh = 0.0
        for (step in 0 until 96) {
            val utcHour = (step + 0.5) * 0.25
            val (_, _, kw) = computeClearSkyInstant(config, doy, utcHour)
            energyKwh += kw * 0.25
        }
        return energyKwh
    }

    /**
     * Computes 24-hour local-time clear-sky profile for charting.
     */
    fun computeHourlyProfile(
        config: SolarArrayConfig,
        date: LocalDate,
        utcOffsetHours: Double = 2.0
    ): List<HourlySolarPoint> {
        val doy = date.dayOfYear
        return (0..23).map { localH ->
            val utcH = ((localH + 0.5 - utcOffsetHours) % 24.0 + 24.0) % 24.0
            val pos = computeSolarPosition(config.latitudeDeg, config.longitudeDeg, doy, utcH)
            val (ghi, gti, kw) = computeClearSkyInstant(config, doy, utcH)
            HourlySolarPoint(
                localHour = localH,
                elevationDeg = pos.elevationDeg,
                ghiWm2 = ghi,
                gtiWm2 = gti,
                acPowerKw = kw
            )
        }
    }

    /**
     * Computes 12-month clear-sky energy envelope (kWh/month) using the representative mid-month day
     * multiplied by exact month length (standard Duffie-Beckman solar engineering method).
     */
    fun computeMonthlyEnvelope(
        config: SolarArrayConfig,
        year: Int = LocalDate.now().year,
        actualByMonth: Map<Int, Double> = emptyMap()
    ): List<MonthlySolarYield> {
        return (1..12).map { m ->
            val ym = YearMonth.of(year, Month.of(m))
            val repDate = LocalDate.of(year, m, 15)
            val daily = computeDailyClearSkyKwh(config, repDate)
            MonthlySolarYield(
                month = m,
                clearSkyKwh = daily * ym.lengthOfMonth(),
                actualLoggedKwh = actualByMonth[m]
            )
        }
    }

    fun diagnoseAnomaly(
        actualKwh: Double,
        expectedClearSkyKwh: Double,
        month: Int
    ): Pair<Double, SolarAnomalyStatus> {
        if (actualKwh <= 0.0 || expectedClearSkyKwh <= 1e-6) {
            return 0.0 to SolarAnomalyStatus.NO_DATA
        }
        val ratioPct = (actualKwh / expectedClearSkyKwh) * 100.0
        val isWinter = month in listOf(11, 12, 1, 2, 3)
        val status = if (isWinter) {
            when {
                ratioPct < 20.0 -> SolarAnomalyStatus.SNOW_OR_INVERTER_OUTAGE
                ratioPct < 38.0 -> SolarAnomalyStatus.SHADING_OR_CLIPPING
                ratioPct < 75.0 -> SolarAnomalyStatus.NORMAL_CLOUDY
                else -> SolarAnomalyStatus.HEALTHY_CLEAR
            }
        } else {
            when {
                ratioPct < 35.0 -> SolarAnomalyStatus.SNOW_OR_INVERTER_OUTAGE
                ratioPct < 52.0 -> SolarAnomalyStatus.SHADING_OR_CLIPPING
                ratioPct < 80.0 -> SolarAnomalyStatus.NORMAL_CLOUDY
                else -> SolarAnomalyStatus.HEALTHY_CLEAR
            }
        }
        return ratioPct to status
    }

    fun evaluatePerformance(
        config: SolarArrayConfig,
        date: LocalDate = LocalDate.now(),
        utcOffsetHours: Double = 2.0,
        actualByMonth: Map<Int, Double> = emptyMap(),
        totalPvProducedKwh: Double,
        exportedToGridKwh: Double,
        importTariffEurPerKwh: Double,
        exportFeedInEurPerKwh: Double,
        isMeasuredFromGrossMeter: Boolean = false
    ): SolarPerformanceReport {
        val hourly = computeHourlyProfile(config, date, utcOffsetHours)
        val dailyClearSky = computeDailyClearSkyKwh(config, date)
        val peakKw = hourly.maxOfOrNull { it.acPowerKw } ?: 0.0
        val monthly = computeMonthlyEnvelope(config, date.year, actualByMonth)
        val annualClearSky = monthly.sumOf { it.clearSkyKwh }

        val loggedMonths = monthly.filter { (it.actualLoggedKwh ?: 0.0) > 0.0 }
        val actualPeriod = loggedMonths.sumOf { it.actualLoggedKwh ?: 0.0 }
        val expectedPeriod = loggedMonths.sumOf { it.clearSkyKwh }
        val (ratioPct, status) = diagnoseAnomaly(actualPeriod, expectedPeriod, date.monthValue)

        val safeProduced = totalPvProducedKwh.coerceAtLeast(0.0)
        val safeExported = exportedToGridKwh.coerceIn(0.0, safeProduced)
        val selfConsumed = (safeProduced - safeExported).coerceAtLeast(0.0)
        val selfConsPct = if (safeProduced > 1e-6) (selfConsumed / safeProduced) * 100.0 else 0.0

        val avoidedEur = selfConsumed * importTariffEurPerKwh.coerceAtLeast(0.0)
        val exportCreditEur = safeExported * exportFeedInEurPerKwh.coerceAtLeast(0.0)

        return SolarPerformanceReport(
            clearSkyDailyKwh = dailyClearSky,
            clearSkyPeakKw = peakKw,
            clearSkyAnnualKwh = annualClearSky,
            monthlyCurve = monthly,
            hourlyTodayProfile = hourly,
            actualPeriodKwh = actualPeriod,
            expectedClearSkyPeriodKwh = expectedPeriod,
            performanceRatioPct = ratioPct,
            anomalyStatus = status,
            selfConsumedKwh = selfConsumed,
            exportedKwh = safeExported,
            selfConsumptionPct = selfConsPct,
            directAvoidedCostEur = avoidedEur,
            netBillingCreditEur = exportCreditEur,
            totalSolarValueEur = avoidedEur + exportCreditEur,
            isMeasuredFromGrossMeter = isMeasuredFromGrossMeter
        )
    }

    /**
     * Builds a unified [SolarPerformanceReport] from user meters and readings:
     * - If a gross [MeterType.SOLAR_PV_GENERATION] meter has logged deltas, computes exact measured
     *   self-consumption % (`(gross - export) / gross`).
     * - Otherwise estimates gross PV from [MeterType.SOLAR_PV_EXPORT] using configurable [estimatedSelfConsumptionPct].
     * - Scopes monthly actuals to the latest 12 year-months so multi-year logs never double-count a calendar month.
     */
    fun buildReportFromMeters(
        config: SolarArrayConfig,
        meters: List<MeterEntity>,
        readings: List<MeterReadingEntity>,
        importTariffEurPerKwh: Double,
        exportFeedInEurPerKwh: Double,
        estimatedSelfConsumptionPct: Double = 38.0,
        date: LocalDate = LocalDate.now(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): SolarPerformanceReport {
        val exportMeters = meters.filter { it.type == MeterType.SOLAR_PV_EXPORT }
        val grossMeters = meters.filter { it.type == MeterType.SOLAR_PV_GENERATION }

        val exportByYm = mutableMapOf<String, Double>()
        for (m in exportMeters) {
            for (d in UtilityMeterEngine.computeConsumptionDeltas(m, readings)) {
                val ym = d.currentReading.dateIso.takeIf { it.length >= 7 }?.substring(0, 7) ?: continue
                exportByYm[ym] = (exportByYm[ym] ?: 0.0) + d.consumptionUnits
            }
        }

        val grossByYm = mutableMapOf<String, Double>()
        for (m in grossMeters) {
            for (d in UtilityMeterEngine.computeConsumptionDeltas(m, readings)) {
                val ym = d.currentReading.dateIso.takeIf { it.length >= 7 }?.substring(0, 7) ?: continue
                grossByYm[ym] = (grossByYm[ym] ?: 0.0) + d.consumptionUnits
            }
        }

        val recentYms = (exportByYm.keys + grossByYm.keys).sorted().takeLast(12).toSet()
        val hasMeasuredGross = grossByYm.values.sum() > 1e-6
        val exportFraction = (1.0 - estimatedSelfConsumptionPct.coerceIn(0.0, 95.0) / 100.0).coerceAtLeast(0.05)

        val actualByMonth = mutableMapOf<Int, Double>()
        var periodExport = 0.0
        var periodProduced = 0.0

        for (ym in recentYms) {
            val exp = exportByYm[ym] ?: 0.0
            val prod = if (hasMeasuredGross) {
                max(grossByYm[ym] ?: 0.0, exp)
            } else if (exp > 0.0) {
                exp / exportFraction
            } else {
                0.0
            }
            periodExport += exp
            periodProduced += prod
            val monthInt = ym.drop(5).take(2).toIntOrNull()
            if (monthInt != null && monthInt in 1..12 && prod > 0.0) {
                actualByMonth[monthInt] = prod
            }
        }

        val utcOffsetHours = zoneId.rules.getOffset(Instant.now()).totalSeconds / 3600.0
        return evaluatePerformance(
            config = config,
            date = date,
            utcOffsetHours = utcOffsetHours,
            actualByMonth = actualByMonth,
            totalPvProducedKwh = periodProduced,
            exportedToGridKwh = periodExport,
            importTariffEurPerKwh = importTariffEurPerKwh,
            exportFeedInEurPerKwh = exportFeedInEurPerKwh,
            isMeasuredFromGrossMeter = hasMeasuredGross
        )
    }
}
