package com.example.vpn

import android.net.VpnService
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class DnsFilter(
  private val blocklistRepository: BlocklistRepository,
  private val protectSocket: (DatagramSocket) -> Boolean,
) {
  data class DnsQuestion(
    val qname: String,
    val qtype: Int,
    val qclass: Int,
    val questionEndOffset: Int,
  )

  private data class CachedEntry(val responseBytes: ByteArray, val expiresAtMs: Long)

  private val cache = ConcurrentHashMap<String, CachedEntry>()
  private val resolvedIps = ConcurrentHashMap<String, InetAddress>()
  private val failureCounts = ConcurrentHashMap<String, AtomicInteger>()
  private val cooldownUntilMs = ConcurrentHashMap<String, Long>()

  @Volatile
  var adBlockingEnabled: Boolean = true
    set(value) {
      if (field != value) {
        field = value
        cache.clear()
      }
    }

  @Volatile var upstreamDns: String = "1.1.1.1"
  @Volatile var dhcpDnsServers: List<String> = emptyList()

  fun isBlockedDomain(host: String): Boolean {
    val clean = host.trim().trimEnd('.').lowercase()
    if (clean.isEmpty()) return false
    // Never block OS network validation or core video CDN hosts
    if (matchesSuffixSet(clean, PROTECTED_ALLOWLIST_DOMAINS)) return false
    if (matchesSuffixSet(clean, DOH_BYPASS_DOMAINS)) return true
    return blocklistRepository.isBlocked(clean)
  }

  fun parseQuestion(dnsPayload: ByteArray, length: Int = dnsPayload.size): DnsQuestion? {
    if (length < 17) return null
    val qdCount = ((dnsPayload[4].toInt() and 0xFF) shl 8) or (dnsPayload[5].toInt() and 0xFF)
    if (qdCount < 1) return null

    val labels = StringBuilder()
    var pos = 12
    var jumps = 0
    var endOffset = -1

    while (pos < length && jumps < 16) {
      val len = dnsPayload[pos].toInt() and 0xFF
      if (len == 0) {
        if (endOffset == -1) endOffset = pos + 1
        break
      }
      if ((len and 0xC0) == 0xC0) {
        if (pos + 1 >= length) return null
        if (endOffset == -1) endOffset = pos + 2
        val ptr = ((len and 0x3F) shl 8) or (dnsPayload[pos + 1].toInt() and 0xFF)
        if (ptr >= length) return null
        pos = ptr
        jumps++
        continue
      }
      pos++
      if (pos + len > length) return null
      if (labels.isNotEmpty()) labels.append('.')
      labels.append(String(dnsPayload, pos, len, Charsets.US_ASCII))
      pos += len
    }

    val qEnd = if (endOffset != -1) endOffset else pos + 1
    if (qEnd + 4 > length) return null
    val qtype = ((dnsPayload[qEnd].toInt() and 0xFF) shl 8) or (dnsPayload[qEnd + 1].toInt() and 0xFF)
    val qclass =
      ((dnsPayload[qEnd + 2].toInt() and 0xFF) shl 8) or (dnsPayload[qEnd + 3].toInt() and 0xFF)
    return DnsQuestion(
      qname = labels.toString().lowercase(),
      qtype = qtype,
      qclass = qclass,
      questionEndOffset = qEnd + 4,
    )
  }

  fun buildBlockedResponse(query: ByteArray, question: DnsQuestion): ByteArray {
    val out = ByteArrayOutputStream(question.questionEndOffset + 32)
    out.write(query[0].toInt() and 0xFF)
    out.write(query[1].toInt() and 0xFF)
    val rd = query[2].toInt() and 0x01
    out.write(0x81 or rd)
    val isAOrAaaa = question.qtype == 1 || question.qtype == 28
    out.write(if (isAOrAaaa) 0x80 else 0x83)
    out.write(0)
    out.write(1)
    out.write(0)
    out.write(if (isAOrAaaa) 1 else 0)
    out.write(0)
    out.write(0)
    out.write(0)
    out.write(0)
    out.write(query, 12, question.questionEndOffset - 12)

    if (isAOrAaaa) {
      out.write(0xC0)
      out.write(0x0C)
      out.write((question.qtype ushr 8) and 0xFF)
      out.write(question.qtype and 0xFF)
      out.write(0)
      out.write(1)
      out.write(0)
      out.write(0)
      out.write(0)
      out.write(15)
      if (question.qtype == 1) {
        out.write(0)
        out.write(4)
        out.write(0)
        out.write(0)
        out.write(0)
        out.write(0)
      } else {
        out.write(0)
        out.write(16)
        repeat(16) { out.write(0) }
      }
    }
    return out.toByteArray()
  }

  fun handleDnsQuery(query: ByteArray): ByteArray? {
    val question = parseQuestion(query) ?: return forwardRawWithFallback(query)

    if (adBlockingEnabled && isBlockedDomain(question.qname)) {
      return buildBlockedResponse(query, question)
    }

    val cacheKey =
      "${if (adBlockingEnabled) "adb" else "raw"}:${question.qname}:${question.qtype}:${question.qclass}"
    val now = System.currentTimeMillis()
    val cached = cache[cacheKey]
    if (cached != null && cached.expiresAtMs > now) {
      val copy = cached.responseBytes.copyOf()
      if (copy.size >= 2 && query.size >= 2) {
        copy[0] = query[0]
        copy[1] = query[1]
      }
      return copy
    }

    val response = forwardRawWithFallback(query)
    if (response != null && response.size >= 12) {
      if (cache.size > 2048) cache.clear()
      cache[cacheKey] = CachedEntry(response.copyOf(), now + 60_000L)
    }
    return response
  }

  fun clearCache() {
    cache.clear()
    failureCounts.clear()
    cooldownUntilMs.clear()
  }

  private fun forwardRawWithFallback(query: ByteArray): ByteArray? {
    val baseCandidates =
      if (adBlockingEnabled) {
        (listOf(ADGUARD_PRIMARY_DNS, ADGUARD_SECONDARY_DNS, upstreamDns, "1.1.1.1", "8.8.8.8") +
            dhcpDnsServers)
          .distinct()
      } else {
        (listOf(upstreamDns) + dhcpDnsServers + listOf("1.1.1.1", "8.8.8.8")).distinct()
      }

    val now = System.currentTimeMillis()
    val healthy = baseCandidates.filter { (cooldownUntilMs[it] ?: 0L) <= now }
    val candidates =
      if (healthy.isNotEmpty()) {
        healthy
      } else {
        cooldownUntilMs.clear()
        failureCounts.clear()
        baseCandidates
      }

    for (index in candidates.indices) {
      val server = candidates[index]
      val timeoutMs = if (index == 0) 650 else 1000
      val resp = sendSingleDnsQuery(query, server, timeoutMs)
      if (resp != null) {
        failureCounts[server]?.set(0)
        cooldownUntilMs.remove(server)
        return resp
      } else {
        val fails = failureCounts.computeIfAbsent(server) { AtomicInteger(0) }.incrementAndGet()
        if (fails >= 2) {
          cooldownUntilMs[server] = System.currentTimeMillis() + 45_000L
        }
      }
    }
    return null
  }

  private fun sendSingleDnsQuery(query: ByteArray, serverIp: String, timeoutMs: Int): ByteArray? {
    var socket: DatagramSocket? = null
    return try {
      socket = DatagramSocket()
      if (!protectSocket(socket)) return null
      socket.soTimeout = timeoutMs
      val dnsAddr = resolvedIps.computeIfAbsent(serverIp) { InetAddress.getByName(it) }
      socket.send(DatagramPacket(query, query.size, dnsAddr, 53))
      val rxBuf = ByteArray(2048)
      val rxPacket = DatagramPacket(rxBuf, rxBuf.size)
      socket.receive(rxPacket)
      rxBuf.copyOf(rxPacket.length)
    } catch (_: Exception) {
      null
    } finally {
      try {
        socket?.close()
      } catch (_: Exception) {
      }
    }
  }

  private fun matchesSuffixSet(host: String, set: Set<String>): Boolean {
    if (host in set) return true
    var dotIdx = host.indexOf('.')
    while (dotIdx != -1 && dotIdx + 1 < host.length) {
      val parent = host.substring(dotIdx + 1)
      if (parent in set) return true
      dotIdx = host.indexOf('.', dotIdx + 1)
    }
    return false
  }

  companion object {
    private const val ADGUARD_PRIMARY_DNS = "94.140.14.14"
    private const val ADGUARD_SECONDARY_DNS = "94.140.15.15"

    private val PROTECTED_ALLOWLIST_DOMAINS =
      setOf(
        "connectivitycheck.gstatic.com",
        "connectivitycheck.android.com",
        "clients3.google.com",
        "captive.apple.com",
        "msftconnecttest.com",
        "googlevideo.com",
        "youtubei.googleapis.com",
        "ytimg.com",
      )

    private val DOH_BYPASS_DOMAINS =
      setOf(
        "dns.google",
        "dns.google.com",
        "dns64.dns.google",
        "cloudflare-dns.com",
        "mozilla.cloudflare-dns.com",
        "chrome.cloudflare-dns.com",
        "one.one.one.one",
        "dns.quad9.net",
        "dns9.quad9.net",
        "dns10.quad9.net",
        "dns11.quad9.net",
        "doh.opendns.com",
        "doh.familyshield.opendns.com",
        "dns.nextdns.io",
        "doh.cleanbrowsing.org",
        "doh.dns.sb",
        "dns.sb",
        "dns.switch.ch",
        "doh.applied-privacy.net",
        "dns.alidns.com",
        "doh.pub",
        "dns.twnic.tw",
        "doh.libredns.gr",
        "odoh.cloudflare-dns.com",
        "mask.icloud.com",
        "mask-h2.icloud.com",
      )

    fun forVpn(vpnService: VpnService, blocklistRepository: BlocklistRepository): DnsFilter =
      DnsFilter(blocklistRepository) { sock -> vpnService.protect(sock) }
  }
}
