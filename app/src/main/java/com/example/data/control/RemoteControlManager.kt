package com.example.data.control

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.SystemClock
import com.example.data.preferences.SettingsDataStore
import com.example.domain.model.RemoteControlConfig
import com.example.domain.model.RemoteControlState
import com.example.domain.model.RemoteDenialReason
import com.example.domain.model.RemoteGatePhase
import com.example.domain.model.UnreachableCause
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class RemoteControlManager(
  private val appContext: Context,
  private val settingsDataStore: SettingsDataStore,
  private val onAllowSensitiveWork: () -> Unit,
  private val onStopSensitiveWork: suspend () -> Unit,
  private val client: RemoteControlClient = RemoteControlClient(),
  private val signer: DeviceIdentitySigner = KeystoreDeviceIdentitySigner(),
  private val monoClockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val checkMutex = Mutex()
  private val connectivityManager =
    runCatching {
        appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
      }
      .getOrNull()

  private val _state = MutableStateFlow(RemoteControlState())
  val state: StateFlow<RemoteControlState> = _state.asStateFlow()

  @Volatile private var started = false
  @Volatile private var isForegroundActive = true
  @Volatile private var lastInteractionMonoMs = 0L
  @Volatile private var currentCheckIntervalMs = RemoteControlConfig.DEFAULT_CHECK_INTERVAL_MS
  @Volatile private var failureAttempt = 0
  @Volatile private var networkCallbackRegistered = false
  @Volatile private var wasPreviouslyAllowed = false

  private var pollingJob: Job? = null
  private var idleNotifyJob: Job? = null

  private val networkCallback =
    object : ConnectivityManager.NetworkCallback() {
      override fun onAvailable(network: Network) {
        val phase = _state.value.phase
        if (
          isForegroundActive &&
            (phase == RemoteGatePhase.UNREACHABLE || phase == RemoteGatePhase.OFFLINE_ALLOWED)
        ) {
          failureAttempt = 0
          restartForegroundPolling(immediate = true)
        }
      }

      override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
        val phase = _state.value.phase
        if (
          caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) &&
            isForegroundActive &&
            (phase == RemoteGatePhase.UNREACHABLE || phase == RemoteGatePhase.OFFLINE_ALLOWED)
        ) {
          failureAttempt = 0
          restartForegroundPolling(immediate = true)
        }
      }

      override fun onLost(network: Network) {
        val phase = _state.value.phase
        if (
          isForegroundActive &&
            !hasValidatedInternet() &&
            phase != RemoteGatePhase.ALLOWED &&
            phase != RemoteGatePhase.OFFLINE_ALLOWED
        ) {
          failureAttempt = 0
          restartForegroundPolling(immediate = true)
        }
      }
    }

  fun start() {
    if (started) return
    started = true
    registerNetworkMonitor()
    restartForegroundPolling(immediate = true)
  }

  fun recordUserInteraction() {
    lastInteractionMonoMs = monoClockMs()
  }

  fun onForegroundResume() {
    val wasPaused = !isForegroundActive
    isForegroundActive = true
    idleNotifyJob?.cancel()
    idleNotifyJob = null
    failureAttempt = 0

    // Re-read certificate and verify monotonic lease before allowing resumed UI to stay unlocked.
    RemoteControlCrypto.readApkSigningCertificateSha256(appContext)
    val cur = _state.value
    if (cur.phase == RemoteGatePhase.ALLOWED && monoClockMs() >= cur.leaseExpiresMonoMs) {
      scope.launch {
        checkMutex.withLock {
          val latest = _state.value
          if (latest.phase == RemoteGatePhase.ALLOWED && monoClockMs() >= latest.leaseExpiresMonoMs) {
            if (!hasValidatedInternet()) {
              updateStateOnMain {
                it.copy(
                  phase = RemoteGatePhase.OFFLINE_ALLOWED,
                  reason = RemoteDenialReason.UNREACHABLE,
                  adsEnabled = false,
                  unreachableCause = UnreachableCause.NETWORK_OFFLINE,
                  leaseExpiresMonoMs = 0L,
                )
              }
            } else {
              stopSensitiveWorkNow()
              updateStateOnMain {
                it.copy(
                  phase = RemoteGatePhase.CHECKING,
                  reason = RemoteDenialReason.CHECKING,
                  adsEnabled = false,
                  leaseExpiresMonoMs = 0L,
                )
              }
            }
          }
        }
      }
    }
    if (wasPaused || pollingJob?.isActive != true) {
      restartForegroundPolling(immediate = true)
    }
  }

  fun onBackgroundPause() {
    isForegroundActive = false
    pollingJob?.cancel()
    pollingJob = null

    if (wasPreviouslyAllowed) {
      idleNotifyJob?.cancel()
      idleNotifyJob =
        scope.launch {
          performSingleCheck(overrideKey = null, persistSubmittedKey = false, forcedActivity = "idle")
        }
    }
  }

  fun retryNow() {
    failureAttempt = 0
    scope.launch {
      updateStateOnMain { it.copy(isSyncing = true) }
    }
    restartForegroundPolling(immediate = true)
  }

  fun submitAccessKey(rawKey: String) {
    val cleanKey = rawKey.trim()
    if (cleanKey.isEmpty()) return
    failureAttempt = 0
    pollingJob?.cancel()
    pollingJob = null
    scope.launch {
      updateStateOnMain {
        it.copy(
          isKeySubmitting = true,
          keyErrorReason = null,
        )
      }
      try {
        performSingleCheck(
          overrideKey = cleanKey,
          persistSubmittedKey = true,
          forcedActivity = null,
        )
      } finally {
        updateStateOnMain { it.copy(isKeySubmitting = false) }
      }
      if (isForegroundActive) {
        restartForegroundPolling(immediate = false)
      }
    }
  }

  fun shutdown() {
    isForegroundActive = false
    pollingJob?.cancel()
    pollingJob = null
    idleNotifyJob?.cancel()
    idleNotifyJob = null
    if (networkCallbackRegistered) {
      networkCallbackRegistered = false
      connectivityManager?.let { cm -> runCatching { cm.unregisterNetworkCallback(networkCallback) } }
    }
  }

  private fun restartForegroundPolling(immediate: Boolean) {
    pollingJob?.cancel()
    pollingJob =
      scope.launch {
        var lastCheckStartMonoMs = monoClockMs()
        if (immediate) {
          performSingleCheck(overrideKey = null, persistSubmittedKey = false, forcedActivity = null)
        }
        while (isActive && isForegroundActive) {
          val curPhase = _state.value.phase
          if (curPhase == RemoteGatePhase.EXIT_TASK) break

          val waitMs =
            if (curPhase == RemoteGatePhase.UNREACHABLE || curPhase == RemoteGatePhase.OFFLINE_ALLOWED) {
              boundedBackoffMs(failureAttempt)
            } else {
              val elapsedMs = (monoClockMs() - lastCheckStartMonoMs).coerceAtLeast(0L)
              (currentCheckIntervalMs - elapsedMs).coerceAtLeast(80L)
            }

          var sleptMs = 0L
          while (isActive && isForegroundActive && sleptMs < waitMs) {
            val step = minOf(100L, waitMs - sleptMs)
            delay(step)
            sleptMs += step

            val latest = _state.value
            if (latest.phase == RemoteGatePhase.ALLOWED && monoClockMs() >= latest.leaseExpiresMonoMs) {
              if (!hasValidatedInternet()) {
                enforceLeaseOrNetworkLock(
                  phase = RemoteGatePhase.OFFLINE_ALLOWED,
                  reason = RemoteDenialReason.UNREACHABLE,
                  cause = UnreachableCause.NETWORK_OFFLINE,
                )
              } else {
                enforceLeaseOrNetworkLock(
                  phase = RemoteGatePhase.UNREACHABLE,
                  reason = RemoteDenialReason.UNREACHABLE,
                  cause = UnreachableCause.LEASE_EXPIRED,
                )
              }
              break
            }
          }
          if (!isActive || !isForegroundActive) break
          lastCheckStartMonoMs = monoClockMs()
          performSingleCheck(overrideKey = null, persistSubmittedKey = false, forcedActivity = null)
        }
      }
  }

  private suspend fun performSingleCheck(
    overrideKey: String?,
    persistSubmittedKey: Boolean,
    forcedActivity: String?,
  ) {
    checkMutex.withLock {
      val certSha256 = RemoteControlCrypto.readApkSigningCertificateSha256(appContext)
      if (certSha256.isNullOrBlank()) {
        applyStateTransition(
          RemoteControlState(
            phase = RemoteGatePhase.EXIT_TASK,
            reason = RemoteDenialReason.INTEGRITY,
            adsEnabled = false,
            hasSavedKey = !settingsDataStore.getRemoteAccessKey().isNullOrBlank(),
          )
        )
        return
      }

      val deviceId = settingsDataStore.getOrCreateRemoteDeviceId()
      val savedKey = settingsDataStore.getRemoteAccessKey()
      val activeKey = (overrideKey ?: savedKey).orEmpty()
      val nonce = RemoteControlCrypto.generateNonce(16)
      val activity = forcedActivity ?: currentActivityFlag()
      val requestTs = System.currentTimeMillis() / 1_000L
      val proofMsg =
        RemoteControlCrypto.buildDeviceProofMessage(
          nonce = nonce,
          deviceId = deviceId,
          accessKey = activeKey,
          certificateSha256 = certSha256,
          activity = activity,
          requestTs = requestTs,
        )

      val publicKeyB64: String
      val deviceSigB64: String
      try {
        publicKeyB64 = signer.getPublicKeySpkiBase64()
        deviceSigB64 = signer.signUtf8PayloadP1363Base64(proofMsg)
      } catch (_: Throwable) {
        applyStateTransition(
          RemoteControlState(
            phase = RemoteGatePhase.EXIT_TASK,
            reason = RemoteDenialReason.INTEGRITY,
            adsEnabled = false,
            hasSavedKey = !savedKey.isNullOrBlank(),
          )
        )
        return
      }

      val result =
        if (!hasAnyNetworkConnectivity()) {
          RemoteServerResult.Unreachable(UnreachableCause.NETWORK_OFFLINE)
        } else {
          try {
            client.check(
              deviceId = deviceId,
              nonce = nonce,
              deviceName = deviceModelName(),
              appVersion = RemoteControlCrypto.readAppVersionName(appContext),
              accessKey = activeKey,
              certificateSha256 = certSha256,
              devicePublicKey = publicKeyB64,
              deviceSignature = deviceSigB64,
              activity = activity,
              requestTs = requestTs,
            )
          } catch (ce: CancellationException) {
            throw ce
          } catch (_: Throwable) {
            RemoteServerResult.Unreachable(UnreachableCause.NETWORK_OFFLINE)
          }
        }

      when (result) {
        is RemoteServerResult.Unreachable -> {
          val nextAttempt = (failureAttempt + 1).coerceAtMost(5)
          failureAttempt = nextAttempt
          val cur = _state.value
          if (result.cause == UnreachableCause.NETWORK_OFFLINE) {
            val keepWithinLeaseGrace =
              cur.phase == RemoteGatePhase.ALLOWED &&
                nextAttempt <= 3 &&
                monoClockMs() < cur.leaseExpiresMonoMs
            val preserveExplicitLock =
              cur.phase == RemoteGatePhase.KEY_GATE ||
                cur.phase == RemoteGatePhase.OWNER_LOCKED ||
                cur.phase == RemoteGatePhase.FORCED_UPDATE ||
                cur.phase == RemoteGatePhase.EXIT_TASK
            if (!keepWithinLeaseGrace && !preserveExplicitLock) {
              applyStateTransition(
                RemoteControlState(
                  phase = RemoteGatePhase.OFFLINE_ALLOWED,
                  reason = RemoteDenialReason.UNREACHABLE,
                  adsEnabled = false,
                  unreachableCause = UnreachableCause.NETWORK_OFFLINE,
                  isSyncing = false,
                  isKeySubmitting = false,
                  hasSavedKey = !savedKey.isNullOrBlank(),
                  leaseExpiresMonoMs = 0L,
                )
              )
            }
          } else {
            applyStateTransition(
              RemoteControlState(
                phase = RemoteGatePhase.UNREACHABLE,
                reason = RemoteDenialReason.UNREACHABLE,
                adsEnabled = false,
                unreachableCause = result.cause,
                isSyncing = false,
                isKeySubmitting = false,
                hasSavedKey = !savedKey.isNullOrBlank(),
                leaseExpiresMonoMs = 0L,
              )
            )
          }
        }
        is RemoteServerResult.InvalidSignature -> {
          failureAttempt = 0
          applyStateTransition(
            RemoteControlState(
              phase = RemoteGatePhase.OWNER_LOCKED,
              reason = RemoteDenialReason.SIGNATURE_INVALID,
              adsEnabled = false,
              isSyncing = false,
              isKeySubmitting = false,
              hasSavedKey = !savedKey.isNullOrBlank(),
              leaseExpiresMonoMs = 0L,
            )
          )
        }
        is RemoteServerResult.Verified -> {
          failureAttempt = 0
          currentCheckIntervalMs =
            minOf(result.checkIntervalMs, RemoteControlConfig.DEFAULT_CHECK_INTERVAL_MS)
              .coerceAtLeast(RemoteControlConfig.DEFAULT_CHECK_INTERVAL_MS)

          if (
            overrideKey == null &&
              !savedKey.isNullOrBlank() &&
              result.reason.isTransientKeyRejection()
          ) {
            settingsDataStore.saveRemoteAccessKey(null)
          }

          val persistedKeyNow =
            if (
              persistSubmittedKey &&
                !overrideKey.isNullOrBlank() &&
                result.allowed &&
                result.reason == RemoteDenialReason.OK &&
                result.action == "allow"
            ) {
              settingsDataStore.saveRemoteAccessKey(overrideKey)
              overrideKey
            } else {
              settingsDataStore.getRemoteAccessKey()
            }

          val nextState =
            reduceVerifiedState(
              verified = result,
              nowMonoMs = monoClockMs(),
              hasSavedKey = !persistedKeyNow.isNullOrBlank(),
              showKeyError = persistSubmittedKey || result.reason.isKeyRelated(),
            )
          applyStateTransition(nextState)
        }
      }
    }
  }

  private suspend fun enforceLeaseOrNetworkLock(
    phase: RemoteGatePhase,
    reason: RemoteDenialReason,
    cause: UnreachableCause,
  ) {
    checkMutex.withLock {
      applyStateTransition(
        RemoteControlState(
          phase = phase,
          reason = reason,
          adsEnabled = false,
          unreachableCause = cause,
          hasSavedKey = !settingsDataStore.getRemoteAccessKey().isNullOrBlank(),
          leaseExpiresMonoMs = 0L,
        )
      )
    }
  }

  private suspend fun applyStateTransition(next: RemoteControlState) {
    val allowedNow = next.isContentAllowed
    if (!allowedNow) {
      if (wasPreviouslyAllowed || next.phase != RemoteGatePhase.CHECKING) {
        stopSensitiveWorkNow()
      }
      wasPreviouslyAllowed = false
    } else if (!wasPreviouslyAllowed) {
      wasPreviouslyAllowed = true
      withContext(Dispatchers.Main.immediate) { onAllowSensitiveWork() }
    }
    updateStateOnMain { next }
  }

  private suspend fun stopSensitiveWorkNow() {
    withContext(Dispatchers.Main.immediate) { onStopSensitiveWork() }
  }

  private suspend fun updateStateOnMain(transform: (RemoteControlState) -> RemoteControlState) {
    withContext(Dispatchers.Main.immediate) {
      _state.value = transform(_state.value)
    }
  }

  private fun currentActivityFlag(): String {
    if (!isForegroundActive) return "idle"
    val last = lastInteractionMonoMs
    if (last <= 0L) return "idle"
    return if (monoClockMs() - last <= RemoteControlConfig.ACTIVE_INTERACTION_WINDOW_MS) {
      "active"
    } else {
      "idle"
    }
  }

  private fun registerNetworkMonitor() {
    if (networkCallbackRegistered) return
    networkCallbackRegistered = true
    runCatching {
      val request =
        NetworkRequest.Builder()
          .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
          .build()
      connectivityManager?.registerNetworkCallback(request, networkCallback)
    }
  }

  private fun hasAnyNetworkConnectivity(): Boolean {
    val cm = connectivityManager ?: return true
    if (cm.boundNetworkForProcess != null || cm.activeNetwork != null) return true
    @Suppress("DEPRECATION")
    for (net in cm.allNetworks) {
      val caps = cm.getNetworkCapabilities(net) ?: continue
      if (
        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
          caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
          caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
          caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
      ) {
        return true
      }
    }
    return false
  }

  private fun hasValidatedInternet(): Boolean {
    val cm = connectivityManager ?: return false
    val active = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(active) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
  }

  private fun deviceModelName(): String {
    val manufacturer = Build.MANUFACTURER.orEmpty().trim()
    val model = Build.MODEL.orEmpty().trim()
    return when {
      model.isEmpty() -> manufacturer.ifEmpty { "Android" }
      manufacturer.isEmpty() || model.startsWith(manufacturer, ignoreCase = true) -> model
      else -> "$manufacturer $model"
    }
  }

  companion object {
    internal fun boundedBackoffMs(attempt: Int): Long =
      when (attempt.coerceAtLeast(0)) {
        0, 1 -> 500L
        2 -> 1_000L
        3 -> 1_500L
        4 -> 2_500L
        else -> 5_000L
      }

    /**
     * Pure single state machine transition:
     * deny > key gate > forced update > content; ads ONLY inside allowed content.
     */
    internal fun reduceVerifiedState(
      verified: RemoteServerResult.Verified,
      nowMonoMs: Long,
      hasSavedKey: Boolean,
      showKeyError: Boolean,
    ): RemoteControlState {
      val reason = verified.reason

      // 1) Immediate exit conditions: off / banned / integrity / action=exit
      if (
        verified.action == "exit" ||
          reason == RemoteDenialReason.OFF ||
          reason == RemoteDenialReason.BANNED ||
          reason == RemoteDenialReason.INTEGRITY
      ) {
        return RemoteControlState(
          phase = RemoteGatePhase.EXIT_TASK,
          reason = reason,
          adsEnabled = false,
          keyRequired = verified.keyRequired,
          signatureRequired = verified.signatureRequired,
          hasSavedKey = hasSavedKey,
          leaseExpiresMonoMs = 0L,
        )
      }

      // 2) Key denial reasons: prompt key only when signed controls.key_required == true
      if (reason.isKeyRelated()) {
        val phase =
          if (verified.keyRequired) RemoteGatePhase.KEY_GATE else RemoteGatePhase.OWNER_LOCKED
        val keyErr = if (showKeyError && reason != RemoteDenialReason.KEY_REQUIRED) reason else null
        return RemoteControlState(
          phase = phase,
          reason = reason,
          adsEnabled = false,
          keyRequired = verified.keyRequired,
          signatureRequired = verified.signatureRequired,
          keyErrorReason = keyErr,
          hasSavedKey = hasSavedKey,
          leaseExpiresMonoMs = 0L,
        )
      }

      // 3) Deny / Owner-Lock
      if (!verified.allowed || verified.action == "lock" || reason == RemoteDenialReason.LOCKED) {
        return RemoteControlState(
          phase = RemoteGatePhase.OWNER_LOCKED,
          reason = if (reason == RemoteDenialReason.OK) RemoteDenialReason.LOCKED else reason,
          adsEnabled = false,
          keyRequired = verified.keyRequired,
          signatureRequired = verified.signatureRequired,
          hasSavedKey = hasSavedKey,
          leaseExpiresMonoMs = 0L,
        )
      }

      // 4) Forced Update (allowed == true, update.enabled == true)
      if (verified.update?.enabled == true) {
        return RemoteControlState(
          phase = RemoteGatePhase.FORCED_UPDATE,
          reason = RemoteDenialReason.OK,
          adsEnabled = false,
          keyRequired = verified.keyRequired,
          signatureRequired = verified.signatureRequired,
          updateInfo = verified.update,
          hasSavedKey = hasSavedKey,
          leaseExpiresMonoMs = 0L,
        )
      }

      // 5) Allowed Content (with monotonic allow lease <= 10 seconds)
      val leaseMs = verified.leaseSeconds.coerceIn(1L, RemoteControlConfig.MAX_LEASE_SECONDS) * 1_000L
      return RemoteControlState(
        phase = RemoteGatePhase.ALLOWED,
        reason = RemoteDenialReason.OK,
        adsEnabled = verified.adsEnabled,
        keyRequired = verified.keyRequired,
        signatureRequired = verified.signatureRequired,
        updateInfo = null,
        hasSavedKey = hasSavedKey,
        leaseExpiresMonoMs = nowMonoMs + leaseMs,
      )
    }
  }
}
