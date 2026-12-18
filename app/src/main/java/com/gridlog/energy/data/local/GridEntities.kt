package com.gridlog.energy.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.MeterType
import com.gridlog.energy.data.model.ReadingSource
import com.gridlog.energy.data.model.SpotSource

@Entity(
    tableName = "meters",
    indices = [Index(value = ["propertyName", "name"])]
)
data class MeterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val propertyName: String = "Home",
    val name: String,
    val serialNumber: String = "",
    val type: MeterType,
    val unit: String = type.defaultUnit,
    /** Number of integer odometer dial digits (e.g. 5 for 00000-99999); 0 = non-wrapping digital meter. */
    val dialDigits: Int = 5,
    val unitPriceEur: Double = 0.175,
    val fixedMonthlyEur: Double = 0.0,
    val isActive: Boolean = true,
    val createdAtMs: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "meter_readings",
    foreignKeys = [
        ForeignKey(
            entity = MeterEntity::class,
            parentColumns = ["id"],
            childColumns = ["meterId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [
        Index(value = ["meterId", "timestampMs"]),
        Index(value = ["dateIso"])
    ]
)
data class MeterReadingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val meterId: Long,
    val timestampMs: Long,
    val dateIso: String,
    val readingValue: Double,
    val isMeterSwap: Boolean = false,
    /** When isMeterSwap == true, records the final reading on the removed old meter before switching. */
    val oldMeterFinalReading: Double? = null,
    val newMeterSerial: String = "",
    val photoUri: String = "",
    val notes: String = "",
    val source: ReadingSource = ReadingSource.MANUAL
)

@Entity(
    tableName = "spot_price_slots",
    indices = [
        Index(value = ["biddingZone", "startEpochSec"], unique = true),
        Index(value = ["startEpochSec"])
    ]
)
data class SpotPriceSlotEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val biddingZone: BiddingZone,
    val startEpochSec: Long,
    /** 15 for EU SDAC 15-minute MTU (96 slots/day), 60 for hourly legacy intervals. */
    val durationMinutes: Int = 15,
    /** Raw wholesale spot price in EUR/MWh (may be negative!). */
    val spotEurPerMwh: Double,
    val source: SpotSource = SpotSource.SIMULATED
)

@Entity(
    tableName = "heating_logs",
    indices = [Index(value = ["dateIso"])]
)
data class HeatingLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val dateIso: String,
    val periodDays: Int = 30,
    val outdoorMeanTempC: Double,
    val electricalKwh: Double,
    val thermalKwh: Double,
    val notes: String = ""
)
