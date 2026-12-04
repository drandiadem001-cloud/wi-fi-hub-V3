package com.example.vpn

import com.example.domain.model.NetworkMetrics
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class TrafficBalancer {

  private data class FlowBucket(
    val lastActiveMs: AtomicLong = AtomicLong(System.currentTimeMillis()),
    val bytesInWindow: AtomicInteger = AtomicInteger(0),
    val windowStartMs: AtomicLong = AtomicLong(System.currentTimeMillis()),
  )

  private val flows = ConcurrentHashMap<Long, FlowBucket>()

  @Volatile private var currentMetrics = NetworkMetrics()

  fun updateMetrics(metrics: NetworkMetrics) {
    currentMetrics = metrics
  }

  /**
   * Computes a lightweight per-flow pacing delay (in milliseconds, 0..8ms) to balance bandwidth
   * fairly across concurrent app flows and smooth latency spikes for interactive traffic.
   */
  fun computePacingDelayMs(flowKey: Long, payloadBytes: Int, isControlPacket: Boolean): Long {
    if (isControlPacket || payloadBytes <= 256) {
      return 0L
    }
    val now = System.currentTimeMillis()
    val bucket = flows.computeIfAbsent(flowKey) { FlowBucket() }
    bucket.lastActiveMs.set(now)

    val windowAge = now - bucket.windowStartMs.get()
    if (windowAge >= 200L) {
      bucket.windowStartMs.set(now)
      bucket.bytesInWindow.set(payloadBytes)
    } else {
      bucket.bytesInWindow.addAndGet(payloadBytes)
    }

    val activeFlowCount = flows.size.coerceAtLeast(1)
    if (activeFlowCount == 1 && currentMetrics.jitterMs < 20L) {
      return 0L
    }

    val fairWindowLimit = (64 * 1024) / activeFlowCount
    val used = bucket.bytesInWindow.get()
    return when {
      used > fairWindowLimit * 2 -> if (currentMetrics.jitterMs > 25L) 6L else 3L
      used > fairWindowLimit -> 1L
      else -> 0L
    }
  }

  fun pruneIdleFlows() {
    val cutoff = System.currentTimeMillis() - 30_000L
    val it = flows.entries.iterator()
    while (it.hasNext()) {
      if (it.next().value.lastActiveMs.get() < cutoff) {
        it.remove()
      }
    }
  }

  fun reset() {
    flows.clear()
  }
}
