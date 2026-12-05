package com.shellstead.ssh

import android.util.Log
import com.jcraft.jsch.ChannelShell
import com.jcraft.jsch.JSch
import com.jcraft.jsch.JSchException
import com.jcraft.jsch.Session
import com.shellstead.data.AuthType
import com.shellstead.data.ConnectionEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedSendChannelException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Properties
import java.util.concurrent.atomic.AtomicBoolean

/**
 * An active SSH connection with an interactive shell channel.
 *
 * Credentials are kept in separate parameters: [password] for password auth,
 * [privateKeyPem] (already decrypted) plus optional [keyPassphrase] for key auth.
 */
enum class CloseReason {
    /** [SshConnection.disconnect] was called. */
    USER,

    /** The remote shell exited normally (for example the user typed `exit`). */
    REMOTE_EXIT,

    /** The transport died without the shell exiting: network loss, server restart, keepalive timeout. */
    DROPPED
}

/** Secrets for one server: a [password], or an already-decrypted [privateKeyPem] with its optional [keyPassphrase]. */
class Credentials(
    val password: String? = null,
    val privateKeyPem: String? = null,
    val keyPassphrase: String? = null
)

/** A server to tunnel through before reaching the real target (ssh -J). */
class JumpSpec(val connection: ConnectionEntity, val credentials: Credentials)

/** The jump host could not be reached or refused us; [cause] says why. */
class JumpHostException(val hostName: String, cause: Throwable) :
    Exception("Jump host \"$hostName\": ${cause.message}", cause)

class SshConnection(
    private val connection: ConnectionEntity,
    private val hostKeyVerifier: HostKeyVerifier,
    private val privateKeyPem: String? = null,
    private val keyPassphrase: String? = null,
    private val password: String? = null,
    private val jump: JumpSpec? = null,
    private val forwards: List<ForwardRule> = emptyList()
) {
    companion object {
        private const val TAG = "SshConnection"
        private const val BUFFER_SIZE = 8192
        private const val EXIT_STATUS_WAIT_MILLIS = 500

        /** Max in-flight chunks between the socket reader and the consumer (~512 KB); the reader suspends beyond it. */
        private const val OUTPUT_CAPACITY = 64
    }

    private var session: Session? = null
    private var jumpSession: Session? = null
    private var forwarder: PortForwarder? = null

    /** One message per port forward that could not be started; the shell still works. */
    @Volatile
    var forwardFailures: List<String> = emptyList()
        private set
    private var channel: ChannelShell? = null

    private val outputChannel = Channel<ByteArray>(OUTPUT_CAPACITY)
    private val inputQueue = Channel<ByteArray>(Channel.BUFFERED)

    private val _isConnected = AtomicBoolean(false)
    val isConnected: Boolean get() = _isConnected.get()

    @Volatile
    private var terminalWidth: Int = 80

    @Volatile
    private var terminalHeight: Int = 24

    private var ioJob: Job? = null

    @Volatile
    private var userRequestedClose = false

    /** Why the connection ended; set before [observeOutput] completes. */
    @Volatile
    var closeReason: CloseReason? = null
        private set

    suspend fun connect(scope: CoroutineScope): Result<Unit> = withContext(Dispatchers.IO) {
        hostKeyVerifier.resetFailure()
        var watchdog: Job? = null
        try {
            require(jump == null || (jump.connection.jumpHostId == null && jump.connection.id != connection.id)) {
                "A jump host cannot itself use a jump host"
            }

            var proxy: JumpProxy? = null
            if (jump != null) {
                val hop = try {
                    openSession(jump.connection, jump.credentials, hostKeyVerifier).also { jumpSession = it }
                } catch (e: IllegalArgumentException) {
                    throw JumpHostException(jump.connection.name, e)
                }
                try {
                    hop.connect(jump.connection.connectionTimeout)
                } catch (e: Exception) {
                    throw JumpHostException(jump.connection.name, e)
                }
                proxy = JumpProxy(hop)
            }

            val session = openSession(connection, Credentials(password, privateKeyPem, keyPassphrase), hostKeyVerifier)
                .also { this@SshConnection.session = it }
            if (proxy != null) {
                session.setProxy(proxy)
                // A stalled tunnel gives JSch nothing to time out on; cut the jump session to unblock it.
                val hop = jumpSession
                watchdog = scope.launch(Dispatchers.IO) {
                    kotlinx.coroutines.delay(connection.connectionTimeout.toLong() + 5_000)
                    runCatching { hop?.disconnect() }
                }
            }
            session.connect(connection.connectionTimeout)
            watchdog?.cancel()
            Log.d(TAG, "SSH session connected to ${connection.host}:${connection.port}")

            val shell = (session.openChannel("shell") as ChannelShell).also { channel = it }
            shell.setPtyType("xterm-256color")
            shell.setPtySize(terminalWidth, terminalHeight, 0, 0)
            shell.setEnv("TERM", "xterm-256color")
            shell.setEnv("LANG", "en_US.UTF-8")
            shell.setAgentForwarding(
                AgentForwardingRules.shouldForward(connection.useAgentForwarding, connection.authType, privateKeyPem != null)
            )

            val inputStream = shell.inputStream
            val outputStream = shell.outputStream

            shell.connect(connection.connectionTimeout)
            _isConnected.set(true)
            Log.d(TAG, "Shell channel opened")

            if (forwards.isNotEmpty()) {
                forwarder = PortForwarder(session).also { forwardFailures = it.apply(forwards) }
            }

            ioJob = startIoLoop(scope, inputStream, outputStream)
            Result.success(Unit)
        } catch (e: Exception) {
            watchdog?.cancel()
            Log.e(TAG, "SSH connection failed: ${e.message}")
            cleanup()
            val hostKeyFailure = hostKeyVerifier.lastFailure
            val root = if (e is JumpHostException) e.cause else e
            Result.failure(if (root is JSchException && hostKeyFailure != null) hostKeyFailure else e)
        }
    }

    /** Builds an unconnected session for [entity] with its keys loaded and the algorithm policy applied. */
    private fun openSession(entity: ConnectionEntity, creds: Credentials, verifier: HostKeyVerifier): Session {
        val jsch = JSch()
        jsch.setHostKeyRepository(verifier)

        if (entity.authType == AuthType.KEY) {
            val pem = creds.privateKeyPem ?: throw IllegalArgumentException("Private key required for key auth")
            try {
                jsch.addIdentity(
                    "shellstead-key",
                    pem.toByteArray(Charsets.UTF_8),
                    null,
                    creds.keyPassphrase?.toByteArray(Charsets.UTF_8)
                )
            } catch (e: OutOfMemoryError) {
                // JSch parses garbage after decrypting with a wrong passphrase and may try a huge allocation.
                throw IllegalArgumentException("Could not unlock the SSH key. Check the passphrase.")
            } catch (e: JSchException) {
                throw IllegalArgumentException(
                    "Could not load the SSH key (${e.message}). If it is passphrase-protected, check the passphrase."
                )
            }
        }

        val session = jsch.getSession(entity.username, entity.host, entity.port)
        val config = Properties()
        config["StrictHostKeyChecking"] = "yes"
        config["PreferredAuthentications"] = when (entity.authType) {
            AuthType.KEY -> "publickey"
            AuthType.PASSWORD -> "password"
            AuthType.AGENT -> throw IllegalArgumentException("Agent authentication is not supported")
        }
        SshAlgorithms.applyTo(config)
        if (entity.useCompression) {
            config["compression.s2c"] = "zlib@openssh.com,none"
            config["compression.c2s"] = "zlib@openssh.com,none"
        }
        session.setConfig(config)

        if (entity.authType == AuthType.PASSWORD) {
            session.setPassword(creds.password)
        }

        session.setTimeout(entity.connectionTimeout)
        session.setServerAliveInterval(entity.keepAliveInterval * 1000)
        session.setServerAliveCountMax(3)
        return session
    }

    private fun startIoLoop(
        scope: CoroutineScope,
        inputStream: InputStream,
        outputStream: OutputStream
    ): Job = scope.launch(Dispatchers.IO) {
        val shell = channel
        val transport = session
        val readJob = launch {
            val buffer = ByteArray(BUFFER_SIZE)
            try {
                while (isActive && _isConnected.get()) {
                    val len = inputStream.read(buffer)
                    if (len > 0) {
                        outputChannel.send(buffer.copyOf(len))
                    } else if (len < 0) {
                        break
                    }
                }
            } catch (e: IOException) {
                if (_isConnected.get()) Log.e(TAG, "Read error", e)
            } catch (_: ClosedSendChannelException) {
                // disconnected while delivering
            } finally {
                closeReason = when {
                    userRequestedClose -> CloseReason.USER
                    awaitExitStatus(shell, transport) -> CloseReason.REMOTE_EXIT
                    else -> CloseReason.DROPPED
                }
                _isConnected.set(false)
                outputChannel.close()
            }
        }

        val writeJob = launch {
            try {
                for (data in inputQueue) {
                    if (!_isConnected.get()) break
                    outputStream.write(data)
                    outputStream.flush()
                }
            } catch (e: IOException) {
                if (_isConnected.get()) Log.e(TAG, "Write error", e)
            } finally {
                _isConnected.set(false)
            }
        }

        readJob.join()
        writeJob.cancel()
    }

    /**
     * True if the shell reported an exit status. The status can arrive just after the channel
     * closes, so wait briefly, but only while the transport is still alive.
     */
    private fun awaitExitStatus(shell: ChannelShell?, transport: Session?): Boolean {
        if (shell == null) return false
        var waited = 0
        while (shell.exitStatus < 0 && transport?.isConnected == true && waited < EXIT_STATUS_WAIT_MILLIS) {
            Thread.sleep(25)
            waited += 25
        }
        return shell.exitStatus >= 0
    }

    /** Terminal output chunks; completes once the remote side closes or [disconnect] is called. */
    fun observeOutput(): Flow<ByteArray> = outputChannel.receiveAsFlow()

    suspend fun sendData(data: ByteArray) {
        inputQueue.send(data)
    }

    suspend fun sendCommand(command: String) {
        sendData(command.toByteArray(Charsets.UTF_8))
    }

    fun resizeTerminal(width: Int, height: Int) {
        terminalWidth = width
        terminalHeight = height
        channel?.setPtySize(width, height, 0, 0)
    }

    fun disconnect() {
        userRequestedClose = true
        ioJob?.cancel()
        cleanup()
    }

    private fun cleanup() {
        _isConnected.set(false)
        try {
            channel?.disconnect()
        } catch (_: Exception) {}
        forwarder?.close()
        try {
            session?.disconnect()
        } catch (_: Exception) {}
        try {
            jumpSession?.disconnect()
        } catch (_: Exception) {}
        forwarder = null
        channel = null
        session = null
        jumpSession = null
        outputChannel.close()
        inputQueue.close()
    }

    fun getSession(): Session? = session
}
