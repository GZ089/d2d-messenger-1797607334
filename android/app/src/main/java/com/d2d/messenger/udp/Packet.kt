package com.d2d.messenger.udp

import java.nio.ByteBuffer
import java.nio.ByteOrder

object PacketType {
    const val HANDSHAKE = 1; const val HEARTBEAT = 2
    const val DATA_TEXT = 3; const val DATA_BYTES = 4
    const val ACK = 5; const val FILE_CTRL = 6
    const val CALL_CTRL = 7; const val AUDIO_FRAME = 8
}
object PacketFlags {
    const val FRAGMENTED = 0x01; const val NEEDS_ACK = 0x02
    const val RELIABLE = 0x04; const val LAST_FRAG = 0x08
}

const val PROTOCOL_VERSION: Byte = 0x01
const val HEADER_SIZE = 45
const val TAG_SIZE = 16
const val MAX_DATAGRAM_SIZE = 1200
const val MAX_PAYLOAD = MAX_DATAGRAM_SIZE - HEADER_SIZE - TAG_SIZE

data class PacketHeader(
    var version: Byte = PROTOCOL_VERSION, var type: Byte = 0,
    var sessionId: Long = 0, var seq: Int = 0, var ack: Int = 0,
    var ackBitmap: Long = 0, var flags: Byte = 0,
    var fragmentIdx: Int = 0, var fragmentCount: Int = 1,
    var payloadLen: Int = 0, var nonce: ByteArray = ByteArray(12)
)

data class Packet(
    var header: PacketHeader, var ciphertext: ByteArray, var rawHeader: ByteArray
) {
    fun serialize(): ByteArray {
        val out = ByteArray(rawHeader.size + ciphertext.size)
        System.arraycopy(rawHeader, 0, out, 0, rawHeader.size)
        System.arraycopy(ciphertext, 0, out, rawHeader.size, ciphertext.size)
        return out
    }
    companion object {
        fun parse(buf: ByteArray): Packet? {
            if (buf.size < HEADER_SIZE + TAG_SIZE) return null
            if (buf.size > MAX_DATAGRAM_SIZE) return null
            val bb = ByteBuffer.wrap(buf).order(ByteOrder.BIG_ENDIAN)
            if (bb.get() != PROTOCOL_VERSION) return null
            val type = bb.get()
            val sessionId = bb.long; val seq = bb.int; val ack = bb.int; val ackBitmap = bb.long
            val flags = bb.get()
            val fragIdx = bb.short.toInt() and 0xFFFF
            val fragCount = bb.short.toInt() and 0xFFFF
            val payloadLen = bb.short.toInt() and 0xFFFF
            val nonce = ByteArray(12); bb.get(nonce)
            if (payloadLen > MAX_PAYLOAD) return null
            if (HEADER_SIZE + payloadLen + TAG_SIZE != buf.size) return null
            val rawHeader = buf.copyOfRange(0, HEADER_SIZE)
            val ct = buf.copyOfRange(HEADER_SIZE, buf.size)
            val hdr = PacketHeader(PROTOCOL_VERSION, type, sessionId, seq, ack, ackBitmap,
                flags, fragIdx, fragCount, payloadLen, nonce)
            return Packet(hdr, ct, rawHeader)
        }
        fun buildHeader(type: Byte, sessionId: Long, seq: Int, ack: Int, ackBitmap: Long,
            flags: Byte, fragIdx: Int, fragCount: Int, payloadLen: Int, nonce: ByteArray): ByteArray {
            val bb = ByteBuffer.allocate(HEADER_SIZE).order(ByteOrder.BIG_ENDIAN)
            bb.put(PROTOCOL_VERSION); bb.put(type); bb.putLong(sessionId)
            bb.putInt(seq); bb.putInt(ack); bb.putLong(ackBitmap); bb.put(flags)
            bb.putShort(fragIdx.toShort()); bb.putShort(fragCount.toShort())
            bb.putShort(payloadLen.toShort()); bb.put(nonce)
            return bb.array()
        }
    }
}
