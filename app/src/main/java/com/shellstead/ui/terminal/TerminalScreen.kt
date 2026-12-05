package com.shellstead.ui.terminal

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import com.shellstead.session.TerminalConnectionState
import com.shellstead.snippets.SnippetTemplate
import com.shellstead.terminal.ScrollbackSearch
import com.shellstead.terminal.TerminalInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.shellstead.ui.theme.*

/**
 * Zero-width space kept in the hidden capture field so the IME always has
 * something to delete — lets us translate Backspace into DEL (0x7F).
 */
private const val INPUT_SENTINEL = "\u200B"

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalScreen(
    connectionId: Long,
    onNavigateBack: () -> Unit,
    onOpenSftp: () -> Unit,
    onSwitchSession: (Long) -> Unit = {},
    viewModel: TerminalViewModel = viewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val terminalOutput by viewModel.terminalOutput.collectAsState()
    val emulatorState by viewModel.emulatorState.collectAsState()
    val sessions by viewModel.sessions.collectAsState()
    val title by viewModel.title.collectAsState()
    val fontSizeSp by viewModel.fontSizeSp.collectAsState()
    var selection by remember { mutableStateOf<IntRange?>(null) }
    var wordSelection by remember { mutableStateOf<com.shellstead.terminal.WordSelection?>(null) }

    val appContext = androidx.compose.ui.platform.LocalContext.current
    val theme = remember { TerminalPrefs.loadTheme(appContext) }

    // Snippets
    val snippets by viewModel.snippets.collectAsState()
    var showSnippets by remember { mutableStateOf(false) }
    var pendingSnippet by remember { mutableStateOf<com.shellstead.data.SnippetEntity?>(null) }

    // Scrollback search
    var searchOpen by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var matchIndex by remember { mutableStateOf(-1) }
    var scrollRequest by remember { mutableStateOf<ScrollRequest?>(null) }
    val matches = remember(searchOpen, searchQuery, terminalOutput.size, terminalOutput.historySize) {
        if (searchOpen) ScrollbackSearch.find(terminalOutput, searchQuery) else emptyList()
    }
    val matchRows = remember(matches) { matches.toSet() }
    val currentMatchRow = matches.getOrNull(matchIndex)
    fun goToMatch(index: Int) {
        matchIndex = index
        matches.getOrNull(index)?.let { scrollRequest = ScrollRequest(it, (scrollRequest?.nonce ?: 0) + 1) }
    }
    // A new query jumps to the most recent match, like terminal search usually does.
    LaunchedEffect(searchQuery, searchOpen) {
        if (searchOpen && searchQuery.isNotBlank()) goToMatch(ScrollbackSearch.step(-1, matches.size, forward = false))
        else matchIndex = -1
    }
    var ctrlActive by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val haptics = LocalHapticFeedback.current

    var showPasswordDialog by remember { mutableStateOf(false) }
    var passwordInput by remember { mutableStateOf("") }
    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current

    // Hidden capture field content: normally just the sentinel.
    var inputBuffer by remember { mutableStateOf(INPUT_SENTINEL) }

    /**
     * Translates IME edits into remote keystrokes. The field always holds
     * only the sentinel, so:
     *  - text missing the sentinel + empty  -> Backspace  -> DEL
     *  - anything else                      -> typed chars -> sent as-is
     */
    fun handleImeInput(newText: String) {
        when {
            newText.isEmpty() -> viewModel.sendBytes(byteArrayOf(127)) // Backspace -> DEL
            newText == INPUT_SENTINEL -> Unit // nothing typed
            else -> {
                var typed = newText.replace(INPUT_SENTINEL, "")
                if (ctrlActive && typed.isNotEmpty()) {
                    ctrlActive = false
                    TerminalInput.ctrl(typed[0])?.let {
                        viewModel.sendBytes(byteArrayOf(it))
                        typed = typed.drop(1)
                    }
                }
                val plain = StringBuilder()
                for (c in typed) {
                    when (c) {
                        '\n' -> {
                            if (plain.isNotEmpty()) {
                                viewModel.sendText(plain.toString())
                                plain.clear()
                            }
                            viewModel.sendBytes(byteArrayOf(13)) // Enter -> CR
                        }
                        else -> plain.append(c)
                    }
                }
                if (plain.isNotEmpty()) viewModel.sendText(plain.toString())
            }
        }
        inputBuffer = INPUT_SENTINEL
    }

    /**
     * Hardware keyboard / extra key events: control keys and Ctrl combos.
     * Printable characters arrive through the IME (handleImeInput).
     */
    fun handleHardwareKey(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val key = event.key
        return when {
            event.isCtrlPressed && key.keyCode in Key.A.keyCode..Key.Z.keyCode -> {
                viewModel.sendBytes(byteArrayOf((key.keyCode - Key.A.keyCode + 1).toByte()))
                true
            }
            key == Key.Enter || key == Key.NumPadEnter -> {
                viewModel.sendBytes(byteArrayOf(13))
                true
            }
            key == Key.Backspace -> {
                viewModel.sendBytes(byteArrayOf(127))
                true
            }
            key == Key.Tab -> {
                viewModel.sendBytes(byteArrayOf(9))
                true
            }
            key == Key.Escape -> {
                viewModel.sendBytes(byteArrayOf(27))
                true
            }
            key == Key.DirectionUp -> {
                viewModel.sendBytes(byteArrayOf(27, 91, 65)) // ESC [ A
                true
            }
            key == Key.DirectionDown -> {
                viewModel.sendBytes(byteArrayOf(27, 91, 66)) // ESC [ B
                true
            }
            key == Key.DirectionRight -> {
                viewModel.sendBytes(byteArrayOf(27, 91, 67)) // ESC [ C
                true
            }
            key == Key.DirectionLeft -> {
                viewModel.sendBytes(byteArrayOf(27, 91, 68)) // ESC [ D
                true
            }
            else -> false
        }
    }

    DisposableEffect(Unit) {
        onDispose { viewModel.saveFontSize() }
    }

    // Connect on first composition
    LaunchedEffect(connectionId) {
        if (connectionState is TerminalConnectionState.Disconnected) {
            viewModel.connect(connectionId)
        }
    }

    // Ask for the password when the server needs one; open the keyboard once connected
    LaunchedEffect(connectionState) {
        when (connectionState) {
            is TerminalConnectionState.NeedPassword, is TerminalConnectionState.NeedPassphrase,
            is TerminalConnectionState.NeedJumpPassword, is TerminalConnectionState.NeedJumpPassphrase -> showPasswordDialog = true
            is TerminalConnectionState.Connected -> runCatching { focusRequester.requestFocus() }
            else -> Unit
        }
    }

    if (showSnippets) {
        AlertDialog(
            onDismissRequest = { showSnippets = false },
            title = { Text("Snippets") },
            text = {
                if (snippets.isEmpty()) {
                    Text("No snippets yet. Add some in Settings \u2192 Snippets.", style = MaterialTheme.typography.bodyMedium)
                } else {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        snippets.forEach { snippet ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showSnippets = false
                                        if (SnippetTemplate.variables(snippet.command).isEmpty()) {
                                            viewModel.sendBytes(SnippetTemplate.payload(snippet.command, emptyMap(), snippet.runImmediately))
                                        } else {
                                            pendingSnippet = snippet
                                        }
                                    }
                                    .padding(vertical = 8.dp)
                            ) {
                                Text(snippet.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    snippet.command.lineSequence().first() + if (snippet.command.contains('\n')) " \u2026" else "",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showSnippets = false }) { Text("Close") } }
        )
    }

    pendingSnippet?.let { snippet ->
        val names = remember(snippet) { SnippetTemplate.variables(snippet.command) }
        val values = remember(snippet) { mutableStateMapOf<String, String>() }
        AlertDialog(
            onDismissRequest = { pendingSnippet = null },
            title = { Text(snippet.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    names.forEach { name ->
                        OutlinedTextField(
                            value = values[name].orEmpty(),
                            onValueChange = { values[name] = SnippetTemplate.cleanValue(it) },
                            label = { Text(name) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text(
                        SnippetTemplate.fill(snippet.command, values),
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.sendBytes(SnippetTemplate.payload(snippet.command, values.toMap(), snippet.runImmediately))
                    pendingSnippet = null
                }) { Text(if (snippet.runImmediately) "Run" else "Insert") }
            },
            dismissButton = { TextButton(onClick = { pendingSnippet = null }) { Text("Cancel") } }
        )
    }

    (connectionState as? TerminalConnectionState.ConfirmHostKey)?.let { pending ->
        AlertDialog(
            onDismissRequest = { viewModel.resolveHostKey(false) },
            title = { Text("Trust this host?") },
            text = {
                Column {
                    Text(
                        "First connection to ${pending.prompt.hostId}. Verify this fingerprint with the server's owner before trusting it.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(pending.prompt.keyType, style = MaterialTheme.typography.labelMedium)
                    Text(
                        pending.prompt.fingerprint,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.resolveHostKey(true) }) { Text("Trust and connect") }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.resolveHostKey(false) }) { Text("Cancel") }
            }
        )
    }

    if (showPasswordDialog) {
        AlertDialog(
            onDismissRequest = {
                showPasswordDialog = false
                viewModel.cancelPasswordPrompt()
            },
            title = {
                Text(
                    when (connectionState) {
                        is TerminalConnectionState.NeedPassphrase -> "Key passphrase"
                        is TerminalConnectionState.NeedJumpPassword -> "Jump host password"
                        is TerminalConnectionState.NeedJumpPassphrase -> "Jump host key passphrase"
                        else -> "Password"
                    }
                )
            },
            text = {
                Column {
                    Text(
                        when (val st = connectionState) {
                            is TerminalConnectionState.NeedPassphrase -> "Enter the passphrase to unlock this connection's SSH key"
                            is TerminalConnectionState.NeedJumpPassword -> "Enter the password for the jump host \"${st.hostName}\""
                            is TerminalConnectionState.NeedJumpPassphrase -> "Enter the passphrase for the jump host \"${st.hostName}\"'s SSH key"
                            else -> "Enter the password for this connection"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    BasicTextField(
                        value = passwordInput,
                        onValueChange = { passwordInput = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant,
                                RoundedCornerShape(8.dp)
                            )
                            .padding(12.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showPasswordDialog = false
                    when (connectionState) {
                        is TerminalConnectionState.NeedPassphrase -> viewModel.setKeyPassphrase(passwordInput)
                        is TerminalConnectionState.NeedJumpPassword -> viewModel.setJumpPassword(passwordInput)
                        is TerminalConnectionState.NeedJumpPassphrase -> viewModel.setJumpPassphrase(passwordInput)
                        else -> viewModel.setPassword(passwordInput)
                    }
                    passwordInput = ""
                    viewModel.connect(connectionId)
                }) { Text("Connect") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showPasswordDialog = false
                    viewModel.cancelPasswordPrompt()
                }) { Text("Cancel") }
            }
        )
    }

    Scaffold(
        topBar = {
            Column {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1
                        )
                        Text(
                            text = "\u25CF " + when (connectionState) {
                                is TerminalConnectionState.Connected -> "Connected"
                                is TerminalConnectionState.Connecting -> "Connecting..."
                                is TerminalConnectionState.NeedPassword -> "Password required"
                                is TerminalConnectionState.NeedPassphrase -> "Key passphrase required"
                                is TerminalConnectionState.NeedJumpPassword,
                                is TerminalConnectionState.NeedJumpPassphrase -> "Jump host credentials required"
                                is TerminalConnectionState.ConfirmHostKey -> "Verify host key"
                                is TerminalConnectionState.Error -> {
                                    (connectionState as TerminalConnectionState.Error).message
                                }
                                is TerminalConnectionState.Reconnecting -> "Reconnecting\u2026"
                                is TerminalConnectionState.Ended -> "Session ended"
                                is TerminalConnectionState.Disconnected -> "Disconnected"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = when (connectionState) {
                                is TerminalConnectionState.Connected -> SuccessGreen
                                is TerminalConnectionState.Connecting -> WarningOrange
                                is TerminalConnectionState.NeedPassword -> WarningOrange
                                is TerminalConnectionState.NeedPassphrase -> WarningOrange
                                is TerminalConnectionState.NeedJumpPassword -> WarningOrange
                                is TerminalConnectionState.NeedJumpPassphrase -> WarningOrange
                                is TerminalConnectionState.ConfirmHostKey -> WarningOrange
                                is TerminalConnectionState.Error -> ErrorRed
                                is TerminalConnectionState.Reconnecting -> WarningOrange
                                is TerminalConnectionState.Ended -> OnDarkMuted
                                is TerminalConnectionState.Disconnected -> OnDarkMuted
                            }
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Back (session keeps running)")
                    }
                },
                actions = {
                    // Saved commands
                    IconButton(onClick = { showSnippets = true }) {
                        Icon(Icons.Filled.Code, contentDescription = "Snippets")
                    }
                    // Search the scrollback
                    IconButton(onClick = {
                        searchOpen = !searchOpen
                        if (!searchOpen) { searchQuery = ""; scrollRequest = null }
                    }) {
                        Icon(Icons.Filled.Search, contentDescription = "Search output")
                    }
                    // SFTP button
                    IconButton(onClick = onOpenSftp) {
                        Icon(Icons.Filled.Folder, contentDescription = "SFTP")
                    }
                    // Keyboard toggle
                    IconButton(onClick = {
                        focusManager.clearFocus()
                        runCatching { focusRequester.requestFocus() }
                    }) {
                        Icon(
                            Icons.Filled.Keyboard,
                            contentDescription = "Toggle keyboard"
                        )
                    }
                    // Close this session
                    IconButton(onClick = {
                        viewModel.closeCurrent()
                        onNavigateBack()
                    }) {
                        Icon(
                            Icons.Filled.LinkOff,
                            contentDescription = "Close session",
                            tint = ErrorRed
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
            SessionTabs(
                sessions = sessions,
                activeConnectionId = connectionId,
                onSelect = { if (it != connectionId) onSwitchSession(it) },
                onClose = { id ->
                    viewModel.closeSession(id)
                    if (id == connectionId) onNavigateBack()
                }
            )
            }
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(androidx.compose.ui.graphics.Color(theme.background))
        ) {
            when (val state = connectionState) {
                is TerminalConnectionState.Connecting -> {
                    // Connecting indicator
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(
                            color = PrimaryDark,
                            modifier = Modifier.size(40.dp)
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "Connecting...",
                            style = MaterialTheme.typography.bodyLarge,
                            color = OnDarkMuted
                        )
                    }
                }
                is TerminalConnectionState.ConfirmHostKey -> {
                    Box(modifier = Modifier.fillMaxSize())
                }
                is TerminalConnectionState.NeedPassphrase,
                is TerminalConnectionState.NeedJumpPassword,
                is TerminalConnectionState.NeedJumpPassphrase -> {
                    Box(modifier = Modifier.fillMaxSize())
                }
                is TerminalConnectionState.NeedPassword -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Filled.Lock,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = WarningOrange
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            "This connection needs a password",
                            style = MaterialTheme.typography.bodyMedium,
                            color = OnDarkMuted
                        )
                    }
                }
                is TerminalConnectionState.Error -> {
                    // Error state
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Icon(
                            Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = ErrorRed
                        )
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            state.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = ErrorRed
                        )
                        Spacer(modifier = Modifier.height(24.dp))
                        Button(onClick = {
                            viewModel.connect(connectionId)
                        }) {
                            Text("Retry")
                        }
                    }
                }
                is TerminalConnectionState.Connected, is TerminalConnectionState.Disconnected,
                is TerminalConnectionState.Reconnecting, is TerminalConnectionState.Ended -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                selection = null
                                wordSelection = null
                                runCatching { focusRequester.requestFocus() }
                            }
                    ) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (searchOpen) {
                                SearchBar(
                                    query = searchQuery,
                                    onQueryChange = { searchQuery = it.take(ScrollbackSearch.MAX_QUERY) },
                                    position = if (matches.isEmpty() || matchIndex < 0) 0 else matchIndex + 1,
                                    total = matches.size,
                                    onPrevious = { goToMatch(ScrollbackSearch.step(matchIndex, matches.size, forward = false)) },
                                    onNext = { goToMatch(ScrollbackSearch.step(matchIndex, matches.size, forward = true)) },
                                    onClose = { searchOpen = false; searchQuery = ""; scrollRequest = null }
                                )
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                TerminalOutput(
                                    screen = terminalOutput,
                                    cursorX = emulatorState.cursorX,
                                    cursorY = emulatorState.cursorY,
                                    showCursor = emulatorState.cursorVisible &&
                                        connectionState is TerminalConnectionState.Connected,
                                    modifier = Modifier.fillMaxSize(),
                                    fontSizeSp = fontSizeSp,
                                    historySize = terminalOutput.historySize,
                                    matchRows = matchRows,
                                    currentMatchRow = currentMatchRow,
                                    scrollRequest = scrollRequest,
                                    theme = theme,
                                    selectedRows = selection,
                                    onSelectRows = {
                                        if (selection == null && it != null) {
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                        if (it != null) wordSelection = null
                                        selection = it
                                    },
                                    selectedWord = wordSelection,
                                    onWordTap = { row, col ->
                                        terminalOutput.getOrNull(row)
                                            ?.let { com.shellstead.terminal.WordFinder.select(it, row, col) }
                                            ?.let {
                                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                                selection = null
                                                wordSelection = it
                                            }
                                    },
                                    onZoom = { viewModel.zoom(it) }
                                )

                                when (val st = connectionState) {
                                    is TerminalConnectionState.Reconnecting -> StatusBanner(
                                        text = "Connection lost. Reconnecting (attempt ${st.attempt})\u2026",
                                        actionLabel = "Retry now",
                                        onAction = { viewModel.retryNow() },
                                        modifier = Modifier.align(Alignment.BottomCenter)
                                    )
                                    is TerminalConnectionState.Ended -> StatusBanner(
                                        text = "Session ended",
                                        actionLabel = "Reconnect",
                                        onAction = { viewModel.connect(connectionId) },
                                        modifier = Modifier.align(Alignment.BottomCenter)
                                    )
                                    else -> Unit
                                }

                                wordSelection?.takeIf { selection == null }?.let { word ->
                                    Surface(
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .padding(8.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        tonalElevation = 6.dp,
                                        shadowElevation = 4.dp
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "\u201c${word.text.take(24)}${if (word.text.length > 24) "\u2026" else ""}\u201d",
                                                style = MaterialTheme.typography.labelLarge,
                                                maxLines = 1
                                            )
                                            TextButton(onClick = {
                                                clipboard.setText(AnnotatedString(word.text))
                                                wordSelection = null
                                            }) { Text("Copy") }
                                            TextButton(onClick = { wordSelection = null }) { Text("Cancel") }
                                        }
                                    }
                                }

                                selection?.let { rows ->
                                    Surface(
                                        modifier = Modifier
                                            .align(Alignment.TopCenter)
                                            .padding(8.dp),
                                        shape = RoundedCornerShape(12.dp),
                                        color = MaterialTheme.colorScheme.surfaceVariant,
                                        tonalElevation = 6.dp,
                                        shadowElevation = 4.dp
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                "${rows.last - rows.first + 1} line${if (rows.count() != 1) "s" else ""}",
                                                style = MaterialTheme.typography.labelLarge
                                            )
                                            TextButton(onClick = {
                                                clipboard.setText(
                                                    AnnotatedString(TerminalInput.extractText(terminalOutput, rows))
                                                )
                                                selection = null
                                            }) { Text("Copy") }
                                            TextButton(onClick = { selection = null }) { Text("Cancel") }
                                        }
                                    }
                                }
                            }

                            if (connectionState is TerminalConnectionState.Connected) {
                                ExtraKeysRow(
                                    ctrlActive = ctrlActive,
                                    onToggleCtrl = { ctrlActive = !ctrlActive },
                                    onKey = { bytes ->
                                        if (ctrlActive && bytes.size == 1) {
                                            TerminalInput.ctrl(bytes[0].toInt().toChar())
                                                ?.let { viewModel.sendBytes(byteArrayOf(it)) }
                                                ?: viewModel.sendBytes(bytes)
                                            ctrlActive = false
                                        } else {
                                            viewModel.sendBytes(bytes)
                                        }
                                    },
                                    onPaste = {
                                        clipboard.getText()?.text?.takeIf { it.isNotEmpty() }?.let {
                                            viewModel.sendBytes(TerminalInput.pasteBytes(it))
                                        }
                                    }
                                )
                            }
                        }

                        // Invisible IME capture field: keystrokes are sent to the
                        // remote immediately and echoed back by the server, so
                        // characters appear in the terminal like a real terminal.
                        BasicTextField(
                            value = inputBuffer,
                            onValueChange = { handleImeInput(it) },
                            modifier = Modifier
                                .size(1.dp)
                                .alpha(0f)
                                .focusRequester(focusRequester)
                                .onPreviewKeyEvent { event -> handleHardwareKey(event) },
                            keyboardOptions = KeyboardOptions(
                                capitalization = KeyboardCapitalization.None,
                                autoCorrect = false,
                                keyboardType = KeyboardType.Ascii
                            ),
                            textStyle = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 1.sp,
                                color = Color.Transparent
                            ),
                            cursorBrush = SolidColor(Color.Transparent),
                            decorationBox = { }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusBanner(
    text: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(8.dp),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 6.dp,
        shadowElevation = 4.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onAction) { Text(actionLabel) }
        }
    }
}

@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    position: Int,
    total: Int,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit
) {
    Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = onQueryChange,
                singleLine = true,
                placeholder = { Text("Search output") },
                modifier = Modifier.weight(1f),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { onNext() })
            )
            Text(
                if (query.isBlank()) "" else if (total == 0) "No matches" else "$position/$total",
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier.padding(horizontal = 8.dp)
            )
            IconButton(onClick = onPrevious, enabled = total > 0) {
                Icon(Icons.Filled.KeyboardArrowUp, contentDescription = "Previous match")
            }
            IconButton(onClick = onNext, enabled = total > 0) {
                Icon(Icons.Filled.KeyboardArrowDown, contentDescription = "Next match")
            }
            IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close search") }
        }
    }
}
