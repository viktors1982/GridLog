package com.gridlog.energy.data.model

enum class AppThemeMode {
    OLED_BLACK,
    DARK,
    LIGHT,
    SYSTEM
}

enum class BiddingZone(
    val apiKey: String,
    val displayName: String,
    val defaultVatPct: Double
) {
    LV("lv", "Latvia (LV)", 21.0),
    LT("lt", "Lithuania (LT)", 21.0),
    EE("ee", "Estonia (EE)", 24.0),
    FI("fi", "Finland (FI)", 25.5);

    fun formattedVatPct(): String =
        if (defaultVatPct % 1.0 == 0.0) "${defaultVatPct.toInt()}%"
        else String.format(java.util.Locale.US, "%.1f%%", defaultVatPct)

    companion object {
        fun fromCode(code: String?): BiddingZone =
            entries.firstOrNull { it.name.equals(code?.trim(), ignoreCase = true) } ?: LV
    }
}

enum class MeterType(
    val defaultUnit: String,
    val isExportCredit: Boolean = false,
    val isWater: Boolean = false,
    val isElectricity: Boolean = false
) {
    ELECTRICITY_IMPORT("kWh", isExportCredit = false, isElectricity = true),
    ELECTRICITY_DUAL_DAY("kWh", isExportCredit = false, isElectricity = true),
    ELECTRICITY_DUAL_NIGHT("kWh", isExportCredit = false, isElectricity = true),
    SOLAR_PV_EXPORT("kWh", isExportCredit = true, isElectricity = true),
    SOLAR_PV_GENERATION("kWh", isExportCredit = false, isElectricity = true),
    COLD_WATER("m³", isWater = true),
    HOT_WATER("m³", isWater = true),
    NATURAL_GAS("m³"),
    HEAT_PUMP_THERMAL("kWh")
}

enum class ReadingSource {
    MANUAL,
    LAN_SHELLY,
    LAN_HA,
    DEMO
}

enum class SpotSource {
    ELERING_API,
    CSV_IMPORT,
    SIMULATED
}

enum class LanDeviceKind {
    SHELLY_GEN2,
    HOME_ASSISTANT
}
