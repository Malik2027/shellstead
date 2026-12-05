package com.shellstead.ssh

import com.jcraft.jsch.ChannelDirectTCPIP
import com.jcraft.jsch.Session
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger

/**
 * Minimal SOCKS5 proxy (CONNECT only, no authentication) whose connections leave through the
 * SSH server, like `ssh -D`. Domain names are resolved by the server, so lookups don't leak.
 * Only ever bind it to a loopback address.
 */
class Socks5Server(
    private val session: Session,
    private val bindHost: String,
    private val bindPort: Int,
    private val connectTimeoutMillis: Int = 10_000,
    private val maxClients: Int = 64
) {
    private var server: ServerSocket? = null
    private val active = AtomicInteger()
    private val sockets = java.util.Collections.synchronizedSet(mutableSetOf<Socket>())

    @Volatile
    private var closed = false

    /** The port actually bound (useful when [bindPort] is 0). */
    val port: Int get() = server?.localPort ?: -1

    fun start() {
        require(ForwardRules.isLoopback(bindHost)) { "SOCKS proxy may only listen on loopback" }
        val s = ServerSocket(bindPort, 50, InetAddress.getByName(bindHost))
        server = s
        Thread({
            while (!closed) {
                val client = try {
                    s.accept()
                } catch (_: IOException) {
                    break
                }
                if (active.get() >= maxClients) {
                    runCatching { client.close() }
                    continue
                }
                active.incrementAndGet()
                sockets.add(client)
                Thread({
                    try {
                        handle(client)
                    } catch (_: Exception) {
                    } finally {
                        sockets.remove(client)
                        runCatching { client.close() }
                        active.decrementAndGet()
                    }
                }, "socks-client").apply { isDaemon = true }.start()
            }
        }, "socks-accept").apply { isDaemon = true }.start()
    }

    fun close() {
        closed = true
        runCatching { server?.close() }
        synchronized(sockets) { sockets.toList() }.forEach { runCatching { it.close() } }
    }

    private fun handle(client: Socket) {
        client.soTimeout = HANDSHAKE_TIMEOUT_MILLIS
        val input = DataInputStream(client.getInputStream())
        val output = client.getOutputStream()

        if (input.readUnsignedByte() != 5) return
        val methods = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
        if (0.toByte() !in methods) {
            output.write(byteArrayOf(5, 0xFF.toByte()))
            return
        }
        output.write(byteArrayOf(5, 0))

        if (input.readUnsignedByte() != 5) return
        val command = input.readUnsignedByte()
        input.readUnsignedByte() // reserved
        val host = when (input.readUnsignedByte()) {
            1 -> ByteArray(4).also { input.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
            4 -> ByteArray(16).also { input.readFully(it) }.let { InetAddress.getByAddress(it).hostAddress }
            3 -> {
                val bytes = ByteArray(input.readUnsignedByte()).also { input.readFully(it) }
                String(bytes, Charsets.US_ASCII)
            }
            else -> return reply(output, REPLY_ADDRESS_UNSUPPORTED)
        }
        val port = input.readUnsignedShort()
        if (command != 1) return reply(output, REPLY_COMMAND_UNSUPPORTED)
        if (host.isEmpty() || host.any { it.code < 0x21 || it.code > 0x7e }) return reply(output, REPLY_GENERAL_FAILURE)

        val channel = try {
            (session.openChannel("direct-tcpip") as ChannelDirectTCPIP).also {
                it.setHost(host)
                it.setPort(port)
            }
        } catch (_: Exception) {
            return reply(output, REPLY_GENERAL_FAILURE)
        }
        val remoteIn: InputStream
        val remoteOut: OutputStream
        try {
            remoteIn = channel.inputStream
            remoteOut = channel.outputStream
            channel.connect(connectTimeoutMillis)
        } catch (_: Exception) {
            runCatching { channel.disconnect() }
            return reply(output, REPLY_CONNECTION_REFUSED)
        }

        reply(output, REPLY_SUCCEEDED)
        client.soTimeout = 0
        try {
            val upstream = Thread({
                try {
                    pump(client.getInputStream(), remoteOut)
                } finally {
                    runCatching { channel.disconnect() }
                }
            }, "socks-up").apply { isDaemon = true }
            upstream.start()
            pump(remoteIn, output)
        } finally {
            runCatching { channel.disconnect() }
            runCatching { client.close() }
        }
    }

    private fun pump(from: InputStream, to: OutputStream) {
        val buffer = ByteArray(8192)
        try {
            while (true) {
                val n = from.read(buffer)
                if (n < 0) break
                to.write(buffer, 0, n)
                to.flush()
            }
        } catch (_: IOException) {
        }
    }

    private fun reply(output: OutputStream, code: Int) {
        output.write(byteArrayOf(5, code.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
        output.flush()
    }

    private companion object {
        const val HANDSHAKE_TIMEOUT_MILLIS = 10_000
        const val REPLY_SUCCEEDED = 0
        const val REPLY_GENERAL_FAILURE = 1
        const val REPLY_CONNECTION_REFUSED = 5
        const val REPLY_COMMAND_UNSUPPORTED = 7
        const val REPLY_ADDRESS_UNSUPPORTED = 8
    }
}
