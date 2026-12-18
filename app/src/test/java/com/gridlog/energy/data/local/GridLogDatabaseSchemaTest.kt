package com.gridlog.energy.data.local

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.sql.DriverManager

/**
 * Verifies the KSP-exported Room SQLite schema (v1) executes cleanly inside real SQLite
 * with PRAGMA foreign_keys = ON, all 4 tables, unique spot-slot index, and FK cascade delete.
 */
class GridLogDatabaseSchemaTest {

    @Test
    fun `exported Room schema v1 executes cleanly in SQLite with foreign keys and unique spot slots`() {
        val candidates = listOf(
            File("schemas/com.gridlog.energy.data.local.GridLogDatabase/1.json"),
            File("app/schemas/com.gridlog.energy.data.local.GridLogDatabase/1.json")
        )
        val schemaFile = candidates.firstOrNull { it.exists() }
        assertTrue("Room schema 1.json must be exported by KSP", schemaFile != null && schemaFile.exists())

        val root = JSONObject(schemaFile!!.readText())
        val dbObj = root.getJSONObject("database")
        assertEquals(1, dbObj.getInt("version"))
        val entities = dbObj.getJSONArray("entities")
        assertEquals(4, entities.length())

        DriverManager.getConnection("jdbc:sqlite::memory:").use { conn ->
            conn.createStatement().use { stmt ->
                stmt.execute("PRAGMA foreign_keys = ON;")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val tableName = entity.getString("tableName")
                    val createSql = entity.getString("createSql").replace("\${TABLE_NAME}", tableName)
                    stmt.execute(createSql)
                    val indices = entity.optJSONArray("indices")
                    if (indices != null) {
                        for (j in 0 until indices.length()) {
                            stmt.execute(
                                indices.getJSONObject(j)
                                    .getString("createSql")
                                    .replace("\${TABLE_NAME}", tableName)
                            )
                        }
                    }
                }

                // Verify unique (biddingZone, startEpochSec) upsert behavior
                stmt.execute("INSERT OR REPLACE INTO spot_price_slots(biddingZone, startEpochSec, durationMinutes, spotEurPerMwh, source) VALUES ('LV', 1759276800, 15, 42.5, 'SIMULATED');")
                stmt.execute("INSERT OR REPLACE INTO spot_price_slots(biddingZone, startEpochSec, durationMinutes, spotEurPerMwh, source) VALUES ('LV', 1759277700, 15, -18.5, 'SIMULATED');")
                stmt.execute("INSERT OR REPLACE INTO spot_price_slots(biddingZone, startEpochSec, durationMinutes, spotEurPerMwh, source) VALUES ('LV', 1759276800, 15, -12.0, 'ELERING_API');")
                // Verify deleting SIMULATED slots cleanly prevents simulated ghosts from polluting real Elering/CSV slots
                stmt.execute("DELETE FROM spot_price_slots WHERE biddingZone = 'LV' AND source = 'SIMULATED';")
                stmt.executeQuery("SELECT COUNT(*), spotEurPerMwh FROM spot_price_slots WHERE biddingZone = 'LV';").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(1, rs.getInt(1))
                    assertEquals(-12.0, rs.getDouble(2), 1e-6)
                }

                // Verify FK ON DELETE CASCADE on meter_readings when parent meter is deleted
                stmt.execute("INSERT INTO meters(id, propertyName, name, serialNumber, type, unit, dialDigits, unitPriceEur, fixedMonthlyEur, isActive, createdAtMs) VALUES (1, 'Home', 'Grid', 'S1', 'ELECTRICITY_IMPORT', 'kWh', 5, 0.175, 5.5, 1, 1000);")
                stmt.execute("INSERT INTO meter_readings(meterId, timestampMs, dateIso, readingValue, isMeterSwap, oldMeterFinalReading, newMeterSerial, photoUri, notes, source) VALUES (1, 1000, '2026-01-01', 100.0, 0, NULL, '', '', '', 'MANUAL');")
                stmt.execute("DELETE FROM meters WHERE id = 1;")
                stmt.executeQuery("SELECT COUNT(*) FROM meter_readings;").use { rs ->
                    assertTrue(rs.next())
                    assertEquals(0, rs.getInt(1))
                }
            }
        }
    }
}
