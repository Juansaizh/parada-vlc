package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [EmtStopEntity::class, BusAlertEntity::class],
    version = 2,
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

        fun getInstance(context: Context): ParadaDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ParadaDatabase::class.java,
                    "parada_vlc.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { INSTANCE = it }
            }
    }
}
