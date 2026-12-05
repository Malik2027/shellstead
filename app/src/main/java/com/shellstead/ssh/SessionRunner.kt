package com.shellstead.ssh

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

sealed class RunnerState {
    data object Idle : RunnerState()
    data object Connecting : RunnerState()
    data object Connected : RunnerState()
    data class Reconnecting(val attempt: Int, val retryInMillis: Long) : RunnerState()

    /** The remote shell exited normally; nothing to reconnect. */
    data object Ended : RunnerState()

    /** The user closed the session. */
    data object Stopped : RunnerState()
    data class Failed(val message: String, val cause: Throwable?) : RunnerState()
}

/**
 * Keeps one SSH shell alive: connects, streams output, and reconnects with backoff when the
 * transport drops. A shell that exits normally, a user close, and unrecoverable errors
 * (bad credentials, changed host key) end the session instead of looping.
 */
class SessionRunner(
    private val scope: CoroutineScope,
    private val policy: ReconnectPolicy,
    private val connectOnce: suspend () -> Result<SshConnection>,
    private val onOutput: (ByteArray) -> Unit,
    private val onNotice: (String) -> Unit = {}
) {
    private val _state = MutableStateFlow<RunnerState>(RunnerState.Idle)
    val state: StateFlow<RunnerState> = _state.asStateFlow()

    private val kick = Channel<Unit>(Channel.CONFLATED)

    @Volatile
    private var current: SshConnection? = null

    @Volatile
    private var stopped = false

    @Volatile
    private var lastSize: Pair<Int, Int>? = null

    private var job: Job? = null

    fun start() {
        check(job == null) { "already started" }
        job = scope.launch(Dispatchers.IO) { run() }
    }

    private suspend fun run() {
        var failures = 0
        var everConnected = false

        while (!stopped) {
            if (failures > 0) {
                val delay = policy.delayMillis(failures)
                kick.tryReceive()
                _state.value = RunnerState.Reconnecting(failures, delay)
                onNotice("Connection lost. Reconnecting (attempt $failures of ${policy.maxAttempts})...")
                withTimeoutOrNull(delay) { kick.receive() }
                if (stopped) break
            } else {
                _state.value = RunnerState.Connecting
            }

            val result = connectOnce()
            if (stopped) {
                result.getOrNull()?.disconnect()
                break
            }

            val connection = result.getOrNull()
            if (connection == null) {
                val error = result.exceptionOrNull() ?: IllegalStateException("Connection failed")
                if (!everConnected || !policy.shouldRetry(error, failures)) {
                    _state.value = RunnerState.Failed(error.message ?: "Connection failed", error)
                    return
                }
                failures++
                continue
            }

            everConnected = true
            failures = 0
            current = connection
            lastSize?.let { (w, h) -> connection.resizeTerminal(w, h) }
            _state.value = RunnerState.Connected

            connection.observeOutput().collect { onOutput(it) }
            current = null

            when (connection.closeReason) {
                CloseReason.USER -> break
                CloseReason.REMOTE_EXIT -> {
                    _state.value = RunnerState.Ended
                    return
                }
                else -> failures = 1
            }
        }
        _state.value = RunnerState.Stopped
    }

    suspend fun send(data: ByteArray) {
        try {
            current?.sendData(data)
        } catch (_: Exception) {
            // the connection is going away; the reconnect loop will take over
        }
    }

    fun resize(width: Int, height: Int) {
        lastSize = width to height
        current?.resizeTerminal(width, height)
    }

    /** Skips the current backoff wait, for example when the network comes back. */
    fun retryNow() {
        kick.trySend(Unit)
    }

    fun stop() {
        stopped = true
        kick.trySend(Unit)
        current?.disconnect()
        _state.value = RunnerState.Stopped
        job?.cancel()
    }
}
