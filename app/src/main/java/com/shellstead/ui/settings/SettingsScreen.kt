package com.shellstead.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.shellstead.CrashLogger
import com.shellstead.data.KeyEntity
import com.shellstead.data.KeyType
import com.shellstead.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
) {
    val keys by settingsViewModel.keys.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // SSH Keys section
            item {
                Text(
                    "SSH Keys",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                )
            }

            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Outlined.VpnKey,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                "Manage SSH Keys",
                                style = MaterialTheme.typography.titleMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "${keys.size} key${if (keys.size != 1) "s" else ""}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        if (keys.isEmpty()) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Icon(
                                        Icons.Outlined.Keyboard,
                                        contentDescription = null,
                                        modifier = Modifier.size(32.dp),
                                        tint = OnDarkMuted.copy(alpha = 0.5f)
                                    )
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Text(
                                        "No SSH keys saved",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = OnDarkMuted
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        "Generate or import keys for key-based authentication",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = OnDarkMuted.copy(alpha = 0.7f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Key list
            items(
                items = keys,
                key = { it.id }
            ) { key ->
                KeyCard(
                    key = key,
                    onDelete = { settingsViewModel.deleteKey(key.id) }
                )
            }

            // Generate new key
            item {
                var showGenerateDialog by remember { mutableStateOf(false) }
                var selectedType by remember { mutableStateOf(KeyType.ED25519) }

                OutlinedButton(
                    onClick = { showGenerateDialog = true },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Generate New SSH Key")
                }

                if (showGenerateDialog) {
                    AlertDialog(
                        onDismissRequest = { showGenerateDialog = false },
                        title = { Text("Generate SSH Key") },
                        text = {
                            Column {
                                Text(
                                    "Select key type:",
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                KeyType.entries.forEach { type ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        RadioButton(
                                            selected = selectedType == type,
                                            onClick = { selectedType = type }
                                        )
                                        Spacer(modifier = Modifier.width(8.dp))
                                        Column {
                                            Text(
                                                type.name.replace("_", " "),
                                                style = MaterialTheme.typography.bodyMedium
                                            )
                                            Text(
                                                securityLevel(type),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = OnDarkMuted
                                            )
                                        }
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                settingsViewModel.generateKey(selectedType)
                                showGenerateDialog = false
                            }) {
                                Text("Generate")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showGenerateDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }
            }

            // Import key
            item {
                OutlinedButton(
                    onClick = { /* Would open file picker */ },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Filled.FileUpload, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import SSH Key")
                }
            }

            // Diagnostics - surface captured crash logs
            item {
                val context = LocalContext.current
                var crashLog by remember { mutableStateOf(CrashLogger.latestCrashSummary(context)) }
                var showCrashDialog by remember { mutableStateOf(false) }

                if (crashLog != null) {
                    Card(
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.3f)
                        )
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.BugReport,
                                contentDescription = null,
                                tint = ErrorRed
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "A crash was recorded",
                                    style = MaterialTheme.typography.titleSmall
                                )
                                Text(
                                    "Tap View to inspect the details",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = OnDarkMuted
                                )
                            }
                            TextButton(onClick = { showCrashDialog = true }) {
                                Text("View")
                            }
                            TextButton(onClick = {
                                CrashLogger.clearLogs(context)
                                crashLog = null
                            }) {
                                Text("Clear")
                            }
                        }
                    }

                    if (showCrashDialog) {
                        AlertDialog(
                            onDismissRequest = { showCrashDialog = false },
                            title = { Text("Crash details") },
                            text = {
                                Text(
                                    crashLog ?: "",
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontFamily = FontFamily.Monospace
                                    ),
                                    modifier = Modifier
                                        .verticalScroll(rememberScrollState())
                                )
                            },
                            confirmButton = {
                                TextButton(onClick = {
                                    val sendIntent = android.content.Intent(
                                        android.content.Intent.ACTION_SEND
                                    ).apply {
                                        type = "text/plain"
                                        putExtra(android.content.Intent.EXTRA_TEXT, crashLog)
                                    }
                                    context.startActivity(
                                        android.content.Intent.createChooser(sendIntent, "Share crash log")
                                    )
                                }) { Text("Share") }
                            },
                            dismissButton = {
                                TextButton(onClick = { showCrashDialog = false }) {
                                    Text("Close")
                                }
                            }
                        )
                    }
                }
            }

            // About section
            item {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    "About",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                )
            }

            item {
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Terminal,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    "Shellstead",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    "Version 1.0.0",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            "A modern SSH client for Android with terminal emulation and SFTP file browser.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            "Using mwiede/jsch for SSH",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = OnDarkMuted.copy(alpha = 0.7f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyCard(
    key: KeyEntity,
    onDelete: () -> Unit
) {
    var showDeleteConfirm by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Filled.VpnKey,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(32.dp)
            )
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    key.name,
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    "${key.keyType.name.replace("_", " ")}  •  ${key.fingerprint.take(16)}...",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(onClick = { showDeleteConfirm = true }) {
                Icon(
                    Icons.Filled.Delete,
                    contentDescription = "Delete key",
                    tint = ErrorRed,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete Key") },
            text = { Text("Are you sure you want to delete \"${key.name}\"? This action cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete()
                    showDeleteConfirm = false
                }) {
                    Text("Delete", color = ErrorRed)
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}

private fun securityLevel(type: KeyType): String = when (type) {
    KeyType.ED25519 -> "Modern, fast, high security (recommended)"
    KeyType.RSA_2048 -> "Widely compatible, good security"
    KeyType.RSA_4096 -> "Maximum RSA security, slower"
    KeyType.ECDSA_256 -> "NIST P-256, compact"
    KeyType.ECDSA_384 -> "NIST P-384, stronger"
    KeyType.ECDSA_521 -> "NIST P-521, strongest ECDSA"
}
