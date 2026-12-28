package com.boomai.ipoedge.ui.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.theme.extra
import com.boomai.ipoedge.util.CalendarEvent
import com.boomai.ipoedge.util.CalendarEventKind
import com.boomai.ipoedge.util.CalendarLogic
import com.boomai.ipoedge.util.Fmt
import java.time.LocalDate
import java.time.YearMonth

private val MONTH_NAMES = listOf("January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December")
private val WEEKDAYS = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

@Composable
private fun kindColor(kind: CalendarEventKind): Color = when (kind) {
    CalendarEventKind.OPEN -> MaterialTheme.colorScheme.primary
    CalendarEventKind.CLOSE -> MaterialTheme.extra.loss
    CalendarEventKind.ALLOTMENT -> MaterialTheme.extra.caution
    CalendarEventKind.LISTING -> MaterialTheme.extra.gain
}

@Composable
fun CalendarScreen(onOpenIpo: (String) -> Unit, onBack: () -> Unit) {
    val container = LocalAppContainer.current
    val ipos by container.repository.ipos.collectAsStateWithLifecycle(initialValue = emptyList())
    val today = Fmt.todayIst()
    val events = remember(ipos) { CalendarLogic.events(ipos) }
    val byDate = remember(events) { CalendarLogic.byDate(events) }

    var monthKey by rememberSaveable { mutableStateOf(today.year * 100 + today.monthValue) }
    var selectedEpoch by rememberSaveable { mutableStateOf<Long?>(today.toEpochDay()) }
    val month = YearMonth.of(monthKey / 100, monthKey % 100)
    val selected = selectedEpoch?.let { LocalDate.ofEpochDay(it) }

    fun goto(m: YearMonth) { monthKey = m.year * 100 + m.monthValue }

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { padding ->
        LazyColumn(
            Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item("title") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                    Text("Calendar", style = MaterialTheme.typography.headlineSmall)
                }
            }
            item("nav") {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { goto(month.minusMonths(1)) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
                    }
                    Text(
                        "${MONTH_NAMES[month.monthValue - 1]} ${month.year}",
                        style = MaterialTheme.typography.titleMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { goto(YearMonth.from(today)); selectedEpoch = today.toEpochDay() }) { Text("Today") }
                    IconButton(onClick = { goto(month.plusMonths(1)) }) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month")
                    }
                }
            }
            item("grid") {
                Column {
                    Row(Modifier.fillMaxWidth()) {
                        WEEKDAYS.forEach {
                            Text(
                                it,
                                modifier = Modifier.weight(1f),
                                textAlign = TextAlign.Center,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    CalendarLogic.monthCells(month).chunked(7).forEach { week ->
                        Row(Modifier.fillMaxWidth()) {
                            week.forEach { date ->
                                DayCell(
                                    date = date,
                                    kinds = date?.let { byDate[it] }.orEmpty().map { it.kind }.toSet(),
                                    isToday = date == today,
                                    isSelected = date != null && date == selected,
                                    modifier = Modifier.weight(1f),
                                    onClick = { if (date != null) selectedEpoch = date.toEpochDay() },
                                )
                            }
                        }
                    }
                }
            }
            item("legend") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    CalendarEventKind.entries.forEach { k ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(kindColor(k)))
                            Spacer(Modifier.size(4.dp))
                            Text(k.label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item("selected-title") {
                Text(
                    if (selected == null) "Tap a day" else Fmt.dateLong(selected.toString()),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            val dayEvents = selected?.let { byDate[it] }.orEmpty()
            if (selected != null && dayEvents.isEmpty()) {
                item("none") {
                    Text("No IPO events on this day.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(dayEvents, key = { "${it.ipoId}:${it.kind}" }) { e -> EventRow(e, onClick = { onOpenIpo(e.ipoId) }) }
        }
    }
}

@Composable
private fun DayCell(
    date: LocalDate?,
    kinds: Set<CalendarEventKind>,
    isToday: Boolean,
    isSelected: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    Box(modifier.aspectRatio(0.9f).padding(2.dp), contentAlignment = Alignment.Center) {
        if (date == null) return@Box
        val shape = RoundedCornerShape(8.dp)
        Column(
            Modifier
                .fillMaxSize()
                .clip(shape)
                .background(if (isSelected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                .then(if (isToday) Modifier.background(Color.Transparent) else Modifier)
                .clickable(onClick = onClick)
                .padding(top = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                date.dayOfMonth.toString(),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                CalendarEventKind.entries.filter { it in kinds }.forEach { k ->
                    Box(Modifier.size(6.dp).clip(CircleShape).background(kindColor(k)))
                }
            }
        }
    }
}

@Composable
private fun EventRow(e: CalendarEvent, onClick: () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(kindColor(e.kind)))
            Spacer(Modifier.size(10.dp))
            Text(e.ipoName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(e.kind.label, style = MaterialTheme.typography.labelMedium, color = kindColor(e.kind))
        }
    }
}
