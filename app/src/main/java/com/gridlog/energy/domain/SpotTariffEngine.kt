package com.gridlog.energy.domain

import com.gridlog.energy.data.local.SpotPriceSlotEntity
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.SpotSource
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

data class TariffConfig(
    val biddingZone: BiddingZone = BiddingZone.LV,
    val vatRatePct: Double = 21.0,
    val distributionEurPerKwh: Double = 0.042,
    val supplierMarginEurPerKwh: Double = 0.005,
    val fixedMonthlyFeeEur: Double = 5.50,
    /**
     * When true (standard EU net-taxable-base billing), VAT applies to (spot + margin + distribution),
     * so negative spot prices reduce VAT proportionally.
     * When false, VAT applies to (max(0, spot) + margin + distribution).
     */
    val applyVatToNegativeSpot: Boolean = true
)

data class SlotPriceBreakdown(
    val startEpochSec: Long,
    val durationMinutes: Int,
    val spotEurPerMwh: Double,
    val spotEurPerKwh: Double,
    val marginEurPerKwh: Double,
    val distributionEurPerKwh: Double,
    val vatEurPerKwh: Double,
    val totalEurPerKwh: Double,
    val totalCentsPerKwh: Double,
    val isNegativeSpot: Boolean,
    val isNegativeTotal: Boolean
)

data class CheapestWindowResult(
    val startEpochSec: Long,
    val endEpochSec: Long,
    val durationMinutes: Int,
    val loadKw: Double,
    val totalEnergyKwh: Double,
    val avgSpotEurPerMwh: Double,
    val avgTotalEurPerKwh: Double,
    val avgTotalCentsPerKwh: Double,
    val windowCostEur: Double,
    val runNowCostEur: Double,
    val peakCostEur: Double,
    val savingsVsNowEur: Double,
    val savingsVsNowPct: Double,
    val savingsVsPeakEur: Double,
    val containsNegativeSpot: Boolean
)

data class SpotParseResult(
    val slots: List<SpotPriceSlotEntity>,
    val detectedMtuMinutes: Int,
    val warnings: List<String> = emptyList()
)

/**
 * Pure-Kotlin 15-Minute EU / Baltic Nord Pool Spot-Price Tariff Optimizer:
 * - Native 15-minute MTU (96 slots/day) + backward-compatible 60-minute hourly (24 slots/day)
 * - Parses keyless Estonian TSO Elering JSON (LV, LT, EE, FI)
 * - Exact EUR/MWh -> EUR/kWh + VAT + Distribution + Margin + negative-price handling
 * - Cheapest contiguous load window finder (15m..12h) with exact EUR & % savings vs Run Now
 * - Offline CSV spot-price importer & built-in 96-slot Baltic duck-curve simulator
 */
object SpotTariffEngine {

    private const val SUB_BUCKET_SEC = 900L // 15 minutes

    fun computeSlotCost(slot: SpotPriceSlotEntity, tariff: TariffConfig): SlotPriceBreakdown {
        return computeSlotCost(
            startEpochSec = slot.startEpochSec,
            durationMinutes = slot.durationMinutes,
            spotEurPerMwh = slot.spotEurPerMwh,
            tariff = tariff
        )
    }

    fun computeSlotCost(
        startEpochSec: Long,
        durationMinutes: Int,
        spotEurPerMwh: Double,
        tariff: TariffConfig
    ): SlotPriceBreakdown {
        val spotKwh = spotEurPerMwh / 1000.0
        val marginKwh = tariff.supplierMarginEurPerKwh
        val distKwh = tariff.distributionEurPerKwh
        val vatFrac = tariff.vatRatePct.coerceAtLeast(0.0) / 100.0

        val taxableBase = if (tariff.applyVatToNegativeSpot) {
            spotKwh + marginKwh + distKwh
        } else {
            max(0.0, spotKwh) + marginKwh + distKwh
        }
        val vatKwh = taxableBase * vatFrac
        val totalKwh = spotKwh + marginKwh + distKwh + vatKwh

        return SlotPriceBreakdown(
            startEpochSec = startEpochSec,
            durationMinutes = durationMinutes,
            spotEurPerMwh = spotEurPerMwh,
            spotEurPerKwh = spotKwh,
            marginEurPerKwh = marginKwh,
            distributionEurPerKwh = distKwh,
            vatEurPerKwh = vatKwh,
            totalEurPerKwh = totalKwh,
            totalCentsPerKwh = totalKwh * 100.0,
            isNegativeSpot = spotEurPerMwh < 0.0,
            isNegativeTotal = totalKwh < 0.0
        )
    }

    /**
     * Parses Elering keyless API JSON (`https://dashboard.elering.ee/api/nps/price`) for [zone].
     * Gracefully supports both 15-minute MTU (900s step, 96/day) and legacy hourly (3600s step, 24/day)
     * as well as mixed transition datasets.
     */
    fun parseEleringJson(
        rawJson: String,
        zone: BiddingZone
    ): SpotParseResult {
        if (rawJson.isBlank()) {
            return SpotParseResult(emptyList(), 15, listOf("Empty Elering JSON payload"))
        }
        val root = runCatching { JSONObject(rawJson) }.getOrNull()
            ?: return SpotParseResult(emptyList(), 15, listOf("Malformed JSON payload"))

        val dataObj = root.optJSONObject("data")
            ?: return SpotParseResult(emptyList(), 15, listOf("Missing 'data' object in Elering response"))

        val zoneArray = dataObj.optJSONArray(zone.apiKey)
            ?: dataObj.optJSONArray(zone.name)
            ?: return SpotParseResult(emptyList(), 15, listOf("Zone '${zone.apiKey}' missing in response"))

        val rawPoints = LinkedHashMap<Long, Double>()
        for (i in 0 until zoneArray.length()) {
            val obj = zoneArray.optJSONObject(i) ?: continue
            val ts = obj.optLong("timestamp", Long.MIN_VALUE)
            val price = obj.optDouble("price", Double.NaN)
            if (ts > 0L && !price.isNaN() && !price.isInfinite()) {
                rawPoints[ts] = price
            }
        }
        if (rawPoints.isEmpty()) {
            return SpotParseResult(emptyList(), 15, listOf("No valid price entries for ${zone.name}"))
        }

        return buildSlotsWithInferredMtu(
            sortedPoints = rawPoints.entries.sortedBy { it.key }.map { it.key to it.value },
            zone = zone,
            source = SpotSource.ELERING_API
        )
    }

    /**
     * 100% Offline CSV Spot-Price Importer.
     * Supports `;` / `,` / `\t` delimiters, European decimal commas, ISO timestamps,
     * `dd.MM.yyyy HH:mm`, Unix epoch seconds, and auto-detects EUR/MWh vs ct/kWh vs EUR/kWh.
     */
    fun parseSpotCsv(
        rawCsv: String,
        zone: BiddingZone,
        defaultZoneId: ZoneId = ZoneOffset.UTC
    ): SpotParseResult {
        val cleaned = rawCsv.removePrefix("\uFEFF").replace("\r\n", "\n").replace("\r", "\n").trim()
        val lines = cleaned.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.toList()
        if (lines.isEmpty()) {
            return SpotParseResult(emptyList(), 15, listOf("Empty CSV"))
        }

        val delimiter = detectDelimiter(lines.take(5))
        var unitScaleToEurMwh = 1.0 // default EUR/MWh
        var startRow = 0
        val firstCells = splitLine(lines[0], delimiter).map { it.lowercase(Locale.ROOT) }
        val looksLikeHeader = firstCells.any {
            it.contains("time") || it.contains("date") || it.contains("laiks") || it.contains("price") || it.contains("cena")
        }
        var timeCol = 0
        var priceCol = 1

        if (looksLikeHeader) {
            startRow = 1
            val foundTime = firstCells.indexOfFirst {
                it.contains("time") || it.contains("date") || it.contains("laiks") || it.contains("timestamp") || it.contains("mtu")
            }
            if (foundTime >= 0) timeCol = foundTime
            val foundPrice = firstCells.indices.firstOrNull { idx ->
                idx != timeCol && (
                    firstCells[idx].contains("price") ||
                        firstCells[idx].contains("cena") ||
                        firstCells[idx].contains("eur") ||
                        firstCells[idx].contains("ct/") ||
                        firstCells[idx].contains("cent") ||
                        firstCells[idx].contains("snt") ||
                        firstCells[idx].contains("spot")
                    )
            } ?: -1
            if (foundPrice >= 0) priceCol = foundPrice

            val priceHeader = firstCells.getOrElse(priceCol) { "" }
            unitScaleToEurMwh = when {
                priceHeader.contains("ct/kwh") || priceHeader.contains("cent") || priceHeader.contains("snt") -> 10.0
                priceHeader.contains("eur/kwh") || priceHeader.contains("€/kwh") -> 1000.0
                else -> 1.0
            }
        }

        val points = LinkedHashMap<Long, Double>()
        var skipped = 0
        for (i in startRow until lines.size) {
            val cols = splitLine(lines[i], delimiter)
            if (cols.size <= max(timeCol, priceCol)) {
                skipped++
                continue
            }
            val ts = parseTimestampEpochSec(cols[timeCol], defaultZoneId)
            val rawPrice = parseEuropeanDouble(cols[priceCol])
            if (ts == null || rawPrice == null || rawPrice.isNaN() || rawPrice.isInfinite()) {
                skipped++
                continue
            }
            points[ts] = rawPrice * unitScaleToEurMwh
        }

        if (points.isEmpty()) {
            return SpotParseResult(emptyList(), 15, listOf("No valid spot rows parsed (skipped=$skipped)"))
        }

        val res = buildSlotsWithInferredMtu(
            sortedPoints = points.entries.sortedBy { it.key }.map { it.key to it.value },
            zone = zone,
            source = SpotSource.CSV_IMPORT
        )
        val warnings = if (skipped > 0) listOf("Skipped $skipped non-data rows") else emptyList()
        return res.copy(warnings = warnings)
    }

    internal fun buildSlotsWithInferredMtu(
        sortedPoints: List<Pair<Long, Double>>,
        zone: BiddingZone,
        source: SpotSource
    ): SpotParseResult {
        val gaps = mutableListOf<Long>()
        for (i in 1 until sortedPoints.size) {
            val diff = sortedPoints[i].first - sortedPoints[i - 1].first
            if (diff in 300L..7200L) gaps.add(diff)
        }
        val medianGapSec = if (gaps.isEmpty()) {
            3600L
        } else {
            val s = gaps.sorted()
            s[s.size / 2]
        }
        val detectedMtu = when {
            medianGapSec <= 1200L -> 15
            medianGapSec <= 2400L -> 30
            else -> 60
        }

        val slots = sortedPoints.mapIndexed { idx, (ts, price) ->
            val slotDuration = if (idx + 1 < sortedPoints.size) {
                val gap = sortedPoints[idx + 1].first - ts
                when (gap) {
                    900L -> 15
                    1800L -> 30
                    3600L -> 60
                    else -> detectedMtu
                }
            } else {
                detectedMtu
            }
            SpotPriceSlotEntity(
                biddingZone = zone,
                startEpochSec = ts,
                durationMinutes = slotDuration,
                spotEurPerMwh = price,
                source = source
            )
        }

        return SpotParseResult(slots = slots, detectedMtuMinutes = detectedMtu)
    }

    /**
     * Selects a current-centered display slice (up to [maxSlots]) for chart & Story Card rendering
     * so multi-day datasets always show today/upcoming slots rather than yesterday's tail.
     */
    fun selectDisplayWindow(
        slots: List<SlotPriceBreakdown>,
        nowEpochSec: Long,
        maxSlots: Int = 96
    ): List<SlotPriceBreakdown> {
        if (slots.size <= maxSlots) return slots
        val curIdx = slots.indexOfFirst {
            nowEpochSec in it.startEpochSec until (it.startEpochSec + it.durationMinutes * 60L)
        }.takeIf { it >= 0 }
            ?: slots.indexOfFirst { it.startEpochSec >= nowEpochSec }.takeIf { it >= 0 }
            ?: (slots.size - maxSlots)
        val startIdx = (curIdx - 8).coerceIn(0, slots.size - maxSlots)
        return slots.subList(startIdx, startIdx + maxSlots)
    }

    /**
     * Finds the current active slot at [nowEpochSec], falling back to the nearest upcoming/latest slot.
     */
    fun findCurrentSlot(
        slots: List<SpotPriceSlotEntity>,
        nowEpochSec: Long
    ): SpotPriceSlotEntity? {
        if (slots.isEmpty()) return null
        val sorted = slots.sortedBy { it.startEpochSec }
        return sorted.firstOrNull { s ->
            val end = s.startEpochSec + s.durationMinutes * 60L
            nowEpochSec in s.startEpochSec until end
        } ?: sorted.firstOrNull { it.startEpochSec >= nowEpochSec }
            ?: sorted.last()
    }

    /**
     * Finds the exact cheapest contiguous load window of [durationMinutes] (15..720 min)
     * starting at or after [nowEpochSec] (or from the active slot containing [nowEpochSec]).
     * Works transparently across 15-min MTU, 60-min hourly, and mixed slot series!
     */
    fun findCheapestWindow(
        slots: List<SpotPriceSlotEntity>,
        tariff: TariffConfig,
        durationMinutes: Int,
        loadKw: Double,
        nowEpochSec: Long
    ): CheapestWindowResult? {
        if (slots.isEmpty() || durationMinutes <= 0 || loadKw <= 0.0) return null
        val clampedDuration = durationMinutes.coerceIn(15, 720)
        val sorted = slots.sortedBy { it.startEpochSec }

        // Normalize all slots into uniform 15-minute sub-buckets so 15m/30m/60m intervals & arbitrary durations are exact
        val buckets = expandToQuarterHourBuckets(sorted, tariff)
        if (buckets.isEmpty()) return null

        val activeOrFutureIdx = buckets.indexOfFirst { (it.startEpochSec + SUB_BUCKET_SEC) > nowEpochSec }
            .takeIf { it >= 0 } ?: 0
        val candidateBuckets = buckets.subList(activeOrFutureIdx, buckets.size)

        val fullBucketsNeeded = clampedDuration / 15
        val remainderMinutes = clampedDuration % 15
        val totalBucketsNeeded = ceil(clampedDuration / 15.0).toInt()
        if (candidateBuckets.size < totalBucketsNeeded) return null

        val totalHours = clampedDuration / 60.0
        val totalEnergyKwh = loadKw * totalHours

        fun evaluateWindowAt(startIdx: Int): Triple<Double, Double, Boolean>? {
            // Require strict contiguity across all buckets in the window
            for (k in 1 until totalBucketsNeeded) {
                val prev = candidateBuckets[startIdx + k - 1]
                val curr = candidateBuckets[startIdx + k]
                if (curr.startEpochSec - prev.startEpochSec != SUB_BUCKET_SEC) {
                    return null
                }
            }
            var costEur = 0.0
            var weightedSpotMwh = 0.0
            var hasNegSpot = false
            for (k in 0 until totalBucketsNeeded) {
                val b = candidateBuckets[startIdx + k]
                val mins = if (k == fullBucketsNeeded && remainderMinutes > 0) remainderMinutes else 15
                val hrs = mins / 60.0
                costEur += b.totalEurPerKwh * loadKw * hrs
                weightedSpotMwh += b.spotEurPerMwh * hrs
                if (b.isNegativeSpot) hasNegSpot = true
            }
            val avgSpotMwh = weightedSpotMwh / totalHours
            return Triple(costEur, avgSpotMwh, hasNegSpot)
        }

        var bestStartIdx = -1
        var bestCost = Double.POSITIVE_INFINITY
        var bestAvgSpot = 0.0
        var bestHasNeg = false
        var peakCost = Double.NEGATIVE_INFINITY
        var runNowCost: Double? = null

        val lastStart = candidateBuckets.size - totalBucketsNeeded
        for (i in 0..lastStart) {
            val eval = evaluateWindowAt(i) ?: continue
            val (cost, avgSpot, hasNeg) = eval
            if (runNowCost == null) {
                runNowCost = cost
            }
            if (cost < bestCost - 1e-12) {
                bestCost = cost
                bestStartIdx = i
                bestAvgSpot = avgSpot
                bestHasNeg = hasNeg
            }
            if (cost > peakCost) {
                peakCost = cost
            }
        }

        if (bestStartIdx < 0 || runNowCost == null) return null

        val startSec = candidateBuckets[bestStartIdx].startEpochSec
        val endSec = startSec + clampedDuration * 60L
        val avgTotalKwh = bestCost / totalEnergyKwh
        val savingsVsNow = runNowCost - bestCost
        val savingsPct = if (runNowCost > 1e-9) {
            (savingsVsNow / runNowCost) * 100.0
        } else {
            0.0
        }

        return CheapestWindowResult(
            startEpochSec = startSec,
            endEpochSec = endSec,
            durationMinutes = clampedDuration,
            loadKw = loadKw,
            totalEnergyKwh = totalEnergyKwh,
            avgSpotEurPerMwh = bestAvgSpot,
            avgTotalEurPerKwh = avgTotalKwh,
            avgTotalCentsPerKwh = avgTotalKwh * 100.0,
            windowCostEur = bestCost,
            runNowCostEur = runNowCost,
            peakCostEur = peakCost,
            savingsVsNowEur = savingsVsNow,
            savingsVsNowPct = savingsPct,
            savingsVsPeakEur = peakCost - bestCost,
            containsNegativeSpot = bestHasNeg
        )
    }

    /**
     * Generates a realistic built-in 96-slot/day (15-min MTU) Baltic Nord Pool duck-curve
     * featuring an overnight wind trough, morning ramp, negative midday solar dip (-18.5 EUR/MWh),
     * and steep evening peak (~208 EUR/MWh) — 100% offline.
     */
    fun generateBalticSimulatedCurve(
        zone: BiddingZone,
        startDate: LocalDate = LocalDate.now(),
        days: Int = 2,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): List<SpotPriceSlotEntity> {
        val zoneOffsetBias = when (zone) {
            BiddingZone.LV -> 0.0
            BiddingZone.LT -> 3.5
            BiddingZone.EE -> -4.5
            BiddingZone.FI -> -14.0
        }
        val out = ArrayList<SpotPriceSlotEntity>(days * 96)
        val day0Start = startDate.atStartOfDay(zoneId).toEpochSecond()

        for (d in 0 until days) {
            val dayModifier = if (d == 0) 0.0 else -6.0
            for (slotIdx in 0 until 96) {
                val h = slotIdx / 4.0 // 0.00 .. 23.75
                val ts = day0Start + d * 86_400L + slotIdx * SUB_BUCKET_SEC

                // Overnight low wind (~18 EUR/MWh)
                val base = 34.0 + zoneOffsetBias + dayModifier
                // Morning ramp peak centered at 08:30 (+85 EUR/MWh)
                val morningPeak = 88.0 * exp(-((h - 8.5) * (h - 8.5)) / 2.8)
                // Negative midday Baltic solar trough centered at 13:30 (-56 EUR/MWh -> dips to ~-18 EUR/MWh)
                val solarDip = -54.0 * exp(-((h - 13.5) * (h - 13.5)) / 3.4)
                // Steep evening dinner peak centered at 19:30 (+174 EUR/MWh -> peaks ~208 EUR/MWh)
                val eveningPeak = 174.0 * exp(-((h - 19.5) * (h - 19.5)) / 2.6)
                // Overnight wind discount around 03:00 (-20 EUR/MWh)
                val nightDip = -20.0 * exp(-((h - 3.0) * (h - 3.0)) / 4.5)
                // Subtle realistic 15-min ramp microstructure
                val microWave = 3.2 * sin(slotIdx * 0.65) + 1.8 * cos(slotIdx * 1.15)

                val priceMwh = ((base + morningPeak + solarDip + eveningPeak + nightDip + microWave) * 100.0)
                    .toInt() / 100.0

                out.add(
                    SpotPriceSlotEntity(
                        biddingZone = zone,
                        startEpochSec = ts,
                        durationMinutes = 15,
                        spotEurPerMwh = priceMwh,
                        source = SpotSource.SIMULATED
                    )
                )
            }
        }
        return out
    }

    private fun expandToQuarterHourBuckets(
        sortedSlots: List<SpotPriceSlotEntity>,
        tariff: TariffConfig
    ): List<SlotPriceBreakdown> {
        val map = LinkedHashMap<Long, SlotPriceBreakdown>()
        for (slot in sortedSlots) {
            val steps = max(1, slot.durationMinutes / 15)
            val bd = computeSlotCost(slot, tariff)
            for (k in 0 until steps) {
                val ts = slot.startEpochSec + k * SUB_BUCKET_SEC
                map[ts] = bd.copy(startEpochSec = ts, durationMinutes = 15)
            }
        }
        return map.values.sortedBy { it.startEpochSec }
    }

    private fun detectDelimiter(lines: List<String>): Char {
        var semis = 0
        var commas = 0
        var tabs = 0
        for (l in lines) {
            semis += l.count { it == ';' }
            commas += l.count { it == ',' }
            tabs += l.count { it == '\t' }
        }
        return when {
            semis >= commas && semis >= tabs && semis > 0 -> ';'
            tabs > commas && tabs > semis -> '\t'
            else -> ','
        }
    }

    private fun splitLine(line: String, delimiter: Char): List<String> {
        val out = mutableListOf<String>()
        val cur = StringBuilder()
        var inQuotes = false
        for (ch in line) {
            when {
                ch == '"' -> inQuotes = !inQuotes
                ch == delimiter && !inQuotes -> {
                    out.add(cur.toString().trim())
                    cur.setLength(0)
                }
                else -> cur.append(ch)
            }
        }
        out.add(cur.toString().trim())
        return out
    }

    private val intervalRangeSeparator = Regex("""\s+[–—-]\s+""")

    private fun parseTimestampEpochSec(raw: String, zoneId: ZoneId): Long? {
        val rawCleaned = raw.trim().removeSurrounding("\"")
        if (rawCleaned.isEmpty()) return null
        // Support ENTSO-E / Nord Pool interval ranges such as "15.10.2025 00:00 - 15.10.2025 00:15"
        val s = rawCleaned.split(intervalRangeSeparator, limit = 2).first().trim()
        if (s.isEmpty()) return null
        // Pure epoch seconds or milliseconds
        s.toLongOrNull()?.let { num ->
            return if (num > 10_000_000_000L) num / 1000L else num
        }
        // ISO-8601 Instant (2025-10-15T12:00:00Z or with offset)
        runCatching { Instant.parse(s).epochSecond }.getOrNull()?.let { return it }
        runCatching { java.time.OffsetDateTime.parse(s).toEpochSecond() }.getOrNull()?.let { return it }

        val formatters = listOf(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"),
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm:ss"),
            DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm")
        )
        for (fmt in formatters) {
            runCatching {
                LocalDateTime.parse(s, fmt).atZone(zoneId).toEpochSecond()
            }.getOrNull()?.let { return it }
        }
        return null
    }

    private fun parseEuropeanDouble(raw: String): Double? {
        val cleaned = raw.trim()
            .removeSurrounding("\"")
            .replace(" ", "")
            .replace("\u00A0", "")
            .replace("€", "")
            .replace("EUR", "", ignoreCase = true)
            .replace("ct", "", ignoreCase = true)
        if (cleaned.isEmpty()) return null
        val normalized = if (cleaned.contains(',') && !cleaned.contains('.')) {
            cleaned.replace(',', '.')
        } else if (cleaned.contains(',') && cleaned.contains('.')) {
            if (cleaned.lastIndexOf(',') > cleaned.lastIndexOf('.')) {
                cleaned.replace(".", "").replace(',', '.')
            } else {
                cleaned.replace(",", "")
            }
        } else {
            cleaned
        }
        return normalized.toDoubleOrNull()
    }
}
