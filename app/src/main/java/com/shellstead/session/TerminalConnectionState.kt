package com.shellstead.session

import com.shellstead.ssh.HostKeyPrompt

sealed class TerminalConnectionState {
    data object Disconnected : TerminalConnectionState()
    data object Connecting : TerminalConnectionState()
    data object Connected : TerminalConnectionState()
    data object NeedPassword : TerminalConnectionState()
    data object NeedPassphrase : TerminalConnectionState()

    /** The jump host (named [hostName]) needs its own password or key passphrase. */
    data class NeedJumpPassword(val hostName: String) : TerminalConnectionState()
    data class NeedJumpPassphrase(val hostName: String) : TerminalConnectionState()
    data class ConfirmHostKey(val prompt: HostKeyPrompt) : TerminalConnectionState()

    /** The transport dropped; the screen content stays visible while we retry. */
    data class Reconnecting(val attempt: Int, val retryInMillis: Long) : TerminalConnectionState()

    /** The remote shell exited normally. */
    data object Ended : TerminalConnectionState()
    data class Error(val message: String) : TerminalConnectionState()
}
