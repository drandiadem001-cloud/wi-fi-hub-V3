package com.example.domain.model

import android.net.Network

sealed class ConnectResult {
  data class Success(val network: Network) : ConnectResult()

  data object Failed : ConnectResult()

  data object Cancelled : ConnectResult()
}
