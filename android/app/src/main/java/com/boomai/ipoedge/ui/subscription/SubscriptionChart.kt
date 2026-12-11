package com.boomai.ipoedge.ui.subscription

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.boomai.ipoedge.data.remote.SubscriptionDay
import com.boomai.ipoedge.ui.theme.extra
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.SubscriptionRows

private val CHART_LABELS = listOf("QIB", "NII", "Retail", "Total")

/** Grouped bars per day (QIB / NII / Retail / Total) on a Canvas. Null values draw no bar (never a zero bar). */
@Composable
fun DayWiseChart(days: List<SubscriptionDay>, modifier: Modifier = Modifier) {
    val series = SubscriptionRows.activeSeries(days).filter { it.label in CHART_LABELS }
    if (days.isEmpty() || series.isEmpty()) {
        Text(
            "Day-wise subscription is not available yet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }
    val colors = listOf(
        MaterialTheme.colorScheme.primary,
        MaterialTheme.extra.caution,
        MaterialTheme.extra.gain,
        MaterialTheme.colorScheme.onSurfaceVariant,
    )
    fun colorOf(label: String): Color = colors[CHART_LABELS.indexOf(label).coerceAtLeast(0)]

    val maxV = series.maxOf { s -> days.maxOfOrNull { d -> s.pick(d) ?: 0.0 } ?: 0.0 }.let { if (it <= 0.0) 1.0 else it }
    val grid = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val measurer = rememberTextMeasurer()

    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
            series.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(colorOf(s.label)))
                    Text(" ${s.label}", style = MaterialTheme.typography.labelSmall, color = labelColor)
                }
            }
        }
        Canvas(Modifier.fillMaxWidth().height(200.dp)) {
            val labelStyle = TextStyle(fontSize = 9.sp, color = labelColor)
            val axisH = 18.dp.toPx()
            val topPad = 14.dp.toPx()
            val plotH = size.height - axisH - topPad
            val baseY = topPad + plotH
            // baseline + mid grid line
            drawLine(grid, Offset(0f, baseY), Offset(size.width, baseY), strokeWidth = 1.dp.toPx())
            drawLine(grid, Offset(0f, topPad + plotH / 2), Offset(size.width, topPad + plotH / 2), strokeWidth = 1.dp.toPx())

            val groupW = size.width / days.size
            val gap = groupW * 0.18f
            val barW = (groupW - 2 * gap) / series.size
            days.forEachIndexed { di, day ->
                val gx = di * groupW + gap
                series.forEachIndexed { si, s ->
                    val v = s.pick(day) ?: return@forEachIndexed
                    val h = (v / maxV * plotH).toFloat().coerceAtLeast(1f)
                    val x = gx + si * barW
                    drawRect(colorOf(s.label), topLeft = Offset(x + 1f, baseY - h), size = Size((barW - 2f).coerceAtLeast(1f), h))
                    if (days.size * series.size <= 16) {
                        val t = measurer.measure(Fmt.number(v, 1), labelStyle)
                        drawText(t, topLeft = Offset(x + barW / 2 - t.size.width / 2f, (baseY - h - t.size.height).coerceAtLeast(0f)))
                    }
                }
                val dt = measurer.measure(Fmt.dateShort(day.date), labelStyle)
                drawText(dt, topLeft = Offset(di * groupW + groupW / 2 - dt.size.width / 2f, baseY + 3.dp.toPx()))
            }
        }
    }
}
