package com.picpocket.app.ui.screens.sync

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DevicesOther
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.picpocket.app.drive.SyncState

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(
    onNavigateBack: () -> Unit,
    onJoinSetupClick: () -> Unit = {},
    onShareSetupClick: () -> Unit = {},
    viewModel: SyncViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsState()
    val actionState by viewModel.actionState.collectAsState()
    var showFreeUpConfirm by remember { mutableStateOf(false) }
    var showDisconnectConfirm by remember { mutableStateOf(false) }
    var showSwitchWarning by remember { mutableStateOf(false) }
    var showSetupChoice by remember { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.verifyConnection()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val syncError = (state.syncState as? SyncState.Error)?.message
    LaunchedEffect(syncError) {
        syncError?.let { snackbarHostState.showSnackbar(it) }
    }
    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.clearMessage()
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        viewModel.handleFolderPickerResult(uri)
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text("Sync") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(16.dp),
        ) {
            when (state.connectionState) {
                is ConnectionState.Loading -> {
                    CircularProgressIndicator()
                }
                is ConnectionState.Disconnected -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Set up sync", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Join an existing setup, or start a new sync on this device. " +
                                    "These are alternative ways to configure the same sync folder.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(16.dp))
                            Button(
                                onClick = onJoinSetupClick,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.DevicesOther, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Join existing setup")
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Scan or paste the setup code from another device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(16.dp))
                            OutlinedButton(
                                onClick = { folderPickerLauncher.launch(null) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Icon(Icons.Default.Cloud, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Configure manually")
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Choose a folder on this device. Sync turns on and the first " +
                                    "sync starts immediately.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                is ConnectionState.Connected -> {
                    SyncSetupStatusCard(
                        state = state,
                        onShare = onShareSetupClick,
                        onChangeSetup = {
                            if (state.localDocumentCount > 0) showSwitchWarning = true
                            else showSetupChoice = true
                        },
                        onTogglePassphrase = viewModel::togglePassphraseVisibility,
                    )

                    Spacer(Modifier.height(16.dp))

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Cloud,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(24.dp),
                                )
                                Spacer(Modifier.width(12.dp))
                                Text("Sync", style = MaterialTheme.typography.titleMedium)
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("Sync enabled", modifier = Modifier.weight(1f))
                                Switch(
                                    checked = state.syncEnabled,
                                    onCheckedChange = { viewModel.toggleSync(it) },
                                    modifier = Modifier.semantics { contentDescription = "Toggle sync" },
                                )
                            }
                            if (!state.syncEnabled) {
                                Text(
                                    "Enable sync to start syncing",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            Row {
                                Button(
                                    onClick = { viewModel.syncNow() },
                                    enabled = state.syncEnabled && state.syncState !is SyncState.Syncing,
                                ) {
                                    if (state.syncState is SyncState.Syncing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(18.dp),
                                            strokeWidth = 2.dp,
                                        )
                                    } else {
                                        Icon(Icons.Default.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(Modifier.width(4.dp))
                                    Text("Sync Now")
                                }
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(
                                    onClick = {
                                        if (state.cloudOnlyCount > 0) showDisconnectConfirm = true
                                        else viewModel.disconnect()
                                    },
                                ) {
                                    Text("Disconnect")
                                }
                            }
                            if (state.syncState is SyncState.Error) {
                                Text(
                                    text = (state.syncState as SyncState.Error).message,
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.padding(top = 4.dp),
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Local storage", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Keep downloaded pages on this device",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            Text("Remove local copies after", style = MaterialTheme.typography.bodyMedium)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                            ) {
                                listOf(
                                    0 to "Off",
                                    7 to "7 days",
                                    30 to "30 days",
                                    90 to "90 days",
                                    365 to "1 year",
                                ).forEach { (days, label) ->
                                    FilterChip(
                                        selected = state.retentionDays == days,
                                        onClick = { viewModel.setRetentionDays(days) },
                                        label = { Text(label) },
                                        modifier = Modifier.padding(end = 8.dp),
                                    )
                                }
                            }
                            if (state.retentionDays == 0) {
                                Text(
                                    "Suggested: 30 days",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                            Spacer(Modifier.height(8.dp))
                            Text(
                                "${state.cloudOnlyCount} only on Drive · ${formatBytes(state.localBytes)} on this device",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedButton(
                                onClick = { showFreeUpConfirm = true },
                                enabled = state.syncEnabled && state.syncState !is SyncState.Syncing,
                            ) {
                                Text("Free up space now")
                            }
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            EncryptionSection(
                                encryptionEnabled = state.encryptionEnabled,
                                isSyncing = state.syncState is SyncState.Syncing,
                                onEnableEncryption = { viewModel.setEncryptionPassphrase(it) },
                                onDisableEncryption = { viewModel.disableEncryption() },
                                onChangePassphrase = { viewModel.setEncryptionPassphrase(it) },
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text("Sync Management", style = MaterialTheme.typography.titleMedium)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Manage deletions",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.height(8.dp))
                            if (state.trashCount > 0 || state.removedByOthersCount > 0) {
                                if (state.trashCount > 0) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { }
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.Default.Delete,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text("${state.trashCount} Trash", style = MaterialTheme.typography.bodyMedium)
                                    }
                                    HorizontalDivider()
                                }
                                if (state.removedByOthersCount > 0) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { }
                                            .padding(vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Icon(
                                            Icons.Default.CloudOff,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp),
                                        )
                                        Spacer(Modifier.width(12.dp))
                                        Text("${state.removedByOthersCount} Removed by Others", style = MaterialTheme.typography.bodyMedium)
                                    }
                                }
                            } else {
                                Text(
                                    "No pending actions",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                }
            }
        }
    }

    when (actionState) {
        is SyncActionState.Error -> {
            AlertDialog(
                onDismissRequest = { viewModel.dismissAction() },
                title = { Text("Sync") },
                text = { Text((actionState as SyncActionState.Error).message) },
                confirmButton = {
                    TextButton(onClick = {
                        viewModel.dismissAction()
                        folderPickerLauncher.launch(null)
                    }) {
                        Text("Try Again")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.dismissAction() }) {
                        Text("Cancel")
                    }
                },
            )
        }
        else -> {}
    }

    if (showFreeUpConfirm) {
        AlertDialog(
            onDismissRequest = { showFreeUpConfirm = false },
            title = { Text("Free up space?") },
            text = {
                Text(
                    "Downloaded pages are removed from this device. Documents download again " +
                        "when opened. Pinned and currently open documents are kept.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showFreeUpConfirm = false
                    viewModel.freeUpSpaceNow()
                }) { Text("Free up") }
            },
            dismissButton = {
                TextButton(onClick = { showFreeUpConfirm = false }) { Text("Cancel") }
            },
        )
    }

    if (showDisconnectConfirm) {
        AlertDialog(
            onDismissRequest = { showDisconnectConfirm = false },
            title = { Text("Disconnect sync?") },
            text = {
                Text(
                    "${state.cloudOnlyCount} document(s) are only on Drive and will be " +
                        "unavailable until you reconnect.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showDisconnectConfirm = false
                    viewModel.disconnect()
                }) { Text("Disconnect") }
            },
            dismissButton = {
                TextButton(onClick = { showDisconnectConfirm = false }) { Text("Cancel") }
            },
        )
    }

    if (showSwitchWarning) {
        AlertDialog(
            onDismissRequest = { showSwitchWarning = false },
            title = { Text("Change sync setup?") },
            text = {
                Text(
                    "This device has ${state.localDocumentCount} local document(s). They will " +
                        "be uploaded to the new sync folder. The current remote folder is left " +
                        "untouched.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showSwitchWarning = false
                    showSetupChoice = true
                }) { Text("Continue") }
            },
            dismissButton = {
                TextButton(onClick = { showSwitchWarning = false }) { Text("Cancel") }
            },
        )
    }

    if (showSetupChoice) {
        AlertDialog(
            onDismissRequest = { showSetupChoice = false },
            title = { Text("Change sync setup") },
            text = {
                Column {
                    Text("Choose how this device should connect.")
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = {
                            showSetupChoice = false
                            onJoinSetupClick()
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Join existing setup") }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            showSetupChoice = false
                            folderPickerLauncher.launch(null)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Configure manually") }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSetupChoice = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun SyncSetupStatusCard(
    state: SyncUiState,
    onShare: () -> Unit,
    onChangeSetup: () -> Unit,
    onTogglePassphrase: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Sync setup", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            StatusRow("Folder", state.folderName.ifBlank { "Not configured" })
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Passphrase",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    when {
                        state.passphrase.isNullOrBlank() -> "Not set"
                        state.passphraseVisible -> state.passphrase
                        else -> "••••••••"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (!state.passphrase.isNullOrBlank()) {
                    IconButton(onClick = onTogglePassphrase) {
                        Icon(
                            if (state.passphraseVisible) Icons.Default.VisibilityOff
                            else Icons.Default.Visibility,
                            contentDescription = if (state.passphraseVisible) "Hide passphrase" else "Show passphrase",
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
            StatusRow("Last synced", formatLastSync(state.lastSyncedAt))
            Spacer(Modifier.height(8.dp))
            Row {
                OutlinedButton(onClick = onShare) { Text("Share setup") }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = onChangeSetup) { Text("Change setup") }
            }
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
    }
}

private fun formatLastSync(timestamp: Long): String {
    if (timestamp <= 0L) return "Never"
    return java.text.DateFormat.getDateTimeInstance(
        java.text.DateFormat.MEDIUM,
        java.text.DateFormat.SHORT,
    ).format(java.util.Date(timestamp))
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return "%.1f KB".format(kb)
    val mb = kb / 1024.0
    if (mb < 1024) return "%.1f MB".format(mb)
    return "%.1f GB".format(mb / 1024.0)
}

@Composable
private fun EncryptionSection(
    encryptionEnabled: Boolean,
    isSyncing: Boolean,
    onEnableEncryption: (String) -> Unit,
    onDisableEncryption: () -> Unit,
    onChangePassphrase: (String) -> Unit,
) {
    var showPassphraseDialog by remember { mutableStateOf(false) }
    var showDisableConfirm by remember { mutableStateOf(false) }
    var passphraseInput by remember { mutableStateOf("") }
    var passphraseConfirm by remember { mutableStateOf("") }
    var showError by remember { mutableStateOf(false) }

    if (showPassphraseDialog) {
        AlertDialog(
            onDismissRequest = {
                showPassphraseDialog = false
                passphraseInput = ""
                passphraseConfirm = ""
                showError = false
            },
            title = { Text(if (encryptionEnabled) "Change Passphrase" else "Set Encryption Passphrase") },
            text = {
                Column {
                    if (encryptionEnabled) {
                        Text(
                            "Enter a new passphrase to encrypt Drive files.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    } else {
                        Text(
                            "Set a passphrase to encrypt all Drive files and filenames.\n\nYour device must have a lock screen configured.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = passphraseInput,
                        onValueChange = { passphraseInput = it; showError = false },
                        label = { Text("Passphrase") },
                        singleLine = true,
                        isError = showError,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = passphraseConfirm,
                        onValueChange = { passphraseConfirm = it; showError = false },
                        label = { Text("Confirm passphrase") },
                        singleLine = true,
                        isError = showError,
                    )
                    if (showError) {
                        Text(
                            "Passphrases do not match",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        if (passphraseInput == passphraseConfirm && passphraseInput.isNotBlank()) {
                            if (encryptionEnabled) {
                                onChangePassphrase(passphraseInput)
                            } else {
                                onEnableEncryption(passphraseInput)
                            }
                            showPassphraseDialog = false
                            passphraseInput = ""
                            passphraseConfirm = ""
                        } else {
                            showError = true
                        }
                    },
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPassphraseDialog = false
                    passphraseInput = ""
                    passphraseConfirm = ""
                    showError = false
                }) { Text("Cancel") }
            },
        )
    }

    if (showDisableConfirm) {
        AlertDialog(
            onDismissRequest = { showDisableConfirm = false },
            title = { Text("Disable Encryption?") },
            text = {
                Text("This will decrypt all previously synced Drive files. Continue?")
            },
            confirmButton = {
                TextButton(onClick = { onDisableEncryption(); showDisableConfirm = false }) {
                    Text("Disable")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDisableConfirm = false }) { Text("Cancel") }
            },
        )
    }

    HorizontalDivider()
    Spacer(Modifier.height(12.dp))
    Text("Encryption", style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(4.dp))
    Text(
        if (encryptionEnabled) "Drive files are encrypted at rest"
        else "Drive files are stored in cleartext",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
    if (encryptionEnabled) {
        Row {
            OutlinedButton(onClick = { showPassphraseDialog = true }, enabled = !isSyncing) {
                Text("Change Passphrase")
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { showDisableConfirm = true }, enabled = !isSyncing) {
                Text("Disable")
            }
        }
    } else {
        OutlinedButton(onClick = { showPassphraseDialog = true }, enabled = !isSyncing) {
            Text("Enable Encryption")
        }
    }
}


