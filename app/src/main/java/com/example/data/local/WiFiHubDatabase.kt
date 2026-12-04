package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [SavedNetworkEntity::class], version = 2, exportSchema = false)
abstract class WiFiHubDatabase : RoomDatabase() {
  abstract fun savedNetworkDao(): SavedNetworkDao

  companion object {
    @Volatile private var instance: WiFiHubDatabase? = null

    private val MIGRATION_1_2 =
      object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
          db.execSQL("ALTER TABLE saved_networks ADD COLUMN encryptedPassword TEXT")
          db.execSQL(
            "ALTER TABLE saved_networks ADD COLUMN isHidden INTEGER NOT NULL DEFAULT 0"
          )
        }
      }

    fun getInstance(context: Context): WiFiHubDatabase =
      instance
        ?: synchronized(this) {
          instance
            ?: Room.databaseBuilder(
                context.applicationContext,
                WiFiHubDatabase::class.java,
                "wifi_hub.db",
              )
              .addMigrations(MIGRATION_1_2)
              .build()
              .also { instance = it }
        }
  }
}
