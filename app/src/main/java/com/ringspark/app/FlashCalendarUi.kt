package com.ringspark.app

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.YearMonth
import java.util.Locale
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Checkbox
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.glass.ChevronBackward
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun ColumnScope.FlashCalendarPage(
    rangeStart: Long?,
    rangeEnd: Long?,
    onApply: (Long?, Long?) -> Unit,
    onClear: () -> Unit,
    onOpenDaily: () -> Unit,
    onOpenWeekly: () -> Unit,
) {
    val locale = Locale.getDefault()
    var month by remember { mutableStateOf(YearMonth.now()) }
    var pickStart by remember { mutableStateOf(rangeStart?.let { FlashDates.fromEpochDay(it) }) }
    var pickEnd by remember { mutableStateOf(rangeEnd?.let { FlashDates.fromEpochDay(it) }) }
    val weekdays = remember(locale) {
        if (locale.language.startsWith("zh")) listOf("一", "二", "三", "四", "五", "六", "日")
        else listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    }
    Card {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            IconButton(onClick = { month = month.minusMonths(1) }, modifier = Modifier.size(28.dp)) {
                Icon(MiuixIcons.Glass.ChevronBackward, null, Modifier.size(16.dp))
            }
            Text(FlashDates.formatMonth(month, locale), style = MiuixTheme.textStyles.body1)
            IconButton(onClick = { month = month.plusMonths(1) }, modifier = Modifier.size(28.dp)) {
                Icon(MiuixIcons.Glass.ChevronBackward, null, Modifier.size(16.dp).rotate(180f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = 12.dp, bottom = 12.dp)) {
            weekdays.forEach { label ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                }
            }
        }
        val first = month.atDay(1)
        val offset = first.dayOfWeek.value - 1
        val days = month.lengthOfMonth()
        val cells = offset + days
        val rows = (cells + 6) / 7
        repeat(rows) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).padding(top = if (row == 0) 4.dp else 0.dp)) {
                repeat(7) { col ->
                    val index = row * 7 + col
                    val dayNum = index - offset + 1
                    val date = if (dayNum in 1..days) month.atDay(dayNum) else null
                    CalendarDayCell(
                        date = date,
                        pickStart = pickStart,
                        pickEnd = pickEnd,
                        onPick = { picked ->
                            val start = pickStart
                            val end = pickEnd
                            if (start == null || end != null) {
                                pickStart = picked
                                pickEnd = null
                            } else if (picked < start) {
                                pickStart = picked
                                pickEnd = start
                            } else {
                                pickEnd = picked
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        TextButton(
            stringResource(R.string.ui_flash_calendar_done),
            {
                val start = pickStart
                val end = pickEnd ?: pickStart
                onApply(start?.toEpochDay(), end?.toEpochDay())
            },
            Modifier.fillMaxWidth().padding(16.dp),
            colors = ButtonDefaults.textButtonColorsPrimary(),
        )
        if (pickStart != null) {
            Text(
                stringResource(R.string.ui_flash_clear_filter),
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        pickStart = null
                        pickEnd = null
                        onClear()
                    }
                    .padding(bottom = 16.dp),
                color = MiuixTheme.colorScheme.primary,
                textAlign = TextAlign.Center,
            )
        }
    }
    Card {
        ArrowPreference(title = stringResource(R.string.ui_flash_daily), onClick = onOpenDaily)
        ArrowPreference(title = stringResource(R.string.ui_flash_weekly), onClick = onOpenWeekly)
    }
}

@Composable
private fun CalendarDayCell(
    date: LocalDate?,
    pickStart: LocalDate?,
    pickEnd: LocalDate?,
    onPick: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
) {
    val lo = listOfNotNull(pickStart, pickEnd).minOrNull()
    val hi = listOfNotNull(pickStart, pickEnd).maxOrNull() ?: lo
    val selected = date != null && lo != null && hi != null && date in lo..hi
    val endpoint = date != null && (date == pickStart || date == (pickEnd ?: pickStart))
    Box(
        modifier
            .aspectRatio(1f)
            .padding(2.dp)
            .then(
                if (date != null) Modifier.clickable { onPick(date) } else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (date != null) {
            val bg = when {
                endpoint -> MiuixTheme.colorScheme.primary
                selected -> MiuixTheme.colorScheme.primary.copy(alpha = 0.18f)
                else -> MiuixTheme.colorScheme.surface
            }
            Box(
                Modifier
                    .clip(CircleShape)
                    .background(bg)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    date.dayOfMonth.toString(),
                    style = MiuixTheme.textStyles.body2,
                    color = if (endpoint) Color.White else MiuixTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
internal fun ColumnScope.FlashReportsPage(
    reports: List<FlashReport>,
    kind: FlashReportKind,
    selecting: Boolean,
    selectedIds: Collection<String>,
    onToggle: (String) -> Unit,
    onEdit: (String) -> Unit,
) {
    val locale = Locale.getDefault()
    val items = reports.filter { it.kind == kind }.sortedByDescending { it.periodStart }
    if (items.isEmpty()) {
        Card {
            BasicComponent(title = stringResource(R.string.ui_flash_empty_report))
        }
        return
    }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    items.forEach { report ->
        val checked = report.id in selectedIds
        val start = FlashDates.fromEpochDay(report.periodStart)
        val end = FlashDates.fromEpochDay(report.periodEnd)
        val title = if (kind == FlashReportKind.Daily) {
            FlashDates.formatDay(start, locale)
        } else {
            FlashDates.formatRange(start, end, locale)
        }
        Card(
            onClick = {
                if (selecting) onToggle(report.id)
                else {
                    clipboard.setText(AnnotatedString(report.text))
                    Toast.makeText(context, R.string.ui_flash_copied, Toast.LENGTH_SHORT).show()
                }
            },
            onLongPress = { if (!selecting) onEdit(report.id) },
        ) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (selecting) {
                    Checkbox(
                        state = if (checked) ToggleableState.On else ToggleableState.Off,
                        onClick = { onToggle(report.id) },
                    )
                }
                Text(
                    title,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Text(
                report.text,
                Modifier.padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 16.dp),
                style = MiuixTheme.textStyles.body1,
            )
        }
    }
}
