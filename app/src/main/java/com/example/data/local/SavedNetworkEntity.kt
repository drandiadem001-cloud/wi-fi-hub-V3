package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "saved_networks")
data class SavedNetworkEntity(
  @PrimaryKey val ssid: String,
  val bssid: String,
  val customName: String?,
  val securityName: String,
  val bandLabel: String,
  val lastConnectedAt: Long,
  val encryptedPassword: String? = null,
  val isHidden: Boolean = false,
)
