package com.gridlog.energy.domain

import com.gridlog.energy.data.local.MeterEntity
import com.gridlog.energy.data.local.MeterReadingEntity
import com.gridlog.energy.data.model.MeterType
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.YearMonth
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow

data class ReadingDelta(
    val meterId: Long,
    val previousReading: MeterReadingEntity,
    val currentReading: MeterReadingEntity,
    val consumptionUnits: Double,
    val elapsedDays: Double,
    val dailyRate: Double,
    val variableCostEur: Double,
    val isRollover: Boolean = false,
    val isMeterSwap: Boolean = false,
    val isAnomalyDecrease: Boolean = false
)

data class FatFingerCheckResult(
    val isWarning: Boolean,
    val isDecreaseAnomaly: Boolean,
    val candidateDelta: Double,
    val candidateDailyRate: Double,
    val rollingDailyAvg: Double,
    val spikeRatio: Double
)

enum class AlertSeverity { INFO, WARNING, CRITICAL }

data class LeakDriftAlert(
    val meterId: Long,
    val meterName: String,
    val meterType: MeterType,
    val unit: String,
    val baselineMedianDaily: Double,
    val recentAvgDaily: Double,
    val excessPct: Double,
    val estimatedMonthlyWasteUnits: Double,
    val estimatedMonthlyWasteEur: Double,
    val severity: AlertSeverity
)

data class MeterSummary(
    val meter: MeterEntity,
    val latestReading: MeterReadingEntity?,
    val readingCount: Int,
    val lifetimeConsumption: Double,
    val currentMonthConsumption: Double,
    val currentMonthCostEur: Double,
    val rollingDailyAvg: Double,
    val rolloverCount: Int,
    val swapCount: Int,
    val photoProofCount: Int,
    val deltas: List<ReadingDelta>
)

data class MonthlyUtilityTotals(
    val yearMonth: String,
    val electricityImportKwh: Double,
    val solarExportKwh: Double,
    val waterM3: Double,
    val gasM3: Double,
    val thermalKwh: Double,
    val variableCostEur: Double,
    val fixedFeesEur: Double,
    val netTotalCostEur: Double
)

data class DisputeChainRow(
    val index: Int,
    val dateIso: String,
    val timestampMs: Long,
    val readingValue: Double,
    val isMeterSwap: Boolean,
    val oldMeterFinalReading: Double?,
    val isRollover: Boolean,
    val deltaUnits: Double,
    val hasPhotoProof: Boolean,
    val photoUri: String,
    val notes: String,
    val prevHash: String,
    val rowSha256: String
)

data class BillingDisputeReport(
    val meter: MeterEntity,
    val generatedDateIso: String,
    val totalConsumptionUnits: Double,
    val estimatedVariableCostEur: Double,
    val rows: List<DisputeChainRow>,
    val rootSha256: String,
    val markdownContent: String,
    val csvContent: String
)

/**
 * Pure-Kotlin Multi-Utility Meter Ledger Engine:
 * - Exact dial rollover continuity (e.g. 5-digit 99999 -> 00042 = 43 units)
 * - Physical meter replacement continuity (old final + new initial -> zero negative spikes)
 * - Fat-finger jump guard (> 3x rolling daily average confirmation)
 * - Silent water leak & electrical standby spike detector (sustained drift above rolling median)
 * - SHA-256 hash-chained billing dispute audit report (Markdown + CSV + tamper verifier)
 */
object UtilityMeterEngine {

    const val GENESIS_HASH = "GRIDLOG-GENESIS-V1"
    const val DEFAULT_FAT_FINGER_MULTIPLIER = 3.0
    const val DEFAULT_GAS_CALORIFIC_KWH_PER_M3 = 10.55
    private const val MS_PER_DAY = 86_400_000.0

    /** Converts Natural Gas volume (m³) to thermal energy (kWh) using Baltic calorific factor (default 10.55 kWh/m³). */
    fun gasM3ToKwh(volumeM3: Double, calorificKwhPerM3: Double = DEFAULT_GAS_CALORIFIC_KWH_PER_M3): Double =
        volumeM3.coerceAtLeast(0.0) * calorificKwhPerM3.coerceAtLeast(1.0)

    /**
     * Computes single-step consumption between [prev] and [curr] on [meter],
     * accurately handling physical meter replacement and odometer dial rollover.
     */
    fun computeStepDelta(
        meter: MeterEntity,
        prev: MeterReadingEntity,
        curr: MeterReadingEntity
    ): ReadingDelta {
        val elapsedDays = max((curr.timestampMs - prev.timestampMs) / MS_PER_DAY, 1.0 / 24.0)
        val modulus = if (meter.dialDigits in 1..12) 10.0.pow(meter.dialDigits) else 0.0

        var isRollover = false
        var isSwap = false
        var isAnomalyDecrease = false
        val delta: Double

        if (curr.isMeterSwap) {
            isSwap = true
            val oldFinal = curr.oldMeterFinalReading
            delta = when {
                oldFinal == null -> 0.0
                oldFinal >= prev.readingValue -> oldFinal - prev.readingValue
                modulus > 0.0 && prev.readingValue < modulus && oldFinal >= 0.0 && oldFinal < modulus -> {
                    isRollover = true
                    (modulus - prev.readingValue) + oldFinal
                }
                else -> {
                    isAnomalyDecrease = true
                    0.0
                }
            }
        } else {
            delta = when {
                curr.readingValue >= prev.readingValue -> curr.readingValue - prev.readingValue
                modulus > 0.0 && prev.readingValue < modulus && curr.readingValue >= 0.0 && curr.readingValue < modulus -> {
                    isRollover = true
                    (modulus - prev.readingValue) + curr.readingValue
                }
                else -> {
                    isAnomalyDecrease = true
                    0.0
                }
            }
        }

        val safeDelta = delta.coerceAtLeast(0.0)
        val signedCost = if (meter.type.isExportCredit) {
            -(safeDelta * meter.unitPriceEur)
        } else {
            safeDelta * meter.unitPriceEur
        }

        return ReadingDelta(
            meterId = meter.id,
            previousReading = prev,
            currentReading = curr,
            consumptionUnits = safeDelta,
            elapsedDays = elapsedDays,
            dailyRate = safeDelta / elapsedDays,
            variableCostEur = signedCost,
            isRollover = isRollover,
            isMeterSwap = isSwap,
            isAnomalyDecrease = isAnomalyDecrease
        )
    }

    fun computeConsumptionDeltas(
        meter: MeterEntity,
        readings: List<MeterReadingEntity>
    ): List<ReadingDelta> {
        val sorted = readings
            .filter { it.meterId == meter.id }
            .sortedWith(compareBy<MeterReadingEntity> { it.timestampMs }.thenBy { it.id })
        if (sorted.size < 2) return emptyList()

        val result = ArrayList<ReadingDelta>(sorted.size - 1)
        for (i in 1 until sorted.size) {
            result.add(computeStepDelta(meter, sorted[i - 1], sorted[i]))
        }
        return result
    }

    fun buildMeterSummary(
        meter: MeterEntity,
        allReadings: List<MeterReadingEntity>,
        currentYearMonth: String = YearMonth.now().toString()
    ): MeterSummary {
        val sorted = allReadings
            .filter { it.meterId == meter.id }
            .sortedWith(compareBy<MeterReadingEntity> { it.timestampMs }.thenBy { it.id })
        val deltas = computeConsumptionDeltas(meter, sorted)

        val lifetime = deltas.sumOf { it.consumptionUnits }
        val monthDeltas = deltas.filter { it.currentReading.dateIso.startsWith(currentYearMonth) }
        val monthUnits = monthDeltas.sumOf { it.consumptionUnits }
        val monthVariableCost = monthDeltas.sumOf { it.variableCostEur }
        val monthFixed = if (meter.isActive) meter.fixedMonthlyEur else 0.0

        val recentValidRates = deltas.filter { !it.isAnomalyDecrease }.takeLast(6).map { it.dailyRate }
        val rollingDaily = if (recentValidRates.isEmpty()) 0.0 else recentValidRates.average()

        return MeterSummary(
            meter = meter,
            latestReading = sorted.lastOrNull(),
            readingCount = sorted.size,
            lifetimeConsumption = lifetime,
            currentMonthConsumption = monthUnits,
            currentMonthCostEur = monthVariableCost + monthFixed,
            rollingDailyAvg = rollingDaily,
            rolloverCount = deltas.count { it.isRollover },
            swapCount = deltas.count { it.isMeterSwap },
            photoProofCount = sorted.count { it.photoUri.isNotBlank() },
            deltas = deltas
        )
    }

    /**
     * Fat-Finger Jump Guard:
     * Flags a candidate reading when its implied daily consumption exceeds [multiplier] * rolling daily average
     * (default 3.0x), or when a non-wrapping meter decreases without being marked as a swap.
     */
    fun checkFatFingerJump(
        meter: MeterEntity,
        existingReadings: List<MeterReadingEntity>,
        candidate: MeterReadingEntity,
        multiplier: Double = DEFAULT_FAT_FINGER_MULTIPLIER
    ): FatFingerCheckResult {
        if (candidate.readingValue < 0.0) {
            return FatFingerCheckResult(
                isWarning = true,
                isDecreaseAnomaly = true,
                candidateDelta = 0.0,
                candidateDailyRate = 0.0,
                rollingDailyAvg = 0.0,
                spikeRatio = 0.0
            )
        }
        val sorted = existingReadings
            .filter { it.meterId == meter.id }
            .sortedWith(compareBy<MeterReadingEntity> { it.timestampMs }.thenBy { it.id })
        val prev = sorted.lastOrNull { it.timestampMs <= candidate.timestampMs }
        val next = sorted.firstOrNull { it.timestampMs > candidate.timestampMs }
        if (prev == null) {
            if (next != null) {
                val nextStep = computeStepDelta(meter, candidate, next)
                if (nextStep.isAnomalyDecrease) {
                    return FatFingerCheckResult(
                        isWarning = true,
                        isDecreaseAnomaly = true,
                        candidateDelta = nextStep.consumptionUnits,
                        candidateDailyRate = nextStep.dailyRate,
                        rollingDailyAvg = 0.0,
                        spikeRatio = 0.0
                    )
                }
            }
            return FatFingerCheckResult(
                isWarning = false,
                isDecreaseAnomaly = false,
                candidateDelta = 0.0,
                candidateDailyRate = 0.0,
                rollingDailyAvg = 0.0,
                spikeRatio = 0.0
            )
        }

        val historicalDeltas = computeConsumptionDeltas(meter, sorted)
            .filter { !it.isAnomalyDecrease && it.dailyRate > 0.0 }
            .takeLast(6)
        val rollingAvg = if (historicalDeltas.isEmpty()) 0.0 else historicalDeltas.map { it.dailyRate }.average()

        val step = computeStepDelta(meter, prev, candidate)
        val nextStep = next?.let { computeStepDelta(meter, candidate, it) }
        val modulus = if (meter.dialDigits in 1..12) 10.0.pow(meter.dialDigits) else 0.0
        val suspiciousRollover = step.isRollover && modulus > 0.0 && step.consumptionUnits > modulus * 0.25
        val ratio = if (rollingAvg > 1e-9) step.dailyRate / rollingAvg else 0.0
        val jumpDetected = (rollingAvg > 1e-9 && ratio > multiplier) || suspiciousRollover
        val decreaseAnomaly = step.isAnomalyDecrease || (nextStep?.isAnomalyDecrease == true)

        return FatFingerCheckResult(
            isWarning = jumpDetected || decreaseAnomaly,
            isDecreaseAnomaly = decreaseAnomaly,
            candidateDelta = step.consumptionUnits,
            candidateDailyRate = step.dailyRate,
            rollingDailyAvg = rollingAvg,
            spikeRatio = ratio
        )
    }

    /**
     * Silent Leak / Standby Spike Detector:
     * Flags sustained baseline water or electrical/gas drift when the latest [sustainedIntervals]
     * consecutive intervals ALL exceed the historical rolling median by more than the utility threshold.
     */
    fun detectSilentLeakOrStandbyDrift(
        meter: MeterEntity,
        readings: List<MeterReadingEntity>,
        sustainedIntervals: Int = 2
    ): LeakDriftAlert? {
        if (meter.type.isExportCredit || meter.type == MeterType.SOLAR_PV_GENERATION) return null
        val deltas = computeConsumptionDeltas(meter, readings)
            .filter { !it.isAnomalyDecrease && it.elapsedDays >= 0.5 }
        val minRequired = sustainedIntervals + 2
        if (deltas.size < minRequired) return null

        val baselineRates = deltas.dropLast(sustainedIntervals).map { it.dailyRate }
        val recentRates = deltas.takeLast(sustainedIntervals).map { it.dailyRate }

        val medianDaily = median(baselineRates)
        if (medianDaily <= 1e-6) return null

        val thresholdFactor = if (meter.type.isWater) 1.35 else 1.40
        val minAbsExcessPerDay = if (meter.type.isWater) 0.05 else 1.0

        val allRecentElevated = recentRates.all { it >= medianDaily * thresholdFactor }
        val recentAvg = recentRates.average()
        val dailyExcess = recentAvg - medianDaily

        if (!allRecentElevated || dailyExcess < minAbsExcessPerDay) return null

        val excessPct = ((recentAvg - medianDaily) / medianDaily) * 100.0
        val monthlyWasteUnits = dailyExcess * 30.0
        val monthlyWasteEur = monthlyWasteUnits * meter.unitPriceEur
        val severity = when {
            excessPct >= 75.0 || (meter.type.isWater && excessPct >= 50.0) -> AlertSeverity.CRITICAL
            else -> AlertSeverity.WARNING
        }

        return LeakDriftAlert(
            meterId = meter.id,
            meterName = meter.name,
            meterType = meter.type,
            unit = meter.unit,
            baselineMedianDaily = medianDaily,
            recentAvgDaily = recentAvg,
            excessPct = excessPct,
            estimatedMonthlyWasteUnits = monthlyWasteUnits,
            estimatedMonthlyWasteEur = monthlyWasteEur,
            severity = severity
        )
    }

    fun computeMonthlySummaries(
        meters: List<MeterEntity>,
        readings: List<MeterReadingEntity>,
        maxMonths: Int = 6
    ): List<MonthlyUtilityTotals> {
        if (meters.isEmpty()) return emptyList()
        val meterById = meters.associateBy { it.id }
        val allDeltas = meters.flatMap { m -> computeConsumptionDeltas(m, readings) }
        val months = allDeltas
            .mapNotNull { d -> d.currentReading.dateIso.takeIf { it.length >= 7 }?.substring(0, 7) }
            .distinct()
            .sorted()
            .takeLast(maxMonths)

        val earliestMonthByMeterId = meters.associate { m ->
            val firstYm = readings
                .asSequence()
                .filter { it.meterId == m.id && it.dateIso.length >= 7 }
                .map { it.dateIso.substring(0, 7) }
                .minOrNull()
            m.id to firstYm
        }

        return months.map { ym ->
            val monthDeltas = allDeltas.filter { it.currentReading.dateIso.startsWith(ym) }
            val metersWithDeltaInMonth = monthDeltas.map { it.meterId }.toSet()
            var elecImport = 0.0
            var solarExport = 0.0
            var water = 0.0
            var gas = 0.0
            var thermal = 0.0
            var variableCost = 0.0

            for (d in monthDeltas) {
                val m = meterById[d.meterId] ?: continue
                when (m.type) {
                    MeterType.ELECTRICITY_IMPORT,
                    MeterType.ELECTRICITY_DUAL_DAY,
                    MeterType.ELECTRICITY_DUAL_NIGHT -> elecImport += d.consumptionUnits
                    MeterType.SOLAR_PV_EXPORT -> solarExport += d.consumptionUnits
                    MeterType.SOLAR_PV_GENERATION -> Unit
                    MeterType.COLD_WATER, MeterType.HOT_WATER -> water += d.consumptionUnits
                    MeterType.NATURAL_GAS -> gas += d.consumptionUnits
                    MeterType.HEAT_PUMP_THERMAL -> thermal += d.consumptionUnits
                }
                if (m.type != MeterType.SOLAR_PV_GENERATION) {
                    variableCost += d.variableCostEur
                }
            }

            val monthFixed = meters
                .filter { m ->
                    m.isActive && m.fixedMonthlyEur > 0.0 && (
                        m.id in metersWithDeltaInMonth ||
                            (earliestMonthByMeterId[m.id]?.let { it <= ym } == true)
                        )
                }
                .sumOf { it.fixedMonthlyEur }

            MonthlyUtilityTotals(
                yearMonth = ym,
                electricityImportKwh = elecImport,
                solarExportKwh = solarExport,
                waterM3 = water,
                gasM3 = gas,
                thermalKwh = thermal,
                variableCostEur = variableCost,
                fixedFeesEur = monthFixed,
                netTotalCostEur = variableCost + monthFixed
            )
        }
    }

    /**
     * Generates a tamper-evident SHA-256 hash-chained Billing Dispute Report (Markdown + CSV).
     */
    fun buildDisputeReport(
        meter: MeterEntity,
        readings: List<MeterReadingEntity>,
        generatedDateIso: String
    ): BillingDisputeReport {
        val sorted = readings
            .filter { it.meterId == meter.id }
            .sortedWith(compareBy<MeterReadingEntity> { it.timestampMs }.thenBy { it.id })
        val deltasByCurrId = computeConsumptionDeltas(meter, sorted)
            .associateBy { it.currentReading.id to it.currentReading.timestampMs }

        val chainRows = mutableListOf<DisputeChainRow>()
        var prevHash = GENESIS_HASH
        var totalConsumption = 0.0
        var totalVarCost = 0.0

        sorted.forEachIndexed { idx, r ->
            val delta = deltasByCurrId[r.id to r.timestampMs]
            val deltaUnits = delta?.consumptionUnits ?: 0.0
            val isRollover = delta?.isRollover ?: false
            totalConsumption += deltaUnits
            totalVarCost += delta?.variableCostEur ?: 0.0

            val hash = computeDisputeRowHash(
                prevHash = prevHash,
                meterSerial = meter.serialNumber,
                dateIso = r.dateIso,
                timestampMs = r.timestampMs,
                readingValue = r.readingValue,
                isMeterSwap = r.isMeterSwap,
                oldMeterFinalReading = r.oldMeterFinalReading,
                isRollover = isRollover,
                deltaUnits = deltaUnits,
                photoUri = r.photoUri,
                notes = r.notes
            )
            chainRows.add(
                DisputeChainRow(
                    index = idx + 1,
                    dateIso = r.dateIso,
                    timestampMs = r.timestampMs,
                    readingValue = r.readingValue,
                    isMeterSwap = r.isMeterSwap,
                    oldMeterFinalReading = r.oldMeterFinalReading,
                    isRollover = isRollover,
                    deltaUnits = deltaUnits,
                    hasPhotoProof = r.photoUri.isNotBlank(),
                    photoUri = r.photoUri,
                    notes = r.notes,
                    prevHash = prevHash,
                    rowSha256 = hash
                )
            )
            prevHash = hash
        }

        val rootSha256 = sha256Hex("ROOT|${meter.serialNumber}|${chainRows.size}|$prevHash")

        val md = buildString {
            appendLine("# GridLog Billing Dispute & Meter Audit Report")
            appendLine()
            appendLine("- **Generated:** $generatedDateIso")
            appendLine("- **Property:** ${meter.propertyName}")
            appendLine("- **Meter:** ${meter.name} (`${meter.type.name}`)")
            appendLine("- **Serial Number:** ${meter.serialNumber.ifBlank { "N/A" }}")
            appendLine("- **Dial Digits:** ${if (meter.dialDigits > 0) "${meter.dialDigits} digits (wrapping)" else "Digital (non-wrapping)"}")
            appendLine("- **Unit Tariff:** ${String.format(Locale.US, "%.4f", meter.unitPriceEur)} EUR/${meter.unit}")
            appendLine("- **Total Verified Consumption:** ${String.format(Locale.US, "%.3f", totalConsumption)} ${meter.unit}")
            appendLine("- **Estimated Variable Cost:** ${String.format(Locale.US, "%.2f", totalVarCost)} EUR")
            appendLine("- **Chain Verification Root SHA-256:** `$rootSha256`")
            appendLine()
            appendLine("| # | Date | Reading (${meter.unit}) | Delta (${meter.unit}) | Flags | Photo Proof | Row SHA-256 (16) |")
            appendLine("|---|------|---------|-------|-------|-------------|------------------|")
            for (row in chainRows) {
                val flags = buildList {
                    if (row.isMeterSwap) add("SWAP(old=${row.oldMeterFinalReading?.let { String.format(Locale.US, "%.2f", it) } ?: "-"})")
                    if (row.isRollover) add("ROLLOVER")
                }.joinToString(",").ifBlank { "OK" }
                val photo = if (row.hasPhotoProof) "YES" else "NO"
                appendLine(
                    "| ${row.index} | ${row.dateIso} | ${String.format(Locale.US, "%.3f", row.readingValue)} | " +
                        "${String.format(Locale.US, "%.3f", row.deltaUnits)} | $flags | $photo | `${row.rowSha256.take(16)}` |"
                )
            }
        }

        val csv = buildString {
            appendLine("Index;Date;TimestampMs;MeterSerial;ReadingValue;Unit;DeltaUnits;IsSwap;OldFinalReading;IsRollover;PhotoProof;Notes;PrevSha256;RowSha256")
            for (row in chainRows) {
                append(row.index).append(';')
                append(csvSafe(row.dateIso)).append(';')
                append(row.timestampMs).append(';')
                append(csvSafe(meter.serialNumber)).append(';')
                append(String.format(Locale.US, "%.3f", row.readingValue)).append(';')
                append(csvSafe(meter.unit)).append(';')
                append(String.format(Locale.US, "%.3f", row.deltaUnits)).append(';')
                append(row.isMeterSwap).append(';')
                append(row.oldMeterFinalReading?.let { String.format(Locale.US, "%.3f", it) } ?: "").append(';')
                append(row.isRollover).append(';')
                append(if (row.hasPhotoProof) "YES" else "NO").append(';')
                append(csvSafe(row.notes)).append(';')
                append(row.prevHash).append(';')
                appendLine(row.rowSha256)
            }
            appendLine("#CHAIN_ROOT_SHA256;$rootSha256")
        }

        return BillingDisputeReport(
            meter = meter,
            generatedDateIso = generatedDateIso,
            totalConsumptionUnits = totalConsumption,
            estimatedVariableCostEur = totalVarCost,
            rows = chainRows,
            rootSha256 = rootSha256,
            markdownContent = md,
            csvContent = csv
        )
    }

    /**
     * Verifies cryptographic continuity of a [BillingDisputeReport] hash chain.
     * Returns false if any row value, order, or root digest has been altered.
     */
    fun verifyDisputeChain(report: BillingDisputeReport): Boolean {
        var expectedPrev = GENESIS_HASH
        for (row in report.rows) {
            if (row.prevHash != expectedPrev) return false
            val recomputed = computeDisputeRowHash(
                prevHash = expectedPrev,
                meterSerial = report.meter.serialNumber,
                dateIso = row.dateIso,
                timestampMs = row.timestampMs,
                readingValue = row.readingValue,
                isMeterSwap = row.isMeterSwap,
                oldMeterFinalReading = row.oldMeterFinalReading,
                isRollover = row.isRollover,
                deltaUnits = row.deltaUnits,
                photoUri = row.photoUri,
                notes = row.notes
            )
            if (recomputed != row.rowSha256) return false
            expectedPrev = recomputed
        }
        val expectedRoot = sha256Hex("ROOT|${report.meter.serialNumber}|${report.rows.size}|$expectedPrev")
        return expectedRoot == report.rootSha256
    }

    internal fun computeDisputeRowHash(
        prevHash: String,
        meterSerial: String,
        dateIso: String,
        timestampMs: Long,
        readingValue: Double,
        isMeterSwap: Boolean,
        oldMeterFinalReading: Double?,
        isRollover: Boolean,
        deltaUnits: Double,
        photoUri: String,
        notes: String
    ): String {
        val canonical = buildString {
            append(prevHash).append('|')
            append(meterSerial.trim()).append('|')
            append(dateIso.trim()).append('|')
            append(timestampMs).append('|')
            append(String.format(Locale.US, "%.3f", readingValue)).append('|')
            append(isMeterSwap).append('|')
            append(oldMeterFinalReading?.let { String.format(Locale.US, "%.3f", it) } ?: "NONE").append('|')
            append(isRollover).append('|')
            append(String.format(Locale.US, "%.3f", deltaUnits)).append('|')
            append(photoUri.trim()).append('|')
            append(notes.trim())
        }
        return sha256Hex(canonical)
    }

    internal fun sha256Hex(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256")
            .digest(input.toByteArray(StandardCharsets.UTF_8))
        return bytes.joinToString("") { "%02x".format(it) }
    }

    internal fun median(values: List<Double>): Double {
        if (values.isEmpty()) return 0.0
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    internal fun csvSafe(raw: String): String {
        val cleaned = raw.replace("\r", " ").replace("\n", " ").trim()
        val neutralized = if (cleaned.isNotEmpty() && cleaned[0] in charArrayOf('=', '+', '-', '@', '\t')) {
            "'$cleaned"
        } else {
            cleaned
        }
        return if (neutralized.contains(';') || neutralized.contains('"') || neutralized.contains(',')) {
            "\"${neutralized.replace("\"", "\"\"")}\""
        } else {
            neutralized
        }
    }
}
