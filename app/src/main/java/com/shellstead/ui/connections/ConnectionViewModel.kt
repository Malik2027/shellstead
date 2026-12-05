package com.shellstead.ui.connections

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shellstead.data.*
import com.shellstead.ssh.SshSessionManager
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/**
 * ViewModel for the connections list and editing screens.
 */
class ConnectionViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val connectionDao = db.connectionDao()
    private val keyDao = db.keyDao()

    val connections: StateFlow<List<ConnectionEntity>> = connectionDao
        .getAllConnections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentConnections: StateFlow<List<ConnectionEntity>> = connectionDao
        .getRecentConnections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allKeys: StateFlow<List<KeyEntity>> = keyDao
        .getAllKeys()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // Connection editing state
    private val _editState = MutableStateFlow(ConnectionEditState())
    val editState: StateFlow<ConnectionEditState> = _editState.asStateFlow()

    // Connection dialog state
    private val _dialogState = MutableStateFlow<ConnectionDialogState?>(null)
    val dialogState: StateFlow<ConnectionDialogState?> = _dialogState.asStateFlow()

    /**
     * Loads connection details for editing.
     */
    fun loadConnectionForEdit(connectionId: Long) {
        viewModelScope.launch {
            val connection = connectionDao.getConnectionById(connectionId)
            if (connection != null) {
                _editState.value = ConnectionEditState(
                    id = connection.id,
                    name = connection.name,
                    host = connection.host,
                    port = connection.port.toString(),
                    username = connection.username,
                    authType = connection.authType,
                    selectedKeyId = connection.keyId,
                    password = "",
                    keyPassphrase = "",
                    useAgentForwarding = connection.useAgentForwarding,
                    useCompression = connection.useCompression,
                    connectionTimeout = connection.connectionTimeout,
                    keepAliveInterval = connection.keepAliveInterval,
                    isEditing = true
                )
            }
        }
    }

    /**
     * Resets the edit state for creating a new connection.
     */
    fun resetEditState() {
        _editState.value = ConnectionEditState()
    }

    /**
     * Updates a field in the edit state.
     */
    fun updateEditField(field: ConnectionEditField, value: Any) {
        _editState.update { state ->
            when (field) {
                ConnectionEditField.NAME -> state.copy(name = value as String)
                ConnectionEditField.HOST -> state.copy(host = value as String)
                ConnectionEditField.PORT -> state.copy(port = value as String)
                ConnectionEditField.USERNAME -> state.copy(username = value as String)
                ConnectionEditField.AUTH_TYPE -> state.copy(authType = value as AuthType)
                ConnectionEditField.PASSWORD -> state.copy(password = value as String)
                ConnectionEditField.KEY_ID -> state.copy(selectedKeyId = value as Long?)
                ConnectionEditField.KEY_PASSPHRASE -> state.copy(keyPassphrase = value as String)
                ConnectionEditField.AGENT_FORWARDING -> state.copy(useAgentForwarding = value as Boolean)
                ConnectionEditField.COMPRESSION -> state.copy(useCompression = value as Boolean)
                ConnectionEditField.TIMEOUT -> state.copy(connectionTimeout = value as Int)
                ConnectionEditField.KEEPALIVE -> state.copy(keepAliveInterval = value as Int)
            }
        }
    }

    /**
     * Validates and saves the current connection.
     */
    fun saveConnection() {
        val state = _editState.value

        // Validation
        if (state.name.isBlank()) {
            _dialogState.value = ConnectionDialogState.ValidationError("Please enter a connection name.")
            return
        }
        if (state.host.isBlank()) {
            _dialogState.value = ConnectionDialogState.ValidationError("Please enter a hostname or IP address.")
            return
        }
        val port = state.port.toIntOrNull()
        if (port == null || port < 1 || port > 65535) {
            _dialogState.value = ConnectionDialogState.ValidationError("Please enter a valid port (1-65535).")
            return
        }
        if (state.username.isBlank()) {
            _dialogState.value = ConnectionDialogState.ValidationError("Please enter a username.")
            return
        }
        if (state.authType == AuthType.PASSWORD && state.password.isBlank() && !state.isEditing) {
            _dialogState.value = ConnectionDialogState.ValidationError("Please enter a password.")
            return
        }

        viewModelScope.launch {
            val existing = if (state.isEditing) connectionDao.getConnectionById(state.id) else null
            val entity = ConnectionEntity(
                id = if (state.isEditing) state.id else 0,
                name = state.name.trim(),
                host = state.host.trim(),
                port = port,
                username = state.username.trim(),
                authType = state.authType,
                keyId = state.selectedKeyId,
                useAgentForwarding = state.useAgentForwarding,
                useCompression = state.useCompression,
                connectionTimeout = state.connectionTimeout,
                keepAliveInterval = state.keepAliveInterval,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                lastUsedAt = existing?.lastUsedAt,
                sortOrder = existing?.sortOrder ?: 0
            )

            if (state.isEditing) {
                connectionDao.update(entity)
            } else {
                connectionDao.insert(entity)
            }

            _dialogState.value = ConnectionDialogState.Saved
        }
    }

    /**
     * Deletes a connection.
     */
    fun deleteConnection(connectionId: Long) {
        viewModelScope.launch {
            SshSessionManager.getInstance().disconnect(connectionId)
            connectionDao.deleteById(connectionId)
        }
    }

    /**
     * Dismisses the current dialog.
     */
    fun dismissDialog() {
        _dialogState.value = null
    }

}

/**
 * Fields that can be edited in the connection form.
 */
enum class ConnectionEditField {
    NAME, HOST, PORT, USERNAME, AUTH_TYPE, PASSWORD, KEY_ID,
    KEY_PASSPHRASE, AGENT_FORWARDING, COMPRESSION, TIMEOUT, KEEPALIVE
}

/**
 * State for the connection editor form.
 */
data class ConnectionEditState(
    val id: Long = 0,
    val name: String = "",
    val host: String = "",
    val port: String = "22",
    val username: String = "",
    val authType: AuthType = AuthType.PASSWORD,
    val password: String = "",
    val selectedKeyId: Long? = null,
    val keyPassphrase: String = "",
    val useAgentForwarding: Boolean = false,
    val useCompression: Boolean = true,
    val connectionTimeout: Int = 10000,
    val keepAliveInterval: Int = 30,
    val isEditing: Boolean = false
)

/**
 * Dialog state for the connection screen.
 */
sealed class ConnectionDialogState {
    data class ValidationError(val message: String) : ConnectionDialogState()
    data object Saved : ConnectionDialogState()
    data class ConfirmDelete(val connectionId: Long, val connectionName: String) : ConnectionDialogState()
}
