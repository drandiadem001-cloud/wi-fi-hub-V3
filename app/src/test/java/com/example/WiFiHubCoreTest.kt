@file:Suppress("DEPRECATION")

package com.example

import com.example.data.repository.WiFiRepository
import com.example.data.wifi.ConnectResultMapper
import com.example.data.wifi.SpecifierRawEvent
import com.example.domain.model.ConnectResult
import com.example.domain.model.SecurityType
import com.example.domain.model.WiFiBand
import com.example.vpn.BlocklistRepository
import com.example.vpn.DnsFilter
import com.example.vpn.IpPacket
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WiFiHubCoreTest {

  @Test
  fun ipv4UdpRoundTripParsesCorrectly() {
    val srcIp = byteArrayOf(10, 10, 10, 2)
    val dstIp = byteArrayOf(1, 1, 1, 1)
    val payload = byteArrayOf(1, 2, 3, 4, 5)
    val packet = IpPacket.buildUdpPacket(srcIp, 54321, dstIp, 53, payload)

    val parsedIp = IpPacket.parseIpv4(packet, packet.size)
    assertNotNull(parsedIp)
    assertEquals(IpPacket.PROTOCOL_UDP, parsedIp!!.protocol)
    assertArrayEquals(srcIp, parsedIp.srcIp)
    assertArrayEquals(dstIp, parsedIp.dstIp)

    val parsedUdp = IpPacket.parseUdp(packet, parsedIp)
    assertNotNull(parsedUdp)
    assertEquals(54321, parsedUdp!!.srcPort)
    assertEquals(53, parsedUdp.dstPort)
    assertEquals(5, parsedUdp.payloadLength)
  }

  @Test
  fun ipv4TcpRoundTripParsesFlagsAndSeq() {
    val srcIp = byteArrayOf(1, 1, 1, 1)
    val dstIp = byteArrayOf(10, 10, 10, 2)
    val packet =
      IpPacket.buildTcpPacket(
        srcIp = srcIp,
        srcPort = 443,
        dstIp = dstIp,
        dstPort = 51234,
        seqNum = 1000L,
        ackNum = 2000L,
        flags = IpPacket.TCP_SYN or IpPacket.TCP_ACK,
      )

    val parsedIp = IpPacket.parseIpv4(packet, packet.size)!!
    val parsedTcp = IpPacket.parseTcp(packet, parsedIp)!!
    assertEquals(443, parsedTcp.srcPort)
    assertEquals(51234, parsedTcp.dstPort)
    assertEquals(1000L, parsedTcp.seqNum)
    assertEquals(2000L, parsedTcp.ackNum)
    assertEquals(IpPacket.TCP_SYN or IpPacket.TCP_ACK, parsedTcp.flags)
  }

  @Test
  fun dnsQuestionParserAndBlockedResponseWork() {
    val query =
      byteArrayOf(
        0x12,
        0x34,
        0x01,
        0x00,
        0x00,
        0x01,
        0x00,
        0x00,
        0x00,
        0x00,
        0x00,
        0x00,
        3,
        'a'.code.toByte(),
        'd'.code.toByte(),
        's'.code.toByte(),
        11,
        'd'.code.toByte(),
        'o'.code.toByte(),
        'u'.code.toByte(),
        'b'.code.toByte(),
        'l'.code.toByte(),
        'e'.code.toByte(),
        'c'.code.toByte(),
        'l'.code.toByte(),
        'i'.code.toByte(),
        'c'.code.toByte(),
        'k'.code.toByte(),
        3,
        'n'.code.toByte(),
        'e'.code.toByte(),
        't'.code.toByte(),
        0,
        0x00,
        0x01,
        0x00,
        0x01,
      )
    val filter =
      DnsFilter(
        blocklistRepository = BlocklistRepository(object : android.content.ContextWrapper(null) {}),
        protectSocket = { true },
      )
    val q = filter.parseQuestion(query)
    assertNotNull(q)
    assertEquals("ads.doubleclick.net", q!!.qname)
    assertEquals(1, q.qtype)

    val resp = filter.buildBlockedResponse(query, q)
    assertEquals(0x12.toByte(), resp[0])
    assertEquals(0x34.toByte(), resp[1])
    assertEquals(1, resp[7].toInt() and 0xFF)
    assertTrue(resp.takeLast(4).all { it == 0.toByte() })
  }

  @Test
  fun wifiBandAndSecurityParsingAreAccurate() {
    assertEquals(WiFiBand.BAND_2_4_GHZ, WiFiBand.fromFrequencyMhz(2437))
    assertEquals(WiFiBand.BAND_5_GHZ, WiFiBand.fromFrequencyMhz(5180))
    assertEquals(WiFiBand.BAND_6_GHZ, WiFiBand.fromFrequencyMhz(5955))

    assertEquals(SecurityType.WPA3, WiFiRepository.parseSecurity("[RSN-SAE-CCMP][ESS]"))
    assertEquals(SecurityType.WPA2_WPA3, WiFiRepository.parseSecurity("[RSN-PSK+SAE-CCMP][ESS]"))
    assertEquals(SecurityType.WPA2, WiFiRepository.parseSecurity("[WPA2-PSK-CCMP][ESS]"))
    assertEquals(SecurityType.WPA, WiFiRepository.parseSecurity("[WPA-PSK-TKIP][ESS]"))
    assertEquals(
      SecurityType.WPA_WPA2,
      WiFiRepository.parseSecurity("[WPA-PSK-TKIP+CCMP][WPA2-PSK-TKIP+CCMP][ESS]"),
    )
    assertEquals(SecurityType.OWE, WiFiRepository.parseSecurity("[OWE][ESS]"))
    assertEquals(SecurityType.WEP, WiFiRepository.parseSecurity("[WEP][ESS]"))
    assertEquals(SecurityType.ENTERPRISE, WiFiRepository.parseSecurity("[WPA2-EAP-CCMP][ESS]"))
    assertEquals(
      SecurityType.WPA3_ENTERPRISE,
      WiFiRepository.parseSecurity("[RSN-EAP-CCMP][SUITE_B_192][ESS]"),
    )
    assertEquals(SecurityType.OPEN, WiFiRepository.parseSecurity("[ESS]"))
    assertEquals(SecurityType.UNKNOWN, WiFiRepository.parseSecurity(""))

    assertEquals(3, WiFiRepository.rssiToLevel(-50))
    assertEquals(2, WiFiRepository.rssiToLevel(-62))
    assertEquals(1, WiFiRepository.rssiToLevel(-74))
    assertEquals(0, WiFiRepository.rssiToLevel(-85))
  }

  @Test
  fun connectResultMapperMapsFailuresAndCancellations() {
    assertEquals(ConnectResult.Failed, ConnectResultMapper.map(SpecifierRawEvent.Unavailable))
    assertEquals(ConnectResult.Failed, ConnectResultMapper.map(SpecifierRawEvent.LostDuringConnect))
    assertEquals(ConnectResult.Failed, ConnectResultMapper.map(SpecifierRawEvent.Timeout))
    assertEquals(ConnectResult.Cancelled, ConnectResultMapper.map(SpecifierRawEvent.ExplicitCancel))
    assertEquals(
      ConnectResult.Cancelled,
      ConnectResultMapper.mapThrowable(CancellationException("cancelled")),
    )
    assertEquals(ConnectResult.Failed, ConnectResultMapper.mapThrowable(IllegalStateException("err")))
  }

  @Test
  fun keystoreCryptoHelperFallbackEncryptsAndDecrypts() {
    val tempDir = java.nio.file.Files.createTempDirectory("wh_crypto_test").toFile()
    try {
      val fakeContext =
        object : android.content.ContextWrapper(null) {
          override fun getApplicationContext(): android.content.Context = this

          override fun getFilesDir(): java.io.File = tempDir
        }
      com.example.data.local.KeystoreCryptoHelper.init(fakeContext)
      val encrypted = com.example.data.local.KeystoreCryptoHelper.encrypt("MySecretPass123!")
      assertNotNull(encrypted)
      val decrypted = com.example.data.local.KeystoreCryptoHelper.decrypt(encrypted)
      assertEquals("MySecretPass123!", decrypted)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun blocklistNormalizerAndDohBypassWork() {
    val repo = BlocklistRepository(object : android.content.ContextWrapper(null) {})
    assertEquals("graph.facebook.com", repo.normalizeDomain("graph.facebook.com/tr"))
    assertEquals("doubleclick.net", repo.normalizeDomain("0.0.0.0 *.doubleclick.net:443"))
    assertEquals("ads.youtube.com", repo.normalizeDomain("https://ads.youtube.com/pagead?id=1"))

    val filter = DnsFilter(repo) { true }
    filter.adBlockingEnabled = true
    assertTrue(filter.isBlockedDomain("dns.google"))
    assertTrue(filter.isBlockedDomain("mozilla.cloudflare-dns.com"))
  }

  @Test
  fun tlsSniAndHttpHostExtractorsWork() {
    val httpPayload = "GET /ads HTTP/1.1\r\nHost: ads.doubleclick.net:80\r\n\r\n".toByteArray()
    assertEquals(
      "ads.doubleclick.net",
      com.example.vpn.TunnelForwarder.extractHttpHost(httpPayload),
    )

    // Minimal valid TLS ClientHello with SNI = pagead2.googlesyndication.com
    val hostBytes = "pagead2.googlesyndication.com".toByteArray(Charsets.US_ASCII)
    val sniListLen = 3 + hostBytes.size
    val extPayloadLen = 2 + sniListLen
    val extensionsLen = 4 + extPayloadLen
    val clientHelloBodyLen = 2 + 32 + 1 + 2 + 2 + 1 + 1 + 2 + extensionsLen
    val totalLen = 5 + 4 + clientHelloBodyLen
    val buf = ByteArray(totalLen)
    buf[0] = 0x16 // Handshake
    buf[1] = 0x03
    buf[2] = 0x01
    buf[3] = (((4 + clientHelloBodyLen) ushr 8) and 0xFF).toByte()
    buf[4] = ((4 + clientHelloBodyLen) and 0xFF).toByte()
    buf[5] = 0x01 // ClientHello
    var p = 9 + 2 + 32
    buf[p++] = 0 // Session ID len = 0
    buf[p++] = 0; buf[p++] = 2 // Cipher suites len = 2
    buf[p++] = 0x13; buf[p++] = 0x01
    buf[p++] = 1; buf[p++] = 0 // Compression methods len = 1
    buf[p++] = ((extensionsLen ushr 8) and 0xFF).toByte()
    buf[p++] = (extensionsLen and 0xFF).toByte()
    buf[p++] = 0; buf[p++] = 0 // server_name extension (0x0000)
    buf[p++] = ((extPayloadLen ushr 8) and 0xFF).toByte()
    buf[p++] = (extPayloadLen and 0xFF).toByte()
    buf[p++] = ((sniListLen ushr 8) and 0xFF).toByte()
    buf[p++] = (sniListLen and 0xFF).toByte()
    buf[p++] = 0 // host_name type
    buf[p++] = ((hostBytes.size ushr 8) and 0xFF).toByte()
    buf[p++] = (hostBytes.size and 0xFF).toByte()
    System.arraycopy(hostBytes, 0, buf, p, hostBytes.size)

    assertEquals(
      "pagead2.googlesyndication.com",
      com.example.vpn.TunnelForwarder.extractTlsSni(buf),
    )
  }

  @Test
  fun ipv6UdpAndTcpRstPacketsParseCleanly() {
    val srcIp = ByteArray(16).apply { this[0] = 0xFD.toByte(); this[15] = 2 }
    val dstIp = ByteArray(16).apply { this[0] = 0x20.toByte(); this[15] = 1 }
    val udpPkt = IpPacket.buildIpv6UdpPacket(srcIp, 53, dstIp, 51000, byteArrayOf(1, 2, 3))
    val parsedIp = IpPacket.parseIpv6(udpPkt, udpPkt.size)
    assertNotNull(parsedIp)
    val parsedUdp = IpPacket.parseIpv6Udp(udpPkt, parsedIp!!)
    assertNotNull(parsedUdp)
    assertEquals(53, parsedUdp!!.srcPort)
    assertEquals(51000, parsedUdp.dstPort)
    assertEquals(3, parsedUdp.payloadLength)

    val rstPkt = IpPacket.buildIpv6TcpRstPacket(dstIp, 443, srcIp, 52000, 10L, 20L)
    val parsedRstIp = IpPacket.parseIpv6(rstPkt, rstPkt.size)!!
    val parsedRstTcp = IpPacket.parseIpv6Tcp(rstPkt, parsedRstIp)!!
    assertEquals(443, parsedRstTcp.srcPort)
    assertEquals(52000, parsedRstTcp.dstPort)
    assertEquals(IpPacket.TCP_RST or IpPacket.TCP_ACK, parsedRstTcp.flags)
  }

  @Test
  fun tcpSynAckIncludesMssOptionAndProtectedDomainsStayAllowed() {
    val srcIp = byteArrayOf(1, 1, 1, 1)
    val dstIp = byteArrayOf(10, 10, 10, 2)
    val synAck = IpPacket.buildTcpSynAckPacket(srcIp, 443, dstIp, 51234, 100L, 200L, mss = 1460)
    val parsedIp = IpPacket.parseIpv4(synAck, synAck.size)!!
    val parsedTcp = IpPacket.parseTcp(synAck, parsedIp)!!
    assertEquals(24, parsedTcp.headerLen)
    assertEquals(IpPacket.TCP_SYN or IpPacket.TCP_ACK, parsedTcp.flags)
    assertEquals(0x02, synAck[40].toInt() and 0xFF)
    assertEquals(0x04, synAck[41].toInt() and 0xFF)
    assertEquals(1460, ((synAck[42].toInt() and 0xFF) shl 8) or (synAck[43].toInt() and 0xFF))

    val repo = BlocklistRepository(object : android.content.ContextWrapper(null) {})
    val filter = DnsFilter(repo) { true }
    filter.adBlockingEnabled = true
    assertFalse(filter.isBlockedDomain("connectivitycheck.gstatic.com"))
    assertFalse(filter.isBlockedDomain("rr1---sn-4g5e6nze.googlevideo.com"))
    assertFalse(filter.isBlockedDomain("youtubei.googleapis.com"))
  }

  @Test
  fun quicLongHeaderDetectionAndAlternatePortsWork() {
    val quicV1 = byteArrayOf(0xC0.toByte(), 0x00, 0x00, 0x00, 0x01, 0x08, 0x00)
    assertTrue(com.example.vpn.TunnelForwarder.isQuicPacket(quicV1, 0, quicV1.size))

    val nonQuic = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07)
    assertFalse(com.example.vpn.TunnelForwarder.isQuicPacket(nonQuic, 0, nonQuic.size))

    val httpAlt = "GET /ad.js HTTP/1.1\r\nHost: ads.doubleclick.net:8080\r\n\r\n".toByteArray()
    assertEquals(
      "ads.doubleclick.net",
      com.example.vpn.TunnelForwarder.extractHostHeaderOrSni(httpAlt, 8080),
    )
  }

  @Test
  fun hotspotConfigValidationAndSecurityParsingWork() {
    assertEquals(
      com.example.domain.model.HotspotSecurityType.OPEN,
      com.example.domain.model.HotspotSecurityType.fromName("OPEN"),
    )
    assertEquals(
      com.example.domain.model.HotspotSecurityType.PASSWORD,
      com.example.domain.model.HotspotSecurityType.fromName("PASSWORD"),
    )
    assertEquals(
      com.example.domain.model.HotspotSecurityType.PASSWORD,
      com.example.domain.model.HotspotSecurityType.fromName("UNKNOWN"),
    )

    assertEquals(
      null,
      com.example.data.wifi.HotspotManager.validateConfig(
        ssid = "Wi-Fi Hub",
        securityType = com.example.domain.model.HotspotSecurityType.OPEN,
        password = "",
      ),
    )
    assertEquals(
      null,
      com.example.data.wifi.HotspotManager.validateConfig(
        ssid = "MyHotspot",
        securityType = com.example.domain.model.HotspotSecurityType.PASSWORD,
        password = "12345678",
      ),
    )
    assertEquals(
      com.example.domain.model.HotspotErrorType.SSID_REQUIRED,
      com.example.data.wifi.HotspotManager.validateConfig(
        ssid = "   ",
        securityType = com.example.domain.model.HotspotSecurityType.OPEN,
        password = "",
      ),
    )
    assertEquals(
      com.example.domain.model.HotspotErrorType.SSID_REQUIRED,
      com.example.data.wifi.HotspotManager.validateConfig(
        ssid = "A".repeat(33),
        securityType = com.example.domain.model.HotspotSecurityType.OPEN,
        password = "",
      ),
    )
    assertEquals(
      com.example.domain.model.HotspotErrorType.PASSWORD_TOO_SHORT,
      com.example.data.wifi.HotspotManager.validateConfig(
        ssid = "Wi-Fi Hub",
        securityType = com.example.domain.model.HotspotSecurityType.PASSWORD,
        password = "short",
      ),
    )
    assertEquals(
      com.example.domain.model.HotspotErrorType.PASSWORD_TOO_SHORT,
      com.example.data.wifi.HotspotManager.validateConfig(
        ssid = "Wi-Fi Hub",
        securityType = com.example.domain.model.HotspotSecurityType.PASSWORD,
        password = "P".repeat(64),
      ),
    )
    assertEquals(
      "DIRECT-WH-MyShare",
      com.example.data.wifi.HotspotManager.formatP2pNetworkName("MyShare"),
    )
    assertEquals(
      "DIRECT-AB-Custom",
      com.example.data.wifi.HotspotManager.formatP2pNetworkName("DIRECT-AB-Custom"),
    )
    assertTrue(
      com.example.data.wifi.HotspotManager.formatP2pNetworkName("A".repeat(40))
        .toByteArray(Charsets.UTF_8)
        .size <= 32
    )
    assertEquals(
      com.example.domain.model.HiddenConnectionRoute.VPN,
      com.example.domain.model.HiddenConnectionRoute.fromName("VPN"),
    )
    assertEquals(
      com.example.domain.model.HiddenConnectionRoute.DNS,
      com.example.domain.model.HiddenConnectionRoute.fromName("DNS"),
    )
    assertEquals(
      com.example.domain.model.HiddenConnectionRoute.NONE,
      com.example.domain.model.HiddenConnectionRoute.fromName("INVALID"),
    )
  }

  @Test
  fun remoteControlProtocol2CryptoStateMachineAndHelpersWorkCorrectly() {
    assertEquals("25725e0ac1a34cb4baaf14bbe5a650f8", com.example.domain.model.RemoteControlConfig.APP_KEY)
    assertEquals(
      "23284d0011c147728cf4ec7ba65ec94c0d1e7780474a45bb9c6d1547cae994d9",
      com.example.domain.model.RemoteControlConfig.SIGNING_SECRET,
    )
    assertEquals(
      "https://pixel-perfect-replay-00421.lovable.app/api/public/app/25725e0ac1a34cb4baaf14bbe5a650f8/check",
      com.example.domain.model.RemoteControlConfig.CHECK_ENDPOINT,
    )
    assertEquals(500L, com.example.domain.model.RemoteControlConfig.DEFAULT_CHECK_INTERVAL_MS)
    assertEquals(10L, com.example.domain.model.RemoteControlConfig.MAX_LEASE_SECONDS)
    assertEquals(300L, com.example.domain.model.RemoteControlConfig.MAX_CLOCK_SKEW_SECONDS)

    // Default state must be fail-closed on neutral CHECKING
    val initialState = com.example.domain.model.RemoteControlState()
    assertFalse(initialState.isContentAllowed)
    assertFalse(initialState.adsEnabled)
    assertEquals(com.example.domain.model.RemoteGatePhase.CHECKING, initialState.phase)

    // Offline state allows app operation while disabling ads until online verification succeeds
    val offlineState =
      com.example.domain.model.RemoteControlState(
        phase = com.example.domain.model.RemoteGatePhase.OFFLINE_ALLOWED,
        reason = com.example.domain.model.RemoteDenialReason.UNREACHABLE,
        adsEnabled = false,
        unreachableCause = com.example.domain.model.UnreachableCause.NETWORK_OFFLINE,
      )
    assertTrue(offlineState.isContentAllowed)
    assertFalse(offlineState.adsEnabled)

    // RemoteControlClient enforces HTTPS endpoint
    var rejectedHttp = false
    try {
      com.example.data.control.RemoteControlClient(endpoint = "http://insecure.example.com/check")
    } catch (_: IllegalArgumentException) {
      rejectedHttp = true
    }
    assertTrue(rejectedHttp)

    // Device proof format & nonce generation
    val nonce = com.example.data.control.RemoteControlCrypto.generateNonce(16)
    assertTrue(nonce.length >= 32)
    assertEquals(
      "$nonce|dev-1|KEY-123|abcd|active|1700000000",
      com.example.data.control.RemoteControlCrypto.buildDeviceProofMessage(
        nonce = nonce,
        deviceId = "dev-1",
        accessKey = "KEY-123",
        certificateSha256 = "abcd",
        activity = "active",
        requestTs = 1_700_000_000L,
      ),
    )

    // Real P-256 ECDSA ASN.1 DER -> 64-byte IEEE P1363 conversion
    val kpg = java.security.KeyPairGenerator.getInstance("EC")
    kpg.initialize(java.security.spec.ECGenParameterSpec("secp256r1"))
    val kp = kpg.generateKeyPair()
    val sig = java.security.Signature.getInstance("SHA256withECDSA")
    sig.initSign(kp.private)
    sig.update("test-payload".toByteArray(Charsets.UTF_8))
    val der = sig.sign()
    val p1363 = com.example.data.control.RemoteControlCrypto.derEcdsaToP1363(der)
    assertEquals(64, p1363.size)

    // HMAC-SHA256 lowercase hex + constant-time compare
    val mac =
      com.example.data.control.RemoteControlCrypto.hmacSha256Hex(
        com.example.domain.model.RemoteControlConfig.SIGNING_SECRET,
        "sample-signed-payload",
      )
    assertTrue(com.example.data.control.RemoteControlCrypto.isValidLowerHex64(mac))
    assertTrue(com.example.data.control.RemoteControlCrypto.constantTimeEquals(mac, mac))
    assertFalse(com.example.data.control.RemoteControlCrypto.constantTimeEquals(mac, "0".repeat(64)))

    // Known reasons mapping (unknown fails closed as null)
    assertEquals(
      com.example.domain.model.RemoteDenialReason.OK,
      com.example.domain.model.RemoteDenialReason.fromWire("ok"),
    )
    assertEquals(
      com.example.domain.model.RemoteDenialReason.KEY_FULL,
      com.example.domain.model.RemoteDenialReason.fromWire("key_full"),
    )
    assertEquals(
      com.example.domain.model.RemoteDenialReason.REPLAY,
      com.example.domain.model.RemoteDenialReason.fromWire("replay"),
    )
    assertEquals(null, com.example.domain.model.RemoteDenialReason.fromWire("unknown_reason"))

    // Single state machine priority: deny > key gate > forced update > content
    val offState =
      com.example.data.control.RemoteControlManager.reduceVerifiedState(
        verified =
          com.example.data.control.RemoteServerResult.Verified(
            allowed = false,
            reason = com.example.domain.model.RemoteDenialReason.OFF,
            ts = 1_700_000_000L,
            adsEnabled = true,
            action = "exit",
            keyRequired = true,
            signatureRequired = false,
            checkIntervalMs = 3_000L,
            leaseSeconds = 10L,
            update = com.example.domain.model.RemoteUpdateInfo(true, "https://example.com", "Update"),
          ),
        nowMonoMs = 1_000L,
        hasSavedKey = false,
        showKeyError = false,
      )
    assertEquals(com.example.domain.model.RemoteGatePhase.EXIT_TASK, offState.phase)
    assertFalse(offState.adsEnabled)

    val keyGateState =
      com.example.data.control.RemoteControlManager.reduceVerifiedState(
        verified =
          com.example.data.control.RemoteServerResult.Verified(
            allowed = false,
            reason = com.example.domain.model.RemoteDenialReason.KEY_EXPIRED,
            ts = 1_700_000_000L,
            adsEnabled = true,
            action = "lock",
            keyRequired = true,
            signatureRequired = false,
            checkIntervalMs = 3_000L,
            leaseSeconds = 10L,
            update = null,
          ),
        nowMonoMs = 1_000L,
        hasSavedKey = false,
        showKeyError = true,
      )
    assertEquals(com.example.domain.model.RemoteGatePhase.KEY_GATE, keyGateState.phase)
    assertEquals(com.example.domain.model.RemoteDenialReason.KEY_EXPIRED, keyGateState.keyErrorReason)
    assertFalse(keyGateState.adsEnabled)

    val updateState =
      com.example.data.control.RemoteControlManager.reduceVerifiedState(
        verified =
          com.example.data.control.RemoteServerResult.Verified(
            allowed = true,
            reason = com.example.domain.model.RemoteDenialReason.OK,
            ts = 1_700_000_000L,
            adsEnabled = true,
            action = "allow",
            keyRequired = false,
            signatureRequired = false,
            checkIntervalMs = 3_000L,
            leaseSeconds = 10L,
            update =
              com.example.domain.model.RemoteUpdateInfo(
                enabled = true,
                url = "https://example.com/app",
                buttonLabel = "Install v2",
              ),
          ),
        nowMonoMs = 5_000L,
        hasSavedKey = false,
        showKeyError = false,
      )
    assertEquals(com.example.domain.model.RemoteGatePhase.FORCED_UPDATE, updateState.phase)
    assertEquals("Install v2", updateState.updateInfo?.buttonLabel)
    assertFalse(updateState.adsEnabled)

    val allowedState =
      com.example.data.control.RemoteControlManager.reduceVerifiedState(
        verified =
          com.example.data.control.RemoteServerResult.Verified(
            allowed = true,
            reason = com.example.domain.model.RemoteDenialReason.OK,
            ts = 1_700_000_000L,
            adsEnabled = true,
            action = "allow",
            keyRequired = false,
            signatureRequired = false,
            checkIntervalMs = 3_000L,
            leaseSeconds = 10L,
            update = null,
          ),
        nowMonoMs = 5_000L,
        hasSavedKey = true,
        showKeyError = false,
      )
    assertEquals(com.example.domain.model.RemoteGatePhase.ALLOWED, allowedState.phase)
    assertTrue(allowedState.isContentAllowed)
    assertTrue(allowedState.adsEnabled)
    assertEquals(15_000L, allowedState.leaseExpiresMonoMs)

    // Update URL sanitizer allows only HTTPS with non-blank host
    assertEquals(
      "https://example.com/update.apk",
      com.example.data.control.RemoteControlClient.sanitizeUpdateUrl("https://example.com/update.apk"),
    )
    assertEquals(
      null,
      com.example.data.control.RemoteControlClient.sanitizeUpdateUrl("http://example.com/update.apk"),
    )
    assertEquals(
      null,
      com.example.data.control.RemoteControlClient.sanitizeUpdateUrl("javascript:alert(1)"),
    )
  }

  @Test
  fun dnsSignalStatusDefaultsAndStateUpdatesWork() {
    val defaultStatus = com.example.domain.model.DnsSignalStatus()
    assertFalse(defaultStatus.isEnabled)
    assertFalse(defaultStatus.isActive)
    assertEquals("1.1.1.1", defaultStatus.serverIp)
    assertEquals(0L, defaultStatus.latencyMs)

    com.example.service.NetworkBalancerService.markDnsSignalEnabled(
      serverIp = "94.140.14.14",
      isActive = true,
    )
    val enabled = com.example.service.NetworkBalancerService.dnsSignalStatus.value
    assertTrue(enabled.isEnabled)
    assertTrue(enabled.isActive)
    assertEquals("94.140.14.14", enabled.serverIp)

    com.example.service.NetworkBalancerService.updateDnsSignalDisabled()
    val disabled = com.example.service.NetworkBalancerService.dnsSignalStatus.value
    assertFalse(disabled.isEnabled)
    assertFalse(disabled.isActive)
    assertEquals("1.1.1.1", disabled.serverIp)
  }
}
