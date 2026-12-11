package com.boomai.ipoedge.ui.share

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.boomai.ipoedge.data.remote.IpoSummary
import com.boomai.ipoedge.data.remote.IpoStatus
import com.boomai.ipoedge.ui.components.LogoImage
import com.boomai.ipoedge.ui.components.StatBlock
import com.boomai.ipoedge.ui.components.TypeChip
import com.boomai.ipoedge.ui.components.gmpText
import com.boomai.ipoedge.ui.components.signColor
import com.boomai.ipoedge.util.Fmt
import com.boomai.ipoedge.util.HomeLogic
import com.boomai.ipoedge.util.IpoLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** The card that is rendered to a PNG. Only real values; missing ones show a dash. */
@Composable
fun IpoShareCard(ipo: IpoSummary, modifier: Modifier = Modifier) {
    Column(
        modifier
            .background(MaterialTheme.colorScheme.surface)
            .padding(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LogoImage(ipo.logoUrl, ipo.name, 52.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(ipo.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TypeChip(IpoLogic.typeLabel(ipo.type))
                    TypeChip(IpoLogic.statusLabel(ipo.status))
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatBlock("Price band", Fmt.priceBand(ipo.priceBandLow, ipo.priceBandHigh), Modifier.weight(1.4f))
            StatBlock("Lot size", Fmt.count(ipo.lotSize), Modifier.weight(1f))
            StatBlock("Issue size", Fmt.crore(ipo.issueSizeCr), Modifier.weight(1.2f))
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ipo.status == IpoStatus.LISTED) {
                StatBlock("Listing open", Fmt.rupee(ipo.listingPrice), Modifier.weight(1.4f))
                StatBlock("Listing gain", Fmt.percent(ipo.listingGainPercent, signed = true), Modifier.weight(1f), signColor(ipo.listingGainPercent))
                val cg = HomeLogic.currentGainPercent(ipo)
                StatBlock("Current gain", Fmt.percent(cg, signed = true), Modifier.weight(1.2f), signColor(cg))
            } else {
                StatBlock("GMP (unofficial)", gmpText(ipo.gmp, ipo.gmpPercent), Modifier.weight(1.4f), signColor(ipo.gmp))
                StatBlock("Est. listing", Fmt.rupee(ipo.estListingPrice), Modifier.weight(1f))
                StatBlock("Subscribed", Fmt.times(ipo.subscriptionTotal), Modifier.weight(1.2f))
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatBlock("Opens", Fmt.dateShort(ipo.openDate), Modifier.weight(1f))
            StatBlock("Closes", Fmt.dateShort(ipo.closeDate), Modifier.weight(1f))
            StatBlock("Allotment", Fmt.dateShort(ipo.allotmentDate), Modifier.weight(1f))
            StatBlock("Listing", Fmt.dateShort(ipo.listingDate), Modifier.weight(1f))
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "IPOEdge  |  GMP is unofficial. Not investment advice.",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Preview dialog. "Share image" renders exactly what is shown here to a PNG and sends it through a FileProvider. */
@Composable
fun ShareCardDialog(ipo: IpoSummary, onShareText: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val layer = rememberGraphicsLayer()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Share IPO card") },
        text = {
            Column {
                IpoShareCard(
                    ipo,
                    Modifier
                        .fillMaxWidth()
                        .drawWithContent {
                            layer.record { this@drawWithContent.drawContent() }
                            drawLayer(layer)
                        },
                )
                if (failed) {
                    Spacer(Modifier.height(8.dp))
                    Text("Couldn't create the image. Try sharing as text.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !busy,
                onClick = {
                    busy = true
                    failed = false
                    scope.launch {
                        val ok = runCatching {
                            val bmp = layer.toImageBitmap().asAndroidBitmap()
                            val file = withContext(Dispatchers.IO) { writePng(context, bmp, ipo.id) }
                            launchShare(context, file, ipo.name)
                        }.isSuccess
                        failed = !ok
                        busy = false
                        if (ok) onDismiss()
                    }
                },
            ) { Text("Share image") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = onShareText) { Text("Share text") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        },
    )
}

private fun writePng(context: Context, bmp: Bitmap, id: String): File {
    val dir = File(context.cacheDir, "shared").apply { mkdirs() }
    val safe = id.replace(Regex("[^A-Za-z0-9_-]"), "_").take(60)
    val file = File(dir, "ipo_$safe.png")
    file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    return file
}

private fun launchShare(context: Context, file: File, name: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "image/png"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "$name IPO")
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Share IPO card").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
