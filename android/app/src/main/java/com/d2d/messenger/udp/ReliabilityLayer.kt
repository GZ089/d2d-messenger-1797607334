package com.d2d.messenger.udp

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class ReliabilityLayer(
    private val sessionId: Long,
    private val sendFn: (Packet) -> Unit
) {
    private val sendSeq = AtomicInteger(0)
    private val recvExpected = AtomicInteger(0)
    private val recvSeen = ConcurrentHashMap<Int, ByteArray>()
    private val pending = ConcurrentHashMap<Int, PendingSend>()
    private val rtoMs = AtomicInteger(300)
    private var srtt = 0.0; private var rttvar = 0.0

    data class PendingSend(
        val packet: Packet, val firstSentAt: Long,
        var lastSentAt: Long, var attempts: Int, var acked: Boolean = false
    )

    private var ackBitmap: Long = 0L
    private var highestAck: Int = -1

    fun sendReliable(type: Byte, payload: ByteArray): Int {
        val seq = sendSeq.getAndIncrement()
        val hdr = PacketHeader(type = type, sessionId = sessionId, seq = seq,
            ack = highestAck, ackBitmap = ackBitmap,
            flags = (PacketFlags.NEEDS_ACK or PacketFlags.RELIABLE).toByte(),
            payloadLen = payload.size)
        val rawHdr = Packet.buildHeader(type, sessionId, seq, highestAck, ackBitmap,
            hdr.flags, 0, 1, payload.size, ByteArray(12))
        val pkt = Packet(hdr, payload, rawHdr)
        pending[seq] = PendingSend(pkt, System.currentTimeMillis(), System.currentTimeMillis(), 1)
        sendFn(pkt)
        return seq
    }

    fun sendUnreliable(type: Byte, payload: ByteArray) {
        val seq = sendSeq.getAndIncrement()
        val hdr = PacketHeader(type = type, sessionId = sessionId, seq = seq,
            ack = highestAck, ackBitmap = ackBitmap, payloadLen = payload.size)
        val rawHdr = Packet.buildHeader(type, sessionId, seq, highestAck, ackBitmap,
            0, 0, 1, payload.size, ByteArray(12))
        sendFn(Packet(hdr, payload, rawHdr))
    }

    fun onReceive(pkt: Packet): List<ByteArray> {
        val seq = pkt.header.seq
        val expected = recvExpected.get()
        updateAckState(pkt.header.ack, pkt.header.ackBitmap)
        if (seq < expected) return emptyList()
        if (recvSeen.containsKey(seq)) return emptyList()
        val out = mutableListOf<ByteArray>()
        if (seq == expected) {
            out.add(pkt.ciphertext)
            recvExpected.incrementAndGet()
            while (true) {
                val next = recvExpected.get()
                val buffered = recvSeen.remove(next) ?: break
                out.add(buffered); recvExpected.incrementAndGet()
            }
        } else if (seq > expected && seq < expected + 128) {
            recvSeen[seq] = pkt.ciphertext
        }
        sendAck()
        return out
    }

    private fun updateAckState(peerAck: Int, peerBitmap: Long) {
        if (peerAck > highestAck) { highestAck = peerAck; ackBitmap = peerBitmap }
        else if (peerAck == highestAck) ackBitmap = ackBitmap or peerBitmap
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val (seq, _) = it.next()
            if (seq <= highestAck) { it.remove(); continue }
            if (seq <= highestAck + 64) {
                val bit = seq - highestAck - 1
                if (bit in 0..63 && ((ackBitmap ushr bit) and 1L) == 1L) it.remove()
            }
        }
    }

    private fun sendAck() {
        val exp = recvExpected.get(); val ackSeq = exp - 1
        var bm = 0L
        for (i in 1..64) if (recvSeen.containsKey(exp + i - 1)) bm = bm or (1L shl (i - 1))
        val hdr = PacketHeader(type = PacketType.ACK, sessionId = sessionId, seq = 0,
            ack = ackSeq, ackBitmap = bm, payloadLen = 0)
        val rawHdr = Packet.buildHeader(PacketType.ACK, sessionId, 0, ackSeq, bm, 0, 0, 1, 0, ByteArray(12))
        sendFn(Packet(hdr, ByteArray(0), rawHdr))
    }

    fun tick(now: Long = System.currentTimeMillis()): Int {
        var rtx = 0; val rto = rtoMs.get()
        val it = pending.entries.iterator()
        while (it.hasNext()) {
            val (_, ps) = it.next()
            if (now - ps.lastSentAt >= rto) {
                if (ps.attempts >= 8) { it.remove(); continue }
                ps.attempts++; ps.lastSentAt = now; sendFn(ps.packet); rtx++
            }
        }
        return rtx
    }

    fun onRttSample(rtt: Double) {
        srtt = if (srtt == 0.0) rtt else 0.875 * srtt + 0.125 * rtt
        rttvar = if (rttvar == 0.0) rtt / 2 else 0.75 * rttvar + 0.25 * Math.abs(srtt - rtt)
        rtoMs.set((srtt + 4 * rttvar).coerceIn(100.0, 3000.0).toInt())
    }

    fun getStats(): Map<String, Any> = mapOf(
        "sessionId" to sessionId, "sentSeq" to sendSeq.get(),
        "recvExpected" to recvExpected.get(), "pending" to pending.size,
        "srttMs" to srtt, "rtoMs" to rtoMs.get()
    )
}
