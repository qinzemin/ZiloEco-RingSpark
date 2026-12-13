// Adapted from OpenZilo-Input (MPL-2.0): https://github.com/ziloai/OpenZilo-Input
package com.ringspark.app.asr

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

internal data class SpeechAsset(val name: String, val size: Long, val sha256: String, val url: String = "")

internal const val SPEECH_DOWNLOAD_HOST = "modelscope"
internal const val SENSE_VOICE_DISPLAY_NAME = "SenseVoice Small int8"
internal const val SENSE_VOICE_REPO = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"
internal const val SENSE_VOICE_PAGE =
    "https://www.modelscope.cn/models/WEAAEW/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17"
internal const val SENSE_VOICE_BASE = "$SENSE_VOICE_PAGE/resolve/master"

internal val speechAssets = listOf(
    SpeechAsset(
        "model.int8.onnx",
        239_233_841,
        "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51",
        "$SENSE_VOICE_BASE/model.int8.onnx",
    ),
    SpeechAsset(
        "tokens.txt",
        315_894,
        "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc",
        "$SENSE_VOICE_BASE/tokens.txt",
    ),
)

internal const val LOCAL_MODEL_NAME = "model.int8.onnx"
internal const val LOCAL_TOKENS_NAME = "tokens.txt"

internal fun speechThreads(cores: Int, memoryBytes: Long, lowRam: Boolean, thermalSevere: Boolean): Int =
    minOf(cores.coerceAtLeast(1), if (lowRam || memoryBytes < 4L * 1024 * 1024 * 1024 || thermalSevere) 2 else 4)

internal fun verifySpeechArtifact(input: InputStream, asset: SpeechAsset, destination: File? = null) {
    val digest = MessageDigest.getInstance("SHA-256")
    var size = 0L
    val output = destination?.outputStream()
    try {
        val buffer = ByteArray(128 * 1024)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            size += count
            check(size <= asset.size) { "Model file exceeds expected size" }
            digest.update(buffer, 0, count)
            output?.write(buffer, 0, count)
        }
        check(size == asset.size) { "Model file is incomplete" }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        check(actual == asset.sha256) { "Model checksum mismatch" }
    } finally {
        output?.close()
    }
}
