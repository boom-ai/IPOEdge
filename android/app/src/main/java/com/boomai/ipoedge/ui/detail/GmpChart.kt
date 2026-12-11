package com.boomai.ipoedge.ui.detail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.boomai.ipoedge.data.remote.GmpPoint
import com.boomai.ipoedge.util.Fmt

/** GMP trend drawn with Compose Canvas. Points with a null GMP are skipped, never interpolated. */
@Composable
fun GmpTrendChart(history: List<GmpPoint>, modifier: Modifier = Modifier) {
    val points = history.filter { it.gmp != null && it.gmp.isFinite() }
    if (points.size < 2) {
        Text(
            text = if (points.isEmpty()) "No GMP history yet." else "Only one GMP data point so far (${Fmt.rupeeSigned(points[0].gmp)} on ${Fmt.dateShort(points[0].date)}).",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = modifier,
        )
        return
    }

    val values = points.map { it.gmp!! }
    val lo = minOf(values.min(), 0.0)
    val hi = maxOf(values.max(), 0.0)
    val span = if (hi - lo < 1e-9) 1.0 else hi - lo

    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outline
    val bg = MaterialTheme.colorScheme.surface

    Column(modifier) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("High ${Fmt.rupeeSigned(values.max())}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("Low ${Fmt.rupeeSigned(values.min())}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(140.dp)
                .padding(vertical = 8.dp),
        ) {
            val padX = 6.dp.toPx()
            val w = size.width - 2 * padX
            val h = size.height
            fun x(i: Int) = padX + w * i / (points.size - 1)
            fun y(v: Double) = (h * (1.0 - (v - lo) / span)).toFloat()

            // zero baseline
            val zeroY = y(0.0)
            drawLine(
                color = grid,
                start = Offset(padX, zeroY),
                end = Offset(padX + w, zeroY),
                strokeWidth = 1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)),
            )

            val path = Path()
            values.forEachIndexed { i, v ->
                if (i == 0) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v))
            }
            drawPath(
                path = path,
                color = line,
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
            )
            values.forEachIndexed { i, v ->
                val last = i == values.lastIndex
                drawCircle(color = line, radius = if (last) 5.dp.toPx() else 3.dp.toPx(), center = Offset(x(i), y(v)))
                if (!last) drawCircle(color = bg, radius = 1.2.dp.toPx(), center = Offset(x(i), y(v)))
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(Fmt.dateShort(points.first().date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(Fmt.dateShort(points.last().date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
