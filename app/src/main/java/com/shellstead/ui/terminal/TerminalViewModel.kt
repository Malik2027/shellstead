package com.shellstead.ui.terminal

import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shellstead.ShellsteadApp
import com.shellstead.data.AppDatabase
import com.shellstead.session.TerminalConnectionState
import com.shellstead.session.TerminalSession
import com.shellstead.terminal.ScreenSnapshot
import com.shellstead.terminal.TerminalEmulator
import com.shellstead.terminal.TerminalInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Thin view onto a [TerminalSession] owned by the app-wide registry. Leaving the screen does not
 * disconnect: the session keeps running (and reconnecting) until it is closed explicitly.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class TerminalViewModel(application: Application) : AndroidViewModel(application) {

    private val registry = (application as ShellsteadApp).registry
    private val connectionDao = AppDatabase.getInstance(application).connectionDao()
    private val prefs = application.getSharedPreferences("terminal_prefs", Context.MODE_PRIVATE)

    val snippets: StateFlow<List<com.shellstead.data.SnippetEntity>> =
        AppDatabase.getInstance(application).snippetDao().observeAll()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val session = MutableStateFlow<TerminalSession?>(null)
    private val loadError = MutableStateFlow<String?>(null)

    val connectionState: StateFlow<TerminalConnectionState> = combine(
        session.flatMapLatest { it?.state ?: flowOf(TerminalConnectionState.Disconnected) },
        loadError
    ) { state, error -> if (error != null) TerminalConnectionState.Error(error) else state }
        .stateIn(viewModelScope, SharingStarted.Eagerly, TerminalConnectionState.Disconnected)

    val terminalOutput: StateFlow<ScreenSnapshot> =
        session.flatMapLatest { it?.screen ?: flowOf(ScreenSnapshot.EMPTY) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, ScreenSnapshot.EMPTY)

    val emulatorState: StateFlow<TerminalEmulator.TerminalState> =
        session.flatMapLatest { it?.emulator?.state ?: flowOf(TerminalEmulator.TerminalState()) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, TerminalEmulator.TerminalState())

    /** All open sessions, for the tab row. */
    val sessions: StateFlow<List<TerminalSession>> = registry.sessions

    private val _title = MutableStateFlow("Terminal")
    val title: StateFlow<String> = _title.asStateFlow()

    private val _fontSizeSp = MutableStateFlow(
        TerminalInput.clampFontSp(prefs.getFloat("font_sp", TerminalInput.DEFAULT_FONT_SP))
    )
    val fontSizeSp: StateFlow<Float> = _fontSizeSp.asStateFlow()

    private val _showingSftp = MutableStateFlow(false)
    val showingSftp: StateFlow<Boolean> = _showingSftp.asStateFlow()

    fun zoom(factor: Float) {
        _fontSizeSp.value = TerminalInput.clampFontSp(_fontSizeSp.value * factor)
    }

    fun saveFontSize() {
        prefs.edit().putFloat("font_sp", _fontSizeSp.value).apply()
    }

    /** Attaches to this connection's session (creating it if needed) and starts or restarts it. */
    fun connect(connectionId: Long) {
        viewModelScope.launch {
            val connection = withContext(Dispatchers.IO) { connectionDao.getConnectionById(connectionId) }
            if (connection == null) {
                loadError.value = "Connection not found"
                return@launch
            }
            loadError.value = null
            _title.value = connection.name
            withContext(Dispatchers.IO) { connectionDao.updateLastUsed(connectionId) }
            val attached = registry.open(connection)
            session.value = attached
            attached.startOrRestart()
        }
    }

    fun setPassword(password: String) {
        session.value?.apply {
            setPassword(password)
            startOrRestart()
        }
    }

    fun setKeyPassphrase(passphrase: String) {
        session.value?.apply {
            setKeyPassphrase(passphrase)
            startOrRestart()
        }
    }

    fun setJumpPassword(password: String) {
        session.value?.apply {
            setJumpPassword(password)
            startOrRestart()
        }
    }

    fun setJumpPassphrase(passphrase: String) {
        session.value?.apply {
            setJumpPassphrase(passphrase)
            startOrRestart()
        }
    }

    /** The user dismissed a password or passphrase prompt: drop the half-started session. */
    fun cancelPasswordPrompt() = closeCurrent()

    fun resolveHostKey(trust: Boolean) {
        session.value?.resolveHostKey(trust)
    }

    fun sendInput(text: String) = sendText(text)

    fun sendText(text: String) {
        session.value?.sendText(text)
    }

    fun sendBytes(data: ByteArray) {
        session.value?.sendBytes(data)
    }

    fun resizeTerminal(width: Int, height: Int) {
        session.value?.resize(width, height)
    }

    fun retryNow() {
        session.value?.retryNow()
    }

    fun toggleSftp() {
        _showingSftp.value = !_showingSftp.value
    }

    /** Ends the session and removes its tab. */
    fun closeCurrent() {
        session.value?.let { registry.close(it.connection.id) }
    }

    fun closeSession(connectionId: Long) = registry.close(connectionId)
}
