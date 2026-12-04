package com.example.domain.model

data class NetworkMetrics(
  val rssi: Int = -127,
  val linkSpeedMbps: Int = 0,
  val frequencyMhz: Int = 0,
  val latencyMs: Long = 0L,
  val jitterMs: Long = 0L,
  val packetLossPercent: Float = 0f,
  val fastestDns: String = "1.1.1.1",
)

data class DnsSignalStatus(
  val isEnabled: Boolean = false,
  val isActive: Boolean = false,
  val serverIp: String = "1.1.1.1",
  val latencyMs: Long = 0L,
)
