package com.ringspark.app.asr

import android.os.SystemClock
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

internal data class CatalogModel(val id: String, val name: String)

internal data class ProviderModels(
    val asr: List<CatalogModel> = emptyList(),
    val llm: List<CatalogModel> = emptyList(),
)

internal object ProviderCatalog {
    private const val TAG = "RingSparkCatalog"
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    fun fetch(baseUrl: String, apiKey: String): ProviderModels {
        if (apiKey.isBlank() || FlashEndpoints.trim(baseUrl).isBlank()) {
            throw IllegalStateException("missing credentials")
        }
        return fetchBailian(baseUrl, apiKey)
    }

    private fun fetchBailian(baseUrl: String, apiKey: String): ProviderModels {
        val asr = mutableListOf<CatalogModel>()
        val llm = mutableListOf<CatalogModel>()
        var page = 1
        while (page <= 8) {
            val url = "${FlashEndpoints.bailianList(baseUrl)}?page_no=$page&page_size=100&language=zh-CN"
            val payload = getJson(url, apiKey)
            val output = payload.optJSONObject("output") ?: payload
            val models = output.optJSONArray("models") ?: break
            if (models.length() == 0) break
            for (i in 0 until models.length()) {
                val item = models.optJSONObject(i) ?: continue
                val id = item.optString("model").ifBlank { item.optString("id") }
                if (id.isBlank()) continue
                val name = item.optString("name").ifBlank { id }
                val caps = buildSet {
                    val array = item.optJSONArray("capabilities") ?: return@buildSet
                    for (c in 0 until array.length()) add(array.optString(c))
                }
                val lower = id.lowercase()
                val realtime = "Realtime-ASR" in caps || "streaming" in lower || "realtime" in lower
                val filetrans = "filetrans" in lower
                when {
                    "ASR" in caps && !realtime && !filetrans && "tts" !in lower ->
                        asr += CatalogModel(id, name)
                    "TG" in caps && "ASR" !in caps && "TTS" !in caps && "IG" !in caps && "VG" !in caps ->
                        llm += CatalogModel(id, name)
                }
            }
            val total = output.optInt("total", models.length())
            if (page * 100 >= total) break
            page++
        }
        return ProviderModels(asr.distinctBy { it.id }, llm.distinctBy { it.id })
    }

    private fun getJson(url: String, apiKey: String): JSONObject {
        val started = SystemClock.elapsedRealtime()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .get()
            .build()
        http.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            Log.i(TAG, "http ms=${SystemClock.elapsedRealtime() - started} code=${response.code}")
            if (!response.isSuccessful) throw IllegalStateException("catalog HTTP ${response.code}")
            return JSONObject(raw.ifBlank { "{}" })
        }
    }
}
