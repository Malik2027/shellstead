package com.shellstead.ui.connections

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.shellstead.data.*
import com.shellstead.ShellsteadApp
import com.shellstead.ssh.AgentForwardingRules
import com.shellstead.ssh.ForwardRule
import com.shellstead.ui.common.ConnectionGroups
import com.shellstead.ssh.ForwardRules
import com.shellstead.ssh.JumpHostRules
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

/**
 * ViewModel for the connections list and editing screens.
 */
class ConnectionViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getInstance(application)
    private val connectionDao = db.connectionDao()
    private val keyDao = db.keyDao()
    private val portForwardDao = db.portForwardDao()

    val connections: StateFlow<List<ConnectionEntity>> = connectionDao
        .getAllConnections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recentConnections: StateFlow<List<ConnectionEntity>> = connectionDao
        .getRecentConnections()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val allKeys: StateFlow<List<KeyEntity>> = keyDao
        .getAllKeys()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val registry = (application as ShellsteadApp).registry

    /** Existing group names, offered as suggestions in the editor. */
    val groupNames: StateFlow<List<String>> = connectionDao.getAllConnections()
        .map { ConnectionGroups.groupNames(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Connections that currently have an open (possibly reconnecting) terminal session. */
    val openSessionIds: StateFlow<Set<Long>> = registry.sessions
        .map { sessions -> sessions.map { it.connection.id }.toSet() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())

    // Connection editing state
    private val _editState = MutableStateFlow(ConnectionEditState())
    val editState: StateFlow<ConnectionEditState> = _editState.asStateFlow()

    /** Connections that can be chosen as the jump host for the connection being edited. */
    val jumpCandidates: StateFlow<List<ConnectionEntity>> = combine(
        connectionDao.getAllConnections(),
        _editState.map { it.id }.distinctUntilChanged()
    ) { all, editingId -> JumpHostRules.candidates(all, editingId) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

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
                    jumpHostId = connection.jumpHostId,
                    group = connection.groupName.orEmpty(),
                    tags = ConnectionGroups.tagsForEditing(connection.tags),
                    forwards = portForwardDao.forConnection(connection.id).map { it.toRule() },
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
    fun updateEditField(field: ConnectionEditField, value: Any?) {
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
                ConnectionEditField.JUMP_HOST -> state.copy(jumpHostId = value as Long?)
                ConnectionEditField.GROUP -> state.copy(group = (value as String).take(ConnectionGroups.MAX_GROUP))
                ConnectionEditField.TAGS -> state.copy(tags = (value as String).take(200))
            }
        }
    }

    /** Adds a port forward to the form. Returns a problem to show the user, or null when it was added. */
    fun addForward(rule: ForwardRule): String? {
        val problem = ForwardRules.validateAll(_editState.value.forwards + rule)
        if (problem == null) _editState.update { it.copy(forwards = it.forwards + rule) }
        return problem
    }

    fun removeForward(index: Int) {
        _editState.update { state ->
            state.copy(forwards = state.forwards.filterIndexed { i, _ -> i != index })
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

        ForwardRules.validateAll(state.forwards)?.let {
            _dialogState.value = ConnectionDialogState.ValidationError(it)
            return
        }

        viewModelScope.launch {
            val existing = if (state.isEditing) connectionDao.getConnectionById(state.id) else null
            AgentForwardingRules.problem(state.authType, state.useAgentForwarding)?.let {
                _dialogState.value = ConnectionDialogState.ValidationError(it)
                return@launch
            }
            val jumpProblem = JumpHostRules.problem(
                editingId = state.id,
                isEditing = state.isEditing,
                jumpHostId = state.jumpHostId,
                chosen = state.jumpHostId?.let { connectionDao.getConnectionById(it) },
                usedAsJumpByOthers = state.isEditing && connectionDao.countUsingAsJump(state.id) > 0
            )
            if (jumpProblem != null) {
                _dialogState.value = ConnectionDialogState.ValidationError(jumpProblem)
                return@launch
            }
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
                jumpHostId = state.jumpHostId,
                groupName = ConnectionGroups.normalizeGroup(state.group),
                tags = ConnectionGroups.encodeTags(ConnectionGroups.parseTags(state.tags)),
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                lastUsedAt = existing?.lastUsedAt,
                sortOrder = existing?.sortOrder ?: 0
            )

            val savedId = if (state.isEditing) {
                connectionDao.update(entity)
                entity.id
            } else {
                connectionDao.insert(entity)
            }
            portForwardDao.replaceForConnection(savedId, state.forwards.map { PortForwardEntity.from(savedId, it) })
            // An open session keeps the old settings; the next connection picks up the new ones.

            _dialogState.value = ConnectionDialogState.Saved
        }
    }

    /**
     * Deletes a connection.
     */
    fun deleteConnection(connectionId: Long) {
        viewModelScope.launch {
            registry.close(connectionId)
            connectionDao.clearJumpHost(connectionId)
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
    KEY_PASSPHRASE, AGENT_FORWARDING, COMPRESSION, TIMEOUT, KEEPALIVE, JUMP_HOST, GROUP, TAGS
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
    val jumpHostId: Long? = null,
    val group: String = "",
    val tags: String = "",
    val forwards: List<ForwardRule> = emptyList(),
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
