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
class SshConnection(
    private val connection: ConnectionEntity,
    private val hostKeyVerifier: HostKeyVerifier,
    private val privateKeyPem: String? = null,
    private val keyPassphrase: String? = null,
    private val password: String? = null
) {
    companion object {
        private const val TAG = "SshConnection"
        private const val BUFFER_SIZE = 8192

        /** Max in-flight chunks between the socket reader and the consumer (~512 KB); the reader suspends beyond it. */
        private const val OUTPUT_CAPACITY = 64
    }

    private var jsch: JSch? = null
    private var session: Session? = null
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

    suspend fun connect(scope: CoroutineScope): Result<Unit> = withContext(Dispatchers.IO) {
        hostKeyVerifier.resetFailure()
        try {
            val jsch = JSch().also { this@SshConnection.jsch = it }
            jsch.setHostKeyRepository(hostKeyVerifier)

            if (connection.authType == AuthType.KEY) {
                val pem = privateKeyPem ?: throw IllegalArgumentException("Private key required for key auth")
                jsch.addIdentity(
                    "shellstead-key",
                    pem.toByteArray(Charsets.UTF_8),
                    null,
                    keyPassphrase?.toByteArray(Charsets.UTF_8)
                )
            }

            val session = jsch.getSession(connection.username, connection.host, connection.port)
                .also { this@SshConnection.session = it }

            val config = Properties()
            config["StrictHostKeyChecking"] = "yes"
            config["PreferredAuthentications"] = when (connection.authType) {
                AuthType.KEY -> "publickey"
                AuthType.PASSWORD -> "password"
                AuthType.AGENT -> throw IllegalArgumentException("Agent authentication is not supported")
            }
            SshAlgorithms.applyTo(config)
            if (connection.useCompression) {
                config["compression.s2c"] = "zlib@openssh.com,none"
                config["compression.c2s"] = "zlib@openssh.com,none"
            }
            session.setConfig(config)

            if (connection.authType == AuthType.PASSWORD) {
                session.setPassword(password)
            }

            session.setTimeout(connection.connectionTimeout)
            session.setServerAliveInterval(connection.keepAliveInterval * 1000)
            session.setServerAliveCountMax(3)

            session.connect(connection.connectionTimeout)
            Log.d(TAG, "SSH session connected to ${connection.host}:${connection.port}")

            val shell = (session.openChannel("shell") as ChannelShell).also { channel = it }
            shell.setPtyType("xterm-256color")
            shell.setPtySize(terminalWidth, terminalHeight, 0, 0)
            shell.setEnv("TERM", "xterm-256color")
            shell.setEnv("LANG", "en_US.UTF-8")

            val inputStream = shell.inputStream
            val outputStream = shell.outputStream

            shell.connect(connection.connectionTimeout)
            _isConnected.set(true)
            Log.d(TAG, "Shell channel opened")

            ioJob = startIoLoop(scope, inputStream, outputStream)
            Result.success(Unit)
        } catch (e: Exception) {
            Log.e(TAG, "SSH connection failed: ${e.message}")
            cleanup()
            val hostKeyFailure = hostKeyVerifier.lastFailure
            Result.failure(if (e is JSchException && hostKeyFailure != null) hostKeyFailure else e)
        }
    }

    private fun startIoLoop(
        scope: CoroutineScope,
        inputStream: InputStream,
        outputStream: OutputStream
    ): Job = scope.launch(Dispatchers.IO) {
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
        ioJob?.cancel()
        cleanup()
    }

    private fun cleanup() {
        _isConnected.set(false)
        try {
            channel?.disconnect()
        } catch (_: Exception) {}
        try {
            session?.disconnect()
        } catch (_: Exception) {}
        channel = null
        session = null
        jsch = null
        outputChannel.close()
        inputQueue.close()
    }

    fun getSession(): Session? = session
}
