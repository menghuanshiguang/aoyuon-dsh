package io.aoyuon.dsh.remote

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Where the bytes go. `docs/04 §五` wants `stdio | ws` behind one interface; the phone can never use
 * `stdio`, because that would mean spawning a process on the PC, so the transport that actually ships
 * for a device is a socket carrying the same newline-delimited frames.
 */
interface RelayTransport {
    /** Send one frame and return the next one. Blocking on purpose: the module has no coroutines. */
    fun exchange(frame: String): String

    fun close()
}

/** The PC is not answering. Distinct from a refusal: a refusal is a frame, this is an absent peer. */
class RelayOffline(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * A TCP transport over `java.net.Socket`.
 *
 * Two timeouts, and they answer different questions: a short connect timeout says "the PC is not
 * there" quickly instead of hanging a screen, and a longer read timeout says "the PC accepted this
 * call and then stopped" — which is a different failure and gets reported differently.
 */
class SocketRelayTransport private constructor(private val socket: Socket) : RelayTransport {

    private val writer: BufferedWriter =
        BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
    private val reader: BufferedReader =
        BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))

    override fun exchange(frame: String): String = synchronized(this) {
        try {
            writer.write(frame)
            writer.write("\n")
            writer.flush()
            reader.readLine() ?: throw RelayOffline("the relay closed the connection")
        } catch (offline: RelayOffline) {
            throw offline
        } catch (broken: IOException) {
            throw RelayOffline("relay socket failed: ${broken.javaClass.simpleName}", broken)
        }
    }

    override fun close() {
        runCatching { socket.close() }
    }

    companion object {
        const val DEFAULT_CONNECT_TIMEOUT_MS = 4_000
        const val DEFAULT_READ_TIMEOUT_MS = 30_000

        fun connect(
            host: String,
            port: Int,
            connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
            readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        ): SocketRelayTransport {
            val socket = Socket()
            try {
                socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
                socket.soTimeout = readTimeoutMs
                socket.tcpNoDelay = true
            } catch (unreachable: IOException) {
                runCatching { socket.close() }
                throw RelayOffline("cannot reach the relay at $host:$port", unreachable)
            }
            return SocketRelayTransport(socket)
        }
    }
}
