package com.gridlog.energy.data.local

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.gridlog.energy.data.model.BiddingZone
import com.gridlog.energy.data.model.SpotSource
import kotlinx.coroutines.flow.Flow

@Dao
interface MeterDao {
    @Query("SELECT * FROM meters ORDER BY isActive DESC, propertyName ASC, name ASC")
    fun observeAll(): Flow<List<MeterEntity>>

    @Query("SELECT * FROM meters ORDER BY id ASC")
    suspend fun getAll(): List<MeterEntity>

    @Query("SELECT * FROM meters WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): MeterEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(meter: MeterEntity): Long

    @Update
    suspend fun update(meter: MeterEntity)

    @Delete
    suspend fun delete(meter: MeterEntity)

    @Query("DELETE FROM meters")
    suspend fun deleteAll()
}

@Dao
interface MeterReadingDao {
    @Query("SELECT * FROM meter_readings ORDER BY timestampMs ASC, id ASC")
    fun observeAllAsc(): Flow<List<MeterReadingEntity>>

    @Query("SELECT * FROM meter_readings ORDER BY timestampMs ASC, id ASC")
    suspend fun getAllAsc(): List<MeterReadingEntity>

    @Query("SELECT * FROM meter_readings WHERE meterId = :meterId ORDER BY timestampMs ASC, id ASC")
    suspend fun getForMeterAsc(meterId: Long): List<MeterReadingEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(reading: MeterReadingEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(readings: List<MeterReadingEntity>)

    @Delete
    suspend fun delete(reading: MeterReadingEntity)

    @Query("DELETE FROM meter_readings")
    suspend fun deleteAll()
}

@Dao
interface SpotPriceDao {
    @Query("SELECT * FROM spot_price_slots WHERE biddingZone = :zone ORDER BY startEpochSec ASC")
    fun observeForZone(zone: BiddingZone): Flow<List<SpotPriceSlotEntity>>

    @Query("SELECT * FROM spot_price_slots WHERE biddingZone = :zone ORDER BY startEpochSec ASC")
    suspend fun getForZone(zone: BiddingZone): List<SpotPriceSlotEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(slots: List<SpotPriceSlotEntity>)

    @Query("DELETE FROM spot_price_slots WHERE biddingZone = :zone")
    suspend fun deleteForZone(zone: BiddingZone)

    @Query("DELETE FROM spot_price_slots WHERE biddingZone = :zone AND source = :source")
    suspend fun deleteForZoneBySource(zone: BiddingZone, source: SpotSource)

    @Query("DELETE FROM spot_price_slots WHERE biddingZone = :zone AND startEpochSec >= :minEpochSec AND startEpochSec <= :maxEpochSec")
    suspend fun deleteRangeForZone(zone: BiddingZone, minEpochSec: Long, maxEpochSec: Long)

    @Query("DELETE FROM spot_price_slots")
    suspend fun deleteAll()
}

@Dao
interface HeatingLogDao {
    @Query("SELECT * FROM heating_logs ORDER BY dateIso DESC, id DESC")
    fun observeAllDesc(): Flow<List<HeatingLogEntity>>

    @Query("SELECT * FROM heating_logs ORDER BY dateIso ASC, id ASC")
    suspend fun getAllAsc(): List<HeatingLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: HeatingLogEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(logs: List<HeatingLogEntity>)

    @Delete
    suspend fun delete(log: HeatingLogEntity)

    @Query("DELETE FROM heating_logs")
    suspend fun deleteAll()
}
