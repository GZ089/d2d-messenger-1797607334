package com.d2d.messenger.file

import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.BitSet
import java.util.concurrent.ConcurrentHashMap

class FileTransferEngine(private val chunkSize: Int = 1024) {
    companion object {
        const val HOLD_OFF_MS = 500L
        const val MAX_NACK_BATCH = 64
        const val TEMP_SUFFIX = ".d2d.part"
    }

    private val outgoing = ConcurrentHashMap<String, Outgoing>()
    fun openOutgoing(id: String, file: File): Outgoing {
        val sha = sha256(file)
        val total = ((file.length() + chunkSize - 1) / chunkSize).toInt()
        return Outgoing(id, file, sha, total).also { outgoing[id] = it }
    }
    fun getOutgoing(id: String): Outgoing? = outgoing[id]
    fun removeOutgoing(id: String) { outgoing.remove(id) }

    data class Outgoing(
        val transferId: String, val file: File, val sha256: ByteArray,
        val totalChunks: Int, val sent: BitSet = BitSet()
    )

    private val incoming = ConcurrentHashMap<String, Incoming>()
    fun openIncoming(id: String, target: File, size: Long, chunks: Int, sha: ByteArray): Incoming {
        val temp = File(target.absolutePath + TEMP_SUFFIX)
        temp.parentFile?.mkdirs()
        RandomAccessFile(temp, "rw").use { it.setLength(size) }
        return Incoming(id, target, temp, size, chunks, sha).also { incoming[id] = it }
    }
    fun getIncoming(id: String): Incoming? = incoming[id]
    fun removeIncoming(id: String) { incoming.remove(id) }

    data class Incoming(
        val transferId: String, val finalFile: File, val tempFile: File,
        val totalSize: Long, val totalChunks: Int, val expectedSha: ByteArray,
        val received: BitSet = BitSet(), var bytesReceived: Long = 0,
        var lastActivityAt: Long = System.currentTimeMillis()
    ) {
        fun writeChunk(idx: Int, data: ByteArray) {
            RandomAccessFile(tempFile, "rw").use { raf ->
                raf.seek(idx.toLong() * 1024); raf.write(data)
            }
            if (!received.get(idx)) { received.set(idx); bytesReceived += data.size }
            lastActivityAt = System.currentTimeMillis()
        }
        fun missing(): IntArray {
            val o = mutableListOf<Int>()
            for (i in 0 until totalChunks) if (!received.get(i)) o.add(i)
            return o.toIntArray()
        }
        fun isComplete() = received.cardinality() == totalChunks
        fun verifyAndFinalize(): Boolean {
            if (!isComplete()) return false
            val md = MessageDigest.getInstance("SHA-256")
            tempFile.inputStream().use { ins ->
                val buf = ByteArray(65536)
                while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n) }
            }
            if (!md.digest().contentEquals(expectedSha)) return false
            if (finalFile.exists()) finalFile.delete()
            return tempFile.renameTo(finalFile)
        }
    }

    private fun sha256(file: File): ByteArray {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { ins ->
            val buf = ByteArray(65536)
            while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest()
    }
}
