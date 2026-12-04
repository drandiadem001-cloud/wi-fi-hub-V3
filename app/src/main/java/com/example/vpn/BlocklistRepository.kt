package com.example.vpn

import android.content.Context
import com.example.R
import java.io.File
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class BlocklistRepository(private val context: Context) {

  @Volatile private var blockedDomains: Set<String> = emptySet()

  private val updatesFile: File
    get() = File(context.filesDir, "ad_blocklist_updates.txt")

  suspend fun ensureLoaded() {
    if (blockedDomains.isNotEmpty()) return
    reload()
  }

  suspend fun reload() =
    withContext(Dispatchers.IO) {
      val combined = HashSet<String>(1024)
      context.resources.openRawResource(R.raw.ad_blocklist).bufferedReader().useLines { lines ->
        lines.forEach { raw ->
          normalizeDomain(raw)?.let { combined.add(it) }
        }
      }
      if (updatesFile.exists()) {
        updatesFile.bufferedReader().useLines { lines ->
          lines.forEach { raw ->
            normalizeDomain(raw)?.let { combined.add(it) }
          }
        }
      }
      blockedDomains = Collections.unmodifiableSet(combined)
    }

  suspend fun updateBlocklist(additionalDomains: Collection<String>) =
    withContext(Dispatchers.IO) {
      val normalized = additionalDomains.mapNotNull(::normalizeDomain)
      if (normalized.isEmpty()) return@withContext
      val merged = HashSet(blockedDomains)
      merged.addAll(normalized)
      updatesFile.writeText(normalized.joinToString("\n"))
      blockedDomains = Collections.unmodifiableSet(merged)
    }

  fun isBlocked(host: String): Boolean {
    val clean = normalizeDomain(host) ?: return false
    val set = blockedDomains
    if (set.isEmpty()) return false
    if (clean in set) return true
    var dotIdx = clean.indexOf('.')
    while (dotIdx != -1 && dotIdx + 1 < clean.length) {
      val parent = clean.substring(dotIdx + 1)
      if (parent in set) return true
      dotIdx = clean.indexOf('.', dotIdx + 1)
    }
    return false
  }

  internal fun normalizeDomain(raw: String): String? {
    var line = raw.substringBefore('#').trim().lowercase()
    if (line.isEmpty()) return null
    if (line.startsWith("0.0.0.0 ") || line.startsWith("127.0.0.1 ")) {
      line = line.substringAfter(' ').trim()
    }
    line =
      line
        .removePrefix("http://")
        .removePrefix("https://")
        .removePrefix("||")
        .substringBefore('^')
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore(':')
        .removePrefix("*.")
        .trim('.')
    if (line.isEmpty() || !line.contains('.') || line.any { it.isWhitespace() }) return null
    return line
  }
}
