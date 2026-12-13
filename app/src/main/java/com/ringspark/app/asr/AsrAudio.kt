package com.ringspark.app.asr

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal fun pcmToWav(pcm: ByteArray, sampleRate: Int = 16_000, channels: Int = 1): ByteArray {
    val dataSize = pcm.size
    val buffer = ByteBuffer.allocate(44 + dataSize).order(ByteOrder.LITTLE_ENDIAN)
    buffer.put("RIFF".toByteArray(Charsets.US_ASCII))
    buffer.putInt(36 + dataSize)
    buffer.put("WAVE".toByteArray(Charsets.US_ASCII))
    buffer.put("fmt ".toByteArray(Charsets.US_ASCII))
    buffer.putInt(16)
    buffer.putShort(1)
    buffer.putShort(channels.toShort())
    buffer.putInt(sampleRate)
    buffer.putInt(sampleRate * channels * 2)
    buffer.putShort((channels * 2).toShort())
    buffer.putShort(16)
    buffer.put("data".toByteArray(Charsets.US_ASCII))
    buffer.putInt(dataSize)
    buffer.put(pcm)
    return buffer.array()
}
