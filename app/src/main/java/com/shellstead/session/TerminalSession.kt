package com.shellstead.session

import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import com.shellstead.ssh.Credentials
import com.shellstead.ssh.ForwardRule
import com.shellstead.ssh.ForwardRules
import com.shellstead.ssh.HostKeyException
import com.shellstead.ssh.HostKeyPrompt
import com.shellstead.ssh.HostKeyVerifier
import com.shellstead.ssh.JumpHostException
import com.shellstead.ssh.JumpSpec
import com.shellstead.ssh.KnownHostStore
import com.shellstead.ssh.ReconnectPolicy
import com.shellstead.ssh.RunnerState
import com.shellstead.ssh.SessionRunner
import com.shellstead.ssh.SshConnection
import com.shellstead.ssh.SshSessionManager
import com.shellstead.terminal.ScreenSnapshot
import com.shellstead.terminal.TerminalEmulator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** A decrypted private key ready for use; [passphraseProtected] keys need a passphrase from the user. */
class UnlockedKey(val pem: String, val passphraseProtected: Boolean)

/**
 * One terminal tab: the emulator, the credentials needed to reconnect, and the prompts
 * (password, key passphrase, host key). Lives in [SessionRegistry], not in a screen, so it
 * survives navigation and keeps reconnecting in the background.
 */
class TerminalSession(
    val connection: ConnectionEntity,
    private val scope: CoroutineScope,
    private val sessionManager: SshSessionManager,
    private val knownHosts: KnownHostStore,
    private val keyLoader: suspend (keyId: Long) -> UnlockedKey?,
    private val policy: ReconnectPolicy = ReconnectPolicy(),
    private val jumpLoader: suspend (connectionId: Long) -> ConnectionEntity? = { null },
    private val forwardLoader: suspend (connectionId: Long) -> List<ForwardRule> = { emptyList() }
) {
    val emulator = TerminalEmulator()
    private val emulatorLock = Any()

    private val _screen = MutableStateFlow(ScreenSnapshot.EMPTY)
    val screen: StateFlow<ScreenSnapshot> = _screen.asStateFlow()

    private val base = MutableStateFlow<TerminalConnectionState>(TerminalConnectionState.Disconnected)
    private val hostKeyPrompt = MutableStateFlow<HostKeyPrompt?>(null)

    val state: StateFlow<TerminalConnectionState> = combine(base, hostKeyPrompt) { b, p ->
        if (p != null) TerminalConnectionState.ConfirmHostKey(p) else b
    }.stateIn(scope, SharingStarted.Eagerly, TerminalConnectionState.Disconnected)

    @Volatile
    private var password: String? = null

    @Volatile
    private var keyPassphrase: String? = null

    @Volatile
    private var jumpPassword: String? = null

    @Volatile
    private var jumpPassphrase: String? = null

    @Volatile
    var isClosed = false
        private set

    private var runner: SessionRunner? = null
    private var preparing = false
    private var pendingDecision: CompletableFuture<Boolean>? = null

    fun setPassword(value: String) {
        password = value
    }

    fun setKeyPassphrase(value: String) {
        keyPassphrase = value
    }

    fun setJumpPassword(value: String) {
        jumpPassword = value
    }

    fun setJumpPassphrase(value: String) {
        jumpPassphrase = value
    }

    /** Starts the session, or restarts it when it ended or failed. Does nothing while it is running. */
    fun startOrRestart() {
        synchronized(this) {
            if (isClosed || preparing) return
            val existing = runner
            if (existing != null) {
                val st = existing.state.value
                val finished = st is RunnerState.Failed || st is RunnerState.Ended || st is RunnerState.Stopped
                if (!finished) return
                runner = null
            }
            preparing = true
        }
        scope.launch {
            try {
                prepare()
            } finally {
                synchronized(this@TerminalSession) { preparing = false }
            }
        }
    }

    private suspend fun prepare() {
        base.value = TerminalConnectionState.Connecting
        var key: UnlockedKey? = null
        when (connection.authType) {
            AuthType.PASSWORD -> if (password.isNullOrEmpty()) {
                base.value = TerminalConnectionState.NeedPassword
                return
            }
            AuthType.KEY -> {
                key = try {
                    connection.keyId?.let { keyLoader(it) }
                } catch (e: Exception) {
                    base.value = TerminalConnectionState.Error("Could not read the SSH key: ${e.message}")
                    return
                }
                if (key == null) {
                    base.value = TerminalConnectionState.Error(
                        "The SSH key for this connection no longer exists. Edit the connection and select a key."
                    )
                    return
                }
                if (key.passphraseProtected && keyPassphrase.isNullOrEmpty()) {
                    base.value = TerminalConnectionState.NeedPassphrase
                    return
                }
            }
            AuthType.AGENT -> {
                base.value = TerminalConnectionState.Error("Agent authentication is not supported")
                return
            }
        }

        var jump: JumpSpec? = null
        val jumpId = connection.jumpHostId
        if (jumpId != null) {
            val hop = try {
                jumpLoader(jumpId)
            } catch (e: Exception) {
                base.value = TerminalConnectionState.Error("Could not read the jump host: ${e.message}")
                return
            }
            if (hop == null) {
                base.value = TerminalConnectionState.Error(
                    "The jump host for this connection no longer exists. Edit the connection and choose another."
                )
                return
            }
            if (hop.jumpHostId != null || hop.id == connection.id) {
                base.value = TerminalConnectionState.Error(
                    "\"${hop.name}\" cannot be used as a jump host because it uses a jump host itself."
                )
                return
            }
            val creds = when (hop.authType) {
                AuthType.PASSWORD -> {
                    if (jumpPassword.isNullOrEmpty()) {
                        base.value = TerminalConnectionState.NeedJumpPassword(hop.name)
                        return
                    }
                    Credentials(password = jumpPassword)
                }
                AuthType.KEY -> {
                    val hopKey = try {
                        hop.keyId?.let { keyLoader(it) }
                    } catch (e: Exception) {
                        base.value = TerminalConnectionState.Error("Could not read the jump host's SSH key: ${e.message}")
                        return
                    }
                    if (hopKey == null) {
                        base.value = TerminalConnectionState.Error(
                            "The SSH key for jump host \"${hop.name}\" no longer exists."
                        )
                        return
                    }
                    if (hopKey.passphraseProtected && jumpPassphrase.isNullOrEmpty()) {
                        base.value = TerminalConnectionState.NeedJumpPassphrase(hop.name)
                        return
                    }
                    Credentials(privateKeyPem = hopKey.pem, keyPassphrase = jumpPassphrase)
                }
                AuthType.AGENT -> {
                    base.value = TerminalConnectionState.Error("Agent authentication is not supported")
                    return
                }
            }
            jump = JumpSpec(hop, creds)
        }

        val forwards = try {
            forwardLoader(connection.id)
        } catch (e: Exception) {
            base.value = TerminalConnectionState.Error("Could not read the port forwards: ${e.message}")
            return
        }
        ForwardRules.validateAll(forwards)?.let {
            base.value = TerminalConnectionState.Error("Invalid port forward: $it")
            return
        }

        val newRunner = SessionRunner(
            scope = scope,
            policy = policy,
            connectOnce = { connectOnce(key, jump, forwards) },
            onOutput = ::handleOutput,
            onNotice = { handleOutput("\r\n\u001b[33m[Shellstead] $it\u001b[0m\r\n".toByteArray()) }
        )
        runner = newRunner
        scope.launch {
            newRunner.state.collect { st ->
                if (st is RunnerState.Ended) handleOutput("\r\n\u001b[33m[Shellstead] Session ended.\u001b[0m\r\n".toByteArray())
                base.value = when (st) {
                    RunnerState.Idle, RunnerState.Connecting -> TerminalConnectionState.Connecting
                    RunnerState.Connected -> TerminalConnectionState.Connected
                    is RunnerState.Reconnecting -> TerminalConnectionState.Reconnecting(st.attempt, st.retryInMillis)
                    RunnerState.Ended -> TerminalConnectionState.Ended
                    RunnerState.Stopped -> TerminalConnectionState.Disconnected
                    is RunnerState.Failed -> TerminalConnectionState.Error(st.message)
                }
            }
        }
        newRunner.start()
    }

    private suspend fun connectOnce(
        key: UnlockedKey?,
        jump: JumpSpec?,
        forwards: List<ForwardRule>
    ): Result<SshConnection> {
        val verifier = HostKeyVerifier(knownHosts, ::askUserToTrust)
        val credentials = when (connection.authType) {
            AuthType.KEY -> Credentials(privateKeyPem = key?.pem, keyPassphrase = keyPassphrase)
            else -> Credentials(password = password.orEmpty())
        }
        val ssh = try {
            sessionManager.open(connection, credentials, verifier, jump, forwards)
        } catch (e: Exception) {
            return Result.failure(e)
        }
        val result = ssh.connect(scope)
        val error = result.exceptionOrNull()
        if (error != null && error !is HostKeyException && !ReconnectPolicy.isRetriable(error)) {
            // Wrong password or passphrase: forget it so the next attempt asks again.
            if (error is JumpHostException) {
                jumpPassword = null
                jumpPassphrase = null
            } else {
                password = null
                keyPassphrase = null
            }
        }
        if (result.isSuccess) reportForwards(ssh, forwards)
        return result.map { ssh }
    }

    private fun reportForwards(ssh: SshConnection, forwards: List<ForwardRule>) {
        if (forwards.isEmpty()) return
        val failures = ssh.forwardFailures
        val active = forwards.size - failures.size
        val text = StringBuilder()
        if (active > 0) text.append("\r\n\u001b[32m[Shellstead] $active port forward${if (active == 1) "" else "s"} active.\u001b[0m")
        failures.forEach { text.append("\r\n\u001b[31m[Shellstead] Forward failed \u2013 $it\u001b[0m") }
        text.append("\r\n")
        handleOutput(text.toString().toByteArray())
    }

    // Runs on the SSH I/O thread inside JSch's host-key callback, so blocking here is intended.
    private fun askUserToTrust(prompt: HostKeyPrompt): Boolean {
        val decision = CompletableFuture<Boolean>()
        pendingDecision = decision
        hostKeyPrompt.value = prompt
        return try {
            decision.get(120, TimeUnit.SECONDS)
        } catch (e: Exception) {
            false
        } finally {
            pendingDecision = null
            hostKeyPrompt.value = null
        }
    }

    fun resolveHostKey(trust: Boolean) {
        pendingDecision?.complete(trust)
    }

    private fun handleOutput(data: ByteArray) {
        synchronized(emulatorLock) {
            emulator.processBytes(data)
            _screen.value = emulator.buffer.getFullContent()
        }
    }

    fun sendBytes(data: ByteArray) {
        scope.launch { runner?.send(data) }
    }

    fun sendText(text: String) = sendBytes(text.toByteArray(Charsets.UTF_8))

    fun resize(width: Int, height: Int) {
        synchronized(emulatorLock) { emulator.resize(width, height) }
        runner?.resize(width, height)
    }

    fun retryNow() {
        runner?.retryNow()
    }

    fun disconnect() {
        isClosed = true
        pendingDecision?.complete(false)
        runner?.stop()
        sessionManager.disconnect(connection.id)
        base.value = TerminalConnectionState.Disconnected
    }
}
