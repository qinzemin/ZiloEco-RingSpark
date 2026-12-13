package com.ringspark.app.asr

import android.os.SystemClock
import android.util.Log
import com.ringspark.app.FlashDates
import com.ringspark.app.FlashNote
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

internal data class DigestResult(
    val text: String,
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
)

internal object BailianDigest {
    private const val TAG = "RingSparkDigest"
    private const val MAX_INPUT = 8000
    private val JSON = "application/json; charset=utf-8".toMediaType()
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun inputYuanPerMillion(model: String): Double {
        val lower = model.lowercase()
        return when {
            "flash" in lower -> 0.15
            "turbo" in lower -> 0.3
            "max" in lower -> 2.4
            else -> 0.8
        }
    }

    fun outputYuanPerMillion(model: String): Double {
        val lower = model.lowercase()
        return when {
            "flash" in lower -> 1.5
            "turbo" in lower -> 0.6
            "max" in lower -> 9.6
            else -> 2.0
        }
    }

    fun summarize(
        apiKey: String,
        baseUrl: String,
        model: String,
        notes: List<FlashNote>,
        zone: ZoneId,
    ): DigestResult {
        if (apiKey.isBlank()) throw IllegalStateException("missing API key")
        if (model.isBlank()) throw IllegalStateException("missing LLM model")
        if (notes.isEmpty()) return DigestResult("")
        return runCatching { post(apiKey, baseUrl, model, notes, zone, enableSearch = true) }
            .recoverCatching { post(apiKey, baseUrl, model, notes, zone, enableSearch = false) }
            .getOrThrow()
    }

    private fun post(
        apiKey: String,
        baseUrl: String,
        model: String,
        notes: List<FlashNote>,
        zone: ZoneId,
        enableSearch: Boolean,
    ): DigestResult {
        val lines = notes.joinToString("\n") { note ->
            val clock = Instant.ofEpochMilli(note.createdAt).atZone(zone).toLocalTime().format(timeFmt)
            "$clock ${note.text.trim()}"
        }
        val user = FlashDates.clipChars("闪念列表：\n$lines", MAX_INPUT)
        val body = JSONObject()
            .put("model", model)
            .put("stream", false)
            .put("enable_thinking", false)
            .put(
                "messages",
                JSONArray()
                    .put(JSONObject().put("role", "system").put("content", digestInstructions()))
                    .put(JSONObject().put("role", "user").put("content", user)),
            )
        if (enableSearch) body.put("enable_search", true)
        val request = Request.Builder()
            .url(FlashEndpoints.bailianChat(baseUrl))
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON))
            .build()
        val started = SystemClock.elapsedRealtime()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            Log.i(TAG, "bailian search=$enableSearch http ms=${SystemClock.elapsedRealtime() - started} code=${response.code} notes=${notes.size}")
            if (!response.isSuccessful) throw IllegalStateException("Bailian HTTP ${response.code}")
            val payload = JSONObject(raw.ifBlank { "{}" })
            val usage = payload.optJSONObject("usage")
            val text = payload.optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content")
                .orEmpty()
            return DigestResult(
                text = text.trim(),
                inputTokens = usage?.optLong("prompt_tokens") ?: usage?.optLong("input_tokens") ?: 0L,
                outputTokens = usage?.optLong("completion_tokens") ?: usage?.optLong("output_tokens") ?: 0L,
            )
        }
    }
}

internal fun digestInstructions(): String = """
    你是闪念汇总助手。以给出的闪念为线索写一份中文总结。
    可联网检索相关背景、进展或延伸，允许一定发散，但每条延伸都要能对应到某条闪念。
    搜不到就只根据原文写，不编造未出现也检索不到的事实。
    按主题归纳。不要标题、不要 Markdown。
""".trimIndent()
