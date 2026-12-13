package com.ringspark.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.util.Log
import com.ringspark.app.asr.DigestResult
import java.time.DayOfWeek
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

internal object FlashDigestRetry {
    val immediateBackoffMs = longArrayOf(2_000L, 8_000L)
    val rescheduleMs = longArrayOf(15L * 60_000, 60L * 60_000, 4L * 60 * 60_000)

    fun nextRescheduleAt(failedRounds: Int, now: Long, nextSlot: Long): Long? {
        val delay = rescheduleMs.getOrNull(failedRounds) ?: return null
        val at = now + delay
        return if (at < nextSlot) at else null
    }

    fun pickAlarmAt(now: Long, nextSlot: Long, retryAt: Long?): Long {
        if (retryAt == null || retryAt <= 0L || retryAt >= nextSlot) return nextSlot
        return maxOf(retryAt, now + 5_000L)
    }
}

internal object FlashDigestScheduler {
    private const val TAG = "RingSparkDigest"
    private const val ACTION = "com.ringspark.app.FLASH_DIGEST"
    private const val REQUEST = 17
    private val catchingUp = AtomicBoolean(false)

    fun schedule(context: Context) {
        val app = context.applicationContext as? ConnectApplication ?: return
        val store = app.flashNotes
        val state = store.state.value
        val now = System.currentTimeMillis()
        val nextSlot = nextTriggerMillis(state.digestHour, state.digestMinute, now)
        val triggerAt = FlashDigestRetry.pickAlarmAt(now, nextSlot, store.nextDigestRetryAt())
        val am = app.getSystemService(AlarmManager::class.java) ?: return
        val pending = pendingIntent(app)
        runCatching {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            } else {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
            }
            Log.i(TAG, "scheduled at $triggerAt")
        }.onFailure { error ->
            Log.w(TAG, "exact alarm failed, inexact fallback: ${error.message}")
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        }
    }

    fun catchUp(context: Context) {
        val app = context.applicationContext
        if (!catchingUp.compareAndSet(false, true)) return
        Thread {
            val wake = app.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ringspark:flash-digest")
            wake?.acquire(DIGEST_WAKE_MS)
            try {
                FlashDigestJob.run(app, catchUpOnly = true)
            } catch (error: Throwable) {
                Log.w(TAG, "catch-up failed: ${error.message}")
            } finally {
                catchingUp.set(false)
                runCatching { if (wake?.isHeld == true) wake.release() }
                schedule(app)
            }
        }.start()
    }

    fun pendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, FlashDigestAlarmReceiver::class.java).setAction(ACTION)
        return PendingIntent.getBroadcast(
            context,
            REQUEST,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    fun nextTriggerMillis(hour: Int, minute: Int, now: Long = System.currentTimeMillis()): Long {
        val cal = slotCalendar(hour, minute, now)
        if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_MONTH, 1)
        return cal.timeInMillis
    }

    fun todaySlotMillis(hour: Int, minute: Int, now: Long = System.currentTimeMillis()): Long =
        slotCalendar(hour, minute, now).timeInMillis

    fun maybeResumeRing(context: Context) {
        val app = context.applicationContext as? ConnectApplication ?: return
        if (app.binding.value?.autoConnect != true) return
        if (Build.VERSION.SDK_INT >= 31 &&
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching { context.startForegroundService(ConnectService.resumeIntent(context)) }
            .onFailure { Log.w(TAG, "boot resume failed: ${it.message}") }
    }

    private fun slotCalendar(hour: Int, minute: Int, now: Long): Calendar =
        Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

    internal const val DIGEST_WAKE_MS = 480_000L
}

class FlashDigestReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action.orEmpty()
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            FlashDigestScheduler.schedule(context)
            FlashDigestScheduler.catchUp(context)
            if (action == Intent.ACTION_BOOT_COMPLETED || action == Intent.ACTION_MY_PACKAGE_REPLACED) {
                FlashDigestScheduler.maybeResumeRing(context)
            }
            return
        }
        FlashDigestScheduler.schedule(context)
    }
}

class FlashDigestAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != "com.ringspark.app.FLASH_DIGEST") {
            FlashDigestScheduler.schedule(context)
            return
        }
        val pending = goAsync()
        Thread {
            val wake = context.applicationContext.getSystemService(PowerManager::class.java)
                ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ringspark:flash-digest")
            wake?.acquire(FlashDigestScheduler.DIGEST_WAKE_MS)
            try {
                FlashDigestJob.run(context.applicationContext)
            } catch (error: Throwable) {
                Log.w("RingSparkDigest", "job failed: ${error.message}")
            } finally {
                runCatching { if (wake?.isHeld == true) wake.release() }
                FlashDigestScheduler.schedule(context)
                pending.finish()
            }
        }.start()
    }
}

internal object FlashDigestJob {
    private const val TAG = "RingSparkDigest"
    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val WEEK_MS = 7L * DAY_MS

    fun run(context: Context, catchUpOnly: Boolean = false) {
        val app = context.applicationContext as? ConnectApplication ?: return
        val store = app.flashNotes
        val now = System.currentTimeMillis()
        val todaySlot = FlashDigestScheduler.todaySlotMillis(
            store.state.value.digestHour,
            store.state.value.digestMinute,
            now,
        )
        if (catchUpOnly && now < todaySlot) return
        val nextSlot = FlashDigestScheduler.nextTriggerMillis(
            store.state.value.digestHour,
            store.state.value.digestMinute,
            now,
        )
        runCatching { writeDaily(store, now, todaySlot, nextSlot) }
            .onFailure { Log.w(TAG, "daily failed: ${it.message}") }
        runCatching { writeWeekly(store, now, todaySlot, nextSlot) }
            .onFailure { Log.w(TAG, "weekly failed: ${it.message}") }
    }

    private fun writeDaily(store: FlashNotesStore, now: Long, todaySlot: Long, nextSlot: Long) {
        if (now < todaySlot) return
        val last = lastReport(store, FlashReportKind.Daily)
        if (last != null && last.createdAt >= todaySlot) {
            store.clearDigestRetry(FlashReportKind.Daily)
            return
        }
        val since = last?.createdAt ?: (now - DAY_MS)
        val notes = notesAfter(store, since, now)
        if (notes.isEmpty()) {
            Log.i(TAG, "skip daily empty since=$since")
            store.clearDigestRetry(FlashReportKind.Daily)
            return
        }
        if (!store.credentialsReady()) {
            Log.i(TAG, "skip daily missing credentials")
            store.clearDigestRetry(FlashReportKind.Daily)
            return
        }
        try {
            val result = summarizeWithRetry(store, notes)
            val start = FlashDates.epochDay(notes.first().createdAt)
            val end = FlashDates.epochDay(notes.last().createdAt)
            store.addReport(FlashReportKind.Daily, start, end, result.text)
            store.addLlmUsage(result)
            store.clearDigestRetry(FlashReportKind.Daily)
        } catch (error: Throwable) {
            store.markDigestRetry(FlashReportKind.Daily, todaySlot, now, nextSlot)
            throw error
        }
    }

    private fun writeWeekly(store: FlashNotesStore, now: Long, todaySlot: Long, nextSlot: Long) {
        if (FlashDates.today().dayOfWeek != DayOfWeek.SUNDAY) {
            store.clearDigestRetry(FlashReportKind.Weekly)
            return
        }
        if (now < todaySlot) return
        val last = lastReport(store, FlashReportKind.Weekly)
        if (last != null && last.createdAt >= todaySlot) {
            store.clearDigestRetry(FlashReportKind.Weekly)
            return
        }
        val since = last?.createdAt ?: (now - WEEK_MS)
        val notes = notesAfter(store, since, now)
        if (notes.isEmpty()) {
            Log.i(TAG, "skip weekly empty since=$since")
            store.clearDigestRetry(FlashReportKind.Weekly)
            return
        }
        if (!store.credentialsReady()) {
            Log.i(TAG, "skip weekly missing credentials")
            store.clearDigestRetry(FlashReportKind.Weekly)
            return
        }
        try {
            val result = summarizeWithRetry(store, notes)
            val start = FlashDates.epochDay(notes.first().createdAt)
            val end = FlashDates.epochDay(notes.last().createdAt)
            store.addReport(FlashReportKind.Weekly, start, end, result.text)
            store.addLlmUsage(result)
            store.clearDigestRetry(FlashReportKind.Weekly)
        } catch (error: Throwable) {
            store.markDigestRetry(FlashReportKind.Weekly, todaySlot, now, nextSlot)
            throw error
        }
    }

    private fun summarizeWithRetry(store: FlashNotesStore, notes: List<FlashNote>): DigestResult {
        var last: Throwable? = null
        repeat(1 + FlashDigestRetry.immediateBackoffMs.size) { attempt ->
            if (attempt > 0) {
                Thread.sleep(FlashDigestRetry.immediateBackoffMs[attempt - 1])
            }
            try {
                val result = store.summarize(notes, FlashDates.zone())
                if (result.text.isBlank()) throw IllegalStateException("empty digest")
                return result
            } catch (error: Throwable) {
                last = error
                Log.w(TAG, "summarize attempt ${attempt + 1} failed: ${error.message}")
            }
        }
        throw last ?: IllegalStateException("summarize failed")
    }

    private fun lastReport(store: FlashNotesStore, kind: FlashReportKind): FlashReport? =
        store.state.value.reports.filter { it.kind == kind }.maxByOrNull { it.createdAt }

    private fun notesAfter(store: FlashNotesStore, sinceExclusive: Long, untilInclusive: Long): List<FlashNote> =
        store.state.value.notes
            .filter { it.createdAt > sinceExclusive && it.createdAt <= untilInclusive }
            .sortedBy { it.createdAt }
}
