package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.RemoteMethod
import io.aoyuon.dsh.protocol.RemoteMode
import io.aoyuon.dsh.protocol.RemoteParameter
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** One timer the engine reports, flattened for the Bot page. */
data class ScheduleTaskView(
    val title: String,
    val status: String,
    val timing: String,
)

/**
 * The engine's timer surface. Results stay raw JSON: the union types are for the host's own UI,
 * and the app only needs confirmation plus the list the manager shows.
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

    /** `schedule/list` takes `{active?, limit?, offset?}` — no request wrapper. */
    fun list(activeOnly: Boolean = true): List<ScheduleTaskView> {
        val args = buildJsonObject {
            put("active", activeOnly)
            put("limit", 20)
        }
        return parseTasks(connection.invoke(LIST, args).toString())
    }

    companion object {
        /** The pure half of [list]: the manager's JSON in, the rows out. */
        fun parseTasks(raw: String): List<ScheduleTaskView> {
            val root = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return emptyList()
            val items = root["items"] as? kotlinx.serialization.json.JsonArray ?: return emptyList()
            return items.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val title = (obj["title"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                val status = (obj["status"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val timing = describeTiming(obj["timing"] as? JsonObject)
                ScheduleTaskView(title, status, timing)
            }
        }

        private fun describeTiming(timing: JsonObject?): String {
            if (timing == null) return ""
            fun num(key: String): String? = (timing[key] as? JsonPrimitive)?.contentOrNull
            return when (timing["kind"]?.jsonPrimitive?.contentOrNull) {
                "every" -> "每 ${num("every_seconds") ?: "?"} 秒"
                "after" -> "延迟 ${num("after_seconds") ?: "?"} 秒"
                "at" -> (num("at") ?: "?").let { "定时 $it" }
                "daily" -> "每天 ${num("time") ?: "?"}"
                "weekly" -> "每周 ${num("weekdays") ?: "?"} ${num("time") ?: ""}".trim()
                else -> timing["kind"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }
        }

        private val CREATE = RemoteMethod<kotlinx.serialization.json.JsonElement>(
            name = "schedule/create",
            mode = RemoteMode.UNARY,
            parameters = listOf(RemoteParameter("request", "json", false)),
            opaqueResult = true,
            resultSerializer = kotlinx.serialization.json.JsonElement.serializer(),
        )
        private val LIST = RemoteMethod<kotlinx.serialization.json.JsonElement>(
            name = "schedule/list",
            mode = RemoteMode.UNARY,
            parameters = listOf(
                RemoteParameter("active", "boolean", true),
                RemoteParameter("limit", "number", true),
                RemoteParameter("offset", "number", true),
            ),
            opaqueResult = true,
            resultSerializer = kotlinx.serialization.json.JsonElement.serializer(),
        )
    }
}
