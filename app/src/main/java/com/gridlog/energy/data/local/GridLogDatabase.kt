package com.gridlog.energy.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [
        MeterEntity::class,
        MeterReadingEntity::class,
        SpotPriceSlotEntity::class,
        HeatingLogEntity::class
    ],
    version = 1,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class GridLogDatabase : RoomDatabase() {
    abstract fun meterDao(): MeterDao
    abstract fun meterReadingDao(): MeterReadingDao
    abstract fun spotPriceDao(): SpotPriceDao
    abstract fun heatingLogDao(): HeatingLogDao

    companion object {
        private const val DB_NAME = "gridlog_energy.db"

        fun create(context: Context): GridLogDatabase {
            return Room.databaseBuilder(
                context.applicationContext,
                GridLogDatabase::class.java,
                DB_NAME
            )
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
        }
    }
}
