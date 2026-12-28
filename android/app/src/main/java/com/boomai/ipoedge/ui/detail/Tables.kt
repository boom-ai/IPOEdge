package com.boomai.ipoedge.ui.detail

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.boomai.ipoedge.ui.components.SoftDivider

/**
 * Table that always fits the width of its card: columns share the space by [weights] (default: a wider first column).
 * First column left aligned, the rest right aligned. Keep it to five columns; put more data in more rows.
 */
@Composable
fun DataTable(
    headers: List<String>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
    weights: List<Float> = headers.indices.map { if (it == 0) 1.4f else 1f },
    boldLastRow: Boolean = false,
    cellColors: ((row: Int, col: Int) -> Color?)? = null,
) {
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
            headers.forEachIndexed { i, h ->
                Text(
                    text = h,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                    modifier = Modifier.weight(weights[i]).padding(start = if (i == 0) 0.dp else 4.dp),
                )
            }
        }
        SoftDivider()
        rows.forEachIndexed { r, cells ->
            val bold = boldLastRow && r == rows.lastIndex
            Row(Modifier.fillMaxWidth().padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                cells.forEachIndexed { c, cell ->
                    Text(
                        text = cell,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = MaterialTheme.typography.bodyMedium.fontSize * 0.93f),
                        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                        color = cellColors?.invoke(r, c) ?: MaterialTheme.colorScheme.onSurface,
                        textAlign = if (c == 0) TextAlign.Start else TextAlign.End,
                        modifier = Modifier.weight(weights[c]).padding(start = if (c == 0) 0.dp else 4.dp),
                    )
                }
            }
            if (r != rows.lastIndex) SoftDivider()
        }
    }
}
