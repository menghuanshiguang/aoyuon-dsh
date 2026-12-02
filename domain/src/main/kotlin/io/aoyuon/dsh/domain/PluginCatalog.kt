package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.PluginManagerListPluginsContract
import io.aoyuon.dsh.protocol.PluginManagerSetPluginEnabledContract
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** One plugin row the engine's manager reports, flattened out of its nested meta object. */
data class PluginEntry(
    val id: String,
    val title: String,
    val enabled: Boolean,
    val readOnly: Boolean,
)

/**
 * `pluginManager/listPlugins` over the live engine. The payload is one JSON array of
 * descriptors: `entryId`, `moduleName`, `enabled`, optional `readOnlyReason`, and a
 * `meta.title` map keyed by language (zh first, then en) — the title lives there, not on
 * the row itself.
 */
class PluginCatalog(private val connection: LocalEngineConnection) {
    fun list(): List<PluginEntry> {
        val payload = connection.invoke(PluginManagerListPluginsContract.descriptor, JsonObject(emptyMap()))
        return parsePluginEntries(payload)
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

    companion object {
        /** The pure half of [list]: the manager's JSON array in, the entries out. */
        fun parsePluginEntries(payload: JsonElement): List<PluginEntry> {
            val array = payload as? JsonArray ?: return emptyList()
            return array.mapNotNull { element ->
                val obj = element as? JsonObject ?: return@mapNotNull null
                val id = obj["entryId"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val moduleName = obj["moduleName"]?.jsonPrimitive?.contentOrNull.orEmpty()
                PluginEntry(
                    id = id,
                    title = titleOf(obj, moduleName),
                    enabled = obj["enabled"]?.jsonPrimitive?.booleanOrNull ?: false,
                    readOnly = obj.containsKey("readOnlyReason"),
                )
            }
        }

        private fun titleOf(obj: JsonObject, fallback: String): String {
            val meta = obj["meta"] as? JsonObject ?: return fallback
            val title = meta["title"] as? JsonObject ?: return fallback
            return title["zh"]?.jsonPrimitive?.contentOrNull
                ?: title["en"]?.jsonPrimitive?.contentOrNull
                ?: fallback
        }
    }
}
