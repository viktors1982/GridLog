package com.gridlog.energy.domain

import com.gridlog.energy.data.model.BiddingZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class NetworkOptInRequiredException(message: String) : SecurityException(message)

/**
 * Keyless Estonian TSO Elering HTTPS API Client (`https://dashboard.elering.ee/api/nps/price`).
 * Serves Nord Pool day-ahead spot prices for LV, LT, EE, FI without any API key or account.
 *
 * Strictly gated behind explicit user opt-in (`eleringApiOptIn == true`, OFF by default).
 * Hardcodes HTTPS host `dashboard.elering.ee`, disables redirects, and caps payload size.
 */
object EleringSpotClient {

    private const val BASE_ENDPOINT = "https://dashboard.elering.ee/api/nps/price"
    private const val MAX_RESPONSE_BYTES = 2 * 1024 * 1024 // 2 MB cap
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000

    fun buildRequestUrl(startUtc: Instant, endUtc: Instant): String {
        val startIso = DateTimeFormatter.ISO_INSTANT.format(startUtc)
        val endIso = DateTimeFormatter.ISO_INSTANT.format(endUtc)
        val encStart = URLEncoder.encode(startIso, StandardCharsets.UTF_8.name())
        val encEnd = URLEncoder.encode(endIso, StandardCharsets.UTF_8.name())
        return "$BASE_ENDPOINT?start=$encStart&end=$encEnd"
    }

    suspend fun fetchDayAheadPrices(
        zone: BiddingZone,
        isOptInEnabled: Boolean,
        todayUtc: LocalDate = LocalDate.now(ZoneOffset.UTC)
    ): Result<SpotParseResult> = withContext(Dispatchers.IO) {
        if (!isOptInEnabled) {
            return@withContext Result.failure(
                NetworkOptInRequiredException("Elering Spot API is disabled. Enable opt-in in LAN & Settings first.")
            )
        }

        val startUtc = todayUtc.atStartOfDay(ZoneOffset.UTC).minusHours(3).toInstant()
        val endUtc = todayUtc.plusDays(2).atStartOfDay(ZoneOffset.UTC).minusSeconds(1).toInstant()
        val urlString = buildRequestUrl(startUtc, endUtc)

        runCatching {
            val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "GridLog/1.0.0 (Android; Offline-First Opt-In)")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    throw IOException("Elering API returned HTTP $code")
                }
                val bytes = conn.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    val out = java.io.ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val n = input.read(buffer)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_RESPONSE_BYTES) {
                            throw IOException("Elering response exceeded 2 MB safety cap")
                        }
                        out.write(buffer, 0, n)
                    }
                    out.toByteArray()
                }
                val rawJson = String(bytes, StandardCharsets.UTF_8)
                val parsed = SpotTariffEngine.parseEleringJson(rawJson, zone)
                if (parsed.slots.isEmpty()) {
                    throw IOException(parsed.warnings.firstOrNull() ?: "No spot slots returned for ${zone.name}")
                }
                parsed
            } finally {
                conn.disconnect()
            }
        }
    }
}
