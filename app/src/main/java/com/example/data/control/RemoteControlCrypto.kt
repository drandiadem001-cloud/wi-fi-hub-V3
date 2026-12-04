package com.example.data.control

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

interface DeviceIdentitySigner {
  fun getPublicKeySpkiBase64(): String

  fun signUtf8PayloadP1363Base64(message: String): String
}

class KeystoreDeviceIdentitySigner(
  private val keyAlias: String = DEFAULT_KEY_ALIAS,
) : DeviceIdentitySigner {

  private val lock = Any()

  override fun getPublicKeySpkiBase64(): String {
    val pair = getOrCreateKeyPair()
    return Base64.getEncoder().encodeToString(pair.second.encoded)
  }

  override fun signUtf8PayloadP1363Base64(message: String): String {
    val (privateKey, _) = getOrCreateKeyPair()
    val sig = Signature.getInstance("SHA256withECDSA")
    sig.initSign(privateKey)
    sig.update(message.toByteArray(StandardCharsets.UTF_8))
    val derSignature = sig.sign()
    val p1363 = RemoteControlCrypto.derEcdsaToP1363(derSignature)
    return Base64.getEncoder().encodeToString(p1363)
  }

  private fun getOrCreateKeyPair(): Pair<PrivateKey, PublicKey> =
    synchronized(lock) {
      val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
      val existingPrivate = ks.getKey(keyAlias, null) as? PrivateKey
      val existingCert = ks.getCertificate(keyAlias)
      if (existingPrivate != null && existingCert != null) {
        return existingPrivate to existingCert.publicKey
      }

      val generator =
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
      val spec =
        KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_SIGN)
          .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
          .setDigests(KeyProperties.DIGEST_SHA256)
          .build()
      generator.initialize(spec)
      val generated = generator.generateKeyPair()
      return generated.private to generated.public
    }

  companion object {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val DEFAULT_KEY_ALIAS = "wifi_hub_rc_p256_v2"
  }
}

object RemoteControlCrypto {
  private val secureRandom = SecureRandom()
  private val HEX_64_LOWER_REGEX = Regex("^[0-9a-f]{64}$")

  fun generateNonce(byteCount: Int = 16): String {
    val bytes = ByteArray(byteCount.coerceAtLeast(8))
    secureRandom.nextBytes(bytes)
    return bytesToLowerHex(bytes)
  }

  fun buildDeviceProofMessage(
    nonce: String,
    deviceId: String,
    accessKey: String,
    certificateSha256: String,
    activity: String,
    requestTs: Long,
  ): String = "$nonce|$deviceId|$accessKey|$certificateSha256|$activity|$requestTs"

  fun hmacSha256Hex(secret: String, message: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    val secretKey = SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256")
    mac.init(secretKey)
    val raw = mac.doFinal(message.toByteArray(StandardCharsets.UTF_8))
    return bytesToLowerHex(raw)
  }

  fun constantTimeEquals(expected: String, actual: String): Boolean {
    val a = expected.toByteArray(StandardCharsets.UTF_8)
    val b = actual.toByteArray(StandardCharsets.UTF_8)
    return a.size == b.size && MessageDigest.isEqual(a, b)
  }

  fun isValidLowerHex64(value: String?): Boolean =
    value != null && HEX_64_LOWER_REGEX.matches(value)

  /**
   * Converts an ASN.1 DER-encoded ECDSA signature (`SEQUENCE { INTEGER r, INTEGER s }`)
   * into a 64-byte IEEE P1363 `(r || s)` array with each coordinate left-zero-padded to 32 bytes.
   */
  fun derEcdsaToP1363(der: ByteArray): ByteArray {
    require(der.size >= 8 && der[0] == 0x30.toByte()) { "Invalid DER ECDSA sequence" }
    var offset = 1
    val seqLenByte = der[offset++].toInt() and 0xFF
    val seqLen =
      if ((seqLenByte and 0x80) == 0) {
        seqLenByte
      } else {
        val lenBytes = seqLenByte and 0x7F
        require(lenBytes in 1..2 && offset + lenBytes <= der.size) { "Invalid DER length" }
        var len = 0
        repeat(lenBytes) { len = (len shl 8) or (der[offset++].toInt() and 0xFF) }
        len
      }
    require(offset + seqLen <= der.size) { "Truncated DER ECDSA sequence" }

    val (rBytes, nextAfterR) = readDerInteger(der, offset)
    val (sBytes, endOffset) = readDerInteger(der, nextAfterR)
    require(endOffset <= offset + seqLen) { "Malformed DER ECDSA integers" }

    val out = ByteArray(64)
    copyToFixed32(rBytes, out, 0)
    copyToFixed32(sBytes, out, 32)
    return out
  }

  private fun readDerInteger(der: ByteArray, startOffset: Int): Pair<ByteArray, Int> {
    require(startOffset + 2 <= der.size && der[startOffset] == 0x02.toByte()) {
      "Expected DER INTEGER tag"
    }
    var pos = startOffset + 1
    val intLenByte = der[pos++].toInt() and 0xFF
    val intLen =
      if ((intLenByte and 0x80) == 0) {
        intLenByte
      } else {
        val lenBytes = intLenByte and 0x7F
        require(lenBytes in 1..2 && pos + lenBytes <= der.size) { "Invalid INTEGER length" }
        var len = 0
        repeat(lenBytes) { len = (len shl 8) or (der[pos++].toInt() and 0xFF) }
        len
      }
    require(intLen > 0 && pos + intLen <= der.size) { "Truncated DER INTEGER" }
    val value = der.copyOfRange(pos, pos + intLen)
    return value to (pos + intLen)
  }

  private fun copyToFixed32(unsignedOrSigned: ByteArray, dest: ByteArray, destOffset: Int) {
    var srcOffset = 0
    var srcLen = unsignedOrSigned.size
    while (srcLen > 32 && unsignedOrSigned[srcOffset] == 0.toByte()) {
      srcOffset++
      srcLen--
    }
    require(srcLen <= 32) { "ECDSA coordinate exceeds 32 bytes" }
    val pad = 32 - srcLen
    System.arraycopy(unsignedOrSigned, srcOffset, dest, destOffset + pad, srcLen)
  }

  @Suppress("DEPRECATION")
  fun readApkSigningCertificateSha256(context: Context): String? {
    return runCatching {
      val pm = context.packageManager
      val pkgInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(
            context.packageName,
            PackageManager.PackageInfoFlags.of(PackageManager.GET_SIGNING_CERTIFICATES.toLong()),
          )
        } else {
          pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        }
      val signingInfo = pkgInfo.signingInfo ?: return null
      val signature =
        if (signingInfo.hasMultipleSigners()) {
          signingInfo.apkContentsSigners?.firstOrNull()
        } else {
          signingInfo.signingCertificateHistory?.firstOrNull()
            ?: signingInfo.apkContentsSigners?.firstOrNull()
        } ?: return null
      val digest = MessageDigest.getInstance("SHA-256").digest(signature.toByteArray())
      bytesToLowerHex(digest)
    }.getOrNull()
  }

  @Suppress("DEPRECATION")
  fun readAppVersionName(context: Context): String {
    return runCatching {
      val pm = context.packageManager
      val pkgInfo =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
          pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0L))
        } else {
          pm.getPackageInfo(context.packageName, 0)
        }
      pkgInfo.versionName?.takeIf { it.isNotBlank() } ?: "1.0"
    }.getOrDefault("1.0")
  }

  fun bytesToLowerHex(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    for (i in bytes.indices) {
      val v = bytes[i].toInt() and 0xFF
      chars[i * 2] = HEX_CHARS[v ushr 4]
      chars[i * 2 + 1] = HEX_CHARS[v and 0x0F]
    }
    return String(chars)
  }

  private val HEX_CHARS = "0123456789abcdef".toCharArray()
}
