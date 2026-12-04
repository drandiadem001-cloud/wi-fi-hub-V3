package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SavedNetworkDao {
  @Query("SELECT * FROM saved_networks ORDER BY lastConnectedAt DESC")
  fun observeAll(): Flow<List<SavedNetworkEntity>>

  @Query("SELECT * FROM saved_networks ORDER BY lastConnectedAt DESC")
  suspend fun getAll(): List<SavedNetworkEntity>

  @Query("SELECT * FROM saved_networks WHERE ssid = :ssid LIMIT 1")
  suspend fun getBySsid(ssid: String): SavedNetworkEntity?

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(network: SavedNetworkEntity)

  @Query("UPDATE saved_networks SET customName = :customName WHERE ssid = :ssid")
  suspend fun updateCustomName(ssid: String, customName: String?)

  @Query("DELETE FROM saved_networks WHERE ssid = :ssid")
  suspend fun deleteBySsid(ssid: String)
}
