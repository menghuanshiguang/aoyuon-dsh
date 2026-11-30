package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.EngineHealth
import io.aoyuon.dsh.protocol.RemoteMethods
import java.io.Closeable
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** An in-process handoff from the local host. Never included in diagnostic messages. */
class LocalEngineEndpoint internal constructor(internal val port: Int, internal val cookie: String) {
    init {
        require(port in 1..65535) { "Invalid local engine port" }
        require(cookie.length <= 2048 && COOKIE.matches(cookie)) { "Invalid local engine credential" }
    }

    companion object {
        private val COOKIE = Regex("[A-Za-z0-9_-]+=[A-Za-z0-9_.-]+")

        @JvmStatic
        fun fromHost(port: Int, cookie: String): LocalEngineEndpoint = LocalEngineEndpoint(port, cookie)
    }
}

data class LocalEngineHealth(val status: Int, val clientHash: String, val engineHash: String)

class LocalContractMismatch internal constructor(val health: LocalEngineHealth) :
    IOException("Local engine descriptor hash does not match the client")

class LocalEngineConnection internal constructor(
    val health: LocalEngineHealth,
    val webSocketStatus: Int,
    private val transport: Closeable,
) : Closeable {
    override fun close() = transport.close()
}

/** Local-only client. The socket cannot be opened before the generated contract matches. */
class LocalEngineClient {
    @Throws(IOException::class, InterruptedException::class)
    fun connect(endpoint: LocalEngineEndpoint): LocalEngineConnection =
        connect(endpoint, RemoteMethods.DESCRIPTOR_HASH)

    /** Smoke-test a stale client against the same running host, through the normal connection gate. */
    @Throws(IOException::class, InterruptedException::class)
    fun verifyMismatchRejection(endpoint: LocalEngineEndpoint): LocalEngineHealth {
        val expected = RemoteMethods.DESCRIPTOR_HASH
        val different = (if (expected.first() == '0') '1' else '0') + expected.substring(1)
        val health = try {
            connect(endpoint, different).use { throw IOException("Expected the local contract gate to reject") }
        } catch (rejected: LocalContractMismatch) {
            rejected.health
        }
        check(health.engineHash == expected) { "Mismatch test did not reach the expected engine contract" }
        return health
    }

    private fun connect(endpoint: LocalEngineEndpoint, expected: String): LocalEngineConnection {
        val health = checkHealth(endpoint, expected)
        if (health.clientHash != health.engineHash) throw LocalContractMismatch(health)

        val upgrade = CompletableFuture<Int>()
        val socket = HTTP.newWebSocket(request(endpoint, "api/remote.mux"), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                upgrade.complete(response.code)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                upgrade.completeExceptionally(IOException("Local engine WebSocket upgrade failed", t))
            }
        })
        var connected = false
        try {
            val status = upgrade.get(5, TimeUnit.SECONDS)
            if (status != 101) throw IOException("Unexpected local engine WebSocket status $status")
            connected = true
            return LocalEngineConnection(health, status, Closeable { socket.close(1000, null) })
        } catch (failure: ExecutionException) {
            throw IOException("Local engine WebSocket upgrade failed", failure.cause)
        } catch (failure: TimeoutException) {
            throw IOException("Local engine WebSocket upgrade timed out", failure)
        } finally {
            if (!connected) socket.cancel()
        }
    }

    private fun checkHealth(endpoint: LocalEngineEndpoint, expected: String): LocalEngineHealth =
        HTTP.newCall(request(endpoint, "aoyuon/health")).execute().use { response ->
            if (response.code != 200) throw IOException("Local engine health HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("Missing local engine health body")
            if (source.request(4097)) throw IOException("Local engine health body is too large")
            val health = Json.decodeFromString(EngineHealth.serializer(), source.readUtf8())
            if (!SHA256.matches(health.descriptorHash)) throw IOException("Invalid local engine descriptor hash")
            LocalEngineHealth(response.code, expected, health.descriptorHash)
        }

    private fun request(endpoint: LocalEngineEndpoint, path: String): Request = Request.Builder()
        .url(HttpUrl.Builder().scheme("http").host("127.0.0.1").port(endpoint.port).addPathSegments(path).build())
        .header("Cookie", endpoint.cookie)
        .build()

    private companion object {
        val SHA256 = Regex("[0-9a-f]{64}")
        val HTTP = OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .callTimeout(5, TimeUnit.SECONDS)
            .build()
    }
}
