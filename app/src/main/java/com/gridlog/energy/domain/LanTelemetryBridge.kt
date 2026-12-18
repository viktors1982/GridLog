package com.gridlog.energy.domain

import com.gridlog.energy.data.local.MeterEntity
import com.gridlog.energy.data.local.MeterReadingEntity
import com.gridlog.energy.data.model.LanDeviceKind
import com.gridlog.energy.data.model.MeterType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.net.URI
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class LanUrlValidation(
    val isAllowed: Boolean,
    val normalizedUrl: String,
    val host: String,
    val reason: String
)

data class LanTelemetrySnapshot(
    val deviceKind: LanDeviceKind,
    val label: String,
    val powerW: Double?,
    val totalEnergyKwh: Double?,
    val exportEnergyKwh: Double? = null,
    val voltageV: Double? = null,
    val currentA: Double? = null,
    val temperatureC: Double? = null,
    val unitRaw: String = ""
)

/**
 * Pure-Kotlin Opt-In Local LAN Telemetry Bridge + Offline LedgerLog CSV Synergy Exporter:
 * - Strict RFC1918 (10/8, 172.16/12, 192.168/16), Link-Local (169.254/16 excl. 169.254.169.254),
 *   IPv6 ULA/Link-Local (fc00::/7, fe80::/10) & `.local` mDNS host validator — blocks ALL public
 *   internet hosts, loopback/localhost, cloud metadata IPs, non-HTTP schemes, and DNS rebinding!
 * - Parsers for Shelly Gen2/3 (`/rpc/Shelly.GetStatus`: switch:0, pm1:0, em:0 + emdata:0)
 *   and Home Assistant local REST sensors (`/api/states/<entity_id>`).
 * - Offline Baltic-format `LedgerLog` CSV export (`Date;Counterparty;Category;Amount;Currency;Description`).
 */
object LanTelemetryBridge {

    private const val MAX_LAN_RESPONSE_BYTES = 512 * 1024 // 512 KB cap
    private const val CONNECT_TIMEOUT_MS = 5_000
    private const val READ_TIMEOUT_MS = 7_000

    private val ipv4LiteralRegex = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")
    private val mdnsLocalRegex = Regex("""^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)*\.local$""")

    /**
     * Syntactic & RFC1918 / `.local` allowlist validation (SSRF guard).
     * Rejects public IPs, public internet domains, loopback/localhost, metadata IP, and non-HTTP schemes.
     */
    fun validateLanUrl(rawUrl: String): LanUrlValidation {
        val trimmed = rawUrl.trim()
        if (trimmed.isEmpty()) {
            return LanUrlValidation(false, "", "", "URL is empty")
        }
        val uri = runCatching { URI(trimmed) }.getOrNull()
            ?: return LanUrlValidation(false, trimmed, "", "Malformed URL syntax")

        val scheme = uri.scheme?.lowercase(Locale.ROOT).orEmpty()
        if (scheme != "http" && scheme != "https") {
            return LanUrlValidation(false, trimmed, "", "Only http:// or https:// schemes are permitted")
        }
        if (!uri.rawUserInfo.isNullOrBlank()) {
            return LanUrlValidation(false, trimmed, "", "Embedded credentials in URL are not permitted")
        }
        val rawHost = uri.host?.trim()?.removePrefix("[")?.removeSuffix("]")?.lowercase(Locale.ROOT).orEmpty()
        if (rawHost.isEmpty()) {
            return LanUrlValidation(false, trimmed, "", "Missing host in URL")
        }
        if (rawHost == "localhost" || rawHost.endsWith(".localhost")) {
            return LanUrlValidation(false, trimmed, rawHost, "Loopback host '$rawHost' is blocked")
        }

        // Check IPv4 literal (reject leading zeros to prevent octal IPv4 SSRF confusion like 010.0.0.1 -> 8.0.0.1)
        val ipv4Match = ipv4LiteralRegex.matchEntire(rawHost)
        if (ipv4Match != null) {
            val octetStrings = (1..4).map { ipv4Match.groupValues[it] }
            if (octetStrings.any { it.length > 1 && it.startsWith("0") }) {
                return LanUrlValidation(false, trimmed, rawHost, "Leading-zero (octal) IPv4 '$rawHost' is blocked")
            }
            val octets = octetStrings.map { it.toIntOrNull() ?: -1 }
            if (octets.any { it !in 0..255 }) {
                return LanUrlValidation(false, trimmed, rawHost, "Invalid IPv4 address")
            }
            return if (isAllowedPrivateIpv4(octets[0], octets[1], octets[2], octets[3])) {
                LanUrlValidation(true, trimmed, rawHost, "Valid RFC1918 / Link-Local LAN IPv4")
            } else {
                LanUrlValidation(false, trimmed, rawHost, "Public, loopback, or metadata IPv4 '$rawHost' is blocked")
            }
        }

        // Check IPv6 literal
        if (rawHost.contains(':')) {
            val addr = runCatching { InetAddress.getByName(rawHost) }.getOrNull()
            return if (addr != null && isAllowedPrivateInetAddress(addr)) {
                LanUrlValidation(true, trimmed, rawHost, "Valid LAN IPv6 ULA/Link-Local")
            } else {
                LanUrlValidation(false, trimmed, rawHost, "Public or loopback IPv6 '$rawHost' is blocked")
            }
        }

        // Allow strictly `.local` mDNS hostnames (no trailing public TLD!)
        if (mdnsLocalRegex.matches(rawHost)) {
            return LanUrlValidation(true, trimmed, rawHost, "Valid .local mDNS LAN host")
        }

        return LanUrlValidation(
            false,
            trimmed,
            rawHost,
            "Host '$rawHost' is not a private RFC1918 IP or .local LAN hostname"
        )
    }

    internal fun isAllowedPrivateIpv4(a: Int, b: Int, c: Int, d: Int): Boolean {
        // Explicitly reject cloud metadata endpoint 169.254.169.254
        if (a == 169 && b == 254 && c == 169 && d == 254) return false
        return when {
            a == 10 -> true                           // 10.0.0.0/8 (RFC1918)
            a == 172 && b in 16..31 -> true           // 172.16.0.0/12 (RFC1918)
            a == 192 && b == 168 -> true              // 192.168.0.0/16 (RFC1918)
            a == 169 && b == 254 -> true              // 169.254.0.0/16 (RFC3927 Link-Local)
            else -> false
        }
    }

    internal fun isAllowedPrivateInetAddress(addr: InetAddress): Boolean {
        if (addr.isLoopbackAddress || addr.isAnyLocalAddress || addr.isMulticastAddress) return false
        return when (addr) {
            is Inet4Address -> {
                val b = addr.address
                isAllowedPrivateIpv4(
                    b[0].toInt() and 0xFF,
                    b[1].toInt() and 0xFF,
                    b[2].toInt() and 0xFF,
                    b[3].toInt() and 0xFF
                )
            }
            is Inet6Address -> {
                val b = addr.address
                val b0 = b[0].toInt() and 0xFF
                val b1 = b[1].toInt() and 0xFF
                val isUla = (b0 and 0xFE) == 0xFC                // fc00::/7
                val isLinkLocal = b0 == 0xFE && (b1 and 0xC0) == 0x80 // fe80::/10
                isUla || isLinkLocal
            }
            else -> false
        }
    }

    /**
     * Parses Shelly Gen2/3 `/rpc/Shelly.GetStatus` JSON payload.
     * Supports `switch:0`, `pm1:0`, and 3-phase `em:0` + `emdata:0` (Shelly Pro 3EM).
     */
    fun parseShellyGen2Status(rawJson: String): Result<LanTelemetrySnapshot> = runCatching {
        val root = JSONObject(rawJson)

        // 1) Shelly Pro 3EM (`em:0` + `emdata:0`)
        val em0 = root.optJSONObject("em:0")
        val emData0 = root.optJSONObject("emdata:0")
        if (em0 != null || emData0 != null) {
            val totalPower = em0?.optDouble("total_act_power", Double.NaN)?.takeIf { !it.isNaN() }
                ?: run {
                    val a = em0?.optDouble("a_act_power", 0.0) ?: 0.0
                    val b = em0?.optDouble("b_act_power", 0.0) ?: 0.0
                    val c = em0?.optDouble("c_act_power", 0.0) ?: 0.0
                    if (em0 != null) a + b + c else null
                }
            val totalActWh = emData0?.optDouble("total_act", Double.NaN)?.takeIf { !it.isNaN() }
            val totalRetWh = emData0?.optDouble("total_act_ret", Double.NaN)?.takeIf { !it.isNaN() }
            val vA = em0?.optDouble("a_voltage", Double.NaN)?.takeIf { !it.isNaN() }
            val totalCur = em0?.optDouble("total_current", Double.NaN)?.takeIf { !it.isNaN() }

            return@runCatching LanTelemetrySnapshot(
                deviceKind = LanDeviceKind.SHELLY_GEN2,
                label = "Shelly Pro 3EM",
                powerW = totalPower,
                totalEnergyKwh = totalActWh?.div(1000.0),
                exportEnergyKwh = totalRetWh?.div(1000.0),
                voltageV = vA,
                currentA = totalCur,
                unitRaw = "W / kWh"
            )
        }

        // 2) Single-phase Shelly Pro EM-50 (`em1:0` + `em1data:0`)
        val em1 = root.optJSONObject("em1:0")
        val em1Data = root.optJSONObject("em1data:0")
        if (em1 != null || em1Data != null) {
            val powerW = em1?.optDouble("act_power", Double.NaN)?.takeIf { !it.isNaN() }
            val totalActWh = em1Data?.optDouble("total_act_energy", Double.NaN)?.takeIf { !it.isNaN() }
            val totalRetWh = em1Data?.optDouble("total_act_ret_energy", Double.NaN)?.takeIf { !it.isNaN() }
            val voltage = em1?.optDouble("voltage", Double.NaN)?.takeIf { !it.isNaN() }
            val current = em1?.optDouble("current", Double.NaN)?.takeIf { !it.isNaN() }

            if (powerW != null || totalActWh != null) {
                return@runCatching LanTelemetrySnapshot(
                    deviceKind = LanDeviceKind.SHELLY_GEN2,
                    label = "Shelly Pro EM",
                    powerW = powerW,
                    totalEnergyKwh = totalActWh?.div(1000.0),
                    exportEnergyKwh = totalRetWh?.div(1000.0),
                    voltageV = voltage,
                    currentA = current,
                    unitRaw = "W / kWh"
                )
            }
        }

        // 3) Single-phase Shelly Plus 1PM / PM Mini / Pro 1PM (`switch:0` or `pm1:0`)
        val blockKey = listOf("switch:0", "pm1:0", "cover:0").firstOrNull { root.has(it) }
            ?: root.keys().asSequence().firstOrNull { it.startsWith("switch:") || it.startsWith("pm1:") }
            ?: throw IllegalArgumentException("No Shelly switch:0, pm1:0, or em:0 telemetry block found")

        val block = root.getJSONObject(blockKey)
        val apower = block.optDouble("apower", Double.NaN).takeIf { !it.isNaN() }
        val aenergy = block.optJSONObject("aenergy")
        val totalWh = aenergy?.optDouble("total", Double.NaN)?.takeIf { !it.isNaN() }
        val voltage = block.optDouble("voltage", Double.NaN).takeIf { !it.isNaN() }
        val current = block.optDouble("current", Double.NaN).takeIf { !it.isNaN() }
        val tempC = block.optJSONObject("temperature")?.optDouble("tC", Double.NaN)?.takeIf { !it.isNaN() }

        if (apower == null && totalWh == null) {
            throw IllegalArgumentException("Shelly '$blockKey' missing apower and aenergy.total")
        }

        LanTelemetrySnapshot(
            deviceKind = LanDeviceKind.SHELLY_GEN2,
            label = "Shelly ($blockKey)",
            powerW = apower,
            totalEnergyKwh = totalWh?.div(1000.0),
            voltageV = voltage,
            currentA = current,
            temperatureC = tempC,
            unitRaw = "W / Wh"
        )
    }

    /**
     * Parses Home Assistant local REST API sensor JSON (`/api/states/<entity_id>`).
     * Gracefully normalizes W / kW / Wh / kWh / m³ and rejects unavailable/unknown states.
     */
    fun parseHomeAssistantState(rawJson: String): Result<LanTelemetrySnapshot> = runCatching {
        val root = JSONObject(rawJson)
        val entityId = root.optString("entity_id", "").ifBlank { "sensor.energy" }
        val stateRaw = root.optString("state", "").trim()
        if (stateRaw.isEmpty() || stateRaw.equals("unavailable", true) || stateRaw.equals("unknown", true)) {
            throw IllegalArgumentException("Home Assistant entity '$entityId' state is '$stateRaw'")
        }
        val value = stateRaw.replace(',', '.').toDoubleOrNull()
            ?: throw IllegalArgumentException("Non-numeric Home Assistant state '$stateRaw'")

        val attrs = root.optJSONObject("attributes")
        val friendlyName = attrs?.optString("friendly_name", "")?.ifBlank { entityId } ?: entityId
        val unit = attrs?.optString("unit_of_measurement", "")?.trim().orEmpty()
        val unitLower = unit.lowercase(Locale.ROOT)

        var powerW: Double? = null
        var energyKwh: Double? = null
        when (unitLower) {
            "w", "watt", "watts" -> powerW = value
            "kw" -> powerW = value * 1000.0
            "wh" -> energyKwh = value / 1000.0
            "kwh" -> energyKwh = value
            "mwh" -> energyKwh = value * 1000.0
            else -> {
                val devClass = attrs?.optString("device_class", "")?.lowercase(Locale.ROOT).orEmpty()
                if (devClass == "power") powerW = value else energyKwh = value
            }
        }

        LanTelemetrySnapshot(
            deviceKind = LanDeviceKind.HOME_ASSISTANT,
            label = friendlyName,
            powerW = powerW,
            totalEnergyKwh = energyKwh,
            unitRaw = unit.ifBlank { "units" }
        )
    }

    /**
     * Strictly opt-in local LAN poll. Verifies:
     * 1) `isLanOptInEnabled == true`
     * 2) Syntactic RFC1918 / `.local` validation
     * 3) Post-DNS-resolution private IP check on EVERY resolved address (blocks DNS rebinding!)
     * 4) Disables HTTP redirects (`instanceFollowRedirects = false`)
     */
    suspend fun pollLanDevice(
        urlString: String,
        kind: LanDeviceKind,
        isLanOptInEnabled: Boolean,
        haBearerToken: String = ""
    ): Result<LanTelemetrySnapshot> = withContext(Dispatchers.IO) {
        if (!isLanOptInEnabled) {
            return@withContext Result.failure(
                NetworkOptInRequiredException("Local LAN Bridge is disabled. Enable opt-in in LAN & Settings first.")
            )
        }
        val validation = validateLanUrl(urlString)
        if (!validation.isAllowed) {
            return@withContext Result.failure(SecurityException("Blocked LAN URL: ${validation.reason}"))
        }

        runCatching {
            val resolved = InetAddress.getAllByName(validation.host)
            if (resolved.isEmpty() || resolved.any { !isAllowedPrivateInetAddress(it) }) {
                throw SecurityException("DNS resolution for '${validation.host}' returned a non-LAN address — blocked!")
            }

            // Pin the validated private IP directly into the connection URL so a second DNS lookup
            // cannot rebind `.local` to a public address (eliminates DNS-rebinding TOCTOU).
            val parsedUri = URI(validation.normalizedUrl)
            val pinnedAddr = resolved.first()
            val pinnedUrl = buildPinnedLanUrl(parsedUri, pinnedAddr)
            val hostHeader = if (parsedUri.port >= 0) "${validation.host}:${parsedUri.port}" else validation.host

            val conn = (URL(pinnedUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Host", hostHeader)
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "GridLog/1.0.0 (Local-LAN-Only)")
                if (kind == LanDeviceKind.HOME_ASSISTANT && haBearerToken.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${haBearerToken.trim()}")
                }
                if (this is HttpsURLConnection && validation.host.endsWith(".local")) {
                    sslSocketFactory = createSniSocketFactory(validation.host)
                    setHostnameVerifier { _, session ->
                        HttpsURLConnection.getDefaultHostnameVerifier().verify(validation.host, session)
                    }
                }
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IOException("LAN device returned HTTP $code")
                }
                val bytes = conn.inputStream.use { input ->
                    val buf = ByteArray(4096)
                    val out = ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_LAN_RESPONSE_BYTES) {
                            throw IOException("LAN response exceeded 512 KB cap")
                        }
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                }
                val raw = String(bytes, StandardCharsets.UTF_8)
                when (kind) {
                    LanDeviceKind.SHELLY_GEN2 -> parseShellyGen2Status(raw).getOrThrow()
                    LanDeviceKind.HOME_ASSISTANT -> parseHomeAssistantState(raw).getOrThrow()
                }
            } finally {
                conn.disconnect()
            }
        }
    }

    internal fun buildPinnedLanUrl(uri: URI, resolvedAddr: InetAddress): String {
        val rawIp = resolvedAddr.hostAddress?.substringBefore('%')
            ?: throw SecurityException("Resolved LAN address has no literal hostAddress")
        val authorityHost = if (resolvedAddr is Inet6Address) "[$rawIp]" else rawIp
        val portPart = if (uri.port >= 0) ":${uri.port}" else ""
        val pathPart = uri.rawPath.orEmpty().ifEmpty { "/" }
        val queryPart = uri.rawQuery?.let { "?$it" }.orEmpty()
        return "${uri.scheme.lowercase(Locale.ROOT)}://$authorityHost$portPart$pathPart$queryPart"
    }

    private fun createSniSocketFactory(sniHost: String): SSLSocketFactory {
        val delegate = SSLSocketFactory.getDefault() as SSLSocketFactory
        return object : SSLSocketFactory() {
            private fun applySni(socket: Socket): Socket {
                if (socket is SSLSocket) {
                    val params = socket.sslParameters
                    params.serverNames = listOf(SNIHostName(sniHost))
                    socket.sslParameters = params
                }
                return socket
            }

            override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
            override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites
            override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
                applySni(delegate.createSocket(s, sniHost, port, autoClose))
            override fun createSocket(host: String, port: Int): Socket =
                applySni(delegate.createSocket(host, port))
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
                applySni(delegate.createSocket(host, port, localHost, localPort))
            override fun createSocket(host: InetAddress, port: Int): Socket =
                applySni(delegate.createSocket(host, port))
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
                applySni(delegate.createSocket(address, port, localAddress, localPort))
        }
    }

    /**
     * Generates a clean Baltic-format CSV directly importable into `LedgerLog` (`BankImportEngine.parseCsv`):
     * `Date;Counterparty;Category;Amount;Currency;Description`
     * - Expenses are signed negative (`-84.50`), Solar PV export credits positive (`22.40`).
     * - Counterparties match Baltic utility providers so `LedgerLog` auto-categorizes them as `utilities`.
     */
    fun exportLedgerLogCsv(
        meters: List<MeterEntity>,
        readings: List<MeterReadingEntity>,
        currency: String = "EUR"
    ): String {
        val sb = StringBuilder()
        sb.appendLine("Date;Counterparty;Category;Amount;Currency;Description")

        val rows = mutableListOf<Triple<String, String, String>>() // sortKey, date, csvLine
        for (meter in meters) {
            if (meter.type == MeterType.SOLAR_PV_GENERATION) continue
            val deltas = UtilityMeterEngine.computeConsumptionDeltas(meter, readings)
            val byMonth = deltas.groupBy { it.currentReading.dateIso.take(7) }
            for ((ym, monthDeltas) in byMonth) {
                if (ym.length != 7) continue
                val totalUnits = monthDeltas.sumOf { it.consumptionUnits }
                val varCost = monthDeltas.sumOf { it.variableCostEur }
                val fixed = if (meter.isActive) meter.fixedMonthlyEur else 0.0
                val totalCost = varCost + fixed
                if (kotlin.math.abs(totalCost) < 0.005) continue

                // LedgerLog convention: negative = EXPENSE, positive = INCOME (solar credit)
                val signedLedgerAmount = -totalCost
                val lastDate = monthDeltas.maxOf { it.currentReading.dateIso }
                val counterparty = defaultBalticCounterparty(meter.type)
                val desc = "${meter.propertyName} · ${meter.name} ($ym: ${String.format(Locale.US, "%.2f", totalUnits)} ${meter.unit})"
                val amtStr = String.format(Locale.US, "%.2f", signedLedgerAmount)

                val line = listOf(
                    UtilityMeterEngine.csvSafe(lastDate),
                    UtilityMeterEngine.csvSafe(counterparty),
                    "Utilities",
                    amtStr,
                    currency.uppercase(Locale.ROOT),
                    UtilityMeterEngine.csvSafe(desc)
                ).joinToString(";")
                rows.add(Triple("$lastDate-${meter.id}", lastDate, line))
            }
        }

        rows.sortedBy { it.first }.forEach { sb.appendLine(it.third) }
        return sb.toString()
    }

    private fun defaultBalticCounterparty(type: MeterType): String = when (type) {
        MeterType.ELECTRICITY_IMPORT,
        MeterType.ELECTRICITY_DUAL_DAY,
        MeterType.ELECTRICITY_DUAL_NIGHT -> "Latvenergo / Elektrum"
        MeterType.SOLAR_PV_EXPORT -> "Elektrum Solar Net-Billing"
        MeterType.SOLAR_PV_GENERATION -> "Solar PV Inverter Generation"
        MeterType.COLD_WATER, MeterType.HOT_WATER -> "Rīgas ūdens"
        MeterType.NATURAL_GAS -> "Latvijas Gāze"
        MeterType.HEAT_PUMP_THERMAL -> "Heat Pump Thermal Utility"
    }
}
