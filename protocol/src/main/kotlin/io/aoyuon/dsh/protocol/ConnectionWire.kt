package io.aoyuon.dsh.protocol

import java.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Connection RPC and Gateway mux envelopes; endpoint argument/result types are generated. */
object ConnectionWire {
    fun requestArgs(request: JsonElement): JsonObject = buildJsonObject { put("request", request) }

    fun unaryRequest(id: String, method: RemoteMethod<*>, args: JsonObject): String {
        require(method.mode == RemoteMode.UNARY)
        return buildJsonObject {
            put("type", "client-request")
            put("rpcId", id)
            put("method", method.name)
            put("payload", payload(args))
        }.toString()
    }

    fun <R> unaryResponse(id: String, method: RemoteMethod<R>, body: String): R {
        val envelope = objectOf(body)
        if (envelope["type"] != JsonPrimitive("server-response") || envelope["rpcId"] != JsonPrimitive(id)) {
            throw IOException("Uncorrelated ${method.name} response")
        }
        val result = envelope["result"] as? JsonObject ?: throw IOException("Missing ${method.name} result")
        if (result["ok"] != JsonPrimitive(true)) throw remoteFailure(method.name, result["error"])
        val value = result["value"] ?: throw IOException("Missing ${method.name} result value")
        return Json.decodeFromJsonElement(method.resultSerializer, value)
    }

    fun open(id: String, method: RemoteMethod<*>, args: JsonObject): String {
        require(method.mode == RemoteMode.STREAM)
        return buildJsonObject {
            put("type", "open")
            put("streamId", id)
            put("endpoint", method.name)
            put("payload", payload(args))
        }.toString()
    }

    fun cancel(id: String): String = buildJsonObject {
        put("type", "cancel")
        put("streamId", id)
    }.toString()

    fun streamItem(id: String, body: String): JsonObject? {
        val frame = objectOf(body)
        if (frame["streamId"] != JsonPrimitive(id)) return null
        return when (frame["type"]) {
            JsonPrimitive("item") -> frame["value"] as? JsonObject ?: throw IOException("Missing stream item")
            JsonPrimitive("error") -> throw remoteFailure("session/follow", frame["error"])
            JsonPrimitive("end") -> throw IOException("session/follow ended before the turn completed")
            else -> throw IOException("Unexpected session/follow frame")
        }
    }

    private fun payload(args: JsonObject): JsonObject = buildJsonObject { put("args", args) }

    private fun objectOf(body: String): JsonObject =
        Json.parseToJsonElement(body) as? JsonObject ?: throw IOException("Expected a Connection object")

    private fun remoteFailure(method: String, error: JsonElement?): IOException {
        val envelope = error as? JsonObject
        val code = (envelope?.get("code") as? JsonPrimitive)?.content
            ?.takeIf { Regex("[A-Za-z0-9_/-]{1,80}").matches(it) } ?: "unknown"
        val detail = (envelope?.get("message") as? JsonPrimitive)?.content?.take(200)
        return IOException(if (detail.isNullOrBlank()) "$method failed: $code" else "$method failed: $code ($detail)")
    }
}
