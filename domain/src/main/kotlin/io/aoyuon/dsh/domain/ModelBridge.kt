package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.SessionModelCatalogContract
import io.aoyuon.dsh.protocol.SessionSelectModelContract
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** One model the engine offers, flattened out of the provider groups. */
data class ModelChoice(
    val provider: String,
    val model: String,
    val name: String,
    val label: String,
)

/** What the engine says it can run, and how the phone asks for one of them. */
class ModelBridge(private val connection: LocalEngineConnection) {
    fun catalogRaw(): String =
        connection.invoke(SessionModelCatalogContract.descriptor, JsonObject(emptyMap())).toString()

    fun selectRaw(
        sessionId: String,
        provider: String,
        model: String,
        reasoningEffort: String?,
    ): String {
        val request = buildJsonObject {
            put("sessionId", sessionId)
            put("provider", provider)
            put("model", model)
            if (reasoningEffort != null) put("reasoningEffort", reasoningEffort)
        }
        return connection.call(
            SessionSelectModelContract.descriptor,
            buildJsonObject { put("request", request) },
        ).toString()
    }

    /** Flattens `session/modelCatalog` into provider/model pairs; unreadable groups are skipped. */
    fun parseCatalog(raw: String): List<ModelChoice> = parseModelCatalog(raw)

    companion object {
        /** The pure half of [parseCatalog]: the catalog JSON in, the choices out. */
        fun parseModelCatalog(raw: String): List<ModelChoice> {
            val root = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject ?: return emptyList()
        val choices = mutableListOf<ModelChoice>()
        val groups = root["groups"] as? JsonArray ?: return emptyList()
        for (group in groups) {
            val groupObject = group as? JsonObject ?: continue
            val provider = groupObject["id"]?.jsonPrimitive?.contentOrNull ?: continue
            val groupName = groupObject["name"]?.jsonPrimitive?.contentOrNull ?: provider
            val models = groupObject["models"] as? JsonArray ?: continue
            for (model in models) {
                val modelObject = model as? JsonObject ?: continue
                val id = modelObject["id"]?.jsonPrimitive?.contentOrNull ?: continue
                val name = modelObject["name"]?.jsonPrimitive?.contentOrNull ?: id
                choices += ModelChoice(provider, id, name, "$groupName · $name")
            }
        }
            return choices
        }
    }
}
