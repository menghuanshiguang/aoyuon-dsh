package io.aoyuon.dsh.remote

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * The phone's side of `docs/04`: just enough JSON-RPC to call the PC's tools.
 *
 * This module deliberately knows nothing about Android. `docs/17` fixed the names, the shapes and the
 * five error codes; everything here is a transcription of that, so when the server changes a field
 * there is exactly one file to change on this side.
 */

/**
 * The operator method from `docs/04 §六`, which is deliberately **not** a tool: it never appears in
 * `tools/list`, so a phone cannot discover it, and only the operator's token may call it. A device
 * that could revoke itself would also be able to revoke someone else.
 */
const val REVOKE_METHOD = "aoyuon.revokeToken"

/** The tool names from `docs/17 §二`. Changing one of these changes the contract, not a detail. */
object RelayTools {
    const val FS_WRITE = "fs.write"
    const val FS_READ = "fs.read"
    const val SHELL_EXEC = "shell.exec"

    /** M4-R3: the PC renders, the phone displays. Nothing here runs on the phone. */
    const val GPU_INFO = "gpu.info"
    const val GPU_IMAGE = "gpu.image"

    val all = listOf(FS_WRITE, FS_READ, SHELL_EXEC, GPU_INFO, GPU_IMAGE)
}

/** The five codes from `docs/17 §三`, plus the filesystem errnos the server passes through. */
object RelayCodes {
    const val UNAUTHORIZED = "UNAUTHORIZED"
    const val TOOL_NOT_ALLOWED = "TOOL_NOT_ALLOWED"
    const val PATH_OUTSIDE_WORKSPACE = "PATH_OUTSIDE_WORKSPACE"
    const val TIMEOUT = "TIMEOUT"
    const val RELAY_OFFLINE = "RELAY_OFFLINE"
    const val NO_SUCH_FILE = "ENOENT"
    const val JSON_RPC_ERROR = "JSON_RPC_ERROR"
}

/**
 * What came back from one `tools/call`.
 *
 * `errorCode` is populated from the server's `isError: true` envelope, which is how `docs/17 §三` says
 * a refusal arrives: a normal JSON-RPC result whose payload is `{code, message}`. A refusal is not a
 * transport failure, and conflating the two would make "revoked" look like "the PC died".
 */
data class RelayResult(
    val payload: JsonObject? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
) {
    val ok: Boolean get() = errorCode == null

    fun string(key: String): String? = payload?.get(key).asString()
    fun int(key: String): Int? = payload?.get(key).asString()?.toIntOrNull()

    /**
     * The payload as plain strings. `:domain` sits between this module and the screen, and it must not
     * have to know the JSON types to show a `git status` result, so the conversion happens here.
     */
    fun fields(): Map<String, String> = payload
        ?.mapNotNull { (key, value) ->
            val primitive = value as? JsonPrimitive ?: return@mapNotNull null
            if (primitive is JsonNull) null else key to primitive.content
        }
        ?.toMap()
        .orEmpty()

    /** True when the PC refused because the token is not, or no longer, valid - the R1-4 case. */
    val revoked: Boolean get() = errorCode == RelayCodes.UNAUTHORIZED
}

/** A JSON-RPC request as it goes on the wire. */
@Serializable
data class RelayRequest(
    val jsonrpc: String = "2.0",
    val id: Long,
    val method: String,
    val params: JsonObject,
)

private fun JsonElement?.asString(): String? =
    (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content

private val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

/**
 * Builds and parses the frames. Kept apart from any transport so the same bytes are testable without a
 * socket, and so `stdio` today and `ws` in M4-B cannot drift into two different encodings.
 */
object RelayProtocol {

    fun toolsCall(id: Long, tool: String, arguments: Map<String, String>, token: String): String =
        toolsCall(id, tool, buildJsonObject { arguments.forEach { (key, value) -> put(key, value) } }, token)

    /**
     * The same frame with typed arguments. `gpu.image` carries width, height, steps and seed, and
     * ComfyUI validates the graph's input types: sending `"512"` where it wants `512` is a rejected
     * graph, not a lenient coercion.
     */
    fun toolsCall(id: Long, tool: String, arguments: JsonObject, token: String): String {
        val params = buildJsonObject {
            put("name", tool)
            put("arguments", arguments)
            // docs/04 §六: the token travels with the call, never in a URL and never in a log line.
            putJsonObject("_meta") { put("token", token) }
        }
        return json.encodeToString(
            RelayRequest.serializer(),
            RelayRequest(id = id, method = "tools/call", params = params),
        )
    }

    fun writeRequest(id: Long, path: String, content: String, token: String): String =
        toolsCall(id, RelayTools.FS_WRITE, mapOf("path" to path, "content" to content), token)

    fun readRequest(id: Long, path: String, token: String): String =
        toolsCall(id, RelayTools.FS_READ, mapOf("path" to path), token)

    fun shellRequest(id: Long, cmd: String, token: String): String =
        toolsCall(id, RelayTools.SHELL_EXEC, mapOf("cmd" to cmd), token)

    fun gpuInfoRequest(id: Long, token: String): String =
        toolsCall(id, RelayTools.GPU_INFO, buildJsonObject { }, token)

    fun gpuImageRequest(
        id: Long,
        prompt: String,
        width: Int,
        height: Int,
        steps: Int,
        seed: Long,
        token: String,
    ): String = toolsCall(
        id,
        RelayTools.GPU_IMAGE,
        buildJsonObject {
            put("prompt", prompt)
            put("width", width)
            put("height", height)
            put("steps", steps)
            put("seed", seed)
        },
        token,
    )

    /**
     * The revoke frame. `token` is the one being dropped, `_meta.token` is the operator's.
     *
     * The reply is a plain result, not a tool envelope: `{revoked, remaining}`. [parseResponse] falls
     * back to the result object itself when there is no `content` array, so this shape and a tool
     * call parse through the same path instead of needing a second parser.
     */
    fun revokeRequest(id: Long, revokeThis: String, operatorToken: String): String {
        val params = buildJsonObject {
            put("token", revokeThis)
            putJsonObject("_meta") { put("token", operatorToken) }
        }
        return json.encodeToString(
            RelayRequest.serializer(),
            RelayRequest(id = id, method = REVOKE_METHOD, params = params),
        )
    }

    /**
     * Parses one line of the server's stream.
     *
     * A JSON-RPC `error` member is a transport-level failure (unknown method, unparseable request);
     * a tool refusal arrives inside `result` and is unpacked into `errorCode`.
     */
    fun parseResponse(line: String): RelayResult {
        val root = json.parseToJsonElement(line).jsonObject

        root["error"]?.let { error ->
            val message = (error as? JsonObject)?.get("message").asString() ?: "json-rpc error"
            return RelayResult(errorCode = RelayCodes.JSON_RPC_ERROR, errorMessage = message)
        }

        val result = root["result"] as? JsonObject ?: return RelayResult()
        val isError = (result["isError"] as? JsonPrimitive)?.content?.toBooleanStrictOrNull() ?: false
        val content = result["content"] as? JsonArray
        // `aoyuon.revokeToken` answers with plain fields, not a tool envelope.
        if (content == null && !isError) return RelayResult(payload = result)
        val text = (content?.firstOrNull() as? JsonObject)
            ?.get("text")
            .asString()
        val body = text?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }

        if (isError) {
            return RelayResult(
                errorCode = body?.get("code").asString(),
                errorMessage = body?.get("message").asString(),
            )
        }
        return RelayResult(payload = body)
    }
}
