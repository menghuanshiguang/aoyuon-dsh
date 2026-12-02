package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.ConnectionWire.requestArgs
import io.aoyuon.dsh.protocol.EngineHealth
import io.aoyuon.dsh.protocol.RemoteMethods
import io.aoyuon.dsh.protocol.SessionCreateContract
import io.aoyuon.dsh.protocol.SessionListContract
import io.aoyuon.dsh.protocol.WorkspaceFilesListContract
import io.aoyuon.dsh.protocol.RemoteMethod
import io.aoyuon.dsh.protocol.RemoteMode
import io.aoyuon.dsh.protocol.RemoteParameter
import io.aoyuon.dsh.protocol.WorkspaceFilesReadContract
import kotlinx.serialization.json.JsonElement
import java.io.Closeable
import java.io.IOException
import java.net.Proxy
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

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
    private val transport: LocalSessionTransport,
) : Closeable {
    private val started = AtomicBoolean()

    /** One fixture conversation per connection, off the UI thread. */
    @Throws(IOException::class, InterruptedException::class)
    fun runLiveConversation(observer: LiveConversationObserver): LiveConversationResult {
        check(started.compareAndSet(false, true)) { "A live conversation was already started" }
        return LiveConversation(transport, observer).run()
    }

    /**
     * One prompt round trip on a session that already exists: what the conversation page sends when
     * a person types. Returns once the turn ends, with the text the engine streamed back.
     */
    @Throws(IOException::class)
    fun sendPrompt(sessionId: String, prompt: String, observer: LiveConversationObserver): ConversationReply =
        PromptTurn(transport, observer, sessionId, prompt).run()

    /** Create one Session on the engine. No model turn happens; the id is the engine's own. */
    @Throws(IOException::class)
    fun createSession(): String = transport.call(
        SessionCreateContract.descriptor,
        requestArgs(Json.encodeToJsonElement(
            SessionCreateContract.RequestValue.Serializer,
            SessionCreateContract.RequestValue(),
        )),
    ).sessionId

    /**
     * The engine's own session rows. The descriptor publishes no result schema, so the value stays
     * raw here and only :domain decides how to read it.
     */
    @Throws(IOException::class)
    fun listSessions(): JsonElement {
        val request = Json.encodeToJsonElement(
            SessionListContract.RequestValue.Serializer,
            SessionListContract.RequestValue(),
        )
        return try {
            transport.call(SessionListContract.descriptor, requestArgs(request))
        } catch (rejected: IOException) {
            // The descriptor names this argument `_request`, while the envelope usually carries the
            // single object payload as `request`. Try the literal name before giving up.
            try {
                transport.call(SessionListContract.descriptor, buildJsonObject { put("_request", request) })
            } catch (literal: IOException) {
                throw rejected
            }
        }
    }

    /** One workspace listing for a session: the engine's workspaceFiles/list answer, as-is. */
    @Throws(IOException::class)
    fun listWorkspaceFiles(sessionId: String, path: String): WorkspaceFilesListContract.ResultValue =
        transport.call(
            WorkspaceFilesListContract.descriptor,
            buildJsonObject {
                put("workspaceFileScopeId", sessionId)
                put("path", path)
            },
        )

    /**
     * Calls any unary remote method whose schema the client does not model, keeping the answer as
     * raw JSON. Used for the schedule surface, whose result types are unions the app does not need.
     */
    @Throws(IOException::class)
    fun invoke(method: RemoteMethod<JsonElement>, args: kotlinx.serialization.json.JsonObject): JsonElement =
        transport.call(method, args)

    /** Typed call for contracts that do publish a result schema (speech, sessions, …). */
    fun <R> call(method: RemoteMethod<R>, args: kotlinx.serialization.json.JsonObject): R =
        transport.call(method, args)

    /** A bounded read of one workspace file: the engine's workspaceFiles/read answer, as-is. */
    @Throws(IOException::class)
    fun readWorkspaceFile(sessionId: String, path: String, limit: Int = 4000): WorkspaceFilesReadContract.ResultValue =
        transport.call(
            WorkspaceFilesReadContract.descriptor,
            buildJsonObject {
                put("workspaceFileScopeId", sessionId)
                put("path", path)
                put(
                    "range",
                    buildJsonObject {
                        put("limit", limit)
                    },
                )
            },
        )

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

        val mux = SessionMux()
        val requestForEndpoint = { path: String -> request(endpoint, path) }
        val socket = HTTP.newWebSocket(requestForEndpoint("api/remote.mux"), mux)
        var connected = false
        try {
            val status = mux.upgrade.get(5, TimeUnit.SECONDS)
            if (status != 101) throw IOException("Unexpected local engine WebSocket status $status")
            connected = true
            return LocalEngineConnection(health, status, LocalSessionTransport(HTTP, requestForEndpoint, socket, mux))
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
