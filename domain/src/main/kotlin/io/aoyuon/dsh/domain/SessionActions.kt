package io.aoyuon.dsh.domain

import io.aoyuon.dsh.protocol.SessionRenameContract
import io.aoyuon.dsh.protocol.SessionSearchContract
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One hit of `session/search`: which session matched, and the line around the match. */
data class SessionHit(
    val sessionId: String,
    val snippet: String,
)

/**
 * Rename and search the sessions the engine owns.
 *
 * `session/control` is a STREAM method and is not used here: deleting a session would need a
 * connection phase the app does not open yet.
 */
class SessionActions(private val connection: LocalEngineConnection) {

    /** Renames [sessionId] to [title]. The engine strips the title itself, so a blank input is refused here. */
    fun rename(sessionId: String, title: String) {
        val clean = requireTitle(title)
        connection.call(
            SessionRenameContract.descriptor,
            buildJsonObject {
                put("sessionId", sessionId)
                put("title", clean)
            },
        )
    }

    /** Searches the session titles and bodies; an empty query asks the engine nothing. */
    fun search(query: String): List<SessionHit> = searchHitsFor(query) { clean ->
        val result = connection.call(
            SessionSearchContract.descriptor,
            buildJsonObject { put("query", clean) },
        )
        result.items.map { SessionHit(sessionId = it.sessionId, snippet = it.snippet) }
    }
}

/** Trims what the user typed before it reaches the wire. */
internal fun cleanTitle(raw: String): String = raw.trim()

/** Same for a query: whitespace-only input is not a search. */
internal fun cleanQuery(raw: String): String = raw.trim()

/** The title that actually goes on the wire, or an exception before any request is built. */
internal fun requireTitle(raw: String): String {
    val clean = cleanTitle(raw)
    require(clean.isNotEmpty()) { "title must not be blank" }
    return clean
}

/** The trimmed query, or no hits at all: a blank query never asks the engine. */
internal fun searchHitsFor(query: String, fetch: (String) -> List<SessionHit>): List<SessionHit> {
    val clean = cleanQuery(query)
    if (clean.isEmpty()) return emptyList()
    return fetch(clean)
}
