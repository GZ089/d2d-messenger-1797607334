package com.d2d.messenger.crypto

class DoubleRatchet(
    private val crypto: CryptoEngine,
    rootKeyIn: ByteArray,
    private val peerIdentityPub: ByteArray
) {
    private var rootKey: ByteArray = rootKeyIn.copyOf()
    private var dhSend: BoxKeyPair = crypto.generateX25519KeyPair()
    private var dhRecvPub: ByteArray? = null
    private var sendChainKey: ByteArray? = null
    private var recvChainKey: ByteArray? = null
    private var sendN: Int = 0; private var recvN: Int = 0; private var pn: Int = 0
    private val skippedKeys = LinkedHashMap<String, ByteArray>()
    private val maxSkipped = 200

    companion object {
        private const val INFO_ROOT = "D2D-ratchet-root-v1"
        private const val INFO_MSG = "D2D-ratchet-msg-v1"
        private const val INFO_CHAIN = "D2D-ratchet-chain-v1"
    }

    private fun kdfChain(ck: ByteArray): Pair<ByteArray, ByteArray> {
        val mk = crypto.hkdf(ck, ByteArray(0), INFO_MSG.toByteArray(), 32)
        val nc = crypto.hkdf(ck, ByteArray(0), INFO_CHAIN.toByteArray(), 32)
        return Pair(nc, mk)
    }

    private fun dhRatchetStep(peerPub: ByteArray) {
        dhRecvPub = peerPub; pn = sendN; sendN = 0; recvN = 0
        val s1 = crypto.x25519(dhSend.privateKey, peerPub)
        val r1 = crypto.hkdf(rootKey, s1, INFO_ROOT.toByteArray(), 32)
        recvChainKey = crypto.hkdf(r1, ByteArray(0), INFO_CHAIN.toByteArray(), 32)
        dhSend = crypto.generateX25519KeyPair()
        val s2 = crypto.x25519(dhSend.privateKey, peerPub)
        val r2 = crypto.hkdf(r1, s2, INFO_ROOT.toByteArray(), 32)
        sendChainKey = crypto.hkdf(r2, ByteArray(0), INFO_CHAIN.toByteArray(), 32)
        rootKey = r2
    }

    fun encrypt(plaintext: ByteArray, aadExtra: ByteArray = ByteArray(0)): Pair<ByteArray, RatchetHeader> {
        if (sendChainKey == null) {
            val seed = dhRecvPub ?: crypto.sha256(rootKey + peerIdentityPub)
            val sh = crypto.x25519(dhSend.privateKey, seed)
            rootKey = crypto.hkdf(rootKey, sh, INFO_ROOT.toByteArray(), 32)
            sendChainKey = crypto.hkdf(rootKey, ByteArray(0), INFO_CHAIN.toByteArray(), 32)
        }
        val (nc, mk) = kdfChain(sendChainKey!!); sendChainKey = nc
        val hdr = RatchetHeader(dhSend.publicKey, pn, sendN)
        val aad = hdr.serialize() + aadExtra
        val nonce = crypto.randomBytes(crypto.nonceBytes)
        val ct = crypto.aeadEncrypt(mk, nonce, plaintext, aad)
        sendN++
        return Pair(nonce + ct, hdr)
    }

    fun decrypt(noncePlusCt: ByteArray, hdr: RatchetHeader, aadExtra: ByteArray = ByteArray(0)): ByteArray {
        if (noncePlusCt.size < crypto.nonceBytes + crypto.tagBytes)
            throw CryptoException("short ciphertext")
        val nonce = noncePlusCt.copyOfRange(0, crypto.nonceBytes)
        val ct = noncePlusCt.copyOfRange(crypto.nonceBytes, noncePlusCt.size)
        val aad = hdr.serialize() + aadExtra

        val keyId = "${hdr.dhPub.toHex()}:${hdr.n}"
        skippedKeys.remove(keyId)?.let { mk ->
            return crypto.aeadDecrypt(mk, nonce, ct, aad)
        }

        if (dhRecvPub == null || !hdr.dhPub.contentEquals(dhRecvPub!!)) {
            cacheSkipped(hdr.pn - recvN)
            dhRatchetStep(hdr.dhPub)
            recvN = 0
        }
        cacheSkipped(hdr.n - recvN)
        val (nc, mk) = kdfChain(recvChainKey!!)
        recvChainKey = nc; recvN = hdr.n + 1
        return crypto.aeadDecrypt(mk, nonce, ct, aad)
    }

    private fun cacheSkipped(count: Int) {
        val ck = recvChainKey ?: return
        var chain = ck
        for (i in 0 until count) {
            val (nc, mk) = kdfChain(chain); chain = nc
            skippedKeys["${dhRecvPub?.toHex() ?: ""}:${recvN + i}"] = mk
            if (skippedKeys.size > maxSkipped) skippedKeys.remove(skippedKeys.keys.first())
        }
        if (count > 0) recvChainKey = chain
    }

    private fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
}

data class RatchetHeader(val dhPub: ByteArray, val pn: Int, val n: Int) {
    fun serialize(): ByteArray {
        val out = ByteArray(44)
        val bb = java.nio.ByteBuffer.wrap(out).order(java.nio.ByteOrder.BIG_ENDIAN)
        bb.putInt(32); bb.put(dhPub); bb.putInt(pn); bb.putInt(n)
        return out
    }
    companion object {
        const val SERIALIZED_SIZE = 44
        fun parse(bytes: ByteArray): RatchetHeader {
            val bb = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.BIG_ENDIAN)
            if (bb.int != 32) throw CryptoException("pubkey len must be 32")
            val pub = ByteArray(32); bb.get(pub)
            return RatchetHeader(pub, bb.int, bb.int)
        }
    }
}
