package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [EmtStopEntity::class, BusAlertEntity::class],
    version = 3,
    exportSchema = false
)
abstract class ParadaDatabase : RoomDatabase() {
    abstract fun emtStopDao(): EmtStopDao
    abstract fun busAlertDao(): BusAlertDao

    companion object {
        @Volatile
        private var INSTANCE: ParadaDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE emt_stops ADD COLUMN customName TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE emt_stops ADD COLUMN service TEXT NOT NULL DEFAULT 'EMT'")
                db.execSQL("ALTER TABLE emt_stops ADD COLUMN externalStopId TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE emt_stops ADD COLUMN stopCode TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE bus_alerts ADD COLUMN service TEXT NOT NULL DEFAULT 'EMT'")
            }
        }

        fun getInstance(context: Context): ParadaDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ParadaDatabase::class.java,
                    "parada_vlc.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
