package io.aoyuon.dsh.domain

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** What one catalog load actually saw. :ui logs these values; none of them is computed by :ui. */
data class SessionCatalogReport(
    val source: String,
    val createdSessionId: String,
    val listedSessions: Int,
    val listedContainsCreated: Boolean,
    val contractHash: String,
    val rows: List<SessionSummary>,
)

/**
 * The real catalog: every row is an answer the local engine gave to this module.
 *
 * A load creates one Session and then asks the engine to list what it stored. `session/create`
 * needs neither a credential nor a prompt, so this path spends no model turn; the id it returns is
 * minted by the engine, and the second call is the engine's own statement that the id exists.
 */
class EngineSessionCatalog(
    private val connection: LocalEngineConnection,
    private val trace: (String) -> Unit = {},
) : SessionCatalog {

    override fun load(): SessionCatalogReport {
        trace("call=session/create")
        val created = connection.createSession()
        trace("created=$created")
        trace("call=session/list")
        val listed = sessionIdsIn(connection.listSessions())
        val contract = connection.health.engineHash
        trace("session/list rows=${listed.size} containsCreated=${created in listed}")
        trace("contract=$contract")
        val ordered = if (created in listed) listed else listOf(created) + listed
        val rows = ordered.map { id -> SessionSummary(id = "engine:$id", title = TITLE, detail = id) }
        trace("rows=${rows.size}")
        return SessionCatalogReport(
            source = SOURCE,
            createdSessionId = created,
            listedSessions = listed.size,
            listedContainsCreated = created in listed,
            contractHash = contract,
            rows = rows,
        )
    }

    override fun recent(): List<SessionSummary> = load().rows

    companion object {
        const val SOURCE = "io.aoyuon.dsh.domain.EngineSessionCatalog"
        const val TITLE = "本机引擎会话"

        private val ID = Regex("[A-Za-z0-9_-]{6,64}")
        private val KEYS = listOf("id", "sessionId", "session_id")
        private const val MAX_ROWS = 20

        /**
         * The descriptor publishes no result schema for `session/list`, so the rows stay a raw
         * tree. Read ids out of whatever shape the engine sent instead of trusting one layout.
         */
        fun sessionIdsIn(element: JsonElement): List<String> {
            val found = LinkedHashSet<String>()
            fun visit(value: JsonElement) {
                when (value) {
                    is JsonObject -> {
                        for (key in KEYS) {
                            val text = (value[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
                            if (text != null && ID.matches(text)) found += text
                        }
                        value.values.forEach(::visit)
                    }
                    is JsonArray -> value.forEach(::visit)
                    else -> Unit
                }
            }
            visit(element)
            return found.take(MAX_ROWS)
        }
    }
}
