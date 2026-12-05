package com.shellstead.ui.terminal

import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.platform.LocalFocusManager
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
    viewModel: TerminalViewModel = viewModel()
) {
    val connectionState by viewModel.connectionState.collectAsState()
    val terminalOutput by viewModel.terminalOutput.collectAsState()
    val emulatorState by viewModel.terminalEmulator.state.collectAsState()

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
                val typed = newText.replace(INPUT_SENTINEL, "")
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

    // Connect on first composition
    LaunchedEffect(connectionId) {
        if (connectionState is TerminalConnectionState.Disconnected) {
            viewModel.connect(connectionId)
        }
    }

    // Ask for the password when the server needs one; open the keyboard once connected
    LaunchedEffect(connectionState) {
        when (connectionState) {
            is TerminalConnectionState.NeedPassword, is TerminalConnectionState.NeedPassphrase -> showPasswordDialog = true
            is TerminalConnectionState.Connected -> runCatching { focusRequester.requestFocus() }
            else -> Unit
        }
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
            title = { Text(if (connectionState is TerminalConnectionState.NeedPassphrase) "Key passphrase" else "Password") },
            text = {
                Column {
                    Text(
                        if (connectionState is TerminalConnectionState.NeedPassphrase) "Enter the passphrase to unlock this connection's SSH key"
                        else "Enter the password for this connection",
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
                    if (connectionState is TerminalConnectionState.NeedPassphrase) {
                        viewModel.setKeyPassphrase(passwordInput)
                    } else {
                        viewModel.setPassword(passwordInput)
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
            TopAppBar(
                title = {
                    Column {
                        Text(
                            text = when (connectionState) {
                                is TerminalConnectionState.Connected -> "Connected"
                                is TerminalConnectionState.Connecting -> "Connecting..."
                                is TerminalConnectionState.NeedPassword -> "Password required"
                                is TerminalConnectionState.NeedPassphrase -> "Key passphrase required"
                                is TerminalConnectionState.ConfirmHostKey -> "Verify host key"
                                is TerminalConnectionState.Error -> {
                                    (connectionState as TerminalConnectionState.Error).message
                                }
                                is TerminalConnectionState.Disconnected -> "Disconnected"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = when (connectionState) {
                                is TerminalConnectionState.Connected -> SuccessGreen
                                is TerminalConnectionState.Connecting -> WarningOrange
                                is TerminalConnectionState.NeedPassword -> WarningOrange
                                is TerminalConnectionState.NeedPassphrase -> WarningOrange
                                is TerminalConnectionState.ConfirmHostKey -> WarningOrange
                                is TerminalConnectionState.Error -> ErrorRed
                                is TerminalConnectionState.Disconnected -> OnDarkMuted
                            }
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        viewModel.disconnect()
                        onNavigateBack()
                    }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "Disconnect")
                    }
                },
                actions = {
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
                    // Disconnect
                    IconButton(onClick = {
                        viewModel.disconnect()
                        onNavigateBack()
                    }) {
                        Icon(
                            Icons.Filled.LinkOff,
                            contentDescription = "Disconnect",
                            tint = ErrorRed
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(TerminalDarkBg)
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
                is TerminalConnectionState.NeedPassphrase -> {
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
                is TerminalConnectionState.Connected, is TerminalConnectionState.Disconnected -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                runCatching { focusRequester.requestFocus() }
                            }
                    ) {
                        // Terminal output area
                        TerminalOutput(
                            screen = terminalOutput,
                            cursorX = emulatorState.cursorX,
                            cursorY = emulatorState.cursorY,
                            showCursor = emulatorState.cursorVisible &&
                                connectionState is TerminalConnectionState.Connected,
                            modifier = Modifier
                                .fillMaxSize()
                        )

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
