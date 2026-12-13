package com.ringspark.app

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal object FlashDates {
    fun zone(): ZoneId = ZoneId.systemDefault()

    fun today(): LocalDate = LocalDate.now(zone())

    fun epochDay(millis: Long): Long = Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate().toEpochDay()

    fun fromEpochDay(day: Long): LocalDate = LocalDate.ofEpochDay(day)

    fun startMillis(day: LocalDate): Long = day.atStartOfDay(zone()).toInstant().toEpochMilli()

    fun endExclusiveMillis(day: LocalDate): Long = startMillis(day.plusDays(1))

    fun inRange(createdAt: Long, startDay: Long?, endDay: Long?): Boolean {
        if (startDay == null || endDay == null) return true
        val day = epochDay(createdAt)
        val lo = minOf(startDay, endDay)
        val hi = maxOf(startDay, endDay)
        return day in lo..hi
    }

    fun notesOn(notes: List<FlashNote>, day: LocalDate): List<FlashNote> {
        val start = startMillis(day)
        val end = endExclusiveMillis(day)
        return notes.filter { it.createdAt in start until end }.sortedBy { it.createdAt }
    }

    fun notesIn(notes: List<FlashNote>, start: LocalDate, endInclusive: LocalDate): List<FlashNote> {
        val from = startMillis(start)
        val to = endExclusiveMillis(endInclusive)
        return notes.filter { it.createdAt in from until to }.sortedBy { it.createdAt }
    }

    fun weekMonday(day: LocalDate): LocalDate = day.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

    fun weekSunday(day: LocalDate): LocalDate = day.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))

    fun formatDay(day: LocalDate, locale: Locale): String {
        val pattern = if (locale.language.startsWith("zh")) "yyyy年M月d日" else "yyyy-MM-dd"
        return day.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    fun formatRange(start: LocalDate, end: LocalDate, locale: Locale): String {
        if (start == end) return formatDay(start, locale)
        val pattern = if (locale.language.startsWith("zh")) "M月d日" else "MM-dd"
        val fmt = DateTimeFormatter.ofPattern(pattern, locale)
        return "${start.format(fmt)}–${end.format(fmt)}"
    }

    fun formatMonth(month: YearMonth, locale: Locale): String {
        val pattern = if (locale.language.startsWith("zh")) "yyyy年M月" else "yyyy-MM"
        return month.format(DateTimeFormatter.ofPattern(pattern, locale))
    }

    fun formatClock(hour: Int, minute: Int): String = String.format(Locale.US, "%02d:%02d", hour, minute)

    fun exportDate(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(zone()).toLocalDate().format(DateTimeFormatter.ISO_LOCAL_DATE)

    fun exportTime(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(zone()).toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm:ss"))

    fun exportDay(epochDay: Long): String = fromEpochDay(epochDay).format(DateTimeFormatter.ISO_LOCAL_DATE)

    fun clipChars(text: String, max: Int): String {
        if (text.length <= max) return text.trim()
        return text.substring(0, max).trim()
    }
}
