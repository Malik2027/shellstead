package com.shellstead.ssh

import com.jcraft.jsch.JSchException

/** Exponential backoff plus a decision on which failures are worth retrying. */
class ReconnectPolicy(
    private val baseDelayMillis: Long = 1_000,
    private val maxDelayMillis: Long = 30_000,
    val maxAttempts: Int = 10
) {
    /** Delay before retry number [attempt] (1-based): base, 2x, 4x ... capped. */
    fun delayMillis(attempt: Int): Long {
        require(attempt >= 1)
        val shift = (attempt - 1).coerceAtMost(30)
        return (baseDelayMillis shl shift).coerceIn(0, maxDelayMillis)
    }

    fun shouldRetry(error: Throwable, attemptsMade: Int): Boolean =
        attemptsMade < maxAttempts && isRetriable(error)

    companion object {
        private val permanentJschMessages = listOf(
            "auth fail", "auth cancel", "userauth fail", "invalid privatekey",
            "hostkey has been changed", "reject hostkey", "algorithm negotiation fail"
        )

        /** False for problems that retrying cannot fix: bad credentials, host-key problems, bad configuration. */
        fun isRetriable(error: Throwable): Boolean {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth++ < 8) {
                when (current) {
                    is HostKeyException, is IllegalArgumentException, is IllegalStateException -> return false
                    is JSchException -> {
                        val message = current.message?.lowercase().orEmpty()
                        if (permanentJschMessages.any { message.contains(it) }) return false
                    }
                }
                current = current.cause
            }
            return true
        }
    }
}
