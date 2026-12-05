package com.shellstead.ui.settings

import android.app.Activity
import com.shellstead.ui.common.centeredMaxWidth
import android.app.KeyguardManager
import android.provider.OpenableColumns
import android.view.WindowManager
import com.shellstead.security.SecurityPrefs
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.ui.text.input.PasswordVisualTransformation
import com.shellstead.ssh.SshKeyImporter
import androidx.compose.ui.unit.dp
import com.shellstead.CrashLogger
import com.shellstead.data.KeyEntity
import com.shellstead.backup.BackupPassphrase
import com.shellstead.data.KeyType
import com.shellstead.data.SnippetEntity
import com.shellstead.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settingsViewModel: SettingsViewModel = androidx.lifecycle.viewmodel.compose.viewModel()
) {
    val keys by settingsViewModel.keys.collectAsState()
    val knownHosts by settingsViewModel.knownHosts.collectAsState()
    val operationResult by settingsViewModel.operationResult.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(operationResult) {
        operationResult?.let {
            snackbarHostState.showSnackbar(it)
            settingsViewModel.clearOperationResult()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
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
                .padding(padding)
                .centeredMaxWidth(),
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
                val context = LocalContext.current
                var pickedText by remember { mutableStateOf<String?>(null) }
                var keyName by remember { mutableStateOf("") }
                var needsPassphrase by remember { mutableStateOf(false) }
                var passphrase by remember { mutableStateOf("") }
                var importError by remember { mutableStateOf<String?>(null) }
                var importing by remember { mutableStateOf(false) }

                fun reset() {
                    pickedText = null
                    keyName = ""
                    passphrase = ""
                    needsPassphrase = false
                    importError = null
                    importing = false
                }

                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    val resolver = context.contentResolver
                    val text = runCatching {
                        resolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                            val buffer = CharArray(SshKeyImporter.MAX_CHARS + 1)
                            val read = reader.read(buffer)
                            String(buffer, 0, maxOf(read, 0))
                        }
                    }.getOrNull()
                    val displayName = runCatching {
                        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                            if (c.moveToFirst()) c.getString(0) else null
                        }
                    }.getOrNull()

                    reset()
                    keyName = displayName?.substringBeforeLast('.') ?: ""
                    if (text == null) {
                        importError = "Could not read that file."
                        pickedText = ""
                    } else {
                        pickedText = text
                        SshKeyImporter.requiresPassphrase(text)
                            .onSuccess { needsPassphrase = it }
                            .onFailure { importError = it.message }
                    }
                }

                OutlinedButton(
                    onClick = { picker.launch(arrayOf("*/*")) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Icon(Icons.Filled.FileUpload, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Import SSH Key")
                }

                pickedText?.let { text ->
                    val canImport = importError == null || needsPassphrase
                    AlertDialog(
                        onDismissRequest = { reset() },
                        title = { Text("Import SSH Key") },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                OutlinedTextField(
                                    value = keyName,
                                    onValueChange = { keyName = it },
                                    label = { Text("Key name") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                if (needsPassphrase) {
                                    OutlinedTextField(
                                        value = passphrase,
                                        onValueChange = { passphrase = it; importError = null },
                                        label = { Text("Key passphrase") },
                                        singleLine = true,
                                        visualTransformation = PasswordVisualTransformation(),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Text(
                                        "The key stays passphrase-protected. You will be asked for the passphrase when you connect.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = OnDarkMuted
                                    )
                                }
                                importError?.let {
                                    Text(it, style = MaterialTheme.typography.bodySmall, color = ErrorRed)
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                enabled = canImport && !importing && text.isNotEmpty(),
                                onClick = {
                                    importing = true
                                    importError = null
                                    settingsViewModel.importKey(keyName, text, passphrase.ifEmpty { null }) { error ->
                                        importing = false
                                        if (error == null) reset() else importError = error
                                    }
                                }
                            ) { Text("Import") }
                        },
                        dismissButton = { TextButton(onClick = { reset() }) { Text("Cancel") } }
                    )
                }
            }

            // Security
            item {
                val context = LocalContext.current
                val securityPrefs = remember { SecurityPrefs(context) }
                var lockEnabled by remember { mutableStateOf(securityPrefs.lockEnabled) }
                var blockScreenshots by remember { mutableStateOf(securityPrefs.blockScreenshots) }
                val deviceSecure = remember {
                    context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true
                }

                Text(
                    "Security",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp)
                )
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Require unlock", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    if (deviceSecure) "Ask for your screen lock when opening the app or returning after 30 seconds"
                                    else "Set a screen lock (PIN, pattern or fingerprint) in Android settings first",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = OnDarkMuted
                                )
                            }
                            Switch(
                                checked = lockEnabled && deviceSecure,
                                enabled = deviceSecure,
                                onCheckedChange = {
                                    lockEnabled = it
                                    securityPrefs.lockEnabled = it
                                }
                            )
                        }
                        HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Block screenshots", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Hide terminal content from screenshots, screen recording and the recent apps view",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = OnDarkMuted
                                )
                            }
                            Switch(
                                checked = blockScreenshots,
                                onCheckedChange = {
                                    blockScreenshots = it
                                    securityPrefs.blockScreenshots = it
                                    (context as? Activity)?.window?.let { w ->
                                        if (it) w.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
                                        else w.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                                    }
                                }
                            )
                        }
                    }
                }
            }

            // Trusted hosts
            item {
                var pendingForget by remember { mutableStateOf<String?>(null) }

                Text(
                    "Trusted Hosts",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp)
                )
                Card(
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        if (knownHosts.isEmpty()) {
                            Text(
                                "No trusted hosts yet. A server is added here when you approve its fingerprint on first connection.",
                                style = MaterialTheme.typography.bodySmall,
                                color = OnDarkMuted
                            )
                        }
                        knownHosts.forEachIndexed { index, host ->
                            if (index > 0) HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(host.hostId, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        host.keyType,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = OnDarkMuted
                                    )
                                    Text(
                                        host.fingerprint,
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = OnDarkMuted
                                    )
                                }
                                IconButton(onClick = { pendingForget = host.hostId }) {
                                    Icon(
                                        Icons.Filled.Delete,
                                        contentDescription = "Forget ${host.hostId}",
                                        tint = MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                        }
                    }
                }

                pendingForget?.let { hostId ->
                    AlertDialog(
                        onDismissRequest = { pendingForget = null },
                        title = { Text("Forget $hostId?") },
                        text = {
                            Text("You will be asked to verify this server's fingerprint again the next time you connect. Only do this if you know the server's key changed.")
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                settingsViewModel.forgetHost(hostId)
                                pendingForget = null
                            }) { Text("Forget", color = MaterialTheme.colorScheme.error) }
                        },
                        dismissButton = { TextButton(onClick = { pendingForget = null }) { Text("Cancel") } }
                    )
                }
            }

            // Snippets
            item {
                SnippetsSection(settingsViewModel)
            }

            // Terminal appearance
            item {
                TerminalThemeSection()
            }

            // Backup
            item {
                BackupSection(settingsViewModel)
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

private sealed class BackupDialog {
    data object ExportPassphrase : BackupDialog()
    data class ImportPassphrase(val uri: android.net.Uri) : BackupDialog()
}

@Composable
private fun BackupSection(settingsViewModel: SettingsViewModel) {
    var dialog by remember { mutableStateOf<BackupDialog?>(null) }
    var pendingExportPassphrase by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val createLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val passphrase = pendingExportPassphrase
        pendingExportPassphrase = null
        if (uri != null && passphrase != null) {
            busy = true
            settingsViewModel.exportBackup(uri, passphrase) { problem ->
                busy = false
                error = problem
            }
        }
    }
    val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            error = null
            dialog = BackupDialog.ImportPassphrase(uri)
        }
    }

    Text(
        "Backup",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp)
    )
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Save your connections, SSH keys, port forwards and trusted hosts to one file protected by a passphrase. " +
                    "Passwords are never stored, so you'll enter them again after restoring.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !busy,
                    onClick = { error = null; dialog = BackupDialog.ExportPassphrase },
                    modifier = Modifier.weight(1f)
                ) { Text("Export") }
                OutlinedButton(
                    enabled = !busy,
                    onClick = { openLauncher.launch(arrayOf("*/*")) },
                    modifier = Modifier.weight(1f)
                ) { Text("Import") }
            }
            if (busy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            error?.let {
                if (dialog == null) Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    when (val d = dialog) {
        BackupDialog.ExportPassphrase -> {
            var pass by remember { mutableStateOf("") }
            var confirm by remember { mutableStateOf("") }
            val problem = BackupPassphrase.problem(pass) ?: if (pass != confirm && confirm.isNotEmpty()) "The passphrases don't match." else null
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Encrypt backup") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "The backup contains your private keys. Anyone with the file and this passphrase can use them. " +
                                "If you forget the passphrase, the backup cannot be recovered.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = pass, onValueChange = { pass = it }, singleLine = true,
                            label = { Text("Passphrase") },
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = confirm, onValueChange = { confirm = it }, singleLine = true,
                            label = { Text("Repeat passphrase") },
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if ((pass.isNotEmpty() || confirm.isNotEmpty()) && problem != null) {
                            Text(problem, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = BackupPassphrase.problem(pass) == null && pass == confirm,
                        onClick = {
                            pendingExportPassphrase = pass
                            dialog = null
                            val stamp = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US).format(java.util.Date())
                            createLauncher.launch("shellstead-backup-$stamp.shbak")
                        }
                    ) { Text("Choose location") }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancel") } }
            )
        }
        is BackupDialog.ImportPassphrase -> {
            var pass by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { if (!busy) dialog = null },
                title = { Text("Restore backup") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Enter the passphrase you used when exporting. Existing connections, keys and trusted hosts are kept; " +
                                "only missing ones are added.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        OutlinedTextField(
                            value = pass, onValueChange = { pass = it; error = null }, singleLine = true,
                            label = { Text("Passphrase") },
                            visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = pass.isNotEmpty() && !busy,
                        onClick = {
                            busy = true
                            settingsViewModel.importBackup(d.uri, pass) { problem ->
                                busy = false
                                error = problem
                                if (problem == null) dialog = null
                            }
                        }
                    ) { Text("Restore") }
                },
                dismissButton = { TextButton(enabled = !busy, onClick = { dialog = null }) { Text("Cancel") } }
            )
        }
        null -> Unit
    }
}

@Composable
private fun TerminalThemeSection() {
    val context = LocalContext.current
    var selected by remember { mutableStateOf(com.shellstead.ui.terminal.TerminalPrefs.loadTheme(context).id) }

    Text(
        "Terminal theme",
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp, start = 4.dp)
    )
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            com.shellstead.terminal.TerminalThemes.all.forEach { theme ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            selected = theme.id
                            com.shellstead.ui.terminal.TerminalPrefs.saveTheme(context, theme)
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selected == theme.id, onClick = null)
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(theme.name, style = MaterialTheme.typography.bodyMedium)
                        Row(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .background(androidx.compose.ui.graphics.Color(theme.background), RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                "user@host:~$",
                                color = androidx.compose.ui.graphics.Color(theme.foreground),
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelSmall
                            )
                            (1..6).forEach { i ->
                                Box(
                                    Modifier
                                        .size(10.dp)
                                        .background(androidx.compose.ui.graphics.Color(theme.ansi[i]), RoundedCornerShape(2.dp))
                                )
                            }
                        }
                    }
                }
            }
            Text(
                "Applies the next time you open a terminal.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun SnippetsSection(settingsViewModel: SettingsViewModel) {
    val snippets by settingsViewModel.snippets.collectAsState()
    var editing by remember { mutableStateOf<SnippetEntity?>(null) }
    var creating by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<SnippetEntity?>(null) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 16.dp, bottom = 4.dp, start = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "Snippets",
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = { creating = true }) { Text("Add") }
    }
    Card(
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (snippets.isEmpty()) {
                Text(
                    "Save commands you use often and send them from the terminal with one tap. " +
                        "Use {{name}} for parts you fill in each time.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            snippets.forEach { snippet ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { editing = snippet }
                            .padding(vertical = 6.dp)
                    ) {
                        Text(snippet.name, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            snippet.command.lineSequence().first() + if (snippet.command.contains('\n')) " \u2026" else "",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    if (snippet.runImmediately) {
                        Text("runs", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                    IconButton(onClick = { pendingDelete = snippet }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Delete ${snippet.name}")
                    }
                }
            }
        }
    }

    if (creating || editing != null) {
        val target = editing
        var name by remember(target) { mutableStateOf(target?.name.orEmpty()) }
        var command by remember(target) { mutableStateOf(target?.command.orEmpty()) }
        var run by remember(target) { mutableStateOf(target?.runImmediately ?: false) }
        var error by remember(target) { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { creating = false; editing = null },
            title = { Text(if (target == null) "New snippet" else "Edit snippet") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name, onValueChange = { name = it; error = null }, singleLine = true,
                        label = { Text("Name") }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = command, onValueChange = { command = it; error = null },
                        label = { Text("Command") },
                        textStyle = LocalTextStyle.current.copy(fontFamily = FontFamily.Monospace),
                        minLines = 2, maxLines = 6, modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Use {{name}} for values you'll be asked for when sending, for example: ssh {{host}}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Press Enter after inserting", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Off is safer: you review the command before it runs.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = run, onCheckedChange = { run = it })
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val problem = settingsViewModel.saveSnippet(target, name, command, run)
                    if (problem == null) { creating = false; editing = null } else error = problem
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { creating = false; editing = null }) { Text("Cancel") } }
        )
    }

    pendingDelete?.let { snippet ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Delete \"${snippet.name}\"?") },
            confirmButton = {
                TextButton(onClick = { settingsViewModel.deleteSnippet(snippet.id); pendingDelete = null }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }
}
