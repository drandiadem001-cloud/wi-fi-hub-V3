package com.example.data.wifi

import android.net.Network
import com.example.domain.model.ConnectResult
import kotlinx.coroutines.CancellationException

sealed interface SpecifierRawEvent {
  data class Available(val network: Network) : SpecifierRawEvent

  data object Unavailable : SpecifierRawEvent

  data object LostDuringConnect : SpecifierRawEvent

  data object Timeout : SpecifierRawEvent

  data object ExplicitCancel : SpecifierRawEvent
}

object ConnectResultMapper {

  fun map(event: SpecifierRawEvent): ConnectResult =
    when (event) {
      is SpecifierRawEvent.Available -> ConnectResult.Success(event.network)
      SpecifierRawEvent.Unavailable,
      SpecifierRawEvent.LostDuringConnect,
      SpecifierRawEvent.Timeout -> ConnectResult.Failed
      SpecifierRawEvent.ExplicitCancel -> ConnectResult.Cancelled
    }

  fun mapThrowable(throwable: Throwable): ConnectResult =
    when (throwable) {
      is CancellationException -> ConnectResult.Cancelled
      else -> ConnectResult.Failed
    }
}
