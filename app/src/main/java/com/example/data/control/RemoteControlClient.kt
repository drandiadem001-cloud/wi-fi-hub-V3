package com.example.data.control

import com.example.domain.model.RemoteControlConfig
import com.example.domain.model.RemoteDenialReason
import com.example.domain.model.RemoteUpdateInfo
import com.example.domain.model.UnreachableCause
import java.io.IOException
import java.net.URL
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.CookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

sealed class RemoteServerResult {
  data class Verified(
    val allowed: Boolean,
    val reason: RemoteDenialReason,
    val ts: Long,
    val adsEnabled: Boolean,
    val action: String,
    val keyRequired: Boolean,
    val signatureRequired: Boolean,
    val checkIntervalMs: Long,
    val leaseSeconds: Long,
    val update: RemoteUpdateInfo?,
  ) : RemoteServerResult()

  data class InvalidSignature(val detail: String) : RemoteServerResult()

  data class Unreachable(val cause: UnreachableCause, val httpCode: Int? = null) :
    RemoteServerResult()
}

class RemoteControlClient(
  private val endpoint: String = RemoteControlConfig.CHECK_ENDPOINT,
  private val signingSecret: String = RemoteControlConfig.SIGNING_SECRET,
) {

  init {
    val parsed = URL(endpoint.trim())
    require(parsed.protocol.equals("https", ignoreCase = true) && !parsed.host.isNullOrBlank()) {
      "RemoteControlClient requires a valid HTTPS endpoint"
    }
    require(signingSecret.isNotBlank()) { "RemoteControlClient requires a non-blank signingSecret" }
  }

  private val client =
    OkHttpClient.Builder()
      .cookieJar(CookieJar.NO_COOKIES)
      .connectTimeout(4L, TimeUnit.SECONDS)
      .readTimeout(RemoteControlConfig.HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
      .writeTimeout(RemoteControlConfig.HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
      .callTimeout(RemoteControlConfig.HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
      .build()

  suspend fun check(
    deviceId: String,
    nonce: String,
    deviceName: String,
    appVersion: String,
    accessKey: String,
    certificateSha256: String,
    devicePublicKey: String,
    deviceSignature: String,
    activity: String,
    requestTs: Long,
  ): RemoteServerResult {
    val payloadJson =
      JSONObject()
        .put("device_id", deviceId)
        .put("nonce", nonce)
        .put("device_name", deviceName)
        .put("platform", RemoteControlConfig.PLATFORM)
        .put("app_version", appVersion)
        .put("access_key", accessKey)
        .put("certificate_sha256", certificateSha256)
        .put("device_public_key", devicePublicKey)
        .put("device_signature", deviceSignature)
        .put("activity", activity)
        .put("request_ts", requestTs)
        .toString()

    val request =
      Request.Builder()
        .url(endpoint)
        .header("Accept", "application/json")
        .header("Cache-Control", "no-store")
        .post(payloadJson.toRequestBody(JSON_MEDIA_TYPE))
        .build()

    return suspendCancellableCoroutine { cont ->
      val call = client.newCall(request)
      cont.invokeOnCancellation { call.cancel() }
      call.enqueue(
        object : Callback {
          override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) {
              cont.resume(RemoteServerResult.Unreachable(UnreachableCause.NETWORK_OFFLINE))
            }
          }

          override fun onResponse(call: Call, response: Response) {
            response.use { res ->
              val code = res.code
              val contentType = res.header("Content-Type")
              val rawBody = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
              val result =
                parseAndVerifyResponse(
                  httpCode = code,
                  contentType = contentType,
                  rawBody = rawBody,
                  expectedNonce = nonce,
                  nowUnixSeconds = System.currentTimeMillis() / 1_000L,
                )
              if (cont.isActive) {
                cont.resume(result)
              }
            }
          }
        }
      )
    }
  }

  internal fun parseAndVerifyResponse(
    httpCode: Int,
    contentType: String?,
    rawBody: String,
    expectedNonce: String,
    nowUnixSeconds: Long,
  ): RemoteServerResult {
    when {
      httpCode == 404 ->
        return RemoteServerResult.Unreachable(UnreachableCause.ENDPOINT_NOT_FOUND, httpCode)
      httpCode == 400 ->
        return RemoteServerResult.Unreachable(UnreachableCause.BAD_REQUEST, httpCode)
      httpCode in 500..599 ->
        return RemoteServerResult.Unreachable(UnreachableCause.SERVER_ERROR, httpCode)
      httpCode != 200 ->
        return RemoteServerResult.Unreachable(UnreachableCause.SERVER_ERROR, httpCode)
    }

    val trimmed = rawBody.trim()
    val ctLower = contentType?.lowercase().orEmpty()
    if (
      ctLower.contains("text/html") ||
        trimmed.startsWith("<") ||
        (ctLower.isNotEmpty() && !ctLower.contains("json") && !trimmed.startsWith("{"))
    ) {
      return RemoteServerResult.Unreachable(UnreachableCause.INVALID_RESPONSE, httpCode)
    }

    val outer =
      runCatching { JSONObject(trimmed) }.getOrNull()
        ?: return RemoteServerResult.Unreachable(UnreachableCause.INVALID_RESPONSE, httpCode)

    if ((outer.opt("ok") as? Boolean) != true) {
      return RemoteServerResult.Unreachable(UnreachableCause.SERVER_ERROR, httpCode)
    }

    // Protocol 2 mandatory verification: never fall back to unprotected Protocol 1 outer fields.
    val signedPayloadStr = outer.opt("signed_payload") as? String
    val signatureV2 = outer.opt("signature_v2") as? String
    if (
      signedPayloadStr.isNullOrEmpty() ||
        !RemoteControlCrypto.isValidLowerHex64(signatureV2)
    ) {
      return RemoteServerResult.InvalidSignature("Missing or malformed signature_v2")
    }

    val expectedSig = RemoteControlCrypto.hmacSha256Hex(signingSecret, signedPayloadStr)
    if (!RemoteControlCrypto.constantTimeEquals(expectedSig, signatureV2!!)) {
      return RemoteServerResult.InvalidSignature("signature_v2 mismatch")
    }

    val payload =
      runCatching { JSONObject(signedPayloadStr) }.getOrNull()
        ?: return RemoteServerResult.InvalidSignature("Unparseable signed_payload")

    if (payload.has("protocol") && (payload.opt("protocol") as? Number)?.toInt() != 2) {
      return RemoteServerResult.InvalidSignature("Unexpected protocol version")
    }
    if (
      payload.has("protocol_version") &&
        (payload.opt("protocol_version") as? Number)?.toInt() != 2
    ) {
      return RemoteServerResult.InvalidSignature("Unexpected protocol_version")
    }

    val respNonce = payload.opt("nonce") as? String
    if (respNonce == null || respNonce != expectedNonce) {
      return RemoteServerResult.InvalidSignature("Nonce mismatch")
    }

    val tsNum = payload.opt("ts") as? Number ?: return RemoteServerResult.InvalidSignature("Invalid ts type")
    val tsDouble = tsNum.toDouble()
    if (!tsDouble.isFinite()) {
      return RemoteServerResult.InvalidSignature("Non-finite ts")
    }
    val tsLong = tsDouble.toLong()
    if (abs(nowUnixSeconds - tsLong) > RemoteControlConfig.MAX_CLOCK_SKEW_SECONDS) {
      return RemoteServerResult.Unreachable(UnreachableCause.CLOCK_SKEW, httpCode)
    }

    val allowed =
      payload.opt("allowed") as? Boolean
        ?: return RemoteServerResult.InvalidSignature("Invalid allowed type")

    val reasonStr =
      payload.opt("reason") as? String
        ?: return RemoteServerResult.InvalidSignature("Invalid reason type")
    val reason =
      RemoteDenialReason.fromWire(reasonStr)
        ?: return RemoteServerResult.InvalidSignature("Unknown reason: $reasonStr")

    val adsObj =
      payload.opt("ads") as? JSONObject
        ?: return RemoteServerResult.InvalidSignature("Missing ads object")
    val adsEnabled =
      adsObj.opt("enabled") as? Boolean
        ?: return RemoteServerResult.InvalidSignature("Invalid ads.enabled type")

    val controlsObj =
      payload.opt("controls") as? JSONObject
        ?: return RemoteServerResult.InvalidSignature("Missing controls object")

    val action =
      (controlsObj.opt("action") as? String)?.trim()?.lowercase()
        ?: return RemoteServerResult.InvalidSignature("Missing controls.action")
    if (action !in ALLOWED_ACTIONS) {
      return RemoteServerResult.InvalidSignature("Unknown controls.action: $action")
    }

    val keyRequired =
      if (controlsObj.has("key_required")) {
        controlsObj.opt("key_required") as? Boolean
          ?: return RemoteServerResult.InvalidSignature("Invalid key_required type")
      } else {
        false
      }

    val signatureRequired =
      if (controlsObj.has("signature_required")) {
        controlsObj.opt("signature_required") as? Boolean
          ?: return RemoteServerResult.InvalidSignature("Invalid signature_required type")
      } else {
        false
      }

    val checkIntervalMs =
      if (controlsObj.has("check_interval_ms")) {
        val num =
          controlsObj.opt("check_interval_ms") as? Number
            ?: return RemoteServerResult.InvalidSignature("Invalid check_interval_ms type")
        val d = num.toDouble()
        if (!d.isFinite()) return RemoteServerResult.InvalidSignature("Non-finite check_interval_ms")
        d.toLong().coerceIn(RemoteControlConfig.DEFAULT_CHECK_INTERVAL_MS, 60_000L)
      } else {
        RemoteControlConfig.DEFAULT_CHECK_INTERVAL_MS
      }

    val leaseSeconds =
      if (controlsObj.has("lease_seconds")) {
        val num =
          controlsObj.opt("lease_seconds") as? Number
            ?: return RemoteServerResult.InvalidSignature("Invalid lease_seconds type")
        val d = num.toDouble()
        if (!d.isFinite()) return RemoteServerResult.InvalidSignature("Non-finite lease_seconds")
        d.toLong().coerceIn(1L, RemoteControlConfig.MAX_LEASE_SECONDS)
      } else {
        RemoteControlConfig.MAX_LEASE_SECONDS
      }

    val updateObj =
      when {
        controlsObj.has("update") && !controlsObj.isNull("update") ->
          controlsObj.opt("update") as? JSONObject
            ?: return RemoteServerResult.InvalidSignature("Invalid controls.update type")
        payload.has("update") && !payload.isNull("update") ->
          payload.opt("update") as? JSONObject
            ?: return RemoteServerResult.InvalidSignature("Invalid update type")
        else -> null
      }

    val updateInfo =
      if (updateObj != null) {
        val enabled =
          updateObj.opt("enabled") as? Boolean
            ?: return RemoteServerResult.InvalidSignature("Invalid update.enabled type")
        val rawUrl =
          if (updateObj.has("url") && !updateObj.isNull("url")) {
            updateObj.opt("url") as? String
              ?: return RemoteServerResult.InvalidSignature("Invalid update.url type")
          } else {
            ""
          }
        val buttonLabel =
          if (updateObj.has("button_label") && !updateObj.isNull("button_label")) {
            (updateObj.opt("button_label") as? String)?.trim().orEmpty()
          } else {
            ""
          }
        RemoteUpdateInfo(
          enabled = enabled,
          url = sanitizeUpdateUrl(rawUrl),
          buttonLabel = buttonLabel,
        )
      } else {
        null
      }

    return RemoteServerResult.Verified(
      allowed = allowed,
      reason = reason,
      ts = tsLong,
      adsEnabled = adsEnabled,
      action = action,
      keyRequired = keyRequired,
      signatureRequired = signatureRequired,
      checkIntervalMs = checkIntervalMs,
      leaseSeconds = leaseSeconds,
      update = updateInfo,
    )
  }

  companion object {
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val ALLOWED_ACTIONS = setOf("allow", "lock", "exit")

    fun sanitizeUpdateUrl(raw: String?): String? {
      val trimmed = raw?.trim().orEmpty()
      if (trimmed.isEmpty()) return null
      return try {
        val u = URL(trimmed)
        if (u.protocol.equals("https", ignoreCase = true) && !u.host.isNullOrBlank()) trimmed
        else null
      } catch (_: Exception) {
        null
      }
    }
  }
}
