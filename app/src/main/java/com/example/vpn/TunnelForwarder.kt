package com.example.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.VpnService
import com.example.data.wifi.WifiEventsFlow
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select

class TunnelForwarder(
  private val vpnService: VpnService,
  private val dnsFilter: DnsFilter,
  private val trafficBalancer: TrafficBalancer,
) {
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val running = AtomicBoolean(false)

  private val selector: Selector = Selector.open()
  private val priorityToTun = Channel<ByteArray>(capacity = 1024)
  private val outboundToTun = Channel<ByteArray>(capacity = 4096)
  private val pendingActions = ConcurrentLinkedQueue<() -> Unit>()

  private val tcpSessions = ConcurrentHashMap<FlowKey, TcpSession>()
  private val udpSessions = ConcurrentHashMap<FlowKey, UdpSession>()

  @Volatile private var tunInput: FileInputStream? = null
  @Volatile private var tunOutput: FileOutputStream? = null

  private var readerJob: Job? = null
  private var writerJob: Job? = null
  private var selectorJob: Job? = null
  private var cleanerJob: Job? = null

  private data class FlowKey(
    val protocol: Int,
    val srcPort: Int,
    val dstIpInt: Int,
    val dstPort: Int,
  )

  private enum class TcpState {
    CONNECTING,
    ESTABLISHED,
    CLIENT_FIN_WAIT,
    CLOSED,
  }

  private class TcpSession(
    val key: FlowKey,
    val clientIp: ByteArray,
    val serverIp: ByteArray,
    val clientPort: Int,
    val serverPort: Int,
    val channel: SocketChannel,
    @Volatile var state: TcpState,
    @Volatile var mySeq: Long,
    @Volatile var theirSeq: Long,
    @Volatile var ackedByClientSeq: Long,
    @Volatile var clientWindow: Int,
    var inspectedFirstPayload: Boolean = false,
    var clientFinReceived: Boolean = false,
    var clientShutdownDone: Boolean = false,
    var serverFinSent: Boolean = false,
    val pendingOutbound: ConcurrentLinkedQueue<ByteBuffer> = ConcurrentLinkedQueue(),
    @Volatile var lastActivityMs: Long = System.currentTimeMillis(),
  )

  private class UdpSession(
    val key: FlowKey,
    val clientIp: ByteArray,
    val serverIp: ByteArray,
    val clientPort: Int,
    val serverPort: Int,
    val channel: DatagramChannel,
    @Volatile var lastActivityMs: Long = System.currentTimeMillis(),
  )

  fun start(tunFd: java.io.FileDescriptor) {
    if (!running.compareAndSet(false, true)) return

    val tunIn = FileInputStream(tunFd)
    val tunOut = FileOutputStream(tunFd)
    tunInput = tunIn
    tunOutput = tunOut

    writerJob =
      scope.launch {
        try {
          while (isActive && running.get()) {
            // Drain all priority control/DNS packets before bulk data packets (eliminates bufferbloat)
            while (true) {
              val prio = priorityToTun.tryReceive().getOrNull() ?: break
              tunOut.write(prio)
            }
            val packet =
              select<ByteArray?> {
                priorityToTun.onReceiveCatching { it.getOrNull() }
                outboundToTun.onReceiveCatching { it.getOrNull() }
              } ?: break
            tunOut.write(packet)
          }
        } catch (_: Exception) {
        }
      }

    selectorJob = scope.launch { runSelectorLoop() }

    cleanerJob =
      scope.launch {
        while (isActive && running.get()) {
          delay(15_000L)
          cleanupIdleSessions()
          trafficBalancer.pruneIdleFlows()
        }
      }

    readerJob =
      scope.launch {
        val buf = ByteArray(32767)
        while (isActive && running.get()) {
          val len =
            try {
              tunIn.read(buf)
            } catch (_: Exception) {
              -1
            }
          if (len < 0) break
          if (len == 0) continue
          val copy = buf.copyOf(len)
          handleIncomingTunPacket(copy, len)
        }
      }
  }

  fun resetSessions() {
    pendingActions.add {
      tcpSessions.values.forEach { closeTcpSession(it, sendRst = true) }
      tcpSessions.clear()
      udpSessions.values.forEach {
        try {
          it.channel.close()
        } catch (_: Exception) {
        }
      }
      udpSessions.clear()
      trafficBalancer.reset()
      dnsFilter.clearCache()
    }
    try {
      selector.wakeup()
    } catch (_: Exception) {
    }
  }

  fun stop() {
    if (!running.compareAndSet(true, false)) return
    readerJob?.cancel()
    writerJob?.cancel()
    selectorJob?.cancel()
    cleanerJob?.cancel()
    try {
      tunInput?.close()
    } catch (_: Exception) {
    }
    try {
      tunOutput?.close()
    } catch (_: Exception) {
    }
    tunInput = null
    tunOutput = null

    tcpSessions.values.forEach {
      try {
        it.channel.close()
      } catch (_: Exception) {
      }
    }
    tcpSessions.clear()
    udpSessions.values.forEach {
      try {
        it.channel.close()
      } catch (_: Exception) {
      }
    }
    udpSessions.clear()
    try {
      selector.close()
    } catch (_: Exception) {
    }
    priorityToTun.close()
    outboundToTun.close()
    scope.cancel()
  }

  private fun handleIncomingTunPacket(packet: ByteArray, length: Int) {
    if (length < 1) return
    val version = (packet[0].toInt() ushr 4) and 0x0F
    if (version == 6) {
      handleIncomingIpv6Packet(packet, length)
      return
    }

    val ip = IpPacket.parseIpv4(packet, length) ?: return
    val dstIpInt = IpPacket.ipBytesToInt(ip.dstIp)

    when (ip.protocol) {
      IpPacket.PROTOCOL_UDP -> {
        val udp = IpPacket.parseUdp(packet, ip) ?: return
        if (udp.dstPort == 53) {
          val query =
            packet.copyOfRange(udp.payloadOffset, udp.payloadOffset + udp.payloadLength)
          scope.launch {
            val response = dnsFilter.handleDnsQuery(query)
            if (response != null) {
              val replyPkt =
                IpPacket.buildUdpPacket(
                  srcIp = ip.dstIp,
                  srcPort = udp.dstPort,
                  dstIp = ip.srcIp,
                  dstPort = udp.srcPort,
                  payload = response,
                )
              enqueuePriorityToTun(replyPkt)
            }
          }
          return
        }
        if (shouldBlockConnection(dstIpInt, udp.dstPort)) {
          return
        }
        if (
          dnsFilter.adBlockingEnabled &&
            udp.dstPort == 443 &&
            isQuicPacket(packet, udp.payloadOffset, udp.payloadLength)
        ) {
          // Drop QUIC/HTTP3 when Ad Blocker is active so browsers/video players fall back cleanly to TCP 443 SNI filtering
          return
        }
        handleUdpPayload(ip, udp, dstIpInt, packet)
      }
      IpPacket.PROTOCOL_TCP -> {
        val tcp = IpPacket.parseTcp(packet, ip) ?: return
        if (shouldBlockConnection(dstIpInt, tcp.dstPort)) {
          if ((tcp.flags and IpPacket.TCP_RST) == 0) {
            val nextAck =
              if ((tcp.flags and IpPacket.TCP_SYN) != 0) {
                (tcp.seqNum + 1) and 0xFFFFFFFFL
              } else {
                (tcp.seqNum + tcp.payloadLength.toLong()) and 0xFFFFFFFFL
              }
            sendTcpRst(ip.dstIp, tcp.dstPort, ip.srcIp, tcp.srcPort, tcp.ackNum, nextAck)
          }
          return
        }
        handleTcpPacket(ip, tcp, dstIpInt, packet)
      }
    }
  }

  private fun handleIncomingIpv6Packet(packet: ByteArray, length: Int) {
    val ip6 = IpPacket.parseIpv6(packet, length) ?: return
    when (ip6.nextHeader) {
      IpPacket.PROTOCOL_UDP -> {
        val udp = IpPacket.parseIpv6Udp(packet, ip6) ?: return
        if (udp.dstPort == 53) {
          val query =
            packet.copyOfRange(udp.payloadOffset, udp.payloadOffset + udp.payloadLength)
          scope.launch {
            val response = dnsFilter.handleDnsQuery(query)
            if (response != null) {
              val reply =
                IpPacket.buildIpv6UdpPacket(
                  srcIp = ip6.dstIp,
                  srcPort = udp.dstPort,
                  dstIp = ip6.srcIp,
                  dstPort = udp.srcPort,
                  payload = response,
                )
              enqueuePriorityToTun(reply)
            }
          }
        }
      }
      IpPacket.PROTOCOL_TCP -> {
        val tcp = IpPacket.parseIpv6Tcp(packet, ip6) ?: return
        if ((tcp.flags and IpPacket.TCP_RST) == 0) {
          val nextAck =
            if ((tcp.flags and IpPacket.TCP_SYN) != 0) {
              (tcp.seqNum + 1) and 0xFFFFFFFFL
            } else {
              (tcp.seqNum + tcp.payloadLength.toLong()) and 0xFFFFFFFFL
            }
          val rst =
            IpPacket.buildIpv6TcpRstPacket(
              srcIp = ip6.dstIp,
              srcPort = tcp.dstPort,
              dstIp = ip6.srcIp,
              dstPort = tcp.srcPort,
              seqNum = tcp.ackNum,
              ackNum = nextAck,
            )
          enqueuePriorityToTun(rst)
        }
      }
    }
  }

  private fun shouldBlockConnection(dstIpInt: Int, dstPort: Int): Boolean {
    if (dstIpInt == 0 || dstIpInt == LOOPBACK_IPV4_INT) return true
    if (!dnsFilter.adBlockingEnabled) return false
    if (dstPort == 853) return true
    if (dstPort == 443 && dstIpInt in DOH_SERVER_IPV4_INTS) return true
    return false
  }

  private fun handleUdpPayload(
    ip: IpPacket.ParsedIpv4,
    udp: IpPacket.ParsedUdp,
    dstIpInt: Int,
    packet: ByteArray,
  ) {
    val key = FlowKey(IpPacket.PROTOCOL_UDP, udp.srcPort, dstIpInt, udp.dstPort)
    val payload = packet.copyOfRange(udp.payloadOffset, udp.payloadOffset + udp.payloadLength)

    pendingActions.add {
      val existing = udpSessions[key]
      val session =
        if (existing != null && existing.channel.isOpen) {
          existing
        } else {
          try {
            val ch = DatagramChannel.open()
            ch.configureBlocking(false)
            ch.socket().receiveBufferSize = 262144
            ch.socket().sendBufferSize = 262144
            if (!vpnService.protect(ch.socket())) {
              ch.close()
              return@add
            }
            bindToActiveWifi(ch.socket())
            ch.connect(InetSocketAddress(IpPacket.ipBytesToInetAddress(ip.dstIp), udp.dstPort))
            val newSession =
              UdpSession(
                key = key,
                clientIp = ip.srcIp,
                serverIp = ip.dstIp,
                clientPort = udp.srcPort,
                serverPort = udp.dstPort,
                channel = ch,
              )
            ch.register(selector, SelectionKey.OP_READ, newSession)
            udpSessions[key] = newSession
            newSession
          } catch (_: Exception) {
            return@add
          }
        }
      session.lastActivityMs = System.currentTimeMillis()
      try {
        session.channel.write(ByteBuffer.wrap(payload))
      } catch (_: Exception) {
        udpSessions.remove(key)
        try {
          session.channel.close()
        } catch (_: Exception) {
        }
      }
    }
    try {
      selector.wakeup()
    } catch (_: Exception) {
    }
  }

  private fun handleTcpPacket(
    ip: IpPacket.ParsedIpv4,
    tcp: IpPacket.ParsedTcp,
    dstIpInt: Int,
    packet: ByteArray,
  ) {
    val key = FlowKey(IpPacket.PROTOCOL_TCP, tcp.srcPort, dstIpInt, tcp.dstPort)
    val isSyn = (tcp.flags and IpPacket.TCP_SYN) != 0
    val isAck = (tcp.flags and IpPacket.TCP_ACK) != 0
    val isFin = (tcp.flags and IpPacket.TCP_FIN) != 0
    val isRst = (tcp.flags and IpPacket.TCP_RST) != 0
    val payload =
      if (tcp.payloadLength > 0) {
        packet.copyOfRange(tcp.payloadOffset, tcp.payloadOffset + tcp.payloadLength)
      } else {
        null
      }

    pendingActions.add {
      val session = tcpSessions[key]
      if (isRst) {
        if (session != null) {
          closeTcpSession(session, sendRst = false)
          tcpSessions.remove(key)
        }
        return@add
      }

      if (isSyn && !isAck) {
        val expectedTheirSeq = (tcp.seqNum + 1) and 0xFFFFFFFFL
        if (
          session != null &&
            session.state == TcpState.CONNECTING &&
            session.theirSeq == expectedTheirSeq
        ) {
          // Ignore duplicate SYN retransmission while connect() is already in progress
          return@add
        }
        if (session != null) {
          closeTcpSession(session, sendRst = false)
          tcpSessions.remove(key)
        }
        try {
          val ch = SocketChannel.open()
          ch.configureBlocking(false)
          ch.socket().tcpNoDelay = true
          ch.socket().keepAlive = true
          ch.socket().receiveBufferSize = 262144
          ch.socket().sendBufferSize = 262144
          if (!vpnService.protect(ch.socket())) {
            ch.close()
            sendTcpRst(ip.dstIp, tcp.dstPort, ip.srcIp, tcp.srcPort, 0L, expectedTheirSeq)
            return@add
          }
          bindToActiveWifi(ch.socket())
          val remote = InetSocketAddress(IpPacket.ipBytesToInetAddress(ip.dstIp), tcp.dstPort)
          val initialSeq = (System.nanoTime() and 0x7FFFFFFFL)
          val newSession =
            TcpSession(
              key = key,
              clientIp = ip.srcIp,
              serverIp = ip.dstIp,
              clientPort = tcp.srcPort,
              serverPort = tcp.dstPort,
              channel = ch,
              state = TcpState.CONNECTING,
              mySeq = initialSeq,
              theirSeq = expectedTheirSeq,
              ackedByClientSeq = initialSeq,
              clientWindow = tcp.window.coerceAtLeast(16384),
            )
          tcpSessions[key] = newSession
          if (ch.connect(remote)) {
            onTcpConnected(newSession)
            ch.register(selector, SelectionKey.OP_READ, newSession)
          } else {
            ch.register(selector, SelectionKey.OP_CONNECT, newSession)
          }
        } catch (_: Exception) {
          sendTcpRst(ip.dstIp, tcp.dstPort, ip.srcIp, tcp.srcPort, 0L, expectedTheirSeq)
        }
        return@add
      }

      if (session == null || session.state == TcpState.CLOSED) {
        if (isFin) {
          val finAckTarget = (tcp.seqNum + (payload?.size ?: 0) + 1L) and 0xFFFFFFFFL
          sendTcpAckPacket(ip.dstIp, tcp.dstPort, ip.srcIp, tcp.srcPort, tcp.ackNum, finAckTarget)
        } else if (!isRst) {
          val ackTarget =
            if (tcp.payloadLength > 0) (tcp.seqNum + tcp.payloadLength) and 0xFFFFFFFFL
            else (tcp.seqNum + 1) and 0xFFFFFFFFL
          sendTcpRst(ip.dstIp, tcp.dstPort, ip.srcIp, tcp.srcPort, tcp.ackNum, ackTarget)
        }
        return@add
      }

      session.lastActivityMs = System.currentTimeMillis()
      session.clientWindow = tcp.window.coerceAtLeast(16384)
      if (isAck && signedSeqDiff(tcp.ackNum, session.ackedByClientSeq) > 0L) {
        session.ackedByClientSeq = tcp.ackNum
      }

      if (
        payload != null &&
          payload.isNotEmpty() &&
          (session.state == TcpState.ESTABLISHED || session.state == TcpState.CLIENT_FIN_WAIT) &&
          !session.clientFinReceived
      ) {
        val diff = signedSeqDiff(tcp.seqNum, session.theirSeq)
        val slice: ByteArray? =
          when {
            diff == 0L -> payload
            diff < 0L -> {
              val overlap = (-diff)
              if (overlap < payload.size.toLong()) {
                payload.copyOfRange(overlap.toInt(), payload.size)
              } else {
                null
              }
            }
            else -> null
          }

        if (slice != null && slice.isNotEmpty()) {
          if (!session.inspectedFirstPayload) {
            session.inspectedFirstPayload = true
            if (dnsFilter.adBlockingEnabled) {
              val host = extractHostHeaderOrSni(slice, session.serverPort)
              if (host != null && dnsFilter.isBlockedDomain(host)) {
                closeTcpSession(session, sendRst = true)
                tcpSessions.remove(key)
                return@add
              }
            }
          }

          session.theirSeq = (session.theirSeq + slice.size.toLong()) and 0xFFFFFFFFL
          session.pendingOutbound.add(ByteBuffer.wrap(slice))
          val selKey = session.channel.keyFor(selector)
          if (selKey != null && selKey.isValid) {
            selKey.interestOps(selKey.interestOps() or SelectionKey.OP_WRITE)
          }
        }

        // Acknowledge up to current theirSeq (also handles duplicate ACK on out-of-order)
        sendTcpAck(session)
      }

      if (isFin && !session.clientFinReceived) {
        val expectedFinSeq = session.theirSeq
        if (signedSeqDiff(tcp.seqNum + (payload?.size ?: 0), expectedFinSeq) >= 0L) {
          session.clientFinReceived = true
          session.theirSeq = (session.theirSeq + 1) and 0xFFFFFFFFL
          session.state = TcpState.CLIENT_FIN_WAIT
          sendTcpAck(session)
          // Drain pendingOutbound first before calling shutdownOutput(); keep OP_READ open for response!
          if (session.pendingOutbound.isEmpty() && !session.clientShutdownDone) {
            session.clientShutdownDone = true
            try {
              session.channel.shutdownOutput()
            } catch (_: Exception) {
            }
          } else {
            val selKey = session.channel.keyFor(selector)
            if (selKey != null && selKey.isValid) {
              selKey.interestOps(selKey.interestOps() or SelectionKey.OP_WRITE)
            }
          }
        }
      }
    }
    try {
      selector.wakeup()
    } catch (_: Exception) {
    }
  }

  private fun onTcpConnected(session: TcpSession) {
    session.state = TcpState.ESTABLISHED
    val synAck =
      IpPacket.buildTcpSynAckPacket(
        srcIp = session.serverIp,
        srcPort = session.serverPort,
        dstIp = session.clientIp,
        dstPort = session.clientPort,
        seqNum = session.mySeq,
        ackNum = session.theirSeq,
        mss = 1460,
        window = 65535,
      )
    session.mySeq = (session.mySeq + 1) and 0xFFFFFFFFL
    enqueuePriorityToTun(synAck)
  }

  private suspend fun runSelectorLoop() {
    val readBuf = ByteBuffer.allocate(1460)
    val udpBuf = ByteBuffer.allocate(4096)

    while (running.get()) {
      while (true) {
        val action = pendingActions.poll() ?: break
        try {
          action()
        } catch (_: Exception) {
        }
      }

      val ready =
        try {
          selector.select(50L)
        } catch (_: Exception) {
          break
        }
      if (ready == 0) continue

      val iter = selector.selectedKeys().iterator()
      while (iter.hasNext()) {
        val key = iter.next()
        iter.remove()
        if (!key.isValid) continue

        when (val attachment = key.attachment()) {
          is TcpSession -> handleTcpSelection(key, attachment, readBuf)
          is UdpSession -> handleUdpSelection(key, attachment, udpBuf)
        }
      }
    }
  }

  private suspend fun handleTcpSelection(
    selKey: SelectionKey,
    session: TcpSession,
    readBuf: ByteBuffer,
  ) {
    val channel = session.channel
    try {
      if (selKey.isConnectable) {
        if (channel.finishConnect()) {
          onTcpConnected(session)
          val ops =
            if (session.pendingOutbound.isNotEmpty() || session.clientFinReceived) {
              SelectionKey.OP_READ or SelectionKey.OP_WRITE
            } else {
              SelectionKey.OP_READ
            }
          selKey.interestOps(ops)
        }
      }

      if (selKey.isValid && selKey.isWritable) {
        while (true) {
          val buf = session.pendingOutbound.peek() ?: break
          channel.write(buf)
          if (buf.hasRemaining()) break
          session.pendingOutbound.poll()
        }
        if (session.pendingOutbound.isEmpty()) {
          selKey.interestOps(selKey.interestOps() and SelectionKey.OP_WRITE.inv())
          if (session.clientFinReceived && !session.clientShutdownDone) {
            session.clientShutdownDone = true
            try {
              channel.shutdownOutput()
            } catch (_: Exception) {
            }
          }
        }
      }

      if (selKey.isValid && selKey.isReadable) {
        var chunks = 0
        while (chunks < 32 && selKey.isValid && running.get()) {
          readBuf.clear()
          val bytesRead = channel.read(readBuf)
          if (bytesRead > 0) {
            chunks++
            session.lastActivityMs = System.currentTimeMillis()
            val data = ByteArray(bytesRead)
            readBuf.flip()
            readBuf.get(data)

            val pkt =
              IpPacket.buildTcpPacket(
                srcIp = session.serverIp,
                srcPort = session.serverPort,
                dstIp = session.clientIp,
                dstPort = session.clientPort,
                seqNum = session.mySeq,
                ackNum = session.theirSeq,
                flags = IpPacket.TCP_PSH or IpPacket.TCP_ACK,
                payload = data,
              )
            session.mySeq = (session.mySeq + bytesRead.toLong()) and 0xFFFFFFFFL
            try {
              outboundToTun.send(pkt)
            } catch (_: Exception) {
              break
            }
          } else if (bytesRead == 0) {
            break
          } else {
            if (!session.serverFinSent) {
              session.serverFinSent = true
              val finPkt =
                IpPacket.buildTcpPacket(
                  srcIp = session.serverIp,
                  srcPort = session.serverPort,
                  dstIp = session.clientIp,
                  dstPort = session.clientPort,
                  seqNum = session.mySeq,
                  ackNum = session.theirSeq,
                  flags = IpPacket.TCP_FIN or IpPacket.TCP_ACK,
                )
              session.mySeq = (session.mySeq + 1) and 0xFFFFFFFFL
              enqueuePriorityToTun(finPkt)
            }
            closeTcpSession(session, sendRst = false)
            tcpSessions.remove(session.key)
            break
          }
        }
      }
    } catch (_: Exception) {
      closeTcpSession(session, sendRst = true)
      tcpSessions.remove(session.key)
    }
  }

  private fun handleUdpSelection(
    selKey: SelectionKey,
    session: UdpSession,
    udpBuf: ByteBuffer,
  ) {
    try {
      if (!selKey.isReadable) return
      var reads = 0
      while (reads < 12 && selKey.isValid) {
        udpBuf.clear()
        val read = session.channel.read(udpBuf)
        if (read <= 0) break
        reads++
        session.lastActivityMs = System.currentTimeMillis()
        val data = ByteArray(read)
        udpBuf.flip()
        udpBuf.get(data)
        val pkt =
          IpPacket.buildUdpPacket(
            srcIp = session.serverIp,
            srcPort = session.serverPort,
            dstIp = session.clientIp,
            dstPort = session.clientPort,
            payload = data,
          )
        enqueueDataToTun(pkt)
      }
    } catch (_: Exception) {
      udpSessions.remove(session.key)
      try {
        session.channel.close()
      } catch (_: Exception) {
      }
    }
  }

  private fun sendTcpAck(session: TcpSession) {
    sendTcpAckPacket(
      srcIp = session.serverIp,
      srcPort = session.serverPort,
      dstIp = session.clientIp,
      dstPort = session.clientPort,
      seq = session.mySeq,
      ack = session.theirSeq,
    )
  }

  private fun sendTcpAckPacket(
    srcIp: ByteArray,
    srcPort: Int,
    dstIp: ByteArray,
    dstPort: Int,
    seq: Long,
    ack: Long,
  ) {
    val ackPkt =
      IpPacket.buildTcpPacket(
        srcIp = srcIp,
        srcPort = srcPort,
        dstIp = dstIp,
        dstPort = dstPort,
        seqNum = seq,
        ackNum = ack,
        flags = IpPacket.TCP_ACK,
      )
    enqueuePriorityToTun(ackPkt)
  }

  private fun enqueuePriorityToTun(packet: ByteArray) {
    if (!running.get()) return
    try {
      priorityToTun.trySend(packet)
    } catch (_: Exception) {
    }
  }

  private fun enqueueDataToTun(packet: ByteArray) {
    if (!running.get()) return
    try {
      outboundToTun.trySend(packet)
    } catch (_: Exception) {
    }
  }

  private fun sendTcpRst(
    srcIp: ByteArray,
    srcPort: Int,
    dstIp: ByteArray,
    dstPort: Int,
    seq: Long,
    ack: Long,
  ) {
    val rst =
      IpPacket.buildTcpPacket(
        srcIp = srcIp,
        srcPort = srcPort,
        dstIp = dstIp,
        dstPort = dstPort,
        seqNum = seq,
        ackNum = ack,
        flags = IpPacket.TCP_RST or IpPacket.TCP_ACK,
      )
    enqueuePriorityToTun(rst)
  }

  private fun closeTcpSession(session: TcpSession, sendRst: Boolean) {
    session.state = TcpState.CLOSED
    if (sendRst) {
      sendTcpRst(
        session.serverIp,
        session.serverPort,
        session.clientIp,
        session.clientPort,
        session.mySeq,
        session.theirSeq,
      )
    }
    try {
      session.channel.close()
    } catch (_: Exception) {
    }
  }

  private fun cleanupIdleSessions() {
    val now = System.currentTimeMillis()
    val tcpCutoff = now - 90_000L
    val udpCutoff = now - 45_000L
    pendingActions.add {
      val tcpIt = tcpSessions.entries.iterator()
      while (tcpIt.hasNext()) {
        val entry = tcpIt.next()
        if (entry.value.lastActivityMs < tcpCutoff) {
          closeTcpSession(entry.value, sendRst = false)
          tcpIt.remove()
        }
      }
      val udpIt = udpSessions.entries.iterator()
      while (udpIt.hasNext()) {
        val entry = udpIt.next()
        if (entry.value.lastActivityMs < udpCutoff) {
          try {
            entry.value.channel.close()
          } catch (_: Exception) {
          }
          udpIt.remove()
        }
      }
    }
    try {
      selector.wakeup()
    } catch (_: Exception) {
    }
  }

  private fun resolveActiveWifiNetwork(): Network? {
    val app = vpnService.application as? com.example.WiFiHubApplication ?: return null
    val cm = vpnService.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    return app.container.connectionManager.activeNetwork.value
      ?: WifiEventsFlow.findLiveWifiNetwork(cm)?.first
  }

  private fun bindToActiveWifi(socket: java.net.Socket) {
    resolveActiveWifiNetwork()?.let { net ->
      try {
        net.bindSocket(socket)
      } catch (_: Exception) {
      }
    }
  }

  private fun bindToActiveWifi(socket: java.net.DatagramSocket) {
    resolveActiveWifiNetwork()?.let { net ->
      try {
        net.bindSocket(socket)
      } catch (_: Exception) {
      }
    }
  }

  private fun signedSeqDiff(a: Long, b: Long): Long = ((a - b).toInt()).toLong()

  companion object {
    private const val LOOPBACK_IPV4_INT = (127 shl 24) or 1

    private val DOH_SERVER_IPV4_INTS =
      setOf(
        ipv4Int(8, 8, 8, 8),
        ipv4Int(8, 8, 4, 4),
        ipv4Int(1, 1, 1, 1),
        ipv4Int(1, 0, 0, 1),
        ipv4Int(9, 9, 9, 9),
        ipv4Int(149, 112, 112, 112),
        ipv4Int(208, 67, 222, 222),
        ipv4Int(208, 67, 220, 220),
      )

    private fun ipv4Int(a: Int, b: Int, c: Int, d: Int): Int =
      ((a and 0xFF) shl 24) or ((b and 0xFF) shl 16) or ((c and 0xFF) shl 8) or (d and 0xFF)

    internal fun isQuicPacket(packet: ByteArray, offset: Int, length: Int): Boolean {
      if (length < 7 || offset + 5 > packet.size) return false
      val firstByte = packet[offset].toInt() and 0xFF
      if ((firstByte and 0x80) == 0) return false // QUIC Long Header has bit 0x80 set
      // QUIC v1 = 0x00000001, QUIC v2 = 0x6b3343cf, gQUIC = 'Q0xx' (0x51 0x30 ...)
      val b1 = packet[offset + 1].toInt() and 0xFF
      val b2 = packet[offset + 2].toInt() and 0xFF
      val b3 = packet[offset + 3].toInt() and 0xFF
      val b4 = packet[offset + 4].toInt() and 0xFF
      val isQuicV1 = b1 == 0 && b2 == 0 && b3 == 0 && b4 == 1
      val isQuicV2 = b1 == 0x6b && b2 == 0x33 && b3 == 0x43 && b4 == 0xcf
      val isGoogleQuic = b1 == 'Q'.code && b2 == '0'.code
      return isQuicV1 || isQuicV2 || isGoogleQuic
    }

    internal fun extractHostHeaderOrSni(payload: ByteArray, dstPort: Int): String? {
      if (dstPort == 443 || dstPort == 8443) {
        return extractTlsSni(payload)
      }
      if (dstPort == 80 || dstPort == 8080) {
        return extractHttpHost(payload)
      }
      return null
    }

    internal fun extractHttpHost(payload: ByteArray): String? {
      val maxScan = payload.size.coerceAtMost(1024)
      val text = String(payload, 0, maxScan, Charsets.US_ASCII)
      val lines = text.split("\r\n", "\n")
      for (line in lines) {
        if (line.startsWith("Host:", ignoreCase = true)) {
          val host = line.substring(5).trim().substringBefore(':').lowercase()
          return host.takeIf { it.isNotEmpty() }
        }
      }
      return null
    }

    internal fun extractTlsSni(payload: ByteArray): String? {
      if (payload.size < 43) return null
      if ((payload[0].toInt() and 0xFF) != 0x16) return null
      if ((payload[5].toInt() and 0xFF) != 0x01) return null

      var pos = 43
      if (pos >= payload.size) return null
      val sessionIdLen = payload[pos].toInt() and 0xFF
      pos += 1 + sessionIdLen
      if (pos + 2 > payload.size) return null

      val cipherSuitesLen = ((payload[pos].toInt() and 0xFF) shl 8) or (payload[pos + 1].toInt() and 0xFF)
      pos += 2 + cipherSuitesLen
      if (pos >= payload.size) return null

      val compMethodsLen = payload[pos].toInt() and 0xFF
      pos += 1 + compMethodsLen
      if (pos + 2 > payload.size) return null

      val extensionsLen = ((payload[pos].toInt() and 0xFF) shl 8) or (payload[pos + 1].toInt() and 0xFF)
      pos += 2
      val extensionsEnd = (pos + extensionsLen).coerceAtMost(payload.size)

      while (pos + 4 <= extensionsEnd) {
        val extType = ((payload[pos].toInt() and 0xFF) shl 8) or (payload[pos + 1].toInt() and 0xFF)
        val extLen = ((payload[pos + 2].toInt() and 0xFF) shl 8) or (payload[pos + 3].toInt() and 0xFF)
        pos += 4
        if (pos + extLen > extensionsEnd) break
        if (extType == 0x0000 && extLen >= 5) {
          val listLen = ((payload[pos].toInt() and 0xFF) shl 8) or (payload[pos + 1].toInt() and 0xFF)
          var sniPos = pos + 2
          val sniEnd = (sniPos + listLen).coerceAtMost(pos + extLen)
          while (sniPos + 3 <= sniEnd) {
            val nameType = payload[sniPos].toInt() and 0xFF
            val nameLen = ((payload[sniPos + 1].toInt() and 0xFF) shl 8) or (payload[sniPos + 2].toInt() and 0xFF)
            sniPos += 3
            if (sniPos + nameLen > sniEnd) break
            if (nameType == 0 && nameLen > 0) {
              return String(payload, sniPos, nameLen, Charsets.US_ASCII).lowercase()
            }
            sniPos += nameLen
          }
        }
        pos += extLen
      }
      return null
    }
  }
}
