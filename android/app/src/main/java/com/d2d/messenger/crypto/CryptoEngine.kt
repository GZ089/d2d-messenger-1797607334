package com.d2d.messenger.crypto

import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import com.goterl.lazysodium.interfaces.AEAD
import com.goterl.lazysodium.interfaces.Box
import com.goterl.lazysodium.interfaces.GenericHash
import com.goterl.lazysodium.interfaces.Sign
import com.goterl.lazysodium.utils.KeyPair
import java.security.SecureRandom

class CryptoEngine {
    private val sodium = LazySodiumAndroid(SodiumAndroid())
    val nonceBytes: Int = AEAD.CHACHA20POLY1305_IETF_NPUBBYTES
    val keyBytes: Int = AEAD.CHACHA20POLY1305_IETF_KEYBYTES
    val tagBytes: Int = AEAD.CHACHA20POLY1305_IETF_ABYTES
    private val rng = SecureRandom()

    fun randomBytes(n: Int): ByteArray { val o = ByteArray(n); rng.nextBytes(o); return o }

    fun generateX25519KeyPair(): BoxKeyPair {
        val kp: KeyPair = sodium.cryptoBoxKeypair()
        return BoxKeyPair(kp.publicKey.asBytes, kp.secretKey.asBytes)
    }

    fun x25519(priv: ByteArray, peerPub: ByteArray): ByteArray {
        val shared = ByteArray(Box.SCALARMULT_CURVE25519_BYTES)
        if (!sodium.cryptoScalarmult(shared, priv, peerPub))
            throw CryptoException("X25519 failed")
        return shared
    }

    fun generateSigningKeyPair(): SignKeyPair {
        val kp: KeyPair = sodium.cryptoSignKeypair()
        return SignKeyPair(kp.publicKey.asBytes, kp.secretKey.asBytes)
    }

    fun hkdf(ikm: ByteArray, salt: ByteArray, info: ByteArray, len: Int): ByteArray {
        val prk = hmacSha256(salt.ifEmpty { ByteArray(32) }, ikm)
        val out = ByteArray(len); var t = ByteArray(0); var counter = 1; var pos = 0
        while (pos < len) {
            val msg = ByteArray(t.size + info.size + 1)
            System.arraycopy(t, 0, msg, 0, t.size)
            System.arraycopy(info, 0, msg, t.size, info.size)
            msg[t.size + info.size] = counter.toByte()
            t = hmacSha256(prk, msg)
            val take = minOf(t.size, len - pos)
            System.arraycopy(t, 0, out, pos, take); pos += take; counter++
        }
        return out
    }

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val out = ByteArray(32)
        val state = org.libsodium.jni.Sodium.crypto_auth_hmacsha256_state()
        org.libsodium.jni.Sodium.crypto_auth_hmacsha256_init(state, key, key.size)
        org.libsodium.jni.Sodium.crypto_auth_hmacsha256_update(state, data, data.size.toLong())
        org.libsodium.jni.Sodium.crypto_auth_hmacsha256_final(state, out)
        return out
    }

    fun aeadEncrypt(key: ByteArray, nonce: ByteArray, pt: ByteArray, aad: ByteArray): ByteArray {
        val ct = ByteArray(pt.size + tagBytes)
        if (!sodium.cryptoAeadChaCha20Poly1305IetfEncrypt(ct, null, pt, pt.size.toLong(),
                aad, aad.size.toLong(), null, nonce, key))
            throw CryptoException("AEAD encrypt failed")
        return ct
    }

    fun aeadDecrypt(key: ByteArray, nonce: ByteArray, ctTag: ByteArray, aad: ByteArray): ByteArray {
        if (ctTag.size < tagBytes) throw CryptoException("ciphertext too small")
        val pt = ByteArray(ctTag.size - tagBytes)
        if (!sodium.cryptoAeadChaCha20Poly1305IetfDecrypt(pt, null, null, ctTag, ctTag.size.toLong(),
                aad, aad.size.toLong(), nonce, key))
            throw CryptoException("AEAD decrypt failed")
        return pt
    }

    fun sha256(data: ByteArray): ByteArray {
        val out = ByteArray(GenericHash.BYTES)
        sodium.cryptoGenericHash(out, GenericHash.BYTES, data, data.size.toLong(), null, 0)
        return out
    }
}

data class BoxKeyPair(val publicKey: ByteArray, val privateKey: ByteArray)
data class SignKeyPair(val publicKey: ByteArray, val privateKey: ByteArray)
class CryptoException(message: String) : Exception(message)
