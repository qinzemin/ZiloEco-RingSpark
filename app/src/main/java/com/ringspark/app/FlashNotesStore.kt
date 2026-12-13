package com.ringspark.app

import android.content.Context
import com.ringspark.app.asr.AsrPrefer
import com.ringspark.app.asr.AsrResult
import com.ringspark.app.asr.AsrRoute
import com.ringspark.app.asr.BailianDigest
import com.ringspark.app.asr.DashscopeAsr
import com.ringspark.app.asr.DigestResult
import com.ringspark.app.asr.LocalSpeech
import com.ringspark.app.asr.SpeechModels
import com.ringspark.app.asr.resolveAsrRoute
import com.ringspark.app.crypto.CredentialCrypto
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

internal data class FlashNote(val id: String, val text: String, val createdAt: Long)

internal enum class FlashReportKind { Daily, Weekly }

internal data class FlashReport(
    val id: String,
    val kind: FlashReportKind,
    val periodStart: Long,
    val periodEnd: Long,
    val text: String,
    val createdAt: Long,
)

internal data class FlashNotesState(
    val notes: List<FlashNote> = emptyList(),
    val recognizing: Boolean = false,
    val asrPrefer: AsrPrefer = AsrPrefer.CLOUD_FIRST,
    val bailianBase: String = "",
    val model: String = "",
    val llmModel: String = "",
    val hotwords: List<String> = emptyList(),
    val asrYuan: Double = 0.0,
    val llmYuan: Double = 0.0,
    val digestHour: Int = 2,
    val digestMinute: Int = 0,
    val reports: List<FlashReport> = emptyList(),
    val apiKeyTail: String = "",
    val needsSpeechSetup: Boolean = false,
) {
    val totalYuan: Double get() = asrYuan
}

internal class FlashNotesStore(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("flash-notes", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val speechModels = SpeechModels(app, scope)
    private val localSpeech = LocalSpeech(app, speechModels)
    private val mutable = MutableStateFlow(load())
    val state = mutable.asStateFlow()

    fun setRecognizing(value: Boolean) {
        mutable.update { it.copy(recognizing = value) }
    }

    fun setNeedsSpeechSetup(value: Boolean) {
        mutable.update { it.copy(needsSpeechSetup = value) }
    }

    fun setAsrPrefer(prefer: AsrPrefer) {
        prefs.edit().putString(KEY_ASR_PREFER, prefer.pref).apply()
        mutable.update { it.copy(asrPrefer = prefer) }
    }

    fun setBaseUrl(url: String) {
        val trimmed = url.trim()
        prefs.edit().putString(KEY_BAILIAN_BASE, trimmed).apply()
        mutable.update { it.copy(bailianBase = trimmed) }
    }

    fun setModel(model: String) {
        prefs.edit().putString(KEY_BAILIAN_ASR, model).apply()
        mutable.update { it.copy(model = model) }
    }

    fun setLlmModel(model: String) {
        prefs.edit().putString(KEY_BAILIAN_LLM, model).apply()
        mutable.update { it.copy(llmModel = model) }
    }

    fun currentApiKey(): String = readSecret(KEY_BAILIAN_KEY)

    fun currentBaseUrl(): String = mutable.value.bailianBase.trim()

    fun credentialsReady(): Boolean = currentApiKey().isNotBlank() && currentBaseUrl().isNotBlank()

    fun canTranscribe(snapshot: FlashNotesState = mutable.value): Boolean =
        resolveAsrRoute(snapshot.asrPrefer, credentialsReady(), speechModels.ready()) != AsrRoute.SETUP

    suspend fun releaseLocalModel() {
        localSpeech.release()
    }

    fun setApiKey(raw: String) {
        writeSecret(KEY_BAILIAN_KEY, KEY_BAILIAN_TAIL, raw) { tail ->
            mutable.update { it.copy(apiKeyTail = tail) }
        }
    }

    suspend fun transcribe(pcm: ByteArray, snapshot: FlashNotesState = mutable.value): AsrResult {
        if (pcm.size < 16_000) return AsrResult("")
        val localReady = speechModels.ready()
        val cloudReady = credentialsReady()
        when (resolveAsrRoute(snapshot.asrPrefer, cloudReady, localReady)) {
            AsrRoute.SETUP -> error("missing flash credentials")
            AsrRoute.LOCAL -> return AsrResult(localSpeech.recognize(pcm, 16_000))
            AsrRoute.CLOUD -> {
                val key = currentApiKey()
                val base = currentBaseUrl()
                return try {
                    DashscopeAsr.transcribe(pcm, key, base, snapshot.model, snapshot.hotwords)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    if (!localReady) throw error
                    AsrResult(localSpeech.recognize(pcm, 16_000))
                }
            }
        }
    }

    fun summarize(notes: List<FlashNote>, zone: ZoneId): DigestResult {
        val key = currentApiKey()
        val base = currentBaseUrl()
        val model = mutable.value.llmModel
        check(key.isNotBlank() && base.isNotBlank()) { "missing flash credentials" }
        return BailianDigest.summarize(key, base, model, notes, zone)
    }

    fun setDigestTime(hour: Int, minute: Int) {
        val h = hour.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        prefs.edit().putInt(KEY_DIGEST_HOUR, h).putInt(KEY_DIGEST_MINUTE, m).apply()
        mutable.update { it.copy(digestHour = h, digestMinute = m) }
        FlashDigestScheduler.schedule(app)
        FlashDigestScheduler.catchUp(app)
    }

    fun addHotword(word: String) {
        val next = (mutable.value.hotwords + word.trim()).map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        saveHotwords(next)
        mutable.update { it.copy(hotwords = next) }
    }

    fun removeHotword(word: String) {
        val next = mutable.value.hotwords.filter { it != word }
        saveHotwords(next)
        mutable.update { it.copy(hotwords = next) }
    }

    fun prepend(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val note = FlashNote(UUID.randomUUID().toString(), trimmed, System.currentTimeMillis())
        val next = (listOf(note) + mutable.value.notes).take(200)
        saveNotes(next)
        mutable.update { it.copy(notes = next) }
    }

    fun remove(ids: Set<String>) {
        if (ids.isEmpty()) return
        val next = mutable.value.notes.filter { it.id !in ids }
        saveNotes(next)
        mutable.update { it.copy(notes = next) }
    }

    fun update(id: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        var changed = false
        val next = mutable.value.notes.map { note ->
            if (note.id != id || note.text == trimmed) note
            else {
                changed = true
                note.copy(text = trimmed)
            }
        }
        if (!changed) return
        saveNotes(next)
        mutable.update { it.copy(notes = next) }
    }

    fun addUsage(result: AsrResult) {
        if (result.inputTokens == 0L && result.outputTokens == 0L) return
        val model = mutable.value.model
        val tokenYuan = result.inputTokens / 1_000_000.0 * DashscopeAsr.inputYuanPerMillion(model) +
            result.outputTokens / 1_000_000.0 * DashscopeAsr.outputYuanPerMillion(model)
        if (tokenYuan <= 0.0) return
        val next = mutable.value.asrYuan + tokenYuan
        prefs.edit().putString(KEY_ASR_YUAN, next.toString()).putString(KEY_TOTAL_YUAN, next.toString()).apply()
        mutable.update { it.copy(asrYuan = next) }
    }

    fun addLlmUsage(result: DigestResult, model: String = mutable.value.llmModel) {
        if (result.inputTokens == 0L && result.outputTokens == 0L) return
        val tokenYuan = result.inputTokens / 1_000_000.0 * BailianDigest.inputYuanPerMillion(model) +
            result.outputTokens / 1_000_000.0 * BailianDigest.outputYuanPerMillion(model)
        if (tokenYuan <= 0.0) return
        val next = mutable.value.llmYuan + tokenYuan
        prefs.edit().putString(KEY_LLM_YUAN, next.toString()).apply()
        mutable.update { it.copy(llmYuan = next) }
    }

    fun hasReport(kind: FlashReportKind, start: Long, end: Long): Boolean =
        mutable.value.reports.any { it.kind == kind && it.periodStart == start && it.periodEnd == end }

    fun removeReports(ids: Set<String>) {
        if (ids.isEmpty()) return
        val next = mutable.value.reports.filter { it.id !in ids }
        if (next.size == mutable.value.reports.size) return
        saveReports(next)
        mutable.update { it.copy(reports = next) }
    }

    fun updateReport(id: String, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        var changed = false
        val next = mutable.value.reports.map { report ->
            if (report.id != id || report.text == trimmed) report
            else {
                changed = true
                report.copy(text = trimmed)
            }
        }
        if (!changed) return
        saveReports(next)
        mutable.update { it.copy(reports = next) }
    }

    fun exportJson(): String {
        val snapshot = mutable.value
        val items = JSONArray()
        snapshot.notes.forEach { note ->
            items.put(
                JSONObject()
                    .put("kind", "note")
                    .put("id", note.id)
                    .put("text", note.text)
                    .put("createdAt", note.createdAt)
                    .put("date", FlashDates.exportDate(note.createdAt))
                    .put("time", FlashDates.exportTime(note.createdAt)),
            )
        }
        snapshot.reports.forEach { report ->
            items.put(
                JSONObject()
                    .put("kind", if (report.kind == FlashReportKind.Weekly) "weekly" else "daily")
                    .put("id", report.id)
                    .put("text", report.text)
                    .put("createdAt", report.createdAt)
                    .put("date", FlashDates.exportDate(report.createdAt))
                    .put("time", FlashDates.exportTime(report.createdAt))
                    .put("periodStart", report.periodStart)
                    .put("periodEnd", report.periodEnd)
                    .put("periodStartDate", FlashDates.exportDay(report.periodStart))
                    .put("periodEndDate", FlashDates.exportDay(report.periodEnd)),
            )
        }
        val sorted = JSONArray()
        buildList {
            for (i in 0 until items.length()) add(items.getJSONObject(i))
        }.sortedBy { it.optLong("createdAt") }.forEach { sorted.put(it) }
        val now = System.currentTimeMillis()
        return JSONObject()
            .put("app", "Ring Spark")
            .put("exportedAt", now)
            .put("exportedAtDate", FlashDates.exportDate(now))
            .put("exportedAtTime", FlashDates.exportTime(now))
            .put("items", sorted)
            .toString(2)
    }

    fun addReport(kind: FlashReportKind, start: Long, end: Long, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        if (hasReport(kind, start, end)) return
        val report = FlashReport(UUID.randomUUID().toString(), kind, start, end, trimmed, System.currentTimeMillis())
        val dailyCap = 90
        val weeklyCap = 52
        val next = (listOf(report) + mutable.value.reports)
            .groupBy { it.kind }
            .flatMap { (kindKey, items) ->
                val cap = if (kindKey == FlashReportKind.Daily) dailyCap else weeklyCap
                items.sortedByDescending { it.periodStart }.take(cap)
            }
            .sortedByDescending { it.createdAt }
        saveReports(next)
        mutable.update { it.copy(reports = next) }
    }

    fun clearDigestRetry(kind: FlashReportKind) {
        prefs.edit()
            .remove(retrySlotKey(kind))
            .remove(retryCountKey(kind))
            .remove(retryAtKey(kind))
            .apply()
    }

    fun markDigestRetry(kind: FlashReportKind, todaySlot: Long, now: Long, nextSlot: Long): Long? {
        val slot = prefs.getLong(retrySlotKey(kind), 0L)
        val count = if (slot == todaySlot) prefs.getInt(retryCountKey(kind), 0) else 0
        val at = FlashDigestRetry.nextRescheduleAt(count, now, nextSlot)
        val edit = prefs.edit()
            .putLong(retrySlotKey(kind), todaySlot)
            .putInt(retryCountKey(kind), if (at == null) count else count + 1)
        if (at == null) edit.remove(retryAtKey(kind)) else edit.putLong(retryAtKey(kind), at)
        edit.apply()
        return at
    }

    fun nextDigestRetryAt(): Long? {
        val times = listOf(FlashReportKind.Daily, FlashReportKind.Weekly)
            .map { prefs.getLong(retryAtKey(it), 0L) }
            .filter { it > 0L }
        return times.minOrNull()
    }

    private fun load(): FlashNotesState {
        val asr = prefs.getString(KEY_ASR_YUAN, null)?.toDoubleOrNull()
            ?: prefs.getString(KEY_TOTAL_YUAN, null)?.toDoubleOrNull()
            ?: prefs.getFloat(KEY_TODAY_YUAN, 0f).toDouble()
        val asrPrefer = AsrPrefer.fromStored(
            prefs.getString(KEY_ASR_PREFER, null),
            prefs.getString(KEY_PROVIDER, null),
        )
        migrateLegacyKeys()
        return FlashNotesState(
            notes = readNotes(),
            asrPrefer = asrPrefer,
            bailianBase = prefs.getString(KEY_BAILIAN_BASE, "").orEmpty(),
            model = prefs.getString(KEY_BAILIAN_ASR, "").orEmpty(),
            llmModel = prefs.getString(KEY_BAILIAN_LLM, "").orEmpty(),
            hotwords = readHotwords(),
            asrYuan = asr,
            llmYuan = prefs.getString(KEY_LLM_YUAN, null)?.toDoubleOrNull() ?: 0.0,
            digestHour = prefs.getInt(KEY_DIGEST_HOUR, 2).coerceIn(0, 23),
            digestMinute = prefs.getInt(KEY_DIGEST_MINUTE, 0).coerceIn(0, 59),
            reports = readReports(),
            apiKeyTail = prefs.getString(KEY_BAILIAN_TAIL, "").orEmpty(),
        )
    }

    private fun migrateLegacyKeys() {
        if (readSecret(KEY_BAILIAN_KEY).isNotBlank()) return
        val legacy = readSecret(KEY_ASR_KEY)
        if (legacy.isBlank()) return
        writeSecret(KEY_BAILIAN_KEY, KEY_BAILIAN_TAIL, legacy) {}
    }

    private fun retrySlotKey(kind: FlashReportKind) =
        if (kind == FlashReportKind.Weekly) KEY_WEEKLY_RETRY_SLOT else KEY_DAILY_RETRY_SLOT

    private fun retryCountKey(kind: FlashReportKind) =
        if (kind == FlashReportKind.Weekly) KEY_WEEKLY_RETRY_COUNT else KEY_DAILY_RETRY_COUNT

    private fun retryAtKey(kind: FlashReportKind) =
        if (kind == FlashReportKind.Weekly) KEY_WEEKLY_RETRY_AT else KEY_DAILY_RETRY_AT

    private fun readSecret(key: String): String {
        val blob = prefs.getString(key, "").orEmpty()
        if (blob.isBlank()) return ""
        return runCatching { CredentialCrypto.decryptString(blob) }.getOrDefault("").trim()
    }

    private fun writeSecret(blobKey: String, tailKey: String, raw: String, onTail: (String) -> Unit) {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(blobKey).remove(tailKey).apply()
            onTail("")
            return
        }
        val tail = trimmed.takeLast(4)
        prefs.edit()
            .putString(blobKey, CredentialCrypto.encryptString(trimmed))
            .putString(tailKey, tail)
            .apply()
        onTail(tail)
    }

    private fun readNotes(): List<FlashNote> {
        val raw = prefs.getString(KEY_NOTES, "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val text = obj.optString("text")
                if (text.isBlank()) continue
                add(FlashNote(obj.optString("id").ifBlank { UUID.randomUUID().toString() }, text, obj.optLong("createdAt")))
            }
        }
    }

    private fun saveNotes(notes: List<FlashNote>) {
        val array = JSONArray()
        notes.forEach { note ->
            array.put(JSONObject().put("id", note.id).put("text", note.text).put("createdAt", note.createdAt))
        }
        prefs.edit().putString(KEY_NOTES, array.toString()).apply()
    }

    private fun readHotwords(): List<String> {
        val raw = prefs.getString(KEY_HOTWORDS, "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val word = array.optString(i).trim()
                if (word.isNotEmpty()) add(word)
            }
        }
    }

    private fun saveHotwords(words: List<String>) {
        val array = JSONArray()
        words.forEach { array.put(it) }
        prefs.edit().putString(KEY_HOTWORDS, array.toString()).apply()
    }

    private fun readReports(): List<FlashReport> {
        val raw = prefs.getString(KEY_REPORTS, "[]") ?: "[]"
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val text = obj.optString("text")
                if (text.isBlank()) continue
                val kind = if (obj.optString("kind") == "weekly") FlashReportKind.Weekly else FlashReportKind.Daily
                add(
                    FlashReport(
                        obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        kind,
                        obj.optLong("periodStart"),
                        obj.optLong("periodEnd"),
                        text,
                        obj.optLong("createdAt"),
                    ),
                )
            }
        }
    }

    private fun saveReports(reports: List<FlashReport>) {
        val array = JSONArray()
        reports.forEach { report ->
            array.put(
                JSONObject()
                    .put("id", report.id)
                    .put("kind", if (report.kind == FlashReportKind.Weekly) "weekly" else "daily")
                    .put("periodStart", report.periodStart)
                    .put("periodEnd", report.periodEnd)
                    .put("text", report.text)
                    .put("createdAt", report.createdAt),
            )
        }
        prefs.edit().putString(KEY_REPORTS, array.toString()).apply()
    }

    companion object {
        private const val KEY_NOTES = "notes"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_ASR_PREFER = "asr_prefer"
        private const val KEY_DAILY_RETRY_SLOT = "daily_retry_slot"
        private const val KEY_DAILY_RETRY_COUNT = "daily_retry_count"
        private const val KEY_DAILY_RETRY_AT = "daily_retry_at"
        private const val KEY_WEEKLY_RETRY_SLOT = "weekly_retry_slot"
        private const val KEY_WEEKLY_RETRY_COUNT = "weekly_retry_count"
        private const val KEY_WEEKLY_RETRY_AT = "weekly_retry_at"
        private const val KEY_BAILIAN_BASE = "bailian_base"
        private const val KEY_BAILIAN_ASR = "bailian_asr_model"
        private const val KEY_BAILIAN_LLM = "bailian_llm_model"
        private const val KEY_HOTWORDS = "hotwords"
        private const val KEY_TOTAL_YUAN = "total_yuan"
        private const val KEY_ASR_YUAN = "asr_yuan"
        private const val KEY_LLM_YUAN = "llm_yuan"
        private const val KEY_ASR_KEY = "asr_key_enc"
        private const val KEY_BAILIAN_KEY = "bailian_key_enc"
        private const val KEY_BAILIAN_TAIL = "bailian_key_tail"
        private const val KEY_TODAY_YUAN = "today_yuan"
        private const val KEY_DIGEST_HOUR = "digest_hour"
        private const val KEY_DIGEST_MINUTE = "digest_minute"
        private const val KEY_REPORTS = "reports"
    }
}

internal fun mergeSelectedText(items: List<Pair<Long, String>>): String =
    items.sortedBy { it.first }.joinToString("\n\n") { it.second.trim() }.trim()
