package com.ringspark.app.asr

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** OpenZilo live frames are Opus packets (≤100 bytes). Decode to PCM16 then downsample to 16 kHz. */
object OpusPcmDecoder {
    fun decodeToPcm16k(packets: List<ByteArray>, channels: Int): ByteArray {
        require(channels in 1..2)
        require(packets.isNotEmpty())
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48_000, channels).apply {
            setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            setByteBuffer("csd-0", opusHead(channels))
            setByteBuffer("csd-1", nanoseconds(0))
            setByteBuffer("csd-2", nanoseconds(80_000_000))
        }
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        var started = false
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            started = true
            val pcm = ByteArrayOutputStream()
            val info = MediaCodec.BufferInfo()
            var inputIndex = 0
            var inputEnded = false
            var outputEnded = false
            var sampleRate = 0
            var outputChannels = 0
            val deadline = SystemClock.elapsedRealtime() + 15_000
            while (!outputEnded) {
                check(SystemClock.elapsedRealtime() < deadline) { "Opus decoding timed out" }
                if (!inputEnded) {
                    val index = codec.dequeueInputBuffer(1_000)
                    if (index >= 0) {
                        val buffer = checkNotNull(codec.getInputBuffer(index))
                        buffer.clear()
                        if (inputIndex == packets.size) {
                            codec.queueInputBuffer(index, 0, 0, inputIndex * 20_000L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inputEnded = true
                        } else {
                            val packet = packets[inputIndex]
                            check(buffer.remaining() >= packet.size) { "Opus decoder input buffer is too small" }
                            buffer.put(packet)
                            codec.queueInputBuffer(index, 0, packet.size, inputIndex * 20_000L, 0)
                            inputIndex++
                        }
                    }
                }
                when (val index = codec.dequeueOutputBuffer(info, if (inputEnded) 8_000 else 1_000)) {
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val out = codec.outputFormat
                        sampleRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        outputChannels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    }
                    MediaCodec.INFO_TRY_AGAIN_LATER, MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit
                    else -> if (index >= 0) {
                        try {
                            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                if (sampleRate == 0) {
                                    val out = codec.getOutputFormat(index)
                                    sampleRate = out.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                    outputChannels = out.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                }
                                val buffer = checkNotNull(codec.getOutputBuffer(index))
                                buffer.position(info.offset)
                                buffer.limit(info.offset + info.size)
                                val bytes = ByteArray(info.size)
                                buffer.get(bytes)
                                pcm.write(if (outputChannels == 2) downmix(bytes) else bytes)
                            }
                            outputEnded = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        } finally {
                            codec.releaseOutputBuffer(index, false)
                        }
                    }
                }
            }
            val decoded = pcm.toByteArray()
            check(decoded.isNotEmpty()) { "Opus recording contains no decoded audio" }
            return downsampleTo16k(decoded, if (sampleRate > 0) sampleRate else 48_000)
        } finally {
            try {
                if (started) codec.stop()
            } finally {
                codec.release()
            }
        }
    }

    private fun opusHead(channels: Int): ByteBuffer =
        ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("OpusHead".toByteArray(Charsets.US_ASCII))
            put(1.toByte())
            put(channels.toByte())
            putShort(0)
            putInt(16_000)
            putShort(0)
            put(0.toByte())
            flip()
        }

    private fun nanoseconds(value: Long): ByteBuffer =
        ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).apply { putLong(value); flip() }

    private fun downmix(bytes: ByteArray): ByteArray {
        val input = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder())
        val output = ByteBuffer.allocate(bytes.size / 2).order(ByteOrder.nativeOrder())
        while (input.hasRemaining()) {
            val left = input.short.toInt()
            val right = input.short.toInt()
            output.putShort(((left + right) / 2).toShort())
        }
        return output.array()
    }

    private fun downsampleTo16k(pcm: ByteArray, sampleRate: Int): ByteArray {
        if (sampleRate == 16_000) return pcm
        val ratio = sampleRate / 16_000
        if (ratio <= 1 || sampleRate % 16_000 != 0) return pcm
        val inSamples = pcm.size / 2
        val outSamples = inSamples / ratio
        val out = ByteArray(outSamples * 2)
        val src = ByteBuffer.wrap(pcm).order(ByteOrder.nativeOrder())
        val dst = ByteBuffer.wrap(out).order(ByteOrder.nativeOrder())
        var i = 0
        while (i < outSamples) {
            dst.putShort(src.getShort(i * ratio * 2))
            i++
        }
        return out
    }
}
