package com.shellstead.ui.terminal

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shellstead.crypto.KeyVault
import com.shellstead.data.AppDatabase
import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import com.shellstead.data.RoomKnownHostStore
import com.shellstead.service.SshSessionService
import com.shellstead.ssh.HostKeyPrompt
import com.shellstead.ssh.HostKeyVerifier
import com.shellstead.ssh.SshSessionManager
import com.shellstead.ssh.SshConnection
import com.shellstead.terminal.TerminalEmulator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * ViewModel that manages the SSH terminal session lifecycle.
 */
class TerminalViewModel(application: Application) : AndroidViewModel(application) {

    companion object {
        private const val TAG = "TerminalViewModel"
    }

    private val db = AppDatabase.getInstance(application)
    private val connectionDao = db.connectionDao()
    private val keyDao = db.keyDao()

    val terminalEmulator = TerminalEmulator()

    private val _connectionState = MutableStateFlow<TerminalConnectionState>(TerminalConnectionState.Disconnected)
    val connectionState: StateFlow<TerminalConnectionState> = _connectionState.asStateFlow()

    private val _terminalOutput = MutableStateFlow<List<List<com.shellstead.terminal.TerminalCell>>>(emptyList())
    val terminalOutput: StateFlow<List<List<com.shellstead.terminal.TerminalCell>>> = _terminalOutput.asStateFlow()

    private val _showingSftp = MutableStateFlow(false)
    val showingSftp: StateFlow<Boolean> = _showingSftp.asStateFlow()

    private var sshConnection: SshConnection? = null
    private var connectionEntity: ConnectionEntity? = null

    private var password: String? = null
    private var keyPassphrase: String? = null
    private var pendingHostKeyDecision: CompletableFuture<Boolean>? = null

    private val hostKeyVerifier = HostKeyVerifier(RoomKnownHostStore(db.knownHostDao())) { prompt ->
        askUserToTrust(prompt)
    }

    // Runs on the SSH I/O thread inside JSch's host-key callback, so blocking here is intended.
    private fun askUserToTrust(prompt: HostKeyPrompt): Boolean {
        val decision = CompletableFuture<Boolean>()
        pendingHostKeyDecision = decision
        _connectionState.value = TerminalConnectionState.ConfirmHostKey(prompt)
        return try {
            decision.get(120, TimeUnit.SECONDS)
        } catch (e: Exception) {
            false
        } finally {
            pendingHostKeyDecision = null
            if (_connectionState.value is TerminalConnectionState.ConfirmHostKey) {
                _connectionState.value = TerminalConnectionState.Connecting
            }
        }
    }

    /** Called by the UI with the user's answer to the host-key dialog. */
    fun resolveHostKey(trust: Boolean) {
        pendingHostKeyDecision?.complete(trust)
    }

    /**
     * Sets the password for the connection (used before connect).
     */
    fun setPassword(pw: String) {
        password = pw
    }

    fun setKeyPassphrase(pw: String) {
        keyPassphrase = pw
    }

    /**
     * Returns to disconnected state when the user cancels the password prompt.
     */
    fun cancelPasswordPrompt() {
        _connectionState.value = TerminalConnectionState.Disconnected
    }

    /**
     * Connects to the specified SSH server.
     */
    fun connect(connectionId: Long) {
        viewModelScope.launch {
            _connectionState.value = TerminalConnectionState.Connecting

            // Load connection details
            val connection = connectionDao.getConnectionById(connectionId)
                ?: run {
                    _connectionState.value = TerminalConnectionState.Error("Connection not found")
                    return@launch
                }
            connectionEntity = connection

            // Update last used timestamp
            connectionDao.updateLastUsed(connectionId)

            // Password auth needs a password; ask the user if we don't have one
            if (connection.authType == com.shellstead.data.AuthType.PASSWORD && password.isNullOrEmpty()) {
                _connectionState.value = TerminalConnectionState.NeedPassword
                return@launch
            }

            val keyEntity = if (connection.authType == AuthType.KEY) {
                connection.keyId?.let { keyDao.getKeyById(it) } ?: run {
                    _connectionState.value = TerminalConnectionState.Error(
                        "The SSH key for this connection no longer exists. Edit the connection and select a key."
                    )
                    return@launch
                }
            } else null

            if (keyEntity?.passphraseProtected == true && keyPassphrase.isNullOrEmpty()) {
                _connectionState.value = TerminalConnectionState.NeedPassphrase
                return@launch
            }

            // Create and connect SSH
            val sessionManager = SshSessionManager.getInstance()
            try {
                sshConnection = withContext(Dispatchers.IO) {
                    when (connection.authType) {
                        AuthType.KEY -> {
                            val key = keyEntity!!
                            val cipher = KeyVault.cipher
                            val pem = cipher.decrypt(key.encryptedPrivateKey)
                            if (!cipher.isEncrypted(key.encryptedPrivateKey)) {
                                keyDao.update(key.copy(encryptedPrivateKey = cipher.encrypt(pem)))
                            }
                            sessionManager.connectWithKey(connection, pem, hostKeyVerifier, keyPassphrase)
                        }
                        AuthType.PASSWORD -> sessionManager.connectWithPassword(connection, password ?: "", hostKeyVerifier)
                        AuthType.AGENT -> throw IllegalStateException("Agent authentication is not supported")
                    }
                }

                val conn = sshConnection ?: throw Exception("Failed to create connection")

                val result = conn.connect(viewModelScope)
                result.onSuccess {
                    _connectionState.value = TerminalConnectionState.Connected
                    SshSessionService.start(getApplication())

                    // Start observing terminal output. Parsing runs on the
                    // Default dispatcher: a burst of output must never block
                    // the main thread (the previous behavior could ANR).
                    launch {
                        conn.observeOutput().collect { data ->
                            _terminalOutput.value = withContext(Dispatchers.Default) {
                                terminalEmulator.processBytes(data)
                                terminalEmulator.buffer.getScreen()
                            }
                        }
                    }
                }.onFailure { error ->
                    // Forget a possibly wrong passphrase so Retry asks again.
                    keyPassphrase = null
                    _connectionState.value = TerminalConnectionState.Error(error.message ?: "Connection failed")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Connection error", e)
                _connectionState.value = TerminalConnectionState.Error(e.message ?: "Connection failed")
            }
        }
    }

    /**
     * Sends keystrokes to the remote terminal.
     */
    fun sendInput(text: String) {
        viewModelScope.launch {
            sshConnection?.sendCommand(text)
        }
    }

    /**
     * Sends raw text (typed characters) to the remote terminal.
     */
    fun sendText(text: String) {
        viewModelScope.launch {
            sshConnection?.sendCommand(text)
        }
    }

    /**
     * Sends raw bytes to the remote terminal.
     */
    fun sendBytes(data: ByteArray) {
        viewModelScope.launch {
            sshConnection?.sendData(data)
        }
    }

    /**
     * Resizes the terminal.
     */
    fun resizeTerminal(width: Int, height: Int) {
        terminalEmulator.resize(width, height)
        sshConnection?.resizeTerminal(width, height)
    }

    /**
     * Toggles SFTP panel visibility.
     */
    fun toggleSftp() {
        _showingSftp.value = !_showingSftp.value
    }

    /**
     * Disconnects the SSH session.
     */
    fun disconnect() {
        val connId = connectionEntity?.id ?: return
        pendingHostKeyDecision?.complete(false)
        SshSessionManager.getInstance().disconnect(connId)
        sshConnection = null
        if (SshSessionManager.getInstance().getActiveConnectionCount() == 0) {
            SshSessionService.stop(getApplication())
        }
        _connectionState.value = TerminalConnectionState.Disconnected
    }

    override fun onCleared() {
        super.onCleared()
        disconnect()
    }
}

/**
 * Connection state for the terminal screen.
 */
sealed class TerminalConnectionState {
    data object Disconnected : TerminalConnectionState()
    data object Connecting : TerminalConnectionState()
    data object Connected : TerminalConnectionState()
    data object NeedPassword : TerminalConnectionState()
    data object NeedPassphrase : TerminalConnectionState()
    data class ConfirmHostKey(val prompt: HostKeyPrompt) : TerminalConnectionState()
    data class Error(val message: String) : TerminalConnectionState()
}
