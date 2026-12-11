package com.boomai.ipoedge.ui.pans

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.boomai.ipoedge.data.pan.PanEntry
import com.boomai.ipoedge.data.pan.VaultStatus
import com.boomai.ipoedge.ui.LocalAppContainer
import com.boomai.ipoedge.ui.components.EmptyView
import com.boomai.ipoedge.ui.components.LoadingView
import com.boomai.ipoedge.ui.theme.extra
import com.boomai.ipoedge.ui.vmFactory
import com.boomai.ipoedge.util.Pan
import com.boomai.ipoedge.util.PanFormErrors

private sealed interface PanDialog {
    data object Add : PanDialog
    data class Edit(val entry: PanEntry) : PanDialog
    data class ConfirmDelete(val entry: PanEntry) : PanDialog
}

@Composable
fun PansScreen() {
    val container = LocalAppContainer.current
    val vm: PansViewModel = viewModel(factory = vmFactory { PansViewModel(container.panVault) })
    val state by vm.state.collectAsStateWithLifecycle()
    var dialog by remember { mutableStateOf<PanDialog?>(null) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            if (state.status == VaultStatus.READY) {
                ExtendedFloatingActionButton(
                    onClick = { dialog = PanDialog.Add },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("Add PAN") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    elevation = FloatingActionButtonDefaults.elevation(0.dp, 0.dp, 0.dp, 0.dp),
                )
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp)) {
                Text("My PANs", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Stored encrypted on this phone only. Never sent to our servers, never logged.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            when {
                state.status == VaultStatus.LOADING -> LoadingView()
                state.status == VaultStatus.UNAVAILABLE -> EmptyView(
                    "Secure storage unavailable",
                    "This device couldn't open its encrypted keystore, so PANs can't be saved.",
                )
                state.pans.isEmpty() -> EmptyView(
                    "No PANs yet",
                    "Add the PANs you apply with, then check allotment for all of them in one tap.",
                    actionLabel = "Add PAN",
                    onAction = { dialog = PanDialog.Add },
                )
                else -> LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.pans, key = { it.id }) { entry ->
                        Surface(
                            shape = MaterialTheme.shapes.large,
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.nickname, style = MaterialTheme.typography.titleSmall)
                                    Text(Pan.mask(entry.pan), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton(onClick = { dialog = PanDialog.Edit(entry) }) { Icon(Icons.Filled.Edit, contentDescription = "Edit ${entry.nickname}") }
                                IconButton(onClick = { dialog = PanDialog.ConfirmDelete(entry) }) { Icon(Icons.Filled.Delete, contentDescription = "Delete ${entry.nickname}") }
                            }
                        }
                    }
                }
            }
        }
    }

    when (val d = dialog) {
        null -> Unit
        PanDialog.Add -> PanFormDialog(
            title = "Add PAN",
            initialNickname = "",
            initialPan = "",
            onSave = { nick, pan -> vm.save(null, nick, pan) },
            onDismiss = { dialog = null },
        )
        is PanDialog.Edit -> PanFormDialog(
            title = "Edit PAN",
            initialNickname = d.entry.nickname,
            initialPan = d.entry.pan,
            onSave = { nick, pan -> vm.save(d.entry.id, nick, pan) },
            onDismiss = { dialog = null },
        )
        is PanDialog.ConfirmDelete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("Delete ${d.entry.nickname}?") },
            text = { Text("${Pan.mask(d.entry.pan)} will be removed from this phone.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(d.entry.id)
                    dialog = null
                }) { Text("Delete", color = MaterialTheme.extra.loss) }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun PanFormDialog(
    title: String,
    initialNickname: String,
    initialPan: String,
    onSave: (nickname: String, pan: String) -> PanFormErrors?,
    onDismiss: () -> Unit,
) {
    var nickname by remember { mutableStateOf(initialNickname) }
    var pan by remember { mutableStateOf(initialPan) }
    var errors by remember { mutableStateOf(PanFormErrors()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = nickname,
                    onValueChange = { nickname = it.take(30); errors = errors.copy(nickname = null) },
                    label = { Text("Nickname") },
                    placeholder = { Text("e.g. Self, Mom") },
                    singleLine = true,
                    isError = errors.nickname != null,
                    supportingText = if (errors.nickname != null) {
                        { Text(errors.nickname.orEmpty()) }
                    } else null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = pan,
                    onValueChange = { raw ->
                        pan = raw.uppercase().filter { it.isLetterOrDigit() }.take(Pan.LENGTH)
                        errors = errors.copy(pan = null)
                    },
                    label = { Text("PAN") },
                    placeholder = { Text("ABCDE1234F") },
                    singleLine = true,
                    isError = errors.pan != null,
                    supportingText = if (errors.pan != null) {
                        { Text(errors.pan.orEmpty()) }
                    } else null,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, keyboardType = KeyboardType.Ascii),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val result = onSave(nickname, pan)
                if (result == null) onDismiss() else errors = result
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
