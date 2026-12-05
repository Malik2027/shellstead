package com.shellstead.ui.connections

import androidx.compose.animation.*
import com.shellstead.ui.common.centeredMaxWidth
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import com.shellstead.data.ConnectionEntity
import com.shellstead.ui.common.ConnectionGroups
import com.shellstead.ui.common.DisplayFormat
import com.shellstead.ui.theme.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectionListScreen(
    onConnect: (Long) -> Unit,
    onEditConnection: (Long) -> Unit,
    onCreateConnection: () -> Unit,
    viewModel: ConnectionViewModel = viewModel()
) {
    val connections by viewModel.connections.collectAsState()
    val recentConnections by viewModel.recentConnections.collectAsState()
    val openIds by viewModel.openSessionIds.collectAsState()
    var query by remember { mutableStateOf("") }
    var pendingDelete by remember { mutableStateOf<ConnectionEntity?>(null) }
    val searching = query.isNotBlank()
    val visible = connections.filter { ConnectionGroups.matches(query, it) }
    var collapsed by remember { mutableStateOf(setOf<String>()) }

    pendingDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            title = { Text("Delete \"${target.name}\"?") },
            text = { Text("This removes the saved connection. Your SSH keys and trusted host keys are not affected.") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deleteConnection(target.id)
                    pendingDelete = null
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("Cancel") } }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Shellstead", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "${connections.size} connection${if (connections.size != 1) "s" else ""}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    viewModel.resetEditState()
                    onCreateConnection()
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                icon = { Icon(Icons.Filled.Add, contentDescription = "New connection") },
                text = { Text("New Connection") },
                expanded = connections.isNotEmpty()
            )
        }
    ) { padding ->
        if (connections.isEmpty()) {
            EmptyState(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                onCreateConnection = onCreateConnection
            )
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .centeredMaxWidth(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    end = 16.dp,
                    top = 8.dp,
                    bottom = 88.dp
                ),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item(key = "search") {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text("Search name, host, user, group or tag") },
                        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searching) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Close, contentDescription = "Clear search")
                                }
                            }
                        },
                        shape = RoundedCornerShape(12.dp)
                    )
                }

                if (searching && visible.isEmpty()) {
                    item(key = "no_results") {
                        Text(
                            "No connections match \"${query.trim()}\"",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(24.dp)
                        )
                    }
                }

                // Recent connections section
                if (!searching && recentConnections.isNotEmpty()) {
                    item(key = "recent_header") {
                        Text(
                            "Recent",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 8.dp, horizontal = 4.dp)
                        )
                    }
                    items(
                        items = recentConnections.take(3),
                        key = { "recent_${it.id}" }
                    ) { connection ->
                        ConnectionCard(
                            connection = connection,
                            sessionOpen = connection.id in openIds,
                            onClick = { onConnect(connection.id) },
                            onEdit = { onEditConnection(connection.id) },
                            onDelete = { pendingDelete = connection }
                        )
                    }

                    item(key = "all_header") {
                        Text(
                            "All Connections",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(
                                top = 16.dp,
                                bottom = 8.dp,
                                start = 4.dp
                            )
                        )
                    }
                }

                val sections = ConnectionGroups.sections(visible)
                val grouped = sections.any { it.title != null }
                sections.forEach { section ->
                    val key = section.title ?: ""
                    val isCollapsed = grouped && !searching && key in collapsed
                    if (grouped) {
                        item(key = "group_$key") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { collapsed = if (key in collapsed) collapsed - key else collapsed + key }
                                    .padding(vertical = 8.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    if (isCollapsed) Icons.Filled.ChevronRight else Icons.Filled.ExpandMore,
                                    contentDescription = if (isCollapsed) "Expand" else "Collapse",
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    section.title ?: "Ungrouped",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    "${section.items.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    if (!isCollapsed) {
                        items(items = section.items, key = { it.id }) { connection ->
                            ConnectionCard(
                                connection = connection,
                                sessionOpen = connection.id in openIds,
                                onClick = { onConnect(connection.id) },
                                onEdit = { onEditConnection(connection.id) },
                                onDelete = { pendingDelete = connection }
                            )
                        }
                    }
                }
            }
        }
    }
}

private val avatarPalette = listOf(
    Color(0xFF58A6FF), Color(0xFF3FB950), Color(0xFFD29922),
    Color(0xFFBC8CFF), Color(0xFFFF7B72), Color(0xFF39C5CF)
)

@Composable
@OptIn(ExperimentalMaterial3Api::class)
private fun ConnectionCard(
    connection: ConnectionEntity,
    sessionOpen: Boolean,
    onClick: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    var showMenu by remember { mutableStateOf(false) }

    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val accent = avatarPalette[DisplayFormat.colorIndex(connection.name, avatarPalette.size)]
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(accent.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = DisplayFormat.initial(connection.name),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = accent
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            // Connection info
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = connection.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Outlined.Person,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "${connection.username}@${connection.host}:${connection.port}",
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontFamily = FontFamily.Monospace
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (connection.tags.isNotBlank()) {
                    Text(
                        text = ConnectionGroups.displayTags(connection.tags),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = if (connection.authType == com.shellstead.data.AuthType.KEY)
                            Icons.Outlined.VpnKey else Icons.Outlined.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = (if (connection.authType == com.shellstead.data.AuthType.KEY) "Key" else "Password") +
                            "  \u2022  " + if (sessionOpen) "Session open" else
                            DisplayFormat.lastUsed(System.currentTimeMillis(), connection.lastUsedAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (sessionOpen) SuccessGreen else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Action button
            Box {
                IconButton(onClick = { showMenu = true }) {
                    Icon(
                        imageVector = Icons.Filled.MoreVert,
                        contentDescription = "Options",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("Edit") },
                        leadingIcon = { Icon(Icons.Filled.Edit, contentDescription = null) },
                        onClick = {
                            showMenu = false
                            onEdit()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(
                                Icons.Filled.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error
                            )
                        },
                        onClick = {
                            showMenu = false
                            onDelete()
                        }
                    )
                }
            }
        }
    }
}

@Composable
private fun EmptyState(
    modifier: Modifier = Modifier,
    onCreateConnection: () -> Unit
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Outlined.Terminal,
            contentDescription = null,
            modifier = Modifier.size(80.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
        )
        Spacer(modifier = Modifier.height(24.dp))
        Text(
            text = "No Connections Yet",
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Add your first SSH server to get started",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
        )
        Spacer(modifier = Modifier.height(32.dp))
        Button(
            onClick = onCreateConnection,
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primary
            )
        ) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text("Add Connection")
        }
    }
}
