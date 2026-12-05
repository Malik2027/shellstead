package com.shellstead.ui.connections

import androidx.compose.animation.*
import com.shellstead.ui.common.centeredMaxWidth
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
import com.shellstead.ssh.AgentForwardingRules
import com.shellstead.data.AuthType
import com.shellstead.ssh.ForwardRule
import com.shellstead.ssh.ForwardRules
import com.shellstead.ssh.ForwardType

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
    val jumpCandidates by viewModel.jumpCandidates.collectAsState()
    val groupNames by viewModel.groupNames.collectAsState()
    var showAddForward by remember { mutableStateOf(false) }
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
                .centeredMaxWidth()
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
                if (editState.authType == AuthType.KEY) {
                    FilterChip(
                        selected = editState.useAgentForwarding,
                        onClick = {
                            viewModel.updateEditField(ConnectionEditField.AGENT_FORWARDING, !editState.useAgentForwarding)
                        },
                        label = { Text("Forward agent") },
                        leadingIcon = {
                            Icon(
                                if (editState.useAgentForwarding) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }
            }
            if (editState.authType == AuthType.KEY && editState.useAgentForwarding) {
                Text(
                    AgentForwardingRules.WARNING,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            OrganizeSection(
                group = editState.group,
                tags = editState.tags,
                groupSuggestions = groupNames,
                onGroup = { viewModel.updateEditField(ConnectionEditField.GROUP, it) },
                onTags = { viewModel.updateEditField(ConnectionEditField.TAGS, it) }
            )

            JumpHostPicker(
                candidates = jumpCandidates,
                selectedId = editState.jumpHostId,
                onSelect = { viewModel.updateEditField(ConnectionEditField.JUMP_HOST, it) }
            )

            PortForwardsSection(
                forwards = editState.forwards,
                onAdd = { showAddForward = true },
                onRemove = viewModel::removeForward
            )

            if (showAddForward) {
                AddForwardDialog(
                    onDismiss = { showAddForward = false },
                    onAdd = { rule ->
                        val problem = viewModel.addForward(rule)
                        if (problem == null) showAddForward = false
                        problem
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JumpHostPicker(
    candidates: List<com.shellstead.data.ConnectionEntity>,
    selectedId: Long?,
    onSelect: (Long?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = candidates.firstOrNull { it.id == selectedId }
    val label = when {
        selectedId == null -> "None (connect directly)"
        selected != null -> "${selected.name}  \u2022  ${selected.username}@${selected.host}"
        else -> "Unavailable jump host"
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Jump host", style = MaterialTheme.typography.titleSmall)
        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
            OutlinedTextField(
                value = label,
                onValueChange = {},
                readOnly = true,
                label = { Text("Connect through") },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
                modifier = Modifier
                    .menuAnchor()
                    .fillMaxWidth(),
                shape = RoundedCornerShape(12.dp)
            )
            ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text("None (connect directly)") },
                    onClick = { onSelect(null); expanded = false }
                )
                candidates.forEach { c ->
                    DropdownMenuItem(
                        text = { Text("${c.name}  \u2022  ${c.username}@${c.host}") },
                        onClick = { onSelect(c.id); expanded = false }
                    )
                }
            }
        }
        Text(
            "Reach servers that are only accessible from a bastion. You'll be asked for the jump host's password or key passphrase when you connect.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun PortForwardsSection(
    forwards: List<ForwardRule>,
    onAdd: () -> Unit,
    onRemove: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Port forwarding", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onAdd) {
                Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Add forward")
            }
        }
        if (forwards.isEmpty()) {
            Text(
                "No forwards. Add one to reach a remote service from this phone, expose a local one, or run a SOCKS proxy.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        forwards.forEachIndexed { index, rule ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(start = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        ForwardRules.describe(rule),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = { onRemove(index) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Remove forward ${index + 1}")
                    }
                }
            }
        }
    }
}

@Composable
private fun AddForwardDialog(
    onDismiss: () -> Unit,
    onAdd: (ForwardRule) -> String?
) {
    var type by remember { mutableStateOf(ForwardType.LOCAL) }
    var bindHost by remember { mutableStateOf("127.0.0.1") }
    var bindPort by remember { mutableStateOf("") }
    var destHost by remember { mutableStateOf("") }
    var destPort by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun select(newType: ForwardType) {
        // Keep the listen address sensible for the chosen direction.
        if (type != newType) {
            bindHost = if (newType == ForwardType.REMOTE) "localhost" else "127.0.0.1"
            type = newType
            error = null
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add port forward") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = type == ForwardType.LOCAL, onClick = { select(ForwardType.LOCAL) }, label = { Text("Local") })
                    FilterChip(selected = type == ForwardType.REMOTE, onClick = { select(ForwardType.REMOTE) }, label = { Text("Remote") })
                    FilterChip(selected = type == ForwardType.DYNAMIC, onClick = { select(ForwardType.DYNAMIC) }, label = { Text("SOCKS5") })
                }
                Text(
                    when (type) {
                        ForwardType.LOCAL -> "Open a port on this phone that reaches a host through the server (for example a database)."
                        ForwardType.REMOTE -> "Open a port on the server that reaches a host from this phone."
                        ForwardType.DYNAMIC -> "Run a SOCKS5 proxy on this phone. Apps that support SOCKS exit from the server."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedTextField(
                    value = bindHost,
                    onValueChange = { bindHost = it.trim() },
                    label = { Text(if (type == ForwardType.REMOTE) "Listen address on server" else "Listen address (this phone)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = bindPort,
                    onValueChange = { bindPort = it.filter(Char::isDigit).take(5) },
                    label = { Text(if (type == ForwardType.REMOTE) "Server port" else "Local port (1024+)") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
                if (type != ForwardType.DYNAMIC) {
                    OutlinedTextField(
                        value = destHost,
                        onValueChange = { destHost = it.trim() },
                        label = { Text(if (type == ForwardType.REMOTE) "Destination (reachable from this phone)" else "Destination (as seen from the server)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = destPort,
                        onValueChange = { destPort = it.filter(Char::isDigit).take(5) },
                        label = { Text("Destination port") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                error = onAdd(
                    ForwardRule(
                        type = type,
                        bindHost = bindHost,
                        bindPort = bindPort.toIntOrNull() ?: 0,
                        destHost = if (type == ForwardType.DYNAMIC) "" else destHost,
                        destPort = if (type == ForwardType.DYNAMIC) 0 else destPort.toIntOrNull() ?: 0
                    )
                )
            }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun OrganizeSection(
    group: String,
    tags: String,
    groupSuggestions: List<String>,
    onGroup: (String) -> Unit,
    onTags: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Organize", style = MaterialTheme.typography.titleSmall)
        OutlinedTextField(
            value = group,
            onValueChange = onGroup,
            label = { Text("Group (optional)") },
            placeholder = { Text("Work, Home lab, Clients\u2026") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
        val suggestions = groupSuggestions.filter { !it.equals(group.trim(), ignoreCase = true) }
        if (suggestions.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                suggestions.forEach { name ->
                    AssistChip(onClick = { onGroup(name) }, label = { Text(name) })
                }
            }
        }
        OutlinedTextField(
            value = tags,
            onValueChange = onTags,
            label = { Text("Tags (optional)") },
            placeholder = { Text("prod, database") },
            supportingText = { Text("Separate with commas. Tags are searchable.") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp)
        )
    }
}
