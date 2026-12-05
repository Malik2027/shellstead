package com.shellstead.ui.connections

import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shellstead.data.AuthType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionEditScreen(
    connectionId: Long?,
    onNavigateBack: () -> Unit,
    viewModel: ConnectionViewModel = viewModel()
) {
    val editState by viewModel.editState.collectAsState()
    val allKeys by viewModel.allKeys.collectAsState()
    val dialogState by viewModel.dialogState.collectAsState()
    val focusManager = LocalFocusManager.current

    // Load connection if editing
    LaunchedEffect(connectionId) {
        if (connectionId != null) {
            viewModel.loadConnectionForEdit(connectionId)
        } else {
            viewModel.resetEditState()
        }
    }

    // Handle dialog states
    LaunchedEffect(dialogState) {
        when (dialogState) {
            is ConnectionDialogState.Saved -> onNavigateBack()
            else -> {}
        }
    }

    // Validation error dialog
    if (dialogState is ConnectionDialogState.ValidationError) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissDialog() },
            title = { Text("Validation Error") },
            text = { Text((dialogState as ConnectionDialogState.ValidationError).message) },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissDialog() }) {
                    Text("OK")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        if (connectionId != null) "Edit Connection" else "New Connection"
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                actions = {
                    TextButton(onClick = { viewModel.saveConnection() }) {
                        Text("Save")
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Connection Name
            OutlinedTextField(
                value = editState.name,
                onValueChange = { viewModel.updateEditField(ConnectionEditField.NAME, it) },
                label = { Text("Connection Name") },
                placeholder = { Text("e.g., Production Server") },
                leadingIcon = { Icon(Icons.Filled.Label, contentDescription = null) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                shape = RoundedCornerShape(12.dp)
            )

            // Host
            OutlinedTextField(
                value = editState.host,
                onValueChange = { viewModel.updateEditField(ConnectionEditField.HOST, it) },
                label = { Text("Hostname / IP") },
                placeholder = { Text("e.g., 192.168.1.100 or server.example.com") },
                leadingIcon = { Icon(Icons.Filled.Language, contentDescription = null) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Next
                ),
                keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                shape = RoundedCornerShape(12.dp)
            )

            // Port + Username row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = editState.port,
                    onValueChange = { viewModel.updateEditField(ConnectionEditField.PORT, it) },
                    label = { Text("Port") },
                    placeholder = { Text("22") },
                    leadingIcon = { Icon(Icons.Filled.Tag, contentDescription = null) },
                    modifier = Modifier.width(120.dp),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next
                    ),
                    keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                    shape = RoundedCornerShape(12.dp)
                )

                OutlinedTextField(
                    value = editState.username,
                    onValueChange = { viewModel.updateEditField(ConnectionEditField.USERNAME, it) },
                    label = { Text("Username") },
                    placeholder = { Text("root") },
                    leadingIcon = { Icon(Icons.Filled.Person, contentDescription = null) },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(onNext = { focusManager.moveFocus(FocusDirection.Down) }),
                    shape = RoundedCornerShape(12.dp)
                )
            }

            // Authentication type selector
            Text(
                "Authentication",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = editState.authType == AuthType.PASSWORD,
                    onClick = { viewModel.updateEditField(ConnectionEditField.AUTH_TYPE, AuthType.PASSWORD) },
                    label = { Text("Password") },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
                FilterChip(
                    selected = editState.authType == AuthType.KEY,
                    onClick = { viewModel.updateEditField(ConnectionEditField.AUTH_TYPE, AuthType.KEY) },
                    label = { Text("SSH Key") },
                    leadingIcon = {
                        Icon(
                            Icons.Filled.VpnKey,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }

            // Password field
            if (editState.authType == AuthType.PASSWORD) {
                var passwordVisible by remember { mutableStateOf(false) }
                OutlinedTextField(
                    value = editState.password,
                    onValueChange = { viewModel.updateEditField(ConnectionEditField.PASSWORD, it) },
                    label = { Text("Password") },
                    leadingIcon = { Icon(Icons.Filled.Lock, contentDescription = null) },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                if (passwordVisible) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                contentDescription = if (passwordVisible) "Hide password" else "Show password"
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None
                    else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    shape = RoundedCornerShape(12.dp)
                )
            }

            // Key selector
            if (editState.authType == AuthType.KEY) {
                if (allKeys.isEmpty()) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.surfaceVariant
                        ),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Filled.Info,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                "No SSH keys found. Add keys in Settings.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    // Key dropdown
                    var expanded by remember { mutableStateOf(false) }
                    val selectedKey = allKeys.find { it.id == editState.selectedKeyId }

                    ExposedDropdownMenuBox(
                        expanded = expanded,
                        onExpandedChange = { expanded = it }
                    ) {
                        OutlinedTextField(
                            value = selectedKey?.name ?: "Select a key...",
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("SSH Key") },
                            leadingIcon = { Icon(Icons.Filled.VpnKey, contentDescription = null) },
                            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .menuAnchor(),
                            shape = RoundedCornerShape(12.dp)
                        )

                        ExposedDropdownMenu(
                            expanded = expanded,
                            onDismissRequest = { expanded = false }
                        ) {
                            allKeys.forEach { key ->
                                DropdownMenuItem(
                                    text = {
                                        Column {
                                            Text(key.name)
                                            Text(
                                                text = key.keyType.name,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    },
                                    onClick = {
                                        viewModel.updateEditField(ConnectionEditField.KEY_ID, key.id)
                                        expanded = false
                                    }
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = editState.keyPassphrase,
                    onValueChange = { viewModel.updateEditField(ConnectionEditField.KEY_PASSPHRASE, it) },
                    label = { Text("Key Passphrase (optional)") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        imeAction = ImeAction.Done
                    ),
                    keyboardActions = KeyboardActions(onDone = { focusManager.clearFocus() }),
                    shape = RoundedCornerShape(12.dp)
                )
            }

            // Advanced settings
            Text(
                "Advanced",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp)
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = (editState.connectionTimeout / 1000).toString(),
                    onValueChange = {
                        val ms = (it.toIntOrNull() ?: 10) * 1000
                        viewModel.updateEditField(ConnectionEditField.TIMEOUT, ms)
                    },
                    label = { Text("Timeout (s)") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                OutlinedTextField(
                    value = editState.keepAliveInterval.toString(),
                    onValueChange = {
                        viewModel.updateEditField(ConnectionEditField.KEEPALIVE, it.toIntOrNull() ?: 30)
                    },
                    label = { Text("Keep Alive (s)") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Done
                    ),
                    shape = RoundedCornerShape(12.dp)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = editState.useCompression,
                    onClick = {
                        viewModel.updateEditField(ConnectionEditField.COMPRESSION, !editState.useCompression)
                    },
                    label = { Text("Compression") },
                    leadingIcon = {
                        Icon(
                            if (editState.useCompression) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Delete button (only for existing connections)
            if (connectionId != null) {
                OutlinedButton(
                    onClick = { viewModel.deleteConnection(connectionId); onNavigateBack() },
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.outlinedButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Icon(Icons.Filled.Delete, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Delete Connection")
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}
