package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.ConnectionWire
import io.aoyuon.dsh.protocol.RemoteMethod
import java.io.Closeable
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString

internal data class MuxPacket(val text: String, val receivedNanos: Long)

internal class SessionMux : WebSocketListener() {
    val upgrade = CompletableFuture<Int>()
    private val frames = ArrayBlockingQueue<MuxPacket>(512)
    private val failure = AtomicReference<IOException?>()

    override fun onOpen(webSocket: WebSocket, response: Response) {
        upgrade.complete(response.code)
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        if (text.length > 1_048_576 || !frames.offer(MuxPacket(text, System.nanoTime()))) {
            fail(IOException("Local engine mux inbox overflow"))
            webSocket.cancel()
        }
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
        fail(IOException("Unexpected binary message on local engine mux"))
        webSocket.cancel()
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(1000, null)
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        fail(IOException("Local engine WebSocket closed ($code)"))
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        fail(IOException("Local engine WebSocket failed", t))
    }

    fun next(deadlineNanos: Long): MuxPacket {
        while (true) {
            val remaining = deadlineNanos - System.nanoTime()
            if (remaining <= 0L) throw IOException("Timed out awaiting local engine stream")
            frames.poll()?.let { return it }
            failure.get()?.let { throw it }
            frames.poll(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS)?.let { return it }
        }
    }

    private fun fail(error: IOException) {
        failure.compareAndSet(null, error)
        upgrade.completeExceptionally(error)
    }
}

internal class LocalSessionTransport(
    private val client: OkHttpClient,
    private val request: (String) -> Request,
    private val socket: WebSocket,
    private val mux: SessionMux,
) : Closeable {
    fun <R> call(method: RemoteMethod<R>, args: JsonObject): R {
        val id = UUID.randomUUID().toString()
        val body = ConnectionWire.unaryRequest(id, method, args).toRequestBody("application/json".toMediaType())
        val call = request("api/${method.name}").newBuilder().post(body).build()
        return client.newCall(call).execute().use { response ->
            if (response.code != 200) throw IOException("${method.name} HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("Missing ${method.name} body")
            // The plugin manager publishes no result schema and answers with every plugin it
            // knows; one answer crossed the old 256 KiB cap and the page showed "too large"
            // instead of a list. Four megabytes still bounds a runaway response on loopback.
            if (source.request(4_194_305)) throw IOException("${method.name} body is too large")
            ConnectionWire.unaryResponse(id, method, source.readUtf8())
        }
    }

    fun follow(method: RemoteMethod<*>, args: JsonObject): String {
        val id = UUID.randomUUID().toString()
        if (!socket.send(ConnectionWire.open(id, method, args))) throw IOException("Could not open session/follow")
        return id
    }

    fun next(id: String, deadlineNanos: Long): Pair<MuxPacket, JsonObject> {
        while (true) {
            val packet = mux.next(deadlineNanos)
            val item = ConnectionWire.streamItem(id, packet.text) ?: continue
            return packet to item
        }
    }

    fun cancel(id: String) {
        socket.send(ConnectionWire.cancel(id))
    }

    override fun close() {
        socket.close(1000, null)
    }
}
