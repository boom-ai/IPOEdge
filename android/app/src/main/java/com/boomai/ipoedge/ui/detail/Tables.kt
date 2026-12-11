package com.boomai.ipoedge.ui.detail

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.boomai.ipoedge.ui.components.SoftDivider

/** Simple table: first column left aligned, others right aligned, scrolls horizontally when wide. */
@Composable
fun DataTable(
    headers: List<String>,
    rows: List<List<String>>,
    modifier: Modifier = Modifier,
    firstColWidth: Dp = 96.dp,
    colWidth: Dp = 80.dp,
    boldLastRow: Boolean = false,
    cellColors: ((row: Int, col: Int) -> Color?)? = null,
) {
    Column(modifier.horizontalScroll(rememberScrollState())) {
        Row {
            headers.forEachIndexed { i, h ->
                Text(
                    text = h,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = if (i == 0) TextAlign.Start else TextAlign.End,
                    modifier = Modifier
                        .width(if (i == 0) firstColWidth else colWidth)
                        .padding(vertical = 6.dp, horizontal = 4.dp),
                )
            }
        }
        SoftDivider()
        rows.forEachIndexed { r, cells ->
            Row {
                cells.forEachIndexed { c, cell ->
                    val bold = boldLastRow && r == rows.lastIndex
                    Text(
                        text = cell,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal,
                        color = cellColors?.invoke(r, c) ?: MaterialTheme.colorScheme.onSurface,
                        textAlign = if (c == 0) TextAlign.Start else TextAlign.End,
                        modifier = Modifier
                            .width(if (c == 0) firstColWidth else colWidth)
                            .padding(vertical = 8.dp, horizontal = 4.dp),
                    )
                }
            }
            if (r != rows.lastIndex) SoftDivider()
        }
    }
}
