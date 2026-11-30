package io.aoyuon.dsh.domain

/**
 * One display item the UI can draw without knowing Session event vocabulary.
 * [id] is stable across replay and completion so the same row is replaced in place.
 */
sealed interface DisplayEntry {
    val id: String
    val timeMillis: Long

    /** Text the user sent in this turn. */
    data class User(override val id: String, override val timeMillis: Long, val text: String) : DisplayEntry

    /** Assistant prose. [live] is true while the turn is still streaming. */
    data class AssistantText(
        override val id: String,
        override val timeMillis: Long,
        val text: String,
        val live: Boolean,
    ) : DisplayEntry

    /** One tool invocation and, when it settled, its outcome. */
    data class Tool(
        override val id: String,
        override val timeMillis: Long,
        val name: String,
        val detail: String?,
        val done: Boolean,
        val failed: Boolean,
    ) : DisplayEntry

    /** Turn-level lifecycle notice the UI may show as a status line. */
    data class Status(override val id: String, override val timeMillis: Long, val text: String) : DisplayEntry
}

/** Replay replaces everything before it: the client clears its preview, then rebuilds from these rows. */
data class DisplayReplay(val generation: Long, val entries: List<DisplayEntry>, val completed: Boolean)
