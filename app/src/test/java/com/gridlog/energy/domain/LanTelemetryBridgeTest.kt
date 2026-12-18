package com.gridlog.energy.domain

import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.LanDeviceKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.URI
import java.time.LocalDate
import java.time.ZoneOffset

class LanTelemetryBridgeTest {

    @Test
    fun `RFC1918 and dot-local LAN URL validator allows private hosts and blocks public SSRF targets`() {
        val allowedUrls = listOf(
            "http://192.168.1.50/rpc/Shelly.GetStatus",
            "http://10.0.0.15/rpc/Shelly.GetStatus",
            "http://172.16.4.22:8123/api/states/sensor.grid_power",
            "http://172.31.255.10/rpc/Shelly.GetStatus",
            "http://169.254.10.20/rpc/Shelly.GetStatus",
            "http://shelly-pro3em.local/rpc/Shelly.GetStatus",
            "https://homeassistant.local:8123/api/states/sensor.grid_kwh",
            "http://[fd12:3456:789a::1]/rpc/Shelly.GetStatus",
            "http://[fe80::1234]/rpc/Shelly.GetStatus"
        )
        for (u in allowedUrls) {
            assertTrue("Expected allowed LAN URL: $u", LanTelemetryBridge.validateLanUrl(u).isAllowed)
        }

        val blockedUrls = listOf(
            "https://google.com/rpc/Shelly.GetStatus",
            "http://8.8.8.8/rpc/Shelly.GetStatus",
            "http://1.1.1.1/",
            "http://172.32.0.1/rpc/Shelly.GetStatus",
            "http://192.169.1.1/rpc/Shelly.GetStatus",
            "http://169.254.169.254/latest/meta-data/",
            "http://127.0.0.1:8123/api/states/sensor.x",
            "http://localhost:8123/api/states/sensor.x",
            "http://[::1]:8123/api/states/sensor.x",
            "http://0.0.0.0/",
            "http://evil.local.com/rpc/Shelly.GetStatus",
            "http://192.168.1.1.nip.io/rpc/Shelly.GetStatus",
            "http://010.0.0.1/rpc/Shelly.GetStatus",
            "http://0177.0.0.1/rpc/Shelly.GetStatus",
            "http://2130706433/",
            "http://[::ffff:8.8.8.8]/rpc/Shelly.GetStatus",
            "http://[::ffff:127.0.0.1]/rpc/Shelly.GetStatus",
            "http://[::ffff:169.254.169.254]/latest/meta-data/",
            "file:///etc/passwd",
            "ftp://192.168.1.50/data",
            "http://admin:secret@192.168.1.50/rpc/Shelly.GetStatus"
        )
        for (u in blockedUrls) {
            assertFalse("Expected BLOCKED SSRF/public URL: $u", LanTelemetryBridge.validateLanUrl(u).isAllowed)
        }
    }

    @Test
    fun `pollLanDevice rejects network call when LAN opt-in is false`() = runTest {
        val res = LanTelemetryBridge.pollLanDevice(
            urlString = "http://192.168.1.50/rpc/Shelly.GetStatus",
            kind = LanDeviceKind.SHELLY_GEN2,
            isLanOptInEnabled = false
        )
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is NetworkOptInRequiredException)
    }

    @Test
    fun `parses Shelly Gen2 switch0 and Shelly Pro 3EM JSON accurately`() {
        val switchJson = """
            {
              "switch:0": {
                "apower": 1420.5,
                "voltage": 231.2,
                "current": 6.15,
                "aenergy": { "total": 542300.0 },
                "temperature": { "tC": 44.2 }
              }
            }
        """.trimIndent()
        val sw = LanTelemetryBridge.parseShellyGen2Status(switchJson).getOrThrow()
        assertEquals(1420.5, sw.powerW!!, 1e-6)
        assertEquals(542.3, sw.totalEnergyKwh!!, 1e-6)
        assertEquals(231.2, sw.voltageV!!, 1e-6)

        val pro3emJson = """
            {
              "em:0": { "total_act_power": -2150.0, "a_voltage": 234.0, "total_current": 9.4 },
              "emdata:0": { "total_act": 4120500.0, "total_act_ret": 1985000.0 }
            }
        """.trimIndent()
        val em = LanTelemetryBridge.parseShellyGen2Status(pro3emJson).getOrThrow()
        assertEquals(-2150.0, em.powerW!!, 1e-6)
        assertEquals(4120.5, em.totalEnergyKwh!!, 1e-6)
        assertEquals(1985.0, em.exportEnergyKwh!!, 1e-6)
    }

    @Test
    fun `parses Home Assistant REST sensor JSON and rejects unavailable state`() {
        val haKw = """
            {
              "entity_id": "sensor.grid_power",
              "state": "2.45",
              "attributes": { "unit_of_measurement": "kW", "friendly_name": "Main Grid Power" }
            }
        """.trimIndent()
        val p = LanTelemetryBridge.parseHomeAssistantState(haKw).getOrThrow()
        assertEquals(2450.0, p.powerW!!, 1e-6)
        assertEquals("Main Grid Power", p.label)

        val haKwh = """
            {
              "entity_id": "sensor.grid_import_total",
              "state": "12345.6",
              "attributes": { "unit_of_measurement": "kWh", "friendly_name": "Grid Import" }
            }
        """.trimIndent()
        val e = LanTelemetryBridge.parseHomeAssistantState(haKwh).getOrThrow()
        assertEquals(12345.6, e.totalEnergyKwh!!, 1e-6)

        val haUnavailable = """{"entity_id":"sensor.grid","state":"unavailable","attributes":{}}"""
        assertTrue(LanTelemetryBridge.parseHomeAssistantState(haUnavailable).isFailure)
    }

    @Test
    fun `LedgerLog CSV export produces exact Baltic semicolon header with signed expenses and solar credits`() {
        val demo = DemoHomeGenerator.generate(
            today = LocalDate.of(2026, 6, 15),
            zone = BiddingZone.LV,
            zoneId = ZoneOffset.UTC
        )
        val metersWithIds = demo.meters.mapIndexed { idx, m -> m.copy(id = (idx + 1).toLong()) }
        val allReadings = demo.readingsByMeterIndex.flatMap { (idx, list) ->
            list.map { it.copy(meterId = (idx + 1).toLong()) }
        }

        val csv = LanTelemetryBridge.exportLedgerLogCsv(metersWithIds, allReadings, "EUR")
        val lines = csv.lineSequence().filter { it.isNotBlank() }.toList()
        assertEquals("Date;Counterparty;Category;Amount;Currency;Description", lines.first())
        assertTrue(lines.size > 6)
        // Electricity / water expenses must be negative
        assertTrue(lines.any { it.contains("Latvenergo / Elektrum;Utilities;-") && it.contains(";EUR;") })
        assertTrue(lines.any { it.contains("Rīgas ūdens;Utilities;-") })
        // Solar PV export credit must be positive (no minus sign on Amount)
        assertTrue(lines.any { it.contains("Elektrum Solar Net-Billing;Utilities;") && !it.contains("Utilities;-") })

        // Verify demo cold-water meter triggers silent leak detector and electricity meter has 1 physical swap
        val elecSummary = UtilityMeterEngine.buildMeterSummary(metersWithIds[0], allReadings)
        assertEquals(1, elecSummary.swapCount)
        val waterLeak = UtilityMeterEngine.detectSilentLeakOrStandbyDrift(metersWithIds[3], allReadings)
        assertNotNull("Demo cold water meter should demonstrate a silent leak alert", waterLeak)
    }

    @Test
    fun `parses Shelly Pro EM-50 em1 payload and pins resolved private IPs against DNS rebinding`() {
        val em50Json = """
            {
              "em1:0": { "act_power": 985.5, "voltage": 230.8, "current": 4.3 },
              "em1data:0": { "total_act_energy": 245600.0, "total_act_ret_energy": 88200.0 }
            }
        """.trimIndent()
        val parsed = LanTelemetryBridge.parseShellyGen2Status(em50Json).getOrThrow()
        assertEquals("Shelly Pro EM", parsed.label)
        assertEquals(985.5, parsed.powerW!!, 1e-6)
        assertEquals(245.6, parsed.totalEnergyKwh!!, 1e-6)
        assertEquals(88.2, parsed.exportEnergyKwh!!, 1e-6)

        // Verify IP-pinned connection URL preserves scheme, port, path, and query while eliminating hostname re-lookup
        val pinnedV4 = LanTelemetryBridge.buildPinnedLanUrl(
            URI("http://homeassistant.local:8123/api/states/sensor.grid?fmt=json"),
            InetAddress.getByName("192.168.1.42")
        )
        assertEquals("http://192.168.1.42:8123/api/states/sensor.grid?fmt=json", pinnedV4)

        val pinnedV6 = LanTelemetryBridge.buildPinnedLanUrl(
            URI("http://shelly.local/rpc/Shelly.GetStatus"),
            InetAddress.getByName("fd12:3456:789a::1")
        )
        assertEquals("http://[fd12:3456:789a:0:0:0:0:1]/rpc/Shelly.GetStatus", pinnedV6)
    }
}
