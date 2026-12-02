package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.PluginManagerListPluginsContract
import io.aoyuon.dsh.protocol.PluginManagerSetPluginEnabledContract
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** One row of the engine's plugin inventory. */
data class PluginEntry(
    val id: String,
    val title: String,
    val enabled: Boolean,
    val readOnly: Boolean,
)

/**
 * What the engine's plugin manager holds. The contracts publish no result schema, so this reads
 * the fields the engine actually returns: entryId, moduleName, enabled, readOnlyReason and the
 * multi-language meta.title.
 */
class PluginCatalog(private val connection: LocalEngineConnection) {
    fun list(): List<PluginEntry> {
        val payload = connection.invoke(PluginManagerListPluginsContract.descriptor, JsonObject(emptyMap()))
        val array = Json.parseToJsonElement(payload.toString()) as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["entryId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val moduleName = obj["moduleName"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val title = titleOf(obj, moduleName)
            PluginEntry(
                id = id,
                title = title,
                enabled = obj["enabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                readOnly = obj.containsKey("readOnlyReason"),
            )
        }
    }

    fun setEnabled(id: String, enabled: Boolean) {
        connection.invoke(
            PluginManagerSetPluginEnabledContract.descriptor,
            buildJsonObject {
                put("id", id)
                put("enabled", enabled)
            },
        )
    }

    private fun titleOf(obj: JsonObject, fallback: String): String {
        val meta = obj["meta"] as? JsonObject ?: return fallback
        val title = meta["title"] as? JsonObject ?: return fallback
        return title["zh"]?.jsonPrimitive?.contentOrNull
            ?: title["en"]?.jsonPrimitive?.contentOrNull
            ?: fallback
    }
}
