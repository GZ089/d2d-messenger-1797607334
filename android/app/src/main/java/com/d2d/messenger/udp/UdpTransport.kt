package com.d2d.messenger.udp

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class UdpTransport(
    private val localPort: Int = 0,
    private val onPacket: (Packet, InetSocketAddress) -> Unit,
    private val onError: (String) -> Unit = {}
) {
    private var socket: DatagramSocket? = null
    private val running = AtomicBoolean(false)
    private val executor = Executors.newFixedThreadPool(2)
    var localAddress: InetSocketAddress? = null
        private set

    fun start() {
        if (!running.compareAndSet(false, true)) return
        socket = DatagramSocket(localPort)
        socket!!.broadcast = true
        socket!!.reuseAddress = true
        localAddress = InetSocketAddress(socket!!.localPort)
        executor.execute {
            val buf = ByteArray(MAX_DATAGRAM_SIZE + 16)
            while (running.get()) {
                try {
                    val dg = DatagramPacket(buf, buf.size)
                    socket!!.receive(dg)
                    val copy = buf.copyOfRange(0, dg.length)
                    val pkt = Packet.parse(copy) ?: continue
                    onPacket(pkt, dg.socketAddress as InetSocketAddress)
                } catch (e: Exception) {
                    if (running.get()) onError("recv: ${e.message}")
                }
            }
        }
    }

    fun sendTo(pkt: Packet, dest: InetSocketAddress) {
        try {
            val bytes = pkt.serialize()
            if (bytes.size > MAX_DATAGRAM_SIZE) { onError("datagram too big: ${bytes.size}"); return }
            socket?.send(DatagramPacket(bytes, bytes.size, dest.address, dest.port))
        } catch (e: Exception) { onError("send: ${e.message}") }
    }

    fun stop() {
        running.set(false)
        try { socket?.close() } catch (_: Exception) {}
        executor.shutdownNow()
    }
    fun isRunning(): Boolean = running.get() && socket?.isClosed == false
}
