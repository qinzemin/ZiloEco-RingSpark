// Adapted from OpenZilo-Input (MPL-2.0): https://github.com/ziloai/OpenZilo-Input
package com.ringspark.app.asr

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class LocalSpeech(private val context: Context, private val models: SpeechModels) {
    private val mutex = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var configuredThreads = 0

    private fun threads(): Int {
        val memory = ActivityManager.MemoryInfo()
        val activity = context.getSystemService(ActivityManager::class.java)
        activity.getMemoryInfo(memory)
        val thermal = Build.VERSION.SDK_INT >= 29 &&
            context.getSystemService(PowerManager::class.java).currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        return speechThreads(
            Runtime.getRuntime().availableProcessors(),
            memory.totalMem,
            activity.isLowRamDevice || memory.lowMemory,
            thermal,
        )
    }

    suspend fun recognize(pcm: ByteArray, sampleRate: Int): String = withContext(Dispatchers.Default) {
        mutex.withLock {
            ensureActive()
            check(models.ready()) { "Local speech model is not installed" }
            require(sampleRate == 16_000)
            require(pcm.isNotEmpty() && pcm.size % 2 == 0)
            val clipped = if (pcm.size > sampleRate * 2 * 60) pcm.copyOf(sampleRate * 2 * 60) else pcm
            val count = threads()
            val startedAt = SystemClock.elapsedRealtime()
            if (recognizer == null || configuredThreads != count) {
                recognizer?.release()
                recognizer = null
                recognizer = OfflineRecognizer(
                    config = OfflineRecognizerConfig(
                        modelConfig = OfflineModelConfig(
                            senseVoice = OfflineSenseVoiceModelConfig(
                                model = File(models.modelDirectory, LOCAL_MODEL_NAME).absolutePath,
                                language = "auto",
                                useInverseTextNormalization = true,
                            ),
                            tokens = File(models.modelDirectory, LOCAL_TOKENS_NAME).absolutePath,
                            numThreads = count,
                            provider = "cpu",
                        ),
                    ),
                )
                configuredThreads = count
            }
            ensureActive()
            val engine = checkNotNull(recognizer)
            val input = ByteBuffer.wrap(clipped).order(ByteOrder.LITTLE_ENDIAN)
            val samples = FloatArray(clipped.size / 2) { input.short / 32768f }
            val stream = engine.createStream()
            try {
                stream.acceptWaveform(samples, sampleRate)
                engine.decode(stream)
                ensureActive()
                val text = engine.getResult(stream).text.trim()
                Log.i(
                    TAG,
                    "local inference threads=$count audioMs=${samples.size.toLong() * 1000 / sampleRate} elapsedMs=${SystemClock.elapsedRealtime() - startedAt} empty=${text.isEmpty()}",
                )
                text
            } finally {
                stream.release()
            }
        }
    }

    suspend fun release() = withContext(Dispatchers.Default) {
        mutex.withLock {
            recognizer?.release()
            recognizer = null
            configuredThreads = 0
        }
    }

    private companion object {
        const val TAG = "RingSparkLocalSpeech"
    }
}
