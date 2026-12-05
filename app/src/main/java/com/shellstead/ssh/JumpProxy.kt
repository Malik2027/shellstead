package com.shellstead.ssh

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Proxy
import com.jcraft.jsch.Session
import com.jcraft.jsch.SocketFactory
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

/**
 * Lets a JSch [Session] reach its server through an already-connected jump host: the TCP
 * connection is replaced by a `direct-tcpip` channel on the jump host's session. The target's
 * host key is still verified against its own name, not the jump host's.
 */
class JumpProxy(private val jumpSession: Session) : Proxy {
    private var channel: ChannelDirectTCPIP? = null
    private var input: InputStream? = null
    private var output: OutputStream? = null

    override fun connect(socketFactory: SocketFactory?, host: String, port: Int, timeout: Int) {
        val ch = jumpSession.openChannel("direct-tcpip") as ChannelDirectTCPIP
        ch.setHost(host)
        ch.setPort(port)
        input = ch.inputStream
        output = ch.outputStream
        try {
            ch.connect(if (timeout > 0) timeout else 10_000)
        } catch (e: Exception) {
            runCatching { ch.disconnect() }
            throw java.io.IOException(
                "the jump host could not open a connection to $host:$port " +
                    "(is the address right, and is TCP forwarding allowed on the jump host?)",
                e
            )
        }
        channel = ch
    }

    override fun getInputStream(): InputStream = input ?: error("not connected")
    override fun getOutputStream(): OutputStream = output ?: error("not connected")
    override fun getSocket(): Socket? = null

    override fun close() {
        runCatching { channel?.disconnect() }
        channel = null
    }
}
