package com.shellstead.ui.sftp

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shellstead.sftp.SftpFileEntry
import com.shellstead.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SftpScreen(
    connectionId: Long,
    onNavigateBack: () -> Unit,
    viewModel: SftpViewModel = viewModel()
) {
    val files by viewModel.files.collectAsState()
    val currentPath by viewModel.currentPath.collectAsState()
    val isConnected by viewModel.isConnected.collectAsState()
    val isLoading by viewModel.isLoading.collectAsState()
    val error by viewModel.error.collectAsState()
    val transferProgress by viewModel.transferProgress.collectAsState()
    val pendingDownload by viewModel.pendingDownload.collectAsState()

    // System "Open file" picker for uploads
    val uploadPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.uploadFromUri(uri)
        }
    }

    // System "Save file" picker for downloads (SAF). Armed whenever pendingDownload is set.
    val downloadSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            viewModel.downloadTo(uri)
        } else {
            viewModel.cancelDownloadRequest()
        }
    }

    LaunchedEffect(pendingDownload) {
        pendingDownload?.let { request ->
            downloadSaver.launch(request.suggestedName)
        }
    }

    LaunchedEffect(connectionId) {
        if (!isConnected) {
            viewModel.connect(connectionId)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("SFTP Browser", style = MaterialTheme.typography.titleMedium)
                        Text(
                            currentPath,
                            style = MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.disconnect()
                        onNavigateBack()
                    }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    // Upload file from device
                    IconButton(onClick = {
                        uploadPicker.launch(arrayOf("*/*"))
                    }) {
                        Icon(Icons.Filled.UploadFile, contentDescription = "Upload file")
                    }
                    // Refresh
                    IconButton(onClick = { viewModel.loadDirectory() }) {
                        Icon(Icons.Filled.Refresh, contentDescription = "Refresh")
                    }
                    // New folder
                    var showNewFolderDialog by remember { mutableStateOf(false) }
                    IconButton(onClick = { showNewFolderDialog = true }) {
                        Icon(Icons.Filled.CreateNewFolder, contentDescription = "New folder")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Transfer progress bar
            if (transferProgress != null) {
                val progress = transferProgress!!
                val percent = if (progress.totalBytes > 0) {
                    ((progress.bytesTransferred * 100) / progress.totalBytes).coerceAtMost(100)
                } else null
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (progress.isUpload) "Uploading..." else "Downloading...",
                                style = MaterialTheme.typography.labelMedium
                            )
                            if (percent != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    "$percent%",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = PrimaryDark
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                progress.fileName,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            // Cancel transfer
                            IconButton(
                                onClick = { viewModel.cancelTransfer() },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    Icons.Filled.Close,
                                    contentDescription = "Cancel transfer",
                                    modifier = Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = if (progress.totalBytes > 0) {
                                (progress.bytesTransferred.toFloat() / progress.totalBytes.toFloat())
                                    .coerceIn(0f, 1f)
                            } else 0f,
                            modifier = Modifier.fillMaxWidth(),
                            color = PrimaryDark
                        )
                    }
                }
            }

            // Error banner
            if (error != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = ErrorRed.copy(alpha = 0.1f)
                    )
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = ErrorRed,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            error ?: "",
                            style = MaterialTheme.typography.bodySmall,
                            color = ErrorRed,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = { viewModel.clearError() }) {
                            Icon(
                                Icons.Filled.Close,
                                contentDescription = "Dismiss",
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }

            if (isLoading && files.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(color = PrimaryDark)
                }
            } else if (!isConnected) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(
                            Icons.Filled.CloudOff,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = OnDarkMuted
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "SFTP not connected",
                            style = MaterialTheme.typography.bodyLarge,
                            color = OnDarkMuted
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Button(onClick = { viewModel.connect(connectionId) }) {
                            Text("Connect")
                        }
                    }
                }
            } else {
                // Breadcrumb navigation
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = { viewModel.navigateUp() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            Icons.Filled.ArrowUpward,
                            contentDescription = "Up",
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    // Path segments
                    val segments = currentPath.split("/").filter { it.isNotEmpty() }
                    var accumulated = ""
                    Text(
                        "/",
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = PrimaryDark,
                        modifier = Modifier.clickable { viewModel.navigateTo("/") }
                    )
                    segments.forEach { segment ->
                        accumulated += "/$segment"
                        Text(
                            "/",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = OnDarkMuted
                        )
                        Text(
                            segment,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = PrimaryDark,
                            modifier = Modifier.clickable { viewModel.navigateTo(accumulated) }
                        )
                    }
                }

                Divider(thickness = 0.5.dp, color = MaterialTheme.colorScheme.outline)

                // File listing
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp)
                ) {
                    items(
                        items = files,
                        key = { it.filename + it.isDirectory }
                    ) { entry ->
                        FileEntryRow(
                            entry = entry,
                            onClick = {
                                if (entry.isDirectory && !entry.isParent && !entry.isCurrent) {
                                    val targetPath = if (currentPath.endsWith("/")) {
                                        "${currentPath}${entry.filename}"
                                    } else {
                                        "${currentPath}/${entry.filename}"
                                    }
                                    viewModel.navigateTo(targetPath)
                                }
                            },
                            onDownload = {
                                if (!entry.isDirectory) {
                                    viewModel.requestDownload(entry)
                                }
                            },
                            onDelete = {
                                viewModel.deleteEntry(entry)
                            }
                        )
                    }
                }
            }
        }
    }

    // New folder dialog
    var showNewFolderDialog by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    if (showNewFolderDialog) {
        AlertDialog(
            onDismissRequest = { showNewFolderDialog = false; newFolderName = "" },
            title = { Text("Create Directory") },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    label = { Text("Directory name") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (newFolderName.isNotBlank()) {
                        viewModel.createDirectory(newFolderName.trim())
                        showNewFolderDialog = false
                        newFolderName = ""
                    }
                }) {
                    Text("Create")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewFolderDialog = false; newFolderName = "" }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun FileEntryRow(
    entry: SftpFileEntry,
    onClick: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // File icon
        Icon(
            imageVector = when {
                entry.isParent -> Icons.Filled.FolderOpen
                entry.isDirectory -> Icons.Filled.Folder
                entry.filename.endsWith(".zip") || entry.filename.endsWith(".tar") ||
                    entry.filename.endsWith(".gz") -> Icons.Filled.Archive
                entry.filename.endsWith(".sh") || entry.filename.endsWith(".py") ||
                    entry.filename.endsWith(".js") -> Icons.Filled.Code
                entry.filename.endsWith(".txt") || entry.filename.endsWith(".md") ||
                    entry.filename.endsWith(".log") -> Icons.Filled.Description
                entry.filename.endsWith(".jpg") || entry.filename.endsWith(".png") ||
                    entry.filename.endsWith(".gif") -> Icons.Filled.Image
                entry.isSymlink -> Icons.Filled.Link
                else -> Icons.Filled.InsertDriveFile
            },
            contentDescription = null,
            modifier = Modifier.size(24.dp),
            tint = when {
                entry.isDirectory -> SecondaryDark
                entry.isSymlink -> TertiaryDark
                else -> OnDarkMuted
            }
        )

        Spacer(modifier = Modifier.width(12.dp))

        // File name and size
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.filename,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (entry.isDirectory) SecondaryDark else OnDark
            )
            if (!entry.isDirectory) {
                Text(
                    text = entry.formattedSize,
                    style = MaterialTheme.typography.bodySmall,
                    color = OnDarkMuted
                )
            }
        }

        // Permissions
        Text(
            text = entry.permissionString,
            style = MaterialTheme.typography.bodySmall.copy(
                fontFamily = FontFamily.Monospace
            ),
            color = OnDarkMuted,
            modifier = Modifier.padding(end = 8.dp)
        )

        // Download button (files only)
        if (!entry.isDirectory && !entry.isSymlink && !entry.isParent && !entry.isCurrent) {
            IconButton(
                onClick = onDownload,
                modifier = Modifier.size(32.dp)
            ) {
                Icon(
                    Icons.Filled.Download,
                    contentDescription = "Download",
                    modifier = Modifier.size(18.dp),
                    tint = OnDarkMuted
                )
            }
        }
    }
}
