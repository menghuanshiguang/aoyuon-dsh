package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.RemoteMethod
import io.aoyuon.dsh.protocol.RemoteMode
import io.aoyuon.dsh.protocol.RemoteParameter
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * The engine's timer surface. Results stay raw JSON: the union types are for the host's own UI,
 * and the app only needs confirmation plus the pending count.
 */
class ScheduleTasks(private val connection: LocalEngineConnection) {

    fun createEvery(prompt: String, everySeconds: Long = 60) {
        val args = buildJsonObject {
            put(
                "request",
                buildJsonObject {
                    put("title", "每分钟提醒")
                    put("prompt", prompt)
                    put(
                        "timing",
                        buildJsonObject {
                            put("kind", "every")
                            put("every_seconds", everySeconds)
                        },
                    )
                },
            )
        }
        connection.invoke(CREATE, args)
    }

    fun list(): JsonElement = connection.invoke(
        LIST,
        kotlinx.serialization.json.buildJsonObject { put("request", kotlinx.serialization.json.buildJsonObject { put("limit", 20) }) },
    )

    /** The engine's task list as text, so the UI module does not need kotlinx.serialization. */
    fun listRaw(): String = list().toString()

    private companion object {
        val CREATE = RemoteMethod<JsonElement>(
            name = "schedule/create",
            mode = RemoteMode.UNARY,
            parameters = listOf(RemoteParameter("request", "json", false)),
            opaqueResult = true,
            resultSerializer = JsonElement.serializer(),
        )
        val LIST = RemoteMethod<JsonElement>(
            name = "schedule/list",
            mode = RemoteMode.UNARY,
            parameters = emptyList(),
            opaqueResult = true,
            resultSerializer = JsonElement.serializer(),
        )
    }
}
