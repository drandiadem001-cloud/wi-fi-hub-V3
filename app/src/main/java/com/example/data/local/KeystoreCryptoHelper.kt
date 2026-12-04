package com.example.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object KeystoreCryptoHelper {
  private const val ANDROID_KEYSTORE = "AndroidKeyStore"
  private const val KEY_ALIAS = "wifi_hub_aes_gcm_key"
  private const val TRANSFORMATION = "AES/GCM/NoPadding"
  private const val GCM_IV_LENGTH = 12
  private const val GCM_TAG_BITS = 128
  private const val PREFIX_FALLBACK = "fb1:"
  private const val FALLBACK_KEY_FILE = ".wh_cfg_k"

  @Volatile private var appFilesDir: File? = null

  fun init(context: Context) {
    appFilesDir = context.applicationContext.filesDir
  }

  fun encrypt(plaintext: String): String? {
    return try {
      val key = getOrCreateKeystoreKey()
      encryptWithKey(plaintext, key, prefix = "")
    } catch (_: Exception) {
      val fallback = getOrCreateFallbackKey() ?: return null
      try {
        encryptWithKey(plaintext, fallback, prefix = PREFIX_FALLBACK)
      } catch (_: Exception) {
        null
      }
    }
  }

  fun decrypt(encoded: String?): String? {
    if (encoded.isNullOrBlank()) return null
    return if (encoded.startsWith(PREFIX_FALLBACK)) {
      val fallback = getOrCreateFallbackKey() ?: return null
      decryptWithKey(encoded.removePrefix(PREFIX_FALLBACK), fallback)
    } else {
      try {
        decryptWithKey(encoded, getOrCreateKeystoreKey())
      } catch (_: Exception) {
        null
      }
    }
  }

  private fun encryptWithKey(plaintext: String, key: SecretKey, prefix: String): String {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    val iv = ByteArray(GCM_IV_LENGTH)
    if (key is SecretKeySpec) {
      SecureRandom().nextBytes(iv)
      cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
    } else {
      cipher.init(Cipher.ENCRYPT_MODE, key)
    }
    val actualIv = cipher.iv ?: iv
    val cipherBytes = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    val combined = ByteArray(1 + actualIv.size + cipherBytes.size)
    combined[0] = actualIv.size.toByte()
    System.arraycopy(actualIv, 0, combined, 1, actualIv.size)
    System.arraycopy(cipherBytes, 0, combined, 1 + actualIv.size, cipherBytes.size)
    return prefix + Base64.getEncoder().encodeToString(combined)
  }

  private fun decryptWithKey(payload: String, key: SecretKey): String? {
    return try {
      val combined = Base64.getDecoder().decode(payload)
      if (combined.size < 1 + GCM_IV_LENGTH) return null
      val ivLen = combined[0].toInt() and 0xFF
      if (ivLen != GCM_IV_LENGTH || combined.size <= 1 + ivLen) return null
      val iv = combined.copyOfRange(1, 1 + ivLen)
      val cipherBytes = combined.copyOfRange(1 + ivLen, combined.size)
      val cipher = Cipher.getInstance(TRANSFORMATION)
      cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
      String(cipher.doFinal(cipherBytes), Charsets.UTF_8)
    } catch (_: Exception) {
      null
    }
  }

  private fun getOrCreateKeystoreKey(): SecretKey {
    val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

    val generator =
      KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
    val spec =
      KeyGenParameterSpec.Builder(
          KEY_ALIAS,
          KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    generator.init(spec)
    return generator.generateKey()
  }

  @Synchronized
  private fun getOrCreateFallbackKey(): SecretKey? {
    val dir = appFilesDir ?: return null
    val keyFile = File(dir, FALLBACK_KEY_FILE)
    val raw =
      if (keyFile.exists() && keyFile.length() == 32L) {
        keyFile.readBytes()
      } else {
        ByteArray(32).also {
          SecureRandom().nextBytes(it)
          keyFile.writeBytes(it)
        }
      }
    return SecretKeySpec(raw, "AES")
  }
}
