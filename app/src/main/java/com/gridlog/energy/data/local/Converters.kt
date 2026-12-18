package com.gridlog.energy.data.local

import androidx.room.TypeConverter
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.MeterType
import com.gridlog.energy.data.model.ReadingSource
import com.gridlog.energy.data.model.SpotSource

class Converters {
    @TypeConverter
    fun fromMeterType(value: MeterType): String = value.name

    @TypeConverter
    fun toMeterType(value: String): MeterType =
        MeterType.entries.firstOrNull { it.name == value } ?: MeterType.ELECTRICITY_IMPORT

    @TypeConverter
    fun fromReadingSource(value: ReadingSource): String = value.name

    @TypeConverter
    fun toReadingSource(value: String): ReadingSource =
        ReadingSource.entries.firstOrNull { it.name == value } ?: ReadingSource.MANUAL

    @TypeConverter
    fun fromBiddingZone(value: BiddingZone): String = value.name

    @TypeConverter
    fun toBiddingZone(value: String): BiddingZone = BiddingZone.fromCode(value)

    @TypeConverter
    fun fromSpotSource(value: SpotSource): String = value.name

    @TypeConverter
    fun toSpotSource(value: String): SpotSource =
        SpotSource.entries.firstOrNull { it.name == value } ?: SpotSource.SIMULATED
}
