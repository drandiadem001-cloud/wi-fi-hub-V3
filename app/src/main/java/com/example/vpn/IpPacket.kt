package com.example.vpn

import java.net.InetAddress

object IpPacket {
  const val PROTOCOL_TCP = 6
  const val PROTOCOL_UDP = 17

  const val TCP_FIN = 0x01
  const val TCP_SYN = 0x02
  const val TCP_RST = 0x04
  const val TCP_PSH = 0x08
  const val TCP_ACK = 0x10

  data class ParsedIpv4(
    val headerLen: Int,
    val totalLen: Int,
    val protocol: Int,
    val srcIp: ByteArray,
    val dstIp: ByteArray,
  )

  data class ParsedUdp(
    val srcPort: Int,
    val dstPort: Int,
    val payloadOffset: Int,
    val payloadLength: Int,
  )

  data class ParsedTcp(
    val srcPort: Int,
    val dstPort: Int,
    val seqNum: Long,
    val ackNum: Long,
    val headerLen: Int,
    val flags: Int,
    val window: Int,
    val payloadOffset: Int,
    val payloadLength: Int,
  )

  fun parseIpv4(packet: ByteArray, length: Int): ParsedIpv4? {
    if (length < 20) return null
    val version = (packet[0].toInt() ushr 4) and 0x0F
    if (version != 4) return null
    val ihl = (packet[0].toInt() and 0x0F) * 4
    if (ihl < 20 || length < ihl) return null
    val totalLen = ((packet[2].toInt() and 0xFF) shl 8) or (packet[3].toInt() and 0xFF)
    if (totalLen < ihl || totalLen > length) return null
    val protocol = packet[9].toInt() and 0xFF
    val srcIp = packet.copyOfRange(12, 16)
    val dstIp = packet.copyOfRange(16, 20)
    return ParsedIpv4(ihl, totalLen, protocol, srcIp, dstIp)
  }

  fun parseUdp(packet: ByteArray, ip: ParsedIpv4): ParsedUdp? {
    val offset = ip.headerLen
    if (ip.totalLen < offset + 8) return null
    val srcPort = ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)
    val dstPort =
      ((packet[offset + 2].toInt() and 0xFF) shl 8) or (packet[offset + 3].toInt() and 0xFF)
    val udpLen =
      ((packet[offset + 4].toInt() and 0xFF) shl 8) or (packet[offset + 5].toInt() and 0xFF)
    val payloadOffset = offset + 8
    val payloadLength = (udpLen - 8).coerceAtLeast(0).coerceAtMost(ip.totalLen - payloadOffset)
    return ParsedUdp(srcPort, dstPort, payloadOffset, payloadLength)
  }

  fun parseTcp(packet: ByteArray, ip: ParsedIpv4): ParsedTcp? {
    val offset = ip.headerLen
    if (ip.totalLen < offset + 20) return null
    val srcPort = ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)
    val dstPort =
      ((packet[offset + 2].toInt() and 0xFF) shl 8) or (packet[offset + 3].toInt() and 0xFF)
    val seqNum = readUInt32(packet, offset + 4)
    val ackNum = readUInt32(packet, offset + 8)
    val dataOffset = ((packet[offset + 12].toInt() ushr 4) and 0x0F) * 4
    if (dataOffset < 20 || ip.totalLen < offset + dataOffset) return null
    val flags = packet[offset + 13].toInt() and 0x3F
    val window =
      ((packet[offset + 14].toInt() and 0xFF) shl 8) or (packet[offset + 15].toInt() and 0xFF)
    val payloadOffset = offset + dataOffset
    val payloadLength = (ip.totalLen - payloadOffset).coerceAtLeast(0)
    return ParsedTcp(
      srcPort = srcPort,
      dstPort = dstPort,
      seqNum = seqNum,
      ackNum = ackNum,
      headerLen = dataOffset,
      flags = flags,
      window = window,
      payloadOffset = payloadOffset,
      payloadLength = payloadLength,
    )
  }

  fun buildUdpPacket(
    srcIp: ByteArray,
    srcPort: Int,
    dstIp: ByteArray,
    dstPort: Int,
    payload: ByteArray,
    payloadLen: Int = payload.size,
  ): ByteArray {
    val ipHeaderLen = 20
    val udpLen = 8 + payloadLen
    val totalLen = ipHeaderLen + udpLen
    val out = ByteArray(totalLen)

    writeIpv4Header(out, totalLen, PROTOCOL_UDP, srcIp, dstIp)

    // UDP header
    writeUInt16(out, ipHeaderLen, srcPort)
    writeUInt16(out, ipHeaderLen + 2, dstPort)
    writeUInt16(out, ipHeaderLen + 4, udpLen)
    writeUInt16(out, ipHeaderLen + 6, 0)
    System.arraycopy(payload, 0, out, ipHeaderLen + 8, payloadLen)

    val udpChecksum = computeTransportChecksum(out, ipHeaderLen, udpLen, PROTOCOL_UDP, srcIp, dstIp)
    writeUInt16(out, ipHeaderLen + 6, if (udpChecksum == 0) 0xFFFF else udpChecksum)
    return out
  }

  fun buildTcpPacket(
    srcIp: ByteArray,
    srcPort: Int,
    dstIp: ByteArray,
    dstPort: Int,
    seqNum: Long,
    ackNum: Long,
    flags: Int,
    window: Int = 65535,
    payload: ByteArray = EMPTY_BYTES,
    payloadLen: Int = payload.size,
  ): ByteArray {
    val ipHeaderLen = 20
    val tcpHeaderLen = 20
    val tcpLen = tcpHeaderLen + payloadLen
    val totalLen = ipHeaderLen + tcpLen
    val out = ByteArray(totalLen)

    writeIpv4Header(out, totalLen, PROTOCOL_TCP, srcIp, dstIp)

    // TCP header
    writeUInt16(out, ipHeaderLen, srcPort)
    writeUInt16(out, ipHeaderLen + 2, dstPort)
    writeUInt32(out, ipHeaderLen + 4, seqNum)
    writeUInt32(out, ipHeaderLen + 8, ackNum)
    out[ipHeaderLen + 12] = ((tcpHeaderLen / 4) shl 4).toByte()
    out[ipHeaderLen + 13] = (flags and 0x3F).toByte()
    writeUInt16(out, ipHeaderLen + 14, window.coerceIn(0, 65535))
    writeUInt16(out, ipHeaderLen + 16, 0) // checksum placeholder
    writeUInt16(out, ipHeaderLen + 18, 0) // urgent pointer
    if (payloadLen > 0) {
      System.arraycopy(payload, 0, out, ipHeaderLen + tcpHeaderLen, payloadLen)
    }

    val tcpChecksum = computeTransportChecksum(out, ipHeaderLen, tcpLen, PROTOCOL_TCP, srcIp, dstIp)
    writeUInt16(out, ipHeaderLen + 16, tcpChecksum)
    return out
  }

  fun buildTcpSynAckPacket(
    srcIp: ByteArray,
    srcPort: Int,
    dstIp: ByteArray,
    dstPort: Int,
    seqNum: Long,
    ackNum: Long,
    mss: Int = 1460,
    window: Int = 65535,
  ): ByteArray {
    val ipHeaderLen = 20
    val tcpHeaderLen = 24
    val totalLen = ipHeaderLen + tcpHeaderLen
    val out = ByteArray(totalLen)

    writeIpv4Header(out, totalLen, PROTOCOL_TCP, srcIp, dstIp)

    writeUInt16(out, ipHeaderLen, srcPort)
    writeUInt16(out, ipHeaderLen + 2, dstPort)
    writeUInt32(out, ipHeaderLen + 4, seqNum)
    writeUInt32(out, ipHeaderLen + 8, ackNum)
    out[ipHeaderLen + 12] = ((tcpHeaderLen / 4) shl 4).toByte()
    out[ipHeaderLen + 13] = (TCP_SYN or TCP_ACK).toByte()
    writeUInt16(out, ipHeaderLen + 14, window.coerceIn(0, 65535))
    writeUInt16(out, ipHeaderLen + 16, 0)
    writeUInt16(out, ipHeaderLen + 18, 0)
    // TCP Option: Maximum Segment Size (Kind=2, Len=4, MSS=1460)
    out[ipHeaderLen + 20] = 0x02
    out[ipHeaderLen + 21] = 0x04
    writeUInt16(out, ipHeaderLen + 22, mss.coerceIn(536, 1460))

    val tcpChecksum = computeTransportChecksum(out, ipHeaderLen, tcpHeaderLen, PROTOCOL_TCP, srcIp, dstIp)
    writeUInt16(out, ipHeaderLen + 16, tcpChecksum)
    return out
  }

  data class ParsedIpv6(
    val nextHeader: Int,
    val payloadLen: Int,
    val srcIp: ByteArray,
    val dstIp: ByteArray,
    val headerLen: Int = 40,
  )

  fun parseIpv6(packet: ByteArray, length: Int): ParsedIpv6? {
    if (length < 40) return null
    val version = (packet[0].toInt() ushr 4) and 0x0F
    if (version != 6) return null
    val payloadLen = ((packet[4].toInt() and 0xFF) shl 8) or (packet[5].toInt() and 0xFF)
    if (40 + payloadLen > length) return null
    val nextHeader = packet[6].toInt() and 0xFF
    val srcIp = packet.copyOfRange(8, 24)
    val dstIp = packet.copyOfRange(24, 40)
    return ParsedIpv6(nextHeader = nextHeader, payloadLen = payloadLen, srcIp = srcIp, dstIp = dstIp)
  }

  fun parseIpv6Udp(packet: ByteArray, ip: ParsedIpv6): ParsedUdp? {
    val offset = ip.headerLen
    val totalLen = ip.headerLen + ip.payloadLen
    if (totalLen < offset + 8) return null
    val srcPort = ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)
    val dstPort =
      ((packet[offset + 2].toInt() and 0xFF) shl 8) or (packet[offset + 3].toInt() and 0xFF)
    val udpLen =
      ((packet[offset + 4].toInt() and 0xFF) shl 8) or (packet[offset + 5].toInt() and 0xFF)
    val payloadOffset = offset + 8
    val payloadLength = (udpLen - 8).coerceAtLeast(0).coerceAtMost(totalLen - payloadOffset)
    return ParsedUdp(srcPort, dstPort, payloadOffset, payloadLength)
  }

  fun parseIpv6Tcp(packet: ByteArray, ip: ParsedIpv6): ParsedTcp? {
    val offset = ip.headerLen
    val totalLen = ip.headerLen + ip.payloadLen
    if (totalLen < offset + 20) return null
    val srcPort = ((packet[offset].toInt() and 0xFF) shl 8) or (packet[offset + 1].toInt() and 0xFF)
    val dstPort =
      ((packet[offset + 2].toInt() and 0xFF) shl 8) or (packet[offset + 3].toInt() and 0xFF)
    val seqNum = readUInt32(packet, offset + 4)
    val ackNum = readUInt32(packet, offset + 8)
    val dataOffset = ((packet[offset + 12].toInt() ushr 4) and 0x0F) * 4
    if (dataOffset < 20 || totalLen < offset + dataOffset) return null
    val flags = packet[offset + 13].toInt() and 0x3F
    val window =
      ((packet[offset + 14].toInt() and 0xFF) shl 8) or (packet[offset + 15].toInt() and 0xFF)
    val payloadOffset = offset + dataOffset
    val payloadLength = (totalLen - payloadOffset).coerceAtLeast(0)
    return ParsedTcp(
      srcPort = srcPort,
      dstPort = dstPort,
      seqNum = seqNum,
      ackNum = ackNum,
      headerLen = dataOffset,
      flags = flags,
      window = window,
      payloadOffset = payloadOffset,
      payloadLength = payloadLength,
    )
  }

  fun buildIpv6UdpPacket(
    srcIp: ByteArray,
    srcPort: Int,
    dstIp: ByteArray,
    dstPort: Int,
    payload: ByteArray,
    payloadLen: Int = payload.size,
  ): ByteArray {
    val ipHeaderLen = 40
    val udpLen = 8 + payloadLen
    val out = ByteArray(ipHeaderLen + udpLen)
    writeIpv6Header(out, udpLen, PROTOCOL_UDP, srcIp, dstIp)
    writeUInt16(out, ipHeaderLen, srcPort)
    writeUInt16(out, ipHeaderLen + 2, dstPort)
    writeUInt16(out, ipHeaderLen + 4, udpLen)
    writeUInt16(out, ipHeaderLen + 6, 0)
    System.arraycopy(payload, 0, out, ipHeaderLen + 8, payloadLen)
    val checksum = computeIpv6TransportChecksum(out, ipHeaderLen, udpLen, PROTOCOL_UDP, srcIp, dstIp)
    writeUInt16(out, ipHeaderLen + 6, if (checksum == 0) 0xFFFF else checksum)
    return out
  }

  fun buildIpv6TcpRstPacket(
    srcIp: ByteArray,
    srcPort: Int,
    dstIp: ByteArray,
    dstPort: Int,
    seqNum: Long,
    ackNum: Long,
  ): ByteArray {
    val ipHeaderLen = 40
    val tcpLen = 20
    val out = ByteArray(ipHeaderLen + tcpLen)
    writeIpv6Header(out, tcpLen, PROTOCOL_TCP, srcIp, dstIp)
    writeUInt16(out, ipHeaderLen, srcPort)
    writeUInt16(out, ipHeaderLen + 2, dstPort)
    writeUInt32(out, ipHeaderLen + 4, seqNum)
    writeUInt32(out, ipHeaderLen + 8, ackNum)
    out[ipHeaderLen + 12] = ((tcpLen / 4) shl 4).toByte()
    out[ipHeaderLen + 13] = (TCP_RST or TCP_ACK).toByte()
    writeUInt16(out, ipHeaderLen + 14, 0)
    writeUInt16(out, ipHeaderLen + 16, 0)
    writeUInt16(out, ipHeaderLen + 18, 0)
    val checksum = computeIpv6TransportChecksum(out, ipHeaderLen, tcpLen, PROTOCOL_TCP, srcIp, dstIp)
    writeUInt16(out, ipHeaderLen + 16, checksum)
    return out
  }

  private fun writeIpv6Header(
    out: ByteArray,
    payloadLen: Int,
    nextHeader: Int,
    srcIp: ByteArray,
    dstIp: ByteArray,
  ) {
    out[0] = 0x60.toByte()
    out[1] = 0x00
    out[2] = 0x00
    out[3] = 0x00
    writeUInt16(out, 4, payloadLen)
    out[6] = nextHeader.toByte()
    out[7] = 64.toByte()
    System.arraycopy(srcIp, 0, out, 8, 16)
    System.arraycopy(dstIp, 0, out, 24, 16)
  }

  private fun computeIpv6TransportChecksum(
    packet: ByteArray,
    transportOffset: Int,
    transportLen: Int,
    protocol: Int,
    srcIp: ByteArray,
    dstIp: ByteArray,
  ): Int {
    var sum = 0L
    var i = 0
    while (i < 16) {
      sum += ((srcIp[i].toInt() and 0xFF) shl 8) or (srcIp[i + 1].toInt() and 0xFF)
      sum += ((dstIp[i].toInt() and 0xFF) shl 8) or (dstIp[i + 1].toInt() and 0xFF)
      i += 2
    }
    sum += ((transportLen ushr 16) and 0xFFFF).toLong()
    sum += (transportLen and 0xFFFF).toLong()
    sum += protocol.toLong()
    return computeOneComplementSum(packet, transportOffset, transportLen, sum)
  }

  private fun writeIpv4Header(
    out: ByteArray,
    totalLen: Int,
    protocol: Int,
    srcIp: ByteArray,
    dstIp: ByteArray,
  ) {
    out[0] = 0x45.toByte()
    out[1] = 0x00
    writeUInt16(out, 2, totalLen)
    writeUInt16(out, 4, 0)
    out[6] = 0x40.toByte() // Don't Fragment
    out[7] = 0x00
    out[8] = 64.toByte() // TTL
    out[9] = protocol.toByte()
    writeUInt16(out, 10, 0) // checksum placeholder
    System.arraycopy(srcIp, 0, out, 12, 4)
    System.arraycopy(dstIp, 0, out, 16, 4)
    val ipChecksum = computeOneComplementSum(out, 0, 20, initialSum = 0L)
    writeUInt16(out, 10, ipChecksum)
  }

  fun computeTransportChecksum(
    packet: ByteArray,
    transportOffset: Int,
    transportLen: Int,
    protocol: Int,
    srcIp: ByteArray,
    dstIp: ByteArray,
  ): Int {
    var sum = 0L
    sum += ((srcIp[0].toInt() and 0xFF) shl 8) or (srcIp[1].toInt() and 0xFF)
    sum += ((srcIp[2].toInt() and 0xFF) shl 8) or (srcIp[3].toInt() and 0xFF)
    sum += ((dstIp[0].toInt() and 0xFF) shl 8) or (dstIp[1].toInt() and 0xFF)
    sum += ((dstIp[2].toInt() and 0xFF) shl 8) or (dstIp[3].toInt() and 0xFF)
    sum += protocol.toLong()
    sum += transportLen.toLong()
    return computeOneComplementSum(packet, transportOffset, transportLen, sum)
  }

  private fun computeOneComplementSum(
    buf: ByteArray,
    offset: Int,
    length: Int,
    initialSum: Long,
  ): Int {
    var sum = initialSum
    var i = offset
    val end = offset + length
    while (i + 1 < end) {
      val word = ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
      sum += word
      i += 2
    }
    if (i < end) {
      sum += (buf[i].toInt() and 0xFF) shl 8
    }
    while ((sum ushr 16) != 0L) {
      sum = (sum and 0xFFFFL) + (sum ushr 16)
    }
    return (sum.inv() and 0xFFFFL).toInt()
  }

  fun ipBytesToInt(ip: ByteArray): Int =
    ((ip[0].toInt() and 0xFF) shl 24) or
      ((ip[1].toInt() and 0xFF) shl 16) or
      ((ip[2].toInt() and 0xFF) shl 8) or
      (ip[3].toInt() and 0xFF)

  fun ipBytesToInetAddress(ip: ByteArray): InetAddress = InetAddress.getByAddress(ip)

  private fun readUInt32(buf: ByteArray, offset: Int): Long =
    ((buf[offset].toLong() and 0xFFL) shl 24) or
      ((buf[offset + 1].toLong() and 0xFFL) shl 16) or
      ((buf[offset + 2].toLong() and 0xFFL) shl 8) or
      (buf[offset + 3].toLong() and 0xFFL)

  private fun writeUInt16(buf: ByteArray, offset: Int, value: Int) {
    buf[offset] = ((value ushr 8) and 0xFF).toByte()
    buf[offset + 1] = (value and 0xFF).toByte()
  }

  private fun writeUInt32(buf: ByteArray, offset: Int, value: Long) {
    buf[offset] = ((value ushr 24) and 0xFF).toByte()
    buf[offset + 1] = ((value ushr 16) and 0xFF).toByte()
    buf[offset + 2] = ((value ushr 8) and 0xFF).toByte()
    buf[offset + 3] = (value and 0xFF).toByte()
  }

  private val EMPTY_BYTES = ByteArray(0)
}
