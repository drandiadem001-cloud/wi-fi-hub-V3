package com.example.domain.model

object RemoteControlConfig {
  const val APP_NAME = "Wi-Fi Hub"
  const val APP_KEY = "25725e0ac1a34cb4baaf14bbe5a650f8"
  const val SIGNING_SECRET =
    "23284d0011c147728cf4ec7ba65ec94c0d1e7780474a45bb9c6d1547cae994d9"
  const val CHECK_ENDPOINT =
    "https://pixel-perfect-replay-00421.lovable.app/api/public/app/25725e0ac1a34cb4baaf14bbe5a650f8/check"
  const val PLATFORM = "android"
  const val DEFAULT_CHECK_INTERVAL_MS = 500L
  const val MAX_LEASE_SECONDS = 10L
  const val MAX_CLOCK_SKEW_SECONDS = 300L
  const val HTTP_TIMEOUT_SECONDS = 10L
  const val ACTIVE_INTERACTION_WINDOW_MS = 20_000L
}

enum class RemoteGatePhase {
  CHECKING,
  ALLOWED,
  OFFLINE_ALLOWED,
  FORCED_UPDATE,
  KEY_GATE,
  OWNER_LOCKED,
  UNREACHABLE,
  EXIT_TASK,
}

enum class RemoteDenialReason(val wireValue: String) {
  OK("ok"),
  OFF("off"),
  LOCKED("locked"),
  BANNED("banned"),
  INTEGRITY("integrity"),
  KEY_REQUIRED("key_required"),
  KEY_INVALID("key_invalid"),
  KEY_EXPIRED("key_expired"),
  KEY_DISABLED("key_disabled"),
  KEY_FULL("key_full"),
  REPLAY("replay"),
  SIGNATURE_INVALID("signature_invalid"),
  CHECKING("checking"),
  UNREACHABLE("unreachable");

  fun isKeyRelated(): Boolean =
    this == KEY_REQUIRED ||
      this == KEY_INVALID ||
      this == KEY_EXPIRED ||
      this == KEY_DISABLED ||
      this == KEY_FULL ||
      this == REPLAY

  fun isTransientKeyRejection(): Boolean =
    this == KEY_INVALID || this == KEY_EXPIRED || this == KEY_DISABLED

  companion object {
    fun fromWire(raw: String?): RemoteDenialReason? {
      return when (raw?.trim()?.lowercase()) {
        "ok" -> OK
        "off" -> OFF
        "locked" -> LOCKED
        "banned" -> BANNED
        "integrity" -> INTEGRITY
        "key_required" -> KEY_REQUIRED
        "key_invalid" -> KEY_INVALID
        "key_expired" -> KEY_EXPIRED
        "key_disabled" -> KEY_DISABLED
        "key_full" -> KEY_FULL
        "replay" -> REPLAY
        else -> null
      }
    }
  }
}

enum class UnreachableCause {
  NETWORK_OFFLINE,
  ENDPOINT_NOT_FOUND,
  BAD_REQUEST,
  SERVER_ERROR,
  INVALID_RESPONSE,
  CLOCK_SKEW,
  LEASE_EXPIRED,
}

data class RemoteUpdateInfo(
  val enabled: Boolean,
  val url: String?,
  val buttonLabel: String,
)

data class RemoteControlState(
  val phase: RemoteGatePhase = RemoteGatePhase.CHECKING,
  val reason: RemoteDenialReason = RemoteDenialReason.CHECKING,
  val adsEnabled: Boolean = false,
  val keyRequired: Boolean = false,
  val signatureRequired: Boolean = false,
  val updateInfo: RemoteUpdateInfo? = null,
  val unreachableCause: UnreachableCause? = null,
  val isSyncing: Boolean = false,
  val isKeySubmitting: Boolean = false,
  val keyErrorReason: RemoteDenialReason? = null,
  val hasSavedKey: Boolean = false,
  val leaseExpiresMonoMs: Long = 0L,
) {
  val isContentAllowed: Boolean
    get() = phase == RemoteGatePhase.ALLOWED || phase == RemoteGatePhase.OFFLINE_ALLOWED
}
