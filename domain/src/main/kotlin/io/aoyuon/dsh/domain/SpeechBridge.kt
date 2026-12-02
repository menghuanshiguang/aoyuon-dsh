package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.SpeechCatalogContract
import io.aoyuon.dsh.protocol.SpeechTranscribeContract
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The engine's speech side: what providers exist and what one clip turns into. */
class SpeechBridge(private val connection: LocalEngineConnection) {
    fun catalogRaw(): String =
        connection.call(SpeechCatalogContract.descriptor, JsonObject(emptyMap())).toString()

    fun transcribeRaw(audioBase64: String, providerId: String?, language: String?): String {
        val request = buildJsonObject {
            put("audioBase64", audioBase64)
            if (providerId != null) put("providerId", providerId)
            if (language != null) put("language", language)
        }
        return connection.call(
            SpeechTranscribeContract.descriptor,
            buildJsonObject { put("request", request) },
        ).toString()
    }
}
