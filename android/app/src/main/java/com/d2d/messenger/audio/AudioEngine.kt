package com.d2d.messenger.audio

import android.media.*
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

class AudioEngine {
    companion object {
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val OPUS_BITRATE = 24000
        const val FRAME_MS = 20
    }

    private val running = AtomicBoolean(false)
    private val jitter = LinkedBlockingQueue<ByteArray>(64)
    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var encoder: MediaCodec? = null
    private var decoder: MediaCodec? = null
    private var onEncoded: ((ByteArray) -> Unit)? = null

    fun setOnEncodedFrame(cb: (ByteArray) -> Unit) { onEncoded = cb }

    fun start() {
        if (!running.compareAndSet(false, true)) return
        val minRec = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, ENCODING)
        record = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            SAMPLE_RATE, CHANNEL_CONFIG, ENCODING, maxOf(minRec, 3200))
        record?.startRecording()
        val minTrk = AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, ENCODING)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder()
                .setSampleRate(SAMPLE_RATE).setEncoding(ENCODING)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(minTrk, 3200))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        track?.play()
        try {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, 1)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, OPUS_BITRATE)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 2048)
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            encoder?.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder?.start()
        } catch (_: Exception) { encoder = null }
        try {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, SAMPLE_RATE, 1)
            decoder = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            decoder?.configure(fmt, null, null, 0); decoder?.start()
        } catch (_: Exception) { decoder = null }
        Thread { captureLoop() }.start()
        Thread { playbackLoop() }.start()
    }

    fun stop() {
        running.set(false)
        try { record?.stop(); record?.release() } catch (_: Exception) {}
        try { track?.stop(); track?.release() } catch (_: Exception) {}
        try { encoder?.stop(); encoder?.release() } catch (_: Exception) {}
        try { decoder?.stop(); decoder?.release() } catch (_: Exception) {}
        jitter.clear()
    }

    fun enqueuePlaybackFrame(frame: ByteArray) {
        if (jitter.size < 64) jitter.offer(frame) else { jitter.poll(); jitter.offer(frame) }
    }

    private fun captureLoop() {
        val pcmSize = SAMPLE_RATE * FRAME_MS / 1000 * 2
        val buf = ByteArray(pcmSize)
        while (running.get()) {
            val rec = record ?: break
            val n = rec.read(buf, 0, buf.size)
            if (n <= 0) continue
            val enc = encoder
            if (enc != null) {
                val inIdx = enc.dequeueInputBuffer(10000)
                if (inIdx >= 0) {
                    val ib = enc.getInputBuffer(inIdx)!!; ib.clear(); ib.put(buf, 0, n)
                    enc.queueInputBuffer(inIdx, 0, n, System.nanoTime() / 1000, 0)
                }
                val info = MediaCodec.BufferInfo()
                var outIdx = enc.dequeueOutputBuffer(info, 0)
                while (outIdx >= 0) {
                    val ob = enc.getOutputBuffer(outIdx)!!
                    val out = ByteArray(info.size); ob.position(info.offset); ob.get(out)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0)
                        onEncoded?.invoke(out)
                    enc.releaseOutputBuffer(outIdx, false)
                    outIdx = enc.dequeueOutputBuffer(info, 0)
                }
            } else onEncoded?.invoke(buf.copyOf(n))
        }
    }

    private fun playbackLoop() {
        while (running.get()) {
            val frame = jitter.poll() ?: continue
            val dec = decoder
            if (dec != null) {
                try {
                    val inIdx = dec.dequeueInputBuffer(10000)
                    if (inIdx >= 0) {
                        val ib = dec.getInputBuffer(inIdx)!!; ib.clear(); ib.put(frame)
                        dec.queueInputBuffer(inIdx, 0, frame.size, System.nanoTime() / 1000, 0)
                    }
                    val info = MediaCodec.BufferInfo()
                    var outIdx = dec.dequeueOutputBuffer(info, 20000)
                    while (outIdx >= 0) {
                        val ob = dec.getOutputBuffer(outIdx)!!
                        val pcm = ByteArray(info.size); ob.position(info.offset); ob.get(pcm)
                        track?.write(pcm, 0, pcm.size)
                        dec.releaseOutputBuffer(outIdx, false)
                        outIdx = dec.dequeueOutputBuffer(info, 0)
                    }
                } catch (_: Exception) {}
            } else track?.write(frame, 0, frame.size)
        }
    }
}
