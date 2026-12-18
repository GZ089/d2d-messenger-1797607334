package com.d2d.messenger

import android.util.Log
import com.d2d.messenger.crypto.*
import com.d2d.messenger.file.FileTransferEngine
import com.d2d.messenger.storage.SecureStore
import com.d2d.messenger.udp.*
import com.facebook.react.bridge.*
import com.facebook.react.modules.core.DeviceEventManagerModule
import java.io.File
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class D2DModule(reactContext: ReactApplicationContext) : ReactContextBaseJavaModule(reactContext) {
    private val crypto = CryptoEngine()
    private val store = SecureStore(reactContext)
    private val fileEngine = FileTransferEngine()
    private val transport: UdpTransport
    private val sessionLayers = HashMap<Long, ReliabilityLayer>()
    private val ratchets = HashMap<String, DoubleRatchet>()
    private val scheduler = Executors.newScheduledThreadPool(2)

    init {
        transport = UdpTransport(0, { pkt, src -> handleInbound(pkt, src) },
            { err -> Log.w("D2D.Module", err) })
    }

    override fun getName() = "D2DModule"

    @ReactMethod fun generateDeviceId(promise: Promise) {
        try { promise.resolve((SecureRandom().nextInt(900000) + 100000).toString()) }
        catch (e: Exception) { promise.reject("genid", e) }
    }

    @ReactMethod fun initProfile(name: String, deviceId: String, promise: Promise) {
        try {
            if (!store.has("identity_box_priv")) {
                val box = crypto.generateX25519KeyPair()
                val sign = crypto.generateSigningKeyPair()
                store.putBytes("identity_box_priv", box.privateKey)
                store.putBytes("identity_box_pub", box.publicKey)
                store.putBytes("identity_sign_priv", sign.privateKey)
                store.putBytes("identity_sign_pub", sign.publicKey)
            }
            store.putString("profile_name", name)
            store.putString("profile_device_id", deviceId)
            val pub = store.getBytes("identity_box_pub")!!
            promise.resolve(Arguments.createMap().apply {
                putString("deviceId", deviceId); putString("name", name)
                putString("fingerprint", fingerprintOf(pub))
                putString("publicKeyHex", pub.joinToString("") { "%02x".format(it) })
            })
        } catch (e: Exception) { promise.reject("init", e) }
    }

    @ReactMethod fun getProfile(promise: Promise) {
        try {
            val n = store.getString("profile_name"); val id = store.getString("profile_device_id")
            if (n == null || id == null) { promise.resolve(null); return }
            val pub = store.getBytes("identity_box_pub") ?: ByteArray(0)
            promise.resolve(Arguments.createMap().apply {
                putString("deviceId", id); putString("name", n)
                putString("fingerprint", fingerprintOf(pub))
                putString("publicKeyHex", pub.joinToString("") { "%02x".format(it) })
            })
        } catch (e: Exception) { promise.reject("profile", e) }
    }

    @ReactMethod fun startTransport(promise: Promise) {
        try {
            transport.start()
            scheduler.scheduleAtFixedRate({ sessionLayers.values.forEach { it.tick() } },
                100, 100, TimeUnit.MILLISECONDS)
            promise.resolve(Arguments.createMap().apply {
                putBoolean("running", transport.isRunning())
                putInt("localPort", transport.localAddress?.port ?: 0)
            })
        } catch (e: Exception) { promise.reject("start", e) }
    }

    @ReactMethod fun stopTransport(promise: Promise) {
        try { transport.stop(); scheduler.shutdownNow(); promise.resolve(true) }
        catch (e: Exception) { promise.reject("stop", e) }
    }

    @ReactMethod fun initiateHandshake(peerId: String, peerPublicKeyHex: String,
        peerHost: String, peerPort: Int, promise: Promise) {
        try {
            val peerPub = hexToBytes(peerPublicKeyHex)
            val shared = crypto.x25519(store.getBytes("identity_box_priv")!!, peerPub)
            val rootKey = crypto.hkdf(shared, ByteArray(0), "D2D-root-v1".toByteArray(), 32)
            ratchets[peerId] = DoubleRatchet(crypto, rootKey, peerPub)
            val sid = sessionIdFor(peerId)
            val layer = ReliabilityLayer(sid) { p -> transport.sendTo(p, InetSocketAddress(peerHost, peerPort)) }
            sessionLayers[sid] = layer
            val r = ratchets[peerId]!!
            val (ct, hdr) = r.encrypt("HELLO".toByteArray())
            val seq = layer.sendReliable(PacketType.HANDSHAKE, hdr.serialize() + ct)
            promise.resolve(Arguments.createMap().apply {
                putInt("seq", seq); putString("sessionId", sid.toString())
            })
        } catch (e: Exception) { promise.reject("handshake", e) }
    }

    @ReactMethod fun sendMessage(peerId: String, messageId: String, text: String, promise: Promise) {
        try {
            val layer = sessionLayers[sessionIdFor(peerId)]
                ?: return promise.reject("no_session", "No session")
            val r = ratchets[peerId] ?: return promise.reject("no_ratchet", "No ratchet")
            val env = "$messageId\u001f${System.currentTimeMillis()}\u001f$text".toByteArray()
            val (ct, hdr) = r.encrypt(env)
            val seq = layer.sendReliable(PacketType.DATA_TEXT, hdr.serialize() + ct)
            promise.resolve(Arguments.createMap().apply {
                putInt("seq", seq); putString("messageId", messageId)
            })
        } catch (e: Exception) { promise.reject("send", e) }
    }

    @ReactMethod fun startFileTransfer(peerId: String, transferId: String, filePath: String, promise: Promise) {
        try {
            val file = File(filePath)
            if (!file.exists()) return promise.reject("no_file", "missing $filePath")
            val layer = sessionLayers[sessionIdFor(peerId)]
                ?: return promise.reject("no_session", "No session")
            val r = ratchets[peerId] ?: return promise.reject("no_ratchet", "No ratchet")
            val out = fileEngine.openOutgoing(transferId, file)
            val announce = "$transferId|${file.name}|${file.length()}|${out.totalChunks}|${out.sha256.joinToString("") { "%02x".format(it) }}".toByteArray()
            val (act, ahdr) = r.encrypt(announce)
            layer.sendReliable(PacketType.FILE_CTRL, ahdr.serialize() + act)
            Thread {
                val raf = java.io.RandomAccessFile(file, "r")
                for (idx in 0 until out.totalChunks) {
                    val sz = minOf(1024, (file.length() - idx * 1024L).toInt())
                    val buf = ByteArray(sz); raf.seek(idx.toLong() * 1024); raf.readFully(buf)
                    val env = ByteArray(4 + buf.size)
                    java.nio.ByteBuffer.wrap(env).putInt(idx)
                    System.arraycopy(buf, 0, env, 4, buf.size)
                    val (cct, chdr) = r.encrypt(env)
                    layer.sendUnreliable(PacketType.DATA_BYTES, chdr.serialize() + cct)
                    Thread.sleep(2)
                }
                raf.close()
            }.start()
            promise.resolve(true)
        } catch (e: Exception) { promise.reject("ft", e) }
    }

    private fun handleInbound(pkt: Packet, src: InetSocketAddress) {
        try {
            when (pkt.header.type.toInt()) {
                PacketType.ACK -> sessionLayers[pkt.header.sessionId]?.onReceive(pkt)
                PacketType.HANDSHAKE -> handleHandshake(pkt, src)
                PacketType.DATA_TEXT -> handleText(pkt, src)
                PacketType.FILE_CTRL -> handleFileCtrl(pkt, src)
                PacketType.DATA_BYTES -> handleFileChunk(pkt, src)
                PacketType.AUDIO_FRAME -> handleAudio(pkt, src)
            }
        } catch (e: Exception) { Log.w("D2D.Module", "inbound: ${e.message}") }
    }

    private fun handleHandshake(pkt: Packet, src: InetSocketAddress) {
        if (pkt.ciphertext.size < RatchetHeader.SERIALIZED_SIZE + 16) return
        val hdr = RatchetHeader.parse(pkt.ciphertext.copyOfRange(0, RatchetHeader.SERIALIZED_SIZE))
        val ct = pkt.ciphertext.copyOfRange(RatchetHeader.SERIALIZED_SIZE, pkt.ciphertext.size)
        val peerId = "${src.address.hostAddress}:${src.port}"
        val r = ratchets[peerId] ?: run {
            val shared = crypto.x25519(store.getBytes("identity_box_priv")!!, hdr.dhPub)
            val rk = crypto.hkdf(shared, ByteArray(0), "D2D-root-v1".toByteArray(), 32)
            DoubleRatchet(crypto, rk, hdr.dhPub).also { ratchets[peerId] = it }
        }
        r.decrypt(ct, hdr)
        val sid = sessionIdFor(peerId)
        if (!sessionLayers.containsKey(sid))
            sessionLayers[sid] = ReliabilityLayer(sid) { transport.sendTo(it, src) }
        emit("onPeerStatus", Arguments.createMap().apply {
            putString("deviceId", peerId); putBoolean("online", true)
        })
    }

    private fun handleText(pkt: Packet, src: InetSocketAddress) {
        if (pkt.ciphertext.size < RatchetHeader.SERIALIZED_SIZE + 16) return
        val hdr = RatchetHeader.parse(pkt.ciphertext.copyOfRange(0, RatchetHeader.SERIALIZED_SIZE))
        val ct = pkt.ciphertext.copyOfRange(RatchetHeader.SERIALIZED_SIZE, pkt.ciphertext.size)
        val peerId = "${src.address.hostAddress}:${src.port}"
        val r = ratchets[peerId] ?: return
        val pt = r.decrypt(ct, hdr)
        val parts = String(pt).split('\u001f')
        if (parts.size < 3) return
        emit("onMessage", Arguments.createMap().apply {
            putString("peerId", peerId); putString("messageId", parts[0])
            putDouble("ts", parts[1].toDouble()); putString("text", parts[2])
        })
    }

    private fun handleFileCtrl(pkt: Packet, src: InetSocketAddress) {
        if (pkt.ciphertext.size < RatchetHeader.SERIALIZED_SIZE + 16) return
        val hdr = RatchetHeader.parse(pkt.ciphertext.copyOfRange(0, RatchetHeader.SERIALIZED_SIZE))
        val ct = pkt.ciphertext.copyOfRange(RatchetHeader.SERIALIZED_SIZE, pkt.ciphertext.size)
        val peerId = "${src.address.hostAddress}:${src.port}"
        val r = ratchets[peerId] ?: return
        val parts = String(r.decrypt(ct, hdr)).split('|')
        if (parts.size < 5) return
        val tid = parts[0]; val name = parts[1]; val size = parts[2].toLong()
        val chunks = parts[3].toInt(); val sha = hexToBytes(parts[4])
        val target = File(reactApplicationContext.filesDir, "received/$name")
        fileEngine.openIncoming(tid, target, size, chunks, sha)
        emit("onFileIncoming", Arguments.createMap().apply {
            putString("transferId", tid); putString("fileName", name)
            putDouble("size", size.toDouble())
        })
    }

    private fun handleFileChunk(pkt: Packet, src: InetSocketAddress) {
        if (pkt.ciphertext.size < RatchetHeader.SERIALIZED_SIZE + 16) return
        val hdr = RatchetHeader.parse(pkt.ciphertext.copyOfRange(0, RatchetHeader.SERIALIZED_SIZE))
        val ct = pkt.ciphertext.copyOfRange(RatchetHeader.SERIALIZED_SIZE, pkt.ciphertext.size)
        val peerId = "${src.address.hostAddress}:${src.port}"
        val r = ratchets[peerId] ?: return
        val pt = r.decrypt(ct, hdr)
        if (pt.size < 5) return
        val idx = java.nio.ByteBuffer.wrap(pt, 0, 4).int
        val data = pt.copyOfRange(4, pt.size)
        fileEngine.getIncoming("__active__")?.writeChunk(idx, data)
    }

    private fun handleAudio(pkt: Packet, src: InetSocketAddress) {
        if (pkt.ciphertext.size < RatchetHeader.SERIALIZED_SIZE + 16) return
        val hdr = RatchetHeader.parse(pkt.ciphertext.copyOfRange(0, RatchetHeader.SERIALIZED_SIZE))
        val ct = pkt.ciphertext.copyOfRange(RatchetHeader.SERIALIZED_SIZE, pkt.ciphertext.size)
        val peerId = "${src.address.hostAddress}:${src.port}"
        val r = ratchets[peerId] ?: return
        val frame = r.decrypt(ct, hdr)
        emit("onAudioFrame", Arguments.createMap().apply {
            putString("peerId", peerId)
            putString("frameB64", android.util.Base64.encodeToString(frame, android.util.Base64.NO_WRAP))
        })
    }

    @ReactMethod fun getDiagnostics(promise: Promise) {
        val s = Arguments.createMap()
        val arr = Arguments.createArray()
        sessionLayers.forEach { (_, layer) ->
            val m = Arguments.createMap()
            layer.getStats().forEach { (k, v) ->
                when (v) {
                    is Int -> m.putInt(k, v)
                    is Long -> m.putDouble(k, v.toDouble())
                    is Double -> m.putDouble(k, v)
                    is Boolean -> m.putBoolean(k, v)
                    else -> m.putString(k, v?.toString() ?: "")
                }
            }
            arr.pushMap(m)
        }
        s.putArray("sessions", arr)
        s.putBoolean("transportRunning", transport.isRunning())
        s.putInt("localPort", transport.localAddress?.port ?: 0)
        s.putInt("activePeers", ratchets.size)
        promise.resolve(s)
    }

    private fun sessionIdFor(peerId: String): Long {
        val b = crypto.sha256(peerId.toByteArray())
        return java.nio.ByteBuffer.wrap(b, 0, 8).long
    }
    private fun fingerprintOf(pub: ByteArray): String =
        crypto.sha256(pub).take(8).joinToString(" ") { "%02X".format(it) }
    private fun hexToBytes(hex: String): ByteArray =
        hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    private fun emit(event: String, data: WritableMap) {
        reactApplicationContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit(event, data)
    }
}
