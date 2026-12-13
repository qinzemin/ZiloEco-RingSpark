package com.ringspark.app.asr

import android.os.SystemClock
import android.util.Base64
import android.util.Log
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class AsrResult(
    val text: String,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
)

internal object DashscopeAsr {
    private const val TAG = "RingSparkAsr"
    const val MODEL_31 = "qwen-audio-3.1-asr-flash"
    const val MODEL_30 = "qwen-audio-3.0-asr-flash"
    private const val MIN_PCM_BYTES = 16_000
    private const val MAX_PCM_BYTES = 16_000 * 2 * 30
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val http by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(2, 5, TimeUnit.MINUTES))
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    fun models(): List<String> = listOf(MODEL_31, MODEL_30)

    fun label(model: String): String = when (model) {
        MODEL_31 -> "Qwen Audio 3.1 ASR Flash"
        MODEL_30 -> "Qwen Audio 3.0 ASR Flash"
        else -> model
    }

    fun labels(): List<String> = models().map { label(it) }

    fun inputYuanPerMillion(model: String): Double = when (model) {
        MODEL_30 -> 0.0
        MODEL_31 -> 0.8
        else -> 0.0
    }
    fun outputYuanPerMillion(model: String): Double = when (model) {
        MODEL_30 -> 0.0
        MODEL_31 -> 2.7
        else -> 0.0
    }
    fun durationYuanPerSecond(model: String): Double = if (model == MODEL_30) 0.00022 else 0.0

    fun transcribe(
        pcm: ByteArray,
        apiKey: String,
        baseUrl: String,
        model: String,
        hotwords: List<String>,
    ): AsrResult {
        if (pcm.size < MIN_PCM_BYTES) return AsrResult("")
        check(apiKey.isNotBlank()) { "missing API key" }
        check(model.isNotBlank()) { "missing ASR model" }
        val clipped = if (pcm.size > MAX_PCM_BYTES) pcm.copyOf(MAX_PCM_BYTES) else pcm
        val wav = pcmToWav(clipped)
        val dataUri = "data:audio/wav;base64," + Base64.encodeToString(wav, Base64.NO_WRAP)
        val parameters = JSONObject().put("format", "wav").put("sample_rate", "16000")
        if (hotwords.isNotEmpty()) {
            val vocabulary = JSONObject()
            hotwords.forEach { word -> if (word.isNotBlank()) vocabulary.put(word.trim(), 4) }
            if (vocabulary.length() > 0) parameters.put("vocabulary", vocabulary)
        }
        val body = JSONObject()
            .put("model", model)
            .put(
                "input",
                JSONObject().put(
                    "messages",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put(
                                "content",
                                JSONArray().put(
                                    JSONObject()
                                        .put("type", "input_audio")
                                        .put("input_audio", JSONObject().put("data", dataUri)),
                                ),
                            ),
                    ),
                ),
            )
            .put("parameters", parameters)
        val url = FlashEndpoints.bailianAsr(baseUrl)
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .header("X-DashScope-SSE", "disable")
            .post(body.toString().toRequestBody(JSON))
            .build()
        val started = SystemClock.elapsedRealtime()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            Log.i(TAG, "http ms=${SystemClock.elapsedRealtime() - started} code=${response.code} wav=${wav.size}")
            if (raw.contains("HAVE_NO_WORDS")) return AsrResult("")
            if (!response.isSuccessful) throw IllegalStateException("ASR HTTP ${response.code}")
            val payload = JSONObject(raw)
            val usage = payload.optJSONObject("usage")
            return AsrResult(
                text = extractText(payload),
                inputTokens = usage?.optLong("input_tokens") ?: usage?.optLong("prompt_tokens") ?: 0L,
                outputTokens = usage?.optLong("output_tokens") ?: usage?.optLong("completion_tokens") ?: 0L,
            )
        }
    }

    private fun extractText(payload: JSONObject): String {
        val output = payload.opt("output") as? JSONObject ?: return ""
        output.optString("text").trim().takeIf { it.isNotEmpty() }?.let { return it }
        val sentence = output.opt("sentence") as? JSONObject
        sentence?.optString("text")?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val choices = output.opt("choices") as? JSONArray ?: return ""
        if (choices.length() == 0) return ""
        val message = (choices.opt(0) as? JSONObject)?.opt("message") as? JSONObject ?: return ""
        when (val content = message.opt("content")) {
            is String -> return content.trim()
            is JSONArray -> {
                val parts = StringBuilder()
                for (i in 0 until content.length()) {
                    val block = content.opt(i) as? JSONObject ?: continue
                    val text = block.optString("text")
                    if (text.isNotBlank()) parts.append(text)
                }
                return parts.toString().trim()
            }
        }
        return ""
    }
}
