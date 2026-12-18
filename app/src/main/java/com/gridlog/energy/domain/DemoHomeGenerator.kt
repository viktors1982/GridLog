package com.gridlog.energy.domain

import com.gridlog.energy.data.local.HeatingLogEntity
import com.gridlog.energy.data.local.MeterEntity
import com.gridlog.energy.data.local.MeterReadingEntity
import com.gridlog.energy.data.local.SpotPriceSlotEntity
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.MeterType
import com.gridlog.energy.data.model.ReadingSource
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

data class DemoBalticHomeDataset(
    val meters: List<MeterEntity>,
    val readingsByMeterIndex: Map<Int, List<MeterReadingEntity>>,
    val spotSlots: List<SpotPriceSlotEntity>,
    val heatingLogs: List<HeatingLogEntity>
)

/**
 * Generates a realistic 1-tap 6-Month Baltic Home (Riga, Āgenskalns) Demo Dataset:
 * - Main Electricity Import (5-digit dial, includes 1 physical meter replacement continuity event!)
 * - 8 kWp Solar PV Export meter (seasonal Baltic yield curve)
 * - Air-to-Water Heat Pump Thermal output meter
 * - Cold Water meter (includes a subtle recent sustained baseline drift to showcase Silent Leak Detector!)
 * - 192 slots (2 days × 96 × 15-min MTU) LV spot-price duck-curve with negative midday solar trough
 * - 6 monthly HDD & Heat-Pump SCOP logs across Latvian winter-to-spring temperatures
 */
object DemoHomeGenerator {

    fun generate(
        today: LocalDate = LocalDate.now(),
        zone: BiddingZone = BiddingZone.LV,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DemoBalticHomeDataset {
        val nowMs = today.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val property = "Riga Home (Āgenskalns)"

        val meters = listOf(
            MeterEntity(
                propertyName = property,
                name = "Main Grid Import",
                serialNumber = "ST-LV-2025-8841",
                type = MeterType.ELECTRICITY_IMPORT,
                unit = "kWh",
                dialDigits = 5,
                unitPriceEur = 0.175,
                fixedMonthlyEur = 5.50,
                createdAtMs = nowMs - 190L * 86_400_000L
            ),
            MeterEntity(
                propertyName = property,
                name = "Roof 8 kWp Solar PV Export",
                serialNumber = "FRONIUS-LV-8002",
                type = MeterType.SOLAR_PV_EXPORT,
                unit = "kWh",
                dialDigits = 0,
                unitPriceEur = 0.068,
                fixedMonthlyEur = 0.0,
                createdAtMs = nowMs - 190L * 86_400_000L
            ),
            MeterEntity(
                propertyName = property,
                name = "Heat Pump Thermal Output",
                serialNumber = "NIBE-F2120-419",
                type = MeterType.HEAT_PUMP_THERMAL,
                unit = "kWh",
                dialDigits = 0,
                unitPriceEur = 0.0,
                fixedMonthlyEur = 0.0,
                createdAtMs = nowMs - 190L * 86_400_000L
            ),
            MeterEntity(
                propertyName = property,
                name = "Cold Water Main",
                serialNumber = "RU-DN20-55921",
                type = MeterType.COLD_WATER,
                unit = "m³",
                dialDigits = 5,
                unitPriceEur = 2.65,
                fixedMonthlyEur = 1.80,
                createdAtMs = nowMs - 190L * 86_400_000L
            )
        )

        fun dateAgo(days: Long): Pair<String, Long> {
            val d = today.minusDays(days)
            val ms = d.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
            return d.toString() to ms
        }

        // Meter 0: Main Grid Import — 7 readings across 6 months WITH 1 physical meter replacement at -60d!
        val elecDates = listOf(180L, 150L, 120L, 90L, 60L, 30L, 0L)
        val elecReadings = listOf(
            // Initial baseline
            dateAgo(elecDates[0]).let { (d, ms) ->
                MeterReadingEntity(meterId = 0, timestampMs = ms, dateIso = d, readingValue = 46840.0, notes = "Baseline reading", source = ReadingSource.DEMO)
            },
            dateAgo(elecDates[1]).let { (d, ms) ->
                MeterReadingEntity(meterId = 0, timestampMs = ms, dateIso = d, readingValue = 47480.0, notes = "Winter peak", source = ReadingSource.DEMO)
            },
            dateAgo(elecDates[2]).let { (d, ms) ->
                MeterReadingEntity(meterId = 0, timestampMs = ms, dateIso = d, readingValue = 48190.0, notes = "Cold snap + heat pump", source = ReadingSource.DEMO)
            },
            dateAgo(elecDates[3]).let { (d, ms) ->
                MeterReadingEntity(meterId = 0, timestampMs = ms, dateIso = d, readingValue = 48720.0, notes = "Pre-swap audit", source = ReadingSource.DEMO)
            },
            // Physical Sadales tīkls smart-meter replacement: old meter removed at 49185.0, new meter starts at 12.4
            dateAgo(elecDates[4]).let { (d, ms) ->
                MeterReadingEntity(
                    meterId = 0,
                    timestampMs = ms,
                    dateIso = d,
                    readingValue = 12.4,
                    isMeterSwap = true,
                    oldMeterFinalReading = 49185.0,
                    newMeterSerial = "ST-LV-2025-8841",
                    notes = "Sadales tīkls smart meter swap (old final 49185.0 -> new 12.4)",
                    source = ReadingSource.DEMO
                )
            },
            dateAgo(elecDates[5]).let { (d, ms) ->
                MeterReadingEntity(meterId = 0, timestampMs = ms, dateIso = d, readingValue = 402.4, notes = "Spring solar offset", source = ReadingSource.DEMO)
            },
            dateAgo(elecDates[6]).let { (d, ms) ->
                MeterReadingEntity(meterId = 0, timestampMs = ms, dateIso = d, readingValue = 718.0, notes = "Latest monthly audit", source = ReadingSource.DEMO)
            }
        )

        // Meter 1: Solar PV 8 kWp Export — dynamically scaled to Riga clear-sky physics for each actual month
        val rigaConfig = SolarArrayConfig()
        val clearSkyByMonth = SolarPvEngine.computeMonthlyEnvelope(rigaConfig, today.year)
            .associate { it.month to it.clearSkyKwh }
        val cloudFactors = listOf(0.58, 0.63, 0.66, 0.61, 0.68, 0.64)
        var cumulativeSolarExport = 12400.0
        val solarReadings = elecDates.mapIndexed { idx, daysAgo ->
            val (d, ms) = dateAgo(daysAgo)
            if (idx > 0) {
                val month = today.minusDays(daysAgo).monthValue
                val clearSkyMo = clearSkyByMonth[month] ?: 400.0
                val monthlyExport = (clearSkyMo * cloudFactors[(idx - 1) % cloudFactors.size] * 0.62)
                    .coerceAtLeast(25.0)
                cumulativeSolarExport += kotlin.math.round(monthlyExport * 10.0) / 10.0
            }
            MeterReadingEntity(
                meterId = 0,
                timestampMs = ms,
                dateIso = d,
                readingValue = cumulativeSolarExport,
                notes = if (idx == 0) "Inverter export counter" else "Monthly net-billing export",
                source = ReadingSource.DEMO
            )
        }

        // Meter 2: Heat Pump Thermal Output
        val thermalValues = listOf(18200.0, 20380.0, 22890.0, 24910.0, 26520.0, 27680.0, 28340.0)
        val thermalReadings = elecDates.zip(thermalValues).map { (daysAgo, v) ->
            val (d, ms) = dateAgo(daysAgo)
            MeterReadingEntity(
                meterId = 0,
                timestampMs = ms,
                dateIso = d,
                readingValue = v,
                notes = "NIBE thermal energy meter",
                source = ReadingSource.DEMO
            )
        }

        // Meter 3: Cold Water — baseline ~0.35 m³/day, then sustained toilet cistern leak (~0.62 m³/day) in last 2 intervals!
        val waterDates = listOf(180L, 150L, 120L, 90L, 60L, 30L, 0L)
        val waterValues = listOf(412.0, 422.5, 433.2, 443.4, 454.1, 472.7, 491.8)
        val waterReadings = waterDates.zip(waterValues).mapIndexed { idx, (daysAgo, v) ->
            val (d, ms) = dateAgo(daysAgo)
            MeterReadingEntity(
                meterId = 0,
                timestampMs = ms,
                dateIso = d,
                readingValue = v,
                notes = if (idx >= 5) "Elevated baseline flow" else "Normal household usage",
                source = ReadingSource.DEMO
            )
        }

        val spotSlots = SpotTariffEngine.generateBalticSimulatedCurve(
            zone = zone,
            startDate = today,
            days = 2,
            zoneId = zoneId
        )

        val heatingLogs = listOf(
            HeatingLogEntity(
                dateIso = today.minusDays(150).toString(),
                periodDays = 30,
                outdoorMeanTempC = -2.4,
                electricalKwh = 695.0,
                thermalKwh = 2180.0,
                notes = "Early winter frost"
            ),
            HeatingLogEntity(
                dateIso = today.minusDays(120).toString(),
                periodDays = 30,
                outdoorMeanTempC = -8.5,
                electricalKwh = 945.0,
                thermalKwh = 2510.0,
                notes = "Baltic deep freeze (-8.5°C avg)"
            ),
            HeatingLogEntity(
                dateIso = today.minusDays(90).toString(),
                periodDays = 30,
                outdoorMeanTempC = -3.8,
                electricalKwh = 665.0,
                thermalKwh = 2020.0,
                notes = "Mid-winter steady heating"
            ),
            HeatingLogEntity(
                dateIso = today.minusDays(60).toString(),
                periodDays = 30,
                outdoorMeanTempC = 1.6,
                electricalKwh = 445.0,
                thermalKwh = 1610.0,
                notes = "Early thaw"
            ),
            HeatingLogEntity(
                dateIso = today.minusDays(30).toString(),
                periodDays = 30,
                outdoorMeanTempC = 6.2,
                electricalKwh = 282.0,
                thermalKwh = 1160.0,
                notes = "Spring mild nights"
            ),
            HeatingLogEntity(
                dateIso = today.toString(),
                periodDays = 30,
                outdoorMeanTempC = 10.4,
                electricalKwh = 148.0,
                thermalKwh = 660.0,
                notes = "DHW + cool evenings"
            )
        )

        return DemoBalticHomeDataset(
            meters = meters,
            readingsByMeterIndex = mapOf(
                0 to elecReadings,
                1 to solarReadings,
                2 to thermalReadings,
                3 to waterReadings
            ),
            spotSlots = spotSlots,
            heatingLogs = heatingLogs
        )
    }
}
