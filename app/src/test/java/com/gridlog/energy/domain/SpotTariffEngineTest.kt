package com.gridlog.energy.domain

import com.gridlog.energy.data.local.SpotPriceSlotEntity
import com.gridlog.energy.data.model.BiddingZone
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class SpotTariffEngineTest {

    @Test
    fun `parses 96-slot 15-minute Elering JSON and legacy 24-slot hourly Elering JSON`() {
        val baseTs = 1759276800L // 2025-10-01T00:00:00Z
        val lv15Entries = (0 until 96).joinToString(",") { i ->
            val price = if (i in 48..55) -15.50 else 80.0 + (i % 10)
            """{"timestamp":${baseTs + i * 900L},"price":$price}"""
        }
        val json15 = """{"success":true,"data":{"lv":[$lv15Entries],"ee":[]}}"""

        val res15 = SpotTariffEngine.parseEleringJson(json15, BiddingZone.LV)
        assertEquals(96, res15.slots.size)
        assertEquals(15, res15.detectedMtuMinutes)
        assertTrue(res15.slots.all { it.durationMinutes == 15 })
        assertEquals(-15.50, res15.slots[48].spotEurPerMwh, 1e-6)

        val fi60Entries = (0 until 24).joinToString(",") { h ->
            """{"timestamp":${baseTs + h * 3600L},"price":${45.0 + h}}"""
        }
        val json60 = """{"success":true,"data":{"fi":[$fi60Entries]}}"""
        val res60 = SpotTariffEngine.parseEleringJson(json60, BiddingZone.FI)
        assertEquals(24, res60.slots.size)
        assertEquals(60, res60.detectedMtuMinutes)
        assertTrue(res60.slots.all { it.durationMinutes == 60 })
    }

    @Test
    fun `negative spot price VAT and Sadales tikls distribution math are exact and itemized`() {
        val tariffNetVat = TariffConfig(
            biddingZone = BiddingZone.LV,
            vatRatePct = 21.0,
            distributionEurPerKwh = 0.042,
            supplierMarginEurPerKwh = 0.005,
            applyVatToNegativeSpot = true
        )
        // -20 EUR/MWh = -0.020 EUR/kWh; net base = -0.020 + 0.005 + 0.042 = +0.027; VAT 21% = 0.00567; total = 0.03267
        val bd = SpotTariffEngine.computeSlotCost(1759276800L, 15, -20.0, tariffNetVat)
        assertTrue(bd.isNegativeSpot)
        assertFalse(bd.isNegativeTotal)
        assertEquals(-0.020, bd.spotEurPerKwh, 1e-9)
        assertEquals(0.042, bd.distributionEurPerKwh, 1e-9)
        assertEquals(0.027 * 0.21, bd.vatEurPerKwh, 1e-9)
        assertEquals(0.027 * 1.21, bd.totalEurPerKwh, 1e-9)

        // When applyVatToNegativeSpot == false, VAT applies only to max(0, spot) + margin + dist = 0.047
        val tariffFloorVat = tariffNetVat.copy(applyVatToNegativeSpot = false)
        val bdFloor = SpotTariffEngine.computeSlotCost(1759276800L, 15, -20.0, tariffFloorVat)
        assertEquals(0.047 * 0.21, bdFloor.vatEurPerKwh, 1e-9)
        assertEquals(-0.020 + 0.005 + 0.042 + 0.047 * 0.21, bdFloor.totalEurPerKwh, 1e-9)

        // Deeply negative wholesale price (-200 EUR/MWh) produces negative total EUR/kWh!
        val deepNeg = SpotTariffEngine.computeSlotCost(1759276800L, 15, -200.0, tariffNetVat)
        assertTrue(deepNeg.isNegativeSpot)
        assertTrue(deepNeg.isNegativeTotal)
    }

    @Test
    fun `cheapest contiguous window finder locates negative solar trough and computes savings vs Run Now`() {
        val baseTs = 1759276800L
        val slots = (0 until 96).map { i ->
            val mwh = when {
                i in 0..15 -> 160.0   // expensive now
                i in 48..55 -> -25.0  // 2-hour negative solar trough (slots 48..55)
                else -> 95.0
            }
            SpotPriceSlotEntity(
                biddingZone = BiddingZone.LV,
                startEpochSec = baseTs + i * 900L,
                durationMinutes = 15,
                spotEurPerMwh = mwh
            )
        }
        val tariff = TariffConfig(BiddingZone.LV, vatRatePct = 21.0, distributionEurPerKwh = 0.042, supplierMarginEurPerKwh = 0.005)
        val win = SpotTariffEngine.findCheapestWindow(
            slots = slots,
            tariff = tariff,
            durationMinutes = 120, // 2h
            loadKw = 2.0,
            nowEpochSec = baseTs // running at slot 0 (160 EUR/MWh)
        )
        assertNotNull(win)
        assertEquals(baseTs + 48 * 900L, win!!.startEpochSec)
        assertEquals(baseTs + 56 * 900L, win.endEpochSec)
        assertTrue(win.containsNegativeSpot)
        assertEquals(4.0, win.totalEnergyKwh, 1e-6)
        assertTrue(win.savingsVsNowEur > 0.80)
        assertTrue(win.savingsVsNowPct > 70.0)
    }

    @Test
    fun `cheapest contiguous window never bridges across missing timestamp gaps`() {
        val baseTs = 1759276800L
        // Slots 0..3 (1h at 200), GAP at slot 4, slots 5..6 (30m at -50), GAP, slots 10..13 (1h at 50)
        val slots = listOf(
            0 to 200.0, 1 to 200.0, 2 to 200.0, 3 to 200.0,
            5 to -50.0, 6 to -50.0,
            10 to 50.0, 11 to 50.0, 12 to 50.0, 13 to 50.0
        ).map { (idx, mwh) ->
            SpotPriceSlotEntity(biddingZone = BiddingZone.LV, startEpochSec = baseTs + idx * 900L, durationMinutes = 15, spotEurPerMwh = mwh)
        }

        val win = SpotTariffEngine.findCheapestWindow(slots, TariffConfig(), durationMinutes = 60, loadKw = 1.0, nowEpochSec = baseTs)
        assertNotNull(win)
        // Must pick contiguous slots 10..13 (at 50 EUR/MWh), NOT broken 5..6!
        assertEquals(baseTs + 10 * 900L, win!!.startEpochSec)
    }

    @Test
    fun `offline CSV spot importer handles semicolon EU decimals and ct per kWh scaling`() {
        val csv = """
            Timestamp;Price (ct/kWh)
            2025-10-15 00:00;4,25
            2025-10-15 00:15;3,80
            2025-10-15 00:30;-1,50
            2025-10-15 00:45;2,10
        """.trimIndent()
        val parsed = SpotTariffEngine.parseSpotCsv(csv, BiddingZone.LV, ZoneOffset.UTC)
        assertEquals(4, parsed.slots.size)
        assertEquals(15, parsed.detectedMtuMinutes)
        assertEquals(42.5, parsed.slots[0].spotEurPerMwh, 1e-6)
        assertEquals(-15.0, parsed.slots[2].spotEurPerMwh, 1e-6)
    }

    @Test
    fun `built-in Baltic simulator produces 192 15-min slots with negative midday trough and evening peak`() {
        val slots = SpotTariffEngine.generateBalticSimulatedCurve(
            zone = BiddingZone.LV,
            startDate = LocalDate.of(2026, 5, 15),
            days = 2,
            zoneId = ZoneOffset.UTC
        )
        assertEquals(192, slots.size)
        assertTrue("Expected negative midday solar trough", slots.any { it.spotEurPerMwh < 0.0 })
        assertTrue("Expected evening peak > 150 EUR/MWh", slots.any { it.spotEurPerMwh > 150.0 })
    }

    @Test
    fun `Elering client refuses network access when opt-in is false`() = runTest {
        val res = EleringSpotClient.fetchDayAheadPrices(BiddingZone.LV, isOptInEnabled = false)
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is NetworkOptInRequiredException)
    }

    @Test
    fun `mixed 60m to 15m SDAC transition and 90m load on hourly slots compute accurately`() {
        val baseTs = 1759276800L
        // 3 hourly slots (60m each) followed by 8 quarter-hour slots (15m each)
        val entries = buildList {
            for (h in 0 until 3) add("""{"timestamp":${baseTs + h * 3600L},"price":${100.0 + h * 10}}""")
            val switchTs = baseTs + 3 * 3600L
            for (q in 0 until 8) add("""{"timestamp":${switchTs + q * 900L},"price":${if (q in 2..5) -10.0 else 60.0}}""")
        }.joinToString(",")

        val parsed = SpotTariffEngine.parseEleringJson("""{"success":true,"data":{"lv":[$entries]}}""", BiddingZone.LV)
        assertEquals(11, parsed.slots.size)
        assertEquals(60, parsed.slots[0].durationMinutes)
        assertEquals(60, parsed.slots[2].durationMinutes)
        assertEquals(15, parsed.slots[3].durationMinutes)

        // 90-minute load over legacy hourly-only slots
        val hourlyOnly = (0 until 6).map { h ->
            SpotPriceSlotEntity(
                biddingZone = BiddingZone.LV,
                startEpochSec = baseTs + h * 3600L,
                durationMinutes = 60,
                spotEurPerMwh = if (h in 2..3) 10.0 else 150.0
            )
        }
        val win90 = SpotTariffEngine.findCheapestWindow(hourlyOnly, TariffConfig(), durationMinutes = 90, loadKw = 2.0, nowEpochSec = baseTs)
        assertNotNull(win90)
        assertEquals(baseTs + 2 * 3600L, win90!!.startEpochSec)
        assertEquals(3.0, win90.totalEnergyKwh, 1e-6)
        assertTrue(win90.savingsVsNowEur > 0.40)

        // All-negative-total edge case: savingsPct stays finite (no NaN/Infinity)
        val allDeepNeg = (0 until 8).map { q ->
            SpotPriceSlotEntity(
                biddingZone = BiddingZone.LV,
                startEpochSec = baseTs + q * 900L,
                durationMinutes = 15,
                spotEurPerMwh = -200.0 - q * 5.0
            )
        }
        val negWin = SpotTariffEngine.findCheapestWindow(allDeepNeg, TariffConfig(), 30, 2.0, baseTs)
        assertNotNull(negWin)
        assertFalse(negWin!!.savingsVsNowPct.isNaN())
        assertFalse(negWin.savingsVsNowPct.isInfinite())
    }

    @Test
    fun `parses ENTSO-E interval range CSV without header ct collision and centers display window`() {
        val entsoeCsv = """
            Contract Date (UTC);Area;Spot (EUR/MWh)
            15.10.2025 00:00 - 15.10.2025 00:15;LV;55,20
            15.10.2025 00:15 - 15.10.2025 00:30;LV;48,10
            15.10.2025 00:30 - 15.10.2025 00:45;LV;-5,00
            15.10.2025 00:45 - 15.10.2025 01:00;LV;40,00
        """.trimIndent()
        val parsed = SpotTariffEngine.parseSpotCsv(entsoeCsv, BiddingZone.LV, ZoneOffset.UTC)
        assertEquals(4, parsed.slots.size)
        assertEquals(15, parsed.detectedMtuMinutes)
        assertEquals(55.20, parsed.slots[0].spotEurPerMwh, 1e-6)
        assertEquals(-5.00, parsed.slots[2].spotEurPerMwh, 1e-6)

        // Multi-day display window centers around nowEpochSec instead of naively taking yesterday's first 96 slots
        val sim = SpotTariffEngine.generateBalticSimulatedCurve(BiddingZone.LV, LocalDate.of(2026, 6, 15), days = 2, zoneId = ZoneOffset.UTC)
        val breakdowns = sim.map { SpotTariffEngine.computeSlotCost(it, TariffConfig()) }
        val day2Noon = breakdowns[96 + 48].startEpochSec
        val slice = SpotTariffEngine.selectDisplayWindow(breakdowns, day2Noon, maxSlots = 96)
        assertEquals(96, slice.size)
        assertTrue("Display slice must contain active day-2 noon slot", slice.any { it.startEpochSec == day2Noon })

        // Verify 2026 Baltic/FI VAT defaults & non-truncating formatting
        assertEquals("21%", BiddingZone.LV.formattedVatPct())
        assertEquals("24%", BiddingZone.EE.formattedVatPct())
        assertEquals("25.5%", BiddingZone.FI.formattedVatPct())
    }
}
