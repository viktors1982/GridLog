package com.gridlog.energy.data.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gridlog.energy.data.model.AppThemeMode
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.LanDeviceKind
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.gridLogDataStore: DataStore<Preferences> by preferencesDataStore(name = "gridlog_settings")

data class GridLogSettings(
    val themeMode: AppThemeMode = AppThemeMode.OLED_BLACK,
    val biddingZone: BiddingZone = BiddingZone.LV,
    val vatRatePct: Double = 21.0,
    val distributionEurPerKwh: Double = 0.042,
    val supplierMarginEurPerKwh: Double = 0.005,
    val fixedMonthlyFeeEur: Double = 5.50,
    val applyVatToNegativeSpot: Boolean = true,
    val windowDurationMinutes: Int = 120,
    val windowLoadKw: Double = 2.0,
    // Strictly OFF by default (Offline-First privacy model)
    val eleringApiOptIn: Boolean = false,
    val lanBridgeOptIn: Boolean = false,
    val lanDeviceKind: LanDeviceKind = LanDeviceKind.SHELLY_GEN2,
    val lanDeviceUrl: String = "http://192.168.1.50/rpc/Shelly.GetStatus",
    val lanHaToken: String = "",
    val automationBroadcastsOptIn: Boolean = false,
    // Solar PV Riga defaults
    val solarLatDeg: Double = 56.9496,
    val solarLonDeg: Double = 24.1052,
    val solarTiltDeg: Double = 35.0,
    val solarAzimuthDeg: Double = 180.0,
    val solarPeakKwp: Double = 8.0,
    val solarSystemLossPct: Double = 14.0,
    val solarExportFeedInEurPerKwh: Double = 0.068,
    val solarEstimatedSelfConsPct: Double = 38.0,
    // Heat Pump & HDD defaults
    val hddBaseTempC: Double = 18.0,
    val gasPriceEurPerM3: Double = 0.78,
    val gasCalorificKwhPerM3: Double = 10.55,
    val gasBoilerEfficiencyPct: Double = 92.0,
    val districtHeatEurPerMwh: Double = 83.0,
    val electricityTariffEurPerKwh: Double = 0.175,
    val annualThermalDemandKwh: Double = 12000.0
)

class SettingsRepository(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val BIDDING_ZONE = stringPreferencesKey("bidding_zone")
        val VAT_RATE_PCT = doublePreferencesKey("vat_rate_pct")
        val DIST_EUR_KWH = doublePreferencesKey("dist_eur_kwh")
        val MARGIN_EUR_KWH = doublePreferencesKey("margin_eur_kwh")
        val FIXED_MONTHLY_EUR = doublePreferencesKey("fixed_monthly_eur")
        val VAT_ON_NEG_SPOT = booleanPreferencesKey("vat_on_neg_spot")
        val WINDOW_DURATION_MIN = intPreferencesKey("window_duration_min")
        val WINDOW_LOAD_KW = doublePreferencesKey("window_load_kw")

        val ELERING_OPT_IN = booleanPreferencesKey("elering_opt_in")
        val LAN_BRIDGE_OPT_IN = booleanPreferencesKey("lan_bridge_opt_in")
        val LAN_DEVICE_KIND = stringPreferencesKey("lan_device_kind")
        val LAN_DEVICE_URL = stringPreferencesKey("lan_device_url")
        val LAN_HA_TOKEN = stringPreferencesKey("lan_ha_token")
        val AUTOMATION_BROADCASTS_OPT_IN = booleanPreferencesKey("automation_broadcasts_opt_in")

        val SOLAR_LAT = doublePreferencesKey("solar_lat")
        val SOLAR_LON = doublePreferencesKey("solar_lon")
        val SOLAR_TILT = doublePreferencesKey("solar_tilt")
        val SOLAR_AZIMUTH = doublePreferencesKey("solar_azimuth")
        val SOLAR_PEAK_KWP = doublePreferencesKey("solar_peak_kwp")
        val SOLAR_LOSS_PCT = doublePreferencesKey("solar_loss_pct")
        val SOLAR_EXPORT_TARIFF = doublePreferencesKey("solar_export_tariff")
        val SOLAR_EST_SELF_CONS_PCT = doublePreferencesKey("solar_est_self_cons_pct")

        val HDD_BASE_TEMP = doublePreferencesKey("hdd_base_temp")
        val GAS_PRICE_M3 = doublePreferencesKey("gas_price_m3")
        val GAS_CALORIFIC = doublePreferencesKey("gas_calorific")
        val GAS_EFFICIENCY = doublePreferencesKey("gas_efficiency")
        val DISTRICT_HEAT_MWH = doublePreferencesKey("district_heat_mwh")
        val ELEC_TARIFF = doublePreferencesKey("elec_tariff")
        val ANNUAL_THERMAL_KWH = doublePreferencesKey("annual_thermal_kwh")
    }

    val settingsFlow: Flow<GridLogSettings> = context.gridLogDataStore.data.map { p ->
        GridLogSettings(
            themeMode = AppThemeMode.entries.firstOrNull { it.name == p[Keys.THEME_MODE] }
                ?: AppThemeMode.OLED_BLACK,
            biddingZone = BiddingZone.fromCode(p[Keys.BIDDING_ZONE]),
            vatRatePct = p[Keys.VAT_RATE_PCT] ?: 21.0,
            distributionEurPerKwh = p[Keys.DIST_EUR_KWH] ?: 0.042,
            supplierMarginEurPerKwh = p[Keys.MARGIN_EUR_KWH] ?: 0.005,
            fixedMonthlyFeeEur = p[Keys.FIXED_MONTHLY_EUR] ?: 5.50,
            applyVatToNegativeSpot = p[Keys.VAT_ON_NEG_SPOT] ?: true,
            windowDurationMinutes = (p[Keys.WINDOW_DURATION_MIN] ?: 120).coerceIn(15, 720),
            windowLoadKw = (p[Keys.WINDOW_LOAD_KW] ?: 2.0).coerceIn(0.1, 22.0),
            eleringApiOptIn = p[Keys.ELERING_OPT_IN] ?: false,
            lanBridgeOptIn = p[Keys.LAN_BRIDGE_OPT_IN] ?: false,
            lanDeviceKind = LanDeviceKind.entries.firstOrNull { it.name == p[Keys.LAN_DEVICE_KIND] }
                ?: LanDeviceKind.SHELLY_GEN2,
            lanDeviceUrl = p[Keys.LAN_DEVICE_URL] ?: "http://192.168.1.50/rpc/Shelly.GetStatus",
            lanHaToken = p[Keys.LAN_HA_TOKEN] ?: "",
            automationBroadcastsOptIn = p[Keys.AUTOMATION_BROADCASTS_OPT_IN] ?: false,
            solarLatDeg = p[Keys.SOLAR_LAT] ?: 56.9496,
            solarLonDeg = p[Keys.SOLAR_LON] ?: 24.1052,
            solarTiltDeg = p[Keys.SOLAR_TILT] ?: 35.0,
            solarAzimuthDeg = p[Keys.SOLAR_AZIMUTH] ?: 180.0,
            solarPeakKwp = p[Keys.SOLAR_PEAK_KWP] ?: 8.0,
            solarSystemLossPct = p[Keys.SOLAR_LOSS_PCT] ?: 14.0,
            solarExportFeedInEurPerKwh = p[Keys.SOLAR_EXPORT_TARIFF] ?: 0.068,
            solarEstimatedSelfConsPct = (p[Keys.SOLAR_EST_SELF_CONS_PCT] ?: 38.0).coerceIn(0.0, 95.0),
            hddBaseTempC = p[Keys.HDD_BASE_TEMP] ?: 18.0,
            gasPriceEurPerM3 = p[Keys.GAS_PRICE_M3] ?: 0.78,
            gasCalorificKwhPerM3 = p[Keys.GAS_CALORIFIC] ?: 10.55,
            gasBoilerEfficiencyPct = p[Keys.GAS_EFFICIENCY] ?: 92.0,
            districtHeatEurPerMwh = p[Keys.DISTRICT_HEAT_MWH] ?: 83.0,
            electricityTariffEurPerKwh = p[Keys.ELEC_TARIFF] ?: 0.175,
            annualThermalDemandKwh = p[Keys.ANNUAL_THERMAL_KWH] ?: 12000.0
        )
    }

    suspend fun getSnapshot(): GridLogSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: AppThemeMode) {
        context.gridLogDataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setBiddingZone(zone: BiddingZone, syncDefaultVat: Boolean = true) {
        context.gridLogDataStore.edit {
            it[Keys.BIDDING_ZONE] = zone.name
            if (syncDefaultVat) {
                it[Keys.VAT_RATE_PCT] = zone.defaultVatPct
            }
        }
    }

    suspend fun updateTariffConfig(
        vatRatePct: Double,
        distributionEurPerKwh: Double,
        supplierMarginEurPerKwh: Double,
        fixedMonthlyFeeEur: Double,
        applyVatToNegativeSpot: Boolean
    ) {
        context.gridLogDataStore.edit {
            it[Keys.VAT_RATE_PCT] = vatRatePct.coerceIn(0.0, 50.0)
            it[Keys.DIST_EUR_KWH] = distributionEurPerKwh.coerceIn(0.0, 2.0)
            it[Keys.MARGIN_EUR_KWH] = supplierMarginEurPerKwh.coerceIn(-0.5, 2.0)
            it[Keys.FIXED_MONTHLY_EUR] = fixedMonthlyFeeEur.coerceIn(0.0, 500.0)
            it[Keys.VAT_ON_NEG_SPOT] = applyVatToNegativeSpot
        }
    }

    suspend fun updateWindowConfig(durationMinutes: Int, loadKw: Double) {
        context.gridLogDataStore.edit {
            it[Keys.WINDOW_DURATION_MIN] = durationMinutes.coerceIn(15, 720)
            it[Keys.WINDOW_LOAD_KW] = loadKw.coerceIn(0.1, 22.0)
        }
    }

    suspend fun setEleringApiOptIn(enabled: Boolean) {
        context.gridLogDataStore.edit { it[Keys.ELERING_OPT_IN] = enabled }
    }

    suspend fun setLanBridgeOptIn(enabled: Boolean) {
        context.gridLogDataStore.edit { it[Keys.LAN_BRIDGE_OPT_IN] = enabled }
    }

    suspend fun updateLanConfig(kind: LanDeviceKind, url: String, haToken: String) {
        context.gridLogDataStore.edit {
            it[Keys.LAN_DEVICE_KIND] = kind.name
            it[Keys.LAN_DEVICE_URL] = url.trim()
            it[Keys.LAN_HA_TOKEN] = haToken.trim()
        }
    }

    suspend fun setAutomationBroadcastsOptIn(enabled: Boolean) {
        context.gridLogDataStore.edit { it[Keys.AUTOMATION_BROADCASTS_OPT_IN] = enabled }
    }

    suspend fun updateSolarConfig(
        latDeg: Double,
        lonDeg: Double,
        tiltDeg: Double,
        azimuthDeg: Double,
        peakKwp: Double,
        systemLossPct: Double,
        exportFeedInEurPerKwh: Double,
        estimatedSelfConsPct: Double = 38.0
    ) {
        context.gridLogDataStore.edit {
            it[Keys.SOLAR_LAT] = latDeg.coerceIn(-66.0, 66.5)
            it[Keys.SOLAR_LON] = lonDeg.coerceIn(-180.0, 180.0)
            it[Keys.SOLAR_TILT] = tiltDeg.coerceIn(0.0, 90.0)
            it[Keys.SOLAR_AZIMUTH] = ((azimuthDeg % 360.0) + 360.0) % 360.0
            it[Keys.SOLAR_PEAK_KWP] = peakKwp.coerceIn(0.1, 250.0)
            it[Keys.SOLAR_LOSS_PCT] = systemLossPct.coerceIn(0.0, 60.0)
            it[Keys.SOLAR_EXPORT_TARIFF] = exportFeedInEurPerKwh.coerceIn(0.0, 2.0)
            it[Keys.SOLAR_EST_SELF_CONS_PCT] = estimatedSelfConsPct.coerceIn(0.0, 95.0)
        }
    }

    suspend fun updateHeatingTariffs(
        hddBaseTempC: Double,
        gasPriceEurPerM3: Double,
        gasCalorificKwhPerM3: Double,
        gasBoilerEfficiencyPct: Double,
        districtHeatEurPerMwh: Double,
        electricityTariffEurPerKwh: Double,
        annualThermalDemandKwh: Double
    ) {
        context.gridLogDataStore.edit {
            it[Keys.HDD_BASE_TEMP] = hddBaseTempC.coerceIn(10.0, 25.0)
            it[Keys.GAS_PRICE_M3] = gasPriceEurPerM3.coerceIn(0.01, 10.0)
            it[Keys.GAS_CALORIFIC] = gasCalorificKwhPerM3.coerceIn(5.0, 15.0)
            it[Keys.GAS_EFFICIENCY] = gasBoilerEfficiencyPct.coerceIn(50.0, 105.0)
            it[Keys.DISTRICT_HEAT_MWH] = districtHeatEurPerMwh.coerceIn(1.0, 500.0)
            it[Keys.ELEC_TARIFF] = electricityTariffEurPerKwh.coerceIn(0.01, 2.0)
            it[Keys.ANNUAL_THERMAL_KWH] = annualThermalDemandKwh.coerceIn(500.0, 100_000.0)
        }
    }
}
